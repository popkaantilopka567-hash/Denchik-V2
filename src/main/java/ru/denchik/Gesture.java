package ru.denchik;

/** Короткие анимации. Сервер выбирает жест, клиент его рисует. Длительность в тиках. */
public enum Gesture {
    NONE(0), WAVE(40), NOD(24), SHAKE(26), CHEER(36), FACEPALM(50), SCARED(40), ANGRY(30), SHRUG(30), POINT(36),
    // Мелкие привычки, когда Дэнчик стоит без дела.
    SCRATCH(45), STRETCH(55), LOOK_HAND(50), TAP_FOOT(60), SWAY(80),
    /** Его гладят: радуется. */
    PETTED(36);

    public final int duration;

    Gesture(int duration) {
        this.duration = duration;
    }
}
