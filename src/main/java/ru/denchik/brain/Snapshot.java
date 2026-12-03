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
    /** Сколько предметов брони надето (0–4). */
    public int armor;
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
    public boolean thundering;
    /** Враждебные мобы поблизости. */
    public final List<ThreatDetector.Threat> threats = new ArrayList<>();
    public double itemDistance = -1;
    /** Этот предмет игрок бросил Дэнчику. */
    public boolean itemIsGift;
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
        /** Чем занят игрок: sneaking, sprinting, swimming, burning, riding, gliding или пусто. */
        public String doing = "";
        /** Обрыв рядом: глубина падения в блоках (0 — безопасно) и направление к нему. */
        public int ledgeDepth;
        public double ledgeX;
        public double ledgeZ;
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
