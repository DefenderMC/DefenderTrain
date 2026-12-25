package smp.defender.common;

import org.bukkit.NamespacedKey;

/**
 * Names that are saved in items, blocks and chunks. They still start with "stalinradio", from when everything was one plugin,
 * so things that players already own and placed keep working. Never change this.
 */
public final class Keys {
    public static final String SPACE = "stalinradio";
    private Keys() {}
    public static NamespacedKey of(String name) { return new NamespacedKey(SPACE, name); }
}
