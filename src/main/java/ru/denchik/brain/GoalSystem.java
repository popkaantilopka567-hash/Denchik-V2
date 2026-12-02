package ru.denchik.brain;

import java.util.Random;

/** Долгие цели, которые Дэнчик ставит себе сам. Цель повышает полезность подходящих действий. */
public final class GoalSystem {
    static final long DURATION = 20 * 60 * 5;
    static final double BONUS = 1.7;

    public enum Aim {
        EXPLORE_AREA(3), STROLL(3), SIGHTSEE(3), GATHER(4), BOUQUET(1), BE_USEFUL(2), TRAIN(5), TAKE_BREAK(600);

        public final int target;

        Aim(int target) {
            this.target = target;
        }

        boolean supports(Action a) {
            return switch (this) {
                case EXPLORE_AREA -> a == Action.EXPLORE;
                case STROLL -> a == Action.WALK;
                case SIGHTSEE -> a == Action.OBSERVE;
                case GATHER -> a == Action.COLLECT;
                case BOUQUET -> a == Action.FLOWER;
                case BE_USEFUL -> a.state == State.HELPING;
                case TRAIN -> a == Action.TRAIN;
                case TAKE_BREAK -> a == Action.REST;
            };
        }
    }

    Aim aim;
    int progress;
    long deadline;
    long nextAt = 20 * 30;

    public Aim aim() {
        return aim;
    }

    public int progress() {
        return progress;
    }

    double bonus(Action action) {
        return aim != null && aim.supports(action) ? BONUS : 1.0;
    }

    /** Добавляет прогресс; true, если цель только что достигнута. */
    boolean advance(Aim kind, int amount, long now) {
        if (aim != kind) return false;
        progress += amount;
        if (progress < aim.target) return false;
        finish(now, 20 * 60);
        return true;
    }

    /** true, если срок вышел и цель брошена. */
    boolean expire(long now) {
        if (aim == null || now < deadline) return false;
        finish(now, 20 * 40);
        return true;
    }

    private void finish(long now, long pause) {
        aim = null;
        progress = 0;
        nextAt = now + pause;
    }

    /** Выбирает новую цель по характеру, настроению и усталости. null, если пока рано. */
    Aim choose(Brain b, long now) {
        if (aim != null || now < nextAt) return null;
        Aim[] all = Aim.values();
        double[] desire = new double[all.length];
        double total = 0;
        double tired = 1 - b.energy() / 100;
        for (int i = 0; i < all.length; i++) {
            double d = switch (all[i]) {
                case EXPLORE_AREA -> b.personality().curiosity;
                case STROLL -> 0.2 + b.feeling(Emotion.BOREDOM) / 150;
                case SIGHTSEE -> 0.15 + b.feeling(Emotion.CURIOSITY) / 150;
                case GATHER -> 0.35;
                case BOUQUET -> 0.05 + b.feeling(Emotion.JOY) / 250;
                case BE_USEFUL -> b.personality().sociability * 0.8;
                case TRAIN -> 0.15 + b.personality().courage * 0.4;
                case TAKE_BREAK -> tired * tired * 2;
            };
            // Стоя на месте, можно только отдыхать.
            if (b.mode() == Mode.STAY && all[i] != Aim.TAKE_BREAK) d = 0;
            desire[i] = d;
            total += d;
        }
        if (total <= 0.01) return null;
        Random random = b.random();
        double roll = random.nextDouble() * total;
        for (int i = 0; i < all.length; i++) {
            roll -= desire[i];
            if (desire[i] > 0 && roll <= 0) {
                aim = all[i];
                progress = 0;
                deadline = now + DURATION;
                return aim;
            }
        }
        return null;
    }
}
