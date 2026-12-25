package smp.defender.train;

import java.util.*;
import smp.defender.train.Bridge.Way;
import smp.defender.train.Path.Spot;

/** The way of a machine: to a goal flag, or out of steps that somebody picked by hand. Only maths, so it can be tested without a server. */
final class Ways {
    enum Kind {
        STRAIGHT("Straight", "blocks"), RIGHT("Right curve", "wide"), LEFT("Left curve", "wide"), UP("Slope up", "up"), DOWN("Slope down", "down");
        final String name, unit;
        Kind(String name, String unit) { this.name = name; this.unit = unit; }
    }
    record Step(Kind kind, int n) {
        String text() { return kind + " " + n; }
        static Step read(String t) { String[] n = t.split(" "); return new Step(Kind.valueOf(n[0]), Integer.parseInt(n[1])); }
    }
    static final int TIGHT = (int) Route.TIGHTEST, WIDE = (int) Route.WIDEST;

    private Ways() {}

    private static Way no(String why) { return new Way(null, why, 0, 0); }

    /** Up or down over that many blocks, as short as it can be. */
    static void climb(Path p, int high) {
        int h = Math.abs(high);
        double s = Math.signum(high) * Route.STEEPEST;
        if (h == 1) p.ramp(Route.rampNeeds(1), high);
        else if (h > 1) p.slope(Route.BEND, 0, s).slope(8 * (h - 2), s, s).slope(Route.BEND, s, 0);
    }
    private static void straight(Path p, double l) { if (l > 1e-6) p.straight(l); }

    /** Every part has to stay inside the world, with room for the train and the ground under it. */
    static Way inside(Path p, int bottom, int top) {
        if (p.length < 0.5) return no("There is nothing to build");
        if (p.length > Bridge.LONGEST) return no("That is " + Math.round(p.length) + " blocks long. At most " + Bridge.LONGEST + " at once");
        double low = p.end.y(), most = p.end.y();
        for (Path.Piece k : p.pieces) { low = Math.min(low, k.y()); most = Math.max(most, k.y()); }
        if (most + 8 >= top) return no("That is too high, the world ends there");
        if (low - 4 < bottom) return no("That is too low, the world ends there");
        return new Way(p, null, 0, 0);
    }

    static Way byHand(Spot start, double steep, List<Step> steps, int bottom, int top) {
        Path p = new Path(start);
        // A slope that is still going up has to become level first.
        if (steep != 0) p.slope(Route.BEND, steep, 0);
        for (Step s : steps) switch (s.kind) {
            case STRAIGHT -> straight(p, s.n);
            case RIGHT, LEFT -> p.curve(s.kind == Kind.RIGHT ? 1 : -1, Math.clamp(s.n, TIGHT, WIDE) + 0.5, Math.PI / 2);
            case UP -> climb(p, s.n);
            case DOWN -> climb(p, -s.n);
        }
        return inside(p, bottom, top);
    }

    /** What the track does on the way. */
    enum Rise {
        LEVEL("Level"), UP("Go up"), DOWN("Go down"), OVER("Up and down again");
        final String name;
        Rise(String name) { this.name = name; }
    }
    /**
     * Straight on. n is how many blocks up or down, far how long it should be at least: when the slopes need more, it gets longer.
     * end is how high it ends, seen from the start, or null for what the rise says.
     */
    static Way rise(Spot start, double steep, Rise rise, int n, int far, Integer end, int bottom, int top) {
        // From a slope it has to go on at least one block that way.
        int high = switch (rise) { case LEVEL -> (int) Math.signum(steep); case UP, OVER -> n; case DOWN -> -n; };
        if (steep != 0 && Math.signum(high) != Math.signum(steep)) return no("The track ends on a slope that goes " + (steep > 0 ? "up" : "down") + ". It has to go on that way first");
        Path p = new Path(start);
        double s = Math.signum(steep) * Route.STEEPEST;
        if (steep != 0) { int h = Math.abs(high); if (h > 1) p.slope(8 * (h - 1), s, s); p.slope(Route.BEND, s, 0); } else climb(p, high);
        int back = (end != null ? end : rise == Rise.OVER ? 0 : high) - high;
        straight(p, far - p.length - Bridge.slopeNeeds(back, 0));
        climb(p, back);
        return inside(p, bottom, top);
    }

    /** One line that says what happens: how far it climbs, where it ends, how long it is. */
    static String tell(Path p) {
        double up = 0, down = 0;
        int curves = 0;
        boolean first = false;
        for (Path.Piece k : p.pieces) { if (k.rise() > 0) { up += k.rise(); if (down == 0) first = true; } else down -= k.rise(); if (k.turn() != 0) curves++; }
        long u = Math.round(up), d = Math.round(down);
        String t = u == 0 && d == 0 ? "Stays level" : u == 0 ? "Goes down " + d : d == 0 ? "Climbs " + u : first ? "Climbs " + u + ", comes down " + d : "Goes down " + d + ", climbs " + u;
        return t + (curves == 0 ? "" : curves == 1 ? ", 1 curve" : ", " + curves + " curves") + ", ends at height " + Bridge.floor(p.end.y()) + ", " + Math.round(p.length) + " long";
    }

    /** From the end of a track to the block of a flag. h is where the track goes on there. */
    static Way toFlag(Spot start, double steep, int x, int y, int z, double h, int bottom, int top) {
        Path p = new Path(start);
        if (steep != 0) p.slope(Route.BEND, steep, 0);
        Spot a = p.end;
        double F = Route.forward(a, x + 0.5, z + 0.5) + 0.5, side = Route.right(a, x + 0.5, z + 0.5);
        int up = (int) Math.round(y - a.y()), high = Math.abs(up), dir = Route.quarters(h - a.h()), turn = side < 0 ? -1 : 1;
        int r = high == 0 ? 0 : (int) Route.rampNeeds(high);
        double s = Math.abs(side);
        String word = turn > 0 ? "right" : "left", slope = r > 0 ? " and the slope" : "";
        if (dir == 0) {
            if (F < 1) return no("The flag is behind the end of the track and looks the same way. Turn the flag around, or put it in front");
            if (s == 0) {
                if (F < r) return no("Too steep. " + high + (up > 0 ? " up" : " down") + " needs " + r + " blocks. Put the flag " + n(r - F) + " further away");
                climb(p, up);
                straight(p, F - r);
            } else {
                // Very far to the side: two quarter turns with a straight between them.
                boolean wide = s > 2 * WIDE + 1;
                double least = wide ? 2 * WIDE + 1 : Math.ceil(Math.max(s, s < 2 * TIGHT ? Math.sqrt(4 * TIGHT * s - s * s) : s)), have = F - r;
                if (have < least) return no("Too close for two curves" + slope + ". Put the flag " + n(least - have) + " further forward");
                double use = wide ? least : Math.min(have, Math.ceil(Math.sqrt(Math.max(s * s, 4 * WIDE * s - s * s)))), radius = (use * use + s * s) / (4 * s), angle = 2 * Math.atan2(s, use);
                climb(p, up);
                if (wide) { p.curve(turn, WIDE + 0.5, Math.PI / 2); straight(p, s - 2 * WIDE - 1); p.curve(-turn, WIDE + 0.5, Math.PI / 2); }
                else p.curve(turn, radius, angle).curve(-turn, radius, angle);
                straight(p, have - use);
            }
        } else if (dir == 2) {
            if (s < 2 * TIGHT) return no("Too narrow to turn around. Put the flag " + n(2 * TIGHT - s) + " further to the " + word);
            // Half a block more, so that a straight part between the curves lies on the blocks.
            double radius = s > 2 * WIDE + 1 ? WIDE + 0.5 : s / 2, d = F - 1, first = Math.max(d, r);
            climb(p, up);
            straight(p, first - r);
            p.curve(turn, radius, Math.PI / 2);
            straight(p, s - 2 * radius);
            p.curve(turn, radius, Math.PI / 2);
            straight(p, first - d);
        } else {
            if (s == 0 || (dir == 1 ? 1 : -1) != turn) return no("The flag looks the wrong way. Turn it, or put it on the " + (dir == 1 ? "right" : "left") + " side");
            double f = F - 0.5, c = s + 0.5, A = Math.min(Math.min(f - r, c), WIDE + 0.5), B = Math.min(Math.min(f, c - r), WIDE + 0.5), radius = Math.max(A, B);
            if (radius < TIGHT) {
                double f1 = Math.max(0, TIGHT + r - f), c1 = Math.max(0, TIGHT - c), f2 = Math.max(0, TIGHT - f), c2 = Math.max(0, TIGHT + r - c);
                if (Math.ceil(f2) + Math.ceil(c2) < Math.ceil(f1) + Math.ceil(c1)) { f1 = f2; c1 = c2; }
                return no("Too close for a curve" + slope + ". Put the flag " + (f1 > 0 ? n(f1) + " further forward" : "") + (f1 > 0 && c1 > 0 ? " and " : "") + (c1 > 0 ? n(c1) + " further to the " + word : ""));
            }
            boolean before = A >= B;
            if (before) climb(p, up);
            straight(p, f - radius - (before ? r : 0));
            p.curve(turn, radius, Math.PI / 2);
            if (!before) climb(p, up);
            straight(p, c - radius - (before ? 0 : r));
        }
        return inside(p, bottom, top);
    }
    private static String n(double v) { int k = (int) Math.ceil(v - 1e-6); return k + (k == 1 ? " block" : " blocks"); }

    /** The way in words, for the window. */
    static List<String> words(Path p) {
        List<String> all = new ArrayList<>();
        double up = 0, long_ = 0;
        for (int i = 0; i < p.pieces.size(); i++) {
            Path.Piece k = p.pieces.get(i);
            boolean climbs = k.rise() != 0 || k.first() != 0 || k.last() != 0, more = i + 1 < p.pieces.size() && k.last() != 0;
            if (climbs) { up += k.rise(); long_ += k.length(); if (more) continue; all.add("Slope " + Math.round(Math.abs(up)) + (up > 0 ? " up" : " down") + ", " + Math.round(long_) + " blocks"); up = long_ = 0; }
            else if (k.turn() != 0) all.add((k.turn() > 0 ? "Right" : "Left") + " curve, " + Math.round(k.length()) + " blocks");
            else all.add("Straight, " + Math.round(k.length()) + " blocks");
        }
        return all;
    }
}
