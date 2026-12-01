package ru.denchik.brain;

import java.util.UUID;

/** Что-то произошло в мире. player может быть null. */
public record Event(Type type, UUID player, String name, String detail) {
    public enum Type {
        JOIN, PET, GIFT, GIFT_FOOD, GIFT_WEAPON, HIT_ME, KNOCKED_OUT, WOKEN, PLAYER_DIED, PLAYER_HURT,
        PLAYER_KILLED_MOB, I_KILLED_MOB, PLAYER_MINED_ORE, DEFENDED_ME, MODE_CHANGED, PICKED_ITEM, PICKED_FLOWER, ATE,
        NIGHTFALL, SUNRISE, RAIN_START, THUNDER, NEW_DIMENSION, CREEPER_NEAR
    }

    public static Event world(Type type, String detail) {
        return new Event(type, null, "", detail);
    }
}
