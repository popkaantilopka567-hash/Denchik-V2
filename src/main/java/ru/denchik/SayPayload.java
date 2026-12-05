package ru.denchik;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/**
 * Сервер -> клиент: показать готовую реплику субтитрами и проиграть звук.
 * sound — пусто для обычного голоса, иначе {@link #SCREAM} или {@link #DEATH}.
 */
public record SayPayload(String text, String sound) implements CustomPacketPayload {
    public static final String SCREAM = "scream";
    public static final String DEATH = "death";
    /** Фраза от нейросети: озвучивается через Fish Audio, если она настроена. */
    public static final String AI = "ai";
    public static final CustomPacketPayload.Type<SayPayload> TYPE =
            new CustomPacketPayload.Type<>(DenchikMod.id("say"));
    public static final StreamCodec<RegistryFriendlyByteBuf, SayPayload> CODEC =
            StreamCodec.composite(ByteBufCodecs.STRING_UTF8, SayPayload::text,
                    ByteBufCodecs.STRING_UTF8, SayPayload::sound, SayPayload::new);

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
