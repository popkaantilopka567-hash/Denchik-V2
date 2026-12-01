package ru.denchik.brain;

import java.util.UUID;

/** Решение мозга: действие и (если нужен) игрок, на которого оно направлено. */
public record Decision(Action action, UUID player) {
}
