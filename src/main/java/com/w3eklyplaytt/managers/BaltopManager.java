package com.w3eklyplaytt.managers;

import com.w3eklyplaytt.economy.EcoManager;
import com.w3eklyplaytt.utils.Utils;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** One-minute cached balance leaderboard GUI. */
public final class BaltopManager implements Listener, CommandExecutor {
    private static final int CONTENT_SIZE = 45;
    private final JavaPlugin plugin;
    private final File guiFile;
    private final Map<UUID, View> views = new HashMap<>();
    private final Set<UUID> searching = ConcurrentHashMap.newKeySet();
    private YamlConfiguration gui;

    public BaltopManager(JavaPlugin plugin) {
        this.plugin = plugin;
        guiFile = new File(plugin.getDataFolder(), "Gui's/Baltop.yml");
        if (!guiFile.exists()) plugin.saveResource("Gui's/Baltop.yml", false);
        reload();
        if (plugin.getCommand("baltop") != null) plugin.getCommand("baltop").setExecutor(this);
        Bukkit.getPluginManager().registerEvents(this, plugin);
        Bukkit.getScheduler().runTaskTimer(plugin, this::refreshOpenMenus, 1201L, 1200L);
    }

    private void reload() { gui = YamlConfiguration.loadConfiguration(guiFile); }

    private void refreshOpenMenus() {
        for (Map.Entry<UUID, View> entry : new ArrayList<>(views.entrySet())) {
            Player player = Bukkit.getPlayer(entry.getKey());
            View view = entry.getValue();
            if (player != null && player.getOpenInventory().getTopInventory() == view.inventory) open(player, view.page);
        }
    }

    @Override public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) { sender.sendMessage("Players only."); return true; }
        open(player, 0);
        return true;
    }

    private void open(Player player, int requestedPage) {
        List<EcoManager.BalanceEntry> balances = LeaderboardManager.getInstance().topBalances();
        int pageSize = configuredSlots().size();
        int maxPage = Math.max(0, (balances.size() - 1) / Math.max(1, pageSize));
        int page = Math.min(Math.max(0, requestedPage), maxPage);
        int size = Math.max(9, Math.min(54, gui.getInt("Size", 54)));
        size = ((size + 8) / 9) * 9;
        Inventory inventory = Bukkit.createInventory(null, size, color(gui.getString("Title", "&8Balance Leaderboard")));
        Map<Integer, String> controls = new HashMap<>();
        int firstRank = page * pageSize;
        List<Integer> slots = configuredSlots();
        for (int offset = 0; offset < slots.size() && firstRank + offset < balances.size(); offset++) {
            int slot = slots.get(offset);
            if (slot < 0 || slot >= Math.min(CONTENT_SIZE, size)) continue;
            EcoManager.BalanceEntry entry = balances.get(firstRank + offset);
            inventory.setItem(slot, playerHead(entry, firstRank + offset + 1));
        }

        addControl(inventory, controls, "items.most-money", "refresh", 47);
        addControl(inventory, controls, "items.search", "search", 49);
        if (page > 0) addControl(inventory, controls, "items.back", "back", 45);
        if (firstRank + pageSize < balances.size()) addControl(inventory, controls, "items.next", "next", 53);
        views.put(player.getUniqueId(), new View(inventory, page, controls));
        player.openInventory(inventory);
    }

    private List<Integer> configuredSlots() {
        List<Integer> slots = gui.getIntegerList("content-slots");
        if (!slots.isEmpty()) return slots;
        List<Integer> defaults = new ArrayList<>();
        for (int i = 0; i < CONTENT_SIZE; i++) defaults.add(i);
        return defaults;
    }

    private ItemStack playerHead(EcoManager.BalanceEntry entry, int rank) {
        ItemStack item = new ItemStack(Material.PLAYER_HEAD);
        SkullMeta meta = (SkullMeta) item.getItemMeta();
        meta.setOwningPlayer(Bukkit.getOfflinePlayer(entry.name()));
        meta.setDisplayName(color(gui.getString("player-item.name", "&#08fb7b%player%")
                .replace("%player%", entry.name()).replace("%rank%", Integer.toString(rank))));
        List<String> lore = gui.getStringList("player-item.lore").stream()
                .map(line -> color(line.replace("%player%", entry.name())
                        .replace("%balance%", EcoManager.getInstance().format(entry.balance()))
                        .replace("%rank%", Integer.toString(rank))))
                .toList();
        if (!lore.isEmpty()) meta.setLore(lore);
        item.setItemMeta(meta);
        return item;
    }

    private void addControl(Inventory inventory, Map<Integer, String> controls, String path, String action, int fallbackSlot) {
        ConfigurationSection section = gui.getConfigurationSection(path);
        if (section == null) return;
        int slot = section.getInt("slot", fallbackSlot);
        if (slot < 0 || slot >= inventory.getSize()) return;
        Material material = Material.matchMaterial(section.getString("material", "ARROW"));
        if (material == null) material = Material.ARROW;
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        meta.setDisplayName(color(section.getString("name", " ")));
        List<String> lore = section.getStringList("lore").stream().map(this::color).toList();
        if (!lore.isEmpty()) meta.setLore(lore);
        item.setItemMeta(meta);
        inventory.setItem(slot, item);
        controls.put(slot, action);
    }

    @EventHandler public void click(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        View view = views.get(player.getUniqueId());
        if (view == null || event.getView().getTopInventory() != view.inventory) return;
        event.setCancelled(true);
        if (event.getClickedInventory() != view.inventory) return;
        switch (view.controls.getOrDefault(event.getSlot(), "")) {
            case "refresh" -> { LeaderboardManager.getInstance().refreshNow(); open(player, 0); }
            case "search" -> {
                views.remove(player.getUniqueId());
                searching.add(player.getUniqueId());
                player.closeInventory();
                player.sendMessage(color(gui.getString("messages.search-prompt", "&#08fb7bType a player name to search, or type cancel.")));
            }
            case "back" -> open(player, view.page - 1);
            case "next" -> open(player, view.page + 1);
            default -> { }
        }
    }

    @EventHandler public void chatSearch(AsyncChatEvent event) {
        Player player = event.getPlayer();
        if (!searching.remove(player.getUniqueId())) return;
        event.setCancelled(true);
        String query = PlainTextComponentSerializer.plainText().serialize(event.message()).trim();
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (query.equalsIgnoreCase("cancel")) return;
            List<EcoManager.BalanceEntry> balances = LeaderboardManager.getInstance().topBalances();
            for (int index = 0; index < balances.size(); index++) {
                if (balances.get(index).name().equalsIgnoreCase(query)) {
                    open(player, index / Math.max(1, configuredSlots().size()));
                    return;
                }
            }
            player.sendMessage(color(gui.getString("messages.search-not-found", "&cNo player named %player% was found."))
                    .replace("%player%", query));
        });
    }

    @EventHandler public void drag(InventoryDragEvent event) {
        if (event.getWhoClicked() instanceof Player player) {
            View view = views.get(player.getUniqueId());
            if (view != null && event.getView().getTopInventory() == view.inventory) event.setCancelled(true);
        }
    }

    @EventHandler public void close(InventoryCloseEvent event) {
        if (!(event.getPlayer() instanceof Player player)) return;
        View view = views.get(player.getUniqueId());
        if (view != null && view.inventory == event.getInventory()) views.remove(player.getUniqueId());
    }

    @EventHandler public void quit(org.bukkit.event.player.PlayerQuitEvent event) {
        views.remove(event.getPlayer().getUniqueId());
        searching.remove(event.getPlayer().getUniqueId());
    }

    private String color(String value) { return Utils.colorize(value == null ? "" : value); }
    private record View(Inventory inventory, int page, Map<Integer, String> controls) { }
}
