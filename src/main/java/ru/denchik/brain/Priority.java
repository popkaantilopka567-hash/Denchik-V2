package ru.denchik.brain;

/** Насколько срочно событие или действие. Более высокий приоритет прерывает более низкий. */
public enum Priority {
    AMBIENT, NORMAL, IMPORTANT, URGENT, CRITICAL
}
