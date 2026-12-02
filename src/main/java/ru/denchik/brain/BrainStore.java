package ru.denchik.brain;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;

/** Сохраняет память Дэнчика в обычный файл внутри папки мира. */
public final class BrainStore {
    private BrainStore() {
    }

    public static void save(Brain b, Path file) throws IOException {
        Properties p = new Properties();
        p.setProperty("clock", Long.toString(b.clock));
        p.setProperty("mode", b.mode.name());
        if (b.leader != null) p.setProperty("leader", b.leader.toString());
        Personality c = b.personality;
        p.setProperty("personality", c.courage + "," + c.sociability + "," + c.curiosity + "," + c.grumpiness);
        for (Emotion e : Emotion.values()) p.setProperty("emotion." + e, Double.toString(b.feeling(e)));
        for (Map.Entry<UUID, Relationship> entry : b.relations.entrySet()) {
            Relationship r = entry.getValue();
            String k = "player." + entry.getKey() + ".";
            p.setProperty(k + "name", r.name);
            p.setProperty(k + "affinity", Double.toString(r.affinity));
            p.setProperty(k + "trust", Double.toString(r.trust));
            p.setProperty(k + "lastSeen", Long.toString(r.lastSeen));
            r.counts.forEach((type, n) -> p.setProperty(k + "count." + type, Integer.toString(n)));
        }
        p.setProperty("energy", Double.toString(b.energy));
        p.setProperty("goal.next", Long.toString(b.goals.nextAt));
        if (b.goals.aim != null) {
            p.setProperty("goal", b.goals.aim.name() + "," + b.goals.progress + "," + b.goals.deadline);
        }
        p.setProperty("growth", b.growth.level + "," + b.growth.xp);
        for (Growth.Skill s : Growth.Skill.values()) {
            p.setProperty("skill." + s, Integer.toString(b.growth.skills.get(s)));
            p.setProperty("practice." + s, Integer.toString(b.growth.practice.get(s)));
        }
        b.map.cells.forEach((cell, n) -> p.setProperty("map." + cell, Integer.toString(n)));
        int i = 0;
        for (Memory.Episode e : b.memory.all()) {
            p.setProperty("memory." + i++, String.join("\t", Long.toString(e.time()), e.type().name(),
                    e.player() == null ? "-" : e.player().toString(), clean(e.name()), clean(e.detail()),
                    Integer.toString(e.importance())));
        }
        Files.createDirectories(file.toAbsolutePath().getParent());
        Path temp = file.resolveSibling(file.getFileName() + ".tmp");
        try (Writer out = Files.newBufferedWriter(temp, StandardCharsets.UTF_8)) {
            p.store(out, "Denchik memory");
        }
        Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
    }

    private static String clean(String s) {
        return s == null ? "" : s.replace('\t', ' ');
    }

    /** Загружает память; если файла нет, оставляет нового Дэнчика. */
    public static void load(Brain b, Path file) throws IOException {
        if (!Files.exists(file)) return;
        Properties p = new Properties();
        try (Reader in = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            p.load(in);
        }
        b.clock = Long.parseLong(p.getProperty("clock", "0"));
        b.mode = Mode.valueOf(p.getProperty("mode", "FOLLOW"));
        String leader = p.getProperty("leader");
        b.leader = leader == null ? null : UUID.fromString(leader);
        String[] c = p.getProperty("personality", "").split(",");
        if (c.length == 4) {
            b.personality.courage = Double.parseDouble(c[0]);
            b.personality.sociability = Double.parseDouble(c[1]);
            b.personality.curiosity = Double.parseDouble(c[2]);
            b.personality.grumpiness = Double.parseDouble(c[3]);
        }
        for (Emotion e : Emotion.values()) {
            b.emotions.put(e, Double.parseDouble(p.getProperty("emotion." + e, Double.toString(e.rest))));
        }
        b.energy = Double.parseDouble(p.getProperty("energy", "100"));
        b.goals.nextAt = Long.parseLong(p.getProperty("goal.next", Long.toString(b.clock + 20 * 30)));
        String[] g0 = p.getProperty("growth", "1,0").split(",");
        b.growth.level = Math.max(1, Math.min(Growth.MAX_LEVEL, Integer.parseInt(g0[0])));
        b.growth.xp = Integer.parseInt(g0[1]);
        b.growth.version++;
        for (Growth.Skill s : Growth.Skill.values()) {
            b.growth.skills.put(s, Integer.parseInt(p.getProperty("skill." + s, "0")));
            b.growth.practice.put(s, Integer.parseInt(p.getProperty("practice." + s, "0")));
        }
        String goal = p.getProperty("goal");
        if (goal != null) {
            String[] g = goal.split(",");
            b.goals.aim = GoalSystem.Aim.valueOf(g[0]);
            b.goals.progress = Integer.parseInt(g[1]);
            b.goals.deadline = Long.parseLong(g[2]);
        }
        for (String key : p.stringPropertyNames()) {
            if (key.startsWith("map.")) b.map.cells.put(key.substring(4), Integer.parseInt(p.getProperty(key)));
            if (!key.startsWith("player.")) continue;
            String[] parts = key.split("\\.");
            Relationship r = b.relation(UUID.fromString(parts[1]), null);
            String v = p.getProperty(key);
            switch (parts[2]) {
                case "name" -> r.name = v;
                case "affinity" -> r.affinity = Double.parseDouble(v);
                case "trust" -> r.trust = Double.parseDouble(v);
                case "lastSeen" -> r.lastSeen = Long.parseLong(v);
                case "count" -> r.counts.put(Event.Type.valueOf(parts[3]), Integer.parseInt(v));
                default -> {
                }
            }
        }
        b.memory.all().clear();
        for (int i = 0; p.containsKey("memory." + i); i++) {
            String[] f = p.getProperty("memory." + i).split("\t", -1);
            b.memory.add(new Memory.Episode(Long.parseLong(f[0]), Event.Type.valueOf(f[1]),
                    f[2].equals("-") ? null : UUID.fromString(f[2]), f[3], f[4], Integer.parseInt(f[5])));
        }
    }
}
