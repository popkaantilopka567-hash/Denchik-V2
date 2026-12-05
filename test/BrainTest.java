import ru.denchik.brain.*;
import java.nio.file.*;
import java.util.*;

public class BrainTest {
    static int checks = 0;
    static Lines lines;
    static final UUID A = UUID.randomUUID(), B = UUID.randomUUID();

    static void check(boolean ok, String what) {
        checks++;
        if (!ok) throw new AssertionError(what);
    }

    static Snapshot snap(long t, UUID id, double dist) {
        Snapshot s = new Snapshot();
        s.time = t;
        if (id != null) s.players.add(new Snapshot.Seen(id, "Vasya", dist));
        return s;
    }

    static Snapshot threat(long t, double dist, boolean armed, double threat, String name) {
        Snapshot s = snap(t, A, dist);
        s.armed = armed;
        s.threats.add(new ThreatDetector.Threat(1, name, threat));
        return s;
    }

    static ThreatDetector.Threat mob(int id, String kind, double d, UUID hunts, UUID behind) {
        ThreatDetector.Threat t = new ThreatDetector.Threat(id, kind, d);
        t.hunts = hunts;
        t.behind = behind;
        return t;
    }

    static ThreatDetector.Report assess(boolean armed, double health, ThreatDetector.Threat... mobs) {
        Brain b = brain(1);
        Snapshot s = snap(0, A, 5);
        s.armed = armed;
        s.health = health;
        s.threats.addAll(List.of(mobs));
        b.think(s);
        return b.threat();
    }

    static Brain brain(int seed) {
        Brain b = new Brain(lines, new Random(seed));
        b.setToolTier(2); // у обычных тестов инструменты уже есть, самостоятельных походов нет
        return b;
    }

    static void requests() {
        var bag = java.util.List.of("oak_log", "cobblestone", "bread", "iron_sword");
        var r = Requests.parse("Дэнчик, выкинь дерево", bag);
        check(r != null && r.action().equals("drop") && r.item().equals("oak_log"), "drop wood");
        r = Requests.parse("брось 5 камней", bag);
        check(r != null && r.action().equals("drop") && r.item().equals("cobblestone") && r.amount() == 5, "drop stone 5");
        r = Requests.parse("дай мне хлеб", bag);
        check(r != null && r.action().equals("give") && r.item().equals("bread"), "give bread");
        check(Requests.parse("выкинь алмазы", bag) == null, "no such item");
        r = Requests.parse("добудь железа 32", bag);
        check(r != null && r.action().equals("mine") && r.item().equals("iron") && r.amount() == 32, "mine iron");
        r = Requests.parse("защити меня", bag);
        check(r != null && r.action().equals("guard"), "guard");
        r = Requests.parse("иди сюда", bag);
        check(r != null && r.action().equals("come"), "come");
        check(Requests.parse("как дела", bag) == null, "chat is not a request");
        check(Requests.matches("бревна", "birch_log"), "russian log");
        check(Requests.matches("oak_log", "oak_log"), "english id");
        check(!Requests.matches("алмаз", "oak_log"), "no false match");
    }

    static void narration() {
        Brain br = brain(5);
        br.think(snap(100, A, 5));
        br.onEvent(new Event(Event.Type.PLAYER_HURT, A, "Vasya", ""));
        br.onEvent(Event.world(Event.Type.NIGHTFALL, ""));
        br.think(snap(160, A, 5));
        var recent = br.recentEvents(8, 20 * 150);
        check(!recent.isEmpty(), "events are logged");
        check(recent.stream().anyMatch(t -> t.contains("Vasya")), "player name in narration");
        check(Narrator.describe(Event.world(Event.Type.NIGHTFALL, "")) != null, "nightfall described");
        check(br.recentEvents(1, 20 * 150).size() <= 1, "recent limit works");
        br.remember(A, "Vasya", "дом у реки\tна севере");
        br.think(snap(20 * 400, A, 5));
        var past = br.memories(8, 20 * 150);
        check(past.stream().anyMatch(t -> t.contains("дом у реки на севере")), "note remembered");
    }

    static void reactions() {
        for (Event.Type t : new Event.Type[]{Event.Type.STARED, Event.Type.LOITER, Event.Type.CLOSE,
                Event.Type.BED_BROKEN}) {
            Brain br = brain(9);
            br.think(snap(100, A, 2));
            br.onEvent(new Event(t, A, "Vasya", ""));
            check(Narrator.describe(new Event(t, A, "Vasya", "")) != null, t + " narrated");
            check(br.recentEvents(4, 1000).size() == 1, t + " logged");
        }
        Brain br = brain(10);
        br.think(snap(100, A, 2));
        double before = br.relation(A, "Vasya").affinity;
        br.onEvent(new Event(Event.Type.BED_BROKEN, A, "Vasya", ""));
        check(br.relation(A, "Vasya").affinity < before, "broken bed hurts relation");
    }

    static void items() {
        check(ItemKinds.of("diamond_pickaxe").equals("tool"), "pickaxe is a tool");
        check(ItemKinds.of("iron_axe").equals("weapon"), "axe is a weapon");
        check(ItemKinds.of("netherite_sword").equals("weapon"), "netherite sword is a weapon");
        check(ItemKinds.of("netherite_ingot").equals("netherite"), "netherite ingot");
        check(ItemKinds.of("cooked_beef").equals("food"), "cooked food");
        check(ItemKinds.isNice("diamond") && !ItemKinds.isNice("dirt"), "junk is not a gift");
        Brain br = brain(7);
        br.think(snap(100, A, 8));
        Snapshot s = snap(110, A, 8);
        s.itemDistance = 3;
        s.itemIsGift = true;
        Action got = br.think(s).action();
        check(got == Action.COLLECT, "walks to a thrown gift, got " + got);
        br = brain(8);
        br.think(snap(100, A, 8));
        br.onEvent(Event.world(Event.Type.PICKED_ITEM, "diamond"));
        check(br.pollSpeech() != null, "talks about a diamond");
    }

    static void retaliation() {
        Brain br = brain(11);
        br.think(snap(100, A, 2));
        for (int i = 0; i < 3; i++) br.onEvent(new Event(Event.Type.HIT_ME, A, "Vasya", ""));
        check(br.think(snap(110, A, 2)).action() != Action.RETALIATE, "three hits do not provoke");
        br.onEvent(new Event(Event.Type.HIT_ME, A, "Vasya", ""));
        Decision d = br.think(snap(120, A, 2));
        check(d.action() == Action.RETALIATE && A.equals(d.player()), "fights back after repeated hits");
        check(br.think(snap(120 + 20 * 12, A, 2)).action() != Action.RETALIATE, "calms down when it stops");
        Brain one = brain(12);
        one.think(snap(100, A, 2));
        one.onEvent(new Event(Event.Type.HIT_ME, A, "Vasya", ""));
        check(one.think(snap(110, A, 2)).action() != Action.RETALIATE, "single hit is not retaliated");
        Brain sick = brain(13);
        sick.think(snap(100, A, 2));
        for (int i = 0; i < 5; i++) sick.onEvent(new Event(Event.Type.HIT_ME, A, "Vasya", ""));
        Snapshot hurt = snap(110, A, 2);
        hurt.health = 0.1;
        check(sick.think(hurt).action() != Action.RETALIATE, "no retaliation when nearly dead");
        Brain food = brain(14);
        Snapshot s = snap(100, A, 5);
        s.hasFood = true;
        s.players.get(0).health = 0.3;
        boolean fed = false;
        for (long t = 100; t < 400 && !fed; t += 10) {
            s = snap(t, A, 5);
            s.hasFood = true;
            s.players.get(0).health = 0.3;
            fed = food.think(s).action() == Action.SHARE_FOOD;
        }
        check(fed, "shares food with wounded player");
    }

    static void growth() throws Exception {
        Brain br = brain(21);
        check(br.growth().level() == 1, "starts at level 1");
        for (int i = 0; i < 12; i++) br.onEvent(Event.world(Event.Type.I_KILLED_MOB, "zombie"));
        check(br.growth().level() > 1, "levels up from kills");
        int points = 0;
        for (Growth.Skill s : Growth.Skill.values()) points += br.growth().skill(s);
        check(points == br.growth().level() - 1, "one skill point per level");
        check(br.growth().skill(Growth.Skill.STRENGTH) >= 1, "fighting trains strength");
        check(br.growth().version() >= br.growth().level() - 1, "version changes on level up");
        Path f = Files.createTempFile("brain", ".properties");
        BrainStore.save(br, f);
        Brain copy = brain(22);
        BrainStore.load(copy, f);
        check(copy.growth().level() == br.growth().level() && copy.growth().xp() == br.growth().xp(), "growth persisted");
        check(copy.growth().skill(Growth.Skill.STRENGTH) == br.growth().skill(Growth.Skill.STRENGTH), "skills persisted");
        for (int i = 0; i < 5000; i++) br.onEvent(Event.world(Event.Type.I_KILLED_MOB, "zombie"));
        check(br.growth().level() == Growth.MAX_LEVEL, "level is capped");
        for (Growth.Skill s : Growth.Skill.values()) check(br.growth().skill(s) <= Growth.MAX_SKILL, "skill cap");
        Brain t = brain(23);
        boolean trained = false;
        for (long time = 0; time < 20 * 60 * 20 && !trained; time += 10) {
            Snapshot s = snap(time, A, 3);
            s.time = time;
            trained = t.think(s).action() == Action.TRAIN;
        }
        check(trained, "chooses to train on its own");
    }

    static void jobs() {
        Brain br = brain(31);
        br.think(snap(100, A, 3));
        check(br.startJob(A, "Vasya", "stone", 8), "accepts a job");
        check(br.job() != null && br.job().amount() == 8, "job is stored");
        check(br.think(snap(110, A, 3)).action() == Action.MINE, "mines when asked");
        br.jobProgress(7);
        check(br.job() != null && br.job().done() == 7, "progress counts");
        br.jobProgress(1);
        check(br.job() == null, "job finishes");
        check(A.equals(br.bringTo()), "brings the loot to the requester");
        Snapshot loaded = snap(130, A, 3);
        loaded.hasLoot = true;
        check(br.think(loaded).action() == Action.DELIVER, "delivers what he mined");
        Brain enemy = brain(32);
        enemy.think(snap(100, A, 3));
        for (int i = 0; i < 6; i++) enemy.relation(A, "Vasya").change(-20, -5);
        check(!enemy.startJob(A, "Vasya", "coal", 8), "refuses someone he dislikes");
        Brain cancel = brain(33);
        cancel.think(snap(100, A, 3));
        cancel.startJob(A, "Vasya", "iron", 16);
        cancel.cancelJob();
        check(cancel.job() == null, "cancelled");
        Brain failing = brain(34);
        failing.think(snap(100, A, 3));
        failing.startJob(A, "Vasya", "diamond", 8);
        failing.jobFailed("none");
        check(failing.job() == null, "failed job is dropped");
    }

    static void pranks() {
        Brain br = brain(41);
        br.setToolTier(2);
        Action got = null;
        for (long t = 20 * 130; t < 20 * 130 + 20 * 200 && got != Action.PRANK; t += 10) {
            Snapshot s = snap(t, A, 3);
            s.players.get(0).ledgeDepth = 6;
            s.players.get(0).ledgeX = 1;
            got = br.think(s).action();
        }
        check(got == Action.PRANK, "pranks a player standing on a ledge");
        br.onEvent(new Event(Event.Type.PRANKED, A, "Vasya", ""));
        check(br.prankTarget() == null && !br.prankWanted(), "rests after a prank");
        Brain calm = brain(42);
        for (long t = 20 * 130; t < 20 * 130 + 20 * 600; t += 10) {
            check(calm.think(snap(t, A, 3)).action() != Action.PRANK, "no prank without a ledge");
        }
        Brain off = brain(43);
        off.setPranks(false);
        for (long t = 20 * 130; t < 20 * 130 + 20 * 600; t += 10) {
            Snapshot s = snap(t, A, 3);
            s.players.get(0).ledgeDepth = 6;
            check(off.think(s).action() != Action.PRANK, "no prank when disabled");
        }
    }

    static void building() {
        Brain br = brain(51);
        check(br.startBuild(A, "Vasya"), "accepts a build request");
        Action got = br.think(snap(20 * 130, A, 3)).action();
        check(got == Action.BUILD, "builds on request, got " + got);
        br.finishBuild(5, "");
        check(br.building() == null, "build finished");
        Brain br2 = brain(52);
        br2.startBuild(A, "Vasya");
        br2.cancelJob();
        check(br2.building() == null, "build cancelled");
    }

    static void survival() {
        Brain br = brain(61);
        br.setToolTier(0);
        Action got = null;
        long started = 0;
        for (long t = 20 * 100; t < 20 * 100 + 20 * 3000 && br.job() == null; t += 10) {
            br.think(snap(t, A, 30));
            started = t;
        }
        check(br.job() != null && br.job().player() == null && br.job().resource().equals("wood"),
                "goes for wood on its own");
        Action self = null; for (int k = 0; k < 30; k++) { self = br.think(snap(started + 10 + k * 10, A, 30)).action(); if (self == Action.MINE) break; }
        check(self == Action.MINE, "mines on its own, got " + self);
        br.jobProgress(8);
        check(br.job() == null && br.takeCraft() && !br.takeCraft(), "asks to craft once after wood");
        br.setToolTier(1);
        Brain two = brain(62);
        two.setToolTier(1);
        for (long t = 20 * 100; t < 20 * 100 + 20 * 3000 && two.job() == null; t += 10) two.think(snap(t, A, 30));
        check(two.job() != null && two.job().resource().equals("cobble"), "then goes for stone");
        Brain done = brain(63);
        done.setToolTier(2);
        for (long t = 20 * 100; t < 20 * 100 + 20 * 3000; t += 10) {
            done.think(snap(t, A, 30));
            check(done.job() == null, "no more self jobs with stone tools");
        }
    }

    static void recall() {
        Brain br = brain(71);
        br.cycleMode(A, "Vasya");
        br.cycleMode(A, "Vasya"); // STAY или FREE
        check(br.recall(A, "Vasya"), "accepts recall");
        check(br.mode() == Mode.FOLLOW, "recall switches to follow");
        Action got = br.think(snap(20 * 200, A, 60)).action();
        check(got == Action.FOLLOW, "runs to the caller, got " + got);
        br.think(snap(20 * 201, A, 2));
        check(br.recalled() == null, "recall ends when he arrives");
    }

    static void armor() {
        Brain br = brain(81);
        boolean sentry = false;
        for (long t = 0; t < 20 * 900; t += 10) {
            Snapshot s = snap(t, A, 4);
            s.armor = 4;
            if (br.think(s).action() == Action.SENTRY) sentry = true;
        }
        check(sentry, "stands guard when armored");
        Brain bare = brain(82);
        for (long t = 0; t < 20 * 900; t += 10) {
            check(bare.think(snap(t, A, 4)).action() != Action.SENTRY, "no guard without armor");
        }
    }

    static void voiceModes() {
        Brain br = brain(91);
        check(br.setMode(Mode.STAY, A, "Vasya") && br.mode() == Mode.STAY, "stay by request");
        check(br.setMode(Mode.FREE, A, "Vasya") && br.mode() == Mode.FREE, "free by request");
        check(br.hasSpeech(), "says something about the mode");
        br.clearSpeech();
        check(!br.hasSpeech() && br.pollSpeech() == null, "speech cleared");
    }

    public static void main(String[] args) throws Exception {
        lines = Lines.load(Files.newBufferedReader(Path.of("src/main/resources/assets/denchik/lines.txt")));

        // Выживание и приоритеты
        check(brain(1).think(snap(0, A, 20)).action() == Action.FOLLOW, "follows far player");
        check(brain(1).think(threat(0, 8, false, 4, "zombie")).action() == Action.FLEE, "flees unarmed");
        check(brain(1).think(threat(0, 4, true, 4, "zombie")).action() == Action.FIGHT, "fights armed");
        check(brain(1).think(threat(0, 4, true, 4, "creeper")).action() == Action.FLEE, "flees creeper");
        Brain br = brain(1);
        br.think(snap(0, A, 20));
        check(br.think(threat(10, 20, false, 3, "creeper")).action() == Action.FLEE, "critical preempts follow");
        check(br.state() == State.SURVIVAL, "survival state");

        items();
        narration();
        requests();
        reactions();
        retaliation();
        growth();
        jobs();
        pranks();
        building();
        survival();
        recall();
        armor();
        voiceModes();

        // Threat Detector
        check(assess(true, 1).level() == ThreatDetector.Level.CALM, "no mobs calm");
        ThreatDetector.Report far = assess(true, 1, mob(1, "zombie", 13, null, null));
        check(far.level() == ThreatDetector.Level.ALERT && far.advice() == ThreatDetector.Advice.WATCH, "alert " + far);
        check(assess(true, 1, mob(1, "zombie", 4, null, null)).advice() == ThreatDetector.Advice.ENGAGE, "engage");
        check(assess(false, 1, mob(1, "zombie", 4, null, null)).advice() == ThreatDetector.Advice.RETREAT, "unarmed");
        check(assess(true, 0.2, mob(1, "zombie", 5, null, null)).level() == ThreatDetector.Level.CRITICAL, "low hp");
        check(assess(true, 1, mob(1, "warden", 8, null, null)).advice() == ThreatDetector.Advice.RETREAT, "warden");
        check(assess(true, 1, mob(1, "zombie", 12, A, null)).advice() == ThreatDetector.Advice.PROTECT, "protect");
        check(assess(true, 0.6, mob(1, "vindicator", 3, null, null), mob(2, "vindicator", 3, null, null),
                mob(3, "vindicator", 4, null, null)).advice() == ThreatDetector.Advice.RETREAT, "outnumbered");
        ThreatDetector.Report one = assess(true, 1, mob(1, "zombie", 8, null, null));
        ThreatDetector.Report three = assess(true, 1, mob(1, "zombie", 8, null, null),
                mob(2, "zombie", 8, null, null), mob(3, "zombie", 8, null, null));
        check(three.score() > one.score(), "more mobs more danger");

        br = brain(1);
        br.think(threat(0, 5, true, 4, "zombie"));
        br.think(snap(10, A, 5));
        check(br.threat().level() != ThreatDetector.Level.CALM, "danger lingers");
        br.think(snap(100, A, 5));
        check(br.threat().level() == ThreatDetector.Level.CALM, "calms down");
        br.onEvent(Event.world(Event.Type.ME_HURT, "arrow"));
        check(br.needsRethink(), "damage interrupts");
        check(br.think(snap(110, A, 5)).action() == Action.GUARD, "guards after unseen damage");
        check(A.equals(br.think(snap(112, A, 5)).player()), "guard stays by the player");
        check(br.state() == State.ALERT, "alert state");

        // Реакция на событие в тот же миг
        br = brain(1);
        br.think(snap(0, A, 3));
        Snapshot sudden = threat(2, 3, true, 3, "zombie");
        check(br.think(sudden).action() == Action.FIGHT, "reacts instantly");

        // Радар не проверяет далёкие объекты каждый раз
        Radar<double[]> radar = new Radar<>();
        for (int i = 0; i < 1000; i++) radar.add(new double[]{i < 5 ? 10 : 500});
        for (long t = 0; t < 1000; t += 10) {
            check(radar.nearby(t, 24, x -> false, x -> x[0]).size() == 5, "radar finds near");
        }
        check(radar.checks() < 15000, "radar skips far: " + radar.checks());
        radar.nearby(5000, 24, x -> true, x -> x[0]);
        check(radar.size() == 0, "radar forgets removed");

        // Помощь
        br = brain(2);
        Snapshot s = snap(0, A, 6);
        s.armed = true;
        s.threats.add(mob(2, "zombie", 11, A, null));
        check(br.think(s).action() == Action.DEFEND && br.state() == State.HELPING, "defends player");
        br = brain(2);
        s = snap(0, A, 6);
        s.threats.add(mob(3, "zombie", 13, null, A));
        s.armed = false;
        check(br.think(s).action() == Action.WARN, "warns");
        br.onEvent(new Event(Event.Type.WARNED, A, "Vasya", ""));
        s.time = 10;
        check(br.think(s).action() != Action.WARN, "warn has cooldown");
        br = brain(2);
        s = snap(0, A, 6);
        s.hasFood = true;
        s.players.get(0).needsFood = true;
        check(br.think(s).action() == Action.SHARE_FOOD, "shares food");
        br = brain(2);
        for (int i = 0; i < 8; i++) br.onEvent(new Event(Event.Type.HIT_ME, A, "Vasya", ""));
        s.time = 10;
        check(br.think(s).action() != Action.SHARE_FOOD, "does not help enemy");
        br = brain(2);
        br.failed(Action.SHARE_FOOD);
        check(br.think(s).action() != Action.SHARE_FOOD, "failed action blocked");

        // Самостоятельность: игрок стоит — Дэнчик сам выбирает разные занятия; игрок идёт — держится рядом
        br = brain(3);
        Set<Action> own = new HashSet<>();
        for (long t = 0; t < 20 * 60 * 20; t += 10) {
            s = snap(t, A, 5);
            s.x = (int) (t / 400 % 50);
            s.interest = "cow";
            s.interestDistance = (t / 1200) % 2 == 0 ? 6 : -1;
            s.itemDistance = (t / 2000) % 3 == 0 ? 5 : -1;
            s.flowerDistance = (t / 3000) % 2 == 0 ? 4 : -1;
            Action a = br.think(s).action();
            own.add(a);
            if (a == Action.OBSERVE && t % 200 == 0) br.onEvent(Event.world(Event.Type.OBSERVED, "cow"));
            if (a == Action.WALK && t % 200 == 0) br.onEvent(Event.world(Event.Type.STROLLED, ""));
        }
        check(own.containsAll(EnumSet.of(Action.WATCH, Action.WALK, Action.EXPLORE, Action.OBSERVE,
                Action.COLLECT, Action.FLOWER, Action.REST)), "autonomous variety " + own);

        br = brain(4);
        for (long t = 0; t < 2000; t += 10) {
            s = snap(t, A, 12);
            s.players.get(0).moving = true;
            check(br.think(s).action() == Action.FOLLOW, "follows moving player");
        }

        // Автомат не дёргается
        br = brain(5);
        Action prev = null;
        int switches = 0;
        for (long t = 0; t < 20 * 600; t += 10) {
            s = snap(t, A, 5);
            Action a = br.think(s).action();
            if (a != prev) switches++;
            prev = a;
        }
        check(switches > 15 && switches < 130, "stable but lively: " + switches);

        // Цели: ставятся и выполняются
        br = brain(6);
        Set<GoalSystem.Aim> aims = new HashSet<>();
        int completed = 0;
        GoalSystem.Aim last = null;
        for (long t = 0; t < 20 * 3600; t += 10) {
            s = snap(t, null, 0);
            s.x = (int) (t / 100);
            s.interestDistance = 5;
            s.itemDistance = 5;
            s.flowerDistance = 5;
            Action a = br.think(s).action();
            GoalSystem.Aim now = br.goals().aim();
            if (now != null) aims.add(now);
            if (t % 200 == 0) {
                Event.Type done = a == Action.OBSERVE ? Event.Type.OBSERVED : a == Action.WALK ? Event.Type.STROLLED
                        : a == Action.COLLECT ? Event.Type.PICKED_ITEM
                        : a == Action.FLOWER ? Event.Type.PICKED_FLOWER : null;
                if (done != null) br.onEvent(Event.world(done, ""));
            }
            for (String line; (line = br.pollSpeech()) != null; ) {
                if (line.matches("(Разведка закончена.*|Нагулялся\\.|Насмотрелся.*|Лут собран.*|Нашёл\\. Не.*|Отдохнул.*)")) completed++;
            }
            check(br.energy() >= 0 && br.energy() <= 100, "energy range");
        }
        check(aims.size() >= 5, "many aims " + aims);
        check(completed >= 5, "aims completed " + completed);

        // Очередь реплик по приоритетам
        br = brain(7);
        br.onEvent(new Event(Event.Type.GIFT, A, "Vasya", ""));
        br.onEvent(new Event(Event.Type.PET, A, "Vasya", ""));
        br.onEvent(Event.world(Event.Type.CREEPER_NEAR, "creeper"));
        String first = br.pollSpeech();
        check(first.contains("КРИПЕР") || first.contains("Шипит"), "critical first: " + first);
        check(br.needsRethink(), "important event interrupts");

        // Отношения, режимы, нокаут, сохранение
        br = brain(2);
        br.onEvent(new Event(Event.Type.JOIN, A, "Vasya", ""));
        check(br.pollSpeech() != null, "greets");
        for (int i = 0; i < 6; i++) br.onEvent(new Event(Event.Type.HIT_ME, A, "Vasya", ""));
        br.onEvent(new Event(Event.Type.GIFT, B, "Petya", "diamond"));
        check(br.relation(A, "").level() == Relationship.Level.ENEMY, "enemy");
        check(!br.cycleMode(A, "Vasya"), "enemy cannot command");
        check(br.cycleMode(B, "Petya") && br.mode() == Mode.STAY, "friend commands");
        Action stay = br.think(snap(100, B, 20)).action();
        check(stay == Action.STAY || stay == Action.REST, "stays " + stay);

        for (long t = 110; t < 2000; t += 10) br.think(snap(t, B, 5));
        Path f = Files.createTempDirectory("d").resolve("memory.properties");
        BrainStore.save(br, f);
        Brain copy = brain(99);
        BrainStore.load(copy, f);
        check(copy.relation(A, "").affinity == br.relation(A, "").affinity, "affinity persisted");
        check(copy.memory().all().equals(br.memory().all()), "memory persisted");
        check(copy.mode() == Mode.STAY && copy.clock() == br.clock(), "mode and clock persisted");
        check(copy.energy() == br.energy(), "energy persisted");
        check(copy.goals().aim() == br.goals().aim() && copy.goals().progress() == br.goals().progress(), "goal persisted");

        br.onEvent(new Event(Event.Type.KNOCKED_OUT, A, "Vasya", ""));
        check(br.think(threat(2100, 2, true, 2, "zombie")).action() == Action.DOWNED, "downed");
        br.onEvent(new Event(Event.Type.WOKEN, B, "Petya", ""));
        check(br.think(snap(2110, B, 2)).action() != Action.DOWNED, "woke");

        // Подзатыльник возможен, но только после долгих обид
        br = brain(8);
        for (int i = 0; i < 10; i++) br.onEvent(new Event(Event.Type.HIT_ME, A, "Vasya", ""));
        boolean slapped = false;
        for (long t = 10; t < 600 && !slapped; t += 10) slapped = br.think(snap(t, A, 3)).action() == Action.RETALIATE;
        check(slapped, "fights back after abuse");

        // Долгий случайный прогон
        Random r = new Random(7);
        Brain sim = brain(3);
        int slaps = 0, said = 0;
        Action before = Action.IDLE;
        Set<Action> seen = EnumSet.noneOf(Action.class);
        Event.Type[] types = Event.Type.values();
        for (long t = 0; t < 20 * 60 * 60 * 5; t += 10) {
            if (r.nextInt(200) == 0) {
                Event.Type type = types[r.nextInt(types.length)];
                if (type == Event.Type.KNOCKED_OUT) type = Event.Type.HIT_ME;
                sim.onEvent(new Event(type, A, "Vasya", "lava"));
            }
            if (r.nextInt(3000) == 0) sim.cycleMode(A, "Vasya");
            s = snap(t, A, r.nextInt(25));
            s.health = r.nextDouble();
            s.armed = r.nextBoolean();
            s.hasFood = r.nextBoolean();
            s.hasTorch = r.nextBoolean();
            s.hasLoot = r.nextBoolean();
            s.dark = (t / 12000) % 2 == 1;
            s.darkHere = r.nextInt(10) == 0;
            s.x = r.nextInt(500);
            s.players.get(0).moving = (t / 600) % 2 == 0;
            s.players.get(0).needsFood = r.nextInt(30) == 0;
            if (r.nextInt(15) == 0) {
                String[] kinds = {"zombie", "skeleton", "creeper", "warden", "slime"};
                for (int i = r.nextInt(3); i >= 0; i--) {
                    s.threats.add(mob(r.nextInt(6), kinds[r.nextInt(kinds.length)], r.nextInt(26),
                            r.nextBoolean() ? A : null, r.nextInt(5) == 0 ? A : null));
                }
            }
            s.itemDistance = r.nextInt(10) == 0 ? 3 : -1;
            s.flowerDistance = r.nextInt(10) == 0 ? 3 : -1;
            s.interestDistance = r.nextInt(5) == 0 ? 5 : -1;
            Action a = sim.think(s).action();
            seen.add(a);
            check(sim.state() == a.state, "state matches action");
            if (a == Action.SLAP && before != Action.SLAP) slaps++;
            before = a;
            for (String line; (line = sim.pollSpeech()) != null; said++) check(!line.contains("{"), "placeholder");
            for (Emotion e : Emotion.values()) {
                if (sim.feeling(e) < 0 || sim.feeling(e) > 100) throw new AssertionError("emotion range");
            }
        }
        check(slaps <= 31, "slaps rare: " + slaps);
        Set<Action> missing = EnumSet.allOf(Action.class);
        missing.removeAll(seen);
        System.out.println("OK, checks=" + checks + " lines=" + said + " switches10m=" + switches
                + " aims=" + aims + " done=" + completed + " never=" + missing);
    }
}
