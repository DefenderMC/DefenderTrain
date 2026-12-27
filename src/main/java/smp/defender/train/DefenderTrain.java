package smp.defender.train;

import com.destroystokyo.paper.event.server.ServerTickEndEvent;
import java.io.IOException;
import java.util.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.*;
import org.bukkit.block.*;
import org.bukkit.block.data.Openable;
import org.bukkit.command.*;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.*;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.inventory.*;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import smp.defender.common.OldData;
import smp.defender.common.Keys;

/** The bullet train: tracks, trains and stations that players craft and build themselves, and commands for admins. */
public final class DefenderTrain extends JavaPlugin implements Listener {
    static final int LONGEST = 3000, SHORTEST = 100;
    /** Rails that versions up to 0.3.1 saved in the world. */
    private static final NamespacedKey OLD_RAILS = Keys.of("train_track");
    /** Blocks per second. */
    double top = 30;
    /** Ticks over which a player's game glides to each new place. */
    int smooth = 2;
    /** How many trains may drive at the same time on the whole server. */
    int most = 3;
    /** Every train needs power. Otherwise only those that their owner put on the wire. */
    boolean allNeedPower = true;
    /** Without power a slow or standing train gets up to the speed of the battery. Otherwise it keeps its speed, and from standing it only rolls to the nearest straight track. */
    boolean batteryPulls = true;
    /** How fast a train goes without power, in km/h. */
    double crawl = Numbers.CRAWL;
    double crawls() { return Math.min(top, crawl / 3.6); }
    /** What the trains and the machines cost. */
    final Cost trains = new Cost(), machines = new Cost();
    Railway rail;
    Menus menus;
    private Layer layer;
    Builders builders;
    private boolean busy;
    String last = "No ride yet";

    @Override public void onEnable() {
        if (!OldData.start(this)) return;
        Railway r = new Railway(this);
        builders = new Builders(r);
        try { r.load(); builders.load(); }
        catch (IOException | InvalidConfigurationException | RuntimeException e) {
            // Going on would save an empty railway over everyone's tracks.
            getLogger().log(java.util.logging.Level.SEVERE, "track.yml or bridges.yml could not be read, so the trains stay off. Nothing was changed", e);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        rail = r;
        menus = new Menus(rail);
        layer = new Layer(rail, menus);
        Items.recipes(this);
        rail.wires.plug();
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getPluginManager().registerEvents(builders, this);
        getServer().getScheduler().runTaskTimer(this, () -> machines.time(builders::tick), 1, 1);
        getServer().getScheduler().runTaskTimer(this, () -> trains.time(() -> { if (rail.ready) for (Train t : List.copyOf(rail.trains)) t.tick(); }), 1, 1);
        getServer().getScheduler().runTaskTimer(this, rail::look, 20, 20);
        getServer().getScheduler().runTaskTimer(this, layer::tick, 10, 10);
        for (World w : getServer().getWorlds()) tidy(w.getEntitiesByClass(Display.class));
        for (Player p : getServer().getOnlinePlayers()) learn(p);
    }

    @Override public void onDisable() { if (rail != null) { builders.close(); rail.wires.unplug(); rail.close(); } }

    @Override public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        String what = a.length == 0 ? "" : a[0].toLowerCase(Locale.ROOT);
        try {
            switch (what) {
                case "line" -> lay(s, 0);
                case "track" -> { if (a.length < 2) return false; lay(s, Integer.parseInt(a[1])); }
                case "car", "train" -> place(s);
                case "kit" -> kit(s);
                case "speed" -> {
                    if (a.length < 2) return false;
                    top = Math.clamp(Double.parseDouble(a[1]), 1, 30);
                    rail.save();
                    say(s, "Top speed is now " + Math.round(top * 3.6) + " km/h (" + top + " blocks a second)");
                }
                case "smooth" -> {
                    if (a.length < 2) return false;
                    smooth = Math.clamp(Integer.parseInt(a[1]), 1, 10);
                    rail.trains.forEach(Train::smooth);
                    rail.save();
                    say(s, "Smoothing is now " + smooth);
                }
                case "trains" -> {
                    if (a.length < 2) return false;
                    most = Math.clamp(Integer.parseInt(a[1]), 1, 50);
                    rail.save();
                    say(s, "At most " + most + " trains drive at the same time now");
                }
                case "stats" -> {
                    say(s, rail.pieces.size() + " pieces of track, " + rail.lines.size() + " lines, " + rail.trains.size() + " trains (" + rail.trains.stream().filter(Train::driving).count() + " of at most " + most + " driving), " + rail.stations.size() + " stations, " + rail.pieces.values().stream().filter(p -> p.wire != null).mapToInt(p -> p.wire.poles.size()).sum() + " poles, " + rail.looks.count() + " still pictures");
                    say(s, "Trains: " + trains.text());
                    say(s, "Building machines: " + builders.all.values().stream().filter(m -> m.runs).count() + " of " + builders.all.size() + " work. " + machines.text() + ". Blocks changed: " + machines.perSecond());
                    boolean one = false;
                    for (Train t : rail.trains) if (t.ride != null && !t.ride.empty()) { say(s, t.ride.text()); one = true; }
                    if (!one) say(s, last);
                }
                case "power" -> {
                    if (a.length == 3 && a[1].equalsIgnoreCase("crawl")) {
                        double v;
                        try { v = Double.parseDouble(a[2]); } catch (NumberFormatException e) { v = Double.NaN; }
                        if (!(v >= 5 && v <= 60)) { say(s, "Say a speed from 5 to 60 km/h, for example /train power crawl 40"); return true; }
                        crawl = v;
                        rail.save();
                        say(s, crawlText());
                        return true;
                    }
                    if (a.length == 3 && a[1].equalsIgnoreCase("push") && (a[2].equalsIgnoreCase("on") || a[2].equalsIgnoreCase("off"))) {
                        batteryPulls = a[2].equalsIgnoreCase("on");
                        rail.save();
                        say(s, batteryPulls ? "Push is on. Without power a train that is slower or stands speeds up gently to " + kmh() + " km/h" : "Push is off. Without power a train never speeds up");
                        return true;
                    }
                    if (a.length != 2 || !a[1].equalsIgnoreCase("all") && !a[1].equalsIgnoreCase("electric")) { powerText(s); return true; }
                    allNeedPower = a[1].equalsIgnoreCase("all");
                    rail.save();
                    say(s, allNeedPower ? "Every train needs power now" : "Only trains that drive on the wire need power now");
                }
                case "remove" -> clear(s);
                default -> { return false; }
            }
        } catch (NumberFormatException e) { say(s, "That is not a number: " + a[1]); }
        return true;
    }

    private String kmh() { double v = crawls() * 3.6; return Math.abs(v - Math.round(v)) < 0.05 ? "" + Math.round(v) : String.format(Locale.ROOT, "%.1f", v); }
    private String crawlText() { return "If the power goes out between stations, a train rolls to the next one at " + kmh() + " km/h. 875 m take " + Auto.about(875 / crawls()); }
    /** What is set now, in plain words, and how to change it. */
    private void powerText(CommandSender s) {
        say(s, !rail.wires.power.there() ? "There are no power stations on this server, so no train needs power now" : allNeedPower ? "Every train needs power. Without it a train in a station does not move" : "Only electric trains need power. Those are the ones set to \"Drive on the wire\"");
        change(s, allNeedPower ? "/train power electric" : "/train power all");
        say(s, crawlText());
        change(s, "/train power crawl <5 to 60>");
        if (rail.wires.power.depots()) say(s, "On a line with a train depot: " + (int) Numbers.DEPOT + " km/h on its battery, and at most " + (int) Numbers.DEPOT_CRAWL + " km/h when that is empty");
        say(s, batteryPulls ? "Push is on: without power a train that is slower or stands speeds up gently to " + kmh() + " km/h" : "Push is off: without power a train never speeds up. If it stands, it only rolls to the nearest straight track");
        change(s, "/train power push " + (batteryPulls ? "off" : "on"));
    }
    private static void change(CommandSender s, String how) { s.sendMessage(Component.text("   Change it: " + how, NamedTextColor.GRAY)); }

    private static void say(CommandSender s, String text) { s.sendMessage(Component.text(text, NamedTextColor.GOLD)); }

    /** Everything for a first try: 3 stacks of track, a train, two stations, and a whole power station when DefenderPower is there. */
    private void kit(CommandSender s) {
        if (!(s instanceof Player p)) { say(s, "Only a player can get the items"); return; }
        Items.LAYER.give(p, 1); Items.TRACK.give(p, 192); Items.NOSE.give(p, 2); Items.MIDDLE.give(p, 1); Items.ENGINE.give(p, 1); Items.STATION.give(p, 2);
        Items.POLE.give(p, 128); Items.BRIDGER.give(p, 1); Items.BORER.give(p, 1); Items.PLAN.give(p, 1); Items.CHEST.give(p, 1); Items.FLAG.give(p, 1);
        say(p, "You got the track layer, 192 track, a train, 2 stations, 128 wire poles and all building tools");
        if (rail.wires.power.there()) p.performCommand("power kit");
    }

    private void lay(CommandSender s, int length) {
        if (!(s instanceof Player p)) { say(s, "Only a player can lay track"); return; }
        if (busy) { say(s, "Wait, still working on the last one"); return; }
        if (length != 0 && (length < SHORTEST || length > LONGEST)) { say(s, "The length has to be " + SHORTEST + " to " + LONGEST); return; }
        BlockFace way = p.getFacing();
        Block b = p.getLocation().getBlock().getRelative(way, 2);
        Path.Spot start = Route.node(b.getX() + 0.5, b.getZ() + 0.5, b.getY(), Math.atan2(way.getModZ(), way.getModX()));
        Piece t = new Piece(Railway.newId(), p.getWorld(), Railway.SERVER, length == 0 ? Path.demo(start) : new Path(start).straight(length), 0, length == 0);
        busy = true;
        say(s, "Getting the land ready...");
        rail.withLand(t.world, t.chunks(), () -> {
            busy = false;
            Railway.Check c = rail.check(t.world, t.path, t.bed, t.plan, null);
            if (c.problem() != null) { say(s, c.problem() + ". Nothing was built"); return; }
            rail.add(t);
            say(s, Math.round(t.path.length) + " blocks of track are ready" + (t.demo ? ", with two stations and curves. The first station is right here" : "") + ". Now use /train car");
        }, () -> { busy = false; say(s, "The land did not load. Nothing was built"); });
    }

    /** The line an admin means: the one they stand next to, or the only one there is. */
    private Line here(Player p) {
        Line best = null;
        double least = 30;
        for (Line l : rail.lines) if (l.world.equals(p.getWorld())) { double[] n = l.nearest(p.getLocation(), least); if (n != null) { least = Math.abs(n[1]); best = l; } }
        return best != null ? best : rail.lines.size() == 1 ? rail.lines.getFirst() : null;
    }

    private void place(CommandSender s) {
        if (!(s instanceof Player p)) { say(s, "Only a player can place the train"); return; }
        Line l = here(p);
        if (l == null) { say(s, "Stand next to a track first, or make one: /train line"); return; }
        if (rail.trainOn(l) != null) { say(s, "There is a train on this track already"); return; }
        double[] n = l.nearest(p.getLocation(), 30);
        double at = l.path.parking(n == null ? 0 : n[0], Shape.HALF, 1e9);
        for (Line.Stop t : l.stops) if (n == null || Math.abs(l.path.gap(n[0], t.at())) < 60) { at = l.path.parking(t.at(), Shape.HALF, 1e9); break; }
        if (Double.isNaN(at)) { say(s, "The train needs " + Shape.LONG + " blocks of straight, level track"); return; }
        at = l.path.wrap(at);
        Chain.Link<Piece> k = l.chain.at(at);
        Train t = new Train(rail, Railway.SERVER, new Train.Place(k.piece(), k.inPiece(at), !k.back()), Train.READY, 0);
        t.line = l;
        t.at = at;
        rail.trains.add(t);
        rail.save();
        Line.Stop stop = l.stationAt(at);
        say(s, "The train is " + (stop != null ? "in the station " + stop.name() : "on the track") + ". Right-click a door to open it, walk in, go to a nose and right-click the driver's seat");
    }

    private void clear(CommandSender s) {
        if (!(s instanceof Player p)) { say(s, "Only a player can take a track away"); return; }
        if (busy) { say(s, "Wait, still working on the last one"); return; }
        Line l = here(p);
        if (l == null) { say(s, rail.lines.isEmpty() ? "There is no track" : "Stand next to the track that should go"); return; }
        Train t = rail.trainOn(l);
        if (t != null) { t.remove(); rail.trains.remove(t); }
        for (Station x : List.copyOf(rail.stations.values())) if (x.line == l) rail.removeStation(x);
        List<Piece> all = l.chain.links.stream().map(Chain.Link::piece).toList();
        Set<Long> land = new HashSet<>();
        for (Piece x : all) land.addAll(x.chunks());
        busy = true;
        rail.withLand(l.world, land, () -> {
            busy = false;
            for (Piece x : all) if (rail.pieces.get(x.id) == x) rail.remove(x);
            say(s, "The track, its stations and its train are gone. Nobody got anything back for them");
        }, () -> { busy = false; say(s, "The land did not load. Try again"); });
        rail.save();
    }

    // ---- what players do

    @EventHandler(priority = EventPriority.LOW) public void onClick(PlayerInteractEvent e) {
        Player p = e.getPlayer();
        Block b = e.getClickedBlock();
        boolean right = e.getAction().isRightClick(), hand = e.getHand() == EquipmentSlot.HAND;
        if (e.getAction() == org.bukkit.event.block.Action.PHYSICAL) return;
        // A click on a machine of a power station belongs to DefenderPower.
        if (right && b != null && rail.wires.power.machine(b)) return;
        Items item = Items.of(e.getItem());
        Train t = b == null ? null : rail.wall(b);
        Station station = b == null ? null : rail.stationAt(b);
        // Chests and doors still open with a part in the hand.
        if (item != null && t == null && station == null && right && b != null && !p.isSneaking() && (b.getState(false) instanceof InventoryHolder || b.getBlockData() instanceof Openable)) return;
        if (item == Items.LAYER) { e.setCancelled(true); if (hand) layer.click(p, right, b); return; }
        if (right && item == Items.POLE) { e.setCancelled(true); if (hand) layer.wire(p, b); return; }
        if (!right || b == null) return;
        if (item != null) {
            e.setCancelled(true);
            if (!hand) return;
            switch (item) {
                case NOSE, MIDDLE, ENGINE -> layer.part(p, item, e.getItem(), b);
                case STATION -> layer.station(p, e.getItem(), b);
                case BRIDGER -> builders.place(p, Machine.What.BRIDGE, e.getItem(), b);
                case BORER -> builders.place(p, Machine.What.TUNNEL, e.getItem(), b);
                case PLAN -> builders.station(p, e.getItem(), b);
                case CHEST -> builders.chest(p, e.getItem(), b);
                case FLAG -> builders.flag(p, e.getItem(), b);
                default -> p.sendActionBar(Component.text("Lay it with the track layer in your hand", NamedTextColor.GOLD));
            }
            return;
        }
        if (t == null && station == null) return;
        e.setCancelled(true);
        if (!hand) return;
        if (t != null) t.click(p, b); else menus.station(p, station);
    }

    @EventHandler public void onCraft(PrepareItemCraftEvent e) { for (ItemStack i : e.getInventory().getMatrix()) if (Items.of(i) != null) { e.getInventory().setResult(null); return; } }
    @EventHandler public void onCrafter(CrafterCraftEvent e) {
        if (e.getBlock().getState(false) instanceof Container c) for (ItemStack i : c.getInventory().getContents()) if (Items.of(i) != null) { e.setCancelled(true); return; }
    }

    private void learn(Player p) { for (Items i : Items.values()) p.discoverRecipe(i.key); }
    @EventHandler public void onJoin(PlayerJoinEvent e) { learn(e.getPlayer()); }

    // ---- nothing breaks the railway

    /** The bed of a track. The platforms of the demo line may be changed. */
    private boolean bed(Block b) { return b.getType() == Material.SMOOTH_STONE_SLAB && rail.pieceAt(b) != null; }

    @EventHandler(ignoreCancelled = true) public void onBreak(BlockBreakEvent e) {
        Block b = e.getBlock();
        if (rail.wall(b) != null || rail.stationAt(b) != null) { e.setCancelled(true); return; }
        if (!bed(b)) return;
        e.setCancelled(true);
        e.getPlayer().sendActionBar(Component.text("Pick it up with the track layer: Shift + right-click", NamedTextColor.RED));
    }

    /** Nothing may be built where the train drives. */
    @EventHandler(ignoreCancelled = true) public void onPlace(BlockPlaceEvent e) {
        Block b = e.getBlockPlaced();
        if (rail.covers(b)) { e.setCancelled(true); e.getPlayer().sendActionBar(Component.text("The train drives here", NamedTextColor.RED)); return; }
        if (rail.wires.hasWire(b)) { e.setCancelled(true); e.getPlayer().sendActionBar(Component.text("The wire is here", NamedTextColor.RED)); return; }
        // Two slabs would become a full block.
        if (bed(b)) { e.setCancelled(true); return; }
        // Someone built where a step once was. It is theirs now.
        for (Spot s : rail.spots) if (s.world.equals(b.getWorld())) s.steps.removeIf(i -> s.block(Spot.CELLS.get(i)).equals(b));
    }

    @EventHandler(ignoreCancelled = true) public void onExplode(EntityExplodeEvent e) { e.blockList().removeIf(this::bed); }
    @EventHandler(ignoreCancelled = true) public void onExplode(BlockExplodeEvent e) { e.blockList().removeIf(this::bed); }
    @EventHandler(ignoreCancelled = true) public void onPiston(BlockPistonExtendEvent e) { if (e.getBlocks().stream().anyMatch(b -> bed(b) || rail.covers(b.getRelative(e.getDirection())))) e.setCancelled(true); }
    @EventHandler(ignoreCancelled = true) public void onPiston(BlockPistonRetractEvent e) { if (e.getBlocks().stream().anyMatch(this::bed)) e.setCancelled(true); }

    /** The power stations can go away at any time. Then the trains drive by themselves. */
    @EventHandler public void onDisable(org.bukkit.event.server.PluginDisableEvent e) { if (e.getPlugin().getName().equals("DefenderPower")) rail.wires.unplug(); }

    // ---- riders

    private Train of(Entity seat) { if (seat != null) for (Train t : rail.trains) if (t.isSeat(seat)) return t; return null; }

    @EventHandler(ignoreCancelled = true) public void onLeave(EntityDismountEvent e) {
        if (!(e.getEntity() instanceof Player p)) return;
        Train t = of(e.getDismounted());
        if (t == null || p == standing) return;
        // Only Shift can be refused. Dying, leaving the game and teleport commands have to work.
        boolean shift = p.isOnline() && !p.isDead() && p != quitting && (p.getCurrentInput().isSneak() || p.isSneaking());
        if (!shift || !e.isCancellable()) { t.out(p, e.getDismounted(), shift); return; }
        // The game would put them at the height of the seat, with the head in the roof or the wall, until the next tick. That hurts.
        // So they keep the seat until then, and get off and to the aisle in one go.
        e.setCancelled(true);
        if (!t.mayStandUp(p) || !asked.add(p.getUniqueId())) return;
        Bukkit.getScheduler().runTask(this, () -> {
            asked.remove(p.getUniqueId());
            if (!p.isOnline() || p.isDead() || !t.isSeat(p.getVehicle()) || !t.mayStandUp(p)) return;
            standing = p;
            try { t.stand(p); } finally { standing = null; }
        });
    }

    private Player quitting, standing;
    /** Who stands up at the next tick. */
    private final Set<UUID> asked = new HashSet<>();

    /** Until when somebody who was just moved out of a seat or off the train is not hurt by the fall or by a wall. */
    private final Map<UUID, Integer> soft = new HashMap<>();
    /** Half a second. Nobody falls far in that time, so it is no use for anything else. */
    static final int SOFT = 10;
    void soft(Player p) { soft.put(p.getUniqueId(), Bukkit.getCurrentTick() + SOFT); }
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true) public void onHurt(EntityDamageEvent e) {
        if (soft.isEmpty() || !(e.getEntity() instanceof Player p)) return;
        Integer until = soft.get(p.getUniqueId());
        if (until == null) return;
        if (Bukkit.getCurrentTick() > until) { soft.remove(p.getUniqueId()); return; }
        if (e.getCause() == EntityDamageEvent.DamageCause.FALL || e.getCause() == EntityDamageEvent.DamageCause.SUFFOCATION) e.setCancelled(true);
    }

    /** Out before the game saves the player, or it would save the seat with them. */
    @EventHandler(priority = EventPriority.LOWEST) public void onQuit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        layer.forget(p);
        soft.remove(p.getUniqueId());
        asked.remove(p.getUniqueId());
        Train t = of(p.getVehicle());
        if (t == null) return;
        quitting = p;
        t.leaveGame(p);
        quitting = null;
    }

    /** F in a seat: where to? */
    @EventHandler(priority = EventPriority.LOWEST) public void onSwap(PlayerSwapHandItemsEvent e) {
        Train t = of(e.getPlayer().getVehicle());
        if (t == null) return;
        e.setCancelled(true);
        menus.where(e.getPlayer(), t);
    }

    private static void tidy(Collection<? extends Entity> all) { for (Entity e : all) if (e instanceof Display && e.getPersistentDataContainer().has(OLD_RAILS, PersistentDataType.STRING)) e.remove(); }
    @EventHandler public void onLoad(EntitiesLoadEvent e) { tidy(e.getEntities()); }

    @EventHandler public void onTick(ServerTickEndEvent e) { for (Train t : rail.trains) if (t.ride != null && t.drive.speed != 0) t.ride.tick(e.getTickDuration()); }
}
