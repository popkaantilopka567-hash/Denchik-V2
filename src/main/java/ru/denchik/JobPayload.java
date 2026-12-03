package ru.denchik;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** Клиент -> сервер: что добыть и сколько блоков. Ресурс "cancel" отменяет задание. */
public record JobPayload(String resource, int amount) implements CustomPacketPayload {
    public static final CustomPacketPayload.Type<JobPayload> TYPE =
            new CustomPacketPayload.Type<>(DenchikMod.id("job"));
    public static final StreamCodec<RegistryFriendlyByteBuf, JobPayload> CODEC =
            StreamCodec.composite(ByteBufCodecs.STRING_UTF8, JobPayload::resource,
                    ByteBufCodecs.VAR_INT, JobPayload::amount, JobPayload::new);

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
