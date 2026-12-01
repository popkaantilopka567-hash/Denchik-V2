package ru.denchik.client;

import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.HumanoidMobRenderer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Pose;
import ru.denchik.DenchikEntity;

/** Стандартная модель игрока (широкие или тонкие руки). */
public class DenchikRenderer extends HumanoidMobRenderer<DenchikEntity, AvatarRenderState, PlayerModel> {
    private final Identifier texture;

    public DenchikRenderer(EntityRendererProvider.Context context) {
        this(context, Skin.detect());
    }

    private DenchikRenderer(EntityRendererProvider.Context context, Skin skin) {
        super(context, new PlayerModel(
                context.bakeLayer(skin.slim() ? ModelLayers.PLAYER_SLIM : ModelLayers.PLAYER), skin.slim()), 0.5f);
        this.texture = skin.texture();
    }

    @Override
    public AvatarRenderState createRenderState() {
        return new AvatarRenderState();
    }

    @Override
    public void extractRenderState(DenchikEntity entity, AvatarRenderState state, float partialTick) {
        super.extractRenderState(entity, state, partialTick);
        state.showHat = true;
        state.showJacket = true;
        state.showLeftSleeve = true;
        state.showRightSleeve = true;
        state.showLeftPants = true;
        state.showRightPants = true;
        // Нокаут: рисуется лежащим на земле.
        if (entity.getPose() == Pose.DYING) state.deathTime = 20.0f;
    }

    @Override
    public Identifier getTextureLocation(AvatarRenderState state) {
        return texture;
    }
}
