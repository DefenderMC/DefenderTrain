package smp.defender.common;

import java.io.IOException;
import java.nio.file.*;
import java.util.logging.Logger;
import org.bukkit.plugin.java.JavaPlugin;

/** The plugins were called Stalin... before. This takes over what they saved. The old folders stay where they are. */
public final class OldData {
    private OldData() {}

    static String old(String name) { return "Stalin" + name.substring("Defender".length()); }

    /**
     * Has to be the first thing in onEnable. Copies the folder of the plugin's old name, once.
     * @param also old plugins that did the same things too
     * @return false when the plugin may not start. It is off then
     */
    public static boolean start(JavaPlugin plugin, String... also) {
        java.util.List<String> bad = new java.util.ArrayList<>(java.util.List.of(old(plugin.getName())));
        bad.addAll(java.util.List.of(also));
        for (String name : bad) if (plugin.getServer().getPluginManager().getPlugin(name) != null) {
            // Nothing is copied yet, or later changes of the old plugin would be lost.
            plugin.getLogger().severe("The old plugin " + name + " is still here, and " + plugin.getName() + " replaces it. Take the " + name + " jar out of the plugins folder and restart. " + plugin.getName() + " stays off until then, nothing was changed");
            plugin.getServer().getPluginManager().disablePlugin(plugin);
            return false;
        }
        Path to = plugin.getDataFolder().toPath();
        if (copy(to.resolveSibling(old(plugin.getName())), to, plugin.getLogger())) return true;
        plugin.getLogger().severe(plugin.getName() + " stays off, or it would start without your old data. Is the disk full? It tries again at the next start");
        plugin.getServer().getPluginManager().disablePlugin(plugin);
        return false;
    }

    /** Copies a folder that the radio kept when everything was one plugin. */
    public static void copy(JavaPlugin plugin, String folder) {
        for (String radio : new String[]{"StalinRadio", "DefenderRadio"}) copy(plugin.getDataFolder().toPath().resolveSibling(radio).resolve(folder), plugin.getDataFolder().toPath().resolve(folder), plugin.getLogger());
    }

    /** @return false when it went wrong */
    static boolean copy(Path from, Path to, Logger log) {
        if (Files.exists(to) || !Files.isDirectory(from)) return true;
        Path half = to.resolveSibling(to.getFileName() + "-copying");
        try {
            // Copied next to it first, so a crash halfway never looks finished.
            if (Files.exists(half)) try (var old = Files.walk(half)) { for (Path p : old.sorted(java.util.Comparator.reverseOrder()).toList()) Files.delete(p); }
            Files.createDirectories(half);
            int files = 0;
            try (var all = Files.walk(from)) {
                for (Path p : all.toList()) {
                    Path q = half.resolve(from.relativize(p).toString());
                    // The printer uses the dates of the files, so they must stay the same.
                    if (Files.isDirectory(p)) Files.createDirectories(q); else { Files.copy(p, q, StandardCopyOption.COPY_ATTRIBUTES); files++; }
                }
            }
            Files.move(half, to);
            log.info("Copied " + files + " files from " + from + " to " + to);
            return true;
        } catch (IOException | java.io.UncheckedIOException e) { log.severe("Could not copy " + from + " to " + to + ": " + e); return false; }
    }
}
