package smp.defender.train;

import java.util.*;

/** A bridge or a tunnel with track in it. */
final class Job extends Work {
    final Path path;
    final Slices slices;
    /** The look of the bridge, or null for a tunnel. */
    final Bridge.Look look;
    final List<Integer> cuts;
    /** How far the track is laid. */
    int laid;
    private boolean burned;
    private int hanging;

    Job(Path path, Bridge.Look look, int next, int laid) { this.path = path; this.look = look; this.next = next; this.laid = laid; slices = new Slices(path); length = slices.count; cuts = slices.cuts(); }

    boolean tunnel() { return look == null; }
    @Override boolean done() { return laid >= length; }
    /** The same work, but it ends where the machine is now, or as near as track can end. Null when all of that is laid. */
    Job ended() { int n = slices.node(next); return n <= laid ? null : new Job(path.part(0, slices.s(n)), look, n, laid); }
    private int cut() { for (int c : cuts) if (c > laid) return c; return length; }

    @Override protected boolean before(Land land) {
        int cut = cut();
        if (next < cut) return false;
        Path part = path.part(slices.s(laid), slices.s(cut));
        Bed bed = new Bed(part);
        for (long c : bed.way.keySet()) if (land.at(Bed.x(c), Bridge.floor(part.start.y()), Bed.z(c)) == Kind.FAR) { waits = true; return true; }
        // Something came into the way after it was here.
        for (Map.Entry<Long, int[]> e : bed.way.entrySet()) for (int y = e.getValue()[0]; y <= e.getValue()[1]; y++) if (!free(land, Bed.x(e.getKey()), y, Bed.z(e.getKey()))) return true;
        for (Bed.Pos s : bed.slabs.keySet()) if (!free(land, s.x(), s.y(), s.z())) return true;
        stop = land.lay(part);
        if (stop == null) laid = cut;
        return true;
    }

    private boolean free(Land land, int x, int y, int z) { Kind k = land.at(x, y, z); return k == Kind.FREE || k == Kind.TRACK || take(land, k, x, y, z); }

    @Override void step(Land land, int most) { int was = next; super.step(land, most); if (next != was) burned = false; }

    @Override String inTheWay(Land land) { hanging = 0; return super.inTheWay(land); }

    @Override protected List<Op> plan(Land land, int i, boolean onlyLook) { return tunnel() ? tunnel(land, i, onlyLook) : bridge(land, i, onlyLook); }

    // ---- bridge

    /** Looks at the land for one block of track first, so that nothing is half built when something is in the way. */
    private List<Op> bridge(Land land, int i, boolean onlyLook) {
        List<Bridge.Cell> cells = Bridge.slice(slices, look, i);
        int y = slices.y(i);
        for (Bridge.Cell c : cells) {
            Kind k = land.at(c.x(), c.y(), c.z());
            if (k == Kind.FAR) { waits = true; return null; }
            if (k == Kind.TRACK && !c.deep()) { stop = "Another track is in the way at " + c.x() + " " + c.y() + " " + c.z() + ". The bridge has to be higher there"; return null; }
        }
        List<Op> clear = new ArrayList<>();
        // Up to here the train needs it free. Further out only trees and rocks go, up to the walls.
        double wide = slices.curve(i) ? 4.2 : 2, bed = slices.curve(i) ? 1.7 : 1, out = look == Bridge.Look.LIGHT ? wide : slices.curve(i) ? 5.35 : 4;
        Set<Long> own = new HashSet<>();
        for (Bridge.Cell c : cells) if (c.y() >= y) own.add(Bed.column(c.x(), c.z()));
        for (Slices.Col c : slices.cols(i)) if (Math.abs(c.side()) <= out) for (int up = 0; up <= 7; up++) {
            boolean need = Math.abs(c.side()) <= wide && (up > 0 || Math.abs(c.side()) <= bed);
            if (!need && up < 2 && own.contains(Bed.column(c.x(), c.z()))) continue;
            Kind k = land.at(c.x(), y + up, c.z());
            if (k == Kind.FAR) { waits = true; return null; }
            if (k == Kind.FREE || up > 6 && k != Kind.TRACK && !need || !need && (k == Kind.TRACK || k == Kind.WATER)) continue;
            if (k == Kind.WATER) { stop = "In the way at " + c.x() + " " + (y + up) + " " + c.z() + ": water. The track has to be over it"; return null; }
            if (!need && k != Kind.PLANT && !land.natural(c.x(), y + up, c.z()) && !land.tree(c.x(), y + up, c.z())) continue;
            if (!away(land, k, c.x(), y + up, c.z(), clear)) return null;
        }
        for (Slices.Col c : slices.more(i)) for (int up = 1; up <= Bed.HIGH; up++) {
            Kind k = land.at(c.x(), y + up, c.z());
            if (k == Kind.FAR) { waits = true; return null; }
            if (k != Kind.FREE && k != Kind.TRACK && !away(land, k, c.x(), y + up, c.z(), clear)) return null;
        }
        if (onlyLook) return null;
        List<Op> all = new ArrayList<>(clear), deep = new ArrayList<>();
        boolean pillar = true;
        for (Bridge.Cell c : cells) {
            if (!c.deep()) {
                Kind k = land.at(c.x(), c.y(), c.z());
                // No wood of a tree and no torch in the middle of the bridge.
                if (k == Kind.THING && land.hard(c.x(), c.y(), c.z()) == null || k == Kind.SOLID && (land.tree(c.x(), c.y(), c.z()) || c.lamp() && land.natural(c.x(), c.y(), c.z()) && land.hasLight())) all.add(new Op(c.x(), c.y(), c.z(), Act.DIG));
                all.add(new Op(c.x(), c.y(), c.z(), c.lamp() ? Act.LAMP : c.stripe() ? Act.SECOND : Act.MAIN));
                continue;
            }
            for (int d = c.y(); d >= land.bottom(); d--) {
                Kind k = land.at(c.x(), d, c.z());
                if (k == Kind.TRACK) pillar = false;
                if (k == Kind.SOLID && land.tree(c.x(), d, c.z())) deep.add(new Op(c.x(), d, c.z(), Act.DIG)); else if (!open(k)) break;
                deep.add(new Op(c.x(), d, c.z(), Act.MAIN));
            }
        }
        // Never a pillar on a track below.
        if (pillar) all.addAll(deep);
        return all;
    }

    /** Adds what has to go. False when it has to stay, then stop says why. */
    private boolean away(Land land, Kind k, int x, int y, int z, List<Op> to) {
        String hard = k == Kind.TRACK ? blocked(land, k, x, y, z) : k == Kind.PLANT ? null : land.hard(x, y, z);
        if (hard != null) { stop = hard; return false; }
        if (k != Kind.PLANT && !land.liquid(x, y, z) && !land.natural(x, y, z) && !land.tree(x, y, z)) note(land, x, y, z);
        to.add(new Op(x, y, z, Act.DIG));
        return true;
    }

    // ---- tunnel

    /** Blocks between two lamps. */
    static final int LAMPS = 10;
    /** The hole is 7 wide. In a curve the long cars need a little more. */
    double hole(int i) { return slices.curve(i) ? 4.2 : 3; }
    /** On a slope the wire needs one more. */
    int high(int i) { return slices.slope(i) ? 8 : 7; }

    /** Is water or lava in this slice or near it? Then it has to be closed on all sides. */
    private boolean wet(Land land, int i) {
        if (i < 0 || i >= length) return false;
        int y = slices.y(i);
        for (Slices.Col c : slices.cols(i)) if (Math.abs(c.side()) <= hole(i) + 3) for (int up = -2; up <= high(i) + 1; up++) if (land.at(c.x(), y + up, c.z()) != Kind.FAR && land.liquid(c.x(), y + up, c.z())) return true;
        return false;
    }

    private List<Op> tunnel(Land land, int i, boolean onlyLook) {
        int y = slices.y(i), high = high(i);
        double hole = hole(i);
        List<Op> close = new ArrayList<>(), dig = new ArrayList<>(), floor = new ArrayList<>();
        Slices.Col lamp = null;
        for (Slices.Col c : slices.more(i)) for (int up = Bed.HIGH; up >= 0; up--) {
            Kind k = land.at(c.x(), y + up, c.z());
            if (k == Kind.FAR) { waits = true; return null; }
            if (k != Kind.FREE && k != Kind.TRACK && !away(land, k, c.x(), y + up, c.z(), dig)) return null;
        }
        for (Slices.Col c : slices.cols(i)) {
            double side = Math.abs(c.side());
            if (side <= hole) {
                for (int up = high - 1; up >= 0; up--) {
                    Kind k = land.at(c.x(), y + up, c.z());
                    if (k == Kind.FAR) { waits = true; return null; }
                    if (k != Kind.FREE && !away(land, k, c.x(), y + up, c.z(), dig)) return null;
                }
                close.add(new Op(c.x(), y + high, c.z(), Act.FILL));
                floor.add(new Op(c.x(), y - 1, c.z(), Act.FLOOR));
            } else if (side <= hole + 1.1) {
                for (int up = 0; up < high; up++) close.add(new Op(c.x(), y + up, c.z(), Act.FILL));
                if (i % LAMPS == 5 && (lamp == null || c.side() < 0 == (i / LAMPS % 2 == 0))) lamp = c;
            }
        }
        for (List<Op> l : List.of(close, floor)) for (Op c : l) {
            Kind k = land.at(c.x(), c.y(), c.z());
            if (k == Kind.FAR) { waits = true; return null; }
            if (k == Kind.TRACK) { stop = blocked(land, k, c.x(), c.y(), c.z()); return null; }
        }
        if (onlyLook) {
            // Is there no ground here at all?
            boolean none = floor.stream().allMatch(c -> { for (int d = 0; d < 3; d++) if (!open(land.at(c.x(), c.y() - d, c.z()))) return false; return true; });
            if (!none) hanging = 0; else if (++hanging > gap) { gap = hanging; gapAt = i - hanging + 1; }
            return null;
        }
        boolean wet = wet(land, i - 1) || wet(land, i) || wet(land, i + 1);
        // Closed on all sides near water and lava, else only where sand or gravel would fall in. A cave and the open air stay open.
        if (!wet) close.removeIf(c -> !land.loose(c.x(), c.y(), c.z()));
        else floor.replaceAll(c -> new Op(c.x(), c.y(), c.z(), Act.FILL));
        // Water in front of it would run in, so it becomes stone, which is dug with the next slice.
        if (i + 1 < length) { for (Slices.Col c : slices.cols(i + 1)) if (Math.abs(c.side()) <= hole(i + 1)) for (int up = high(i + 1) - 1; up >= 0; up--) if (land.liquid(c.x(), slices.y(i + 1) + up, c.z())) close.add(new Op(c.x(), slices.y(i + 1) + up, c.z(), Act.FILL)); }
        else if (wet) {
            Path.Spot e = path.end;
            for (int side = -3; side <= 3; side++) for (int up = 0; up < high; up++) {
                int x = Bridge.floor(e.x() + Math.cos(e.h()) * 0.5 - Math.sin(e.h()) * side), z = Bridge.floor(e.z() + Math.sin(e.h()) * 0.5 + Math.cos(e.h()) * side);
                if (land.liquid(x, y + up, z)) close.add(new Op(x, y + up, z, Act.FILL));
            }
        }
        // Where everything is open already it needs no coal.
        if (!burned && dig.stream().anyMatch(c -> land.at(c.x(), c.y(), c.z()) == Kind.SOLID)) { if (!land.burn()) { stop = "No coal left. One coal digs 5 blocks"; return null; } burned = true; }
        List<Op> all = new ArrayList<>(close);
        all.addAll(dig);
        all.addAll(floor);
        if (lamp != null) light(land, lamp, y, wet, all);
        return all;
    }

    /** In a real wall. Where there is none it stands on a post beside the track. */
    private void light(Land land, Slices.Col c, int y, boolean wet, List<Op> to) {
        int x = c.x(), z = c.z();
        if (wet || !open(land.at(x, y + 4, z))) { to.add(new Op(x, y + 4, z, Act.LIGHT)); return; }
        if (!land.hasLight() || land.lit(x, y + 2, z)) return;
        for (int up = 0; up <= 2; up++) if (!open(land.at(x, y + up, z))) { if (up == 0) continue; if (!land.natural(x, y + up, z)) return; }
        for (int up = -1; up <= 1; up++) to.add(new Op(x, y + up, z, Act.FLOOR));
        to.add(new Op(x, y + 2, z, Act.LIGHT));
    }

    // ---- what it needs

    @Override Need need(Land land) {
        int track = Route.cost(path) - (int) Math.round(slices.s(laid));
        if (tunnel()) return new Need(0, 0, (length - next + 4) / 5, (length - next + LAMPS - 1) / LAMPS, track, true);
        int main = 0, second = 0, lights = 0, last = 8;
        boolean sure = true;
        for (int i = next; i < length; i++) for (Bridge.Cell c : Bridge.slice(slices, look, i)) {
            Kind k = land.at(c.x(), c.y(), c.z());
            if (k == Kind.FAR) sure = false;
            if (!c.deep()) { if (k == Kind.FAR || open(k)) { if (c.stripe()) second++; else main++; if (c.lamp()) lights++; } continue; }
            if (k == Kind.FAR) { main += Math.max(0, c.y() - last); continue; }
            int d = c.y();
            while (d >= land.bottom() && (open(land.at(c.x(), d, c.z())) || land.tree(c.x(), d, c.z()))) d--;
            last = d;
            main += c.y() - d;
        }
        return new Need(main, second, 0, lights, track, sure);
    }
}
