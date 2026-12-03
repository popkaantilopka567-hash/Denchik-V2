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
import ru.denchik.SayPayload;

public class DenchikClient implements ClientModInitializer {
    private static boolean disclaimerShown;

    @Override
    public void onInitializeClient() {
        EntityRenderers.register(DenchikMod.DENCHIK, DenchikRenderer::new);
        ClientPlayNetworking.registerGlobalReceiver(SayPayload.TYPE,
                (payload, context) -> context.client().execute(() -> Subtitles.show(payload.text(), payload.sound())));
        ClientPlayNetworking.registerGlobalReceiver(OpenJobsPayload.TYPE,
                (payload, context) -> context.client().execute(() -> context.client().gui.setScreen(new JobsScreen())));
        // Дисклеймер при каждом запуске игры: показывается перед первым главным меню.
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (!disclaimerShown && client.gui.screen() instanceof TitleScreen title) {
                disclaimerShown = true;
                DisclaimerScreen.open(client, title);
            }
        });
        HudElementRegistry.attachElementBefore(VanillaHudElements.CHAT, DenchikMod.id("subtitles"),
                Subtitles::extract);
    }
}
