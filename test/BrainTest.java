import ru.denchik.brain.*;
import java.nio.file.*;
import java.util.*;

public class BrainTest {
    static int checks = 0;

    static void check(boolean ok, String what) {
        checks++;
        if (!ok) throw new AssertionError(what);
    }

    static Snapshot snap(long t, UUID id, double dist, boolean armed, double threat, String name) {
        return new Snapshot(t, 1, armed, false, false, false, false, "overworld",
                id == null ? List.of() : List.of(new Snapshot.Seen(id, "Vasya", dist, 1, "torch")),
                threat, name, -1, -1);
    }

    public static void main(String[] args) throws Exception {
        Lines lines = Lines.load(Files.newBufferedReader(Path.of("src/main/resources/assets/denchik/lines.txt")));
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();

        Brain br = new Brain(lines, new Random(1));
        check(br.think(snap(0, a, 20, false, -1, "")).goal() == Goal.FOLLOW, "follows far player");
        check(br.think(snap(10, a, 8, false, 4, "zombie")).goal() == Goal.FLEE, "flees unarmed");
        br = new Brain(lines, new Random(1));
        check(br.think(snap(0, a, 4, true, 4, "zombie")).goal() == Goal.FIGHT, "fights armed");
        br = new Brain(lines, new Random(1));
        check(br.think(snap(0, a, 4, true, 4, "creeper")).goal() == Goal.FLEE, "flees creeper");

        br = new Brain(lines, new Random(2));
        br.onEvent(new Event(Event.Type.JOIN, a, "Vasya", ""));
        check(br.pollSpeech() != null, "greets");
        for (int i = 0; i < 6; i++) br.onEvent(new Event(Event.Type.HIT_ME, a, "Vasya", ""));
        br.onEvent(new Event(Event.Type.GIFT, b, "Petya", "diamond"));
        check(br.relation(a, "").affinity < -30, "hates attacker");
        check(br.relation(b, "").affinity > 0, "likes giver");
        check(br.relation(a, "").level() == Relationship.Level.ENEMY, "enemy");
        check(!br.cycleMode(a, "Vasya"), "enemy cannot command");
        check(br.cycleMode(b, "Petya") && br.mode() == Mode.STAY, "friend commands");
        check(br.think(snap(100, b, 20, false, -1, "")).goal() == Goal.STAY, "stays");

        Path f = Files.createTempDirectory("d").resolve("memory.properties");
        BrainStore.save(br, f);
        Brain copy = new Brain(lines, new Random(99));
        BrainStore.load(copy, f);
        check(copy.relation(a, "").affinity == br.relation(a, "").affinity, "affinity persisted");
        check(copy.relation(a, "").count(Event.Type.HIT_ME) == 6, "counts persisted");
        check(copy.memory().all().equals(br.memory().all()), "memory persisted");
        check(copy.mode() == Mode.STAY && copy.clock() == br.clock(), "mode and clock persisted");
        check(copy.personality().courage == br.personality().courage, "personality persisted");

        br.onEvent(new Event(Event.Type.KNOCKED_OUT, a, "Vasya", ""));
        check(br.think(snap(200, a, 2, true, 2, "zombie")).goal() == Goal.DOWNED, "downed");
        br.onEvent(new Event(Event.Type.WOKEN, b, "Petya", ""));
        check(br.think(snap(210, b, 2, false, -1, "")).goal() != Goal.DOWNED, "woke");

        for (int i = 0; i < 500; i++) br.onEvent(new Event(Event.Type.GIFT, b, "Petya", "x"));
        check(br.memory().all().size() <= Memory.CAPACITY, "memory capped");

        // Долгий случайный прогон: без исключений, эмоции в границах, подзатыльники редки.
        Random r = new Random(7);
        Brain sim = new Brain(lines, new Random(3));
        int slaps = 0, said = 0;
        Goal prev = Goal.IDLE;
        Set<Goal> seen = new HashSet<>();
        Event.Type[] types = Event.Type.values();
        long ticks = 20 * 60 * 60 * 5;
        for (long t = 0; t < ticks; t += 10) {
            if (r.nextInt(200) == 0) {
                Event.Type type = types[r.nextInt(types.length)];
                if (type == Event.Type.KNOCKED_OUT) type = Event.Type.HIT_ME;
                sim.onEvent(new Event(type, a, "Vasya", "lava"));
            }
            Snapshot s = new Snapshot(t, r.nextDouble(), r.nextBoolean(), r.nextBoolean(), (t / 12000) % 2 == 1,
                    false, false, "overworld", List.of(new Snapshot.Seen(a, "Vasya", r.nextInt(25), 1, "torch")),
                    r.nextInt(20) == 0 ? r.nextInt(16) : -1, "zombie",
                    r.nextInt(10) == 0 ? 3 : -1, r.nextInt(10) == 0 ? 3 : -1);
            Goal g = sim.think(s).goal();
            seen.add(g);
            if (g == Goal.SLAP && prev != Goal.SLAP) slaps++;
            prev = g;
            for (String line; (line = sim.pollSpeech()) != null; said++) check(!line.contains("{"), "placeholder");
            for (Emotion e : Emotion.values()) {
                if (sim.feeling(e) < 0 || sim.feeling(e) > 100) throw new AssertionError("emotion range");
            }
        }
        check(slaps <= 31, "slaps rare: " + slaps);
        System.out.println("OK, checks=" + checks + " slaps in 5h=" + slaps + " lines=" + said + " goals=" + seen);
    }
}
