package smp.defender.train;

import java.util.*;

/** A track cut into slices of about one block, with every column of blocks beside it. Also in curves, where each column belongs to exactly one slice. Only maths. */
final class Slices {
    /** side is how far right of the middle it is. */
    record Col(int x, int z, double side) {}
    /** So far to each side the columns are known. */
    static final int WIDE = 6;
    private static final int LEVEL_PIECE = 30, SLOPE_PIECE = 24;

    final Path path;
    final int count;
    private final double[] from;
    private final Map<Integer, List<Col>> bent = new HashMap<>(), rows = new HashMap<>();

    Slices(Path path) {
        this.path = path;
        List<Double> all = new ArrayList<>();
        for (Path.Piece k : path.pieces) {
            int n = (int) (k.turn() == 0 ? Math.round(k.length()) : Math.ceil(k.length() - 1e-6)), first = all.size();
            for (int i = 0; i < n; i++) all.add(k.from() + k.length() * i / n);
            if (k.turn() != 0) bend(k, first, n);
        }
        count = all.size();
        from = new double[count + 1];
        for (int i = 0; i < count; i++) from[i] = all.get(i);
        from[count] = path.length;
    }

    private void bend(Path.Piece k, int first, int n) {
        double r = k.radius(), sx = Math.sin(k.h()) * r * k.turn(), sz = -Math.cos(k.h()) * r * k.turn(), mx = k.x() - sx, mz = k.z() - sz;
        Set<Long> seen = new HashSet<>();
        for (int i = 0; i < n; i++) bent.put(first + i, new ArrayList<>());
        // The bed of a curve reaches one row over its ends.
        for (int end = 0; end < 2; end++) {
            Path.Spot a = path.at(end == 0 ? k.from() : k.to() - 1e-7);
            List<Col> row = rows.computeIfAbsent(end == 0 ? first : first + n - 1, i -> new ArrayList<>());
            for (double side = -3.4; side <= 3.41; side += 0.4) for (double on = -0.9; on < 1; on += 0.6) row.add(new Col((int) Math.floor(a.x() + Math.cos(a.h()) * on - Math.sin(a.h()) * side), (int) Math.floor(a.z() + Math.sin(a.h()) * on + Math.cos(a.h()) * side), side));
        }
        for (double d = 0; d <= k.length() + 0.2; d += 0.4) {
            double h = k.h() + k.turn() * d / r, out = 1;
            for (double side = -WIDE - out; side <= WIDE + out; side += 0.5) {
                double q = (r - side * k.turn()) * k.turn();
                int x = (int) Math.floor(mx + Math.sin(h) * q), z = (int) Math.floor(mz - Math.cos(h) * q);
                if (!seen.add(Bed.column(x, z))) continue;
                double vx = x + 0.5 - mx, vz = z + 0.5 - mz, at = Math.atan2(sx * vz - sz * vx, sx * vx + sz * vz) * k.turn() * r, off = (r - Math.hypot(vx, vz)) * k.turn();
                if (at < -1e-9 || at >= k.length() - 1e-9 || Math.abs(off) > WIDE + 0.5) continue;
                bent.get(first + Math.min(n - 1, (int) (Math.max(0, at) / k.length() * n))).add(new Col(x, z, off));
            }
        }
    }

    double s(int i) { return from[i]; }
    /** The middle of a slice. */
    Path.Spot mid(int i) { return path.at((from[i] + from[i + 1]) / 2); }
    /** Columns before or after a curve that have to be free too when it is laid. */
    List<Col> more(int i) { return rows.getOrDefault(i, List.of()); }
    int y(int i) { return Bridge.floor(mid(i).y()); }
    boolean curve(int i) { return bent.containsKey(i); }
    boolean slope(int i) { Path.Piece k = path.piece((from[i] + from[i + 1]) / 2); return k.rise() != 0 || k.first() != 0 || k.last() != 0; }

    List<Col> cols(int i) {
        List<Col> b = bent.get(i);
        if (b != null) return b;
        Path.Spot a = mid(i);
        List<Col> all = new ArrayList<>();
        for (int k = -WIDE; k <= WIDE; k++) all.add(new Col(Bridge.floor(a.x() - Math.sin(a.h()) * k), Bridge.floor(a.z() + Math.cos(a.h()) * k), k));
        return all;
    }

    /** The last place up to here where track can end. */
    int node(int i) { while (i > 0 && !ends(i)) i--; return i; }
    /** Can the track be cut before this slice? Only straight along the blocks and on a full block. */
    private boolean ends(int i) {
        if (i == count) return true;
        Path.Spot a = Path.snap(path.at(from[i]));
        Path.Piece k = path.piece(from[i]);
        if (from[i] > k.from() + 1e-6 && !k.onBlocks() && !(k.turn() == 0 && k.first() != 0 && k.first() == k.last())) return false;
        return Math.abs(a.y() - Math.round(a.y())) < 1e-6 && onGrid(a);
    }
    static boolean onGrid(Path.Spot a) {
        if (Math.abs(Math.sin(2 * a.h())) > 1e-6) return false;
        boolean x = Math.abs(Math.cos(a.h())) > 0.5;
        double along = x ? a.x() : a.z(), across = (x ? a.z() : a.x()) - 0.5;
        return Math.abs(along - Math.round(along)) < 1e-4 && Math.abs(across - Math.round(across)) < 1e-4;
    }

    /** Where the pieces of track end. */
    List<Integer> cuts() {
        TreeSet<Integer> ok = new TreeSet<>();
        for (int i = 1; i <= count; i++) if (ends(i)) ok.add(i);
        List<Integer> all = new ArrayList<>();
        int at = 0;
        while (at < count) {
            Integer next = ok.floor(at + (slope(at) ? SLOPE_PIECE : LEVEL_PIECE));
            if (next == null || next <= at) next = ok.higher(at);
            // No tiny piece at the end.
            if (next != count && count - next < 6) { Integer less = ok.floor(count - 6); if (less != null && less > at) next = less; }
            all.add(at = next);
        }
        return all;
    }
}
