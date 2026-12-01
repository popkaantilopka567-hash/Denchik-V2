package ru.denchik.brain;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Конечный автомат поверх Utility AI. Решает, когда можно сменить действие:
 * сначала приоритет, затем обязательство по текущему делу, и только потом полезность.
 */
public final class StateMachine {
    static final double THRESHOLD = 0.15;

    private State state = State.IDLE;
    private Action action = Action.IDLE;
    private Priority priority = Priority.AMBIENT;
    private Option current = new Option(Action.IDLE, 0.2, Priority.AMBIENT, null);
    private long stateSince;
    private long actionSince;
    private long commitUntil;

    public State state() {
        return state;
    }

    public Action action() {
        return action;
    }

    public Priority priority() {
        return priority;
    }

    /** Нокаут и пробуждение меняют состояние принудительно. */
    void force(Action next, long now) {
        enter(new Option(next, 1, next == Action.DOWNED ? Priority.CRITICAL : Priority.AMBIENT, null), now, null);
    }

    /** Действие выполнено или невозможно: обязательство снимается. */
    void release(Action finished) {
        if (action == finished) {
            commitUntil = 0;
            stateSince = Long.MIN_VALUE / 2;
        }
    }

    /**
     * @param interrupted произошло важное событие, обязательства по обычным делам снимаются
     */
    Option choose(List<Option> options, long now, boolean interrupted, Random random) {
        // Из нокаута выводит только force().
        if (state == State.DOWNED) return current;

        Option running = null;
        Priority top = Priority.AMBIENT;
        for (Option o : options) {
            if (o.utility() < THRESHOLD) continue;
            if (o.action() == action && (running == null || o.utility() > running.utility())) running = o;
            if (o.priority().compareTo(top) > 0) top = o.priority();
        }
        if (running != null && top.compareTo(running.priority()) <= 0) {
            boolean committed = now < commitUntil || now - stateSince < state.minDwell;
            // Срочные дела пересматриваются сразу, спокойные доводятся до конца.
            boolean calm = running.priority().compareTo(Priority.IMPORTANT) <= 0;
            if (committed && calm && !interrupted) {
                current = running;
                priority = running.priority();
                return running;
            }
        }

        List<Option> band = new ArrayList<>();
        double best = 0;
        for (Option o : options) {
            if (o.priority() != top || o.utility() < THRESHOLD) continue;
            double u = o.utility();
            if (o.action() == action) {
                // Инерция против дёрганья, но слишком долгое занятие надоедает.
                boolean tiresome = o.priority() == Priority.NORMAL && action != Action.REST
                        && action != Action.STAY && now - actionSince > action.maxCommit * 2L;
                u *= tiresome ? 0.45 : 1.2;
            }
            band.add(new Option(o.action(), u, o.priority(), o.player()));
            best = Math.max(best, u);
        }
        if (band.isEmpty()) {
            Option idle = new Option(Action.IDLE, 0.2, Priority.AMBIENT, null);
            enter(idle, now, random);
            return idle;
        }

        Option chosen = null;
        if (top.compareTo(Priority.URGENT) >= 0) {
            for (Option o : band) {
                if (chosen == null || o.utility() > chosen.utility()) chosen = o;
            }
        } else {
            // Самостоятельность: среди почти равных вариантов выбирает «по настроению».
            double total = 0;
            for (Option o : band) {
                if (o.utility() >= best * 0.7) total += weight(o);
            }
            double roll = random.nextDouble() * total;
            for (Option o : band) {
                if (o.utility() < best * 0.7) continue;
                chosen = o;
                roll -= weight(o);
                if (roll <= 0) break;
            }
        }
        if (chosen.action() != action || now >= commitUntil) enter(chosen, now, random);
        current = chosen;
        priority = chosen.priority();
        return chosen;
    }

    private static double weight(Option o) {
        return o.utility() * o.utility() * o.utility();
    }

    private void enter(Option next, long now, Random random) {
        if (next.action().state != state) {
            state = next.action().state;
            stateSince = now;
        }
        if (next.action() != action) actionSince = now;
        action = next.action();
        priority = next.priority();
        current = next;
        int spread = action.maxCommit - action.minCommit;
        commitUntil = now + action.minCommit + (random == null || spread <= 0 ? 0 : random.nextInt(spread));
    }
}
