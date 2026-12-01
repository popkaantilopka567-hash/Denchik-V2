package ru.denchik;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.ai.util.LandRandomPos;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;
import ru.denchik.brain.Brain;
import ru.denchik.brain.BrainStore;
import ru.denchik.brain.Decision;
import ru.denchik.brain.Event;
import ru.denchik.brain.Goal;
import ru.denchik.brain.Lines;
import ru.denchik.brain.Mode;
import ru.denchik.brain.Snapshot;

/** Связывает мозг с миром: органы чувств, действия, рюкзак и сохранение. Один Дэнчик на мир. */
public final class Companion {
    private static final int BACKPACK_SIZE = 18;
    private static final double HEARING = 32;
    private static final Set<String> FLOWERS = Set.of("dandelion", "poppy", "blue_orchid", "allium",
            "azure_bluet", "red_tulip", "orange_tulip", "white_tulip", "pink_tulip", "oxeye_daisy",
            "cornflower", "lily_of_the_valley");
    private static final Set<String> CALM_UNLESS_PROVOKED = Set.of("enderman", "zombified_piglin");

    private final MinecraftServer server;
    private final Brain brain;
    private final Path memoryFile;
    private final List<ItemStack> backpack = new ArrayList<>();
    private final Map<UUID, Integer> pendingJoins = new HashMap<>();
    private final long clockOffset;

    private DenchikEntity body;
    private Decision decision = new Decision(Goal.IDLE, null);
    private long ticks;
    private float health = 20;
    private LivingEntity threat;
    private ItemEntity wantedItem;
    private BlockPos flower;
    private long nextFlowerAllowed;
    private long nextAttack;
    private Movement movement;
    private Vec3 wanderTarget;
    private long wanderGiveUp;
    private long nextWander;
    private Vec3 escape;
    private long retreatUntil;
    private float strafeSide = 0.5f;
    private long wiggleUntil;
    private String dimension;
    private boolean wasDark;
    private boolean wasRaining;
    private boolean wasThundering;
    private boolean weatherKnown;
    /** Где Дэнчика оставили стоять: там он и появится снова, если чанк выгружался. */
    private BlockPos anchor;
    private ServerLevel anchorLevel;

    public Companion(MinecraftServer server) {
        this.server = server;
        this.brain = new Brain(loadLines(), new Random());
        this.memoryFile = server.getWorldPath(LevelResource.ROOT).resolve("denchik_memory.properties");
        try {
            BrainStore.load(brain, memoryFile);
        } catch (IOException | RuntimeException e) {
            DenchikMod.LOG.error("Не удалось прочитать память Дэнчика", e);
            backupBrokenMemory();
        }
        this.clockOffset = brain.clock();
    }

    private void backupBrokenMemory() {
        try {
            Files.copy(memoryFile, memoryFile.resolveSibling("denchik_memory.broken"),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            DenchikMod.LOG.error("Не удалось сделать копию памяти", e);
        }
    }

    /** config/denchik/lines.txt заменяет встроенные реплики, если существует. */
    private static Lines loadLines() {
        Path custom = FabricLoader.getInstance().getConfigDir().resolve("denchik").resolve("lines.txt");
        try {
            if (Files.exists(custom)) {
                try (Reader reader = Files.newBufferedReader(custom, StandardCharsets.UTF_8)) {
                    return Lines.load(reader);
                }
            }
        } catch (IOException e) {
            DenchikMod.LOG.error("Не удалось прочитать {}", custom, e);
        }
        try (InputStream in = Companion.class.getResourceAsStream("/assets/denchik/lines.txt")) {
            if (in == null) throw new IllegalStateException("В моде нет lines.txt");
            return Lines.load(new InputStreamReader(in, StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    // ------------------------------------------------------------------ жизненный цикл

    public void tick() {
        ticks++;
        processJoins();
        if (body != null && body.isRemoved()) body = null;
        ServerPlayer owner = owner();
        if (body == null) {
            if (owner != null && ticks % 40 == 0) respawn(owner);
            return;
        }
        health = body.getHealth();
        if (brain.mode() == Mode.STAY) {
            anchor = body.blockPosition();
            anchorLevel = (ServerLevel) body.level();
        } else {
            anchor = null;
        }
        if (owner != null && brain.mode() == Mode.FOLLOW && !brain.downed()) catchUp(owner);
        if (body == null) return;
        if (ticks % 10 == 0) think();
        act();
        movement.tick((ServerLevel) body.level());
        speak();
        if (ticks % 6000 == 0) save();
    }

    public void shutdown() {
        dropBackpack();
        save();
        if (body != null) body.discard();
        body = null;
    }

    private void save() {
        try {
            BrainStore.save(brain, memoryFile);
        } catch (IOException e) {
            DenchikMod.LOG.error("Не удалось сохранить память Дэнчика", e);
        }
    }

    private ServerPlayer owner() {
        UUID leader = brain.leader();
        ServerPlayer player = leader == null ? null : server.getPlayerList().getPlayer(leader);
        if (player != null && player.isAlive() && !player.isSpectator()) return player;
        for (ServerPlayer other : server.getPlayerList().getPlayers()) {
            if (other.isAlive() && !other.isSpectator()) return other;
        }
        return null;
    }

    private void respawn(ServerPlayer owner) {
        if (brain.mode() != Mode.STAY || anchor == null) {
            spawnAt((ServerLevel) owner.level(), safeSpot((ServerLevel) owner.level(), owner.blockPosition()),
                    owner.getYRot() + 180);
        } else if (owner.level() == anchorLevel && owner.blockPosition().distSqr(anchor) < 48 * 48) {
            spawnAt(anchorLevel, anchor, 0);
        }
    }

    private void spawnAt(ServerLevel level, BlockPos spot, float yaw) {
        DenchikEntity created = DenchikMod.DENCHIK.create(level, EntitySpawnReason.TRIGGERED);
        if (created == null) return;
        created.snapTo(spot.getX() + 0.5, spot.getY(), spot.getZ() + 0.5, yaw, 0);
        created.setCustomName(Component.literal("Дэнчик"));
        created.setCustomNameVisible(true);
        created.setHealth(Math.max(1, health));
        if (!level.addFreshEntity(created)) return;
        body = created;
        movement = new Movement(created);
        wanderTarget = null;
        escape = null;
        threat = null;
        wantedItem = null;
        flower = null;
        weatherKnown = false;
        if (brain.downed()) {
            body.setPose(Pose.DYING);
            body.setHealth(1);
        }
        equipWeapon();
    }

    private static BlockPos safeSpot(ServerLevel level, BlockPos center) {
        int[][] offsets = {{2, 0}, {-2, 0}, {0, 2}, {0, -2}, {2, 2}, {-2, -2}, {1, 0}, {0, 1}};
        for (int[] o : offsets) {
            for (int dy = 1; dy >= -2; dy--) {
                BlockPos pos = center.offset(o[0], dy, o[1]);
                BlockState floor = level.getBlockState(pos.below());
                if (level.getBlockState(pos).isAir() && level.getBlockState(pos.above()).isAir()
                        && !floor.isAir() && floor.getFluidState().isEmpty()) {
                    return pos;
                }
            }
        }
        return center;
    }

    /** В режиме следования догоняет хозяина телепортом, если отстал или тот сменил измерение. */
    private void catchUp(ServerPlayer owner) {
        if (!owner.getUUID().equals(brain.leader())) return;
        if (owner.level() != body.level()) {
            body.discard();
            body = null;
            respawn(owner);
        } else if (body.distanceTo(owner) > 32 && owner.onGround()) {
            teleportNear(owner);
        }
    }

    // ------------------------------------------------------------------ органы чувств

    private void think() {
        ServerLevel level = (ServerLevel) body.level();
        noticeWorld(level);

        List<Snapshot.Seen> seen = new ArrayList<>();
        for (ServerPlayer player : level.players()) {
            double distance = body.distanceTo(player);
            if (distance > 48 || player.isSpectator() || !player.isAlive()) continue;
            seen.add(new Snapshot.Seen(player.getUUID(), name(player), distance,
                    player.getHealth() / player.getMaxHealth(), path(player.getMainHandItem())));
        }

        threat = null;
        for (LivingEntity mob : level.getEntitiesOfClass(LivingEntity.class, body.getBoundingBox().inflate(14, 6, 14),
                e -> e instanceof Enemy && e.isAlive())) {
            if (CALM_UNLESS_PROVOKED.contains(path(mob)) || !body.hasLineOfSight(mob)) continue;
            if (threat == null || body.distanceToSqr(mob) < body.distanceToSqr(threat)) threat = mob;
        }
        if (threat != null && path(threat).equals("creeper") && body.distanceTo(threat) < 8) {
            brain.onEvent(Event.world(Event.Type.CREEPER_NEAR, "creeper"));
            if (!body.gesturing()) body.play(Gesture.SCARED);
        }

        wantedItem = null;
        if (backpack.size() < BACKPACK_SIZE) {
            for (ItemEntity item : level.getEntitiesOfClass(ItemEntity.class, body.getBoundingBox().inflate(9, 3, 9),
                    i -> i.isAlive() && !i.hasPickUpDelay())) {
                // Не перехватывает лут из-под ног игрока.
                if (level.players().stream().anyMatch(p -> p.distanceTo(item) < 4)) continue;
                if (!body.hasLineOfSight(item)) continue;
                if (wantedItem == null || body.distanceToSqr(item) < body.distanceToSqr(wantedItem)) {
                    wantedItem = item;
                }
            }
        }
        if (ticks < nextFlowerAllowed) flower = null;
        else if (ticks % 40 == 0) flower = findFlower(level);

        decision = brain.think(new Snapshot(
                clockOffset + ticks,
                body.getHealth() / body.getMaxHealth(),
                weaponIndex() >= 0,
                foodIndex() >= 0,
                level.isDarkOutside(),
                level.isRaining(),
                level.isThundering(),
                dimension,
                seen,
                threat == null ? -1 : body.distanceTo(threat),
                threat == null ? "" : path(threat),
                wantedItem == null ? -1 : body.distanceTo(wantedItem),
                flower == null ? -1 : Math.sqrt(flower.distSqr(body.blockPosition()))));
    }

    private void noticeWorld(ServerLevel level) {
        String now = level.dimension() == Level.NETHER ? "the_nether"
                : level.dimension() == Level.END ? "the_end" : "overworld";
        if (dimension != null && !dimension.equals(now)) {
            brain.onEvent(Event.world(Event.Type.NEW_DIMENSION, now));
            weatherKnown = false;
        }
        dimension = now;
        boolean dark = level.isDarkOutside();
        boolean rain = level.isRaining();
        boolean thunder = level.isThundering();
        if (weatherKnown && now.equals("overworld")) {
            if (thunder && !wasThundering) {
                brain.onEvent(Event.world(Event.Type.THUNDER, ""));
                body.play(Gesture.SCARED);
            }
            else if (rain && !wasRaining) brain.onEvent(Event.world(Event.Type.RAIN_START, ""));
            else if (dark != wasDark && !thunder && !wasThundering) {
                brain.onEvent(Event.world(dark ? Event.Type.NIGHTFALL : Event.Type.SUNRISE, ""));
            }
        }
        wasDark = dark;
        wasRaining = rain;
        wasThundering = thunder;
        weatherKnown = true;
    }

    private BlockPos findFlower(ServerLevel level) {
        BlockPos center = body.blockPosition();
        BlockPos best = null;
        for (BlockPos pos : BlockPos.betweenClosed(center.offset(-6, -2, -6), center.offset(6, 2, 6))) {
            if (isFlower(level, pos) && (best == null || pos.distSqr(center) < best.distSqr(center))) {
                best = pos.immutable();
            }
        }
        return best;
    }

    private static boolean isFlower(ServerLevel level, BlockPos pos) {
        return FLOWERS.contains(BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).getBlock()).getPath());
    }

    // ------------------------------------------------------------------ действия

    private void act() {
        ServerLevel level = (ServerLevel) body.level();
        if (brain.downed()) {
            movement.stop();
            body.setSitting(false);
            body.setPose(Pose.DYING);
            return;
        }
        ServerPlayer target = decision.player() == null ? null : server.getPlayerList().getPlayer(decision.player());
        if (target != null && target.level() != level) target = null;
        Goal goal = decision.goal();
        // Приседает, когда отдыхает, крадётся вместе с игроком или «здоровается» шифтом.
        boolean sneakAlong = target != null && target.isShiftKeyDown() && body.distanceTo(target) < 8
                && (goal == Goal.FOLLOW || goal == Goal.WATCH || goal == Goal.APPROACH);
        boolean wiggle = ticks < wiggleUntil && (ticks / 4) % 2 == 0;
        boolean crouch = sneakAlong || wiggle;
        body.setPose(crouch ? Pose.CROUCHING : Pose.STANDING);
        body.setSitting(goal == Goal.REST && body.onGround() && !body.isInWater() && !crouch);
        // Стоя без дела, иногда чешет голову, потягивается или разглядывает руку.
        if ((goal == Goal.IDLE || goal == Goal.WATCH || goal == Goal.STAY || goal == Goal.EXPLORE)
                && movement.arrived() && !body.gesturing() && body.getRandom().nextInt(300) == 0) {
            Gesture[] habits = {Gesture.SCRATCH, Gesture.STRETCH, Gesture.LOOK_HAND, Gesture.SHRUG};
            body.play(habits[body.getRandom().nextInt(habits.length)]);
        }

        switch (goal) {
            case FOLLOW, APPROACH -> {
                if (target == null) break;
                double distance = body.distanceTo(target);
                if (distance <= 3.2) {
                    movement.stop();
                    movement.look(target, 2);
                } else {
                    Movement.Gait gait = sneakAlong ? Movement.Gait.SNEAK
                            : distance > 8 || target.isSprinting() ? Movement.Gait.SPRINT : Movement.Gait.WALK;
                    movement.go(target.position(), gait);
                    movement.glanceAround(level, true);
                    // Путь найти не выходит, а хозяин далеко: телепорт, чтобы не потеряться.
                    if (goal == Goal.FOLLOW && movement.hopeless() && distance > 10 && target.onGround()) {
                        teleportNear(target);
                    }
                }
            }
            case WATCH -> {
                movement.stop();
                // Смотрит на игрока, но не сверлит взглядом без перерыва.
                if (target != null && (ticks / 60) % 3 != 2) movement.look(target, 2);
                else movement.glanceAround(level, false);
            }
            case STAY, REST, IDLE -> {
                movement.stop();
                movement.glanceAround(level, false);
            }
            case EXPLORE -> explore(level);
            case COLLECT -> {
                if (wantedItem == null || !wantedItem.isAlive()) break;
                movement.look(wantedItem, 2);
                if (body.distanceTo(wantedItem) < 1.8) pickUp(wantedItem);
                else movement.go(wantedItem.position(), Movement.Gait.WALK);
            }
            case FLOWER -> {
                // Пока он шёл, на этом месте могли поставить другой блок.
                if (flower == null || !isFlower(level, flower)) break;
                Vec3 spot = Vec3.atBottomCenterOf(flower);
                movement.look(spot.add(0, 0.3, 0), 2);
                if (body.distanceToSqr(spot) < 4) {
                    movement.stop();
                    body.swingForAttack(InteractionHand.MAIN_HAND);
                    level.destroyBlock(flower, true, body);
                    brain.onEvent(Event.world(Event.Type.PICKED_FLOWER, ""));
                    body.play(Gesture.LOOK_HAND);
                    flower = null;
                    nextFlowerAllowed = ticks + 20 * 300;
                } else {
                    movement.go(spot, Movement.Gait.WALK);
                }
            }
            case EAT -> eat();
            case FLEE -> {
                if (threat == null) break;
                if (escape == null || movement.arrived() || ticks % 30 == 0) {
                    escape = LandRandomPos.getPosAway(body, 16, 7, threat.position());
                }
                movement.go(escape, Movement.Gait.SPRINT);
                // Иногда оглядывается, не догоняют ли.
                if (ticks % 40 < 8) movement.look(threat, 2);
            }
            case FIGHT -> attack(level, threat, 14);
            case SLAP -> {
                // Один удар и всё: после него цель снимается.
                if (target != null && attack(level, target, 20)) decision = new Decision(Goal.IDLE, null);
            }
            case DOWNED -> movement.stop();
        }
    }

    /** Прогулка: дошёл до места, постоял, осмотрелся, пошёл дальше. */
    private void explore(ServerLevel level) {
        if (wanderTarget != null) {
            movement.go(wanderTarget, Movement.Gait.WALK);
            movement.glanceAround(level, true);
            boolean there = body.distanceToSqr(wanderTarget) < 3;
            if (there || movement.hopeless() || ticks > wanderGiveUp) {
                wanderTarget = null;
                movement.stop();
                nextWander = ticks + 40 + body.getRandom().nextInt(90);
            }
        } else {
            movement.glanceAround(level, false);
            if (ticks >= nextWander) {
                wanderTarget = LandRandomPos.getPos(body, 14, 6);
                wanderGiveUp = ticks + 240;
            }
        }
    }

    private boolean attack(ServerLevel level, LivingEntity enemy, int cooldown) {
        if (enemy == null || !enemy.isAlive()) return false;
        movement.look(enemy, 2);
        double distance = body.distanceTo(enemy);
        if (ticks < retreatUntil) {
            // Отскок назад по дуге после удара, как в PvP.
            body.getMoveControl().strafe(-0.6f, strafeSide);
            return false;
        }
        if (distance > 2.6) {
            movement.go(enemy.position(), Movement.Gait.SPRINT);
            return false;
        }
        movement.stop();
        if (ticks < nextAttack || !body.hasLineOfSight(enemy)) {
            body.getMoveControl().strafe(0.0f, strafeSide);
            return false;
        }
        nextAttack = ticks + cooldown;
        if (body.onGround()) body.getJumpControl().jump();
        body.swingForAttack(InteractionHand.MAIN_HAND);
        body.doHurtTarget(level, enemy);
        retreatUntil = ticks + 7;
        strafeSide = body.getRandom().nextBoolean() ? 0.5f : -0.5f;
        return true;
    }

    private void teleportNear(ServerPlayer owner) {
        BlockPos spot = safeSpot((ServerLevel) owner.level(), owner.blockPosition());
        movement.stop();
        body.teleportTo(spot.getX() + 0.5, spot.getY(), spot.getZ() + 0.5);
    }

    // ------------------------------------------------------------------ рюкзак

    private void pickUp(ItemEntity item) {
        if (item.hasPickUpDelay() || backpack.size() >= BACKPACK_SIZE) return;
        backpack.add(item.getItem().copy());
        item.discard();
        wantedItem = null;
        equipWeapon();
        brain.onEvent(Event.world(Event.Type.PICKED_ITEM, ""));
    }

    private int weaponIndex() {
        for (int i = 0; i < backpack.size(); i++) {
            if (isWeapon(backpack.get(i))) return i;
        }
        return -1;
    }

    private int foodIndex() {
        for (int i = 0; i < backpack.size(); i++) {
            if (isGoodFood(backpack.get(i))) return i;
        }
        return -1;
    }

    private static boolean isWeapon(ItemStack stack) {
        String id = path(stack);
        return id.endsWith("_sword") || id.endsWith("_axe") || id.equals("mace") || id.equals("trident");
    }

    private static boolean isGoodFood(ItemStack stack) {
        String id = path(stack);
        return stack.has(DataComponents.FOOD) && !id.equals("rotten_flesh") && !id.equals("spider_eye")
                && !id.equals("poisonous_potato") && !id.equals("pufferfish") && !id.equals("chorus_fruit");
    }

    private void equipWeapon() {
        if (body == null) return;
        int i = weaponIndex();
        // В руке только копия: настоящий предмет лежит в рюкзаке и не дублируется.
        body.setItemSlot(EquipmentSlot.MAINHAND, i < 0 ? ItemStack.EMPTY : backpack.get(i).copy());
        body.setDropChance(EquipmentSlot.MAINHAND, 0.0f);
    }

    private void eat() {
        int i = foodIndex();
        if (i < 0 || ticks % 30 != 0) return;
        body.swingForAttack(InteractionHand.MAIN_HAND);
        backpack.get(i).shrink(1);
        if (backpack.get(i).isEmpty()) backpack.remove(i);
        body.heal(6);
        brain.onEvent(Event.world(Event.Type.ATE, ""));
    }

    private void dropBackpack() {
        if (backpack.isEmpty()) return;
        Entity at = body != null ? body : owner();
        if (at == null) return;
        ServerLevel level = (ServerLevel) at.level();
        for (ItemStack stack : backpack) at.spawnAtLocation(level, stack);
        backpack.clear();
        equipWeapon();
    }

    // ------------------------------------------------------------------ взаимодействия и события

    public void interact(ServerPlayer player, DenchikEntity clicked) {
        if (clicked != body || brain.downed()) return;
        movement.look(player, 40);
        ItemStack held = player.getMainHandItem();
        String item = path(held);
        if (held.isEmpty()) {
            if (player.isShiftKeyDown()) {
                if (brain.cycleMode(player.getUUID(), name(player))) {
                    event(Event.Type.MODE_CHANGED, player, brain.mode().name());
                    body.play(Gesture.NOD);
                } else {
                    body.play(Gesture.SHAKE);
                }
            } else {
                event(Event.Type.PET, player, "");
                if (brain.relation(player.getUUID(), name(player)).affinity >= 0) wiggleUntil = ticks + 24;
            }
        } else if (item.equals("stick") && player.isShiftKeyDown()) {
            // Палка + Shift: попросить вещи назад. Отдаёт только тем, к кому хорошо относится.
            if (brain.relation(player.getUUID(), name(player)).affinity >= 0) dropBackpack();
        } else {
            Event.Type type = isWeapon(held) ? Event.Type.GIFT_WEAPON
                    : isGoodFood(held) ? Event.Type.GIFT_FOOD
                    : FLOWERS.contains(item) || item.equals("diamond") || item.equals("emerald")
                    || item.equals("gold_ingot") || item.equals("cake") ? Event.Type.GIFT : null;
            if (type == null || backpack.size() >= BACKPACK_SIZE) return;
            ItemStack one = held.copyWithCount(1);
            if (!player.hasInfiniteMaterials()) held.shrink(1);
            backpack.add(type == Event.Type.GIFT_WEAPON ? 0 : backpack.size(), one);
            equipWeapon();
            event(type, player, item);
        }
    }

    public boolean allowDamage(LivingEntity entity, DamageSource source) {
        if (entity != body || !brain.downed() || isForcedKill(source)) return true;
        if (source.getEntity() instanceof ServerPlayer player) {
            body.setPose(Pose.STANDING);
            body.setHealth(8);
            event(Event.Type.WOKEN, player, "");
        }
        return false;
    }

    public void afterDamage(LivingEntity entity, DamageSource source) {
        if (body == null) return;
        if (entity == body && !brain.downed() && source.getEntity() instanceof ServerPlayer attacker) {
            event(Event.Type.HIT_ME, attacker, "");
        } else if (entity instanceof ServerPlayer player && near(player, 24)
                && player.getHealth() < player.getMaxHealth() * 0.35f) {
            event(Event.Type.PLAYER_HURT, player, source.getMsgId());
        }
    }

    /** Вместо смерти Дэнчик ложится, пока игрок его не ударит. /kill и пустота действуют как обычно. */
    public boolean allowDeath(LivingEntity entity, DamageSource source) {
        if (entity != body || isForcedKill(source)) return true;
        body.setHealth(1);
        body.setPose(Pose.DYING);
        body.getNavigation().stop();
        if (source.getEntity() instanceof ServerPlayer player) event(Event.Type.KNOCKED_OUT, player, "");
        else brain.onEvent(Event.world(Event.Type.KNOCKED_OUT, source.getMsgId()));
        return false;
    }

    private static boolean isForcedKill(DamageSource source) {
        String id = source.getMsgId();
        return id.equals("genericKill") || id.equals("outOfWorld");
    }

    public void afterDeath(LivingEntity entity, DamageSource source) {
        if (body == null) return;
        if (entity == body) {
            dropBackpack();
            health = 20;
        } else if (entity instanceof ServerPlayer player) {
            if (near(player, 64)) event(Event.Type.PLAYER_DIED, player, source.getMsgId());
        } else if (entity instanceof Enemy) {
            if (source.getEntity() == body) {
                brain.onEvent(Event.world(Event.Type.I_KILLED_MOB, path(entity)));
                body.play(Gesture.CHEER);
            } else if (source.getEntity() instanceof ServerPlayer player && near(player, 24)) {
                boolean saved = entity.distanceTo(body) < 7
                        && (decision.goal() == Goal.FLEE || decision.goal() == Goal.FIGHT || brain.downed());
                event(saved ? Event.Type.DEFENDED_ME : Event.Type.PLAYER_KILLED_MOB, player, path(entity));
            }
        }
    }

    public void onBlockBroken(ServerPlayer player, BlockState state) {
        String block = BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
        if (body != null && near(player, 16) && (block.endsWith("_ore") || block.equals("ancient_debris"))) {
            event(Event.Type.PLAYER_MINED_ORE, player, block);
        }
    }

    public void onJoin(UUID player) {
        pendingJoins.put(player, 80);
    }

    /** Приветствие откладывается, пока мир у игрока не прогрузится и Дэнчик не появится. */
    private void processJoins() {
        if (body == null) return;
        pendingJoins.entrySet().removeIf(entry -> {
            entry.setValue(entry.getValue() - 1);
            if (entry.getValue() > 0) return false;
            ServerPlayer player = server.getPlayerList().getPlayer(entry.getKey());
            if (player != null) event(Event.Type.JOIN, player, "");
            return true;
        });
    }

    private void event(Event.Type type, ServerPlayer player, String detail) {
        brain.onEvent(new Event(type, player.getUUID(), name(player), detail));
        if (body == null || brain.downed()) return;
        double liking = brain.relation(player.getUUID(), name(player)).affinity;
        Gesture gesture = switch (type) {
            case JOIN -> liking < -15 ? Gesture.SHAKE : Gesture.WAVE;
            case PET -> liking < -15 ? Gesture.SHAKE : Gesture.NOD;
            case GIFT, GIFT_FOOD, GIFT_WEAPON, DEFENDED_ME -> Gesture.CHEER;
            case HIT_ME, WOKEN -> Gesture.ANGRY;
            case PLAYER_DIED -> liking < -15 ? Gesture.CHEER : Gesture.FACEPALM;
            default -> null;
        };
        if (gesture != null) body.play(gesture);
    }

    private void speak() {
        String line = brain.pollSpeech();
        if (line == null) return;
        // Говоря, поворачивается к ближайшему игроку (если не занят дракой или бегством).
        Goal goal = decision.goal();
        if (!brain.downed() && goal != Goal.FIGHT && goal != Goal.FLEE) {
            ServerPlayer listener = null;
            for (ServerPlayer player : ((ServerLevel) body.level()).players()) {
                if (body.distanceTo(player) < 12 && (listener == null
                        || body.distanceTo(player) < body.distanceTo(listener))) listener = player;
            }
            if (listener != null) movement.look(listener, 30);
        }
        for (ServerPlayer player : ((ServerLevel) body.level()).players()) {
            if (body.distanceTo(player) <= HEARING && ServerPlayNetworking.canSend(player, SayPayload.TYPE)) {
                ServerPlayNetworking.send(player, new SayPayload(line));
            }
        }
    }

    private boolean near(Entity other, double radius) {
        return body != null && other.level() == body.level() && body.distanceTo(other) <= radius;
    }

    private static String name(ServerPlayer player) {
        return player.getName().getString();
    }

    private static String path(ItemStack stack) {
        return BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath();
    }

    private static String path(Entity entity) {
        return BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).getPath();
    }
}
