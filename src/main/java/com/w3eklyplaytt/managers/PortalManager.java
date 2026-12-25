package com.w3eklyplaytt.managers;

import com.w3eklyplaytt.utils.Utils;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerPortalEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/** Selectable portal areas that run configured player or console commands on entry. */
public final class PortalManager implements Listener, CommandExecutor, TabCompleter {
    public static final String ADMIN_PERMISSION = "ogdonutcore.portals.admin";
    private final JavaPlugin plugin;
    private final File file;
    private final org.bukkit.NamespacedKey wandKey;
    private FileConfiguration config;
    private final Map<UUID, Selection> selections = new HashMap<>();
    private final Map<String, Long> lastTriggered = new HashMap<>();

    public PortalManager(JavaPlugin plugin) {
        this.plugin = plugin;
        file = new File(plugin.getDataFolder(), "portals.yml");
        wandKey = new org.bukkit.NamespacedKey(plugin, "portal_selection_wand");
        if (!file.exists()) plugin.saveResource("portals.yml", false);
        reload();
        if (plugin.getCommand("portal") != null) {
            plugin.getCommand("portal").setExecutor(this);
            plugin.getCommand("portal").setTabCompleter(this);
        }
        Bukkit.getPluginManager().registerEvents(this, plugin);
    }

    private void reload() { config = YamlConfiguration.loadConfiguration(file); lastTriggered.clear(); }

    @Override public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 1 && args[0].equalsIgnoreCase("reload")) {
            if (!admin(sender)) return true;
            reload(); reply(sender, "reloaded", "&aPortals reloaded."); return true;
        }
        if (args.length == 1 && args[0].equalsIgnoreCase("list")) {
            if (!admin(sender)) return true;
            ConfigurationSection portals = config.getConfigurationSection("portals");
            List<String> names = portals == null ? List.of() : new ArrayList<>(portals.getKeys(false));
            if (names.isEmpty()) reply(sender, "list-empty", "&7No portals are configured.");
            else sender.sendMessage(text("list", "&7Portals: &f{portals}").replace("{portals}", String.join(", ", names)));
            return true;
        }
        if (!(sender instanceof Player player)) { reply(sender, "players-only", "&cThis portal command requires a player."); return true; }
        if (!player.hasPermission(ADMIN_PERMISSION)) { reply(player, "no-permission", "&cYou don't have permission."); return true; }

        if (args.length == 1 && args[0].equalsIgnoreCase("wand")) { giveWand(player); return true; }
        if (args.length == 1 && args[0].equalsIgnoreCase("afk")) { createAfkPortal(player); return true; }
        if (args.length == 2 && args[0].equalsIgnoreCase("create")) { create(player, args[1]); return true; }
        if (args.length >= 4 && args[0].equalsIgnoreCase("addcommand")) {
            addCommand(player, args[1], args[2], String.join(" ", java.util.Arrays.copyOfRange(args, 3, args.length))); return true;
        }
        if (args.length == 4 && args[0].equalsIgnoreCase("removecommand")) { removeCommand(player, args[1], args[2], args[3]); return true; }
        if (args.length == 2 && args[0].equalsIgnoreCase("remove")) {
            String path = "portals." + id(args[1]);
            if (!config.contains(path)) { reply(player, "not-found", "&cThat portal doesn't exist."); return true; }
            config.set(path, null); save(); reply(player, "removed", "&aPortal removed."); return true;
        }
        reply(player, "usage", "&e/portals <wand|afk|create <name>|addcommand <name> <player|console> <command>|removecommand <name> <player|console> <number>|remove <name>|list|reload>");
        return true;
    }

    private void createAfkPortal(Player player) {
        Selection selection = selections.get(player.getUniqueId());
        if (selection == null || selection.first == null || selection.second == null) {
            reply(player, "selection-required", "&cSelect both corners with the portal wand first.");
            return;
        }
        if (selection.first.getWorld() != selection.second.getWorld()) {
            reply(player, "selection-world-mismatch", "&cBoth points must be in the same world.");
            return;
        }

        int minX = Math.min(selection.first.getBlockX(), selection.second.getBlockX());
        int maxX = Math.max(selection.first.getBlockX(), selection.second.getBlockX());
        int minY = Math.min(selection.first.getBlockY(), selection.second.getBlockY());
        int maxY = Math.max(selection.first.getBlockY(), selection.second.getBlockY());
        int minZ = Math.min(selection.first.getBlockZ(), selection.second.getBlockZ());
        int maxZ = Math.max(selection.first.getBlockZ(), selection.second.getBlockZ());
        String path = "portals.afk";
        config.set(path + ".world", selection.first.getWorld().getName());
        config.set(path + ".min-x", minX);
        config.set(path + ".max-x", maxX);
        config.set(path + ".min-y", minY);
        config.set(path + ".max-y", maxY);
        config.set(path + ".min-z", minZ);
        config.set(path + ".max-z", maxZ);
        if (!config.contains(path + ".commands.console")) config.set(path + ".commands.console", List.of());
        if (!config.contains(path + ".commands.player")) config.set(path + ".commands.player", List.of());

        World world = selection.first.getWorld();
        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                for (int z = minZ; z <= maxZ; z++) {
                    world.getBlockAt(x, y, z).setType(Material.END_PORTAL, false);
                }
            }
        }
        save();
        player.sendMessage(text("afk-created", "&aAFK region filled with End Portal blocks. Players will not be teleported to the End."));
    }

    private void giveWand(Player player) {
        Material material = Material.matchMaterial(config.getString("wand.material", "GOLDEN_AXE"));
        ItemStack item = new ItemStack(material == null ? Material.GOLDEN_AXE : material);
        ItemMeta meta = item.getItemMeta();
        meta.setDisplayName(color(config.getString("wand.name", "&#00c1fePortal Selection Wand")));
        meta.setLore(config.getStringList("wand.lore").stream().map(this::color).toList());
        meta.getPersistentDataContainer().set(wandKey, PersistentDataType.BYTE, (byte) 1);
        item.setItemMeta(meta);
        Map<Integer, ItemStack> overflow = player.getInventory().addItem(item);
        overflow.values().forEach(stack -> player.getWorld().dropItemNaturally(player.getLocation(), stack));
        reply(player, "wand-given", "&aUse left and right click on blocks to select the portal area.");
    }

    private void create(Player player, String portalName) {
        String key = id(portalName);
        if (!key.matches("[a-z0-9_-]{1,32}")) { reply(player, "invalid-name", "&cPortal names can use letters, numbers, _ and - (up to 32 characters)."); return; }
        Selection selection = selections.get(player.getUniqueId());
        if (selection == null || selection.first == null || selection.second == null) { reply(player, "selection-required", "&cSelect both corners with the portal wand first."); return; }
        if (selection.first.getWorld() != selection.second.getWorld()) { reply(player, "selection-world-mismatch", "&cBoth points must be in the same world."); return; }
        String path = "portals." + key;
        config.set(path + ".world", selection.first.getWorld().getName());
        config.set(path + ".min-x", Math.min(selection.first.getBlockX(), selection.second.getBlockX()));
        config.set(path + ".max-x", Math.max(selection.first.getBlockX(), selection.second.getBlockX()));
        config.set(path + ".min-y", Math.min(selection.first.getBlockY(), selection.second.getBlockY()));
        config.set(path + ".max-y", Math.max(selection.first.getBlockY(), selection.second.getBlockY()));
        config.set(path + ".min-z", Math.min(selection.first.getBlockZ(), selection.second.getBlockZ()));
        config.set(path + ".max-z", Math.max(selection.first.getBlockZ(), selection.second.getBlockZ()));
        if (!config.contains(path + ".commands.console")) config.set(path + ".commands.console", List.of());
        if (!config.contains(path + ".commands.player")) config.set(path + ".commands.player", List.of());
        save(); player.sendMessage(text("created", "&aPortal &f{portal} &asaved. Add commands with /portal addcommand {portal} <player|console> <command>")
                .replace("{portal}", key));
    }

    private void addCommand(Player player, String portal, String executor, String command) {
        String type = executor.toLowerCase(Locale.ROOT);
        if (!type.equals("player") && !type.equals("console")) { reply(player, "invalid-executor", "&cChoose either player or console."); return; }
        String path = "portals." + id(portal);
        if (!config.isConfigurationSection(path)) { reply(player, "not-found", "&cThat portal doesn't exist."); return; }
        String cleaned = command.trim(); while (cleaned.startsWith("/")) cleaned = cleaned.substring(1);
        if (cleaned.isBlank()) { reply(player, "empty-command", "&cEnter a command to add."); return; }
        List<String> commands = new ArrayList<>(config.getStringList(path + ".commands." + type));
        commands.add(cleaned);
        config.set(path + ".commands." + type, commands); save();
        player.sendMessage(text("command-added", "&aAdded {executor} command #{number} to portal &f{portal}&a.")
                .replace("{executor}", type).replace("{number}", Integer.toString(commands.size())).replace("{portal}", id(portal)));
    }

    private void removeCommand(Player player, String portal, String executor, String number) {
        String type = executor.toLowerCase(Locale.ROOT);
        if (!type.equals("player") && !type.equals("console")) { reply(player, "invalid-executor", "&cChoose either player or console."); return; }
        String path = "portals." + id(portal) + ".commands." + type;
        List<String> commands = new ArrayList<>(config.getStringList(path));
        int index;
        try { index = Integer.parseInt(number) - 1; } catch (NumberFormatException exception) { reply(player, "invalid-number", "&cCommand number must be numeric."); return; }
        if (index < 0 || index >= commands.size()) { reply(player, "invalid-number", "&cThat command number doesn't exist."); return; }
        commands.remove(index); config.set(path, commands); save(); reply(player, "command-removed", "&aPortal command removed.");
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        Location to = event.getTo();
        if (to == null || sameBlock(event.getFrom(), to)) return;
        triggerEntries(event.getPlayer(), event.getFrom(), to);
    }

    @EventHandler public void onJoin(PlayerJoinEvent event) {
        Bukkit.getScheduler().runTask(plugin, () -> triggerEntries(event.getPlayer(), null, event.getPlayer().getLocation()));
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void preventAfkEndTeleport(PlayerPortalEvent event) {
        ConfigurationSection afk = config.getConfigurationSection("portals.afk");
        if (afk != null && inside(event.getFrom(), afk)) event.setCancelled(true);
    }

    @EventHandler public void onQuit(PlayerQuitEvent event) {
        selections.remove(event.getPlayer().getUniqueId());
        String prefix = event.getPlayer().getUniqueId() + ":";
        lastTriggered.keySet().removeIf(key -> key.startsWith(prefix));
    }

    private void triggerEntries(Player player, Location from, Location to) {
        ConfigurationSection portals = config.getConfigurationSection("portals");
        if (portals == null) return;
        for (String name : portals.getKeys(false)) {
            ConfigurationSection portal = portals.getConfigurationSection(name);
            if (portal == null || !inside(to, portal) || (from != null && inside(from, portal))) continue;
            runCommands(player, name, portal);
        }
    }

    private void runCommands(Player player, String name, ConfigurationSection portal) {
        long cooldown = Math.max(0, config.getLong("settings.cooldown-millis", 1000));
        String key = player.getUniqueId() + ":" + name.toLowerCase(Locale.ROOT);
        long now = System.currentTimeMillis();
        if (now - lastTriggered.getOrDefault(key, 0L) < cooldown) return;
        lastTriggered.put(key, now);
        for (String template : portal.getStringList("commands.console")) {
            String command = expand(template, player, name);
            if (!command.isBlank()) Bukkit.dispatchCommand(Bukkit.getConsoleSender(), command);
        }
        for (String template : portal.getStringList("commands.player")) {
            String command = expand(template, player, name);
            if (!command.isBlank()) player.performCommand(command);
        }
        String message = portal.getString("message", "");
        if (!message.isBlank()) player.sendMessage(color(message.replace("%player%", player.getName()).replace("%portal%", name)));
    }

    private String expand(String command, Player player, String portal) {
        Location location = player.getLocation();
        String expanded = command.replace("%player%", player.getName()).replace("%uuid%", player.getUniqueId().toString())
                .replace("%world%", player.getWorld().getName()).replace("%portal%", portal)
                .replace("%x%", Integer.toString(location.getBlockX())).replace("%y%", Integer.toString(location.getBlockY()))
                .replace("%z%", Integer.toString(location.getBlockZ()));
        while (expanded.startsWith("/")) expanded = expanded.substring(1);
        return expanded;
    }

    private boolean inside(Location location, ConfigurationSection portal) {
        if (location == null || location.getWorld() == null || portal == null
                || !location.getWorld().getName().equalsIgnoreCase(portal.getString("world", ""))) return false;
        int x = location.getBlockX(), y = location.getBlockY(), z = location.getBlockZ();
        return x >= portal.getInt("min-x") && x <= portal.getInt("max-x")
                && y >= portal.getInt("min-y") && y <= portal.getInt("max-y")
                && z >= portal.getInt("min-z") && z <= portal.getInt("max-z");
    }

    private boolean sameBlock(Location from, Location to) {
        return from.getWorld() == to.getWorld() && from.getBlockX() == to.getBlockX()
                && from.getBlockY() == to.getBlockY() && from.getBlockZ() == to.getBlockZ();
    }

    @EventHandler public void select(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND || event.getClickedBlock() == null) return;
        ItemStack item = event.getItem();
        if (item == null || !item.hasItemMeta()
                || !item.getItemMeta().getPersistentDataContainer().has(wandKey, PersistentDataType.BYTE)) return;
        if (!event.getPlayer().hasPermission(ADMIN_PERMISSION)) return;
        if (event.getAction() != Action.LEFT_CLICK_BLOCK && event.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        event.setCancelled(true);
        Selection selection = selections.computeIfAbsent(event.getPlayer().getUniqueId(), ignored -> new Selection());
        Location block = event.getClickedBlock().getLocation();
        if (event.getAction() == Action.LEFT_CLICK_BLOCK) {
            selection.first = block;
            event.getPlayer().sendMessage(text("point-1", "&aPortal point 1 set to &f{location}.").replace("{location}", position(block)));
        } else {
            selection.second = block;
            event.getPlayer().sendMessage(text("point-2", "&aPortal point 2 set to &f{location}.").replace("{location}", position(block)));
        }
    }

    private void save() { try { config.save(file); } catch (IOException exception) { plugin.getLogger().severe("Could not save portals.yml: " + exception.getMessage()); } }
    private boolean admin(CommandSender sender) { if (sender.hasPermission(ADMIN_PERMISSION)) return true; reply(sender, "no-permission", "&cYou don't have permission."); return false; }
    private void reply(CommandSender sender, String key, String fallback) { sender.sendMessage(text(key, fallback)); }
    private String text(String key, String fallback) { return color(config.getString("prefix", "") + config.getString("messages." + key, fallback)); }
    private String id(String name) { return name.toLowerCase(Locale.ROOT); }
    private String color(String text) { return Utils.colorize(text == null ? "" : text); }
    private String position(Location location) { return location.getWorld().getName() + " " + location.getBlockX() + ", " + location.getBlockY() + ", " + location.getBlockZ(); }

    @Override public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) return List.of("wand", "afk", "create", "addcommand", "removecommand", "remove", "list", "reload").stream().filter(value -> value.startsWith(args[0].toLowerCase(Locale.ROOT))).toList();
        ConfigurationSection portals = config.getConfigurationSection("portals");
        List<String> names = portals == null ? List.of() : new ArrayList<>(portals.getKeys(false));
        if (args.length == 2 && List.of("remove", "addcommand", "removecommand").contains(args[0].toLowerCase(Locale.ROOT))) return names.stream().filter(value -> value.startsWith(args[1].toLowerCase(Locale.ROOT))).collect(Collectors.toList());
        if (args.length == 3 && List.of("addcommand", "removecommand").contains(args[0].toLowerCase(Locale.ROOT))) return List.of("player", "console").stream().filter(value -> value.startsWith(args[2].toLowerCase(Locale.ROOT))).toList();
        return List.of();
    }

    private static final class Selection { Location first; Location second; }
}
