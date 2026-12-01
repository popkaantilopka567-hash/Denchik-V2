package ru.denchik.brain;

import java.util.List;
import java.util.UUID;

/** Всё, что Дэнчик видит в данный момент. Расстояние < 0 означает «ничего такого рядом нет». */
public record Snapshot(
        long time,
        double health,
        boolean armed,
        boolean hasFood,
        boolean dark,
        boolean raining,
        boolean thundering,
        String dimension,
        List<Seen> players,
        double threatDistance,
        String threatName,
        double itemDistance,
        double flowerDistance) {

    public record Seen(UUID id, String name, double distance, double health, String holding) {
    }

    public Seen player(UUID id) {
        for (Seen s : players) {
            if (s.id().equals(id)) return s;
        }
        return null;
    }
}
