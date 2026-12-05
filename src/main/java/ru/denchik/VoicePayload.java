package ru.denchik;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/**
 * Клиент -> сервер: распознанная речь игрока. direct — фраза сказана по кнопке или команде,
 * то есть Дэнчику, и называть его по имени не нужно.
 */
public record VoicePayload(String text, boolean direct) implements CustomPacketPayload {
    public static final CustomPacketPayload.Type<VoicePayload> TYPE =
            new CustomPacketPayload.Type<>(DenchikMod.id("voice_input"));
    public static final StreamCodec<RegistryFriendlyByteBuf, VoicePayload> CODEC =
            StreamCodec.composite(ByteBufCodecs.STRING_UTF8, VoicePayload::text,
                    ByteBufCodecs.BOOL, VoicePayload::direct, VoicePayload::new);

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
