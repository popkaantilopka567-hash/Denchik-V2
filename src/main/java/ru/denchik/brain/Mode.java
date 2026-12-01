package ru.denchik.brain;

/** Режим, который игрок переключает Shift+ПКМ пустой рукой. */
public enum Mode {
    FOLLOW, STAY, FREE;

    public Mode next() {
        return values()[(ordinal() + 1) % values().length];
    }
}
