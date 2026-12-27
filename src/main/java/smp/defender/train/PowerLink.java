package smp.defender.train;

import java.util.*;
import java.util.function.Predicate;
import org.bukkit.*;
import org.bukkit.block.Block;
import smp.defender.power.api.*;

/** The wires over the tracks as a net of DefenderPower. The only class that uses the code of that plugin. It is only loaded when the plugin is there. */
final class PowerLink implements Power, PowerNet {
    private final Railway rail;
    private final PowerGrid grid;
    /** The tracks that get power from each station, and the stations of each track. */
    private final Map<PowerSource, Set<Piece>> pieces = new LinkedHashMap<>();
    private final Map<Piece, List<PowerSource>> feeds = new HashMap<>();
    private final Map<Train, PowerUser> users = new WeakHashMap<>();

    /** DefenderPower 1.0 has no small power houses and never asks for lines. */
    private final boolean small = Arrays.stream(PowerNet.class.getMethods()).anyMatch(m -> m.getName().equals("knowsLines"));

    /** There are train depots since DefenderPower 3.2. Before that the methods for them are not there. */
    private final boolean depots = Arrays.stream(PowerSource.class.getMethods()).anyMatch(m -> m.getName().equals("battery"));

    private PowerLink(Railway rail, PowerGrid grid) { this.rail = rail; this.grid = grid; }

    static Power start(Railway rail) {
        PowerGrid grid = Bukkit.getServicesManager().load(PowerGrid.class);
        if (grid == null) throw new IllegalStateException("DefenderPower did not start");
        PowerLink l = new PowerLink(rail, grid);
        grid.add(l);
        return l;
    }

    // ---- for the trains

    @Override public boolean there() { return true; }
    @Override public boolean machine(Block b) { return grid.machine(b); }
    @Override public boolean small() { return small; }
    @Override public void changed() { grid.changed(); }
    @Override public void close() { grid.remove(this); }
    private List<PowerSource> feeding(Piece p) { return feeds.getOrDefault(p, List.of()); }
    @Override public boolean joined(Piece p) { return !feeding(p).isEmpty(); }
    @Override public double stored(Piece p) { double n = 0; for (PowerSource s : feeding(p)) if (s.live()) n += s.stored(); return n; }
    @Override public boolean depots() { return depots; }
    @Override public boolean depot(Piece p) { if (depots) for (PowerSource s : feeding(p)) if (s.depot()) return true; return false; }
    /** The first one with power is the one that take() asks. */
    @Override public boolean battery(Piece p) { if (depots) for (PowerSource s : feeding(p)) if (s.live()) return s.battery(); return false; }
    @Override public String why(Piece p) { if (depots) for (PowerSource s : feeding(p)) { String w = s.why(); if (w != null) return w; } return null; }
    @Override public void take(Train t, Piece at, double much) {
        for (PowerSource s : feeding(at)) if (s.live()) { s.take(users.computeIfAbsent(t, k -> user(k.owner)), much); return; }
    }
    /** Must not hold the train itself, or it would stay in the list forever. */
    private static PowerUser user(UUID owner) { return () -> "The train of " + Menus.name(owner); }

    // ---- for the power stations

    // The next three are only asked by DefenderPower 1.1 and later.
    @Override public boolean knowsLines() { return true; }
    /** The ids of all tracks that joined() would give power to from there. */
    @Override public Set<String> line(Hook hook) {
        Set<Piece> all = new LinkedHashSet<>();
        spread(all, (Piece) hook.part());
        Set<String> names = new LinkedHashSet<>();
        for (Piece p : all) names.add(p.id);
        return names;
    }
    @Override public Hook nearest(Location transformer, double most, UUID owner) { return nearest(transformer, most, owner, h -> true); }
    @Override public Hook nearest(Location transformer, double most, UUID owner, Predicate<Hook> fits) {
        Hook best = null;
        for (Piece k : rail.pieces.values()) if (k.wire != null && k.world.equals(transformer.getWorld()) && (friendly(k.owner, owner) || k.owner.equals(Railway.SERVER))) for (Wire.Pole n : k.wire.poles) {
            Location l = Piece.point(k.world, k.path, n.s(), n.side(), Wire.UP + (n.kind() == Wire.Kind.POLE || n.kind() == Wire.Kind.BRACKET ? 1.2 : 0.03));
            double d = l.distance(transformer);
            if (d >= most) continue;
            Hook h = new Hook(l, k);
            if (fits.test(h)) { most = d; best = h; }
        }
        return best;
    }
    private boolean friendly(UUID a, UUID b) { return a.equals(b) || rail.friends(a).contains(b) || rail.friends(b).contains(a); }

    @Override public void joined(List<Join> all) {
        pieces.clear();
        feeds.clear();
        for (Join j : all) spread(pieces.computeIfAbsent(j.from(), s -> new LinkedHashSet<>()), (Piece) j.hook().part());
        pieces.forEach((s, some) -> some.forEach(k -> feeds.computeIfAbsent(k, x -> new ArrayList<>()).add(s)));
    }
    /** The power goes on in both directions, up to the first track without a wire. */
    private void spread(Set<Piece> to, Piece from) {
        Line l = rail.lineOf(from);
        List<Chain.Link<Piece>> all = l.chain.links;
        int start = all.indexOf(l.chain.link(from));
        for (int way : new int[]{1, -1}) for (int i = 0; i < all.size(); i++) {
            int n = start + way * i;
            if (l.path.loop) n = Math.floorMod(n, all.size()); else if (n < 0 || n >= all.size()) break;
            if (all.get(n).piece().wire == null) break;
            to.add(all.get(n).piece());
        }
    }

    @Override public Reach reach(PowerSource from) {
        double powered = 0, whole = 0;
        Set<Line> lines = new LinkedHashSet<>();
        for (Piece p : pieces.getOrDefault(from, Set.of())) { powered += p.path.length; lines.add(rail.lineOf(p)); }
        List<String> wrong = new ArrayList<>();
        for (Line l : lines) {
            whole += l.length;
            for (Chain.Link<Piece> k : l.chain.links) if (k.piece().wire == null) {
                Path.Spot a = k.piece().path.start, b = k.piece().path.end;
                wrong.add("No wire on " + Math.round(k.length()) + " m of track, from " + Math.round(a.x()) + " " + Math.round(a.z()) + " to " + Math.round(b.x()) + " " + Math.round(b.z()));
            }
        }
        return new Reach(powered, whole, wrong);
    }

    /** Only asked by DefenderPower 3.2 and later. */
    @Override public List<String> users(PowerSource from) {
        Set<Piece> mine = pieces.getOrDefault(from, Set.of());
        List<String> all = new ArrayList<>();
        for (Train t : rail.trains) if (t.onWire() && mine.contains(t.piece())) all.add("Train of " + Menus.name(t.owner) + ": " + t.doing());
        return all;
    }

    @Override public String help() { return depots ? "For a train, place a Depot Transformer within 16 blocks of a wire pole" : small ? "For a train, place a small power house within 16 blocks of a wire pole" : "For a train, right-click the track with wire poles"; }
    @Override public String inTheWay(Block b) { return rail.covers(b) || rail.wires.hasWire(b) ? "The train drives here" : null; }
    @Override public boolean owns(Block b) { return rail.wall(b) != null || rail.stationAt(b) != null; }
    @Override public Set<UUID> friends(UUID owner) { return rail.friends(owner); }
}
