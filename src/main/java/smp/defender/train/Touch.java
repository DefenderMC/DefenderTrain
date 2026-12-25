package smp.defender.train;

import java.util.function.Consumer;
import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.persistence.PersistentDataType;
import smp.defender.common.Look;

/** A place that players can right-click. It is never saved in the world, so after a crash none can be left over. */
final class Touch {
    private final float wide, high;
    final Consumer<Player> click;
    private Interaction now;
    Touch(float wide, float high, Consumer<Player> click) { this.wide = wide; this.high = high; this.click = click; }

    boolean is(Entity e) { return now != null && now.equals(e); }
    void put(Location at) {
        if (now != null && now.isValid()) { if (now.getLocation().distanceSquared(at) > 0.01) now.teleport(at); return; }
        if (!at.getWorld().isChunkLoaded(at.getBlockX() >> 4, at.getBlockZ() >> 4) || !at.getChunk().isEntitiesLoaded()) return;
        remove();
        now = at.getWorld().spawn(at, Interaction.class, i -> { i.setPersistent(false); i.getPersistentDataContainer().set(Look.PART, PersistentDataType.BYTE, (byte) 1); i.setInteractionWidth(wide); i.setInteractionHeight(high); i.setResponsive(true); });
    }
    void remove() { if (now != null) now.remove(); now = null; }
}
