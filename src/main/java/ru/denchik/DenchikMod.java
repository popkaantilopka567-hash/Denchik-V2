package ru.denchik;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.entity.event.v1.EntitySleepEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.fabric.api.object.builder.v1.entity.FabricDefaultAttributeRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class DenchikMod implements ModInitializer {
    public static final String ID = "denchik";
    public static final Logger LOG = LoggerFactory.getLogger(ID);
    public static EntityType<DenchikEntity> DENCHIK;

    private static Companion companion;

    public static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath(ID, path);
    }

    @Override
    public void onInitialize() {
        ResourceKey<EntityType<?>> key = ResourceKey.create(Registries.ENTITY_TYPE, id("denchik"));
        DENCHIK = Registry.register(BuiltInRegistries.ENTITY_TYPE, key,
                EntityType.Builder.<DenchikEntity>of(DenchikEntity::new, MobCategory.MISC)
                        .sized(0.6f, 1.8f)
                        .eyeHeight(1.62f)
                        .clientTrackingRange(10)
                        .noSave() // тело создаёт Companion, поэтому дубликатов не бывает
                        .build(key));
        FabricDefaultAttributeRegistry.register(DENCHIK, DenchikEntity.createDenchikAttributes());
        PayloadTypeRegistry.clientboundPlay().register(SayPayload.TYPE, SayPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(OpenJobsPayload.TYPE, OpenJobsPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(ListenPayload.TYPE, ListenPayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(JobPayload.TYPE, JobPayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(VoicePayload.TYPE, VoicePayload.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(VoicePayload.TYPE, (payload, context) -> {
            if (companion != null) companion.onChat(context.player(), payload.text(), payload.direct());
        });
        ServerPlayNetworking.registerGlobalReceiver(JobPayload.TYPE, (payload, context) -> {
            if (companion != null) companion.onJobRequest(context.player(), payload.resource(), payload.amount());
        });

        // Сообщения игроков в чате: Дэнчик отвечает, если к нему обратились по имени или разговор уже идёт.
        net.fabricmc.fabric.api.message.v1.ServerMessageEvents.CHAT_MESSAGE.register((message, sender, params) -> {
            if (companion != null) companion.onChat(sender, message.signedContent(), false);
        });

        net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback.EVENT.register((dispatcher, access, environment) -> {
            for (String word : new String[] {"слушай", "listen"}) {
                dispatcher.register(net.minecraft.commands.Commands.literal("denchik")
                        .then(net.minecraft.commands.Commands.literal(word).executes(context -> {
                            net.minecraft.server.level.ServerPlayer player = context.getSource().getPlayerOrException();
                            if (!ServerPlayNetworking.canSend(player, ListenPayload.TYPE)) return 0;
                            ServerPlayNetworking.send(player, new ListenPayload());
                            return 1;
                        })));
            }
            for (String word : new String[] {"помириться", "reconcile"}) {
                dispatcher.register(net.minecraft.commands.Commands.literal("denchik")
                        .then(net.minecraft.commands.Commands.literal(word).executes(context -> {
                            net.minecraft.server.level.ServerPlayer player = context.getSource().getPlayerOrException();
                            if (companion == null) return 0;
                            net.minecraft.network.chat.Component answer = companion.reconcile(player);
                            context.getSource().sendSuccess(() -> answer, false);
                            return 1;
                        })));
            }
            for (String word : new String[] {"вернись", "return"}) {
                dispatcher.register(net.minecraft.commands.Commands.literal("denchik")
                        .then(net.minecraft.commands.Commands.literal(word).executes(context -> {
                            net.minecraft.server.level.ServerPlayer player = context.getSource().getPlayerOrException();
                            if (companion == null) return 0;
                            net.minecraft.network.chat.Component answer = companion.recall(player);
                            context.getSource().sendSuccess(() -> answer, false);
                            return 1;
                        })));
            }
        });

        // До загрузки миров, чтобы не пропустить события о появлении сущностей.
        ServerLifecycleEvents.SERVER_STARTING.register(server -> companion = new Companion(server));
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            if (companion != null) companion.shutdown();
            companion = null;
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (companion != null) companion.tick();
        });
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            if (companion != null) companion.onJoin(handler.player.getUUID());
        });
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) ->
                companion == null || companion.allowDamage(entity, source));
        ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, base, taken, blocked) -> {
            if (companion != null && taken > 0) companion.afterDamage(entity, source);
        });
        ServerLivingEntityEvents.ALLOW_DEATH.register((entity, source, amount) ->
                companion == null || companion.allowDeath(entity, source));
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            if (companion != null) companion.afterDeath(entity, source);
        });
        PlayerBlockBreakEvents.AFTER.register((level, player, pos, state, blockEntity) -> {
            if (companion != null && player instanceof ServerPlayer serverPlayer) {
                companion.onBlockBroken(serverPlayer, pos, state);
            }
        });
        ServerEntityEvents.ENTITY_LOAD.register((entity, level) -> {
            if (companion != null) companion.onEntityLoad(entity);
        });
        ServerEntityEvents.ENTITY_UNLOAD.register((entity, level) -> {
            if (companion != null) companion.onEntityUnload(entity);
        });
        AttackEntityCallback.EVENT.register((player, level, hand, entity, hit) -> {
            if (companion != null && player instanceof ServerPlayer serverPlayer && !player.isSpectator()) {
                companion.onPlayerAttack(serverPlayer, entity);
            }
            return InteractionResult.PASS;
        });
        UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            if (companion != null && player instanceof ServerPlayer serverPlayer && !player.isSpectator()) {
                companion.onPlayerUseBlock(serverPlayer, hit.getBlockPos(), player.getItemInHand(hand));
            }
            return InteractionResult.PASS;
        });
        EntitySleepEvents.START_SLEEPING.register((entity, pos) -> {
            if (!(entity instanceof ServerPlayer player)) return;
            if (companion != null && !companion.allowSleep(player, pos)) {
                player.stopSleepInBed(true, true);
                return;
            }
            if (companion != null) companion.onPlayerSleep(player);
        });
        UseEntityCallback.EVENT.register((player, level, hand, entity, hit) -> {
            if (!(entity instanceof DenchikEntity) || hand != InteractionHand.MAIN_HAND || player.isSpectator()) {
                return InteractionResult.PASS;
            }
            if (companion != null && player instanceof ServerPlayer serverPlayer) {
                companion.interact(serverPlayer, (DenchikEntity) entity);
            }
            return InteractionResult.SUCCESS;
        });
    }
}
