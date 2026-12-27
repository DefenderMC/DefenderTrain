package smp.defender.train;

import org.bukkit.block.Block;

/** Where trains get power from. The trains know only this, so they also work without the plugin DefenderPower. Only PowerLink may use that plugin's code. */
interface Power {
    /** Without power stations. */
    Power NONE = new Power() {};

    /** Is there a plugin with power stations? */
    default boolean there() { return false; }
    /** Is this block a machine of a power station? */
    default boolean machine(Block b) { return false; }
    /** Is a power station joined to the wire of this track, also one that is off or empty? */
    default boolean joined(Piece p) { return false; }
    /** Does a wire get its power from a small power house beside the track? Before DefenderPower 1.1 a transformer joined the wire by itself. */
    default boolean small() { return false; }
    /** What all power stations together have for this track. */
    default double stored(Piece p) { return 0; }
    /** Does this track belong to a train depot of DefenderPower 3.2 or later? */
    default boolean depot(Piece p) { return false; }
    /** Does the power of this track come from the battery of a depot now? */
    default boolean battery(Piece p) { return false; }
    /** Why there is no power on this track, when the power station knows it better, or null. */
    default String why(Piece p) { return null; }
    /** Can a train depot be built? */
    default boolean depots() { return false; }
    default void take(Train t, Piece at, double much) {}
    /** Tracks, wires or friends have changed. */
    default void changed() {}
    default void close() {}
}
