package smp.defender.common;

import java.util.*;
import java.util.function.Function;
import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Pictures that stand still: rails, stations and machines. They are never saved in the world. Whenever their land is loaded they are put there again,
 * so after a crash none can be missing or left over.
 */
public final class Look {
    /** Marks everything that these plugins put in the world. */
    public static final NamespacedKey PART = Keys.of("train_part");

    /** The turn that makes a picture look along f, also up and down. */
    public static Quaternionf turn(Vector f) { return new Quaternionf().rotationY((float) Math.atan2(f.getX(), f.getZ())).rotateX((float) -Math.atan2(f.getY(), Math.hypot(f.getX(), f.getZ()))); }

    /** The picture items that the displays show. */
    public static ItemStack item(String model) {
        ItemStack i = new ItemStack(Material.PAPER);
        i.editMeta(m -> m.setItemModel(new NamespacedKey("stalin", "train_" + model)));
        return i;
    }

    private final Location at;
    private final Function<Location, Display> make;
    private Display now;
    /** The picture it shows, when that can change. */
    private String model;
    /** Goes from 0 to -1 and back, because the games only start a new turn when this number changes. */
    private int late;

    private Look(Location at, Function<Location, Display> make) { this.at = at; this.make = make; }

    public boolean there() { return now != null && now.isValid(); }
    private void check() {
        if (there() || !at.getWorld().isChunkLoaded(at.getBlockX() >> 4, at.getBlockZ() >> 4) || !at.getChunk().isEntitiesLoaded()) return;
        now = make.apply(at);
        if (model != null && now instanceof ItemDisplay d) d.setItemStack(item(model));
    }
    public void remove() { if (now != null) now.remove(); now = null; }
    public void show(String name) { if (name.equals(model)) return; model = name; if (there() && now instanceof ItemDisplay d) d.setItemStack(item(name)); }
    /** Turns to there over that many ticks. The players' games do the movement. */
    public void glide(Quaternionf turn, int ticks) { if (!there()) return; Transformation t = now.getTransformation(); now.setInterpolationDelay(late = -1 - late); now.setInterpolationDuration(ticks); now.setTransformation(new Transformation(t.getTranslation(), turn, t.getScale(), t.getRightRotation())); }
    public void text(net.kyori.adventure.text.Component t) { if (there() && now instanceof TextDisplay d && !t.equals(d.text())) d.text(t); }

    public static Look picture(Location at, String model, Quaternionf turn, Vector3f size) { return picture(at, model, turn, size, 0, 0, 2); }
    /**
     * wide and high are the box that it fills, from its place upwards. The players' games leave out what is not in view, but only when they know the box.
     * With 0 it is always drawn, also behind the player. range is how far away it is drawn, 1 is 64 blocks.
     */
    public static Look picture(Location at, String model, Quaternionf turn, Vector3f size, float wide, float high, float range) { return new Look(at, l -> make(l, 0, model, turn, size, wide, high, range)); }

    /**
     * A cable in the air: way is from one end to the other, sag how far it hangs down, at is the middle between the ends. The display is put at its lowest place,
     * because the box only goes up from there. When there is no air it stays in the middle and is always drawn, so it can never go missing or get dark.
     */
    public static Look hanging(Location at, Vector way, double sag, String model, Quaternionf turn, Vector3f size, float range) {
        double half = Math.abs(way.getY()) / 2, down = half + sag + 0.3;
        float wide = (float) Math.max(Math.abs(way.getX()), Math.abs(way.getZ())) + 2;
        return new Look(at, l -> l.clone().subtract(0, down, 0).getBlock().getType().isAir() ? make(l, down, model, turn, size, wide, (float) (down + half + 0.5), range) : make(l, 0, model, turn, size, 0, 0, range));
    }

    /** Something that stands on the ground under this place, at most that far under it. Its box has to begin at its foot. */
    public static Look standing(Location at, double most, String model, Quaternionf turn, Vector3f size, float wide, float over, float range) {
        return new Look(at, l -> {
            double down = 0;
            while (down + 0.5 <= most && l.clone().subtract(0, down + 0.5, 0).getBlock().isPassable()) down += 0.5;
            return make(l, down, model, turn, size, wide, (float) down + over, range);
        });
    }

    private static Display make(Location l, double down, String model, Quaternionf turn, Vector3f size, float wide, float high, float range) {
        return l.getWorld().spawn(l.clone().subtract(0, down, 0), ItemDisplay.class, d -> {
            basics(d);
            d.setItemStack(item(model));
            d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
            d.setViewRange(range);
            d.setDisplayWidth(wide);
            d.setDisplayHeight(high);
            d.setTransformation(new Transformation(new Vector3f(0, (float) down, 0), turn, size, new Quaternionf()));
        });
    }

    /** Seen from the side that facing points to. */
    public static Look sign(Location at, Vector facing, net.kyori.adventure.text.Component text, float size, Color back) {
        Location l = at.clone().setDirection(facing);
        return new Look(l, to -> to.getWorld().spawn(to, TextDisplay.class, d -> {
            basics(d);
            d.text(text);
            d.setLineWidth(1000);
            d.setBackgroundColor(back);
            d.setTransformation(new Transformation(new Vector3f(), new Quaternionf(), new Vector3f(size), new Quaternionf()));
            d.setBrightness(new Display.Brightness(15, 15));
            d.setViewRange(2);
        }));
    }

    private static void basics(Display d) {
        d.setPersistent(false);
        d.getPersistentDataContainer().set(PART, PersistentDataType.BYTE, (byte) 1);
    }

    /** All of them, in groups that come and go together. */
    public static final class Group {
        private final Map<String, List<Look>> all = new HashMap<>();
        public void put(String name, List<Look> looks) { remove(name); all.put(name, looks); looks.forEach(Look::check); }
        public void remove(String name) { List<Look> was = all.remove(name); if (was != null) was.forEach(Look::remove); }
        public List<Look> get(String name) { return all.getOrDefault(name, List.of()); }
        public Set<String> names() { return Set.copyOf(all.keySet()); }
        public void check() { for (List<Look> l : all.values()) for (Look k : l) k.check(); }
        public int count() { return all.values().stream().mapToInt(List::size).sum(); }
        public void clear() { names().forEach(this::remove); }
    }
}
