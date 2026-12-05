package ru.denchik;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.phys.Vec3;
import ru.denchik.brain.Radar;
import ru.denchik.brain.Snapshot;
import ru.denchik.brain.ThreatDetector;

/**
 * Зрение Дэнчика. Область мира не сканируется: события загрузки сущностей пополняют три радара,
 * а те проверяют только известные объекты, далёкие — редко. Лучи видимости пускаются лишь
 * к нескольким ближайшим.
 */
final class Perception {
    private static final double THREAT_RANGE = 24;
    private static final double ITEM_RANGE = 12;
    private static final double CREATURE_RANGE = 16;
    private static final int RAYS = 8;
    private static final Set<String> CALM_UNLESS_PROVOKED = Set.of("enderman", "zombified_piglin");
    private static final Set<String> TREASURES = Set.of("diamond", "emerald", "netherite_ingot",
            "ancient_debris", "totem_of_undying", "enchanted_golden_apple", "nether_star", "elytra");

    private final Radar<Entity> mobs = new Radar<>();
    private final Radar<Entity> items = new Radar<>();
    private final Radar<Entity> creatures = new Radar<>();

    private final Map<Integer, LivingEntity> threats = new HashMap<>();
    private final Map<Integer, UUID> hunted = new HashMap<>();
    private final Map<UUID, LivingEntity> lurkers = new HashMap<>();
    private final Map<UUID, Long> observed = new HashMap<>();
    private final Map<UUID, Long> admired = new HashMap<>();
    private final Map<UUID, Vec3> positions = new HashMap<>();
    private final Map<UUID, Long> positionTimes = new HashMap<>();
    private final Map<UUID, Boolean> moving = new HashMap<>();

    /** Чьё лежащее: ничьё, брошено Дэнчику или не трогать. */
    enum Claim {
        NONE, FREE, GIFT
    }

    private record Grave(ServerLevel level, Vec3 pos, long until) {
    }

    private final List<ItemEntity> nearbyItems = new ArrayList<>();
    /** Вещи, которые он сам выложил или отдал. */
    private final Set<UUID> ignored = new LinkedHashSet<>();
    private final List<Grave> graves = new ArrayList<>();

    /** Мобы, на которых напал игрок: id моба -> (игрок, до какого тика). */
    private record Engaged(UUID player, long until) {
    }

    private final Map<Integer, Engaged> engaged = new HashMap<>();

    /** Обрыв рядом с игроком: направление к нему и глубина падения (0 — нет или опасно). */
    record Ledge(long at, double dx, double dz, int depth) {
    }

    private final Map<UUID, Ledge> ledges = new HashMap<>();

    Ledge ledgeOf(UUID player) {
        return ledges.get(player);
    }

    private static boolean open(ServerLevel level, BlockPos pos) {
        return level.getBlockState(pos).getCollisionShape(level, pos).isEmpty() && level.getFluidState(pos).isEmpty();
    }

    /**
     * Ищет в восьми направлениях пропасть глубиной 3–12 блоков, куда игрок упадёт и выживет:
     * после удара и падения у него должно остаться не меньше 6 здоровья, внизу не лава.
     */
    private Ledge scanLedge(ServerLevel level, ServerPlayer p, double hitDamage, long ticks) {
        Ledge none = new Ledge(ticks, 0, 0, 0);
        if (!p.onGround() || p.isPassenger() || p.isSwimming() || p.hasInfiniteMaterials() || p.isSpectator()) {
            return none;
        }
        Ledge best = none;
        for (int i = 0; i < 8; i++) {
            double angle = i * Math.PI / 4;
            double dx = Math.cos(angle);
            double dz = Math.sin(angle);
            BlockPos edge = BlockPos.containing(p.getX() + dx * 1.4, p.getY(), p.getZ() + dz * 1.4);
            if (!open(level, edge) || !open(level, edge.above())) continue;
            int depth = 0;
            BlockPos cur = edge.below();
            while (depth <= 12 && open(level, cur)) {
                depth++;
                cur = cur.below();
            }
            if (depth < 3 || depth > 12) continue;
            boolean lava = level.getFluidState(cur).is(net.minecraft.tags.FluidTags.LAVA)
                    || level.getFluidState(cur.above()).is(net.minecraft.tags.FluidTags.LAVA);
            if (lava) continue;
            boolean water = !level.getFluidState(cur).isEmpty();
            double fall = water ? 0 : Math.max(0, depth - 3);
            if (p.getHealth() - hitDamage - fall < 6) continue;
            if (depth > best.depth()) best = new Ledge(ticks, dx, dz, depth);
        }
        return best;
    }

    ItemEntity wantedItem;
    /** Проверка, что вещь на земле лучше надетой брони: такую он подбирает издалека. */
    java.util.function.Predicate<net.minecraft.world.item.ItemStack> armorUpgrade;
    LivingEntity interest;
    /** Только что замеченная ценная вещь; Companion забирает и обнуляет. */
    ItemEntity treasure;

    static String path(Entity entity) {
        return BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).getPath();
    }

    /** Событие игры: сущность появилась в мире. */
    void added(Entity entity) {
        if (entity instanceof ServerPlayer || entity instanceof DenchikEntity) return;
        if (entity instanceof ItemEntity) items.add(entity);
        else if (entity instanceof LivingEntity) {
            if (entity instanceof Enemy) mobs.add(entity);
            else if (!path(entity).equals("armor_stand")) creatures.add(entity);
        }
    }

    void removed(Entity entity) {
        mobs.remove(entity);
        items.remove(entity);
        creatures.remove(entity);
    }

    /** Дэнчик появился заново или телепортировался. */
    void moved() {
        mobs.invalidate();
        items.invalidate();
        creatures.invalidate();
        threats.clear();
        hunted.clear();
        lurkers.clear();
        wantedItem = null;
        interest = null;
        nearbyItems.clear();
    }

    /** Игрок ударил моба: Дэнчик будет считать, что тот нападает на игрока, и поможет. */
    void playerAttacked(Entity mob, ServerPlayer player, long ticks) {
        engaged.put(mob.getId(), new Engaged(player.getUUID(), ticks + 20 * 10));
    }

    /** Предметы рядом по результатам последнего осмотра. */
    List<ItemEntity> nearbyItems() {
        return nearbyItems;
    }

    void ignore(ItemEntity item) {
        if (item == null) return;
        ignored.add(item.getUUID());
        if (ignored.size() > 300) ignored.remove(ignored.iterator().next());
    }

    /** Вещи погибшего игрока не трогает, пока они не пропадут сами. */
    void protect(ServerPlayer dead, long ticks) {
        graves.add(new Grave((ServerLevel) dead.level(), dead.position(), ticks + 20 * 600));
    }

    Claim claim(DenchikEntity body, ItemEntity item, long ticks) {
        if (item.isRemoved() || item.level() != body.level() || ignored.contains(item.getUUID())) return Claim.NONE;
        graves.removeIf(grave -> ticks > grave.until());
        for (Grave grave : graves) {
            if (grave.level() == item.level() && grave.pos().distanceToSqr(item.position()) < 100) return Claim.NONE;
        }
        // Подарок: игрок бросил вещь, и она легла ближе к Дэнчику, чем к самому игроку.
        if (item.getOwner() instanceof ServerPlayer thrower && body.distanceTo(item) <= 5
                && (thrower.level() != item.level() || body.distanceTo(item) < thrower.distanceTo(item))) {
            return Claim.GIFT;
        }
        // Лут из-под ног игрока не перехватывает.
        for (ServerPlayer player : ((ServerLevel) body.level()).players()) {
            if (!player.isSpectator() && player.distanceTo(item) < 4) return Claim.NONE;
        }
        return Claim.FREE;
    }

    LivingEntity threat(ThreatDetector.Threat threat) {
        return threat == null ? null : threats.get(threat.id);
    }

    /** Ближайший моб, преследующий игрока и годный для ближнего боя. */
    LivingEntity hunterOf(DenchikEntity body, UUID player) {
        LivingEntity best = null;
        for (Map.Entry<Integer, UUID> entry : hunted.entrySet()) {
            LivingEntity mob = threats.get(entry.getKey());
            if (!entry.getValue().equals(player) || mob == null || !mob.isAlive()) continue;
            String kind = path(mob);
            if (kind.equals("creeper") || kind.equals("warden") || kind.equals("wither")) continue;
            if (best == null || body.distanceToSqr(mob) < body.distanceToSqr(best)) best = mob;
        }
        return best;
    }

    UUID huntedBy(Entity mob) {
        return hunted.get(mob.getId());
    }

    LivingEntity lurker(UUID player) {
        return lurkers.get(player);
    }

    void markObserved(Entity entity, long ticks) {
        observed.put(entity.getUUID(), ticks);
        if (entity == interest) interest = null;
    }

    private static List<Entity> sorted(Radar<Entity> radar, DenchikEntity body, long ticks, double range) {
        List<Entity> found = radar.nearby(ticks, range, Entity::isRemoved,
                e -> e.level() == body.level() ? body.distanceTo(e) : Double.POSITIVE_INFINITY);
        found.sort(Comparator.comparingDouble((Entity e) -> body.distanceToSqr(e)));
        return found;
    }

    /** Заполняет в снимке игроков, угрозы, предметы и интересные существа. */
    void look(ServerLevel level, DenchikEntity body, Snapshot s, boolean canCarry, long ticks,
              boolean scanLedges, double hitDamage) {
        List<ServerPlayer> players = new ArrayList<>();
        for (ServerPlayer player : level.players()) {
            double distance = body.distanceTo(player);
            if (distance > 48 || player.isSpectator() || !player.isAlive()) continue;
            players.add(player);
            UUID id = player.getUUID();
            Snapshot.Seen seen = new Snapshot.Seen(id, player.getName().getString(), distance);
            seen.health = player.getHealth() / player.getMaxHealth();
            seen.holding = BuiltInRegistries.ITEM.getKey(player.getMainHandItem().getItem()).getPath();
            seen.needsFood = !player.hasInfiniteMaterials() && player.getFoodData().getFoodLevel() <= 12;
            seen.doing = player.isFallFlying() ? "gliding" : player.isPassenger() ? "riding"
                    : player.isOnFire() ? "burning" : player.isSwimming() || player.isInWater() ? "swimming"
                    : player.isSprinting() ? "sprinting" : player.isShiftKeyDown() ? "sneaking" : "";
            // Движение оценивается по смещению не чаще раза в 8 тиков.
            Long since = positionTimes.get(id);
            if (since == null || ticks - since >= 8) {
                Vec3 before = positions.put(id, player.position());
                positionTimes.put(id, ticks);
                moving.put(id, before != null && before.distanceToSqr(player.position()) > 0.2);
            }
            seen.moving = moving.getOrDefault(id, false);
            if (scanLedges) {
                Ledge ledge = ledges.get(id);
                if (ledge == null || ticks - ledge.at() >= 16) {
                    ledge = scanLedge(level, player, hitDamage, ticks);
                    ledges.put(id, ledge);
                }
                seen.ledgeDepth = ledge.depth();
                seen.ledgeX = ledge.dx();
                seen.ledgeZ = ledge.dz();
            }
            s.players.add(seen);
        }

        threats.clear();
        hunted.clear();
        lurkers.clear();
        int rays = 0;
        for (Entity entity : sorted(mobs, body, ticks, THREAT_RANGE)) {
            if (!(entity instanceof LivingEntity mob) || !mob.isAlive()
                    || Math.abs(mob.getY() - body.getY()) > 8) continue;
            LivingEntity target = mob instanceof Mob m ? m.getTarget() : null;
            ServerPlayer prey = target instanceof ServerPlayer p && players.contains(p) ? p : null;
            Engaged fight = engaged.get(mob.getId());
            if (prey == null && fight != null) {
                if (ticks > fight.until()) engaged.remove(mob.getId());
                else {
                    for (ServerPlayer p : players) if (p.getUUID().equals(fight.player())) prey = p;
                }
            }
            if (CALM_UNLESS_PROVOKED.contains(path(mob)) && prey == null && target != body) continue;
            boolean visible = rays++ < RAYS && body.hasLineOfSight(mob);
            // Мобов за стеной, которым до нас нет дела, не считает.
            if (!visible && prey == null && target != body) continue;
            ThreatDetector.Threat threat = new ThreatDetector.Threat(mob.getId(), path(mob), body.distanceTo(mob));
            threat.visible = visible;
            threat.targetsMe = target == body;
            if (prey != null) {
                threat.hunts = prey.getUUID();
                hunted.put(mob.getId(), prey.getUUID());
            }
            for (ServerPlayer player : players) {
                if (!visible || player.distanceTo(mob) >= 7) continue;
                Vec3 view = player.getLookAngle();
                Vec3 toMob = mob.position().subtract(player.position());
                if (view.x * toMob.x + view.z * toMob.z < 0) {
                    threat.behind = player.getUUID();
                    lurkers.put(player.getUUID(), mob);
                }
            }
            threats.put(mob.getId(), mob);
            s.threats.add(threat);
        }

        wantedItem = null;
        boolean wantedIsGift = false;
        boolean wantedIsUpgrade = false;
        nearbyItems.clear();
        admired.values().removeIf(time -> ticks - time > 20 * 600);
        rays = 0;
        for (Entity entity : sorted(items, body, ticks, ITEM_RANGE)) {
            if (!(entity instanceof ItemEntity item) || Math.abs(item.getY() - body.getY()) > 3) continue;
            nearbyItems.add(item);
            if (rays >= RAYS) continue;
            String id = BuiltInRegistries.ITEM.getKey(item.getItem().getItem()).getPath();
            Claim claim = claim(body, item, ticks);
            boolean valuable = TREASURES.contains(id) && !admired.containsKey(item.getUUID());
            // Подарок важнее всего остального, даже если лежит чуть дальше.
            boolean upgrade = armorUpgrade != null && armorUpgrade.test(item.getItem());
            boolean wanted = canCarry && claim != Claim.NONE && body.distanceTo(item) <= (upgrade ? 12 : 9)
                    && (wantedItem == null || (claim == Claim.GIFT && !wantedIsGift)
                    || (upgrade && !wantedIsUpgrade && !wantedIsGift));
            if (!valuable && !wanted) continue;
            rays++;
            if (!body.hasLineOfSight(item)) continue;
            if (valuable) {
                admired.put(item.getUUID(), ticks);
                if (claim != Claim.GIFT) treasure = item;
            }
            if (wanted) {
                wantedItem = item;
                wantedIsGift = claim == Claim.GIFT;
                wantedIsUpgrade = upgrade;
            }
        }

        interest = null;
        observed.values().removeIf(time -> ticks - time > 20 * 300);
        rays = 0;
        for (Entity entity : sorted(creatures, body, ticks, CREATURE_RANGE)) {
            if (!(entity instanceof LivingEntity creature) || !creature.isAlive()
                    || observed.containsKey(creature.getUUID())) continue;
            if (rays++ >= RAYS) break;
            if (body.hasLineOfSight(creature)) {
                interest = creature;
                break;
            }
        }

        s.itemDistance = wantedItem == null ? -1 : body.distanceTo(wantedItem);
        s.itemIsGift = wantedIsGift;
        s.interest = interest == null ? "" : path(interest);
        s.interestDistance = interest == null ? -1 : body.distanceTo(interest);
    }
}
