package smp.defender.train;

import java.util.*;

/**
 * The line the rails follow: straight pieces, ramps and parts of circles. Only maths, so it can be tested without a server.
 * h is the direction in radians: 0 is east (x goes up), a quarter turn to the right is south (z goes up). y is the block the bed lies in.
 */
final class Path {
    /**
     * turn is 1 for right, -1 for left, 0 for straight. rise is how many blocks a ramp goes up, or down when below zero.
     * first and last are how steep a slope is at its ends, in blocks up for each block forward. Both are 0 for a ramp, which begins and ends level.
     */
    record Piece(double from, double length, double x, double z, double h, double y, double rise, double radius, int turn, double limit, double first, double last) {
        double to() { return from + length; }
        /** Straight and level along the blocks, so blocks can be put where the train is. */
        boolean onBlocks() { return turn == 0 && rise == 0 && first == 0 && last == 0 && Math.abs(Math.sin(2 * h)) < 1e-9; }
    }
    record Spot(double x, double z, double h, double y) {
        Spot turned() { return new Spot(x, z, norm(h + Math.PI), y); }
    }

    /** How hard the train brakes by itself, a little less than what the brakes can do. */
    static final double GENTLE = 5.4;
    final Spot start;
    final List<Piece> pieces = new ArrayList<>();
    /** From and to of every stretch that is straight and level, however many pieces it was laid in. */
    private final List<double[]> level = new ArrayList<>();
    double length;
    Spot end;
    /** The end joins the start. Then places below 0 and over the length count on around the circle. */
    boolean loop;

    Path(Spot start) { this.start = start; end = start; }

    Path straight(double long_) { return add(long_, 0, 0, 0); }
    Path ramp(double long_, double rise) { return add(long_, 0, 0, rise); }
    Path curve(int turn, double radius, double angle) { return add(radius * angle, radius, turn, 0); }
    /** A part of a long slope, from one steepness to another one. */
    Path slope(double long_, double first, double last) { return add(long_, 0, 0, (first + last) / 2 * long_, first, last); }

    private Path add(double long_, double radius, int turn, double rise) { return add(long_, radius, turn, rise, 0, 0); }
    private Path add(double long_, double radius, int turn, double rise, double first, double last) {
        if (long_ < 1e-6) return this;
        Piece p = new Piece(length, long_, end.x, end.z, end.h, end.y, rise, radius, turn, turn == 0 ? 1000 : Math.sqrt(9 * radius), first, last);
        pieces.add(p);
        length += long_;
        end = snap(at(p, long_));
        if (p.onBlocks()) {
            if (!level.isEmpty() && Math.abs(level.getLast()[1] - p.from) < 1e-9) level.getLast()[1] = p.to(); else level.add(new double[]{p.from, p.to()});
        }
        return this;
    }

    private static double norm(double h) { h %= 2 * Math.PI; return h > Math.PI + 1e-9 ? h - 2 * Math.PI : h < -Math.PI + 1e-9 ? h + 2 * Math.PI : h; }

    /** Takes away tiny errors where the track is along the blocks again, so they never add up. */
    static Spot snap(Spot s) {
        double q = Math.round(s.h / (Math.PI / 2)) * (Math.PI / 2);
        if (Math.abs(s.h - q) > 1e-6) return new Spot(s.x, s.z, norm(s.h), s.y);
        double x = Math.round(s.x * 2) / 2.0, z = Math.round(s.z * 2) / 2.0;
        return new Spot(Math.abs(x - s.x) < 1e-4 ? x : s.x, Math.abs(z - s.z) < 1e-4 ? z : s.z, norm(q), Math.round(s.y * 1e6) / 1e6);
    }

    private static Spot at(Piece p, double d) {
        if (p.first != 0 || p.last != 0) return new Spot(p.x + Math.cos(p.h) * d, p.z + Math.sin(p.h) * d, p.h, p.y + p.first * d + (p.last - p.first) * d * d / (2 * p.length));
        if (p.turn == 0) {
            double u = Math.clamp(d / p.length, 0, 1);
            return new Spot(p.x + Math.cos(p.h) * d, p.z + Math.sin(p.h) * d, p.h, p.y + p.rise * u * u * (3 - 2 * u));
        }
        double h = p.h + p.turn * d / p.radius, k = p.radius * p.turn;
        return new Spot(p.x + k * (Math.sin(h) - Math.sin(p.h)), p.z + k * (Math.cos(p.h) - Math.cos(h)), h, p.y);
    }

    /** Call when all pieces are there. */
    void close() {
        loop = true;
        double[] first = level.isEmpty() ? null : level.getFirst(), last = level.isEmpty() ? null : level.getLast();
        if (first != null && first != last && first[0] == 0 && Math.abs(last[1] - length) < 1e-9) { last[1] += first[1]; level.removeFirst(); }
    }

    /** The same place, between 0 and the length. */
    double wrap(double s) { return loop ? s - Math.floor(s / length) * length : s; }
    /** How far it is from one place to another, below zero when it is behind. The short way round on a circle. */
    double gap(double from, double to) { return loop ? Math.IEEEremainder(to - from, length) : to - from; }
    private double[] rounds() { return loop ? new double[]{-length, 0, length} : new double[]{0}; }

    /**
     * How far it is in this direction to a place where a train can park, at least and at most so far: the nearest or the furthest. NaN when there is none.
     */
    double place(double at, int half, int way, double least, double most, boolean nearest) {
        double best = Double.NaN;
        for (double round : rounds()) for (double[] p : level) {
            double low = p[0] + round + half, high = low + Math.floor(p[1] - p[0] - 2 * half + 1e-6);
            if (high < low) continue;
            // The part of it that is near enough and far enough, seen from the train.
            double from = way > 0 ? at + least : at - most, to = way > 0 ? at + most : at - least;
            double a = low + Math.max(0, Math.ceil(from - low - 1e-6)), b = low + Math.min(high - low, Math.floor(to - low + 1e-6));
            if (a > b) continue;
            double d = way > 0 == nearest ? (a - at) * way : (b - at) * way;
            if (Double.isNaN(best) || nearest == d < best) best = d;
        }
        return best;
    }

    Piece piece(double s) {
        int low = 0, high = pieces.size() - 1;
        while (low < high) { int mid = (low + high) >>> 1; if (s < pieces.get(mid).to()) high = mid; else low = mid + 1; }
        return pieces.get(low);
    }
    Spot at(double s) { s = wrap(s); Piece p = piece(s); return at(p, s - p.from); }

    /** The same line from the other end. */
    Path reversed() {
        Path r = new Path(end.turned());
        for (int i = pieces.size() - 1; i >= 0; i--) { Piece p = pieces.get(i); r.add(p.length, p.radius, -p.turn, -p.rise, -p.last, -p.first); }
        return r;
    }

    Path append(Path more) { for (Piece p : more.pieces) add(p.length, p.radius, p.turn, p.rise, p.first, p.last); return this; }

    /** How steep it is at the end, going on from there. */
    double steepness() { return pieces.isEmpty() ? 0 : pieces.getLast().last; }

    /** The part between two places. A ramp can only be taken whole. */
    Path part(double from, double to) {
        Path r = new Path(snap(at(from)));
        for (Piece p : pieces) {
            double a = Math.max(from, p.from), b = Math.min(to, p.to()), each = (p.last - p.first) / p.length;
            if (b - a < 1e-6) continue;
            if (p.first != 0 || p.last != 0) r.slope(b - a, p.first + each * (a - p.from), p.first + each * (b - p.from));
            else if (p.turn == 0 && p.rise == 0) r.straight(b - a);
            else if (b - a > p.length - 1e-6) r.add(p.length, p.radius, p.turn, p.rise);
            else throw new IllegalArgumentException("cut in a ramp or a curve");
        }
        return r;
    }

    /** The nearest place where a train this long can stand exactly on the blocks, or NaN if there is none that near. */
    double parking(double at, int half, double reach) {
        double best = Double.NaN;
        for (double round : rounds()) for (double[] p : level) {
            if (p[1] - p[0] < 2 * half - 1e-6) continue;
            double s = p[0] + round + Math.clamp(Math.round(at - p[0] - round), half, (long) Math.floor(p[1] - p[0] - half + 1e-6));
            if (Math.abs(s - at) <= reach && (Double.isNaN(best) || Math.abs(s - at) < Math.abs(best - at))) best = s;
        }
        return best;
    }

    /** The highest speed right now, so that no part of the train is too fast in a curve. way is 1 or -1. */
    double cap(double at, int way, double half) {
        double most = 1000;
        for (double round : rounds()) for (Piece p : pieces) {
            if (p.turn == 0) continue;
            double gap = way > 0 ? p.from + round - (at + half) : at - half - p.to() - round;
            boolean in = p.from + round < at + half && p.to() + round > at - half;
            if (in) most = Math.min(most, p.limit);
            else if (gap >= 0) most = Math.min(most, Math.sqrt(p.limit * p.limit + 2 * GENTLE * gap));
        }
        return most;
    }

    String text() {
        StringBuilder t = new StringBuilder(start.x + " " + start.z + " " + start.h + " " + start.y);
        for (Piece p : pieces) {
            t.append(';').append(p.length).append(' ').append(p.radius).append(' ').append(p.turn).append(' ').append(p.rise);
            if (p.first != 0 || p.last != 0) t.append(' ').append(p.first).append(' ').append(p.last);
        }
        return t.toString();
    }

    static Path read(String text) {
        String[] parts = text.split(";");
        double[] s = Arrays.stream(parts[0].split(" ")).mapToDouble(Double::parseDouble).toArray();
        Path p = new Path(new Spot(s[0], s[1], s[2], s[3]));
        for (int i = 1; i < parts.length; i++) { double[] n = Arrays.stream(parts[i].split(" ")).mapToDouble(Double::parseDouble).toArray(); p.add(n[0], n[1], (int) n[2], n[3], n.length > 5 ? n[4] : 0, n.length > 5 ? n[5] : 0); }
        return p;
    }

    /** Two stations, a wide curve pair and a tight one. The angles are those of a 3-4-5 triangle, so every piece ends exactly on a block. */
    static Path demo(Spot start) {
        double wide = Math.atan2(4, 3), tight = Math.atan2(3, 4);
        return new Path(start).straight(99).curve(1, 100, wide).curve(-1, 100, wide).straight(120).curve(-1, 50, tight).curve(1, 50, tight).straight(99);
    }
    static final int FIRST_STOP = 45, LAST_STOP = 54;
}
