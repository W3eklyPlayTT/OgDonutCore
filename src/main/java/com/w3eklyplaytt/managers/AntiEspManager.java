package com.w3eklyplaytt.managers;

import com.github.retrooper.packetevents.PacketEvents;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

/** Masks configured ESP targets for viewers above the configured Y threshold. */
public final class AntiEspManager implements Listener, CommandExecutor, AutoCloseable {
    private final JavaPlugin plugin;
    private final File configFile;
    private final Set<String> protectedBlocks = ConcurrentHashMap.newKeySet();
    private final ConcurrentHashMap<UUID, PlayerSnapshot> snapshots = new ConcurrentHashMap<>();
    private volatile List<String> disguiseBlocks = List.of("stone", "deepslate");
    private volatile int hideBelowY = 1;
    private volatile boolean protectionEnabled;
    private volatile boolean flagsEnabled;
    private volatile boolean consoleFlags;
    private volatile boolean staffChatFlags;
    private volatile String bypassPermission;
    private final AntiEspPacketListener packetListener;

    public AntiEspManager(JavaPlugin plugin) {
        this.plugin = plugin;
        this.configFile = new File(plugin.getDataFolder(), "anti-esp.yml");
        if (!configFile.exists()) plugin.saveResource("anti-esp.yml", false);
        loadSettings();
        for (Player player : Bukkit.getOnlinePlayers()) updateSnapshot(player);
        Bukkit.getPluginManager().registerEvents(this, plugin);
        packetListener = new AntiEspPacketListener(this);
        PacketEvents.getAPI().getEventManager().registerListener(packetListener);
    }

    private void loadSettings() {
        FileConfiguration config = YamlConfiguration.loadConfiguration(configFile);
        protectionEnabled = config.getBoolean("enabled", true);
        hideBelowY = config.getInt("hide-below-y", 1);
        bypassPermission = config.getString("bypass-permission", "ogdonutcore.antiesp.bypass");
        if (bypassPermission == null || bypassPermission.isBlank()) bypassPermission = "ogdonutcore.antiesp.bypass";
        flagsEnabled = config.getBoolean("flags.enabled", false);
        consoleFlags = config.getBoolean("flags.console", true);
        staffChatFlags = config.getBoolean("flags.staff-chat", true);

        protectedBlocks.clear();
        for (String name : config.getStringList("protected-blocks")) {
            Material material = Material.matchMaterial(name);
            if (material == null || !material.isBlock()) {
                plugin.getLogger().warning("Ignoring invalid anti-ESP protected block: " + name);
                continue;
            }
            protectedBlocks.add(material.name().toLowerCase(Locale.ROOT));
        }

        ArrayList<String> decoys = new ArrayList<>();
        for (String name : config.getStringList("disguise-blocks")) {
            Material material = Material.matchMaterial(name);
            if (material != Material.STONE && material != Material.DEEPSLATE) {
                plugin.getLogger().warning("Ignoring anti-ESP decoy " + name + "; only stone and deepslate are allowed to avoid fake ores and containers.");
                continue;
            }
            decoys.add(material.name().toLowerCase(Locale.ROOT));
        }
        disguiseBlocks = decoys.isEmpty() ? List.of("stone") : List.copyOf(decoys);
    }

    java.util.logging.Logger getLogger() { return plugin.getLogger(); }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) { updateSnapshot(event.getPlayer()); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        if (event.getTo() == null) return;
        Location from = event.getFrom(), to = event.getTo();
        if (from.getBlockY() == to.getBlockY() && from.getWorld() == to.getWorld()) return;
        Player player = event.getPlayer();
        PlayerSnapshot previous = snapshots.get(player.getUniqueId());
        updateSnapshot(player);
        PlayerSnapshot current = snapshots.get(player.getUniqueId());
        if (previous != null && current != null) packetListener.onPlayerStateChange(player, previous, current);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        snapshots.remove(id);
        packetListener.removePlayer(id);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onInteract(PlayerInteractEvent event) {
        if (!protectionEnabled || event.getClickedBlock() == null) return;
        Action action = event.getAction();
        if (action != Action.LEFT_CLICK_BLOCK && action != Action.RIGHT_CLICK_BLOCK) return;
        Block block = event.getClickedBlock();
        if (!isHiddenFor(event.getPlayer(), block)) return;
        event.setCancelled(true);
        flag(event.getPlayer(), block);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        Block block = event.getBlock();
        if (!isHiddenFor(event.getPlayer(), block) && !packetListener.isMaskedFor(event.getPlayer(), block)) return;
        event.setDropItems(false);
        event.setExpToDrop(0);
        event.setCancelled(true);
        packetListener.resendDisguise(event.getPlayer(), block);
        flag(event.getPlayer(), block);
    }

    private void updateSnapshot(Player player) {
        World world = player.getWorld();
        snapshots.put(player.getUniqueId(), new PlayerSnapshot(world.getName(), player.getLocation().getY(),
                world.getMinHeight(), player.hasPermission(bypassPermission), protectionEnabled));
    }

    private boolean isHiddenFor(Player player, Block block) {
        PlayerSnapshot state = snapshots.get(player.getUniqueId());
        return protectionEnabled && state != null && !state.bypass() && state.playerY() >= hideBelowY
                && block.getY() < hideBelowY && isProtectedBlock(block.getType().name());
    }

    private void flag(Player player, Block block) {
        if (!flagsEnabled) return;
        String alert = "[OgDonutCore Anti-ESP] " + player.getName() + " interacted with hidden " + block.getType()
                + " at " + block.getWorld().getName() + " " + block.getX() + " " + block.getY() + " " + block.getZ();
        if (consoleFlags) plugin.getLogger().warning(alert);
        if (staffChatFlags) for (Player online : Bukkit.getOnlinePlayers()) {
            if (online.hasPermission("ogdonutcore.antiesp.admin")) online.sendMessage("§c" + alert);
        }
    }

    PlayerSnapshot snapshot(UUID id) { return snapshots.get(id); }
    int getHideBelowY() { return hideBelowY; }
    List<String> disguiseBlocks() { return disguiseBlocks; }
    String randomDisguise() { return disguiseBlocks.get(ThreadLocalRandom.current().nextInt(disguiseBlocks.size())); }
    boolean isEnabledForProtection() { return protectionEnabled; }
    boolean isProtectedBlock(String blockName) {
        if (blockName == null) return false;
        String normalized = blockName.toLowerCase(Locale.ROOT);
        int separator = normalized.indexOf(':');
        if (separator >= 0) normalized = normalized.substring(separator + 1);
        return protectedBlocks.contains(normalized);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission("ogdonutcore.antiesp.admin")) {
            sender.sendMessage("§cYou do not have permission.");
            return true;
        }
        if (args.length == 1 && args[0].equalsIgnoreCase("reload")) {
            loadSettings();
            packetListener.clearMaterialCache();
            for (Player online : Bukkit.getOnlinePlayers()) {
                updateSnapshot(online);
                packetListener.refreshPlayer(online, snapshot(online.getUniqueId()));
            }
            sender.sendMessage("§aOgDonutCore anti-ESP config reloaded.");
        } else sender.sendMessage("§eUsage: /antiesp reload");
        return true;
    }

    @Override public void close() {
        if (PacketEvents.getAPI() != null) PacketEvents.getAPI().getEventManager().unregisterListener(packetListener);
        snapshots.clear();
    }

    record PlayerSnapshot(String worldName, double playerY, int minHeight, boolean bypass, boolean enabled) { }
}
