package com.w3eklyplaytt.managers;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerToggleFlightEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.Vector;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/** Lets survival players double jump in all worlds except configured spawn and RTP areas. */
public final class DoubleJumpManager implements Listener {
    private final JavaPlugin plugin;
    private final RtpManager rtpManager;
    private final FlyManager flyManager;
    private final Set<UUID> armed = new HashSet<>();

    public DoubleJumpManager(JavaPlugin plugin, RtpManager rtpManager, FlyManager flyManager) {
        this.plugin = plugin;
        this.rtpManager = rtpManager;
        this.flyManager = flyManager;
    }

    private boolean allowed(Player player) {
        return allowedAt(player, player.getLocation());
    }

    private boolean allowedAt(Player player, Location location) {
        if (player.getGameMode() == GameMode.CREATIVE || player.getGameMode() == GameMode.SPECTATOR) return false;

        String world = player.getWorld().getName();
        if (plugin.getConfig().getStringList("double-jump.enabled-worlds").stream()
                .noneMatch(name -> name.equalsIgnoreCase(world))) return false;

        return !rtpManager.isRestrictedArea(location) && !rtpManager.isTeleporting(player) && !flyManager.isEnabled(player);
    }

    @EventHandler public void join(PlayerJoinEvent event) {
        Bukkit.getScheduler().runTask(plugin, () -> update(event.getPlayer()));
    }

    @EventHandler public void worldChange(PlayerChangedWorldEvent event) {
        update(event.getPlayer());
    }

    @EventHandler public void move(PlayerMoveEvent event) {
        if (event.getTo() == null) return;
        Player player = event.getPlayer();
        if (!allowedAt(player, event.getTo())) {
            disarm(player);
            return;
        }
        if (player.isOnGround()) arm(player);
    }

    private void update(Player player) {
        if (!allowed(player)) disarm(player);
        else if (player.isOnGround()) arm(player);
    }

    private void arm(Player player) {
        if (player.getAllowFlight()) return;
        armed.add(player.getUniqueId());
        player.setAllowFlight(true);
    }

    private void disarm(Player player) {
        if (armed.remove(player.getUniqueId()) && !player.isFlying() && !flyManager.isEnabled(player)) player.setAllowFlight(false);
    }

    @EventHandler public void flight(PlayerToggleFlightEvent event) {
        Player player = event.getPlayer();
        if (!allowed(player) || !armed.remove(player.getUniqueId())) return;
        event.setCancelled(true);
        player.setAllowFlight(false);

        double height = plugin.getConfig().getDouble("double-jump.height", 1.1);
        double forward = plugin.getConfig().getDouble("double-jump.forward", 0.65);
        Vector velocity = player.getVelocity();
        Vector direction = player.getLocation().getDirection().setY(0);
        if (direction.lengthSquared() > 0) velocity.add(direction.normalize().multiply(forward));
        velocity.setY(Math.max(0.1, height));
        player.setVelocity(velocity);
        if (SettingsManager.preferenceEnabled(player.getUniqueId(), "sounds_notifications", true))
            player.playSound(player.getLocation(), Sound.ENTITY_BAT_TAKEOFF, 0.7f, 1.2f);
    }
}
