package smp.defender.power.api;

import java.util.UUID;
import org.bukkit.Location;

/**
 * Something of another plugin that uses the power of a house, like a lamp does: a lift, and later maybe a door or a heater. Since 1.3.
 * It belongs to the nearest house box within 16 blocks whose owner is the same player or a friend. Give it to PowerGrid.join. It is not saved here, so join it again after every start.
 */
public interface PowerPlace extends PowerUser {
    /** The block where it is. Asked only once, in join. */
    Location at();
    UUID owner();
    /**
     * Called in join, and later whenever something is different. Only looked at once a second, and only while a player is near, so what counts in the end is what take gives.
     * @param why why there is no power, for people. Null when there is some
     */
    void power(boolean on, String why);
}
