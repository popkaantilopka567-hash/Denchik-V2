package ru.denchik.ai;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/** Запросы к OpenAI-совместимому API (OpenAI, OpenRouter). Всё идёт в фоне, игру не тормозит. */
public final class LlmClient {
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    public record Message(String role, String content) {
    }

    private LlmClient() {
    }

    public static CompletableFuture<String> chat(AiConfig config, List<Message> messages) {
        JsonObject body = new JsonObject();
        body.addProperty("model", config.modelName());
        JsonArray array = new JsonArray();
        for (Message message : messages) {
            JsonObject item = new JsonObject();
            item.addProperty("role", message.role());
            item.addProperty("content", message.content());
            array.add(item);
        }
        body.add("messages", array);
        int tokens = Math.max(config.maxTokens, 200); // в ответ входит ещё и служебный JSON
        if (config.provider.equals("openai")) {
            // Новые модели OpenAI принимают только это поле и стандартную температуру.
            body.addProperty("max_completion_tokens", tokens * 4);
        } else {
            body.addProperty("max_tokens", tokens);
            body.addProperty("temperature", config.temperature);
        }
        HttpRequest request;
        try {
            request = HttpRequest.newBuilder(URI.create(config.endpoint()))
                    .timeout(Duration.ofSeconds(25))
                    .header("Authorization", "Bearer " + config.chatKey())
                    .header("Content-Type", "application/json")
                    .header("X-Title", "Denchik")
                    .POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8))
                    .build();
        } catch (IllegalArgumentException e) {
            return CompletableFuture.failedFuture(new IllegalStateException("Неверный baseUrl в ai.properties"));
        }
        return HTTP.sendAsync(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)).thenApply(response -> {
            if (response.statusCode() / 100 != 2) {
                String text = response.body() == null ? "" : response.body();
                throw new IllegalStateException("HTTP " + response.statusCode() + ": "
                        + text.substring(0, Math.min(200, text.length())));
            }
            JsonObject json = JsonParser.parseString(response.body()).getAsJsonObject();
            JsonArray choices = json.getAsJsonArray("choices");
            if (choices == null || choices.isEmpty()) throw new IllegalStateException("Пустой ответ");
            JsonElement content = choices.get(0).getAsJsonObject().getAsJsonObject("message").get("content");
            if (content == null || content.isJsonNull()) throw new IllegalStateException("Пустой ответ");
            return content.getAsString();
        });
    }
}
