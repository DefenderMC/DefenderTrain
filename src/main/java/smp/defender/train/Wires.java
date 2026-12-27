package smp.defender.train;

import java.util.*;
import org.bukkit.*;
import org.bukkit.block.Block;
import smp.defender.common.Look;

/** The wires over the tracks. */
final class Wires {
    private final Railway rail;
    private final Look.Group looks;
    private final Map<World, Set<Bed.Pos>> cells = new HashMap<>();
    Power power = Power.NONE;
    /** Poles that have to be looked at when their land is there: all of them after a start, and the ones around a new station. */
    private final Map<Piece, Set<Integer>> unseen = new LinkedHashMap<>();
    /** Platforms of finished station plans, as long as they may have no sign yet. */
    private final List<Poles.Edge> plans = new ArrayList<>();
    private List<Poles.Edge> edges;

    Wires(Railway rail, Look.Group looks) { this.rail = rail; this.looks = looks; }

    /** Looks for the power stations. Everything has to be loaded. */
    void plug() {
        if (!Bukkit.getPluginManager().isPluginEnabled("DefenderPower")) return;
        try { power = PowerLink.start(rail); }
        catch (RuntimeException | LinkageError e) { rail.plugin.getLogger().log(java.util.logging.Level.WARNING, "This version of DefenderPower does not fit, so the trains drive without the wire", e); return; }
        rail.machinesTaken();
    }
    void unplug() { Power was = power; power = Power.NONE; was.close(); }

    boolean hasWire(Block b) { Set<Bed.Pos> all = cells.get(b.getWorld()); return all != null && all.contains(new Bed.Pos(b.getX(), b.getY(), b.getZ())); }

    /** Why a train gets no power on this track, for people. */
    String missing(Piece p) {
        if (p.wire == null) return "there is no wire over this track";
        if (power.why(p) != null) return power.why(p);
        if (power.joined(p)) return "the power station is turned off or empty";
        if (power.depots()) return "this wire needs a train depot beside it, with a line to a power station";
        return power.small() ? "this wire needs a small power house beside it, with power poles to a power station" : "no power station is joined to this wire";
    }

    /** Where people get in, on every line. */
    List<Poles.Edge> edges() {
        if (edges != null) return edges;
        edges = new ArrayList<>(plans);
        for (Line l : rail.lines) for (Line.Stop t : l.stops) for (int side : new int[]{1, -1}) if (side > 0 ? t.right() : t.left()) edges.add(edge(l.world, l.point(t.at(), 0, 0), l.point(t.at(), side, 0)));
        // Where the sign stands is a platform too, also when the doors open on the other side.
        for (Station s : rail.stations.values()) if (s.line != null) {
            double[] n = s.line.nearest(s.middle(), 8.6);
            if (n != null) edges.add(edge(s.world, s.line.point(s.stop.at(), 0, 0), s.line.point(s.stop.at(), n[1] > 0 ? 1 : -1, 0)));
        }
        return edges;
    }
    private static Poles.Edge edge(World w, Location at, Location side) { return new Poles.Edge(w, at.toVector(), side.toVector().subtract(at.toVector())); }
    /** The stops have changed. */
    void stops() { edges = null; }

    /** A station plan is finished. */
    void platform(Location at, Location side) { plans.add(edge(at.getWorld(), at, side)); edges = null; look(at); }
    /** Looks at the poles around a place again. */
    void look(Location at) {
        for (Piece p : rail.pieces.values()) if (p.wire != null && p.world.equals(at.getWorld())) for (int i = 0; i < p.wire.poles.size(); i++)
            if (Piece.point(p.world, p.path, p.wire.poles.get(i).s(), 0, 0).distanceSquared(at) < 64 * 64) unseen.computeIfAbsent(p, k -> new TreeSet<>()).add(i);
    }
    void lookAll() { for (Piece p : rail.pieces.values()) if (p.wire != null) for (int i = 0; i < p.wire.poles.size(); i++) unseen.computeIfAbsent(p, k -> new TreeSet<>()).add(i); }

    /** Once a second: moves poles away from platforms and out of roofs. Land that is not there waits, it is never loaded for this. */
    void mend() {
        if (unseen.isEmpty()) return;
        Map<Piece, Wire> plan = new LinkedHashMap<>();
        int moved = 0, looked = 0;
        for (Iterator<Map.Entry<Piece, Set<Integer>>> i = unseen.entrySet().iterator(); i.hasNext() && looked < MOST; ) {
            Map.Entry<Piece, Set<Integer>> e = i.next();
            Piece p = e.getKey();
            if (p.wire == null || rail.pieces.get(p.id) != p) { i.remove(); continue; }
            List<Wire.Pole> poles = null;
            for (Iterator<Integer> k = e.getValue().iterator(); k.hasNext() && looked < MOST; ) {
                int n = k.next();
                if (n >= p.wire.poles.size()) { k.remove(); continue; }
                Wire.Pole was = p.wire.poles.get(n);
                if (!Poles.loaded(p, was.s())) continue;
                k.remove();
                looked++;
                Wire.Pole now = Poles.mend(rail, p, was);
                if (now.equals(was)) continue;
                if (poles == null) poles = new ArrayList<>(p.wire.poles);
                poles.set(n, now);
                moved++;
            }
            if (poles != null) plan.put(p, new Wire(poles, p.wire.paid));
            if (e.getValue().isEmpty()) i.remove();
        }
        if (plan.isEmpty()) return;
        wire(plan);
        rail.plugin.getLogger().info(moved + (moved == 1 ? " wire pole was" : " wire poles were") + " moved away from platforms and roofs");
    }
    /** So many poles in one tick. */
    private static final int MOST = 40;

    void rebuild() {
        cells.clear();
        for (Piece p : rail.pieces.values()) if (p.wire != null) {
            Set<Bed.Pos> all = cells.computeIfAbsent(p.world, w -> new HashSet<>());
            for (double s = 0.25; s < p.path.length; s += 0.5) { Location l = Piece.point(p.world, p.path, s, 0, Wire.UP); all.add(new Bed.Pos(l.getBlockX(), l.getBlockY(), l.getBlockZ())); }
        }
        power.changed();
    }

    /** How much of a line has power, in blocks. */
    double powered(Line l) { double n = 0; for (Chain.Link<Piece> k : l.chain.links) if (power.stored(k.piece()) > 0) n += k.length(); return n; }

    void wire(Map<Piece, Wire> plan) {
        plan.forEach((p, w) -> { p.wire = w; looks.put("w" + p.id, p.wireLooks()); });
        rebuild();
        rail.save();
    }
    void unwire(Piece p) { p.wire = null; looks.remove("w" + p.id); rebuild(); rail.save(); }
    void show(Piece p) { if (p.wire != null) looks.put("w" + p.id, p.wireLooks()); }
    void hide(Piece p) { looks.remove("w" + p.id); }
}
