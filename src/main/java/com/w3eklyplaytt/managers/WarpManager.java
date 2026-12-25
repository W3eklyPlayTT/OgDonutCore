package com.w3eklyplaytt.managers;

import com.w3eklyplaytt.utils.Utils;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.World;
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
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.util.*;
import java.util.regex.Pattern;

/** Named warp storage, admin commands and cancellable player teleport countdowns. */
public final class WarpManager implements Listener, CommandExecutor, TabCompleter {
    private static final String ADMIN_PERMISSION = "ogdonutcore.warp.admin";
    private static final Pattern VALID_NAME = Pattern.compile("[A-Za-z0-9_-]{1,32}");
    private final JavaPlugin plugin;
    private final File configFile, warpFile;
    private FileConfiguration config, warps;
    private final Map<UUID, Pending> pending = new HashMap<>();

    public WarpManager(JavaPlugin plugin) {
        this.plugin = plugin;
        configFile = new File(plugin.getDataFolder(), "warp-config.yml");
        warpFile = new File(plugin.getDataFolder(), "warps.yml");
        if (!configFile.exists()) plugin.saveResource("warp-config.yml", false);
        if (!warpFile.exists()) {
            plugin.getDataFolder().mkdirs();
            try { warpFile.createNewFile(); } catch (IOException exception) { throw new IllegalStateException("Could not create warps.yml", exception); }
        }
        reload();
        var command = plugin.getCommand("warp");
        if (command != null) { command.setExecutor(this); command.setTabCompleter(this); }
        Bukkit.getPluginManager().registerEvents(this, plugin);
    }

    private void reload() {
        config = YamlConfiguration.loadConfiguration(configFile);
        warps = YamlConfiguration.loadConfiguration(warpFile);
    }

    @Override public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0 || args[0].equalsIgnoreCase("list")) { list(sender); return true; }
        String action = args[0].toLowerCase(Locale.ROOT);
        if (Set.of("set", "delete", "remove", "reload").contains(action)) {
            if (!sender.hasPermission(ADMIN_PERMISSION)) { message(sender, "messages.no-permission", "&cYou do not have permission to do this.", Map.of()); sound(sender, "no-permission", Sound.ENTITY_VILLAGER_NO); return true; }
            return adminCommand(sender, action, args);
        }
        if (!(sender instanceof Player player)) { message(sender, "messages.only-players", "&cOnly players can use this command.", Map.of()); return true; }
        String name = normalize(args[0]);
        Location destination = getWarp(name);
        if (destination == null) {
            message(player, "messages.invalid-warp", "&cWarp %warp% does not exist.", Map.of("%warp%", name));
            sound(player, "invalid-warp", Sound.ENTITY_VILLAGER_NO);
            return true;
        }
        beginTeleport(player, destination, name);
        return true;
    }

    private boolean adminCommand(CommandSender sender, String action, String[] args) {
        if (action.equals("reload")) {
            reload();
            message(sender, "messages.reload-success", "&aWarp configuration reloaded.", Map.of());
            sound(sender, "reload-success", Sound.ENTITY_EXPERIENCE_ORB_PICKUP);
            return true;
        }
        if (args.length != 2 || !VALID_NAME.matcher(args[1]).matches()) {
            sender.sendMessage(Utils.colorize("&cUsage: /warp " + action + " <name>"));
            return true;
        }
        String name = normalize(args[1]);
        if (action.equals("set")) {
            if (!(sender instanceof Player player)) { message(sender, "messages.only-players", "&cOnly players can use this command.", Map.of()); return true; }
            Location location = player.getLocation();
            String path = "warps." + name;
            warps.set(path + ".world", location.getWorld().getName());
            warps.set(path + ".x", location.getX()); warps.set(path + ".y", location.getY()); warps.set(path + ".z", location.getZ());
            warps.set(path + ".yaw", location.getYaw()); warps.set(path + ".pitch", location.getPitch());
            if (!saveWarps()) { sender.sendMessage(Utils.colorize("&cCould not save the warp.")); return true; }
            message(sender, "messages.successful-set", "&aWarp %warp% was set.", Map.of("%warp%", name));
            sound(sender, "warp-set", Sound.ENTITY_EXPERIENCE_ORB_PICKUP);
            return true;
        }
        if (!warps.contains("warps." + name)) {
            message(sender, "messages.invalid-warp", "&cWarp %warp% does not exist.", Map.of("%warp%", name));
            sound(sender, "invalid-warp", Sound.ENTITY_VILLAGER_NO);
            return true;
        }
        warps.set("warps." + name, null);
        if (!saveWarps()) { sender.sendMessage(Utils.colorize("&cCould not save warp changes.")); return true; }
        message(sender, "messages.successful-delete", "&aWarp %warp% has been removed.", Map.of("%warp%", name));
        sound(sender, "warp-deleted", Sound.ENTITY_EXPERIENCE_ORB_PICKUP);
        return true;
    }

    private void list(CommandSender sender) {
        ConfigurationSection section = warps.getConfigurationSection("warps");
        List<String> names = section == null ? List.of() : section.getKeys(false).stream().sorted(String.CASE_INSENSITIVE_ORDER).toList();
        if (names.isEmpty()) { sender.sendMessage(Utils.colorize("&7There are no warps set.")); return; }
        sender.sendMessage(Utils.colorize("&8&m-------- &bWarps &8&m--------"));
        sender.sendMessage(Utils.colorize("&7" + String.join("&8, &b", names)));
    }

    private Location getWarp(String name) {
        String path = "warps." + name;
        if (!warps.contains(path + ".world")) return null;
        World world = Bukkit.getWorld(warps.getString(path + ".world", ""));
        if (world == null) return null;
        return new Location(world, warps.getDouble(path + ".x"), warps.getDouble(path + ".y"), warps.getDouble(path + ".z"),
                (float) warps.getDouble(path + ".yaw"), (float) warps.getDouble(path + ".pitch"));
    }

    private void beginTeleport(Player player, Location destination, String name) {
        cancel(player, false);
        int delay = Math.max(0, config.getInt("teleport-duration", 5));
        if (delay == 0) { finish(player, destination, name); return; }
        Pending taskState = new Pending(player.getUniqueId(), destination.clone(), player.getLocation().clone(), name, delay);
        pending.put(player.getUniqueId(), taskState);
        taskState.task = Bukkit.getScheduler().runTaskTimer(plugin, () -> tick(taskState), 0L, 20L);
    }

    private void tick(Pending state) {
        Player player = Bukkit.getPlayer(state.player);
        if (player == null || !player.isOnline() || !sameBlock(player.getLocation(), state.origin)) { cancel(state.player, true); return; }
        if (state.remaining <= 0) { pending.remove(state.player); state.task.cancel(); finish(player, state.destination, state.name); return; }
        message(player, "messages.teleport-message", "&7Teleporting in %countdown% seconds...", Map.of("%countdown%", Integer.toString(state.remaining)));
        sound(player, "teleporting", Sound.ENTITY_PLAYER_LEVELUP);
        state.remaining--;
    }

    private void finish(Player player, Location destination, String name) {
        player.teleport(destination, PlayerTeleportEvent.TeleportCause.PLUGIN);
        message(player, "messages.teleport-success", "&aTeleported to warp %warp%.", Map.of("%warp%", name));
        sound(player, "teleported", Sound.ENTITY_ENDERMAN_TELEPORT);
    }

    private void cancel(Player player, boolean notify) { cancel(player.getUniqueId(), notify); }
    private void cancel(UUID id, boolean notify) {
        Pending state = pending.remove(id);
        if (state == null) return;
        if (state.task != null) state.task.cancel();
        Player player = Bukkit.getPlayer(id);
        if (notify && player != null) {
            message(player, "messages.teleport-cancelled-movement", "&cTeleport cancelled because you moved.", Map.of());
            sound(player, "teleport-cancelled", Sound.ENTITY_VILLAGER_NO);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        if (event.getTo() == null || !pending.containsKey(event.getPlayer().getUniqueId())) return;
        if (!sameBlock(event.getFrom(), event.getTo())) cancel(event.getPlayer(), true);
    }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent event) {
        if (event.getEntity() instanceof Player player && pending.containsKey(player.getUniqueId())) cancel(player, true);
    }
    @EventHandler public void onQuit(PlayerQuitEvent event) { cancel(event.getPlayer(), false); }

    private boolean sameBlock(Location a, Location b) {
        return a.getWorld() == b.getWorld() && a.getBlockX() == b.getBlockX() && a.getBlockY() == b.getBlockY() && a.getBlockZ() == b.getBlockZ();
    }
    private boolean saveWarps() {
        try { warps.save(warpFile); return true; }
        catch (IOException exception) { plugin.getLogger().severe("Could not save warp list: " + exception.getMessage()); return false; }
    }
    private String normalize(String name) { return name.toLowerCase(Locale.ROOT); }
    private String color(String text) { return Utils.colorize(text == null ? "" : text); }
    private void message(CommandSender target, String path, String fallback, Map<String, String> values) {
        String text = config.getString(path, fallback);
        for (var value : values.entrySet()) text = text.replace(value.getKey(), value.getValue());
        target.sendMessage(color(text));
    }
    private void sound(CommandSender target, String key, Sound fallback) {
        if (!(target instanceof Player player)) return;
        if (!SettingsManager.preferenceEnabled(player.getUniqueId(), "sounds_notifications", true)) return;
        String configured = config.getString("sounds." + key, fallback.name());
        Sound selected;
        try { selected = Sound.valueOf(configured.toUpperCase(Locale.ROOT).replace('.', '_')); }
        catch (IllegalArgumentException exception) { selected = fallback; }
        player.playSound(player.getLocation(), selected, 1f, 1f);
    }

    @Override public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            List<String> options = new ArrayList<>();
            ConfigurationSection section = warps.getConfigurationSection("warps");
            if (section != null) options.addAll(section.getKeys(false));
            if (sender.hasPermission(ADMIN_PERMISSION)) options.addAll(List.of("set", "delete", "list", "reload"));
            String prefix = args[0].toLowerCase(Locale.ROOT);
            return options.stream().distinct().filter(value -> value.toLowerCase(Locale.ROOT).startsWith(prefix)).sorted().toList();
        }
        if (args.length == 2 && sender.hasPermission(ADMIN_PERMISSION) && Set.of("delete", "remove").contains(args[0].toLowerCase(Locale.ROOT))) {
            ConfigurationSection section = warps.getConfigurationSection("warps");
            return section == null ? List.of() : section.getKeys(false).stream().filter(value -> value.toLowerCase(Locale.ROOT).startsWith(args[1].toLowerCase(Locale.ROOT))).sorted().toList();
        }
        return List.of();
    }

    private static final class Pending {
        final UUID player;
        final Location destination, origin;
        final String name;
        int remaining;
        BukkitTask task;
        Pending(UUID player, Location destination, Location origin, String name, int remaining) {
            this.player = player; this.destination = destination; this.origin = origin; this.name = name; this.remaining = remaining;
        }
    }
}
