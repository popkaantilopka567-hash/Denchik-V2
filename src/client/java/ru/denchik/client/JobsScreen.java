package ru.denchik.client;

import java.util.Map;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import ru.denchik.JobPayload;
import ru.denchik.MiningJob;

/** Меню заданий: выберите ресурс и количество, Дэнчик пойдёт добывать. */
final class JobsScreen extends Screen {
    private static int amountIndex = 1;
    private Button amountButton;

    JobsScreen() {
        super(Component.literal("Что добыть?"));
    }

    @Override
    protected void init() {
        int columns = 3;
        int cellWidth = 100;
        int gap = 6;
        int left = (width - (columns * cellWidth + (columns - 1) * gap)) / 2;
        int rows = (MiningJob.LABELS.size() + columns - 1) / columns;
        int top = Math.max(20, (height - (rows * 24 + 70)) / 2);

        StringWidget title = new StringWidget(Component.literal("Что добыть Дэнчику?"), font);
        title.setWidth(width);
        title.setPosition(0, top - 14);
        addRenderableWidget(title);

        int i = 0;
        for (Map.Entry<String, String> entry : MiningJob.LABELS.entrySet()) {
            String id = entry.getKey();
            int x = left + (i % columns) * (cellWidth + gap);
            int y = top + (i / columns) * 24;
            addRenderableWidget(Button.builder(Component.literal(entry.getValue()), button -> {
                ClientPlayNetworking.send(new JobPayload(id, MiningJob.AMOUNTS[amountIndex]));
                onClose();
            }).bounds(x, y, cellWidth, 20).build());
            i++;
        }
        int y = top + rows * 24 + 6;
        amountButton = Button.builder(amountText(), button -> {
            amountIndex = (amountIndex + 1) % MiningJob.AMOUNTS.length;
            button.setMessage(amountText());
        }).bounds(left, y, columns * cellWidth + (columns - 1) * gap, 20).build();
        addRenderableWidget(amountButton);
        int half = (columns * cellWidth + (columns - 1) * gap - gap) / 2;
        addRenderableWidget(Button.builder(Component.literal("Отменить задание"), button -> {
            ClientPlayNetworking.send(new JobPayload("cancel", 0));
            onClose();
        }).bounds(left, y + 24, half, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Закрыть"), button -> onClose())
                .bounds(left + half + gap, y + 24, half, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Поставить блоки туда, куда смотрите"), button -> {
            ClientPlayNetworking.send(new JobPayload("place", Math.min(MiningJob.AMOUNTS[amountIndex], 16)));
            onClose();
        }).bounds(left, y + 48, columns * cellWidth + (columns - 1) * gap, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Сказать голосом"), button -> {
            onClose();
            Mic.listenOnce();
        }).bounds(left, y + 72, columns * cellWidth + (columns - 1) * gap, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Настроить микрофон"),
                button -> minecraft.gui.setScreen(new MicScreen(this)))
                .bounds(left, y + 96, columns * cellWidth + (columns - 1) * gap, 20).build());
    }

    private static Component amountText() {
        return Component.literal("Сколько блоков: " + MiningJob.AMOUNTS[amountIndex] + " (нажмите, чтобы сменить)");
    }
}
