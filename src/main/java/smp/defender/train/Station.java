package smp.defender.train;

import java.util.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.*;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.util.Vector;
import org.joml.Vector3f;
import smp.defender.common.Look;

/** A station sign beside the track: 3 invisible blocks with a model and texts. Players build the platform themselves. */
final class Station {
    enum Doors { NEAR, FAR, BOTH }
    static final int HIGH = 3, LONGEST_NAME = 16;
    private static final TextColor YELLOW = TextColor.color(0xF8C43C);

    final String id;
    final World world;
    final int x, y, z;
    final UUID owner;
    /** Where the one who placed it stood, as quarter turns. */
    final int turn;
    /** Not paid for, so it gives nothing back. */
    final boolean free;
    String name;
    Doors doors = Doors.NEAR;
    /** The line it belongs to now, or null when there is no track next to it. */
    Line line;
    Line.Stop stop;

    Station(String id, World world, int x, int y, int z, UUID owner, int turn, boolean free, String name) { this.id = id; this.world = world; this.x = x; this.y = y; this.z = z; this.owner = owner; this.turn = turn; this.free = free; this.name = name; }

    static Station read(String id, ConfigurationSection c) {
        World w = Bukkit.getWorld(c.getString("world", ""));
        if (w == null) return null;
        Station s = new Station(id, w, c.getInt("x"), c.getInt("y"), c.getInt("z"), UUID.fromString(c.getString("owner")), c.getInt("turn"), c.getBoolean("free"), c.getString("name"));
        s.doors = Doors.valueOf(c.getString("doors", "NEAR"));
        return s;
    }
    void write(ConfigurationSection c) {
        c.set("world", world.getName()); c.set("x", x); c.set("y", y); c.set("z", z); c.set("owner", owner.toString()); c.set("turn", turn); c.set("free", free); c.set("name", name); c.set("doors", doors.name());
    }

    Location middle() { return new Location(world, x + 0.5, y, z + 0.5); }
    boolean is(Block b) { return b.getX() == x && b.getZ() == z && b.getY() >= y && b.getY() < y + HIGH && b.getWorld().equals(world); }
    boolean loaded() { return world.isChunkLoaded(x >> 4, z >> 4); }
    void build() { for (int i = 0; i < HIGH; i++) world.getBlockAt(x, y + i, z).setType(Material.BARRIER, false); }
    void repair() { for (int i = 0; i < HIGH; i++) { Block b = world.getBlockAt(x, y + i, z); if (b.isEmpty()) b.setType(Material.BARRIER, false); } }
    String place() { return world.getName() + ";" + x + ";" + y + ";" + z; }
    static void clear(World w, int x, int y, int z) { for (int i = 0; i < HIGH; i++) { Block b = w.getBlockAt(x, y + i, z); if (b.getType() == Material.BARRIER) b.setType(Material.AIR, false); } }

    /** The model first, then name and news for both sides. */
    List<Look> looks() {
        double h = turn * Math.PI / 2;
        Vector f = new Vector(Math.cos(h), 0, Math.sin(h));
        List<Look> all = new ArrayList<>();
        all.add(Look.picture(middle().add(0, 1.5, 0), "station", Train.turn(f), new Vector3f(3)));
        // 6 pixels a letter, 40 pixels a block. The board is 3 blocks wide.
        float size = (float) Math.min(1.7, 2.7 / Math.max(1, name.length() * 6.5 / 40));
        for (int side : new int[]{1, -1}) {
            Vector to = f.clone().multiply(side);
            Location l = middle().add(to.clone().multiply(0.2));
            all.add(Look.sign(l.clone().add(0, 2.42 - 0.125 * size, 0), to, Component.text(name, NamedTextColor.WHITE, TextDecoration.BOLD), size, Color.fromARGB(0, 0, 0, 0)));
            all.add(Look.sign(l.clone().add(0, 1.62, 0), to, news(null), 0.95f, Color.fromARGB(0, 0, 0, 0)));
        }
        return all;
    }

    private Component news(Train t) {
        if (stop == null) return Component.text("NO TRACK HERE", TextColor.color(0xFF8278));
        if (t == null || t.parts < Train.READY) return Component.text("NO TRAIN YET", TextColor.color(0x8A93A8));
        double far = Math.abs(line.path.gap(t.at, stop.at()));
        if (t.comesTo(this)) return Component.text(t.driving() ? "COMING: " + Math.round(far) + " m" : "TRAIN STARTS SOON", TextColor.color(0x78DC82));
        if (far <= Line.NEAR_STOP && !t.moving()) return Component.text(t.doorsShut() ? "THE TRAIN IS HERE" : "DOORS OPEN, GET IN", TextColor.color(0x78DC82));
        return Component.text("TRAIN: " + Math.round(far) + " m", YELLOW);
    }

    void update(List<Look> looks, Train t) { if (looks.size() == 5 && looks.get(2).there()) { Component c = news(t); looks.get(2).text(c); looks.get(4).text(c); } }
}
