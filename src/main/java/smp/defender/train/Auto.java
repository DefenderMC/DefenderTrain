package smp.defender.train;

/**
 * Where a train that drives by itself stops. Only maths, so it can be tested without a server.
 * It is asked once when a trip begins or the line has changed, never in every tick.
 */
final class Auto {
    /** left is how far it is to go, in the direction it was asked for. stop is the number of the station, or -1. */
    record Goal(double left, int stop) {}

    private Auto() {}

    /** So many blocks a train needs to stop without a jerk. */
    static double brakes(double speed) { return speed * speed / (2 * Path.GENTLE) + 1; }

    /**
     * The next station in this direction where it still can stop. Without one the last straight, level track before the end, on a circle the next one.
     * stops are the places where a train stands in the stations, NaN where it can't. Null when there is nothing in this direction.
     */
    static Goal next(Path path, double[] stops, double at, int way, double speed, double room) {
        double least = speed == 0 ? 0.05 : brakes(speed), best = Double.MAX_VALUE;
        int stop = -1;
        for (int i = 0; i < stops.length; i++) {
            if (Double.isNaN(stops[i])) continue;
            double d = (stops[i] - at) * way;
            if (path.loop) { d -= Math.floor(d / path.length) * path.length; if (d < least) d += path.length; }
            if (d >= least && d <= room && d < best) { best = d; stop = i; }
        }
        if (stop >= 0) return new Goal(best, stop);
        double d = path.place(at, Shape.HALF, way, least, path.loop ? path.length : room, path.loop);
        return Double.isNaN(d) ? null : new Goal(d, -1);
    }

    /** About how many seconds it takes to roll so far without power. crawl is the speed it slows down to, pulls: from below it gets up to that. */
    static double seconds(double left, double speed, double crawl, boolean pulls) {
        double by = speed > crawl ? Numbers.BATTERY_SLOWS : Numbers.BATTERY_PULLS;
        if (speed < crawl && !pulls) return left / Math.max(0.1, speed);
        double first = Math.abs(speed * speed - crawl * crawl) / (2 * by);
        if (first < left) return Math.abs(speed - crawl) / by + (left - first) / crawl;
        return speed > crawl ? (speed - Math.sqrt(speed * speed - 2 * by * left)) / by : (Math.sqrt(speed * speed + 2 * by * left) - speed) / by;
    }
    static String about(double seconds) { long m = Math.round(seconds / 60); return seconds < 45 ? "less than a minute" : m <= 1 ? "about 1 minute" : "about " + m + " minutes"; }

    /** The next straight, level track where it can stop now. */
    static Goal soon(Path path, double at, int way, double speed, double room) {
        double d = path.place(at, Shape.HALF, way, speed == 0 ? 0 : brakes(speed), Math.min(room, path.length), true);
        return Double.isNaN(d) ? null : new Goal(d, -1);
    }
}
