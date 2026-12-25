package com.w3eklyplaytt.managers;

import com.w3eklyplaytt.OgDonutCore;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

import java.io.File;
import java.io.IOException;
import java.util.*;

public class SpawnManager {

    private static SpawnManager instance;
    private final List<Location> spawns = new ArrayList<>();
    private final List<Location> afkLocations = new ArrayList<>();
    private File spawnFile;
    private File afkFile;
    private FileConfiguration spawnConfig;
    private int roundRobinIndex = 0;
    private OgDonutCore plugin;

    private SpawnManager() {}

    public static SpawnManager getInstance() {
        if (instance == null) instance = new SpawnManager();
        return instance;
    }

    public void initialize(OgDonutCore plugin) {
        this.plugin = plugin;
        spawnFile = new File(plugin.getDataFolder(), "spawns.yml");
        afkFile = new File(plugin.getDataFolder(), "afk-spawns.yml");
        if (!spawnFile.exists()) {
            spawnFile.getParentFile().mkdirs();
            try { spawnFile.createNewFile(); } catch (IOException e) { e.printStackTrace(); }
        }
        spawnConfig = YamlConfiguration.loadConfiguration(spawnFile);
        loadSpawns();
        if (!afkFile.exists()) {
            try { afkFile.createNewFile(); } catch (IOException e) { e.printStackTrace(); }
        }
        loadAfkLocations();
    }

    // ── reload ─────────────────────────────────────────────────────────────────

    /**
     * Re-read spawns.yml from disk without a full plugin restart.
     */
    public void reload() {
        if (spawnFile == null || plugin == null) return;
        spawnConfig = YamlConfiguration.loadConfiguration(spawnFile);
        roundRobinIndex = 0;
        loadSpawns();
        loadAfkLocations();
    }

    // ── persistence ────────────────────────────────────────────────────────────

    private void loadSpawns() {
        spawns.clear();
        ConfigurationSection section = spawnConfig.getConfigurationSection("spawns");
        if (section == null) return;
        for (String key : section.getKeys(false)) {
            String worldName = section.getString(key + ".world");
            World world = Bukkit.getWorld(worldName != null ? worldName : "");
            if (world == null) continue;
            double x = section.getDouble(key + ".x");
            double y = section.getDouble(key + ".y");
            double z = section.getDouble(key + ".z");
            float yaw   = (float) section.getDouble(key + ".yaw");
            float pitch = (float) section.getDouble(key + ".pitch");
            spawns.add(new Location(world, x, y, z, yaw, pitch));
        }
    }

    private void loadAfkLocations() {
        afkLocations.clear();
        FileConfiguration config = YamlConfiguration.loadConfiguration(afkFile);
        ConfigurationSection section = config.getConfigurationSection("afk-locations");
        if (section == null) return;
        for (String key : section.getKeys(false)) {
            String worldName = section.getString(key + ".world", "");
            World world = Bukkit.getWorld(worldName);
            if (world == null) continue;
            afkLocations.add(new Location(world, section.getDouble(key + ".x"), section.getDouble(key + ".y"),
                    section.getDouble(key + ".z"), (float) section.getDouble(key + ".yaw"), (float) section.getDouble(key + ".pitch")));
        }
    }

    private void saveAfkLocations() {
        FileConfiguration config = new YamlConfiguration();
        for (int i = 0; i < afkLocations.size(); i++) {
            Location loc = afkLocations.get(i);
            String path = "afk-locations.afk" + (i + 1);
            config.set(path + ".world", loc.getWorld().getName());
            config.set(path + ".x", loc.getX());
            config.set(path + ".y", loc.getY());
            config.set(path + ".z", loc.getZ());
            config.set(path + ".yaw", (double) loc.getYaw());
            config.set(path + ".pitch", (double) loc.getPitch());
        }
        try { config.save(afkFile); } catch (IOException e) { e.printStackTrace(); }
    }

    public void addAfkLocation(Location location) { afkLocations.add(location.clone()); saveAfkLocations(); }

    public boolean removeAfkLocation(int index) {
        if (index < 0 || index >= afkLocations.size()) return false;
        afkLocations.remove(index);
        saveAfkLocations();
        return true;
    }

    public List<Location> getAfkLocations() { return Collections.unmodifiableList(afkLocations); }

    public void saveSpawns() {
        spawnConfig.set("spawns", null);
        for (int i = 0; i < spawns.size(); i++) {
            Location loc = spawns.get(i);
            String path = "spawns.spawn" + (i + 1);
            spawnConfig.set(path + ".world", loc.getWorld().getName());
            spawnConfig.set(path + ".x", loc.getX());
            spawnConfig.set(path + ".y", loc.getY());
            spawnConfig.set(path + ".z", loc.getZ());
            spawnConfig.set(path + ".yaw",   (double) loc.getYaw());
            spawnConfig.set(path + ".pitch", (double) loc.getPitch());
        }
        try { spawnConfig.save(spawnFile); } catch (IOException e) { e.printStackTrace(); }
    }

    // ── spawn list ops ──────────────────────────────────────────────────────────

    public void addSpawn(Location loc) {
        spawns.add(loc.clone());
        saveSpawns();
    }

    public boolean removeSpawn(int index) {
        if (index < 0 || index >= spawns.size()) return false;
        spawns.remove(index);
        if (roundRobinIndex >= spawns.size()) roundRobinIndex = 0;
        saveSpawns();
        return true;
    }

    public List<Location> getSpawns() {
        return Collections.unmodifiableList(spawns);
    }

    public int getSpawnCount() {
        return spawns.size();
    }

    // ── teleport logic ──────────────────────────────────────────────────────────

    /**
     * Teleport a player to the next spawn in round-robin order.
     * Used for new-join distribution.
     */
    public boolean teleportNext(Player player) {
        if (spawns.isEmpty()) return false;
        Location dest = spawns.get(roundRobinIndex % spawns.size());
        roundRobinIndex = (roundRobinIndex + 1) % spawns.size();
        player.teleport(dest);
        return true;
    }

    /**
     * Teleport a player to a specific spawn by 0-based index.
     */
    public boolean teleportTo(Player player, int index) {
        if (index < 0 || index >= spawns.size()) return false;
        player.teleport(spawns.get(index));
        return true;
    }

    /**
     * Teleport a player to a random spawn.
     */
    public boolean teleportRandom(Player player) {
        if (spawns.isEmpty()) return false;
        int idx = new Random().nextInt(spawns.size());
        player.teleport(spawns.get(idx));
        return true;
    }

    /**
     * Returns true if the player has a bed/respawn anchor set.
     */
    public boolean hasBedSpawn(Player player) {
        return player.getBedSpawnLocation() != null;
    }
}
