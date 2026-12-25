package com.w3eklyplaytt.managers;

import com.w3eklyplaytt.economy.EcoManager;
import com.w3eklyplaytt.utils.Utils;
import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.Bukkit;
import org.bukkit.Material;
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
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.util.*;
import java.util.stream.Collectors;

/** Configurable category and quantity purchase shop. */
public final class ShopManager implements Listener, CommandExecutor, TabCompleter {
    private final JavaPlugin plugin;
    private final File root;
    private final File categoryDir;
    private final Map<UUID, ViewState> views = new HashMap<>();
    private final Map<String, FileConfiguration> categoryCache = new HashMap<>();
    private FileConfiguration main;

    public ShopManager(JavaPlugin plugin) {
        this.plugin = plugin;
        root = new File(plugin.getDataFolder(), "shop.yml");
        categoryDir = new File(plugin.getDataFolder(), "shop");
        ensureDefaults();
        reload();
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
    }

    private void ensureDefaults() {
        if (!root.exists()) {
            FileConfiguration c = new YamlConfiguration();
            c.set("Price-Lore", List.of("&fBuy price: &a$%price%"));
            c.set("purchase-inventory.buttons.minus-64", button("&#e00202 -64", "RED_STAINED_GLASS_PANE", 9));
            c.set("purchase-inventory.buttons.minus-16", button("&#e00202 -16", "RED_STAINED_GLASS_PANE", 10));
            c.set("purchase-inventory.buttons.minus-1", button("&#e00202 -1", "RED_STAINED_GLASS_PANE", 11));
            c.set("purchase-inventory.buttons.plus-1", button("&#02de4f +1", "LIME_STAINED_GLASS_PANE", 15));
            c.set("purchase-inventory.buttons.plus-16", button("&#02de4f +16", "LIME_STAINED_GLASS_PANE", 16));
            c.set("purchase-inventory.buttons.plus-64", button("&#02de4f +64", "LIME_STAINED_GLASS_PANE", 17));
            c.set("main-inventory.Title", "sʜᴏᴘ"); c.set("main-inventory.Size", 27);
            c.set("main-inventory.items.back-page", namedButton("&#e00202 ʙᴀᴄᴋ", "RED_STAINED_GLASS_PANE", 18, "&fClick to return"));
            c.set("main-inventory.items.decline", namedButton("&#e00202 ᴄᴀɴᴄᴇʟ", "RED_STAINED_GLASS_PANE", 21, "&fClick to cancel"));
            c.set("main-inventory.items.accept", namedButton("&#02de4f ᴄᴏɴғɪʀᴍ", "LIME_STAINED_GLASS_PANE", 23, "&fClick to buy"));
            c.set("main-inventory.categories.end-shop", category("&aᴇɴᴅ", "END_STONE", 11, "&fClick to view the end shop", "end-shop.yml"));
            c.set("main-inventory.categories.nether", category("&aɴᴇᴛʜᴇʀ", "NETHERRACK", 12, "&fClick to view the nether shop", "nether-shop.yml"));
            c.set("main-inventory.categories.gear", category("&aɢᴇᴀʀ", "TOTEM_OF_UNDYING", 13, "&fClick to view the gear shop", "gear-shop.yml"));
            c.set("main-inventory.categories.food", category("&aғᴏᴏᴅ", "COOKED_BEEF", 14, "&fClick to view the food shop", "food-shop.yml"));
            c.set("main-inventory.categories.shard", shardShopCategory());
            save(c, root);
        }
        FileConfiguration currentMain = YamlConfiguration.loadConfiguration(root);
        ConfigurationSection shardCategory = currentMain.getConfigurationSection("main-inventory.categories.shard");
        if (shardCategory == null) currentMain.set("main-inventory.categories.shard", shardShopCategory());
        else {
            shardCategory.set("displayName", "&dSʜᴀʀᴅ");
            shardCategory.set("material", "AMETHYST_SHARD");
            shardCategory.set("slot", 15);
            shardCategory.set("lore", List.of("&fClick to open the shard shop"));
            shardCategory.set("category", null);
            shardCategory.set("commands", null);
            shardCategory.set("player-commands", List.of("shard shop"));
        }
        save(currentMain, root);
        categoryDir.mkdirs();
        createCategory("end-shop.yml", "&8sʜᴏᴘ - ᴇɴᴅ", new String[][]{
                {"ender-chest","9","Ender Chest","ENDER_CHEST","2500","1","64"},{"ender-pearl","10","Ender Pearl","ENDER_PEARL","75","1","16"},{"end-stone","11","End Stone","END_STONE","32","16","64"},{"dragon-breath","12","Dragon's Breath","DRAGON_BREATH","32","1","64"},{"end-rod","13","End Rod","END_ROD","100","1","64"},{"chorus-fruit","14","Chorus Fruit","CHORUS_FRUIT","10","1","64"},{"popped-chorus-fruit","15","Popped Chorus Fruit","POPPED_CHORUS_FRUIT","15","1","64"},{"shulker-shell","16","Shulker Shell","SHULKER_SHELL","350","1","64"},{"shulker-box","17","Shulker Box","SHULKER_BOX","800","1","1"}
        });
        createCategory("food-shop.yml", "&8sʜᴏᴘ - ғᴏᴏᴅ", new String[][]{
                {"potato","9","Potato","POTATO","25","1","64"},{"sweet-berries","10","Sweet Berries","SWEET_BERRIES","15","1","64"},{"melon-slice","11","Melon Slice","MELON_SLICE","10","1","64"},{"carrot","12","Carrot","CARROT","25","1","64"},{"apple","13","Apple","APPLE","25","1","64"},{"cooked-chicken","14","Cooked Chicken","COOKED_CHICKEN","30","1","64"},{"steak","15","Steak","COOKED_BEEF","35","1","64"},{"golden-carrot","16","Golden Carrot","GOLDEN_CARROT","50","1","64"},{"golden-apple","17","Golden Apple","GOLDEN_APPLE","250","1","64"}
        });
        createCategory("gear-shop.yml", "&8sʜᴏᴘ - ɢᴇᴀʀ", new String[][]{
                {"obsidian","9","Obsidian","OBSIDIAN","100","1","64"},{"end-crystal","10","End Crystal","END_CRYSTAL","350","1","64"},{"respawn-anchor","11","Respawn Anchor","RESPAWN_ANCHOR","1000","1","64"},{"glowstone","12","Glowstone","GLOWSTONE","100","1","64"},{"totem","13","Totem of Undying","TOTEM_OF_UNDYING","1250","1","1"},{"ender-pearl","14","Ender Pearl","ENDER_PEARL","75","1","16"},{"golden-apple","15","Golden Apple","GOLDEN_APPLE","250","1","64"},{"experience-bottle","16","Bottle o' Enchanting","EXPERIENCE_BOTTLE","100","1","64"},{"arrow","17","Arrow","ARROW","500","1","64"}
        });
        createCategory("nether-shop.yml", "&8sʜᴏᴘ - ɴᴇᴛʜᴇʀ", new String[][]{
                {"blaze-rod","9","Blaze Rod","BLAZE_ROD","150","1","64"},{"glowstone-dust","10","Glowstone Dust","GLOWSTONE_DUST","15","1","64"},{"magma-cream","11","Magma Cream","MAGMA_CREAM","15","1","64"},{"ghast-tear","12","Ghast Tear","GHAST_TEAR","350","1","64"},{"nether-quartz","13","Nether Quartz","QUARTZ","15","1","64"},{"soul-sand","14","Soul Sand","SOUL_SAND","15","1","64"},{"magma-block","15","Magma Block","MAGMA_BLOCK","35","1","64"},{"crying-obsidian","16","Crying Obsidian","CRYING_OBSIDIAN","150","1","64"}
        });
        createShardCategory();
    }

    private Map<String, Object> button(String name, String material, int slot) { return Map.of("name", name, "material", material, "slot", slot); }
    private Map<String, Object> namedButton(String name, String material, int slot, String lore) { return Map.of("name", name, "material", material, "slot", slot, "lore", List.of(lore)); }
    private Map<String, Object> category(String name, String material, int slot, String lore, String file) {
        Map<String, Object> value = new LinkedHashMap<>(); value.put("displayName", name); value.put("material", material); value.put("slot", slot);
        value.put("lore", List.of(lore)); if (file != null) value.put("category", file); return value;
    }

    private Map<String, Object> shardShopCategory() {
        Map<String, Object> value = category("&dSʜᴀʀᴅ", "AMETHYST_SHARD", 15, "&fClick to open the shard shop", null);
        value.put("player-commands", List.of("shard shop"));
        return value;
    }

    private void createCategory(String fileName, String title, String[][] entries) {
        File file = new File(categoryDir, fileName);
        if (file.exists()) return;
        FileConfiguration c = new YamlConfiguration(); c.set("Title", title); c.set("Size", 27);
        c.set("items.back-page", namedButton("&#e00202 ʙᴀᴄᴋ", "RED_STAINED_GLASS_PANE", 18, "&fClick to return"));
        for (String[] entry : entries) {
            Map<String, Object> item = new LinkedHashMap<>(); item.put("slot", Integer.parseInt(entry[1]));
            item.put("purchase-inventory-title", "ʙᴜʏɪɴɢ " + entry[2].toUpperCase(Locale.ROOT)); item.put("displayName", "&f" + entry[2]);
            item.put("material", entry[3]); item.put("price", Double.parseDouble(entry[4])); item.put("amount", Integer.parseInt(entry[5])); item.put("max-stack", Integer.parseInt(entry[6]));
            c.set("items." + entry[0], item);
        }
        save(c, file);
    }

    private void createShardCategory() {
        File file = new File(categoryDir, "shard-shop.yml");
        FileConfiguration c = file.exists() ? YamlConfiguration.loadConfiguration(file) : new YamlConfiguration();
        if (!file.exists()) { c.set("Title", "&8sʜᴏᴘ - sʜᴀʀᴅs"); c.set("Size", 27); }
        if (!c.contains("items.back-page")) c.set("items.back-page", namedButton("&#e00202 ʙᴀᴄᴋ", "RED_STAINED_GLASS_PANE", 18, "&fClick to return"));
        ConfigurationSection items = c.getConfigurationSection("items");
        if (items == null || items.getKeys(false).stream().allMatch(key -> key.equalsIgnoreCase("back-page"))) {
            addShardOffer(c, "shard-small", 11, "Shard Pack", 100, 1);
            addShardOffer(c, "shard-medium", 13, "Shard Pack", 500, 5);
            addShardOffer(c, "shard-large", 15, "Shard Pack", 1000, 10);
        }
        save(c, file);
    }

    private void addShardOffer(FileConfiguration config, String key, int slot, String name, double price, int amount) {
        String path = "items." + key;
        if (config.contains(path)) return;
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("slot", slot); item.put("purchase-inventory-title", "&8Buying Shards");
        item.put("displayName", "&d" + name); item.put("material", "AMETHYST_SHARD");
        item.put("price", price); item.put("amount", amount); item.put("max-stack", 64);
        item.put("commands", List.of());
        config.set(path, item);
    }

    private void save(FileConfiguration c, File file) {
        try { c.save(file); } catch (IOException e) { throw new IllegalStateException("Could not create shop file " + file, e); }
    }

    private void reload() { ensureDefaults(); main = YamlConfiguration.loadConfiguration(root); categoryCache.clear(); }

    @Override public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length > 0 && args[0].equalsIgnoreCase("reload")) {
            if (!sender.hasPermission("donutcore.shop.admin")) { sender.sendMessage(color("&cYou don't have permission.")); return true; }
            reload(); sender.sendMessage(color("&aShop configuration reloaded.")); return true;
        }
        if (!(sender instanceof Player player)) { sender.sendMessage("Only players can open the shop."); return true; }
        openMain(player); return true;
    }

    private void openMain(Player player) {
        String path = "main-inventory"; int size = inventorySize(main.getInt(path + ".Size", 27));
        String title = color(main.getString(path + ".Title", "sʜᴏᴘ")); Inventory gui = Bukkit.createInventory(null, size, title);
        Map<Integer, String> targets = new HashMap<>();
        ConfigurationSection categories = main.getConfigurationSection(path + ".categories");
        if (categories != null) for (String key : categories.getKeys(false)) {
            ConfigurationSection cat = categories.getConfigurationSection(key); if (cat == null) continue;
            int slot = validSlot(cat.getInt("slot", -1), size); if (slot < 0) continue;
            gui.setItem(slot, configuredItem(cat, "displayName", "name", 1, null));
            targets.put(slot, key);
        }
        views.put(player.getUniqueId(), new ViewState(View.MAIN, title, null, null, 0, size, targets, gui)); player.openInventory(gui);
    }

    private void openCategory(Player player, String key, String fileName) {
        File file = new File(categoryDir, fileName);
        if (!file.getParentFile().equals(categoryDir) || !file.exists()) { player.sendMessage(color("&cShop category file missing: " + fileName)); return; }
        FileConfiguration category = YamlConfiguration.loadConfiguration(file);
        int size = inventorySize(category.getInt("Size", 27)); String title = color(category.getString("Title", "&8Shop"));
        Inventory gui = Bukkit.createInventory(null, size, title); Map<Integer, String> targets = new HashMap<>();
        ConfigurationSection items = category.getConfigurationSection("items");
        if (items != null) for (String itemKey : items.getKeys(false)) {
            ConfigurationSection item = items.getConfigurationSection(itemKey); if (item == null) continue;
            int slot = validSlot(item.getInt("slot", -1), size); if (slot < 0) continue;
            ItemStack icon = configuredItem(item, "displayName", "name", item.getInt("amount", 1), null);
            if (!itemKey.equalsIgnoreCase("back-page") && item.contains("price")) {
                ItemMeta meta = icon.getItemMeta(); List<String> lore = meta.hasLore() ? new ArrayList<>(meta.getLore()) : new ArrayList<>();
                for (String line : main.getStringList("Price-Lore")) lore.add(color(line.replace("%price%", EcoManager.getInstance().format(item.getDouble("price")))));
                meta.setLore(lore); icon.setItemMeta(meta);
            }
            gui.setItem(slot, icon); targets.put(slot, itemKey);
        }
        views.put(player.getUniqueId(), new ViewState(View.CATEGORY, title, key, fileName, 0, size, targets, gui)); player.openInventory(gui);
    }

    private void openPurchase(Player player, ViewState from, String itemKey, int quantity) {
        FileConfiguration category = loadCategory(from.fileName); ConfigurationSection item = category == null ? null : category.getConfigurationSection("items." + itemKey);
        if (item == null || !item.contains("price")) { player.sendMessage(color("&cThat item is not purchasable.")); return; }
        String title = color(item.getString("purchase-inventory-title", "&8Purchase")); Inventory gui = Bukkit.createInventory(null, 27, title);
        int max = maxPurchaseAmount(item);
        int amount = Math.max(1, Math.min(quantity, max));
        ItemStack display = configuredItem(item, "displayName", "name", amount, null);
        ItemMeta dm = display.getItemMeta(); List<String> lore = dm.hasLore() ? new ArrayList<>(dm.getLore()) : new ArrayList<>();
        lore.add(color("&7Quantity: &f" + amount)); lore.add(color("&7Total: &a$" + EcoManager.getInstance().format(item.getDouble("price") * amount))); dm.setLore(lore); display.setItemMeta(dm);
        gui.setItem(13, display);
        if (max > 1) {
            ConfigurationSection buttons = main.getConfigurationSection("purchase-inventory.buttons");
            if (buttons != null) for (String button : buttons.getKeys(false)) {
                ConfigurationSection b = buttons.getConfigurationSection(button); if (b == null) continue;
                int slot = validSlot(b.getInt("slot", -1), 27);
                int paneAmount = Math.max(1, Math.min(64, parseDelta(button)));
                if (slot >= 0) gui.setItem(slot, configuredItem(b, "name", "name", paneAmount, null));
            }
        }
        ConfigurationSection controls = main.getConfigurationSection("main-inventory.items");
        if (controls != null) for (String control : List.of("decline", "accept")) {
            ConfigurationSection b = controls.getConfigurationSection(control); if (b == null) continue;
            int slot = validSlot(b.getInt("slot", -1), 27); if (slot >= 0) gui.setItem(slot, configuredItem(b, "name", "name", 1, null));
        }
        views.put(player.getUniqueId(), new ViewState(View.PURCHASE, title, from.categoryKey, from.fileName, amount, 27, Map.of(item.getInt("slot", -1), itemKey), gui));
        player.openInventory(gui);
    }

    @EventHandler public void onClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        ViewState state = views.get(player.getUniqueId()); if (state == null || event.getView().getTopInventory() != state.inventory) return;
        event.setCancelled(true); if (event.getClickedInventory() != event.getView().getTopInventory()) return;
        int slot = event.getRawSlot();
        if (state.view == View.MAIN) {
            String key = state.slots.get(slot); if (key == null) return;
            ConfigurationSection cat = main.getConfigurationSection("main-inventory.categories." + key); if (cat == null) return;
            if (cat.contains("category")) openCategory(player, key, cat.getString("category"));
            else {
                runCommands(player, cat.getStringList("commands"), 1, 0, cat.getString("displayName", key));
                for (String playerCommand : cat.getStringList("player-commands")) {
                    String forwarded = playerCommand.replace("%player%", player.getName()).trim();
                    if (!forwarded.isBlank()) player.performCommand(forwarded.startsWith("/") ? forwarded.substring(1) : forwarded);
                }
            }
            return;
        }
        if (state.view == View.CATEGORY) {
            String key = state.slots.get(slot); if (key == null) return;
            if (key.equalsIgnoreCase("back-page")) { openMain(player); return; }
            FileConfiguration category = loadCategory(state.fileName); ConfigurationSection item = category == null ? null : category.getConfigurationSection("items." + key);
            if (item != null) openPurchase(player, state, key, item.getInt("amount", 1));
            return;
        }
        if (state.view == View.PURCHASE) {
            int amount = state.quantity;
            FileConfiguration cfg = loadCategory(state.fileName);
            ConfigurationSection item = cfg == null ? null : cfg.getConfigurationSection("items." + primaryKey(state));
            if (item == null) return;
            ConfigurationSection buttons = main.getConfigurationSection("purchase-inventory.buttons");
            if (maxPurchaseAmount(item) > 1 && buttons != null) for (String button : buttons.getKeys(false)) {
                ConfigurationSection b = buttons.getConfigurationSection(button); if (b == null || b.getInt("slot", -1) != slot) continue;
                int delta = button.startsWith("minus-") ? -parseDelta(button) : parseDelta(button);
                int max = maxPurchaseAmount(item); openPurchase(player, state, primaryKey(state), Math.max(1, Math.min(max, amount + delta))); return;
            }
            ConfigurationSection controls = main.getConfigurationSection("main-inventory.items");
            if (controls != null && controls.getInt("decline.slot", -1) == slot) { openCategory(player, state.categoryKey, state.fileName); return; }
            if (controls != null && controls.getInt("accept.slot", -1) == slot) purchase(player, state);
        }
    }

    @EventHandler public void onDrag(InventoryDragEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        ViewState state = views.get(player.getUniqueId());
        if (state != null && event.getView().getTopInventory() == state.inventory) event.setCancelled(true);
    }

    private String primaryKey(ViewState state) { return state.slots.values().stream().findFirst().orElse(""); }

    private void purchase(Player player, ViewState state) {
        String key = primaryKey(state); FileConfiguration category = loadCategory(state.fileName);
        ConfigurationSection item = category == null ? null : category.getConfigurationSection("items." + key);
        if (item == null) return;
        double total = item.getDouble("price") * state.quantity;
        Economy economy = Bukkit.getServicesManager().load(Economy.class);
        if (economy == null) {
            player.sendMessage(color("&cThe server economy is unavailable."));
            return;
        }
        if (!Double.isFinite(total) || total < 0) {
            player.sendMessage(color(main.getString("messages.not-enough-balance", "&cYou don't have enough money."))); return;
        }
        EconomyResponse withdrawal = economy.withdrawPlayer(player, total);
        if (withdrawal == null || !withdrawal.transactionSuccess()) {
            player.sendMessage(color(main.getString("messages.not-enough-balance", "&cYou don't have enough money."))); return;
        }
        List<String> commands = item.getStringList("commands");
        if (!commands.isEmpty()) {
            runCommands(player, commands, state.quantity, total, item.getString("displayName", key));
        } else {
            // Shop display names belong to the menu icon; adding them to the reward prevents
            // ordinary items of the same material (for example existing pearls) from stacking.
            Material rewardMaterial = material(item.getString("material"));
            if (rewardMaterial == null || rewardMaterial.isAir()) rewardMaterial = Material.BARRIER;
            ItemStack reward = new ItemStack(rewardMaterial, Math.max(1, Math.min(state.quantity, rewardMaterial.getMaxStackSize())));
            if (!canFit(player, reward)) {
                economy.depositPlayer(player, total);
                player.sendMessage(color(main.getString("messages.not-enough-space", "&cYou do not have enough space in your inventory."))); return;
            }
            player.getInventory().addItem(reward);
        }
        player.sendMessage(color(main.getString("messages.buying", "&aYou bought %amount% %item-name%")
                .replace("%amount%", Integer.toString(state.quantity)).replace("%item-name%", item.getString("displayName", key))));
        StatsManager.record(player, "money-spent", total);
    }

    private boolean canFit(Player player, ItemStack reward) {
        int remaining = reward.getAmount();
        int max = reward.getMaxStackSize();
        for (ItemStack existing : player.getInventory().getStorageContents()) {
            if (existing == null || existing.getType() == Material.AIR) remaining -= max;
            else if (existing.isSimilar(reward)) remaining -= Math.max(0, Math.min(max, existing.getMaxStackSize()) - existing.getAmount());
            if (remaining <= 0) return true;
        }
        return remaining <= 0;
    }

    private void runCommands(Player player, List<String> commands, int amount, double price, String name) {
        for (String command : commands) Bukkit.dispatchCommand(Bukkit.getConsoleSender(), command.replace("%player%", player.getName())
                .replace("%uuid%", player.getUniqueId().toString()).replace("%amount%", Integer.toString(amount))
                .replace("%price%", EcoManager.getInstance().format(price)).replace("%item-name%", name));
    }

    private int parseDelta(String key) { try { return Integer.parseInt(key.substring(key.indexOf('-') + 1)); } catch (RuntimeException ignored) { return 1; } }

    private int maxPurchaseAmount(ConfigurationSection item) {
        Material material = material(item.getString("material"));
        int naturalMax = material == null ? 64 : material.getMaxStackSize();
        return Math.max(1, Math.min(naturalMax, item.getInt("max-stack", naturalMax)));
    }

    private ItemStack configuredItem(ConfigurationSection section, String displayKey, String fallbackNameKey, int amount, String loreExtra) {
        Material material = material(section.getString("material"));
        if (material == null || material.isAir()) material = Material.BARRIER;
        ItemStack stack = new ItemStack(material, Math.max(1, Math.min(amount, material.getMaxStackSize())));
        ItemMeta meta = stack.getItemMeta();
        String name = section.getString(displayKey, section.getString(fallbackNameKey));
        if (name != null) meta.setDisplayName(color(name));
        List<String> lore = section.getStringList("lore").stream().map(this::color).collect(Collectors.toCollection(ArrayList::new));
        if (loreExtra != null) lore.add(color(loreExtra)); if (!lore.isEmpty()) meta.setLore(lore);
        stack.setItemMeta(meta); return stack;
    }

    private String color(String text) { return Utils.colorize(text == null ? "" : text.replaceAll("(?i)&(?=#([a-f0-9]{6}))", "")); }
    private Material material(String raw) { return raw == null ? null : Material.matchMaterial(raw); }
    private int inventorySize(int requested) { int size = Math.max(9, Math.min(54, requested)); return ((size + 8) / 9) * 9; }
    private int validSlot(int slot, int size) { return slot >= 0 && slot < size ? slot : -1; }
    private FileConfiguration loadCategory(String fileName) {
        if (fileName == null) return null; File file = new File(categoryDir, fileName);
        if (!file.getParentFile().equals(categoryDir) || !file.exists()) return null;
        return categoryCache.computeIfAbsent(fileName, ignored -> YamlConfiguration.loadConfiguration(file));
    }

    @EventHandler public void onClose(InventoryCloseEvent event) {
        ViewState state = views.get(event.getPlayer().getUniqueId());
        if (state != null && event.getInventory() == state.inventory) Bukkit.getScheduler().runTask(plugin, () -> {
            ViewState current = views.get(event.getPlayer().getUniqueId()); if (current == state) views.remove(event.getPlayer().getUniqueId());
        });
    }

    @Override public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        return args.length == 1 && sender.hasPermission("donutcore.shop.admin") ? List.of("reload") : List.of();
    }

    private enum View { MAIN, CATEGORY, PURCHASE }
    private record ViewState(View view, String title, String categoryKey, String fileName, int quantity, int size,
                             Map<Integer, String> slots, Inventory inventory) { }
}
