package smp.defender.train;

import java.util.*;

/** The wire over one piece of track. */
final class Wire {
    /** The bottom of the wire over the bottom of the bed. The roof of the train is at 5.6. */
    static final double UP = 6.6;
    static final double APART = Numbers.POLES;
    /** POLE stands on the ground, BRACKET is fixed to the bed where there is no ground, HANGER hangs from a ceiling, NONE is wire without anything because there is no room. */
    enum Kind { POLE, BRACKET, HANGER, NONE }
    /** side is how far right of the middle it stands, up how far the ceiling is over the wire. */
    record Pole(double s, Kind kind, double side, double up) {}

    final List<Pole> poles;
    /** How many poles were paid for it. */
    final int paid;
    Wire(List<Pole> poles, int paid) { this.poles = poles; this.paid = paid; }

    String text() {
        StringBuilder t = new StringBuilder().append(paid);
        for (Pole p : poles) t.append(';').append(p.s).append(' ').append(p.kind).append(' ').append(p.side).append(' ').append(p.up);
        return t.toString();
    }
    static Wire read(String text) {
        String[] all = text.split(";");
        List<Pole> poles = new ArrayList<>();
        for (int i = 1; i < all.length; i++) { String[] n = all[i].split(" "); poles.add(new Pole(Double.parseDouble(n[0]), Kind.valueOf(n[1]), Double.parseDouble(n[2]), Double.parseDouble(n[3]))); }
        return new Wire(poles, Integer.parseInt(all[0]));
    }

    /** In a curve the poles stand closer, so the straight wire between them stays over the train's arm. */
    private static double apart(Path.Piece p) { return p.turn() == 0 ? APART : Math.min(APART, Math.sqrt(2.8 * p.radius())); }

    /** Where the poles stand on a piece, evenly and half a gap from its ends, so pieces fit together. */
    static List<Double> places(Path path) {
        double all = 0;
        for (Path.Piece p : path.pieces) all += p.length() / apart(p);
        int n = Math.max(1, (int) Math.ceil(all - 1e-6));
        List<Double> at = new ArrayList<>();
        double done = 0;
        for (Path.Piece p : path.pieces) {
            double here = p.length() / apart(p);
            while (at.size() < n && (at.size() + 0.5) * all / n <= done + here + 1e-9) at.add(p.from() + ((at.size() + 0.5) * all / n - done) * apart(p));
            done += here;
        }
        return at;
    }
}
