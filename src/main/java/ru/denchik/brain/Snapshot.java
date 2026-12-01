package ru.denchik.brain;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Всё, что Дэнчик видит в данный момент. Расстояние < 0 означает «ничего такого рядом нет». */
public final class Snapshot {
    public long time;
    public double health = 1;
    public boolean armed;
    public boolean hasFood;
    public boolean hasTorch;
    /** Есть собранные вещи, которые можно отнести игроку. */
    public boolean hasLoot;
    public boolean dark;
    /** Рядом с Дэнчиком темно и можно поставить факел. */
    public boolean darkHere;
    public boolean raining;
    public String dimension = "overworld";
    public int x;
    public int z;
    public final List<Seen> players = new ArrayList<>();
    public double threatDistance = -1;
    public String threatName = "";
    public double itemDistance = -1;
    public double flowerDistance = -1;
    /** Что интересного рядом (животное, житель) и как далеко. */
    public String interest = "";
    public double interestDistance = -1;

    public static final class Seen {
        public final UUID id;
        public final String name;
        public double distance;
        public double health = 1;
        public String holding = "";
        public boolean moving;
        public boolean needsFood;
        /** Расстояние от Дэнчика до моба, напавшего на игрока. */
        public double attackerDistance = -1;
        /** Враждебный моб подбирается к игроку со спины. */
        public boolean threatBehind;

        public Seen(UUID id, String name, double distance) {
            this.id = id;
            this.name = name;
            this.distance = distance;
        }
    }

    public Seen player(UUID id) {
        for (Seen s : players) {
            if (s.id.equals(id)) return s;
        }
        return null;
    }
}
