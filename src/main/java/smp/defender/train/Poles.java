package smp.defender.train;

import java.util.*;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.data.type.Slab;
import org.bukkit.util.Vector;

/** Looks at the land and decides for every pole if it can stand, has to be fixed to the bridge or hangs from a ceiling. */
final class Poles {
    /** blocked is what is in the way of the wire. bare is how many places have no room for a pole. */
    record Result(Wire wire, Block blocked, int bare) {}

    /** The side of a track where people get in. to points from the track to them. */
    record Edge(World world, Vector at, Vector to) {
        /** So far along the track around the place where the train stops. */
        static final int LONG = 24;
        boolean has(Vector k, Vector right) {
            Vector d = k.clone().subtract(at);
            double across = d.getX() * to.getX() + d.getZ() * to.getZ(), along = d.getX() * -to.getZ() + d.getZ() * to.getX();
            return Math.abs(d.getY()) < 4 && Math.abs(across) < 3 && Math.abs(along) <= LONG && right.getX() * to.getX() + right.getZ() * to.getZ() > 0.5;
        }
    }

    /** How far out poles behind a platform stand. Nearer they would be in the way of the doors. */
    private static final int NEAR = 6, FAR = 8;

    private Poles() {}

    private static boolean solid(Block b) { return b.isSolid() && !Tag.LEAVES.isTagged(b.getType()); }

    /** The land has to be loaded. */
    static Result plan(Railway rail, Piece p) {
        for (double s = 0.25; s < p.path.length; s += 0.5) { Block b = Piece.point(p.world, p.path, s, 0, Wire.UP).getBlock(); if (solid(b)) return new Result(null, b, 0); }
        List<Wire.Pole> all = new ArrayList<>();
        int side = -1, bare = 0;
        for (double s : Wire.places(p.path)) {
            Wire.Pole w = choose(rail, p, s, side);
            if (w.kind() == Wire.Kind.NONE) bare++;
            else if (w.side() != 0) side = w.side() < 0 ? -1 : 1;
            all.add(w);
        }
        return new Result(new Wire(all, all.size()), null, bare);
    }

    private static Wire.Pole choose(Railway rail, Piece p, double s, int first) {
        Location wire = Piece.point(p.world, p.path, s, 0, Wire.UP);
        for (int k = 1; k <= 5; k++) {
            Block b = wire.getBlock().getRelative(0, k, 0);
            if (solid(b)) return new Wire.Pole(s, Wire.Kind.HANGER, 0, b.getY() + (b.getBlockData() instanceof Slab d && d.getType() == Slab.Type.TOP ? 0.5 : 0) - wire.getY());
        }
        boolean straight = p.path.piece(s).turn() == 0;
        boolean[] shut = {people(rail, p, s, first), people(rail, p, s, -first)};
        for (Wire.Kind kind : new Wire.Kind[]{Wire.Kind.POLE, Wire.Kind.BRACKET}) for (int side : new int[]{first, -first}) if (!shut[side == first ? 0 : 1]) for (int far : straight ? new int[]{4, 5, 3} : new int[]{4, 5}) if (fits(rail, p, s, side * far, kind)) return new Wire.Pole(s, kind, side * far, 0);
        // Platforms on both sides, or no room on the other one: behind the platform.
        for (int far = NEAR; far <= FAR; far++) for (int side : new int[]{first, -first}) if (shut[side == first ? 0 : 1] && behind(rail, p, s, side * far) && fits(rail, p, s, side * far, Wire.Kind.POLE)) return new Wire.Pole(s, Wire.Kind.POLE, side * far, 0);
        return new Wire.Pole(s, Wire.Kind.NONE, 0, 0);
    }

    /** Do people stand or get in on this side? That is where the doors open, and everywhere along a platform. */
    private static boolean people(Railway rail, Piece p, double s, int side) {
        Location k = Piece.point(p.world, p.path, s, 0, 0);
        Vector at = k.toVector(), right = Piece.point(p.world, p.path, s, side, 0).toVector().subtract(at);
        for (Edge e : rail.wires.edges()) if (e.world().equals(p.world) && e.has(at, right)) return true;
        for (double o = -1; o <= 1; o++) if (platform(rail, Piece.point(p.world, p.path, Math.clamp(s + o, 0.01, p.path.length - 0.01), side * 3, 0.01).getBlock())) return true;
        return false;
    }
    /** bed is a block at the height of the bed. Somebody built the block over it, and there is room to stand on it. */
    private static boolean platform(Railway rail, Block bed) {
        Block b = bed.getRelative(0, 1, 0);
        return solid(b) && b.getType() != Material.BARRIER && !Blocks.natural(b.getType()) && b.getRelative(0, 1, 0).isPassable() && rail.pieceAt(b) == null;
    }
    /** Plain stone near the track can be a platform too, further out it is land. */
    private static boolean behind(Railway rail, Piece p, double s, int side) {
        Block bed = Piece.point(p.world, p.path, s, side, 0.01).getBlock();
        return !platform(rail, bed) && (Math.abs(side) >= 7 || !solid(bed.getRelative(0, 1, 0)));
    }

    /** Is the land around a pole there? */
    static boolean loaded(Piece p, double s) {
        for (double side : new double[]{-FAR - 1, 0, FAR + 1}) for (double o = -1; o <= 1; o += 2) { Location l = Piece.point(p.world, p.path, Math.clamp(s + o, 0.01, p.path.length - 0.01), side, 0); if (!p.world.isChunkLoaded(l.getBlockX() >> 4, l.getBlockZ() >> 4)) return false; }
        return true;
    }

    /** A better place for a pole that stands on a platform, before the doors or in a roof. The same pole when it is right. */
    static Wire.Pole mend(Railway rail, Piece p, Wire.Pole n) {
        if (n.kind() != Wire.Kind.POLE && n.kind() != Wire.Kind.BRACKET) return n;
        int side = (int) Math.round(n.side()), to = side < 0 ? -1 : 1;
        boolean bad = people(rail, p, n.s(), to) && (Math.abs(side) < NEAR || !behind(rail, p, n.s(), side));
        Block bed = Piece.point(p.world, p.path, n.s(), side, 0.01).getBlock();
        int top = Piece.point(p.world, p.path, n.s(), side, Wire.UP + 1.2).getBlockY();
        for (int y = bed.getY() + 2; y <= top && !bad; y++) bad = solid(p.world.getBlockAt(bed.getX(), y, bed.getZ()));
        return bad ? choose(rail, p, n.s(), -to) : n;
    }

    private static boolean fits(Railway rail, Piece p, double s, int side, Wire.Kind kind) {
        Block bed = Piece.point(p.world, p.path, s, side, 0.01).getBlock(), top = Piece.point(p.world, p.path, s, side, Wire.UP + 1.2).getBlock();
        // The top of the ground: a little under the track, or a platform beside it.
        int ground = Integer.MIN_VALUE;
        for (int y = 1; y >= -2; y--) if (bed.getRelative(0, y, 0).isSolid()) { ground = bed.getY() + y; break; }
        if (kind == Wire.Kind.POLE && ground == Integer.MIN_VALUE) return false;
        int from = kind == Wire.Kind.POLE ? ground + 1 : bed.getY();
        for (int y = from; y <= top.getY(); y++) { Block b = p.world.getBlockAt(bed.getX(), y, bed.getZ()); if (!b.isPassable() || rail.covers(b) || rail.pieceAt(b) != null) return false; }
        for (int k = 1; k < Math.abs(side); k++) for (double up : new double[]{Wire.UP + 0.15, Wire.UP + 0.9}) if (solid(Piece.point(p.world, p.path, s, Integer.signum(side) * k, up).getBlock())) return false;
        return true;
    }
}
