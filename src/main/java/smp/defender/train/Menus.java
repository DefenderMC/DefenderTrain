package smp.defender.train;

import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.*;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.input.*;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import io.papermc.paper.dialog.DialogResponseView;
import java.util.*;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.*;
import org.bukkit.entity.Player;

/** The windows with buttons and text fields. They are the game's own, so nobody needs a mod. */
class Menus {
    private final Railway rail;
    Menus(Railway rail) { this.rail = rail; }

    void show(Player p, String title, String text, List<? extends DialogInput> inputs, List<ActionButton> buttons) { show(p, title, Component.text(text), inputs, buttons); }
    void show(Player p, String title, Component text, List<? extends DialogInput> inputs, List<ActionButton> buttons) {
        p.showDialog(Dialog.create(f -> f.empty()
            .base(DialogBase.builder(Component.text(title)).canCloseWithEscape(true).body(List.of(DialogBody.plainMessage(text, 300))).inputs(inputs).build())
            .type(DialogType.multiAction(buttons, ActionButton.builder(Component.text("Close")).build(), 2))));
    }

    ActionButton button(Player p, String label, Consumer<DialogResponseView> job) {
        return ActionButton.builder(Component.text(label)).width(150).action(DialogAction.customClick(
            (view, who) -> Bukkit.getScheduler().runTask(rail.plugin, () -> { if (p.isOnline()) job.accept(view); }),
            ClickCallback.Options.builder().uses(1).lifetime(java.time.Duration.ofMinutes(10)).build())).build();
    }

    /** A line in the chat with words to click on. */
    void offer(Player p, String text, Map<String, Runnable> choices) {
        Component t = Component.text(text, NamedTextColor.GOLD);
        for (Map.Entry<String, Runnable> c : choices.entrySet()) t = t.append(Component.text("  [" + c.getKey() + "]", NamedTextColor.GREEN).clickEvent(net.kyori.adventure.text.event.ClickEvent.callback(
            who -> Bukkit.getScheduler().runTask(rail.plugin, () -> { if (p.isOnline()) c.getValue().run(); }), ClickCallback.Options.builder().uses(3).lifetime(java.time.Duration.ofMinutes(30)).build())));
        p.sendMessage(t);
    }

    static void say(Player p, String text, boolean good) { p.sendMessage(Component.text(text, good ? NamedTextColor.GOLD : NamedTextColor.RED)); }

    void station(Player p, Station s) {
        if (!rail.allowed(s.owner, p)) {
            StringBuilder t = new StringBuilder();
            if (s.line != null) for (Line.Stop o : s.line.stops) if (!o.id().equals(s.id)) t.append("To ").append(o.name()).append(": ").append(Math.round(Math.abs(s.line.path.gap(s.stop.at(), o.at())))).append(" m\n");
            show(p, s.name, t.isEmpty() ? "There is no other station on this line." : t.toString().trim(), List.of(), List.of(call(p, s)));
            return;
        }
        List<SingleOptionDialogInput.OptionEntry> sides = List.of(
            SingleOptionDialogInput.OptionEntry.create("NEAR", Component.text("This side"), s.doors == Station.Doors.NEAR),
            SingleOptionDialogInput.OptionEntry.create("FAR", Component.text("Other side"), s.doors == Station.Doors.FAR),
            SingleOptionDialogInput.OptionEntry.create("BOTH", Component.text("Both sides"), s.doors == Station.Doors.BOTH));
        show(p, "Station", "The name is on the sign and on the driver's screen.",
            List.of(DialogInput.text("name", Component.text("Name")).initial(s.name).maxLength(Station.LONGEST_NAME).build(), DialogInput.singleOption("doors", Component.text("Doors open on"), sides).build()),
            List.of(call(p, s), button(p, "Save", v -> {
                if (!alive(p, s)) return;
                String name = Objects.requireNonNullElse(v.getText("name"), "").replaceAll("[\\p{Cntrl}§]", "").trim();
                if (!name.isEmpty()) s.name = name.substring(0, Math.min(Station.LONGEST_NAME, name.length()));
                String side = v.getText("doors");
                for (Station.Doors d : Station.Doors.values()) if (d.name().equals(side)) s.doors = d;
                rail.changed(s);
                say(p, "Station " + s.name + " is saved", true);
            }), button(p, "Pick up", v -> {
                if (!alive(p, s)) return;
                rail.removeStation(s);
                if (!s.free) Items.STATION.give(p, 1);
                say(p, "You picked up " + s.name, true);
            })));
    }
    /** The train comes to this station by itself. Everybody may do that who may drive it. */
    private ActionButton call(Player p, Station s) {
        return button(p, "Call the train", v -> {
            if (rail.stations.get(s.id) != s || p.getWorld() != s.world || p.getLocation().distanceSquared(s.middle()) > 24 * 24) return;
            Train t = s.line == null || s.stop == null ? null : rail.trainOn(s.line);
            if (s.stop == null) say(p, "There is no track at this station", false);
            else if (t == null || t.parts < Train.READY) say(p, "There is no finished train on this line", false);
            else if (!rail.mayDrive(t.owner, p)) say(p, "Only " + name(t.owner) + " and their friends may use this train", false);
            else t.call(p, s);
        });
    }
    /** F in the train: pick a station and it drives there by itself. */
    void where(Player p, Train t) {
        if (t.parts < Train.READY || t.line == null) return;
        if (!rail.mayDrive(t.owner, p)) { say(p, "Only " + name(t.owner) + " and their friends can say where this train goes", false); return; }
        String to = t.target();
        Line.Stop here = t.here();
        boolean drives = to != null && !t.parked();
        List<ActionButton> all = new ArrayList<>();
        if (to != null) all.add(button(p, "Stop the train", v -> go(p, t, null)));
        List<Station> near = new ArrayList<>();
        for (Station s : rail.stations.values()) if (s.line == t.line && s != t.targetStation() && !(here != null && here.id().equals(s.id)) && !Double.isNaN(t.far(s))) near.add(s);
        near.sort(Comparator.comparingDouble(t::far));
        for (Station s : near.subList(0, Math.min(18, near.size()))) all.add(button(p, s.name + ", " + Math.round(t.far(s)) + " m", v -> go(p, t, s)));
        String text = t.rolling() != null ? "There is no power. The train rolls slowly to " + t.rolling() + "." : t.powerless() ? "No power: " + t.missing() + ". The train goes when there is power." : near.isEmpty() && to == null ? "There is no other station on this line where the train can stop. Put up a station sign beside straight track."
            : drives ? Math.round(t.targetFar()) + " m left. It stops on straight track, where the doors can open." : to != null ? "It leaves in a moment." : here != null ? "You are at " + here.name() : "Pick a station. The train drives there by itself.";
        show(p, to == null || to.isEmpty() ? "Where to?" : "On the way to " + to, text, List.of(), all);
    }
    private void go(Player p, Train t, Station s) {
        String no = rail.trains.contains(t) && t.isSeat(p.getVehicle()) ? t.go(p, s) : "Sit down in the train first";
        if (no != null) say(p, no, false);
    }

    private boolean alive(Player p, Station s) { return rail.stations.get(s.id) == s && rail.allowed(s.owner, p); }

    /** Shift + right-click on a train. */
    void train(Player p, Train t) {
        if (!rail.allowed(t.owner, p)) { say(p, "This train belongs to " + name(t.owner), false); return; }
        List<ActionButton> all = new ArrayList<>();
        all.add(button(p, "Take apart", v -> takeApart(p, t)));
        if (t.owner.equals(p.getUniqueId())) all.add(button(p, "Friends", v -> friends(p)));
        // Only the owner decides how the train drives, not their friends.
        boolean mine = t.owner.equals(p.getUniqueId()) || p.hasPermission("defender.train");
        if (mine && t.parts == Train.READY && rail.wires.power.there() && !rail.plugin.allNeedPower) all.add(button(p, t.electric ? "Drive without the wire" : "Drive on the wire", v -> electric(p, t)));
        show(p, "Train of " + name(t.owner), t.parts < Train.READY ? "Not finished. Next part: " + t.next().name + "." : "Taking it apart gives you every part back. The train has to be parked and empty.\n\n" + (t.onWire() ? "It drives on the wire and needs a power station." : "It drives by itself, without a wire."), List.of(), all);
    }

    private void electric(Player p, Train t) {
        if (!rail.trains.contains(t) || !t.owner.equals(p.getUniqueId()) && !p.hasPermission("defender.train")) return;
        if (!t.parked()) { say(p, "The train has to be parked", false); return; }
        if (!t.electric && !t.canPower()) { say(p, "There is no power for the train: " + t.missing(), false); return; }
        t.electric = !t.electric;
        rail.save();
        if (!t.electric) { say(p, "The train drives by itself again", true); return; }
        double wired = rail.wires.powered(t.line);
        say(p, "The train drives on the wire now. " + Math.round(wired) + " of " + Math.round(t.line.length) + " blocks of this line have power" + (t.line.length - wired > 1 ? ". Where there is none, the train rolls on to the next station and waits there" : ""), true);
    }

    private void takeApart(Player p, Train t) {
        if (!rail.trains.contains(t) || !rail.allowed(t.owner, p)) return;
        if (!t.parked() || !t.empty()) { say(p, "The train has to be parked and empty", false); return; }
        t.remove();
        rail.trains.remove(t);
        rail.save();
        for (int i = 0; i < t.parts; i++) if ((t.paid >> i & 1) != 0) Train.ORDER[i].give(p, 1);
        say(p, t.paid == 0 ? "The train is gone. It was free, so there are no parts" : "You have the parts of the train back", true);
    }

    /** Who may change the tracks, stations and trains of this player. */
    void friends(Player p) {
        UUID me = p.getUniqueId();
        List<String> names = rail.friends(me).stream().map(Menus::name).toList();
        boolean closed = rail.isClosed(me);
        show(p, "Your railway", "Friends can lay and pick up your track, change your stations and take your train apart.\n\nFriends: " + (names.isEmpty() ? "nobody yet" : String.join(", ", names)) + "\nYour train can be driven by: " + (closed ? "you and your friends" : "everyone"),
            List.of(DialogInput.text("name", Component.text("Player name")).maxLength(16).build()),
            List.of(button(p, "Add friend", v -> friend(p, v.getText("name"), true)), button(p, "Remove friend", v -> friend(p, v.getText("name"), false)),
                button(p, closed ? "Let everyone drive" : "Only friends drive", v -> { rail.switchClosed(me); friends(p); })));
    }

    private void friend(Player p, String name, boolean add) {
        name = name == null ? "" : name.trim();
        UUID who = null;
        if (add) { OfflinePlayer o = name.isEmpty() ? null : Bukkit.getOfflinePlayerIfCached(name); if (o != null && !o.getUniqueId().equals(p.getUniqueId())) who = o.getUniqueId(); }
        else for (UUID f : rail.friends(p.getUniqueId())) if (name(f).equalsIgnoreCase(name)) who = f;
        if (who == null) { say(p, add ? "Nobody called \"" + name + "\" has played here" : "\"" + name + "\" is not on your list", false); return; }
        rail.befriend(p.getUniqueId(), who, add);
        say(p, name(who) + (add ? " is now your railway friend" : " is not your railway friend anymore"), true);
        friends(p);
    }

    static String name(UUID who) { if (who.equals(Railway.SERVER)) return "the server"; String n = Bukkit.getOfflinePlayer(who).getName(); return n == null ? "someone" : n; }
}
