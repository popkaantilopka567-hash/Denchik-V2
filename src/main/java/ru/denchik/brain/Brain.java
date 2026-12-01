package ru.denchik.brain;

import java.util.ArrayDeque;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

/**
 * Скриптовый мозг Дэнчика: эмоции, характер, память, отношения и выбор цели по «полезности».
 * Не зависит от Minecraft. Время измеряется в игровых тиках (20 в секунду).
 */
public final class Brain {
    static final long SPEECH_GAP = 120;          // минимум 6 с между репликами
    static final long CHATTER_GAP = 20 * 75;     // болтовня по своей инициативе
    static final long SLAP_COOLDOWN = 20 * 600;  // подзатыльник не чаще раза в 10 минут

    final Map<Emotion, Double> emotions = new EnumMap<>(Emotion.class);
    final Map<UUID, Relationship> relations = new LinkedHashMap<>();
    final Memory memory = new Memory();
    Personality personality;
    Mode mode = Mode.FOLLOW;
    UUID leader;
    long clock = 0;

    private final Random random;
    private final Lines lines;
    private final ArrayDeque<String> speech = new ArrayDeque<>();
    private final Map<String, Long> saidAt = new LinkedHashMap<>();
    private Goal goal = Goal.IDLE;
    private long goalSince = 0;
    private long lastSpeech = -10000;
    private long lastChatter = 0;
    private long lastSlap = -SLAP_COOLDOWN;
    private UUID grudge;
    private long lastThink = -1;
    private boolean downed;

    public Brain(Lines lines, Random random) {
        this.lines = lines;
        this.random = random;
        this.personality = Personality.roll(random);
        for (Emotion e : Emotion.values()) emotions.put(e, e.rest);
    }

    public double feeling(Emotion e) {
        return emotions.get(e);
    }

    void feel(Emotion e, double delta) {
        emotions.put(e, Relationship.clamp(emotions.get(e) + delta, 0, 100));
    }

    public Relationship relation(UUID id, String name) {
        Relationship r = relations.computeIfAbsent(id, k -> new Relationship());
        if (name != null && !name.isEmpty()) r.name = name;
        return r;
    }

    public Memory memory() {
        return memory;
    }

    public Personality personality() {
        return personality;
    }

    public Mode mode() {
        return mode;
    }

    public Goal goal() {
        return goal;
    }

    public UUID leader() {
        return leader;
    }

    public long clock() {
        return clock;
    }

    public boolean downed() {
        return downed;
    }

    /** Игрок переключает режим. Тот, кому Дэнчик не доверяет, командовать не может. */
    public boolean cycleMode(UUID id, String name) {
        Relationship r = relation(id, name);
        if (r.level() == Relationship.Level.ENEMY) {
            say("refuse", name, "");
            return false;
        }
        mode = mode.next();
        leader = id;
        say("mode." + mode.name().toLowerCase(), name, "");
        return true;
    }

    /** Следующая готовая реплика для показа или null. */
    public String pollSpeech() {
        return speech.poll();
    }

    // ------------------------------------------------------------------ события

    public void onEvent(Event event) {
        Relationship r = event.player() == null ? null : relation(event.player(), event.name());
        int repeats = 0;
        if (r != null) {
            repeats = r.count(event.type());
            r.counts.put(event.type(), repeats + 1);
        }
        // Привыкание: один и тот же поступок радует всё меньше.
        double fade = 1.0 / (1.0 + repeats * 0.15);
        int importance = 2;
        String key = event.type().name().toLowerCase();
        boolean urgent = false;

        switch (event.type()) {
            case JOIN -> {
                boolean known = r != null && r.lastSeen >= 0;
                key = known ? "join." + r.level().name().toLowerCase() : "join.new";
                feel(Emotion.JOY, known ? Math.max(0, r.affinity) * 0.3 : 3);
                feel(Emotion.CURIOSITY, known ? 0 : 25);
                if (leader == null) leader = event.player();
                importance = known ? 1 : 7;
                urgent = true;
            }
            case PET -> {
                if (r == null) return;
                if (r.affinity < -15) {
                    key = "pet.bad";
                    feel(Emotion.ANGER, 8);
                } else {
                    // Гладить без конца бесполезно: в пределах минуты симпатия не растёт.
                    if (ready("pet.bonus", 20 * 60)) r.change(3 * fade + 0.5, 1);
                    feel(Emotion.JOY, 6);
                    feel(Emotion.BOREDOM, -15);
                    if (r.level() == Relationship.Level.FRIEND) key = "pet.friend";
                }
                urgent = true;
            }
            case GIFT, GIFT_FOOD, GIFT_WEAPON -> {
                if (r == null) return;
                double value = event.type() == Event.Type.GIFT ? 7 : event.type() == Event.Type.GIFT_FOOD ? 6 : 10;
                r.change(value * fade + 1, 4 * fade);
                feel(Emotion.JOY, 25 * fade + 5);
                feel(Emotion.ANGER, -20);
                personality.shift(0, 0.005, -0.005);
                importance = 6;
                urgent = true;
            }
            case HIT_ME -> {
                if (r == null) return;
                r.change(-8 - repeats * 0.5, -10);
                feel(Emotion.ANGER, 18 + 20 * personality.grumpiness);
                feel(Emotion.FEAR, 15 * (1 - personality.courage));
                feel(Emotion.JOY, -20);
                personality.shift(0, -0.005, 0.01);
                grudge = event.player();
                importance = 7;
                key = r.affinity > 30 ? "hit_me.friend" : "hit_me";
                urgent = true;
            }
            case KNOCKED_OUT -> {
                downed = true;
                goal = Goal.DOWNED;
                if (r != null) r.change(-15, -15);
                feel(Emotion.FEAR, 30);
                personality.shift(-0.03, 0, 0.01);
                importance = 9;
                urgent = true;
            }
            case WOKEN -> {
                downed = false;
                goal = Goal.IDLE;
                if (r != null) r.change(5, 6);
                feel(Emotion.ANGER, 10);
                feel(Emotion.FEAR, -30);
                importance = 6;
                urgent = true;
            }
            case PLAYER_DIED -> {
                feel(Emotion.SADNESS, r == null ? 5 : Math.max(0, r.affinity) * 0.5);
                if (r != null && r.affinity < -15) {
                    feel(Emotion.JOY, 15);
                    key = "player_died.enemy";
                } else if (lines.has("player_died." + event.detail())) {
                    key = "player_died." + event.detail();
                }
                if (event.player() != null && event.player().equals(grudge)) grudge = null;
                importance = 8;
                urgent = true;
            }
            case PLAYER_HURT -> {
                if (r == null || r.affinity < 0 || !ready("player_hurt", 20 * 45)) return;
                feel(Emotion.FEAR, 5);
            }
            case PLAYER_KILLED_MOB -> {
                if (r != null) r.change(0.5 * fade, 0.5);
                importance = 3;
                if (!ready("kill", 20 * 60)) return;
            }
            case DEFENDED_ME -> {
                if (r == null) return;
                r.change(9 * fade + 2, 8);
                feel(Emotion.FEAR, -25);
                feel(Emotion.JOY, 15);
                importance = 8;
                urgent = true;
            }
            case I_KILLED_MOB -> {
                feel(Emotion.JOY, 10);
                feel(Emotion.FEAR, -20);
                personality.shift(0.01, 0, 0);
                importance = 5;
            }
            case PLAYER_MINED_ORE -> {
                feel(Emotion.CURIOSITY, 12);
                importance = event.detail().contains("diamond") || event.detail().contains("debris") ? 6 : 2;
                if (importance < 6 && !ready("ore", 20 * 120)) return;
                if (importance == 6) key = "player_mined_ore.rare";
            }
            case PICKED_ITEM, PICKED_FLOWER -> {
                feel(Emotion.JOY, 4);
                feel(Emotion.BOREDOM, -15);
                importance = 1;
                if (!ready(key, 20 * 60)) return;
            }
            case ATE -> {
                feel(Emotion.JOY, 5);
                importance = 1;
            }
            case NIGHTFALL -> feel(Emotion.FEAR, 15 * (1 - personality.courage));
            case SUNRISE -> {
                feel(Emotion.FEAR, -20);
                feel(Emotion.JOY, 6);
            }
            case RAIN_START -> feel(Emotion.SADNESS, 10);
            case THUNDER -> feel(Emotion.FEAR, 25 * (1 - personality.courage));
            case NEW_DIMENSION -> {
                feel(Emotion.CURIOSITY, 40);
                feel(Emotion.FEAR, event.detail().equals("overworld") ? -10 : 20);
                importance = 7;
                if (lines.has("new_dimension." + event.detail())) key = "new_dimension." + event.detail();
                urgent = true;
            }
            case CREEPER_NEAR -> {
                feel(Emotion.FEAR, 35);
                if (!ready("creeper", 20 * 20)) return;
                urgent = true;
            }
            case MODE_CHANGED -> {
                return;
            }
        }
        memory.add(new Memory.Episode(clock, event.type(), event.player(),
                event.name(), event.detail(), importance));
        if (urgent) sayNow(key, event.name(), event.detail());
        else say(key, event.name(), event.detail());
        if (r != null) r.lastSeen = clock;
    }

    private boolean ready(String tag, long gap) {
        Long last = saidAt.get(tag);
        if (last != null && clock - last < gap) return false;
        saidAt.put(tag, clock);
        return true;
    }

    private void say(String key, String name, String detail) {
        if (clock - lastSpeech >= SPEECH_GAP) sayNow(key, name, detail);
    }

    private void sayNow(String key, String name, String detail) {
        String line = lines.pick(key, random);
        if (line == null) return;
        if (speech.size() >= 2) speech.poll();
        speech.add(line.replace("{name}", name == null || name.isEmpty() ? "эй" : name)
                .replace("{detail}", detail == null ? "" : detail));
        lastSpeech = clock;
    }

    // ------------------------------------------------------------------ размышление

    /** Вызывается несколько раз в секунду: обновляет эмоции и выбирает цель. */
    public Decision think(Snapshot s) {
        long dt = lastThink < 0 ? 10 : Math.max(0, s.time() - lastThink);
        lastThink = s.time();
        clock = s.time();
        decay(dt);
        for (Snapshot.Seen p : s.players()) {
            Relationship r = relation(p.id(), p.name());
            if (p.distance() < 12) {
                // Обиды потихоньку проходят, а соседство сближает до уровня «приятель».
                if (r.affinity < 25) r.change(dt / 24000.0 * 4 * (0.5 + personality.sociability), 0);
                r.lastSeen = clock;
                feel(Emotion.BOREDOM, -dt * 0.004);
            }
        }
        if (downed) return new Decision(Goal.DOWNED, null);

        UUID target = chooseCompanion(s);
        Snapshot.Seen companion = target == null ? null : s.player(target);
        Map<Goal, Double> score = new EnumMap<>(Goal.class);
        score.put(Goal.IDLE, 10.0);

        boolean threat = s.threatDistance() >= 0;
        if (threat) {
            double danger = Math.max(0, 16 - s.threatDistance()) * 6;
            boolean creeper = s.threatName().equals("creeper");
            boolean brave = s.armed() && !creeper && s.health() > 0.35
                    && personality.courage + feeling(Emotion.ANGER) / 200 > 0.3;
            if (brave && s.threatDistance() < 10) score.put(Goal.FIGHT, 60 + danger);
            else if (creeper || !s.armed() || s.health() <= 0.35 || s.threatDistance() < 6) {
                score.put(Goal.FLEE, 40 + danger + (1 - s.health()) * 40);
                feel(Emotion.FEAR, dt * 0.15 * (1 - personality.courage));
            }
        }
        if (s.hasFood() && s.health() < 0.75) score.put(Goal.EAT, 45 + (1 - s.health()) * 60);

        if (mode == Mode.STAY) score.put(Goal.STAY, 75.0);

        if (companion != null) {
            double d = companion.distance();
            if (mode == Mode.FOLLOW && d > 5) score.put(Goal.FOLLOW, 35 + Math.min(55, d * 2.5));
            if (mode == Mode.FREE && d > 8 && relation(target, "").affinity > 30) {
                score.put(Goal.APPROACH, 15 + personality.sociability * 30);
            }
            if (d < 7) score.put(Goal.WATCH, 8 + personality.sociability * 18 + feeling(Emotion.JOY) * 0.1);
        }
        if (mode != Mode.STAY) {
            boolean close = mode == Mode.FREE || companion == null || companion.distance() < 10;
            if (close) {
                score.put(Goal.EXPLORE, 8 + personality.curiosity * 15
                        + feeling(Emotion.BOREDOM) * 0.35 + (mode == Mode.FREE ? 12 : 0));
                if (s.itemDistance() >= 0) score.put(Goal.COLLECT, 42 - s.itemDistance() * 1.5);
                if (s.flowerDistance() >= 0 && !s.dark()) {
                    score.put(Goal.FLOWER, 8 + feeling(Emotion.BOREDOM) * 0.25 + feeling(Emotion.JOY) * 0.15);
                }
            }
            if (s.dark() && !threat) score.put(Goal.REST, mode == Mode.FREE ? 35.0 : 25.0);
        }

        // Редкая «воспитательная мера» против того, кто совсем достал.
        if (grudge != null && clock - lastSlap >= SLAP_COOLDOWN) {
            Snapshot.Seen g = s.player(grudge);
            if (g != null && g.distance() < 6 && g.health() > 0.5
                    && feeling(Emotion.ANGER) > 80 && relation(grudge, g.name()).affinity < -30
                    && random.nextDouble() < 0.05) {
                score.put(Goal.SLAP, 200.0);
                target = grudge;
            }
        }

        // Инерция: текущая цель получает бонус, чтобы Дэнчик не дёргался.
        if (score.containsKey(goal) && goal != Goal.SLAP) {
            score.merge(goal, clock - goalSince < 100 ? 14.0 : 5.0, Double::sum);
        }
        Goal best = Goal.IDLE;
        double bestScore = -1;
        for (Map.Entry<Goal, Double> e : score.entrySet()) {
            double value = e.getValue() + random.nextDouble() * 3;
            if (value > bestScore) {
                best = e.getKey();
                bestScore = value;
            }
        }
        if (best != goal) {
            goal = best;
            goalSince = clock;
            if (best == Goal.SLAP) {
                lastSlap = clock;
                sayNow("slap", relation(target, "").name, "");
            } else if (ready("goal." + best, 20 * 90)) {
                say("goal." + best.name().toLowerCase(), companion == null ? "" : companion.name(), s.threatName());
            }
        }
        chatter(s, companion);
        return new Decision(goal, target);
    }

    private void decay(long dt) {
        double k = 1 - Math.pow(0.5, dt / 900.0); // половина эмоции уходит за 45 с
        for (Emotion e : Emotion.values()) {
            double v = emotions.get(e);
            if (e != Emotion.BOREDOM) emotions.put(e, v + (e.rest - v) * k);
        }
        feel(Emotion.BOREDOM, dt * 0.008);
        if (feeling(Emotion.ANGER) < 25) grudge = null;
    }

    /** За кем идти: за выбранным лидером, иначе за самым симпатичным из тех, кто рядом. */
    private UUID chooseCompanion(Snapshot s) {
        if (leader != null && s.player(leader) != null) return leader;
        UUID best = null;
        double bestScore = -Double.MAX_VALUE;
        for (Snapshot.Seen p : s.players()) {
            double value = relation(p.id(), p.name()).affinity - p.distance() * 0.5;
            if (value > bestScore) {
                best = p.id();
                bestScore = value;
            }
        }
        return best;
    }

    private void chatter(Snapshot s, Snapshot.Seen companion) {
        if (companion == null || companion.distance() > 12 || s.threatDistance() >= 0) return;
        if (clock - lastChatter < CHATTER_GAP || clock - lastSpeech < CHATTER_GAP / 2) return;
        lastChatter = clock + random.nextInt(20 * 45);
        Relationship r = relation(companion.id(), companion.name());
        int roll = random.nextInt(5);
        if (roll == 0) {
            List<Memory.Episode> old = memory.memorable(companion.id(), clock - 20 * 180);
            if (!old.isEmpty()) {
                Memory.Episode e = old.get(random.nextInt(old.size()));
                say("recall." + e.type().name().toLowerCase(), companion.name(), e.detail());
                return;
            }
        }
        if (roll == 1 && companion.health() < 0.35) say("see.low_health", companion.name(), "");
        else if (roll == 1 && lines.has("see.holding." + companion.holding())) {
            say("see.holding." + companion.holding(), companion.name(), "");
        } else if (roll == 2) say("idle.opinion." + r.level().name().toLowerCase(), companion.name(), "");
        else if (roll == 3) say(s.raining() ? "idle.rain" : s.dark() ? "idle.night" : "idle.day", companion.name(), "");
        else {
            Emotion top = Emotion.BOREDOM;
            for (Emotion e : Emotion.values()) {
                if (feeling(e) - e.rest > feeling(top) - top.rest) top = e;
            }
            say("idle.mood." + top.name().toLowerCase(), companion.name(), "");
        }
    }
}
