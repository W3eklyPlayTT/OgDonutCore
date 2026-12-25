package com.w3eklyplaytt.managers;

import com.w3eklyplaytt.OgDonutCore;
import com.w3eklyplaytt.economy.EcoManager;
import com.w3eklyplaytt.utils.Utils;
import io.papermc.paper.event.player.AsyncChatEvent;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.Statistic;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.text.DecimalFormat;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** Configurable personal stats collection and the /stats GUI. */
public final class StatsManager implements Listener, CommandExecutor, TabCompleter {
    private static StatsManager instance;
    private static final DecimalFormat MONEY = new DecimalFormat("#,##0.##");
    private final JavaPlugin plugin;
    private final File configFile, dataFile, guiFile;
    private final FileConfiguration config, data, gui;
    private final Map<UUID, Inventory> openMenus = new HashMap<>();
    private final Set<UUID> dirty = ConcurrentHashMap.newKeySet();

    public StatsManager(JavaPlugin plugin) {
        this.plugin = plugin;
        instance = this;
        configFile = new File(plugin.getDataFolder(), "stats.yml");
        dataFile = new File(plugin.getDataFolder(), "stats-data.yml");
        guiFile = new File(new File(plugin.getDataFolder(), "Gui's"), "StatsMenu.yml");
        if (!configFile.exists()) plugin.saveResource("stats.yml", false);
        if (!guiFile.exists()) plugin.saveResource("Gui's/StatsMenu.yml", false);
        config = YamlConfiguration.loadConfiguration(configFile);
        data = YamlConfiguration.loadConfiguration(dataFile);
        gui = YamlConfiguration.loadConfiguration(guiFile);
        var command = plugin.getCommand("stats");
        if (command != null) { command.setExecutor(this); command.setTabCompleter(this); }
        Bukkit.getPluginManager().registerEvents(this, plugin);
        long interval = Math.max(20, config.getLong("auto-save-interval", 6000));
        Bukkit.getScheduler().runTaskTimer(plugin, this::save, interval, interval);
    }

    public static StatsManager getInstance() { return instance; }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        OfflinePlayer target;
        if (args.length == 0 && sender instanceof Player player) target = player;
        else if (args.length == 1) {
            Player online = Bukkit.getPlayerExact(args[0]);
            target = online != null ? online : Bukkit.getOfflinePlayer(args[0]);
            if (online == null && !target.hasPlayedBefore()) {
                sender.sendMessage(color("&cThat player has never joined this server."));
                return true;
            }
        } else {
            sender.sendMessage(color("&eUsage: /stats [player]"));
            return true;
        }
        open(sender, target);
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length != 1) return List.of();
        String prefix = args[0].toLowerCase(Locale.ROOT);
        return Bukkit.getOnlinePlayers().stream().map(Player::getName)
                .filter(name -> name.toLowerCase(Locale.ROOT).startsWith(prefix)).sorted().toList();
    }

    private void open(CommandSender sender, OfflinePlayer target) {
        int size = gui.getInt("Size", 36);
        if (size < 9 || size > 54 || size % 9 != 0) size = 36;
        String playerName = Optional.ofNullable(target.getName()).orElse("Unknown");
        Inventory inventory = Bukkit.createInventory(null, size, color(gui.getString("Title", "&8%player% Stats").replace("%player%", playerName)));
        ConfigurationSection items = gui.getConfigurationSection("Items");
        if (items != null) for (String key : items.getKeys(false)) {
            ConfigurationSection itemConfig = items.getConfigurationSection(key);
            if (itemConfig == null) continue;
            int slot = itemConfig.getInt("slot", -1);
            Material material = Material.matchMaterial(itemConfig.getString("material", "PAPER"));
            if (slot < 0 || slot >= size || material == null || material.isAir()) continue;
            ItemStack item = new ItemStack(material);
            ItemMeta meta = item.getItemMeta();
            if (meta == null) continue;
            meta.setDisplayName(color(fill(itemConfig.getString("display-name", key), target)));
            List<String> lore = itemConfig.getStringList("lore").stream().map(line -> color(fill(line, target))).toList();
            if (!lore.isEmpty()) meta.setLore(lore);
            if (meta instanceof SkullMeta skull) skull.setOwningPlayer(target);
            item.setItemMeta(meta);
            inventory.setItem(slot, item);
        }
        if (sender instanceof Player viewer) {
            openMenus.put(viewer.getUniqueId(), inventory);
            viewer.openInventory(inventory);
        } else {
            sender.sendMessage(color("&eStats for &f" + playerName + "&e: &7Kills " + value(target, "kills") +
                    "&e, deaths " + value(target, "deaths") + "&e, playtime " + value(target, "play_time")));
        }
    }

    private String fill(String input, OfflinePlayer player) {
        String text = input == null ? "" : input.replace("%player%", Optional.ofNullable(player.getName()).orElse("Unknown"));
        for (String key : List.of("money", "shards_value", "kills", "deaths", "play_time", "blocks_placed", "blocks_broken", "mob_kills", "money_spent", "money_made")) {
            text = text.replace("%" + key + "%", value(player, key));
        }
        return text;
    }

    public String value(OfflinePlayer player, String key) {
        String normalized = key.toLowerCase(Locale.ROOT).replace('-', '_');
        if (normalized.equals("money")) {
            return EcoManager.getInstance().isReady() ? EcoManager.getInstance().format(EcoManager.getInstance().getBalance(player)) : "0";
        }
        if (Set.of("shards_value", "shards", "shard_count", "amethyst_shards").contains(normalized)) {
            Player online = player.getPlayer();
            return Long.toString(online == null ? data.getLong(path(player, "last-shards"), 0) : shardCount(online));
        }
        return switch (normalized) {
            case "kills", "player_kills" -> tracked("kills") ? Integer.toString(stat(player, Statistic.PLAYER_KILLS)) : "0";
            case "deaths" -> tracked("deaths") ? Integer.toString(stat(player, Statistic.DEATHS)) : "0";
            case "mob_kills", "mobkills", "mobs_killed" -> tracked("mob-kills") ? Integer.toString(stat(player, Statistic.MOB_KILLS)) : "0";
            case "blocks_broken", "blocks_mined" -> Long.toString(trackedLong(player, "blocks-broken"));
            case "blocks_placed" -> Long.toString(trackedLong(player, "blocks-placed"));
            case "play_time", "playtime", "time_played" -> tracked("play-time") ? formatDuration(Math.max(0, stat(player, Statistic.PLAY_ONE_MINUTE)) / 20L) : "0m";
            case "items_crafted" -> Long.toString(trackedLong(player, "items-crafted"));
            case "jumps" -> tracked("jumps") ? Integer.toString(stat(player, Statistic.JUMP)) : "0";
            case "chat_messages" -> Long.toString(trackedLong(player, "chat-messages"));
            case "money_spent" -> tracked("money-spent") ? formatMoney(data.getDouble(path(player, "money-spent"), 0)) : "0";
            case "money_made" -> tracked("money-made") ? formatMoney(data.getDouble(path(player, "money-made"), 0)) : "0";
            case "sells_made" -> Long.toString(trackedLong(player, "sells-made"));
            default -> "0";
        };
    }

    public double numericValue(OfflinePlayer player, String key) {
        if (player == null) return 0;
        return switch (key.toLowerCase(Locale.ROOT).replace('_', '-')) {
            case "money" -> EcoManager.getInstance().isReady() ? EcoManager.getInstance().getBalance(player) : 0;
            case "kills" -> tracked("kills") ? stat(player, Statistic.PLAYER_KILLS) : 0;
            case "deaths" -> tracked("deaths") ? stat(player, Statistic.DEATHS) : 0;
            case "mob-kills", "mobs-killed" -> tracked("mob-kills") ? stat(player, Statistic.MOB_KILLS) : 0;
            case "blocks-broken", "blocks-placed", "items-crafted", "chat-messages" -> tracked(key.toLowerCase(Locale.ROOT).replace('_', '-'))
                    ? data.getLong(path(player, key.toLowerCase(Locale.ROOT).replace('_', '-')), 0) : 0;
            case "play-time" -> tracked("play-time") ? Math.max(0, stat(player, Statistic.PLAY_ONE_MINUTE)) / 20.0 : 0;
            case "jumps" -> tracked("jumps") ? stat(player, Statistic.JUMP) : 0;
            case "money-spent" -> tracked("money-spent") ? data.getDouble(path(player, "money-spent"), 0) : 0;
            case "money-made" -> tracked("money-made") ? data.getDouble(path(player, "money-made"), 0) : 0;
            case "sells-made" -> trackedLong(player, "sells-made");
            case "shards", "shards-value" -> {
                Player online = player.getPlayer();
                yield online == null ? data.getLong(path(player, "last-shards"), 0) : shardCount(online);
            }
            default -> 0;
        };
    }

    private int stat(OfflinePlayer player, Statistic statistic) {
        try { return player.getStatistic(statistic); }
        catch (IllegalArgumentException ignored) { return 0; }
    }

    private boolean tracked(String key) { return config.getBoolean("tracking." + key, true); }
    private long trackedLong(OfflinePlayer player, String key) { return tracked(key) ? data.getLong(path(player, key), 0) : 0; }
    private String path(OfflinePlayer player, String key) { return "players." + player.getUniqueId() + "." + key; }

    /** Add a custom stat after the related gameplay transaction succeeds. */
    public static void record(Player player, String key, double amount) {
        if (instance == null || player == null || !Double.isFinite(amount) || amount <= 0) return;
        if (!Bukkit.isPrimaryThread()) {
            Bukkit.getScheduler().runTask(instance.plugin, () -> record(player, key, amount));
            return;
        }
        instance.recordNow(player, key, amount);
    }

    private void recordNow(Player player, String key, double amount) {
        String normalized = key.toLowerCase(Locale.ROOT).replace('_', '-');
        if (!tracked(normalized)) return;
        String path = path(player, normalized);
        if (normalized.equals("money-spent") || normalized.equals("money-made")) data.set(path, data.getDouble(path, 0) + amount);
        else data.set(path, data.getLong(path, 0) + Math.round(amount));
        dirty.add(player.getUniqueId());
    }

    @EventHandler(ignoreCancelled = true) public void onBlockBreak(BlockBreakEvent event) { record(event.getPlayer(), "blocks-broken", 1); }
    @EventHandler(ignoreCancelled = true) public void onBlockPlace(BlockPlaceEvent event) {
        int count = event instanceof org.bukkit.event.block.BlockMultiPlaceEvent multi ? multi.getReplacedBlockStates().size() : 1;
        record(event.getPlayer(), "blocks-placed", count);
    }
    @EventHandler(ignoreCancelled = true) public void onCraft(CraftItemEvent event) {
        if (event.getWhoClicked() instanceof Player player) {
            ItemStack result = event.getRecipe().getResult();
            if (result != null && !result.getType().isAir()) record(player, "items-crafted", result.getAmount());
        }
    }
    @EventHandler(priority = org.bukkit.event.EventPriority.MONITOR, ignoreCancelled = true)
    public void onChat(AsyncChatEvent event) { record(event.getPlayer(), "chat-messages", 1); }
    @EventHandler public void onJoin(PlayerJoinEvent event) {
        Bukkit.getScheduler().runTask(plugin, () -> snapshotShards(event.getPlayer()));
    }
    @EventHandler public void onQuit(PlayerQuitEvent event) { snapshotShards(event.getPlayer()); }

    @EventHandler public void onClick(InventoryClickEvent event) {
        if (event.getWhoClicked() instanceof Player player && openMenus.get(player.getUniqueId()) == event.getView().getTopInventory()) event.setCancelled(true);
    }
    @EventHandler public void onDrag(InventoryDragEvent event) {
        if (event.getWhoClicked() instanceof Player player && openMenus.get(player.getUniqueId()) == event.getView().getTopInventory()) event.setCancelled(true);
    }
    @EventHandler public void onClose(org.bukkit.event.inventory.InventoryCloseEvent event) {
        if (event.getPlayer() instanceof Player player && openMenus.get(player.getUniqueId()) == event.getInventory()) openMenus.remove(player.getUniqueId());
    }

    public void save() {
        for (Player player : Bukkit.getOnlinePlayers()) snapshotShards(player);
        try { data.save(dataFile); dirty.clear(); }
        catch (IOException exception) { plugin.getLogger().severe("Could not save player stats: " + exception.getMessage()); }
    }

    public void shutdown() { save(); if (instance == this) instance = null; }

    private long shardCount(Player player) {
        long total = 0;
        for (ItemStack stack : player.getInventory().getContents()) if (stack != null && stack.getType() == Material.AMETHYST_SHARD) total += stack.getAmount();
        return total;
    }

    private void snapshotShards(Player player) { data.set("players." + player.getUniqueId() + ".last-shards", shardCount(player)); }

    private String formatMoney(double amount) { return EcoManager.getInstance().format(amount); }
    private String formatDuration(long seconds) {
        long days = seconds / 86400, hours = seconds % 86400 / 3600, minutes = seconds % 3600 / 60;
        if (days > 0) return days + "d " + hours + "h";
        if (hours > 0) return hours + "h " + minutes + "m";
        return minutes + "m";
    }
    private String color(String text) { return Utils.colorize(text == null ? "" : text); }
}
