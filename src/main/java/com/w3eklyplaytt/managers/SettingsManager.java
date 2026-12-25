package com.w3eklyplaytt.managers;

import com.w3eklyplaytt.utils.Utils;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.ScoreboardManager;

import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Player toggle menu configured through settings.yml. */
public final class SettingsManager implements Listener, CommandExecutor {
    private static SettingsManager instance;
    private final JavaPlugin plugin;
    private final File settingsFile;
    private final File dataFile;
    private final Map<UUID, ViewState> openMenus = new HashMap<>();
    private final Map<UUID, Map<String, Boolean>> preferenceCache = new ConcurrentHashMap<>();
    private FileConfiguration settings;
    private FileConfiguration data;

    public SettingsManager(JavaPlugin plugin) {
        instance = this;
        this.plugin = plugin;
        settingsFile = new File(plugin.getDataFolder(), "settings.yml");
        dataFile = new File(plugin.getDataFolder(), "SettingsData.yml");
        if (!settingsFile.exists()) plugin.saveResource("settings.yml", false);
        settings = YamlConfiguration.loadConfiguration(settingsFile);
        try (InputStream resource = plugin.getResource("settings.yml")) {
            if (resource != null) settings.setDefaults(YamlConfiguration.loadConfiguration(new InputStreamReader(resource, StandardCharsets.UTF_8)));
        } catch (IOException exception) {
            plugin.getLogger().warning("Could not load bundled settings defaults: " + exception.getMessage());
        }
        settings.options().copyDefaults(true);
        settings.set("toggles.tpa_confirm_menu.default", false);
        save(settings, settingsFile);
        if (!dataFile.exists()) {
            try { plugin.getDataFolder().mkdirs(); dataFile.createNewFile(); }
            catch (IOException exception) { throw new IllegalStateException("Could not create SettingsData.yml", exception); }
        }
        data = YamlConfiguration.loadConfiguration(dataFile);
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (label.equalsIgnoreCase("settingsapply")) {
            if (!(sender instanceof org.bukkit.command.ConsoleCommandSender) && !sender.hasPermission("ogdonutcore.settings.internal")) {
                sender.sendMessage(color("&cYou don't have permission."));
                return true;
            }
            if (args.length != 3) { sender.sendMessage("Usage: /settingsapply <feature> <player> <on|off>"); return true; }
            String key = args[0].toLowerCase(Locale.ROOT);
            ConfigurationSection toggle = settings.getConfigurationSection("toggles." + key);
            Player target = Bukkit.getPlayerExact(args[1]);
            if (toggle == null || target == null || (!args[2].equalsIgnoreCase("on") && !args[2].equalsIgnoreCase("off"))) return true;
            boolean enabled = args[2].equalsIgnoreCase("on");
            setEnabled(target.getUniqueId(), key, enabled);
            applyNativeSetting(target, key, enabled);
            return true;
        }
        if (sender instanceof Player player) {
            if (args.length != 0) {
                player.sendMessage(color("&eUsage: /settings"));
                return true;
            }
            open(player);
            return true;
        }
        if (args.length >= 2) {
            String key = args[0].toLowerCase(Locale.ROOT);
            ConfigurationSection toggle = settings.getConfigurationSection("toggles." + key);
            if (toggle == null) { sender.sendMessage("Unknown setting. Use one of: " + String.join(", ", settings.getConfigurationSection("toggles").getKeys(false))); return true; }
            Player target = Bukkit.getPlayerExact(args[1]);
            if (target == null) { sender.sendMessage("That player is not online."); return true; }
            boolean current = isEnabled(target.getUniqueId(), key, toggle.getBoolean("default", false));
            boolean enabled = current;
            if (args.length < 3 || args[2].equalsIgnoreCase("toggle")) enabled = !current;
            else if (args[2].equalsIgnoreCase("on") || args[2].equalsIgnoreCase("true")) enabled = true;
            else if (args[2].equalsIgnoreCase("off") || args[2].equalsIgnoreCase("false")) enabled = false;
            else { sender.sendMessage("Usage: /settings <feature> <user> [on|off|toggle]"); return true; }
            if (enabled != current) {
                setEnabled(target.getUniqueId(), key, enabled);
                applyNativeSetting(target, key, enabled);
                executeToggleCommand(target, toggle, toggle.getString(enabled ? "command-on" : "command-off", ""), key, enabled);
                String template = settings.getString(enabled ? "messages.toggle-on" : "messages.toggle-off", "%setting%: %status%");
                target.sendMessage(color(template.replace("%setting%", toggle.getString("name", key)).replace("%status%", enabled ? "Enabled" : "Disabled")));
            }
            sender.sendMessage("Set " + key + " for " + target.getName() + " to " + (enabled ? "on" : "off") + ".");
            return true;
        }
        if (args.length != 1) {
            sender.sendMessage("Usage: /settings <online-player> or /settings <feature> <user> [on|off|toggle]");
            return true;
        }
        Player target = Bukkit.getPlayerExact(args[0]);
        if (target == null) {
            sender.sendMessage("That player is not online.");
            return true;
        }
        open(target);
        sender.sendMessage("Opened the settings menu for " + target.getName() + ".");
        return true;
    }

    private void open(Player player) {
        int rows = Math.max(1, Math.min(6, settings.getInt("rows", 4)));
        int size = rows * 9;
        String title = color(settings.getString("gui-title", "&8Settings"));
        Inventory inventory = Bukkit.createInventory(null, size, title);
        Material border = Material.matchMaterial(settings.getString("border-material", "AIR"));
        if (border != null && !border.isAir()) {
            ItemStack pane = new ItemStack(border);
            for (int slot = 0; slot < size; slot++) inventory.setItem(slot, pane.clone());
        }
        Map<Integer, String> togglesAtSlot = new HashMap<>();
        ConfigurationSection toggles = settings.getConfigurationSection("toggles");
        if (toggles != null) for (String key : toggles.getKeys(false)) {
            ConfigurationSection toggle = toggles.getConfigurationSection(key);
            if (toggle == null) continue;
            int slot = toggle.getInt("slot", -1);
            if (slot < 0 || slot >= size) continue;
            boolean enabled = isEnabled(player.getUniqueId(), key, toggle.getBoolean("default", false));
            inventory.setItem(slot, icon(toggle, enabled));
            togglesAtSlot.put(slot, key);
        }
        openMenus.put(player.getUniqueId(), new ViewState(inventory, togglesAtSlot));
        player.openInventory(inventory);
    }

    private ItemStack icon(ConfigurationSection toggle, boolean enabled) {
        Material material = Material.matchMaterial(toggle.getString("material", "PAPER"));
        if (material == null || material.isAir()) material = Material.PAPER;
        int amount = Math.max(1, Math.min(material.getMaxStackSize(), toggle.getInt("amount", 1)));
        ItemStack item = new ItemStack(material, amount);
        ItemMeta meta = item.getItemMeta();
        meta.setDisplayName(color(toggle.getString("name", toggle.getString("display-name", "&fSetting"))));
        List<String> lore = toggle.getString("description", "").isBlank() ? new java.util.ArrayList<>()
                : new java.util.ArrayList<>(List.of(color(toggle.getString("description"))));
        lore.add(color(enabled ? "&7Status: &aEnabled" : "&7Status: &cDisabled"));
        meta.setLore(lore);
        for (String flag : toggle.getStringList("flags")) try { meta.addItemFlags(ItemFlag.valueOf(flag)); } catch (IllegalArgumentException ignored) { }
        if (toggle.contains("custom-model-data")) meta.setCustomModelData(toggle.getInt("custom-model-data"));
        item.setItemMeta(meta);
        return item;
    }

    private boolean isEnabled(UUID player, String key, boolean defaultValue) {
        return preferenceCache.computeIfAbsent(player, ignored -> new ConcurrentHashMap<>())
                .computeIfAbsent(key, ignored -> data.getBoolean("players." + player + ".toggles." + key, defaultValue));
    }

    private void setEnabled(UUID player, String key, boolean enabled) {
        data.set("players." + player + ".toggles." + key, enabled);
        preferenceCache.computeIfAbsent(player, ignored -> new ConcurrentHashMap<>()).put(key, enabled);
        save(data, dataFile);
    }

    /** Keep settings.yml's GUI state aligned when a preference is changed by its direct command. */
    public static void syncPreference(UUID player, String key, boolean enabled) {
        if (instance == null || player == null || key == null) return;
        if (instance.settings.getConfigurationSection("toggles." + key) != null) instance.setEnabled(player, key, enabled);
    }

    public static boolean preferenceEnabled(UUID player, String key, boolean fallback) {
        if (instance == null || player == null) return fallback;
        ConfigurationSection toggle = instance.settings.getConfigurationSection("toggles." + key);
        return instance.isEnabled(player, key, toggle == null ? fallback : toggle.getBoolean("default", fallback));
    }

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        ViewState state = openMenus.get(player.getUniqueId());
        if (state == null || event.getView().getTopInventory() != state.inventory) return;
        event.setCancelled(true);
        if (event.getClickedInventory() != state.inventory) return;
        String key = state.togglesAtSlot.get(event.getRawSlot());
        if (key == null) return;
        ConfigurationSection toggle = settings.getConfigurationSection("toggles." + key);
        if (toggle == null) return;
        boolean enabled = !isEnabled(player.getUniqueId(), key, toggle.getBoolean("default", false));
        setEnabled(player.getUniqueId(), key, enabled);
        applyNativeSetting(player, key, enabled);
        String command = toggle.getString(enabled ? "command-on" : "command-off", "").trim();
        executeToggleCommand(player, toggle, command, key, enabled);
        String template = settings.getString(enabled ? "messages.toggle-on" : "messages.toggle-off", "%setting%: %status%");
        player.sendMessage(color(template.replace("%setting%", toggle.getString("name", key)).replace("%status%", enabled ? "Enabled" : "Disabled")));
        open(player);
    }

    private void executeToggleCommand(Player player, ConfigurationSection toggle, String command, String feature, boolean enabled) {
        if (feature.equalsIgnoreCase("public_chat")) command = "togglechat %player% %status%";
        else if (feature.equalsIgnoreCase("private_messages")) command = "msgtoggle %player% %status%";
        else if (feature.equalsIgnoreCase("tpa_requests")) command = "tpatoggle %player% %status%";
        else if (feature.equalsIgnoreCase("tpa_here_requests")) command = "tpaheretoggle %player% %status%";
        else if (feature.equalsIgnoreCase("tpa_confirm_menu")) command = "tpatogglegui %player% %status%";
        if (command.isBlank()) return;
        boolean hasTarget = command.contains("%player%") || command.contains("%uuid%");
        command = command.replace("%player%", player.getName()).replace("%uuid%", player.getUniqueId().toString())
                .replace("%feature%", feature).replace("%setting%", feature).replace("%status%", enabled ? "on" : "off").trim();
        while (command.startsWith("/")) command = command.substring(1);
        if (!hasTarget) command += " " + player.getName();
        Bukkit.dispatchCommand(Bukkit.getConsoleSender(), command);
    }

    private void applyNativeSetting(Player player, String key, boolean enabled) {
        if (key.equalsIgnoreCase("player_visibility")) {
            for (Player other : Bukkit.getOnlinePlayers()) {
                if (other.equals(player)) continue;
                if (enabled) player.showPlayer(plugin, other);
                else player.hidePlayer(plugin, other);
            }
        } else if (key.equalsIgnoreCase("scoreboard")) {
            ScoreboardManager manager = Bukkit.getScoreboardManager();
            if (manager == null) return;
            if (enabled) player.setScoreboard(manager.getMainScoreboard());
            else player.setScoreboard(manager.getNewScoreboard());
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        Bukkit.getScheduler().runTask(plugin, () -> {
            applyNativeSetting(player, "player_visibility", isEnabled(player.getUniqueId(), "player_visibility", true));
            applyNativeSetting(player, "scoreboard", isEnabled(player.getUniqueId(), "scoreboard", true));
            for (Player viewer : Bukkit.getOnlinePlayers()) {
                if (viewer.equals(player)) continue;
                if (preferenceEnabled(viewer.getUniqueId(), "player_visibility", true)) viewer.showPlayer(plugin, player);
                else viewer.hidePlayer(plugin, player);
            }
        });
    }

    @EventHandler(ignoreCancelled = true)
    public void onNaturalMobSpawn(CreatureSpawnEvent event) {
        if (event.getSpawnReason() != CreatureSpawnEvent.SpawnReason.NATURAL
                && event.getSpawnReason() != CreatureSpawnEvent.SpawnReason.CHUNK_GEN) return;
        double radius = Math.max(0, settings.getDouble("mob-spawn-disable-radius", 32));
        if (radius <= 0) return;
        double radiusSquared = radius * radius;
        for (Player player : event.getLocation().getWorld().getPlayers()) {
            if (!preferenceEnabled(player.getUniqueId(), "disable_mob_spawns", true)) continue;
            if (player.getLocation().distanceSquared(event.getLocation()) <= radiusSquared) {
                event.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent event) {
        Player player = event.getPlayer();
        if (!preferenceEnabled(player.getUniqueId(), "chainmail_on_respawn", true)) return;
        Bukkit.getScheduler().runTask(plugin, () -> player.getInventory().setArmorContents(new ItemStack[] {
                new ItemStack(Material.CHAINMAIL_BOOTS), new ItemStack(Material.CHAINMAIL_LEGGINGS),
                new ItemStack(Material.CHAINMAIL_CHESTPLATE), new ItemStack(Material.CHAINMAIL_HELMET)
        }));
    }

    @EventHandler
    public void onDrag(InventoryDragEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        ViewState state = openMenus.get(player.getUniqueId());
        if (state != null && event.getView().getTopInventory() == state.inventory) event.setCancelled(true);
    }

    @EventHandler
    public void onClose(InventoryCloseEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        ViewState state = openMenus.get(id);
        if (state == null || event.getInventory() != state.inventory) return;
        Bukkit.getScheduler().runTask(plugin, () -> { if (openMenus.get(id) == state) openMenus.remove(id); });
    }

    private String color(String text) {
        if (text == null) return "";
        return Utils.colorize(text.replaceAll("(?i)&(?=#([a-f0-9]{6}))", ""));
    }

    private void save(FileConfiguration config, File file) {
        try { config.save(file); }
        catch (IOException exception) { plugin.getLogger().severe("Could not save " + file.getName() + ": " + exception.getMessage()); }
    }

    private record ViewState(Inventory inventory, Map<Integer, String> togglesAtSlot) { }
}
