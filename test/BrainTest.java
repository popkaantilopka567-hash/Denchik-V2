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
        s.threatDistance = threat;
        s.threatName = name;
        return s;
    }

    static Brain brain(int seed) {
        return new Brain(lines, new Random(seed));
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

        // Помощь
        br = brain(2);
        Snapshot s = snap(0, A, 6);
        s.armed = true;
        s.players.get(0).attackerDistance = 8;
        check(br.think(s).action() == Action.DEFEND && br.state() == State.HELPING, "defends player");
        br = brain(2);
        s = snap(0, A, 6);
        s.players.get(0).threatBehind = true;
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
        for (long t = 10; t < 600 && !slapped; t += 10) slapped = br.think(snap(t, A, 3)).action() == Action.SLAP;
        check(slapped, "slaps after abuse");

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
            s.players.get(0).attackerDistance = r.nextInt(40) == 0 ? 6 : -1;
            s.players.get(0).threatBehind = r.nextInt(40) == 0;
            s.threatDistance = r.nextInt(20) == 0 ? r.nextInt(16) : -1;
            s.threatName = "zombie";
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
