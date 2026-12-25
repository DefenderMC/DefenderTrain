package smp.defender.common;

import java.util.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.*;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.inventory.*;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

/** Something players craft and place. All of them are echo shards underneath, like the drill, because those do nothing when used. */
public interface Part {
    String id();
    String label();
    int stack();
    String[] help();
    NamespacedKey key();

    /** What it costs. The letters are in a table, p is any planks. */
    record Cost(int makes, String... rows) {}

    static NamespacedKey key(String id) { return Keys.of("train_" + id); }

    /** Changing the name or the help here means that old and new ones do not stack anymore. */
    default ItemStack make(int count) {
        ItemStack i = new ItemStack(Material.ECHO_SHARD, count);
        i.editMeta(m -> {
            m.itemName(Component.text(label(), NamedTextColor.AQUA));
            m.lore(Arrays.stream(help()).map(t -> (Component) Component.text(t, NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false)).toList());
            m.setItemModel(new NamespacedKey("stalin", "train_item_" + id()));
            m.setMaxStackSize(stack());
            m.getPersistentDataContainer().set(key(), PersistentDataType.BYTE, (byte) 1);
        });
        return i;
    }

    default boolean is(ItemStack i) { return i != null && i.getType() == Material.ECHO_SHARD && i.hasItemMeta() && i.getPersistentDataContainer().has(key()); }
    static <T extends Part> T of(ItemStack i, T[] all) { if (i != null && i.getType() == Material.ECHO_SHARD) for (T t : all) if (t.is(i)) return t; return null; }

    /** What does not fit falls on the ground. */
    default void give(Player p, int n) {
        for (; n > 0; n -= stack()) for (ItemStack left : p.getInventory().addItem(make(Math.min(n, stack()))).values()) p.getWorld().dropItem(p.getLocation(), left);
    }

    default void recipe(Plugin plugin, Cost cost, Map<Character, Material> letters) {
        ShapedRecipe r = new ShapedRecipe(key(), make(cost.makes()));
        r.shape(cost.rows());
        for (char c : String.join("", cost.rows()).toCharArray()) if (c == 'p') r.setIngredient(c, new RecipeChoice.MaterialChoice(Tag.PLANKS)); else if (c != ' ') r.setIngredient(c, letters.get(c));
        plugin.getServer().removeRecipe(key());
        plugin.getServer().addRecipe(r);
    }
}
