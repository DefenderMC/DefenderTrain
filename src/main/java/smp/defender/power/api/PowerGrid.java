package smp.defender.power.api;

import java.util.UUID;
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

    // ---- since 1.3

    /** Something that uses the power of a house. It hears at once whether there is some. */
    void join(PowerPlace place);
    void leave(PowerPlace place);
    /** Why this place has no power right now, for people, or null. Cheap. */
    String missing(PowerPlace place);
    /** Takes power from the house. Works also when no player is near. @return how much there really was, 0 without power */
    double take(PowerPlace place, double much);
    /** May who use and change the things of this owner, because the owner made them a friend? The lists are the ones of the trains. False for the owner. */
    boolean friend(UUID owner, UUID who);
}
