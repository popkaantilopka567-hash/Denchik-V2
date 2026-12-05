package ru.denchik;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** Сервер -> клиент: включить микрофон на одну фразу (команда /denchik слушай). */
public record ListenPayload() implements CustomPacketPayload {
    public static final CustomPacketPayload.Type<ListenPayload> TYPE =
            new CustomPacketPayload.Type<>(DenchikMod.id("listen"));
    public static final StreamCodec<RegistryFriendlyByteBuf, ListenPayload> CODEC =
            StreamCodec.unit(new ListenPayload());

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
