package ru.denchik.brain;

import java.util.UUID;

/** Решение мозга: цель и (если нужен) игрок, на которого она направлена. */
public record Decision(Goal goal, UUID player) {
}
