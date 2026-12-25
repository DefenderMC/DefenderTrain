package smp.defender.train;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.*;
import org.bukkit.block.*;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.type.Leaves;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.inventory.*;
import org.bukkit.util.Vector;
import org.joml.Vector3f;
import smp.defender.common.Look;

/** All building tools that stand in the world: bridge builders, boring machines, stations that are being built, project chests and goal flags. */
final class Builders implements Listener {
    /** Blocks a tick for one machine, and for all of them together. */
    static final int PACE = 4, PACE_ALL = 12;
    /** The owner or a friend has to be this near. */
    static final int NEAR = 96;

    /** Where a machine should come out. h is where the track goes on. */
    record Flag(String id, World world, UUID owner, int x, int y, int z, int turn, boolean free) {
        Location at() { return new Location(world, x + 0.5, y, z + 0.5); }
        double h() { return turn * Math.PI / 2; }
    }

    final Railway rail;
    final Map<String, Machine> all = new LinkedHashMap<>();
    final Map<String, Depot> depots = new LinkedHashMap<>();
    final Map<String, Flag> flags = new LinkedHashMap<>();
    private final Map<String, Touch> flagTouch = new HashMap<>();
    private boolean changed;
    /** Ticks until the next save, when something has changed. */
    private int saveSoon;
    /** Goes up when a track comes or goes. */
    int changes;

    Builders(Railway rail) { this.rail = rail; }

    void changed() { changed = true; }
    void saveNow() { changed = true; saveSoon = 0; }

    /** How steep a track is at its end, seen from the track. */
    static double steep(Chain.End<Piece> e) { Path p = e.piece().path; return e.last() ? p.pieces.getLast().last() : -p.pieces.getFirst().first(); }

    static Work.Kind kind(Block b) {
        Material m = b.getType();
        if (b.isEmpty()) return Work.Kind.FREE;
        if (m == Material.WATER || m == Material.SEAGRASS || m == Material.TALL_SEAGRASS || m == Material.KELP || m == Material.KELP_PLANT || m == Material.BUBBLE_COLUMN) return Work.Kind.WATER;
        if (b.isLiquid()) return Work.Kind.SOLID;
        // Leaves that somebody put there stay.
        if (b.getBlockData() instanceof Leaves l) return l.isPersistent() ? Work.Kind.SOLID : Work.Kind.PLANT;
        if (b.isReplaceable() && m != Material.FIRE && m != Material.LIGHT || Tag.SMALL_FLOWERS.isTagged(m) || m == Material.SUNFLOWER || m == Material.LILAC || m == Material.PEONY || m == Material.ROSE_BUSH) return Work.Kind.PLANT;
        return b.isPassable() ? Work.Kind.THING : Work.Kind.SOLID;
    }

    /** The nearest project chest that this machine may use. */
    Depot depot(Machine m) {
        Depot best = null;
        double least = Double.MAX_VALUE;
        for (Depot d : depots.values()) if (d.world.equals(m.world) && (rail.allowed(d.owner, m.owner) || rail.allowed(m.owner, d.owner))) { double k = d.at().distanceSquared(m.middle()); if (k < least) { least = k; best = d; } }
        return best;
    }
    Flag flag(Machine m) {
        Flag best = null;
        double least = Double.MAX_VALUE;
        for (Flag f : flags.values()) if (f.world.equals(m.world) && (rail.allowed(f.owner, m.owner) || rail.allowed(m.owner, f.owner))) { double k = f.at().distanceSquared(m.middle()); if (k < least) { least = k; best = f; } }
        return best;
    }

    // ---- file

    private File file() { return new File(rail.plugin.getDataFolder(), "bridges.yml"); }

    void load() throws IOException, InvalidConfigurationException {
        if (!file().exists()) return;
        YamlConfiguration c = new YamlConfiguration();
        c.load(file());
        for (String id : Railway.keys(c, "machines")) {
            ConfigurationSection s = c.getConfigurationSection("machines." + id);
            World w = Bukkit.getWorld(s.getString("world", ""));
            if (w == null) { rail.lost("a building machine"); continue; }
            all.put(id, Machine.read(this, id, w, s));
        }
        for (String id : Railway.keys(c, "chests")) {
            ConfigurationSection s = c.getConfigurationSection("chests." + id);
            World w = Bukkit.getWorld(s.getString("world", ""));
            if (w == null) { rail.lost("a project chest"); continue; }
            Depot d = new Depot(this, id, w, UUID.fromString(s.getString("owner")), s.getInt("x"), s.getInt("y"), s.getInt("z"), s.getInt("turn"), s.getBoolean("free"));
            d.read(s);
            depots.put(id, d);
            d.looks();
        }
        for (String id : Railway.keys(c, "flags")) {
            ConfigurationSection s = c.getConfigurationSection("flags." + id);
            World w = Bukkit.getWorld(s.getString("world", ""));
            if (w == null) { rail.lost("a goal flag"); continue; }
            put(new Flag(id, w, UUID.fromString(s.getString("owner")), s.getInt("x"), s.getInt("y"), s.getInt("z"), s.getInt("turn"), s.getBoolean("free")));
        }
        changed = false;
        shut();
    }

    void save() {
        changed = false;
        saveSoon = 200;
        YamlConfiguration c = new YamlConfiguration();
        all.forEach((id, m) -> m.write(c.createSection("machines." + id)));
        depots.forEach((id, d) -> d.write(c.createSection("chests." + id)));
        flags.forEach((id, f) -> { ConfigurationSection s = c.createSection("flags." + id); s.set("world", f.world.getName()); s.set("owner", f.owner.toString()); s.set("x", f.x); s.set("y", f.y); s.set("z", f.z); s.set("turn", f.turn); if (f.free) s.set("free", true); });
        try {
            rail.plugin.getDataFolder().mkdirs();
            File next = new File(rail.plugin.getDataFolder(), "bridges.new");
            c.save(next);
            Files.move(next.toPath(), file().toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) { rail.plugin.getLogger().warning("Could not save the building machines: " + e); }
    }

    void close() {
        for (Machine m : all.values()) { m.stock.close(m.middle()); m.hide(); }
        for (Depot d : depots.values()) { d.stock.close(d.at()); d.remove(); }
        flagTouch.values().forEach(Touch::remove);
        save();
    }

    // ---- every tick

    void tick() {
        int now = Bukkit.getCurrentTick();
        List<Machine> busy = all.values().stream().filter(m -> m.runs).toList();
        // Never when the server has enough to do already.
        if (!busy.isEmpty() && Bukkit.getAverageTickTime() < 42) {
            if (busy.size() > PACE_ALL) busy = List.of(busy.get(now % busy.size()));
            for (Machine m : busy) m.step(Math.max(1, Math.min(PACE, PACE_ALL / busy.size())));
        }
        // One tree at a time.
        for (Machine m : all.values()) if (m.fall(Machine.FALLS)) break;
        if (now % 2 == 0) for (Machine m : all.values()) if (m.watched()) m.dots(now / 2 % 5);
        if (now % 5 == 0) for (Player p : Bukkit.getOnlinePlayers()) if (p.getGameMode() != GameMode.ADVENTURE) preview(p);
        if (now % 10 == 0) {
            for (Machine m : List.copyOf(all.values())) m.look(now);
            for (Depot d : depots.values()) { d.touch.put(d.at()); if (now % 100 == 0) d.board(); }
            flags.forEach((id, f) -> flagTouch.get(id).put(f.at()));
        }
        if (saveSoon > 0) saveSoon--;
        if (changed && saveSoon == 0) save();
    }

    /** Trains stop before the machine. Called whenever the lines are made again. */
    void shut() {
        changes++;
        for (Machine m : all.values()) {
            if (!m.what.drives()) continue;
            Path.Spot e = m.trackEnd();
            for (Line l : rail.lines) if (l.world.equals(m.world) && !l.path.loop) {
                if (same(l.path.end, e)) l.shutEnd = m.what.length;
                if (same(l.path.start, e)) l.shutStart = m.what.length;
            }
        }
    }
    static boolean same(Path.Spot a, Path.Spot b) { return Math.hypot(a.x() - b.x(), a.z() - b.z()) < 0.6 && Math.abs(a.y() - b.y()) < 0.6; }

    // ---- players

    private static boolean gift(Player p) { return p.getGameMode() == GameMode.CREATIVE; }
    private static void no(Player p, String problem) { p.sendActionBar(Component.text(problem, NamedTextColor.RED)); }
    private static Block free(Block b) { return b.isReplaceable() && !b.isLiquid() ? b : b.getRelative(0, 1, 0); }
    private static int turn(Player p) { return Math.floorMod((int) Math.round((p.getLocation().getYaw() + 90) / 90), 4); }
    private void placed(Player p) { save(); p.playSound(p, Sound.BLOCK_ANVIL_PLACE, SoundCategory.BLOCKS, 0.4f, 1.2f); }

    /** The game shows a model from behind: what looks to +z in its file looks back. The models of the tools are made that way, so they get half a turn. */
    static org.joml.Quaternionf face(Vector f) { return Look.turn(f).rotateY((float) Math.PI); }

    // ---- which end of the track, and which way

    /** So near to the click the other end of a short track could be meant too. */
    private static final int BOTH = 20;
    private static final String[] WINDS = {"EAST", "SOUTH", "WEST", "NORTH"};
    static String wind(double h) { return WINDS[Route.quarters(h)]; }
    private static double yaw(Player p) { return Math.toRadians(p.getLocation().getYaw() + 90); }

    /** The open end that a player means. On a short track both ends are near, and then it is the one they look at. */
    Chain.End<Piece> meant(Player p, Block b) {
        Piece piece = rail.pieceAt(b);
        Block bed = piece != null ? b : free(b);
        double x = bed.getX() + 0.5, z = bed.getZ() + 0.5, look = yaw(p), best = Double.MAX_VALUE;
        Chain.End<Piece> near = rail.openEnd(b.getWorld(), x, bed.getY(), z, 3.5), found = null;
        if (piece == null && near != null) piece = near.piece();
        if (piece == null) return null;
        for (Chain.End<Piece> e : ends(rail.lineOf(piece))) {
            double far = Math.hypot(e.spot().x() - x, e.spot().z() - z);
            if (far > (near == null ? 3.5 : BOTH) && !(rail.pieceAt(b) != null && far <= BOTH)) continue;
            // Looking along it counts more than being near.
            double score = far + (Math.cos(e.spot().h() - look) > 0.3 ? 0 : 1000);
            if (score < best) { best = score; found = e; }
        }
        return found;
    }
    /** Both open ends of a line, looking away from it. */
    private List<Chain.End<Piece>> ends(Line l) {
        List<Chain.End<Piece>> all = new ArrayList<>();
        if (l != null && !l.path.loop) for (Path.Spot s : List.of(l.path.end, l.path.start.turned())) { Chain.End<Piece> e = rail.touches(l.world, s.turned()); if (e != null) all.add(e); }
        return all;
    }
    /** The other end of the line that a machine stands on, or null. */
    Chain.End<Piece> other(Machine m) {
        Chain.End<Piece> on = rail.touches(m.world, m.trackEnd().turned());
        if (on == null) return null;
        for (Chain.End<Piece> e : ends(rail.lineOf(on.piece()))) if (!same(e.spot(), m.trackEnd())) return e;
        return null;
    }

    /** Why a machine can't stand there, or null. */
    String problem(Player p, Machine.What what, World w, Chain.End<Piece> e) {
        if (e == null) return "Put it on the open end of a track, where the red bumper is";
        if (!rail.allowed(e.piece().owner, p)) return "That track belongs to " + Menus.name(e.piece().owner);
        if (e.spot().y() != Math.rint(e.spot().y()) || !Slices.onGrid(e.spot())) return "It can't stand here";
        for (Machine m : all.values()) if (m.what.drives() && m.world.equals(w) && same(m.trackEnd(), e.spot())) return "A machine stands here already";
        Line l = rail.lineOf(e.piece());
        Train t = rail.trainOn(l);
        double end = l.path.loop ? 0 : same(l.path.end, e.spot()) ? l.length : 0;
        return t != null && Math.abs(t.at - end) < Shape.HALF + what.length ? "The train is in the way. Drive it " + (int) what.length + " blocks back" : null;
    }

    /** Is there land in front of this end, or is it open there? Only looks at land that is loaded. */
    static boolean hill(World w, Path.Spot e) {
        int solid = 0;
        for (int far = 1; far <= 12; far++) for (int up : new int[]{1, 3, 5}) {
            int x = Bridge.floor(e.x() + Math.cos(e.h()) * (far - 0.5)), z = Bridge.floor(e.z() + Math.sin(e.h()) * (far - 0.5));
            if (w.isChunkLoaded(x >> 4, z >> 4) && kind(w.getBlockAt(x, Bridge.floor(e.y()) + up, z)) == Work.Kind.SOLID) solid++;
        }
        return solid >= 12;
    }
    static String heading(World w, Path.Spot e) { return "Drives " + wind(e.h()) + ", " + (hill(w, e) ? "into the hill" : "into the open"); }

    /** A bridge builder or a boring machine on the end of a track. */
    void place(Player p, Machine.What what, ItemStack held, Block b) {
        if (p.getGameMode() == GameMode.ADVENTURE) return;
        Chain.End<Piece> e = meant(p, b);
        String problem = problem(p, what, b.getWorld(), e);
        if (problem != null) { no(p, problem); return; }
        Machine m = put(p, what, b.getWorld(), e);
        if (!gift(p)) held.subtract();
        placed(p);
        m.open(p);
    }
    Machine put(Player p, Machine.What what, World w, Chain.End<Piece> e) {
        Machine m = new Machine(this, what, Railway.newId(), w, p.getUniqueId(), gift(p), e.spot(), steep(e));
        all.put(m.id, m);
        rail.reline();
        m.look(0);
        return m;
    }

    /** Where a station would come, or what is wrong. */
    private record Place(Path.Spot middle, int side, String problem) {}
    private Place stationAt(Player p, Block b) {
        Location at = b.getLocation().add(0.5, 0, 0.5);
        Line best = null;
        double[] near = null;
        for (Line l : rail.lines) { if (!l.world.equals(b.getWorld())) continue; double[] n = l.nearest(at, 8.6); if (n != null && (near == null || Math.abs(n[1]) < Math.abs(near[1]))) { near = n; best = l; } }
        if (best == null) return new Place(null, 0, "Click a track, or the ground beside it");
        Piece piece = best.chain.at(Math.min(near[0], best.length - 1e-6)).piece();
        if (!rail.allowed(piece.owner, p)) return new Place(null, 0, "That track belongs to " + Menus.name(piece.owner));
        double s = best.path.parking(near[0], Shape.HALF, 40);
        if (Double.isNaN(s)) return new Place(null, 0, "The train needs " + Shape.LONG + " blocks of straight, level track to stop here");
        Path.Spot mid = Path.snap(best.path.at(best.path.wrap(s)));
        for (Machine m : all.values()) if (m.what == Machine.What.STATION && m.world.equals(b.getWorld()) && Math.hypot(m.start.x() - mid.x(), m.start.z() - mid.z()) < 48) return new Place(null, 0, "Too close to another station plan");
        // On the side that was clicked. On the track itself it is the side the player looks to.
        double right = near[1], look = Math.sin(yaw(p) - mid.h());
        if (Math.abs(right) <= 1.6) { Location me = p.getLocation(); right = Math.abs(look) > 0.35 ? look : (me.getZ() - mid.z()) * Math.cos(mid.h()) - (me.getX() - mid.x()) * Math.sin(mid.h()); }
        return new Place(mid, right < 0 ? -1 : 1, null);
    }

    /** A station beside a straight, level track. */
    void station(Player p, ItemStack held, Block b) {
        if (p.getGameMode() == GameMode.ADVENTURE) return;
        Place at = stationAt(p, b);
        if (at.problem != null) { no(p, at.problem); return; }
        Machine m = new Machine(this, Machine.What.STATION, Railway.newId(), b.getWorld(), p.getUniqueId(), gift(p), at.middle, 0);
        m.side = at.side;
        all.put(m.id, m);
        if (!gift(p)) held.subtract();
        m.look(0);
        placed(p);
        m.open(p);
    }

    // ---- what it will do, shown before the click

    private static final Color GOLD = Color.fromRGB(248, 196, 60), BLUE = Color.fromRGB(60, 150, 255), RED = Color.fromRGB(230, 50, 40);

    /** Whoever has a tool in the hand sees where it goes and which way it drives. */
    private void preview(Player p) {
        Items i = Items.of(p.getInventory().getItemInMainHand());
        if (i != Items.BRIDGER && i != Items.BORER && i != Items.PLAN && i != Items.FLAG || p.isInsideVehicle()) return;
        Block b = p.getTargetBlockExact(6);
        if (b == null) return;
        switch (i) {
            case FLAG -> { Block at = free(b); double h = turn(p) * Math.PI / 2; arrow(p, new Path.Spot(at.getX() + 0.5, at.getZ() + 0.5, h, at.getY()), 0, 6, 1.2, GOLD); say(p, "The track ends here and goes on " + wind(h) + ". Right-click: put the flag", true); }
            case PLAN -> {
                Place s = stationAt(p, b);
                if (s.problem != null) { say(p, s.problem, false); return; }
                double h = s.middle.h();
                box(p, s.middle, -Site.HALF, Site.HALF, s.side * 2.5, s.side * 6.5, 0.2, 6, GOLD);
                say(p, "The station comes on the " + wind(h + s.side * Math.PI / 2) + " side. Right-click: put the plan", true);
            }
            default -> {
                Machine.What what = i == Items.BORER ? Machine.What.TUNNEL : Machine.What.BRIDGE;
                Chain.End<Piece> e = meant(p, b);
                String problem = problem(p, what, b.getWorld(), e);
                if (e != null) { Color c = problem != null ? RED : what == Machine.What.TUNNEL ? BLUE : GOLD; box(p, e.spot(), -Math.min(what.length, rail.lineOf(e.piece()).length), 0, -2.6, 2.6, 0.2, 6, c); arrow(p, e.spot(), -what.length, what.length + 2, 7, c); }
                say(p, problem != null ? problem : heading(b.getWorld(), e.spot()) + ". Look the other way to turn it", problem == null);
            }
        }
    }
    private static void say(Player p, String text, boolean good) { p.sendActionBar(Component.text(text, good ? NamedTextColor.GOLD : NamedTextColor.RED)); }
    private static void dot(Player p, Path.Spot e, double s, double right, double up, Particle.DustOptions d) { p.spawnParticle(Particle.DUST, e.x() + Math.cos(e.h()) * s - Math.sin(e.h()) * right, e.y() + up, e.z() + Math.sin(e.h()) * s + Math.cos(e.h()) * right, 1, 0, 0, 0, 0, d, true); }
    /** A big arrow that points where it goes. */
    static void arrow(Player p, Path.Spot e, double from, double long_, double up, Color c) {
        Particle.DustOptions d = new Particle.DustOptions(c, 2.6f);
        double tip = from + long_;
        for (double s = from; s < tip; s += 0.5) dot(p, e, s, 0, up, d);
        for (double k = 0; k <= 2.5; k += 0.4) for (int side : new int[]{-1, 1}) dot(p, e, tip - k * 1.2, side * k, up, d);
    }
    private static void box(Player p, Path.Spot e, double s0, double s1, double r0, double r1, double low, double high, Color c) {
        Particle.DustOptions d = new Particle.DustOptions(c, 1.6f);
        for (double up : new double[]{low, high}) {
            for (double s = s0; s <= s1; s++) { dot(p, e, s, r0, up, d); dot(p, e, s, r1, up, d); }
            for (double r = Math.min(r0, r1); r <= Math.max(r0, r1); r++) { dot(p, e, s0, r, up, d); dot(p, e, s1, r, up, d); }
        }
        for (double up = low; up <= high; up++) for (double s : new double[]{s0, s1}) { dot(p, e, s, r0, up, d); dot(p, e, s, r1, up, d); }
    }

    void chest(Player p, ItemStack held, Block b) {
        if (p.getGameMode() == GameMode.ADVENTURE) return;
        Block at = free(b);
        for (int up = 0; up < 3; up++) if (!at.getRelative(0, up, 0).isPassable() || rail.covers(at.getRelative(0, up, 0)) || rail.pieceAt(at) != null) { no(p, "It needs 3 free blocks, not on the track"); return; }
        // Its board looks at the player.
        Depot d = new Depot(this, Railway.newId(), at.getWorld(), p.getUniqueId(), at.getX(), at.getY(), at.getZ(), (turn(p) + 2) % 4, gift(p));
        depots.put(d.id, d);
        d.looks();
        if (!gift(p)) held.subtract();
        placed(p);
        d.open(p);
    }

    void flag(Player p, ItemStack held, Block b) {
        if (p.getGameMode() == GameMode.ADVENTURE) return;
        Block at = free(b);
        put(new Flag(Railway.newId(), at.getWorld(), p.getUniqueId(), at.getX(), at.getY(), at.getZ(), turn(p), gift(p)));
        if (!gift(p)) held.subtract();
        placed(p);
        p.sendActionBar(Component.text("The track will end here and go on where you look. Now right-click the machine: Go to my flag", NamedTextColor.GOLD));
    }
    private void put(Flag f) {
        flags.put(f.id, f);
        Vector to = new Vector(Math.cos(f.h()), 0, Math.sin(f.h()));
        rail.looks.put("f" + f.id, List.of(Look.picture(f.at(), "flag", face(to), new Vector3f(4), 2.4f, 3.4f, 3)));
        flagTouch.computeIfAbsent(f.id, k -> new Touch(1, 3, p -> open(p, k))).put(f.at());
    }
    private void open(Player p, String id) {
        Flag f = flags.get(id);
        if (f == null) return;
        if (!rail.allowed(f.owner, p)) { Menus.say(p, "This flag belongs to " + Menus.name(f.owner), false); return; }
        rail.plugin.menus.show(p, "Goal Flag", "The track ends here and goes on " + WINDS[f.turn], List.of(), List.of(
            rail.plugin.menus.button(p, "Turn it", v -> { Flag n = flags.get(id); if (n == null || !rail.allowed(n.owner, p)) return; put(new Flag(id, n.world, n.owner, n.x, n.y, n.z, (n.turn + 1) % 4, n.free)); save(); open(p, id); }),
            rail.plugin.menus.button(p, "Pick up", v -> { Flag n = flags.get(id); if (n == null || !rail.allowed(n.owner, p)) return; drop(id); save(); if (!n.free) Items.FLAG.give(p, 1); Menus.say(p, "You picked up the flag", true); })));
    }
    private void drop(String id) { flags.remove(id); rail.looks.remove("f" + id); Touch t = flagTouch.remove(id); if (t != null) t.remove(); }

    @EventHandler(ignoreCancelled = true) public void onClick(PlayerInteractEntityEvent e) {
        if (!(e.getRightClicked() instanceof Interaction i)) return;
        Touch t = null;
        for (Machine m : all.values()) if (m.touch.is(i)) t = m.touch;
        for (Depot d : depots.values()) if (d.touch.is(i)) t = d.touch;
        for (Touch f : flagTouch.values()) if (f.is(i)) t = f;
        if (t == null) return;
        e.setCancelled(true);
        if (e.getHand() == EquipmentSlot.HAND) t.click.accept(e.getPlayer());
    }

    @EventHandler public void onClose(InventoryCloseEvent e) {
        if (e.getInventory().getHolder(false) instanceof Stock.Box b && e.getInventory().getViewers().size() <= 1) b.of.empty(b, e.getPlayer(), e.getPlayer().getLocation());
    }
}
