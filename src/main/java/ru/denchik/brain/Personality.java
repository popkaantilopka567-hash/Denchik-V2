package ru.denchik.brain;

import java.util.Random;

/** Характер (0..1). Задаётся при создании мира и медленно меняется от пережитого. */
public final class Personality {
    public double courage;
    public double sociability;
    public double curiosity;
    public double grumpiness;

    /** Дэнчик по натуре угрюмый и дерзкий, но у каждого мира он чуть свой. */
    public static Personality roll(Random random) {
        Personality p = new Personality();
        p.courage = 0.3 + random.nextDouble() * 0.4;
        p.sociability = 0.25 + random.nextDouble() * 0.35;
        p.curiosity = 0.4 + random.nextDouble() * 0.4;
        p.grumpiness = 0.55 + random.nextDouble() * 0.35;
        return p;
    }

    void shift(double dCourage, double dSocial, double dGrumpy) {
        courage = Relationship.clamp(courage + dCourage, 0.05, 0.95);
        sociability = Relationship.clamp(sociability + dSocial, 0.05, 0.95);
        grumpiness = Relationship.clamp(grumpiness + dGrumpy, 0.05, 0.95);
    }
}
