package com.w3eklyplaytt.managers;

import com.w3eklyplaytt.utils.Utils;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** Offline player inventory snapshots and last-logout staff teleport. */
public final class StaffOfflineToolsManager implements Listener, CommandExecutor, TabCompleter {
    private final JavaPlugin plugin;
    private final File dataFile;
    private final YamlConfiguration data;
    private final java.util.Set<UUID> offlineViews = new java.util.HashSet<>();

    public StaffOfflineToolsManager(JavaPlugin plugin) {
        this.plugin = plugin;
        this.dataFile = new File(plugin.getDataFolder(), "staff-offline-data.yml");
        if (!dataFile.exists()) {
            try {
                plugin.getDataFolder().mkdirs();
                dataFile.createNewFile();
            } catch (IOException exception) {
                throw new IllegalStateException("Could not create staff-offline-data.yml", exception);
            }
        }
        this.data = YamlConfiguration.loadConfiguration(dataFile);
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        for (String name : List.of("invsee", "otp")) {
            PluginCommand command = plugin.getCommand(name);
            if (command != null) { command.setExecutor(this); command.setTabCompleter(this); }
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        String path = "players." + player.getUniqueId();
        data.set(path + ".name", player.getName());
        data.set(path + ".inventory", Arrays.asList(player.getInventory().getContents()));
        data.set(path + ".armor", Arrays.asList(player.getInventory().getArmorContents()));
        data.set(path + ".offhand", player.getInventory().getItemInOffHand());
        Location location = player.getLocation();
        data.set(path + ".logout.world", location.getWorld().getName());
        data.set(path + ".logout.x", location.getX());
        data.set(path + ".logout.y", location.getY());
        data.set(path + ".logout.z", location.getZ());
        data.set(path + ".logout.yaw", location.getYaw());
        data.set(path + ".logout.pitch", location.getPitch());
        save();
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String cmd = command.getName().toLowerCase(Locale.ROOT);
        if (!(sender instanceof Player staff)) { sender.sendMessage("This command can only be used in game."); return true; }
        if (!staff.hasPermission("ogdonutcore.staff") && !staff.hasPermission("mod")) {
            staff.sendMessage(color("&cYou don't have permission to use staff tools.")); return true;
        }
        if (args.length != 1) { staff.sendMessage(color("&eUsage: /" + cmd + " <player>")); return true; }
        Player online = Bukkit.getPlayerExact(args[0]);
        UUID targetId = online == null ? findPlayerId(args[0]) : online.getUniqueId();
        if (targetId == null) { staff.sendMessage(color("&cNo saved data found for that player.")); return true; }
        String path = "players." + targetId;
        String name = online == null ? data.getString(path + ".name", args[0]) : online.getName();

        if (cmd.equals("otp")) {
            Location target = online == null ? savedLocation(path + ".logout") : online.getLocation();
            if (target == null || target.getWorld() == null) {
                staff.sendMessage(color("&cNo saved logout location is available for " + name + ".")); return true;
            }
            staff.teleport(target);
            staff.sendMessage(color("&aTeleported to " + name + (online == null ? "'s last logout location." : "'s current location.")));
            return true;
        }

        if (online != null) {
            staff.openInventory(online.getInventory());
            return true;
        }
        List<?> contents = data.getList(path + ".inventory");
        if (contents == null) { staff.sendMessage(color("&cNo saved inventory snapshot for " + name + ".")); return true; }
        Inventory view = Bukkit.createInventory(null, 54, color("&8Inventory: " + name));
        copyItems(contents, view, 0, 36);
        copySingle(data.getList(path + ".armor"), view, 36, 4);
        ItemStack offhand = data.getItemStack(path + ".offhand");
        if (offhand != null) view.setItem(40, offhand);
        staff.openInventory(view);
        offlineViews.add(staff.getUniqueId());
        staff.sendMessage(color("&7Offline inventory snapshot (read-only)."));
        return true;
    }

    @EventHandler
    public void onOfflineViewClick(InventoryClickEvent event) {
        if (event.getWhoClicked() instanceof Player player && offlineViews.contains(player.getUniqueId())
                && event.getView().getTitle().startsWith(color("&8Inventory: "))) event.setCancelled(true);
    }

    @EventHandler
    public void onOfflineViewDrag(InventoryDragEvent event) {
        if (event.getWhoClicked() instanceof Player player && offlineViews.contains(player.getUniqueId())
                && event.getView().getTitle().startsWith(color("&8Inventory: "))) event.setCancelled(true);
    }

    @EventHandler
    public void onInventoryClose(org.bukkit.event.inventory.InventoryCloseEvent event) {
        if (event.getPlayer() instanceof Player player) offlineViews.remove(player.getUniqueId());
    }

    private UUID findPlayerId(String name) {
        ConfigurationSection players = data.getConfigurationSection("players");
        if (players != null) for (String id : players.getKeys(false)) {
            if (data.getString("players." + id + ".name", "").equalsIgnoreCase(name)) {
                try { return UUID.fromString(id); } catch (IllegalArgumentException ignored) { }
            }
        }
        OfflinePlayer cached = Bukkit.getOfflinePlayerIfCached(name);
        return cached == null ? null : cached.getUniqueId();
    }

    private Location savedLocation(String path) {
        String worldName = data.getString(path + ".world");
        org.bukkit.World world = worldName == null ? null : Bukkit.getWorld(worldName);
        if (world == null || !data.contains(path + ".x")) return null;
        return new Location(world, data.getDouble(path + ".x"), data.getDouble(path + ".y"), data.getDouble(path + ".z"),
                (float)data.getDouble(path + ".yaw"), (float)data.getDouble(path + ".pitch"));
    }

    private void copyItems(List<?> source, Inventory inventory, int start, int limit) {
        for (int i = 0; i < Math.min(source.size(), limit); i++)
            if (source.get(i) instanceof ItemStack item) inventory.setItem(start + i, item);
    }

    private void copySingle(List<?> source, Inventory inventory, int start, int limit) {
        if (source != null) copyItems(source, inventory, start, limit);
    }

    private void save() {
        try { data.save(dataFile); }
        catch (IOException exception) { plugin.getLogger().severe("Could not save offline staff data: " + exception.getMessage()); }
    }

    private String color(String text) { return Utils.colorize(text); }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length != 1) return List.of();
        String prefix = args[0].toLowerCase(Locale.ROOT);
        List<String> names = new ArrayList<>();
        Bukkit.getOnlinePlayers().forEach(player -> names.add(player.getName()));
        ConfigurationSection players = data.getConfigurationSection("players");
        if (players != null) for (String id : players.getKeys(false)) {
            String name = data.getString("players." + id + ".name");
            if (name != null && !names.contains(name)) names.add(name);
        }
        return names.stream().filter(name -> name.toLowerCase(Locale.ROOT).startsWith(prefix)).sorted(String.CASE_INSENSITIVE_ORDER).toList();
    }
}
