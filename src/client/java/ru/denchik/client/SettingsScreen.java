package ru.denchik.client;

import java.util.Properties;
import me.shedaniel.clothconfig2.api.ConfigBuilder;
import me.shedaniel.clothconfig2.api.ConfigCategory;
import me.shedaniel.clothconfig2.api.ConfigEntryBuilder;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import ru.denchik.ai.AiConfig;

/** Экран настроек Дэнчика на Cloth Config. Всё сохраняется в config/denchik/ai.properties. */
final class SettingsScreen {
    private SettingsScreen() {
    }

    private static Component text(String value) {
        return Component.literal(value);
    }

    static Screen create(Screen parent) {
        AiConfig now = AiConfig.get();
        // Сначала все текущие значения, потом поверх них то, что изменил игрок.
        Properties values = new Properties();
        values.setProperty("provider", now.provider);
        values.setProperty("apiKey", now.apiKey);
        values.setProperty("groqKey", now.groqKey);
        values.setProperty("model", now.model);
        values.setProperty("baseUrl", now.baseUrl);
        values.setProperty("temperature", String.valueOf(now.temperature));
        values.setProperty("maxTokens", String.valueOf(now.maxTokens));
        values.setProperty("cooldown", String.valueOf(now.cooldownSeconds));
        values.setProperty("ambient", String.valueOf(now.ambient));
        values.setProperty("fishKey", now.fishKey);
        values.setProperty("fishVoice", now.fishVoice);
        values.setProperty("fishModel", now.fishModel);
        values.setProperty("fishSpeed", String.valueOf(now.fishSpeed));
        values.setProperty("voiceVolume", String.valueOf(now.voiceVolume));
        values.setProperty("sttProvider", now.sttProvider);
        values.setProperty("sttKey", now.sttKey);
        values.setProperty("sttModel", now.sttModel);
        values.setProperty("sttLanguage", now.sttLanguage);
        values.setProperty("voiceAlways", String.valueOf(now.voiceAlways));
        values.setProperty("micLevel", String.valueOf(now.micLevel));
        values.setProperty("micDevice", now.micDevice);
        values.setProperty("pushToTalk", String.valueOf(now.pushToTalk));
        values.setProperty("pttKey", now.pttKey);
        values.setProperty("menuKey", now.menuKey);
        values.setProperty("pranks", String.valueOf(now.pranks));
        values.setProperty("scriptedLines", String.valueOf(now.scriptedLines));
        values.setProperty("sleepNeedsDenchik", String.valueOf(now.sleepNeedsDenchik));

        ConfigBuilder builder = ConfigBuilder.create()
                .setParentScreen(parent)
                .setTitle(text("Дэнчик: настройки"))
                .setSavingRunnable(() -> AiConfig.save(values));
        ConfigEntryBuilder entries = builder.entryBuilder();

        ConfigCategory chat = builder.getOrCreateCategory(text("Нейросеть"));
        chat.addEntry(entries.startSelector(text("Сервис"), new String[] {"openrouter", "openai", "groq"}, now.provider)
                .setDefaultValue("openrouter")
                .setSaveConsumer(value -> values.setProperty("provider", value))
                .build());
        chat.addEntry(entries.startStrField(text("Ключ API"), now.apiKey)
                .setDefaultValue("")
                .setTooltip(text("Ключ OpenRouter или OpenAI. Без ключа Дэнчик говорит только готовыми репликами."))
                .setSaveConsumer(value -> values.setProperty("apiKey", value.trim()))
                .build());
        chat.addEntry(entries.startStrField(text("Ключ Groq"), now.groqKey)
                .setDefaultValue("")
                .setTooltip(text("Ключ с console.groq.com/keys, работает при сервисе groq. Пусто: берётся общий ключ API."))
                .setSaveConsumer(value -> values.setProperty("groqKey", value.trim()))
                .build());
        chat.addEntry(entries.startStrField(text("Модель"), now.model)
                .setDefaultValue("openai/gpt-4o-mini")
                .setTooltip(text("OpenRouter: openai/gpt-4o-mini. OpenAI: gpt-4o-mini. Groq: llama-3.3-70b-versatile (если оставить openai/…, подставится она)."))
                .setSaveConsumer(value -> values.setProperty("model", value.trim()))
                .build());
        chat.addEntry(entries.startStrField(text("Свой адрес API"), now.baseUrl)
                .setDefaultValue("")
                .setTooltip(text("Нужен только для своего сервера. Обычно пусто."))
                .setSaveConsumer(value -> values.setProperty("baseUrl", value.trim()))
                .build());
        chat.addEntry(entries.startDoubleField(text("Температура"), now.temperature)
                .setDefaultValue(0.8).setMin(0).setMax(2)
                .setTooltip(text("Чем выше, тем неожиданнее ответы."))
                .setSaveConsumer(value -> values.setProperty("temperature", String.valueOf(value)))
                .build());
        chat.addEntry(entries.startIntSlider(text("Длина ответа (токены)"), now.maxTokens, 20, 400)
                .setDefaultValue(120)
                .setSaveConsumer(value -> values.setProperty("maxTokens", String.valueOf(value)))
                .build());
        chat.addEntry(entries.startIntSlider(text("Пауза между ответами (сек)"), now.cooldownSeconds, 0, 60)
                .setDefaultValue(4)
                .setSaveConsumer(value -> values.setProperty("cooldown", String.valueOf(value)))
                .build());
        chat.addEntry(entries.startBooleanToggle(text("Оживлять готовые реплики"), now.ambient)
                .setDefaultValue(true)
                .setTooltip(text("Нейросеть пересказывает и обычные реплики, не чаще раза в 30 секунд."))
                .setSaveConsumer(value -> values.setProperty("ambient", String.valueOf(value)))
                .build());

        ConfigCategory voice = builder.getOrCreateCategory(text("Голос (Fish Audio)"));
        voice.addEntry(entries.startStrField(text("Ключ Fish Audio"), now.fishKey)
                .setDefaultValue("")
                .setTooltip(text("Ключ API с fish.audio. Без него голос не используется."))
                .setSaveConsumer(value -> values.setProperty("fishKey", value.trim()))
                .build());
        voice.addEntry(entries.startStrField(text("ID голоса"), now.fishVoice)
                .setDefaultValue("")
                .setTooltip(text("reference_id голоса из библиотеки Fish Audio."))
                .setSaveConsumer(value -> values.setProperty("fishVoice", value.trim()))
                .build());
        voice.addEntry(entries.startStrField(text("Модель Fish Audio"), now.fishModel)
                .setDefaultValue("")
                .setTooltip(text("Пусто = по умолчанию. Для бесплатного тарифа: s3-pro-free."))
                .setSaveConsumer(value -> values.setProperty("fishModel", value.trim()))
                .build());
        voice.addEntry(entries.startDoubleField(text("Скорость речи"), now.fishSpeed)
                .setDefaultValue(1.0).setMin(0.5).setMax(2.0)
                .setSaveConsumer(value -> values.setProperty("fishSpeed", String.valueOf(value)))
                .build());
        voice.addEntry(entries.startDoubleField(text("Громкость голоса"), now.voiceVolume)
                .setDefaultValue(1.0).setMin(0).setMax(2.0)
                .setSaveConsumer(value -> values.setProperty("voiceVolume", String.valueOf(value)))
                .build());

        ConfigCategory mic = builder.getOrCreateCategory(text("Голосовой ввод"));
        mic.addEntry(entries.startSelector(text("Распознавание речи"), new String[] {"fish", "openai", "groq"}, now.sttProvider)
                .setDefaultValue("fish")
                .setTooltip(text("fish: ключ Fish Audio. openai: Whisper, ключ OpenAI. groq: Whisper на Groq, ключ Groq."))
                .setSaveConsumer(value -> values.setProperty("sttProvider", value))
                .build());
        mic.addEntry(entries.startStrField(text("Свой ключ распознавания"), now.sttKey)
                .setDefaultValue("")
                .setTooltip(text("Пусто: берётся ключ Fish Audio (или ключ OpenAI для Whisper)."))
                .setSaveConsumer(value -> values.setProperty("sttKey", value.trim()))
                .build());
        mic.addEntry(entries.startStrField(text("Модель распознавания"), now.sttModel)
                .setDefaultValue("")
                .setTooltip(text("Пусто: transcribe-2-pro для fish, whisper-1 для openai."))
                .setSaveConsumer(value -> values.setProperty("sttModel", value.trim()))
                .build());
        mic.addEntry(entries.startStrField(text("Язык речи"), now.sttLanguage)
                .setDefaultValue("ru")
                .setTooltip(text("Двухбуквенный код языка: ru, en и так далее."))
                .setSaveConsumer(value -> values.setProperty("sttLanguage", value.trim()))
                .build());
        mic.addEntry(entries.startBooleanToggle(text("Слушать постоянно"), now.voiceAlways)
                .setDefaultValue(false)
                .setTooltip(text("Микрофон всегда включён, Дэнчик отвечает, когда вы назвали его по имени. "
                        + "Всё, что вы говорите, отправляется на распознавание."))
                .setSaveConsumer(value -> values.setProperty("voiceAlways", String.valueOf(value)))
                .build());
        java.util.List<String> found = Mic.devices();
        String automatic = "По умолчанию (системный)";
        java.util.List<String> choices = new java.util.ArrayList<>();
        choices.add(automatic);
        choices.addAll(found);
        String current = automatic;
        for (String device : found) {
            if (!now.micDevice.isEmpty() && device.toLowerCase().contains(now.micDevice.toLowerCase())) {
                current = device;
                break;
            }
        }
        if (!now.micDevice.isEmpty() && current.equals(automatic)) {
            choices.add(now.micDevice); // сохранённого устройства сейчас нет в списке, оставляем как есть
            current = now.micDevice;
        }
        mic.addEntry(entries.startSelector(text("Устройство микрофона"), choices.toArray(new String[0]), current)
                .setDefaultValue(automatic)
                .setTooltip(text("Какой микрофон слушает Дэнчик. Кликайте по значению, чтобы листать список. "
                        + "Живую шкалу громкости смотрите в меню заданий -> «Настроить микрофон»."))
                .setSaveConsumer(value -> values.setProperty("micDevice", value.equals(automatic) ? "" : value))
                .build());
        mic.addEntry(entries.startBooleanToggle(text("Push-to-talk"), now.pushToTalk)
                .setDefaultValue(false)
                .setTooltip(text("Говорите, пока зажата клавиша; отпустили: фраза отправлена Дэнчику. "
                        + "Работает вместо «Слушать постоянно», когда нет открытых меню и чата."))
                .setSaveConsumer(value -> values.setProperty("pushToTalk", String.valueOf(value)))
                .build());
        mic.addEntry(entries.startStrField(text("Клавиша меню просьб"), now.menuKey)
                .setDefaultValue("G")
                .setTooltip(text("Открывает меню просьб Дэнчику: иди сюда, защити, добудь… "
                        + "Названия те же, что у клавиши push-to-talk."))
                .setSaveConsumer(value -> values.setProperty("menuKey", value.trim()))
                .build());
        mic.addEntry(entries.startStrField(text("Клавиша push-to-talk"), now.pttKey)
                .setDefaultValue("V")
                .setTooltip(text("Буква или цифра (V), F1-F12, LEFT_ALT, RIGHT_ALT, LEFT_CONTROL, CAPS_LOCK, "
                        + "GRAVE_ACCENT, MOUSE4, MOUSE5, MIDDLE."))
                .setSaveConsumer(value -> values.setProperty("pttKey", value.trim()))
                .build());
        mic.addEntry(entries.startIntSlider(text("Порог громкости микрофона"), now.micLevel, 100, 4000)
                .setDefaultValue(700)
                .setTooltip(text("Меньше: чувствительнее. Если ловит шум, поднимите, если не слышит вас, опустите."))
                .setSaveConsumer(value -> values.setProperty("micLevel", String.valueOf(value)))
                .build());

        ConfigCategory behavior = builder.getOrCreateCategory(text("Поведение"));
        behavior.addEntry(entries.startBooleanToggle(text("Готовые реплики"), now.scriptedLines)
                .setDefaultValue(true)
                .setTooltip(text("Выключено: Дэнчик говорит только словами нейросети, а без неё молчит. "
                        + "Готовая реплика тогда служит подсказкой."))
                .setSaveConsumer(value -> values.setProperty("scriptedLines", String.valueOf(value)))
                .build());
        behavior.addEntry(entries.startBooleanToggle(text("Шутки над пропастью"), now.pranks)
                .setDefaultValue(true)
                .setTooltip(text("Дэнчик иногда подталкивает игрока на краю обрыва."))
                .setSaveConsumer(value -> values.setProperty("pranks", String.valueOf(value)))
                .build());
        behavior.addEntry(entries.startBooleanToggle(text("Сон только с Дэнчиком"), now.sleepNeedsDenchik)
                .setDefaultValue(true)
                .setTooltip(text("Спать можно, только если Дэнчик рядом и есть вторая кровать для него."))
                .setSaveConsumer(value -> values.setProperty("sleepNeedsDenchik", String.valueOf(value)))
                .build());
        return builder.build();
    }
}
