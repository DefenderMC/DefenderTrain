package smp.defender.train;

import java.util.*;
import java.util.function.Predicate;
import net.kyori.adventure.text.Component;
import org.bukkit.*;
import org.bukkit.block.ShulkerBox;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.*;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.BlockStateMeta;

/** What a machine or a project chest holds, and the box that players see when they look into it. */
final class Stock {
    static final int HOLDS = 100_000;

    /** The box while somebody looks into it. */
    static final class Box implements InventoryHolder {
        final Stock of;
        /** 0 is the main box, 1 the second blocks, 2 what it cleared away. */
        final int part;
        Inventory inv;
        Box(Stock of, int part) { this.of = of; this.part = part; }
        @Override public Inventory getInventory() { return inv; }
    }

    final Map<Material, Integer> main = new LinkedHashMap<>(), second = new LinkedHashMap<>(), found = new LinkedHashMap<>();
    int tracks, limit = HOLDS;
    private final Predicate<Material> takes;
    private final Runnable changed;
    private final Box[] boxes = new Box[3];
    private Map<Material, Integer> part(int i) { return i == 0 ? main : i == 1 ? second : found; }
    private boolean fits(int part, Material m) { return part == 0 ? takes.test(m) : part == 1 ? Blocks.plain(m) : Blocks.anything(m); }

    Stock(Predicate<Material> takes, Runnable changed) { this.takes = takes; this.changed = changed; }

    static int count(Map<Material, Integer> m) { return m.values().stream().mapToInt(Integer::intValue).sum(); }
    int count(Predicate<Material> p) { return main.entrySet().stream().filter(e -> p.test(e.getKey())).mapToInt(Map.Entry::getValue).sum(); }
    int all() { return count(main) + count(second) + count(found) + tracks; }
    int room() { return Math.max(0, limit - all()); }
    boolean isOpen() { for (Box b : boxes) if (b != null) return true; return false; }

    static void add(Map<Material, Integer> to, Material m, int n) { if (n > 0) to.merge(m, n, Integer::sum); }
    static void less(Map<Material, Integer> from, Material m, int n) { if (from.merge(m, -n, Integer::sum) <= 0) from.remove(m); }
    static Material first(Map<Material, Integer> from, Predicate<Material> p) { for (Material m : from.keySet()) if (p.test(m)) return m; return null; }

    /** Moves up to n over to another store. */
    int move(Stock to, Predicate<Material> p, int n) {
        int did = 0;
        for (Material m : List.copyOf(main.keySet())) { if (did >= n) break; if (!p.test(m)) continue; int k = Math.min(Math.min(n - did, main.get(m)), to.room()); if (k <= 0) continue; less(main, m, k); add(to.main, m, k); did += k; }
        return did;
    }
    int moveTracks(Stock to, int n) { int k = Math.min(Math.min(n, tracks), to.room()); tracks -= k; to.tracks += k; return k; }

    // ---- the box

    void open(Player p, boolean right, String title) { open(p, right ? 1 : 0, title); }
    void open(Player p, int part, String title) {
        Box b = boxes[part];
        if (b == null) {
            b = boxes[part] = new Box(this, part);
            b.inv = Bukkit.createInventory(b, 54, Component.text(title));
            // The first half shows what it has, so it can be taken out. The other half is free to put things in.
            int at = 0;
            if (part == 0) for (; at < 9 && tracks > 0; at++) { int n = Math.min(64, tracks); tracks -= n; b.inv.setItem(at, Items.TRACK.make(n)); }
            Map<Material, Integer> from = part(part);
            // With a lot in it there is less free room, so that taking out goes faster.
            int most = at + stacks(from) > 27 ? 45 : 27;
            List<Material> order = new ArrayList<>(from.keySet());
            order.sort(Comparator.comparingInt(m -> Blocks.ore(m) ? 0 : Blocks.light(m) || Blocks.coal(m) > 0 ? 1 : 2));
            for (Material m : order) while (at < most && from.containsKey(m)) { int n = Math.min(m.getMaxStackSize(), from.get(m)); less(from, m, n); b.inv.setItem(at++, new ItemStack(m, n)); }
        }
        p.openInventory(b.inv);
    }

    /** Takes everything out of the box into the store. What does not fit in goes back to the player. */
    void empty(Box b, HumanEntity p, Location at) {
        if (b != boxes[b.part]) return;
        boxes[b.part] = null;
        int bad = 0;
        for (ItemStack i : b.inv.getContents()) if (i != null && !i.isEmpty()) {
            int left = swallow(i, b.part);
            if (left > 0) { ItemStack r = i.clone(); r.setAmount(left); if (!(i.getItemMeta() instanceof BlockStateMeta)) bad += left; give(p, r, at); }
        }
        b.inv.clear();
        changed.run();
        if (bad > 0 && p instanceof Player q) Menus.say(q, "Some things don't go in here, or it is full. They are back with you", false);
    }
    static void give(HumanEntity p, ItemStack i, Location at) {
        if (p == null || p instanceof Player q && !q.isOnline()) { at.getWorld().dropItem(at, i); return; }
        for (ItemStack left : p.getInventory().addItem(i).values()) p.getWorld().dropItem(p.getLocation(), left);
    }
    static boolean normal(ItemStack i) { return i.isSimilar(new ItemStack(i.getType())); }

    /** Returns how many it did not take. */
    int swallow(ItemStack i, int part) {
        int n = Math.min(room(), i.getAmount());
        if (Items.TRACK.is(i)) { if (part > 0) return i.getAmount(); tracks += n; return i.getAmount() - n; }
        if (normal(i) && fits(part, i.getType())) { add(part(part), i.getType(), n); return i.getAmount() - n; }
        // A shulker box comes back empty.
        if (i.getAmount() == 1 && i.getItemMeta() instanceof BlockStateMeta m && m.hasBlockState() && m.getBlockState() instanceof ShulkerBox s) {
            for (int k = 0; k < s.getInventory().getSize(); k++) {
                ItemStack in = s.getInventory().getItem(k);
                if (in == null || in.isEmpty()) continue;
                int left = swallow(in, part);
                if (left == 0) s.getInventory().setItem(k, null); else if (left < in.getAmount()) { in.setAmount(left); s.getInventory().setItem(k, in); }
            }
            m.setBlockState(s);
            i.setItemMeta(m);
        }
        return i.getAmount();
    }

    void close(Location at) { for (Box b : boxes) if (b != null) { List<HumanEntity> who = List.copyOf(b.inv.getViewers()); empty(b, who.isEmpty() ? null : who.getFirst(), at); who.forEach(HumanEntity::closeInventory); } }

    /** How many stacks it holds. */
    int stacks() {
        int n = (tracks + 63) / 64;
        for (Map<Material, Integer> m : List.of(main, second, found)) n += stacks(m);
        return n;
    }
    private static int stacks(Map<Material, Integer> of) { int n = 0; for (Map.Entry<Material, Integer> e : of.entrySet()) n += (e.getValue() + e.getKey().getMaxStackSize() - 1) / e.getKey().getMaxStackSize(); return n; }

    /** Everything in it as items, or null when that is too much to carry. */
    List<ItemStack> pack(int most) {
        if (stacks() > most) return null;
        List<ItemStack> back = new ArrayList<>();
        for (Map<Material, Integer> m : List.of(main, second, found)) m.forEach((k, n) -> { for (; n > 0; n -= k.getMaxStackSize()) back.add(new ItemStack(k, Math.min(n, k.getMaxStackSize()))); });
        for (int n = tracks; n > 0; n -= 64) back.add(Items.TRACK.make(Math.min(64, n)));
        main.clear();
        second.clear();
        found.clear();
        tracks = 0;
        return back;
    }

    void write(ConfigurationSection c) {
        // What lies in an open box still belongs to it.
        Map<Material, Integer> a = new LinkedHashMap<>(main), s = new LinkedHashMap<>(second), f = new LinkedHashMap<>(found);
        int t = tracks;
        for (Box b : boxes) if (b != null) for (ItemStack i : b.inv.getContents()) if (i != null) { if (Items.TRACK.is(i)) t += i.getAmount(); else if (normal(i) && fits(b.part, i.getType())) add(b.part == 0 ? a : b.part == 1 ? s : f, i.getType(), i.getAmount()); }
        c.set("track", t);
        a.forEach((m, n) -> c.set("blocks." + m.name(), n));
        s.forEach((m, n) -> c.set("stripe." + m.name(), n));
        f.forEach((m, n) -> c.set("found." + m.name(), n));
    }
    void read(ConfigurationSection c) {
        tracks = c.getInt("track");
        for (String k : Railway.keys(c, "blocks")) if (Material.getMaterial(k) != null) main.put(Material.getMaterial(k), c.getInt("blocks." + k));
        for (String k : Railway.keys(c, "found")) if (Material.getMaterial(k) != null) found.put(Material.getMaterial(k), c.getInt("found." + k));
        for (String k : Railway.keys(c, "stripe")) if (Material.getMaterial(k) != null) second.put(Material.getMaterial(k), c.getInt("stripe." + k));
    }
}
