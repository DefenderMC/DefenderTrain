package smp.defender.train;

import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.input.*;
import java.util.*;
import java.util.function.Predicate;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.*;
import org.bukkit.*;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;
import org.joml.Vector3f;
import smp.defender.common.Look;

/** The project chest: everybody puts things in, the board over it shows what is still missing, and the machines take their things out of it. */
final class Depot implements Unload.Of {
    /** What the list counts. */
    enum Sort {
        BLOCKS("Blocks"), TRACK("Track"), COAL("Coal"), LAMPS("Lamps");
        final String name;
        Sort(String name) { this.name = name; }
        static Sort of(Material m) { return Blocks.coal(m) > 0 ? COAL : Blocks.light(m) ? LAMPS : Blocks.plain(m) ? BLOCKS : null; }
    }
    static final int WISHES = 5;

    final String id;
    final World world;
    final UUID owner;
    final int x, y, z, turn;
    final boolean free;
    final Stock stock;
    /** Tunnel, bridge, how high the bridge is, stations, more track. */
    final int[] wish = new int[WISHES];
    Bridge.Look look = Bridge.Look.VIADUCT;
    /** What the machines have taken out already. That is not missing anymore. */
    final int[] used = new int[Sort.values().length];
    final Map<UUID, Integer> given = new LinkedHashMap<>();
    private final Builders all;
    final Touch touch;

    Depot(Builders all, String id, World world, UUID owner, int x, int y, int z, int turn, boolean free) {
        this.all = all; this.id = id; this.world = world; this.owner = owner; this.x = x; this.y = y; this.z = z; this.turn = turn; this.free = free;
        stock = new Stock(m -> Blocks.plain(m) || Blocks.coal(m) > 0 || Blocks.fromLand(m), () -> { all.changed(); board(); });
        touch = new Touch(2.4f, 3.3f, this::open);
    }

    Location at() { return new Location(world, x + 0.5, y, z + 0.5); }

    static int[] list(int[] w, Bridge.Look look) {
        int blocks = 0, piers = (w[1] + 10) / 20;
        if (w[1] > 0) blocks = look == Bridge.Look.LIGHT ? 7 * w[1] + 4 * piers * Math.max(0, w[2] - 1) : 25 * w[1] + piers * (25 + 9 * Math.max(0, w[2] - 4));
        return new int[]{blocks + 403 * w[3], w[0] + w[1] + w[4], (w[0] + 4) / 5, (w[0] + 9) / 10 + (w[1] + 9) / 10 * 2 + 3 * w[3]};
    }
    int has(Sort s) {
        if (s == Sort.TRACK) return stock.tracks;
        int n = 0;
        for (Map.Entry<Material, Integer> e : stock.main.entrySet()) if (Sort.of(e.getKey()) == s) n += e.getValue() * (s == Sort.COAL ? Blocks.coal(e.getKey()) : 1);
        return n;
    }
    int here(Sort s) { return has(s) + used[s.ordinal()]; }

    // ---- the board

    void looks() {
        double h = turn * Math.PI / 2;
        Vector f = new Vector(Math.cos(h), 0, Math.sin(h));
        all.rail.looks.put("c" + id, List.of(Look.picture(at(), "chest", Builders.face(f), new Vector3f(4), 3.2f, 3.4f, 2), Look.sign(at().add(f.clone().multiply(-0.24)).add(0, 1.42, 0), f, text(), 0.62f, Color.fromARGB(0, 0, 0, 0))));
        touch.put(at());
    }
    void board() { List<Look> l = all.rail.looks.get("c" + id); if (l.size() == 2) l.get(1).text(text()); }
    private Component text() {
        int[] need = list(wish, look);
        Component t = Component.text("").append(Component.text("PROJECT CHEST", NamedTextColor.WHITE, TextDecoration.BOLD));
        int want = 0, got = 0;
        for (Sort s : Sort.values()) {
            int n = need[s.ordinal()], h = here(s);
            if (n == 0) continue;
            want += n;
            got += Math.min(n, h);
            t = t.append(Component.text("\n" + s.name + "  " + h + " / " + n, h >= n ? NamedTextColor.GREEN : NamedTextColor.GOLD));
        }
        if (want == 0) return t.append(Component.text("\nRight-click it and say\nwhat you want to build", NamedTextColor.GRAY));
        t = t.append(Component.text(got == want ? "\nALL HERE, START BUILDING" : "\n" + (int) (100L * got / want) + " % ready", got == want ? NamedTextColor.GREEN : NamedTextColor.GRAY));
        for (Map.Entry<UUID, Integer> e : top(1)) t = t.append(Component.text("\nMost: " + Menus.name(e.getKey()) + " " + e.getValue(), NamedTextColor.AQUA));
        return t;
    }
    private List<Map.Entry<UUID, Integer>> top(int n) { return given.entrySet().stream().sorted(Map.Entry.<UUID, Integer>comparingByValue().reversed()).limit(n).toList(); }

    // ---- the windows

    @Override public void open(Player p) {
        int[] need = list(wish, look);
        StringBuilder t = new StringBuilder();
        for (Sort s : Sort.values()) if (need[s.ordinal()] > 0) t.append(s.name).append(": ").append(here(s)).append(" of ").append(need[s.ordinal()]).append(here(s) >= need[s.ordinal()] ? ", enough\n" : "\n");
        if (t.isEmpty()) t.append("Nothing is on the list yet.\n");
        if (Arrays.stream(used).sum() > 0) t.append("The machines have used a part of it already.\n");
        List<Map.Entry<UUID, Integer>> top = top(3);
        if (!top.isEmpty()) { t.append("\nWho gave the most:"); for (Map.Entry<UUID, Integer> e : top) t.append("\n").append(Menus.name(e.getKey())).append(": ").append(e.getValue()); }
        List<ActionButton> b = new ArrayList<>(List.of(button(p, false, "Give what is needed", () -> give(p))));
        if (all.rail.allowed(owner, p)) {
            b.add(box(p));
            b.add(button(p, true, "More", () -> more(p)));
        }
        all.rail.plugin.menus.show(p, "Project Chest", t.toString().trim(), List.of(), b);
    }
    private ActionButton box(Player p) { return button(p, true, "Open its box", () -> stock.open(p, false, "Project chest")); }
    @Override public Stock stock() { return stock; }
    @Override public Railway rail() { return all.rail; }
    @Override public World world() { return world; }
    @Override public String title() { return "Project Chest"; }
    @Override public Map<Material, Integer> dug() { return stock.main; }
    @Override public List<Location> places() { return Unload.around(at(), 2, 9); }
    @Override public ActionButton button(Player p, String label, Runnable job) { return button(p, true, label, job); }
    @Override public List<ActionButton> boxes(Player p) { return List.of(box(p)); }
    @Override public void saved() { all.saveNow(); board(); }
    private void more(Player p) {
        all.rail.plugin.menus.show(p, "More", "Project chest", List.of(), List.of(button(p, true, "Change the list", () -> wishes(p)), box(p), button(p, true, "Pick up", () -> pickUp(p)), button(p, true, "Back", () -> open(p))));
    }
    private ActionButton button(Player p, boolean own, String label, Runnable job) { return all.rail.plugin.menus.button(p, label, v -> { if (alive(p, own)) job.run(); }); }
    private boolean alive(Player p, boolean own) { return all.depots.get(id) == this && p.getWorld() == world && p.getLocation().distanceSquared(at()) < 64 && (!own || all.rail.allowed(owner, p)); }

    /** Only what is on the list and still missing, out of the player's pockets. */
    void give(Player p) {
        int[] need = list(wish, look);
        int did = 0;
        ItemStack[] in = p.getInventory().getStorageContents();
        for (int i = 0; i < in.length; i++) {
            ItemStack k = in[i];
            if (k == null || k.isEmpty()) continue;
            boolean track = Items.TRACK.is(k);
            Sort s = track ? Sort.TRACK : Stock.normal(k) ? Sort.of(k.getType()) : null;
            if (s == null) continue;
            int each = s == Sort.COAL ? Blocks.coal(k.getType()) : 1, n = Math.min(Math.min(k.getAmount(), stock.room()), (need[s.ordinal()] - here(s) + each - 1) / each);
            if (n <= 0) continue;
            if (track) stock.tracks += n; else Stock.add(stock.main, k.getType(), n);
            ItemStack left = k.clone();
            left.setAmount(k.getAmount() - n);
            p.getInventory().setItem(i, left.getAmount() == 0 ? null : left);
            did += n;
        }
        if (did > 0) { given.merge(p.getUniqueId(), did, Integer::sum); all.changed(); board(); p.playSound(p, Sound.ENTITY_ITEM_PICKUP, SoundCategory.PLAYERS, 0.6f, 1); }
        Menus.say(p, did > 0 ? "Thank you! You gave " + did + " things" : "You have nothing that is still missing", did > 0);
    }

    private void wishes(Player p) {
        String[] n = {"Tunnel, how long", "Bridge, how long", "Bridge, how high over the ground", "Small stations", "More track"};
        int[] most = {1000, 2000, 250, 5, 1000};
        List<DialogInput> in = new ArrayList<>();
        for (int i = 0; i < WISHES; i++) in.add(DialogInput.numberRange("w" + i, Component.text(n[i]), 0, most[i]).step(1f).initial((float) Math.clamp(wish[i], 0, most[i])).width(310).build());
        in.add(DialogInput.singleOption("look", Component.text("Bridge"), Arrays.stream(Bridge.Look.values()).map(l -> SingleOptionDialogInput.OptionEntry.create(l.name(), Component.text(l.name), l == look)).toList()).width(300).build());
        all.rail.plugin.menus.show(p, "What do you want to build?", "It works out the list by itself.", in, List.of(all.rail.plugin.menus.button(p, "Make the list", v -> {
            if (!alive(p, true)) return;
            for (int i = 0; i < WISHES; i++) { Float f = v.getFloat("w" + i); if (f != null) wish[i] = Math.clamp(Math.round(f), 0, most[i]); }
            for (Bridge.Look l : Bridge.Look.values()) if (l.name().equals(v.getText("look"))) look = l;
            Arrays.fill(used, 0);
            all.changed();
            board();
            open(p);
        })));
    }

    @Override public void pickUp(Player p) {
        if (stock.isOpen()) { Menus.say(p, "Somebody is looking inside", false); return; }
        if (stock.stacks() > Unload.CARRY) { Unload.ask(p, this); return; }
        List<ItemStack> back = stock.pack(Integer.MAX_VALUE);
        remove();
        all.depots.remove(id);
        all.save();
        if (!free) Items.CHEST.give(p, 1);
        for (ItemStack i : back) Stock.give(p, i, at());
        Menus.say(p, "You picked up the project chest", true);
    }
    void remove() { all.rail.looks.remove("c" + id); touch.remove(); }

    // ---- for the machines

    int take(Stock to, Predicate<Material> p, int n) {
        Map<Material, Integer> was = new HashMap<>(stock.main);
        int did = stock.move(to, p, n);
        if (did > 0) { was.forEach((m, k) -> { Sort s = Sort.of(m); if (s != null) used[s.ordinal()] += (k - stock.main.getOrDefault(m, 0)) * (s == Sort.COAL ? Blocks.coal(m) : 1); }); all.changed(); board(); }
        return did;
    }
    int takeTracks(Stock to, int n) { int did = stock.moveTracks(to, n); if (did > 0) { used[Sort.TRACK.ordinal()] += did; all.changed(); board(); } return did; }

    void write(ConfigurationSection c) {
        c.set("world", world.getName()); c.set("owner", owner.toString()); c.set("x", x); c.set("y", y); c.set("z", z); c.set("turn", turn); if (free) c.set("free", true);
        c.set("wish", Arrays.stream(wish).boxed().toList()); c.set("look", look.name()); c.set("used", Arrays.stream(used).boxed().toList());
        given.forEach((u, n) -> c.set("given." + u, n));
        stock.write(c);
    }
    void read(ConfigurationSection c) {
        List<Integer> w = c.getIntegerList("wish"), u = c.getIntegerList("used");
        for (int i = 0; i < Math.min(WISHES, w.size()); i++) wish[i] = w.get(i);
        for (int i = 0; i < Math.min(used.length, u.size()); i++) used[i] = u.get(i);
        look = Bridge.Look.valueOf(c.getString("look", "VIADUCT"));
        for (String k : Railway.keys(c, "given")) given.put(UUID.fromString(k), c.getInt("given." + k));
        stock.read(c);
    }
}
