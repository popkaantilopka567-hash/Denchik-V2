package ru.denchik.client;

import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;

/**
 * Собственные анимации Дэнчика поверх обычной модели игрока.
 * Углы в радианах, смещения в пикселях модели. У правой руки положительный zRot отводит её в сторону.
 */
public class DenchikModel extends PlayerModel {
    public DenchikModel(ModelPart root, boolean slim) {
        super(root, slim);
    }

    @Override
    public void setupAnim(AvatarRenderState state) {
        super.setupAnim(state);
        if (!(state instanceof DenchikRenderState s) || s.deathTime > 0) return;
        float t = s.ageInTicks;
        float still = Math.max(0, 1 - s.walkAnimationSpeed * 3);

        // Дыхание и переминание на месте.
        // Амплитуды подобраны так, чтобы покачивание было заметно, но не раздражало.
        head.zRot += sin(t * 0.035f) * 0.06f * still;
        head.xRot += sin(t * 0.05f + 1) * 0.04f * still;
        rightArm.zRot += (sin(t * 0.09f) * 0.07f + 0.06f) * still;
        leftArm.zRot -= (sin(t * 0.09f) * 0.07f + 0.06f) * still;
        rightArm.xRot += sin(t * 0.07f) * 0.06f * still;
        leftArm.xRot -= sin(t * 0.07f) * 0.06f * still;
        body.zRot += sin(t * 0.03f) * 0.03f * still;
        body.yRot += sin(t * 0.025f) * 0.05f * still;

        if (s.run > 0) run(s);
        if (s.air > 0) air(s);
        if (s.sit > 0) sit(s);
        gesture(s);
    }

    /** Бег: корпус наклонён вперёд, руки работают сильнее. */
    private void run(DenchikRenderState s) {
        float w = s.run;
        lean(0.28f * w);
        float swing = cos(s.walkAnimationPos * 0.6662f);
        rightArm.xRot = mix(rightArm.xRot, -swing * 1.35f - 0.15f, w);
        leftArm.xRot = mix(leftArm.xRot, swing * 1.35f - 0.15f, w);
        rightArm.zRot += 0.12f * w;
        leftArm.zRot -= 0.12f * w;
        body.yRot += swing * 0.1f * w;
    }

    /** Прыжок и падение. */
    private void air(DenchikRenderState s) {
        float w = s.air;
        float flail = s.rising ? 0 : sin(s.ageInTicks * 0.9f) * 0.25f;
        rightArm.zRot = mix(rightArm.zRot, (s.rising ? 0.45f : 1.2f) + flail, w);
        leftArm.zRot = mix(leftArm.zRot, -(s.rising ? 0.45f : 1.2f) + flail, w);
        rightLeg.xRot = mix(rightLeg.xRot, s.rising ? -0.7f : -0.25f, w);
        leftLeg.xRot = mix(leftLeg.xRot, s.rising ? 0.35f : 0.25f, w);
    }

    /** Сидит на земле, вытянув ноги, и опирается на руки. */
    private void sit(DenchikRenderState s) {
        float w = s.sit;
        for (ModelPart part : new ModelPart[]{head, body, rightArm, leftArm, rightLeg, leftLeg}) {
            part.y += 10 * w;
        }
        rightLeg.xRot = mix(rightLeg.xRot, -1.5f, w);
        leftLeg.xRot = mix(leftLeg.xRot, -1.5f, w);
        rightLeg.yRot = mix(rightLeg.yRot, 0.18f, w);
        leftLeg.yRot = mix(leftLeg.yRot, -0.18f, w);
        rightArm.xRot = mix(rightArm.xRot, 0.4f, w);
        leftArm.xRot = mix(leftArm.xRot, 0.4f, w);
    }

    private void gesture(DenchikRenderState s) {
        int length = s.gesture.duration;
        float t = s.gestureTime;
        if (length == 0 || t < 0 || t >= length) return;
        // Плавный вход и выход.
        float w = Math.min(1, Math.min(t, length - t) / 6.0f);
        switch (s.gesture) {
            case WAVE -> arm(rightArm, w, -2.9f, 0, 0.35f + sin(t * 0.7f) * 0.35f);
            case NOD -> head.xRot += sin(t * 0.55f) * 0.32f * w;
            case SHAKE -> head.yRot += sin(t * 0.6f) * 0.5f * w;
            case CHEER -> {
                float pump = sin(t * 0.8f) * 0.25f;
                arm(rightArm, w, -2.8f + pump, 0, 0.35f);
                arm(leftArm, w, -2.8f + pump, 0, -0.35f);
                head.xRot -= 0.2f * w;
            }
            case FACEPALM -> {
                arm(rightArm, w, -2.1f, -0.65f, 0);
                head.xRot = mix(head.xRot, 0.4f, w);
                head.yRot += sin(t * 0.25f) * 0.15f * w;
            }
            case SCARED -> {
                float shiver = sin(t * 2.6f) * 0.08f;
                arm(rightArm, w, -2.5f + shiver, -0.4f, 0);
                arm(leftArm, w, -2.5f - shiver, 0.4f, 0);
                head.xRot = mix(head.xRot, 0.35f, w);
                lean(0.18f * w);
            }
            case ANGRY -> {
                float shake = sin(t * 1.4f) * 0.3f;
                arm(rightArm, w, -1.7f + shake, -0.2f, 0.15f);
                head.xRot += 0.18f * w;
                head.zRot += sin(t * 1.4f) * 0.07f * w;
            }
            case SHRUG -> {
                arm(rightArm, w, -0.45f, 0, 0.75f);
                arm(leftArm, w, -0.45f, 0, -0.75f);
                head.zRot += 0.22f * w;
            }
            case POINT -> {
                // Тычет рукой туда, куда смотрит.
                arm(rightArm, w, -1.55f + head.xRot, head.yRot, 0);
            }
            case SCRATCH -> {
                arm(rightArm, w, -2.75f + sin(t * 1.6f) * 0.12f, -0.15f, 0.45f);
                head.zRot -= 0.15f * w;
            }
            case STRETCH -> {
                arm(rightArm, w, -3.05f, 0, 0.2f);
                arm(leftArm, w, -3.05f, 0, -0.2f);
                head.xRot = mix(head.xRot, -0.5f, w);
                lean(-0.12f * w);
            }
            case LOOK_HAND -> {
                arm(rightArm, w, -1.25f, -0.45f, 0);
                head.xRot = mix(head.xRot, 0.45f, w);
                head.yRot = mix(head.yRot, -0.3f + sin(t * 0.2f) * 0.08f, w);
            }
            case TAP_FOOT -> {
                // Нетерпеливо постукивает ногой, рука на поясе.
                rightLeg.xRot += Math.max(0, sin(t * 0.9f)) * -0.45f * w;
                arm(leftArm, w, -0.3f, 0, -0.5f);
                head.yRot += sin(t * 0.08f) * 0.3f * w;
            }
            case SWAY -> {
                // Переминается с ноги на ногу, руки болтаются.
                float rock = sin(t * 0.18f);
                body.zRot += rock * 0.1f * w;
                head.zRot -= rock * 0.07f * w;
                rightArm.zRot += (0.12f + rock * 0.12f) * w;
                leftArm.zRot -= (0.12f - rock * 0.12f) * w;
                rightLeg.zRot += rock * 0.06f * w;
                leftLeg.zRot += rock * 0.06f * w;
            }
            case PETTED -> {
                // Жмурится и тянется к руке: голова на бок, руки подняты, подпрыгивает.
                float joy = sin(t * 0.7f);
                head.zRot += (0.32f + joy * 0.08f) * w;
                head.xRot += 0.15f * w;
                arm(rightArm, w, -0.5f + joy * 0.12f, 0, 0.55f + joy * 0.12f);
                arm(leftArm, w, -0.5f - joy * 0.12f, 0, -0.55f - joy * 0.12f);
                float hop = Math.abs(sin(t * 0.35f)) * 1.5f * w;
                for (ModelPart part : new ModelPart[]{head, body, rightArm, leftArm}) part.y -= hop;
            }
            case NONE -> {
            }
        }
    }

    /** Наклоняет верх тела так, чтобы корпус не отрывался от ног. */
    private void lean(float angle) {
        float forward = 12 * sin(angle);
        float down = 12 * (1 - cos(angle));
        body.xRot += angle;
        for (ModelPart part : new ModelPart[]{head, body, rightArm, leftArm}) {
            part.z -= forward;
            part.y += down;
        }
    }

    private static void arm(ModelPart arm, float weight, float x, float y, float z) {
        arm.xRot = mix(arm.xRot, x, weight);
        arm.yRot = mix(arm.yRot, y, weight);
        arm.zRot = mix(arm.zRot, z, weight);
    }

    private static float mix(float from, float to, float weight) {
        return from + (to - from) * weight;
    }

    private static float sin(float v) {
        return (float) Math.sin(v);
    }

    private static float cos(float v) {
        return (float) Math.cos(v);
    }
}
