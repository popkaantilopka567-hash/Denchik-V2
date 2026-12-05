package ru.denchik.client;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import ru.denchik.JobPayload;

/** Меню просьб Дэнчику: одна кнопка на просьбу. Открывается клавишей меню или Shift + ПКМ киркой. */
final class RequestsScreen extends Screen {
    private record Entry(String label, String key, int amount) {
    }

    private static final Entry[] ENTRIES = {
            new Entry("Иди сюда", "come", 0),
            new Entry("Иди за мной", "follow", 0),
            new Entry("Стой здесь", "stay", 0),
            new Entry("Гуляй сам", "free", 0),
            new Entry("Защити меня (5 мин)", "guard", 5),
            new Entry("Собери вещи вокруг", "sweep", 0),
            new Entry("Добывай вместе со мной", "coop", 0),
            new Entry("Съешь еду", "eat", 0),
            new Entry("Надень броню и оружие", "equip", 0),
            new Entry("Поставь факел", "torch", 0),
            new Entry("Сядь", "sit", 0),
            new Entry("Встань", "stand", 0),
            new Entry("Убери вещи в сундук", "put", 0),
            new Entry("Отменить всё", "cancel", 0),
    };

    RequestsScreen() {
        super(Component.literal("Просьбы Дэнчику"));
    }

    @Override
    protected void init() {
        int columns = 2;
        int cellWidth = 140;
        int gap = 6;
        int total = columns * cellWidth + gap;
        int left = (width - total) / 2;
        int rows = (ENTRIES.length + 1 + columns - 1) / columns + 1;
        int top = Math.max(24, (height - rows * 24) / 2);

        StringWidget title = new StringWidget(Component.literal("Что попросить у Дэнчика?"), font);
        title.setWidth(width);
        title.setPosition(0, top - 16);
        addRenderableWidget(title);

        int i = 0;
        // Добыча ресурса: отдельное меню с выбором ресурса и количества.
        addRenderableWidget(Button.builder(Component.literal("Добудь ресурс…"),
                button -> minecraft.gui.setScreen(new JobsScreen())).bounds(left, top, total, 20).build());
        top += 24;
        for (Entry entry : ENTRIES) {
            int x = left + (i % columns) * (cellWidth + gap);
            int y = top + (i / columns) * 24;
            addRenderableWidget(Button.builder(Component.literal(entry.label()), button -> {
                ClientPlayNetworking.send(new JobPayload(entry.key(), entry.amount()));
                onClose();
            }).bounds(x, y, cellWidth, 20).build());
            i++;
        }
        int y = top + ((ENTRIES.length + columns - 1) / columns) * 24 + 4;
        addRenderableWidget(Button.builder(Component.literal("Сказать голосом"), button -> {
            onClose();
            Mic.listenOnce();
        }).bounds(left, y, cellWidth, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Закрыть"), button -> onClose())
                .bounds(left + cellWidth + gap, y, cellWidth, 20).build());
    }
}
