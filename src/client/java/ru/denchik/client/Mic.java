package ru.denchik.client;

import java.io.ByteArrayOutputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.Mixer;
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
    private static volatile boolean paused;
    private static volatile Thread worker;
    /** 0 - тихо, 1 - слышит речь, 2 - распознаёт. По нему рисуется значок у хотбара. */
    private static volatile int state;
    private static volatile double peak;
    private static volatile double liveLevel;
    private static volatile boolean monitoring;
    private static final double[] history = new double[200];
    private static int historyAt;

    private Mic() {
    }

    private static boolean warnedNotReady;

    /** Голос включён, но ключа распознавания нет: говорит об этом один раз, а не молчит. */
    static void warnIfNotReady(AiConfig config) {
        if (warnedNotReady || config.listenReady()) return;
        warnedNotReady = true;
        tell("Голосовой ввод включён, но нет ключа распознавания речи. Впишите ключ Fish Audio или OpenAI: "
                + "Mod Menu -> Дэнчик -> Голосовой ввод.");
    }

    static boolean running() {
        return busy;
    }

    static int state() {
        return state;
    }

    static double liveLevel() {
        return liveLevel;
    }

    /** Названия микрофонов, которые видит Java. */
    static List<String> devices() {
        List<String> names = new ArrayList<>();
        try {
            for (Mixer.Info info : AudioSystem.getMixerInfo()) {
                Mixer mixer = AudioSystem.getMixer(info);
                if (mixer.isLineSupported(new DataLine.Info(TargetDataLine.class, FORMAT))
                        && !names.contains(info.getName())) {
                    names.add(info.getName());
                }
            }
        } catch (RuntimeException e) {
            DenchikMod.LOG.warn("Не удалось получить список микрофонов: {}", e.toString());
        }
        return names;
    }

    private static TargetDataLine openLine(AiConfig config) throws LineUnavailableException {
        TargetDataLine line = null;
        String wanted = config.micDevice.toLowerCase();
        if (!wanted.isEmpty()) {
            for (Mixer.Info info : AudioSystem.getMixerInfo()) {
                if (!info.getName().toLowerCase().contains(wanted)) continue;
                Mixer mixer = AudioSystem.getMixer(info);
                DataLine.Info wantedLine = new DataLine.Info(TargetDataLine.class, FORMAT);
                if (!mixer.isLineSupported(wantedLine)) continue;
                line = (TargetDataLine) mixer.getLine(wantedLine);
                break;
            }
        }
        if (line == null) line = AudioSystem.getTargetDataLine(FORMAT);
        line.open(FORMAT, CHUNK * 8);
        DenchikMod.LOG.info("Микрофон открыт: {}", config.micDevice.isEmpty() ? "по умолчанию" : config.micDevice);
        return line;
    }

    /** На время настройки микрофона обычное прослушивание отдыхает, чтобы не занимать устройство. */
    static void pause(boolean on) {
        paused = on;
        if (on) {
            stop = true;
            Thread current = worker;
            if (current != null) {
                try {
                    current.join(800);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        }
    }

    /** Живой уровень громкости для экрана настройки. */
    static void monitor(boolean on) {
        if (!on) {
            monitoring = false;
            return;
        }
        if (monitoring) return;
        monitoring = true;
        Thread thread = new Thread(() -> {
            TargetDataLine line = null;
            try {
                line = openLine(AiConfig.get());
                line.start();
                byte[] chunk = new byte[CHUNK];
                while (monitoring) {
                    int read = line.read(chunk, 0, chunk.length);
                    if (read <= 0) continue;
                    double level = rms(chunk, read);
                    liveLevel = level;
                    history[historyAt++ % history.length] = level;
                }
            } catch (LineUnavailableException | IllegalArgumentException | SecurityException e) {
                liveLevel = -1;
            } finally {
                monitoring = false;
                if (line != null) {
                    line.stop();
                    line.close();
                }
            }
        }, "denchik-mic-monitor");
        thread.setDaemon(true);
        thread.start();
    }

    /** Подбирает порог по последним 10 секундам: между фоновым шумом и вашей речью. -1, если речи не было слышно. */
    static int suggestLevel() {
        double[] sorted = history.clone();
        java.util.Arrays.sort(sorted);
        double floor = sorted[(int) (sorted.length * 0.15)];
        double loud = sorted[(int) (sorted.length * 0.95)];
        if (loud < Math.max(60, floor * 1.8)) return -1;
        return (int) Math.max(100, Math.min(4000, floor + (loud - floor) * 0.22));
    }

    /** Одна фраза: по команде или кнопке. Название обращаться не нужно. */
    static void listenOnce() {
        if (busy) return;
        AiConfig config = AiConfig.get();
        if (!config.listenReady()) {
            tell("Для голосового ввода нужен ключ: Mod Menu -> Дэнчик -> Голосовой ввод.");
            return;
        }
        if (paused) {
            tell("Идёт настройка микрофона, закройте её и повторите.");
            return;
        }
        busy = true;
        always = false;
        stop = false;
        Thread thread = new Thread(() -> {
            try {
                tell("Слушаю... говорите.");
                peak = 0;
                byte[] pcm = record(true);
                if (pcm == null) {
                    if (!stop) {
                        tell("Ничего не услышал: самый громкий звук был " + (int) peak + ", а порог " + config.micLevel
                                + ". Опустите порог: меню заданий -> «Настроить микрофон» -> «Авто».");
                    }
                    return;
                }
                recognize(pcm, true);
            } finally {
                state = 0;
                busy = false;
                worker = null;
            }
        }, "denchik-mic");
        worker = thread;
        thread.setDaemon(true);
        thread.start();
    }

    private static volatile boolean pttHeld;

    /** Нажали клавишу push-to-talk: идёт запись, пока она зажата. */
    static void pttStart() {
        if (busy || paused) return;
        AiConfig config = AiConfig.get();
        if (!config.listenReady()) {
            tell("Для голосового ввода нужен ключ: Mod Menu -> Дэнчик -> Голосовой ввод.");
            return;
        }
        busy = true;
        always = false;
        stop = false;
        pttHeld = true;
        Thread thread = new Thread(() -> {
            byte[] pcm = null;
            try {
                pcm = capture(config);
            } finally {
                if (pcm == null) {
                    state = 0;
                    busy = false;
                    worker = null;
                }
            }
            if (pcm == null) return;
            try {
                recognize(pcm, true);
            } finally {
                state = 0;
                busy = false;
                worker = null;
            }
        }, "denchik-mic-ptt");
        worker = thread;
        thread.setDaemon(true);
        thread.start();
    }

    /** Отпустили клавишу: запись заканчивается и фраза уходит на распознавание. */
    static void pttStop() {
        pttHeld = false;
    }

    static boolean pttActive() {
        return pttHeld;
    }

    /** Пишет звук, пока зажата клавиша (не дольше 30 секунд). null, если слишком коротко или микрофон недоступен. */
    private static byte[] capture(AiConfig config) {
        TargetDataLine line;
        try {
            line = openLine(config);
        } catch (LineUnavailableException | IllegalArgumentException | SecurityException e) {
            tell("Микрофон недоступен. Проверьте, что он подключён и игре разрешён доступ к нему.");
            pttHeld = false;
            return null;
        }
        try {
            line.start();
            state = 1;
            byte[] chunk = new byte[CHUNK];
            ByteArrayOutputStream sound = new ByteArrayOutputStream();
            double loudest = 0;
            long end = System.currentTimeMillis() + 30000;
            while (pttHeld && !stop && System.currentTimeMillis() < end) {
                int read = line.read(chunk, 0, chunk.length);
                if (read <= 0) continue;
                sound.write(chunk, 0, read);
                double level = rms(chunk, read);
                liveLevel = level;
                loudest = Math.max(loudest, level);
            }
            pttHeld = false;
            // Короткий тычок по клавише или тишина: не отправляем.
            if (sound.size() < RATE * 2 * 0.4) return null;
            if (loudest < 60) {
                tell("Микрофон почти ничего не уловил. Проверьте устройство в меню заданий -> «Настроить микрофон».");
                return null;
            }
            state = 2;
            return sound.toByteArray();
        } finally {
            line.stop();
            line.close();
        }
    }

    /** Режим «слушать постоянно» включается и выключается настройкой. */
    static void setAlways(boolean on) {
        if (on == (busy && always)) return;
        if (!on) {
            stop = true;
            return;
        }
        if (busy || paused || !AiConfig.get().listenReady()) return;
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
                state = 0;
                busy = false;
                always = false;
                worker = null;
            }
        }, "denchik-mic-always");
        worker = thread;
        thread.setDaemon(true);
        thread.start();
    }

    private static void recognize(byte[] pcm, boolean direct) {
        AiConfig config = AiConfig.get();
        state = 2;
        try {
            String text = Stt.transcribe(config, Stt.wav(pcm, RATE)).get(35, java.util.concurrent.TimeUnit.SECONDS);
            state = 0;
            if (text == null || text.isBlank()) {
                if (direct) tell("Не разобрал речь. Говорите чуть громче и ближе к микрофону.");
                return;
            }
            String said = text.trim();
            Minecraft client = Minecraft.getInstance();
            client.execute(() -> {
                if (client.player == null) return;
                client.player.sendSystemMessage(Component.literal("Вы сказали: " + said));
                ClientPlayNetworking.send(new VoicePayload(said, direct));
            });
        } catch (Exception e) {
            state = 0;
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
            line = openLine(config);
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
                liveLevel = level;
                if (level > peak) peak = level;
                int threshold = config.micLevel;
                if (!speaking) {
                    byte[] copy = java.util.Arrays.copyOf(chunk, read);
                    preroll.add(copy);
                    if (preroll.size() > 6) preroll.poll(); // немного звука до начала речи, чтобы не обрезать слово
                    if (level > threshold) {
                        speaking = true;
                        state = 1;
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
                    state = 0;
                    // Слишком короткие щелчки и шорохи не считаются речью.
                    return total - quiet >= 400 ? speech.toByteArray() : null;
                }
            }
            return null;
        } finally {
            state = state == 2 ? 2 : 0;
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
