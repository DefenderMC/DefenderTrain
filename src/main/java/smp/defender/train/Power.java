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
    default void take(Train t, Piece at, double much) {}
    /** Tracks, wires or friends have changed. */
    default void changed() {}
    default void close() {}
}
