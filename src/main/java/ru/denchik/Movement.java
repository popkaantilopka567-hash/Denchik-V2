package ru.denchik;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.util.LandRandomPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.Vec3;

/** «Руки на клавиатуре и мыши»: походка, взгляд, прыжки и выход из застреваний. */
final class Movement {
    enum Gait {
        // Подобрано под скорости игрока: крадётся ~1.3, идёт ~4.3, бежит ~5.6 блока в секунду.
        SNEAK(0.58), WALK(1.05), SPRINT(0.92);

        final double speed;

        Gait(double speed) {
            this.speed = speed;
        }
    }

    private final DenchikEntity body;
    private long ticks;

    private Vec3 gazePoint;
    private Entity gazeEntity;
    private long gazeUntil;
    private long nextGlance;

    private Vec3 destination;
    private long lastPath;
    private Vec3 checkpoint;
    private int stuck;
    private long detourUntil;
    /** Плавный разгон: игрок не стартует сразу на полной скорости. */
    private double ease = 1.0;
    private long lastGo = -100;

    Movement(DenchikEntity body) {
        this.body = body;
        // Умеет открывать (и закрывать за собой) двери и не боится воды.
        body.getNavigation().setCanOpenDoors(true);
        body.getNavigation().setCanFloat(true);
    }

    /** Идти к точке. Вызывается каждый тик, путь перестраивается только когда это нужно. */
    void go(Vec3 target, Gait gait) {
        if (target == null) return;
        boolean sprint = gait == Gait.SPRINT && !body.isInWater();
        body.setSprinting(sprint);
        if (ticks - lastGo > 3) ease = 0.45;
        lastGo = ticks;
        ease = Math.min(1.0, ease + 0.06);
        double speed = gait.speed * ease;
        // Перед целью отпускает «W» заранее и подходит накатом, как игрок, а не мобом, который тормозит в упор.
        double remaining = Math.sqrt(body.distanceToSqr(target.x, body.getY(), target.z));
        if (remaining < 1.8) speed *= Math.max(0.5, remaining / 1.8);
        body.steerSpeed = speed;
        if (ticks < detourUntil) return; // сейчас обходит препятствие
        boolean moved = destination == null || destination.distanceToSqr(target) > 2.0;
        if ((moved && ticks - lastPath >= 5) || (body.getNavigation().isDone() && ticks - lastPath >= 10)) {
            destination = target;
            lastPath = ticks;
            body.getNavigation().moveTo(target.x, target.y, target.z, speed);
        }
        body.getNavigation().setSpeedModifier(speed);
    }

    void stop() {
        body.getNavigation().stop();
        body.setSprinting(false);
        body.steer = null;
        ease = 0.45;
        destination = null;
        detourUntil = 0;
        checkpoint = null;
        stuck = 0;
    }

    boolean arrived() {
        return body.getNavigation().isDone();
    }

    /** Смотреть на кого-то указанное число тиков. */
    void look(Entity entity, int duration) {
        gazeEntity = entity;
        gazePoint = null;
        gazeUntil = ticks + duration;
    }

    void look(Vec3 point, int duration) {
        gazePoint = point;
        gazeEntity = null;
        gazeUntil = ticks + duration;
    }

    /** Случайные взгляды по сторонам: на существ рядом, вдаль, под ноги или в небо. */
    void glanceAround(ServerLevel level, boolean walking) {
        if (ticks < nextGlance || ticks < gazeUntil) return;
        var random = body.getRandom();
        // На ходу в основном смотрит вперёд и лишь ненадолго отвлекается.
        nextGlance = ticks + (walking ? 60 + random.nextInt(100) : 25 + random.nextInt(70));
        int duration = walking ? 12 + random.nextInt(14) : 20 + random.nextInt(40);
        List<LivingEntity> around = level.getEntitiesOfClass(LivingEntity.class,
                body.getBoundingBox().inflate(10, 4, 10),
                e -> e != body && e.isAlive() && body.hasLineOfSight(e));
        if (!around.isEmpty() && random.nextInt(100) < 45) {
            look(around.get(random.nextInt(around.size())), duration);
            return;
        }
        double spread = walking ? 55 : 120;
        double yaw = Math.toRadians(body.getYRot() + (random.nextDouble() * 2 - 1) * spread);
        double height = random.nextInt(8) == 0 ? 3.5 : random.nextDouble() * 2.2 - 1.4;
        look(new Vec3(body.getX() - Math.sin(yaw) * 6, body.getEyeY() + height,
                body.getZ() + Math.cos(yaw) * 6), duration);
    }

    /** Обновление раз в тик, после всех приказов. */
    void tick(ServerLevel level) {
        ticks++;
        if (ticks < gazeUntil) {
            if (gazeEntity != null && gazeEntity.isAlive() && gazeEntity.level() == body.level()) {
                body.getLookControl().setLookAt(gazeEntity.getX(), gazeEntity.getEyeY(), gazeEntity.getZ(),
                        18.0f, 14.0f);
            } else if (gazePoint != null) {
                body.getLookControl().setLookAt(gazePoint.x, gazePoint.y, gazePoint.z, 12.0f, 10.0f);
            }
        }
        if (body.getNavigation().isDone()) {
            checkpoint = null;
            body.steer = null;
            return;
        }
        steerAlongPath(level);
        sprintJump(level);
        if (ticks % 20 == 0) checkStuck();
    }

    /**
     * Срезает углы: если по прямой до одного из следующих узлов пути ровно и безопасно, идёт сразу туда,
     * а не от центра блока к центру блока. Подъёмы, спуски и опасные места остаются на навигаторе.
     */
    private void steerAlongPath(ServerLevel level) {
        Path path = body.getNavigation().getPath();
        if (path == null || path.isDone() || ticks < detourUntil) {
            body.steer = null;
            return;
        }
        int count = path.getNodeCount();
        int index = path.getNextNodeIndex();
        int floor = body.blockPosition().getY();
        // Пройденные «по касательной» узлы засчитываются, иначе навигатор будет ждать их вечно.
        while (index < count - 1) {
            Node node = path.getNode(index);
            double dx = node.x + 0.5 - body.getX();
            double dz = node.z + 0.5 - body.getZ();
            // Только узлы на своём уровне: узел ступеньки вверх или вниз должен пройти навигатор сам, иначе не запрыгнет.
            if (dx * dx + dz * dz < 1.0 && Math.abs(node.y - body.getY()) < 0.6) {
                path.advance();
                index = path.getNextNodeIndex();
            } else {
                break;
            }
        }
        // Следующий узел выше или ниже: подъём и спуск целиком на навигаторе.
        if (path.getNode(index).y != floor || !body.onGround()) {
            body.steer = null;
            return;
        }
        if (ticks % 2 != 0 && body.steer != null) return;
        Vec3 best = null;
        int last = Math.min(count, index + 8);
        for (int i = index; i < last; i++) {
            Node node = path.getNode(i);
            if (node.y != floor) break;
            Vec3 point = new Vec3(node.x + 0.5, node.y, node.z + 0.5);
            if (i > index && !corridor(level, point)) break;
            best = i > index ? point : null;
        }
        // Игрок не идёт по линейке: на длинной прямой чуть «гуляет» из стороны в сторону.
        if (best != null) {
            double dx = best.x - body.getX();
            double dz = best.z - body.getZ();
            double length = Math.sqrt(dx * dx + dz * dz);
            if (length > 5) {
                double wobble = Math.sin(ticks / 17.0 + body.getId()) * 0.28;
                best = best.add(-dz / length * wobble, 0, dx / length * wobble);
            }
        }
        body.steer = best;
    }

    /** Можно ли дойти от Дэнчика до точки по прямой: на каждом шаге есть пол, нет стен и жидкости. */
    private boolean corridor(ServerLevel level, Vec3 to) {
        Vec3 from = body.position();
        double dx = to.x - from.x;
        double dz = to.z - from.z;
        double length = Math.sqrt(dx * dx + dz * dz);
        if (length < 0.8) return true;
        double sideX = -dz / length * 0.32;
        double sideZ = dx / length * 0.32;
        int steps = (int) Math.ceil(length / 0.5);
        for (int step = 1; step <= steps; step++) {
            double t = step / (double) steps;
            double x = from.x + dx * t;
            double z = from.z + dz * t;
            if (!walkable(level, x, z) || !walkable(level, x + sideX, z + sideZ)
                    || !walkable(level, x - sideX, z - sideZ)) {
                return false;
            }
        }
        return true;
    }

    private boolean walkable(ServerLevel level, double x, double z) {
        BlockPos feet = BlockPos.containing(x, body.getY() + 0.1, z);
        BlockState ground = level.getBlockState(feet.below());
        return level.getBlockState(feet).getCollisionShape(level, feet).isEmpty()
                && level.getBlockState(feet.above()).getCollisionShape(level, feet.above()).isEmpty()
                && !ground.getCollisionShape(level, feet.below()).isEmpty()
                && ground.getFluidState().isEmpty()
                && level.getBlockState(feet).getFluidState().isEmpty();
    }

    /** Прыжки на бегу, как у игрока, но только по ровной и безопасной дороге. */
    private void sprintJump(ServerLevel level) {
        if (!body.isSprinting() || !body.onGround() || ticks % 12 != 0) return;
        Path path = body.getNavigation().getPath();
        if (path == null || path.isDone() || destination == null || body.distanceToSqr(destination) < 64) return;
        BlockPos next = path.getNextNodePos();
        BlockPos here = body.blockPosition();
        if (next.getY() != here.getY()) return;
        Vec3 direction = new Vec3(next.getX() + 0.5 - body.getX(), 0, next.getZ() + 0.5 - body.getZ());
        if (direction.lengthSqr() < 0.01) return;
        direction = direction.normalize();
        for (int step = 1; step <= 4; step++) {
            BlockPos ahead = BlockPos.containing(body.getX() + direction.x * step, body.getY() + 0.1,
                    body.getZ() + direction.z * step);
            BlockState floor = level.getBlockState(ahead.below());
            if (floor.isAir() || !floor.getFluidState().isEmpty()) return; // впереди обрыв или жидкость
            if (!level.getBlockState(ahead).isAir() || !level.getBlockState(ahead.above()).isAir()
                    || !level.getBlockState(ahead.above(2)).isAir()) return;
        }
        body.getJumpControl().jump();
    }

    /** Если за секунду почти не сдвинулся: прыжок, затем обход стороной. */
    private void checkStuck() {
        Vec3 now = body.position();
        if (checkpoint != null && now.distanceToSqr(checkpoint) < 0.16) {
            stuck++;
            if (stuck == 1) {
                body.getJumpControl().jump();
                destination = null;
            } else {
                Vec3 side = LandRandomPos.getPos(body, 5, 3);
                if (side != null) {
                    body.getNavigation().moveTo(side.x, side.y, side.z, Gait.WALK.speed);
                    detourUntil = ticks + 30;
                }
                destination = null;
            }
        } else {
            stuck = 0;
        }
        checkpoint = now;
    }

    /** true, если обходные манёвры не помогают. */
    boolean hopeless() {
        return stuck >= 5;
    }
}
