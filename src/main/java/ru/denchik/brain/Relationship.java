package ru.denchik.brain;

import java.util.EnumMap;
import java.util.Map;

/** Что Дэнчик думает об одном конкретном игроке. */
public final class Relationship {
    public enum Level {
        ENEMY, DISLIKED, STRANGER, BUDDY, FRIEND
    }

    public String name = "";
    public double affinity = 0;     // симпатия -100..100
    public double trust = 20;       // доверие 0..100
    public long lastSeen = -1;
    public final Map<Event.Type, Integer> counts = new EnumMap<>(Event.Type.class);

    public void change(double affinityDelta, double trustDelta) {
        affinity = clamp(affinity + affinityDelta, -100, 100);
        trust = clamp(trust + trustDelta, 0, 100);
    }

    public int count(Event.Type type) {
        return counts.getOrDefault(type, 0);
    }

    public Level level() {
        if (affinity <= -50) return Level.ENEMY;
        if (affinity <= -15) return Level.DISLIKED;
        if (affinity < 20) return Level.STRANGER;
        if (affinity < 55 || trust < 40) return Level.BUDDY;
        return Level.FRIEND;
    }

    static double clamp(double v, double min, double max) {
        return Math.max(min, Math.min(max, v));
    }
}
