package ru.denchik.client;

import com.google.gson.JsonObject;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.Clip;
import javax.sound.sampled.FloatControl;
import net.minecraft.client.Minecraft;
import ru.denchik.DenchikMod;
import ru.denchik.ai.AiConfig;

/**
 * Озвучка фраз через Fish Audio. Запрос идёт в фоне; если озвучка не настроена или не удалась,
 * фраза показывается как обычно, с коротким звуком голоса.
 */
final class Voice {
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private static final int SAMPLE_RATE = 44100;
    private static Clip clip;
    private static long failedAt;
    private static int generation;

    private Voice() {
    }

    /** Дэнчик говорит вслух прямо сейчас: микрофон в это время не слушает. */
    static boolean speaking() {
        Clip current = clip;
        return current != null && current.isRunning();
    }

    /** Вызывается в потоке клиента. */
    static void speak(String text) {
        AiConfig config = AiConfig.get();
        if (!config.voiceReady()) {
            Subtitles.show(text, "");
            return;
        }
        int mine = ++generation;
        JsonObject body = new JsonObject();
        body.addProperty("text", text);
        if (!config.fishVoice.isEmpty()) body.addProperty("reference_id", config.fishVoice);
        body.addProperty("format", "pcm");
        body.addProperty("sample_rate", SAMPLE_RATE);
        body.addProperty("latency", "balanced");
        JsonObject prosody = new JsonObject();
        prosody.addProperty("speed", config.fishSpeed);
        body.add("prosody", prosody);
        HttpRequest.Builder request;
        try {
            request = HttpRequest.newBuilder(URI.create("https://api.fish.audio/v1/tts"))
                    .timeout(Duration.ofSeconds(25))
                    .header("Authorization", "Bearer " + config.fishKey)
                    .header("Content-Type", "application/json");
        } catch (IllegalArgumentException e) {
            Subtitles.show(text, "");
            return;
        }
        if (!config.fishModel.isEmpty()) request.header("model", config.fishModel);
        HTTP.sendAsync(request.POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8)).build(),
                HttpResponse.BodyHandlers.ofByteArray()).whenComplete((response, error) ->
                Minecraft.getInstance().execute(() -> {
                    if (mine != generation) return; // пришла более новая фраза
                    if (error != null || response.statusCode() / 100 != 2 || response.body().length < 2000) {
                        failed(text, error != null ? String.valueOf(error.getMessage()) : "HTTP " + response.statusCode());
                        return;
                    }
                    play(text, response.body(), config.voiceVolume);
                }));
    }

    private static void failed(String text, String reason) {
        // В лог пишем не чаще раза в минуту, чтобы не засорять его.
        if (System.currentTimeMillis() - failedAt > 60_000) {
            failedAt = System.currentTimeMillis();
            DenchikMod.LOG.warn("Fish Audio не озвучил фразу: {}", reason);
        }
        Subtitles.show(text, "");
    }

    private static void play(String text, byte[] pcm, double volume) {
        try {
            if (clip != null) {
                clip.stop();
                clip.close();
            }
            AudioFormat format = new AudioFormat(SAMPLE_RATE, 16, 1, true, false);
            AudioInputStream stream = new AudioInputStream(new ByteArrayInputStream(pcm), format, pcm.length / 2);
            clip = AudioSystem.getClip();
            clip.open(stream);
            if (clip.isControlSupported(FloatControl.Type.MASTER_GAIN)) {
                FloatControl gain = (FloatControl) clip.getControl(FloatControl.Type.MASTER_GAIN);
                float db = volume <= 0.001 ? gain.getMinimum() : (float) (20 * Math.log10(volume));
                gain.setValue(Math.max(gain.getMinimum(), Math.min(gain.getMaximum(), db)));
            }
            Subtitles.showSpoken(text, clip.getMicrosecondLength() / 1000);
            clip.start();
        } catch (Exception e) {
            failed(text, String.valueOf(e));
        }
    }
}
