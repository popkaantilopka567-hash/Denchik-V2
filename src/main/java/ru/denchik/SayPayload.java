package ru.denchik;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** Сервер -> клиент: показать готовую реплику субтитрами. */
public record SayPayload(String text) implements CustomPacketPayload {
    public static final CustomPacketPayload.Type<SayPayload> TYPE =
            new CustomPacketPayload.Type<>(DenchikMod.id("say"));
    public static final StreamCodec<RegistryFriendlyByteBuf, SayPayload> CODEC =
            StreamCodec.composite(ByteBufCodecs.STRING_UTF8, SayPayload::text, SayPayload::new);

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
