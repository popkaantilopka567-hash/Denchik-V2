package ru.denchik.ai;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import net.fabricmc.loader.api.FabricLoader;
import ru.denchik.DenchikMod;

/**
 * Настройки нейросети и озвучки: config/denchik/ai.properties. Файл создаётся при первом запуске
 * и перечитывается сам, если его изменили (перезапуск игры не нужен).
 */
public final class AiConfig {
    private static final String TEMPLATE = """
            # Нейросеть для Дэнчика. Без ключа он говорит только готовыми репликами.
            # provider: openrouter или openai
            provider=openrouter
            # Ваш ключ (OpenRouter: sk-or-..., OpenAI: sk-...). Никому не показывайте этот файл.
            apiKey=
            # openrouter: например openai/gpt-4o-mini, openai: например gpt-4o-mini
            model=openai/gpt-4o-mini
            # Адрес API, если нужен свой сервер. Обычно пусто.
            baseUrl=
            temperature=0.8
            # Максимальная длина ответа в токенах
            maxTokens=120
            # Пауза между ответами одному игроку, секунд
            cooldown=4
            # true: нейросеть пересказывает и некоторые обычные реплики Дэнчика, не чаще раза в 30 секунд
            ambient=true

            # Озвучка Fish Audio (настраивается на компьютере игрока)
            # fishKey: ключ API из fish.audio, fishVoice: ID голоса (reference_id) из библиотеки голосов
            fishKey=
            fishVoice=
            # Модель Fish Audio, пусто = по умолчанию. Для бесплатного тарифа: s3-pro-free
            fishModel=
            # Скорость речи 0.5-2.0 и громкость 0.0-2.0
            fishSpeed=1.0
            voiceVolume=1.0
            """;

    public final String provider;
    public final String apiKey;
    public final String model;
    public final String baseUrl;
    public final double temperature;
    public final int maxTokens;
    public final int cooldownSeconds;
    public final boolean ambient;
    public final String fishKey;
    public final String fishVoice;
    public final String fishModel;
    public final double fishSpeed;
    public final double voiceVolume;

    private static volatile AiConfig current;
    private static volatile long checkedAt;
    private static volatile long modified = -1;

    private AiConfig(Properties p) {
        provider = p.getProperty("provider", "openrouter").trim().toLowerCase();
        apiKey = p.getProperty("apiKey", "").trim();
        model = p.getProperty("model", "openai/gpt-4o-mini").trim();
        baseUrl = p.getProperty("baseUrl", "").trim();
        temperature = number(p, "temperature", 0.8, 0, 2);
        maxTokens = (int) number(p, "maxTokens", 120, 20, 600);
        cooldownSeconds = (int) number(p, "cooldown", 4, 0, 600);
        ambient = !"false".equalsIgnoreCase(p.getProperty("ambient", "true").trim());
        fishKey = p.getProperty("fishKey", "").trim();
        fishVoice = p.getProperty("fishVoice", "").trim();
        fishModel = p.getProperty("fishModel", "").trim();
        fishSpeed = number(p, "fishSpeed", 1.0, 0.5, 2.0);
        voiceVolume = number(p, "voiceVolume", 1.0, 0, 2);
    }

    private static double number(Properties p, String key, double fallback, double min, double max) {
        try {
            double value = Double.parseDouble(p.getProperty(key, "").trim().replace(',', '.'));
            return Math.max(min, Math.min(max, value));
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    /** Нейросеть включена, если указан ключ. */
    public boolean chatReady() {
        return !apiKey.isEmpty() && !model.isEmpty();
    }

    /** Озвучка включена, если указан ключ Fish Audio. */
    public boolean voiceReady() {
        return !fishKey.isEmpty();
    }

    public String endpoint() {
        String base = baseUrl;
        if (base.isEmpty()) base = provider.equals("openai") ? "https://api.openai.com/v1" : "https://openrouter.ai/api/v1";
        while (base.endsWith("/")) base = base.substring(0, base.length() - 1);
        return base + "/chat/completions";
    }

    public static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve("denchik").resolve("ai.properties");
    }

    public static AiConfig get() {
        long now = System.currentTimeMillis();
        AiConfig config = current;
        if (config != null && now - checkedAt < 5000) return config;
        synchronized (AiConfig.class) {
            checkedAt = now;
            Path file = file();
            try {
                if (!Files.exists(file)) {
                    Files.createDirectories(file.getParent());
                    Files.writeString(file, TEMPLATE, StandardCharsets.UTF_8);
                }
                long stamp = Files.getLastModifiedTime(file).toMillis();
                if (current == null || stamp != modified) {
                    Properties properties = new Properties();
                    try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                        properties.load(reader);
                    }
                    current = new AiConfig(properties);
                    modified = stamp;
                }
            } catch (IOException e) {
                DenchikMod.LOG.error("Не удалось прочитать {}", file, e);
                if (current == null) current = new AiConfig(new Properties());
            }
            return current;
        }
    }
}
