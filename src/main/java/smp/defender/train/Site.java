package smp.defender.train;

import java.util.*;

/**
 * The small station: a platform 44 long and 4 wide with stairs, benches, lamps and a roof. It fits all doors of a train that stands in its middle.
 * First it clears its place. Where there is no ground it gets a full floor, supports and a railing instead of the stairs.
 */
final class Site extends Work {
    static final int HALF = 22;
    private static final int A = -HALF, B = HALF, ROOM = 5, DEEPEST = 24;
    private static final int[] PIERS = {A + 5, A + 16, A + 27, A + 38};
    final Path.Spot middle;
    /** 1 is right of the track, seen along it. */
    final int side;
    final boolean roof;
    /** For every row from A - 1 to B: is there no ground? The first and the last one stand for the stairs. Null until it has seen the land. */
    private boolean[] air;
    private final List<List<Op>> layers = new ArrayList<>();
    private final List<Op> built = new ArrayList<>();
    /** What people walk in and what the platform needs. All of it is cleared. */
    private final List<int[]> room = new ArrayList<>();
    /** So many layers only clear. */
    private int clearing;

    /** started: the place was cleared already, before a restart. */
    Site(Path.Spot middle, int side, boolean roof, String air, boolean started) {
        this.middle = middle;
        this.side = side;
        this.roof = roof;
        length = 1;
        if (air == null || air.length() != B - A + 2) return;
        this.air = new boolean[air.length()];
        for (int i = 0; i < this.air.length; i++) this.air[i] = air.charAt(i) == '1';
        draw();
        if (started) next = clearing;
    }

    /** What has to be saved: where there is no ground. Later its own blocks are there, so it can't be seen anymore. */
    String air() { if (air == null) return null; StringBuilder t = new StringBuilder(); for (boolean b : air) t.append(b ? '1' : '0'); return t.toString(); }
    boolean cleared() { return air != null && next >= clearing; }
    boolean high() { return air != null && air[HALF + 1]; }
    private boolean air(int s) { return air[s - A + 1]; }

    private int[] block(int s, int x) {
        double d = s + 0.5, sin = Math.sin(middle.h()), cos = Math.cos(middle.h()), k = x * side;
        return new int[]{Bridge.floor(middle.x() + cos * d - sin * k), Bridge.floor(middle.y()), Bridge.floor(middle.z() + sin * d + cos * k)};
    }
    private Op op(int s, int x, int y, Act act, double way) { int[] p = block(s, x); return new Op(p[0], p[1] + y, p[2], act, way); }
    private void add(int s, int x, int y, Act act) { built.add(op(s, x, y, act, middle.h())); }
    /** way is where the stairs go up: 1 along the track, -1 against it. */
    private void stairs(int s, int x, int y, int way) { built.add(op(s, x, y, Act.STAIRS, way > 0 ? middle.h() : middle.h() + Math.PI)); }

    /** Looks once where there is ground. False when the land is not there. */
    private boolean prepare(Land land) {
        if (air != null) return true;
        boolean[] all = new boolean[B - A + 2];
        for (int s = A - 2; s <= B + 1; s++) for (int x = 3; x <= 6; x++) {
            int[] p = block(s, x);
            boolean none = true;
            for (int d = 1; d <= 2; d++) { Kind k = land.at(p[0], p[1] - d, p[2]); if (k == Kind.FAR) return false; none &= open(k) || k == Kind.THING || k == Kind.SOLID && land.tree(p[0], p[1] - d, p[2]); }
            if (none) all[Math.clamp(s, A - 1, B) - A + 1] = true;
        }
        air = all;
        draw();
        return true;
    }

    private void draw() {
        int c = A + 12;
        boolean lo = air(A - 1), hi = air(B);
        for (int s = A; s < B; s++) for (int x = 3; x <= 6; x++) { if (x == 3 || x == 6 || s == A || s == B - 1 || air(s)) add(s, x, 0, Act.MAIN); add(s, x, 1, x == 3 ? Act.SECOND : Act.MAIN); }
        for (int x = 3; x <= 6; x++) {
            if (!lo) { add(A - 1, x, 0, Act.MAIN); stairs(A - 2, x, 0, 1); stairs(A - 1, x, 1, 1); }
            if (!hi) { add(B, x, 0, Act.MAIN); stairs(B + 1, x, 0, -1); stairs(B, x, 1, -1); }
        }
        for (int s : new int[]{c + 7, c + 8, c + 12, c + 13}) add(s, 6, 2, Act.SLAB);
        if (roof) {
            for (int y = 2; y <= 4; y++) for (int s = c; s < c + 21; s += 5) add(s, 6, y, Act.MAIN);
            for (int s = c - 1; s < c + 22; s++) for (int x = 3; x <= 6; x++) add(s, x, 5, Act.SLAB);
            for (int s : new int[]{c + 3, c + 10, c + 17}) add(s, 4, 4, Act.LIGHT);
        } else for (int s : new int[]{c + 3, c + 10, c + 17}) add(s, 6, 2, Act.LIGHT);
        // The railing, only where nothing else stands.
        Set<List<Integer>> taken = new HashSet<>();
        for (Op o : built) taken.add(List.of(o.x(), o.y(), o.z()));
        for (int s = A; s < B; s++) for (int x = 3; x <= 6; x++) {
            boolean end = s == A && lo || s == B - 1 && hi;
            if (!end && !(x == 6 && air(s))) continue;
            Op o = op(s, x, 2, Act.RAIL, x == 6 && !end ? middle.h() : middle.h() + Math.PI / 2);
            if (taken.add(List.of(o.x(), o.y(), o.z()))) built.add(o);
        }
        built.sort(Comparator.comparingInt(Op::y));
        for (int s = lo ? A : A - 2; s < (hi ? B : B + 2); s++) for (int x = 3; x <= 6; x++) for (int up = 0; up <= ROOM; up++) { int[] p = block(s, x); room.add(new int[]{p[0], p[1] + up, p[2], up}); }
        layers.add(List.of());
        for (int i = 0; i < room.size(); i += 60) layers.add(room.subList(i, Math.min(room.size(), i + 60)).stream().map(p -> new Op(p[0], p[1], p[2], Act.DIG)).toList());
        clearing = layers.size();
        for (int i = 0; i < built.size(); i += 20) layers.add(built.subList(i, Math.min(built.size(), i + 20)));
        length = layers.size() + PIERS.length;
    }

    List<Op> all() { return built; }

    /** Under the edge of the platform: a pillar, or where the ground is too far down something that holds on to the bridge. */
    private List<Op> pier(Land land, int s) {
        List<Op> all = new ArrayList<>();
        if (!air(s) && !air(s + 1)) return all;
        int[] p = block(s, 5);
        int deep = 1;
        while (deep <= DEEPEST && open(land.at(p[0], p[1] - deep, p[2]))) deep++;
        for (int q = s; q <= s + 1; q++) {
            if (deep <= DEEPEST) { for (int x = 5; x <= 6; x++) for (int d = 1; d <= DEEPEST; d++) { Op o = op(q, x, -d, Act.MAIN, 0); if (!open(land.at(o.x(), o.y(), o.z()))) break; all.add(o); } }
            else for (int d = 1; d <= 3; d++) for (int x = 3; x <= 7 - d; x++) all.add(op(q, x, -d, Act.MAIN, 0));
        }
        return all;
    }

    /** Closes off water, lava, sand and gravel around the room. */
    private List<Op> shell(Land land) {
        List<Op> all = new ArrayList<>();
        int from = air(A - 1) ? A : A - 2, to = air(B) ? B - 1 : B + 1;
        for (int s = from - 1; s <= to + 1; s++) for (int x = 3; x <= 7; x++) for (int up = 0; up <= ROOM + 1; up++) {
            boolean end = s < from || s > to, wall = x == 7, top = up > ROOM, low = up == 0 && x > 3 && x < 6 && !end;
            if ((end ? 1 : 0) + (wall ? 1 : 0) + (top ? 1 : 0) != 1 && !low || end && x == 3) continue;
            Op o = op(s, x, up, Act.FILL, 0);
            Kind k = land.at(o.x(), o.y(), o.z());
            if (land.liquid(o.x(), o.y(), o.z()) || land.loose(o.x(), o.y(), o.z())) { all.add(o); continue; }
            if (!open(k) || up == 0) continue;
            for (int[] d : new int[][]{{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, 0, 1}, {0, 0, -1}}) if (land.liquid(o.x() + d[0], o.y() + d[1], o.z() + d[2])) { all.add(o); break; }
        }
        return all;
    }

    /** Everything that has to go first, not only the first thing. */
    private boolean clear(Land land) {
        List<String> all = new ArrayList<>();
        for (int[] p : room) {
            Kind k = land.at(p[0], p[1], p[2]);
            if (k == Kind.FAR) { waits = true; return false; }
            if (k == Kind.FREE || k == Kind.PLANT) continue;
            if (k == Kind.TRACK) all.add("a track or its wire at " + p[0] + " " + p[1] + " " + p[2]);
            else if (land.hard(p[0], p[1], p[2]) != null) all.add(land.name(p[0], p[1], p[2]) + " at " + p[0] + " " + p[1] + " " + p[2]);
            else if (p[3] > 0 && !land.liquid(p[0], p[1], p[2]) && !land.natural(p[0], p[1], p[2]) && !land.tree(p[0], p[1], p[2])) note(land, p[0], p[1], p[2]);
        }
        if (all.isEmpty()) return true;
        stop = "Take this away first: " + String.join(", ", all.subList(0, Math.min(6, all.size()))) + (all.size() > 6 ? " and " + (all.size() - 6) + " more" : "") + ". Then go on";
        return false;
    }

    @Override void step(Land land, int most) { if (!prepare(land)) { stop = null; waits = true; return; } super.step(land, most); }

    @Override String inTheWay(Land land) {
        takes.clear();
        takesAt = null;
        if (cleared() || !prepare(land)) return null;
        String was = stop;
        boolean wait = waits;
        stop = null;
        clear(land);
        String found = stop;
        stop = was;
        waits = wait;
        return found;
    }

    @Override protected List<Op> plan(Land land, int i, boolean onlyLook) {
        if (i < clearing) {
            if (!clear(land)) return null;
            if (i == 0) return shell(land);
            // At the level of the track the ground may stay. Only what is not solid has to go there.
            int low = Bridge.floor(middle.y());
            return layers.get(i).stream().filter(o -> o.y() > low || land.at(o.x(), o.y(), o.z()) == Kind.THING || land.tree(o.x(), o.y(), o.z())).toList();
        }
        if (i >= layers.size()) return pier(land, PIERS[i - layers.size()]);
        for (Op o : layers.get(i)) if (land.at(o.x(), o.y(), o.z()) == Kind.FAR) { waits = true; return null; }
        return layers.get(i);
    }

    @Override Need need(Land land) {
        if (!prepare(land)) return new Need(0, 0, 0, 0, 0, false);
        int main = 0, second = 0, lights = 0, low = Bridge.floor(middle.y());
        boolean sure = true;
        for (int i = Math.max(next, clearing); i < length; i++) for (Op c : i < layers.size() ? layers.get(i) : pier(land, PIERS[i - layers.size()])) {
            Kind k = land.at(c.x(), c.y(), c.z());
            // What stands on the platform now is cleared first.
            if (k == Kind.FAR) sure = false; else if (!open(k) && !(next < clearing && c.y() > low)) continue;
            switch (c.act()) { case SECOND, SLAB -> second++; case LIGHT -> lights++; default -> main++; }
        }
        return new Need(main, second, 0, lights, 0, sure);
    }
}
