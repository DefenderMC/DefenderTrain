package smp.defender.train;

import java.util.*;

/** Something that is built block by block. The world is behind an interface, so this can be tested without a server. */
abstract class Work {
    /** FREE can be built in. PLANT is grass, snow and leaves. THING is something small that somebody may have put there. TRACK is where another train drives. */
    enum Kind { FREE, WATER, PLANT, THING, SOLID, TRACK, FAR }
    /** What to do with a block. MAIN and SECOND are the player's blocks. SLAB and STAIRS are made of them. FILL closes a hole with stone, FLOOR too, but it may be taken away again. LIGHT is left out when there is none, LAMP is a normal block then. RAIL is a wall or a fence along way. */
    enum Act { MAIN, SECOND, SLAB, STAIRS, FILL, FLOOR, LIGHT, LAMP, RAIL, DIG }
    record Op(int x, int y, int z, Act act, double way) { Op(int x, int y, int z, Act act) { this(x, y, z, act, 0); } }

    interface Land {
        Kind at(int x, int y, int z);
        /** What it is called, for the text. */
        String name(int x, int y, int z);
        int bottom();
        /** Puts a block that the player gave. False when there is none left. */
        boolean put(Op op);
        void clear(int x, int y, int z);
        /** Lays this track. Returns what is wrong, or null. */
        String lay(Path part);
        /** A block that the land made by itself. */
        boolean natural(int x, int y, int z);
        /** Water or lava. */
        boolean liquid(int x, int y, int z);
        /** Sand and gravel. */
        boolean loose(int x, int y, int z);
        /** Takes the block into the store. */
        void dig(int x, int y, int z);
        /** Why this block has to stay and what to do about it, or null. Chests, spawners and what can't be broken. */
        String hard(int x, int y, int z);
        /** Is it the wood of a tree that grew here? */
        boolean tree(int x, int y, int z);
        /** Takes the whole tree away, with its leaves. */
        void fell(int x, int y, int z);
        /** Is a lamp here already? */
        boolean lit(int x, int y, int z);
        boolean hasLight();
        /** Uses fuel for one slice. False when there is none. */
        boolean burn();
    }
    /** What it takes from here on. sure is false when a part of the land could not be seen. */
    record Need(int main, int second, int coal, int lights, int track, boolean sure) {}

    /** The next slice that is not done yet, and how many there are. */
    int next, length;
    /** Why it stopped by itself, or null. */
    String stop;
    /** It waits because the land is not there. */
    boolean waits;
    protected Deque<Op> queue;
    /** What somebody may have built and it will dig through, and where the first of it is. Only after a look. */
    final Set<String> takes = new LinkedHashSet<>();
    String takesAt;
    /** The widest gap without ground, and the slice where it begins. */
    int gap, gapAt;

    protected void note(Land land, int x, int y, int z) { if (takes.size() < 5) takes.add(land.name(x, y, z)); if (takesAt == null) takesAt = x + " " + y + " " + z; }

    boolean done() { return next >= length; }
    /** What to do for one slice, or null when it can't: then stop or waits says why. onlyLook changes nothing. */
    protected abstract List<Op> plan(Land land, int i, boolean onlyLook);
    /** Something else that has to be done first in this step. */
    protected boolean before(Land land) { return false; }
    abstract Need need(Land land);

    static boolean open(Kind k) { return k == Kind.FREE || k == Kind.WATER || k == Kind.PLANT; }

    /** Changes at most so many blocks, and never goes on to the next slice in the same step. */
    void step(Land land, int most) {
        stop = null;
        waits = false;
        if (done() || before(land)) return;
        if (queue == null) {
            List<Op> all = plan(land, next, false);
            if (all == null) return;
            queue = new ArrayDeque<>(all);
        }
        while (most > 0 && !queue.isEmpty()) {
            Op c = queue.peek();
            Kind k = land.at(c.x, c.y, c.z);
            if (k == Kind.FAR) { waits = true; return; }
            boolean did = false;
            switch (c.act) {
                case DIG -> {
                    if (k == Kind.FREE) break;
                    if (!take(land, k, c.x, c.y, c.z)) { queue = null; return; }
                    did = true;
                }
                case FILL, FLOOR -> {
                    boolean wet = land.liquid(c.x, c.y, c.z), take = k == Kind.THING || land.loose(c.x, c.y, c.z);
                    if (!wet && !take && !open(k) || k == Kind.TRACK || !open(k) && land.hard(c.x, c.y, c.z) != null) break;
                    if (take) land.dig(c.x, c.y, c.z);
                    if (!land.put(c)) { stop = "It has no stone for the floor. Put a stack of any full blocks in"; return; }
                    did = true;
                }
                case LIGHT -> did = lamp(land, c, k);
                default -> { if (open(k)) { if (!land.put(c)) { stop = "No blocks left"; return; } did = true; } }
            }
            if (did) most--;
            queue.poll();
        }
        if (queue.isEmpty()) { queue = null; next++; }
    }

    /** Takes a block away. False when it has to stay: somebody has put it there since it looked. */
    protected boolean take(Land land, Kind k, int x, int y, int z) {
        String hard = k == Kind.TRACK ? blocked(land, k, x, y, z) : k == Kind.PLANT ? null : land.hard(x, y, z);
        if (hard != null) { stop = hard; return false; }
        if (k == Kind.PLANT || land.liquid(x, y, z)) land.clear(x, y, z); else if (land.tree(x, y, z)) land.fell(x, y, z); else land.dig(x, y, z);
        return true;
    }

    /** In a wall it takes the place of a block of stone. */
    private boolean lamp(Land land, Op c, Kind k) {
        if (land.lit(c.x, c.y, c.z) || !land.hasLight()) return false;
        if (!open(k)) { if (k != Kind.SOLID || !land.natural(c.x, c.y, c.z)) return false; land.dig(c.x, c.y, c.z); }
        return land.put(c);
    }

    static String blocked(Land land, Kind k, int x, int y, int z) { return "In the way at " + x + " " + y + " " + z + ": " + (k == Kind.TRACK ? "another track" : land.name(x, y, z)); }

    /** The first thing in the way that can be seen from here, or null. Changes nothing. */
    String inTheWay(Land land) {
        String was = stop, found = null;
        boolean wait = waits;
        takes.clear();
        takesAt = null;
        gap = 0;
        for (int i = next; i < length && found == null; i++) { stop = null; plan(land, i, true); found = stop; }
        stop = was;
        waits = wait;
        return found;
    }
}
