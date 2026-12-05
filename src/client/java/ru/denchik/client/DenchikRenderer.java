package ru.denchik.client;

import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.core.ClientAsset;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.HumanoidMobRenderer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.PlayerModelType;
import net.minecraft.world.entity.player.PlayerSkin;
import ru.denchik.DenchikEntity;
import ru.denchik.Gesture;

/** Стандартная модель игрока (широкие или тонкие руки). */
public class DenchikRenderer extends HumanoidMobRenderer<DenchikEntity, AvatarRenderState, PlayerModel> {
    private final Identifier texture;
    private final PlayerSkin playerSkin;

    public DenchikRenderer(EntityRendererProvider.Context context) {
        this(context, Skin.detect());
    }

    private DenchikRenderer(EntityRendererProvider.Context context, Skin skin) {
        super(context, new DenchikModel(
                context.bakeLayer(skin.slim() ? ModelLayers.PLAYER_SLIM : ModelLayers.PLAYER), skin.slim()), 0.5f);
        this.texture = skin.texture();
        // Без этого модель игрока берёт скин по умолчанию (Steve с тонкими руками).
        this.playerSkin = new PlayerSkin(new ClientAsset.ResourceTexture(texture, texture), null, null,
                skin.slim() ? PlayerModelType.SLIM : PlayerModelType.WIDE, true);
        ArmorLayerHook.install(this, context);
    }

    @Override
    public AvatarRenderState createRenderState() {
        return new DenchikRenderState();
    }

    @Override
    public void extractRenderState(DenchikEntity entity, AvatarRenderState state, float partialTick) {
        super.extractRenderState(entity, state, partialTick);
        state.skin = playerSkin;
        if (state instanceof DenchikRenderState denchik) animate(entity, denchik, partialTick);
        state.showHat = true;
        state.showJacket = true;
        state.showLeftSleeve = true;
        state.showRightSleeve = true;
        state.showLeftPants = true;
        state.showRightPants = true;
        // Нокаут: рисуется лежащим на земле.
        if (entity.getPose() == Pose.DYING) state.deathTime = 20.0f;
    }

    private static void animate(DenchikEntity entity, DenchikRenderState state, float partialTick) {
        float age = state.ageInTicks;
        float passed = Math.max(0, Math.min(5, age - entity.lastAge));
        entity.lastAge = age;

        double vertical = entity.getY() - entity.yOld;
        boolean airborne = !entity.isInWater() && Math.abs(vertical) > 0.08;
        boolean running = entity.isSprinting() && state.walkAnimationSpeed > 0.2f;
        entity.runBlend = approach(entity.runBlend, running ? 1 : 0, passed / 5);
        entity.airBlend = approach(entity.airBlend, airborne ? 1 : 0, passed / 4);
        entity.sitBlend = approach(entity.sitBlend, entity.sitting() ? 1 : 0, passed / 8);
        state.run = entity.runBlend;
        state.air = entity.airBlend;
        state.sit = entity.sitBlend;
        state.rising = vertical > 0;

        int data = entity.gestureData();
        if (data != entity.seenGesture) {
            entity.seenGesture = data;
            entity.gestureStart = age;
        }
        int id = data % 32;
        state.gesture = id < Gesture.values().length ? Gesture.values()[id] : Gesture.NONE;
        state.gestureTime = age - entity.gestureStart;
    }

    private static float approach(float value, float target, float step) {
        return value < target ? Math.min(target, value + step) : Math.max(target, value - step);
    }

    @Override
    public Identifier getTextureLocation(AvatarRenderState state) {
        return texture;
    }
}
