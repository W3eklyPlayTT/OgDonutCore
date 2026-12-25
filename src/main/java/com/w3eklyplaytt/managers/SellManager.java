package com.w3eklyplaytt.managers;

import com.w3eklyplaytt.economy.EcoManager;
import com.w3eklyplaytt.utils.Utils;
import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.text.DecimalFormat;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/** Configurable selling, worth, multiplier progress, and sale history. */
public final class SellManager implements Listener, CommandExecutor, TabCompleter {
    private static final String USE_PERMISSION = "donutcore.sell.use";
    private static final String ADMIN_PERMISSION = "donutcore.sell.admin";
    private static final DecimalFormat NUMBER = new DecimalFormat("#,##0.##");
    private static final List<Integer> PROGRESS_SLOTS = List.of(
            11, 12, 13, 14, 15, 20, 21, 22, 23, 24, 29, 30, 31, 32, 33, 38, 39, 40, 41, 42);

    private final JavaPlugin plugin;
    private final File sellFile;
    private final File worthFile;
    private final File historyMenuFile;
    private final File categoryDirectory;
    private final File progressFile;
    private final File historyDataFile;
    private final File worthLoreStateFile;
    private final Map<String, FileConfiguration> categories = new LinkedHashMap<>();
    private final Map<UUID, ViewState> views = new HashMap<>();
    private FileConfiguration sellConfig;
    private FileConfiguration worthConfig;
    private FileConfiguration historyMenu;
    private FileConfiguration progressData;
    private FileConfiguration historyData;
    private FileConfiguration worthLoreState;
    private final ExecutorService saleDataWriter = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "OgDonutCore-SaleData");
        thread.setDaemon(true);
        return thread;
    });

    public SellManager(JavaPlugin plugin) {
        this.plugin = plugin;
        sellFile = new File(plugin.getDataFolder(), "Sell.yml");
        worthFile = new File(plugin.getDataFolder(), "Worth.yml");
        historyMenuFile = new File(plugin.getDataFolder(), "SellHistory.yml");
        categoryDirectory = new File(plugin.getDataFolder(), "sell-categories");
        progressFile = new File(plugin.getDataFolder(), "SellProgress.yml");
        historyDataFile = new File(plugin.getDataFolder(), "SellData.yml");
        worthLoreStateFile = new File(plugin.getDataFolder(), "WorthLoreDisabled.yml");
        ensureResource("sell/Sell.yml", sellFile);
        ensureResource("sell/Worth.yml", worthFile);
        ensureResource("sell/SellHistory.yml", historyMenuFile);
        for (String category : List.of("armor", "blocks", "book", "crops", "fish", "mob", "natural", "ores", "potions")) {
            ensureResource("sell/categories/" + category + ".yml", new File(categoryDirectory, category + ".yml"));
        }
        progressData = loadData(progressFile);
        historyData = loadData(historyDataFile);
        worthLoreState = loadData(worthLoreStateFile);
        reloadConfigs();
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
    }

    private void ensureResource(String resource, File destination) {
        if (destination.exists()) return;
        try {
            File parent = destination.getParentFile();
            if (parent != null) Files.createDirectories(parent.toPath());
            try (InputStream input = plugin.getResource(resource)) {
                if (input == null) throw new IOException("Missing embedded resource " + resource);
                Files.copy(input, destination.toPath());
            }
        } catch (IOException exception) {
            throw new IllegalStateException("Could not create " + destination.getName(), exception);
        }
    }

    private FileConfiguration loadData(File file) {
        if (!file.exists()) {
            try {
                Files.createDirectories(file.getParentFile().toPath());
                file.createNewFile();
            } catch (IOException exception) {
                throw new IllegalStateException("Could not create " + file.getName(), exception);
            }
        }
        return YamlConfiguration.loadConfiguration(file);
    }

    public void reloadConfigs() {
        sellConfig = YamlConfiguration.loadConfiguration(sellFile);
        sellConfig.addDefault("messages.sold-total", "&#00f900+$%amount%");
        sellConfig.addDefault("messages.nothing-to-sell", "&cThere are no sellable items in the menu.");
        sellConfig.addDefault("messages.economy-error", "&cThe economy could not process this sale.");
        sellConfig.addDefault("messages.sell-prompt", "&ePlace items here. Close the menu to sell them.");
        sellConfig.addDefault("item-worth-lore", "&7Worth: &a$%worth%");
        sellConfig.addDefault("level-prices", List.of(25_000, 150_000, 500_000, 1_000_000, 5_000_000, 25_000_000,
                250_000_000, 550_000_000, 850_000_000, 1_000_000_000, 2_000_000_000L, 4_000_000_000L,
                8_000_000_000L, 10_000_000_000L, 20_000_000_000L, 40_000_000_000L, 80_000_000_000L,
                160_000_000_000L, 320_000_000_000L, 640_000_000_000L));
        sellConfig.addDefault("sell-multiplier.enabled", true);
        sellConfig.addDefault("sell-multiplier.increase-per-level", 0.1);
        sellConfig.addDefault("Multiplier-Menu.Title", "Sell Categories");
        sellConfig.addDefault("Multiplier-Menu.Size", 27);
        addDefaultProgressItem("Back-Button", "RED_STAINED_GLASS_PANE", "&#e00202ʙᴀᴄᴋ", List.of("&fClick to return"));
        addDefaultProgressItem("Next-Page", "ARROW", "&#00f986ɴᴇхᴛ", List.of("&7Click to go to the next page"));
        addDefaultProgressItem("WORKING", "YELLOW_STAINED_GLASS_PANE", "&#fce300ᴡᴏʀᴋɪɴɢ", List.of("&#fce300 %progress-bar% &f %multiplier%x %progress%%", "&7$%current-spent%/&7 $%needing-spent%"));
        addDefaultProgressItem("INCOMPLETE", "WHITE_STAINED_GLASS_PANE", "ɪɴᴄᴏᴍᴘʟᴇᴛᴇ", List.of("&f%progress-bar% &f %multiplier%x %progress%%", "&7$%current-spent%/&7 $%needing-spent%"));
        addDefaultProgressItem("COMPLETE", "LIME_STAINED_GLASS_PANE", "&#00f986ᴄᴏᴍᴘʟᴇᴛᴇ", List.of("&#00f986%progress-bar% &f %multiplier%x %progress%%", "&7$%current-spent%/&7 $%needing-spent%"));
        sellConfig.options().copyDefaults(true);
        save(sellConfig, sellFile);

        worthConfig = YamlConfiguration.loadConfiguration(worthFile);
        historyMenu = YamlConfiguration.loadConfiguration(historyMenuFile);
        categories.clear();
        File[] files = categoryDirectory.listFiles((dir, name) -> name.toLowerCase(Locale.ROOT).endsWith(".yml"));
        if (files != null) {
            java.util.Arrays.sort(files, Comparator.comparing(File::getName, String.CASE_INSENSITIVE_ORDER));
            for (File file : files) {
                String key = file.getName().substring(0, file.getName().length() - 4).toLowerCase(Locale.ROOT);
                categories.put(key, YamlConfiguration.loadConfiguration(file));
            }
        }
        ensureAllBlocksSellable();
    }

    /** Add a low default price for any block item not already covered by a configured category. */
    private void ensureAllBlocksSellable() {
        FileConfiguration blocks = categories.get("blocks");
        if (blocks == null) {
            plugin.getLogger().warning("Sell category 'blocks' is missing; could not add default block prices.");
            return;
        }
        boolean changed = false;
        for (Material material : Material.values()) {
            if (!material.isBlock() || material.isAir() || !material.isItem()) continue;
            String path = "allowed-types." + material.name() + ".price-per-unit";
            if (blocks.contains(path)) continue;
            blocks.set(path, 1.0);
            changed = true;
        }
        if (changed) {
            File blockFile = new File(categoryDirectory, "blocks.yml");
            save(blocks, blockFile);
            plugin.getLogger().info("Added default sell prices for missing block items in " + blockFile.getName() + ".");
        }
    }

    private void addDefaultProgressItem(String key, String material, String name, List<String> lore) {
        String path = "progress-items." + key;
        sellConfig.addDefault(path + ".material", material);
        sellConfig.addDefault(path + ".display-name", name);
        sellConfig.addDefault(path + ".lore", lore);
    }

    private void save(FileConfiguration config, File file) {
        try { config.save(file); }
        catch (IOException exception) { plugin.getLogger().severe("Could not save " + file.getName() + ": " + exception.getMessage()); }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String cmd = command.getName().toLowerCase(Locale.ROOT);
        if (cmd.equals("disablelore")) return toggleWorthLore(sender, args);
        if (cmd.equals("selladmin")) return onSellAdmin(sender, args);
        if (!sender.hasPermission(USE_PERMISSION)) {
            sender.sendMessage(color("&cYou don't have permission to use the sell module."));
            return true;
        }
        if (!(sender instanceof Player player)) {
            sender.sendMessage("Only players can use this command.");
            return true;
        }
        switch (cmd) {
            case "sell" -> openSell(player);
            case "sellmultipler", "sellmultiplier" -> openMultiplierCategories(player);
            case "sellhistory" -> openHistory(player, player, 0, "Newest");
            case "worth" -> openWorth(player, 0, "Highest Price", "all");
            default -> { return false; }
        }
        return true;
    }

    public boolean onSellAdmin(CommandSender sender, String[] args) {
        if (!sender.hasPermission(ADMIN_PERMISSION)) {
            sender.sendMessage(color("&cYou don't have permission to view sell histories."));
            return true;
        }
        if (args.length > 1) { sender.sendMessage(color("&e/selladmin [user]")); return true; }
        if (args.length == 0) {
            if (sender instanceof Player player) openHistory(player, player, 0, "Newest");
            else sender.sendMessage(color("&eUsage: /selladmin <user>"));
            return true;
        }
        @SuppressWarnings("deprecation")
        OfflinePlayer target = Bukkit.getOfflinePlayer(args[0]);
        if (!target.isOnline() && !target.hasPlayedBefore()) {
            sender.sendMessage(color("&cThat player has not joined this server before."));
            return true;
        }
        if (sender instanceof Player viewer) openHistory(viewer, target, 0, "Newest");
        else {
            sender.sendMessage(color("&b" + target.getName() + " &7has &f" + getHistory(target).size() + " &7recorded sale entries."));
            List<SaleEntry> entries = getHistory(target);
            for (SaleEntry entry : entries.stream().limit(10).toList()) sender.sendMessage(color("&7" + date(entry.timestamp)
                    + " &f" + entry.amount + "x " + entry.material.name() + " &a+$" + EcoManager.getInstance().format(entry.earnings)));
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (command.getName().equalsIgnoreCase("disablelore") && sender.hasPermission(ADMIN_PERMISSION) && args.length == 1) {
            return Bukkit.getOnlinePlayers().stream().map(Player::getName).filter(name -> name.toLowerCase(Locale.ROOT).startsWith(args[0].toLowerCase(Locale.ROOT))).toList();
        }
        if (!command.getName().equalsIgnoreCase("selladmin") || !sender.hasPermission(ADMIN_PERMISSION) || args.length != 1) return List.of();
        String prefix = args[0].toLowerCase(Locale.ROOT);
        return Bukkit.getOnlinePlayers().stream().map(Player::getName).filter(name -> name.toLowerCase(Locale.ROOT).startsWith(prefix)).toList();
    }

    private void openSell(Player player) {
        int size = inventorySize(sellConfig.getInt("Size", 36));
        String title = color(sellConfig.getString("Title", "Place items here to sell"));
        Inventory gui = Bukkit.createInventory(null, size, title);
        views.put(player.getUniqueId(), new ViewState(View.SELL, gui, null, 0, null, "all", null, null));
        player.openInventory(gui);
        String prompt = sellConfig.getString("messages.sell-prompt", "&ePlace items here. Close the menu to sell them.");
        if (prompt != null && !prompt.isBlank()) player.sendMessage(color(prompt));
    }

    private void openMultiplierCategories(Player player) {
        int size = inventorySize(sellConfig.getInt("Multiplier-Menu.Size", 27));
        String title = color(sellConfig.getString("Multiplier-Menu.Title", "Sell Categories"));
        Inventory gui = Bukkit.createInventory(null, size, title);
        Map<Integer, String> slots = new HashMap<>();
        for (Map.Entry<String, FileConfiguration> entry : categories.entrySet()) {
            FileConfiguration category = entry.getValue();
            int slot = validSlot(category.getInt("inventory-slot", -1), size);
            if (slot < 0) continue;
            double spent = getSpent(player.getUniqueId(), entry.getKey());
            gui.setItem(slot, categoryIcon(category, spent));
            slots.put(slot, entry.getKey());
        }
        views.put(player.getUniqueId(), new ViewState(View.MULTIPLIER_CATEGORIES, gui, null, 0, null, "all", null, slots));
        player.openInventory(gui);
    }

    private ItemStack categoryIcon(FileConfiguration category, double spent) {
        double multiplier = multiplier(category, spent);
        double percent = progressPercent(spent);
        ItemStack icon = itemFromSection(category.getConfigurationSection("categories-icon"), Material.PAPER);
        ItemMeta meta = icon.getItemMeta();
        if (meta != null) {
            String name = category.getString("categories-icon.display-name", category.getString("progress-icon.display-name", "&aCategory"));
            meta.setDisplayName(color(name));
            List<String> lore = category.getStringList("categories-icon.lore").stream().map(line -> color(placeholders(line, spent, nextPrice(spent), multiplier, percent))).toList();
            if (!lore.isEmpty()) meta.setLore(lore);
            icon.setItemMeta(meta);
        }
        return icon;
    }

    private void openProgress(Player player, String categoryKey) {
        FileConfiguration category = categories.get(categoryKey);
        if (category == null) return;
        int size = 54;
        String title = color(category.getString("progress-title", categoryKey.toUpperCase(Locale.ROOT) + " PROGRESS"));
        Inventory gui = Bukkit.createInventory(null, size, title);
        double spent = getSpent(player.getUniqueId(), categoryKey);
        double prices[] = levelPrices();
        for (int i = 0; i < Math.min(prices.length, PROGRESS_SLOTS.size()); i++) {
            double threshold = prices[i];
            String type = spent >= threshold ? "COMPLETE" : (i == completedLevels(spent) ? "WORKING" : "INCOMPLETE");
            ConfigurationSection section = sellConfig.getConfigurationSection("progress-items." + type);
            ItemStack item = itemFromSection(section, type.equals("COMPLETE") ? Material.LIME_STAINED_GLASS_PANE : Material.WHITE_STAINED_GLASS_PANE);
            double nextMultiplier = baseMultiplier(category) * (1.0 + (i + 1) * levelIncrease());
            double progress = threshold <= 0 ? 100 : Math.max(0, Math.min(100, spent / threshold * 100));
            ItemMeta meta = item.getItemMeta();
            if (meta != null) {
                meta.setDisplayName(color(placeholders(readName(section, type), spent, threshold, nextMultiplier, progress)));
                List<String> lore = section == null ? List.of() : section.getStringList("lore").stream()
                        .map(line -> color(placeholders(line, spent, threshold, nextMultiplier, progress))).toList();
                if (!lore.isEmpty()) meta.setLore(lore);
                item.setItemMeta(meta);
            }
            gui.setItem(PROGRESS_SLOTS.get(i), item);
        }
        ConfigurationSection back = sellConfig.getConfigurationSection("progress-items.Back-Button");
        gui.setItem(45, itemFromSection(back, Material.RED_STAINED_GLASS_PANE));
        Map<Integer, String> slots = Map.of(45, "back");
        views.put(player.getUniqueId(), new ViewState(View.PROGRESS, gui, categoryKey, 0, null, "all", null, slots));
        player.openInventory(gui);
    }

    private String readName(ConfigurationSection section, String fallback) {
        return section == null ? fallback : section.getString("display-name", section.getString("name", fallback));
    }

    private double[] levelPrices() {
        List<Double> values = new ArrayList<>();
        for (Object value : sellConfig.getList("level-prices", List.of())) if (value instanceof Number n && n.doubleValue() > 0) values.add(n.doubleValue());
        return values.stream().mapToDouble(Double::doubleValue).sorted().toArray();
    }

    private double levelIncrease() { return Math.max(0, sellConfig.getDouble("sell-multiplier.increase-per-level", 0.1)); }
    private boolean multiplierEnabled() { return sellConfig.getBoolean("sell-multiplier.enabled", true); }
    private int completedLevels(double spent) {
        if (!multiplierEnabled()) return 0;
        int count = 0;
        for (double threshold : levelPrices()) if (spent >= threshold) count++; else break;
        return count;
    }
    private double baseMultiplier(FileConfiguration category) { return Math.max(0, category.getDouble("base-multiplier", 1.0)); }
    private double multiplier(FileConfiguration category, double spent) {
        return baseMultiplier(category) * (1.0 + completedLevels(spent) * levelIncrease());
    }
    private double nextPrice(double spent) {
        double[] prices = levelPrices();
        int completed = completedLevels(spent);
        return completed < prices.length ? prices[completed] : (prices.length == 0 ? 0 : prices[prices.length - 1]);
    }
    private double progressPercent(double spent) {
        if (!multiplierEnabled()) return 100;
        double[] prices = levelPrices();
        int level = completedLevels(spent);
        if (level >= prices.length || prices.length == 0) return 100;
        double previous = level == 0 ? 0 : prices[level - 1];
        return Math.max(0, Math.min(100, (spent - previous) / (prices[level] - previous) * 100));
    }
    private String progressBar(double percent) {
        int filled = Math.max(0, Math.min(10, (int) Math.round(percent / 10)));
        return "&a" + "▌".repeat(filled) + "&7" + "▌".repeat(10 - filled);
    }
    private String placeholders(String text, double spent, double needing, double multiplier, double progress) {
        return text.replace("%multiplier%", NUMBER.format(multiplier)).replace("%progress%", NUMBER.format(progress))
                .replace("%progress-bar%", progressBar(progress)).replace("%current-spent%", EcoManager.getInstance().format(spent))
                .replace("%needing-spent%", EcoManager.getInstance().format(needing));
    }

    private double getSpent(UUID player, String category) {
        return progressData.getDouble("players." + player + ".categories." + category, 0);
    }

    private List<WorthEntry> worthEntries(String filter) {
        Map<Material, WorthEntry> unique = new LinkedHashMap<>();
        for (Map.Entry<String, FileConfiguration> category : categories.entrySet()) {
            if (!filter.equals("all") && !filter.equals(category.getKey())) continue;
            ConfigurationSection allowed = category.getValue().getConfigurationSection("allowed-types");
            if (allowed == null) continue;
            for (String materialName : allowed.getKeys(false)) {
                Material material = Material.matchMaterial(materialName);
                if (material == null || material.isAir()) continue;
                double price = allowed.getDouble(materialName + ".price-per-unit", 0);
                WorthEntry existing = unique.get(material);
                if (existing == null || price > existing.unitPrice) unique.put(material, new WorthEntry(material, price, category.getKey()));
            }
        }
        return unique.values().stream().sorted(Comparator.comparing(entry -> entry.material.name())).collect(Collectors.toCollection(ArrayList::new));
    }

    private void openWorth(Player player, int page, String sort, String filter) {
        int size = inventorySize(worthConfig.getInt("Size", 54));
        String title = color(worthConfig.getString("Title", "Item Prices (Page: %page%)").replace("%page%", Integer.toString(page + 1)));
        Inventory gui = Bukkit.createInventory(null, size, title);
        List<WorthEntry> entries = worthEntries(filter);
        Comparator<WorthEntry> comparator = switch (sort) {
            case "Lowest Price" -> Comparator.comparingDouble(WorthEntry::unitPrice);
            case "Name A-Z" -> Comparator.comparing(entry -> entry.material.name());
            case "Name Z-A" -> Comparator.comparing((WorthEntry entry) -> entry.material.name()).reversed();
            default -> Comparator.comparingDouble(WorthEntry::unitPrice).reversed();
        };
        entries.sort(comparator.thenComparing(entry -> entry.material.name()));
        int pageSize = 45, pages = Math.max(1, (entries.size() + pageSize - 1) / pageSize);
        page = Math.max(0, Math.min(page, pages - 1));
        for (int i = page * pageSize; i < Math.min(entries.size(), (page + 1) * pageSize); i++) {
            WorthEntry entry = entries.get(i);
            ItemStack icon = new ItemStack(entry.material);
            ItemMeta meta = icon.getItemMeta();
            String displayName = humanize(entry.material);
            meta.setDisplayName(color("&f" + displayName));
            if (!isWorthLoreDisabled(player.getUniqueId())) {
                String worthLore = worthLoreTemplate();
                meta.setLore(List.of(color(worthLore.replace("%unit_price%", EcoManager.getInstance().format(entry.unitPrice))
                        .replace("%price%", EcoManager.getInstance().format(entry.unitPrice))
                        .replace("%worth%", EcoManager.getInstance().format(entry.unitPrice))
                        .replace("%item%", humanize(entry.material)))));
            }
            icon.setItemMeta(meta);
            gui.setItem(i - page * pageSize, icon);
        }
        ConfigurationSection previous = worthConfig.getConfigurationSection("Navigation.Prev-Page");
        ConfigurationSection next = worthConfig.getConfigurationSection("Navigation.Next-Page");
        Map<Integer, String> controls = new HashMap<>();
        if (page > 0) { int slot = previous == null ? 45 : validSlot(previous.getInt("slot", 45), size); if (slot >= 0) { gui.setItem(slot, configIcon(previous)); controls.put(slot, "previous"); } }
        if (page < pages - 1) { int slot = next == null ? 53 : validSlot(next.getInt("slot", 53), size); if (slot >= 0) { gui.setItem(slot, configIcon(next)); controls.put(slot, "next"); } }
        addWorthControl(gui, "Sort", sortLore(sort), controls, "sort");
        addWorthControl(gui, "Refresh", List.of("&fClick to reload the item list."), controls, "refresh");
        addWorthControl(gui, "Filter", List.of("&fShowing: &a" + (filter.equals("all") ? "All" : filter), "&7Click to choose a category"), controls, "filter");
        views.put(player.getUniqueId(), new ViewState(View.WORTH, gui, null, page, sort, filter, null, controls));
        player.openInventory(gui);
    }

    private String worthLoreTemplate() {
        return worthConfig.getString("WorthLore", sellConfig.getString("item-worth-lore", "&fWorth: &a$%unit_price%"));
    }

    public String worthLore(Player player, Material material) {
        if (isWorthLoreDisabled(player.getUniqueId()) || !SettingsManager.preferenceEnabled(player.getUniqueId(), "worth_display", true)) return null;
        WorthEntry entry = worthEntries("all").stream().filter(value -> value.material == material).findFirst().orElse(null);
        if (entry == null) return null;
        return worthLore(player, entry.unitPrice, material);
    }

    public String worthLore(Player player, double unitPrice, Material material) {
        if (isWorthLoreDisabled(player.getUniqueId()) || !SettingsManager.preferenceEnabled(player.getUniqueId(), "worth_display", true)) return null;
        String formatted = EcoManager.getInstance().format(unitPrice);
        return color(worthLoreTemplate().replace("%unit_price%", formatted).replace("%price%", formatted)
                .replace("%worth%", formatted).replace("%item%", humanize(material)));
    }

    public boolean isWorthLoreDisabled(UUID player) {
        return worthLoreState.getBoolean("disabled-players." + player, false);
    }

    private boolean toggleWorthLore(CommandSender sender, String[] args) {
        if (!sender.hasPermission(ADMIN_PERMISSION)) { sender.sendMessage(color("&cYou don't have permission.")); return true; }
        if (args.length != 1) { sender.sendMessage(color("&eUsage: /disablelore <player>")); return true; }
        @SuppressWarnings("deprecation") OfflinePlayer target = Bukkit.getOfflinePlayer(args[0]);
        if (!target.isOnline() && !target.hasPlayedBefore()) { sender.sendMessage(color("&cThat player has not joined this server before.")); return true; }
        String path = "disabled-players." + target.getUniqueId();
        boolean disabled = !worthLoreState.getBoolean(path, false);
        worthLoreState.set(path, disabled);
        save(worthLoreState, worthLoreStateFile);
        String name = target.getName() == null ? args[0] : target.getName();
        sender.sendMessage(color("&aWorth lore " + (disabled ? "disabled" : "enabled") + " for &f" + name + "&a."));
        if (target.getPlayer() != null) target.getPlayer().sendMessage(color("&eWorth item lore has been " + (disabled ? "disabled" : "enabled") + " for you."));
        return true;
    }

    private List<String> sortLore(String sort) {
        return List.of("&a• " + (sort.equals("Highest Price") ? "Highest Price" : "&7Highest Price"),
                "&a• " + (sort.equals("Lowest Price") ? "Lowest Price" : "&7Lowest Price"),
                "&a• " + (sort.equals("Name A-Z") ? "Name A-Z" : "&7Name A-Z"),
                "&a• " + (sort.equals("Name Z-A") ? "Name Z-A" : "&7Name Z-A"));
    }

    private void addWorthControl(Inventory gui, String key, List<String> lore, Map<Integer, String> controls, String action) {
        ConfigurationSection section = worthConfig.getConfigurationSection("Items." + key);
        if (section == null) return;
        ItemStack item = configIcon(section);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) { meta.setLore(lore.stream().map(this::color).toList()); item.setItemMeta(meta); }
        int slot = validSlot(section.getInt("slot", -1), gui.getSize());
        if (slot >= 0) { gui.setItem(slot, item); controls.put(slot, action); }
    }

    private void openWorthFilter(Player player, ViewState parent) {
        Inventory gui = Bukkit.createInventory(null, 27, color("&8Choose Worth Category"));
        Map<Integer, String> slots = new HashMap<>();
        int slot = 10;
        gui.setItem(slot, named(Material.NETHER_STAR, "&aAll items", List.of("&7Show every sellable item")));
        slots.put(slot++, "all");
        for (Map.Entry<String, FileConfiguration> entry : categories.entrySet()) {
            while (slot == 17 || slot == 18) slot++;
            if (slot >= 26) break;
            ItemStack icon = itemFromSection(entry.getValue().getConfigurationSection("categories-icon"), Material.PAPER);
            gui.setItem(slot, icon); slots.put(slot++, entry.getKey());
        }
        slots.put(26, "back"); gui.setItem(26, named(Material.BARRIER, "&cBack", List.of()));
        views.put(player.getUniqueId(), new ViewState(View.WORTH_FILTER, gui, null, parent.page, parent.sort, parent.filter, null, slots));
        player.openInventory(gui);
    }

    private void openHistory(Player viewer, OfflinePlayer target, int page, String sort) {
        String name = target.getName() == null ? target.getUniqueId().toString() : target.getName();
        String title = color(historyMenu.getString("Title", "Sell History (Page %page%)").replace("%page%", Integer.toString(page + 1)));
        int size = inventorySize(historyMenu.getInt("Size", 54)); Inventory gui = Bukkit.createInventory(null, size, title);
        List<SaleEntry> entries = getHistory(target);
        Comparator<SaleEntry> comparator = switch (sort) {
            case "Highest Paid" -> Comparator.comparingDouble(SaleEntry::earnings).reversed();
            case "Most Items" -> Comparator.comparingInt(SaleEntry::amount).reversed();
            default -> Comparator.comparingLong(SaleEntry::timestamp).reversed();
        };
        entries.sort(comparator);
        int pageSize = 45, pages = Math.max(1, (entries.size() + pageSize - 1) / pageSize);
        page = Math.max(0, Math.min(page, pages - 1));
        for (int i = page * pageSize; i < Math.min(entries.size(), (page + 1) * pageSize); i++) {
            SaleEntry entry = entries.get(i); ItemStack item = new ItemStack(entry.material, Math.max(1, Math.min(64, entry.amount)));
            ItemMeta meta = item.getItemMeta();
            meta.setDisplayName(color("&f" + humanize(entry.material)));
            List<String> lore = historyMenu.getStringList("Spent-Lore").stream()
                    .map(line -> color(line.replace("%spent%", EcoManager.getInstance().format(entry.earnings)).replace("%amount%", Integer.toString(entry.amount))))
                    .collect(Collectors.toCollection(ArrayList::new));
            lore.add(color("&7Sold by: &f" + entry.playerName));
            lore.add(color("&7Category: &f" + entry.category));
            lore.add(color("&7When: &f" + date(entry.timestamp)));
            meta.setLore(lore); item.setItemMeta(meta);
            gui.setItem(i - page * pageSize, item);
        }
        ConfigurationSection previous = historyMenu.getConfigurationSection("Navigation.Prev-Page");
        ConfigurationSection next = historyMenu.getConfigurationSection("Navigation.Next-Page");
        Map<Integer, String> controls = new HashMap<>();
        if (page > 0) { int slot = previous == null ? 45 : validSlot(previous.getInt("slot", 45), size); if (slot >= 0) { gui.setItem(slot, configIcon(previous)); controls.put(slot, "previous"); } }
        if (page < pages - 1) { int slot = next == null ? 53 : validSlot(next.getInt("slot", 53), size); if (slot >= 0) { gui.setItem(slot, configIcon(next)); controls.put(slot, "next"); } }
        ConfigurationSection sortItem = historyMenu.getConfigurationSection("Items.Sort");
        if (sortItem != null) {
            ItemStack item = configIcon(sortItem); ItemMeta meta = item.getItemMeta();
            if (meta != null) { meta.setLore(historyMenu.getStringList("Items.Sort.lore").stream().map(line -> color(line.replace("%sort-type%", sort))).toList()); item.setItemMeta(meta); }
            int slot = validSlot(sortItem.getInt("slot", 49), size); if (slot >= 0) { gui.setItem(slot, item); controls.put(slot, "sort"); }
        }
        views.put(viewer.getUniqueId(), new ViewState(View.HISTORY, gui, null, page, sort, "all", target.getUniqueId(), controls, name));
        viewer.openInventory(gui);
    }

    private List<SaleEntry> getHistory(OfflinePlayer player) {
        String base = "players." + player.getUniqueId();
        ConfigurationSection entries = historyData.getConfigurationSection(base + ".entries");
        List<SaleEntry> result = new ArrayList<>();
        if (entries == null) return result;
        String name = historyData.getString(base + ".name", player.getName() == null ? "Unknown" : player.getName());
        for (String key : entries.getKeys(false)) {
            String path = base + ".entries." + key;
            Material material = Material.matchMaterial(historyData.getString(path + ".material", "PAPER"));
            if (material == null) material = Material.PAPER;
            result.add(new SaleEntry(name, material, historyData.getInt(path + ".amount", 0), historyData.getDouble(path + ".earnings", 0),
                    historyData.getLong(path + ".timestamp", 0), historyData.getString(path + ".category", "unknown")));
        }
        return result;
    }

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        ViewState state = views.get(player.getUniqueId());
        if (state == null || event.getView().getTopInventory() != state.inventory) return;
        if (state.view == View.SELL) return;
        event.setCancelled(true);
        if (event.getClickedInventory() != event.getView().getTopInventory()) return;
        String action = state.slots.get(event.getRawSlot());
        if (state.view == View.MULTIPLIER_CATEGORIES && action != null) openProgress(player, action);
        else if (state.view == View.PROGRESS && "back".equals(action)) openMultiplierCategories(player);
        else if (state.view == View.WORTH) handleWorthClick(player, state, action);
        else if (state.view == View.WORTH_FILTER && action != null) {
            if (action.equals("back")) openWorth(player, state.page, state.sort, state.filter);
            else openWorth(player, 0, state.sort, action);
        } else if (state.view == View.HISTORY && action != null) {
            OfflinePlayer target = Bukkit.getOfflinePlayer(state.targetId);
            switch (action) {
                case "previous" -> openHistory(player, target, state.page - 1, state.sort);
                case "next" -> openHistory(player, target, state.page + 1, state.sort);
                case "sort" -> openHistory(player, target, 0, nextHistorySort(state.sort));
                default -> { }
            }
        }
    }

    private void handleWorthClick(Player player, ViewState state, String action) {
        if (action == null) return;
        switch (action) {
            case "previous" -> openWorth(player, state.page - 1, state.sort, state.filter);
            case "next" -> openWorth(player, state.page + 1, state.sort, state.filter);
            case "sort" -> openWorth(player, 0, nextWorthSort(state.sort), state.filter);
            case "filter" -> openWorthFilter(player, state);
            case "refresh" -> { reloadConfigs(); openWorth(player, 0, state.sort, state.filter); }
            default -> { }
        }
    }

    private String nextWorthSort(String sort) {
        List<String> options = List.of("Highest Price", "Lowest Price", "Name A-Z", "Name Z-A");
        return options.get((options.indexOf(sort) + 1 + options.size()) % options.size());
    }
    private String nextHistorySort(String sort) {
        List<String> options = List.of("Newest", "Highest Paid", "Most Items");
        return options.get((options.indexOf(sort) + 1 + options.size()) % options.size());
    }

    @EventHandler
    public void onDrag(InventoryDragEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        ViewState state = views.get(player.getUniqueId());
        if (state != null && state.view != View.SELL && event.getView().getTopInventory() == state.inventory) event.setCancelled(true);
    }

    @EventHandler
    public void onClose(InventoryCloseEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        ViewState state = views.get(id);
        if (state == null || event.getInventory() != state.inventory) return;
        if (state.view == View.SELL && event.getPlayer() instanceof Player player) sellContents(player, event.getInventory());
        Bukkit.getScheduler().runTask(plugin, () -> { if (views.get(id) == state) views.remove(id); });
    }

    private void sellContents(Player player, Inventory inventory) {
        List<StackSale> sales = new ArrayList<>();
        Set<Integer> soldSlots = new HashSet<>();
        double total = 0;
        for (int slot = 0; slot < inventory.getSize(); slot++) {
            ItemStack stack = inventory.getItem(slot);
            if (stack == null || stack.getType().isAir()) continue;
            StackSale sale = bestSale(player, stack);
            if (sale == null) continue;
            sales.add(sale); soldSlots.add(slot); total += sale.payout;
        }
        if (sales.isEmpty() || !Double.isFinite(total) || total <= 0) {
            returnItems(player, inventory, Set.of());
            player.sendMessage(color(sellConfig.getString("messages.nothing-to-sell", "&cThere are no sellable items in the menu.")));
            return;
        }
        Economy economy = Bukkit.getServicesManager().load(Economy.class);
        if (economy == null) {
            returnItems(player, inventory, Set.of());
            player.sendMessage(color(sellConfig.getString("messages.economy-error", "&cThe economy could not process this sale.")));
            return;
        }
        EconomyResponse response = economy.depositPlayer(player, total);
        if (response == null || !response.transactionSuccess()) {
            returnItems(player, inventory, Set.of());
            player.sendMessage(color(sellConfig.getString("messages.economy-error", "&cThe economy could not process this sale.")));
            return;
        }
        for (int slot : soldSlots) inventory.setItem(slot, null);
        returnItems(player, inventory, soldSlots);
        for (StackSale sale : sales) {
            addProgress(player, sale.category, sale.baseTotal);
            addHistory(player, sale);
        }
        persistSaleData();
        StatsManager.record(player, "money-made", total);
        StatsManager.record(player, "sells-made", 1);
        String message = sellConfig.getString("messages.sold-total", "&#00f900+$%amount%");
        player.sendMessage(color(message.replace("%amount%", EcoManager.getInstance().format(total))));
    }

    /** Sells priced items directly from a container while preserving unsellable contents. */
    public boolean sellContainerContents(Player player, Inventory inventory) {
        List<StackSale> sales=new ArrayList<>();
        double total=0;
        for(int slot=0;slot<inventory.getSize();slot++){
            ItemStack stack=inventory.getItem(slot);
            if(stack==null||stack.getType().isAir())continue;
            StackSale sale=bestSale(player,stack);
            if(sale!=null){sales.add(new StackSale(sale.stack, sale.category,sale.unitPrice,sale.baseTotal,sale.payout));total+=sale.payout;}
        }
        if(sales.isEmpty()||!Double.isFinite(total)||total<=0){player.sendMessage(color(sellConfig.getString("messages.nothing-to-sell","&cThere are no sellable items in the chest.")));return false;}
        Economy economy=Bukkit.getServicesManager().load(Economy.class);
        if(economy==null){player.sendMessage(color(sellConfig.getString("messages.economy-error","&cThe economy could not process this sale.")));return false;}
        EconomyResponse response=economy.depositPlayer(player,total);
        if(response==null||!response.transactionSuccess()){player.sendMessage(color(sellConfig.getString("messages.economy-error","&cThe economy could not process this sale.")));return false;}
        for(StackSale sale:sales){
            int remaining=sale.stack.getAmount();
            for(int slot=0;slot<inventory.getSize()&&remaining>0;slot++){
                ItemStack current=inventory.getItem(slot);
                if(current==null||!current.isSimilar(sale.stack))continue;
                int removed=Math.min(remaining,current.getAmount());remaining-=removed;
                if(removed==current.getAmount())inventory.setItem(slot,null);else current.setAmount(current.getAmount()-removed);
            }
            addProgress(player,sale.category,sale.baseTotal);addHistory(player,sale);
        }
        persistSaleData();
        StatsManager.record(player, "money-made", total);
        StatsManager.record(player, "sells-made", 1);
        player.sendMessage(color(sellConfig.getString("messages.sold-total","&#00f900+$%amount%").replace("%amount%",EcoManager.getInstance().format(total))));
        return true;
    }

    private StackSale bestSale(Player player, ItemStack stack) {
        StackSale best = null;
        for (Map.Entry<String, FileConfiguration> entry : categories.entrySet()) {
            ConfigurationSection prices = entry.getValue().getConfigurationSection("allowed-types");
            if (prices == null || !prices.contains(stack.getType().name() + ".price-per-unit")) continue;
            double unitPrice = prices.getDouble(stack.getType().name() + ".price-per-unit", 0);
            if (!Double.isFinite(unitPrice) || unitPrice <= 0) continue;
            double base = unitPrice * stack.getAmount();
            double multiplier = multiplier(entry.getValue(), getSpent(player.getUniqueId(), entry.getKey()));
            double payout = base * multiplier;
            if (best == null || payout > best.payout) best = new StackSale(stack.clone(), entry.getKey(), unitPrice, base, payout);
        }
        return best;
    }

    private void addProgress(Player player, String category, double amount) {
        String base = "players." + player.getUniqueId();
        String path = base + ".categories." + category;
        progressData.set(base + ".name", player.getName());
        progressData.set(path, progressData.getDouble(path, 0) + amount);
    }

    private void addHistory(Player player, StackSale sale) {
        String base = "players." + player.getUniqueId();
        String entries = base + ".entries";
        ConfigurationSection existing = historyData.getConfigurationSection(entries);
        int index = existing == null ? 0 : existing.getKeys(false).size();
        long timestamp = System.currentTimeMillis();
        String path = entries + "." + timestamp + "-" + index;
        historyData.set(base + ".name", player.getName());
        historyData.set(path + ".material", sale.stack.getType().name());
        historyData.set(path + ".amount", sale.stack.getAmount());
        historyData.set(path + ".earnings", sale.payout);
        historyData.set(path + ".timestamp", timestamp);
        historyData.set(path + ".category", sale.category);
    }

    /** Snapshot sale data on the server thread, then perform disk writes off-thread in order. */
    private void persistSaleData() {
        String progressSnapshot = progressData.saveToString();
        String historySnapshot = historyData.saveToString();
        saleDataWriter.execute(() -> {
            writeSnapshot(progressFile, progressSnapshot);
            writeSnapshot(historyDataFile, historySnapshot);
        });
    }

    private void writeSnapshot(File file, String contents) {
        try {
            Files.writeString(file.toPath(), contents);
        } catch (IOException exception) {
            plugin.getLogger().severe("Could not save " + file.getName() + ": " + exception.getMessage());
        }
    }

    @EventHandler
    public void onPluginDisable(PluginDisableEvent event) {
        if (event.getPlugin() != plugin) return;
        saleDataWriter.shutdown();
        try {
            if (!saleDataWriter.awaitTermination(5, TimeUnit.SECONDS)) saleDataWriter.shutdownNow();
        } catch (InterruptedException exception) {
            saleDataWriter.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    private void returnItems(Player player, Inventory inventory, Set<Integer> soldSlots) {
        for (int slot = 0; slot < inventory.getSize(); slot++) {
            if (soldSlots.contains(slot)) continue;
            ItemStack stack = inventory.getItem(slot);
            if (stack == null || stack.getType().isAir()) continue;
            Map<Integer, ItemStack> overflow = player.getInventory().addItem(stack.clone());
            overflow.values().forEach(item -> player.getWorld().dropItemNaturally(player.getLocation(), item));
            inventory.setItem(slot, null);
        }
    }

    private String date(long timestamp) { return new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(new Date(timestamp)); }
    private String humanize(Material material) { return java.util.Arrays.stream(material.name().toLowerCase(Locale.ROOT).split("_")).map(word -> Character.toUpperCase(word.charAt(0)) + word.substring(1)).collect(Collectors.joining(" ")); }

    private ItemStack itemFromSection(ConfigurationSection section, Material fallback) {
        if (section == null) return new ItemStack(fallback);
        Material material = Material.matchMaterial(section.getString("material", fallback.name()));
        if (material == null || material.isAir()) material = fallback;
        int amount = Math.max(1, Math.min(material.getMaxStackSize(), section.getInt("amount", 1)));
        ItemStack item = new ItemStack(material, amount);
        ItemMeta meta = item.getItemMeta();
        String name = section.getString("display-name", section.getString("name"));
        if (name != null) meta.setDisplayName(color(name));
        List<String> lore = section.getStringList("lore").stream().map(this::color).toList();
        if (!lore.isEmpty()) meta.setLore(lore);
        for (String flag : section.getStringList("flags")) try { meta.addItemFlags(ItemFlag.valueOf(flag)); } catch (IllegalArgumentException ignored) { }
        if (section.contains("custom-model-data")) meta.setCustomModelData(section.getInt("custom-model-data"));
        item.setItemMeta(meta);
        return item;
    }

    private ItemStack configIcon(ConfigurationSection section) {
        ItemStack item = itemFromSection(section, Material.PAPER);
        if (section != null) {
            ItemMeta meta = item.getItemMeta();
            String name = section.getString("displayName", section.getString("display-name", section.getString("name")));
            if (name != null) meta.setDisplayName(color(name));
            if (section.contains("lore")) meta.setLore(section.getStringList("lore").stream().map(this::color).toList());
            item.setItemMeta(meta);
        }
        return item;
    }

    private ItemStack named(Material material, String name, List<String> lore) {
        ItemStack item = new ItemStack(material); ItemMeta meta = item.getItemMeta();
        meta.setDisplayName(color(name)); meta.setLore(lore.stream().map(this::color).toList()); item.setItemMeta(meta); return item;
    }

    private String color(String input) {
        if (input == null) return "";
        return Utils.colorize(input.replaceAll("(?i)&(?=#([a-f0-9]{6}))", ""));
    }
    private int inventorySize(int value) { int size = Math.max(9, Math.min(54, value)); return ((size + 8) / 9) * 9; }
    private int validSlot(int slot, int size) { return slot >= 0 && slot < size ? slot : -1; }

    private record WorthEntry(Material material, double unitPrice, String category) { }
    private record StackSale(ItemStack stack, String category, double unitPrice, double baseTotal, double payout) { }
    private record SaleEntry(String playerName, Material material, int amount, double earnings, long timestamp, String category) { }
    private enum View { SELL, MULTIPLIER_CATEGORIES, PROGRESS, WORTH, WORTH_FILTER, HISTORY }
    private record ViewState(View view, Inventory inventory, String category, int page, String sort, String filter,
                             UUID targetId, Map<Integer, String> slots, String targetName) {
        private ViewState(View view, Inventory inventory, String category, int page, String sort, String filter,
                          UUID targetId, Map<Integer, String> slots) {
            this(view, inventory, category, page, sort, filter, targetId, slots, null);
        }
    }
}
