package smp.defender.power.api;

import java.util.*;
import java.util.function.Predicate;
import org.bukkit.Location;
import org.bukkit.block.Block;

/** Something that brings power from a transformer to those who use it: the wire over a railway, and later maybe cables to houses. */
public interface PowerNet {
    /** A place where the cable of a transformer can hang. part is whatever the net needs to know it again. */
    record Hook(Location at, Object part) {}
    /** A power station that hangs on this net. */
    record Join(PowerSource from, Hook hook) {}
    /** How much of the net has power from one station, of how much, in blocks, and what is wrong with it, for people. */
    record Reach(double powered, double whole, List<String> problems) {}

    /** The nearest place within that many blocks where a power station of this owner may join, or null. */
    Hook nearest(Location transformer, double most, UUID owner);
    /**
     * Does this net say which places get their power together? Then small power houses take the place of the old cable, one line after the other: a line that hung on a transformer before keeps it
     * until a small power house is connected to it, and new lines need a small power house. With false every transformer joins the nearest place by itself, as in 1.0.
     */
    default boolean knowsLines() { return false; }
    /** The names of all tracks that get power together with this place, the same ones that joined() would give power to. They have to be the same names after a restart. */
    default Set<String> line(Hook hook) { return Set.of(); }
    /** The nearest place that also fits, or null. */
    default Hook nearest(Location from, double most, UUID owner, Predicate<Hook> fits) { Hook h = nearest(from, most, owner); return h != null && fits.test(h) ? h : null; }

    /** Everything was joined again. These are all power stations on this net now. */
    void joined(List<Join> all);
    Reach reach(PowerSource from);
    /** Who drives on the power of this source now, one line for each, for the screen of a train depot. Since 3.2. */
    default List<String> users(PowerSource from) { return List.of(); }
    /** What to do when no place is near, for people. */
    String help();

    /** Why no machine can stand here, or null. */
    String inTheWay(Block b);
    /** Does this barrier or barrel belong to the plugin of this net? Then it is never taken away or clicked here. */
    boolean owns(Block b);
    /** Who may use the machines of this player too. */
    Set<UUID> friends(UUID owner);
}
