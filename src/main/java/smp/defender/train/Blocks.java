package smp.defender.train;

import java.util.*;
import org.bukkit.Material;

/** Which blocks the machines may use and which they may take away. Both are lists of what is allowed, so anything new or unknown stays as it is. */
final class Blocks {
    private Blocks() {}

    private static Set<String> set(String names) { return Set.of(names.trim().split("\\s+")); }

    // ---- building blocks: plain and full, nothing with a content, a function or a high price

    private static final Set<String> PLAIN = set("""
        STONE COBBLESTONE MOSSY_COBBLESTONE SMOOTH_STONE GRANITE DIORITE ANDESITE DEEPSLATE COBBLED_DEEPSLATE TUFF CALCITE BASALT SMOOTH_BASALT BLACKSTONE NETHERRACK END_STONE OBSIDIAN
        DIRT COARSE_DIRT PACKED_MUD SNOW_BLOCK CLAY TERRACOTTA SANDSTONE RED_SANDSTONE BRICKS QUARTZ_BLOCK QUARTZ_PILLAR PURPUR_BLOCK PURPUR_PILLAR PRISMARINE DARK_PRISMARINE DRIPSTONE_BLOCK BONE_BLOCK HAY_BLOCK
        COPPER_BLOCK EXPOSED_COPPER WEATHERED_COPPER OXIDIZED_COPPER GLASS TINTED_GLASS BAMBOO_BLOCK STRIPPED_BAMBOO_BLOCK BAMBOO_MOSAIC MUD_BRICKS RESIN_BRICKS NETHER_WART_BLOCK WARPED_WART_BLOCK""");
    private static final Set<String> LIGHTS = set("SEA_LANTERN GLOWSTONE SHROOMLIGHT OCHRE_FROGLIGHT VERDANT_FROGLIGHT PEARLESCENT_FROGLIGHT JACK_O_LANTERN");
    private static final String[] GOOD = {"_PLANKS", "_LOG", "_WOOD", "_STEM", "_HYPHAE", "_WOOL", "_CONCRETE", "_TERRACOTTA", "_BRICKS", "_TILES", "_STAINED_GLASS"}, FINE = {"POLISHED_", "SMOOTH_", "CUT_", "CHISELED_"},
        SHAPES = {"_SLAB", "_STAIRS", "_WALL", "_BUTTON", "_PLATE", "_SHELF", "BOOKSHELF", "_DOOR", "_TRAPDOOR", "_GRATE", "_BULB", "_CHEST", "_BARS", "_LANTERN", "_POWDER", "_GOLEM_STATUE", "_ROD", "_CHAIN"};

    static boolean light(Material m) { return LIGHTS.contains(m.name()); }
    static boolean plain(Material m) { return plain(m.name()); }
    static boolean plain(String n) {
        if (PLAIN.contains(n) || LIGHTS.contains(n)) return true;
        if (n.startsWith("LEGACY_") || n.startsWith("INFESTED_") || n.startsWith("POTTED_")) return false;
        if (n.startsWith("WAXED_")) return plain(n.substring(6));
        for (String s : SHAPES) if (n.endsWith(s)) return false;
        if (n.equals("MUSHROOM_STEM") || n.contains("PUMPKIN") || n.contains("MELON")) return false;
        for (String s : GOOD) if (n.endsWith(s)) return true;
        for (String s : FINE) if (n.startsWith(s)) return true;
        return n.equals("CUT_COPPER") || n.endsWith("_CUT_COPPER") || n.endsWith("_CHISELED_COPPER");
    }

    // ---- what the land is made of. The drill takes only these

    /** What comes out of a block. An empty name means nothing. */
    private static final Map<String, String> DROPS = new HashMap<>();
    private static final Set<String> ORES = new HashSet<>();
    private static final Map<String, Integer> MANY = Map.of("COPPER_ORE", 3, "REDSTONE_ORE", 4, "LAPIS_ORE", 6, "NETHER_GOLD_ORE", 4);
    static {
        for (String n : set("GRANITE DIORITE ANDESITE TUFF CALCITE DIRT COARSE_DIRT SAND RED_SAND GRAVEL SANDSTONE RED_SANDSTONE TERRACOTTA WHITE_TERRACOTTA ORANGE_TERRACOTTA YELLOW_TERRACOTTA BROWN_TERRACOTTA RED_TERRACOTTA LIGHT_GRAY_TERRACOTTA CLAY MUD MOSS_BLOCK PALE_MOSS_BLOCK DRIPSTONE_BLOCK SMOOTH_BASALT BASALT BLACKSTONE NETHERRACK SOUL_SAND SOUL_SOIL END_STONE MAGMA_BLOCK PACKED_ICE BLUE_ICE")) DROPS.put(n, n);
        DROPS.put("STONE", "COBBLESTONE"); DROPS.put("DEEPSLATE", "COBBLED_DEEPSLATE"); DROPS.put("SNOW_BLOCK", "SNOW_BLOCK");
        for (String n : set("GRASS_BLOCK PODZOL MYCELIUM ROOTED_DIRT")) DROPS.put(n, "DIRT");
        for (String n : set("CRIMSON_NYLIUM WARPED_NYLIUM")) DROPS.put(n, "NETHERRACK");
        for (String n : set("ICE POWDER_SNOW INFESTED_STONE INFESTED_DEEPSLATE POINTED_DRIPSTONE HANGING_ROOTS SPORE_BLOSSOM GLOW_LICHEN CAVE_VINES CAVE_VINES_PLANT SMALL_AMETHYST_BUD MEDIUM_AMETHYST_BUD LARGE_AMETHYST_BUD BROWN_MUSHROOM RED_MUSHROOM MOSS_CARPET PALE_MOSS_CARPET SCULK_VEIN BIG_DRIPLEAF BIG_DRIPLEAF_STEM SMALL_DRIPLEAF AZALEA FLOWERING_AZALEA")) DROPS.put(n, "");
        for (String[] o : new String[][]{{"COAL_ORE", "COAL"}, {"IRON_ORE", "RAW_IRON"}, {"COPPER_ORE", "RAW_COPPER"}, {"GOLD_ORE", "RAW_GOLD"}, {"REDSTONE_ORE", "REDSTONE"}, {"LAPIS_ORE", "LAPIS_LAZULI"}, {"DIAMOND_ORE", "DIAMOND"}, {"EMERALD_ORE", "EMERALD"}}) for (String deep : new String[]{"", "DEEPSLATE_"}) { DROPS.put(deep + o[0], o[1]); ORES.add(o[1]); }
        DROPS.put("NETHER_GOLD_ORE", "GOLD_NUGGET"); DROPS.put("NETHER_QUARTZ_ORE", "QUARTZ"); DROPS.put("ANCIENT_DEBRIS", "ANCIENT_DEBRIS"); ORES.addAll(List.of("GOLD_NUGGET", "QUARTZ", "ANCIENT_DEBRIS"));
    }
    static boolean natural(Material m) { return DROPS.containsKey(m.name()); }
    static Set<String> natural() { return DROPS.keySet(); }
    /** What it gives, or null for nothing. */
    static Material drop(Material m) { String n = DROPS.getOrDefault(m.name(), ""); return n.isEmpty() ? null : Material.getMaterial(n); }
    static int drops(Material m) { return MANY.getOrDefault(m.name().replace("DEEPSLATE_", ""), 1); }
    static boolean ore(Material m) { return ORES.contains(m.name()); }
    /** Things that come out of the ground, so they may lie in a store too. */
    static boolean fromLand(Material m) { return DROPS.containsValue(m.name()); }
    static boolean loose(Material m) { return m == Material.SAND || m == Material.RED_SAND || m == Material.GRAVEL; }

    /** What a block gives that somebody built, or null. */
    static Material built(Material m) {
        String n = m.name();
        if (n.endsWith("_LEAVES") || n.endsWith("FIRE")) return null;
        if (n.equals("FARMLAND") || n.equals("DIRT_PATH")) return Material.DIRT;
        for (String k : new String[]{n, n.replace("WALL_", "")}) { Material o = Material.getMaterial(k); if (o != null && o.isItem()) return o; }
        return null;
    }
    /** Nobody can break these. */
    private static final Set<String> NEVER = set("BEDROCK BARRIER END_PORTAL END_PORTAL_FRAME END_GATEWAY NETHER_PORTAL COMMAND_BLOCK CHAIN_COMMAND_BLOCK REPEATING_COMMAND_BLOCK STRUCTURE_BLOCK STRUCTURE_VOID JIGSAW REINFORCED_DEEPSLATE MOVING_PISTON PISTON_HEAD LIGHT TEST_BLOCK TEST_INSTANCE_BLOCK");
    static boolean never(Material m) { return NEVER.contains(m.name()); }
    static boolean spawner(Material m) { return m.name().endsWith("SPAWNER") || m.name().equals("VAULT"); }
    static boolean log(Material m) { return m.name().endsWith("_LOG") && !m.name().startsWith("STRIPPED_"); }
    /** What may lie in a store of dug things. A shulker box is emptied and comes back. */
    static boolean anything(Material m) { return !m.name().endsWith("SHULKER_BOX"); }

    static int coal(Material m) { return m == Material.COAL || m == Material.CHARCOAL ? 1 : m == Material.COAL_BLOCK ? 9 : 0; }

    /** The slab or the stairs that belong to a block, or the block itself when there are none. */
    static Material shape(Material m, String end) {
        String n = m.name();
        for (String k : new String[]{n, n.replaceAll("_BLOCK$", ""), n.replaceAll("S$", ""), n.replaceAll("_PLANKS$", "")}) { Material o = Material.getMaterial(k + end); if (o != null) return o; }
        return m;
    }
}
