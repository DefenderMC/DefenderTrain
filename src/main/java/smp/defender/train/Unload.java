package smp.defender.train;

import io.papermc.paper.registry.data.dialog.ActionButton;
import java.util.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.*;
import org.bukkit.block.*;
import org.bukkit.block.data.Directional;
import org.bukkit.entity.Player;
import org.bukkit.inventory.*;

/** What to do when a machine or a project chest holds too much to carry. It never only says no, it asks what should happen with it. */
final class Unload {
    /** So many stacks somebody gets into the pockets at once. */
    static final int CARRY = 40;
    private static final int CHEST = 27;
    /** What nobody needs when there are thousands of it. */
    private static final Set<Material> WASTE = Set.of(Material.COBBLESTONE, Material.STONE, Material.DIRT, Material.COARSE_DIRT, Material.GRANITE, Material.DIORITE, Material.ANDESITE, Material.TUFF, Material.DEEPSLATE, Material.COBBLED_DEEPSLATE, Material.GRAVEL, Material.NETHERRACK);

    /** The thing that is picked up. */
    interface Of {
        Stock stock();
        Railway rail();
        World world();
        String title();
        /** Where dug stone and dirt lies. Not what somebody put in to build with. */
        Map<Material, Integer> dug();
        /** Places for chests, the best first. */
        List<Location> places();
        ActionButton button(Player p, String label, Runnable job);
        void pickUp(Player p);
        void open(Player p);
        /** The boxes that have something in them. */
        List<ActionButton> boxes(Player p);
        void saved();
    }

    private Unload() {}

    static int waste(Of o) { return o.dug().entrySet().stream().filter(e -> WASTE.contains(e.getKey())).mapToInt(Map.Entry::getValue).sum(); }
    private static String many(int n) { return String.format(Locale.US, "%,d", n); }

    static void ask(Player p, Of o) {
        int stacks = o.stock().stacks(), waste = waste(o), chests = (stacks + CHEST - 1) / CHEST;
        Component t = line("It has " + many(stacks) + " stacks inside. You can carry " + CARRY + ".", NamedTextColor.GOLD);
        if (waste > 0) t = t.append(line("Plain stone and dirt: " + many(waste) + " blocks. Thrown away, they are gone. Ores, wood, track, coal and lamps stay.", NamedTextColor.GRAY));
        t = t.append(line("Chests: puts down " + chests + " here with everything in them.", NamedTextColor.GRAY));
        List<ActionButton> b = new ArrayList<>();
        if (waste > 0) b.add(o.button(p, "Throw stone and dirt away", () -> { if (busy(p, o)) return; Menus.say(p, many(throwAway(o)) + " blocks of stone and dirt are gone", true); o.pickUp(p); }));
        b.add(o.button(p, "Put all into chests here", () -> chests(p, o)));
        b.addAll(o.boxes(p));
        b.add(o.button(p, "Back", () -> o.open(p)));
        o.rail().plugin.menus.show(p, "Too much to carry", t, List.of(), b);
    }
    static Component line(String t, NamedTextColor c) { return Component.text("").append(Component.text(t + "\n", c)); }
    private static boolean busy(Player p, Of o) { if (o.stock().isOpen()) Menus.say(p, "Somebody has its box open", false); return o.stock().isOpen(); }

    static int throwAway(Of o) { int n = waste(o); o.dug().keySet().removeIf(WASTE::contains); o.saved(); return n; }

    private static void chests(Player p, Of o) {
        if (busy(p, o)) return;
        int need = (o.stock().stacks() + CHEST - 1) / CHEST;
        List<Block> at = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        for (Location l : o.places()) {
            if (at.size() == need) break;
            if (!o.world().isChunkLoaded(l.getBlockX() >> 4, l.getBlockZ() >> 4)) continue;
            Block b = l.getBlock();
            if (seen.add(b.getBlockKey()) && fits(o, b)) at.add(b);
        }
        if (at.size() < need) { Menus.say(p, "It needs room for " + need + " chests, but here is only room for " + at.size() + ". Nothing was put down. They need solid ground and air over them, beside the track", false); return; }
        List<ItemStack> all = o.stock().pack(Integer.MAX_VALUE);
        for (int i = 0; i < need; i++) {
            Block b = at.get(i);
            b.setType(Material.CHEST, false);
            // A new block is its own chest and never joins the one beside it.
            Inventory in = ((org.bukkit.block.Chest) b.getState(false)).getBlockInventory();
            for (int k = 0; k < CHEST && i * CHEST + k < all.size(); k++) in.setItem(k, all.get(i * CHEST + k));
        }
        o.saved();
        Block first = at.getFirst();
        o.world().playSound(first.getLocation(), Sound.BLOCK_WOOD_PLACE, SoundCategory.BLOCKS, 1, 0.9f);
        Menus.say(p, "Everything is in " + need + (need == 1 ? " chest" : " chests") + " beside you, the first at " + first.getX() + " " + first.getY() + " " + first.getZ(), true);
        o.pickUp(p);
    }

    /** Solid ground, air over it so that it opens, and nothing of the railway. */
    private static boolean fits(Of o, Block b) {
        Block up = b.getRelative(0, 1, 0), down = b.getRelative(0, -1, 0);
        Railway r = o.rail();
        return b.isEmpty() && up.isEmpty() && down.isSolid() && down.getType() != Material.CHEST && !r.covers(b) && !r.wires.hasWire(b) && r.pieceAt(b) == null && r.pieceAt(down) == null;
    }

    /** Around a place, the nearest first. */
    static List<Location> around(Location l, int near, int far) {
        List<Location> all = new ArrayList<>();
        for (int r = near; r <= far; r++) for (int x = -r; x <= r; x++) for (int z = -r; z <= r; z++) if (Math.max(Math.abs(x), Math.abs(z)) == r) for (int y : new int[]{0, -1, 1, -2, 2}) all.add(l.clone().add(x, y, z));
        return all;
    }
}
