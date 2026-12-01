package ru.denchik.brain;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Эпизодическая память: важное помнится долго, мелочи забываются. */
public final class Memory {
    public static final int CAPACITY = 120;

    public record Episode(long time, Event.Type type, UUID player, String name, String detail, int importance) {
    }

    private final List<Episode> episodes = new ArrayList<>();

    public void add(Episode episode) {
        episodes.add(episode);
        if (episodes.size() > CAPACITY) forgetWeakest(episode.time());
    }

    private void forgetWeakest(long now) {
        int worst = 0;
        double worstScore = Double.MAX_VALUE;
        for (int i = 0; i < episodes.size(); i++) {
            Episode e = episodes.get(i);
            // За каждый игровой день воспоминание теряет единицу веса.
            double score = e.importance() - (now - e.time()) / 24000.0;
            if (score < worstScore) {
                worstScore = score;
                worst = i;
            }
        }
        episodes.remove(worst);
    }

    public List<Episode> all() {
        return episodes;
    }

    /** Важные воспоминания о конкретном игроке, случившиеся не позже before. */
    public List<Episode> memorable(UUID player, long before) {
        List<Episode> out = new ArrayList<>();
        for (Episode e : episodes) {
            if (e.importance() >= 5 && e.time() <= before && player.equals(e.player())) out.add(e);
        }
        return out;
    }
}
