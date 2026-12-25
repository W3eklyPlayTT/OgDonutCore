package com.w3eklyplaytt.managers;

import com.w3eklyplaytt.OgDonutCore;
import com.w3eklyplaytt.utils.Utils;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.scheduler.BukkitRunnable;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Five-second spawn warmup; moving or taking damage cancels it. */
public final class SpawnTeleportManager implements Listener {

    private final OgDonutCore plugin;
    private final Map<UUID, BukkitTask> pending = new HashMap<>();
    private final Map<UUID, Location> startLocations = new HashMap<>();

    public SpawnTeleportManager(OgDonutCore plugin) {
        this.plugin = plugin;
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
    }

    public void teleportAfterWarmup(Player player, Location destination) {
        teleportAfterWarmup(player, destination, "spawn");
    }

    public void teleportAfterWarmup(Player player, Location destination, String destinationName) {
        cancel(player, false);
        UUID id = player.getUniqueId();
        startLocations.put(id, player.getLocation().clone());
        Location target = destination.clone();
        player.sendMessage(Utils.colorize("&aTeleporting to " + destinationName + " in &b5 &aseconds. Don't move."));
        final int[] remaining = {5};
        BukkitRunnable countdown = new BukkitRunnable() {
            @Override
            public void run() {
                if (!player.isOnline()) {
                    pending.remove(id);
                    startLocations.remove(id);
                    cancel();
                    return;
                }
                remaining[0]--;
                if (remaining[0] <= 0) {
                    pending.remove(id);
                    startLocations.remove(id);
                    player.teleport(target);
                    player.sendMessage(Utils.colorize("&aTeleported to " + destinationName + "."));
                    cancel();
                    return;
                }
                player.sendMessage(Utils.colorize("&7Teleporting in &b" + remaining[0] + "&7..."));
            }
        };
        BukkitTask task = countdown.runTaskTimer(plugin, 20L, 20L);
        pending.put(id, task);
    }

    public void cancel(Player player, boolean notify) {
        UUID id = player.getUniqueId();
        BukkitTask task = pending.remove(id);
        startLocations.remove(id);
        if (task != null) {
            task.cancel();
            if (notify && player.isOnline()) {
                player.sendMessage(Utils.colorize("&cTeleport cancelled."));
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        if (event.getTo() == null || !pending.containsKey(event.getPlayer().getUniqueId())) return;
        Location from = event.getFrom();
        Location to = event.getTo();
        if (from.getWorld() != to.getWorld() || from.distanceSquared(to) > 0.01) {
            cancel(event.getPlayer(), true);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent event) {
        if (event.getEntity() instanceof Player player && pending.containsKey(player.getUniqueId())) {
            cancel(player, true);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        cancel(event.getPlayer(), false);
    }
}
