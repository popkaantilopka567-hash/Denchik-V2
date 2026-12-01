package ru.denchik.brain;

public enum Emotion {
    JOY(15), FEAR(5), ANGER(5), SADNESS(10), BOREDOM(20), CURIOSITY(35);

    /** Уровень, к которому эмоция возвращается сама (0..100). */
    public final double rest;

    Emotion(double rest) {
        this.rest = rest;
    }
}
