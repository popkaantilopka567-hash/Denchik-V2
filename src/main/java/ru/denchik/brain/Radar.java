package ru.denchik.brain;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.function.ToDoubleFunction;

/**
 * Следит за объектами, о появлении которых сообщают события игры. Вместо поиска по миру проверяет
 * только известные объекты, причём далёкие — тем реже, чем они дальше.
 */
public final class Radar<T> {
    static final long MAX_DELAY = 100;

    private final Map<T, Long> nextCheck = new IdentityHashMap<>();
    private long checks;

    public void add(T item) {
        nextCheck.put(item, 0L);
    }

    public void remove(T item) {
        nextCheck.remove(item);
    }

    public void clear() {
        nextCheck.clear();
    }

    public int size() {
        return nextCheck.size();
    }

    /** Сколько раз пришлось измерять расстояние (для тестов). */
    public long checks() {
        return checks;
    }

    /** Дэнчик телепортировался: всё нужно проверить заново. */
    public void invalidate() {
        nextCheck.replaceAll((item, time) -> 0L);
    }

    /**
     * @param gone     объект исчез и его можно забыть
     * @param distance расстояние до объекта; бесконечность — он в другом измерении
     * @return объекты в пределах range
     */
    public List<T> nearby(long now, double range, Predicate<T> gone, ToDoubleFunction<T> distance) {
        List<T> out = new ArrayList<>();
        var iterator = nextCheck.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            if (now < entry.getValue()) continue;
            T item = entry.getKey();
            if (gone.test(item)) {
                iterator.remove();
                continue;
            }
            checks++;
            double d = distance.applyAsDouble(item);
            if (d <= range) {
                out.add(item);
            } else {
                // Даже быстрый моб проходит меньше блока за тик.
                entry.setValue(now + (long) Math.min(MAX_DELAY, Math.max(1, d - range)));
            }
        }
        return out;
    }
}
