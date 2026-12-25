package com.w3eklyplaytt.managers;

import com.w3eklyplaytt.economy.EcoManager;
import com.w3eklyplaytt.utils.Utils;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.Sound;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/** /leaderboards menu and paginated cached ranking views. */
public final class LeaderboardsMenuManager implements Listener, CommandExecutor, TabCompleter {
    private static final Set<String> TYPES = Set.of("money", "kills", "deaths", "mobs-killed", "blocks-broken", "blocks-placed", "play-time", "money-spent", "sells-made", "shards");
    private final JavaPlugin plugin;
    private final File configFile, menuFile, pageFile;
    private YamlConfiguration config, menu, page;
    private final Map<UUID, View> views = new HashMap<>();
    private final Map<UUID, Search> searches = new ConcurrentHashMap<>();

    public LeaderboardsMenuManager(JavaPlugin plugin) {
        this.plugin = plugin;
        configFile = new File(plugin.getDataFolder(), "leaderboards.yml");
        menuFile = new File(plugin.getDataFolder(), "Gui/menu.yml");
        pageFile = new File(plugin.getDataFolder(), "Gui/page.yml");
        if (!configFile.exists()) plugin.saveResource("leaderboards.yml", false);
        if (!menuFile.exists()) plugin.saveResource("Gui/menu.yml", false);
        if (!pageFile.exists()) plugin.saveResource("Gui/page.yml", false);
        reloadFiles();
        var command = plugin.getCommand("leaderboards");
        if (command != null) { command.setExecutor(this); command.setTabCompleter(this); }
        Bukkit.getPluginManager().registerEvents(this, plugin);
    }

    private void reloadFiles() {
        config = YamlConfiguration.loadConfiguration(configFile);
        menu = YamlConfiguration.loadConfiguration(menuFile);
        page = YamlConfiguration.loadConfiguration(pageFile);
    }

    @Override public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length > 0 && args[0].equalsIgnoreCase("refresh")) {
            if (!sender.hasPermission("ogdonutcore.leaderboards.refresh")) { sender.sendMessage(color("&cYou do not have permission.")); return true; }
            LeaderboardManager.getInstance().refreshNow();
            sender.sendMessage(color("&aLeaderboards refreshed."));
            return true;
        }
        if (args.length > 0 && args[0].equalsIgnoreCase("reload")) {
            if (!sender.hasPermission("ogdonutcore.leaderboards.refresh")) { sender.sendMessage(color("&cYou do not have permission.")); return true; }
            reloadFiles();
            LeaderboardManager.getInstance().refreshNow();
            sender.sendMessage(color("&aLeaderboard configuration reloaded."));
            return true;
        }
        if (!(sender instanceof Player player)) { sender.sendMessage("Players only."); return true; }
        if (args.length == 0) openMenu(player);
        else {
            String type = normalizeType(args[0]);
            if (!TYPES.contains(type)) { player.sendMessage(color("&cUnknown leaderboard. Use: /leaderboards")); return true; }
            int requestedPage = 1;
            if (args.length > 1) try { requestedPage = Math.max(1, Integer.parseInt(args[1])); }
            catch (NumberFormatException ignored) { player.sendMessage(color("&cPage must be a number.")); return true; }
            openBoard(player, type, requestedPage - 1, null);
        }
        return true;
    }

    @Override public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            List<String> options = new ArrayList<>(TYPES);
            if (sender.hasPermission("ogdonutcore.leaderboards.refresh")) options.addAll(List.of("refresh", "reload"));
            return options.stream().filter(v -> v.startsWith(args[0].toLowerCase(Locale.ROOT))).sorted().toList();
        }
        if (args.length == 2 && TYPES.contains(normalizeType(args[0]))) return List.of("1", "2", "3");
        return List.of();
    }

    private void openMenu(Player player) {
        int size = validSize(menu.getInt("Size", 36), 36);
        Inventory inventory = Bukkit.createInventory(null, size, color(menu.getString("Title", "&8Leaderboards")));
        Map<Integer, String> actions = new HashMap<>();
        ConfigurationSection items = menu.getConfigurationSection("Items");
        if (items != null) for (String type : items.getKeys(false)) {
            ConfigurationSection itemConfig = items.getConfigurationSection(type);
            if (itemConfig == null) continue;
            String normalized = normalizeType(type);
            if (!TYPES.contains(normalized)) continue;
            ItemStack item = makeItem(itemConfig, Map.of());
            int slot = itemConfig.getInt("slot", -1);
            if (slot < 0 || slot >= size || item == null) continue;
            inventory.setItem(slot, item);
            actions.put(slot, normalized);
        }
        views.put(player.getUniqueId(), new View(inventory, ViewType.MENU, null, 0, actions, Map.of(), null));
        player.openInventory(inventory);
    }

    private void openBoard(Player player, String type, int requestedPage, String searchTarget) {
        List<LeaderboardManager.BoardEntry> entries = LeaderboardManager.getInstance().entries(type);
        List<Integer> slots = displaySlots();
        int perPage = Math.max(1, Math.min(slots.size(), Math.min(config.getInt("players-per-page", 45), LeaderboardManager.getInstance().cacheSize())));
        int maxPage = Math.max(0, (entries.size() - 1) / perPage);
        int pageNumber = Math.max(0, Math.min(requestedPage, maxPage));
        int size = validSize(page.getInt("Size", 54), 54);
        String typeName = typeName(type);
        Inventory inventory = Bukkit.createInventory(null, size, color(page.getString("Title", "&8%type% &7(Page %page%)")
                .replace("%type%", typeName).replace("%page%", Integer.toString(pageNumber + 1))));
        Map<Integer, String> actions = new HashMap<>();
        Map<Integer, LeaderboardManager.BoardEntry> heads = new HashMap<>();
        int start = pageNumber * perPage;
        ConfigurationSection headConfig = page.getConfigurationSection("Head");
        for (int i = 0; i < perPage && start + i < entries.size(); i++) {
            int slot = slots.get(i);
            if (slot < 0 || slot >= size) continue;
            LeaderboardManager.BoardEntry entry = entries.get(start + i);
            inventory.setItem(slot, playerHead(entry, type, start + i + 1, headConfig));
            heads.put(slot, entry);
        }

        addPositionItem(player, inventory, type, typeName, entries, actions, searchTarget);
        addConfiguredItem(inventory, actions, "Items.Search", "search", Map.of());
        addConfiguredItem(inventory, actions, "Items.Refresh", "refresh", Map.of());
        addNavigation(inventory, actions, "Navigation.Prev", "previous", pageNumber > 0);
        addNavigation(inventory, actions, "Navigation.Next", "next", start + perPage < entries.size());
        addNavigation(inventory, actions, "Navigation.Back", "menu", true);
        views.put(player.getUniqueId(), new View(inventory, ViewType.BOARD, type, pageNumber, actions, heads, searchTarget));
        player.openInventory(inventory);
    }

    private void addPositionItem(Player viewer, Inventory inv, String type, String displayType,
                                 List<LeaderboardManager.BoardEntry> entries, Map<Integer, String> actions, String searchTarget) {
        ConfigurationSection itemConfig = page.getConfigurationSection("Items.Position");
        if (itemConfig == null) return;
        int slot = itemConfig.getInt("slot", 48);
        if (slot < 0 || slot >= inv.getSize()) return;
        String shownPlayer = searchTarget == null ? viewer.getName() : searchTarget;
        int rank = -1;
        LeaderboardManager.BoardEntry own = null;
        for (int i = 0; i < entries.size(); i++) if (entries.get(i).name().equalsIgnoreCase(shownPlayer)) { rank = i + 1; own = entries.get(i); break; }
        Map<String, String> vars = new HashMap<>();
        vars.put("%player%", shownPlayer);
        vars.put("%stats_type%", displayType);
        vars.put("%value%", own == null ? "N/A" : formatValue(type, own.value()));
        vars.put("%position%", rank < 0 ? "N/A" : Integer.toString(rank));
        ItemStack item = makeItem(itemConfig, vars);
        if (item != null && item.getType() == Material.PLAYER_HEAD && own != null && item.getItemMeta() instanceof SkullMeta skull) {
            skull.setOwningPlayer(own.player());
            item.setItemMeta(skull);
        }
        if (item != null) { inv.setItem(slot, item); actions.put(slot, "my-stats"); }
    }

    private ItemStack playerHead(LeaderboardManager.BoardEntry entry, String type, int rank, ConfigurationSection cfg) {
        ItemStack item = new ItemStack(Material.PLAYER_HEAD);
        SkullMeta meta = (SkullMeta) item.getItemMeta();
        meta.setOwningPlayer(entry.player());
        Map<String, String> vars = Map.of("%rank%", Integer.toString(rank), "%name%", entry.name(), "%player%", entry.name(),
                "%value%", formatValue(type, entry.value()), "%stats_type%", typeName(type), "%position%", Integer.toString(rank));
        if (cfg != null) {
            meta.setDisplayName(color(replace(cfg.getString("display-name", "&e#%rank% &f%name%"), vars)));
            List<String> lore = cfg.getStringList("lore").stream().map(line -> color(replace(line, vars))).toList();
            if (!lore.isEmpty()) meta.setLore(lore);
        }
        item.setItemMeta(meta);
        return item;
    }

    private void addConfiguredItem(Inventory inventory, Map<Integer, String> actions, String path, String action, Map<String, String> replacements) {
        ConfigurationSection section = page.getConfigurationSection(path);
        if (section == null) return;
        int slot = section.getInt("slot", -1);
        ItemStack item = makeItem(section, replacements);
        if (slot < 0 || slot >= inventory.getSize() || item == null) return;
        inventory.setItem(slot, item);
        actions.put(slot, action);
    }

    private void addNavigation(Inventory inventory, Map<Integer, String> actions, String path, String action, boolean visible) {
        ConfigurationSection section = page.getConfigurationSection(path);
        if (!visible || section == null) return;
        int slot = section.getInt("slot", -1);
        ItemStack item = makeItem(section, Map.of());
        if (slot < 0 || slot >= inventory.getSize() || item == null) return;
        inventory.setItem(slot, item);
        actions.put(slot, action);
    }

    private ItemStack makeItem(ConfigurationSection cfg, Map<String, String> replacements) {
        Material material = Material.matchMaterial(cfg.getString("material", "PAPER"));
        if (material == null || material.isAir()) return null;
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        if (meta == null) return null;
        meta.setDisplayName(color(replace(cfg.getString("display-name", cfg.getString("name", " ")), replacements)));
        List<String> lore = cfg.getStringList("lore").stream().map(line -> color(replace(line, replacements))).toList();
        if (!lore.isEmpty()) meta.setLore(lore);
        item.setItemMeta(meta);
        return item;
    }

    @EventHandler public void onClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        View view = views.get(player.getUniqueId());
        if (view == null || event.getView().getTopInventory() != view.inventory) return;
        event.setCancelled(true);
        if (event.getClickedInventory() != view.inventory) return;
        int slot = event.getRawSlot();
        if (view.type == ViewType.MENU) {
            String type = view.actions.get(slot);
            if (type != null) { play("sounds.click-inventory", Sound.BLOCK_TRIPWIRE_CLICK_ON, player); openBoard(player, type, 0, null); }
            return;
        }
        LeaderboardManager.BoardEntry head = view.heads.get(slot);
        if (head != null) { showPlayerStats(player, view.typeName, head); return; }
        switch (view.actions.getOrDefault(slot, "")) {
            case "previous" -> openBoard(player, view.typeName, view.page - 1, view.searchTarget);
            case "next" -> openBoard(player, view.typeName, view.page + 1, view.searchTarget);
            case "menu" -> openMenu(player);
            case "refresh" -> { play("sounds.click-inventory", Sound.BLOCK_TRIPWIRE_CLICK_ON, player); LeaderboardManager.getInstance().refreshNow(); openBoard(player, view.typeName, 0, view.searchTarget); }
            case "search" -> {
                searches.put(player.getUniqueId(), new Search(view.typeName, view.page));
                views.remove(player.getUniqueId());
                player.closeInventory();
                player.sendMessage(color("&eType a player name to find them on the " + typeName(view.typeName) + " leaderboard, or type cancel."));
            }
            case "my-stats" -> player.performCommand("stats " + (view.searchTarget == null ? player.getName() : view.searchTarget));
            default -> { }
        }
    }

    @EventHandler public void onSearch(AsyncChatEvent event) {
        Search search = searches.remove(event.getPlayer().getUniqueId());
        if (search == null) return;
        event.setCancelled(true);
        String query = PlainTextComponentSerializer.plainText().serialize(event.message()).trim();
        Player player = event.getPlayer();
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (query.equalsIgnoreCase("cancel")) return;
            List<LeaderboardManager.BoardEntry> entries = LeaderboardManager.getInstance().entries(search.typeName);
            for (int i = 0; i < entries.size(); i++) if (entries.get(i).name().equalsIgnoreCase(query)) {
                int pageSize = Math.max(1, Math.min(displaySlots().size(), Math.min(config.getInt("players-per-page", 45), LeaderboardManager.getInstance().cacheSize())));
                openBoard(player, search.typeName, i / pageSize, entries.get(i).name());
                play("sounds.success", Sound.ENTITY_PLAYER_LEVELUP, player);
                return;
            }
            player.sendMessage(color("&cNo player named " + query + " was found on this leaderboard."));
            openBoard(player, search.typeName, search.page, null);
        });
    }

    private void showPlayerStats(Player viewer, String type, LeaderboardManager.BoardEntry entry) {
        play("sounds.click-inventory", Sound.BLOCK_TRIPWIRE_CLICK_ON, viewer);
        if (config.getBoolean("chat-format.enabled", true)) {
            for (String template : config.getStringList("chat-format.format")) {
                String line = template.replace("%player%", entry.name())
                        .replace("%balance%", StatsManager.getInstance().value(entry.player(), "money"))
                        .replace("%kills%", StatsManager.getInstance().value(entry.player(), "kills"))
                        .replace("%playtime%", StatsManager.getInstance().value(entry.player(), "play_time"))
                        .replace("%deaths%", StatsManager.getInstance().value(entry.player(), "deaths"))
                        .replace("%shards%", StatsManager.getInstance().value(entry.player(), "shards_value"));
                Component message = LegacyComponentSerializer.legacySection().deserialize(color(line));
                if (line.toLowerCase(Locale.ROOT).contains("click to view stats")) message = message.clickEvent(ClickEvent.runCommand("/stats " + entry.name()));
                viewer.sendMessage(message);
            }
        } else {
            viewer.sendMessage(color("&e" + entry.name() + " &7#" + rankOf(type, entry.name()) + " &f" + formatValue(type, entry.value())));
        }
    }

    private int rankOf(String type, String name) {
        List<LeaderboardManager.BoardEntry> entries = LeaderboardManager.getInstance().entries(type);
        for (int i = 0; i < entries.size(); i++) if (entries.get(i).name().equalsIgnoreCase(name)) return i + 1;
        return 0;
    }

    private List<Integer> displaySlots() {
        List<Integer> slots = page.getIntegerList("Display-Slots");
        if (!slots.isEmpty()) return slots;
        List<Integer> fallback = new ArrayList<>();
        for (int slot = 0; slot < 45; slot++) fallback.add(slot);
        return fallback;
    }

    private String normalizeType(String raw) {
        String type = raw.toLowerCase(Locale.ROOT).replace('_', '-');
        return switch (type) {
            case "mob-kills", "mob-kill", "mobs", "mobs-killed" -> "mobs-killed";
            case "playtime", "play-time" -> "play-time";
            case "spent", "money-spent" -> "money-spent";
            case "sell", "sells", "money-made", "sells-made" -> "sells-made";
            case "block-break", "blocks-broken" -> "blocks-broken";
            case "block-place", "blocks-placed" -> "blocks-placed";
            case "shard" -> "shards";
            default -> type;
        };
    }

    private String typeName(String type) {
        return Arrays.stream(type.replace('-', ' ').split(" "))
                .map(word -> word.isEmpty() ? word : word.substring(0, 1).toUpperCase(Locale.ROOT) + word.substring(1))
                .collect(Collectors.joining(" "));
    }

    private String formatValue(String type, double value) {
        return LeaderboardManager.getInstance().formatValue(type, value);
    }

    private int validSize(int value, int fallback) { return value >= 9 && value <= 54 && value % 9 == 0 ? value : fallback; }
    private String replace(String text, Map<String, String> replacements) { for (var item : replacements.entrySet()) text = text.replace(item.getKey(), item.getValue()); return text; }
    private String color(String text) { return Utils.colorize(text == null ? "" : text); }
    private void play(String path, Sound fallback, Player player) {
        if (!SettingsManager.preferenceEnabled(player.getUniqueId(), "sounds_notifications", true)) return;
        try { player.playSound(player.getLocation(), Sound.valueOf(config.getString(path, fallback.name())), 1f, 1f); }
        catch (IllegalArgumentException exception) { player.playSound(player.getLocation(), fallback, 1f, 1f); }
    }

    @EventHandler public void onDrag(InventoryDragEvent event) {
        if (event.getWhoClicked() instanceof Player player) {
            View view = views.get(player.getUniqueId());
            if (view != null && event.getView().getTopInventory() == view.inventory) event.setCancelled(true);
        }
    }
    @EventHandler public void onClose(InventoryCloseEvent event) {
        if (event.getPlayer() instanceof Player player) {
            View view = views.get(player.getUniqueId());
            if (view != null && view.inventory == event.getInventory()) views.remove(player.getUniqueId());
        }
    }
    @EventHandler public void onQuit(PlayerQuitEvent event) { views.remove(event.getPlayer().getUniqueId()); searches.remove(event.getPlayer().getUniqueId()); }

    private enum ViewType { MENU, BOARD }
    private record View(Inventory inventory, ViewType type, String typeName, int page, Map<Integer, String> actions,
                        Map<Integer, LeaderboardManager.BoardEntry> heads, String searchTarget) { }
    private record Search(String typeName, int page) { }
}
