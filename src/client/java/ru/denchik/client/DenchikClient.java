package ru.denchik.client;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.renderer.entity.EntityRenderers;
import ru.denchik.DenchikMod;
import ru.denchik.SayPayload;

public class DenchikClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        EntityRenderers.register(DenchikMod.DENCHIK, DenchikRenderer::new);
        ClientPlayNetworking.registerGlobalReceiver(SayPayload.TYPE,
                (payload, context) -> context.client().execute(() -> Subtitles.show(payload.text(), payload.sound())));
        HudElementRegistry.attachElementBefore(VanillaHudElements.CHAT, DenchikMod.id("subtitles"),
                Subtitles::extract);
    }
}
