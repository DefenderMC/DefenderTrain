package smp.defender.train;

import io.papermc.paper.entity.TeleportFlag;
import java.util.*;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.*;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.entity.*;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import smp.defender.common.Keys;
import smp.defender.common.Look;

/**
 * The train: a nose, a middle car and a nose the other way round, 62 blocks long.
 * It is put together from four parts. Without the engine it only stands there.
 * Parked, it stands exactly on the blocks and has real walls and a floor of barrier blocks. That only works on straight, level track.
 * The doors only move when somebody wants it. It drives when they are shut: then everyone inside gets a seat and the blocks go away. While it drives nobody can get up.
 * Entities never turn. Their pictures do, because the game sends the turn of an entity only roughly and the cars would wobble.
 * Places in a car are in blocks: x to the right of the middle, height over the rails, z from the tip (or the front end) to the back.
 */
final class Train {
    static final NamespacedKey PART = Look.PART;
    /** All four parts are there. */
    static final int READY = 4;
    static final Items[] ORDER = {Items.NOSE, Items.MIDDLE, Items.NOSE, Items.ENGINE};
    /** Where a train is, in a way that stays right when the line gets longer. */
    record Place(Piece piece, double at, boolean forward) {}
    /** 48 units of the model are 21.2 blocks, see arrow_car.py. */
    private static final float SIZE = 16 * 21.2f / 48;
    private static final int LOOK = 160, DOOR_TIME = 14, HALF = Shape.HALF;
    /** From the middle of a car to its wheels. */
    private static final double WHEELS = 5.5;
    /** The middle of each car, seen from the middle of the train, and which way it faces. */
    private static final int[] PLACE = {21, 0, -21}, FACE = {1, 1, -1};
    private static final TextColor BLUE = TextColor.color(0x5AA0FF), GREY = TextColor.color(0x8A93A8), GREEN = TextColor.color(0x78DC82), RED = TextColor.color(0xFF8278), YELLOW = TextColor.color(0xF8C43C);

    /** Where somebody can sit. Seats 0 and 1 are the drivers' seats in the two noses. */
    private record Seat(int car, double x, double y, double z) {}
    private static final List<Seat> SEATS = seats();

    private static List<Seat> seats() {
        List<Seat> all = new ArrayList<>(List.of(new Seat(0, 0, Shape.FLOOR + 1.40, 8.1), new Seat(2, 0, Shape.FLOOR + 1.40, 8.1)));
        double[] nose = {13.4, 15.0, 16.6, 18.2}, middle = {2.0, 3.6, 5.2, 6.8, 13.2, 14.8, 16.4, 18.0};
        for (int car = 0; car < 3; car++) for (double z : car == 1 ? middle : nose) for (double x : new double[]{-1.05, 1.05, -1.95, 1.95}) all.add(new Seat(car, x, Shape.FLOOR + 0.58, z));
        return List.copyOf(all);
    }

    private enum Doors { SHUT, OPENING, OPEN, CLOSING }

    /** Where a car is: the middle of it on top of the rails, and where its front points. */
    private record Pose(Vector mid, Vector front) {
        Vector at(double x, double y, double z) {
            double f = Shape.CAR / 2.0 - z, flat = Math.hypot(front.getX(), front.getZ()), a = front.getX() / flat, b = front.getZ() / flat;
            // On a ramp the car leans back or forward: what is high up in it moves along.
            f = f * flat - y * front.getY();
            double up = (Shape.CAR / 2.0 - z) * front.getY() + y * flat;
            return new Vector(mid.getX() + a * f - b * x, mid.getY() + up, mid.getZ() + b * f + a * x);
        }
    }

    Line line;
    private final Place first;
    final UUID owner;
    /** How many of the parts are there, and for which of them (as bits) somebody paid. */
    int parts, paid;
    /** The middle of the train, in blocks from the start of the track. */
    double at;
    final Drive drive = new Drive();
    private final Railway rail;
    private final DefenderTrain plugin;
    private final Pose[] poses = new Pose[3];
    private final ItemDisplay[] cars = new ItemDisplay[3], levers = new ItemDisplay[2];
    /** For each cab: next stop, speed, lever, and the list on the right. */
    private final TextDisplay[][] screens = new TextDisplay[2][4];
    /** Four leaves for each car, only while the doors are not shut. */
    private final List<ItemDisplay> doorParts = new ArrayList<>();
    /** The steps of each car, or null where there is a platform. */
    private final ItemDisplay[] steps = new ItemDisplay[3];
    private final ItemDisplay[] seats = new ItemDisplay[SEATS.size()];
    /** Land on the track that the train keeps loaded, and land that was asked for. */
    private final Set<Long> held = new HashSet<>(), asked = new HashSet<>();
    private final Map<UUID, Integer> told = new HashMap<>();
    /** Where the walls are now, or null while there are none. */
    private Spot spot;
    /** The station it stood in last, so the screen shows the next one after leaving. */
    private String lastStop;
    private final Map<Block, Shape.Cell> walls = new HashMap<>();
    private Doors doors = Doors.SHUT;
    private boolean openLeft, openRight;
    /** Which cab drives, 0 or 1. It only changes while the train stands. */
    private int cab;
    private int stuckFor, tick, doorTick, sound, soundUntil, still, stuck, shownLever;
    private boolean space, doorKey, openWhenParked, crawling, near;
    /** What was announced since the last stop: the stations as next, and as arriving. */
    private String saidNext, saidArriving;
    /** The announcement that waits until the horn or the one before it is over. */
    private Runnable waiting;
    private int quietUntil, voiceUntil, barUntil, wentWay;
    /** How far the train went since it stood. */
    private double since;
    private final Map<Player, BossBar> bars = new HashMap<>();
    /** People outside: which driving sound they hear and until when, and until when they do not get another whoosh. */
    private final Map<UUID, int[]> hears = new HashMap<>();
    private final Map<UUID, Integer> passed = new HashMap<>();
    /** Drives on the wire. The owner decides that, before that no train needs power. */
    boolean electric;
    private boolean live, low, armUp;
    /** It drives on the battery of a train depot, or on a line that has one. */
    private boolean battery, depot;
    /** The fastest now. It goes down gently when the battery begins. */
    private double most = Double.NaN;
    private ItemDisplay arm;
    /** The glowing ceilings, one for each car. A text display with one big letter, because the game never darkens text, but it darkens everything else that looks down. */
    private final TextDisplay[] ceilings = new TextDisplay[3];
    private static final Component CEILING = Component.text("\uE000").font(net.kyori.adventure.key.Key.key("stalin", "train_ceiling"));
    /** It drives by itself: to a station that somebody called it to, to one that somebody in it picked, or only to the next straight track. */
    private static final class Trip {
        /** Null: it only stops where the doors can open. */
        final Station to;
        final UUID who;
        /** Somebody in the train picked it. Otherwise it was called and comes empty. */
        final boolean inside;
        /** When it gives up, as a tick of this train. */
        int until;
        /** It has left its place. brake: first it has to stop, because it is too near or behind it. */
        boolean going, told, brake;
        /** Where it stops, and for which line that was found out. */
        double goal = Double.NaN;
        Line line;
        Line.Stop stop;
        /** Why it still stands, or null. */
        String why;
        Trip(Station to, UUID who, boolean inside, int until) { this.to = to; this.who = who; this.inside = inside; this.until = until; }
    }
    private Trip trip;
    /** Called while it was busy. It comes when it is empty. */
    private Trip later;
    private int emptyFor;
    /** W and S were not held since the trip began. Only then a press takes over. */
    private boolean handsOff;
    /** Without power it rolls to here. glideTo is the station, or null for straight track. */
    private double glide = Double.NaN;
    private Line glideLine;
    private Line.Stop glideTo;
    /** Since when it rolls without power. 0 when it has said that it arrives. */
    private int rolled;
    /** Since when it has no power, as a tick, or 0. */
    private int dark;
    private boolean dim;
    /** It left a parking place and is not parked again. */
    private boolean out;
    /** Since when it waits until fewer trains drive, as a tick of the server, or 0. */
    int waits;
    Ride ride;
    private UUID rideOf;

    Train(Railway rail, UUID owner, Place first, int parts, int paid) { this.rail = rail; plugin = rail.plugin; this.owner = owner; this.first = first; this.parts = parts; this.paid = paid; }

    Place place() {
        if (line == null) return first;
        Chain.Link<Piece> l = line.chain.at(at);
        return new Place(l.piece(), l.inPiece(line.path.wrap(at)), !l.back());
    }

    private int count() { return Math.min(3, parts); }
    Items next() { return ORDER[Math.min(parts, 3)]; }
    boolean parked() { return spot != null; }
    /** Between two parking places. A train on land that is not loaded stands still. */
    boolean moving() { return spot == null && spawned(); }
    /** Counts as one of the trains that drive at the same time. */
    boolean driving() { return out && spawned(); }
    boolean comesTo(Station s) { return trip != null && trip.to == s; }
    boolean doorsShut() { return doors == Doors.SHUT; }
    boolean empty() {
        if (!riders().isEmpty()) return false;
        for (Player p : line.world.getPlayers()) if (spot != null && (inside(p) || on(p))) return false;
        return true;
    }

    /** The next part is put on. */
    void add(boolean pays) {
        if (pays) paid |= 1 << parts;
        parts++;
        if (parts == READY) { for (Player p : line.world.getPlayers()) if (p.getLocation().distanceSquared(line.point(at, 0, 1)) < 40 * 40) play(p, "start", 0.8f); }
        else { line.world.playSound(line.point(at, 0, 1), Sound.BLOCK_ANVIL_LAND, SoundCategory.BLOCKS, 0.6f, 0.7f); if (spawned()) { spawn(); still = 1000; } }
    }

    // ---- pictures

    static void show(ItemDisplay d, ItemStack look) {
        d.setItemStack(look);
        d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
        d.setViewRange(4);
        d.setShadowRadius(0);
    }

    /** For everything of the train itself. With shaders it was nearly black inside. The owner picked these numbers: 9 as from a lamp, 7 as from the sky. */
    private void dress(ItemDisplay d, ItemStack look) { show(d, look); d.setBrightness(glow()); }
    /** Without power there is only the emergency light. */
    private Display.Brightness glow() { return dim ? new Display.Brightness(5, 5) : new Display.Brightness(9, 7); }
    private Component ceiling() { return dim ? CEILING.color(TextColor.color(0x7A4A28)) : CEILING; }
    private void lights(boolean off) {
        if (dim == off) return;
        dim = off;
        for (int i = 0; i < count(); i++) { cars[i].setBrightness(glow()); ceilings[i].text(ceiling()); }
        for (ItemDisplay d : levers) if (d != null) d.setBrightness(glow());
        for (ItemDisplay d : steps) if (d != null) d.setBrightness(glow());
        for (ItemDisplay d : doorParts) d.setBrightness(glow());
        if (arm != null) arm.setBrightness(glow());
    }

    static Quaternionf turn(Vector f) { return Look.turn(f); }

    private void place(Display d, int car, double x, double y, double z, Quaternionf turn, float wide, float size) {
        Vector v = poses[car].at(x, y, z).subtract(poses[car].mid);
        d.setTransformation(new Transformation(v.toVector3f(), turn, new Vector3f(wide, size, size), new Quaternionf()));
    }

    private Pose pose(int car) {
        double s = at + PLACE[car];
        Vector a = line.point(s + WHEELS, 0, Piece.RAIL).toVector(), b = line.point(s - WHEELS, 0, Piece.RAIL).toVector();
        return new Pose(a.clone().add(b).multiply(0.5), a.subtract(b).normalize().multiply(FACE[car]));
    }

    private Location where(Vector v) { return new Location(line.world, v.getX(), v.getY(), v.getZ()); }
    private Vector place(Seat s) { return poses[s.car].at(s.x, s.y, s.z); }

    private <T extends Display> T part(Class<T> type, int car) {
        T part = line.world.spawn(where(poses[car].mid), type, d -> {
            d.setPersistent(false);
            d.getPersistentDataContainer().set(PART, PersistentDataType.BYTE, (byte) 1);
            d.setTeleportDuration(plugin.smooth);
            d.setInterpolationDuration(plugin.smooth);
        });
        if (cars[car] != null) cars[car].addPassenger(part);
        return part;
    }

    private static ItemStack picture(String name) { return Look.item(name); }
    private static String body(int car, boolean open) { return (car == 1 ? "mid_" : "nose_") + (open ? "open" : "shut"); }

    boolean spawned() {
        for (int i = 0; i < count(); i++) if (cars[i] == null || !cars[i].isValid() || !onCar(ceilings[i])) return false;
        if (count() > 1 && !onCar(arm)) return false;
        for (int i = 0; i < 2 && i * 2 < count(); i++) {
            if (!onCar(levers[i])) return false;
            for (TextDisplay t : screens[i]) if (!onCar(t)) return false;
        }
        return true;
    }
    private static boolean onCar(Entity e) { return e != null && e.isValid() && e.getVehicle() != null; }

    private void spawn() {
        remove();
        for (int i = 0; i < 3; i++) poses[i] = pose(i);
        for (int i = 0; i < count(); i++) {
            ItemDisplay d = part(ItemDisplay.class, i);
            dress(d, picture(body(i, false)));
            // The games leave out cars that are not in view.
            d.setDisplayWidth(23);
            d.setDisplayHeight(6);
            cars[i] = d;
            TextDisplay c = part(TextDisplay.class, i);
            c.text(ceiling());
            c.setLineWidth(400);
            c.setBackgroundColor(Color.fromARGB(0, 0, 0, 0));
            c.setBrightness(new Display.Brightness(15, 15));
            c.setDisplayWidth(23);
            c.setDisplayHeight(6);
            c.setViewRange(1);
            ceilings[i] = c;
        }
        armUp = onWire() && wired();
        if (count() > 1) { arm = part(ItemDisplay.class, 1); dress(arm, picture(armUp ? "arm_up" : "arm_down")); }
        for (int i = 0; i < 2 && i * 2 < count(); i++) {
            levers[i] = part(ItemDisplay.class, i * 2);
            dress(levers[i], picture("lever"));
            for (int k = 0; k < 4; k++) {
                TextDisplay t = part(TextDisplay.class, i * 2);
                t.setBackgroundColor(Color.fromARGB(0, 0, 0, 0));
                t.setBrightness(new Display.Brightness(15, 15));
                t.setLineWidth(400);
                t.setViewRange(0.2f);
                screens[i][k] = t;
            }
        }
        for (int i = 0; i < count(); i++) turnParts(i);
    }

    /** Puts everything that belongs to a car the way the car points. Nothing of this is sent on straight track. */
    private void turnParts(int car) {
        Quaternionf front = turn(poses[car].front);
        cars[car].setInterpolationDelay(0);
        place(cars[car], car, 0, 0, Shape.CAR / 2.0, front, SIZE, SIZE);
        // The letter is 6.4 blocks long and 1.6 wide. In a nose the ceiling begins behind the driver.
        double from = car == 1 ? 0.1 : 9, long_ = 19.9 - from;
        ceilings[car].setInterpolationDelay(0);
        place(ceilings[car], car, 0, Shape.FLOOR + 3.45, from + long_ / 2, new Quaternionf(front).rotateX((float) Math.PI / 2).rotateZ((float) Math.PI / 2), (float) (long_ / 6.4), 4.86f / 1.6f);
        if (car == 1) { arm.setInterpolationDelay(0); place(arm, 1, 0, 0, Shape.CAR / 2.0, front, SIZE, SIZE); return; }
        int i = car / 2;
        turnLever(i);
        // The desk looks backwards, at the driver.
        Quaternionf back = turn(poses[car].front.clone().multiply(-1));
        double[][] on = {{-1.035, 1.25, 0.45}, {0, 1.43, 1.15}, {0, 1.155, 0.55}, {1.22, 1.157, 0.389}};
        for (int k = 0; k < 4; k++) {
            screens[i][k].setInterpolationDelay(0);
            place(screens[i][k], car, on[k][0], Shape.FLOOR + on[k][1], 6.115, back, (float) on[k][2], (float) on[k][2]);
        }
    }

    private void turnLever(int i) {
        float lean = (float) Math.toRadians(i != cab ? 0 : drive.reverse ? -45 : drive.lever * 13);
        levers[i].setInterpolationDelay(0);
        place(levers[i], i * 2, -1.518, Shape.FLOOR + 0.95, 6.32, turn(poses[i * 2].front).rotateX(lean), SIZE, SIZE);
    }

    void smooth() {
        for (ItemDisplay c : cars) if (c != null) { c.setTeleportDuration(plugin.smooth); c.setInterpolationDuration(plugin.smooth); for (Entity e : c.getPassengers()) if (e instanceof Display d) d.setInterpolationDuration(plugin.smooth); }
        for (ItemDisplay s : seats) if (s != null) s.setTeleportDuration(plugin.smooth);
    }

    private void move() {
        for (int i = 0; i < count(); i++) {
            Vector was = poses[i].front;
            poses[i] = pose(i);
            move(cars[i], poses[i].mid);
            if (was.distanceSquared(poses[i].front) > 1e-10) turnParts(i);
        }
        for (int i = 0; i < seats.length; i++) if (seats[i] != null) move(seats[i], place(SEATS.get(i)));
    }

    private void move(Entity e, Vector to) { e.teleport(where(to), TeleportFlag.EntityState.RETAIN_PASSENGERS); }

    // ---- doors

    /** Opens the platform side in a station, otherwise both sides. */
    private void openDoors() {
        if (spot == null || doors != Doors.SHUT) return;
        Line.Stop stop = line.stationAt(at);
        openRight = stop == null || stop.right();
        openLeft = stop == null || stop.left();
        dropDoors();
        for (int car = 0; car < 3; car++) {
            for (int n = 0; n < 4; n++) {
                ItemDisplay d = part(ItemDisplay.class, car);
                dress(d, picture(n < 2 ? "leaf_left" : "leaf_right"));
                doorParts.add(d);
            }
            if (platform(car)) continue;
            steps[car] = part(ItemDisplay.class, car);
            dress(steps[car], picture("steps"));
        }
        slide(false);
        doors = Doors.OPENING;
        doorTick = 0;
        noise("dooropen");
    }

    /** Is there something to step out on, at every door of this car that opens? */
    private boolean platform(int car) {
        for (int t = Shape.DOORS[car]; t <= Shape.DOORS[car] + 1; t++) for (int side = -3; side <= 3; side += 6) {
            if (!(side > 0 ? openRight : openLeft)) continue;
            if (!spot.block(new Shape.Cell(t, side, 0)).isSolid()) return false;
        }
        return true;
    }

    private void closeDoors(Player driver) {
        if (doors != Doors.OPEN) return;
        if (somebodyInDoor()) { tell(driver, Component.text("Someone is standing in a door", RED)); if (driver != null) play(driver, "beep", 0.5f); return; }
        slide(false);
        doors = Doors.CLOSING;
        doorTick = 0;
        noise("doorclose");
        announce("closing", null);
        build();
    }

    /** The key again while they close. */
    private void reopen() {
        if (doors != Doors.CLOSING) return;
        waiting = null;
        shush();
        hideBars();
        doors = Doors.OPENING;
        // The leaves are already there, so it starts where they begin to slide.
        doorTick = 4;
        slide(true);
        noise("dooropen");
    }

    private boolean somebodyInDoor() {
        for (Shape.Cell c : Spot.CELLS) if (isOpen(c) && !line.world.getNearbyEntities(BoundingBox.of(spot.block(c)), e -> e instanceof LivingEntity && !e.isInsideVehicle()).isEmpty()) return true;
        return false;
    }

    private void slide(boolean open) {
        int n = 0;
        for (int car = 0; car < 3; car++) {
            // Leaves of a turned car open on the other side of the track.
            boolean left = FACE[car] > 0 ? openLeft : openRight, right = FACE[car] > 0 ? openRight : openLeft;
            double first = car == 1 ? -1 : 0;
            Quaternionf front = turn(poses[car].front);
            for (int k = 0; k < 4 && n < doorParts.size(); k++) {
                boolean moves = open && (k < 2 ? left : right);
                ItemDisplay d = doorParts.get(n++);
                d.setInterpolationDuration(DOOR_TIME);
                d.setInterpolationDelay(0);
                place(d, car, 0, 0, Shape.CAR / 2.0 + first + k % 2 + (moves ? k % 2 == 0 ? -0.97 : 0.97 : 0), front, SIZE, SIZE);
            }
            if (steps[car] != null) {
                ItemDisplay d = steps[car];
                d.setInterpolationDuration(DOOR_TIME);
                d.setInterpolationDelay(0);
                place(d, car, 0, 0, Shape.CAR / 2.0 + first, front, open ? SIZE : SIZE * 0.68f, SIZE);
            }
        }
    }

    private void bodies(boolean open) { for (int i = 0; i < count(); i++) cars[i].setItemStack(picture(body(i, open))); }
    private void dropDoors() { doorParts.forEach(Entity::remove); doorParts.clear(); for (int i = 0; i < 3; i++) { if (steps[i] != null) steps[i].remove(); steps[i] = null; } }

    /** The real door leaves and the doors in the picture change places while both are shut, so nobody sees it. */
    private void tickDoors() {
        doorTick++;
        if (doors == Doors.OPENING) {
            if (doorTick == 4) { bodies(true); slide(true); }
            if (doorTick == 4 + DOOR_TIME / 2) {
                for (Iterator<Map.Entry<Block, Shape.Cell>> i = walls.entrySet().iterator(); i.hasNext(); ) {
                    Map.Entry<Block, Shape.Cell> w = i.next();
                    if (isOpen(w.getValue())) { if (w.getKey().getType() == Material.BARRIER) w.getKey().setType(Material.AIR, false); i.remove(); }
                }
            }
            if (doorTick >= 4 + DOOR_TIME) doors = Doors.OPEN;
        } else if (doors == Doors.CLOSING && doorTick >= DOOR_TIME + 2) {
            bodies(false);
            doors = Doors.SHUT;
            doorTick = 0;
            build();
        } else if (doors == Doors.SHUT && doorTick >= 4 && !doorParts.isEmpty()) dropDoors();
    }

    private boolean isOpen(Shape.Cell c) { return c.door() && (doors == Doors.OPENING || doors == Doors.OPEN) && (c.side() > 0 ? openRight : openLeft); }

    // ---- walls

    private void park() {
        spot = Spot.of(line, at);
        for (Spot s : rail.spots) if (s.same(spot)) spot = s;
        if (!rail.spots.contains(spot)) rail.spots.add(spot);
        drive.rest();
        out = false;
        crawling = false;
        Line.Stop here = line.stationAt(at);
        lastStop = here == null ? null : here.id();
        if (here != null && lastStop.equals(saidArriving) && line.stops.size() > 1 && !line.path.loop && line.next(at, wentWay, here) == null) announce("last", null);
        saidNext = saidArriving = null;
        since = 0;
        build();
        // On disk before the world can be saved with the walls in it.
        rail.save();
        for (Player p : riders()) { stopSounds(p); play(p, "hiss", 0.7f); }
        quiet();
        sound = 0;
        if (openWhenParked && pilot(cab) != null) openDoors();
        openWhenParked = false;
        glide = Double.NaN;
        glideTo = null;
        // Without power a trip ends here.
        if (trip != null && trip.going) {
            openDoors();
            boolean there = trip.to == null || here != null && here.id().equals(trip.to.id);
            if (!trip.inside) hears(there ? "The train is here. Get in" : "The train has no power. It stopped at " + (here == null ? "the track before the station" : here.name()), there);
            else if (!there) for (Player p : riders()) Menus.say(p, "No power, so the trip to " + trip.to.name + " ends here. Pick it again when the power is back", false);
            trip = null;
        } else if (dim) openDoors();
    }

    /** Places the walls, but never into somebody. What is left out comes later, when they moved. */
    private void build() {
        List<BoundingBox> people = new ArrayList<>();
        for (Pose p : poses) for (Entity e : line.world.getNearbyEntities(where(p.mid), 14, 7, 14, e -> e instanceof LivingEntity && !e.isInsideVehicle())) people.add(e.getBoundingBox());
        boolean step = false;
        for (int i = 0; i < Spot.CELLS.size(); i++) {
            Shape.Cell c = Spot.CELLS.get(i);
            if (c.t() >= count() * 21 - (count() < 3 ? 1 : 0) || isOpen(c) || !spot.isLoaded(c)) continue;
            Block b = spot.block(c);
            if (!b.isEmpty() && (c.step() || !snow(b))) { if (b.getType() == Material.BARRIER && (!c.step() || spot.steps.contains(i))) walls.put(b, c); continue; }
            BoundingBox box = BoundingBox.of(b);
            if (people.stream().anyMatch(box::overlaps)) continue;
            b.setType(Material.BARRIER, false);
            walls.put(b, c);
            if (c.step() && spot.steps.add(i)) step = true;
        }
        if (step) rail.save();
    }

    /** Snow and grass may grow where the train parks. */
    static boolean snow(Block b) { return b.isReplaceable() && !b.isLiquid(); }

    /** Walls on land that is not loaded stay on the list of spots and go away at the next start. */
    private void dropWalls() {
        for (Block b : walls.keySet()) if (line.world.isChunkLoaded(b.getX() >> 4, b.getZ() >> 4) && b.getType() == Material.BARRIER) b.setType(Material.AIR, false);
        walls.clear();
        spot = null;
    }

    boolean isWall(Block b) { return walls.containsKey(b); }

    /** How far from the front tip, and how far to the right, somebody is. Only while the train is parked. */
    private double[] local(Location l) {
        Vector f = line.ahead(at), d = l.toVector().subtract(line.point(at, 0, Piece.RAIL).toVector());
        return new double[]{HALF - d.dot(f), d.getZ() * f.getX() - d.getX() * f.getZ(), d.getY()};
    }

    private boolean inside(Player p) {
        if (!p.getWorld().equals(line.world)) return false;
        double[] c = local(p.getLocation());
        return c[0] > 6.5 && c[0] < Shape.LONG - 6.5 && Math.abs(c[1]) < 2.5 && c[2] > Shape.FLOOR - 0.6 && c[2] < Shape.FLOOR + 3;
    }

    /** On the roof, the nose or the steps: they would be in the air when the blocks go. */
    private boolean on(Player p) {
        if (!p.getWorld().equals(line.world) || p.isFlying()) return false;
        double[] c = local(p.getLocation());
        return c[0] > -0.4 && c[0] < Shape.LONG + 0.4 && Math.abs(c[1]) < 3.8 && isWall(p.getLocation().subtract(0, 0.3, 0).getBlock());
    }

    /** @return false when somebody inside got no seat. Then the train stays. */
    private boolean depart() {
        List<Player> all = line.world.getPlayers();
        for (Player p : all) if (!p.isInsideVehicle() && !p.isDead() && p.getGameMode() != GameMode.SPECTATOR && inside(p)) {
            int i = freeSeat(p, true);
            if (i < 0 || !seat(p, i)) {
                Player driver = pilot(cab);
                if (trip != null) trip.why = p.getName() + " has no seat"; else if (driver != null) driver.sendMessage(Component.text(p.getName() + " has no seat, so the train can't leave", RED));
                return false;
            }
            tell(p, Component.text("The train is leaving, so you got a seat", BLUE));
        }
        for (Player p : all) if (!p.isInsideVehicle() && !p.isDead() && on(p)) { plugin.soft(p); p.setFallDistance(0); p.teleport(outside(p)); }
        dropWalls();
        dropDoors();
        still = 0;
        out = true;
        return true;
    }

    // ---- people

    private int seatOf(Entity e) { if (e != null) for (int i = 0; i < seats.length; i++) if (e.equals(seats[i])) return i; return -1; }
    boolean isSeat(Entity e) { return seatOf(e) >= 0; }
    private Player in(int i) { if (seats[i] != null) for (Entity e : seats[i].getPassengers()) if (e instanceof Player p) return p; return null; }
    private Player pilot(int cab) { return in(cab); }
    private List<Player> riders() { List<Player> all = new ArrayList<>(); for (int i = 0; i < seats.length; i++) { Player p = in(i); if (p != null) all.add(p); } return all; }

    /** The free seat somebody looks at, or the nearest one. Nobody becomes the driver by accident. */
    private int freeSeat(Player p, boolean nearest) {
        Location eye = p.getEyeLocation();
        int best = -1;
        double least = nearest ? 1e9 : 0.8;
        for (int i = nearest ? 2 : 0; i < seats.length; i++) {
            if (in(i) != null) continue;
            Vector to = place(SEATS.get(i)).add(new Vector(0, i < 2 ? 0 : 0.35, 0)).subtract(eye.toVector());
            double along = to.dot(eye.getDirection()), miss = nearest ? to.length() : to.clone().subtract(eye.getDirection().multiply(along)).length();
            if (!nearest && (along < 0 || along > 4.5)) continue;
            if (miss < least) { least = miss; best = i; }
        }
        return best;
    }

    /** Somebody right-clicked a wall of the parked train. */
    void click(Player p, Block b) {
        Shape.Cell c = walls.get(b);
        if (spot == null || c == null || p.isInsideVehicle() || p.getGameMode() == GameMode.SPECTATOR) return;
        if (p.isSneaking()) { rail.plugin.menus.train(p, this); return; }
        if (parts < READY) { tell(p, Component.text("Not finished. Next part: " + next().name, YELLOW)); return; }
        // Anyone can open the doors of a standing train, so nobody is ever locked in.
        if (c.door() && doors == Doors.SHUT && !drive.wantsToGo()) {
            openDoors();
            if (!(c.side() > 0 ? openRight : openLeft)) tell(p, Component.text("The doors open on the other side, at the platform", GREY));
            return;
        }
        if (!inside(p)) { tell(p, Component.text(doors == Doors.SHUT ? "Right-click a door to open it" : "Walk in through the open doors", GREY)); return; }
        int i = freeSeat(p, false);
        // The desk is right in front of the driver's seat.
        double[] l = local(p.getLocation());
        if (i < 0 && l[0] < 9.5 && in(0) == null) i = 0;
        if (i < 0 && l[0] > Shape.LONG - 9.5 && in(1) == null) i = 1;
        if (i < 0) { tell(p, Component.text("Look at a free seat and right-click it", GREY)); return; }
        if (i < 2 && !rail.mayDrive(owner, p)) { tell(p, Component.text("Only " + Menus.name(owner) + " and their friends can drive this train", RED)); return; }
        if (!seat(p, i)) return;
        p.sendMessage(i > 1 ? Component.text("You're a passenger. F: where to? Shift stands you up when the train has stopped", BLUE)
            : i != cab && pilot(cab) != null ? Component.text("Someone is driving from the other end, so you're a passenger", BLUE)
            : Component.text("You drive! W moves the lever up, S down. Tap or hold. D: open and close the doors. The train only drives with closed doors. S + Space: emergency brake. Space: horn. F: it drives by itself. Shift: stand up when stopped", BLUE));
    }

    boolean seat(Player p, int i) {
        drop(i);
        Seat at = SEATS.get(i);
        ItemDisplay s = line.world.spawn(where(place(at)), ItemDisplay.class, d -> {
            d.setPersistent(false);
            d.getPersistentDataContainer().set(PART, PersistentDataType.BYTE, (byte) 1);
            d.setTeleportDuration(plugin.smooth);
        });
        seats[i] = s;
        Location look = p.getLocation();
        look.setDirection(poses[at.car].front);
        p.teleport(look);
        if (!s.addPassenger(p)) { drop(i); return false; }
        if (i < 2 && trip == null && Double.isNaN(glide) && (i == cab || pilot(cab) == null)) takeOver(i);
        return true;
    }

    /** Somebody sits down to drive, or the other driver is alone now. */
    private void takeOver(int i) {
        Player p = pilot(i);
        cab = i;
        drive.sit();
        ride = new Ride();
        rideOf = p.getUniqueId();
        space = doorKey = true;
        play(p, "start", 0.8f);
    }

    private void drop(int i) { if (seats[i] != null) { ItemDisplay s = seats[i]; seats[i] = null; s.remove(); } }

    /** Pressing Shift. Only a parked train with real walls can be stood in. */
    boolean mayStandUp(Player p) {
        if (spot != null && (!drive.wantsToGo() || waits > 0)) return true;
        boolean stuck = drive.speed == 0 && spot == null && Double.isNaN(line.path.parking(at, HALF, 1));
        tell(p, Component.text(stuck ? "You can't stand up here. The train has to be on straight, level track" : "Wait until the train has stopped", RED));
        return false;
    }

    /** Next to the train on a platform or the ground, otherwise on the track behind or in front of it. */
    private Location outside(Player p) {
        double s = at, side = 1;
        int i = seatOf(p.getVehicle());
        if (i >= 0) s = at + PLACE[SEATS.get(i).car];
        else if (spot != null) { double[] c = local(p.getLocation()); s = at + HALF - c[0]; side = c[1] < 0 ? -1 : 1; }
        if (!line.path.loop) s = Math.clamp(s, 1, line.length - 1);
        for (double k : new double[]{side, -side}) for (int up : new int[]{2, 0}) {
            Location l = line.point(s, k * 4, up + 0.01);
            Block b = l.getBlock();
            if (b.getRelative(0, -1, 0).isSolid() && b.isPassable() && !b.isLiquid() && b.getRelative(0, 1, 0).isPassable()) return look(l, p);
        }
        return look(line.point(at - HALF - 2 > 1 || line.path.loop ? at - HALF - 2 : at + HALF + 2, 0, 0.51), p);
    }

    private static Location look(Location l, Player p) { l.setYaw(p.getLocation().getYaw()); l.setPitch(p.getLocation().getPitch()); return l; }

    /** For someone who leaves the game, at once: after this the player is saved. */
    void leaveGame(Player p) {
        Location l = outside(p);
        p.leaveVehicle();
        p.setFallDistance(0);
        p.teleport(l);
    }

    /** Gets up with Shift: off the seat and to the aisle in the same moment. */
    void stand(Player p) {
        int i = seatOf(p.getVehicle());
        if (i < 0) return;
        Location to = beside(p, i);
        plugin.soft(p);
        if (!p.leaveVehicle() || p.isInsideVehicle()) return;
        stopSounds(p);
        hideBar(p);
        if (p.getUniqueId().equals(rideOf)) endRide(p);
        drop(i);
        p.setFallDistance(0);
        p.teleport(to);
        if (spot != null && doors == Doors.SHUT) tell(p, Component.text("Right-click a door to open it", BLUE));
    }

    /** Where somebody from this seat stands: in the aisle of a parked train, otherwise outside. */
    private Location beside(Player p, int i) {
        Seat s = SEATS.get(i);
        return spot != null ? look(where(poses[s.car].at(0, Shape.FLOOR + 0.01, i < 2 ? 9.4 : s.z)), p) : outside(p);
    }

    /** After getting off a seat in another way. standUp is false when the player died, left or was taken away by a command. */
    void out(Player p, Entity from, boolean standUp) {
        int i = seatOf(from);
        if (i < 0) return;
        stopSounds(p);
        hideBar(p);
        if (p.getUniqueId().equals(rideOf)) endRide(p);
        Location was = p.getLocation();
        plugin.soft(p);
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (in(i) == null) drop(i);
            // Without Shift only those who are still where the seat was, inside the walls.
            if (!p.isOnline() || p.isInsideVehicle() || p.isDead() || p.getWorld() != was.getWorld() || p.getLocation().distanceSquared(was) > (standUp ? 64 : 1) || !spawned()) return;
            p.setFallDistance(0);
            if (spot != null && doors == Doors.SHUT) tell(p, Component.text("Right-click a door to open it", BLUE));
            plugin.soft(p);
            p.teleport(beside(p, i));
        });
    }

    private void endRide(Player p) {
        if (ride != null && !ride.empty()) { ride.log(p); plugin.last = ride.text(); }
        ride = null;
        rideOf = null;
    }

    private void tell(Player p, Component text) { if (p == null) return; p.sendActionBar(text); told.put(p.getUniqueId(), tick); }

    // ---- every tick

    private int way() { return FACE[cab * 2]; }

    void tick() {
        tick++;
        if (!spawned()) {
            drive.rest();
            waits = 0;
            // Its land has to be there first.
            if (trip != null) { if (tick > trip.until) endTrip("The train could not come"); else land(); }
            if (tick % 20 == 0 && standsOnLoadedLand()) { spawn(); still = 1000; }
            return;
        }
        if (tick % 10 == 0) near = near();
        if (waiting != null && tick >= quietUntil) { Runnable now = waiting; waiting = null; now.run(); }
        if (!bars.isEmpty() && tick >= barUntil) hideBars();
        if (parts < READY) {
            if (spot == null) park(); else if (near && tick % 10 == 0) build();
            return;
        }
        boolean rolls = !Double.isNaN(glide);
        if (drive.speed == 0 && trip == null && !rolls && pilot(cab) == null && pilot(1 - cab) != null) takeOver(1 - cab);
        // While it drives by itself the driver can sit at either end.
        Player driver = pilot(cab) != null || trip == null && !rolls ? pilot(cab) : pilot(1 - cab);
        // Rolling slowly without power is not its fault.
        if (trip != null && (rolls || battery) && trip.until < Integer.MAX_VALUE) trip.until++;
        if (trip != null) {
            if (tick > trip.until) endTrip(trip.inside ? "The train could not get there" : "The train could not come. Try again");
            else if (trip.to != null && Double.isNaN(goal(trip.to))) endTrip("The track or the station has changed, so the train does not go to " + trip.to.name);
            else if (!trip.inside && driver != null) endTrip("Somebody drives the train now");
        }
        Input keys = driver == null ? null : driver.getCurrentInput();
        boolean jump = keys != null && keys.isJump(), pressed = jump && !space;
        space = jump;
        boolean d = keys != null && keys.isRight(), door = d && !doorKey;
        doorKey = d;
        // Nobody at the lever: a parked train must not start by itself.
        if (driver == null && spot != null && drive.wantsToGo()) drive.rest();
        drive.held = spot != null;
        boolean w = keys != null && keys.isForward(), s = keys != null && keys.isBackward();
        if (!w && !s) handsOff = true;
        else if (trip != null && handsOff && !rolls) {
            trip = null;
            hold(driver);
            tell(driver, Component.text("You drive now. F: it drives by itself again", YELLOW));
        }
        boolean self = trip != null || rolls;
        drive.keys(w && !self, s && !self, jump && !self);
        if (w && !self && drive.ignored()) tell(driver, Component.text("Let go of W, then press it again", YELLOW));
        stuck = w && !self && drive.speed == 0 ? stuck + 1 : 0;
        if (stuck == 40 && !noPower()) plugin.getLogger().info("Stands for 2 s while " + driver.getName() + " holds W: at " + line.point(at, 0, 0).toVector() + ", " + drive.text() + (drive.ignored() ? " (old W)" : "")
            + ", room " + Math.round(line.room(at, way())) + ", land " + Math.round(free(way())) + ", cap " + Math.round(line.path.cap(at, way(), HALF)) + ", doors " + doors + (spot != null ? ", parked" : ", not parked"));
        int lever = drive.reverse ? -9 : drive.lever;
        if (lever != shownLever) { shownLever = lever; turnLever(cab); }
        if (near && tick % 4 == 0) screens(driver);
        double ahead = line.room(at, way()), behind = line.room(at, -way());
        if (pressed && !keys.isBackward()) { shush(); quietUntil = Math.max(quietUntil, tick + 40); }
        if (pressed && !keys.isBackward()) line.world.playSound(where(poses[cab * 2].at(0, 1.5, 0)), "stalin:train.horn", SoundCategory.NEUTRAL, 1.5f, 1);
        if (spot != null) { parked(driver, door && trip == null, ahead, behind); return; }

        land();
        if (drive.speed != 0) openWhenParked = false;
        else if (door) {
            if (Double.isNaN(line.path.parking(at, HALF, 1))) tell(driver, Component.text("The doors only open on straight, level track. Drive on a little", RED));
            // Still rolling onto the blocks. They open in a moment.
            else openWhenParked = true;
        }
        if (dark > 0 && tick - dark >= Numbers.DARK) { if (Double.isNaN(glide) || glideLine != line) rollOut(); }
        rolls = !Double.isNaN(glide);
        if (trip != null && trip.line != line) aim();
        int going = drive.speed < 0 || drive.reverse ? -way() : way();
        boolean alone = trip != null || rolls;
        double left = 1e6, way;
        if (alone) {
            double to = rolls ? glide : trip.goal;
            left = line.path.gap(at, to) * way();
            // On a circle the long way round can be the right one.
            if (line.path.loop && left < -0.05 && drive.speed > 0 && (rolls || !trip.brake)) left += line.length;
            if (drive.speed == 0 && !rolls) trip.brake = false;
            // It is behind it now.
            if (left < -0.05 && drive.speed == 0) { cab = 1 - cab; left = -left; double k = ahead; ahead = behind; behind = k; going = way(); }
            if (left > 0.02 && !rolls) drive.lever = trip.brake ? -2 : Drive.MOST;
            stuckFor = drive.speed == 0 && left > 0.05 && ahead < 0.5 ? stuckFor + 1 : 0;
            if (stuckFor > 100) { stuckFor = 0; if (rolls) { glideLine = null; } else endTrip("The track is blocked, so the train can't go on"); return; }
        }
        double cap = line.path.cap(at, going, HALF), front = Math.min(ahead, free(way()));
        if (rolls) way = drive.battery(crawls(), plugin.batteryPulls, s, s && jump, Math.min(left, front), plugin.top, cap);
        else {
            // The power is gone, but maybe only for a moment: it does not get faster.
            double most = onWire() && !live ? Math.min(quick(), Math.max(0.01, Math.abs(drive.speed))) : quick();
            way = drive.step(driver != null || alone, trip != null && trip.brake ? front : Math.min(left, front), Math.min(behind, free(-way())), most, cap);
        }
        power(way);
        still = drive.speed == 0 ? still + 1 : 0;
        double real = way * way();
        if (way != 0) { crawling = false; push(real); wentWay = real > 0 ? 1 : -1; since += Math.abs(way); if (tick % 4 == 0) stations(); }
        else if (still > 8 && (!alone || Math.abs(left) <= 0.05 || rolls && !plugin.batteryPulls && !s)) {
            // It never gets going again, so it can't get to the station.
            if (rolls && !plugin.batteryPulls && Math.abs(left) > 0.05) { double g = line.path.parking(at, HALF, 1e9); if (!Double.isNaN(g)) { glide = line.path.wrap(g); glideTo = null; } }
            real = roll(rolls ? null : driver);
            if (Double.isNaN(real)) { park(); return; }
        }
        if (real != 0) { at = line.path.wrap(at + real); move(); }
        sounds();
        outside();
        if (ride != null && way != 0) ride.step(way, drive.speed, riders().size(), drive.limited && free(going) < LOOK);
    }

    /**
     * Standing without walls: rolls onto the blocks. Without a driver it also rolls on slowly to the next straight track,
     * so nobody has to stay in a train that stopped in a curve.
     * @return how far to move, or NaN when it stands right
     */
    private double roll(Player driver) {
        double goal = line.path.parking(at, HALF, driver == null ? 1e9 : 1);
        if (Double.isNaN(goal)) return 0;
        double off = goal - at;
        if (Math.abs(off) < 1e-6) { at = line.path.wrap(goal); move(); return Double.NaN; }
        crawling = Math.abs(off) > 1;
        if (crawling && free(off > 0 ? 1 : -1) < 2) return 0;
        double most = Math.min(crawling ? dim ? Math.min(0.2, crawls() * Drive.STEP) : 0.2 : 0.05, Math.abs(off));
        return Math.copySign(most, off);
    }

    /** A parked train that nobody can see costs almost nothing. */
    private boolean near() {
        Location l = line.point(at, 0, 1);
        for (Player p : line.world.getPlayers()) if (p.getLocation().distanceSquared(l) < 80 * 80) return true;
        return false;
    }

    private void parked(Player driver, boolean door, double ahead, double behind) {
        if (onWire() ? tick % 10 == 0 : armUp) power(0);
        if (doors != Doors.SHUT || !doorParts.isEmpty()) tickDoors();
        if (near && tick % 10 == 0) build();
        if (driver != null || trip != null) land(); else if (tick % 100 == 0) letGo(Set.of());
        if (door) switch (doors) {
            case SHUT -> openDoors();
            case OPEN -> closeDoors(driver);
            case CLOSING -> reopen();
            case OPENING -> { }
        }
        if (later != null) {
            emptyFor = trip == null && empty() ? emptyFor + 1 : 0;
            if (tick > later.until) { Trip t = later; later = null; hears(t, "The train did not get empty, so it does not come. Call it again", false); }
            else if (emptyFor > 40) { trip = later; later = null; emptyFor = 0; aim(); }
        }
        if (trip != null) { leave(); return; }
        if (!drive.wantsToGo()) { waits = 0; return; }
        if (noPower() && (drive.reverse || !strands())) {
            boolean back = drive.reverse && strands();
            drive.rest();
            tell(driver, Component.text(back ? "No power. The train can only roll forwards to the next station (W)" : "No power: " + missing() + ". The train can't go", RED));
            return;
        }
        if ((drive.reverse ? behind : ahead) < 0.5) {
            drive.rest();
            tell(driver, Component.text("The track ends here. Drive from the other end of the train", RED));
        } else if (doors != Doors.SHUT) {
            drive.rest();
            tell(driver, Component.text(doors == Doors.CLOSING ? "Wait, the doors are still closing" : "Close the doors first (D)", RED));
            play(driver, "beep", 0.5f);
        } else if (mayStart() && !depart()) drive.rest();
    }

    /** Only so many trains drive at the same time. The others wait here and start by themselves. */
    private boolean mayStart() {
        if (waits == 0) waits = Bukkit.getCurrentTick();
        if (!rail.mayStart(this)) return false;
        waits = 0;
        return true;
    }

    // ---- driving by itself

    /** Where it has to stop for this station, or NaN. */
    private double goal(Station s) { return rail.stations.get(s.id) != s || s.line != line || s.stop == null ? Double.NaN : line.path.parking(s.stop.at(), HALF, Line.NEAR_STOP); }
    /** Can it get there without a machine or the end of the track in between? */
    private boolean reaches(double to) { double d = line.path.gap(at, to); return Math.abs(d) <= line.room(at, d < 0 ? -1 : 1) + 0.05; }

    /** Finds out once where the trip ends. Again only when the line has changed. */
    private void aim() {
        trip.line = line;
        if (trip.to != null) { trip.goal = goal(trip.to); trip.stop = trip.to.stop; }
        else {
            int way = drive.speed < 0 ? -way() : way();
            Auto.Goal g = Auto.soon(line.path, at, way, Math.abs(drive.speed), line.room(at, way));
            trip.stop = null;
            // Nothing in front: it brakes, and rolls back to the nearest one.
            trip.goal = g == null ? line.path.parking(at, HALF, 1e9) : line.path.wrap(at + way * g.left());
        }
        double left = line.path.gap(at, trip.goal) * way() * (drive.speed < 0 ? -1 : 1);
        trip.brake = drive.speed != 0 && left < Auto.brakes(drive.speed);
        if (drive.speed < 0) { cab = 1 - cab; drive.turned(); }
    }

    /** From inside: to this station, or null to stop as soon as the doors can open. Null means it goes, otherwise why not. */
    String go(Player p, Station s) {
        if (!spawned() || parts < READY || !isSeat(p.getVehicle())) return "Sit down in the train first";
        if (!rail.mayDrive(owner, p)) return "Only " + Menus.name(owner) + " and their friends can drive this train";
        if (s == null) {
            if (trip == null) return "The train does not drive by itself now";
            if (spot != null) { trip = null; waits = 0; return null; }
        } else {
            double to = goal(s);
            if (Double.isNaN(to)) return "The train can't stop at " + s.name + ". It needs " + Shape.LONG + " blocks of straight, level track there";
            if (spot != null && Math.abs(line.path.gap(at, to)) <= Line.NEAR_STOP) return "The train is at " + s.name + " already";
            if (!reaches(to)) return "A machine is building on the track before " + s.name;
            // Called from outside while it still stood here: that one comes afterwards.
            if (trip != null && !trip.inside && later == null) later = trip;
        }
        boolean goes = spot == null;
        trip = new Trip(s, p.getUniqueId(), true, Integer.MAX_VALUE);
        trip.going = goes;
        handsOff = false;
        openWhenParked = false;
        aim();
        return null;
    }
    /** Where it goes by itself now. Empty for the next straight track, null when it does not. */
    String target() { return trip == null || !trip.inside ? null : trip.to == null ? "" : trip.to.name; }
    Station targetStation() { return trip == null ? null : trip.to; }
    double targetFar() { return trip == null || Double.isNaN(trip.goal) ? 0 : Math.abs(line.path.gap(at, trip.goal)); }
    double far(Station s) { double to = goal(s); return Double.isNaN(to) ? Double.NaN : Math.abs(line.path.gap(at, to)); }
    Line.Stop here() { return spot == null ? null : line.stationAt(at); }
    boolean powerless() { return dim; }

    void call(Player p, Station s) {
        double to = goal(s), far = Math.abs(line.path.gap(at, to));
        String no = null;
        boolean busy = trip != null && trip.inside || !riders().isEmpty() || spawned() && spot == null && trip == null;
        if (trip != null && !trip.inside) no = trip.to == s ? "The train is on its way already" : "The train is on its way to " + trip.to.name + ". Try again in a moment";
        else if (Double.isNaN(to)) no = "The train can't stop here. It needs " + Shape.LONG + " blocks of straight, level track at the station";
        else if (busy && later != null) no = later.to == s ? "The train comes here as soon as it is empty" : "The train goes to " + later.to.name + " first. Try again in a moment";
        else if (!busy && far <= Line.NEAR_STOP) { if (spawned() && doors == Doors.SHUT) openDoors(); no = "The train is here already"; }
        else if (!busy && !empty()) no = "Somebody is in the train";
        else if (!busy && onWire() && !canPower()) no = "The train has no power, so it can't come: " + missing();
        else if (!busy && !reaches(to)) no = "A machine is building on the track between here and the train";
        if (no != null) { Menus.say(p, no, false); return; }
        if (busy) {
            later = new Trip(s, p.getUniqueId(), false, tick + 12000);
            Menus.say(p, "People are in the train now. It comes to " + s.name + " when they got out", true);
            return;
        }
        double seconds = far / (battery ? Numbers.DEPOT / 3.6 : plugin.top) + 12;
        trip = new Trip(s, p.getUniqueId(), false, tick + (int) (seconds * 40) + 6000);
        aim();
        Menus.say(p, "The train comes to " + s.name + ". It is " + Math.round(far) + " m away, that takes about " + Math.round(seconds / 5) * 5 + " seconds", true);
    }

    /** Parked, with somewhere to go: shuts its doors and leaves. */
    private void leave() {
        if (trip.line != line) aim();
        trip.why = null;
        // Everybody got out before it left.
        if (trip.inside && riders().isEmpty()) { trip = null; waits = 0; return; }
        if (doors == Doors.OPEN) { if (somebodyInDoor()) { trip.why = "someone is in a door"; return; } closeDoors(null); }
        if (doors != Doors.SHUT) return;
        if (!trip.inside && !empty()) { endTrip("Somebody got into the train first"); return; }
        if (noPower() && !(trip.inside && strands())) { if (trip.inside) trip.why = wired() ? "no power here" : "no power, there is no wire here"; else endTrip("The train has no power, so it can't come: " + missing()); return; }
        if (!mayStart()) {
            trip.why = plugin.most + " trains drive already";
            if (!trip.told && !trip.inside) hears(plugin.most + " trains are driving already. Yours starts when one of them has stopped", true);
            trip.told = true;
            return;
        }
        double left = line.path.gap(at, trip.goal);
        if (Math.abs(left) < 0.05) { trip = null; openDoors(); return; }
        // Looking for a seat for everyone in every tick would only repeat itself.
        if (tick % 20 != 0 && trip.told && noSeat) return;
        cab = left > 0 ? 0 : 1;
        noSeat = !depart();
        trip.told = true;
        if (!noSeat) trip.going = true;
    }
    private boolean noSeat;

    private void hears(String text, boolean good) { hears(trip, text, good); }
    private static void hears(Trip t, String text, boolean good) { Player p = Bukkit.getPlayer(t.who); if (p != null) Menus.say(p, text, good); }
    /** Without a driver it then rolls to the next straight track and parks. */
    private void endTrip(String why) { hears(why, false); boolean inside = trip.inside; trip = null; waits = 0; if (inside) hold(pilot(cab) != null ? pilot(cab) : pilot(1 - cab)); }

    /** The driver has the lever again, at the end where they sit. */
    private void hold(Player driver) {
        if (driver == null) return;
        if (pilot(cab) == null) { cab = 1 - cab; drive.turned(); }
        drive.take(quick());
        if (!driver.getUniqueId().equals(rideOf)) { ride = new Ride(); rideOf = driver.getUniqueId(); }
    }

    /** The power is gone: from here it rolls to the next station by itself. */
    private void rollOut() {
        boolean first = Double.isNaN(glide);
        if (drive.speed < 0) { cab = 1 - cab; drive.turned(); }
        double[] stops = new double[line.stops.size()];
        for (int i = 0; i < stops.length; i++) stops[i] = line.path.parking(line.stops.get(i).at(), HALF, Line.NEAR_STOP);
        double v = drive.speed;
        Auto.Goal g = Auto.next(line.path, stops, at, way(), v, line.room(at, way()));
        int way = way();
        // Nothing in front: back to where it came from.
        if (g == null) { way = -way; g = Auto.next(line.path, stops, at, way, 0, line.room(at, way)); }
        glide = g == null ? line.path.parking(at, HALF, 1e9) : line.path.wrap(at + way * g.left());
        glideTo = g == null || g.stop() < 0 ? null : line.stops.get(g.stop());
        glideLine = line;
        if (Double.isNaN(glide)) return;
        // It stands and never gets going again: only to the nearest straight track.
        if (v == 0 && !plugin.batteryPulls) { glide = line.path.wrap(line.path.parking(at, HALF, 1e9)); glideTo = null; }
        lights(true);
        if (!first) return;
        rolled = tick;
        shush();
        quietUntil = tick;
        announce("power", glideTo);
        saidNext = saidArriving = glideTo == null ? null : glideTo.id();
        for (Player p : riders()) play(p, "p_out", 0.6f);
    }
    /** About how long it still rolls. */
    private String about() { double left = Math.abs(line.path.gap(at, glide)); return Auto.about(Auto.seconds(left, Math.abs(drive.speed), crawls(), plugin.batteryPulls)); }
    /** Where it rolls without power, or null. */
    String rolling() { return Double.isNaN(glide) ? null : (glideTo == null ? "straight track" : glideTo.name()) + ", " + about();
    }
    /** There is power again. The driver has the lever at once, a trip goes on. */
    private void powerBack() {
        dark = 0;
        lights(false);
        boolean was = !Double.isNaN(glide);
        glide = Double.NaN;
        glideTo = null;
        if (!was) return;
        Player driver = pilot(cab) != null ? pilot(cab) : pilot(1 - cab);
        if (trip == null) hold(driver); else aim();
        for (Player p : riders()) tell(p, Component.text(trip != null && trip.to != null ? "The power is back. On to " + trip.to.name : p.equals(driver) ? "The power is back. You drive again" : "The power is back", GREEN));
    }

    // ---- land

    private boolean standsOnLoadedLand() {
        for (double s = at - HALF; s <= at + HALF; s += 5) for (int side = -4; side <= 4; side += 4) if (!line.loaded(s, side)) return false;
        return true;
    }

    /** Asks for the land on the track ahead early, and lets go of what is behind. */
    private void land() {
        if (tick % 4 != 0) return;
        int going = drive.speed == 0 ? 0 : drive.speed > 0 ? way() : -way();
        double from = at - (going > 0 ? HALF + 20 : HALF + LOOK), to = at + (going < 0 ? HALF + 20 : HALF + LOOK);
        if (!line.path.loop) { from = Math.max(0.5, from); to = Math.min(line.length - 0.5, to); }
        Set<Long> want = new HashSet<>();
        for (double s = from; s < to + 8; s += 8) for (int side = -4; side <= 4; side += 8) { Location l = line.point(Math.min(s, to), side, 0); want.add(Chunk.getChunkKey(l.getBlockX() >> 4, l.getBlockZ() >> 4)); }
        for (long k : want) if (!held.contains(k) && asked.add(k)) line.world.getChunkAtAsync((int) k, (int) (k >> 32), true).whenComplete((c, bad) -> {
            if (!plugin.isEnabled()) return;
            Bukkit.getScheduler().runTask(plugin, () -> { if (asked.remove(k) && c != null && rail.trains.contains(this)) { c.addPluginChunkTicket(plugin); held.add(k); } });
        });
        letGo(want);
    }

    private void letGo(Set<Long> keep) {
        held.removeIf(k -> { if (keep.contains(k)) return false; line.world.removePluginChunkTicket((int) (long) k, (int) (k >> 32), plugin); return true; });
        asked.retainAll(keep);
    }

    /** How many blocks of track are loaded beyond the end of the train, towards the end of the track (1) or its start (-1). */
    private double free(int side) {
        for (double d = 0; d <= LOOK; d += 4) {
            double s = at + side * (HALF + d);
            if (!line.path.loop && (s < 0 || s > line.length)) return LOOK * 2;
            int[] c = line.chunk(s);
            if (!line.world.isChunkLoaded(c[0], c[1])) return Math.max(0, d - 4);
        }
        return LOOK;
    }

    // ---- things in the way

    /** real is above zero when the train moves towards the end of the track. */
    private void push(double real) {
        if (Math.abs(drive.speed) < 1) return;
        Pose tip = poses[real > 0 ? 0 : 2];
        Vector go = tip.front;
        Location front = where(tip.at(0, 2, 0));
        for (Entity e : line.world.getNearbyEntities(front, 3, 2.4, 3, e -> e instanceof LivingEntity && !(e instanceof ArmorStand) && !e.isInsideVehicle())) {
            boolean player = e instanceof Player;
            if (e instanceof Player p && (p.getGameMode() == GameMode.SPECTATOR || p.isFlying())) continue;
            Vector off = e.getLocation().toVector().subtract(front.toVector());
            double right = off.getX() * -go.getZ() + off.getZ() * go.getX();
            // Not people who wait on the platform.
            if (Math.abs(right) > 2.6 || Math.abs(off.dot(go)) > 1.5) continue;
            Vector side = new Vector(-go.getZ(), 0, go.getX()).multiply(right < 0 ? -1 : 1);
            e.setVelocity(side.multiply(player ? 1.1 : 1.3).add(go.clone().multiply(player ? 0.2 : Math.min(1.5, Math.abs(drive.speed) / 15))).setY(player ? 0.35 : 0.8));
        }
    }

    // ---- power

    private double top() { return !Double.isNaN(glide) ? crawls() : quick(); }
    /** How fast it rolls without power. Slower where a train depot is, because its battery was there first. */
    private double crawls() { return depot ? Math.min(plugin.crawls(), Numbers.DEPOT_CRAWL / 3.6) : plugin.crawls(); }
    /** The fastest that it may drive with the power that it has. */
    private double quick() { return Double.isNaN(most) ? plugin.top : Math.min(most, plugin.top); }
    Piece piece() { return line.chain.at(at).piece(); }
    /** For the screen of a depot. */
    String doing() { Line.Stop s = here(); return dim ? "no power" + (s == null ? "" : ", stands at " + s.name()) : spot != null ? "stands" + (s == null ? "" : " at " + s.name()) : Math.round(Math.abs(drive.speed) * 3.6) + " km/h" + (trip != null && trip.to != null ? ", to " + trip.to.name : ""); }
    private boolean wired() { return line.chain.at(at).piece().wire != null; }
    /** Without the plugin of the power stations every train drives by itself. */
    boolean onWire() { return (electric || plugin.allNeedPower) && rail.wires.power.there(); }
    String missing() { return rail.wires.missing(line.chain.at(at).piece()); }
    private boolean noPower() { return onWire() && !live && !canPower(); }
    /** Parked between two stations. Without power it may still roll to one, so that nobody is stuck there. In a station it stays. */
    private boolean strands() {
        if (!plugin.batteryPulls || line.stationAt(at) != null) return false;
        for (Line.Stop t : line.stops) { double to = line.path.parking(t.at(), HALF, Line.NEAR_STOP); if (!Double.isNaN(to) && reaches(to)) return true; }
        return false;
    }
    boolean canPower() { return rail.wires.power.stored(line.chain.at(at).piece()) >= Numbers.POWER_BACK; }

    /** On the battery of a depot everything goes on, but at most at 40 km/h. */
    private void battery(boolean on) {
        double slow = Numbers.DEPOT / 3.6;
        if (on) most = Math.max(slow, Math.min(quick(), Math.max(slow, Math.abs(drive.speed))) - Numbers.BATTERY_SLOWS * Drive.STEP); else if (live) most = Double.NaN;
        if (on == battery) return;
        battery = on;
        if (!on && !live) return;
        for (Player p : riders()) { play(p, "beep", 0.4f); p.sendMessage(Component.text(on ? "The power station gives no power. The train drives on with the battery of the depot, at most " + (int) Numbers.DEPOT + " km/h" : "The power is back. The train may drive fast again", on ? YELLOW : GREEN)); }
    }
    /** Takes the power for this step from the wire. */
    private void power(double way) {
        if (armUp != (onWire() && wired())) { armUp = !armUp; arm.setItemStack(picture(armUp ? "arm_up" : "arm_down")); }
        if (!onWire()) { live = battery = depot = false; most = Double.NaN; if (dark > 0 || dim) powerBack(); return; }
        Piece here = line.chain.at(at).piece();
        double stored = rail.wires.power.stored(here);
        live = stored > 0 && (live || stored >= Numbers.POWER_BACK);
        depot = rail.wires.power.depot(here);
        battery(live && rail.wires.power.battery(here));
        if (live) rail.wires.power.take(this, here, Math.abs(way));
        Player driver = pilot(cab);
        if (live) { if (dark > 0) powerBack(); }
        else if (dark == 0) dark = Math.max(1, tick);
        // In motion the announcement says it.
        if (!live && spot != null && !dim && tick - dark >= Numbers.DARK) { lights(true); for (Player p : riders()) play(p, "p_out", 0.6f); }
        if (live && stored < 500 && !low) { low = true; if (driver != null) { play(driver, "beep", 0.5f); driver.sendMessage(Component.text((battery ? "The battery of the depot is nearly empty: " : "The power station is nearly empty: ") + Math.round(stored) + " m left", YELLOW)); } }
        else if (stored > 1500) low = false;
        if (live && near && Math.abs(drive.speed) > 5 && tick % 40 == 0 && Math.random() < 0.25) {
            Location l = where(poses[1].at(0, 5.75, Shape.CAR / 2.0));
            line.world.spawnParticle(Particle.ELECTRIC_SPARK, l, 6, 0.3, 0.05, 0.3, 0.1);
            line.world.playSound(l, "stalin:train.p_spark", SoundCategory.NEUTRAL, 0.4f, 1);
        }
    }

    // ---- announcements, only for the people in the train

    /** While driving: what comes next, and a moment before it that it comes. */
    private void stations() {
        // Slowly it takes minutes, so it says it again shortly before. Not right after it said where it goes.
        if (!Double.isNaN(glide)) {
            if (glideTo == null || rolled == 0 || tick - rolled < 200 || Math.abs(line.path.gap(at, glide)) > Math.max(16, Math.abs(drive.speed) * 6)) return;
            rolled = 0;
            announce("arriving", glideTo);
            return;
        }
        // Not in a station: it may stop a little behind the middle.
        if (since < 25 || Math.abs(drive.speed) < 3 || line.stationAt(at) != null) return;
        Line.Stop next = line.next(at, wentWay, null);
        if (next == null) return;
        double left = line.to(at, next, wentWay), soon = Math.max(60, Math.abs(drive.speed) * 6);
        if (left <= soon) {
            if (next.id().equals(saidArriving)) return;
            saidArriving = saidNext = next.id();
            announce("arriving", next);
        } else if (left > soon + 40 && !next.id().equals(saidNext)) {
            saidNext = next.id();
            saidArriving = null;
            announce("next", next);
        }
    }

    private void announce(String what, Line.Stop stop) { waiting = () -> say(what, stop); if (tick >= quietUntil) { Runnable now = waiting; waiting = null; now.run(); } }

    private void say(String what, Line.Stop stop) {
        List<Player> all = riders();
        if (spot != null) for (Player p : line.world.getPlayers()) if (!p.isInsideVehicle() && inside(p)) all.add(p);
        hideBars();
        for (Player p : all) {
            String voice = what, text = switch (what) { case "next" -> "Next stop: " + stop.name(); case "closing" -> "Doors closing"; case "last" -> "Last stop, everybody out please"; case "power" -> "No power. We roll slowly to " + (stop == null ? "straight track" : stop.name()) + (Double.isNaN(glide) ? "" : ", " + about()); default -> null; };
            if (text == null) {
                // Left and right are how this person sits. The last car faces backwards.
                int seat = seatOf(p.getVehicle());
                boolean ahead = seat < 0 || FACE[SEATS.get(seat).car] > 0, right = ahead ? stop.right() : stop.left(), left = ahead ? stop.left() : stop.right();
                voice = left && right ? "both" : left ? "left" : "right";
                text = "Arriving at " + stop.name() + ". Doors on " + (left && right ? "both sides" : "the " + voice);
            }
            // At the top of the screen, so it never covers the speed or the desk.
            BossBar bar = BossBar.bossBar(Component.text(text, NamedTextColor.WHITE, TextDecoration.BOLD), 1, BossBar.Color.BLUE, BossBar.Overlay.PROGRESS);
            bars.put(p, bar);
            p.showBossBar(bar);
            // The voice knows only "next stop". For straight track the text is enough.
            if (!what.equals("power")) play(p, "say_" + voice, 0.6f); else if (stop != null) play(p, "say_next", 0.6f);
        }
        voiceUntil = quietUntil = tick + (what.equals("next") || what.equals("closing") || what.equals("power") ? 66 : 96);
        barUntil = tick + 110;
    }

    /** The horn or a changed mind ends the voice. The text stays. */
    private void shush() { if (tick < voiceUntil) for (Player p : bars.keySet()) for (String n : new String[]{"next", "left", "right", "both", "closing", "last"}) p.stopSound("stalin:train.say_" + n, SoundCategory.NEUTRAL); voiceUntil = 0; }
    private void hideBar(Player p) { BossBar b = bars.remove(p); if (b != null) p.hideBossBar(b); }
    private void hideBars() { bars.forEach(Player::hideBossBar); bars.clear(); }

    // ---- sound and screens

    private static void play(Player p, String name, float loud) { p.playSound(p, "stalin:train." + name, SoundCategory.NEUTRAL, loud, 1); }
    private static void stopSounds(Player p) { for (String n : new String[]{"run1", "run2", "run3", "brake", "say_next", "say_left", "say_right", "say_both", "say_closing", "say_last"}) p.stopSound("stalin:train." + n, SoundCategory.NEUTRAL); }
    private void noise(String name) { for (Pose p : poses) line.world.playSound(where(p.at(0, 1.5, 11)), "stalin:train." + name, SoundCategory.NEUTRAL, 0.7f, 1); }

    /** The driving sound is a 4 second piece. The next one starts just before it ends, or at once when the speed changes a lot. */
    private void sounds() {
        double v = crawling ? dim ? Math.min(4, crawls()) : 4 : Math.abs(drive.speed);
        int want = v < 0.5 ? 0 : v < 9 ? 1 : v < 20 ? 2 : 3;
        if (want != sound || want > 0 && tick >= soundUntil) {
            for (Player p : riders()) {
                if (want != sound && sound > 0) p.stopSound("stalin:train.run" + sound, SoundCategory.NEUTRAL);
                if (want > 0) play(p, "run" + want, 0.6f);
            }
            sound = want;
            soundUntil = tick + 78;
        }
        if (drive.limited && v > 3 && tick % 24 == 0 && tick >= voiceUntil) { Player p = pilot(cab); if (p != null) play(p, "beep", 0.5f); }
    }

    /** For people beside the track: they hear the train come, and the whoosh when it goes by. */
    private void outside() {
        double v = Math.abs(drive.speed);
        if (tick % 5 == 0) for (Player p : line.world.getPlayers()) {
            int[] now = hears.get(p.getUniqueId());
            boolean far = isSeat(p.getVehicle()) || p.getLocation().distanceSquared(where(poses[1].mid)) > 100 * 100;
            int want = far ? 0 : sound;
            if (now != null && now[0] != want) { p.stopSound("stalin:train.run" + now[0], SoundCategory.NEUTRAL); hears.remove(p.getUniqueId()); now = null; if (isSeat(p.getVehicle())) soundUntil = tick; }
            if (want == 0 || now != null && tick < now[1]) continue;
            // It stays on the middle car, so it comes and goes with the train.
            p.playSound(cars[1], "stalin:train.run" + want, SoundCategory.NEUTRAL, 0.35f, 1);
            hears.put(p.getUniqueId(), new int[]{want, tick + 78});
        }
        if (v < 8) return;
        // Where the nose is in 1.2 seconds. The sound is made so that the nose goes by at that moment.
        double s = at + wentWay * (HALF + v * 1.2);
        if (!line.path.loop && (s < 0 || s > line.length)) return;
        Vector there = line.point(s, 0, 2).toVector(), go = line.ahead(s).multiply(wentWay);
        for (Player p : line.world.getPlayers()) {
            Vector off = p.getLocation().toVector().subtract(there);
            double along = off.dot(go);
            // In one tick it goes at most 1.5 blocks.
            if (along > 0 || along < -4 || Math.abs(off.getY()) > 14 || off.lengthSquared() > 32 * 32 || isSeat(p.getVehicle()) || passed.getOrDefault(p.getUniqueId(), 0) > tick) continue;
            passed.put(p.getUniqueId(), tick + 40 + (int) (20 * (1.2 + Shape.LONG / v)));
            p.playSound(where(there), "stalin:train.whoosh" + (v < 19 ? 1 : 2), SoundCategory.NEUTRAL, (float) Math.clamp(v / 24, 0.45, 1), (float) Math.clamp(0.8 + v / 120, 0.85, 1.05));
        }
        if (tick % 1200 == 0) passed.values().removeIf(t -> t < tick);
    }

    /** The train stands: nobody outside hears it drive anymore. */
    private void quiet() {
        hears.forEach((id, now) -> { Player p = Bukkit.getPlayer(id); if (p != null) p.stopSound("stalin:train.run" + now[0], SoundCategory.NEUTRAL); });
        hears.clear();
    }

    private void screens(Player driver) {
        List<Player> all = riders();
        double v = crawling ? dim ? Math.min(4, crawls()) : 4 : Math.abs(drive.speed);
        int going = drive.speed < 0 || drive.reverse ? -way() : way();
        Line.Stop here = line.stationAt(at), next = line.next(at, going, spot != null ? here : null);
        // Just past the middle of a platform it is still this stop.
        boolean arriving = spot == null && here != null && !here.id().equals(lastStop);
        if (arriving) next = here;
        double left = next == null ? line.room(at, going) : arriving ? Math.abs(line.path.gap(at, next.at())) : spot != null && next == here ? line.length : line.to(at, next, going);
        String stop = next != null ? next.name() : line.path.loop ? "NO STATION" : "END OF TRACK", metres = next == null && line.path.loop ? "" : Math.round(Math.max(0, left)) + " m";
        if (trip != null && trip.to != null) { stop = trip.to.name; metres = Math.round(targetFar()) + " m"; }
        if (!Double.isNaN(glide)) { stop = glideTo == null ? "STRAIGHT TRACK" : glideTo.name(); metres = Math.round(Math.abs(line.path.gap(at, glide))) + " m"; }
        if (waits > 0) { stop = "PLEASE WAIT"; metres = plugin.most + " TRAINS DRIVE"; }
        TextColor far = drive.limited && v > 1 ? RED : NamedTextColor.WHITE;
        Path.Piece under = line.path.piece(line.path.wrap(at));
        String kind = under.turn() != 0 ? "CURVE" : under.rise() != 0 ? "RAMP" : "STRAIGHT";
        boolean straight = kind.equals("STRAIGHT");
        double cap = Math.min(top(), line.path.cap(at, going, HALF));
        String door = doors == Doors.SHUT ? "CLOSED" : doors == Doors.CLOSING ? "CLOSING" : "OPEN";
        TextColor lever = drive.lever > 0 ? GREEN : drive.lever < 0 || drive.reverse ? RED : YELLOW;
        for (int i = 0; i < 2; i++) {
            boolean on = i == cab;
            set(screens[i][0], on ? Component.text(stop + "\n", BLUE).append(Component.text(metres, far)) : Component.empty());
            set(screens[i][1], on ? Component.text(Math.round(v * 3.6), NamedTextColor.WHITE) : Component.empty());
            set(screens[i][2], on ? dim ? Component.text("NO POWER", RED) : Component.text(trip != null ? "BY ITSELF" : drive.text(), lever) : Component.empty());
            set(screens[i][3], on ? Component.text(door + "\n", doors == Doors.SHUT ? GREEN : doors == Doors.CLOSING ? YELLOW : RED).append(Component.text(Math.round(cap * 3.6) + "\n" + all.size() + "\n", NamedTextColor.WHITE)).append(Component.text(kind + "\n", straight ? GREEN : YELLOW)).append(Component.text(!onWire() ? "OWN" : battery ? "BATTERY" : live ? "WIRE" : "NO POWER", !onWire() ? GREY : battery ? YELLOW : live ? GREEN : RED)) : Component.empty());
        }
        Component speed = Component.text(Math.round(v * 3.6) + " km/h", NamedTextColor.WHITE), wait = null;
        Component bar = speed.append(Component.text("   " + stop + " " + metres, far));
        boolean rolls = !Double.isNaN(glide), stands = Math.abs(drive.speed) < 0.05;
        if (rolls) bar = Component.text("NO POWER   ", RED).append(speed).append(Component.text("   Rolls to " + (glideTo == null ? "straight track" : glideTo.name()) + ", " + metres + (stands ? "" : ", " + about()), YELLOW));
        else if (battery && spot == null) bar = bar.append(Component.text("   DEPOT BATTERY", YELLOW));
        else if (onWire() && !live && spot == null) bar = bar.append(Component.text("   NO POWER", RED));
        if (trip != null && !rolls) {
            String to = trip.to == null ? "Stops on straight track" : "To " + trip.to.name + (spot == null ? ", " + Math.round(targetFar()) + " m" : "");
            String why = spot != null ? trip.why : stands && stuckFor > 10 ? "the track is blocked" : stands && still > 20 && free(way()) < 2 ? "the land is loading" : null;
            wait = why != null ? Component.text("Waiting: " + why + "   ", RED).append(Component.text(to, YELLOW)) : spot != null ? Component.text("Doors close   ", GREEN).append(Component.text(to, YELLOW)) : speed.append(Component.text("   " + to, YELLOW));
            bar = wait;
        } else if (crawling) bar = Component.text("Nobody drives. Rolling to straight track, where the doors can open", YELLOW);
        else if (spot != null) bar = Component.text(dim ? (wired() ? "No power. Waiting" : "No power, no wire here. Waiting") + (here == null ? "" : " at " + here.name()) : "Stopped" + (here == null ? "" : " at " + here.name()), dim ? RED : GREEN).append(Component.text(doors == Doors.SHUT ? ". Doors closed. Shift: stand up" : ". Doors open. Shift: stand up", GREEN));
        Component drives = drive(spot, door, lever, bar);
        for (Player p : all) {
            Integer t = told.get(p.getUniqueId());
            if (t != null && tick - t <= 30) continue;
            Component mine = p.equals(driver) && trip == null && !rolls && !(dim && spot != null) ? drives : bar;
            if (rolls && p.equals(driver)) mine = mine.append(Component.text("   S: brake", GREY));
            else if (!rolls && (spot != null || trip != null) && (p.equals(driver) || rail.mayDrive(owner, p))) mine = mine.append(Component.text(trip != null ? "   F: stop or change" : "   F: where to?", trip != null ? GREY : YELLOW));
            p.sendActionBar(mine);
        }
        if (tick % 1200 == 0) told.clear();
    }

    private Component drive(Spot spot, String door, TextColor lever, Component bar) {
        return spot == null ? Component.text(drive.text() + "   ", lever).append(bar) : waits > 0 ? Component.text(plugin.most + " trains are driving already. You start when one has stopped. S: stay here", YELLOW) : doors == Doors.SHUT ? Component.text("Doors closed. W: go   D: open the doors", GREEN) : Component.text("Doors " + door.toLowerCase(Locale.ROOT) + ". D: " + (doors == Doors.CLOSING ? "open again" : "close the doors"), YELLOW);
    }

    /** Only sent to the players when it changed. */
    private static void set(TextDisplay d, Component text) { if (!text.equals(d.text())) d.text(text); }

    /** Lets everyone out and takes the train and its walls away. */
    void remove() {
        if (line != null) for (Player p : line.world.getPlayers()) {
            boolean sits = isSeat(p.getVehicle());
            if (!sits && (spot == null || p.isInsideVehicle() || !inside(p) && !on(p))) continue;
            stopSounds(p);
            Location l = outside(p);
            plugin.soft(p);
            if (sits) drop(seatOf(p.getVehicle()));
            p.setFallDistance(0);
            p.teleport(l);
        }
        for (int i = 0; i < seats.length; i++) drop(i);
        drive.rest();
        dropWalls();
        dropDoors();
        doors = Doors.SHUT;
        for (int i = 0; i < 3; i++) { if (ceilings[i] != null) ceilings[i].remove(); ceilings[i] = null; }
        for (int i = 0; i < 2; i++) { if (levers[i] != null) levers[i].remove(); levers[i] = null; for (int k = 0; k < 4; k++) { if (screens[i][k] != null) screens[i][k].remove(); screens[i][k] = null; } }
        if (arm != null) arm.remove();
        arm = null;
        for (int i = 0; i < 3; i++) { if (cars[i] != null) cars[i].remove(); cars[i] = null; }
        waiting = null;
        hideBars();
        quiet();
        ride = null;
        rideOf = null;
        crawling = false;
        glide = Double.NaN;
        glideTo = null;
        dark = 0;
        dim = false;
        letGo(Set.of());
    }
}
