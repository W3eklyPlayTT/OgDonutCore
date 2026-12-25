package com.w3eklyplaytt.gui;

import com.w3eklyplaytt.managers.SpawnManager;
import com.w3eklyplaytt.utils.Utils;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.util.*;

/** Configurable paged spawn and AFK location menus. */
public final class SpawnGUI {
    public enum Mode { SPAWN, AFK }
    private static final int DEFAULT_RANDOM_SLOT = 49;
    private static final int DEFAULT_PREVIOUS_SLOT = 45;
    private static final int DEFAULT_NEXT_SLOT = 53;
    private static JavaPlugin plugin;
    private static final EnumMap<Mode, YamlConfiguration> CONFIGS = new EnumMap<>(Mode.class);

    private SpawnGUI() { }

    public static void initialize(JavaPlugin javaPlugin) {
        plugin = javaPlugin;
        ensure("spawn-gui.yml");
        ensure("afk-gui.yml");
        reload();
    }

    public static void reload() {
        if (plugin == null) return;
        CONFIGS.put(Mode.SPAWN, YamlConfiguration.loadConfiguration(new File(plugin.getDataFolder(), "spawn-gui.yml")));
        CONFIGS.put(Mode.AFK, YamlConfiguration.loadConfiguration(new File(plugin.getDataFolder(), "afk-gui.yml")));
    }

    private static void ensure(String name) {
        File file = new File(plugin.getDataFolder(), name);
        if (!file.exists()) plugin.saveResource(name, false);
    }

    public static void open(Player player, boolean isAdmin) { open(player, Mode.SPAWN, 0, isAdmin); }
    public static void openAfk(Player player, boolean isAdmin) { open(player, Mode.AFK, 0, isAdmin); }

    public static void open(Player player, Mode mode, int requestedPage, boolean isAdmin) {
        String fileName = mode == Mode.SPAWN ? "spawn-gui.yml" : "afk-gui.yml";
        YamlConfiguration cfg = CONFIGS.get(mode);
        if (cfg == null) { reload(); cfg = CONFIGS.get(mode); }
        int size = validSize(cfg.getInt("size", 54));
        int dataSlots = Math.max(1, size - 9);
        List<Location> locations = mode == Mode.SPAWN
                ? SpawnManager.getInstance().getSpawns() : SpawnManager.getInstance().getAfkLocations();
        int maxPage = Math.max(0, (locations.size() - 1) / dataSlots);
        int page = Math.min(Math.max(0, requestedPage), maxPage);
        String title = color(cfg.getString("title", mode == Mode.SPAWN ? "ꜱᴘᴀᴡɴꜱ" : "ᴀꜰᴋ ᴀʀᴇᴀꜱ"));
        MenuHolder holder = new MenuHolder(mode, page, isAdmin);
        Inventory inventory = Bukkit.createInventory(holder, size, title);
        holder.inventory = inventory;
        ConfigurationSection items = cfg.getConfigurationSection("items");

        int start = page * dataSlots;
        for (int offset = 0; offset < dataSlots && start + offset < locations.size(); offset++) {
            int index = start + offset;
            Location location = locations.get(index);
            int current = playersNear(location);
            int maxPlayers = Math.max(1, plugin.getConfig().getInt("spawn-gui.max-players", 50));
            boolean full = current >= maxPlayers;
            String itemKey = full ? "maxed-players" : (mode == Mode.SPAWN ? "spawn" : "afk");
            ConfigurationSection itemConfig = items == null ? null : items.getConfigurationSection(itemKey);
            ItemStack item = makeItem(itemConfig, mode, index + 1, current, maxPlayers);
            if (item == null) item = named(full ? Material.REDSTONE_BLOCK : Material.ITEM_FRAME,
                    color("&b" + (mode == Mode.SPAWN ? "Spawn " : "AFK ") + (index + 1)), List.of());
            inventory.setItem(offset, item);
            holder.spawnSlots.put(offset, index);
            if (full) holder.fullSlots.add(offset);
        }

        String randomKey = mode == Mode.SPAWN ? "random-spawn" : "random-afk";
        ConfigurationSection randomConfig = items == null ? null : items.getConfigurationSection(randomKey);
        int randomSlot = randomConfig == null ? DEFAULT_RANDOM_SLOT : randomConfig.getInt("slot", DEFAULT_RANDOM_SLOT);
        if (randomSlot >= 0 && randomSlot < size) {
            ItemStack random = makeItem(randomConfig, mode, 0, 0, Math.max(1, plugin.getConfig().getInt("spawn-gui.max-players", 50)));
            if (random != null) { inventory.setItem(randomSlot, random); holder.controls.put(randomSlot, "random"); }
        }

        ConfigurationSection backConfig = items == null ? null : items.getConfigurationSection("back");
        if (page > 0) {
            int backSlot = backConfig == null ? DEFAULT_PREVIOUS_SLOT : backConfig.getInt("slot", DEFAULT_PREVIOUS_SLOT);
            addControl(inventory, holder, backConfig, backSlot, "back", Material.ARROW, color("#00F986ʙᴀᴄᴋ"));
        }
        ConfigurationSection nextConfig = items == null ? null : items.getConfigurationSection("next");
        if (start + dataSlots < locations.size()) {
            int nextSlot = nextConfig == null ? DEFAULT_NEXT_SLOT : nextConfig.getInt("slot", DEFAULT_NEXT_SLOT);
            addControl(inventory, holder, nextConfig, nextSlot, "next", Material.ARROW, color("#00F986ɴᴇxᴛ"));
        }
        player.openInventory(inventory);
    }

    private static ItemStack makeItem(ConfigurationSection config, Mode mode, int number, int current, int max) {
        if (config == null) return null;
        Material material = Material.matchMaterial(config.getString("material", "PAPER"));
        if (material == null || material.isAir()) return null;
        Map<String, String> replacements = Map.of(
                "%number%", Integer.toString(number),
                "%current_players%", Integer.toString(current),
                "%max_players%", Integer.toString(max),
                "%mode%", mode == Mode.SPAWN ? "Spawn" : "AFK"
        );
        String displayName = config.getString("displayName", config.getString("display-name", " "));
        List<String> lore = config.getStringList("lore").stream().map(line -> color(replace(line, replacements))).toList();
        return named(material, color(replace(displayName, replacements)), lore);
    }

    private static void addControl(Inventory inventory, MenuHolder holder, ConfigurationSection config, int slot,
                                   String action, Material fallback, String fallbackName) {
        if (slot < 0 || slot >= inventory.getSize()) return;
        ItemStack control = config == null ? named(fallback, fallbackName, List.of())
                : makeItem(config, holder.mode, 0, 0, 0);
        if (control == null) control = named(fallback, fallbackName, List.of());
        inventory.setItem(slot, control);
        holder.controls.put(slot, action);
    }

    private static int playersNear(Location location) {
        double radius = Math.max(0, plugin.getConfig().getDouble("spawn-gui.player-radius", 16));
        if (location.getWorld() == null || radius == 0) return 0;
        double square = radius * radius;
        int count = 0;
        for (Player player : location.getWorld().getPlayers()) {
            if (player.getLocation().distanceSquared(location) <= square) count++;
        }
        return count;
    }

    public static boolean isFull(Location location) {
        int max = Math.max(1, plugin.getConfig().getInt("spawn-gui.max-players", 50));
        return playersNear(location) >= max;
    }

    private static ItemStack named(Material material, String name, List<String> lore) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(name);
            if (!lore.isEmpty()) meta.setLore(lore);
            item.setItemMeta(meta);
        }
        return item;
    }

    private static String replace(String text, Map<String, String> replacements) {
        for (var entry : replacements.entrySet()) text = text.replace(entry.getKey(), entry.getValue());
        return text;
    }
    private static String color(String text) { return Utils.colorize(text == null ? "" : text); }
    private static int validSize(int size) { return size >= 9 && size <= 54 && size % 9 == 0 ? size : 54; }

    public static final class MenuHolder implements InventoryHolder {
        private final Mode mode;
        private final int page;
        private final boolean admin;
        private final Map<Integer, Integer> spawnSlots = new HashMap<>();
        private final Set<Integer> fullSlots = new HashSet<>();
        private final Map<Integer, String> controls = new HashMap<>();
        private Inventory inventory;

        private MenuHolder(Mode mode, int page, boolean admin) { this.mode = mode; this.page = page; this.admin = admin; }
        public Mode mode() { return mode; }
        public int page() { return page; }
        public boolean admin() { return admin; }
        public Map<Integer, Integer> spawnSlots() { return spawnSlots; }
        public Set<Integer> fullSlots() { return fullSlots; }
        public Map<Integer, String> controls() { return controls; }
        @Override public Inventory getInventory() { return inventory; }
    }
}
