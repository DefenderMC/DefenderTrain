package smp.defender.train;

import io.papermc.paper.dialog.DialogResponseView;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.input.*;
import java.util.*;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.*;
import org.bukkit.block.*;
import org.bukkit.block.data.*;
import org.bukkit.block.data.type.Stairs;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.*;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import smp.defender.common.Look;

/** One building machine: a bridge builder, a boring machine, or a station plan while the station grows. */
final class Machine implements Work.Land, Unload.Of {
    enum What {
        BRIDGE("Bridge Builder", "bridge builder", 10, Items.BRIDGER), TUNNEL("Boring Machine", "boring machine", 18, Items.BORER), STATION("Station Plan", "station", 0, Items.PLAN);
        final String title, name;
        /** The part of the track where it stands, which trains can't use. */
        final double length;
        final Items item;
        What(String title, String name, double length, Items item) { this.title = title; this.name = name; this.length = length; this.item = item; }
        boolean drives() { return this != STATION; }
    }
    /** A stiff part of the machine. front and back are how far behind the edge it stands on the track, middle is where the model begins. */
    private record Part(String model, double front, double back, double middle) {}
    private static final List<Part> CRANE = List.of(new Part("bridger", 0, 9, 0)), DRILL = List.of(new Part("borer", 0, 11, 4), new Part("borer_wagon", 11.5, 17, 14));
    private static final int FAR = 2500, SHOWN = 1200;
    /** So much stone a machine keeps that should only keep ores, to close holes with it. */
    static final int SPARE = 192;

    private final Builders all;
    private final Railway rail;
    final What what;
    final String id;
    final World world;
    final UUID owner;
    /** Not paid for, so it is not given back. */
    final boolean free;
    /** The end of the track it stands on, and how steep that is. For a station it is the middle of the train. */
    Path.Spot start;
    double steep;
    Bridge.Look look = Bridge.Look.VIADUCT;
    /** What it was asked last: up or down, how much, how long. */
    Ways.Rise rise = Ways.Rise.LEVEL;
    int high = 20, far;
    /** Does the end hang in the air? Null when nobody could see it. */
    private Boolean hangs;
    final List<Ways.Step> steps = new ArrayList<>();
    /** 1 is right of the track. */
    int side = 1;
    boolean roof = true;
    /** Throws the plain stone away. */
    boolean onlyOres;
    /** Takes what is missing out of the project chest. */
    boolean fromChest;
    /** What is planned or being built, or null. */
    Work job;
    boolean runs;
    /** Started by somebody in creative, so it uses nothing up. */
    boolean gift;
    /** Slices that the coal in the fire still digs. */
    int burning;
    final Stock stock;
    final Touch touch;
    private final List<ItemDisplay> bodies = new ArrayList<>();
    private int shownAt = -1, saidAt, dugAt, seenTracks = -1;
    private boolean shownOn, saidFull;
    /** Stone it has put in before it had any. It takes it off what it digs next. */
    private int owed;
    private static final int OWED = 20_000;
    /** What it digs never takes the place for coal, lamps and track. */
    private static final int KEEP = 1000;
    /** A block it put where nothing was, and what it cost. Known until the track lies on it, so that it can be taken away again. */
    private record Built(int x, int y, int z, Material is, Material was, Material cost, boolean second) {}
    private final List<Built> built = new ArrayList<>();
    /** So many of them belong to slices that are done. */
    private int whole;
    /** The block it has just dug. */
    private long dug = Long.MIN_VALUE;
    /** The tree it looked at last. */
    private Set<Block> tree = Set.of();
    private List<Piece> near = List.of();
    /** The track it stands on. */
    private Piece behind;
    private Work nearOf;
    /** Who looks at the outline, until when. */
    private final Map<UUID, Integer> watching = new HashMap<>();

    Machine(Builders all, What what, String id, World world, UUID owner, boolean free, Path.Spot start, double steep) {
        this.all = all; rail = all.rail; this.what = what; this.id = id; this.world = world; this.owner = owner; this.free = free; this.start = start; this.steep = steep;
        stock = new Stock(what == What.TUNNEL ? Blocks::anything : Blocks::plain, all::changed);
        touch = new Touch(what.drives() ? 5 : 1.2f, what.drives() ? 4.5f : 1.4f, this::open);
    }

    Job track() { return job instanceof Job j ? j : null; }
    Path.Spot trackEnd() { Job j = track(); return j == null || j.laid == 0 ? start : j.laid >= j.length ? j.path.end : Path.snap(j.path.at(j.slices.s(j.laid))); }
    int next() { return job == null ? 0 : job.next; }

    /** s blocks after the start. Below zero it is still on the old track. */
    private Location at(double s) {
        Job j = track();
        if (j != null && s >= 0) return Piece.point(world, j.path, Math.min(s, j.path.length - 1e-6), 0, 0);
        return new Location(world, start.x() + Math.cos(start.h()) * s, start.y() + steep * s, start.z() + Math.sin(start.h()) * s);
    }
    private double edge() { Job j = track(); return j == null ? 0 : j.slices.s(Math.min(j.next, j.length)); }
    Location middle() {
        if (what.drives()) return at(edge() - 4.5);
        // Beside the platform, or on the edge of a bridge.
        boolean high = job instanceof Site s && s.high();
        double k = (high ? 4.5 : 8) * side;
        return new Location(world, start.x() - Math.sin(start.h()) * k, start.y() + (high ? 2 : 1), start.z() + Math.cos(start.h()) * k);
    }

    // ---- the land

    @Override public Work.Kind at(int x, int y, int z) {
        if (!world.isChunkLoaded(x >> 4, z >> 4)) return Work.Kind.FAR;
        if (y < world.getMinHeight() || y >= world.getMaxHeight()) return Work.Kind.SOLID;
        for (Piece p : near) if (p != behind && p.bed.covers(x, y, z)) return Work.Kind.TRACK;
        Block b = world.getBlockAt(x, y, z);
        if (rail.wires.hasWire(b)) return Work.Kind.TRACK;
        Piece of = rail.pieceAt(b);
        // The bed of the curve it stands on reaches a little over its end.
        if (of != null) return of == behind ? Work.Kind.FREE : Work.Kind.TRACK;
        return Builders.kind(b);
    }
    /** Only the tracks around the work, because this is asked for every block. */
    void around() {
        if (job == null || seenTracks == all.changes && nearOf == job) return;
        seenTracks = all.changes;
        nearOf = job;
        Chain.End<Piece> on = what.drives() ? rail.touches(world, trackEnd().turned()) : null;
        behind = on == null ? null : on.piece();
        double x0 = start.x(), x1 = x0, z0 = start.z(), z1 = z0;
        if (track() != null) for (Path.Piece k : track().path.pieces) { x0 = Math.min(x0, k.x()); x1 = Math.max(x1, k.x()); z0 = Math.min(z0, k.z()); z1 = Math.max(z1, k.z()); }
        if (track() != null) { Path.Spot e = track().path.end; x0 = Math.min(x0, e.x()); x1 = Math.max(x1, e.x()); z0 = Math.min(z0, e.z()); z1 = Math.max(z1, e.z()); }
        // A curve reaches further out than its ends.
        int m = track() == null ? 40 : track().path.pieces.stream().anyMatch(k -> k.turn() != 0) ? 110 : 10;
        int a = (int) x0 - m, b = (int) x1 + m, c = (int) z0 - m, d = (int) z1 + m;
        near = rail.pieces.values().stream().filter(p -> p.world.equals(world) && p.bed.near(a, b, c, d)).toList();
    }
    @Override public String name(int x, int y, int z) { return world.getBlockAt(x, y, z).getType().getKey().getKey().replace('_', ' '); }
    @Override public int bottom() { return world.getMinHeight(); }
    @Override public boolean natural(int x, int y, int z) { return Blocks.natural(world.getBlockAt(x, y, z).getType()); }
    @Override public boolean loose(int x, int y, int z) { return Blocks.loose(world.getBlockAt(x, y, z).getType()); }
    @Override public boolean liquid(int x, int y, int z) { Block b = world.getBlockAt(x, y, z); return b.isLiquid() || Builders.kind(b) == Work.Kind.WATER || b.getBlockData() instanceof Waterlogged w && w.isWaterlogged(); }
    @Override public boolean lit(int x, int y, int z) { return Blocks.light(world.getBlockAt(x, y, z).getType()); }

    private boolean isMain(Material m) { return Blocks.plain(m) && !Blocks.light(m); }
    /** Gets more out of the project chest, for a while. */
    private boolean fetch(Predicate<Material> p, int n) { Depot d = fromChest ? all.depot(this) : null; return d != null && d.take(stock, p, n) > 0; }
    private Material take(Map<Material, Integer> from, Predicate<Material> p) {
        Material m = Stock.first(from, p);
        if (m == null && from == stock.main && !gift) {
            // Lamps in the project chest are for light, never for walls.
            boolean light = what == What.BRIDGE;
            if (fetch(k -> p.test(k) && !(light && Blocks.light(k)), 256)) m = Stock.first(from, p);
        }
        if (m != null && !gift) { Stock.less(from, m, 1); all.changed(); }
        return m;
    }

    @Override public boolean put(Work.Op op) {
        Material m, cost = null;
        boolean second = false;
        switch (op.act()) {
            case LIGHT -> { m = take(stock.main, Blocks::light); if (m == null) m = take(stock.second, Blocks::light); if (m == null && gift) m = Material.SEA_LANTERN; }
            case FILL, FLOOR -> {
                m = take(stock.main, k -> Blocks.fromLand(k) && isMain(k));
                if (m == null) m = take(stock.main, this::isMain);
                cost = m;
                if (m == null && !gift) { if (owed >= OWED) return false; owed++; }
                m = Material.STONE;
            }
            case LAMP -> { m = take(stock.main, Blocks::light); if (m == null && fetch(Blocks::light, 8)) m = take(stock.main, Blocks::light); if (m == null && gift) m = Material.SEA_LANTERN; if (m == null) m = take(stock.main, this::isMain); }
            case SECOND, SLAB -> {
                m = take(stock.second, x -> true);
                if (m == null && gift) m = what == What.STATION ? Material.SMOOTH_QUARTZ : look == Bridge.Look.VIADUCT ? Material.BLUE_CONCRETE : Material.QUARTZ_BLOCK;
                if (m == null) m = take(stock.main, this::isMain); else second = true;
            }
            default -> { m = take(stock.main, this::isMain); if (m == null && what == What.BRIDGE) m = take(stock.main, Blocks::plain); if (m == null && gift) m = what == What.STATION ? Material.STONE_BRICKS : Material.QUARTZ_BLOCK; }
        }
        if (m == null) return false;
        BlockData data = (op.act() == Work.Act.SLAB ? Blocks.shape(m, "_SLAB") : op.act() == Work.Act.STAIRS ? Blocks.shape(m, "_STAIRS") : m).createBlockData();
        if (op.act() == Work.Act.RAIL) {
            Material r = Blocks.shape(m, "_WALL");
            if (r == m) r = Blocks.shape(m, "_FENCE");
            data = r.createBlockData();
            for (double h : new double[]{op.way(), op.way() + Math.PI}) {
                BlockFace f = List.of(BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST, BlockFace.NORTH).get(Route.quarters(h));
                if (data instanceof org.bukkit.block.data.type.Wall w) w.setHeight(f, org.bukkit.block.data.type.Wall.Height.LOW); else if (data instanceof MultipleFacing w) w.setFace(f, true);
            }
        }
        if (data instanceof Stairs s) s.setFacing(List.of(BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST, BlockFace.NORTH).get(Route.quarters(op.way())));
        Block b = world.getBlockAt(op.x(), op.y(), op.z()), up = b.getRelative(0, 1, 0);
        // The upper half of a tall plant would hang in the air.
        if (up.getBlockData() instanceof Bisected h && h.getHalf() == Bisected.Half.TOP && Builders.kind(up) == Work.Kind.PLANT) up.setType(Material.AIR, false);
        // Not what closes off water, and not where solid ground was.
        if (op.act() != Work.Act.FILL && (dug != b.getBlockKey() || what == What.STATION)) built.add(new Built(op.x(), op.y(), op.z(), data.getMaterial(), b.getType() == Material.WATER ? Material.WATER : Material.AIR, gift ? null : op.act() == Work.Act.FLOOR ? cost : m, second));
        b.setBlockData(data, false);
        count(1);
        if (Bukkit.getCurrentTick() - saidAt > 7) { saidAt = Bukkit.getCurrentTick(); world.playSound(b.getLocation(), m.createBlockData().getSoundGroup().getPlaceSound(), SoundCategory.BLOCKS, 0.7f, 0.9f); }
        return true;
    }
    @Override public void clear(int x, int y, int z) { count(1); world.getBlockAt(x, y, z).setType(Material.AIR, false); }
    @Override public boolean hasLight() { return gift || Stock.first(stock.main, Blocks::light) != null || Stock.first(stock.second, Blocks::light) != null || fetch(Blocks::light, 8); }

    @Override public String hard(int x, int y, int z) {
        String at = " at " + x + " " + y + " " + z;
        for (Depot d : all.depots.values()) if (d.world.equals(world) && d.x == x && d.z == z && y >= d.y && y < d.y + 3) return "The project chest is in the way" + at + ". Pick it up, then press GO ON";
        Block b = world.getBlockAt(x, y, z);
        Material m = b.getType();
        if (Blocks.natural(m)) return null;
        if (m == Material.BARRIER) return "A machine or a sign is in the way" + at + ". Take it away, then press GO ON";
        if (Blocks.never(m)) return "In the way" + at + ": " + name(x, y, z) + ". That can't be broken. End it here and go another way";
        if (Blocks.spawner(m)) return "In the way" + at + ": " + name(x, y, z) + ". Break it yourself, then press GO ON";
        if (b.getState(false) instanceof org.bukkit.inventory.InventoryHolder || b.getState(false) instanceof TileState t && !t.getPersistentDataContainer().isEmpty()) return "In the way" + at + ": " + name(x, y, z) + ". Things can be in it. Empty it and take it away, then press GO ON";
        return null;
    }

    private void store(Material out, int n) {
        if (out == null) return;
        if (owed > 0 && isMain(out)) { owed--; return; }
        if (onlyOres && !Blocks.ore(out) && !(Blocks.plain(out) && stock.count(this::isMain) < SPARE)) return;
        if (stock.room() < n + KEEP) {
            if (!saidFull) { saidFull = true; tell("The store of the " + what.name + " is full. It goes on and throws plain stone away", false); }
            Material less = Blocks.ore(out) ? Stock.first(stock.main, k -> Blocks.fromLand(k) && isMain(k) && stock.main.get(k) >= n) : null;
            if (less == null) return;
            Stock.less(stock.main, less, n);
        }
        // A bridge and a station are never made of what was in its way.
        Stock.add(what == What.TUNNEL ? stock.main : stock.found, out, n);
        all.changed();
    }
    private void crack(Block b) {
        if (Bukkit.getCurrentTick() - dugAt > 5) { dugAt = Bukkit.getCurrentTick(); world.playSound(b.getLocation(), b.getBlockData().getSoundGroup().getBreakSound(), SoundCategory.BLOCKS, 0.9f, 0.7f); }
    }
    @Override public void dig(int x, int y, int z) {
        Block b = world.getBlockAt(x, y, z);
        Material was = b.getType();
        dug = b.getBlockKey();
        crack(b);
        // A sign, a head or a banner keeps what is on it when it drops by itself.
        if (!Blocks.natural(was) && b.getState(false) instanceof TileState) { b.breakNaturally(); return; }
        Block half = half(b);
        if (Blocks.natural(was)) store(Blocks.drop(was), Blocks.drops(was)); else store(Blocks.built(was), 1);
        if (half != null) half.setType(Material.AIR, false);
        b.setType(Material.AIR, false);
        count(1);
    }
    private void count(int n) { rail.plugin.machines.changed(n); }
    /** The other half of a door. */
    private static Block half(Block b) {
        if (!(b.getBlockData() instanceof org.bukkit.block.data.type.Door d)) return null;
        Block o = b.getRelative(0, d.getHalf() == Bisected.Half.TOP ? -1 : 1, 0);
        return o.getType() == b.getType() ? o : null;
    }

    // ---- trees

    private static final int BIG_TREE = 400;
    private boolean known(int x, int z) { return world.isChunkLoaded(x >> 4, z >> 4); }
    private static boolean grown(Block b) { return b.getBlockData() instanceof org.bukkit.block.data.type.Leaves l && !l.isPersistent(); }
    /** Wood counts as a tree when leaves that grew by themselves hang on it. The wood of a house has none. */
    @Override public boolean tree(int x, int y, int z) {
        if (!known(x, z)) return false;
        Block b = world.getBlockAt(x, y, z);
        Material m = b.getType();
        if (!Blocks.log(m)) return false;
        if (tree.contains(b) || falling.containsKey(b)) return true;
        if (house.contains(b) && Bukkit.getCurrentTick() - houseAt < 100) return false;
        Set<Block> wood = new LinkedHashSet<>(List.of(b));
        Deque<Block> next = new ArrayDeque<>(wood);
        int leaves = 0;
        while (!next.isEmpty()) {
            Block k = next.poll();
            for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++) {
                if (!known(k.getX() + dx, k.getZ() + dz)) continue;
                Block o = k.getRelative(dx, dy, dz);
                if (Math.abs(dx) + Math.abs(dy) + Math.abs(dz) == 1 && leaves < 4 && grown(o)) leaves++;
                if (o.getType() == m && wood.add(o)) next.add(o);
            }
            if (wood.size() > BIG_TREE) { house(wood); return false; }
        }
        if (leaves < 4) { house(wood); return false; }
        tree = wood;
        return true;
    }
    private void house(Set<Block> wood) { house = wood; houseAt = Bukkit.getCurrentTick(); }
    @Override public void fell(int x, int y, int z) {
        Block now = world.getBlockAt(x, y, z);
        if (falling.containsKey(now)) { now.setType(Material.AIR, false); count(1); return; }
        if (!tree(x, y, z)) return;
        Set<Block> wood = tree;
        tree = Set.of();
        Block first = world.getBlockAt(x, y, z);
        crack(first);
        store(first.getType(), wood.size());
        // The rest goes in the next ticks. Until then the machine waits.
        for (Block b : wood) falling.put(b, 0);
        first.setType(Material.AIR, false);
        count(1);
        all.changed();
    }
    static final int FALLS = 40;
    /** What is left of a tree that it cut, and how far each block is away from the wood. 99 is snow or a vine on it. */
    private final Map<Block, Integer> falling = new LinkedHashMap<>();
    /** Wood that is no tree, so it does not have to be looked at again and again. */
    private Set<Block> house = Set.of();
    private int houseAt;
    /** Takes a part of the cut tree away. True while there is more. */
    boolean fall(int most) {
        for (int n = 0; n < most && !falling.isEmpty(); n++) {
            Map.Entry<Block, Integer> e = falling.entrySet().iterator().next();
            Block b = e.getKey();
            int far = e.getValue() + 1;
            // Its own leaves: each one is a step further away from the wood. The leaves of the next tree are not.
            if (far <= 7) for (int[] d : new int[][]{{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}}) {
                if (!known(b.getX() + d[0], b.getZ() + d[2])) continue;
                Block o = b.getRelative(d[0], d[1], d[2]);
                if (falling.containsKey(o)) continue;
                boolean leaf = grown(o) && ((org.bukkit.block.data.type.Leaves) o.getBlockData()).getDistance() == Math.min(far, 7);
                // Snow on it and vines on its side would hang in the air.
                if (leaf) falling.put(o, far); else if (d[1] == 1 && o.getType() == Material.SNOW || o.getType() == Material.VINE || o.getType() == Material.COCOA) falling.put(o, 99);
            }
            falling.remove(b);
            // Not what the machine has put there in the meantime.
            if (known(b.getX(), b.getZ()) && (Blocks.log(b.getType()) || grown(b) || Set.of(Material.SNOW, Material.VINE, Material.COCOA).contains(b.getType()))) { b.setType(Material.AIR, false); count(1); }
        }
        return !falling.isEmpty();
    }
    @Override public boolean burn() {
        if (gift) return true;
        if (burning <= 0) { Material m = take(stock.main, k -> Blocks.coal(k) > 0); if (m == null) return false; burning = 5 * Blocks.coal(m); }
        burning--;
        return true;
    }

    @Override public String lay(Path part) {
        Job j = track();
        int need = Route.cost(part);
        Depot d = fromChest ? all.depot(this) : null;
        if (!gift && stock.tracks < need && d != null) d.takeTracks(stock, need - stock.tracks);
        if (!gift && stock.tracks < need) return "No track left. The next part needs " + need;
        Chain.End<Piece> before = rail.touches(world, part.start.turned()), after = rail.touches(world, part.end);
        if (before == null) return "The track behind it is gone";
        if (after != null && !rail.allowed(after.piece().owner, owner)) return "The track in front belongs to " + Menus.name(after.piece().owner);
        if (after != null && Builders.steep(after) != 0) return "The track in front ends on a slope, so it does not fit";
        Piece p = new Piece(Railway.newId(), world, owner, part, gift ? 0 : need, false);
        Railway.Check c = rail.check(world, part, p.bed, p.plan, null);
        if (c.problem() != null) return c.problem();
        if (!gift) stock.tracks -= need;
        // The track lies on it now, so it stays.
        built.subList(0, Math.min(whole, built.size())).clear();
        whole = 0;
        // While the lines are made again it already stands at the new end.
        int was = j.laid;
        j.laid = j.next;
        rail.add(p);
        j.laid = was;
        world.playSound(at(edge()), Sound.BLOCK_ANVIL_USE, SoundCategory.BLOCKS, 0.4f, 1.2f);
        all.saveNow();
        return null;
    }

    // ---- how it looks

    void look(int now) {
        show();
        watching.entrySet().removeIf(e -> {
            Player p = Bukkit.getPlayer(e.getKey());
            if (p == null || job == null || runs || now > e.getValue()) return true;
            return false;
        });
    }
    /** The dots, a fifth of them every 2 ticks. */
    void dots(int part) { for (UUID id : watching.keySet()) { Player p = Bukkit.getPlayer(id); if (p != null && job != null && !runs && p.getWorld() == world) outline(p, part); } }
    boolean watched() { return !watching.isEmpty(); }
    void show() {
        Location m = middle();
        if (!world.isChunkLoaded(m.getBlockX() >> 4, m.getBlockZ() >> 4)) return;
        touch.put(m);
        if (what == What.STATION) { if (rail.looks.get("m" + id).isEmpty()) rail.looks.put("m" + id, List.of(Look.picture(m, "site", new Quaternionf(), new Vector3f(3), 1.5f, 1.6f, 2))); return; }
        List<Part> parts = what == What.TUNNEL ? DRILL : CRANE;
        // The wagon waits until there is a place for it.
        if (what == What.TUNNEL && behind() < 17) parts = DRILL.subList(0, 1);
        boolean there = bodies.size() == parts.size() && bodies.stream().allMatch(Entity::isValid), on = runs && !job.waits;
        if (there && shownAt == next() && shownOn == on) return;
        if (!there) { if (!m.getChunk().isEntitiesLoaded()) return; hideBody(); }
        for (int i = 0; i < parts.size(); i++) {
            Part k = parts.get(i);
            Location front = at(edge() - k.front), back = at(edge() - k.back), here = at(edge() - k.middle).add(0, Piece.RAIL, 0);
            Transformation t = new Transformation(new Vector3f(), Builders.face(front.toVector().subtract(back.toVector())), new Vector3f(6), new Quaternionf());
            String model = i == 0 && what == What.TUNNEL && on ? "borer_on" : k.model;
            if (there) { ItemDisplay d = bodies.get(i); d.teleport(here); d.setTransformation(t); if (shownOn != on) d.setItemStack(Look.item(model)); continue; }
            bodies.add(world.spawn(here, ItemDisplay.class, d -> {
                d.setPersistent(false);
                d.getPersistentDataContainer().set(Look.PART, PersistentDataType.BYTE, (byte) 1);
                d.setItemStack(Look.item(model));
                d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
                d.setViewRange(2);
                d.setTeleportDuration(10);
                d.setTransformation(t);
            }));
        }
        shownAt = next();
        shownOn = on;
    }
    /** How much track or new floor is behind its front. */
    private double behind() {
        Chain.End<Piece> on = rail.touches(world, trackEnd().turned());
        Line l = on == null ? null : rail.lineOf(on.piece());
        Job j = track();
        return (l == null ? 0 : l.length) + (j == null ? 0 : edge() - j.slices.s(j.laid));
    }
    private void hideBody() { bodies.forEach(Entity::remove); bodies.clear(); shownAt = -1; }
    void hide() { fall(Integer.MAX_VALUE); hideBody(); touch.remove(); if (what == What.STATION) rail.looks.remove("m" + id); }

    /** Dots where it will go: gold for a bridge, blue for a tunnel. */
    private void outline(Player p, int part) {
        Particle.DustOptions dust = new Particle.DustOptions(what == What.TUNNEL ? Color.fromRGB(60, 150, 255) : Color.fromRGB(248, 196, 60), 3f), red = new Particle.DustOptions(Color.fromRGB(230, 50, 40), 3f);
        if (job instanceof Site s) {
            int n = 0;
            for (Work.Op o : s.all()) if (n++ % 15 == part * 3) p.spawnParticle(Particle.DUST, o.x() + 0.5, o.y() + 1, o.z() + 0.5, 1, 0, 0, 0, 0, dust, true);
            return;
        }
        Path path = track().path;
        if (part == 0) Builders.arrow(p, start, -what.length, what.length + 2, 7, Color.fromRGB(248, 196, 60));
        double step = Math.max(2, path.length / 160);
        double[] sides = what == What.TUNNEL ? new double[]{-3.5, 3.5} : new double[]{-look.wide() - 0.5, look.wide() + 0.5}, ups = what == What.TUNNEL ? new double[]{0.2, 7} : new double[]{1};
        for (double s = part * step; s <= path.length; s += 5 * step) for (double side : sides) for (double up : ups) p.spawnParticle(Particle.DUST, Piece.point(world, path, Math.min(s, path.length - 1e-6), side, up), 1, 0, 0, 0, 0, dust, true);
        int each = Bridge.PILLARS * Math.max(1, (int) (path.length / 600));
        if (what == What.BRIDGE) for (int i = 9 + part * each; i < path.length; i += 5 * each) {
            Location l = Piece.point(world, path, i, 0, -4);
            if (!world.isChunkLoaded(l.getBlockX() >> 4, l.getBlockZ() >> 4)) continue;
            for (int n = 0; n < 30 && l.getY() > world.getMinHeight() && Builders.kind(l.getBlock()) != Work.Kind.SOLID; n++, l.subtract(0, 4, 0)) p.spawnParticle(Particle.DUST, l, 1, 0, 0, 0, 0, dust, true);
        }
        if (part != 0) return;
        Path.Spot e = path.end;
        for (int up = 0; up < 12; up += 2) p.spawnParticle(Particle.DUST, e.x(), e.y() + up, e.z(), 1, 0, 0, 0, 0, red, true);
    }

    // ---- work

    void step(int most) {
        if (!falling.isEmpty() || job == null || stock.isOpen() || someone(NEAR) == null) return;
        around();
        int was = job.next;
        boolean waited = job.waits;
        job.step(this, most);
        dug = Long.MIN_VALUE;
        if (job.next != was) whole = built.size();
        all.changed();
        if (job.next != was || job.waits != waited) show();
        if (job.stop != null) {
            runs = false;
            tell("The " + what.name + " stopped at " + job.next + " of " + job.length + ". " + job.stop, false);
            all.saveNow();
            show();
        } else if (job.done()) finish();
    }
    private void finish() {
        Player p = someone(NEAR);
        String text = what == What.STATION ? "The station is ready. Now put a station sign beside the track" : "The " + (what == What.TUNNEL ? "tunnel" : "bridge") + " is ready, " + Math.round(track().path.length) + " blocks long";
        runs = false;
        if (what == What.STATION) {
            built.clear();
            Location at = new Location(world, start.x(), start.y(), start.z());
            rail.wires.platform(at, at.clone().add(-Math.sin(start.h()) * side, 0, Math.cos(start.h()) * side));
        }
        settle();
        if (what.drives()) rail.reline();
        world.playSound(middle(), Sound.ENTITY_PLAYER_LEVELUP, SoundCategory.BLOCKS, 1, 1);
        tell(text, true);
        // A finished station needs no plan anymore.
        if (what == What.STATION) { done = true; if (p != null && stock.stacks() <= Unload.CARRY && !stock.isOpen()) { pickUp(p); return; } }
        int n = stock.stacks();
        Location m = middle();
        if (n > 0) for (Player q : world.getPlayers()) if (rail.allowed(owner, q) && q.getLocation().distanceSquared(m) < NEAR * NEAR) {
            Map<String, Runnable> c = new LinkedHashMap<>();
            c.put("Open its box", () -> { if (alive(q)) openBox(q); else Menus.say(q, "Go nearer to it first", false); });
            c.put("Pick up", () -> { if (alive(q)) pickUp(q); else Menus.say(q, "Go nearer to it first", false); });
            rail.plugin.menus.offer(q, "The " + what.name + " has " + n + (n == 1 ? " stack" : " stacks") + " inside:", c);
        }
    }
    /** Forgets the plan and stands at the end of what is laid. */
    void settleForTest() { tidy(); settle(); }
    void settle() {
        undo();
        Job j = track();
        if (j != null && j.laid > 0) {
            Path.Spot e = trackEnd();
            Path.Piece k = j.path.piece(j.slices.s(j.laid) - 1e-6);
            steep = j.laid >= j.length || k.last() == 0 ? 0 : k.first() + (k.last() - k.first()) * (j.slices.s(j.laid) - k.from()) / k.length();
            start = e;
        }
        job = null;
        runs = false;
        near = List.of();
        nearOf = null;
        shownAt = -1;
        all.saveNow();
        show();
    }
    /** Takes away what it built and what has no track on it yet. All of that goes back into its store. */
    private void undo() {
        for (int i = built.size() - 1; i >= 0; i--) {
            Built k = built.get(i);
            Block b = world.getBlockAt(k.x, k.y, k.z);
            if (b.getType() != k.is) continue;
            b.setType(k.was, false);
            if (k.cost != null) Stock.add(k.second ? stock.second : stock.main, k.cost, 1);
        }
        built.clear();
        whole = 0;
        if (job != null) { job.queue = null; job.next = track() == null ? 0 : track().laid; }
    }
    /** Before it is picked up: track up to where it is. When that does not work the new floor goes away again. */
    private void tidy() {
        Job j = track();
        if (j != null && j.next > j.laid && j.slices.node(j.next) == j.next) {
            Job e = j.ended();
            job = e;
            around();
            while (!e.done() && e.stop == null && !e.waits) e.before(this);
            if (!e.done()) { job = j; j.laid = e.laid; }
        }
        undo();
    }
    private Player someone(int far) { Location m = middle(); for (Player p : world.getPlayers()) if (rail.allowed(owner, p) && p.getLocation().distanceSquared(m) < far * far) return p; return null; }
    private void tell(String text, boolean good) { Location m = middle(); for (Player p : world.getPlayers()) if (rail.allowed(owner, p) && p.getLocation().distanceSquared(m) < 200 * 200) Menus.say(p, text, good); }

    // ---- turned the wrong way

    /** The other end of the track, when it can go there now. Only while nothing is built and only as far as can be seen. */
    Chain.End<Piece> back(Player p) {
        if (!what.drives() || runs || job != null && (job.next > 0 || track().laid > 0)) return null;
        Chain.End<Piece> e = all.other(this);
        return e == null || Math.hypot(e.spot().x() - start.x(), e.spot().z() - start.z()) > NEAR || all.problem(p, what, world, e) != null ? null : e;
    }
    boolean turnAround(Player p) {
        Chain.End<Piece> e = back(p);
        if (e == null) return false;
        job = null;
        near = List.of();
        behind = null;
        nearOf = null;
        hide();
        start = e.spot();
        steep = Builders.steep(e);
        rail.reline();
        all.saveNow();
        show();
        return true;
    }
    private void turnButton(Player p, List<ActionButton> b) { if (back(p) != null) b.add(button(p, "Turn around", () -> { if (turnAround(p)) open(p); else Menus.say(p, "It can't turn around here", false); })); }
    /** Left and right depend on where somebody stands, north and south don't. */
    private String sideName(int k) { return Builders.wind(start.h() + k * Math.PI / 2) + " side"; }

    // ---- the land at the end

    /** How high the track would lie on the ground there, looking down from a height. Null when the land is not there. */
    private Integer ground(Path.Spot e, int from) {
        int x = Bridge.floor(e.x() + Math.cos(e.h()) * 0.5), z = Bridge.floor(e.z() + Math.sin(e.h()) * 0.5);
        if (!known(x, z)) return null;
        for (int y = from; y >= world.getMinHeight(); y--) {
            Work.Kind k = at(x, y, z);
            if (k == Work.Kind.WATER || k == Work.Kind.TRACK || k == Work.Kind.SOLID && !tree(x, y, z)) return y + 1;
        }
        return null;
    }
    /** Is there neither ground nor a track within a few blocks? */
    private void lookAtEnd() {
        if (track() == null) return;
        Path.Spot e = track().path.end;
        Chain.End<Piece> t = rail.openEnd(world, e.x(), e.y(), e.z(), 3.5);
        if (t != null && !t.spot().equals(trackEnd())) { hangs = false; return; }
        int y = Bridge.floor(e.y());
        Integer g = ground(e, y - 1);
        int x = Bridge.floor(e.x() + Math.cos(e.h()) * 0.5), z = Bridge.floor(e.z() + Math.sin(e.h()) * 0.5);
        if (known(x, z)) hangs = g == null || y - g > 4 || at(x, g - 1, z) == Work.Kind.WATER;
    }
    /** Loads the land at the end of a way, then goes on. It does not stop the server. */
    private void withEnd(Player p, Path way, Runnable then) {
        int x = Bridge.floor(way.end.x() + Math.cos(way.end.h()) * 0.5), z = Bridge.floor(way.end.z() + Math.sin(way.end.h()) * 0.5);
        if (known(x, z)) { then.run(); return; }
        Menus.say(p, "Looking at the land there...", true);
        rail.withLand(world, Set.of(Chunk.getChunkKey(x >> 4, z >> 4)), () -> { if (p.isOnline() && alive(p) && job == null) then.run(); }, () -> { if (p.isOnline() && alive(p) && job == null) then.run(); });
    }
    /** Up and down again, or down to the ground: gets longer until the slope down fits and ends on the ground. */
    void toGround(Player p, int end, int length, int tries) {
        Bridge.Way w = Ways.rise(start, steep, rise, high, length, end, world.getMinHeight(), world.getMaxHeight());
        if (w.path() == null) { wrong(p, w.problem()); return; }
        withEnd(p, w.path(), () -> {
            int most = 0;
            for (Path.Piece k : w.path().pieces) most = Math.max(most, Bridge.floor(k.y() + 1e-6 - start.y()));
            Integer g = ground(w.path().end, Bridge.floor(start.y()) + most + 1);
            int here = g == null ? end : Math.min(most, g - Bridge.floor(start.y()));
            if (here == end || tries <= 0) plan(p, w.path()); else toGround(p, here, (int) Math.round(w.path().length), tries - 1);
        });
    }

    // ---- the windows. Everywhere the same order: what to do, one question at a time, START. The rest is under More.

    @Override public void open(Player p) {
        if (!rail.allowed(owner, p)) { Menus.say(p, "This " + what.name + " belongs to " + Menus.name(owner), false); return; }
        if (done) { if (stock.stacks() > Unload.CARRY) Unload.ask(p, this); else pickUp(p); return; }
        if (what == What.STATION && job == null) { job = new Site(start, side, roof, null, false); all.changed(); }
        if (runs) {
            Component t = line(state(), GREEN).append(line("Has " + has(), GRAY));
            if (someone(NEAR) == null) t = t.append(line("It waits until you are nearer", RED));
            else if (job.waits) t = t.append(line("It waits for the land. Go nearer to it", RED));
            show(p, what.title, t, button(p, "PAUSE", () -> { runs = false; all.saveNow(); show(); open(p); }), things(p));
        } else if (job != null) ready(p);
        else {
            List<ActionButton> b = new ArrayList<>(List.of(button(p, what == What.TUNNEL ? "Dig straight" : "Build straight", () -> { rise = Ways.Rise.LEVEL; howLong(p); }), button(p, "Go to my flag", () -> toFlag(p))));
            b.addAll(boxes(p));
            b.add(button(p, "More", () -> more(p)));
            int n = stock.stacks();
            show(p, what.title, n == 0 ? facing() : facing().append(line("Inside: " + n + (n == 1 ? " stack" : " stacks"), GRAY)), b.toArray(ActionButton[]::new));
        }
    }
    private static final NamedTextColor GOLD = NamedTextColor.GOLD, GREEN = NamedTextColor.GREEN, GRAY = NamedTextColor.GRAY, RED = NamedTextColor.RED;
    private static Component line(String t, NamedTextColor c) { return Component.text("").append(Component.text(t + "\n", c)); }
    private Component facing() {
        if (what == What.STATION) return line("Stands on the " + sideName(side) + " of the track", GOLD);
        Component t = line(Builders.heading(world, start), GOLD);
        return steep == 0 ? t : t.append(line("It stands on a slope that goes " + (steep > 0 ? "up" : "down"), GRAY));
    }
    private void show(Player p, String title, Component text, ActionButton... b) { rail.plugin.menus.show(p, title, text, List.of(), List.of(b)); }
    private String state() { return what == What.STATION ? 100 * job.next / job.length + " % is built" : job.next + " of " + job.length + " blocks are built"; }
    @Override public ActionButton button(Player p, String label, Runnable run) { return read(p, label, v -> run.run()); }
    private ActionButton read(Player p, String label, Consumer<DialogResponseView> run) { return rail.plugin.menus.button(p, label, v -> { if (alive(p)) run.accept(v); }); }
    private boolean alive(Player p) { return all.all.get(id) == this && rail.allowed(owner, p) && p.getWorld() == world && p.getLocation().distanceSquared(middle()) < NEAR * NEAR; }
    private static final int NEAR = Builders.NEAR;
    /** One name for putting in and taking out, everywhere the same. */
    private ActionButton things(Player p) { return button(p, "Open its box", () -> stock.open(p, false, what.title)); }
    private ActionButton cleared(Player p) { return button(p, "What it cleared away", () -> stock.open(p, 2, "What it cleared away")); }
    @Override public List<ActionButton> boxes(Player p) {
        List<ActionButton> b = new ArrayList<>();
        if (!stock.main.isEmpty() || stock.tracks > 0) b.add(things(p));
        if (!stock.second.isEmpty()) b.add(second(p));
        if (!stock.found.isEmpty()) b.add(cleared(p));
        return b;
    }
    private void openBox(Player p) { stock.open(p, !stock.main.isEmpty() || stock.tracks > 0 ? 0 : !stock.second.isEmpty() ? 1 : 2, what.title); }
    private ActionButton second(Player p) { return button(p, what == What.STATION ? "Blocks for edge, roof" : "Blocks for the stripe", () -> stock.open(p, true, what == What.STATION ? "Edge, roof and benches" : "Blocks for the stripe")); }
    @Override public Stock stock() { return stock; }
    @Override public Railway rail() { return rail; }
    @Override public World world() { return world; }
    @Override public String title() { return what.title; }
    @Override public Map<Material, Integer> dug() { return what == What.TUNNEL ? stock.main : stock.found; }
    @Override public void saved() { all.saveNow(); }
    /** Behind it, along both sides of the track. */
    @Override public List<Location> places() {
        Chain.End<Piece> on = what.drives() ? rail.touches(world, trackEnd().turned()) : null;
        Line l = on == null ? null : rail.lineOf(on.piece());
        if (l == null) return Unload.around(middle(), 1, 8);
        Path.Spot e = trackEnd();
        boolean last = Math.hypot(l.path.end.x() - e.x(), l.path.end.z() - e.z()) < 0.1;
        List<Location> all = new ArrayList<>();
        for (int d = 2; d < Math.min(80, l.length - 1); d++) for (int side : new int[]{3, -3, 4, -4, 5, -5, 6, -6}) for (int up : new int[]{0, 1, -1}) all.add(l.point(last ? l.length - d - 0.5 : d + 0.5, side, up + 0.01));
        return all;
    }
    private static int number(DialogResponseView v, String name, int was, int low, int most) { Float f = v.getFloat(name); return Math.clamp(f == null ? was : Math.round(f), low, most); }

    private void howLong(Player p) {
        List<ActionButton> b = new ArrayList<>();
        for (int n : new int[]{50, 100, 200, 400}) b.add(button(p, n + " blocks", () -> long_(p, n)));
        b.add(button(p, "Other", () -> slider(p, "How long?", "Blocks", Math.max(1, far), FAR, n -> long_(p, n), () -> howLong(p))));
        b.add(button(p, "Back", () -> open(p)));
        show(p, "How long?", facing(), b.toArray(ActionButton[]::new));
    }
    private void long_(Player p, int n) { if (job != null) return; far = n; all.changed(); if (what == What.BRIDGE) howHigh(p); else straight(p); }
    /** A bridge is asked this after its length, a tunnel only under More. */
    private void howHigh(Player p) {
        List<ActionButton> b = new ArrayList<>();
        for (Ways.Rise r : Ways.Rise.values()) {
            // On a slope it can only go on that way.
            if (steep > 0 && r == Ways.Rise.DOWN || steep < 0 && (r == Ways.Rise.UP || r == Ways.Rise.OVER)) continue;
            b.add(button(p, r.name, () -> { rise = r; all.changed(); if (r != Ways.Rise.LEVEL) howMuch(p); else if (what == What.BRIDGE) straight(p); else howLong(p); }));
        }
        b.add(button(p, "Back", () -> { if (what == What.BRIDGE) howLong(p); else more(p); }));
        show(p, "Up or down?", facing().append(line("Level stays at the height of the track, height " + Bridge.floor(start.y()), GRAY)), b.toArray(ActionButton[]::new));
    }
    private void howMuch(Player p) {
        String title = rise == Ways.Rise.DOWN ? "How far down?" : "How high?";
        List<ActionButton> b = new ArrayList<>();
        for (int n : new int[]{10, 20, 50, 100}) b.add(button(p, n + " blocks", () -> much(p, n)));
        b.add(button(p, "Other", () -> slider(p, title, "Blocks", high, 250, n -> much(p, n), () -> howMuch(p))));
        b.add(button(p, "Back", () -> howHigh(p)));
        show(p, title, facing().append(line(rise.name + ". 10 blocks need " + Bridge.slopeNeeds(10, 0) + " blocks of track, 50 need " + Bridge.slopeNeeds(50, 0), GRAY)), b.toArray(ActionButton[]::new));
    }
    private void much(Player p, int n) { if (job != null) return; high = n; all.changed(); if (what == What.BRIDGE) straight(p); else howLong(p); }
    private void slider(Player p, String title, String name, int now, int most, java.util.function.IntConsumer then, Runnable back) {
        rail.plugin.menus.show(p, title, facing(), List.of(DialogInput.numberRange("n", Component.text(name), 1, most).step(1f).initial((float) Math.clamp(now, 1, most)).width(310).build()),
            List.of(read(p, "OK", v -> then.accept(number(v, "n", now, 1, most))), button(p, "Back", back)));
    }

    void straight(Player p) {
        if (job != null) return;
        if (rise == Ways.Rise.OVER) { toGround(p, 0, far, 6); return; }
        Bridge.Way w = Ways.rise(start, steep, rise, high, far, null, world.getMinHeight(), world.getMaxHeight());
        if (w.path() == null) wrong(p, w.problem()); else withEnd(p, w.path(), () -> plan(p, w.path()));
    }
    private void wrong(Player p, String why) { show(p, "That does not work", line(why, RED), button(p, "Back", () -> open(p))); }

    private void toFlag(Player p) {
        Builders.Flag f = all.flag(this);
        Bridge.Way w = f == null ? null : Ways.toFlag(start, steep, f.x(), f.y(), f.z(), f.h(), world.getMinHeight(), world.getMaxHeight());
        if (w != null && w.path() != null) { withEnd(p, w.path(), () -> plan(p, w.path())); return; }
        List<ActionButton> b = new ArrayList<>(List.of(button(p, "Try again", () -> toFlag(p))));
        turnButton(p, b);
        b.add(button(p, "Back", () -> open(p)));
        show(p, "Go to my flag", facing().append(line(f == null ? "There is no goal flag of you or your friends in this world. Put one where the track should come out, and look where it should go on" : "The flag is at " + f.x() + " " + f.y() + " " + f.z(), GRAY)).append(line(w == null ? "" : w.problem(), RED)), b.toArray(ActionButton[]::new));
    }

    /** Parts picked one after the other. */
    private void hand(Player p, String problem) {
        Bridge.Way w = steps.isEmpty() ? null : Ways.byHand(start, steep, steps, world.getMinHeight(), world.getMaxHeight());
        Component t = facing();
        for (int i = 0; i < steps.size(); i++) t = t.append(line(i + 1 + ". " + steps.get(i).kind().name + ", " + steps.get(i).n() + " " + steps.get(i).kind().unit, NamedTextColor.WHITE));
        if (w == null) t = t.append(line("Add the parts one after the other. A curve is a quarter turn, 30 to 100 wide", GRAY));
        else if (w.path() != null) t = t.append(line(Ways.tell(w.path()), GOLD));
        if (problem != null || w != null && w.path() == null) t = t.append(line(problem != null ? problem : w.problem(), RED));
        List<ActionButton> b = new ArrayList<>();
        b.add(read(p, "Add it", v -> {
            Ways.Kind k = Ways.Kind.STRAIGHT;
            for (Ways.Kind o : Ways.Kind.values()) if (o.name().equals(v.getText("kind"))) k = o;
            int n = number(v, "n", 50, 1, 500);
            if (steps.size() >= 12) { hand(p, "12 parts are the most"); return; }
            if (k == Ways.Kind.RIGHT || k == Ways.Kind.LEFT) n = Math.clamp(n, Ways.TIGHT, Ways.WIDE);
            if (k == Ways.Kind.UP || k == Ways.Kind.DOWN) n = Math.min(n, 250);
            steps.add(new Ways.Step(k, n));
            all.changed();
            hand(p, null);
        }));
        if (!steps.isEmpty()) b.add(button(p, "Take the last one away", () -> { if (!steps.isEmpty()) steps.removeLast(); all.changed(); hand(p, null); }));
        if (w != null && w.path() != null) b.add(button(p, "Show it", () -> { if (job == null) withEnd(p, w.path(), () -> plan(p, w.path())); }));
        b.add(button(p, "Back", () -> more(p)));
        rail.plugin.menus.show(p, "With curves", t, List.of(
            DialogInput.singleOption("kind", Component.text("Part"), Arrays.stream(Ways.Kind.values()).map(k -> SingleOptionDialogInput.OptionEntry.create(k.name(), Component.text(k.name), k == Ways.Kind.STRAIGHT)).toList()).width(300).build(),
            DialogInput.numberRange("n", Component.text("How long, how wide, or how high"), 1, 500).step(1f).initial(50f).width(310).build()), b);
    }

    private void plan(Player p, Path path) {
        if (job != null) return;
        job = new Job(path, what == What.BRIDGE ? look : null, 0, 0);
        all.changed();
        ready(p);
    }
    boolean begun() { return job != null && (job.next > 0 || track() != null && track().laid > 0); }

    /** What will happen, what it needs, and START. */
    private void ready(Player p) {
        around();
        lookAtEnd();
        watching.put(p.getUniqueId(), Bukkit.getCurrentTick() + SHOWN);
        String blocked = job.inTheWay(this);
        if (job.stop != null) blocked = job.stop;
        boolean begun = begun();
        Work.Need n = job.need(this);
        Component t = track() == null || begun ? facing() : line(Builders.heading(world, start), GOLD).append(line(Ways.tell(track().path), GOLD));
        if (begun) t = t.append(line(state(), GREEN));
        t = t.append(line(p.getGameMode() == GameMode.CREATIVE ? "You are in creative, so it needs nothing" : needs(n), GRAY));
        if (blocked != null) t = t.append(line(blocked, RED));
        boolean air = Boolean.TRUE.equals(hangs) && track() != null;
        if (air) t = t.append(line((what == What.BRIDGE ? "The bridge" : "The track") + " ends IN THE AIR at height " + Bridge.floor(track().path.end.y()), RED));
        if (!job.takes.isEmpty()) t = t.append(line("It goes through " + String.join(", ", job.takes) + " at " + job.takesAt, NamedTextColor.YELLOW));
        if (job.gap >= 20 && track() != null) { Location g = at(track().slices.s(job.gapAt)); t = t.append(line("No ground for " + job.gap + " blocks at " + g.getBlockX() + " " + g.getBlockY() + " " + g.getBlockZ() + ". It lays a floor there, a bridge looks better", NamedTextColor.YELLOW)); }
        if (what == What.TUNNEL && (job.length - job.next) * 49L > stock.room() - KEEP) t = t.append(line("Its store gets full on the way. Then it throws plain stone away. More: Keep only ores", NamedTextColor.YELLOW));
        if (track() != null) t = t.append(line("Close this to see the dots where it goes", GRAY));
        List<ActionButton> b = new ArrayList<>();
        b.add(button(p, begun ? "GO ON" : what == What.STATION ? "BUILD IT" : "START", () -> start(p)));
        b.add(things(p));
        if (air && !begun && track().path.pieces.stream().allMatch(k -> k.turn() == 0)) b.add(button(p, "Come down to the ground", () -> down(p)));
        if (what == What.STATION && !begun) b.add(button(p, "Other side", () -> { if (runs || begun()) return; side = -side; again(p); }));
        if (what != What.STATION && !begun) b.add(button(p, "Change", () -> { if (runs || begun()) return; settle(); rail.reline(); open(p); }));
        b.add(button(p, "More", () -> more(p)));
        show(p, begun || what == What.STATION ? what.title : "Ready?", t, b.toArray(ActionButton[]::new));
    }
    /** The plan of a station once more, on the other side or without a roof. */
    private void again(Player p) { hide(); job = new Site(start, side, roof, null, false); all.changed(); show(); open(p); }
    /** The same way, but at its end it comes down. */
    void down(Player p) {
        if (runs || begun() || track() == null) return;
        Path was = track().path;
        // Whatever made this way, it is straight: first its height, then down.
        int most = 0, low = 0;
        for (Path.Piece k : was.pieces) { most = Math.max(most, Bridge.floor(k.y() + k.rise() + 1e-6 - start.y())); low = Math.min(low, Bridge.floor(k.y() + k.rise() + 1e-6 - start.y())); }
        if (most > 0) { rise = steep < 0 ? Ways.Rise.LEVEL : Ways.Rise.UP; high = most; } else if (low < 0) { rise = Ways.Rise.DOWN; high = -low; } else rise = Ways.Rise.LEVEL;
        int length = (int) Math.round(was.length);
        settle();
        toGround(p, Math.min(0, low), length, 6);
    }

    private int coal() { int n = 0; for (Map.Entry<Material, Integer> e : stock.main.entrySet()) n += Blocks.coal(e.getKey()) * e.getValue(); return n; }
    private int lamps() { return stock.count(Blocks::light) + (what == What.BRIDGE ? 0 : stock.second.entrySet().stream().filter(e -> Blocks.light(e.getKey())).mapToInt(Map.Entry::getValue).sum()); }
    private String needs(Work.Need n) {
        List<String> t = new ArrayList<>();
        int second = Stock.count(stock.second);
        boolean light = what == What.BRIDGE && look == Bridge.Look.LIGHT;
        if (n.main() > 0) t.add((n.main() + (light ? n.second() : 0)) + " blocks (has " + stock.count(this::isMain) + ")");
        if (n.second() > 0 && !light) t.add(n.second() + (what == What.STATION ? " for edge and roof" : " for the stripe") + " (has " + second + ")");
        if (n.coal() > 0) t.add(Math.max(0, n.coal() - burning / 5) + " coal (has " + coal() + ")");
        if (n.track() > 0) t.add(n.track() + " track (has " + stock.tracks + ")");
        if (n.lights() > 0) t.add(n.lights() + " lamps if you want light (has " + lamps() + ")");
        String far = fromChest ? all.depot(this) == null ? ". There is no project chest" : ". The rest comes out of the project chest" : "";
        return t.isEmpty() ? "Needs nothing more" : "Needs " + (n.sure() ? "" : "about ") + String.join(", ", t) + far;
    }
    private String has() {
        return switch (what) {
            case BRIDGE -> stock.count(this::isMain) + " blocks, " + stock.tracks + " track, " + lamps() + " lamps";
            case STATION -> (stock.count(this::isMain) + Stock.count(stock.second)) + " blocks, " + lamps() + " lamps";
            case TUNNEL -> coal() + " coal, " + stock.tracks + " track, " + lamps() + " lamps";
        };
    }

    /** Everything that most people never need. */
    private void more(Player p) {
        if (runs) { open(p); return; }
        boolean begun = begun(), plan = track() != null;
        List<ActionButton> b = new ArrayList<>();
        if (what.drives() && !begun) {
            turnButton(p, b);
            if (!plan) {
                if (what == What.TUNNEL) b.add(button(p, "Up or down", () -> howHigh(p)));
                b.add(button(p, "With curves", () -> hand(p, null)));
                if (what == What.BRIDGE) b.add(button(p, look.name, () -> { look = look == Bridge.Look.LIGHT ? Bridge.Look.VIADUCT : Bridge.Look.LIGHT; all.changed(); more(p); }));
            }
        }
        if (what == What.STATION && !begun) b.add(button(p, "Roof: " + (roof ? "ON" : "OFF"), () -> { if (runs || begun()) return; roof = !roof; again(p); }));
        b.add(button(p, "Project chest: " + (fromChest ? "ON" : "OFF"), () -> { fromChest = !fromChest; all.changed(); more(p); }));
        if (what == What.TUNNEL) b.add(button(p, onlyOres ? "Keep: only ores" : "Keep: everything", () -> { onlyOres = !onlyOres; all.changed(); more(p); }));
        b.add(things(p));
        if (what == What.STATION || what == What.BRIDGE && look == Bridge.Look.VIADUCT || !stock.second.isEmpty()) b.add(second(p));
        if (!stock.found.isEmpty()) b.add(cleared(p));
        if (begun && plan) b.add(button(p, "End it here", () -> { if (runs || track() == null) return; if (track().ended() != null) { end(p); return; } settle(); rail.reline(); open(p); }));
        b.add(button(p, "Pick up", () -> pickUp(p)));
        b.add(button(p, "Back", () -> open(p)));
        show(p, "More", facing(), b.toArray(ActionButton[]::new));
    }

    /** Lays the last track up to where it is, and that is the end. */
    void end(Player p) {
        Job was = track();
        job = was.ended();
        start(p);
        // Nothing to lay it with, so the plan stays as it was.
        if (!runs) job = was;
    }

    /** Asked once, before it digs for the first time. */
    private void keep(Player p) {
        int n = (job.length - job.next) * 49 / 64;
        show(p, "What should it keep?", line("This tunnel gives up to " + n + " stacks, most of it stone and dirt", GOLD).append(line("Only ores: the rest is thrown away, except some stone for its floor. You can change it under More", GRAY)),
            button(p, "Only ores", () -> { asked = true; onlyOres = true; all.changed(); start(p); }), button(p, "Everything", () -> { asked = true; onlyOres = false; all.changed(); start(p); }), button(p, "Back", () -> open(p)));
    }
    /** Has it been asked what to keep? */
    boolean asked;
    /** A finished station whose plan still has too much in it. */
    private boolean done;

    void start(Player p) {
        if (job == null || runs) return;
        if (what.drives() && rail.touches(world, trackEnd().turned()) == null) { Menus.say(p, "The track behind the machine is gone. Pick it up and place it again", false); return; }
        if (what == What.STATION && !stationFits()) { Menus.say(p, "The straight track for this station is gone. Pick the plan up", false); return; }
        gift = p.getGameMode() == GameMode.CREATIVE;
        if (!gift && !(fromChest && all.depot(this) != null) && stock.all() == 0) { Menus.say(p, what == What.TUNNEL ? "Put coal and track in first" : what == What.BRIDGE ? "Put blocks and track in first" : "Put blocks in first", false); return; }
        if (what == What.TUNNEL && !asked && !begun() && !onlyOres) { keep(p); return; }
        job.stop = null;
        runs = true;
        saidFull = false;
        watching.clear();
        all.saveNow();
        Menus.say(p, "The " + what.name + (what == What.STATION ? " grows" : " works") + ". Stay within " + NEAR + " blocks", true);
        show();
    }
    private boolean stationFits() {
        for (Line l : rail.lines) if (l.world.equals(world)) { double[] n = l.nearest(new Location(world, start.x(), start.y(), start.z()), 0.8); if (n != null && !Double.isNaN(l.path.parking(n[0], Shape.HALF, 1))) return true; }
        return false;
    }

    @Override public void pickUp(Player p) {
        if (runs) { Menus.say(p, "Pause it first", false); return; }
        if (stock.isOpen()) { Menus.say(p, "Somebody has its box open", false); return; }
        if (stock.stacks() > Unload.CARRY) { Unload.ask(p, this); return; }
        tidy();
        List<ItemStack> back = stock.pack(Integer.MAX_VALUE);
        settle();
        all.all.remove(id);
        hide();
        if (what.drives()) rail.reline();
        all.save();
        if (!free) what.item.give(p, 1);
        for (ItemStack i : back) Stock.give(p, i, middle());
        Menus.say(p, what == What.STATION ? "You have the station plan back" + (free ? ", but it was free" : "") : free ? "The " + what.name + " is gone. It was free, so you get nothing back" : "You picked up the " + what.name, true);
    }

    // ---- file

    void write(ConfigurationSection c) {
        c.set("what", what.name()); c.set("world", world.getName()); c.set("owner", owner.toString()); if (free) c.set("free", true);
        c.set("start", new Path(start).text()); c.set("steep", steep); c.set("look", look.name()); c.set("high", high); c.set("far", far); c.set("rise", rise.name());
        if (!steps.isEmpty()) c.set("steps", steps.stream().map(Ways.Step::text).toList());
        if (onlyOres) c.set("ores", true);
        if (asked) c.set("asked", true);
        if (done) c.set("done", true);
        if (fromChest) c.set("chest", true);
        if (burning > 0) c.set("burning", burning);
        if (what == What.STATION) { c.set("side", side); c.set("roof", roof); if (job instanceof Site k && k.air() != null) { c.set("air", k.air()); c.set("cleared", k.cleared()); } }
        if (job != null) c.set("built", job.next);
        if (owed > 0) c.set("owed", owed);
        if (!built.isEmpty()) c.set("open", String.join(";", built.stream().map(k -> k.x + " " + k.y + " " + k.z + " " + k.is + " " + k.was + " " + (k.cost == null ? "-" : k.cost) + " " + k.second).toList()));
        if (track() != null) { c.set("path", track().path.text()); c.set("laid", track().laid); }
        stock.write(c);
    }
    static Machine read(Builders all, String id, World w, ConfigurationSection c) {
        // Up to 0.9.0 there were only bridge builders.
        Machine m = new Machine(all, What.valueOf(c.getString("what", "BRIDGE")), id, w, UUID.fromString(c.getString("owner")), c.getBoolean("free"), Path.read(c.getString("start")).start, c.getDouble("steep"));
        m.asked = c.getBoolean("asked");
        m.done = c.getBoolean("done");
        m.look = Bridge.Look.valueOf(c.getString("look", "VIADUCT"));
        m.high = c.getInt("high"); m.far = c.getInt("far"); m.onlyOres = c.getBoolean("ores"); m.fromChest = c.getBoolean("chest"); m.burning = c.getInt("burning"); m.side = c.getInt("side", 1); m.roof = c.getBoolean("roof", true);
        for (Ways.Rise k : Ways.Rise.values()) if (k.name().equals(c.getString("rise"))) m.rise = k;
        for (String s : c.getStringList("steps")) m.steps.add(Ways.Step.read(s));
        // From the last track on it looks at every block again, because after a crash some can be missing. It waits for GO ON.
        if (c.contains("path")) m.job = new Job(Path.read(c.getString("path")), m.what == What.BRIDGE ? m.look : null, c.getInt("laid"), c.getInt("laid"));
        else if (m.what == What.STATION && c.contains("built")) m.job = new Site(m.start, m.side, m.roof, c.getString("air"), c.getBoolean("cleared"));
        m.owed = c.getInt("owed");
        for (String s : c.getString("open", "").split(";")) if (!s.isEmpty()) { String[] k = s.split(" "); m.built.add(new Built(Integer.parseInt(k[0]), Integer.parseInt(k[1]), Integer.parseInt(k[2]), Material.getMaterial(k[3]), Material.getMaterial(k[4]), Material.getMaterial(k[5]), Boolean.parseBoolean(k[6]))); }
        m.whole = m.built.size();
        if (m.job != null && m.job.next > m.job.length) m.job.next = m.job.length;
        m.stock.read(c);
        return m;
    }
}
