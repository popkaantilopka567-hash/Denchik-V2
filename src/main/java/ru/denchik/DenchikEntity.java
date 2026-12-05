package ru.denchik;

import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.ai.goal.OpenDoorGoal;
import net.minecraft.world.entity.ai.control.MoveControl;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/** Тело Дэнчика. Всё поведение задаёт Companion по решениям мозга. */
public class DenchikEntity extends PathfinderMob {
    /** Номер запуска * 32 + жест: так один и тот же жест можно повторить. */
    private static final EntityDataAccessor<Integer> GESTURE =
            SynchedEntityData.defineId(DenchikEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Boolean> SITTING =
            SynchedEntityData.defineId(DenchikEntity.class, EntityDataSerializers.BOOLEAN);

    private int gestureCount;
    private long gestureEnds;

    // Только для клиента: плавность анимаций.
    public int seenGesture;
    public float gestureStart;
    public float lastAge;
    public float runBlend;
    public float airBlend;
    public float sitBlend;

    /** Куда на самом деле держит путь (срезает углы, как игрок), и с какой скоростью; null: идёт как задумал навигатор. */
    public Vec3 steer;
    public double steerSpeed = 1.0;

    public DenchikEntity(EntityType<? extends DenchikEntity> type, Level level) {
        super(type, level);
        this.moveControl = new SteerControl(this);
    }

    /**
     * Навигатор мобов ведёт строго от узла к узлу, из-за чего ходьба выглядит «моб-ской». Этот контроль
     * подменяет цель на точку дальше по пути, чтобы он шёл по прямой, как игрок с зажатой W.
     */
    private static final class SteerControl extends MoveControl {
        private final DenchikEntity own;

        SteerControl(DenchikEntity own) {
            super(own);
            this.own = own;
        }

        @Override
        public void tick() {
            Vec3 point = own.steer;
            if (point != null) setWantedPosition(point.x, point.y, point.z, own.steerSpeed);
            super.tick();
        }
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(GESTURE, 0);
        builder.define(SITTING, false);
    }

    public void play(Gesture gesture) {
        gestureCount++;
        gestureEnds = tickCount + gesture.duration;
        entityData.set(GESTURE, gestureCount * 32 + gesture.ordinal());
    }

    public boolean gesturing() {
        return tickCount < gestureEnds;
    }

    public int gestureData() {
        return entityData.get(GESTURE);
    }

    public boolean sitting() {
        return entityData.get(SITTING);
    }

    public void setSitting(boolean sitting) {
        entityData.set(SITTING, sitting);
    }

    public static AttributeSupplier.Builder createDenchikAttributes() {
        return Mob.createMobAttributes()
                .add(Attributes.MAX_HEALTH, 20.0)
                .add(Attributes.MOVEMENT_SPEED, 0.3)
                .add(Attributes.ATTACK_DAMAGE, 2.0)
                .add(Attributes.ATTACK_KNOCKBACK, 1.0)
                .add(Attributes.FOLLOW_RANGE, 40.0);
    }

    @Override
    protected void registerGoals() {
        goalSelector.addGoal(0, new FloatGoal(this));
        goalSelector.addGoal(1, new OpenDoorGoal(this, true));
    }

    @Override
    public boolean removeWhenFarAway(double distanceToPlayer) {
        return false;
    }
}
