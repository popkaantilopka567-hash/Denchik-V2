package ru.denchik.brain;

/** Состояния конечного автомата. minDwell — сколько тиков состояние держится без веской причины уйти. */
public enum State {
    IDLE(20), COMPANION(40), ACTIVITY(100), RESTING(160), HELPING(40), ALERT(30), SURVIVAL(40), DOWNED(0);

    public final int minDwell;

    State(int minDwell) {
        this.minDwell = minDwell;
    }
}
