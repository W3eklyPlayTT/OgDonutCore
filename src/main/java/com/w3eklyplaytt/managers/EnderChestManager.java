package com.w3eklyplaytt.managers;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

public final class EnderChestManager implements Listener, CommandExecutor, TabCompleter {
    private final JavaPlugin plugin;
    private final Map<UUID, View> open = new HashMap<>();
    private final File file;

    public EnderChestManager(JavaPlugin plugin) {
        this.plugin = plugin;
        file = new File(plugin.getDataFolder(), "enderchests.yml");
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (command.getName().equalsIgnoreCase("endersee")) {
            if (!sender.hasPermission("ogdonutcore.endersee")) { sender.sendMessage(ChatColor.RED + "No permission."); return true; }
            if (args.length != 1) { sender.sendMessage(ChatColor.RED + "Usage: /endersee <player>"); return true; }
            if (!(sender instanceof Player viewer)) { sender.sendMessage("This command must be used by a player."); return true; }
            Player target = Bukkit.getPlayerExact(args[0]);
            UUID targetId = target == null ? findStoredPlayer(args[0]) : target.getUniqueId();
            if (targetId == null) { sender.sendMessage(ChatColor.RED + "No saved ender chest found for that player."); return true; }
            show(viewer, targetId, target == null ? args[0] : target.getName());
            return true;
        }
        if (!(sender instanceof Player player)) return true;
        show(player, player.getUniqueId(), player.getName());
        return true;
    }

    private UUID findStoredPlayer(String name) {
        YamlConfiguration data = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection names = data.getConfigurationSection("names");
        if (names != null) for (String id : names.getKeys(false)) {
            if (name.equalsIgnoreCase(names.getString(id, ""))) {
                try { return UUID.fromString(id); } catch (IllegalArgumentException ignored) { }
            }
        }
        org.bukkit.OfflinePlayer cached = Bukkit.getOfflinePlayerIfCached(name);
        return cached == null ? null : cached.getUniqueId();
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void interceptVanillaEnderChest(PlayerCommandPreprocessEvent event) {
        String command = event.getMessage().trim().split("\\s+", 2)[0].toLowerCase(Locale.ROOT);
        if (command.equals("/enderchest") || command.equals("/minecraft:enderchest") || command.equals("/ogdonutcore:enderchest")) {
            event.setCancelled(true);
            show(event.getPlayer(), event.getPlayer().getUniqueId(), event.getPlayer().getName());
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void interceptPlacedEnderChest(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getClickedBlock() == null
                || event.getClickedBlock().getType() != Material.ENDER_CHEST) return;
        event.setCancelled(true);
        Player player = event.getPlayer();
        show(player, player.getUniqueId(), player.getName());
    }

    private void show(Player viewer, UUID targetId, String targetName) {
        Inventory inventory = Bukkit.createInventory(null, 54,
                ChatColor.translateAlternateColorCodes('&', "&8ᴇɴᴅᴇʀᴄʜᴇsᴛ: " + targetName));
        YamlConfiguration data = YamlConfiguration.loadConfiguration(file);
        List<?> contents = data.getList(targetId.toString());
        if (contents != null) for (int slot = 0; slot < Math.min(54, contents.size()); slot++)
            if (contents.get(slot) instanceof ItemStack item) inventory.setItem(slot, item);
        open.put(viewer.getUniqueId(), new View(inventory, targetId, targetName));
        viewer.openInventory(inventory);
        if (SettingsManager.preferenceEnabled(viewer.getUniqueId(), "sounds_notifications", true))
            viewer.playSound(viewer.getLocation(), Sound.BLOCK_ENDER_CHEST_OPEN, 1f, 1f);
    }

    @EventHandler
    public void click(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player) || event.getClickedInventory() == null) return;
        View view = open.get(player.getUniqueId());
        if (view == null || view.inventory != event.getView().getTopInventory() || !event.isShiftClick()) return;
        event.setCancelled(true);
        if (event.getClickedInventory() == view.inventory) {
            ItemStack moving = event.getCurrentItem();
            if (moving == null || moving.getType() == Material.AIR) return;
            ItemStack remainder = moving.clone();
            Map<Integer, ItemStack> overflow = player.getInventory().addItem(remainder);
            int left = overflow.values().stream().mapToInt(ItemStack::getAmount).sum();
            if (left == moving.getAmount()) return;
            if (left == 0) view.inventory.setItem(event.getRawSlot(), null);
            else { moving.setAmount(left); view.inventory.setItem(event.getRawSlot(), moving); }
            return;
        }
        if (event.getClickedInventory() != event.getView().getBottomInventory()) return;
        ItemStack moving = event.getCurrentItem();
        if (moving == null || moving.getType() == Material.AIR) return;
        Map<Integer, ItemStack> overflow = view.inventory.addItem(moving.clone());
        int left = overflow.values().stream().mapToInt(ItemStack::getAmount).sum();
        if (left == moving.getAmount()) return;
        if (left == 0) event.getClickedInventory().setItem(event.getSlot(), null);
        else { moving.setAmount(left); event.getClickedInventory().setItem(event.getSlot(), moving); }
    }

    @EventHandler
    public void close(InventoryCloseEvent event) {
        if (!(event.getPlayer() instanceof Player player)) return;
        View view = open.get(player.getUniqueId());
        if (view == null || view.inventory != event.getInventory()) return;
        open.remove(player.getUniqueId());
        YamlConfiguration data = YamlConfiguration.loadConfiguration(file);
        data.set(view.target.toString(), Arrays.asList(view.inventory.getContents()));
        data.set("names." + view.target, view.targetName);
        try { data.save(file); }
        catch (IOException exception) { plugin.getLogger().severe("Unable to save ender chest: " + exception.getMessage()); }
        if (SettingsManager.preferenceEnabled(player.getUniqueId(), "sounds_notifications", true))
            player.playSound(player.getLocation(), Sound.BLOCK_ENDER_CHEST_CLOSE, 1f, 1f);
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length != 1) return List.of();
        List<String> names = new ArrayList<>();
        Bukkit.getOnlinePlayers().forEach(player -> names.add(player.getName()));
        YamlConfiguration data = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection stored = data.getConfigurationSection("names");
        if (stored != null) names.addAll(stored.getKeys(false).stream().map(stored::getString).filter(java.util.Objects::nonNull).toList());
        String prefix = args[0].toLowerCase(Locale.ROOT);
        return names.stream().distinct().filter(name -> name.toLowerCase(Locale.ROOT).startsWith(prefix)).sorted(String.CASE_INSENSITIVE_ORDER).toList();
    }

    private record View(Inventory inventory, UUID target, String targetName) { }
}
