package smp.defender.train;

import java.util.*;
import smp.defender.train.Path.Spot;

/** Where a bridge goes and which blocks it is made of. Only maths, so it can be tested without a server. */
final class Bridge {
    enum Look {
        LIGHT("Light bridge"), VIADUCT("Big white viaduct");
        final String name;
        Look(String name) { this.name = name; }
        /** Half of its width, without the block in the middle. */
        int wide() { return this == LIGHT ? 2 : 4; }
    }
    /** A block. stripe is the second colour. deep means that it goes on from here down to the ground. lamp glows when there are lamps. */
    record Cell(int x, int y, int z, boolean stripe, boolean deep, boolean lamp) { Cell(int x, int y, int z, boolean stripe, boolean deep) { this(x, y, z, stripe, deep, false); } }
    /** What came out of a wish: the way, or what is wrong and what would work. */
    record Way(Path path, String problem, int fits, int needs) {}

    static final int PILLARS = 20, LAMPS = 10, LONGEST = 3000;

    private Bridge() {}

    static int floor(double v) { return (int) Math.floor(v + 1e-6); }

    /** How long the slope is. steep is how the track before it ends: 0, or as steep as it gets. */
    static int slopeNeeds(int high, double steep) { int h = Math.abs(high); return h == 0 ? 0 : steep != 0 ? 8 * h + 8 : (int) Route.rampNeeds(h); }

    /** The most that fits in so many blocks. */
    static int highest(int far, double steep) { int h = 0; while (slopeNeeds(h + 1, steep) <= far) h++; return h; }

    /** high is below zero when it goes down. far is the whole length, 0 for as short as possible. */
    static Way way(Spot start, double steep, int high, int far, int bottom, int top) {
        if (steep != 0 && Math.signum(high) != Math.signum(steep)) return new Way(null, "The track ends on a slope that goes " + (steep > 0 ? "up" : "down") + ". The bridge has to go on that way, at least 1 block", steep > 0 ? 1 : -1, 0);
        int need = slopeNeeds(high, steep), y = floor(start.y());
        if (far == 0) far = need;
        if (far == 0) return new Way(null, "Say how high it should go, or how far", 0, 0);
        if (y + high + 8 >= top) return new Way(null, "The world ends there. " + (top - 9 - y) + " up is the highest", top - 9 - y, 0);
        if (y + high - 4 < bottom) return new Way(null, "The world ends there. " + (y - 4 - bottom) + " down is the lowest", bottom + 4 - y, 0);
        if (far > LONGEST) return new Way(null, "At most " + LONGEST + " blocks at once", high, LONGEST);
        if (far < need) return new Way(null, Math.abs(high) + (high > 0 ? " up" : " down") + " needs " + need + " blocks, that is " + (need - far) + " more", (int) Math.signum(high) * highest(far, steep), need);
        Path p = new Path(start);
        double s = Math.signum(high) * Route.STEEPEST;
        if (steep != 0) p.slope(8 * (Math.abs(high) - 1), s, s).slope(Route.BEND, s, 0); else Ways.climb(p, high);
        return new Way(p.straight(far - need), null, high, need);
    }

    /** The blocks of the bridge under one slice of track, the top first. */
    static List<Cell> slice(Slices p, Look look, int i) {
        int y = p.y(i), n = i % PILLARS;
        List<Cell> all = new ArrayList<>();
        boolean light = look == Look.LIGHT, bent = p.curve(i);
        // In a curve the cars reach further out, so the high walls have to stand further away.
        double deck = light ? bent ? 2.8 : 2 : bent ? 5.35 : 4, wall = light ? bent ? 1.8 : 1.5 : bent ? 4.25 : 3.5;
        // One lamp in each side, in the innermost block of the wall, level with it.
        List<Slices.Col> cols = p.cols(i);
        Slices.Col[] lamps = new Slices.Col[2];
        if (i % LAMPS == LAMPS / 2) for (Slices.Col c : cols) { double k = Math.abs(c.side()); int to = c.side() < 0 ? 0 : 1; if (k <= deck && k > wall && (lamps[to] == null || k < Math.abs(lamps[to].side()))) lamps[to] = c; }
        for (Slices.Col c : cols) {
            double k = Math.abs(c.side());
            if (k <= deck) all.add(new Cell(c.x(), y - 1, c.z(), false, false));
            if (k <= deck && k > wall) { boolean lamp = c == lamps[0] || c == lamps[1]; all.add(new Cell(c.x(), y, c.z(), !light, false, light && lamp)); if (!light) all.add(new Cell(c.x(), y + 1, c.z(), false, false, lamp)); }
            if (light) { if (!bent && (n == 9 || n == 10) && (c.side() == -1 || c.side() == 0)) all.add(new Cell(c.x(), y - 2, c.z(), false, true)); continue; }
            if (k <= (bent ? 3.4 : 3)) all.add(new Cell(c.x(), y - 2, c.z(), false, false));
            if (k <= (bent ? 2.4 : 2)) all.add(new Cell(c.x(), y - 3, c.z(), false, false));
            if (bent) continue;
            if (n >= 7 && n <= 11 && k <= 2) all.add(new Cell(c.x(), y - 4, c.z(), false, false));
            if (n >= 8 && n <= 10 && k <= 1) all.add(new Cell(c.x(), y - 5, c.z(), false, true));
        }
        if (bent && n == 9) {
            // A square pillar along the blocks, also under a curve.
            Spot a = p.mid(i);
            int x = floor(a.x()), z = floor(a.z());
            if (light) for (int d = 0; d < 4; d++) all.add(new Cell(x - (d & 1), y - 2, z - (d >> 1), false, true));
            else for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) { all.add(new Cell(x + dx, y - 4, z + dz, false, false)); if (Math.abs(dx) < 2 && Math.abs(dz) < 2) all.add(new Cell(x + dx, y - 5, z + dz, false, true)); }
        }
        all.sort(Comparator.comparingInt(c -> c.deep() ? 100 : y + 1 - c.y()));
        return all;
    }
}
