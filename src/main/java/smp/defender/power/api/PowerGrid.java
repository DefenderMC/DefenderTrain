package smp.defender.power.api;

import org.bukkit.block.Block;

/**
 * How other plugins get power from the power stations. Ask for it with Bukkit.getServicesManager().load(PowerGrid.class), on the server's main thread.
 * Power is counted in blocks of driving, because the train came first: a train at full speed uses 30 in a second.
 */
public interface PowerGrid {
    /** Joins a net, for example a wire over a railway. */
    void add(PowerNet net);
    void remove(PowerNet net);
    /** Something in a net was built or taken away, or somebody has new friends. Not for every tick: everything is joined again. */
    void changed();
    /** Is this block a part of a machine? */
    boolean machine(Block b);
}
