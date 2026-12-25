package smp.defender.train;

import smp.defender.train.Path.Spot;

/**
 * Finds the track between two places: straight, a ramp, a curve to the side, or two curves that change to another lane.
 * Only maths, so it can be tested without a server. A result has a path, or a problem to tell the player.
 */
final class Route {
    /** Tighter than this and the long cars would stick through each other. */
    static final double TIGHTEST = 30, WIDEST = 100;
    static final int FAR = 130;

    record Result(Path path, String problem) {
        boolean ok() { return path != null; }
        static Result no(String why) { return new Result(null, why); }
    }

    private Route() {}

    /** The start of a new track in a block, going towards h. */
    static Spot node(double x, double z, double y, double h) { return new Spot(x - Math.cos(h) / 2, z - Math.sin(h) / 2, h, y); }

    static double forward(Spot a, double x, double z) { return round((x - a.x()) * Math.cos(a.h()) + (z - a.z()) * Math.sin(a.h())); }
    static double right(Spot a, double x, double z) { return round((z - a.z()) * Math.cos(a.h()) - (x - a.x()) * Math.sin(a.h())); }
    private static double round(double v) { return Math.round(v * 2) / 2.0; }
    static int quarters(double h) { return Math.floorMod((int) Math.round(h / (Math.PI / 2)), 4); }

    /** From a track end to the middle of a block. facing is where the player looks, it decides which way the track leaves there. NaN when it does not matter. */
    static Result toBlock(Spot a, double x, double z, double y, double facing) {
        double f = forward(a, x, z), r = right(a, x, z), rise = y - a.y();
        if (f < 0) return Result.no("That is behind the end of the track");
        if (f > FAR || Math.abs(r) > FAR) return Result.no("Too far. At most " + FAR + " blocks at once");
        if (r == 0) return straight(a, f + 0.5, rise);
        int side = r > 0 ? 1 : -1;
        Result turn = turn(a, f, Math.abs(r) + 0.5, side, rise), lane = lane(a, f + 0.5, Math.abs(r), side, rise);
        boolean wantsTurn = !Double.isNaN(facing) && quarters(facing - a.h()) == (side > 0 ? 1 : 3);
        Result first = wantsTurn ? turn : lane, second = wantsTurn ? lane : turn;
        return first.ok() || !second.ok() ? first : second;
    }

    /** Between two blocks where no track is yet. */
    static Result betweenBlocks(double ax, double az, double ay, double x, double z, double y, double facing) {
        double dx = x - ax, dz = z - az;
        if (dx == 0 && dz == 0) return Result.no("Click where the track should end");
        double alongX = dx >= 0 ? 0 : Math.PI, alongZ = dz >= 0 ? Math.PI / 2 : -Math.PI / 2;
        boolean xFirst = Math.abs(dx) >= Math.abs(dz);
        Result first = toBlock(node(ax, az, ay, xFirst ? alongX : alongZ), x, z, y, facing);
        if (first.ok()) return first;
        Result second = toBlock(node(ax, az, ay, xFirst ? alongZ : alongX), x, z, y, facing);
        return second.ok() ? second : first;
    }

    /** From one track end to another one. b points the way the train drives on there. */
    static Result toEnd(Spot a, Spot b) {
        double f = forward(a, b.x(), b.z()), r = right(a, b.x(), b.z()), rise = b.y() - a.y();
        int q = quarters(b.h() - a.h()), side = r > 0 ? 1 : -1;
        if (f <= 0) return Result.no("The other track end is behind this one");
        if (f > FAR || Math.abs(r) > FAR) return Result.no("Too far. At most " + FAR + " blocks at once");
        if (q == 0) return r == 0 ? straight(a, f, rise) : lane(a, f, Math.abs(r), side, rise);
        if (r != 0 && q == (side > 0 ? 1 : 3)) return turn(a, f, Math.abs(r), side, rise);
        return Result.no("These two track ends don't point at each other");
    }

    private static Result straight(Spot a, double length, double rise) {
        if (rise == 0) return new Result(new Path(a).straight(length), null);
        double need = rampNeeds(Math.abs(rise));
        if (length < need) return Result.no("Too steep. " + (int) Math.abs(rise) + (rise > 0 ? " up" : " down") + " needs " + (int) need + " blocks of straight track");
        if (length >= gentle(Math.abs(rise))) return new Result(new Path(a).ramp(length, rise), null);
        double steep = rise / (length - BEND);
        return new Result(new Path(a).slope(BEND, 0, steep).slope(length - 2 * BEND, steep, steep).slope(BEND, steep, 0), null);
    }

    /** At most 1 up for 8 forward. */
    static final double STEEPEST = 0.125;
    /** So long is the bend from level to the steepest slope, and back. The long cars don't touch the rails then. */
    static final double BEND = 16;

    /** From here on a ramp is one long bend. Shorter ones stay equally steep in the middle. */
    private static double gentle(double rise) { return Math.ceil(Math.max(12 * rise, Math.sqrt(750 * rise))); }
    static double rampNeeds(double rise) { return rise < 2 ? gentle(rise) : Math.min(gentle(rise), Math.ceil(rise / STEEPEST + BEND)); }

    /** A quarter turn. forward and across are to the corner where both straight lines would meet. */
    private static Result turn(Spot a, double forward, double across, int side, double rise) {
        if (rise != 0) return Result.no("Ramps have to be straight. Click a place at the same height");
        double radius = Math.min(Math.min(forward, across), WIDEST + 0.5);
        if (radius < TIGHTEST) return Result.no("That curve is too tight. It needs " + (int) TIGHTEST + " blocks each way");
        return new Result(new Path(a).straight(forward - radius).curve(side, radius, Math.PI / 2).straight(across - radius), null);
    }

    /** Two curves, first to the side and then back, so the track goes on in the same direction. */
    private static Result lane(Spot a, double forward, double across, int side, double rise) {
        if (rise != 0) return Result.no("Ramps have to be straight. Click a place at the same height");
        double use = Math.min(forward, across >= 2 * WIDEST ? forward : Math.ceil(Math.sqrt(4 * WIDEST * across - across * across)));
        double radius = (use * use + across * across) / (4 * across);
        if (use < across || radius < TIGHTEST) return Result.no("Too tight. Go further forward, or look to the side for a quarter turn");
        double angle = 2 * Math.atan2(across, use);
        return new Result(new Path(a).curve(side, radius, angle).curve(-side, radius, angle).straight(forward - use), null);
    }

    static int cost(Path p) { return (int) Math.ceil(p.length - 1e-6); }
}
