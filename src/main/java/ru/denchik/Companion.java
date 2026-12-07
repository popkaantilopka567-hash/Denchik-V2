package ru.denchik;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.util.LandRandomPos;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;
import ru.denchik.ai.AiConfig;
import ru.denchik.ai.LlmClient;
import ru.denchik.ai.Persona;
import ru.denchik.brain.Action;
import ru.denchik.brain.Requests;
import ru.denchik.brain.Brain;
import ru.denchik.brain.BrainStore;
import ru.denchik.brain.Decision;
import ru.denchik.brain.Emotion;
import ru.denchik.brain.Event;
import ru.denchik.brain.Growth;
import ru.denchik.brain.ItemKinds;
import ru.denchik.brain.Lines;
import ru.denchik.brain.Mode;
import ru.denchik.brain.Relationship;
import ru.denchik.brain.Snapshot;
import ru.denchik.brain.State;
import ru.denchik.brain.ThreatDetector;

/** Связывает мозг с миром: органы чувств, действия, рюкзак и сохранение. Один Дэнчик на мир. */
public final class Companion {
    private static final int BACKPACK_SIZE = 18;
    private static final double HEARING = 32;
    private static final double REACH = 1.7;
    private static final String SCREAM_TEXT = "АААА- АААА-!";
    private static final Set<String> GIFTS = Set.of("dandelion", "poppy", "blue_orchid", "allium",
            "azure_bluet", "red_tulip", "orange_tulip", "white_tulip", "pink_tulip", "oxeye_daisy",
            "cornflower", "lily_of_the_valley", "diamond", "emerald", "gold_ingot", "cake", "torch");

    private final MinecraftServer server;
    private final Brain brain;
    private final Path memoryFile;
    private final List<ItemStack> backpack = new ArrayList<>();
    private final Map<UUID, Integer> pendingJoins = new HashMap<>();
    private final long clockOffset;

    private DenchikEntity body;
    private Decision decision = new Decision(Action.IDLE, null);
    private long ticks;
    private float health = 20;
    private LivingEntity threat;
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
    /** Собранные самим Дэнчиком вещи, которые он может отнести игроку. */
    private final Set<ItemStack> loot = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Perception perception = new Perception();
    private final BlockScanner scanner = new BlockScanner();
    private long lastThink;
    private long nextThink;
    /** Событие требует осмотреться прямо сейчас. */
    private boolean urgent;
    private Action running = Action.IDLE;
    private long growthSeen = -1;
    private MiningJob mining;
    private int prankWait;
    private final List<BlockPos> plan = new ArrayList<>();
    private int planned;
    private int placedCount;
    private long nextPlace;
    private Vec3 trainSpot;
    private int trainTicks;
    private long trainPause;
    /** Пока звучит крик или звук смерти, реплики ждут. */
    private long quietUntil;
    /** Сколько ещё разглядывать подобранный предмет. */
    private long showItemUntil;
    private ItemEntity noticedGift;
    private int observeTicks;
    private boolean warned;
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
        brain.setPranks(pranksAllowed());
        perception.armorUpgrade = this::isArmorUpgrade;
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

    /** Настройки поведения лежат в config/denchik/ai.properties и меняются в игре через Mod Menu. */
    private static boolean sleepRule() {
        return AiConfig.get().sleepNeedsDenchik;
    }

    private static boolean pranksAllowed() {
        return AiConfig.get().pranks;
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
        // Обычно думает дважды в секунду, в опасности — пять раз, а после важного события — сразу.
        if ((urgent || brain.needsRethink() || ticks >= nextThink) && ticks - lastThink >= 2) {
            think();
            lastThink = ticks;
            nextThink = ticks + (brain.threat().level() == ThreatDetector.Level.CALM ? 10 : 4);
            urgent = false;
        }
        exploreBlocks();
        if (growthSeen != brain.growth().version()) levelUp();
        touchItems();
        if (ticks % 40 == 0) equipArmor();
        if (ticks % 10 == 0) watchPlayers();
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
        created.setCustomNameVisible(true);
        applyGrowth(created, false);
        created.setHealth(Math.max(1, Math.min(health, created.getMaxHealth())));
        if (!level.addFreshEntity(created)) return;
        body = created;
        growthSeen = brain.growth().version();
        movement = new Movement(created);
        wanderTarget = null;
        escape = null;
        threat = null;
        running = Action.IDLE;
        urgent = true;
        showItemUntil = 0;
        perception.moved();
        scanner.reset();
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

        Snapshot s = new Snapshot();
        lastSnapshot = s;
        if (ticks % 100 == 0) brain.setPranks(AiConfig.get().pranks);
        brain.setToolTier(toolTier());
        if (brain.takeCraft()) craftTools();
        perception.look(level, body, s, backpack.size() < BACKPACK_SIZE, ticks, brain.prankWanted(),
                body.getAttributeValue(Attributes.ATTACK_DAMAGE));
        loot.removeIf(stack -> backpack.stream().noneMatch(kept -> kept == stack));
        BlockPos here = body.blockPosition();
        BlockPos flower = ticks < nextFlowerAllowed ? null : scanner.flower();

        s.time = clockOffset + ticks;
        s.health = body.getHealth() / body.getMaxHealth();
        s.armed = weaponIndex() >= 0;
        s.hasFood = foodIndex() >= 0;
        s.hasTorch = torchIndex() >= 0;
        s.armor = wornArmor();
        s.hasLoot = !loot.isEmpty();
        s.dark = level.isDarkOutside();
        s.darkHere = level.getBrightness(LightLayer.BLOCK, here) < 4
                && (level.isDarkOutside() || !level.canSeeSky(here)) && canPlaceTorch(level, here);
        s.raining = level.isRaining();
        s.thundering = level.isThundering();
        s.dimension = dimension;
        s.x = here.getX();
        s.z = here.getZ();
        s.flowerDistance = flower == null ? -1 : Math.sqrt(flower.distSqr(here));

        ThreatDetector.Level before = brain.threat().level();
        decision = brain.think(s);
        threat = perception.threat(brain.threat().primary());
        // Рефлексы: мгновенный взгляд и жест, не дожидаясь смены действия.
        if (brain.threat().level().compareTo(before) > 0 && threat != null) {
            movement.look(threat, 30);
            if (brain.threat().level() == ThreatDetector.Level.CRITICAL && !body.gesturing()) {
                body.play(Gesture.SCARED);
            }
        }
        // Ему что-то бросили: сразу смотрит на вещь.
        if (s.itemIsGift && perception.wantedItem != noticedGift) {
            noticedGift = perception.wantedItem;
            movement.look(noticedGift, 40);
        }
        ItemEntity treasure = perception.treasure;
        if (treasure != null) {
            perception.treasure = null;
            movement.look(treasure, 40);
            brain.onEvent(Event.world(Event.Type.FOUND_TREASURE,
                    BuiltInRegistries.ITEM.getKey(treasure.getItem().getItem()).getPath()));
        }
    }

    private void exploreBlocks() {
        if (brain.downed() || brain.threat().level() != ThreatDetector.Level.CALM) return;
        BlockScanner.Find find = scanner.tick((ServerLevel) body.level(), body, ticks);
        if (find == null) return;
        movement.look(Vec3.atBottomCenterOf(find.pos()).add(0, 0.5, 0), 50);
        brain.onEvent(Event.world(Event.Type.FOUND_BLOCK, find.block()));
    }

    /** События игры о появлении и исчезновении сущностей. */
    public void onEntityLoad(Entity entity) {
        perception.added(entity);
        // Враждебный моб появился рядом: осмотреться, не дожидаясь очереди.
        if (entity instanceof Enemy && near(entity, 20)) urgent = true;
        if (entity instanceof ItemEntity && near(entity, 8)) urgent = true;
    }

    public void onEntityUnload(Entity entity) {
        perception.removed(entity);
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
            else if (!rain && wasRaining) brain.onEvent(Event.world(Event.Type.RAIN_STOP, ""));
            else if (dark != wasDark && !thunder && !wasThundering) {
                brain.onEvent(Event.world(dark ? Event.Type.NIGHTFALL : Event.Type.SUNRISE, ""));
            }
        }
        wasDark = dark;
        wasRaining = rain;
        wasThundering = thunder;
        weatherKnown = true;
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
        Action action = decision.action();
        if (action != running) {
            running = action;
            wanderTarget = null;
            nextWander = 0;
            escape = null;
            observeTicks = 0;
            warned = false;
            trainSpot = null;
            trainTicks = 0;
            prankWait = 0;
            if (running != Action.MINE) stopDigging();
        }
        // Приседает, когда отдыхает, крадётся вместе с игроком или «здоровается» шифтом.
        boolean sneakAlong = target != null && target.isShiftKeyDown() && body.distanceTo(target) < 8
                && (action == Action.FOLLOW || action == Action.WATCH || action == Action.APPROACH);
        boolean wiggle = ticks < wiggleUntil && (ticks / 4) % 2 == 0;
        boolean crouch = sneakAlong || wiggle || ticks < crouchUntil;
        body.setPose(crouch ? Pose.CROUCHING : Pose.STANDING);
        body.setSitting((action == Action.REST || ticks < sitUntil) && body.onGround() && !body.isInWater() && !crouch);
        // Скучающий игрок иногда подпрыгивает на месте.
        if (movement.arrived() && body.onGround() && !body.gesturing() && !body.sitting()
                && (action == Action.IDLE || action == Action.WATCH || action == Action.STAY)
                && body.getRandom().nextInt(600) == 0) {
            body.getJumpControl().jump();
        }
        // Стоя без дела, иногда чешет голову, потягивается или разглядывает руку.
        if ((action == Action.IDLE || action == Action.WATCH || action == Action.STAY || action == Action.WALK)
                && movement.arrived() && !body.gesturing() && body.getRandom().nextInt(140) == 0) {
            Gesture[] habits = {Gesture.SCRATCH, Gesture.STRETCH, Gesture.LOOK_HAND, Gesture.SHRUG,
                    Gesture.TAP_FOOT, Gesture.SWAY};
            body.play(habits[body.getRandom().nextInt(habits.length)]);
        }

        if (commandBehavior(level, action)) return;
        switch (action) {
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
                    if (action == Action.FOLLOW && movement.hopeless() && distance > 10 && target.onGround()) {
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
            case WALK -> wander(level, false, target);
            case EXPLORE -> wander(level, true, target);
            case OBSERVE -> observe();
            case DEFEND -> {
                if (target != null) attack(level, perception.hunterOf(body, target.getUUID()), 14);
            }
            case GUARD -> guard(level, target);
            case WARN -> warn(target);
            case SHARE_FOOD -> shareFood(level, target);
            case TORCH -> placeTorch(level, target);
            case DELIVER -> deliver(level, target);
            case COLLECT -> {
                ItemEntity wanted = perception.wantedItem;
                if (wanted == null || !wanted.isAlive()) break;
                movement.look(wanted, 2);
                if (body.distanceTo(wanted) < 1.2) movement.stop();
                else {
                    movement.go(wanted.position(), Movement.Gait.WALK);
                    if (movement.hopeless()) brain.failed(action);
                }
            }
            case FLOWER -> {
                // Пока он шёл, на этом месте могли поставить другой блок.
                BlockPos flower = scanner.flower();
                if (flower == null || !BlockScanner.isFlower(level, flower)) {
                    scanner.forgetFlower();
                    break;
                }
                Vec3 spot = Vec3.atBottomCenterOf(flower);
                movement.look(spot.add(0, 0.3, 0), 2);
                if (body.distanceToSqr(spot) < 4) {
                    movement.stop();
                    body.swingForAttack(InteractionHand.MAIN_HAND);
                    level.destroyBlock(flower, true, body);
                    brain.onEvent(Event.world(Event.Type.PICKED_FLOWER, ""));
                    body.play(Gesture.LOOK_HAND);
                    scanner.forgetFlower();
                    nextFlowerAllowed = ticks + 20 * 300;
                } else {
                    movement.go(spot, Movement.Gait.WALK);
                    if (movement.hopeless()) brain.failed(action);
                }
            }
            case TRAIN -> train(level);
            case MINE -> mine(level);
            case BUILD -> build(level);
            case SENTRY -> sentry(target);
            case PRANK -> prank(level, target);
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
            case RETALIATE -> {
                // Бьёт в ответ, пока игрок рядом; выбранный игрок уже в target.
                if (target != null) attack(level, target, 12);
            }
            case SLAP -> {
                // Один удар и всё: после него цель снимается.
                if (target != null && attack(level, target, 20)) decision = new Decision(Action.IDLE, null);
            }
            case DOWNED -> movement.stop();
        }
    }

    /** Характеристики по навыкам. */
    private void applyGrowth(DenchikEntity target, boolean heal) {
        var growth = brain.growth();
        double vitality = growth.skill(Growth.Skill.VITALITY);
        double strength = growth.skill(Growth.Skill.STRENGTH);
        double agility = growth.skill(Growth.Skill.AGILITY);
        // Уровень тоже понемногу прибавляет здоровье и силу.
        double bonus = (growth.level() - 1) * 0.1;
        DenchikEntity attributes = target;
        attributes.getAttribute(Attributes.MAX_HEALTH).setBaseValue(20 + 2 * vitality + bonus * 2);
        attributes.getAttribute(Attributes.ATTACK_DAMAGE).setBaseValue(2 + 0.5 * strength + bonus);
        attributes.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0.3 + 0.005 * agility);
        attributes.setCustomName(Component.literal("Дэнчик · ур. " + growth.level()));
        if (heal) attributes.setHealth(attributes.getMaxHealth());
    }

    /** Повышение уровня: вспышка радости, полное здоровье и новое имя. */
    private void levelUp() {
        growthSeen = brain.growth().version();
        applyGrowth(body, true);
        health = body.getHealth();
        ((ServerLevel) body.level()).sendParticles(ParticleTypes.HAPPY_VILLAGER,
                body.getX(), body.getY() + 1.2, body.getZ(), 18, 0.5, 0.7, 0.5, 0.0);
        if (!brain.downed()) body.play(Gesture.CHEER);
    }

    /** Просьба из меню заданий. */
    public boolean onJobRequest(ServerPlayer player, String resource, int amount) {
        if (body == null || brain.downed()) return false;
        // Кнопки меню просьб: те же действия, что понимает нейросеть. «Иди сюда» работает и издалека.
        if (REQUESTS.containsKey(resource)) {
            if (!resource.equals("come") && !near(player, 40)) return false;
            boolean done = execute(player, new Persona.Reply("", resource, "", amount, ""), true);
            if (done) {
                String hint = REQUESTS.get(resource);
                if (!hint.isEmpty()) {
                    brain.clearSpeech();
                    deliver(hint, player);
                }
            } else if (!brain.hasSpeech()) {
                brain.refuse(name(player));
            }
            return done;
        }
        if (!near(player, 40)) return false;
        if (resource.equals("cancel")) {
            endCommands();
            stopDigging();
            brain.cancelJob();
            mining = null;
            return true;
        }
        if (resource.equals("place")) {
            return startBuild(player, amount);
        }
        if (!MiningJob.RESOURCES.containsKey(resource)) return false;
        boolean allowed = false;
        for (int option : MiningJob.AMOUNTS) allowed |= option == amount;
        if (!allowed) return false;
        if (brain.startJob(player.getUUID(), name(player), resource, amount)) {
            mining = null;
            urgent = true;
            body.play(Gesture.NOD);
            return true;
        }
        body.play(Gesture.SHAKE);
        return false;
    }

    /** Блок, который можно спокойно поставить: твёрдый, без инвентаря и без падения. Факелы берегутся. */
    private static boolean placeable(ItemStack stack) {
        if (stack.isEmpty() || !(stack.getItem() instanceof net.minecraft.world.item.BlockItem item)) return false;
        net.minecraft.world.level.block.Block block = item.getBlock();
        if (block instanceof net.minecraft.world.level.block.EntityBlock
                || block instanceof net.minecraft.world.level.block.FallingBlock
                || block == Blocks.TNT) {
            return false;
        }
        // Только обычные строительные блоки, судя по названию: так не нужно проверять форму блока.
        String name = BuiltInRegistries.BLOCK.getKey(block).getPath();
        for (String bad : new String[] {"torch", "sign", "door", "button", "pressure", "rail", "carpet", "flower",
                "sapling", "lever", "ladder", "vine", "banner", "bed", "head", "skull", "pane", "bars", "fence",
                "wall_", "trapdoor", "candle", "lantern", "chain", "plate", "glass_pane", "farmland", "leaves",
                "grass", "fern", "mushroom", "coral", "pot", "cake", "web", "fire", "portal", "spawner", "anvil"}) {
            if (name.contains(bad)) return false;
        }
        for (String good : new String[] {"stone", "planks", "_log", "_wood", "brick", "dirt", "cobble", "deepslate",
                "concrete", "terracotta", "granite", "diorite", "andesite", "tuff", "sandstone", "obsidian",
                "netherrack", "blackstone", "basalt", "wool", "glass", "slab", "stairs", "block", "ore"}) {
            if (name.contains(good)) return true;
        }
        return false;
    }

    private int placeableIndex() {
        for (int i = 0; i < backpack.size(); i++) {
            if (placeable(backpack.get(i))) return i;
        }
        return -1;
    }

    /** Просьба «поставь блоки»: линия от места, куда смотрит игрок, не больше max штук. */
    private boolean startBuild(ServerPlayer player, int max) {
        if (max < 1 || max > 64) return false;
        if (!brain.startBuild(player.getUUID(), name(player))) {
            body.play(Gesture.SHAKE);
            return false;
        }
        plan.clear();
        planned = 0;
        placedCount = 0;
        net.minecraft.world.phys.HitResult hit = player.pick(6.0, 1.0f, false);
        if (hit instanceof net.minecraft.world.phys.BlockHitResult block
                && hit.getType() == net.minecraft.world.phys.HitResult.Type.BLOCK
                && block.getDirection() != net.minecraft.core.Direction.DOWN) {
            net.minecraft.core.Direction face = block.getDirection();
            net.minecraft.core.Direction along = face.getAxis().isHorizontal() ? face : player.getDirection();
            BlockPos at = block.getBlockPos().relative(face);
            int count = Math.min(max, 16);
            for (int i = 0; i < count; i++) {
                plan.add(at);
                at = at.relative(along);
            }
        }
        urgent = true;
        body.play(Gesture.NOD);
        return true;
    }

    private void build(ServerLevel level) {
        if (brain.building() == null) return;
        if (plan.isEmpty()) {
            movement.stop();
            brain.finishBuild(placedCount, "spot");
            return;
        }
        int i = placeableIndex();
        if (i < 0 || planned >= plan.size()) {
            movement.stop();
            brain.finishBuild(placedCount, placedCount == 0 ? "noblocks" : "");
            plan.clear();
            return;
        }
        BlockPos pos = plan.get(planned);
        if (!level.getBlockState(pos).canBeReplaced() || level.getFluidState(pos).is(net.minecraft.tags.FluidTags.LAVA)) {
            planned++;
            return;
        }
        Vec3 center = Vec3.atBottomCenterOf(pos);
        movement.look(center, 4);
        if (body.distanceToSqr(center) > 3.5 * 3.5) {
            movement.go(center, Movement.Gait.WALK);
            if (movement.hopeless()) {
                movement.stop();
                brain.finishBuild(placedCount, placedCount == 0 ? "spot" : "");
                plan.clear();
            }
            return;
        }
        movement.stop();
        if (ticks < nextPlace) return;
        net.minecraft.world.level.block.state.BlockState state = ((net.minecraft.world.item.BlockItem)
                backpack.get(i).getItem()).getBlock().defaultBlockState();
        if (!level.isUnobstructed(state, pos, net.minecraft.world.phys.shapes.CollisionContext.empty())) {
            planned++; // кто-то стоит на месте, пропускает клетку
            return;
        }
        nextPlace = ticks + 8;
        body.swingForAttack(InteractionHand.MAIN_HAND);
        level.setBlockAndUpdate(pos, state);
        level.playSound(null, pos, state.getSoundType().getPlaceSound(),
                net.minecraft.sounds.SoundSource.BLOCKS, 1.0f, 0.8f);
        backpack.get(i).shrink(1);
        if (backpack.get(i).isEmpty()) backpack.remove(i);
        placedCount++;
        planned++;
    }

    /** Подходит к игроку со стороны, противоположной обрыву, делает невинный вид и толкает. */
    private void prank(ServerLevel level, ServerPlayer victim) {
        Perception.Ledge ledge = victim == null ? null : perception.ledgeOf(victim.getUUID());
        if (ledge == null || ledge.depth() < 3) {
            brain.abortPrank();
            return;
        }
        double sideX = body.getX() - victim.getX();
        double sideZ = body.getZ() - victim.getZ();
        boolean behind = sideX * ledge.dx() + sideZ * ledge.dz() < -0.3;
        if (body.distanceTo(victim) > 2.2 || !behind) {
            movement.look(victim, 2);
            movement.go(victim.position().subtract(ledge.dx() * 1.3, 0, ledge.dz() * 1.3), Movement.Gait.WALK);
            if (movement.hopeless()) {
                brain.failed(Action.PRANK);
                brain.abortPrank();
            }
            return;
        }
        movement.stop();
        movement.look(victim, 2);
        if (prankWait == 0) prankWait = 10 + body.getRandom().nextInt(15); // делает вид, что ничего не замышляет
        if (--prankWait > 0) return;
        prankWait = 0;
        body.swingForAttack(InteractionHand.MAIN_HAND);
        body.doHurtTarget(level, victim);
        victim.push(ledge.dx() * 0.6, 0.2, ledge.dz() * 0.6); // толчок в сторону обрыва
        event(Event.Type.PRANKED, victim, "");
        decision = new Decision(Action.IDLE, null);
    }

    // ------------------------------------------------------------------ самостоятельное выживание

    private int toolTier() {
        int tier = 0;
        for (ItemStack stack : backpack) {
            if (stack.is(net.minecraft.world.item.Items.STONE_PICKAXE)) return 2;
            if (stack.is(net.minecraft.world.item.Items.WOODEN_PICKAXE)) tier = 1;
        }
        return tier;
    }

    private int count(java.util.function.Predicate<ItemStack> what) {
        int n = 0;
        for (ItemStack stack : backpack) if (what.test(stack)) n += stack.getCount();
        return n;
    }

    private void take(java.util.function.Predicate<ItemStack> what, int n) {
        for (ItemStack stack : new ArrayList<>(backpack)) {
            if (n <= 0) break;
            if (!what.test(stack)) continue;
            int used = Math.min(n, stack.getCount());
            stack.shrink(used);
            n -= used;
            if (stack.isEmpty()) backpack.remove(stack);
        }
    }

    /** Кладёт в рюкзак, объединяя со стопкой; если места нет, роняет под ноги. */
    private void stash(ItemStack stack) {
        for (ItemStack kept : backpack) {
            if (ItemStack.isSameItemSameComponents(kept, stack)) {
                int room = kept.getMaxStackSize() - kept.getCount();
                int moved = Math.min(room, stack.getCount());
                kept.grow(moved);
                stack.shrink(moved);
            }
        }
        if (stack.isEmpty()) return;
        if (backpack.size() < BACKPACK_SIZE) backpack.add(stack);
        else perception.ignore(body.spawnAtLocation((ServerLevel) body.level(), stack));
    }

    private static boolean isLog(ItemStack stack) {
        return path(stack).endsWith("_log");
    }

    private static boolean isCobble(ItemStack stack) {
        return stack.is(net.minecraft.world.item.Items.COBBLESTONE) || stack.is(net.minecraft.world.item.Items.COBBLED_DEEPSLATE);
    }

    /** Мастерит инструменты из добытого: сначала деревянные, потом каменные. Рецепты зашиты в код. */
    private void craftTools() {
        if (body == null) return;
        net.minecraft.world.item.Item[] wood = {net.minecraft.world.item.Items.WOODEN_PICKAXE,
                net.minecraft.world.item.Items.WOODEN_SWORD, net.minecraft.world.item.Items.WOODEN_AXE,
                net.minecraft.world.item.Items.WOODEN_SHOVEL};
        net.minecraft.world.item.Item[] stone = {net.minecraft.world.item.Items.STONE_PICKAXE,
                net.minecraft.world.item.Items.STONE_SWORD, net.minecraft.world.item.Items.STONE_AXE,
                net.minecraft.world.item.Items.STONE_SHOVEL};
        int[] planksCost = {3, 2, 3, 1};
        int[] sticksCost = {2, 1, 2, 1};
        int made = 0;
        boolean stoneTier = toolTier() == 1 && count(Companion::isCobble) >= 3;
        net.minecraft.world.item.Item[] set = stoneTier ? stone : wood;
        for (int i = 0; i < set.length; i++) {
            net.minecraft.world.item.Item wanted = set[i];
            if (count(s -> s.is(wanted)) > 0) continue;
            // Материал: доски или булыжник, палки из досок.
            if (stoneTier ? count(Companion::isCobble) < planksCost[i] : false) continue;
            if (!makeSticks(sticksCost[i])) continue;
            if (stoneTier) {
                take(Companion::isCobble, planksCost[i]);
            } else if (!makePlanks(planksCost[i])) {
                continue;
            } else {
                take(s -> s.is(net.minecraft.world.item.Items.OAK_PLANKS), planksCost[i]);
            }
            take(s -> s.is(net.minecraft.world.item.Items.STICK), sticksCost[i]);
            stash(new ItemStack(set[i]));
            made++;
        }
        if (made == 0) return;
        body.play(Gesture.CHEER);
        equipWeapon();
        brain.onEvent(Event.world(Event.Type.CRAFTED, stoneTier ? "stone" : "wood"));
    }

    private boolean makePlanks(int need) {
        int have = count(s -> s.is(net.minecraft.world.item.Items.OAK_PLANKS));
        while (have < need && count(Companion::isLog) > 0) {
            take(Companion::isLog, 1);
            stash(new ItemStack(net.minecraft.world.item.Items.OAK_PLANKS, 4));
            have += 4;
        }
        return have >= need;
    }

    /** Палки: 2 доски дают 4 палки. */
    private boolean makeSticks(int need) {
        int have = count(s -> s.is(net.minecraft.world.item.Items.STICK));
        while (have < need) {
            if (!makePlanks(2)) return false;
            take(s -> s.is(net.minecraft.world.item.Items.OAK_PLANKS), 2);
            stash(new ItemStack(net.minecraft.world.item.Items.STICK, 4));
            have += 4;
        }
        return true;
    }

    private void stopDigging() {
        if (mining != null && mining.target != null && body != null) {
            ((ServerLevel) body.level()).destroyBlockProgress(body.getId(), mining.target, -1);
            mining.dig = 0;
        }
    }

    /** Добыча по просьбе: ищет ближайший блок, подходит, копает и подбирает выпавшее. */
    private void mine(ServerLevel level) {
        Brain.Job job = brain.job();
        if (job == null) {
            stopDigging();
            mining = null;
            return;
        }
        if (mining == null || !mining.resource.equals(job.resource())) mining = new MiningJob(job.resource());
        if (backpack.size() >= BACKPACK_SIZE) {
            brain.jobFailed("full");
            mining = null;
            return;
        }
        // Сразу после удара собирает выпавшее.
        if (ticks < mining.collectUntil) {
            ItemEntity drop = null;
            for (ItemEntity item : perception.nearbyItems()) {
                if (item.isRemoved() || body.distanceTo(item) > 7
                        || perception.claim(body, item, ticks) == Perception.Claim.NONE) continue;
                if (drop == null || body.distanceToSqr(item) < body.distanceToSqr(drop)) drop = item;
            }
            if (drop != null) {
                movement.look(drop, 2);
                if (body.distanceTo(drop) > 1.0) movement.go(drop.position(), Movement.Gait.WALK);
                return;
            }
        }
        if (!mining.find(level, body.blockPosition())) {
            if (!mining.exhausted) {
                movement.stop();
                return;
            }
            // Рядом ничего нет: уходит искать дальше, всего четыре попытки.
            if (mining.rounds >= 3) {
                brain.jobFailed("none");
                mining = null;
                return;
            }
            if (mining.roam == null) {
                mining.roam = LandRandomPos.getPos(body, 16, 6);
                if (mining.roam == null) {
                    mining.nextRound();
                    return;
                }
            }
            movement.go(mining.roam, Movement.Gait.WALK);
            movement.glanceAround(level, true);
            if (body.distanceToSqr(mining.roam) < 4 || movement.hopeless()) mining.nextRound();
            return;
        }
        Vec3 center = Vec3.atCenterOf(mining.target);
        boolean close = body.getEyePosition().distanceToSqr(center) < 4.2 * 4.2 && mining.canSee(level, body);
        if (!close) {
            movement.look(center, 2);
            movement.go(Vec3.atBottomCenterOf(mining.stand), Movement.Gait.WALK);
            if (movement.hopeless()) mining.reject();
            return;
        }
        movement.stop();
        movement.look(center, 2);
        if (mining.dig == 0) {
            float hardness = level.getBlockState(mining.target).getDestroySpeed(level, mining.target);
            mining.need = Math.max(12, Math.min(100, (int) (hardness * 14)));
        }
        mining.dig++;
        if (mining.dig % 6 == 1) body.swingForAttack(InteractionHand.MAIN_HAND);
        level.destroyBlockProgress(body.getId(), mining.target, Math.min(9, mining.dig * 10 / mining.need));
        if (mining.dig < mining.need) return;
        level.destroyBlockProgress(body.getId(), mining.target, -1);
        // Выпадает то, что дала бы настоящая кирка: у заданий игрока железная, у самостоятельных — его собственная.
        net.minecraft.world.item.ItemStack tool = job.player() != null
                ? new ItemStack(net.minecraft.world.item.Items.IRON_PICKAXE)
                : toolTier() >= 2 ? new ItemStack(net.minecraft.world.item.Items.STONE_PICKAXE)
                : toolTier() == 1 ? new ItemStack(net.minecraft.world.item.Items.WOODEN_PICKAXE) : ItemStack.EMPTY;
        net.minecraft.world.level.block.state.BlockState broken = level.getBlockState(mining.target);
        net.minecraft.world.level.block.entity.BlockEntity entity = level.getBlockEntity(mining.target);
        level.destroyBlock(mining.target, false, body);
        net.minecraft.world.level.block.Block.dropResources(broken, level, mining.target, entity, body, tool);
        mining.done();
        mining.collectUntil = ticks + 50;
        brain.onEvent(Event.world(Event.Type.MINED, job.resource()));
        brain.jobProgress(1);
        urgent = true;
    }

    /** Тренировка: бегает по кругу и машет рукой, как будто бьёт невидимого врага. */
    private void train(ServerLevel level) {
        if (trainSpot == null || body.distanceToSqr(trainSpot) < 2.5 || movement.hopeless()) {
            movement.stop();
            if (trainSpot != null) {
                trainSpot = null;
                trainPause = ticks + 30 + body.getRandom().nextInt(30);
            }
            if (ticks >= trainPause) {
                trainSpot = LandRandomPos.getPos(body, 7, 3);
                if (trainSpot == null) {
                    brain.failed(Action.TRAIN);
                    return;
                }
            } else {
                // Серия ударов в воздух с прыжками.
                if (ticks % 7 == 0) body.swingForAttack(InteractionHand.MAIN_HAND);
                if (ticks % 25 == 0 && body.onGround()) body.getJumpControl().jump();
                if (ticks % 20 == 0) {
                    double yaw = Math.toRadians(body.getRandom().nextInt(360));
                    movement.look(new Vec3(body.getX() - Math.sin(yaw) * 4, body.getEyeY(), body.getZ() + Math.cos(yaw) * 4), 20);
                }
            }
        } else {
            movement.go(trainSpot, Movement.Gait.SPRINT);
        }
        if (++trainTicks % 100 == 0) {
            String[] focus = {"STRENGTH", "AGILITY", "SPIRIT"};
            brain.onEvent(Event.world(Event.Type.TRAINED, focus[(trainTicks / 100) % 3]));
        }
    }

    /** Прогулка рядом или разведка: дошёл до места, осмотрелся, выбрал следующее. */
    private void wander(ServerLevel level, boolean explore, ServerPlayer companion) {
        if (wanderTarget != null) {
            movement.go(wanderTarget, Movement.Gait.WALK);
            movement.glanceAround(level, true);
            boolean there = body.distanceToSqr(wanderTarget) < 3;
            boolean failed = movement.hopeless() || ticks > wanderGiveUp;
            if (there || failed) {
                wanderTarget = null;
                movement.stop();
                nextWander = ticks + (explore ? 30 : 60) + body.getRandom().nextInt(60);
                if (there && !explore) brain.onEvent(Event.world(Event.Type.STROLLED, ""));
            }
        } else {
            movement.glanceAround(level, false);
            if (ticks >= nextWander) {
                wanderTarget = explore ? unexploredSpot(companion) : nearbySpot(companion);
                wanderGiveUp = ticks + (explore ? 360 : 200);
                if (wanderTarget == null) nextWander = ticks + 20;
            }
        }
    }

    private Vec3 nearbySpot(ServerPlayer companion) {
        Vec3 spot = LandRandomPos.getPos(body, 8, 4);
        return spot != null && withinLeash(spot, companion) ? spot : null;
    }

    /** Из нескольких случайных точек берёт ту, где бывал реже всего. */
    private Vec3 unexploredSpot(ServerPlayer companion) {
        List<Vec3> spots = new ArrayList<>();
        List<int[]> cells = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            Vec3 spot = LandRandomPos.getPos(body, 20, 7);
            if (spot == null || !withinLeash(spot, companion)) continue;
            spots.add(spot);
            cells.add(new int[]{(int) Math.floor(spot.x), (int) Math.floor(spot.z)});
        }
        int best = brain.pickSpot(dimension, cells);
        if (best < 0) {
            brain.failed(Action.EXPLORE);
            return null;
        }
        return spots.get(best);
    }

    private boolean withinLeash(Vec3 spot, ServerPlayer companion) {
        if (companion == null) return true;
        double leash = brain.leash(companion.getUUID());
        return companion.position().distanceToSqr(spot) <= leash * leash;
    }

    private void observe() {
        LivingEntity interest = perception.interest;
        if (interest == null || !interest.isAlive()) return;
        movement.look(interest, 2);
        if (body.distanceTo(interest) > 4.5) {
            movement.go(interest.position(), Movement.Gait.WALK);
            if (movement.hopeless()) {
                perception.markObserved(interest, ticks);
                brain.failed(Action.OBSERVE);
            }
            return;
        }
        movement.stop();
        if (++observeTicks >= 60) {
            observeTicks = 0;
            perception.markObserved(interest, ticks);
            brain.onEvent(Event.world(Event.Type.OBSERVED, path(interest)));
        }
    }

    /** Насторожился: следит за угрозой и, если вооружён, встаёт между ней и игроком. */
    private void guard(ServerLevel level, ServerPlayer companion) {
        if (threat == null || !threat.isAlive()) {
            movement.stop();
            movement.glanceAround(level, false);
            return;
        }
        movement.look(threat, 2);
        if (companion == null || weaponIndex() < 0 || body.distanceTo(companion) > 12) {
            movement.stop();
            return;
        }
        Vec3 toThreat = threat.position().subtract(companion.position());
        if (toThreat.lengthSqr() < 0.01) return;
        Vec3 post = companion.position().add(toThreat.normalize().scale(2));
        if (body.distanceToSqr(post) > 2.0) movement.go(post, Movement.Gait.WALK);
        else movement.stop();
    }

    /** Показывает пальцем на моба, которого игрок не видит. */
    private void warn(ServerPlayer target) {
        LivingEntity mob = target == null ? null : perception.lurker(target.getUUID());
        if (warned) return;
        if (mob == null) {
            brain.failed(Action.WARN);
            return;
        }
        warned = true;
        movement.stop();
        movement.look(mob, 40);
        body.play(Gesture.POINT);
        event(Event.Type.WARNED, target, path(mob));
    }

    /** true, когда игрок на расстоянии вытянутой руки. */
    private boolean reach(ServerPlayer target, Action action) {
        if (target == null) {
            brain.failed(action);
            return false;
        }
        movement.look(target, 2);
        if (body.distanceTo(target) <= 2.5) {
            movement.stop();
            return true;
        }
        movement.go(target.position(), Movement.Gait.SPRINT);
        if (movement.hopeless()) brain.failed(action);
        return false;
    }

    private void shareFood(ServerLevel level, ServerPlayer target) {
        if (!reach(target, Action.SHARE_FOOD)) return;
        int i = foodIndex();
        if (i < 0) {
            brain.failed(Action.SHARE_FOOD);
            return;
        }
        give(level, target, backpack.get(i).split(1));
        if (backpack.get(i).isEmpty()) backpack.remove(i);
        body.swingForAttack(InteractionHand.MAIN_HAND);
        event(Event.Type.HELPED_FOOD, target, "");
        decision = new Decision(Action.IDLE, null);
    }

    private void deliver(ServerLevel level, ServerPlayer target) {
        if (!reach(target, Action.DELIVER)) return;
        if (loot.isEmpty()) {
            brain.failed(Action.DELIVER);
            return;
        }
        for (ItemStack stack : new ArrayList<>(backpack)) {
            if (!loot.contains(stack)) continue;
            backpack.removeIf(kept -> kept == stack);
            give(level, target, stack);
        }
        loot.clear();
        body.swingForAttack(InteractionHand.MAIN_HAND);
        event(Event.Type.HELPED_DELIVER, target, "");
        decision = new Decision(Action.IDLE, null);
    }

    /** Кладёт предмет игроку в инвентарь, а что не влезло — к его ногам. */
    private void give(ServerLevel level, ServerPlayer player, ItemStack stack) {
        player.getInventory().add(stack);
        if (!stack.isEmpty()) perception.ignore(player.spawnAtLocation(level, stack));
    }

    private static boolean canPlaceTorch(ServerLevel level, BlockPos pos) {
        return level.getBlockState(pos).isAir() && Blocks.TORCH.defaultBlockState().canSurvive(level, pos);
    }

    private void placeTorch(ServerLevel level, ServerPlayer target) {
        movement.stop();
        BlockPos pos = body.blockPosition();
        int i = torchIndex();
        if (i < 0 || !canPlaceTorch(level, pos)) {
            brain.failed(Action.TORCH);
            return;
        }
        movement.look(Vec3.atBottomCenterOf(pos), 10);
        body.swingForAttack(InteractionHand.MAIN_HAND);
        level.setBlockAndUpdate(pos, Blocks.TORCH.defaultBlockState());
        backpack.get(i).shrink(1);
        if (backpack.get(i).isEmpty()) backpack.remove(i);
        if (target != null) event(Event.Type.HELPED_TORCH, target, "");
        else brain.onEvent(Event.world(Event.Type.HELPED_TORCH, ""));
        decision = new Decision(Action.IDLE, null);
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
        perception.moved();
        urgent = true;
    }

    // ------------------------------------------------------------------ рюкзак

    /** Подбирает то, до чего дотянулся, как игрок. */
    private void touchItems() {
        if (showItemUntil != 0 && ticks >= showItemUntil) {
            showItemUntil = 0;
            body.setItemSlot(EquipmentSlot.OFFHAND, ItemStack.EMPTY);
        }
        if (brain.downed()) return;
        for (ItemEntity item : perception.nearbyItems()) {
            if (item.isRemoved() || item.hasPickUpDelay() || !near(item, REACH)) continue;
            Perception.Claim claim = perception.claim(body, item, ticks);
            if (claim != Perception.Claim.NONE && pickUp(item, claim == Perception.Claim.GIFT)) {
                return; // по одной вещи за тик
            }
        }
    }

    private boolean pickUp(ItemEntity item, boolean gift) {
        ItemStack rest = item.getItem().copy();
        ItemStack sample = rest.copyWithCount(1);
        String id = path(sample);
        ServerPlayer giver = gift && item.getOwner() instanceof ServerPlayer player ? player : null;
        // Найденное он может потом отнести игроку; подарки, оружие, еду и факелы оставляет себе.
        boolean spare = giver == null && !isWeapon(sample) && !isGoodFood(sample) && !id.equals("torch")
                && !isArmorUpgrade(sample);

        int before = rest.getCount();
        for (ItemStack kept : backpack) {
            if (loot.contains(kept) != spare || !ItemStack.isSameItemSameComponents(kept, rest)) continue;
            int moved = Math.min(rest.getCount(), kept.getMaxStackSize() - kept.getCount());
            if (moved > 0) {
                kept.grow(moved);
                rest.shrink(moved);
            }
        }
        if (!rest.isEmpty() && backpack.size() < BACKPACK_SIZE) {
            ItemStack added = rest.copy();
            // Подаренное оружие кладёт первым, чтобы сразу взять в руку.
            backpack.add(giver != null && isWeapon(added) ? 0 : backpack.size(), added);
            if (spare) loot.add(added);
            rest.setCount(0);
        }
        int taken = before - rest.getCount();
        if (taken == 0) {
            if (giver != null) brain.onEvent(Event.world(Event.Type.BACKPACK_FULL, id));
            return false;
        }

        body.take(item, taken);
        body.playSound(SoundEvents.ITEM_PICKUP, 0.5f, 0.9f + body.getRandom().nextFloat() * 0.4f);
        if (rest.isEmpty()) item.discard();
        else item.setItem(rest);
        if (perception.wantedItem == item) perception.wantedItem = null;
        equipWeapon();
        equipArmor();
        reactToItem(sample, id, giver);
        urgent = true;
        return true;
    }

    /** Разглядывает находку, жестикулирует и комментирует. */
    private void reactToItem(ItemStack sample, String id, ServerPlayer giver) {
        boolean calm = brain.threat().level() == ThreatDetector.Level.CALM;
        if (calm) {
            // Только копия для вида: настоящий предмет уже в рюкзаке.
            body.setItemSlot(EquipmentSlot.OFFHAND, sample.copy());
            body.setDropChance(EquipmentSlot.OFFHAND, 0.0f);
            showItemUntil = ticks + 40;
        }
        if (giver != null && ItemKinds.isNice(id)) {
            Event.Type type = isWeapon(sample) ? Event.Type.GIFT_WEAPON
                    : isGoodFood(sample) ? Event.Type.GIFT_FOOD : Event.Type.GIFT;
            event(type, giver, id);
            return;
        }
        brain.onEvent(giver == null ? Event.world(Event.Type.PICKED_ITEM, id)
                : new Event(Event.Type.PICKED_ITEM, giver.getUUID(), name(giver), id));
        if (!calm || body.gesturing()) return;
        String kind = ItemKinds.of(id);
        body.play(ItemKinds.isValuable(id) ? Gesture.CHEER
                : kind.equals("bad_food") || kind.equals("explosive") ? Gesture.SHAKE
                : kind.equals("junk") ? Gesture.SHRUG : Gesture.LOOK_HAND);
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

    private int torchIndex() {
        for (int i = 0; i < backpack.size(); i++) {
            if (path(backpack.get(i)).equals("torch")) return i;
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

    // ------------------------------------------------------------------ броня

    private static final EquipmentSlot[] ARMOR_SLOTS =
            {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};

    /** Слот, в который идёт предмет, или null, если это не броня. */
    private static EquipmentSlot armorSlot(ItemStack stack) {
        String name = path(stack);
        if (name.endsWith("_helmet")) return EquipmentSlot.HEAD;
        if (name.endsWith("_chestplate")) return EquipmentSlot.CHEST;
        if (name.endsWith("_leggings")) return EquipmentSlot.LEGS;
        if (name.endsWith("_boots")) return EquipmentSlot.FEET;
        return null;
    }

    /** Эта броня лучше, чем надетая и чем лежащая в рюкзаке для того же слота. */
    private boolean isArmorUpgrade(ItemStack stack) {
        EquipmentSlot slot = armorSlot(stack);
        if (slot == null || body == null) return false;
        int best = armorRank(body.getItemBySlot(slot));
        for (ItemStack kept : backpack) if (armorSlot(kept) == slot) best = Math.max(best, armorRank(kept));
        return armorRank(stack) > best;
    }

    private static int armorRank(ItemStack stack) {
        if (stack.isEmpty()) return 0;
        String name = path(stack);
        if (name.startsWith("netherite")) return 6;
        if (name.startsWith("diamond")) return 5;
        if (name.startsWith("iron")) return 4;
        if (name.startsWith("chainmail") || name.startsWith("copper")) return 3;
        if (name.startsWith("golden") || name.startsWith("turtle")) return 2;
        return 1;
    }

    private int wornArmor() {
        if (body == null) return 0;
        int n = 0;
        for (EquipmentSlot slot : ARMOR_SLOTS) if (!body.getItemBySlot(slot).isEmpty()) n++;
        return n;
    }

    /** Надевает лучшую броню из рюкзака; снятая возвращается в рюкзак. */
    private void equipArmor() {
        if (body == null || brain.downed()) return;
        boolean changed = false;
        for (EquipmentSlot slot : ARMOR_SLOTS) {
            int best = -1;
            for (int i = 0; i < backpack.size(); i++) {
                ItemStack stack = backpack.get(i);
                if (armorSlot(stack) != slot) continue;
                if (best < 0 || armorRank(stack) > armorRank(backpack.get(best))) best = i;
            }
            if (best < 0) continue;
            ItemStack worn = body.getItemBySlot(slot);
            if (armorRank(backpack.get(best)) <= armorRank(worn)) continue;
            ItemStack wear = backpack.remove(best);
            body.setItemSlot(slot, wear);
            body.setDropChance(slot, 0.0f);
            if (!worn.isEmpty()) stash(worn.copy());
            changed = true;
        }
        if (!changed) return;
        body.play(Gesture.CHEER);
        brain.onEvent(Event.world(Event.Type.ARMORED, String.valueOf(wornArmor())));
    }

    /** Караул: стоит рядом с игроком и медленно оглядывает местность. */
    private void sentry(ServerPlayer target) {
        if (target == null) return;
        if (body.distanceTo(target) > 3.5) {
            movement.go(target.position(), Movement.Gait.WALK);
            return;
        }
        movement.stop();
        double angle = ticks / 45.0;
        movement.look(body.position().add(Math.cos(angle) * 8, 1.6, Math.sin(angle) * 8), 6);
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
        for (ItemStack stack : backpack) perception.ignore(at.spawnAtLocation(level, stack));
        backpack.clear();
        if (body != null) {
            for (EquipmentSlot slot : ARMOR_SLOTS) {
                ItemStack worn = body.getItemBySlot(slot);
                if (!worn.isEmpty()) perception.ignore(at.spawnAtLocation(level, worn.copy()));
                body.setItemSlot(slot, ItemStack.EMPTY);
            }
        }
        loot.clear();
        equipWeapon();
    }

    // ------------------------------------------------------------------ взаимодействия и события

    public void interact(ServerPlayer player, DenchikEntity clicked) {
        if (clicked != body || brain.downed()) return;
        movement.look(player, 40);
        ItemStack held = player.getMainHandItem();
        String item = path(held);
        if (item.endsWith("_pickaxe") && player.isShiftKeyDown()) {
            // Shift + ПКМ киркой: открыть меню заданий.
            if (brain.relation(player.getUUID(), name(player)).affinity >= -15
                    && ServerPlayNetworking.canSend(player, OpenJobsPayload.TYPE)) {
                ServerPlayNetworking.send(player, new OpenJobsPayload());
                body.play(Gesture.NOD);
            } else {
                body.play(Gesture.SHAKE);
            }
            return;
        }
        boolean gift = isWeapon(held) || isGoodFood(held) || GIFTS.contains(item);
        if (held.isEmpty() || (!gift && !(item.equals("stick") && player.isShiftKeyDown()))) {
            // Пустая рука или не подарок: гладит. Shift + пустая рука переключает режим.
            if (held.isEmpty() && player.isShiftKeyDown()) {
                if (brain.cycleMode(player.getUUID(), name(player))) {
                    event(Event.Type.MODE_CHANGED, player, brain.mode().name());
                    body.play(Gesture.NOD);
                } else {
                    body.play(Gesture.SHAKE);
                }
            } else {
                event(Event.Type.PET, player, "");
                boolean liked = brain.relation(player.getUUID(), name(player)).affinity >= -15;
                if (liked) wiggleUntil = ticks + 24;
                // Сердечки, если ему приятно, и тучка злости, если нет.
                ((ServerLevel) body.level()).sendParticles(liked ? ParticleTypes.HEART : ParticleTypes.ANGRY_VILLAGER,
                        body.getX(), body.getY() + 2.0, body.getZ(), liked ? 4 : 2, 0.3, 0.2, 0.3, 0.0);
            }
        } else if (item.equals("stick") && player.isShiftKeyDown()) {
            // Палка + Shift: попросить вещи назад. Отдаёт только тем, к кому хорошо относится.
            if (brain.relation(player.getUUID(), name(player)).affinity >= 0) dropBackpack();
        } else {
            Event.Type type = isWeapon(held) ? Event.Type.GIFT_WEAPON
                    : isGoodFood(held) ? Event.Type.GIFT_FOOD
                    : Event.Type.GIFT;
            if (backpack.size() >= BACKPACK_SIZE) return;
            // Факелы берёт всей пачкой, остальное по одному.
            int count = item.equals("torch") ? held.getCount() : 1;
            ItemStack taken = held.copyWithCount(count);
            if (!player.hasInfiniteMaterials()) held.shrink(count);
            backpack.add(type == Event.Type.GIFT_WEAPON ? 0 : backpack.size(), taken);
            equipWeapon();
            event(type, player, item);
        }
    }

    public boolean allowDamage(LivingEntity entity, DamageSource source) {
        if (entity != body || !brain.downed() || isForcedKill(source)) return true;
        if (source.getEntity() instanceof ServerPlayer player) {
            body.setPose(Pose.STANDING);
            body.setHealth(8);
            quietUntil = 0;
            event(Event.Type.WOKEN, player, "");
        }
        return false;
    }

    public void afterDamage(LivingEntity entity, DamageSource source) {
        if (body == null) return;
        if (entity == body) {
            if (brain.downed()) return;
            if (source.getEntity() instanceof ServerPlayer attacker) {
                event(Event.Type.HIT_ME, attacker, "");
            } else {
                brain.onEvent(Event.world(Event.Type.ME_HURT, source.getMsgId()));
                if (source.getEntity() != null) movement.look(source.getEntity(), 30);
            }
        } else if (entity instanceof ServerPlayer player && near(player, 24)) {
            boolean byMob = source.getEntity() instanceof Enemy;
            event(byMob ? Event.Type.PLAYER_ATTACKED : Event.Type.PLAYER_HURT, player, source.getMsgId());
            if (byMob && player.getHealth() < player.getMaxHealth() * 0.35f) {
                event(Event.Type.PLAYER_HURT, player, source.getMsgId());
            }
        }
    }

    public void onPlayerAttack(ServerPlayer player, Entity victim) {
        if (victim instanceof Enemy && near(victim, 24)) perception.playerAttacked(victim, player, ticks);
        if (victim != body && victim instanceof LivingEntity && !(victim instanceof Enemy)
                && !(victim instanceof ServerPlayer) && near(victim, 16)) {
            event(Event.Type.PLAYER_HIT_ANIMAL, player, path(victim));
        }
    }

    /** Игрок что-то делает с блоком: открывает сундук или достаёт опасную вещь. */
    public void onPlayerUseBlock(ServerPlayer player, BlockPos pos, ItemStack held) {
        if (!near(player, 16)) return;
        String item = path(held);
        if (item.equals("tnt") || item.equals("lava_bucket") || item.equals("flint_and_steel")) {
            event(Event.Type.PLAYER_DANGEROUS_ITEM, player, item);
            return;
        }
        String block = BuiltInRegistries.BLOCK.getKey(
                ((ServerLevel) player.level()).getBlockState(pos).getBlock()).getPath();
        if (block.endsWith("chest") || block.equals("barrel")) event(Event.Type.PLAYER_OPENED_CHEST, player, block);
        else if (held.getItem() instanceof net.minecraft.world.item.BlockItem && !player.isSpectator()) {
            event(Event.Type.PLAYER_PLACED, player, item);
        }
    }

    private static final int BED_RADIUS = 8;

    /** Кровать Дэнчика: вторая кровать, на которую игрок опирался при попытке уснуть (обе половинки). */
    private final Set<BlockPos> denBed = new java.util.HashSet<>();

    private static final class Watch {
        Vec3 last;
        int stare, idle, close;
        long stareAt = -100000, idleAt = -100000, closeAt = -100000;
    }

    private final Map<UUID, Watch> watches = new HashMap<>();

    /** Раз в полсекунды смотрит, не пялится ли кто-то на Дэнчика, не стоит ли без дела или вплотную. */
    private void watchPlayers() {
        if (body == null || brain.downed()) return;
        for (ServerPlayer player : ((ServerLevel) body.level()).players()) {
            if (player.isSpectator() || !player.isAlive() || player.isSleeping()) continue;
            Watch w = watches.computeIfAbsent(player.getUUID(), id -> new Watch());
            double distance = body.distanceTo(player);
            Vec3 now = player.position();
            boolean still = w.last != null && now.distanceToSqr(w.last) < 0.04;
            w.last = now;
            if (distance > 24) {
                w.stare = w.idle = w.close = 0;
                continue;
            }
            // Смотрит прямо на него: направление взгляда почти совпадает с направлением на Дэнчика.
            Vec3 toBody = body.getEyePosition().subtract(player.getEyePosition());
            boolean looking = distance <= 12 && toBody.length() > 0.1
                    && player.getLookAngle().dot(toBody.normalize()) > 0.985;
            w.stare = looking ? w.stare + 10 : 0;
            w.idle = still ? w.idle + 10 : 0;
            w.close = still && distance < 2.2 ? w.close + 10 : 0;
            if (w.close >= 20 * 8 && ticks - w.closeAt > 20 * 90) {
                w.closeAt = ticks;
                w.close = 0;
                event(Event.Type.CLOSE, player, "");
            } else if (w.stare >= 20 * 15 && ticks - w.stareAt > 20 * 120) {
                w.stareAt = ticks;
                w.stare = 0;
                event(Event.Type.STARED, player, "");
            } else if (w.idle >= 20 * 60 && ticks - w.idleAt > 20 * 180) {
                w.idleAt = ticks;
                w.idle = 0;
                event(Event.Type.LOITER, player, "");
            }
        }
    }

    /**
     * Спать можно, только если Дэнчик рядом (до 20 блоков) и для него есть вторая свободная кровать
     * в 8 блоках от вашей. Вызывается, когда игрок уже лёг: если нельзя, он сразу встаёт.
     */
    public boolean allowSleep(ServerPlayer player, BlockPos pos) {
        if (!sleepRule()) return true;
        ServerLevel level = (ServerLevel) player.level();
        if (body == null || brain.downed() || !body.isAlive() || !near(player, 20)) {
            player.sendSystemMessage(net.minecraft.network.chat.Component.literal(
                    "Без Дэнчика не уснуть: он должен быть рядом."));
            return false;
        }
        BlockPos own = bedHead(level, pos);
        for (BlockPos check : BlockPos.betweenClosed(pos.offset(-BED_RADIUS, -3, -BED_RADIUS),
                pos.offset(BED_RADIUS, 3, BED_RADIUS))) {
            net.minecraft.world.level.block.state.BlockState state = level.getBlockState(check);
            if (!(state.getBlock() instanceof net.minecraft.world.level.block.BedBlock)) continue;
            if (state.getValue(net.minecraft.world.level.block.BedBlock.PART)
                    != net.minecraft.world.level.block.state.properties.BedPart.HEAD) continue;
            if (check.equals(own) || state.getValue(net.minecraft.world.level.block.BedBlock.OCCUPIED)) continue;
            denBed.clear();
            denBed.add(check.immutable());
            denBed.add(check.relative(state.getValue(net.minecraft.world.level.block.BedBlock.FACING).getOpposite()));
            return true;
        }
        player.sendSystemMessage(net.minecraft.network.chat.Component.literal(
                "Дэнчику нужна своя кровать рядом (не дальше 8 блоков)."));
        event(Event.Type.BED_NEEDED, player, "");
        return false;
    }

    /** Изголовье кровати, на которой лежит игрок. */
    private static BlockPos bedHead(ServerLevel level, BlockPos pos) {
        net.minecraft.world.level.block.state.BlockState state = level.getBlockState(pos);
        if (state.getBlock() instanceof net.minecraft.world.level.block.BedBlock
                && state.getValue(net.minecraft.world.level.block.BedBlock.PART)
                == net.minecraft.world.level.block.state.properties.BedPart.FOOT) {
            return pos.relative(state.getValue(net.minecraft.world.level.block.BedBlock.FACING));
        }
        return pos;
    }

    /** Команда /denchik вернись: Дэнчик бежит к игроку. Возвращает ответ для чата. */
    public net.minecraft.network.chat.Component recall(ServerPlayer player) {
        net.minecraft.network.chat.Component text;
        if (body == null) {
            respawn(player);
            if (body == null) {
                return net.minecraft.network.chat.Component.literal("Дэнчика не удалось найти. Попробуйте ещё раз чуть позже.");
            }
            brain.recall(player.getUUID(), name(player));
            text = net.minecraft.network.chat.Component.literal("Дэнчик вас услышал и вернулся к вам. " + where());
        } else if (brain.downed()) {
            return net.minecraft.network.chat.Component.literal("Дэнчик без сознания и не может идти. Он лежит здесь: "
                    + where());
        } else if (!brain.recall(player.getUUID(), name(player))) {
            return net.minecraft.network.chat.Component.literal("Дэнчик вас услышал, но идти к вам не хочет. Он сейчас здесь: "
                    + where());
        } else {
            text = net.minecraft.network.chat.Component.literal("Дэнчик вас услышал и идет к вам. " + where());
            urgent = true;
            body.play(Gesture.WAVE);
        }
        return text;
    }

    private String where() {
        if (body == null) return "";
        BlockPos at = body.blockPosition();
        String dimension = body.level().dimension() == Level.NETHER ? "the_nether"
                : body.level().dimension() == Level.END ? "the_end" : "overworld";
        return "(" + at.getX() + ", " + at.getY() + ", " + at.getZ() + ", " + dimension + ")";
    }

    public void onPlayerSleep(ServerPlayer player) {
        if (near(player, 24)) event(Event.Type.PLAYER_SLEEP, player, "");
    }

    /** Вместо смерти Дэнчик ложится, пока игрок его не ударит. /kill и пустота действуют как обычно. */
    public boolean allowDeath(LivingEntity entity, DamageSource source) {
        if (entity != body || isForcedKill(source)) return true;
        body.setHealth(1);
        body.setPose(Pose.DYING);
        body.getNavigation().stop();
        if (source.getEntity() instanceof ServerPlayer player) event(Event.Type.KNOCKED_OUT, player, "");
        else brain.onEvent(Event.world(Event.Type.KNOCKED_OUT, source.getMsgId()));
        playFallSound();
        return false;
    }

    /** Лёг на бок: случайно кричит или издаёт звук смерти. Обычная реплика — после него. */
    private void playFallSound() {
        boolean scream = body.getRandom().nextBoolean();
        send(scream ? new SayPayload(SCREAM_TEXT, SayPayload.SCREAM) : new SayPayload("", SayPayload.DEATH));
        quietUntil = ticks + (scream ? 80 : 75);
    }

    private void send(SayPayload payload) {
        for (ServerPlayer player : ((ServerLevel) body.level()).players()) {
            if (body.distanceTo(player) <= HEARING && ServerPlayNetworking.canSend(player, SayPayload.TYPE)) {
                ServerPlayNetworking.send(player, payload);
            }
        }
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
            perception.protect(player, ticks);
            if (near(player, 64)) event(Event.Type.PLAYER_DIED, player, source.getMsgId());
        } else if (entity instanceof Enemy) {
            if (source.getEntity() == body) {
                brain.onEvent(Event.world(Event.Type.I_KILLED_MOB, path(entity)));
                body.play(Gesture.CHEER);
                UUID prey = perception.huntedBy(entity);
                ServerPlayer defended = prey == null ? null : server.getPlayerList().getPlayer(prey);
                if (defended != null) event(Event.Type.HELPED_DEFEND, defended, path(entity));
            } else if (source.getEntity() instanceof ServerPlayer player && near(player, 24)) {
                boolean saved = entity.distanceTo(body) < 7
                        && (decision.action() == Action.FLEE || decision.action() == Action.FIGHT || brain.downed());
                event(saved ? Event.Type.DEFENDED_ME : Event.Type.PLAYER_KILLED_MOB, player, path(entity));
            }
        }
    }

    public void onBlockBroken(ServerPlayer player, BlockPos pos, BlockState state) {
        String block = BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
        if (body != null && block.endsWith("_bed")) {
            BlockPos half = pos.immutable();
            if (denBed.remove(half)) {
                denBed.clear();
                event(Event.Type.BED_BROKEN, player, "");
                return;
            }
        }
        if (body == null || !near(player, 16)) return;
        coopStart(player, block);
        if (block.endsWith("_ore") || block.equals("ancient_debris")) {
            event(Event.Type.PLAYER_MINED_ORE, player, block);
        } else if (block.endsWith("_log") || block.endsWith("_stem")) {
            event(Event.Type.PLAYER_CHOPPED, player, block);
        } else if (Set.of("dirt", "grass_block", "sand", "gravel", "stone", "cobblestone", "netherrack",
                "deepslate", "clay", "snow_block", "sandstone", "obsidian").contains(block)) {
            event(Event.Type.PLAYER_DUG, player, block);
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
            case PET -> liking < -15 ? Gesture.SHAKE : Gesture.PETTED;
            case GIFT, GIFT_FOOD, GIFT_WEAPON, DEFENDED_ME -> Gesture.CHEER;
            case HIT_ME, WOKEN -> Gesture.ANGRY;
            case PLAYER_DANGEROUS_ITEM, PLAYER_HIT_ANIMAL -> Gesture.SHAKE;
            case PLAYER_SLEEP -> Gesture.NOD;
            case PRANKED -> Gesture.CHEER;
            case PLAYER_DIED -> liking < -15 ? Gesture.CHEER : Gesture.FACEPALM;
            default -> null;
        };
        if (gesture != null) body.play(gesture);
        // Поворачивается к тому, кто что-то сделал, если не занят угрозой.
        if (brain.threat().level() == ThreatDetector.Level.CALM && near(player, 16)) movement.look(player, 30);
    }

    private void speak() {
        if (ticks < quietUntil) return;
        AiConfig config = AiConfig.get();
        boolean aiOnly = !config.scriptedLines;
        // Без готовых реплик говорит только нейросеть: пока она занята, очередь ждёт.
        if (aiOnly && config.chatReady() && (ambientBusy || ticks < nextAmbientAi)) return;
        String line = brain.pollSpeech();
        if (line == null) return;
        // Говоря, поворачивается к ближайшему игроку (если не занят дракой или бегством).
        Action action = decision.action();
        ServerPlayer listener = null;
        for (ServerPlayer player : ((ServerLevel) body.level()).players()) {
            if (body.distanceTo(player) < 12 && (listener == null
                    || body.distanceTo(player) < body.distanceTo(listener))) listener = player;
        }
        boolean calm = !brain.downed() && action.state != State.SURVIVAL && action.state != State.ALERT
                && action != Action.WARN && action != Action.DEFEND;
        if (calm && listener != null) movement.look(listener, 30);
        if (aiOnly) {
            // Готовая реплика только подсказка. Нет нейросети или слушателя: молчит.
            if (config.chatReady() && listener != null) rewrite(config, listener, line, false);
            return;
        }
        if (calm && listener != null && config.chatReady() && config.ambient && !ambientBusy
                && ticks >= nextAmbientAi && line.length() >= 12
                && brain.threat().level() == ThreatDetector.Level.CALM) {
            rewrite(config, listener, line, true);
            return;
        }
        send(new SayPayload(line, ""));
    }

    // ------------------------------------------------------------------ чат и нейросеть

    private static final String[] NAMES = {"дэнч", "денч", "данч", "данил", "дэник", "деник", "dench", "denchik"};

    /** Голосовая фраза, пришедшая, пока нейросеть отвечала на предыдущую: ждёт своей очереди, а не теряется. */
    private record PendingChat(UUID player, String text, boolean direct) {
    }

    private PendingChat pendingChat;
    /** Просьбы из меню: ключ -> короткий ответ, когда получилось (пусто: без ответа). */
    private static final Map<String, String> REQUESTS = Map.ofEntries(
            Map.entry("come", ""), Map.entry("follow", ""), Map.entry("stay", ""), Map.entry("free", ""),
            Map.entry("guard", "Понял, прикрою."), Map.entry("sweep", "Пойду соберу всё, что валяется."),
            Map.entry("coop", "Давай копать вместе."), Map.entry("eat", ""), Map.entry("equip", ""),
            Map.entry("torch", ""), Map.entry("sit", ""), Map.entry("stand", ""), Map.entry("put", "Сейчас уберу."));

    private long sitUntil;
    private long guardUntil;
    private UUID guardPlayer;
    private long sweepUntil;
    private long sweepSeen;
    private boolean sweeping;
    private UUID sweepPlayer;
    private long coopUntil;
    private UUID coopPlayer;
    /** Что лежало в рюкзаке перед совместной добычей: разница после неё отдаётся игроку. */
    private Map<String, Integer> coopBase;
    private long crouchUntil;
    private final Map<UUID, java.util.ArrayDeque<LlmClient.Message>> chats = new HashMap<>();
    private final Map<UUID, Long> lastChat = new HashMap<>();
    private final Map<UUID, Long> lastReply = new HashMap<>();
    private boolean chatBusy;
    private boolean ambientBusy;
    private long nextAmbientAi;
    private long aiErrorAt = -100000;
    private Snapshot lastSnapshot;

    private static boolean has(String text, String... words) {
        for (String word : words) if (text.contains(word)) return true;
        return false;
    }

    /** Сообщение игрока в чате. Вызывается из потока сервера, сам запрос к нейросети идёт в фоне. */
    public void onChat(ServerPlayer player, String raw) {
        onChat(player, raw, false);
    }

    /** direct: игрок обращается к Дэнчику напрямую (голосом по кнопке), имя называть не обязательно. */
    public void onChat(ServerPlayer player, String raw, boolean direct) {
        if (raw == null) return;
        if (body == null || brain.downed() || !body.isAlive() || !near(player, 64)) {
            if (direct) {
                player.sendSystemMessage(net.minecraft.network.chat.Component.literal(
                        body == null || !body.isAlive() ? "Дэнчика сейчас нет в мире."
                                : brain.downed() ? "Дэнчик без сознания, не до разговоров."
                                : "Дэнчик слишком далеко и вас не слышит. Позовите его: /denchik вернись"));
            }
            return;
        }
        String text = raw.trim();
        if (text.isEmpty() || text.startsWith("/")) return;
        String lower = text.toLowerCase();
        UUID id = player.getUUID();
        boolean addressed = direct || has(lower, NAMES);
        Long answered = lastReply.get(id);
        boolean talking = answered != null && ticks - answered < 20 * 40 && near(player, 16);
        if (!addressed && !talking) return;
        DenchikMod.LOG.info("{} говорит Дэнчику{}: {}", name(player), direct ? " (голосом)" : "", text);
        // Простые команды понимаются без нейросети.
        if (addressed && has(lower, "иди сюда", "ко мне", "вернись", "подойди", "иди ко")) {
            recall(player);
            return;
        }
        AiConfig config = AiConfig.get();
        if (!config.chatReady()) {
            if (addressed && ticks - aiErrorAt > 20 * 60) {
                aiErrorAt = ticks;
                player.sendSystemMessage(net.minecraft.network.chat.Component.literal(
                        "Дэнчику не подключена нейросеть: впишите ключ в config/denchik/ai.properties."));
            }
            return;
        }
        Long last = lastChat.get(id);
        if (chatBusy) {
            // Голос не теряется: фраза ждёт, пока нейросеть закончит предыдущий ответ.
            if (direct || addressed) pendingChat = new PendingChat(id, text, direct);
            return;
        }
        if (!direct && last != null && ticks - last < config.cooldownSeconds * 20L) return;
        final boolean notify = direct || addressed;
        chatBusy = true;
        lastChat.put(id, ticks);
        String said = name(player) + ": " + (text.length() > 300 ? text.substring(0, 300) : text);
        List<LlmClient.Message> messages = new ArrayList<>();
        messages.add(new LlmClient.Message("system", Persona.prompt()));
        messages.add(new LlmClient.Message("system", aiContext(player)));
        messages.add(new LlmClient.Message("system", Persona.chatRules(resourceList())));
        messages.addAll(chats.computeIfAbsent(id, k -> new java.util.ArrayDeque<>()));
        messages.add(new LlmClient.Message("user", said));
        LlmClient.chat(config, messages).whenComplete((reply, error) -> server.execute(() -> {
            chatBusy = false;
            PendingChat next = pendingChat;
            pendingChat = null;
            ServerPlayer asker = server.getPlayerList().getPlayer(id);
            if (error != null) {
                aiFailed(id, error);
            } else {
                Persona.Reply parsed = Persona.parseReply(reply);
                if (parsed == null) {
                    if (notify && asker != null) {
                        asker.sendSystemMessage(net.minecraft.network.chat.Component.literal(
                                "Дэнчик не нашёл, что ответить. Попробуйте сказать иначе."));
                    }
                } else {
                    finishChat(id, said, parsed);
                }
            }
            if (next != null) {
                ServerPlayer again = server.getPlayerList().getPlayer(next.player());
                if (again != null) onChat(again, next.text(), next.direct());
            }
        }));
    }

    /** Применяет разобранный ответ нейросети: действие, реплика, история разговора. */
    private void finishChat(UUID id, String said, Persona.Reply parsed) {
        {
            ServerPlayer listener = server.getPlayerList().getPlayer(id);
            if (listener == null) return;
            // Нейросеть ответила словами, но не вернула действие: просьба понятна и по словам, выполняем её.
            if (parsed.action().equals("none")) {
                java.util.List<String> ids = new ArrayList<>();
                for (ItemStack stack : backpack) ids.add(path(stack));
                Requests.Request request = Requests.parse(said, ids);
                if (request != null) {
                    parsed = new Persona.Reply(parsed.say(), request.action(), request.item(), request.amount(), "");
                }
            }
            boolean wants = !parsed.action().equals("none");
            boolean done = wants && execute(listener, parsed);
            if (wants && !done) {
                // Не вышло: честно говорит почему («нет такого предмета», «рядом нет сундука»), а не просто «неа».
                String why = reasonFor(parsed, listener);
                if (why != null) {
                    brain.clearSpeech();
                    deliver(why, listener);
                } else if (!brain.hasSpeech()) {
                    brain.refuse(name(listener));
                }
                return;
            }
            if (done) brain.clearSpeech(); // о действии рассказывает нейросеть, готовая фраза не нужна
            String answer = parsed.say();
            if (answer == null) return;
            java.util.ArrayDeque<LlmClient.Message> history = chats.computeIfAbsent(id, k -> new java.util.ArrayDeque<>());
            history.add(new LlmClient.Message("user", said));
            history.add(new LlmClient.Message("assistant", answer));
            while (history.size() > 20) history.poll();
            lastReply.put(id, ticks);
            deliver(answer, listener);
        }
    }

    /** Команда /denchik помириться: Дэнчик прощает обиды и снова слушается. */
    public net.minecraft.network.chat.Component reconcile(ServerPlayer player) {
        if (body == null) return net.minecraft.network.chat.Component.literal("Дэнчика сейчас нет в мире.");
        brain.reconcile(player.getUUID(), name(player));
        save();
        return net.minecraft.network.chat.Component.literal("Дэнчик остыл и больше на вас не злится.");
    }

    /** Почему просьбу нельзя выполнить, одной фразой; null, если причина неясна. */
    private String reasonFor(Persona.Reply reply, ServerPlayer player) {
        if (body == null) return null;
        if (!near(player, 40) && !reply.action().equals("come")) return "Ты слишком далеко, я тебя еле слышу.";
        String key = reply.resource() == null ? "" : reply.resource().trim();
        switch (reply.action()) {
            case "drop", "give" -> {
                if (key.isEmpty()) return "Что именно? Назови предмет.";
                boolean has = false;
                for (ItemStack stack : backpack) has |= Requests.matches(key, path(stack));
                if (!has) return "У меня нет такого: «" + key.replace('_', ' ') + "».";
                if (reply.action().equals("give") && body.distanceTo(player) > 8) return "Подойди ближе, ты далеко.";
            }
            case "guard" -> {
                if (!hasWeaponOrArmor()) return "Без оружия и брони я тебя не прикрою. Дай мне хоть что-нибудь.";
            }
            case "sweep" -> {
                return backpack.size() >= BACKPACK_SIZE ? "Рюкзак забит, мне некуда класть." : "Вокруг ничего не лежит.";
            }
            case "put", "take" -> {
                if (nearbyChest() == null) return "Рядом нет сундука или бочки.";
                if (reply.action().equals("take") && key.isEmpty()) return "Назови, что достать.";
                return reply.action().equals("take") ? "В сундуке такого нет." : "Нечего класть или некуда: сундук забит.";
            }
            case "eat" -> {
                if (foodIndex() < 0) return "У меня нет еды.";
            }
            case "equip" -> {
                return "Мне нечего надеть и взять в руку.";
            }
            case "torch" -> {
                return torchIndex() < 0 ? "У меня нет факелов." : "Тут факел не поставить.";
            }
            case "sit" -> {
                if (brain.threat().level() != ThreatDetector.Level.CALM) return "Сейчас не до сидения, вокруг опасно.";
            }
            case "mine" -> {
                if (normalizeResource(key) == null) return "Не понял, что именно добывать. Могу: " + resourceList() + ".";
                if (brain.job() != null) return "Я уже занят заданием. Скажи отмена, если надо другое.";
            }
            default -> {
            }
        }
        return null;
    }

    private void endCommands() {
        guardUntil = 0;
        sweepUntil = 0;
        sweeping = false;
        coopUntil = 0;
        coopBase = null;
    }

    private boolean hasWeaponOrArmor() {
        if (weaponIndex() >= 0) return true;
        for (EquipmentSlot slot : ARMOR_SLOTS) if (!body.getItemBySlot(slot).isEmpty()) return true;
        return false;
    }

    private Map<String, Integer> backpackCounts() {
        Map<String, Integer> counts = new HashMap<>();
        for (ItemStack stack : backpack) counts.merge(path(stack), stack.getCount(), Integer::sum);
        return counts;
    }

    /** Игрок начал копать при включённой совместной добыче: Дэнчик берёт тот же ресурс. */
    private void coopStart(ServerPlayer player, String block) {
        if (ticks >= coopUntil || !player.getUUID().equals(coopPlayer) || brain.job() != null || coopBase != null
                || brain.downed()) {
            return;
        }
        for (Map.Entry<String, java.util.Set<String>> entry : MiningJob.RESOURCES.entrySet()) {
            if (!MiningJob.LABELS.containsKey(entry.getKey()) || !entry.getValue().contains(block)) continue;
            Map<String, Integer> base = backpackCounts();
            if (onJobRequest(player, entry.getKey(), 16)) coopBase = base;
            return;
        }
    }

    /** Ближайшая бесхозная вещь вокруг: то, что можно подобрать. */
    private ItemEntity nearestFreeItem(ServerLevel level) {
        ItemEntity best = null;
        double bestDistance = Double.MAX_VALUE;
        for (ItemEntity item : level.getEntitiesOfClass(ItemEntity.class, body.getBoundingBox().inflate(24, 8, 24),
                e -> !e.isRemoved() && !e.hasPickUpDelay())) {
            if (perception.claim(body, item, ticks) == Perception.Claim.NONE) continue;
            double distance = body.distanceToSqr(item);
            if (distance < bestDistance) {
                bestDistance = distance;
                best = item;
            }
        }
        return best;
    }

    private LivingEntity enemyNear(ServerLevel level, ServerPlayer guarded) {
        LivingEntity best = null;
        double bestDistance = Double.MAX_VALUE;
        for (LivingEntity e : level.getEntitiesOfClass(LivingEntity.class, guarded.getBoundingBox().inflate(12, 5, 12),
                x -> x instanceof Enemy && x.isAlive() && !path(x).equals("creeper"))) {
            double distance = e.distanceToSqr(guarded);
            if (distance < bestDistance) {
                bestDistance = distance;
                best = e;
            }
        }
        return best;
    }

    /**
     * Команды игрока, которые идут поверх решений мозга: охрана, сбор вещей, совместная добыча.
     * true: тик занят ими. При бегстве, еде и ответных ударах мозг главнее.
     */
    private boolean commandBehavior(ServerLevel level, Action action) {
        if (action == Action.FLEE || action == Action.EAT || action == Action.RETALIATE || action == Action.SLAP
                || action == Action.MINE || action == Action.BUILD) {
            return false;
        }
        if (guardUntil != 0) {
            ServerPlayer guarded = guardPlayer == null ? null : server.getPlayerList().getPlayer(guardPlayer);
            if (ticks >= guardUntil || guarded == null || guarded.level() != level) {
                guardUntil = 0;
                if (guarded != null) deliver("Моя вахта закончилась, дальше сам.", guarded);
            } else {
                guardTick(level, guarded);
                return true;
            }
        }
        if (sweepUntil != 0 || sweeping) {
            ServerPlayer owner = sweepPlayer == null ? null : server.getPlayerList().getPlayer(sweepPlayer);
            if (owner == null || owner.level() != level) {
                sweepUntil = 0;
                sweeping = false;
            } else {
                sweepTick(level, owner);
                return true;
            }
        }
        if (coopBase != null && brain.job() == null) {
            ServerPlayer partner = coopPlayer == null ? null : server.getPlayerList().getPlayer(coopPlayer);
            if (partner == null || partner.level() != level) {
                coopBase = null;
            } else {
                movement.look(partner, 2);
                if (body.distanceTo(partner) > 2.5) {
                    movement.go(partner.position(), Movement.Gait.SPRINT);
                    if (movement.hopeless() && body.distanceTo(partner) > 10 && partner.onGround()) teleportNear(partner);
                } else {
                    movement.stop();
                    giveMined(level, partner);
                }
                return true;
            }
        }
        return false;
    }

    private void guardTick(ServerLevel level, ServerPlayer guarded) {
        if (ticks % 40 == 0) {
            equipWeapon();
            equipArmor();
        }
        LivingEntity enemy = enemyNear(level, guarded);
        boolean healthy = body.getHealth() > body.getMaxHealth() * 0.4f;
        if (enemy != null && healthy) {
            attack(level, enemy, 14);
            return;
        }
        double distance = body.distanceTo(guarded);
        if (distance <= 4) {
            movement.stop();
            if (enemy != null) movement.look(enemy, 2);
            else movement.glanceAround(level, false);
        } else {
            movement.go(guarded.position(), distance > 9 || guarded.isSprinting() ? Movement.Gait.SPRINT : Movement.Gait.WALK);
            if (movement.hopeless() && distance > 10 && guarded.onGround()) teleportNear(guarded);
        }
    }

    private void sweepTick(ServerLevel level, ServerPlayer owner) {
        if (!sweeping && sweepUntil != 0) {
            ItemEntity item = nearestFreeItem(level);
            boolean full = backpack.size() >= BACKPACK_SIZE;
            if (item != null && !full && ticks < sweepUntil) {
                sweepSeen = ticks;
                movement.look(item, 2);
                movement.go(item.position(), Movement.Gait.SPRINT);
                if (movement.hopeless()) perception.ignore(item);
                return;
            }
            // Вещей не видно: ещё пару секунд ждёт, вдруг они долетят, потом несёт добычу.
            if (item == null && !full && ticks < sweepUntil && ticks - sweepSeen < 40) {
                movement.stop();
                return;
            }
            sweeping = true;
            sweepUntil = 0;
        }
        if (loot.isEmpty()) {
            sweeping = false;
            movement.stop();
            deliver("Вокруг ничего не нашёл.", owner);
            return;
        }
        deliver(level, owner);
        if (loot.isEmpty()) {
            sweeping = false;
            deliver("Всё собрал и отдал.", owner);
        }
    }

    /** Отдаёт игроку то, что добыл сверх прежнего содержимого рюкзака. */
    private void giveMined(ServerLevel level, ServerPlayer partner) {
        Map<String, Integer> base = coopBase == null ? Map.of() : coopBase;
        Map<String, Integer> now = backpackCounts();
        boolean gave = false;
        for (Map.Entry<String, Integer> entry : now.entrySet()) {
            int extra = entry.getValue() - base.getOrDefault(entry.getKey(), 0);
            if (extra > 0 && handOver(partner, entry.getKey(), extra, true)) gave = true;
        }
        coopBase = null;
        if (gave) {
            body.play(Gesture.CHEER);
            event(Event.Type.HELPED_DELIVER, partner, "");
        }
    }

    private boolean hasCommand() {
        return guardUntil != 0 || sweepUntil != 0 || sweeping || coopUntil > ticks;
    }

    /** Ближайший сундук или бочка в 5 блоках от Дэнчика, как контейнер; null, если рядом нет. */
    private net.minecraft.world.Container nearbyChest() {
        ServerLevel level = (ServerLevel) body.level();
        BlockPos center = body.blockPosition();
        net.minecraft.world.Container best = null;
        double bestDistance = Double.MAX_VALUE;
        for (BlockPos pos : BlockPos.betweenClosed(center.offset(-5, -2, -5), center.offset(5, 2, 5))) {
            String block = BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).getBlock()).getPath();
            if (!(block.equals("chest") || block.equals("trapped_chest") || block.equals("barrel"))) continue;
            if (!(level.getBlockEntity(pos) instanceof net.minecraft.world.Container container)) continue;
            double distance = pos.distSqr(center);
            if (distance < bestDistance) {
                bestDistance = distance;
                best = container;
            }
        }
        return best;
    }

    /** Кладёт предметы в сундук или достаёт из него. what: id, часть названия или all. */
    private boolean chestTransfer(String what, int amount, boolean put) {
        net.minecraft.world.Container chest = nearbyChest();
        if (chest == null) return false;
        String key = what == null ? "" : what.trim().toLowerCase().replace(' ', '_');
        boolean everything = key.isEmpty() || key.equals("all") || key.equals("everything");
        int left = amount <= 0 ? Integer.MAX_VALUE : amount;
        boolean moved = false;
        if (put) {
            for (ItemStack stack : new ArrayList<>(backpack)) {
                if (left <= 0) break;
                if (!everything && !Requests.matches(what, path(stack))) continue;
                // Оружие и еда нужны ему самому: «всё» их не трогает, а прямая просьба трогает.
                if (everything && (isWeapon(stack) || isGoodFood(stack) || path(stack).equals("torch"))) continue;
                ItemStack part = stack.split(Math.min(left, stack.getCount()));
                int before = part.getCount();
                insertInto(chest, part);
                int placed = before - part.getCount();
                left -= placed;
                if (!part.isEmpty()) stack.grow(part.getCount()); // не влезло: возвращается в рюкзак
                if (stack.isEmpty()) {
                    backpack.removeIf(kept -> kept == stack);
                    loot.removeIf(kept -> kept == stack);
                }
                moved |= placed > 0;
            }
        } else {
            if (everything) return false; // забрать «всё» нельзя: рюкзак мал, пусть назовёт предмет
            for (int slot = 0; slot < chest.getContainerSize() && left > 0; slot++) {
                ItemStack inside = chest.getItem(slot);
                if (inside.isEmpty() || !Requests.matches(what, path(inside))) continue;
                int count = Math.min(left, inside.getCount());
                ItemStack part = inside.split(count);
                left -= count;
                stash(part);
                moved = true;
            }
        }
        if (moved) {
            chest.setChanged();
            body.swingForAttack(InteractionHand.MAIN_HAND);
        }
        return moved;
    }

    private static void insertInto(net.minecraft.world.Container chest, ItemStack stack) {
        for (int slot = 0; slot < chest.getContainerSize() && !stack.isEmpty(); slot++) {
            ItemStack inside = chest.getItem(slot);
            if (inside.isEmpty() || !ItemStack.isSameItemSameComponents(inside, stack)) continue;
            int moved = Math.min(inside.getMaxStackSize() - inside.getCount(), stack.getCount());
            inside.grow(moved);
            stack.shrink(moved);
        }
        for (int slot = 0; slot < chest.getContainerSize() && !stack.isEmpty(); slot++) {
            if (chest.getItem(slot).isEmpty()) {
                chest.setItem(slot, stack.copy());
                stack.setCount(0);
            }
        }
    }

    /** Приводит название ресурса от нейросети (oak_log, logs, дерево…) к ключу из меню; null, если такого нет. */
    private static String normalizeResource(String raw) {
        if (raw == null) return null;
        String word = raw.trim().toLowerCase().replace(' ', '_');
        if (word.isEmpty()) return null;
        if (MiningJob.LABELS.containsKey(word)) return word;
        String single = word.endsWith("s") ? word.substring(0, word.length() - 1) : word;
        if (MiningJob.LABELS.containsKey(single)) return single;
        for (Map.Entry<String, String> entry : MiningJob.LABELS.entrySet()) {
            String label = entry.getValue().toLowerCase();
            if (label.equals(word) || word.length() >= 4 && label.startsWith(word.substring(0, word.length() - 1))) {
                return entry.getKey();
            }
        }
        for (Map.Entry<String, java.util.Set<String>> entry : MiningJob.RESOURCES.entrySet()) {
            if (!MiningJob.LABELS.containsKey(entry.getKey())) continue;
            if (entry.getValue().contains(word) || entry.getValue().contains(single)) return entry.getKey();
        }
        return switch (word) {
            case "log", "logs", "tree", "trees", "timber", "planks", "wood_log" -> "wood";
            case "cobblestone", "cobble", "rock", "stones" -> "stone";
            case "diamonds" -> "diamond";
            case "emeralds" -> "emerald";
            case "sand_block" -> "sand";
            default -> null;
        };
    }

    /** Выбрасывает или отдаёт предмет из рюкзака. what: id предмета или часть названия; amount 0: всё такое. */
    private boolean handOver(ServerPlayer player, String what, int amount, boolean toPlayer) {
        if (what == null || what.isBlank()) return false;
        String key = what.trim().toLowerCase().replace(' ', '_');
        if (toPlayer && body.distanceTo(player) > 8) return false;
        ServerLevel level = (ServerLevel) body.level();
        boolean exact = false;
        for (ItemStack stack : backpack) exact |= path(stack).equals(key);
        int left = amount <= 0 ? Integer.MAX_VALUE : amount;
        boolean moved = false;
        for (ItemStack stack : new ArrayList<>(backpack)) {
            if (left <= 0) break;
            String id = path(stack);
            if (exact ? !id.equals(key) : !Requests.matches(what, id)) continue;
            ItemStack part = stack.split(Math.min(left, stack.getCount()));
            left -= part.getCount();
            if (stack.isEmpty()) backpack.removeIf(kept -> kept == stack);
            loot.removeIf(kept -> kept == stack);
            if (toPlayer) {
                give(level, player, part);
            } else {
                perception.ignore(body.spawnAtLocation(level, part));
            }
            moved = true;
        }
        if (!moved) return false;
        body.swingForAttack(InteractionHand.MAIN_HAND);
        if (toPlayer) movement.look(player, 30);
        equipWeapon();
        return true;
    }

    private static String resourceList() {
        StringBuilder list = new StringBuilder();
        for (Map.Entry<String, String> entry : MiningJob.LABELS.entrySet()) {
            if (!list.isEmpty()) list.append(", ");
            list.append(entry.getKey()).append(" (").append(entry.getValue()).append(")");
        }
        return list.toString();
    }

    /** Выполняет действие, которое нейросеть выбрала по просьбе игрока. Все проверки как у обычных просьб. */
    private boolean execute(ServerPlayer player, Persona.Reply reply) {
        return execute(player, reply, false);
    }

    /** far: «иди сюда» можно сказать и с большого расстояния. */
    private boolean execute(ServerPlayer player, Persona.Reply reply, boolean far) {
        if (body == null || !far && !near(player, 40)) return false;
        if (!reply.action().equals("sit") && !reply.action().equals("none")) sitUntil = 0;
        switch (reply.action()) {
            case "come", "follow", "stay", "free", "mine", "build", "cancel", "sit" -> endCommands();
            default -> {
            }
        }
        switch (reply.action()) {
            case "sit" -> {
                if (brain.threat().level() != ThreatDetector.Level.CALM) return false;
                if (!brain.setMode(Mode.STAY, player.getUUID(), name(player))) return false;
                sitUntil = ticks + 20 * 180;
                return true;
            }
            case "stand" -> {
                sitUntil = 0;
                body.play(Gesture.STRETCH);
                return true;
            }
            case "crouch" -> {
                crouchUntil = ticks + 20 * 6;
                return true;
            }
            case "guard" -> {
                if (!hasWeaponOrArmor()) return false;
                int minutes = Math.max(1, Math.min(15, reply.amount() <= 0 ? 5 : reply.amount()));
                endCommands();
                guardUntil = ticks + 20L * 60 * minutes;
                guardPlayer = player.getUUID();
                brain.setMode(Mode.FOLLOW, player.getUUID(), name(player));
                body.play(Gesture.NOD);
                return true;
            }
            case "sweep" -> {
                if (backpack.size() >= BACKPACK_SIZE || nearestFreeItem((ServerLevel) body.level()) == null) return false;
                endCommands();
                sweepUntil = ticks + 20 * 60;
                sweepSeen = ticks;
                sweepPlayer = player.getUUID();
                body.play(Gesture.NOD);
                return true;
            }
            case "coop" -> {
                endCommands();
                coopUntil = ticks + 20L * 60 * 10;
                coopPlayer = player.getUUID();
                brain.setMode(Mode.FOLLOW, player.getUUID(), name(player));
                body.play(Gesture.NOD);
                return true;
            }
            case "put", "take" -> {
                return chestTransfer(reply.resource(), reply.amount(), reply.action().equals("put"));
            }
            case "come" -> {
                if (!brain.recall(player.getUUID(), name(player))) return false;
                urgent = true;
                body.play(Gesture.WAVE);
                return true;
            }
            case "follow" -> {
                return brain.setMode(Mode.FOLLOW, player.getUUID(), name(player));
            }
            case "stay" -> {
                return brain.setMode(Mode.STAY, player.getUUID(), name(player));
            }
            case "free" -> {
                return brain.setMode(Mode.FREE, player.getUUID(), name(player));
            }
            case "mine" -> {
                String resource = normalizeResource(reply.resource());
                if (resource == null) return false;
                int amount = 64;
                for (int option : MiningJob.AMOUNTS) {
                    if (option >= reply.amount()) {
                        amount = option;
                        break;
                    }
                }
                return onJobRequest(player, resource, amount);
            }
            case "drop", "give" -> {
                return handOver(player, reply.resource(), reply.amount(), reply.action().equals("give"));
            }
            case "eat" -> {
                int food = foodIndex();
                if (food < 0) return false;
                body.swingForAttack(InteractionHand.MAIN_HAND);
                backpack.get(food).shrink(1);
                if (backpack.get(food).isEmpty()) backpack.remove(food);
                body.heal(6);
                brain.onEvent(Event.world(Event.Type.ATE, ""));
                return true;
            }
            case "equip" -> {
                boolean hadArmor = false;
                for (ItemStack kept : backpack) hadArmor |= armorSlot(kept) != null;
                boolean hadWeapon = weaponIndex() >= 0;
                if (!hadArmor && !hadWeapon) return false;
                equipArmor();
                equipWeapon();
                body.play(Gesture.NOD);
                return true;
            }
            case "torch" -> {
                ServerLevel level = (ServerLevel) body.level();
                if (torchIndex() < 0 || !canPlaceTorch(level, body.blockPosition())) return false;
                placeTorch(level, player);
                return true;
            }
            case "build" -> {
                return onJobRequest(player, "place", Math.max(1, Math.min(16, reply.amount())));
            }
            case "remember" -> {
                if (reply.note() == null || reply.note().isBlank()) return false;
                brain.remember(player.getUUID(), name(player), reply.note());
                save();
                return true;
            }
            case "cancel" -> {
                return onJobRequest(player, "cancel", 0);
            }
            default -> {
                return false;
            }
        }
    }

    /** Пересказывает готовую реплику своими словами с учётом обстановки; при сбое говорит как было. */
    private void rewrite(AiConfig config, ServerPlayer listener, String line, boolean fallback) {
        ambientBusy = true;
        nextAmbientAi = ticks + (fallback ? 20 * 30 : 20 * 5);
        quietUntil = ticks + 20 * 8;
        UUID id = listener.getUUID();
        List<LlmClient.Message> messages = new ArrayList<>();
        messages.add(new LlmClient.Message("system", Persona.prompt()));
        messages.add(new LlmClient.Message("system", aiContext(listener)));
        messages.add(new LlmClient.Message("user", "Ты собираешься сказать: «" + line
                + "». Скажи то же самое по смыслу, но живее и естественнее для текущей обстановки, одной короткой фразой. "
                + "Не добавляй новых фактов и не меняй смысл. Ответь только самой фразой."));
        LlmClient.chat(config, messages).whenComplete((reply, error) -> server.execute(() -> {
            ambientBusy = false;
            quietUntil = 0;
            String answer = error == null ? Persona.clean(reply) : null;
            if (error != null) aiFailed(null, error);
            ServerPlayer near = server.getPlayerList().getPlayer(id);
            if (body == null) return;
            if (near != null && answer != null) deliver(answer, near);
            else if (fallback) send(new SayPayload(line, ""));
        }));
    }

    private void deliver(String text, ServerPlayer listener) {
        if (body == null) return;
        if (brain.threat().level() == ThreatDetector.Level.CALM) movement.look(listener, 40);
        quietUntil = ticks + 20 * (2 + text.length() / 14);
        brain.relation(listener.getUUID(), name(listener)).change(0.2, 0.1);
        send(new SayPayload(text, SayPayload.AI));
    }

    /** Ошибку запроса показывает игроку не чаще раза в минуту, чтобы было понятно, что настроено не так. */
    private void aiFailed(UUID id, Throwable error) {
        Throwable cause = error.getCause() != null ? error.getCause() : error;
        String reason = String.valueOf(cause.getMessage());
        DenchikMod.LOG.warn("Нейросеть не ответила: {}", reason);
        if (ticks - aiErrorAt < 20 * 60) return;
        aiErrorAt = ticks;
        String hint = reason.startsWith("HTTP 401") || reason.startsWith("HTTP 403") ? "ключ не подошёл"
                : reason.startsWith("HTTP 404") ? "не найдена модель или адрес" : reason.startsWith("HTTP 429")
                ? "слишком много запросов или закончились деньги на счёте" : "нет связи или неверные настройки";
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (id == null || id.equals(player.getUUID())) {
                player.sendSystemMessage(net.minecraft.network.chat.Component.literal(
                        "Дэнчик молчит: " + hint + ". Подробности в логе игры. Файл настроек: config/denchik/ai.properties"));
            }
        }
    }

    private static String describe(Action action) {
        return switch (action) {
            case FOLLOW -> "идёшь за игроком";
            case MINE -> "добываешь ресурсы";
            case BUILD -> "ставишь блоки";
            case FIGHT, DEFEND -> "дерёшься";
            case FLEE -> "убегаешь от опасности";
            case EAT -> "ешь";
            case GUARD, SENTRY -> "стоишь на страже";
            case DOWNED -> "лежишь без сознания";
            case TRAIN -> "тренируешься";
            case REST -> "отдыхаешь";
            case EXPLORE, OBSERVE -> "осматриваешься";
            case STAY -> "стоишь на месте";
            default -> "занят своими делами";
        };
    }

    /** Что Дэнчик знает о происходящем: нейросеть опирается только на это. */
    private String aiContext(ServerPlayer player) {
        StringBuilder b = new StringBuilder("Обстановка (только эти факты ты знаешь):\n");
        Snapshot s = lastSnapshot;
        Relationship r = brain.relation(player.getUUID(), name(player));
        b.append("- Собеседник: ").append(name(player)).append(", твоё отношение к нему: ").append(switch (r.level()) {
            case ENEMY -> "враг";
            case DISLIKED -> "недолюбливаешь";
            case STRANGER -> "малознакомый";
            case BUDDY -> "приятель";
            case FRIEND -> "друг";
        }).append(", он в ").append((int) body.distanceTo(player)).append(" блоках от тебя, его здоровье ")
                .append(Math.round(player.getHealth())).append(" из 20");
        ItemStack held = player.getMainHandItem();
        if (!held.isEmpty()) b.append(", в руке ").append(path(held));
        b.append(", сытость ").append(player.getFoodData().getFoodLevel()).append(" из 20, броня ")
                .append(player.getArmorValue());
        if (player.isCrouching()) b.append(", крадётся");
        else if (player.isSprinting()) b.append(", бежит");
        if (player.isInWater()) b.append(", в воде");
        b.append("\n");
        b.append("- Твои координаты: ").append(body.getBlockX()).append(" ").append(body.getBlockY()).append(" ")
                .append(body.getBlockZ()).append("; игрока: ").append(player.getBlockX()).append(" ")
                .append(player.getBlockY()).append(" ").append(player.getBlockZ()).append("\n");
        if (s != null) {
            b.append("- Измерение: ").append(s.dimension)
                    .append(s.thundering ? ", гроза" : s.raining ? ", идёт дождь" : ", без осадков").append("\n");
        }
        if (nearbyChest() != null) b.append("- Рядом есть сундук или бочка (можно положить или достать вещи)\n");
        int others = 0;
        for (ServerPlayer other : ((ServerLevel) body.level()).players()) {
            if (other != player && body.distanceTo(other) < 40) others++;
        }
        if (others > 0) b.append("- Поблизости есть ещё игроков: ").append(others).append("\n");
        if (s != null) {
            b.append("- Сейчас ").append(s.dark ? "ночь" : "день").append(", ")
                    .append(s.thundering ? "гроза" : s.raining ? "дождь" : "ясно").append(", мир: ")
                    .append(s.dimension).append("\n");
            b.append("- Ты на высоте Y=").append(body.getBlockY()).append(", ")
                    .append(((ServerLevel) body.level()).canSeeSky(body.blockPosition()) ? "под открытым небом"
                            : "под землёй или под крышей").append("\n");
            b.append("- Твоё здоровье ").append(Math.round(s.health * 100)).append("%");
            if (s.armor > 0) b.append(", на тебе предметов брони: ").append(s.armor);
            b.append("\n");
            if (!s.threats.isEmpty()) {
                b.append("- Угрозы рядом: ");
                int shown = 0;
                for (ThreatDetector.Threat threat : s.threats) {
                    if (shown++ >= 4) break;
                    b.append(threat.kind).append(" в ").append((int) threat.distance).append(" блоках; ");
                }
                b.append("\n");
            }
            if (s.itemDistance >= 0) b.append("- Рядом на земле лежит предмет, в ").append((int) s.itemDistance)
                    .append(" блоках\n");
            if (s.interest != null && !s.interest.isEmpty()) {
                b.append("- Тебя заинтересовало: ").append(s.interest).append("\n");
            }
        }
        b.append("- Ты ").append(switch (brain.mode()) {
            case FOLLOW -> "идёшь за игроком";
            case STAY -> "стоишь на месте по просьбе игрока";
            case FREE -> "гуляешь сам по себе";
        }).append(", сейчас ").append(describe(brain.action())).append(", уровень развития ")
                .append(brain.growth().level()).append("\n");
        StringBuilder mood = new StringBuilder();
        for (Emotion e : Emotion.values()) {
            if (brain.feeling(e) > e.rest + 25) {
                if (!mood.isEmpty()) mood.append(", ");
                mood.append(switch (e) {
                    case JOY -> "радость";
                    case FEAR -> "страх";
                    case ANGER -> "злость";
                    case SADNESS -> "грусть";
                    case BOREDOM -> "скука";
                    case CURIOSITY -> "любопытство";
                });
            }
        }
        b.append("- Настроение: ").append(mood.isEmpty() ? "обычное, спокойное" : mood.toString()).append("\n");
        List<String> recent = brain.recentEvents(8, 20 * 150);
        if (!recent.isEmpty()) {
            b.append("- Что происходило недавно (старое сверху):\n");
            for (String happened : recent) b.append("  * ").append(happened).append("\n");
        }
        b.append("- Твои инструменты: ").append(brain.toolTier() >= 2 ? "каменные" : brain.toolTier() == 1 ? "деревянные" : "нет")
                .append("\n");
        List<String> past = brain.memories(8, 20 * 150);
        if (!past.isEmpty()) {
            b.append("- Долгая память (что ты помнишь из прошлого):\n");
            for (String old : past) b.append("  * ").append(old).append("\n");
        }
        if (hasCommand()) {
            if (guardUntil != 0) b.append("- Ты охраняешь игрока: держишься рядом и бьёшь враждебных мобов, ещё ")
                    .append(Math.max(1, (guardUntil - ticks) / 1200)).append(" мин\n");
            if (sweepUntil != 0 || sweeping) b.append("- Ты собираешь вещи вокруг, чтобы отнести игроку\n");
            if (coopUntil > ticks) b.append("- Ты добываешь вместе с игроком: что он копает, то и ты, добытое отдашь ему\n");
        }
        Brain.Job task = brain.job();
        if (task != null && task.player() != null) {
            b.append("- У тебя задание от игрока: добыть ").append(MiningJob.LABELS.getOrDefault(task.resource(), task.resource()))
                    .append(", сделано ").append(task.done()).append(" из ").append(task.amount()).append("\n");
        }
        Map<String, Integer> items = new java.util.TreeMap<>();
        for (ItemStack stack : backpack) items.merge(path(stack), stack.getCount(), Integer::sum);
        if (!items.isEmpty()) {
            b.append("- В рюкзаке: ");
            int shown = 0;
            for (Map.Entry<String, Integer> item : items.entrySet()) {
                if (shown++ >= 14) break;
                b.append(item.getKey()).append(" x").append(item.getValue()).append("; ");
            }
            b.append("\n");
        }
        return b.toString();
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
