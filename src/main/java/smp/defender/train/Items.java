package smp.defender.train;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import smp.defender.common.Part;

/** What players craft. */
enum Items implements Part {
    TRACK("track", "Track", 64, "Lay it with the track layer"),
    LAYER("layer", "Track Layer", 1, "Right-click: start, then end, then again to build", "Left-click: stop", "Shift + right-click a track: pick it up", "Shift + right-click the air: your friends"),
    NOSE("nose", "Train Nose", 1, "A train needs two", "Right-click a straight track, 62 blocks long"),
    MIDDLE("middle", "Middle Car", 1, "Goes between the two noses"),
    ENGINE("engine", "Electric Engine", 1, "The last part: right-click the finished cars"),
    STATION("station", "Station", 16, "Place it 3 to 8 blocks beside a straight track"),
    POLE("pole", "Wire Pole", 64, "Right-click a track: shows the poles for as much", "of the line as you have. Again: builds them", "Shift + right-click: take the wire down"),
    BRIDGER("bridger", "Bridge Builder", 1, "Right-click the open end of a track with it", "It builds a bridge with track on it, up or down too"),
    BORER("borer", "Boring Machine", 1, "Right-click the open end of a track with it", "It digs a tunnel with track in it"),
    PLAN("plan", "Station Plan", 1, "Right-click a straight, level track", "It builds a small station, and you get the plan back"),
    CHEST("chest", "Project Chest", 1, "Put it down where everybody can see it", "Its board shows what is still missing"),
    FLAG("flag", "Goal Flag", 1, "Put it where a tunnel or a bridge should end", "Look where the track should go on");

    final String id, name;
    final NamespacedKey key;
    private final int stack;
    private final String[] help;

    Items(String id, String name, int stack, String... help) { this.id = id; this.name = name; this.stack = stack; this.help = help; key = Part.key(id); }

    @Override public String id() { return id; }
    @Override public String label() { return name; }
    @Override public int stack() { return stack; }
    @Override public String[] help() { return help; }
    @Override public NamespacedKey key() { return key; }

    static Items of(ItemStack i) { return Part.of(i, values()); }
    static void recipes(Plugin plugin) { for (Items t : values()) t.recipe(plugin, Draft.recipe(t.id), Draft.PARTS); }

    int count(Player p) { int n = 0; for (ItemStack i : p.getInventory().getContents()) if (is(i)) n += i.getAmount(); return n; }

    /** Takes that many out of the inventory. Check first that they are there. */
    void take(Player p, int n) {
        ItemStack[] all = p.getInventory().getContents();
        for (int i = 0; i < all.length && n > 0; i++) if (is(all[i])) {
            int k = Math.min(n, all[i].getAmount());
            n -= k;
            all[i].setAmount(all[i].getAmount() - k);
            p.getInventory().setItem(i, all[i].getAmount() == 0 ? null : all[i]);
        }
    }
}
