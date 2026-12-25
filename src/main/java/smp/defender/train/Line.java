package smp.defender.train;

import java.util.*;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.util.Vector;

/** A whole line that a train can drive on, made of all pieces that touch each other. It is made again whenever a piece comes or goes. */
final class Line {
    /** How far from the middle of a station the train may stop and still open its doors on the platform. */
    static final double NEAR_STOP = 10;
    /** right and left: on which side the doors open, seen from the start of the line. */
    record Stop(String id, String name, double at, boolean right, boolean left) {}

    final World world;
    final Chain<Piece> chain;
    final Path path;
    final double length;
    final List<Stop> stops = new ArrayList<>();
    /** So many blocks at the start and at the end belong to a bridge builder that stands there. */
    double shutStart, shutEnd;

    Line(World world, Chain<Piece> chain) { this.world = world; this.chain = chain; path = chain.path; length = path.length; }

    boolean has(Piece p) { return chain.link(p) != null; }

    Location point(double s, double right, double up) { return Piece.point(world, path, s, right, up); }
    /** Where the line goes at s, seen from above. */
    Vector ahead(double s) { double h = path.at(s).h(); return new Vector(Math.round(Math.cos(h) * 1e9) / 1e9, 0, Math.round(Math.sin(h) * 1e9) / 1e9); }
    Block block(double s, int right, int up) { return point(s, right, up + 0.01).getBlock(); }
    boolean loaded(double s, double right) { Location l = point(s, right, 0); return world.isChunkLoaded(l.getBlockX() >> 4, l.getBlockZ() >> 4); }
    int[] chunk(double s) { Location l = point(s, 0, 0); return new int[]{l.getBlockX() >> 4, l.getBlockZ() >> 4}; }

    /** How far a train in the middle of at can still go. way is 1 or -1. */
    double room(double at, int way) {
        double shut = way > 0 ? shutEnd : shutStart, all = path.loop ? 1e6 : way > 0 ? length - Shape.HALF - at : at - Shape.HALF;
        return shut == 0 ? all : Math.max(0, all - shut);
    }

    Stop stationAt(double s) {
        Stop best = null;
        for (Stop t : stops) { double d = Math.abs(path.gap(s, t.at)); if (d <= NEAR_STOP && (best == null || d < Math.abs(path.gap(s, best.at)))) best = t; }
        return best;
    }

    /** How far it is to a stop when going this way. Below zero when it is behind. */
    double to(double s, Stop t, int way) { double d = (t.at - s) * way; return path.loop ? d - Math.floor(d / length) * length : d; }

    /** The next stop from s, or null when only the end of the track is left. not is the one it stands in, or null. */
    Stop next(double s, int way, Stop not) {
        Stop best = null;
        double least = Double.MAX_VALUE;
        for (Stop t : stops) {
            double d = to(s, t, way);
            // On a circle the same station comes again.
            if (not != null && t.id.equals(not.id)) { if (!path.loop) continue; if (d < NEAR_STOP + 1) d += length; }
            if (d > 0 && d < least) { least = d; best = t; }
        }
        return best;
    }

    /** The nearest place on the line, and how far it is right of it. Null when it is further than far, or on another height. */
    double[] nearest(Location l, double far) {
        double best = far, at = Double.NaN;
        for (double s = 0; s <= length; s += 0.5) {
            Path.Spot p = path.at(Math.min(s, length - 1e-6));
            if (Math.abs(p.y() - l.getY()) > 5) continue;
            double d = Math.hypot(p.x() - l.getX(), p.z() - l.getZ());
            if (d < best) { best = d; at = s; }
        }
        if (Double.isNaN(at)) return null;
        Path.Spot p = path.at(Math.min(at, length - 1e-6));
        return new double[]{at, (l.getZ() - p.z()) * Math.cos(p.h()) - (l.getX() - p.x()) * Math.sin(p.h())};
    }
}
