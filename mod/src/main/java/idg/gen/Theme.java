package idg.gen;

/** Оформление и население этажа. Блоки заданы строками, как в команде /setblock. */
public enum Theme {
    CRYPT("Склеп",
            mix("stone_bricks", "stone_bricks", "cracked_stone_bricks", "mossy_stone_bricks", "cobblestone"),
            mix("stone_bricks", "stone_bricks", "stone_bricks", "mossy_stone_bricks", "cracked_stone_bricks"),
            mix("deepslate_tiles", "deepslate_bricks"), "polished_deepslate", "chiseled_stone_bricks", "stone_brick",
            "soul_lantern", mix("zombie", "skeleton", "zombie", "spider"), "wither_skeleton", "Костяной король"),
    MINE("Заброшенная шахта",
            mix("coarse_dirt", "gravel", "stone", "cobblestone", "stone", "andesite"),
            mix("stone", "stone", "stone", "andesite", "cobblestone", "coal_ore", "iron_ore"),
            mix("stone", "andesite"), "stripped_spruce_log", "spruce_planks", "cobblestone",
            "lantern", mix("zombie", "cave_spider", "skeleton", "spider"), "ravager", "Хозяин шахты"),
    TEMPLE("Затопленный храм",
            mix("prismarine_bricks", "prismarine_bricks", "prismarine", "dark_prismarine"),
            mix("prismarine", "prismarine", "prismarine_bricks", "mossy_stone_bricks"),
            mix("dark_prismarine"), "dark_prismarine", "sea_lantern", "prismarine_brick",
            "sea_lantern", mix("drowned", "drowned", "bogged", "witch"), "drowned", "Утопленный жрец"),
    LIBRARY("Проклятая библиотека",
            mix("dark_oak_planks", "dark_oak_planks", "spruce_planks"),
            mix("dark_oak_planks", "stripped_dark_oak_wood", "bricks", "bricks"),
            mix("spruce_planks"), "dark_oak_log", "gilded_blackstone", "dark_oak",
            "lantern", mix("vindicator", "pillager", "skeleton", "witch"), "evoker", "Архивариус"),
    FORGE("Подземная кузня",
            mix("polished_blackstone_bricks", "polished_blackstone_bricks", "cracked_polished_blackstone_bricks", "blackstone", "basalt"),
            mix("blackstone", "polished_blackstone_bricks", "polished_blackstone_bricks", "gilded_blackstone", "deepslate_bricks"),
            mix("deepslate_tiles"), "polished_basalt", "magma_block", "polished_blackstone_brick",
            "shroomlight", mix("husk", "wither_skeleton", "blaze", "skeleton"), "wither_skeleton", "Горновой");

    public final String title, pillar, accent, stairsBase, light, boss, bossName;
    public final String[] floor, wall, ceiling, mobs;

    Theme(String title, String[] floor, String[] wall, String[] ceiling, String pillar, String accent, String stairsBase,
          String light, String[] mobs, String boss, String bossName) {
        this.title = title;
        this.floor = floor;
        this.wall = wall;
        this.ceiling = ceiling;
        this.pillar = pillar;
        this.accent = accent;
        this.stairsBase = stairsBase;
        this.light = light;
        this.mobs = mobs;
        this.boss = boss;
        this.bossName = bossName;
    }

    private static String[] mix(String... values) {
        return values;
    }

    public String stairs() {
        return stairsBase + "_stairs";
    }

    public String slab() {
        return stairsBase + "_slab";
    }

    /** Низкая ограда в тон: стенка или забор. */
    public String post() {
        return this == LIBRARY ? "dark_oak_fence" : this == TEMPLE ? "prismarine_wall" : stairsBase + "_wall";
    }
}
