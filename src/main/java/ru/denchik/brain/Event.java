package ru.denchik.brain;

import java.util.UUID;

/** Что-то произошло в мире. player может быть null. */
public record Event(Type type, UUID player, String name, String detail) {
    public enum Type {
        JOIN, PET, GIFT, GIFT_FOOD, GIFT_WEAPON, HIT_ME, KNOCKED_OUT, WOKEN, PLAYER_DIED, PLAYER_HURT,
        PLAYER_KILLED_MOB, I_KILLED_MOB, PLAYER_MINED_ORE, DEFENDED_ME, MODE_CHANGED, PICKED_ITEM, PICKED_FLOWER, ATE,
        NIGHTFALL, SUNRISE, RAIN_START, THUNDER, NEW_DIMENSION, CREEPER_NEAR,
        PLAYER_ATTACKED, DISCOVERED, STROLLED, OBSERVED, WARNED, HELPED_FOOD, HELPED_TORCH, HELPED_DELIVER,
        HELPED_DEFEND,
        ME_HURT, THREAT_SPOTTED, ALL_CLEAR, RAIN_STOP, PLAYER_SLEEP, PLAYER_OPENED_CHEST, PLAYER_DANGEROUS_ITEM,
        PLAYER_HIT_ANIMAL, FOUND_TREASURE, FOUND_BLOCK, BACKPACK_FULL,
        PLAYER_CHOPPED, PLAYER_DUG, PLAYER_PLACED, TRAINED, LEVEL_UP, MINED, PRANKED, BED_NEEDED, CRAFTED, ARMORED, NOTE, STARED, LOITER, CLOSE, BED_BROKEN;

        /** Важность события: от неё зависят очередь реплик и прерывание текущих дел. */
        public Priority priority() {
            return switch (this) {
                case KNOCKED_OUT, WOKEN, CREEPER_NEAR -> Priority.CRITICAL;
                case HIT_ME, ME_HURT, PLAYER_ATTACKED, PLAYER_DIED, WARNED, PLAYER_DANGEROUS_ITEM -> Priority.URGENT;
                case JOIN, PET, GIFT, GIFT_FOOD, GIFT_WEAPON, DEFENDED_ME, PLAYER_HURT, NEW_DIMENSION, THUNDER,
                        HELPED_FOOD, HELPED_DELIVER, HELPED_DEFEND, MODE_CHANGED, THREAT_SPOTTED,
                        FOUND_TREASURE, BED_NEEDED, CRAFTED, ARMORED, BED_BROKEN -> Priority.IMPORTANT;
                case PLAYER_KILLED_MOB, I_KILLED_MOB, PLAYER_MINED_ORE, HELPED_TORCH, ALL_CLEAR, PLAYER_SLEEP,
                        PLAYER_OPENED_CHEST, PLAYER_HIT_ANIMAL, FOUND_BLOCK, NIGHTFALL, SUNRISE, STARED, LOITER, CLOSE,
                        RAIN_START, RAIN_STOP, PICKED_ITEM, BACKPACK_FULL -> Priority.NORMAL;
                default -> Priority.AMBIENT;
            };
        }
    }

    public static Event world(Type type, String detail) {
        return new Event(type, null, "", detail);
    }
}
