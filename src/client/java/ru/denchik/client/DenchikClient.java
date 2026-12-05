package ru.denchik.client;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.renderer.entity.EntityRenderers;
import ru.denchik.DenchikMod;
import ru.denchik.OpenJobsPayload;
import ru.denchik.ListenPayload;
import ru.denchik.SayPayload;

public class DenchikClient implements ClientModInitializer {
    private static boolean disclaimerShown;
    private static int voiceTick;
    private static boolean pttWasDown;
    private static boolean menuWasDown;

    @Override
    public void onInitializeClient() {
        EntityRenderers.register(DenchikMod.DENCHIK, DenchikRenderer::new);
        ClientPlayNetworking.registerGlobalReceiver(SayPayload.TYPE,
                (payload, context) -> context.client().execute(() -> Subtitles.show(payload.text(), payload.sound())));
        ClientPlayNetworking.registerGlobalReceiver(ListenPayload.TYPE,
                (payload, context) -> context.client().execute(Mic::listenOnce));
        ClientPlayNetworking.registerGlobalReceiver(OpenJobsPayload.TYPE,
                (payload, context) -> context.client().execute(() -> context.client().gui.setScreen(new RequestsScreen())));
        // Дисклеймер при каждом запуске игры: показывается перед первым главным меню.
        // Режим «слушать постоянно» следует настройке, которую можно менять в игре.
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            ru.denchik.ai.AiConfig config = ru.denchik.ai.AiConfig.get();
            // Push-to-talk: клавиша действует, только пока нет открытых меню и чата.
            boolean down = client.player != null && config.pushToTalk && client.gui.screen() == null
                    && PushToTalk.down(config.pttKey);
            boolean menuDown = client.player != null && client.gui.screen() == null && !config.menuKey.isEmpty()
                    && PushToTalk.down(config.menuKey);
            if (menuDown && !menuWasDown) client.gui.setScreen(new RequestsScreen());
            menuWasDown = menuDown;
            if (down && !pttWasDown) Mic.pttStart();
            if (!down && pttWasDown) Mic.pttStop();
            pttWasDown = down;
            if (client.player == null || ++voiceTick < 40) return;
            voiceTick = 0;
            if (config.voiceAlways || config.pushToTalk) Mic.warnIfNotReady(config);
            Mic.setAlways(config.voiceAlways && !config.pushToTalk);
        });
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (!disclaimerShown && client.gui.screen() instanceof TitleScreen title) {
                disclaimerShown = true;
                DisclaimerScreen.open(client, title);
            }
        });
        HudElementRegistry.attachElementBefore(VanillaHudElements.CHAT, DenchikMod.id("subtitles"),
                Subtitles::extract);
        HudElementRegistry.attachElementBefore(VanillaHudElements.CHAT, DenchikMod.id("mic_icon"),
                MicIcon::extract);
    }
}
