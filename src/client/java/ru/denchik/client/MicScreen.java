package ru.denchik.client;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import ru.denchik.ai.AiConfig;

/**
 * Настройка микрофона: выбор устройства, живой уровень громкости, порог и кнопка «Авто».
 * Пока экран открыт, обычное прослушивание на паузе.
 */
final class MicScreen extends Screen {
    private final Screen parent;
    private List<String> devices = new ArrayList<>();
    private StringWidget meter;
    private StringWidget hint;
    private Button deviceButton;
    private Button levelButton;

    MicScreen(Screen parent) {
        super(Component.literal("Микрофон"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        Mic.pause(true);
        Mic.monitor(true);
        devices = Mic.devices();
        int w = 240;
        int left = (width - w) / 2;
        int y = Math.max(20, height / 2 - 80);

        StringWidget title = new StringWidget(Component.literal("Настройка микрофона"), font);
        title.setWidth(width);
        title.setPosition(0, y - 16);
        addRenderableWidget(title);

        deviceButton = Button.builder(deviceText(), button -> {
            AiConfig config = AiConfig.get();
            int index = devices.indexOf(config.micDevice);
            // Список по кругу: «по умолчанию», затем каждое устройство.
            int next = index + 1;
            String chosen = next >= devices.size() ? "" : devices.get(next);
            AiConfig.update("micDevice", chosen);
            Mic.monitor(false);
            button.setMessage(deviceText());
            // Монитор закрывает прежнее устройство за долю секунды; потом открывается выбранное.
            new Thread(() -> {
                try {
                    Thread.sleep(250);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                Mic.monitor(true);
            }, "denchik-mic-switch").start();
        }).bounds(left, y, w, 20).build();
        addRenderableWidget(deviceButton);

        meter = new StringWidget(Component.literal(""), font);
        meter.setWidth(w);
        meter.setPosition(left, y + 30);
        addRenderableWidget(meter);

        levelButton = Button.builder(levelText(), button -> {}).bounds(left + 30, y + 48, w - 60, 20).build();
        levelButton.active = false;
        addRenderableWidget(levelButton);
        addRenderableWidget(Button.builder(Component.literal("-100"), button -> shift(-100))
                .bounds(left, y + 48, 28, 20).build());
        addRenderableWidget(Button.builder(Component.literal("+100"), button -> shift(100))
                .bounds(left + w - 28, y + 48, 28, 20).build());

        addRenderableWidget(Button.builder(Component.literal("Авто: скажите фразу и нажмите"), button -> {
            int suggested = Mic.suggestLevel();
            if (suggested < 0) {
                hint.setMessage(Component.literal("Речи не слышно. Скажите что-нибудь вслух и нажмите снова."));
                return;
            }
            AiConfig.update("micLevel", String.valueOf(suggested));
            levelButton.setMessage(levelText());
            hint.setMessage(Component.literal("Порог подобран: " + suggested));
        }).bounds(left, y + 74, w, 20).build());

        hint = new StringWidget(Component.literal("Говорите: шкала должна подниматься выше отметки порога."), font);
        hint.setWidth(width);
        hint.setPosition(0, y + 100);
        addRenderableWidget(hint);

        addRenderableWidget(Button.builder(Component.literal("Готово"), button -> onClose())
                .bounds(left, y + 118, w, 20).build());
    }

    private void shift(int delta) {
        int value = Math.max(100, Math.min(4000, AiConfig.get().micLevel + delta));
        AiConfig.update("micLevel", String.valueOf(value));
        levelButton.setMessage(levelText());
    }

    private Component deviceText() {
        String device = AiConfig.get().micDevice;
        String shown = device.isEmpty() ? "по умолчанию" : device;
        if (shown.length() > 28) shown = shown.substring(0, 28) + "...";
        return Component.literal("Микрофон: " + shown);
    }

    private static Component levelText() {
        return Component.literal("Порог: " + AiConfig.get().micLevel);
    }

    @Override
    public void tick() {
        if (meter == null) return;
        double level = Mic.liveLevel();
        if (level < 0) {
            meter.setMessage(Component.literal("Микрофон недоступен"));
            return;
        }
        int cells = 30;
        int filled = (int) Math.min(cells, Math.round(level / 4000.0 * cells * 2));
        int mark = (int) Math.min(cells - 1, Math.round(AiConfig.get().micLevel / 4000.0 * cells * 2));
        StringBuilder bar = new StringBuilder();
        for (int i = 0; i < cells; i++) {
            bar.append(i == mark ? '|' : i < filled ? '#' : '.');
        }
        meter.setMessage(Component.literal(bar + "  " + (int) level));
    }

    @Override
    public void removed() {
        Mic.monitor(false);
        Mic.pause(false);
    }

    @Override
    public void onClose() {
        minecraft.gui.setScreen(parent);
    }
}
