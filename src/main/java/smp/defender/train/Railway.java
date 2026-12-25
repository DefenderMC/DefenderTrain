package smp.defender.train;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import org.bukkit.*;
import org.bukkit.block.*;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.joml.Vector3f;
import smp.defender.common.Look;

/** All tracks, stations and trains, who may change them, and the file they are saved in. */
final class Railway {
    /** The owner of what was built with commands. */
    static final UUID SERVER = new UUID(0, 0);
    /** What is wrong with a new track, or null. The red blocks are in its way. */
    record Check(String problem, List<Block> red) {}

    final DefenderTrain plugin;
    final Map<String, Piece> pieces = new LinkedHashMap<>();
    final Map<String, Station> stations = new LinkedHashMap<>();
    final List<Train> trains = new ArrayList<>();
    final List<Line> lines = new ArrayList<>();
    /** Everywhere a train has stood with walls since the server last closed normally. */
    final List<Spot> spots = new ArrayList<>();
    /** Station signs that were picked up since then. true when their blocks are gone for sure. */
    private final Map<String, Boolean> gone = new LinkedHashMap<>();
    private final Map<UUID, Set<UUID>> friends = new HashMap<>();
    /** People whose trains only they and their friends may drive. */
    private final Set<UUID> closed = new HashSet<>();
    final Look.Group looks = new Look.Group();
    final Wires wires = new Wires(this, looks);
    /** The machines of the power stations, as long as DefenderPower has not taken them. */
    private final Map<String, ConfigurationSection> machines = new LinkedHashMap<>();
    private Chain.Ends<Piece> ends = new Chain.Ends<>();
    private final Map<World, Map<Bed.Pos, Piece>> cells = new HashMap<>();
    /** Land that was not looked at since the start. After a crash blocks may be missing there. */
    private final Map<Piece, Set<Long>> unseen = new HashMap<>();
    private final Set<Station> unseenStations = new HashSet<>();
    /** Walls left by a crash are gone, so the trains may come. */
    boolean ready;

    Railway(DefenderTrain plugin) { this.plugin = plugin; }

    // ---- file

    private File file() { return new File(plugin.getDataFolder(), "track.yml"); }

    void load() throws IOException, InvalidConfigurationException {
        if (!file().exists()) { ready = true; return; }
        YamlConfiguration c = new YamlConfiguration();
        c.load(file());
        plugin.top = Math.clamp(c.getDouble("top", 30), 1, 30);
        plugin.smooth = Math.clamp(c.getInt("smooth", 2), 1, 10);
        plugin.batteryPulls = c.getBoolean("battery-pulls", true);
        plugin.crawl = Math.clamp(c.getDouble("crawl", Numbers.CRAWL), 5, 60);
        plugin.allNeedPower = c.getBoolean("all-need-power");
        plugin.most = Math.clamp(c.getInt("most-trains", 3), 1, 50);
        if (c.getInt("version", 1) < 2) old(c);
        else {
            for (String id : keys(c, "pieces")) { Piece p = Piece.read(id, c.getConfigurationSection("pieces." + id)); if (p != null) pieces.put(id, p); else lost("a track"); }
            for (String id : keys(c, "stations")) { Station s = Station.read(id, c.getConfigurationSection("stations." + id)); if (s != null) stations.put(id, s); else lost("a station"); }
            for (String id : keys(c, "trains")) {
                ConfigurationSection t = c.getConfigurationSection("trains." + id);
                Piece p = pieces.get(t.getString("piece", ""));
                if (p != null) trains.add(new Train(this, UUID.fromString(t.getString("owner")), new Train.Place(p, t.getDouble("at"), t.getBoolean("forward")), t.getInt("parts"), t.getInt("paid"))); else { lost("a train"); continue; }
                trains.getLast().electric = t.getBoolean("electric");
            }
            for (String s : c.getStringList("spots")) { Spot spot = Spot.read(s); if (spot != null) spots.add(spot); }
            for (String s : c.getStringList("gone")) gone.put(s, false);
            for (String who : keys(c, "friends")) { Set<UUID> all = new LinkedHashSet<>(); for (String f : c.getStringList("friends." + who)) all.add(UUID.fromString(f)); friends.put(UUID.fromString(who), all); }
            for (String who : c.getStringList("closed")) closed.add(UUID.fromString(who));
            reline();
            for (String name : List.of("machines", "machines-gone")) if (!keys(c, name).isEmpty()) machines.put(name, c.getConfigurationSection(name));
        }
        for (Piece p : pieces.values()) { wires.show(p); looks.put("p" + p.id, p.looks()); unseen.put(p, new HashSet<>(p.chunks())); }
        for (Station s : stations.values()) { looks.put("s" + s.id, s.looks()); unseenStations.add(s); }
        wires.lookAll();
        clearSpots();
    }

    static Set<String> keys(ConfigurationSection c, String name) { return c.isConfigurationSection(name) ? c.getConfigurationSection(name).getKeys(false) : Set.of(); }
    void lost(String what) { plugin.getLogger().warning("Could not read " + what + ", because its world or its track is missing"); }

    /** Up to version 0.3.1 there was one track and one train. */
    private void old(YamlConfiguration c) throws IOException {
        Files.copy(file().toPath(), new File(plugin.getDataFolder(), "track-old.yml").toPath(), StandardCopyOption.REPLACE_EXISTING);
        ConfigurationSection t = c.getConfigurationSection("track");
        World w = t == null ? null : Bukkit.getWorld(t.getString("world", ""));
        if (w == null) return;
        double h = switch (BlockFace.valueOf(t.getString("way"))) { case SOUTH -> Math.PI / 2; case WEST -> Math.PI; case NORTH -> -Math.PI / 2; default -> 0; };
        Path.Spot start = Route.node(t.getInt("x") + 0.5, t.getInt("z") + 0.5, t.getInt("y"), h);
        boolean demo = t.getBoolean("demo");
        Piece p = new Piece(newId(), w, SERVER, demo ? Path.demo(start) : new Path(start).straight(t.getInt("length")), 0, demo);
        pieces.put(p.id, p);
        if (c.contains("car.at") && p.path.length >= Shape.LONG) trains.add(new Train(this, SERVER, new Train.Place(p, Math.clamp(c.getDouble("car.at"), Shape.HALF, p.path.length - Shape.HALF), true), Train.READY, 0));
        reline();
        for (String s : c.getStringList("spots")) {
            String[] n = s.split(" ");
            if (!n[0].equals("train")) continue;
            Spot spot = Spot.of(lineOf(p), Double.parseDouble(n[1]));
            for (int i = 2; i < n.length; i++) spot.steps.add(Integer.parseInt(n[i]));
            spots.add(spot);
        }
        plugin.getLogger().info("The old track and train were taken over. The old file is now track-old.yml");
    }

    /** DefenderPower has the machines now, in its own file. */
    void machinesTaken() { if (machines.isEmpty()) return; machines.clear(); save(); }

    static String newId() { return UUID.randomUUID().toString().substring(0, 13); }

    void save() {
        YamlConfiguration c = new YamlConfiguration();
        c.set("version", 2);
        c.set("top", plugin.top);
        c.set("smooth", plugin.smooth);
        c.set("most-trains", plugin.most);
        if (!plugin.batteryPulls) c.set("battery-pulls", false);
        if (plugin.crawl != Numbers.CRAWL) c.set("crawl", plugin.crawl);
        if (plugin.allNeedPower) c.set("all-need-power", true);
        pieces.forEach((id, p) -> p.write(c.createSection("pieces." + id)));
        stations.forEach((id, s) -> s.write(c.createSection("stations." + id)));
        for (int i = 0; i < trains.size(); i++) {
            Train t = trains.get(i);
            Train.Place at = t.place();
            ConfigurationSection s = c.createSection("trains.t" + i);
            s.set("owner", t.owner.toString()); s.set("piece", at.piece().id); s.set("at", at.at()); s.set("forward", at.forward()); s.set("parts", t.parts); s.set("paid", t.paid);
            if (t.electric) s.set("electric", true);
        }
        machines.forEach(c::set);
        c.set("spots", spots.stream().map(Spot::text).toList());
        c.set("gone", List.copyOf(gone.keySet()));
        friends.forEach((who, all) -> c.set("friends." + who, all.stream().map(UUID::toString).toList()));
        c.set("closed", closed.stream().map(UUID::toString).toList());
        // First next to the old file, so a crash in the middle never leaves half a file.
        try {
            plugin.getDataFolder().mkdirs();
            File next = new File(plugin.getDataFolder(), "track.new");
            c.save(next);
            Files.move(next.toPath(), file().toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) { plugin.getLogger().warning("Could not save the tracks: " + e); }
    }

    void close() {
        for (Train t : trains) t.remove();
        // Walls on land that is not loaded are taken away at the next start.
        spots.removeIf(s -> { if (!s.loaded()) return false; s.clear(); return true; });
        gone.values().removeIf(done -> done);
        looks.clear();
        save();
    }

    private void clearSpots() {
        if (spots.isEmpty()) { ready = true; return; }
        Map<World, Set<Long>> land = new HashMap<>();
        for (Spot s : spots) land.computeIfAbsent(s.world, w -> new HashSet<>()).addAll(s.chunks());
        int[] left = {land.size()};
        land.forEach((w, chunks) -> withLand(w, chunks, () -> {
            for (Spot s : spots) if (s.world.equals(w)) s.clear();
            if (--left[0] == 0) ready = true;
        }, () -> plugin.getLogger().warning("The trains stay away, because old walls could not be cleared")));
    }

    /** Loads land without stopping the server, runs the job, then lets go of the land. */
    void withLand(World world, Set<Long> chunks, Runnable job, Runnable failed) {
        List<CompletableFuture<Chunk>> waiting = new ArrayList<>();
        for (long k : chunks) waiting.add(world.getChunkAtAsync((int) k, (int) (k >> 32), true));
        CompletableFuture.allOf(waiting.toArray(CompletableFuture[]::new)).whenComplete((v, problem) -> {
            if (!plugin.isEnabled()) return;
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (problem != null) { plugin.getLogger().warning("Land did not load: " + problem); failed.run(); }
                else job.run();
            });
        });
    }

    // ---- who may do what

    /** The owner, their friends and admins. */
    boolean allowed(UUID owner, UUID who) { return owner.equals(who) || friends(owner).contains(who); }
    boolean allowed(UUID owner, Player p) { return owner.equals(p.getUniqueId()) || friends(owner).contains(p.getUniqueId()) || p.hasPermission("defender.train"); }
    boolean mayDrive(UUID owner, Player p) { return !closed.contains(owner) || allowed(owner, p); }
    Set<UUID> friends(UUID owner) { return friends.getOrDefault(owner, Set.of()); }
    boolean isClosed(UUID owner) { return closed.contains(owner); }
    void befriend(UUID owner, UUID who, boolean add) {
        Set<UUID> all = friends.computeIfAbsent(owner, o -> new LinkedHashSet<>());
        if (add) all.add(who); else all.remove(who);
        if (all.isEmpty()) friends.remove(owner);
        wires.rebuild();
        save();
    }
    void switchClosed(UUID owner) { if (!closed.remove(owner)) closed.add(owner); save(); }

    // ---- finding things

    Piece pieceAt(Block b) { Map<Bed.Pos, Piece> all = cells.get(b.getWorld()); return all == null ? null : all.get(new Bed.Pos(b.getX(), b.getY(), b.getZ())); }
    /** Another piece that is made of this block too. */
    Piece pieceAt(World w, Bed.Pos at, Piece not) { for (Piece p : pieces.values()) if (p != not && p.world.equals(w) && p.plan.containsKey(at)) return p; return null; }
    boolean covers(Block b) { for (Piece p : pieces.values()) if (p.world.equals(b.getWorld()) && p.bed.covers(b.getX(), b.getY(), b.getZ())) return true; return false; }
    Line lineOf(Piece p) { for (Line l : lines) if (l.has(p)) return l; return null; }
    /** Is there a place for one more driving train? Who waits longer goes first. */
    boolean mayStart(Train me) { int n = 0; for (Train t : trains) if (t != me && (t.driving() || t.waits > 0 && t.waits < me.waits)) n++; return n < plugin.most; }
    Train trainOn(Line l) { for (Train t : trains) if (t.line == l) return t; return null; }
    Train wall(Block b) { if (b.getType() == Material.BARRIER) for (Train t : trains) if (t.isWall(b)) return t; return null; }
    Station stationAt(Block b) { if (b.getType() == Material.BARRIER) for (Station s : stations.values()) if (s.is(b)) return s; return null; }
    /** The end of a track that would touch this one, or null. */
    Chain.End<Piece> touches(World w, Path.Spot s) { return ends.other(w.getName(), s); }
    /** The open end of a track that is nearest to a place. */
    Chain.End<Piece> openEnd(World w, double x, double y, double z, double far) {
        Chain.End<Piece> best = null;
        for (Chain.End<Piece> e : ends.open(w.getName())) {
            double d = Math.hypot(e.spot().x() - x, e.spot().z() - z);
            if (Math.abs(e.spot().y() - y) <= 2 && d <= far) { far = d; best = e; }
        }
        return best;
    }

    // ---- tracks

    static boolean inTheWay(Block b) { return !b.isEmpty() && (b.isLiquid() || !b.isReplaceable()); }

    /** Looks at the land and at the other tracks. who is null for a command. */
    Check check(World w, Path path, Bed bed, Map<Bed.Pos, ?> plan, Player who) {
        for (Bed.Pos p : bed.slabs.keySet()) if (p.y() < w.getMinHeight() || p.y() + 7 >= w.getMaxHeight()) return new Check("Too high or too low", List.of());
        for (long c : bed.way.keySet()) if (!w.isChunkLoaded(Bed.x(c) >> 4, Bed.z(c) >> 4)) return new Check("Too far away. Go closer", List.of());
        List<Path.Spot> joints = new ArrayList<>();
        Set<Train> found = new HashSet<>();
        for (Path.Spot e : List.of(path.start.turned(), path.end)) {
            Chain.End<Piece> o = ends.other(w.getName(), e);
            if (o == null) continue;
            if (who != null && !allowed(o.piece().owner, who)) return new Check("That track belongs to someone else. They can add you as a friend", List.of());
            joints.add(e);
            Train t = trainOn(lineOf(o.piece()));
            if (t != null) found.add(t);
        }
        for (Bed.Pos p : plan.keySet()) if (wires.hasWire(w.getBlockAt(p.x(), p.y(), p.z()))) return new Check("The wire of the track below is in the way. Go one block higher", List.of());
        if (found.size() > 1) return new Check("Both tracks have a train. Only one train fits on a line", List.of());
        for (Piece p : pieces.values()) if (p.world.equals(w) && bed.meets(p.bed, joints)) return new Check("Too close to another track. Leave 2 free blocks, or go 6 blocks over it", List.of());
        List<Block> red = new ArrayList<>();
        for (Map.Entry<Long, int[]> e : bed.way.entrySet()) for (int y = e.getValue()[0]; y <= e.getValue()[1] && red.size() < 40; y++) { Block b = w.getBlockAt(Bed.x(e.getKey()), y, Bed.z(e.getKey())); if (inTheWay(b) && pieceAt(b) == null) red.add(b); }
        for (Bed.Pos p : plan.keySet()) if (red.size() < 40) { Block b = w.getBlockAt(p.x(), p.y(), p.z()); if (inTheWay(b) && pieceAt(b) == null) red.add(b); }
        if (red.isEmpty()) return new Check(null, red);
        Block b = red.getFirst();
        return new Check("In the way at " + b.getX() + " " + b.getY() + " " + b.getZ() + ": " + b.getType().getKey().getKey().replace('_', ' '), red);
    }

    /** The land has to be loaded and checked. */
    void add(Piece p) {
        pieces.put(p.id, p);
        reline();
        save();
        p.build(this);
        looks.put("p" + p.id, p.looks());
    }

    /** The land has to be loaded. */
    void remove(Piece p) {
        pieces.remove(p.id);
        unseen.remove(p);
        looks.remove("p" + p.id);
        wires.hide(p);
        p.remove(this);
        reline();
        save();
    }

    /** Is a train on this piece, or driving somewhere on its line? */
    boolean busy(Piece p) {
        Line l = lineOf(p);
        Train t = trainOn(l);
        if (t == null) return false;
        if (t.moving()) return true;
        for (double o = -Shape.HALF; o <= Shape.HALF; o++) if (l.chain.at(l.path.loop ? t.at + o : Math.clamp(t.at + o, 0, l.length)).piece() == p) return true;
        return false;
    }

    void addStation(Station s) {
        stations.put(s.id, s);
        gone.remove(s.place());
        stops();
        save();
        s.build();
        looks.put("s" + s.id, s.looks());
        wires.look(s.middle());
    }

    void removeStation(Station s) {
        stations.remove(s.id);
        unseenStations.remove(s);
        gone.put(s.place(), s.loaded());
        looks.remove("s" + s.id);
        if (s.loaded()) Station.clear(s.world, s.x, s.y, s.z);
        stops();
        save();
    }

    void changed(Station s) { stops(); save(); looks.put("s" + s.id, s.looks()); wires.look(s.middle()); }

    /** Joins the pieces to lines again. Trains stay where they are, also while they drive. */
    void reline() {
        Map<Train, Train.Place> places = new LinkedHashMap<>();
        for (Train t : trains) places.put(t, t.place());
        ends = new Chain.Ends<>();
        cells.clear();
        Map<Piece, Path> paths = new HashMap<>();
        for (Piece p : pieces.values()) {
            ends.add(p, p.world.getName(), p.path);
            paths.put(p, p.path);
            Map<Bed.Pos, Piece> all = cells.computeIfAbsent(p.world, w -> new HashMap<>());
            for (Bed.Pos at : p.plan.keySet()) all.putIfAbsent(at, p);
        }
        lines.clear();
        places.forEach((t, at) -> {
            Line l = new Line(at.piece().world, new Chain<>(ends, at.piece().world.getName(), at.piece(), !at.forward(), paths));
            lines.add(l);
            t.line = l;
            t.at = l.path.wrap(l.chain.link(at.piece()).inLine(at.at()));
        });
        for (Piece p : pieces.values()) if (lineOf(p) == null) lines.add(new Line(p.world, new Chain<>(ends, p.world.getName(), p, false, paths)));
        stops();
        List<Look> bumpers = new ArrayList<>();
        for (World w : Set.copyOf(cells.keySet())) for (Chain.End<Piece> e : ends.open(w.getName())) {
            double c = Math.cos(e.spot().h()), s = Math.sin(e.spot().h());
            bumpers.add(Look.picture(new Location(w, e.spot().x() + c * 0.5, e.spot().y() + Piece.RAIL, e.spot().z() + s * 0.5), "bumper", Train.turn(new org.bukkit.util.Vector(-c, 0, -s)), new Vector3f(3), 3, 1.5f, 2));
        }
        looks.put("ends", bumpers);
        wires.rebuild();
        if (plugin.builders != null) plugin.builders.shut();
    }

    private void stops() {
        wires.stops();
        for (Line l : lines) {
            l.stops.clear();
            for (Chain.Link<Piece> k : l.chain.links) for (Piece.Stop t : k.piece().stops) { boolean right = t.side() > 0 != k.back(); l.stops.add(new Line.Stop(k.piece().id + t.name(), t.name(), l.path.wrap(k.inLine(t.at())), right, !right)); }
        }
        for (Station s : stations.values()) {
            s.line = null;
            s.stop = null;
            double least = 1e9;
            for (Line l : lines) {
                if (!l.world.equals(s.world)) continue;
                double[] n = l.nearest(s.middle(), 8.6);
                if (n == null || Math.abs(n[1]) >= least) continue;
                double at = l.path.parking(n[0], Shape.HALF, 40);
                if (Double.isNaN(at)) continue;
                least = Math.abs(n[1]);
                boolean right = n[1] > 0, both = s.doors == Station.Doors.BOTH;
                if (s.doors == Station.Doors.FAR) right = !right;
                s.line = l;
                s.stop = new Line.Stop(s.id, s.name, l.path.wrap(at), right || both, !right || both);
            }
            if (s.line != null) s.line.stops.add(s.stop);
        }
    }

    /** Once a second. */
    void look() {
        for (Iterator<Map.Entry<Piece, Set<Long>>> i = unseen.entrySet().iterator(); i.hasNext(); ) {
            Map.Entry<Piece, Set<Long>> e = i.next();
            Piece p = e.getKey();
            e.getValue().removeIf(k -> { int x = (int) (long) k, z = (int) (k >> 32); if (!p.world.isChunkLoaded(x, z)) return false; p.repair(x, z); return true; });
            if (e.getValue().isEmpty()) i.remove();
        }
        unseenStations.removeIf(s -> { if (!s.loaded()) return false; s.repair(); return true; });
        for (Map.Entry<String, Boolean> e : gone.entrySet()) if (!e.getValue()) {
            String[] n = e.getKey().split(";");
            World w = Bukkit.getWorld(n[0]);
            int x = Integer.parseInt(n[1]), z = Integer.parseInt(n[3]);
            if (w != null && w.isChunkLoaded(x >> 4, z >> 4)) { Station.clear(w, x, Integer.parseInt(n[2]), z); e.setValue(true); }
        }
        wires.mend();
        looks.check();
        for (Station s : stations.values()) s.update(looks.get("s" + s.id), s.line == null ? null : trainOn(s.line));
    }
}
