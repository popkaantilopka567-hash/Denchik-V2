package ru.denchik.brain;

import java.util.Set;

/** Что это за предмет, с точки зрения Дэнчика: от этого зависят его реакция и реплики. */
public final class ItemKinds {
    private static final Set<String> FLOWERS = Set.of("dandelion", "poppy", "blue_orchid", "allium",
            "azure_bluet", "red_tulip", "orange_tulip", "white_tulip", "pink_tulip", "oxeye_daisy",
            "cornflower", "lily_of_the_valley", "sunflower", "lilac", "rose_bush", "peony", "torchflower");
    private static final Set<String> TREASURES = Set.of("totem_of_undying", "nether_star", "elytra",
            "enchanted_golden_apple", "heart_of_the_sea");
    private static final Set<String> BAD_FOOD = Set.of("rotten_flesh", "spider_eye", "fermented_spider_eye",
            "poisonous_potato", "pufferfish");
    private static final Set<String> FOOD = Set.of("bread", "apple", "golden_apple", "golden_carrot", "carrot",
            "potato", "baked_potato", "beef", "porkchop", "chicken", "mutton", "rabbit", "cod", "salmon",
            "cake", "cookie", "pumpkin_pie", "melon_slice", "sweet_berries", "glow_berries", "mushroom_stew",
            "rabbit_stew", "beetroot", "beetroot_soup", "honey_bottle", "dried_kelp", "tropical_fish");
    private static final Set<String> EXPLOSIVE = Set.of("tnt", "gunpowder", "lava_bucket", "fire_charge",
            "end_crystal");
    private static final Set<String> JUNK = Set.of("dirt", "coarse_dirt", "cobblestone", "stone", "gravel",
            "sand", "andesite", "diorite", "granite", "netherrack", "cobbled_deepslate", "tuff",
            "wheat_seeds", "stick", "flint", "snowball");
    /** Что считается подарком, если игрок бросил это Дэнчику. */
    private static final Set<String> NICE = Set.of("diamond", "emerald", "gold", "iron", "netherite",
            "treasure", "flower", "armor", "tool", "weapon", "food", "torch");

    private ItemKinds() {
    }

    public static String of(String id) {
        if (id.endsWith("_sword") || id.endsWith("_axe") || id.endsWith("_spear") || id.equals("mace")
                || id.equals("trident") || id.equals("bow") || id.equals("crossbow")) return "weapon";
        if (id.endsWith("_pickaxe") || id.endsWith("_shovel") || id.endsWith("_hoe") || id.equals("shears")
                || id.equals("fishing_rod")) return "tool";
        if (id.endsWith("_helmet") || id.endsWith("_chestplate") || id.endsWith("_leggings")
                || id.endsWith("_boots") || id.equals("shield")) return "armor";
        if (TREASURES.contains(id)) return "treasure";
        if (BAD_FOOD.contains(id)) return "bad_food";
        if (FOOD.contains(id) || id.startsWith("cooked_")) return "food";
        if (FLOWERS.contains(id)) return "flower";
        if (EXPLOSIVE.contains(id)) return "explosive";
        if (JUNK.contains(id)) return "junk";
        if (id.equals("torch")) return "torch";
        if (id.equals("bone") || id.equals("bone_meal") || id.endsWith("_skull")) return "bone";
        if (id.equals("egg") || id.equals("blue_egg") || id.equals("brown_egg")) return "egg";
        if (id.startsWith("netherite_") || id.equals("ancient_debris")) return "netherite";
        if (id.equals("diamond") || id.endsWith("diamond_ore") || id.equals("diamond_block")) return "diamond";
        if (id.equals("emerald") || id.endsWith("emerald_ore") || id.equals("emerald_block")) return "emerald";
        if (id.equals("gold_ingot") || id.equals("raw_gold") || id.equals("gold_block")
                || id.equals("gold_nugget")) return "gold";
        if (id.equals("iron_ingot") || id.equals("raw_iron") || id.equals("iron_block")) return "iron";
        return "other";
    }

    public static boolean isNice(String id) {
        return NICE.contains(of(id));
    }

    /** О такой находке Дэнчик скажет, даже если только что говорил. */
    public static boolean isValuable(String id) {
        String kind = of(id);
        return kind.equals("diamond") || kind.equals("emerald") || kind.equals("netherite")
                || kind.equals("treasure");
    }
}
