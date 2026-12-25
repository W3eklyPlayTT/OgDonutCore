package com.w3eklyplaytt.managers;

import com.w3eklyplaytt.utils.Utils;
import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import java.io.*;
import java.util.*;

public final class HomeManager implements Listener, CommandExecutor, TabCompleter {
    private final JavaPlugin plugin;
    private final TeamManager teamManager;
    private final File guiFile, dataFile, deleteFile;
    private FileConfiguration gui, data, deleteGui;
    private final Map<UUID, View> views = new HashMap<>();
    private final Map<UUID, Teleport> teleports = new HashMap<>();
    private final List<Integer> homeSlots;

    public HomeManager(JavaPlugin plugin, TeamManager teamManager) {
        this.plugin = plugin;
        this.teamManager = teamManager;
        guiFile = resourceFile("Gui's/Home.yml");
        deleteFile = resourceFile("Gui's/DeleteConfirmMenu.yml");
        resourceFile("Gui's/DeleteTeamHomeConfirmMenu.yml");
        dataFile = new File(plugin.getDataFolder(), "homes-data.yml");
        gui = YamlConfiguration.loadConfiguration(guiFile);
        deleteGui = YamlConfiguration.loadConfiguration(deleteFile);
        data = YamlConfiguration.loadConfiguration(dataFile);
        homeSlots = gui.getIntegerList("Home-Slots").isEmpty() ? List.of(12, 13, 14, 15, 16) : gui.getIntegerList("Home-Slots");
    }

    private File resourceFile(String path) {
        File file = new File(plugin.getDataFolder(), path);
        if (!file.exists()) plugin.saveResource(path, false);
        return file;
    }

    @Override public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (command.getName().equalsIgnoreCase("adminshome")) {
            if (!(sender instanceof Player admin)) { sender.sendMessage("Players only."); return true; }
            if (!admin.hasPermission("ogdonutcore.homes.admin")) { admin.sendMessage(Utils.colorize("&cYou do not have permission.")); return true; }
            if (args.length != 2) { admin.sendMessage(Utils.colorize("&cUsage: /adminshome <user> <slot>")); return true; }
            int slot;
            try { slot = Integer.parseInt(args[1]); } catch (NumberFormatException ex) { admin.sendMessage(Utils.colorize("&cSlot must be a number from 1 to " + homeSlots.size() + ".")); return true; }
            if (slot < 1 || slot > homeSlots.size()) { admin.sendMessage(Utils.colorize("&cSlot must be between 1 and " + homeSlots.size() + ".")); return true; }
            OfflinePlayer target = Bukkit.getPlayerExact(args[0]);
            if (target == null) target = Bukkit.getOfflinePlayer(args[0]);
            openAdmin(admin, target.getUniqueId(), target.getName() == null ? args[0] : target.getName(), slot);
            return true;
        }
        if (!(sender instanceof Player player)) { sender.sendMessage("Players only."); return true; }
        openHomes(player);
        return true;
    }

    private void openHomes(Player player) {
        int size = Math.max(9, Math.min(54, gui.getInt("Size", 36)));
        size = (size + 8) / 9 * 9;
        Inventory inv = Bukkit.createInventory(null, size, color(gui.getString("Title", "&8ʜᴏᴍᴇѕ")));
        for (int i = 1; i <= homeSlots.size(); i++) {
            int slot = homeSlots.get(i - 1);
            if (slot >= size) continue;
            Location home = getHome(player.getUniqueId(), i);
            boolean permitted = player.hasPermission(homePermission(i));
            ConfigurationSection bed = gui.getConfigurationSection("Homes.Bed." + (home == null ? (permitted ? "NO_HOME" : "NO_PERMISSION") : "HAS_HOME"));
            if (bed != null) inv.setItem(slot, configuredItem(bed, Map.of("%home_id%", Integer.toString(i))));
            int deleteSlot = slot + 9;
            if (deleteSlot < size) {
                ConfigurationSection dye = gui.getConfigurationSection("Homes.Dye." + (home == null ? (permitted ? "NO_HOME" : "NO_PERMISSION") : "HAS_HOME"));
                if (dye != null) inv.setItem(deleteSlot, configuredItem(dye, Map.of("%home_id%", Integer.toString(i))));
            }
        }
        String teamState = teamManager.homeMenuState(player);
        if (teamState != null) {
            ConfigurationSection teamIcon = gui.getConfigurationSection("Team." + teamState);
            if (teamIcon != null && teamIcon.getInt("slot", -1) < size) inv.setItem(teamIcon.getInt("slot"), configuredItem(teamIcon, Map.of()));
            ConfigurationSection teamDye = gui.getConfigurationSection("Team.Dye." + teamState);
            if (teamDye != null && teamDye.getInt("slot", -1) < size) inv.setItem(teamDye.getInt("slot"), configuredItem(teamDye, Map.of()));
        }
        views.put(player.getUniqueId(), new View(inv, Mode.HOMES, player.getUniqueId(), 0, null));
        player.openInventory(inv);
    }

    private void openAdmin(Player admin, UUID targetId, String targetName, int slot) {
        Location home = getHome(targetId, slot);
        if (home == null) { admin.sendMessage(Utils.colorize("&cThat player has no home in slot " + slot + ".")); return; }
        Inventory inv = Bukkit.createInventory(null, 27, color("&8Admin home: " + targetName + " #" + slot));
        inv.setItem(11, named(Material.ENDER_PEARL, "&aTeleport to home", "&7Click to teleport to " + targetName + "'s home."));
        inv.setItem(13, named(Material.RED_BED, "&f" + targetName + "'s home " + slot, "&7" + worldCoords(home)));
        inv.setItem(15, named(Material.BARRIER, "&cDelete this home", "&7Click to open delete confirmation."));
        views.put(admin.getUniqueId(), new View(inv, Mode.ADMIN, targetId, slot, targetName));
        admin.openInventory(inv);
    }

    @EventHandler public void click(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        View view = views.get(player.getUniqueId());
        if (view == null || event.getView().getTopInventory() != view.inventory) return;
        event.setCancelled(true);
        if (event.getClickedInventory() != view.inventory) return;
        if (view.mode == Mode.HOMES) {
            ConfigurationSection teamIcon = gui.getConfigurationSection("Team." + teamManager.homeMenuState(player));
            ConfigurationSection teamDye = gui.getConfigurationSection("Team.Dye." + teamManager.homeMenuState(player));
            if (teamIcon != null && event.getSlot() == teamIcon.getInt("slot", -1)) { teamManager.handleHomesClick(player, false); return; }
            if (teamDye != null && event.getSlot() == teamDye.getInt("slot", -1)) { teamManager.handleHomesClick(player, "HAS_HOME".equals(teamManager.homeMenuState(player))); openHomes(player); return; }
            for (int i = 1; i <= homeSlots.size(); i++) {
                int bedSlot = homeSlots.get(i - 1);
                if (event.getSlot() != bedSlot && event.getSlot() != bedSlot + 9) continue;
                Location home = getHome(player.getUniqueId(), i);
                if (home == null) {
                    if (!player.hasPermission(homePermission(i))) { player.sendMessage(Utils.colorize("&cYou do not have permission to use home slot " + i + ".")); return; }
                    if (blockedWorld(player.getWorld().getName())) { player.sendMessage(Utils.colorize("&cYou cannot set homes in this world.")); return; }
                    setHome(player.getUniqueId(), i, player.getLocation());
                    player.sendMessage(message("home-set", "&7Home set.")); openHomes(player);
                } else if (event.getSlot() == bedSlot + 9) {
                    openDeleteConfirm(player, player.getUniqueId(), i, null);
                } else {
                    if (!player.hasPermission(homePermission(i))) { player.sendMessage(Utils.colorize("&cYou do not have permission to use this home.")); return; }
                    startTeleport(player, home);
                }
                return;
            }
        } else if (view.mode == Mode.ADMIN) {
            if (event.getSlot() == 11) startTeleport(player, getHome(view.target, view.slot));
            else if (event.getSlot() == 15) openDeleteConfirm(player, view.target, view.slot, view.name);
        } else if (view.mode == Mode.CONFIRM) {
            int confirm = deleteGui.getInt("Items.Confirm-Delete.slot", 15);
            int cancel = deleteGui.getInt("Items.Cancel-Delete.slot", 11);
            if (event.getSlot() == confirm) {
                removeHome(view.target, view.slot);
                player.sendMessage(message("home-deleted", "&7Home deleted."));
                if (view.name == null) openHomes(player); else openAdmin(player, view.target, view.name, view.slot);
            } else if (event.getSlot() == cancel) {
                if (view.name == null) openHomes(player); else openAdmin(player, view.target, view.name, view.slot);
            }
        }
    }

    private void openDeleteConfirm(Player player, UUID target, int slot, String name) {
        int size = Math.max(9, Math.min(54, deleteGui.getInt("Size", 27)));
        Inventory inv = Bukkit.createInventory(null, size, color(deleteGui.getString("Title", "&7Confirm Deletion")));
        for (String key : List.of("Confirm-Delete", "Cancel-Delete")) {
            ConfigurationSection section = deleteGui.getConfigurationSection("Items." + key);
            if (section != null) inv.setItem(section.getInt("slot"), configuredItem(section, Map.of()));
        }
        views.put(player.getUniqueId(), new View(inv, Mode.CONFIRM, target, slot, name));
        player.openInventory(inv);
    }

    @EventHandler public void drag(InventoryDragEvent event) {
        if (event.getWhoClicked() instanceof Player p) { View v = views.get(p.getUniqueId()); if (v != null && event.getView().getTopInventory() == v.inventory) event.setCancelled(true); }
    }
    @EventHandler public void close(InventoryCloseEvent event) {
        if (event.getPlayer() instanceof Player p) { View v = views.get(p.getUniqueId()); if (v != null && event.getInventory() == v.inventory) views.remove(p.getUniqueId()); }
    }
    @EventHandler public void moved(PlayerMoveEvent event) {
        Teleport pending = teleports.get(event.getPlayer().getUniqueId());
        if (pending == null || event.getTo() == null) return;
        Location from = event.getFrom(), to = event.getTo();
        if (from.getWorld() != to.getWorld() || from.getBlockX() != to.getBlockX() || from.getBlockY() != to.getBlockY() || from.getBlockZ() != to.getBlockZ()) {
            pending.task.cancel(); teleports.remove(event.getPlayer().getUniqueId());
            event.getPlayer().sendMessage(message("move-cancel-teleport", "&cThe teleport was cancelled because you moved."));
        }
    }

    private void startTeleport(Player player, Location destination) {
        if (destination == null) { player.sendMessage(message("home-not-exist", "&cThis home does not exist.")); return; }
        Teleport previous = teleports.remove(player.getUniqueId()); if (previous != null) previous.task.cancel();
        int delay = Math.max(0, plugin.getConfig().getInt("settings.delay-to-teleport-in-seconds", 5));
        if (delay == 0 || player.hasPermission("home.teleport.instant")) { player.teleport(destination); player.sendMessage(message("teleport-success", "&7You teleported to your home")); return; }
        player.sendMessage(message("teleporting", "&7Teleporting in &b%seconds% &7seconds").replace("%seconds%", Integer.toString(delay)));
        BukkitTask task = Bukkit.getScheduler().runTaskLater(plugin, () -> {
            teleports.remove(player.getUniqueId());
            if (player.isOnline()) { player.teleport(destination); player.sendMessage(message("teleport-success", "&7You teleported to your home")); }
        }, delay * 20L);
        teleports.put(player.getUniqueId(), new Teleport(task));
    }

    private Location getHome(UUID id, int slot) { Object value = data.get("homes." + id + "." + slot); return value instanceof Location loc ? loc : null; }
    private void setHome(UUID id, int slot, Location location) { data.set("homes." + id + "." + slot, location.clone()); saveData(); }
    private void removeHome(UUID id, int slot) { data.set("homes." + id + "." + slot, null); saveData(); }
    private void saveData() { try { data.save(dataFile); } catch (IOException ex) { plugin.getLogger().severe("Could not save homes: " + ex.getMessage()); } }
    private String homePermission(int slot) { return plugin.getConfig().getString("home-permissions." + slot, "home.teleport." + slot); }
    private boolean blockedWorld(String world) { for (String blocked : plugin.getConfig().getStringList("Blocked-Worlds")) if (blocked.equalsIgnoreCase(world)) return true; return false; }
    private String message(String key, String fallback) { return Utils.colorize(plugin.getConfig().getString("messages." + key, fallback)); }
    private String color(String text) { return Utils.colorize(text == null ? "" : text); }
    private ItemStack configuredItem(ConfigurationSection section, Map<String,String> replacements) {
        Material material = Material.matchMaterial(section.getString("material", "STONE")); if (material == null) material = Material.STONE;
        ItemStack item = new ItemStack(material); ItemMeta meta = item.getItemMeta();
        String name = section.getString("name", section.getString("displayName", " "));
        for (var entry : replacements.entrySet()) name = name.replace(entry.getKey(), entry.getValue());
        meta.setDisplayName(color(name)); List<String> lore = section.getStringList("lore"); if (!lore.isEmpty()) meta.setLore(lore.stream().map(this::color).toList()); item.setItemMeta(meta); return item;
    }
    private ItemStack named(Material material, String name, String lore) { ItemStack item = new ItemStack(material); ItemMeta meta = item.getItemMeta(); meta.setDisplayName(color(name)); meta.setLore(List.of(color(lore))); item.setItemMeta(meta); return item; }
    private String worldCoords(Location loc) { return loc.getWorld().getName() + " " + loc.getBlockX() + ", " + loc.getBlockY() + ", " + loc.getBlockZ(); }

    @Override public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (command.getName().equalsIgnoreCase("adminshome") && args.length == 1) return Bukkit.getOnlinePlayers().stream().map(Player::getName).filter(n -> n.toLowerCase(Locale.ROOT).startsWith(args[0].toLowerCase(Locale.ROOT))).toList();
        if (command.getName().equalsIgnoreCase("adminshome") && args.length == 2) return java.util.stream.IntStream.rangeClosed(1, homeSlots.size()).mapToObj(Integer::toString).filter(s -> s.startsWith(args[1])).toList();
        return List.of();
    }
    private enum Mode { HOMES, ADMIN, CONFIRM }
    private record View(Inventory inventory, Mode mode, UUID target, int slot, String name) { }
    private record Teleport(BukkitTask task) { }
}
