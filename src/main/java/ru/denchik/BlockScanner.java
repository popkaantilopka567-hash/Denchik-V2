package ru.denchik;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.Vec3;

/**
 * Осматривает блоки вокруг понемногу: по несколько штук за тик и только после того,
 * как Дэнчик переместился (или раз в 20 секунд).
 */
final class BlockScanner {
    private static final int PER_TICK = 40;
    private static final int RESCAN_AFTER = 400;
    private static final Set<String> FLOWERS = Set.of("dandelion", "poppy", "blue_orchid", "allium",
            "azure_bluet", "red_tulip", "orange_tulip", "white_tulip", "pink_tulip", "oxeye_daisy",
            "cornflower", "lily_of_the_valley");
    private static final Set<String> NOTEWORTHY = Set.of("chest", "spawner", "trial_spawner",
            "amethyst_cluster", "bell", "enchanting_table");
    /** Смещения от центра, ближние первыми. */
    private static final List<BlockPos> OFFSETS = offsets();

    record Find(BlockPos pos, String block) {
    }

    private final Set<BlockPos> reported = new LinkedHashSet<>();
    private BlockPos center;
    private int cursor;
    private long finishedAt;
    private BlockPos flower;
    private BlockPos candidate;

    private static List<BlockPos> offsets() {
        List<BlockPos> out = new ArrayList<>();
        for (int x = -6; x <= 6; x++) {
            for (int y = -2; y <= 2; y++) {
                for (int z = -6; z <= 6; z++) out.add(new BlockPos(x, y, z));
            }
        }
        out.sort(Comparator.comparingDouble(p -> p.distSqr(BlockPos.ZERO)));
        return out;
    }

    static boolean isFlower(ServerLevel level, BlockPos pos) {
        return FLOWERS.contains(name(level, pos));
    }

    private static String name(ServerLevel level, BlockPos pos) {
        return BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).getBlock()).getPath();
    }

    private static boolean visible(ServerLevel level, Entity viewer, BlockPos pos) {
        return level.clip(new ClipContext(viewer.getEyePosition(), Vec3.atCenterOf(pos),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, viewer)).getBlockPos().equals(pos);
    }

    /** Ближайший цветок из последнего осмотра или null. */
    BlockPos flower() {
        return flower;
    }

    void forgetFlower() {
        flower = null;
    }

    void reset() {
        center = null;
        flower = null;
    }

    /** Проверяет очередную порцию блоков. Возвращает впервые замеченную интересную находку или null. */
    Find tick(ServerLevel level, Entity viewer, long ticks) {
        BlockPos here = viewer.blockPosition();
        boolean done = cursor >= OFFSETS.size();
        if (center == null || (done && (center.distSqr(here) >= 9 || ticks - finishedAt >= RESCAN_AFTER))) {
            center = here.immutable();
            cursor = 0;
            candidate = null;
            done = false;
        }
        if (done) return null;
        Find find = null;
        for (int i = 0; i < PER_TICK && cursor < OFFSETS.size(); i++, cursor++) {
            BlockPos offset = OFFSETS.get(cursor);
            BlockPos pos = center.offset(offset.getX(), offset.getY(), offset.getZ());
            String block = name(level, pos);
            if (candidate == null && FLOWERS.contains(block)) candidate = pos;
            // Замечает только то, что действительно видно: сквозь стены не смотрит.
            if (find == null && NOTEWORTHY.contains(block) && !reported.contains(pos)
                    && visible(level, viewer, pos)) {
                reported.add(pos);
                find = new Find(pos, block);
                if (reported.size() > 200) reported.remove(reported.iterator().next());
            }
        }
        if (cursor >= OFFSETS.size()) {
            flower = candidate;
            finishedAt = ticks;
        }
        return find;
    }
}
