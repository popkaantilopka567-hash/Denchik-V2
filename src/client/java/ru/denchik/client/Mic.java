package ru.denchik.client;

import java.io.ByteArrayOutputStream;
import java.util.ArrayDeque;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.TargetDataLine;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import ru.denchik.DenchikMod;
import ru.denchik.VoicePayload;
import ru.denchik.ai.AiConfig;

/**
 * Голосовой ввод. Микрофон слушается обычными средствами Java, фраза определяется по громкости
 * (началась речь, потом пауза), распознаётся через Fish Audio или Whisper и уходит Дэнчику текстом.
 */
final class Mic {
    private static final int RATE = 16000;
    private static final AudioFormat FORMAT = new AudioFormat(RATE, 16, 1, true, false);
    private static final int CHUNK = RATE / 20 * 2; // 50 мс
    private static final int SILENCE_MS = 1200;
    private static final int MAX_MS = 15000;
    private static final int WAIT_MS = 7000;

    private static volatile boolean busy;
    private static volatile boolean always;
    private static volatile boolean stop;

    private Mic() {
    }

    static boolean running() {
        return busy;
    }

    /** Одна фраза: по команде или кнопке. Название обращаться не нужно. */
    static void listenOnce() {
        if (busy) return;
        AiConfig config = AiConfig.get();
        if (!config.listenReady()) {
            tell("Для голосового ввода нужен ключ: Mod Menu -> Дэнчик -> Голосовой ввод.");
            return;
        }
        busy = true;
        always = false;
        stop = false;
        Thread thread = new Thread(() -> {
            try {
                tell("Слушаю... говорите.");
                byte[] pcm = record(true);
                if (pcm == null) {
                    tell("Ничего не услышал.");
                    return;
                }
                recognize(pcm, true);
            } finally {
                busy = false;
            }
        }, "denchik-mic");
        thread.setDaemon(true);
        thread.start();
    }

    /** Режим «слушать постоянно» включается и выключается настройкой. */
    static void setAlways(boolean on) {
        if (on == (busy && always)) return;
        if (!on) {
            stop = true;
            return;
        }
        if (busy || !AiConfig.get().listenReady()) return;
        busy = true;
        always = true;
        stop = false;
        Thread thread = new Thread(() -> {
            try {
                tell("Микрофон включён: назовите Дэнчика по имени.");
                while (!stop) {
                    byte[] pcm = record(false);
                    if (pcm != null && !stop) recognize(pcm, false);
                }
            } finally {
                busy = false;
                always = false;
            }
        }, "denchik-mic-always");
        thread.setDaemon(true);
        thread.start();
    }

    private static void recognize(byte[] pcm, boolean direct) {
        AiConfig config = AiConfig.get();
        try {
            String text = Stt.transcribe(config, Stt.wav(pcm, RATE)).get(35, java.util.concurrent.TimeUnit.SECONDS);
            if (text == null || text.isBlank()) {
                if (direct) tell("Не разобрал речь.");
                return;
            }
            String said = text.trim();
            Minecraft client = Minecraft.getInstance();
            client.execute(() -> {
                if (client.player == null) return;
                // В режиме постоянного прослушивания лишнее не показывается, пока не назвали имя.
                client.player.sendSystemMessage(Component.literal("Вы сказали: " + said));
                ClientPlayNetworking.send(new VoicePayload(said, direct));
            });
        } catch (Exception e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            DenchikMod.LOG.warn("Распознавание речи не удалось: {}", cause.getMessage());
            String reason = String.valueOf(cause.getMessage());
            tell(reason.startsWith("HTTP 401") || reason.startsWith("HTTP 403") ? "Распознавание не сработало: ключ не подошёл."
                    : reason.startsWith("HTTP 402") || reason.startsWith("HTTP 429") ? "Распознавание не сработало: нет средств на счёте или лимит."
                    : "Распознавание не сработало: нет связи или неверные настройки.");
        }
    }

    /**
     * Записывает одну фразу. waitForSpeech: в режиме по команде ждёт речь недолго, а в постоянном режиме бесконечно.
     * null, если речи не было или микрофон недоступен.
     */
    private static byte[] record(boolean once) {
        AiConfig config = AiConfig.get();
        TargetDataLine line;
        try {
            line = AudioSystem.getTargetDataLine(FORMAT);
            line.open(FORMAT, CHUNK * 8);
        } catch (LineUnavailableException | IllegalArgumentException | SecurityException e) {
            tell("Микрофон недоступен. Проверьте, что он подключён и игре разрешён доступ к нему.");
            stop = true;
            return null;
        }
        try {
            line.start();
            byte[] chunk = new byte[CHUNK];
            ArrayDeque<byte[]> preroll = new ArrayDeque<>();
            ByteArrayOutputStream speech = new ByteArrayOutputStream();
            boolean speaking = false;
            int waited = 0;
            int quiet = 0;
            int total = 0;
            while (!stop) {
                int read = line.read(chunk, 0, chunk.length);
                if (read <= 0) continue;
                // Пока Дэнчик говорит вслух, его голос из колонок не должен попасть в микрофон.
                if (Voice.speaking()) {
                    speaking = false;
                    speech.reset();
                    preroll.clear();
                    continue;
                }
                double level = rms(chunk, read);
                int threshold = config.micLevel;
                if (!speaking) {
                    byte[] copy = java.util.Arrays.copyOf(chunk, read);
                    preroll.add(copy);
                    if (preroll.size() > 6) preroll.poll(); // немного звука до начала речи, чтобы не обрезать слово
                    if (level > threshold) {
                        speaking = true;
                        for (byte[] part : preroll) speech.writeBytes(part);
                        preroll.clear();
                    } else if (once && (waited += 50) > WAIT_MS) {
                        return null;
                    }
                    continue;
                }
                speech.write(chunk, 0, read);
                total += 50;
                quiet = level < threshold * 0.6 ? quiet + 50 : 0;
                if (quiet >= SILENCE_MS || total >= MAX_MS) {
                    // Слишком короткие щелчки и шорохи не считаются речью.
                    return total - quiet >= 400 ? speech.toByteArray() : null;
                }
            }
            return null;
        } finally {
            line.stop();
            line.close();
        }
    }

    private static double rms(byte[] data, int length) {
        long sum = 0;
        int samples = length / 2;
        for (int i = 0; i < samples; i++) {
            int sample = (short) ((data[2 * i + 1] << 8) | (data[2 * i] & 0xFF));
            sum += (long) sample * sample;
        }
        return samples == 0 ? 0 : Math.sqrt(sum / (double) samples);
    }

    private static void tell(String message) {
        Minecraft client = Minecraft.getInstance();
        client.execute(() -> {
            if (client.player != null) client.player.sendSystemMessage(Component.literal(message));
        });
    }
}
