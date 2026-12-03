package ru.denchik;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.Vec3;

/**
 * Поиск и добыча блоков по заданию. Мир не сканируется целиком: ближние позиции перебираются порциями
 * по несколько сотен за тик, начиная с ближайших, и поиск останавливается на первой подходящей.
 */
public final class MiningJob {
    /** Ресурс -> названия блоков (только природные). */
    static final Map<String, Set<String>> RESOURCES = new LinkedHashMap<>();
    /** Названия для меню. */
    public static final Map<String, String> LABELS = new LinkedHashMap<>();
    public static final int[] AMOUNTS = {8, 16, 32, 64};

    static {
        add("stone", "Камень", "stone", "granite", "diorite", "andesite", "deepslate");
        add("coal", "Уголь", "coal_ore", "deepslate_coal_ore");
        add("iron", "Железо", "iron_ore", "deepslate_iron_ore");
        add("copper", "Медь", "copper_ore", "deepslate_copper_ore");
        add("gold", "Золото", "gold_ore", "deepslate_gold_ore", "nether_gold_ore");
        add("redstone", "Редстоун", "redstone_ore", "deepslate_redstone_ore");
        add("lapis", "Лазурит", "lapis_ore", "deepslate_lapis_ore");
        add("diamond", "Алмазы", "diamond_ore", "deepslate_diamond_ore");
        add("emerald", "Изумруды", "emerald_ore", "deepslate_emerald_ore");
        add("quartz", "Кварц", "nether_quartz_ore");
        add("wood", "Дерево", "oak_log", "spruce_log", "birch_log", "jungle_log", "acacia_log",
                "dark_oak_log", "mangrove_log", "cherry_log", "pale_oak_log");
        add("dirt", "Земля", "dirt", "grass_block", "coarse_dirt");
        add("sand", "Песок", "sand", "red_sand");
        add("gravel", "Гравий", "gravel");
    }

    static {
        // Только для самостоятельной добычи: булыжник для каменных инструментов, в меню его нет.
        RESOURCES.put("cobble", Set.of("stone"));
    }

    private static void add(String id, String label, String... blocks) {
        RESOURCES.put(id, Set.of(blocks));
        LABELS.put(id, label);
    }

    private static final int RADIUS = 14;
    private static final int PER_TICK = 300;
    /** Смещения от центра поиска, ближние первыми. */
    private static final List<BlockPos> OFFSETS = offsets();

    private static List<BlockPos> offsets() {
        List<BlockPos> out = new ArrayList<>();
        for (int x = -RADIUS; x <= RADIUS; x++) {
            for (int y = -4; y <= 4; y++) {
                for (int z = -RADIUS; z <= RADIUS; z++) out.add(new BlockPos(x, y, z));
            }
        }
        out.sort(Comparator.comparingDouble(p -> p.distSqr(BlockPos.ZERO)));
        return out;
    }

    final String resource;
    private final Set<String> blocks;
    private final Set<BlockPos> rejected = new HashSet<>();
    BlockPos target;
    BlockPos stand;
    /** Сколько тиков уже копает текущий блок и сколько нужно. */
    int dig;
    int need;
    /** До какого тика после добычи подбирает выпавшее. */
    long collectUntil;
    /** Перебрал всё вокруг и ничего не нашёл. */
    boolean exhausted;
    int rounds;
    Vec3 roam;
    private BlockPos center;
    private int cursor = -1;

    MiningJob(String resource) {
        this.resource = resource;
        this.blocks = RESOURCES.get(resource);
    }

    static String name(ServerLevel level, BlockPos pos) {
        return BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).getBlock()).getPath();
    }

    boolean valid(ServerLevel level, BlockPos pos) {
        return blocks.contains(name(level, pos));
    }

    private static boolean free(ServerLevel level, BlockPos pos) {
        return level.getBlockState(pos).getCollisionShape(level, pos).isEmpty() && level.getFluidState(pos).isEmpty();
    }

    /** Место рядом с блоком, где можно встать и до него дотянуться. null, если подойти нельзя. */
    private BlockPos standFor(ServerLevel level, BlockPos pos) {
        // Рядом с жидкостью не копает: не утонуть и не устроить потоп.
        for (Direction d : Direction.values()) {
            if (!level.getFluidState(pos.relative(d)).isEmpty()) return null;
        }
        for (Direction d : Direction.values()) {
            BlockPos n = pos.relative(d);
            if (d != Direction.UP && d != Direction.DOWN && free(level, n) && free(level, n.above())
                    && !free(level, n.below())) {
                return n;
            }
        }
        return null;
    }

    void reject() {
        if (target != null) rejected.add(target);
        target = null;
        dig = 0;
    }

    void done() {
        target = null;
        dig = 0;
    }

    void nextRound() {
        exhausted = false;
        rounds++;
        roam = null;
        cursor = -1;
        rejected.clear();
    }

    /** Продолжает поиск цели: true, если цель выбрана. */
    boolean find(ServerLevel level, BlockPos here) {
        if (target != null) {
            if (valid(level, target)) return true;
            target = null;
            dig = 0;
        }
        if (exhausted) return false;
        if (cursor < 0) {
            center = here.immutable();
            cursor = 0;
        }
        for (int i = 0; i < PER_TICK && cursor < OFFSETS.size(); i++, cursor++) {
            BlockPos offset = OFFSETS.get(cursor);
            BlockPos pos = center.offset(offset.getX(), offset.getY(), offset.getZ());
            if (rejected.contains(pos) || !valid(level, pos)) continue;
            BlockPos place = standFor(level, pos);
            if (place == null) continue;
            target = pos;
            stand = place;
            cursor = -1;
            return true;
        }
        if (cursor >= OFFSETS.size()) {
            cursor = -1;
            exhausted = true;
        }
        return false;
    }

    /** Видит ли добытчик блок глазами (стены не мешают). */
    boolean canSee(ServerLevel level, Entity miner) {
        return level.clip(new ClipContext(miner.getEyePosition(), Vec3.atCenterOf(target),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, miner)).getBlockPos().equals(target);
    }
}
