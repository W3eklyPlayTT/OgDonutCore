package com.w3eklyplaytt.managers;

import com.w3eklyplaytt.OgDonutCore;
import org.bukkit.Location;
import org.bukkit.OfflinePlayer;
import org.bukkit.World;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntitySpawnEvent;

import java.io.File;
import java.io.IOException;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Per-player, following anti-mob-spawn zones. */
public final class MobSpawnManager implements Listener {

    private final OgDonutCore plugin;
    private final File file;
    private final Set<UUID> protectedPlayers = new HashSet<>();
    private FileConfiguration config;
    private int radius;

    public MobSpawnManager(OgDonutCore plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "mobspawn.yml");
    }

    public void initialize() {
        if (!file.exists()) {
            plugin.getDataFolder().mkdirs();
            config = new YamlConfiguration();
            config.set("settings.radius", 64);
            config.set("disabled-players", List.of());
            save();
        }
        config = YamlConfiguration.loadConfiguration(file);
        radius = Math.max(1, config.getInt("settings.radius", 64));
        for (String id : config.getStringList("disabled-players")) {
            try { protectedPlayers.add(UUID.fromString(id)); }
            catch (IllegalArgumentException e) { plugin.getLogger().warning("Ignoring invalid UUID in mobspawn.yml: " + id); }
        }
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        plugin.getServer().getScheduler().runTaskTimer(plugin, (Runnable) this::clearNearbyMobs, 20L, 100L);
    }

    public boolean isDisabled(OfflinePlayer player) {
        return protectedPlayers.contains(player.getUniqueId());
    }

    public int getRadius() { return radius; }

    public boolean toggle(Player player) {
        UUID id = player.getUniqueId();
        boolean enabled = !protectedPlayers.remove(id);
        if (enabled) protectedPlayers.add(id);
        config.set("disabled-players", protectedPlayers.stream().map(UUID::toString).sorted().toList());
        if (!save()) {
            if (enabled) protectedPlayers.remove(id);
            else protectedPlayers.add(id);
            config.set("disabled-players", protectedPlayers.stream().map(UUID::toString).sorted().toList());
            return false;
        }
        if (enabled) clearNearbyMobs(player);
        return enabled;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onMobSpawn(EntitySpawnEvent event) {
        if (!(event.getEntity() instanceof Mob)) return;
        Location spawn = event.getLocation();
        for (Player player : plugin.getServer().getOnlinePlayers()) {
            if (!protectedPlayers.contains(player.getUniqueId()) || !player.getWorld().equals(spawn.getWorld())) continue;
            if (player.getLocation().distanceSquared(spawn) <= (double) radius * radius) {
                event.setCancelled(true);
                return;
            }
        }
    }

    private void clearNearbyMobs() {
        for (Player player : plugin.getServer().getOnlinePlayers()) {
            if (protectedPlayers.contains(player.getUniqueId())) clearNearbyMobs(player);
        }
    }

    private void clearNearbyMobs(Player player) {
        Location center = player.getLocation();
        World world = player.getWorld();
        double radiusSquared = (double) radius * radius;
        for (Entity entity : world.getNearbyEntities(center, radius, radius, radius)) {
            if (entity instanceof Mob && entity.getLocation().distanceSquared(center) <= radiusSquared) {
                entity.remove();
            }
        }
    }

    private boolean save() {
        try {
            config.save(file);
            return true;
        } catch (IOException e) {
            plugin.getLogger().severe("Could not save mobspawn.yml: " + e.getMessage());
            return false;
        }
    }
}
