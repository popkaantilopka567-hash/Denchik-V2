package ru.denchik.brain;

import java.util.EnumMap;
import java.util.Map;
import java.util.Random;

/**
 * Саморазвитие: опыт за дела, уровни и навыки. Навык при повышении уровня Дэнчик выбирает сам,
 * чаще тот, которым больше занимался.
 */
public final class Growth {
    public enum Skill {
        /** Урон в бою. */
        STRENGTH,
        /** Здоровье. */
        VITALITY,
        /** Скорость. */
        AGILITY,
        /** Храбрость и выносливость. */
        SPIRIT
    }

    public record LevelUp(int level, Skill skill) {
    }

    public static final int MAX_LEVEL = 40;
    public static final int MAX_SKILL = 10;

    int level = 1;
    int xp;
    long version;
    final Map<Skill, Integer> skills = new EnumMap<>(Skill.class);
    /** Сколько опыта получено в каждом направлении: влияет на выбор навыка. */
    final Map<Skill, Integer> practice = new EnumMap<>(Skill.class);

    public Growth() {
        for (Skill s : Skill.values()) {
            skills.put(s, 0);
            practice.put(s, 0);
        }
    }

    public static int need(int level) {
        return 40 + 25 * level;
    }

    public int level() {
        return level;
    }

    public int xp() {
        return xp;
    }

    public int skill(Skill skill) {
        return skills.get(skill);
    }

    /** Растёт при каждом повышении уровня; по нему игра понимает, что пора обновить характеристики. */
    public long version() {
        return version;
    }

    /** Начисляет опыт. Возвращает повышение уровня или null. */
    LevelUp add(int amount, Skill focus, Random random) {
        practice.merge(focus, amount, Integer::sum);
        if (level >= MAX_LEVEL) return null;
        xp += amount;
        LevelUp result = null;
        while (level < MAX_LEVEL && xp >= need(level)) {
            xp -= need(level);
            level++;
            version++;
            result = new LevelUp(level, pick(random));
            if (result.skill() != null) skills.merge(result.skill(), 1, Integer::sum);
        }
        if (level >= MAX_LEVEL) xp = 0;
        return result;
    }

    private Skill pick(Random random) {
        double total = 0;
        double[] weight = new double[Skill.values().length];
        for (Skill s : Skill.values()) {
            if (skills.get(s) >= MAX_SKILL) continue;
            weight[s.ordinal()] = 1 + practice.get(s) / 20.0;
            total += weight[s.ordinal()];
        }
        if (total <= 0) return null;
        double roll = random.nextDouble() * total;
        for (Skill s : Skill.values()) {
            roll -= weight[s.ordinal()];
            if (weight[s.ordinal()] > 0 && roll <= 0) return s;
        }
        return Skill.SPIRIT;
    }
}
