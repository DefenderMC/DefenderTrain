package smp.defender.train;

import java.util.Locale;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

/** What one ride did to the server. */
final class Ride {
    private double way, top, sum, worst;
    private int moving, slow, waited, ticks, riders;

    /** Called for every tick in which the train moved. */
    void step(double moved, double speed, int people, boolean waits) {
        moving++;
        way += Math.abs(moved);
        top = Math.max(top, Math.abs(speed));
        riders = Math.max(riders, people);
        if (waits) waited++;
    }

    /** One finished server tick, in milliseconds. Over 50 the server falls behind. */
    void tick(double ms) {
        sum += ms;
        worst = Math.max(worst, ms);
        if (ms > 50) slow++;
        ticks++;
    }

    boolean empty() { return moving == 0 || ticks == 0; }

    String text() {
        if (empty()) return "No ride yet";
        return String.format(Locale.ROOT, "3 cars, %d riders, %.0f blocks in %.0f s, top %.0f km/h. Server tick: %.1f ms on average, worst %.0f ms, %d of %d too slow (over 50). Waited for land %.1f s. TPS now %.1f",
            riders, way, moving / 20.0, top * 3.6, sum / ticks, worst, slow, ticks, waited / 20.0, Math.min(20, Bukkit.getTPS()[0]));
    }

    void tell(Player p) {
        if (empty()) return;
        p.sendMessage(Component.text(text(), NamedTextColor.GRAY));
        Bukkit.getLogger().info("[DefenderTrain] Ride of " + p.getName() + ": " + text() + ". Ping " + p.getPing() + " ms");
    }
}
