package smp.defender.train;

import java.util.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.*;
import org.bukkit.*;
import org.bukkit.block.*;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.type.*;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.util.Vector;
import org.joml.Vector3f;
import smp.defender.common.Look;

/** One stretch of track, laid at once and picked up at once: smooth stone slabs with rail models on top. */
final class Piece {
    /** From the bottom of the bed to the top of the rails: half a block, and 1.9 of the model's units. */
    static final double RAIL = 0.5 + 1.9 * 3 / 16;
    private static final int PLATFORM = 33;
    /** The stations of the demo line. side is 1 when the platform is on the right, seen from the start of this piece. */
    record Stop(String name, double at, int side) {}

    final String id;
    final World world;
    final UUID owner;
    final Path path;
    /** How many track items it was made of, given back when it is picked up. 0 when nobody paid. */
    final int cost;
    /** Laid by the command, with two stations. */
    final boolean demo;
    final Bed bed;
    final Map<Bed.Pos, BlockData> plan = new LinkedHashMap<>();
    final List<Stop> stops;
    /** The wire over it, or null. */
    Wire wire;

    Piece(String id, World world, UUID owner, Path path, int cost, boolean demo) {
        this.id = id; this.world = world; this.owner = owner; this.path = path; this.cost = cost; this.demo = demo;
        bed = new Bed(path);
        BlockData low = Material.SMOOTH_STONE_SLAB.createBlockData(), high = Material.SMOOTH_STONE_SLAB.createBlockData(d -> ((Slab) d).setType(Slab.Type.TOP));
        bed.slabs.forEach((p, upper) -> plan.put(p, upper ? high : low));
        stops = demo ? List.of(new Stop("RED SQUARE", Path.FIRST_STOP, 1), new Stop("WINTER PALACE", path.pieces.getLast().from() + Path.LAST_STOP, -1)) : List.of();
        for (Stop t : stops) platform(t);
    }

    static Piece read(String id, ConfigurationSection c) {
        World w = Bukkit.getWorld(c.getString("world", ""));
        if (w == null) return null;
        Piece p = new Piece(id, w, UUID.fromString(c.getString("owner")), Path.read(c.getString("path")), c.getInt("cost"), c.getBoolean("demo"));
        if (c.contains("wire")) p.wire = Wire.read(c.getString("wire"));
        return p;
    }
    void write(ConfigurationSection c) {
        c.set("world", world.getName()); c.set("owner", owner.toString()); c.set("path", path.text()); c.set("cost", cost); if (demo) c.set("demo", true); if (wire != null) c.set("wire", wire.text());
    }

    /** s blocks along a path, right of its middle, and up from the bottom of the bed. */
    static Location point(World world, Path path, double s, double right, double up) {
        Path.Spot p = path.at(s);
        return new Location(world, p.x() - Math.sin(p.h()) * right, p.y() + up, p.z() + Math.cos(p.h()) * right);
    }

    private void put(double s, int right, int up, BlockData d) {
        Location l = point(world, path, s, right, up + 0.01);
        plan.put(new Bed.Pos(l.getBlockX(), l.getBlockY(), l.getBlockZ()), d);
    }

    private void platform(Stop t) {
        BlockData under = Material.STONE_BRICKS.createBlockData(), edge = Material.SMOOTH_QUARTZ.createBlockData(), line = Material.YELLOW_CONCRETE.createBlockData(), floor = Material.LIGHT_GRAY_CONCRETE.createBlockData();
        BlockData glass = Material.LIGHT_BLUE_STAINED_GLASS.createBlockData(), post = Material.QUARTZ_PILLAR.createBlockData(), roof = Material.SMOOTH_QUARTZ_SLAB.createBlockData(), light = Material.SEA_LANTERN.createBlockData();
        for (int i = -PLATFORM; i < PLATFORM; i++) {
            double s = t.at + i + 0.5;
            int n = Math.floorMod(i, 11);
            for (int k = 3; k <= 7; k++) {
                put(s, k * t.side, 0, under);
                put(s, k * t.side, 1, k == 3 ? edge : k == 4 ? line : floor);
                if (k >= 4) put(s, k * t.side, 6, n == 5 && k == 5 ? light : roof);
            }
            for (int up = 2; up <= 5; up++) if (n == 0) put(s, 7 * t.side, up, post); else if (up == 2) put(s, 7 * t.side, up, glass);
            if (n >= 4 && n <= 6) put(s, 6 * t.side, 2, roof);
        }
        // Stairs down at both ends.
        for (int end : new int[]{-1, 1}) {
            double s = t.at + end * (PLATFORM + 0.5), h = path.at(t.at).h();
            Vector up = new Vector(Math.cos(h), 0, Math.sin(h)).multiply(-end);
            BlockFace face = up.getX() > 0.5 ? BlockFace.EAST : up.getX() < -0.5 ? BlockFace.WEST : up.getZ() > 0 ? BlockFace.SOUTH : BlockFace.NORTH;
            BlockData stairs = Material.STONE_BRICK_STAIRS.createBlockData(d -> ((Stairs) d).setFacing(face));
            for (int k = 4; k <= 6; k++) { put(s, k * t.side, 0, under); put(s, k * t.side, 1, stairs); put(s + end, k * t.side, 0, stairs); }
        }
    }

    // ---- the land

    Set<Long> chunks() {
        Set<Long> all = new LinkedHashSet<>();
        for (Bed.Pos p : plan.keySet()) all.add(Chunk.getChunkKey(p.x() >> 4, p.z() >> 4));
        for (long c : bed.way.keySet()) all.add(Chunk.getChunkKey(Bed.x(c) >> 4, Bed.z(c) >> 4));
        return all;
    }

    /** Grass and snow in the train's way, then the blocks. Never touches a block of another piece. */
    void build(Railway rail) {
        for (Map.Entry<Long, int[]> e : bed.way.entrySet()) for (int y = e.getValue()[1]; y >= e.getValue()[0]; y--) {
            Block b = world.getBlockAt(Bed.x(e.getKey()), y, Bed.z(e.getKey()));
            if (!b.isEmpty() && rail.pieceAt(b) == null) b.setType(Material.AIR, false);
        }
        plan.forEach((p, d) -> { if (rail.pieceAt(world, p, this) == null) world.getBlockAt(p.x(), p.y(), p.z()).setBlockData(d, false); });
    }

    /** After a crash the world can be a little older than the list of tracks. Only fills in air. */
    void repair(int cx, int cz) {
        plan.forEach((p, d) -> { if (p.x() >> 4 == cx && p.z() >> 4 == cz && (!demo || d instanceof Slab && bed.slabs.containsKey(p))) { Block b = world.getBlockAt(p.x(), p.y(), p.z()); if (b.isEmpty()) b.setBlockData(d, false); } });
    }

    /** Only takes away what is still the way it was built and no other piece needs. */
    void remove(Railway rail) {
        plan.forEach((p, d) -> { Block b = world.getBlockAt(p.x(), p.y(), p.z()); if (b.getType() == d.getMaterial() && rail.pieceAt(world, p, this) == null) b.setType(Material.AIR, false); });
    }

    List<Look> looks() {
        List<Look> all = new ArrayList<>();
        for (Path.Piece p : path.pieces) {
            if (p.turn() != 0 || p.rise() != 0) { rails(all, p.from(), p.to(), (int) Math.max(1, Math.round(p.length() / 3)), "rails_short", 3); continue; }
            int nine = (int) Math.floor(p.length() / 9 + 1e-6);
            double rest = p.length() - nine * 9;
            if (nine > 0) rails(all, p.from(), p.from() + nine * 9, nine, "rails", 9);
            if (rest > 1e-3) rails(all, p.from() + nine * 9, p.to(), (int) Math.max(1, Math.round(rest / 3)), "rails_short", 3);
        }
        for (Stop t : stops) for (int face : new int[]{-1, 1}) {
            Location l = point(world, path, t.at, t.side * (face < 0 ? 5.9 : 7.6), 4.1);
            Vector right = point(world, path, t.at, 1, 0).toVector().subtract(point(world, path, t.at, 0, 0).toVector());
            all.add(Look.sign(l, right.multiply(t.side * face), Component.text(" " + t.name + " ", NamedTextColor.WHITE, TextDecoration.BOLD), 4, Color.fromARGB(255, 24, 92, 196)));
        }
        return all;
    }

    /** How far away they are drawn, 1 is 64 blocks. The blocks under the rails can be seen much further. */
    private static final float RAILS = 1.25f, POLES = 1.5f;

    /** The poles, and the wire between them. */
    List<Look> wireLooks() {
        List<Look> all = new ArrayList<>();
        List<Location> at = new ArrayList<>(List.of(point(world, path, 0, 0, Wire.UP)));
        for (Wire.Pole p : wire.poles) {
            double h = path.at(p.s()).h();
            // The arm of the model points to the right.
            Vector f = new Vector(Math.cos(h), 0, Math.sin(h)).multiply(p.side() > 0 ? -1 : 1);
            Location l = point(world, path, p.s(), p.side(), Wire.UP);
            at.add(point(world, path, p.s(), 0, Wire.UP));
            switch (p.kind()) {
                case POLE, BRACKET -> all.add(Look.standing(l, p.kind() == Wire.Kind.POLE ? 8.5 : 6.5, p.kind() == Wire.Kind.POLE ? "pole" : "pole_side", Train.turn(f), new Vector3f((float) (6 * Math.abs(p.side()) / 4), 6, 6), (float) (2 * Math.abs(p.side()) + 1), 1.4f, POLES));
                case HANGER -> all.add(Look.picture(l, "hanger", Train.turn(f), new Vector3f(3, (float) (3 * p.up()), 3), 2, (float) p.up(), POLES));
                case NONE -> { }
            }
        }
        at.add(point(world, path, path.length - 1e-6, 0, Wire.UP));
        for (int i = 1; i < at.size(); i++) {
            Vector way = at.get(i).toVector().subtract(at.get(i - 1).toVector());
            // Under a ceiling there is only room for the lower wire.
            boolean low = wire.poles.get(Math.max(0, i - 2)).kind() == Wire.Kind.HANGER || wire.poles.get(Math.min(wire.poles.size() - 1, i - 1)).kind() == Wire.Kind.HANGER;
            if (way.length() > 0.01) all.add(Look.picture(at.get(i - 1).clone().add(way.clone().multiply(0.5)), low ? "wire_low" : "wire", Train.turn(way), new Vector3f(3, 3, (float) (3 * way.length() / 9)), (float) way.length() + 0.2f, 1 + (float) Math.abs(way.getY()), POLES));
        }
        return all;
    }

    private void rails(List<Look> all, double from, double to, int count, String model, double size) {
        double each = (to - from) / count;
        for (int i = 0; i < count; i++) {
            Location a = point(world, path, from + i * each, 0, RAIL), b = point(world, path, from + (i + 1) * each, 0, RAIL);
            Vector f = b.toVector().subtract(a.toVector());
            all.add(Look.picture(a.clone().add(f.clone().multiply(0.5)), model, Train.turn(f), new Vector3f(3, 3, (float) (3 * f.length() / size)), (float) f.length() + 3.5f, 0.6f + (float) Math.abs(f.getY()), RAILS));
        }
    }
}
