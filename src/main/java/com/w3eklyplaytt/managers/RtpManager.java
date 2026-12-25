package com.w3eklyplaytt.managers;

import com.w3eklyplaytt.utils.Utils;
import org.bukkit.*;
import org.bukkit.block.Biome;
import org.bukkit.command.*;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.io.File;
import java.io.IOException;
import java.util.*;

/** Random teleport menu and selectable, persistent cuboid RTP zones. */
public final class RtpManager implements Listener, CommandExecutor, TabCompleter {
    private final JavaPlugin plugin;
    private final File configFile, guiFile;
    private YamlConfiguration config, gui;
    private final NamespacedKey wandKey;
    private final Map<UUID, Selection> selections = new HashMap<>();
    private final Map<UUID, Pending> pending = new HashMap<>();
    private final Map<UUID, Long> cooldowns = new HashMap<>();
    private final Map<String, String> menus = new HashMap<>();
    private final Random random = new Random();
    private int automaticCountdown = -1;
    private long automaticDeadlineMillis = -1L;
    private Batch activeBatch;

    public RtpManager(JavaPlugin plugin) {
        this.plugin = plugin;
        this.wandKey = new NamespacedKey(plugin, "rtp_zone_wand");
        configFile = new File(plugin.getDataFolder(), "rtp.yml");
        guiFile = new File(plugin.getDataFolder(), "Gui's/rtp.yml");
        if (!configFile.exists()) plugin.saveResource("rtp.yml", false);
        if (!guiFile.exists()) plugin.saveResource("Gui's/rtp.yml", false);
        reload();
        PluginCommand rtp = plugin.getCommand("rtp");
        if (rtp != null) { rtp.setExecutor(this); rtp.setTabCompleter(this); }
        PluginCommand zone = plugin.getCommand("rtpzone");
        if (zone != null) { zone.setExecutor(this); zone.setTabCompleter(this); }
        Bukkit.getPluginManager().registerEvents(this, plugin);
        Bukkit.getScheduler().runTaskTimer(plugin, this::tickAutomaticZone, 20L, 20L);
    }

    private void reload() {
        config = YamlConfiguration.loadConfiguration(configFile);
        // Apply the requested cooldown on existing installations as well as fresh configs.
        config.set("settings.cooldown", 10);
        saveConfig();
        gui = YamlConfiguration.loadConfiguration(guiFile);
    }

    @Override public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (command.getName().equalsIgnoreCase("rtpzone")) return zoneCommand(sender, args);
        if (!(sender instanceof Player player)) { sender.sendMessage("Players only."); return true; }
        if (args.length > 0) {
            if (args.length == 1 && List.of("overworld", "nether", "end").contains(args[0].toLowerCase(Locale.ROOT)))
                return beginTeleport(player, args[0].toLowerCase(Locale.ROOT));
            player.sendMessage(msg("usage", "&7Use &f/rtp &7or &f/rtp <overworld|nether|end>&7."));
            return true;
        }
        openMenu(player);
        return true;
    }

    private boolean zoneCommand(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) { sender.sendMessage("Players only."); return true; }
        if (!player.hasPermission("ogdonutcore.rtp.admin")) { player.sendMessage(msg("no-permission", "&cYou don't have permission.")); return true; }
        if (args.length == 1 && args[0].equalsIgnoreCase("reload")) { reload(); player.sendMessage(msg("reloaded", "&aRTP configuration reloaded.")); return true; }
        if (args.length >= 2 && args[0].equalsIgnoreCase("end")) {
            if (!args[1].equalsIgnoreCase("on") && !args[1].equalsIgnoreCase("off")) {
                player.sendMessage(msg("zone-usage", "&eUsage: /rtpzone <wand|set <name>|remove <name>|end <on|off> [reason]|reload>")); return true;
            }
            boolean enabled = args[1].equalsIgnoreCase("on");
            config.set("worlds.end.enabled", enabled);
            if (!enabled && args.length >= 3) config.set("worlds.end.disabled-reason", String.join(" ", Arrays.copyOfRange(args, 2, args.length)));
            saveConfig();
            player.sendMessage(msg(enabled ? "end-enabled" : "end-disabled-admin", enabled ? "&aThe End RTP is enabled." : "&eThe End RTP is disabled. Reason: {reason}")
                    .replace("{reason}", config.getString("worlds.end.disabled-reason", "")));
            return true;
        }
        if (args.length == 1 && args[0].equalsIgnoreCase("wand")) {
            ItemStack wand = new ItemStack(Material.GOLDEN_AXE); ItemMeta meta = wand.getItemMeta();
            meta.setDisplayName(color(config.getString("zone-wand.name", "&#00c1feRTP Zone Wand")));
            meta.setLore(config.getStringList("zone-wand.lore").stream().map(this::color).toList());
            meta.getPersistentDataContainer().set(wandKey, PersistentDataType.BYTE, (byte) 1); wand.setItemMeta(meta);
            Map<Integer, ItemStack> extra = player.getInventory().addItem(wand); for (ItemStack item : extra.values()) player.getWorld().dropItemNaturally(player.getLocation(), item);
            player.sendMessage(msg("wand-given", "&aUse the wand on two corner blocks, then run &f/rtpzone set <name>&a.")); return true;
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("set")) {
            Selection selection = selections.get(player.getUniqueId());
            if (selection == null || selection.first == null || selection.second == null) { player.sendMessage(msg("selection-required", "&cSelect both corners with the RTP wand first.")); return true; }
            if (selection.first.getWorld() != selection.second.getWorld()) { player.sendMessage(msg("selection-world-mismatch", "&cBoth selection points must be in the same world.")); return true; }
            String key = args[1].toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_-]", "");
            if (key.isBlank()) { player.sendMessage(msg("invalid-zone-name", "&cZone names may only contain letters, numbers, _ and -.")); return true; }
            Location a = selection.first, b = selection.second; String path = "zones." + key;
            config.set(path + ".world", a.getWorld().getName()); config.set(path + ".min-x", Math.min(a.getBlockX(), b.getBlockX())); config.set(path + ".max-x", Math.max(a.getBlockX(), b.getBlockX()));
            config.set(path + ".min-y", Math.min(a.getBlockY(), b.getBlockY())); config.set(path + ".max-y", Math.max(a.getBlockY(), b.getBlockY()));
            config.set(path + ".min-z", Math.min(a.getBlockZ(), b.getBlockZ())); config.set(path + ".max-z", Math.max(a.getBlockZ(), b.getBlockZ()));
            saveConfig(); player.sendMessage(msg("zone-saved", "&aRTP area saved as &f{zone}&a. Set automatic-teleport.entry-zone to this name to make it the entry zone.").replace("{zone}", key)); return true;
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("remove")) {
            config.set("zones." + args[1].toLowerCase(Locale.ROOT), null); saveConfig(); player.sendMessage(msg("zone-removed", "&aRTP zone removed.")); return true;
        }
        player.sendMessage(msg("zone-usage", "&eUsage: /rtpzone <wand|set <name>|remove <name>|end <on|off> [reason]|reload>")); return true;
    }

    private void openMenu(Player player) {
        int size = Math.max(9, Math.min(54, gui.getInt("Size", 27))); size = (size + 8) / 9 * 9;
        Inventory inventory = Bukkit.createInventory(null, size, color(gui.getString("Title", "&8Random Teleport")));
        ConfigurationSection items = gui.getConfigurationSection("items");
        if (items != null) for (String key : items.getKeys(false)) {
            ConfigurationSection itemConfig = items.getConfigurationSection(key); if (itemConfig == null) continue;
            int slot = itemConfig.getInt("slot", -1); if (slot < 0 || slot >= size) continue;
            boolean endDisabled = key.equalsIgnoreCase("end") && !config.getBoolean("worlds.end.enabled", true);
            Material material = Material.matchMaterial(endDisabled ? config.getString("worlds.end.disabled-material", "BARRIER") : itemConfig.getString("material", "GRASS_BLOCK")); if (material == null) continue;
            ItemStack item = new ItemStack(material); ItemMeta meta = item.getItemMeta();
            String displayName = endDisabled ? config.getString("worlds.end.disabled-name", "&#ff5555The End is disabled") : itemConfig.getString("name", "&f");
            meta.setDisplayName(color(displayName));
            List<String> lore = endDisabled ? config.getStringList("worlds.end.disabled-lore") : itemConfig.getStringList("lore");
            if (endDisabled && lore.isEmpty()) lore = List.of(config.getString("worlds.end.disabled-reason", "Temporarily disabled."));
            if (!lore.isEmpty()) meta.setLore(lore.stream().map(line -> color(line.replace("{reason}", config.getString("worlds.end.disabled-reason", "Temporarily disabled.")))).toList());
            item.setItemMeta(meta);
            inventory.setItem(slot, item); menus.put(menuKey(player, inventory, slot), key);
        }
        menuInventories.put(player.getUniqueId(), inventory); player.openInventory(inventory);
    }

    private final Map<UUID, Inventory> menuInventories = new HashMap<>();
    private String menuKey(Player player, Inventory inv, int slot) { return player.getUniqueId() + ":" + System.identityHashCode(inv) + ":" + slot; }

    @EventHandler public void clickMenu(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        Inventory expected = menuInventories.get(player.getUniqueId()); if (expected == null || event.getView().getTopInventory() != expected) return;
        event.setCancelled(true); if (event.getClickedInventory() != expected) return;
        String destination = menus.get(menuKey(player, expected, event.getSlot())); if (destination != null) { menus.remove(menuKey(player, expected, event.getSlot())); menuInventories.remove(player.getUniqueId()); player.closeInventory(); beginTeleport(player, destination); }
    }

    @EventHandler public void closeMenu(InventoryCloseEvent event) { if (event.getPlayer() instanceof Player p && menuInventories.get(p.getUniqueId()) == event.getInventory()) { menuInventories.remove(p.getUniqueId()); String prefix=p.getUniqueId()+":"+System.identityHashCode(event.getInventory())+":"; menus.keySet().removeIf(k->k.startsWith(prefix)); } }
    @EventHandler public void dragMenu(InventoryDragEvent event) { if (event.getWhoClicked() instanceof Player p && menuInventories.get(p.getUniqueId()) == event.getView().getTopInventory()) event.setCancelled(true); }

    @EventHandler public void wandSelect(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND || event.getClickedBlock() == null) return;
        ItemStack item = event.getItem(); if (item == null || !item.hasItemMeta() || !item.getItemMeta().getPersistentDataContainer().has(wandKey, PersistentDataType.BYTE)) return;
        if (!event.getPlayer().hasPermission("ogdonutcore.rtp.admin")) return;
        event.setCancelled(true); Selection selection = selections.computeIfAbsent(event.getPlayer().getUniqueId(), ignored -> new Selection());
        if (event.getAction() == Action.LEFT_CLICK_BLOCK) { selection.first = event.getClickedBlock().getLocation(); event.getPlayer().sendMessage(msg("selection-point-1", "&aRTP zone point 1: &f{location}").replace("{location}", position(selection.first))); }
        else if (event.getAction() == Action.RIGHT_CLICK_BLOCK) { selection.second = event.getClickedBlock().getLocation(); event.getPlayer().sendMessage(msg("selection-point-2", "&aRTP zone point 2: &f{location}").replace("{location}", position(selection.second))); }
    }

    private boolean beginTeleport(Player player, String destination) {
        Pending previous = pending.remove(player.getUniqueId()); if (previous != null) previous.task.cancel();
        if (destination.equalsIgnoreCase("end") && !config.getBoolean("worlds.end.enabled", true)) {
            player.sendMessage(msg("end-disabled", "&cThe End is disabled: {reason}").replace("{reason}", config.getString("worlds.end.disabled-reason", "Temporarily disabled.")));
            return true;
        }
        destination = switch (destination.toLowerCase(Locale.ROOT)) {
            case "overworld" -> config.getString("worlds.overworld.world", "world");
            case "nether" -> config.getString("worlds.nether.world", "world_nether");
            case "end" -> config.getString("worlds.end.world", "world_the_end");
            default -> destination;
        };
        boolean cooldownEnabled = config.getBoolean("settings.enable-cooldown", true);
        long remaining = cooldownEnabled ? cooldowns.getOrDefault(player.getUniqueId(), 0L) - System.currentTimeMillis() : 0;
        if (remaining > 0 && !player.hasPermission(config.getString("settings.cooldown-bypass-permission", "rtp.cooldown.bypass"))) { player.sendMessage(msg("cooldown-active", "&7You must wait {time} before using RTP again.").replace("{time}", secondsText((remaining + 999) / 1000))); return true; }
        Zone zone = findZone(destination); if (zone == null) { player.sendMessage(msg("destination-not-found", "&cNo RTP world or zone named &f{destination}&c is configured.").replace("{destination}", destination)); return true; }
        int warmup = config.getBoolean("settings.enable-warmup", true) ? Math.max(0, config.getInt("settings.warmup", 5)) : 0;
        Pending p = new Pending(player.getLocation().clone(), zone, warmup); pending.put(player.getUniqueId(), p);
        p.task = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (!player.isOnline()) { cancel(player, false); return; }
            if (config.getBoolean("settings.cancel-on-move", true) && !sameBlock(p.origin, player.getLocation())) { cancel(player, true); return; }
            if (p.warmup > 0) {
                String time = Integer.toString(p.warmup);
                player.sendMessage(msg("warmup-started", "&7Teleporting in {time}... Don't move!").replace("{time}", time));
                player.sendActionBar(color(config.getString("prefix", "") + config.getString("messages.warmup-started-actionbar", "&7Teleporting in {time}...").replace("{time}", time)));
                p.warmup--;
                return;
            }
            for (int i = 0; i < 5 && p.attempts < config.getInt("settings.max-attempts", 100); i++, p.attempts++) {
                Location safe = findSafe(p.zone); if (safe != null) { pending.remove(player.getUniqueId()); p.task.cancel(); player.teleport(safe); player.sendActionBar(net.kyori.adventure.text.Component.empty()); player.sendMessage(msg("teleport-success", "&7Teleported successfully!")); play(player, "sounds.teleported.sound", Sound.BLOCK_END_GATEWAY_SPAWN); cooldowns.put(player.getUniqueId(), System.currentTimeMillis() + Math.max(0, config.getInt("settings.cooldown", 300)) * 1000L); return; }
            }
            if (p.attempts >= config.getInt("settings.max-attempts", 100)) { pending.remove(player.getUniqueId()); p.task.cancel(); player.sendMessage(msg("teleport-failed", "&7Failed to find a safe location! Please try again.")); }
        }, 1L, 20L);
        return true;
    }

    private Zone findZone(String name) {
        ConfigurationSection zones = config.getConfigurationSection("zones");
        if (zones != null && zones.isConfigurationSection(name)) { ConfigurationSection s = zones.getConfigurationSection(name); World w = Bukkit.getWorld(s.getString("world", "")); if (w != null) return zone(w, s); }
        ConfigurationSection worlds = config.getConfigurationSection("regions");
        if (worlds != null) for (String worldName : worlds.getKeys(false)) if (worldName.equalsIgnoreCase(name)) { World w = Bukkit.getWorld(worldName); ConfigurationSection s = worlds.getConfigurationSection(worldName); if (w != null && s != null) return zone(w, s); }
        return null;
    }

    private void tickAutomaticZone() {
        if (activeBatch != null) return;
        if (!config.getBoolean("automatic-teleport.enabled", true)) { automaticCountdown = -1; automaticDeadlineMillis = -1L; return; }
        String entryName = config.getString("automatic-teleport.entry-zone", "rtpzone");
        ConfigurationSection entry = config.getConfigurationSection("zones." + entryName);
        if (entry == null) { automaticCountdown = -1; automaticDeadlineMillis = -1L; return; }

        List<? extends Player> inside = Bukkit.getOnlinePlayers().stream().filter(player -> within(player.getLocation(), entry)).toList();
        if (inside.isEmpty()) { automaticCountdown = -1; automaticDeadlineMillis = -1L; return; }
        if (automaticDeadlineMillis < 0) {
            automaticCountdown = Math.max(1, config.getInt("automatic-teleport.countdown-seconds", 15));
            automaticDeadlineMillis = System.currentTimeMillis() + automaticCountdown * 1000L;
        }
        long remainingMillis = Math.max(0L, automaticDeadlineMillis - System.currentTimeMillis());
        int shownSeconds = (int) ((remainingMillis + 999L) / 1000L);
        if (remainingMillis > 0L) {
            String title = config.getString("automatic-teleport.title", "&#d00000ʀᴛᴘ");
            String subtitle = config.getString("automatic-teleport.subtitle", "&#ffffffTeleporting in &#00c1fe{time}")
                    .replace("{time}", Integer.toString(shownSeconds));
            for (Player player : inside) {
                player.sendTitle(color(title), color(subtitle), 0, 22, 0);
                if (config.getBoolean("automatic-teleport.chat-countdown", true)) player.sendMessage(prefixed("automatic-teleport.messages.countdown", "&7Teleporting in {time} seconds.")
                        .replace("{time}", Integer.toString(shownSeconds)));
            }
            automaticCountdown = shownSeconds;
            return;
        }
        automaticCountdown = -1;
        automaticDeadlineMillis = -1L;
        String destinationName = config.getString("automatic-teleport.destination", "world");
        Zone destination = findZone(destinationName);
        if (destination == null) {
            for (Player player : inside) player.sendMessage(prefixed("automatic-teleport.messages.destination-missing", "&cThe RTP destination is not configured."));
            return;
        }
        List<? extends Player> currentPlayers = inside.stream().filter(Player::isOnline)
                .filter(player -> within(player.getLocation(), entry)).toList();
        if (currentPlayers.isEmpty()) return;
        Batch batch = new Batch(currentPlayers, destination);
        activeBatch = batch;
        batch.task = Bukkit.getScheduler().runTaskTimer(plugin, () -> runBatch(batch), 1L, 1L);
    }

    private void runBatch(Batch batch) {
        if (activeBatch != batch) { if (batch.task != null) batch.task.cancel(); return; }
        batch.task.cancel();
        activeBatch = null;
        List<Player> players = batch.players.stream().filter(Player::isOnline).toList();
        if (players.isEmpty()) return;

        // Resolve safe destinations before moving anyone, then issue all teleports in this tick.
        List<Location> destinations = new ArrayList<>(players.size());
        for (int i = 0; i < players.size(); i++) {
            Location safe = null;
            for (int attempt = 0; attempt < 20 && safe == null; attempt++) safe = findSafe(batch.destination);
            if (safe == null) {
                for (Player player : players) player.sendMessage(prefixed("automatic-teleport.messages.teleport-failed", "&cWe couldn't find a safe place to teleport you."));
                return;
            }
            destinations.add(safe);
        }
        for (int i = 0; i < players.size(); i++) {
            Player player = players.get(i);
            player.teleport(destinations.get(i));
            player.sendMessage(prefixed("automatic-teleport.messages.teleported", "&7You have been teleported."));
            play(player, "sounds.teleported.sound", Sound.BLOCK_END_GATEWAY_SPAWN);
            if (config.getBoolean("settings.enable-cooldown", true)) cooldowns.put(player.getUniqueId(), System.currentTimeMillis() + Math.max(0, config.getInt("settings.cooldown", 300)) * 1000L);
        }
    }

    private String prefixed(String path, String fallback) {
        return color(config.getString("prefix", "") + config.getString(path, fallback));
    }

    private static final class Batch {
        final List<Player> players;
        final Zone destination;
        int index;
        BukkitTask task;
        Batch(List<? extends Player> players, Zone destination) { this.players = new ArrayList<>(players); this.destination = destination; }
    }
    private Zone zone(World world, ConfigurationSection s) { return new Zone(world, s.getInt("min-x"), s.getInt("max-x"), s.getInt("min-y", world.getMinHeight()), s.getInt("max-y", world.getMaxHeight() - 1), s.getInt("min-z"), s.getInt("max-z")); }
    public boolean isTeleporting(Player player) { return pending.containsKey(player.getUniqueId()); }
    public boolean isRestrictedArea(Location location) {
        if (location == null || location.getWorld() == null) return false;
        String worldName = location.getWorld().getName();
        ConfigurationSection regions = config.getConfigurationSection("regions");
        if (regions != null) for (String name : regions.getKeys(false)) {
            if (name.equalsIgnoreCase(worldName) && within(location, regions.getConfigurationSection(name))) return true;
        }
        ConfigurationSection zones = config.getConfigurationSection("zones");
        if (zones != null) for (String name : zones.getKeys(false)) {
            ConfigurationSection zone = zones.getConfigurationSection(name);
            if (zone != null && zone.getString("world", "").equalsIgnoreCase(worldName) && within(location, zone)) return true;
        }
        return false;
    }
    private boolean within(Location location, ConfigurationSection bounds) {
        if (bounds == null) return false;
        int x = location.getBlockX(), y = location.getBlockY(), z = location.getBlockZ();
        return x >= bounds.getInt("min-x") && x <= bounds.getInt("max-x")
                && y >= bounds.getInt("min-y", location.getWorld().getMinHeight())
                && y <= bounds.getInt("max-y", location.getWorld().getMaxHeight() - 1)
                && z >= bounds.getInt("min-z") && z <= bounds.getInt("max-z");
    }
    private Location findSafe(Zone zone) {
        int x = random.nextInt(zone.minX, zone.maxX + 1), z = random.nextInt(zone.minZ, zone.maxZ + 1);
        int top = Math.min(zone.maxY, zone.world.getHighestBlockYAt(x, z)); int floorY = Math.min(zone.maxY, top);
        for (int y = floorY; y >= zone.minY && y > zone.world.getMinHeight(); y--) {
            Material floor = zone.world.getBlockAt(x, y, z).getType(), feet = zone.world.getBlockAt(x, y + 1, z).getType(), head = zone.world.getBlockAt(x, y + 2, z).getType();
            if (!floor.isSolid() || banned(floor) || banned(feet) || banned(head) || !feet.isAir() || !head.isAir()) continue;
            Biome biome = zone.world.getBiome(x, y, z);
            if (config.getStringList("blacklisted-biomes").stream().anyMatch(b -> b.equalsIgnoreCase(biome.name()))) continue;
            List<String> allowed = config.getStringList("allowed-blocks"); if (!allowed.isEmpty() && allowed.stream().noneMatch(b -> b.equalsIgnoreCase(floor.name()))) continue;
            return new Location(zone.world, x + .5, y + 1, z + .5);
        }
        return null;
    }
    private boolean banned(Material material) { return config.getStringList("blacklisted-blocks").stream().anyMatch(b -> b.equalsIgnoreCase(material.name())); }
    private void cancel(Player player, boolean message) { Pending old = pending.remove(player.getUniqueId()); if (old != null) { old.task.cancel(); if (message) player.sendMessage(msg("warmup-cancelled", "&cTeleportation cancelled! You moved or took damage.")); player.sendActionBar(net.kyori.adventure.text.Component.empty()); } }
    private boolean sameBlock(Location a, Location b) { return a.getWorld() == b.getWorld() && a.getBlockX() == b.getBlockX() && a.getBlockY() == b.getBlockY() && a.getBlockZ() == b.getBlockZ(); }
    @EventHandler public void moved(PlayerMoveEvent e) { Pending p = pending.get(e.getPlayer().getUniqueId()); if (p != null && config.getBoolean("settings.cancel-on-move", true) && e.getTo() != null && !sameBlock(e.getFrom(), e.getTo())) cancel(e.getPlayer(), true); }
    @EventHandler public void damaged(EntityDamageEvent e) { if (e.getEntity() instanceof Player p && pending.containsKey(p.getUniqueId()) && config.getBoolean("settings.cancel-on-damage", true)) cancel(p, true); }
    @EventHandler public void teleported(PlayerTeleportEvent e) { if (config.getBoolean("settings.cancel-on-teleport", true) && pending.containsKey(e.getPlayer().getUniqueId())) cancel(e.getPlayer(), true); }
    @EventHandler public void quit(PlayerQuitEvent e) { cancel(e.getPlayer(), false); selections.remove(e.getPlayer().getUniqueId()); }
    private void saveConfig() { try { config.save(configFile); } catch (IOException e) { plugin.getLogger().severe("Could not save rtp.yml: " + e.getMessage()); } }
    private void play(Player p, String path, Sound fallback) { if (!SettingsManager.preferenceEnabled(p.getUniqueId(), "sounds_notifications", true)) return; try { p.playSound(p.getLocation(), Sound.valueOf(config.getString(path, fallback.name())), 1f, (float) config.getDouble(path.replace("sound", "pitch"), 1)); } catch (IllegalArgumentException ignored) { p.playSound(p.getLocation(), fallback, 1f, 1f); } }
    private String msg(String key, String fallback) { return prefixed("messages." + key, fallback); }
    private String color(String text) { return Utils.colorize(text == null ? "" : text); }
    private String position(Location l) { return l.getWorld().getName() + " " + l.getBlockX() + ", " + l.getBlockY() + ", " + l.getBlockZ(); }
    private String secondsText(long seconds) { return seconds + "s"; }
    @Override public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (command.getName().equalsIgnoreCase("rtpzone")) {
            ConfigurationSection zones=config.getConfigurationSection("zones");
            if (args.length == 1) return List.of("wand", "set", "remove", "end", "reload");
            if (args.length == 2 && args[0].equalsIgnoreCase("end")) return List.of("on", "off");
            return args.length == 2 && zones != null ? zones.getKeys(false).stream().toList() : List.of();
        }
        if (args.length == 1) return List.of("overworld", "nether", "end").stream().filter(value -> value.startsWith(args[0].toLowerCase(Locale.ROOT))).toList();
        return List.of();
    }
    private record Zone(World world, int minX, int maxX, int minY, int maxY, int minZ, int maxZ) { }
    private static final class Selection { Location first, second; }
    private static final class Pending { final Location origin; final Zone zone; int warmup, attempts; BukkitTask task; Pending(Location origin, Zone zone, int warmup) { this.origin = origin; this.zone = zone; this.warmup = warmup; } }
}
