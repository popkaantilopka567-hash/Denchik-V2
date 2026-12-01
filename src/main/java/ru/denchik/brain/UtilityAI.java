package ru.denchik.brain;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Utility AI: для каждого возможного действия перемножаются «соображения» (близость, здоровье,
 * характер, эмоции, усталость) и получается полезность. Выбирает из вариантов StateMachine.
 */
final class UtilityAI {
    private UtilityAI() {
    }

    static List<Option> evaluate(Brain b, Snapshot s, Snapshot.Seen companion) {
        List<Option> out = new ArrayList<>();
        out.add(new Option(Action.IDLE, 0.2, Priority.AMBIENT, null));
        survival(b, s, out);
        helping(b, s, out);
        social(b, s, companion, out);
        leisure(b, s, companion, out);
        return out;
    }

    private static void add(Brain b, List<Option> out, Action action, double utility, Priority priority, UUID player) {
        if (b.blocked(action)) return;
        out.add(new Option(action, utility * b.goals().bonus(action), priority, player));
    }

    /** 1 вплотную, 0 на расстоянии range и дальше. */
    private static double closeness(double distance, double range) {
        return Math.max(0, 1 - distance / range);
    }

    private static boolean brave(Brain b, Snapshot s) {
        return s.armed && !s.threatName.equals("creeper") && s.health > 0.35
                && b.personality().courage + b.feeling(Emotion.ANGER) / 200 > 0.3;
    }

    private static void survival(Brain b, Snapshot s, List<Option> out) {
        if (s.threatDistance >= 0) {
            double near = closeness(s.threatDistance, 16);
            boolean creeper = s.threatName.equals("creeper");
            if (brave(b, s) && s.threatDistance < 10) {
                add(b, out, Action.FIGHT, 0.6 + 0.4 * near, Priority.URGENT, null);
            } else if (creeper || !s.armed || s.health <= 0.35) {
                Priority p = (creeper && s.threatDistance < 8) || s.health <= 0.35 ? Priority.CRITICAL
                        : s.threatDistance < 9 ? Priority.URGENT : Priority.IMPORTANT;
                add(b, out, Action.FLEE, 0.4 + 0.6 * near, p, null);
            }
        }
        if (s.hasFood && s.health < 0.75) {
            add(b, out, Action.EAT, 1.2 - s.health, s.health < 0.35 ? Priority.URGENT : Priority.IMPORTANT, null);
        }
        UUID grudge = b.grudge();
        if (grudge != null && b.slapReady()) {
            Snapshot.Seen g = s.player(grudge);
            if (g != null && g.distance < 6 && g.health > 0.5 && b.feeling(Emotion.ANGER) > 80
                    && b.relation(grudge, g.name).affinity < -30 && b.random().nextDouble() < 0.05) {
                add(b, out, Action.SLAP, 1.5, Priority.URGENT, grudge);
            }
        }
    }

    private static void helping(Brain b, Snapshot s, List<Option> out) {
        for (Snapshot.Seen p : s.players) {
            double liking = b.relation(p.id, p.name).affinity;
            if (liking < -15) continue; // обидчикам не помогает
            double bond = 0.5 + Math.max(0, liking) / 200;
            if (p.attackerDistance >= 0 && p.attackerDistance < 20 && s.armed && s.health > 0.35) {
                add(b, out, Action.DEFEND, 0.5 + 0.4 * bond, Priority.URGENT, p.id);
            }
            if (p.threatBehind && p.distance < 20) {
                add(b, out, Action.WARN, 0.55 + 0.3 * bond, Priority.URGENT, p.id);
            }
            if (b.mode() == Mode.STAY) continue;
            if (p.needsFood && s.hasFood && s.health >= 0.6 && p.distance < 20) {
                add(b, out, Action.SHARE_FOOD, 0.6 + 0.4 * bond, Priority.IMPORTANT, p.id);
            }
            if (s.hasTorch && s.darkHere && p.distance < 12) {
                add(b, out, Action.TORCH, 0.9 * bond + 0.2, Priority.NORMAL, p.id);
            }
            if (s.hasLoot && liking >= 20 && p.distance < 24) {
                add(b, out, Action.DELIVER, bond, Priority.NORMAL, p.id);
            }
        }
    }

    private static void social(Brain b, Snapshot s, Snapshot.Seen c, List<Option> out) {
        if (b.mode() == Mode.STAY) add(b, out, Action.STAY, 0.6, Priority.NORMAL, c == null ? null : c.id);
        if (c == null) return;
        double d = c.distance;
        if (b.mode() == Mode.FOLLOW) {
            // Начав догонять, не бросает на полпути.
            boolean catchingUp = b.states().action() == Action.FOLLOW && d > 4;
            if (d > b.leash(c.id) || catchingUp) {
                add(b, out, Action.FOLLOW, 0.5 + Math.min(0.5, d / 30), Priority.IMPORTANT, c.id);
            }
        }
        double liking = b.relation(c.id, c.name).affinity;
        if (b.mode() == Mode.FREE && d > 8 && liking > 30) {
            add(b, out, Action.APPROACH, 0.2 + 0.4 * b.personality().sociability, Priority.NORMAL, c.id);
        }
        if (d < 7) {
            add(b, out, Action.WATCH, 0.2 + 0.25 * b.personality().sociability
                    + b.feeling(Emotion.JOY) / 500, Priority.NORMAL, c.id);
        }
    }

    private static void leisure(Brain b, Snapshot s, Snapshot.Seen c, List<Option> out) {
        if (s.threatDistance >= 0) return;
        double boredom = b.feeling(Emotion.BOREDOM) / 100;
        double curiosity = b.feeling(Emotion.CURIOSITY) / 100;
        double tired = 1 - b.energy() / 100;
        boolean free = b.freeToRoam(c);

        boolean exhausted = b.energy() < 15;
        boolean playerBusy = b.mode() == Mode.FOLLOW && c != null && !b.playerIdle(c.id);
        if (exhausted || !playerBusy) {
            double rest = Math.max(Math.pow(tired, 1.5), s.dark ? 0.35 : 0);
            if (b.states().action() == Action.REST && b.energy() < 85) rest = Math.max(rest, 0.65);
            add(b, out, Action.REST, rest, exhausted ? Priority.IMPORTANT : Priority.NORMAL, null);
        }
        if (!free) return;
        double vigour = Math.min(1, b.energy() / 40);
        add(b, out, Action.WALK, (0.25 + 0.35 * boredom) * vigour, Priority.NORMAL, null);
        add(b, out, Action.EXPLORE, (0.1 + 0.4 * b.personality().curiosity + 0.2 * boredom
                + (b.mode() == Mode.FREE ? 0.15 : 0)) * vigour * (s.dark ? 0.6 : 1), Priority.NORMAL, null);
        if (s.interestDistance >= 0) {
            add(b, out, Action.OBSERVE, 0.25 + 0.4 * curiosity + 0.2 * closeness(s.interestDistance, 16),
                    Priority.NORMAL, null);
        }
        if (s.itemDistance >= 0) {
            add(b, out, Action.COLLECT, 0.3 + 0.6 * closeness(s.itemDistance, 14), Priority.NORMAL, null);
        }
        if (s.flowerDistance >= 0 && !s.dark) {
            add(b, out, Action.FLOWER, 0.35 + 0.35 * boredom + b.feeling(Emotion.JOY) / 300,
                    Priority.NORMAL, null);
        }
    }
}
