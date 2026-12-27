package smp.defender.train;

import java.util.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.*;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/** What players do with the items: laying and picking up track, putting a train together, placing stations. */
final class Layer {
    private static final int SIGHT = 48;
    /** Somebody who is laying a track. */
    private static final class Work {
        World world;
        /** The open end it starts from, or null for a new track that starts in the block. */
        Path.Spot end;
        int x, y, z;
        /** Where it will go, after the second click. */
        Path path;
        Bed bed;
        String of;
        int idle;
    }
    private record Plan(Path path, String problem) {}

    private final Railway rail;
    private final Menus menus;
    private final Map<UUID, Work> working = new HashMap<>();
    private final Map<UUID, Integer> clicked = new HashMap<>();
    /** Poles that somebody looked at and may build with the next click. */
    private record Wiring(Map<Piece, Wire> plan, int need, int until) {}
    private final Map<UUID, Wiring> wiring = new HashMap<>();

    Layer(Railway rail, Menus menus) { this.rail = rail; this.menus = menus; }

    void forget(Player p) { working.remove(p.getUniqueId()); clicked.remove(p.getUniqueId()); wiring.remove(p.getUniqueId()); }

    /** The game can send one click twice. */
    private boolean twice(Player p) { Integer was = clicked.put(p.getUniqueId(), Bukkit.getCurrentTick()); return was != null && Bukkit.getCurrentTick() - was < 4; }
    private static void tell(Player p, String text, boolean good) { p.sendActionBar(Component.text(text, good ? NamedTextColor.GOLD : NamedTextColor.RED)); }
    private static boolean free(Player p) { return p.getGameMode() == GameMode.CREATIVE; }

    // ---- track

    void click(Player p, boolean right, Block b) {
        if (twice(p) || p.getGameMode() == GameMode.ADVENTURE || p.isInsideVehicle()) return;
        Work w = working.get(p.getUniqueId());
        if (!right) { if (w != null) { working.remove(p.getUniqueId()); tell(p, "Stopped laying track", true); } return; }
        if (b == null) b = p.getTargetBlockExact(SIGHT);
        if (p.isSneaking()) {
            Train t = b == null ? null : rail.wall(b);
            Piece piece = b == null ? null : rail.pieceAt(b);
            if (t != null) menus.train(p, t); else if (piece != null) pickUp(p, piece); else menus.friends(p);
            return;
        }
        if (b == null) { tell(p, "Look at the ground, at most " + SIGHT + " blocks away", false); return; }
        if (w != null && w.world != p.getWorld()) { working.remove(p.getUniqueId()); w = null; }
        if (w == null) { start(p, b); return; }
        if (w.path != null) { build(p, w); return; }
        Plan plan = plan(p, w, b);
        if (plan.path == null) { tell(p, plan.problem, false); return; }
        w.path = plan.path;
        show(p, w, w.path);
    }

    private Block bedOf(Block b) { return rail.pieceAt(b) != null || b.isReplaceable() && !b.isLiquid() ? b : b.getRelative(0, 1, 0); }

    private void start(Player p, Block b) {
        Block bed = bedOf(b);
        Chain.End<Piece> e = rail.openEnd(b.getWorld(), bed.getX() + 0.5, bed.getY(), bed.getZ() + 0.5, 3.5);
        if (e == null && rail.pieceAt(b) != null) { tell(p, "Click the open end of the track, where the red bumper is", false); return; }
        if (e != null && !rail.allowed(e.piece().owner, p)) { tell(p, "That track belongs to " + Menus.name(e.piece().owner), false); return; }
        if (e != null && Builders.steep(e) != 0) { tell(p, "The track ends on a slope. Put a bridge builder here, it goes on from it", false); return; }
        Work w = new Work();
        w.world = b.getWorld();
        w.end = e == null ? null : e.spot();
        w.x = bed.getX(); w.y = bed.getY(); w.z = bed.getZ();
        working.put(p.getUniqueId(), w);
        tell(p, e == null ? "The track starts here. Now right-click where it ends" : "Going on from this track. Now right-click where it ends", true);
        p.playSound(p, Sound.UI_BUTTON_CLICK, SoundCategory.PLAYERS, 0.4f, 1.4f);
    }

    private Plan plan(Player p, Work w, Block b) {
        Block bed = bedOf(b);
        double x = bed.getX() + 0.5, z = bed.getZ() + 0.5, look = Math.toRadians(p.getYaw() + 90);
        Chain.End<Piece> e = rail.openEnd(w.world, x, bed.getY(), z, 3.5);
        if (e != null && e.spot().equals(w.end)) return new Plan(null, "Right-click where the track should end");
        if (e != null && Builders.steep(e) != 0) return new Plan(null, "That track ends on a slope. Only a bridge builder can go on from it");
        if (e == null && rail.pieceAt(b) != null) return new Plan(null, "Tracks only join at their open ends, where the red bumper is");
        Route.Result r = e == null
            ? w.end != null ? Route.toBlock(w.end, x, z, bed.getY(), look) : Route.betweenBlocks(w.x + 0.5, w.z + 0.5, w.y, x, z, bed.getY(), look)
            : w.end != null ? Route.toEnd(w.end, e.spot().turned()) : Route.toBlock(e.spot(), w.x + 0.5, w.z + 0.5, w.y, Double.NaN);
        return new Plan(r.path(), r.problem());
    }

    private Railway.Check check(Player p, Work w, Path path) {
        // The same track is looked at again and again while the player aims.
        String of = path.text();
        if (!of.equals(w.of)) { w.of = of; w.bed = new Bed(path); }
        return rail.check(w.world, path, w.bed, w.bed.slabs, p);
    }

    /** The outline, only for this player: gold is fine, red is blocked. */
    private void show(Player p, Work w, Path path) {
        Railway.Check c = check(p, w, path);
        int need = Route.cost(path), have = Items.TRACK.count(p);
        boolean enough = free(p) || have >= need, good = c.problem() == null && enough;
        Particle.DustOptions dust = new Particle.DustOptions(good ? Color.fromRGB(248, 196, 60) : Color.fromRGB(230, 50, 40), 1.4f), red = new Particle.DustOptions(Color.RED, 1.8f);
        double step = path.length > 60 ? 2 : 1;
        for (double s = 0; s <= path.length; s += step) for (double side = -1.5; side <= 1.5; side += 3) p.spawnParticle(Particle.DUST, Piece.point(w.world, path, Math.min(s, path.length - 1e-6), side, 0.7), 1, 0, 0, 0, 0, dust, true);
        for (Block b : c.red()) for (int i = 0; i < 4; i++) p.spawnParticle(Particle.DUST, b.getLocation().add(i & 1, 1.05, i >> 1), 1, 0, 0, 0, 0, red, true);
        tell(p, c.problem() != null ? c.problem() : need + " track needed" + (free(p) ? "" : ", you have " + have) + (!enough ? "" : w.path != null ? ". Right-click: build it. Left-click: stop" : ". Right-click: end here"), good);
    }

    private void build(Player p, Work w) {
        Railway.Check c = check(p, w, w.path);
        int need = Route.cost(w.path);
        if (c.problem() != null || !free(p) && Items.TRACK.count(p) < need) { show(p, w, w.path); return; }
        if (!free(p)) Items.TRACK.take(p, need);
        Piece piece = new Piece(Railway.newId(), w.world, p.getUniqueId(), w.path, free(p) ? 0 : need, false);
        rail.add(piece);
        p.playSound(p, Sound.BLOCK_ANVIL_USE, SoundCategory.BLOCKS, 0.4f, 1.2f);
        // Go on from the new end, if it is open.
        Path.Spot end = null;
        for (Path.Spot s : List.of(piece.path.end, piece.path.start.turned())) {
            Chain.End<Piece> e = rail.openEnd(w.world, s.x(), s.y(), s.z(), 0.1);
            if (e != null && e.piece() == piece && (w.end != null || Math.hypot(s.x() - w.x - 0.5, s.z() - w.z - 0.5) > 1)) end = s;
        }
        working.remove(p.getUniqueId());
        if (end == null) { tell(p, need + " blocks of track are ready and joined", true); return; }
        Work next = new Work();
        next.world = w.world;
        next.end = end;
        working.put(p.getUniqueId(), next);
        tell(p, need + " blocks of track are ready. Right-click where it goes on, or left-click to stop", true);
    }

    private void pickUp(Player p, Piece piece) {
        if (!rail.allowed(piece.owner, p)) { tell(p, "This track belongs to " + Menus.name(piece.owner), false); return; }
        if (piece.demo) { tell(p, "This is the demo line. /train remove takes it away", false); return; }
        if (rail.busy(piece)) { tell(p, "The train is on this track. Drive it away and park it first", false); return; }
        working.remove(p.getUniqueId());
        rail.withLand(piece.world, piece.chunks(), () -> {
            if (rail.pieces.get(piece.id) != piece) return;
            if (rail.busy(piece)) { tell(p, "The train is on this track", false); return; }
            rail.remove(piece);
            int poles = piece.wire == null ? 0 : piece.wire.paid;
            if (p.isOnline()) Items.POLE.give(p, poles); else if (poles > 0) { Location l = Piece.point(piece.world, piece.path, 1, 0, 1); for (; poles > 0; poles -= 64) l.getWorld().dropItem(l, Items.POLE.make(Math.min(64, poles))); }
            if (p.isOnline()) Items.TRACK.give(p, piece.cost);
            else for (int n = piece.cost; n > 0; n -= 64) { Location l = Piece.point(piece.world, piece.path, 1, 0, 1); l.getWorld().dropItem(l, Items.TRACK.make(Math.min(64, n))); }
            tell(p, piece.cost == 0 ? "The track is gone. It was free, so you get nothing back" : "You got " + piece.cost + " track back", true);
        }, () -> tell(p, "The land did not load. Try again", false));
    }

    /** Twice a second. */
    void tick() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            Items held = Items.of(p.getInventory().getItemInMainHand());
            if (held == Items.POLE) showPoles(p);
        }
        for (Iterator<Map.Entry<UUID, Work>> i = working.entrySet().iterator(); i.hasNext(); ) {
            Map.Entry<UUID, Work> e = i.next();
            Player p = Bukkit.getPlayer(e.getKey());
            Work w = e.getValue();
            if (p == null || p.getWorld() != w.world) { i.remove(); continue; }
            if (!Items.LAYER.is(p.getInventory().getItemInMainHand())) { if (++w.idle > 120) i.remove(); continue; }
            w.idle = 0;
            if (w.path != null) { show(p, w, w.path); continue; }
            Block b = p.getTargetBlockExact(SIGHT);
            Plan plan = b == null ? new Plan(null, "Look at the ground where the track should end") : plan(p, w, b);
            if (plan.path != null) show(p, w, plan.path); else tell(p, plan.problem, false);
        }
    }

    // ---- wire

    void wire(Player p, Block b) {
        if (twice(p) || p.getGameMode() == GameMode.ADVENTURE || p.isInsideVehicle()) return;
        if (b == null) b = p.getTargetBlockExact(SIGHT);
        Piece piece = b == null ? null : rail.pieceAt(b);
        if (piece == null) { tell(p, "Right-click a track with it", false); return; }
        if (!rail.allowed(piece.owner, p)) { tell(p, "This track belongs to " + Menus.name(piece.owner), false); return; }
        if (p.isSneaking()) {
            if (piece.wire == null) { tell(p, "There is no wire over this track", false); return; }
            int paid = piece.wire.paid;
            rail.wires.unwire(piece);
            Items.POLE.give(p, paid);
            tell(p, paid == 0 ? "The wire is gone. It was free, so you get nothing back" : "You got " + paid + " poles back", true);
            return;
        }
        if (piece.wire != null) { tell(p, "This track has its wire. Shift + right-click takes it down", false); return; }
        Wiring was = wiring.remove(p.getUniqueId());
        if (was != null && Bukkit.getCurrentTick() < was.until && was.plan.containsKey(piece)) { buildWire(p, was); return; }
        // This track first, then its neighbours, as far as the poles go.
        Line line = rail.lineOf(piece);
        int have = free(p) ? Integer.MAX_VALUE : Items.POLE.count(p), start = line.chain.links.indexOf(line.chain.link(piece)), first = Wire.places(piece.path).size();
        if (first > have) { tell(p, "This track needs " + first + " poles, you have " + have, false); return; }
        List<Piece> open = new ArrayList<>();
        for (Chain.Link<Piece> k : line.chain.links) if (k.piece().wire == null && rail.allowed(k.piece().owner, p)) open.add(k.piece());
        open.sort(Comparator.comparingInt(k -> Math.abs(line.chain.links.indexOf(line.chain.link(k)) - start)));
        List<Piece> take = new ArrayList<>();
        Set<Long> land = new HashSet<>();
        int left = have;
        for (Piece k : open) { int n = Wire.places(k.path).size(); if (n > left) break; left -= n; take.add(k); land.addAll(k.chunks()); }
        boolean all = take.size() == open.size();
        tell(p, "Looking for places for the poles...", true);
        rail.withLand(piece.world, land, () -> {
            if (!p.isOnline()) return;
            Map<Piece, Wire> plan = new LinkedHashMap<>();
            int need = 0, bare = 0;
            Block blocked = null;
            for (Piece k : take) {
                if (rail.pieces.get(k.id) != k || k.wire != null) continue;
                Poles.Result r = Poles.plan(rail, k);
                if (r.wire() == null) { blocked = r.blocked(); if (k == piece) { tell(p, blockedText(blocked), false); return; } continue; }
                plan.put(k, r.wire());
                need += r.wire().paid;
                bare += r.bare();
            }
            if (plan.isEmpty()) return;
            wiring.put(p.getUniqueId(), new Wiring(plan, need, Bukkit.getCurrentTick() + 1200));
            double metres = plan.keySet().stream().mapToDouble(k -> k.path.length).sum();
            Menus.say(p, Math.round(metres) + " blocks of track need " + need + " poles" + (free(p) ? "" : ", you have " + Items.POLE.count(p)) + (all && blocked == null ? ". That is all that is missing on this line" : "") + ". Right-click the track again to build them", true);
            if (blocked != null) Menus.say(p, "A part is left out. " + blockedText(blocked), false);
            if (bare > 0) Menus.say(p, "In " + bare + " places there is no room for a pole, there it is only wire", true);
            showPoles(p);
        }, () -> tell(p, "The land did not load. Try again", false));
    }

    private static String blockedText(Block b) { return "In the way of the wire: " + b.getType().getKey().getKey().replace('_', ' ') + " at " + b.getX() + " " + b.getY() + " " + b.getZ() + ". It needs 6 free blocks over the track"; }

    private void buildWire(Player p, Wiring w) {
        for (Piece k : w.plan.keySet()) if (rail.pieces.get(k.id) != k || k.wire != null) { tell(p, "The track has changed. Click it again", false); return; }
        if (!free(p) && Items.POLE.count(p) < w.need) { tell(p, "You need " + w.need + " poles", false); return; }
        if (!free(p)) Items.POLE.take(p, w.need);
        Map<Piece, Wire> plan = new LinkedHashMap<>();
        w.plan.forEach((k, wire) -> plan.put(k, free(p) ? new Wire(wire.poles, 0) : wire));
        rail.wires.wire(plan);
        p.playSound(p, Sound.BLOCK_ANVIL_USE, SoundCategory.BLOCKS, 0.4f, 1.4f);
        boolean power = plan.keySet().stream().anyMatch(k -> rail.wires.power.joined(k));
        tell(p, w.need + " poles stand" + (power ? ". The wire has a power station" : rail.wires.power.depots() ? ". Now place a Depot Transformer within 16 blocks of a pole and bring power to it" : rail.wires.power.small() ? ". Now place a small power house within 16 blocks of a pole and bring power poles to it" : ". Now it needs a power station within 48 blocks"), true);
    }

    private void showPoles(Player p) {
        Wiring w = wiring.get(p.getUniqueId());
        if (w == null) return;
        if (Bukkit.getCurrentTick() > w.until) { wiring.remove(p.getUniqueId()); return; }
        Particle.DustOptions dust = new Particle.DustOptions(Color.fromRGB(248, 196, 60), 2f);
        w.plan.forEach((k, wire) -> {
            if (k.world != p.getWorld()) return;
            for (Wire.Pole n : wire.poles) {
                Location l = Piece.point(k.world, k.path, n.s(), n.side(), Wire.UP);
                if (l.distanceSquared(p.getLocation()) > 64 * 64) continue;
                for (double y = n.side() == 0 ? 0 : -6; y <= 1; y += 1) p.spawnParticle(Particle.DUST, l.clone().add(0, y, 0), 1, 0, 0, 0, 0, dust, true);
            }
        });
    }

    // ---- train

    void part(Player p, Items item, ItemStack held, Block b) {
        if (twice(p) || p.getGameMode() == GameMode.ADVENTURE) return;
        Train t = rail.wall(b);
        Piece piece = rail.pieceAt(b);
        Line line = t != null ? t.line : piece != null ? rail.lineOf(piece) : null;
        if (line == null) { tell(p, "Right-click a track with it", false); return; }
        if (t == null) t = rail.trainOn(line);
        if (t != null) {
            if (t.parts == Train.READY) { tell(p, "There is a train on this track already", false); return; }
            if (!rail.allowed(t.owner, p)) { tell(p, "This train belongs to " + Menus.name(t.owner), false); return; }
            if (t.next() != item) { tell(p, "Next comes: " + t.next().name, false); return; }
            t.add(!free(p));
            if (!free(p)) held.subtract();
            rail.save();
            tell(p, t.parts == Train.READY ? "Your train is ready! Right-click a door to get in" : "Good. Next part: " + t.next().name, true);
            return;
        }
        if (item != Items.NOSE) { tell(p, "Start with a nose", false); return; }
        if (!rail.allowed(piece.owner, p)) { tell(p, "This track belongs to " + Menus.name(piece.owner), false); return; }
        double[] near = line.nearest(b.getLocation().add(0.5, 0, 0.5), 6);
        double at = near == null ? Double.NaN : line.path.parking(near[0], Shape.HALF, 40);
        if (Double.isNaN(at)) { tell(p, "A train needs " + Shape.LONG + " blocks of straight, level track here", false); return; }
        Spot spot = Spot.of(line, at);
        for (Shape.Cell c : Spot.CELLS) if (!c.step() && spot.isLoaded(c)) {
            Block in = spot.block(c);
            if (!in.isEmpty() && !Train.snow(in)) { tell(p, "In the way at " + in.getX() + " " + in.getY() + " " + in.getZ() + ": " + in.getType().getKey().getKey().replace('_', ' '), false); return; }
        }
        Chain.Link<Piece> link = line.chain.at(at);
        Train fresh = new Train(rail, p.getUniqueId(), new Train.Place(link.piece(), link.inPiece(line.path.wrap(at)), !link.back()), 1, free(p) ? 0 : 1);
        fresh.line = line;
        fresh.at = line.path.wrap(at);
        rail.trains.add(fresh);
        rail.save();
        if (!free(p)) held.subtract();
        tell(p, "The first nose stands. Next part: " + fresh.next().name, true);
    }

    // ---- station

    void station(Player p, ItemStack held, Block b) {
        if (twice(p) || p.getGameMode() == GameMode.ADVENTURE) return;
        Block at = b.isReplaceable() && !b.isLiquid() ? b : b.getRelative(0, 1, 0);
        Location middle = at.getLocation().add(0.5, 0, 0.5);
        Line best = null;
        double[] near = null;
        for (Line l : rail.lines) { if (!l.world.equals(at.getWorld())) continue; double[] n = l.nearest(middle, 8.6); if (n != null && (near == null || Math.abs(n[1]) < Math.abs(near[1]))) { near = n; best = l; } }
        if (best == null || Math.abs(near[1]) < 2.6) { tell(p, "Place it 3 to 8 blocks beside the middle of a track", false); return; }
        Piece piece = best.chain.at(Math.min(near[0], best.length - 1e-6)).piece();
        if (!rail.allowed(piece.owner, p)) { tell(p, "This track belongs to " + Menus.name(piece.owner), false); return; }
        double s = best.path.parking(near[0], Shape.HALF, 40);
        if (Double.isNaN(s)) { tell(p, "The train needs " + Shape.LONG + " blocks of straight, level track to stop here", false); return; }
        for (Line.Stop o : best.stops) if (Math.abs(best.path.gap(s, o.at())) < 40) { tell(p, "Too close to the station " + o.name(), false); return; }
        for (int i = 0; i < Station.HIGH; i++) { Block c = at.getRelative(0, i, 0); if (!c.isEmpty() && !(i == 0 && c.isReplaceable() && !c.isLiquid()) || rail.covers(c)) { tell(p, "It needs " + Station.HIGH + " free blocks", false); return; } }
        if (!at.getWorld().getNearbyEntities(org.bukkit.util.BoundingBox.of(at).expand(0, 0, 0, 0, 2, 0), e -> e instanceof org.bukkit.entity.LivingEntity).isEmpty()) { tell(p, "Someone is standing there", false); return; }
        int turn = Math.floorMod((int) Math.round(Math.toRadians(p.getYaw() + 270) / (Math.PI / 2)), 4), n = 1;
        String name;
        do name = "STATION " + n++; while (taken(name));
        Station made = new Station(Railway.newId(), at.getWorld(), at.getX(), at.getY(), at.getZ(), p.getUniqueId(), turn, free(p), name);
        rail.addStation(made);
        if (!free(p)) held.subtract();
        p.playSound(p, Sound.BLOCK_ANVIL_PLACE, SoundCategory.BLOCKS, 0.4f, 1.2f);
        menus.station(p, made);
    }
    private boolean taken(String name) { for (Station s : rail.stations.values()) if (s.name.equals(name)) return true; return false; }
}
