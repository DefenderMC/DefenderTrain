package smp.defender.train;

import java.util.*;
import smp.defender.train.Path.Spot;

/** Joins pieces of track that touch into one line. Only maths, so it can be tested without a server. */
final class Chain<T> {
    /** One piece in the line. back means that the line runs through it from its end to its start. */
    record Link<T>(T piece, boolean back, double from, double length) {
        /** From a place in the piece to a place in the line, and the other way. */
        double inLine(double inPiece) { return from + (back ? length - inPiece : inPiece); }
        double inPiece(double inLine) { return back ? length - (inLine - from) : inLine - from; }
    }
    /** An end of a piece, looking away from it. last is true for the end of its path, false for the start. */
    record End<T>(T piece, boolean last, Spot spot) {}

    /** All ends of all pieces, by where they are and where they look. */
    static final class Ends<T> {
        private final Map<String, End<T>> all = new LinkedHashMap<>();
        void add(T piece, String world, Path p) {
            for (End<T> e : List.of(new End<>(piece, false, p.start.turned()), new End<>(piece, true, p.end))) all.put(key(world, e.spot, 0), e);
        }
        private static String key(String world, Spot s, int more) {
            return world + ' ' + Math.round(s.x() * 2) + ' ' + Math.round(s.z() * 2) + ' ' + Math.round(s.y()) + ' ' + Math.floorMod(Math.round(s.h() / (Math.PI / 2)) + more, 4L);
        }
        /** The end that this one touches, or null when it is open. */
        End<T> other(String world, Spot s) { return all.get(key(world, s, 2)); }
        List<End<T>> open(String world) { return all.entrySet().stream().filter(e -> e.getKey().startsWith(world + ' ') && other(world, e.getValue().spot) == null).map(Map.Entry::getValue).toList(); }
    }

    final List<Link<T>> links = new ArrayList<>();
    final Path path;

    /** The whole line that a piece is in, running the same way as that piece, or the other way when against. */
    Chain(Ends<T> ends, String world, T piece, boolean against, Map<T, Path> paths) {
        // Back to where the line starts, or once around.
        T first = piece;
        boolean back = against;
        while (true) {
            Path p = paths.get(first);
            End<T> e = ends.other(world, back ? p.end : p.start.turned());
            if (e == null) break;
            first = e.piece;
            back = !e.last;
            if (first.equals(piece)) break;
        }
        Path line = null;
        T now = first;
        boolean turned = back;
        while (true) {
            Path p = turned ? paths.get(now).reversed() : paths.get(now);
            if (line == null) line = new Path(p.start);
            links.add(new Link<>(now, turned, line.length, p.length));
            line.append(p);
            End<T> e = ends.other(world, p.end);
            if (e == null) break;
            if (e.piece.equals(first)) { line.close(); break; }
            now = e.piece;
            turned = e.last;
        }
        path = line;
    }

    Link<T> link(T piece) { for (Link<T> l : links) if (l.piece.equals(piece)) return l; return null; }
    Link<T> at(double s) {
        s = path.wrap(s);
        for (Link<T> l : links) if (s < l.from + l.length) return l;
        return links.getLast();
    }
}
