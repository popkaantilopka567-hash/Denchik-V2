package ru.denchik.client;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.MultiLineTextWidget;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Красный дисклеймер при запуске игры. Кнопка «Я понял» появляется через 5 секунд и ведёт в меню. */
final class DisclaimerScreen extends Screen {
    private static final int WAIT_TICKS = 5 * 20;
    private static final String TEXT = "Данный мод не сделан мной, все скрипты писал Claude, можете считать что это его мод. "
            + "Мод на Дэнчика был СИЛЬНО вдохновлён модом на Борю "
            + "(создатель: Роберт До Нила на ютубе, t.me/DorogaDoNila телеграмм канал)";

    private final Screen next;
    private int ticks;
    private Button accept;
    private StringWidget countdown;

    DisclaimerScreen(Screen next) {
        super(Component.literal("Дисклеймер"));
        this.next = next;
    }

    @Override
    protected void init() {
        int boxWidth = Math.min(300, width - 40);
        int x = (width - boxWidth) / 2;

        StringWidget title = new StringWidget(
                Component.literal("ДИСКЛЕЙМЕР").withStyle(ChatFormatting.RED, ChatFormatting.BOLD), font);
        title.setWidth(boxWidth);
        title.setPosition(x, Math.max(20, height / 2 - 70));
        addRenderableWidget(title);

        MultiLineTextWidget body = new MultiLineTextWidget(
                Component.literal(TEXT).withStyle(ChatFormatting.RED), font);
        body.setMaxWidth(boxWidth);
        body.setCentered(true);
        body.setPosition(x, title.getY() + 20);
        addRenderableWidget(body);

        int below = body.getY() + body.getHeight() + 20;
        countdown = new StringWidget(Component.empty(), font);
        countdown.setWidth(boxWidth);
        countdown.setPosition(x, below + 6);
        addRenderableWidget(countdown);

        accept = Button.builder(Component.literal("Я понял"), button -> minecraft.gui.setScreen(next))
                .bounds(width / 2 - 75, below, 150, 20).build();
        accept.visible = ticks >= WAIT_TICKS;
        addRenderableWidget(accept);
        updateCountdown();
    }

    @Override
    public void tick() {
        super.tick();
        if (ticks < WAIT_TICKS) ticks++;
        if (accept != null) accept.visible = ticks >= WAIT_TICKS;
        updateCountdown();
    }

    private void updateCountdown() {
        if (countdown == null) return;
        int left = (WAIT_TICKS - ticks + 19) / 20;
        countdown.setMessage(ticks >= WAIT_TICKS ? Component.empty()
                : Component.literal("Кнопка появится через " + left + " с").withStyle(ChatFormatting.GRAY));
    }

    /** Пока не нажато «Я понял», закрыть окно нельзя. */
    @Override
    public boolean shouldCloseOnEsc() {
        return false;
    }

    static void open(Minecraft client, Screen title) {
        client.gui.setScreen(new DisclaimerScreen(title));
    }
}
