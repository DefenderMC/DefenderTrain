package smp.defender.train;

import java.util.*;
import org.bukkit.*;
import org.bukkit.block.Block;

/**
 * A place where a train stood with solid walls. It stays on the list until the server closes normally,
 * so walls that a crash left in the saved world can be found and taken away. It does not need the track, which may be gone by then.
 */
final class Spot {
    static final List<Shape.Cell> CELLS = Shape.cells();
    final World world;
    /** The middle of the train on the bed, and where its front looks along the blocks. */
    private final double x, z;
    private final int y, fx, fz;
    /** The steps stand outside the track's own space, so only those that were really placed may ever be taken away. */
    final Set<Integer> steps = new TreeSet<>();

    private Spot(World world, double x, int y, double z, int fx, int fz) { this.world = world; this.x = x; this.y = y; this.z = z; this.fx = fx; this.fz = fz; }

    static Spot of(Line line, double at) {
        Path.Spot p = line.path.at(at);
        return new Spot(line.world, Math.round(p.x() * 2) / 2.0, (int) Math.round(p.y()), Math.round(p.z() * 2) / 2.0, (int) Math.round(Math.cos(p.h())), (int) Math.round(Math.sin(p.h())));
    }

    boolean same(Spot o) { return world.equals(o.world) && x == o.x && y == o.y && z == o.z && fx == o.fx && fz == o.fz; }

    private double[] place(Shape.Cell c) { double f = Shape.HALF - c.t() - 0.5; return new double[]{x + fx * f - fz * c.side(), z + fz * f + fx * c.side()}; }
    Block block(Shape.Cell c) { double[] p = place(c); return world.getBlockAt((int) Math.floor(p[0]), y + c.up() + 1, (int) Math.floor(p[1])); }
    boolean isLoaded(Shape.Cell c) { double[] p = place(c); return world.isChunkLoaded((int) Math.floor(p[0]) >> 4, (int) Math.floor(p[1]) >> 4); }

    Set<Long> chunks() {
        Set<Long> all = new HashSet<>();
        for (Shape.Cell c : CELLS) { double[] p = place(c); all.add(Chunk.getChunkKey((int) Math.floor(p[0]) >> 4, (int) Math.floor(p[1]) >> 4)); }
        return all;
    }

    /** Takes the walls away. The land has to be loaded. */
    void clear() {
        for (int i = 0; i < CELLS.size(); i++) if (!CELLS.get(i).step() || steps.contains(i)) { Block b = block(CELLS.get(i)); if (b.getType() == Material.BARRIER) b.setType(Material.AIR, false); }
    }

    boolean loaded() {
        for (Shape.Cell c : CELLS) if (!isLoaded(c)) return false;
        return true;
    }

    String text() {
        StringBuilder t = new StringBuilder(world.getName() + ";" + x + ";" + y + ";" + z + ";" + fx + ";" + fz + ";");
        for (int i : steps) t.append(i).append(' ');
        return t.toString().trim();
    }

    static Spot read(String text) {
        String[] p = text.split(";");
        World w = Bukkit.getWorld(p[0]);
        if (w == null) return null;
        Spot s = new Spot(w, Double.parseDouble(p[1]), Integer.parseInt(p[2]), Double.parseDouble(p[3]), Integer.parseInt(p[4]), Integer.parseInt(p[5]));
        if (p.length > 6) for (String i : p[6].split(" ")) if (!i.isEmpty()) s.steps.add(Integer.parseInt(i));
        return s;
    }
}
