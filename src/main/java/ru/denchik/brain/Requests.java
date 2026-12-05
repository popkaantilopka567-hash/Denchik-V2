package ru.denchik.brain;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Разбор просьб игрока по словам, без нейросети. Страхует нейросеть: если она ответила словами, но забыла
 * вернуть действие («выкинь дерево» -> «у меня есть» и ничего), просьба всё равно выполняется.
 */
public final class Requests {
    public record Request(String action, String item, int amount) {
    }

    /** Русская основа слова -> куски английских id предметов. */
    private static final Map<String, List<String>> ITEMS = new LinkedHashMap<>();
    /** Русская основа слова -> ключ ресурса из меню добычи. */
    private static final Map<String, String> RESOURCES = new LinkedHashMap<>();

    static {
        ITEMS.put("бревн", List.of("_log", "_wood"));
        ITEMS.put("дерев", List.of("_log", "_wood"));
        ITEMS.put("древес", List.of("_log", "_wood"));
        ITEMS.put("доск", List.of("_planks"));
        ITEMS.put("палк", List.of("stick"));
        ITEMS.put("булыжн", List.of("cobblestone", "cobbled"));
        ITEMS.put("камен", List.of("cobblestone", "stone", "cobbled"));
        ITEMS.put("камн", List.of("cobblestone", "stone", "cobbled"));
        ITEMS.put("угол", List.of("coal"));
        ITEMS.put("угл", List.of("coal"));
        ITEMS.put("желез", List.of("iron"));
        ITEMS.put("медь", List.of("copper"));
        ITEMS.put("меди", List.of("copper"));
        ITEMS.put("золот", List.of("gold"));
        ITEMS.put("алмаз", List.of("diamond"));
        ITEMS.put("изумруд", List.of("emerald"));
        ITEMS.put("редстоун", List.of("redstone"));
        ITEMS.put("красную пыль", List.of("redstone"));
        ITEMS.put("лазурит", List.of("lapis"));
        ITEMS.put("кварц", List.of("quartz"));
        ITEMS.put("песок", List.of("sand"));
        ITEMS.put("песк", List.of("sand"));
        ITEMS.put("земл", List.of("dirt"));
        ITEMS.put("гравий", List.of("gravel"));
        ITEMS.put("гравия", List.of("gravel"));
        ITEMS.put("хлеб", List.of("bread"));
        ITEMS.put("мяс", List.of("beef", "porkchop", "mutton", "chicken", "rabbit", "cod", "salmon"));
        ITEMS.put("яблок", List.of("apple"));
        ITEMS.put("морков", List.of("carrot"));
        ITEMS.put("картош", List.of("potato"));
        ITEMS.put("факел", List.of("torch"));
        ITEMS.put("меч", List.of("_sword"));
        ITEMS.put("топор", List.of("_axe"));
        ITEMS.put("кирк", List.of("pickaxe"));
        ITEMS.put("лопат", List.of("shovel"));
        ITEMS.put("шлем", List.of("helmet"));
        ITEMS.put("нагрудник", List.of("chestplate"));
        ITEMS.put("поножи", List.of("leggings"));
        ITEMS.put("ботин", List.of("boots"));
        ITEMS.put("сапог", List.of("boots"));
        ITEMS.put("брон", List.of("helmet", "chestplate", "leggings", "boots"));
        ITEMS.put("щит", List.of("shield"));
        ITEMS.put("лук", List.of("bow"));
        ITEMS.put("стрел", List.of("arrow"));
        ITEMS.put("семен", List.of("seeds"));
        ITEMS.put("семя", List.of("seeds"));
        ITEMS.put("саженц", List.of("sapling"));
        ITEMS.put("факел", List.of("torch"));

        RESOURCES.put("дерев", "wood");
        RESOURCES.put("бревн", "wood");
        RESOURCES.put("древес", "wood");
        RESOURCES.put("камен", "stone");
        RESOURCES.put("камн", "stone");
        RESOURCES.put("булыжн", "stone");
        RESOURCES.put("угол", "coal");
        RESOURCES.put("угл", "coal");
        RESOURCES.put("желез", "iron");
        RESOURCES.put("меди", "copper");
        RESOURCES.put("медь", "copper");
        RESOURCES.put("золот", "gold");
        RESOURCES.put("редстоун", "redstone");
        RESOURCES.put("красн", "redstone");
        RESOURCES.put("лазурит", "lapis");
        RESOURCES.put("алмаз", "diamond");
        RESOURCES.put("изумруд", "emerald");
        RESOURCES.put("кварц", "quartz");
        RESOURCES.put("земл", "dirt");
        RESOURCES.put("песок", "sand");
        RESOURCES.put("песк", "sand");
        RESOURCES.put("гравий", "gravel");
        RESOURCES.put("гравия", "gravel");
    }

    private static final Pattern NUMBER = Pattern.compile("(\\d{1,3})");
    private static final Pattern DROP = Pattern.compile("(^|\\W)(выкин|выброс|выбрас|брос|скин|сброс)\\w*");
    private static final Pattern GIVE = Pattern.compile("(^|\\W)(дай|отдай|передай|подай|подари|верни)\\w*");
    private static final Pattern MINE = Pattern.compile("(^|\\W)(добуд|добыв|накопа|копай|нарубай|нарубит|руби|накопай|раздобуд)\\w*");

    private Requests() {
    }

    private static String norm(String text) {
        return text == null ? "" : text.toLowerCase().replace('ё', 'е').trim();
    }

    /** Подходит ли слово игрока (русское или английское) к id предмета. */
    public static boolean matches(String what, String id) {
        String word = norm(what).replace(' ', '_');
        if (word.isEmpty()) return false;
        if (id.equals(word) || id.contains(word)) return true;
        String plain = norm(what);
        for (Map.Entry<String, List<String>> entry : ITEMS.entrySet()) {
            if (!plain.startsWith(entry.getKey()) && !plain.contains(entry.getKey())) continue;
            for (String piece : entry.getValue()) {
                if (id.contains(piece)) return true;
            }
        }
        return false;
    }

    /** Первый предмет из рюкзака, о котором идёт речь в тексте; null, если ни одного. */
    private static String findItem(String text, Collection<String> ids) {
        for (String id : ids) {
            if (text.contains(id.replace('_', ' ')) || text.contains(id)) return id;
        }
        String best = null;
        int bestAt = Integer.MAX_VALUE;
        for (String id : ids) {
            for (Map.Entry<String, List<String>> entry : ITEMS.entrySet()) {
                int at = text.indexOf(entry.getKey());
                if (at < 0 || at >= bestAt) continue;
                for (String piece : entry.getValue()) {
                    if (id.contains(piece)) {
                        best = id;
                        bestAt = at;
                        break;
                    }
                }
            }
        }
        return best;
    }

    private static int number(String text) {
        Matcher matcher = NUMBER.matcher(text);
        return matcher.find() ? Integer.parseInt(matcher.group(1)) : 0;
    }

    private static boolean has(String text, String... parts) {
        for (String part : parts) {
            if (text.contains(part)) return true;
        }
        return false;
    }

    /**
     * Что просит игрок, если это понятно по словам; иначе null и решает нейросеть.
     * backpack: id предметов в рюкзаке Дэнчика.
     */
    public static Request parse(String raw, Collection<String> backpack) {
        String text = norm(raw);
        if (text.isEmpty()) return null;
        if (DROP.matcher(text).find()) {
            String item = findItem(text, backpack);
            if (item != null) return new Request("drop", item, number(text));
            return null;
        }
        if (GIVE.matcher(text).find()) {
            String item = findItem(text, backpack);
            if (item != null) return new Request("give", item, number(text));
        }
        if (has(text, "поставь факел", "поставь фонарь")) return new Request("torch", "", 0);
        if (has(text, "съешь", "поешь", "перекуси", "покушай")) return new Request("eat", "", 0);
        if (has(text, "надень", "оденься", "одень брон", "экипируйся", "возьми оружие")) return new Request("equip", "", 0);
        if (has(text, "охраняй", "защити", "защищай", "прикрой", "охрана")) return new Request("guard", "", number(text));
        if (has(text, "собери вещи", "собери предметы", "собери все", "подбери вещи", "подбери все", "собери лут")) {
            return new Request("sweep", "", 0);
        }
        if (has(text, "добывай вместе", "добывай со мной", "копай со мной", "помоги добывать", "помоги копать")) {
            return new Request("coop", "", 0);
        }
        if (MINE.matcher(text).find()) {
            for (Map.Entry<String, String> entry : RESOURCES.entrySet()) {
                if (text.contains(entry.getKey())) {
                    int amount = number(text);
                    return new Request("mine", entry.getValue(), amount);
                }
            }
        }
        if (has(text, "иди сюда", "подойди", "ко мне", "иди ко мне")) return new Request("come", "", 0);
        if (has(text, "иди за мной", "следуй", "за мной")) return new Request("follow", "", 0);
        if (has(text, "стой здесь", "жди здесь", "подожди здесь", "оставайся")) return new Request("stay", "", 0);
        return null;
    }
}
