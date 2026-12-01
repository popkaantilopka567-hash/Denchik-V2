package ru.denchik.brain;

import java.util.UUID;

/** Один вариант поведения с оценкой полезности (обычно 0..1,5) и приоритетом. */
public record Option(Action action, double utility, Priority priority, UUID player) {
}
