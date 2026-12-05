package ru.denchik.brain;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * Оценка опасности: насколько всё плохо и что делать (насторожиться, напасть, помочь или отступить).
 * Учитывает вид и расстояние мобов, кого они преследуют, приближаются ли они, здоровье и оружие,
 * а также недавний урон. Опасность нарастает мгновенно, а спадает с задержкой.
 */
public final class ThreatDetector {
    public enum Level {
        CALM, ALERT, DANGER, CRITICAL
    }

    public enum Advice {
        NONE, WATCH, ENGAGE, PROTECT, RETREAT
    }

    /** Один враждебный моб, которого заметил Дэнчик. */
    public static final class Threat {
        public final int id;
        public final String kind;
        public final double distance;
        public boolean visible = true;
        public boolean targetsMe;
        /** Игрок, которого моб преследует, или null. */
        public UUID hunts;
        /** Игрок, к которому моб подбирается со спины, или null. */
        public UUID behind;

        public Threat(int id, String kind, double distance) {
            this.id = id;
            this.kind = kind;
            this.distance = distance;
        }
    }

    public record Report(Level level, Advice advice, double score, Threat primary, UUID protect, UUID warn) {
        public static final Report CALM = new Report(Level.CALM, Advice.NONE, 0, null, null, null);
    }

    /** С такими не дерётся ни при каком оружии. */
    private static final Set<String> NEVER_ENGAGE = Set.of("creeper", "warden", "wither", "ender_dragon");
    private static final Set<String> RANGED = Set.of("skeleton", "stray", "bogged", "parched", "pillager",
            "blaze", "ghast", "witch", "breeze", "shulker", "guardian", "elder_guardian");
    static final long CALM_DOWN = 60;
    static final long COMMIT = 80;
    static final long PAIN_MEMORY = 20 * 6;

    private final Map<Integer, Double> lastDistance = new HashMap<>();
    private final Map<Integer, Long> closingUntil = new HashMap<>();
    private Level level = Level.CALM;
    private long levelHeldAt;
    private long painUntil;
    private double pain;
    private Advice held = Advice.NONE;
    private long heldAt;

    /** Дэнчика ударил не игрок: некоторое время он настороже, даже если никого не видит. */
    void noteDamage(double severity, long now) {
        pain = Math.min(0.6, (now < painUntil ? pain : 0) + severity);
        painUntil = now + PAIN_MEMORY;
    }

    private static double weight(String kind) {
        return switch (kind) {
            case "warden", "wither", "ender_dragon" -> 2.0;
            case "creeper" -> 1.0;
            case "ravager", "piglin_brute", "vindicator", "evoker" -> 0.9;
            case "wither_skeleton", "blaze", "ghast", "witch" -> 0.75;
            case "skeleton", "stray", "bogged", "pillager", "breeze" -> 0.6;
            case "slime", "magma_cube", "silverfish", "endermite" -> 0.25;
            default -> 0.45;
        };
    }

    private static double range(String kind) {
        if (kind.equals("creeper")) return 14;
        return RANGED.contains(kind) ? 20 : 15;
    }

    /** @param protects заслуживает ли игрок защиты */
    Report assess(Snapshot s, double courage, Predicate<UUID> protects) {
        double max = 0;
        double sum = 0;
        double primaryValue = 0;
        Threat primary = null;
        Threat nearHunter = null;
        UUID protect = null;
        UUID warn = null;
        for (Threat t : s.threats) {
            Double before = lastDistance.put(t.id, t.distance);
            if (before != null && before - t.distance > 0.25) closingUntil.put(t.id, s.time + 40);
            double proximity = Math.max(0, 1 - t.distance / range(t.kind));
            boolean engagedWithUs = t.targetsMe || t.hunts != null;
            // Преследующий нас моб опасен, даже если он ещё далеко.
            if (engagedWithUs) proximity = Math.max(proximity, 0.2);
            double value = weight(t.kind) * proximity;
            if (t.targetsMe) value *= 1.35;
            if (s.time < closingUntil.getOrDefault(t.id, 0L)) value *= 1.2;
            if (!t.visible && !engagedWithUs) value *= 0.4;
            if (value > max) max = value;
            sum += value;
            if (value > primaryValue) {
                primaryValue = value;
                primary = t;
            }
            if (t.hunts != null && protects.test(t.hunts) && !NEVER_ENGAGE.contains(t.kind)
                    && (nearHunter == null || t.distance < nearHunter.distance)) {
                nearHunter = t;
                protect = t.hunts;
            }
            if (t.behind != null && t.visible && protects.test(t.behind)) warn = t.behind;
        }
        lastDistance.keySet().removeIf(id -> s.threats.stream().noneMatch(t -> t.id == id));
        closingUntil.keySet().retainAll(lastDistance.keySet());

        double hurt = s.time < painUntil ? pain * (painUntil - s.time) / (double) PAIN_MEMORY : 0;
        double score = max + 0.35 * (sum - max) + hurt;

        Level now = score < 0.05 ? Level.CALM : score < 0.3 ? Level.ALERT : score < 0.75 ? Level.DANGER
                : Level.CRITICAL;
        boolean creeperClose = primary != null && primary.kind.equals("creeper") && primary.distance < 7;
        if (creeperClose || (s.health < 0.35 && score >= 0.15)) now = Level.CRITICAL;

        if (now.compareTo(level) >= 0) {
            level = now;
            levelHeldAt = s.time;
        } else if (s.time - levelHeldAt >= CALM_DOWN) {
            level = now;
            levelHeldAt = s.time;
        }
        if (level == Level.CALM) {
            held = Advice.NONE;
            return Report.CALM;
        }

        // Сила Дэнчика, с которой сравнивается опасность.
        double strength = s.health * (s.armed ? 1.3 : 0.3) * (0.7 + courage * 0.6);
        Advice advice = Advice.WATCH;
        if (primary != null) {
            boolean dangerous = NEVER_ENGAGE.contains(primary.kind);
            boolean close = primary.distance < 9 || primary.targetsMe;
            if ((dangerous && primary.distance < 10) || (s.health <= 0.35 && close) || (!s.armed && close)
                    || (close && score > strength + 0.25)) {
                advice = Advice.RETREAT;
            } else if (protect != null && s.armed && s.health > 0.35) {
                advice = Advice.PROTECT;
            } else if (s.armed && !dangerous && primary.visible && s.health > 0.35
                    && (primary.distance < 10 || primary.targetsMe)) {
                advice = Advice.ENGAGE;
            }
        }
        // Принятое решение держится несколько секунд: когда мобов много, оценка прыгает туда-сюда, и без этого
        // он одновременно бежит и бьётся. Переломить его может только паника (мало здоровья, крипер, нет оружия).
        boolean committed = (held == Advice.RETREAT || held == Advice.ENGAGE || held == Advice.PROTECT)
                && s.time - heldAt < COMMIT;
        if (committed && advice != held) {
            boolean panic = s.health <= 0.3 || creeperClose || !s.armed;
            if (!(panic && advice == Advice.RETREAT)) advice = held;
        }
        if (advice != held) {
            held = advice;
            heldAt = s.time;
        }
        return new Report(level, advice, score, primary, protect, warn);
    }
}
