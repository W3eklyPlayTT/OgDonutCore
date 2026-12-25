package com.w3eklyplaytt.managers;

import com.w3eklyplaytt.utils.Utils;
import org.bukkit.GameMode;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/** Permission controlled flight toggle for the Spawn world. */
public final class FlyManager implements Listener, CommandExecutor {
    public static final String PERMISSION = "ogdontucore.fly";
    private final JavaPlugin plugin;
    private final Set<UUID> enabled = new HashSet<>();

    public FlyManager(JavaPlugin plugin) { this.plugin = plugin; }

    @Override public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) { sender.sendMessage("Players only."); return true; }
        if (!player.hasPermission(PERMISSION)) { player.sendMessage(color("&cYou don't have permission.")); return true; }
        if (!isSpawnWorld(player)) {
            player.sendMessage(color("&c/fly can only be used in the Spawn world."));
            return true;
        }
        if (player.getGameMode() == GameMode.CREATIVE || player.getGameMode() == GameMode.SPECTATOR) {
            player.setAllowFlight(true);
            player.sendMessage(color("&eFlight is already available in your game mode."));
            return true;
        }

        UUID id = player.getUniqueId();
        if (enabled.remove(id)) {
            if (player.isFlying()) player.setFlying(false);
            player.setAllowFlight(false);
            player.sendMessage(color("&cFlight disabled."));
        } else {
            enabled.add(id);
            player.setAllowFlight(true);
            player.sendMessage(color("&aFlight enabled."));
        }
        return true;
    }

    public boolean isEnabled(Player player) { return enabled.contains(player.getUniqueId()); }

    private boolean isSpawnWorld(Player player) {
        return player.getWorld().getName().equalsIgnoreCase(plugin.getConfig().getString("fly.world", "Spawn"));
    }

    private void stopOutsideSpawn(Player player) {
        if (enabled.remove(player.getUniqueId()) && player.getGameMode() != GameMode.CREATIVE && player.getGameMode() != GameMode.SPECTATOR) {
            if (player.isFlying()) player.setFlying(false);
            player.setAllowFlight(false);
            player.sendMessage(color("&cFlight disabled because you left the Spawn world."));
        }
    }

    @EventHandler public void changedWorld(PlayerChangedWorldEvent event) { stopOutsideSpawn(event.getPlayer()); }
    @EventHandler public void teleported(PlayerTeleportEvent event) {
        if (event.getTo() != null && event.getTo().getWorld() != null
                && !event.getTo().getWorld().getName().equalsIgnoreCase(plugin.getConfig().getString("fly.world", "Spawn"))) {
            stopOutsideSpawn(event.getPlayer());
        }
    }
    @EventHandler public void join(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        if (player.getGameMode() == GameMode.CREATIVE || player.getGameMode() == GameMode.SPECTATOR) player.setAllowFlight(true);
        else if (!isSpawnWorld(player)) player.setAllowFlight(false);
    }
    @EventHandler public void quit(PlayerQuitEvent event) {
        enabled.remove(event.getPlayer().getUniqueId());
        if (event.getPlayer().getGameMode() != GameMode.CREATIVE && event.getPlayer().getGameMode() != GameMode.SPECTATOR
                && event.getPlayer().getAllowFlight()) event.getPlayer().setAllowFlight(false);
    }
    @EventHandler public void changedGameMode(PlayerGameModeChangeEvent event) {
        Player player = event.getPlayer();
        if (event.getNewGameMode() == GameMode.CREATIVE || event.getNewGameMode() == GameMode.SPECTATOR) {
            org.bukkit.Bukkit.getScheduler().runTask(plugin, () -> player.setAllowFlight(true));
        } else if (!isSpawnWorld(player) || !enabled.contains(player.getUniqueId())) {
            org.bukkit.Bukkit.getScheduler().runTask(plugin, () -> player.setAllowFlight(false));
        }
    }

    private String color(String message) { return Utils.colorize(message); }
}
