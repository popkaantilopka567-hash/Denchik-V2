package ru.denchik.brain;

/** Конкретные действия. Каждое принадлежит одному состоянию; commit — на сколько тиков он за него берётся. */
public enum Action {
    IDLE(State.IDLE, 20, 60),
    STAY(State.IDLE, 40, 80),

    FOLLOW(State.COMPANION, 0, 0),
    WATCH(State.COMPANION, 60, 160),
    APPROACH(State.COMPANION, 80, 160),

    WALK(State.ACTIVITY, 140, 300),
    EXPLORE(State.ACTIVITY, 200, 440),
    OBSERVE(State.ACTIVITY, 120, 220),
    COLLECT(State.ACTIVITY, 60, 120),
    FLOWER(State.ACTIVITY, 80, 140),
    TRAIN(State.ACTIVITY, 200, 400),
    MINE(State.HELPING, 0, 0),
    PRANK(State.ACTIVITY, 20, 240),
    BUILD(State.HELPING, 0, 0),
    SENTRY(State.ACTIVITY, 300, 700),

    REST(State.RESTING, 200, 400),

    GUARD(State.ALERT, 0, 0),

    DEFEND(State.HELPING, 0, 0),
    WARN(State.HELPING, 40, 40),
    SHARE_FOOD(State.HELPING, 100, 160),
    TORCH(State.HELPING, 60, 100),
    DELIVER(State.HELPING, 120, 200),

    FLEE(State.SURVIVAL, 0, 0),
    FIGHT(State.SURVIVAL, 0, 0),
    EAT(State.SURVIVAL, 30, 40),
    SLAP(State.SURVIVAL, 60, 60),
    RETALIATE(State.SURVIVAL, 0, 0),

    DOWNED(State.DOWNED, 0, 0);

    public final State state;
    public final int minCommit;
    public final int maxCommit;

    Action(State state, int minCommit, int maxCommit) {
        this.state = state;
        this.minCommit = minCommit;
        this.maxCommit = maxCommit;
    }
}
