package smp.defender.train;

import java.util.*;

/** Which blocks a track is made of and which have to stay free for the train. Only maths, so it can be tested without a server. */
final class Bed {
    /** The train needs 5 blocks over the bed. */
    static final int HIGH = 5;
    record Pos(int x, int y, int z) {}

    /** Every slab, and if it is in the upper half of its block. */
    final Map<Pos, Boolean> slabs = new LinkedHashMap<>();
    /** The columns the train drives through: the lowest and the highest block that has to be free. */
    final Map<Long, int[]> way = new HashMap<>();

    private int x0 = Integer.MAX_VALUE, x1 = Integer.MIN_VALUE, z0 = Integer.MAX_VALUE, z1 = Integer.MIN_VALUE;

    static long column(int x, int z) { return (long) x << 32 | z & 0xffffffffL; }
    static int x(long column) { return (int) (column >> 32); }
    static int z(long column) { return (int) column; }

    Bed(Path path) {
        for (Path.Piece p : path.pieces) {
            if (p.turn() == 0) {
                for (double s = p.from() + 0.5; s < p.to(); s++) for (int side = -2; side <= 2; side++) {
                    Path.Spot a = path.at(s);
                    int x = floor(a.x() - Math.sin(a.h()) * side), z = floor(a.z() + Math.cos(a.h()) * side), y = floor(a.y());
                    boolean upper = a.y() - y > 0.499;
                    if (Math.abs(side) <= 1) slabs.put(new Pos(x, y, z), upper);
                    free(x, z, y + 1, y + HIGH + (a.y() - y > 1e-3 ? 1 : 0));
                }
                continue;
            }
            // Slabs only where they are hidden inside the smooth bed of the model, so its edge has no steps.
            double mx = p.x() - Math.sin(p.h()) * p.radius() * p.turn(), mz = p.z() + Math.cos(p.h()) * p.radius() * p.turn();
            int y = floor(p.y());
            for (double s = p.from(); s <= p.to(); s += 0.25) {
                Path.Spot a = path.at(s);
                double sin = Math.sin(a.h()), cos = Math.cos(a.h());
                for (double side = -3.4; side <= 3.4; side += 0.4) {
                    int x = floor(a.x() - sin * side), z = floor(a.z() + cos * side);
                    if (way.containsKey(column(x, z))) continue;
                    free(x, z, y + 1, y + HIGH);
                    if (Math.abs(Math.hypot(x + 0.5 - mx, z + 0.5 - mz) - p.radius()) < 0.79) slabs.putIfAbsent(new Pos(x, y, z), false);
                }
            }
        }
    }

    private static int floor(double v) { return (int) Math.floor(v + 1e-6); }

    private void free(int x, int z, int low, int high) {
        x0 = Math.min(x0, x); x1 = Math.max(x1, x); z0 = Math.min(z0, z); z1 = Math.max(z1, z);
        int[] was = way.putIfAbsent(column(x, z), new int[]{low, high});
        if (was != null) { was[0] = Math.min(was[0], low); was[1] = Math.max(was[1], high); }
    }

    boolean covers(int x, int y, int z) { int[] w = way.get(column(x, z)); return w != null && y >= w[0] && y <= w[1]; }

    /** Does it come into this part of the land? */
    boolean near(int a, int b, int c, int d) { return x0 <= b && x1 >= a && z0 <= d && z1 >= c; }

    /** Do two tracks need the same place? Around the given joints that is right. */
    boolean meets(Bed other, List<Path.Spot> joints) {
        if (x0 > other.x1 || other.x0 > x1 || z0 > other.z1 || other.z0 > z1) return false;
        for (Map.Entry<Long, int[]> e : way.entrySet()) {
            int[] o = other.way.get(e.getKey()), w = e.getValue();
            if (o == null || w[0] - 1 > o[1] || o[0] - 1 > w[1]) continue;
            int x = x(e.getKey()), z = z(e.getKey());
            if (joints.stream().noneMatch(j -> Math.hypot(j.x() - x - 0.5, j.z() - z - 0.5) < 6)) return true;
        }
        return false;
    }
}
