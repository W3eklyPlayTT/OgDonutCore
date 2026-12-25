package com.w3eklyplaytt.managers;

import com.w3eklyplaytt.utils.Utils;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
import org.bukkit.World;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Directional;
import org.bukkit.block.Block;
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
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;

/** Configurable physical crates, virtual keys, timed keyalls and optional FancyHolograms support. */
public final class CrateManager implements Listener, CommandExecutor, TabCompleter {
    private static final String ADMIN = "donutcore.crate.admin";
    private static final int GUI_SIZE = 27;
    private final JavaPlugin plugin;
    private final File file;
    private final File keyFile;
    private final NamespacedKey keyId;
    private final Map<UUID, GuiState> menus = new HashMap<>();
    private FileConfiguration config;
    private FileConfiguration keyConfig;
    private BukkitTask keyallTask;

    public CrateManager(JavaPlugin plugin) {
        this.plugin = plugin;
        file = new File(plugin.getDataFolder(), "crates.yml");
        keyFile = new File(plugin.getDataFolder(), "crate-keys.yml");
        keyId = new NamespacedKey(plugin, "crate_key");
        load();
        loadKeys();
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        restoreCrateBlocks();
        for (String crate : crateIds()) {
            if (config.getBoolean(cratePath(crate) + ".hologram.enabled", false)) restoreHologram(crate);
            else removeFancyHologram(crate);
        }
        startKeyallClock();
        plugin.getServer().getScheduler().runTaskTimer(plugin, this::loadKeys, 1200L, 1200L);
    }

    private void load() {
        if (!file.exists()) {
            plugin.getDataFolder().mkdirs();
            config = new YamlConfiguration();
            setDefaults(config);
            addDefaultCrate(config);
            config.options().copyDefaults(true);
            try { config.save(file); }
            catch (IOException e) { throw new IllegalStateException("Could not create crates.yml", e); }
            return;
        }
        config = YamlConfiguration.loadConfiguration(file);
        setDefaults(config);
        migratePreviewTitle();
        migrateStarterRewards();
        migrateDefaultCrateBlock();
        config.options().copyDefaults(true);
        save();
    }

    private void loadKeys() {
        if (!keyFile.exists()) {
            plugin.getDataFolder().mkdirs();
            keyConfig = new YamlConfiguration();
            saveKeys();
        } else keyConfig = YamlConfiguration.loadConfiguration(keyFile);
    }

    private void saveKeys() {
        try { keyConfig.save(keyFile); }
        catch (IOException e) { plugin.getLogger().severe("Could not save crate keys: " + e.getMessage()); }
    }

    private void restoreCrateBlocks() {
        for (String id : crateIds()) {
            String path = cratePath(id) + ".block.location";
            String worldName = config.getString(path + ".world");
            World world = worldName == null ? null : Bukkit.getWorld(worldName);
            if (world == null) continue;
            Location location = new Location(world, config.getInt(path + ".x"), config.getInt(path + ".y"), config.getInt(path + ".z"));
            Material expected = material(config.getString(cratePath(id) + ".block.material"), Material.CHEST);
            Block block = location.getBlock();
            String savedData = config.getString(cratePath(id) + ".block.data");
            BlockData data = Bukkit.createBlockData(expected);
            if (savedData != null && !savedData.isBlank()) try {
                BlockData saved = Bukkit.createBlockData(savedData);
                if (saved.getMaterial() == expected) data = saved;
            } catch (IllegalArgumentException exception) {
                plugin.getLogger().warning("Invalid saved block data for crate '" + id + "'; using its configured material.");
            }
            applyConfiguredFacing(data, config.getString(cratePath(id) + ".block.facing", "PLAYER"), null);
            boolean changed = block.getType() != expected || !block.getBlockData().getAsString().equals(data.getAsString());
            if (changed) {
                block.setBlockData(data, false);
                world.save();
                plugin.getLogger().info("Restored physical crate block for '" + id + "' in " + world.getName() + ".");
            }
            String actualData = data.getAsString();
            if (!actualData.equals(savedData)) config.set(cratePath(id) + ".block.data", actualData);
        }
        save();
    }

    private void setDefaults(FileConfiguration target) {
        target.addDefault("settings.block.facing", "PLAYER");
        ConfigurationSection crates = target.getConfigurationSection("crates");
        if (crates != null) for (String id : crates.getKeys(false)) target.addDefault("crates." + id + ".block.facing", "PLAYER");
        target.addDefault("settings.gui.crates-title", "&8Crate Selection");
        target.addDefault("settings.gui.preview-title", "&8CHOOSE 1 ITEM");
        target.addDefault("settings.gui.confirmation-title", "&8CONFIRM REWARD");
        target.addDefault("settings.gui.confirmation-item-slot", 13);
        target.addDefault("settings.gui.editor-title", "&eEdit Rewards: %crate_name%");
        target.addDefault("settings.gui.filler.enabled", true);
        target.addDefault("settings.gui.filler.material", "GRAY_STAINED_GLASS_PANE");
        target.addDefault("settings.gui.filler.name", "#383838 ");
        target.addDefault("settings.gui.filler.lore", List.of());
        target.addDefault("settings.gui.cancel.material", "RED_STAINED_GLASS_PANE");
        target.addDefault("settings.gui.cancel.name", "#ff3333&lCANCEL");
        target.addDefault("settings.gui.cancel.slot", 15);
        target.addDefault("settings.gui.confirm.material", "LIME_STAINED_GLASS_PANE");
        target.addDefault("settings.gui.confirm.name", "#33ff66&lCONFIRM");
        target.addDefault("settings.gui.confirm.slot", 11);
        target.addDefault("settings.key.material", "TRIPWIRE_HOOK");
        target.addDefault("settings.key.name", "#ffcc33&l%crate_name% Key");
        target.addDefault("settings.key.lore", List.of("&7Virtual keys are stored in your account."));
        target.addDefault("settings.key.glow", true);
        target.addDefault("settings.keyall.enabled", true);
        target.addDefault("settings.keyall.crate", "common");
        target.addDefault("settings.keyall.interval-seconds", 3600L);
        target.addDefault("settings.keyall.broadcast", "#ffcc33&lKEYALL! &eEveryone online received a %crate_name% key!");
        target.addDefault("settings.keyall.next-run-millis", System.currentTimeMillis() + 3_600_000L);
        target.addDefault("settings.crate-list-lore", List.of("&7Click to preview rewards"));
    }

    private void addDefaultCrate(FileConfiguration target) {
        target.set("crates.common.name", "#55ff55&lCOMMON CRATE");
        target.set("crates.common.display.material", "BARREL");
        target.set("crates.common.display.name", "#55ff55&lCOMMON CRATE");
        target.set("crates.common.display.lore", List.of("&7Open using its physical crate block"));
        target.set("crates.common.block.material", "CHEST");
        target.set("crates.common.block.facing", "PLAYER");
        target.set("crates.common.hologram.enabled", false);
        target.set("crates.common.hologram.lines", List.of("&#55ff55&lCOMMON CRATE", "&eKeyall in %odc_keyall%"));
        target.set("crates.common.rewards", starterRewards());
    }

    private List<ItemStack> starterRewards() {
        return List.of(
                namedItem(Material.DIAMOND_HELMET, "#55ddffDiamond Helmet"),
                namedItem(Material.DIAMOND_CHESTPLATE, "#55ddffDiamond Chestplate"),
                namedItem(Material.DIAMOND_LEGGINGS, "#55ddffDiamond Leggings"),
                namedItem(Material.DIAMOND_BOOTS, "#55ddffDiamond Boots"),
                namedItem(Material.DIAMOND_SWORD, "#55ddffDiamond Sword"),
                namedItem(Material.DIAMOND_PICKAXE, "#55ddffDiamond Pickaxe"),
                namedItem(Material.DIAMOND_AXE, "#55ddffDiamond Axe")
        );
    }

    private ItemStack namedItem(Material material, String name) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        meta.setDisplayName(Utils.colorize(name));
        item.setItemMeta(meta);
        return item;
    }

    private void migrateStarterRewards() {
        List<ItemStack> current = rewards("common");
        if (current.size() == 2 && current.get(0).getType() == Material.DIAMOND && current.get(0).getAmount() == 3
                && current.get(1).getType() == Material.EMERALD && current.get(1).getAmount() == 12
                && current.get(0).hasItemMeta() && current.get(0).getItemMeta().hasDisplayName()
                && current.get(0).getItemMeta().getDisplayName().endsWith("3 Diamonds")
                && current.get(1).hasItemMeta() && current.get(1).getItemMeta().hasDisplayName()
                && current.get(1).getItemMeta().getDisplayName().endsWith("12 Emeralds")) {
            config.set("crates.common.rewards", starterRewards());
        }
    }

    private void migrateDefaultCrateBlock() {
        String path = "crates.common.block";
        if (config.getString(path + ".material", "ENDER_CHEST").equalsIgnoreCase("ENDER_CHEST")
                && !config.contains(path + ".location.world")) config.set(path + ".material", "CHEST");
    }

    private void save() {
        try { config.save(file); }
        catch (IOException e) { plugin.getLogger().severe("Could not save crates.yml: " + e.getMessage()); }
    }

    public void close() {
        if (keyallTask != null) keyallTask.cancel();
    }

    public void reload() {
        config = YamlConfiguration.loadConfiguration(file);
        setDefaults(config);
        migratePreviewTitle();
        config.options().copyDefaults(true);
        save();
        restoreCrateBlocks();
        for (String crate : crateIds()) {
            if (config.getBoolean(cratePath(crate) + ".hologram.enabled", false)) restoreHologram(crate);
            else removeFancyHologram(crate);
        }
    }

    private void migratePreviewTitle() {
        if ("&6%crate_name% &8- Confirm".equals(config.getString("settings.gui.preview-title"))) {
            config.set("settings.gui.preview-title", "&8CHOOSE 1 ITEM");
        }
    }

    public String formatKeyallTime() {
        if (!config.getBoolean("settings.keyall.enabled", true)) return "disabled";
        long seconds = Math.max(0, (config.getLong("settings.keyall.next-run-millis") - System.currentTimeMillis() + 999) / 1000);
        long hours = seconds / 3600;
        long minutes = (seconds % 3600) / 60;
        long secs = seconds % 60;
        if (hours > 0) return hours + "h " + minutes + "m";
        if (minutes > 0) return minutes + "m " + secs + "s";
        return secs + "s";
    }

    private void startKeyallClock() {
        keyallTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (!config.getBoolean("settings.keyall.enabled", true)) return;
            long next = config.getLong("settings.keyall.next-run-millis", 0);
            if (next <= 0) {
                config.set("settings.keyall.next-run-millis", System.currentTimeMillis() + intervalMillis());
                save();
                return;
            }
            if (System.currentTimeMillis() >= next) {
                String crate = config.getString("settings.keyall.crate", "common");
                keyall(crate, true);
                config.set("settings.keyall.next-run-millis", System.currentTimeMillis() + intervalMillis());
                save();
            }
        }, 20L, 20L);
    }

    private long intervalMillis() { return Math.max(60L, config.getLong("settings.keyall.interval-seconds", 3600L)) * 1000L; }

    private void keyall(String crateId, boolean automatic) {
        if (!exists(crateId)) {
            plugin.getLogger().warning("Keyall skipped: configured crate '" + crateId + "' does not exist.");
            return;
        }
        String crateName = crateName(crateId);
        for (Player player : Bukkit.getOnlinePlayers()) giveKey(player, crateId, 1);
        String message = config.getString("settings.keyall.broadcast", "&eKeyall: %crate_name% key!")
                .replace("%crate%", crateId).replace("%crate_name%", crateName);
        Bukkit.broadcastMessage(Utils.colorize(message));
        if (!automatic) Bukkit.getConsoleSender().sendMessage("Keyall issued for crate " + crateId + ".");
    }

    private boolean giveKey(OfflinePlayer player, String crateId, int amount) {
        String path = "players." + player.getUniqueId() + ".crates." + normalize(crateId);
        long previous = keyConfig.getLong(path, 0L);
        long updated = previous + Math.max(1, amount);
        if (updated < previous) return false;
        keyConfig.set(path, updated);
        String namePath = "players." + player.getUniqueId() + ".name";
        String previousName = keyConfig.getString(namePath);
        keyConfig.set(namePath, player.getName());
        try { keyConfig.save(keyFile); }
        catch (IOException e) {
            keyConfig.set(path, previous == 0 ? null : previous);
            keyConfig.set(namePath, previousName);
            plugin.getLogger().severe("Could not add virtual crate keys: " + e.getMessage());
            return false;
        }
        return true;
    }

    public long getKeyCount(OfflinePlayer player, String crateId) {
        if (player == null || crateId == null || keyConfig == null) return 0L;
        return Math.max(0L, keyConfig.getLong("players." + player.getUniqueId() + ".crates." + normalize(crateId), 0L));
    }

    private boolean removeKey(OfflinePlayer player, String crateId) {
        String path = "players." + player.getUniqueId() + ".crates." + normalize(crateId);
        long count = keyConfig.getLong(path, 0L);
        if (count <= 0) return false;
        keyConfig.set(path, count == 1 ? null : count - 1);
        try { keyConfig.save(keyFile); return true; }
        catch (IOException e) {
            keyConfig.set(path, count);
            plugin.getLogger().severe("Could not consume virtual crate key: " + e.getMessage());
            return false;
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void migratePhysicalKeys(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        Map<String, List<Integer>> migrated = new HashMap<>();
        for (int slot = 0; slot < player.getInventory().getSize(); slot++) {
            ItemStack item = player.getInventory().getItem(slot);
            if (item == null || !item.hasItemMeta()) continue;
            String id = item.getItemMeta().getPersistentDataContainer().get(keyId, PersistentDataType.STRING);
            if (id == null || !exists(id)) continue;
            migrated.computeIfAbsent(id, ignored -> new ArrayList<>()).add(slot);
        }
        boolean converted = false;
        for (Map.Entry<String, List<Integer>> entry : migrated.entrySet()) {
            int amount = entry.getValue().stream().map(player.getInventory()::getItem).filter(Objects::nonNull).mapToInt(ItemStack::getAmount).sum();
            if (!giveKey(player, entry.getKey(), amount)) continue;
            entry.getValue().forEach(slot -> player.getInventory().setItem(slot, null));
            converted = true;
        }
        if (converted) player.sendMessage(Utils.colorize("&aYour physical crate keys were converted to virtual keys."));
    }

    private void openCrateList(Player player) {
        String guiTitle = title(config.getString("settings.gui.crates-title"));
        Inventory gui = Bukkit.createInventory(null, GUI_SIZE, guiTitle);
        fill(gui);
        Map<Integer, String> crateAtSlot = new LinkedHashMap<>();
        int slot = 0;
        for (String id : crateIds()) {
            if (slot >= GUI_SIZE) break;
            gui.setItem(slot, crateIcon(id));
            crateAtSlot.put(slot, id);
            slot++;
        }
        GuiState state = new GuiState(GuiType.LIST, null, guiTitle, crateAtSlot, Map.of(), 0);
        player.openInventory(gui);
        menus.put(player.getUniqueId(), state);
    }

    private ItemStack crateIcon(String id) {
        String path = cratePath(id) + ".display";
        ItemStack item = new ItemStack(material(config.getString(path + ".material"), Material.CHEST));
        ItemMeta meta = item.getItemMeta();
        meta.setDisplayName(Utils.colorize(config.getString(path + ".name", crateName(id))
                .replace("%crate%", id).replace("%crate_name%", crateName(id))));
        meta.setLore(config.getStringList(path + ".lore").stream()
                .map(line -> Utils.colorize(line.replace("%crate%", id).replace("%crate_name%", crateName(id))))
                .collect(Collectors.toList()));
        item.setItemMeta(meta);
        return item;
    }

    private void openPreview(Player player, String id) { openPreview(player, id, 0); }

    private void openPreview(Player player, String id, int page) {
        if (!exists(id)) { player.sendMessage(Utils.colorize("&cThat crate does not exist.")); return; }
        String guiTitle = config.getString("settings.gui.preview-title", "&8CHOOSE 1 ITEM")
                .replace("%crate%", id).replace("%crate_name%", crateName(id));
        Inventory gui = Bukkit.createInventory(null, GUI_SIZE, title(guiTitle));
        fill(gui);
        List<ItemStack> rewards = rewards(id);
        if (rewards.isEmpty()) { player.sendMessage(Utils.colorize("&cThis crate has no rewards yet.")); return; }
        int pageSize = 21;
        int pageCount = (rewards.size() + pageSize - 1) / pageSize;
        page = Math.max(0, Math.min(page, pageCount - 1));
        int firstReward = page * pageSize;
        int amountOnPage = Math.min(pageSize, rewards.size() - firstReward);
        List<Integer> positions = centeredRewardSlots(amountOnPage);
        Map<Integer, Integer> rewardSlots = new LinkedHashMap<>();
        for (int i = 0; i < amountOnPage; i++) {
            int slot = positions.get(i);
            gui.setItem(slot, rewards.get(firstReward + i).clone());
            rewardSlots.put(slot, firstReward + i);
        }
        if (pageCount > 1 && page > 0) gui.setItem(18, navigationItem("&ePrevious page"));
        if (pageCount > 1 && page < pageCount - 1) gui.setItem(26, navigationItem("&eNext page"));
        GuiState state = new GuiState(GuiType.PREVIEW, id, title(guiTitle), Map.of(), rewardSlots, page);
        player.openInventory(gui);
        menus.put(player.getUniqueId(), state);
    }

    private List<Integer> centeredRewardSlots(int count) {
        List<Integer> slots = new ArrayList<>();
        if (count <= 7) {
            int start = 13 - count / 2;
            for (int i = 0; i < count; i++) slots.add(start + i);
            return slots;
        }
        for (int row = 0; row < 3; row++) {
            for (int column = 1; column <= 7; column++) slots.add(row * 9 + column);
        }
        slots.sort(Comparator.comparingInt((Integer slot) -> Math.abs(slot % 9 - 4) + Math.abs(slot / 9 - 1))
                .thenComparingInt(slot -> slot));
        return slots.subList(0, Math.min(count, slots.size()));
    }

    private ItemStack navigationItem(String name) {
        ItemStack item = new ItemStack(Material.ARROW);
        ItemMeta meta = item.getItemMeta();
        meta.setDisplayName(Utils.colorize(name));
        item.setItemMeta(meta);
        return item;
    }

    private ItemStack control(String path, Material fallback, String defaultName) {
        ItemStack item = new ItemStack(material(config.getString(path + ".material"), fallback));
        ItemMeta meta = item.getItemMeta();
        meta.setDisplayName(Utils.colorize(config.getString(path + ".name", defaultName)));
        item.setItemMeta(meta);
        return item;
    }

    private void fill(Inventory gui) {
        if (!config.getBoolean("settings.gui.filler.enabled", true)) return;
        Material filler = material(config.getString("settings.gui.filler.material"), Material.GRAY_STAINED_GLASS_PANE);
        for (int i = 0; i < gui.getSize(); i++) {
            ItemStack item = new ItemStack(filler);
            ItemMeta meta = item.getItemMeta();
            meta.setDisplayName(Utils.colorize(config.getString("settings.gui.filler.name", " ")));
            meta.setLore(config.getStringList("settings.gui.filler.lore").stream().map(Utils::colorize).toList());
            item.setItemMeta(meta);
            gui.setItem(i, item);
        }
    }

    private int configuredSlot(String path, int fallback) {
        int slot = config.getInt(path, fallback);
        return slot >= 0 && slot < GUI_SIZE ? slot : fallback;
    }

    private void openEditor(Player player, String id) {
        if (!exists(id)) { player.sendMessage(Utils.colorize("&cThat crate does not exist.")); return; }
        String guiTitle = config.getString("settings.gui.editor-title", "&eEdit Rewards: %crate_name%")
                .replace("%crate%", id).replace("%crate_name%", crateName(id));
        Inventory gui = Bukkit.createInventory(null, GUI_SIZE, title(guiTitle));
        int slot = 0;
        for (ItemStack reward : rewards(id)) {
            if (slot >= GUI_SIZE) break;
            gui.setItem(slot++, reward.clone());
        }
        GuiState state = new GuiState(GuiType.EDITOR, id, title(guiTitle), Map.of(), Map.of(), 0);
        player.openInventory(gui);
        menus.put(player.getUniqueId(), state);
        player.sendMessage(Utils.colorize("&ePlace reward items in this 3-row menu. Close it to save; item names and enchantments are preserved."));
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        GuiState state = menus.get(player.getUniqueId());
        if (state == null || state.type == GuiType.EDITOR) return;
        event.setCancelled(true);
        if (event.getClickedInventory() != event.getView().getTopInventory()) return;
        if (state.type == GuiType.LIST) {
            player.sendMessage(Utils.colorize("&eCrates can only be opened by right-clicking their physical crate block."));
            return;
        }
        if (state.type == GuiType.PREVIEW) {
            if (event.getRawSlot() == 18 && state.page > 0) {
                openPreview(player, state.crateId, state.page - 1);
                return;
            }
            if (event.getRawSlot() == 26) {
                int pageCount = (rewards(state.crateId).size() + 20) / 21;
                if (state.page < pageCount - 1) openPreview(player, state.crateId, state.page + 1);
                return;
            }
            Integer selectedReward = state.rewardSlots.get(event.getRawSlot());
            if (selectedReward != null) openConfirmation(player, state.crateId, selectedReward, state.page);
            return;
        }
        if (state.type == GuiType.CONFIRMATION) {
            if (event.getRawSlot() == configuredSlot("settings.gui.confirm.slot", 11)) confirmReward(player, state.crateId, state.selectedReward);
            else if (event.getRawSlot() == configuredSlot("settings.gui.cancel.slot", 15)) openPreview(player, state.crateId, state.page);
        }
    }

    private void openConfirmation(Player player, String id, int rewardIndex, int page) {
        List<ItemStack> rewards = rewards(id);
        if (rewardIndex < 0 || rewardIndex >= rewards.size()) { player.sendMessage(Utils.colorize("&cThat reward is no longer available.")); return; }
        if (getKeyCount(player, id) < 1) { player.sendMessage(Utils.colorize("&cYou need a %crate_name% key to open this crate.".replace("%crate_name%", crateName(id)))); return; }
        String guiTitle = config.getString("settings.gui.confirmation-title", "&8CONFIRM REWARD")
                .replace("%crate%", id).replace("%crate_name%", crateName(id));
        Inventory gui = Bukkit.createInventory(null, GUI_SIZE, title(guiTitle));
        fill(gui);
        gui.setItem(configuredSlot("settings.gui.confirmation-item-slot", 13), rewards.get(rewardIndex).clone());
        gui.setItem(configuredSlot("settings.gui.confirm.slot", 11), control("settings.gui.confirm", Material.LIME_STAINED_GLASS_PANE, "&a&lCONFIRM"));
        gui.setItem(configuredSlot("settings.gui.cancel.slot", 15), control("settings.gui.cancel", Material.RED_STAINED_GLASS_PANE, "&c&lCANCEL"));
        GuiState state = new GuiState(GuiType.CONFIRMATION, id, title(guiTitle), Map.of(), Map.of(), page, rewardIndex);
        player.openInventory(gui);
        menus.put(player.getUniqueId(), state);
    }

    private void confirmReward(Player player, String id, int rewardIndex) {
        List<ItemStack> rewards = rewards(id);
        if (rewardIndex < 0 || rewardIndex >= rewards.size()) { player.sendMessage(Utils.colorize("&cThat reward is no longer available.")); return; }
        if (!removeKey(player, id)) { player.sendMessage(Utils.colorize("&cYou need a %crate_name% key to open this crate.".replace("%crate_name%", crateName(id)))); return; }
        ItemStack reward = rewards.get(rewardIndex).clone();
        Map<Integer, ItemStack> excess = player.getInventory().addItem(reward);
        excess.values().forEach(item -> player.getWorld().dropItemNaturally(player.getLocation(), item));
        player.sendMessage(Utils.colorize("&aYou opened &e" + crateName(id) + "&a and received &e" + readableItem(reward) + "&a!"));
        player.closeInventory();
    }

    private String readableItem(ItemStack reward) {
        ItemMeta meta = reward.getItemMeta();
        return meta != null && meta.hasDisplayName() ? meta.getDisplayName() : reward.getAmount() + "x " + reward.getType().name();
    }

    @EventHandler
    public void onCrateBlock(PlayerInteractEvent event) {
        if (event.getHand() != org.bukkit.inventory.EquipmentSlot.HAND || event.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        Block block = event.getClickedBlock();
        if (block == null) return;
        for (String id : crateIds()) {
            if (!isCrateBlock(id, block.getLocation())) continue;
            event.setCancelled(true);
            openPreview(event.getPlayer(), id);
            return;
        }
    }

    @EventHandler
    public void onEditorClose(InventoryCloseEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        GuiState state = menus.get(id);
        if (state == null) return;
        if (state.type == GuiType.EDITOR && event.getView().getTitle().equals(state.inventoryTitle) && event.getPlayer() instanceof Player player) {
            List<ItemStack> rewards = new ArrayList<>();
            for (ItemStack item : event.getView().getTopInventory().getContents()) if (item != null && item.getType() != Material.AIR) rewards.add(colorizeItem(item));
            config.set(cratePath(state.crateId) + ".rewards", rewards);
            save();
            player.sendMessage(Utils.colorize("&aSaved &e" + rewards.size() + " &arewards for &e" + crateName(state.crateId) + "&a."));
        }
        Bukkit.getScheduler().runTask(plugin, () -> {
            Player player = Bukkit.getPlayer(id);
            if (player == null || player.getOpenInventory().getTitle().equals(state.inventoryTitle)) return;
            if (menus.get(id) == state) menus.remove(id);
        });
    }

    private List<ItemStack> rewards(String id) {
        List<ItemStack> result = new ArrayList<>();
        Object raw = config.get(cratePath(id) + ".rewards");
        if (raw instanceof List<?> list) for (Object value : list) if (value instanceof ItemStack item) result.add(colorizeItem(item));
        return result;
    }

    private ItemStack colorizeItem(ItemStack original) {
        ItemStack item = original.clone();
        ItemMeta meta = item.getItemMeta();
        if (meta == null) return item;
        if (meta.hasDisplayName()) meta.setDisplayName(Utils.colorize(meta.getDisplayName()));
        if (meta.hasLore()) meta.setLore(meta.getLore().stream().map(Utils::colorize).toList());
        item.setItemMeta(meta);
        return item;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) {
            sender.sendMessage(Utils.colorize("&eCrates can only be opened by right-clicking their physical crate block."));
            return true;
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        if (!List.of("create", "delete", "edit", "setblock", "setholo", "holo", "unholo", "givekey", "keyall", "reload", "list").contains(sub)) {
            sender.sendMessage(Utils.colorize("&eCrates can only be opened by right-clicking their physical crate block. Use &f/crate setblock " + args[0] + " &eif you need to assign one."));
            return true;
        }
        if (!sender.hasPermission(ADMIN)) { sender.sendMessage(Utils.colorize("&cYou don't have permission to manage crates.")); return true; }
        switch (sub) {
            case "create" -> create(sender, args);
            case "delete" -> delete(sender, args);
            case "edit" -> edit(sender, args);
            case "setblock" -> setBlock(sender, args);
            case "setholo", "holo" -> setHologram(sender, args);
            case "unholo" -> removeHologram(sender, args);
            case "givekey" -> giveKeyCommand(sender, args);
            case "keyall" -> keyallCommand(sender, args);
            case "reload" -> { reload(); sender.sendMessage(Utils.colorize("&aCrates reloaded.")); }
            case "list" -> sender.sendMessage(Utils.colorize("&bCrates: &f" + String.join(", ", crateIds())));
        }
        return true;
    }

    private void create(CommandSender sender, String[] args) {
        if (args.length < 2) { sender.sendMessage(Utils.colorize("&e/crate create <id> [display name]")); return; }
        String id = normalize(args[1]);
        if (exists(id)) { sender.sendMessage(Utils.colorize("&cThat crate already exists.")); return; }
        String name = args.length > 2 ? Utils.colorize(String.join(" ", java.util.Arrays.copyOfRange(args, 2, args.length))) : Utils.colorize("#ffcc33&l" + id.toUpperCase(Locale.ROOT));
        String path = cratePath(id);
        config.set(path + ".name", name);
        config.set(path + ".display.material", "CHEST");
        config.set(path + ".display.name", name);
        config.set(path + ".display.lore", List.of("&7Click to preview rewards"));
        config.set(path + ".block.material", "CHEST");
        config.set(path + ".block.facing", "PLAYER");
        config.set(path + ".rewards", new ArrayList<>());
        config.set(path + ".hologram.enabled", false);
        config.set(path + ".hologram.lines", List.of(name, "&eKeyall in %odc_keyall%"));
        save();
        sender.sendMessage(Utils.colorize("&aCreated crate &e" + id + "&a. Use &e/crate edit " + id + "&a to add rewards."));
    }

    private void delete(CommandSender sender, String[] args) {
        if (args.length != 2) { sender.sendMessage(Utils.colorize("&e/crate delete <id>")); return; }
        String id = normalize(args[1]);
        if (!exists(id)) { sender.sendMessage(Utils.colorize("&cThat crate doesn't exist.")); return; }
        removeFancyHologram(id);
        config.set(cratePath(id), null);
        if (config.getString("settings.keyall.crate", "").equalsIgnoreCase(id)) config.set("settings.keyall.enabled", false);
        save();
        sender.sendMessage(Utils.colorize("&aDeleted crate &e" + id + "&a."));
    }

    private void edit(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) { sender.sendMessage("Only players can edit crate rewards."); return; }
        if (args.length != 2) { player.sendMessage(Utils.colorize("&e/crate edit <id>")); return; }
        openEditor(player, normalize(args[1]));
    }

    private void setBlock(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player) || args.length != 2) { sender.sendMessage(Utils.colorize("&e/crate setblock <id> (look at a block first)")); return; }
        String id = normalize(args[1]);
        if (!exists(id)) { player.sendMessage(Utils.colorize("&cThat crate doesn't exist.")); return; }
        Block target = player.getTargetBlockExact(8);
        if (target == null) { player.sendMessage(Utils.colorize("&cLook at the block to turn into this crate.")); return; }
        Material crateMaterial = material(config.getString(cratePath(id) + ".block.material"), Material.CHEST);
        if (target.getType() != crateMaterial) target.setType(crateMaterial, false);
        BlockData blockData = target.getBlockData();
        String facing = config.getString(cratePath(id) + ".block.facing", config.getString("settings.block.facing", "PLAYER"));
        applyConfiguredFacing(blockData, facing, player.getFacing());
        target.setBlockData(blockData, false);
        target.getWorld().save();
        Location location = target.getLocation();
        String path = cratePath(id) + ".block.location.";
        config.set(path + "world", location.getWorld().getName());
        config.set(path + "x", location.getBlockX()); config.set(path + "y", location.getBlockY()); config.set(path + "z", location.getBlockZ());
        config.set(cratePath(id) + ".block.data", target.getBlockData().getAsString());
        save();
        player.sendMessage(Utils.colorize("&aSet the &e" + crateName(id) + "&a block here."));
    }

    private void applyConfiguredFacing(BlockData data, String setting, BlockFace playerFacing) {
        if (!(data instanceof Directional directional) || setting == null || setting.isBlank()) return;
        BlockFace facing;
        if (setting.equalsIgnoreCase("PLAYER")) {
            if (playerFacing == null) return;
            facing = playerFacing.getOppositeFace();
        } else {
            try { facing = BlockFace.valueOf(setting.trim().toUpperCase(Locale.ROOT)); }
            catch (IllegalArgumentException exception) {
                plugin.getLogger().warning("Invalid crate facing '" + setting + "'. Use PLAYER, NORTH, EAST, SOUTH or WEST.");
                return;
            }
        }
        if (directional.getFaces().contains(facing)) directional.setFacing(facing);
        else plugin.getLogger().warning("Crate block does not support facing '" + facing + "'.");
    }

    private void setHologram(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player) || args.length != 2) { sender.sendMessage(Utils.colorize("&e/crate setholo <id>")); return; }
        String id = normalize(args[1]);
        if (!exists(id)) { player.sendMessage(Utils.colorize("&cThat crate doesn't exist.")); return; }
        Location loc = player.getLocation().clone();
        String path = cratePath(id) + ".hologram.";
        config.set(path + "enabled", true);
        config.set(path + "world", loc.getWorld().getName());
        config.set(path + "x", loc.getX()); config.set(path + "y", loc.getY()); config.set(path + "z", loc.getZ());
        config.set(path + "yaw", loc.getYaw()); config.set(path + "pitch", loc.getPitch());
        if (config.getStringList(path + "lines").isEmpty()) config.set(path + "lines", List.of(crateName(id), "&eKeyall in %odc_keyall%"));
        save();
        if (createFancyHologram(id, loc)) player.sendMessage(Utils.colorize("&aFancyHolograms crate holo created for &e" + crateName(id) + "&a."));
        else player.sendMessage(Utils.colorize("&cInstall/enable FancyHolograms to display this holo. Its location has been saved."));
    }

    private void removeHologram(CommandSender sender, String[] args) {
        if (args.length != 2) { sender.sendMessage(Utils.colorize("&e/crate unholo <id>")); return; }
        String id = normalize(args[1]);
        if (!exists(id)) { sender.sendMessage(Utils.colorize("&cThat crate doesn't exist.")); return; }
        removeFancyHologram(id);
        config.set(cratePath(id) + ".hologram.enabled", false);
        config.set(cratePath(id) + ".hologram.world", null);
        save();
        sender.sendMessage(Utils.colorize("&aRemoved the crate hologram."));
    }

    private void giveKeyCommand(CommandSender sender, String[] args) {
        if (args.length < 3 || args.length > 4) { sender.sendMessage(Utils.colorize("&e/crate givekey <crate> <player> [amount]")); return; }
        String id = normalize(args[1]);
        @SuppressWarnings("deprecation")
        OfflinePlayer target = Bukkit.getOfflinePlayer(args[2]);
        if (!exists(id) || (!target.hasPlayedBefore() && !target.isOnline())) { sender.sendMessage(Utils.colorize("&cUnknown crate or player.")); return; }
        int amount = 1;
        if (args.length == 4) try { amount = Math.max(1, Math.min(2304, Integer.parseInt(args[3]))); }
        catch (NumberFormatException exception) { sender.sendMessage(Utils.colorize("&cAmount must be a number.")); return; }
        if (!giveKey(target, id, amount)) { sender.sendMessage(Utils.colorize("&cCould not save the virtual keys.")); return; }
        sender.sendMessage(Utils.colorize("&aAdded &e" + amount + " &avirtual " + crateName(id) + " key(s) to &e" + (target.getName() == null ? args[2] : target.getName()) + "&a."));
    }

    private void keyallCommand(CommandSender sender, String[] args) {
        if (args.length > 2) { sender.sendMessage(Utils.colorize("&e/crate keyall [crate]")); return; }
        String id = args.length == 2 ? normalize(args[1]) : config.getString("settings.keyall.crate", "common");
        if (!exists(id)) { sender.sendMessage(Utils.colorize("&cThat crate doesn't exist.")); return; }
        keyall(id, false);
    }

    private boolean createFancyHologram(String id, Location location) {
        if (!Bukkit.getPluginManager().isPluginEnabled("FancyHolograms")) return false;
        try {
            ClassLoader loader = plugin.getClass().getClassLoader();
            Class<?> apiType = Class.forName("de.oliver.fancyholograms.api.FancyHologramsPlugin", true, loader);
            Object api = apiType.getMethod("get").invoke(null);
            Object manager = apiType.getMethod("getHologramManager").invoke(api);
            String holoName = holoName(id);
            Object old = manager.getClass().getMethod("getHologram", String.class).invoke(manager, holoName);
            if (old instanceof Optional<?> optional && optional.isPresent()) invokeCompatible(manager, "removeHologram", optional.get());
            Class<?> dataType = Class.forName("de.oliver.fancyholograms.api.data.TextHologramData", true, loader);
            Constructor<?> constructor = dataType.getConstructor(String.class, Location.class);
            Object data = constructor.newInstance(holoName, location);
            List<String> lines = config.getStringList(cratePath(id) + ".hologram.lines").stream()
                    .map(line -> toMiniMessage(line.replace("%crate%", id).replace("%crate_name%", crateName(id)))).toList();
            dataType.getMethod("setText", List.class).invoke(data, lines);
            Object hologram = invokeCompatible(manager, "create", data);
            invokeCompatible(manager, "addHologram", hologram);
            invokeCompatible(manager, "saveHolograms");
            return true;
        } catch (ReflectiveOperationException | LinkageError exception) {
            plugin.getLogger().warning("Could not create FancyHolograms crate hologram '" + id + "': " + exception.getMessage());
            return false;
        }
    }

    private Object invokeCompatible(Object target, String name, Object... args) throws ReflectiveOperationException {
        for (Method method : target.getClass().getMethods()) {
            if (!method.getName().equals(name) || method.getParameterCount() != args.length) continue;
            boolean matches = true;
            for (int i = 0; i < args.length; i++) if (args[i] != null && !method.getParameterTypes()[i].isInstance(args[i])) { matches = false; break; }
            if (matches) return method.invoke(target, args);
        }
        throw new NoSuchMethodException(name);
    }

    private void restoreHologram(String id) {
        String path = cratePath(id) + ".hologram";
        if (!config.getBoolean(path + ".enabled", false)) return;
        World world = Bukkit.getWorld(config.getString(path + ".world", ""));
        if (world == null) return;
        Location location = new Location(world, config.getDouble(path + ".x"), config.getDouble(path + ".y"), config.getDouble(path + ".z"),
                (float) config.getDouble(path + ".yaw"), (float) config.getDouble(path + ".pitch"));
        if (!createFancyHologram(id, location)) plugin.getLogger().warning("Crate holo '" + id + "' is configured but FancyHolograms is unavailable.");
    }

    private void removeFancyHologram(String id) {
        if (!Bukkit.getPluginManager().isPluginEnabled("FancyHolograms")) return;
        try {
            Object api = Class.forName("de.oliver.fancyholograms.api.FancyHologramsPlugin", true, plugin.getClass().getClassLoader()).getMethod("get").invoke(null);
            Object manager = api.getClass().getMethod("getHologramManager").invoke(api);
            Object result = manager.getClass().getMethod("getHologram", String.class).invoke(manager, holoName(id));
            if (result instanceof Optional<?> optional && optional.isPresent()) {
                invokeCompatible(manager, "removeHologram", optional.get());
                invokeCompatible(manager, "saveHolograms");
            }
        } catch (ReflectiveOperationException | LinkageError exception) {
            plugin.getLogger().warning("Could not remove FancyHolograms crate hologram '" + id + "': " + exception.getMessage());
        }
    }

    public boolean isCrateBlock(Location location) {
        for (String id : crateIds()) if (isCrateBlock(id, location)) return true;
        return false;
    }

    private boolean isCrateBlock(String id, Location location) {
        String path = cratePath(id) + ".block.location";
        if (!config.contains(path + ".world")) return false;
        return location.getWorld() != null && location.getWorld().getName().equals(config.getString(path + ".world"))
                && location.getBlockX() == config.getInt(path + ".x")
                && location.getBlockY() == config.getInt(path + ".y")
                && location.getBlockZ() == config.getInt(path + ".z");
    }

    private List<String> crateIds() {
        ConfigurationSection section = config.getConfigurationSection("crates");
        if (section == null) return List.of();
        return section.getKeys(false).stream().sorted(String.CASE_INSENSITIVE_ORDER).toList();
    }
    private boolean exists(String id) { return config.isConfigurationSection(cratePath(id)); }
    private String cratePath(String id) { return "crates." + normalize(id); }
    private String crateName(String id) { return config.getString(cratePath(id) + ".name", id); }
    private String holoName(String id) { return "odc_crate_" + normalize(id).replaceAll("[^a-z0-9_-]", "_"); }
    private String normalize(String id) { return id.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_-]", "_"); }
    private String title(String value) { return Utils.colorize(value == null ? "Crates" : value); }
    private Material material(String value, Material fallback) { Material result = value == null ? null : Material.matchMaterial(value); return result == null ? fallback : result; }

    private String toMiniMessage(String text) {
        String value = text.replaceAll("(?i)&?#([a-f0-9]{6})", "<#$1>");
        Map<Character, String> colors = Map.ofEntries(
                Map.entry('0', "black"), Map.entry('1', "dark_blue"), Map.entry('2', "dark_green"), Map.entry('3', "dark_aqua"),
                Map.entry('4', "dark_red"), Map.entry('5', "dark_purple"), Map.entry('6', "gold"), Map.entry('7', "gray"),
                Map.entry('8', "dark_gray"), Map.entry('9', "blue"), Map.entry('a', "green"), Map.entry('b', "aqua"),
                Map.entry('c', "red"), Map.entry('d', "light_purple"), Map.entry('e', "yellow"), Map.entry('f', "white"));
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '&' && i + 1 < value.length()) {
                char code = Character.toLowerCase(value.charAt(i + 1));
                String tag = colors.get(code);
                if (tag != null) { out.append('<').append(tag).append('>'); i++; continue; }
                tag = switch (code) {
                    case 'l' -> "bold"; case 'o' -> "italic"; case 'n' -> "underlined";
                    case 'm' -> "strikethrough"; case 'k' -> "obfuscated"; case 'r' -> "reset"; default -> null;
                };
                if (tag != null) { out.append('<').append(tag).append('>'); i++; continue; }
            }
            out.append(c);
        }
        return out.toString();
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!sender.hasPermission(ADMIN)) {
            return args.length == 1 ? crateIds().stream()
                    .filter(v -> v.regionMatches(true, 0, args[0], 0, args[0].length())).toList() : List.of();
        }
        if (args.length == 1) {
            List<String> options = new ArrayList<>(List.of("create", "delete", "edit", "setblock", "setholo", "unholo", "givekey", "keyall", "reload", "list"));
            options.addAll(crateIds());
            return options.stream().distinct().filter(v -> v.regionMatches(true, 0, args[0], 0, args[0].length())).toList();
        }
        if (args.length == 2 && List.of("delete", "edit", "setblock", "setholo", "holo", "unholo", "givekey").contains(args[0].toLowerCase(Locale.ROOT))) {
            return crateIds().stream().filter(v -> v.regionMatches(true, 0, args[1], 0, args[1].length())).toList();
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("keyall")) {
            return crateIds().stream().filter(v -> v.regionMatches(true, 0, args[1], 0, args[1].length())).toList();
        }
        if (args.length == 3 && args[0].equalsIgnoreCase("givekey")) {
            String prefix = args[2];
            return Bukkit.getOnlinePlayers().stream().map(Player::getName).filter(v -> v.regionMatches(true, 0, prefix, 0, prefix.length())).toList();
        }
        return List.of();
    }

    private enum GuiType { LIST, PREVIEW, CONFIRMATION, EDITOR }
    private record GuiState(GuiType type, String crateId, String inventoryTitle, Map<Integer, String> crateSlots,
                            Map<Integer, Integer> rewardSlots, int page, int selectedReward) {
        private GuiState(GuiType type, String crateId, String inventoryTitle, Map<Integer, String> crateSlots,
                         Map<Integer, Integer> rewardSlots, int page) {
            this(type, crateId, inventoryTitle, crateSlots, rewardSlots, page, -1);
        }
    }
}
