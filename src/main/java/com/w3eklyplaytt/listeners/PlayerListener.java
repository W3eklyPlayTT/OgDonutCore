package com.w3eklyplaytt.listeners;

import com.w3eklyplaytt.managers.SpawnManager;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerRespawnEvent;

public class PlayerListener implements Listener {

    /**
     * Send first-time players to a spawn. Returning players stay where they logged out.
     */
    @EventHandler(priority = EventPriority.NORMAL)
    public void onPlayerJoin(PlayerJoinEvent event) {
        var player = event.getPlayer();
        event.setJoinMessage(null);
        SpawnManager sm = SpawnManager.getInstance();

        if (sm.getSpawnCount() == 0) return;

        if (!player.hasPlayedBefore()) sm.teleportNext(player);
    }

    @EventHandler
    public void onPlayerQuit(org.bukkit.event.player.PlayerQuitEvent event) {
        event.setQuitMessage(null);
    }

    /**
     * Only redirect a death respawn when Bukkit found no valid bed or respawn anchor.
     */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPlayerRespawn(PlayerRespawnEvent event) {
        var player = event.getPlayer();
        SpawnManager sm = SpawnManager.getInstance();

        if (sm.getSpawnCount() == 0) return;

        if (!event.isBedSpawn() && !event.isAnchorSpawn()) {
            // A valid bed or charged respawn anchor is never replaced.
            var loc = sm.getSpawns().get(
                    (int)(Math.random() * sm.getSpawnCount())
            );
            event.setRespawnLocation(loc);
        }
    }

}
