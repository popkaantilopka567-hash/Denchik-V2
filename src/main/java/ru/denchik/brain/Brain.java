package ru.denchik.brain;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

/**
 * Скриптовый мозг Дэнчика. Связывает эмоции, характер, память и отношения с четырьмя системами:
 * приоритеты событий, цели (GoalSystem), оценка действий (UtilityAI) и конечный автомат (StateMachine).
 * Не зависит от Minecraft. Время измеряется в игровых тиках (20 в секунду).
 */
public final class Brain {
    static final long SPEECH_GAP = 120;          // минимум 6 с между репликами
    static final long CHATTER_GAP = 20 * 75;     // болтовня по своей инициативе
    static final int RETALIATE_HITS = 4;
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
    private final List<Remark> speech = new ArrayList<>();
    private final Map<String, Long> saidAt = new LinkedHashMap<>();
    final StateMachine states = new StateMachine();
    final GoalSystem goals = new GoalSystem();
    final ExplorationMap map = new ExplorationMap();
    final Growth growth = new Growth();
    private final Map<Event.Type, Long> xpAt = new EnumMap<>(Event.Type.class);
    /** Бодрость 0..100: тратится на беготню, восстанавливается отдыхом. */
    double energy = 100;
    private final Map<Action, Long> blockedUntil = new EnumMap<>(Action.class);
    private final Map<UUID, Long> lastMoved = new LinkedHashMap<>();
    private boolean interrupted;
    private final ThreatDetector detector = new ThreatDetector();
    private ThreatDetector.Report threat = ThreatDetector.Report.CALM;
    private long whimUntil = 0;
    private long nextWhim = -1;

    private record Remark(String text, Priority priority, long expires) {
    }
    private long lastSpeech = -10000;
    private long lastChatter = 0;
    private long lastSlap = -SLAP_COOLDOWN;
    private UUID grudge;
    /** Когда игрок бил Дэнчика в последние секунды. */
    private final java.util.Map<UUID, java.util.ArrayDeque<Long>> beatings = new java.util.HashMap<>();
    private UUID avenging;
    private long avengeUntil;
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

    public Action action() {
        return states.action();
    }

    public State state() {
        return states.state();
    }

    StateMachine states() {
        return states;
    }

    /** Просьба игрока: добыть amount блоков ресурса resource. */
    public record Job(String resource, int amount, int done, UUID player, long since) {
    }

    private Job job;
    private UUID builder;
    private int toolTier;

    public int toolTier() {
        return toolTier;
    }
    private UUID recallPlayer;
    private long recallUntil;
    private long nextSelfJob = 20 * 90;
    private boolean craftPending;
    private long buildSince;
    private boolean pranks = true;
    private UUID prankTarget;
    private long prankUntil;
    private long prankReadyAt = 20 * 120;
    private long nextPrankCheck;
    private UUID bringTo;
    private long bringUntil;

    /** Включает или выключает шутки (config/denchik/settings.properties). */
    public void setPranks(boolean enabled) {
        pranks = enabled;
        if (!enabled) prankTarget = null;
    }

    /** Нужно ли сейчас высматривать обрывы: шутки включены и отдохнули. */
    public boolean prankWanted() {
        return pranks && clock >= prankReadyAt && mode != Mode.STAY && !downed();
    }

    public UUID prankTarget() {
        return prankTarget;
    }

    public void abortPrank() {
        prankTarget = null;
    }

    /** Кому он сейчас ставит блоки (просьба «поставь блоки»), иначе null. */
    public UUID building() {
        return builder;
    }

    public boolean startBuild(UUID player, String name) {
        Relationship r = relation(player, name);
        boolean ok = r.affinity >= -15 && !downed() && energy > 8 && job == null
                && threat.level() == ThreatDetector.Level.CALM;
        if (!ok) {
            say("job.refused", name, "", Priority.IMPORTANT);
            return false;
        }
        builder = player;
        buildSince = clock;
        interrupted = true;
        say("build.start", name, "", Priority.IMPORTANT);
        return true;
    }

    /** Поставлено placed блоков, reason пуст — всё получилось, иначе noblocks или spot. */
    public void finishBuild(int placed, String reason) {
        if (builder == null) return;
        Relationship r = relations.get(builder);
        builder = null;
        interrupted = true;
        String name = r == null ? "" : r.name;
        if (placed > 0) {
            if (r != null) r.change(2, 1);
            feel(Emotion.JOY, 8);
            grow(10, Growth.Skill.SPIRIT);
            say("build.done", name, String.valueOf(placed), Priority.IMPORTANT);
        } else {
            say("build.failed." + (reason.isEmpty() ? "spot" : reason), name, "", Priority.IMPORTANT);
        }
    }

    /** 0 — без инструментов, 1 — есть деревянная кирка, 2 — каменная. */
    public void setToolTier(int tier) {
        toolTier = tier;
    }

    /** Один раз true после самостоятельной добычи: пора скрафтить инструменты. */
    public boolean takeCraft() {
        boolean wanted = craftPending;
        craftPending = false;
        return wanted;
    }

    public Job job() {
        return job;
    }

    /** Кому нужно принести добытое. */
    public UUID bringTo() {
        return clock < bringUntil ? bringTo : null;
    }

    /** Принять просьбу. false — отказ (обидчику, в опасности, при усталости). */
    public boolean startJob(UUID player, String name, String resource, int amount) {
        Relationship r = relation(player, name);
        boolean ok = r.affinity >= -15 && !downed() && energy > 8 && threat.level() == ThreatDetector.Level.CALM;
        if (!ok) {
            say("job.refused", name, String.valueOf(amount), Priority.IMPORTANT);
            return false;
        }
        job = new Job(resource, amount, 0, player, clock);
        interrupted = true;
        feel(Emotion.BOREDOM, -10);
        String key = "job.start." + resource;
        say(lines.has(key) ? key : "job.start", name, String.valueOf(amount), Priority.IMPORTANT);
        return true;
    }

    /** Добыто ещё n блоков. */
    public void jobProgress(int n) {
        if (job == null) return;
        job = new Job(job.resource(), job.amount(), job.done() + n, job.player(), job.since());
        if (job.done() < job.amount()) return;
        if (job.player() == null) {
            String what = job.resource().equals("wood") ? "wood" : "stone";
            job = null;
            interrupted = true;
            craftPending = true;
            nextSelfJob = clock + 20 * 60 * 3;
            feel(Emotion.JOY, 6);
            grow(10, Growth.Skill.SPIRIT);
            say("self.done." + what, "", "", Priority.IMPORTANT);
            return;
        }
        UUID who = job.player();
        bringTo = who;
        bringUntil = clock + 20 * 180;
        job = null;
        interrupted = true;
        Relationship r = relations.get(who);
        if (r != null) r.change(3, 1);
        feel(Emotion.JOY, 12);
        grow(15, Growth.Skill.SPIRIT);
        say("job.done", r == null ? "" : r.name, "", Priority.IMPORTANT);
    }

    /** Задание не удалось: reason = none, full, timeout. */
    public void jobFailed(String reason) {
        if (job == null) return;
        if (job.player() == null) {
            boolean wood = job.resource().equals("wood");
            job = null;
            interrupted = true;
            craftPending = wood; // что успел принести, всё равно пустит в дело
            nextSelfJob = clock + 20 * 60 * 8;
            say("self.failed", "", "", Priority.IMPORTANT);
            return;
        }
        UUID who = job.player();
        job = null;
        interrupted = true;
        Relationship r = relations.get(who);
        String key = "job.failed." + reason;
        say(lines.has(key) ? key : "job.failed", r == null ? "" : r.name, "", Priority.IMPORTANT);
        // Что успел добыть, всё равно принесёт.
        bringTo = who;
        bringUntil = clock + 20 * 120;
    }

    public void cancelJob() {
        if (builder != null) {
            builder = null;
            interrupted = true;
        }
        if (job == null) return;
        Relationship r = relations.get(job.player());
        job = null;
        interrupted = true;
        say("job.cancel", r == null ? "" : r.name, "", Priority.IMPORTANT);
    }

    public Growth growth() {
        return growth;
    }

    public GoalSystem goals() {
        return goals;
    }

    /** Последняя оценка опасности. */
    public ThreatDetector.Report threat() {
        return threat;
    }

    public double energy() {
        return energy;
    }

    Random random() {
        return random;
    }

    UUID grudge() {
        return grudge;
    }

    /** Игрок, которому Дэнчик сейчас даёт сдачи, или null. */
    UUID avenging() {
        return clock < avengeUntil ? avenging : null;
    }

    boolean slapReady() {
        return clock - lastSlap >= SLAP_COOLDOWN;
    }

    boolean blocked(Action action) {
        return clock < blockedUntil.getOrDefault(action, Long.MIN_VALUE);
    }

    private void block(Action action, long ticks) {
        blockedUntil.put(action, clock + ticks);
        states.release(action);
    }

    /** Действие не получилось (некуда идти, нечего дать): на время забыть о нём. */
    public void failed(Action action) {
        block(action, 20 * 20);
    }

    /** true после важного события: подумать нужно немедленно. */
    public boolean needsRethink() {
        return interrupted;
    }

    /** Игрок давно стоит на месте. */
    public boolean playerIdle(UUID id) {
        return clock - lastMoved.getOrDefault(id, clock) >= 20 * 6;
    }

    /** Насколько далеко Дэнчик позволяет себе отойти от игрока. */
    public double leash(UUID id) {
        if (mode == Mode.FREE) return 40;
        return playerIdle(id) || clock < whimUntil ? 20 : 7;
    }

    /** Может ли заняться своими делами. */
    boolean freeToRoam(Snapshot.Seen c) {
        if (mode == Mode.STAY) return false;
        if (c == null || mode == Mode.FREE) return true;
        return (playerIdle(c.id) || clock < whimUntil) && c.distance <= leash(c.id);
    }

    /** Выбирает из точек {x, z} ту, где Дэнчик бывал реже всего. */
    public int pickSpot(String dimension, List<int[]> candidates) {
        return map.pick(dimension, candidates, random);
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

    /** Команда «вернись»: бросает дела и бежит к игроку. false — если он Дэнчику враг. */
    public boolean recall(UUID id, String name) {
        Relationship r = relation(id, name);
        if (r.level() == Relationship.Level.ENEMY) {
            say("refuse", name, "", Priority.IMPORTANT);
            return false;
        }
        mode = Mode.FOLLOW;
        leader = id;
        recallPlayer = id;
        recallUntil = clock + 20 * 90;
        job = null;
        builder = null;
        prankTarget = null;
        nextSelfJob = Math.max(nextSelfJob, clock + 20 * 60 * 2);
        interrupted = true;
        say("recall", name, "", Priority.IMPORTANT);
        return true;
    }

    /** Кого он сейчас спешит найти по команде, иначе null. */
    public UUID recalled() {
        return clock < recallUntil ? recallPlayer : null;
    }

    public void recallDone() {
        recallUntil = 0;
    }

    /** Игрок переключает режим. Тот, кому Дэнчик не доверяет, командовать не может. */
    /** Включает нужный режим (просьба игрока словами). false — если игрок Дэнчику враг. */
    public boolean setMode(Mode wanted, UUID id, String name) {
        interrupted = true;
        Relationship r = relation(id, name);
        if (r.level() == Relationship.Level.ENEMY) {
            say("refuse", name, "", Priority.IMPORTANT);
            return false;
        }
        mode = wanted;
        leader = id;
        say("mode." + mode.name().toLowerCase(), name, "", Priority.IMPORTANT);
        return true;
    }

    /** Мировая: нейтральное отношение, обиды и злость забыты. Для команды /denchik помириться. */
    public void reconcile(UUID id, String name) {
        Relationship r = relation(id, name);
        r.affinity = Math.max(r.affinity, 5);
        r.trust = Math.max(r.trust, 30);
        if (id.equals(grudge)) grudge = null;
        if (id.equals(avenging)) avenging = null;
        feel(Emotion.ANGER, -100);
        interrupted = true;
    }

    /** Убирает уже приготовленные реплики: когда о действии рассказывает нейросеть, готовая фраза не нужна. */
    public void clearSpeech() {
        speech.clear();
    }

    public boolean hasSpeech() {
        return !speech.isEmpty();
    }

    public void refuse(String name) {
        say("refuse", name, "", Priority.IMPORTANT);
    }

    public boolean cycleMode(UUID id, String name) {
        interrupted = true;
        Relationship r = relation(id, name);
        if (r.level() == Relationship.Level.ENEMY) {
            say("refuse", name, "", Priority.IMPORTANT);
            return false;
        }
        mode = mode.next();
        leader = id;
        say("mode." + mode.name().toLowerCase(), name, "", Priority.IMPORTANT);
        return true;
    }

    /** Следующая реплика: сначала самые важные; устаревшие выбрасываются. null, если говорить нечего. */
    public String pollSpeech() {
        speech.removeIf(r -> clock > r.expires());
        Remark best = null;
        for (Remark r : speech) {
            if (best == null || r.priority().compareTo(best.priority()) > 0) best = r;
        }
        if (best == null) return null;
        speech.remove(best);
        return best.text();
    }

    // ------------------------------------------------------------------ события

    private record Logged(long time, String text) {
    }

    private final java.util.ArrayDeque<Logged> log = new java.util.ArrayDeque<>();

    /** Что происходило недавно, от старого к новому: «12 с назад: игрок получил урон». */
    /** Сознательная заметка: игрок просит запомнить. Хранится долго и сохраняется вместе с остальной памятью. */
    public void remember(UUID player, String name, String text) {
        String note = text == null ? "" : text.replaceAll("[\\t\\r\\n]+", " ").trim();
        if (note.length() > 140) note = note.substring(0, 140);
        if (note.isEmpty()) return;
        memory.add(new Memory.Episode(clock, Event.Type.NOTE, player, name == null ? "" : name, note, 9));
    }

    /** Долгая память: самое важное из прошлого, кроме того, что случилось только что. Для нейросети. */
    public List<String> memories(int max, long skipWithinTicks) {
        List<Memory.Episode> pool = new ArrayList<>();
        for (Memory.Episode e : memory.all()) {
            if (e.importance() >= 5 && clock - e.time() > skipWithinTicks
                    && Narrator.describe(new Event(e.type(), e.player(), e.name(), e.detail())) != null) pool.add(e);
        }
        pool.sort((a, b) -> Double.compare(score(b), score(a)));
        List<Memory.Episode> top = new ArrayList<>(pool.subList(0, Math.min(max, pool.size())));
        top.sort((a, b) -> Long.compare(a.time(), b.time()));
        List<String> out = new ArrayList<>();
        for (Memory.Episode e : top) {
            long days = (clock - e.time()) / 24000;
            String when = days <= 0 ? "ранее сегодня" : days + " дн. назад";
            out.add(when + ": " + Narrator.describe(new Event(e.type(), e.player(), e.name(), e.detail())));
        }
        return out;
    }

    private double score(Memory.Episode e) {
        return e.importance() - (clock - e.time()) / 24000.0 + (e.type() == Event.Type.NOTE ? 5 : 0);
    }

    public List<String> recentEvents(int max, long withinTicks) {
        List<String> out = new ArrayList<>();
        for (Logged entry : log) {
            long age = clock - entry.time();
            if (age <= withinTicks) out.add(Math.max(0, age / 20) + " с назад: " + entry.text());
        }
        return out.size() > max ? new ArrayList<>(out.subList(out.size() - max, out.size())) : out;
    }

    public void onEvent(Event event) {
        String told = Narrator.describe(event);
        if (told != null) {
            log.addLast(new Logged(clock, told));
            while (log.size() > 16) log.pollFirst();
        }
        Relationship r = event.player() == null ? null : relation(event.player(), event.name());
        int repeats = 0;
        if (r != null) {
            repeats = r.count(event.type());
            r.counts.put(event.type(), repeats + 1);
        }
        reward(event);
        // Привыкание: один и тот же поступок радует всё меньше.
        double fade = 1.0 / (1.0 + repeats * 0.15);
        int importance = 2;
        String key = event.type().name().toLowerCase();
        Priority priority = event.type().priority();

        switch (event.type()) {
            case JOIN -> {
                boolean known = r != null && r.lastSeen >= 0;
                key = known ? "join." + r.level().name().toLowerCase() : "join.new";
                feel(Emotion.JOY, known ? Math.max(0, r.affinity) * 0.3 : 3);
                feel(Emotion.CURIOSITY, known ? 0 : 25);
                if (leader == null) leader = event.player();
                importance = known ? 1 : 7;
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
            }
            case GIFT, GIFT_FOOD, GIFT_WEAPON -> {
                if (r == null) return;
                double value = event.type() == Event.Type.GIFT ? 7 : event.type() == Event.Type.GIFT_FOOD ? 6 : 10;
                r.change(value * fade + 1, 4 * fade);
                feel(Emotion.JOY, 25 * fade + 5);
                feel(Emotion.ANGER, -20);
                personality.shift(0, 0.005, -0.005);
                importance = 6;
                String kind = key + "." + ItemKinds.of(event.detail());
                if (lines.has(kind)) key = kind;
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
                // Долго бьют: считаем удары за последние 20 секунд.
                var hits = beatings.computeIfAbsent(event.player(), id -> new java.util.ArrayDeque<>());
                hits.addLast(clock);
                while (!hits.isEmpty() && clock - hits.peekFirst() > 20 * 20) hits.removeFirst();
                if (hits.size() >= RETALIATE_HITS) {
                    if (clock >= avengeUntil || !event.player().equals(avenging)) {
                        key = "hit_me.retaliate";
                        feel(Emotion.ANGER, 40);
                    }
                    avenging = event.player();
                    avengeUntil = clock + 20 * 8; // каждый новый удар продлевает
                    grudge = avenging;
                    interrupted = true;
                }
            }
            case KNOCKED_OUT -> {
                downed = true;
                states.force(Action.DOWNED, clock);
                if (r != null) r.change(-15, -15);
                feel(Emotion.FEAR, 30);
                personality.shift(-0.03, 0, 0.01);
                importance = 9;
            }
            case WOKEN -> {
                downed = false;
                states.force(Action.IDLE, clock);
                if (r != null) r.change(5, 6);
                feel(Emotion.ANGER, 10);
                feel(Emotion.FEAR, -30);
                importance = 6;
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
            }
            case PLAYER_HURT -> {
                interrupted = true;
                if (r == null || r.affinity < 0 || !ready("player_hurt", 20 * 20)) return;
                feel(Emotion.FEAR, 5);
                if (lines.has("player_hurt." + event.detail())) key = "player_hurt." + event.detail();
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
            case PICKED_ITEM -> {
                String kind = ItemKinds.of(event.detail());
                boolean valuable = ItemKinds.isValuable(event.detail());
                progress(GoalSystem.Aim.GATHER, 1);
                feel(Emotion.JOY, valuable ? 15 : 4);
                feel(Emotion.BOREDOM, -15);
                importance = valuable ? 6 : 1;
                // Про одно и то же не болтает: пауза своя на каждый вид предметов.
                if (!ready("picked." + kind, 20 * 20)) return;
                if (lines.has("picked_item." + kind)) key = "picked_item." + kind;
                if (valuable) priority = Priority.IMPORTANT;
            }
            case PICKED_FLOWER -> {
                progress(GoalSystem.Aim.BOUQUET, 1);
                feel(Emotion.JOY, 4);
                feel(Emotion.BOREDOM, -15);
                importance = 1;
                if (!ready(key, 20 * 60)) return;
            }
            case BACKPACK_FULL -> {
                if (!ready("full", 20 * 30)) return;
                importance = 1;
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
            }
            case CREEPER_NEAR -> {
                if (!ready("creeper", 20 * 20)) return;
                feel(Emotion.FEAR, 35);
            }
            case ME_HURT -> {
                detector.noteDamage(0.3, clock);
                interrupted = true;
                if (!ready("me_hurt", 20 * 8)) return;
                feel(Emotion.FEAR, 12 * (1.2 - personality.courage));
                importance = 4;
                if (lines.has("me_hurt." + event.detail())) key = "me_hurt." + event.detail();
            }
            case THREAT_SPOTTED -> {
                if (!ready("spotted." + event.detail(), 20 * 45)) return;
                feel(Emotion.FEAR, 8 * (1.2 - personality.courage));
                feel(Emotion.BOREDOM, -20);
                importance = 3;
                if (lines.has("threat_spotted." + event.detail())) key = "threat_spotted." + event.detail();
            }
            case ALL_CLEAR -> {
                feel(Emotion.FEAR, -15);
                importance = 1;
                if (!ready("all_clear", 20 * 60)) return;
            }
            case RAIN_STOP -> {
                feel(Emotion.SADNESS, -10);
                importance = 1;
            }
            case PLAYER_SLEEP -> {
                if (!ready("sleep", 20 * 120)) return;
            }
            case PLAYER_OPENED_CHEST -> {
                feel(Emotion.CURIOSITY, 4);
                importance = 1;
                if (!ready("chest", 20 * 180)) return;
            }
            case PLAYER_DANGEROUS_ITEM -> {
                if (!ready("danger." + event.detail(), 20 * 30)) return;
                feel(Emotion.FEAR, 15);
                importance = 4;
                if (lines.has("player_dangerous_item." + event.detail())) {
                    key = "player_dangerous_item." + event.detail();
                }
            }
            case PLAYER_HIT_ANIMAL -> {
                if (!ready("animal", 20 * 90)) return;
                if (r != null) r.change(-0.5, -0.5);
                feel(Emotion.SADNESS, 5);
            }
            case FOUND_TREASURE -> {
                if (!ready("treasure", 20 * 30)) return;
                feel(Emotion.JOY, 15);
                feel(Emotion.CURIOSITY, 15);
                importance = 6;
            }
            case FOUND_BLOCK -> {
                if (!ready("block", 20 * 120)) return;
                feel(Emotion.CURIOSITY, 15);
                feel(Emotion.BOREDOM, -15);
                importance = 4;
                if (lines.has("found_block." + event.detail())) key = "found_block." + event.detail();
            }
            case MODE_CHANGED, LEVEL_UP, MINED -> {
                return;
            }
            case PRANKED -> {
                prankTarget = null;
                prankReadyAt = clock + 20 * 60 * 5;
                feel(Emotion.JOY, 12);
                feel(Emotion.BOREDOM, -20);
                if (r != null) r.change(-2, -1);
                importance = 3;
            }
            case TRAINED -> {
                feel(Emotion.BOREDOM, -8);
                feel(Emotion.JOY, 2);
                progress(GoalSystem.Aim.TRAIN, 1);
                return;
            }
            case PLAYER_CHOPPED -> {
                if (!ready("chopped", 20 * 90)) return;
                feel(Emotion.BOREDOM, -5);
                importance = 1;
            }
            case PLAYER_DUG -> {
                if (!ready("dug", 20 * 150)) return;
                importance = 1;
                if (lines.has("player_dug." + event.detail())) key = "player_dug." + event.detail();
            }
            case PLAYER_PLACED -> {
                if (lines.has("player_placed." + event.detail())) {
                    if (!ready("placed." + event.detail(), 20 * 60)) return;
                    key = "player_placed." + event.detail();
                } else if (!ready("placed", 20 * 120)) return;
                importance = 1;
            }
            case PLAYER_ATTACKED -> {
                if (r == null || r.affinity < -15 || !ready("attacked", 20 * 15)) return;
                feel(Emotion.ANGER, 6);
            }
            case DISCOVERED -> {
                feel(Emotion.CURIOSITY, 6);
                feel(Emotion.BOREDOM, -6);
                importance = 1;
                // Новые участки засчитываются, только когда он сам пошёл исследовать.
                if (states.action() == Action.EXPLORE) progress(GoalSystem.Aim.EXPLORE_AREA, 1);
                if (states.action() != Action.EXPLORE || !ready("discovered", 20 * 90)) return;
            }
            case STROLLED -> {
                feel(Emotion.BOREDOM, -12);
                progress(GoalSystem.Aim.STROLL, 1);
                block(Action.WALK, 20 * 8);
                return;
            }
            case OBSERVED -> {
                feel(Emotion.CURIOSITY, -10);
                feel(Emotion.BOREDOM, -15);
                feel(Emotion.JOY, 5);
                progress(GoalSystem.Aim.SIGHTSEE, 1);
                block(Action.OBSERVE, 20 * 30);
                importance = 2;
                if (lines.has("observed." + event.detail())) key = "observed." + event.detail();
            }
            case STARED -> {
                if (r == null || !ready("stared", 20 * 120)) return;
                if (r.affinity < -15) {
                    key = "stared.bad";
                    feel(Emotion.ANGER, 6);
                    feel(Emotion.FEAR, 4);
                } else {
                    feel(Emotion.CURIOSITY, 6);
                    feel(Emotion.JOY, 2);
                }
                importance = 3;
            }
            case LOITER -> {
                if (r == null || !ready("loiter", 20 * 180)) return;
                feel(Emotion.BOREDOM, 8);
                importance = 2;
            }
            case CLOSE -> {
                if (r == null || !ready("close", 20 * 90)) return;
                if (r.affinity < -15) {
                    key = "close.bad";
                    feel(Emotion.FEAR, 8);
                    feel(Emotion.ANGER, 4);
                } else {
                    feel(Emotion.JOY, 3);
                }
                importance = 3;
            }
            case BED_BROKEN -> {
                if (r != null) r.change(-8, -3);
                feel(Emotion.ANGER, 30);
                feel(Emotion.JOY, -15);
                personality.shift(0, 0, 0.005);
                importance = 8;
            }
            case WARNED -> block(Action.WARN, 20 * 20);
            case HELPED_FOOD, HELPED_TORCH, HELPED_DELIVER, HELPED_DEFEND -> {
                if (r != null) r.change(1.5 * fade, 3 * fade);
                feel(Emotion.JOY, 8);
                feel(Emotion.BOREDOM, -20);
                personality.shift(0, 0.004, -0.003);
                importance = 4;
                progress(GoalSystem.Aim.BE_USEFUL, 1);
                if (event.type() == Event.Type.HELPED_FOOD) block(Action.SHARE_FOOD, 20 * 90);
                if (event.type() == Event.Type.HELPED_TORCH) {
                    block(Action.TORCH, 20 * 15);
                    if (!ready("torch", 20 * 90)) return;
                }
                if (event.type() == Event.Type.HELPED_DELIVER) block(Action.DELIVER, 20 * 180);
            }
        }
        if (priority.compareTo(Priority.IMPORTANT) >= 0) interrupted = true;
        memory.add(new Memory.Episode(clock, event.type(), event.player(),
                event.name(), event.detail(), importance));
        say(key, event.name(), event.detail(), priority);
        if (r != null) r.lastSeen = clock;
    }

    /** Опыт за дела: начисляется всегда, даже если Дэнчик промолчал. */
    private void reward(Event e) {
        int xp;
        Growth.Skill focus;
        long gap = 0;
        switch (e.type()) {
            case I_KILLED_MOB -> { xp = 25; focus = Growth.Skill.STRENGTH; }
            case HELPED_DEFEND -> { xp = 20; focus = Growth.Skill.STRENGTH; }
            case DEFENDED_ME -> { xp = 15; focus = Growth.Skill.SPIRIT; }
            case HELPED_FOOD, HELPED_TORCH, HELPED_DELIVER -> { xp = 12; focus = Growth.Skill.SPIRIT; }
            case ME_HURT -> { xp = 3; focus = Growth.Skill.VITALITY; gap = 200; }
            case HIT_ME -> { xp = 2; focus = Growth.Skill.VITALITY; gap = 100; }
            case ATE -> { xp = 2; focus = Growth.Skill.VITALITY; }
            case DISCOVERED -> { xp = 6; focus = Growth.Skill.AGILITY; }
            case STROLLED -> { xp = 5; focus = Growth.Skill.AGILITY; }
            case OBSERVED -> { xp = 4; focus = Growth.Skill.SPIRIT; }
            case FOUND_TREASURE, FOUND_BLOCK -> { xp = 4; focus = Growth.Skill.AGILITY; gap = 300; }
            case PICKED_ITEM -> { xp = 1; focus = Growth.Skill.AGILITY; gap = 100; }
            case PET -> { xp = 2; focus = Growth.Skill.SPIRIT; gap = 1200; }
            case GIFT, GIFT_FOOD, GIFT_WEAPON -> { xp = 4; focus = Growth.Skill.SPIRIT; }
            case MINED -> { xp = 2; focus = Growth.Skill.STRENGTH; gap = 40; }
            case TRAINED -> {
                xp = 8;
                focus = Growth.Skill.SPIRIT;
                for (Growth.Skill s : Growth.Skill.values()) if (s.name().equals(e.detail())) focus = s;
            }
            default -> {
                return;
            }
        }
        Long last = xpAt.get(e.type());
        if (gap > 0 && last != null && clock - last < gap) return;
        xpAt.put(e.type(), clock);
        grow(xp, focus);
    }

    /** Начисляет опыт и, если уровень вырос, радуется. */
    private void grow(int xp, Growth.Skill focus) {
        Growth.LevelUp up = growth.add(xp, focus, random);
        if (up == null) return;
        feel(Emotion.JOY, 30);
        feel(Emotion.BOREDOM, -20);
        if (up.skill() == Growth.Skill.STRENGTH) personality.shift(0.01, 0, 0);
        if (up.skill() == Growth.Skill.SPIRIT) personality.shift(0.015, 0, 0);
        memory.add(new Memory.Episode(clock, Event.Type.LEVEL_UP, null, "", String.valueOf(up.level()), 6));
        interrupted = true;
        String key = up.skill() == null ? "level_up" : "level_up." + up.skill().name().toLowerCase();
        say(key, "", String.valueOf(up.level()), Priority.IMPORTANT);
    }

    private boolean ready(String tag, long gap) {
        Long last = saidAt.get(tag);
        if (last != null && clock - last < gap) return false;
        saidAt.put(tag, clock);
        return true;
    }

    private void progress(GoalSystem.Aim aim, int amount) {
        if (goals.advance(aim, amount, clock)) {
            feel(Emotion.JOY, 15);
            feel(Emotion.BOREDOM, -25);
            say("aim.done." + aim.name().toLowerCase(), "", "", Priority.NORMAL);
        }
    }

    /** Мелкие реплики соблюдают паузу и молчат во время опасности; важные проходят всегда. */
    private void say(String key, String name, String detail, Priority priority) {
        if (priority.compareTo(Priority.IMPORTANT) < 0
                && (clock - lastSpeech < SPEECH_GAP || states.state() == State.SURVIVAL)) return;
        String line = lines.pick(key, random);
        if (line == null) return;
        if (speech.size() >= 2) {
            Remark weakest = speech.get(0);
            for (Remark r : speech) {
                if (r.priority().compareTo(weakest.priority()) < 0) weakest = r;
            }
            if (weakest.priority().compareTo(priority) > 0) return;
            speech.remove(weakest);
        }
        String text = line.replace("{name}", name == null || name.isEmpty() ? "эй" : name)
                .replace("{detail}", detail == null ? "" : detail);
        speech.add(new Remark(text, priority, clock + 20 * 10));
        lastSpeech = clock;
    }

    // ------------------------------------------------------------------ размышление

    /** Вызывается несколько раз в секунду: нужды, цели, оценка вариантов и переход между состояниями. */
    public Decision think(Snapshot s) {
        long dt = lastThink < 0 ? 10 : Math.max(0, s.time - lastThink);
        lastThink = s.time;
        clock = s.time;
        decay(dt);
        updateEnergy(dt);
        for (Snapshot.Seen p : s.players) {
            Relationship r = relation(p.id, p.name);
            if (p.moving || !lastMoved.containsKey(p.id)) lastMoved.put(p.id, clock);
            if (p.distance < 12) {
                // Обиды потихоньку проходят, а соседство сближает до уровня «приятель».
                if (r.affinity < 25) r.change(dt / 24000.0 * 4 * (0.5 + personality.sociability), 0);
                r.lastSeen = clock;
                feel(Emotion.BOREDOM, -dt * 0.004);
            }
        }
        if (downed) {
            states.force(Action.DOWNED, clock);
            interrupted = false;
            return new Decision(Action.DOWNED, null);
        }

        // Иногда ему просто взбредает в голову отойти по своим делам.
        if (nextWhim < 0) nextWhim = clock + 20 * 120;
        if (clock >= nextWhim) {
            nextWhim = clock + 20 * (150 + random.nextInt(200));
            if (mode == Mode.FOLLOW && threat.level() == ThreatDetector.Level.CALM && !s.dark) {
                whimUntil = clock + 20 * 25;
                say("whim", "", "", Priority.NORMAL);
            }
        }
        ThreatDetector.Level before = threat.level();
        threat = detector.assess(s, Math.min(0.95, personality.courage + 0.03 * growth.skill(Growth.Skill.SPIRIT)), id -> relations.containsKey(id)
                && relations.get(id).affinity >= -15);
        boolean calm = threat.level() == ThreatDetector.Level.CALM;
        if (!calm) whimUntil = 0;
        if (threat.level() != before) {
            interrupted = true;
            if (before == ThreatDetector.Level.CALM && threat.primary() != null) {
                onEvent(Event.world(Event.Type.THREAT_SPOTTED, threat.primary().kind));
            } else if (calm && before.compareTo(ThreatDetector.Level.DANGER) >= 0) {
                onEvent(Event.world(Event.Type.ALL_CLEAR, ""));
            }
        }
        if (threat.primary() != null && threat.primary().kind.equals("creeper") && threat.primary().distance < 8) {
            onEvent(Event.world(Event.Type.CREEPER_NEAR, "creeper"));
        }

        if (map.visit(s.dimension, s.x, s.z)) onEvent(Event.world(Event.Type.DISCOVERED, ""));
        goals.expire(clock);
        GoalSystem.Aim fresh = goals.choose(this, clock);
        if (fresh != null) say("aim.start." + fresh.name().toLowerCase(), "", "", Priority.NORMAL);
        if (states.action() == Action.REST) progress(GoalSystem.Aim.TAKE_BREAK, (int) dt);

        if (bringTo != null && !s.hasLoot) bringTo = null;
        if (prankTarget != null && clock > prankUntil) prankTarget = null;
        // Игрок ушёл далеко: самостоятельное дело бросает и догоняет.
        if (job != null && job.player() == null && s.players.stream().allMatch(p -> p.distance > 30)) {
            job = null;
            interrupted = true;
            nextSelfJob = clock + 20 * 60 * 3;
        }
        // Иногда уходит сам: рубит дерево, потом добывает камень и делает инструменты.
        if (job == null && builder == null && prankTarget == null && calm && mode != Mode.STAY && !downed()
                && toolTier < 2 && clock >= nextSelfJob && energy > 30 && s.health > 0.7 && !s.dark
                && !s.raining && s.dimension.equals("overworld") && s.players.stream().noneMatch(p -> p.moving)) {
            nextSelfJob = clock + 20 * 60 * (4 + random.nextInt(4));
            if (random.nextDouble() < 0.6) {
                boolean wood = toolTier == 0;
                job = new Job(wood ? "wood" : "cobble", wood ? 8 : 10, 0, null, clock);
                interrupted = true;
                say(wood ? "self.start.wood" : "self.start.stone", "", "", Priority.IMPORTANT);
            }
        }
        if (prankTarget == null && prankWanted() && calm && clock >= nextPrankCheck && s.health > 0.6) {
            for (Snapshot.Seen p : s.players) {
                if (p.ledgeDepth < 3) continue;
                // Решает раз в 15 секунд, пока игрок стоит на краю. Друзьям достаётся реже.
                nextPrankCheck = clock + 20 * 15;
                double liking = relation(p.id, p.name).affinity;
                double chance = (0.15 + 0.35 * personality.grumpiness) * (1 - Math.max(0, liking) / 200);
                if (random.nextDouble() < chance) {
                    prankTarget = p.id;
                    prankUntil = clock + 20 * 10;
                }
                break;
            }
        }
        if (job != null && clock - job.since() > 20 * 60 * 8) jobFailed("timeout");
        UUID target = chooseCompanion(s);
        Snapshot.Seen companion = target == null ? null : s.player(target);
        if (threat.level().compareTo(ThreatDetector.Level.DANGER) >= 0 && !s.armed) {
            feel(Emotion.FEAR, dt * 0.15 * (1 - personality.courage));
        }

        Action previous = states.action();
        Option choice = states.choose(UtilityAI.evaluate(this, s, companion), clock, interrupted, random);
        interrupted = false;
        if (choice.action() != previous) announce(choice, companion, s);
        chatter(s, companion);
        return new Decision(choice.action(), choice.player() != null ? choice.player() : target);
    }

    private void announce(Option choice, Snapshot.Seen companion, Snapshot s) {
        Snapshot.Seen who = choice.player() == null ? companion : s.player(choice.player());
        String name = who == null ? "" : who.name;
        if (choice.action() == Action.SLAP) {
            lastSlap = clock;
            say("slap", name, "", Priority.URGENT);
        } else if (ready("do." + choice.action(), 20 * 90)) {
            say("do." + choice.action().name().toLowerCase(), name,
                    threat.primary() == null ? "" : threat.primary().kind, choice.priority());
        }
    }

    private void updateEnergy(long dt) {
        double rate = switch (states.state()) {
            case RESTING -> 0.08;
            case DOWNED -> 0.02;
            case SURVIVAL, HELPING -> -0.012;
            case ALERT -> -0.004;
            case ACTIVITY -> -0.009;
            case COMPANION -> states.action() == Action.FOLLOW ? -0.007 : -0.002;
            case IDLE -> -0.001;
        };
        // Выносливый устаёт медленнее.
        if (rate < 0) rate *= 1 - 0.04 * growth.skill(Growth.Skill.SPIRIT);
        energy = Relationship.clamp(energy + rate * dt, 0, 100);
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
        for (Snapshot.Seen p : s.players) {
            double value = relation(p.id, p.name).affinity - p.distance * 0.5;
            if (value > bestScore) {
                best = p.id;
                bestScore = value;
            }
        }
        return best;
    }

    private void chatter(Snapshot s, Snapshot.Seen companion) {
        if (companion == null || companion.distance > 12 || threat.level() != ThreatDetector.Level.CALM) return;
        if (clock - lastChatter < CHATTER_GAP || clock - lastSpeech < CHATTER_GAP / 2) return;
        lastChatter = clock + random.nextInt(20 * 45);
        Relationship r = relation(companion.id, companion.name);
        int roll = random.nextInt(6);
        if (roll == 0) {
            List<Memory.Episode> old = memory.memorable(companion.id, clock - 20 * 180);
            if (!old.isEmpty()) {
                Memory.Episode e = old.get(random.nextInt(old.size()));
                say("recall." + e.type().name().toLowerCase(), companion.name, e.detail(), Priority.AMBIENT);
                return;
            }
        }
        String key;
        if (roll == 1 && companion.health < 0.35) key = "see.low_health";
        else if (roll == 1 && lines.has("see.holding." + companion.holding)) key = "see.holding." + companion.holding;
        else if (roll == 5 && lines.has("see.doing." + companion.doing)) key = "see.doing." + companion.doing;
        else if (roll == 2) key = "idle.opinion." + r.level().name().toLowerCase();
        else if (roll == 3) key = s.raining ? "idle.rain" : s.dark ? "idle.night" : "idle.day";
        else {
            Emotion top = Emotion.BOREDOM;
            for (Emotion e : Emotion.values()) {
                if (feeling(e) - e.rest > feeling(top) - top.rest) top = e;
            }
            key = "idle.mood." + top.name().toLowerCase();
        }
        say(key, companion.name, "", Priority.AMBIENT);
    }
}
