package ru.denchik.brain;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.Reader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/** Заранее написанные реплики из lines.txt. Ничего не генерируется. */
public final class Lines {
    private final Map<String, List<String>> byKey = new HashMap<>();
    private final Map<String, List<String>> recent = new HashMap<>();

    public static Lines load(Reader reader) throws IOException {
        Lines lines = new Lines();
        BufferedReader in = new BufferedReader(reader);
        String key = null;
        for (String raw; (raw = in.readLine()) != null; ) {
            String s = raw.replace("﻿", "").trim();
            if (s.isEmpty() || s.startsWith("#")) continue;
            if (s.startsWith("[") && s.endsWith("]")) {
                key = s.substring(1, s.length() - 1);
                lines.byKey.putIfAbsent(key, new ArrayList<>());
            } else if (key != null) {
                lines.byKey.get(key).add(s);
            }
        }
        return lines;
    }

    public boolean has(String key) {
        List<String> list = byKey.get(key);
        return list != null && !list.isEmpty();
    }

    public java.util.Set<String> keys() {
        return byKey.keySet();
    }

    /** Случайная реплика, не из числа недавно сказанных по этому ключу. null, если ключа нет. */
    public String pick(String key, Random random) {
        if (!has(key)) return null;
        List<String> all = byKey.get(key);
        List<String> used = recent.computeIfAbsent(key, k -> new ArrayList<>());
        List<String> fresh = new ArrayList<>(all);
        fresh.removeAll(used);
        if (fresh.isEmpty()) fresh = all;
        String chosen = fresh.get(random.nextInt(fresh.size()));
        used.add(chosen);
        while (used.size() > all.size() / 2) used.remove(0);
        return chosen;
    }
}
