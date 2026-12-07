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
    public final String provider;
    public final String apiKey;
    public final String groqKey;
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
    public final String sttProvider;
    public final String sttKey;
    public final String sttModel;
    public final String sttLanguage;
    public final boolean voiceAlways;
    public final int micLevel;
    public final String micDevice;
    public final boolean pushToTalk;
    public final String pttKey;
    public final String menuKey;
    public final boolean pranks;
    public final boolean scriptedLines;
    public final boolean sleepNeedsDenchik;

    private static volatile AiConfig current;
    private static volatile long checkedAt;
    private static volatile long modified = -1;

    private AiConfig(Properties p) {
        provider = p.getProperty("provider", "openrouter").trim().toLowerCase();
        apiKey = p.getProperty("apiKey", "").trim();
        groqKey = p.getProperty("groqKey", "").trim();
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
        sttProvider = p.getProperty("sttProvider", "fish").trim().toLowerCase();
        sttKey = p.getProperty("sttKey", "").trim();
        sttModel = p.getProperty("sttModel", "").trim();
        sttLanguage = p.getProperty("sttLanguage", "ru").trim().toLowerCase();
        voiceAlways = "true".equalsIgnoreCase(p.getProperty("voiceAlways", "false").trim());
        micLevel = (int) number(p, "micLevel", 700, 100, 8000);
        micDevice = p.getProperty("micDevice", "").trim();
        pushToTalk = "true".equalsIgnoreCase(p.getProperty("pushToTalk", "false").trim());
        pttKey = p.getProperty("pttKey", "V").trim().toUpperCase();
        menuKey = p.getProperty("menuKey", "G").trim().toUpperCase();
        scriptedLines = !"false".equalsIgnoreCase(p.getProperty("scriptedLines", "true").trim());
        pranks = !"false".equalsIgnoreCase(p.getProperty("pranks", "true").trim());
        sleepNeedsDenchik = !"false".equalsIgnoreCase(p.getProperty("sleepNeedsDenchik", "true").trim());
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
        return !chatKey().isEmpty() && !modelName().isEmpty();
    }

    /** Озвучка включена, если указан ключ Fish Audio. */
    public boolean voiceReady() {
        return !fishKey.isEmpty();
    }

    /** Ключ для запросов к нейросети: у Groq свой, остальные сервисы берут общий apiKey. */
    public String chatKey() {
        if (provider.equals("groq")) return groqKey.isEmpty() ? apiKey : groqKey;
        return apiKey;
    }

    /** Модель; для Groq без своей модели (или с моделью по умолчанию от OpenRouter) берётся Llama 3.3 70B. */
    public String modelName() {
        if (provider.equals("groq") && (model.isEmpty() || model.contains("/"))) return "llama-3.3-70b-versatile";
        return model;
    }

    /** Ключ для распознавания речи: свой, а если пусто, то от выбранного сервиса. */
    public String sttApiKey() {
        if (!sttKey.isEmpty()) return sttKey;
        if (sttProvider.equals("groq")) return groqKey.isEmpty() ? apiKey : groqKey;
        return sttProvider.equals("openai") ? apiKey : fishKey;
    }

    public boolean listenReady() {
        return !sttApiKey().isEmpty();
    }

    public String sttModelName() {
        if (!sttModel.isEmpty()) return sttModel;
        if (sttProvider.equals("groq")) return "whisper-large-v3-turbo";
        return sttProvider.equals("openai") ? "whisper-1" : "transcribe-2-pro";
    }

    public String endpoint() {
        String base = baseUrl;
        if (base.isEmpty()) {
            base = provider.equals("openai") ? "https://api.openai.com/v1"
                    : provider.equals("groq") ? "https://api.groq.com/openai/v1" : "https://openrouter.ai/api/v1";
        }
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
                    Files.writeString(file, render(new Properties()), StandardCharsets.UTF_8);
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

    private static String value(Properties p, String key, String fallback) {
        String text = p.getProperty(key, fallback);
        // В файле значение занимает одну строку, обратная косая черта удваивается.
        return text.replace("\\", "\\\\").replace("\r", "").replace("\n", " ");
    }

    /** Текст файла настроек с пояснениями; значения берутся из p, чего нет — по умолчанию. */
    static String render(Properties p) {
        return "# Настройки Дэнчика. Их можно менять в игре: Mod Menu -> Дэнчик -> настройки.\n"
                + "# Нейросеть: без ключа Дэнчик говорит только готовыми репликами.\n"
                + "# provider: openrouter, openai или groq\n"
                + "provider=" + value(p, "provider", "openrouter") + "\n"
                + "# Ваш ключ (OpenRouter: sk-or-..., OpenAI: sk-...). Никому не показывайте этот файл.\n"
                + "apiKey=" + value(p, "apiKey", "") + "\n"
                + "# Ключ Groq (console.groq.com/keys) для provider=groq. Пусто: берётся apiKey. Модель по умолчанию llama-3.3-70b-versatile\n"
                + "groqKey=" + value(p, "groqKey", "") + "\n"
                + "# openrouter: например openai/gpt-4o-mini, openai: например gpt-4o-mini\n"
                + "model=" + value(p, "model", "openai/gpt-4o-mini") + "\n"
                + "# Адрес API, если нужен свой сервер. Обычно пусто.\n"
                + "baseUrl=" + value(p, "baseUrl", "") + "\n"
                + "temperature=" + value(p, "temperature", "0.8") + "\n"
                + "# Максимальная длина ответа в токенах\n"
                + "maxTokens=" + value(p, "maxTokens", "120") + "\n"
                + "# Пауза между ответами одному игроку, секунд\n"
                + "cooldown=" + value(p, "cooldown", "4") + "\n"
                + "# true: нейросеть пересказывает и некоторые обычные реплики Дэнчика, не чаще раза в 30 секунд\n"
                + "ambient=" + value(p, "ambient", "true") + "\n"
                + "\n# Озвучка Fish Audio (настраивается на компьютере игрока)\n"
                + "# fishKey: ключ API из fish.audio, fishVoice: ID голоса (reference_id) из библиотеки голосов\n"
                + "fishKey=" + value(p, "fishKey", "") + "\n"
                + "fishVoice=" + value(p, "fishVoice", "") + "\n"
                + "# Модель Fish Audio, пусто = по умолчанию. Для бесплатного тарифа: s3-pro-free\n"
                + "fishModel=" + value(p, "fishModel", "") + "\n"
                + "# Скорость речи 0.5-2.0 и громкость 0.0-2.0\n"
                + "fishSpeed=" + value(p, "fishSpeed", "1.0") + "\n"
                + "voiceVolume=" + value(p, "voiceVolume", "1.0") + "\n"
                + "\n# Голосовой ввод (микрофон): команда /denchik слушай или кнопка в меню заданий\n"
                + "# sttProvider: fish (ключ Fish Audio), openai (Whisper) или groq (Whisper на Groq, быстро и с бесплатным лимитом)\n"
                + "sttProvider=" + value(p, "sttProvider", "fish") + "\n"
                + "# Ключ для распознавания. Пусто: берётся fishKey или apiKey (для openai)\n"
                + "sttKey=" + value(p, "sttKey", "") + "\n"
                + "# Модель. Пусто: transcribe-2-pro для fish, whisper-1 для openai\n"
                + "sttModel=" + value(p, "sttModel", "") + "\n"
                + "sttLanguage=" + value(p, "sttLanguage", "ru") + "\n"
                + "# true: микрофон слушает постоянно и реагирует, когда вы называете Дэнчика по имени. "
                + "Речь отправляется на распознавание только когда вы говорите.\n"
                + "voiceAlways=" + value(p, "voiceAlways", "false") + "\n"
                + "# Порог громкости, с которого начинается запись (100-8000). Меньше: чувствительнее\n"
                + "micLevel=" + value(p, "micLevel", "700") + "\n"
                + "# Микрофон: часть названия устройства, пусто = по умолчанию. Выбирается в меню заданий -> Настроить микрофон\n"
                + "micDevice=" + value(p, "micDevice", "") + "\n"
                + "# Push-to-talk: микрофон пишет, пока зажата клавиша, и отпускание отправляет фразу. true или false\n"
                + "pushToTalk=" + value(p, "pushToTalk", "false") + "\n"
                + "# Клавиша: буква или цифра (V), F1-F12, LEFT_ALT, RIGHT_ALT, LEFT_CONTROL, CAPS_LOCK, GRAVE_ACCENT (ё), MOUSE4, MOUSE5, MIDDLE\n"
                + "pttKey=" + value(p, "pttKey", "V") + "\n"
                + "# Клавиша меню просьб Дэнчику (те же названия, что у pttKey). Пусто: меню только через Shift + ПКМ киркой\n"
                + "menuKey=" + value(p, "menuKey", "G") + "\n"
                + "\n# Поведение\n"
                + "# false: готовые реплики не произносятся сами, он говорит только словами нейросети (без неё молчит). "
                + "Готовая реплика тогда служит лишь подсказкой, о чём сказать.\n"
                + "scriptedLines=" + value(p, "scriptedLines", "true") + "\n"
                + "# Дэнчик иногда подшучивает: подталкивает игрока на краю обрыва. true или false\n"
                + "pranks=" + value(p, "pranks", "true") + "\n"
                + "# Без Дэнчика и второй кровати для него поспать нельзя. true или false\n"
                + "sleepNeedsDenchik=" + value(p, "sleepNeedsDenchik", "true") + "\n";
    }

    /** Меняет одно значение в файле настроек, остальные остаются как были. */
    public static synchronized void update(String key, String value) {
        Path file = file();
        Properties properties = new Properties();
        try {
            if (Files.exists(file)) {
                try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                    properties.load(reader);
                }
            }
        } catch (IOException e) {
            DenchikMod.LOG.error("Не удалось прочитать {}", file, e);
        }
        properties.setProperty(key, value);
        save(properties);
    }

    /** Сохраняет настройки из экрана настроек; новые значения подхватываются сразу. */
    public static synchronized void save(Properties values) {
        Path file = file();
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, render(values), StandardCharsets.UTF_8);
            current = null;
            checkedAt = 0;
        } catch (IOException e) {
            DenchikMod.LOG.error("Не удалось сохранить {}", file, e);
        }
    }
}
