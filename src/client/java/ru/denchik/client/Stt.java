package ru.denchik.client;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import ru.denchik.ai.AiConfig;

/** Распознавание речи: Fish Audio (transcribe) или OpenAI (Whisper). */
final class Stt {
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    private Stt() {
    }

    /** Упаковывает сырой звук (16 кГц, 16 бит, моно) в WAV. */
    static byte[] wav(byte[] pcm, int sampleRate) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(pcm.length + 44);
        int byteRate = sampleRate * 2;
        write(out, "RIFF");
        le(out, 36 + pcm.length, 4);
        write(out, "WAVEfmt ");
        le(out, 16, 4);
        le(out, 1, 2); // PCM
        le(out, 1, 2); // моно
        le(out, sampleRate, 4);
        le(out, byteRate, 4);
        le(out, 2, 2);
        le(out, 16, 2);
        write(out, "data");
        le(out, pcm.length, 4);
        out.writeBytes(pcm);
        return out.toByteArray();
    }

    private static void write(ByteArrayOutputStream out, String text) {
        out.writeBytes(text.getBytes(StandardCharsets.US_ASCII));
    }

    private static void le(ByteArrayOutputStream out, int value, int bytes) {
        for (int i = 0; i < bytes; i++) out.write((value >> (8 * i)) & 0xFF);
    }

    /** Тело multipart/form-data: текстовые поля и один файл. */
    private static byte[] multipart(String boundary, String[][] fields, String fileField, byte[] file) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(file.length + 1024);
        for (String[] field : fields) {
            write(out, "--" + boundary + "\r\n");
            write(out, "Content-Disposition: form-data; name=\"" + field[0] + "\"\r\n\r\n");
            out.writeBytes(field[1].getBytes(StandardCharsets.UTF_8));
            write(out, "\r\n");
        }
        write(out, "--" + boundary + "\r\n");
        write(out, "Content-Disposition: form-data; name=\"" + fileField + "\"; filename=\"speech.wav\"\r\n");
        write(out, "Content-Type: audio/wav\r\n\r\n");
        out.writeBytes(file);
        write(out, "\r\n--" + boundary + "--\r\n");
        return out.toByteArray();
    }

    static CompletableFuture<String> transcribe(AiConfig config, byte[] wav) {
        boolean groq = config.sttProvider.equals("groq");
        boolean openai = config.sttProvider.equals("openai") || groq;
        String boundary = "denchik" + UUID.randomUUID().toString().replace("-", "");
        byte[] body;
        HttpRequest.Builder request;
        try {
            if (openai) {
                body = multipart(boundary, new String[][] {{"model", config.sttModelName()},
                        {"language", config.sttLanguage}, {"response_format", "json"}}, "file", wav);
                request = HttpRequest.newBuilder(URI.create(groq ? "https://api.groq.com/openai/v1/audio/transcriptions"
                        : "https://api.openai.com/v1/audio/transcriptions"));
            } else {
                body = multipart(boundary, new String[][] {{"language", config.sttLanguage},
                        {"ignore_timestamps", "true"}}, "audio", wav);
                request = HttpRequest.newBuilder(URI.create("https://api.fish.audio/v1/asr"))
                        .header("model", config.sttModelName());
            }
        } catch (IllegalArgumentException e) {
            return CompletableFuture.failedFuture(e);
        }
        request.timeout(Duration.ofSeconds(30))
                .header("Authorization", "Bearer " + config.sttApiKey())
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofByteArray(body));
        return HTTP.sendAsync(request.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
                .thenApply(response -> {
                    if (response.statusCode() / 100 != 2) {
                        String text = response.body() == null ? "" : response.body();
                        throw new IllegalStateException("HTTP " + response.statusCode() + ": "
                                + text.substring(0, Math.min(200, text.length())));
                    }
                    JsonObject json = JsonParser.parseString(response.body()).getAsJsonObject();
                    return json.has("text") && !json.get("text").isJsonNull() ? json.get("text").getAsString().trim() : "";
                });
    }
}
