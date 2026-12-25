package smp.defender.train;

import java.util.Map;
import org.bukkit.Material;
import smp.defender.common.Part;

/** What everything costs in survival. All of it is a DRAFT until the owner has tried it and decided. The machines of a power station are in DefenderPower. */
final class Draft {
    /** The letters in the recipes. p is any planks. */
    static final Map<Character, Material> PARTS = Map.ofEntries(
        Map.entry('I', Material.IRON_INGOT), Map.entry('N', Material.IRON_NUGGET), Map.entry('S', Material.SMOOTH_STONE), Map.entry('C', Material.COMPASS), Map.entry('R', Material.REDSTONE),
        Map.entry('B', Material.IRON_BLOCK), Map.entry('V', Material.IRON_SHOVEL), Map.entry('L', Material.REDSTONE_LAMP), Map.entry('G', Material.GLASS), Map.entry('D', Material.RED_DYE),
        Map.entry('M', Material.MINECART), Map.entry('O', Material.GOLD_INGOT), Map.entry('W', Material.RED_WOOL), Map.entry('E', Material.IRON_DOOR), Map.entry('K', Material.COPPER_BLOCK),
        Map.entry('T', Material.DIAMOND), Map.entry('X', Material.NETHERITE_INGOT), Map.entry('P', Material.PISTON), Map.entry('Q', Material.REDSTONE_BLOCK), Map.entry('U', Material.NOTE_BLOCK),
        Map.entry('c', Material.COPPER_INGOT), Map.entry('H', Material.CHEST), Map.entry('J', Material.DISPENSER), Map.entry('A', Material.DIAMOND_PICKAXE), Map.entry('F', Material.BLAST_FURNACE), Map.entry('Y', Material.CHEST_MINECART), Map.entry('a', Material.PAPER), Map.entry('b', Material.BLUE_DYE),
        Map.entry('t', Material.CLOCK), Map.entry('s', Material.OAK_SIGN), Map.entry('k', Material.BOOK), Map.entry('w', Material.BLUE_WOOL), Map.entry('i', Material.STICK));

    static Part.Cost recipe(String id) {
        return switch (id) {
            case "track" -> new Part.Cost(8, "INI", "SSS", "SSS");
            case "layer" -> new Part.Cost(1, " C ", "RBR", " V ");
            case "nose" -> new Part.Cost(1, "LGL", "BDB", "BMB");
            case "middle" -> new Part.Cost(1, "BOB", "GWE", "MBM");
            case "engine" -> new Part.Cost(1, "BKB", "TXT", "PQP");
            case "station" -> new Part.Cost(1, "IGI", "RCU", "IOI");
            case "pole" -> new Part.Cost(2, "IIc", "I c", "S  ");
            case "bridger" -> new Part.Cost(1, "BPB", "JHJ", "IRI");
            case "borer" -> new Part.Cost(1, "ABA", "PFP", "BYB");
            case "plan" -> new Part.Cost(1, "aba", "CGt", "aIa");
            case "chest" -> new Part.Cost(1, "IsI", "HkH", "IRI");
            case "flag" -> new Part.Cost(1, " ww", " iw", " I ");
            default -> throw new IllegalArgumentException(id);
        };
    }

    private Draft() {}
}
