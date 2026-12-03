package ru.denchik;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** Сервер -> клиент: открыть меню заданий для Дэнчика. */
public record OpenJobsPayload() implements CustomPacketPayload {
    public static final CustomPacketPayload.Type<OpenJobsPayload> TYPE =
            new CustomPacketPayload.Type<>(DenchikMod.id("open_jobs"));
    public static final StreamCodec<RegistryFriendlyByteBuf, OpenJobsPayload> CODEC =
            StreamCodec.unit(new OpenJobsPayload());

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
