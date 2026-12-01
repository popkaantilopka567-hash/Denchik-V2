package ru.denchik.brain;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/** Память о местности: какие участки 12×12 блоков Дэнчик уже видел. */
public final class ExplorationMap {
    static final int CELL = 12;
    static final int CAPACITY = 600;

    final Map<String, Integer> cells = new LinkedHashMap<>();
    private String last = "";

    private static String key(String dimension, int x, int z) {
        return dimension + ":" + Math.floorDiv(x, CELL) + ":" + Math.floorDiv(z, CELL);
    }

    /** true, если Дэнчик впервые оказался на этом участке. */
    boolean visit(String dimension, int x, int z) {
        String key = key(dimension, x, z);
        if (key.equals(last)) return false;
        last = key;
        boolean fresh = !cells.containsKey(key);
        cells.merge(key, 1, Integer::sum);
        if (cells.size() > CAPACITY) cells.remove(cells.keySet().iterator().next());
        return fresh;
    }

    public int visits(String dimension, int x, int z) {
        return cells.getOrDefault(key(dimension, x, z), 0);
    }

    /** Номер наименее знакомой из точек {x, z} или -1. */
    int pick(String dimension, List<int[]> candidates, Random random) {
        int best = -1;
        double bestScore = Double.MAX_VALUE;
        for (int i = 0; i < candidates.size(); i++) {
            int[] c = candidates.get(i);
            double score = visits(dimension, c[0], c[1]) + random.nextDouble() * 0.5;
            if (score < bestScore) {
                best = i;
                bestScore = score;
            }
        }
        return best;
    }
}
