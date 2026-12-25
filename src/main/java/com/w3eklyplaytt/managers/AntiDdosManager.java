package com.w3eklyplaytt.managers;

import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.net.InetAddress;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Lightweight command and optional login-attempt rate limits. */
public final class AntiDdosManager implements Listener {
    private final JavaPlugin plugin;
    private final FileConfiguration config;
    private final Map<UUID, Bucket> commandBuckets = new ConcurrentHashMap<>();
    private final Map<String, LoginWindow> loginWindows = new ConcurrentHashMap<>();

    public AntiDdosManager(JavaPlugin plugin) {
        this.plugin = plugin;
        File file = new File(plugin.getDataFolder(), "anti-ddos.yml");
        if (!file.exists()) plugin.saveResource("anti-ddos.yml", false);
        config = YamlConfiguration.loadConfiguration(file);
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        if (config.getBoolean("login.enabled", false)) {
            plugin.getLogger().warning("IP login throttling is enabled; ensure the server is not hiding player IPs behind a shared proxy address.");
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        if (!config.getBoolean("commands.enabled", true)) return;
        Player player = event.getPlayer();
        if (player.hasPermission(config.getString("commands.bypass-permission", "ogdonutcore.antiddos.bypass"))) return;
        int burst = Math.max(1, config.getInt("commands.burst", 8));
        double refill = Math.max(0.1, config.getDouble("commands.refill-per-second", 4.0));
        Bucket bucket = commandBuckets.computeIfAbsent(player.getUniqueId(), ignored -> new Bucket(burst));
        if (!bucket.take(burst, refill)) event.setCancelled(true);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) { commandBuckets.remove(event.getPlayer().getUniqueId()); }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPreLogin(AsyncPlayerPreLoginEvent event) {
        if (!config.getBoolean("login.enabled", false)) return;
        InetAddress address = event.getAddress();
        if (address == null) return;
        String ip = address.getHostAddress();
        Set<String> bypass = Set.copyOf(config.getStringList("login.bypass-ips"));
        if (bypass.contains(ip)) return;

        long now = System.currentTimeMillis();
        long windowMs = Math.max(1, config.getLong("login.window-seconds", 10)) * 1000L;
        long blockMs = Math.max(1, config.getLong("login.block-seconds", 30)) * 1000L;
        int limit = Math.max(1, config.getInt("login.attempts-per-window", 20));
        LoginWindow state = loginWindows.computeIfAbsent(ip, ignored -> new LoginWindow());
        synchronized (state) {
            if (state.blockedUntil > now) {
                event.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, "Too many connection attempts. Please try again shortly.");
                return;
            }
            while (!state.attempts.isEmpty() && now - state.attempts.peekFirst() > windowMs) state.attempts.removeFirst();
            state.attempts.addLast(now);
            if (state.attempts.size() > limit) {
                state.blockedUntil = now + blockMs;
                state.attempts.clear();
                event.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, "Too many connection attempts. Please try again shortly.");
            }
        }
        if (loginWindows.size() > 4096) loginWindows.entrySet().removeIf(entry -> now - entry.getValue().lastSeen() > windowMs + blockMs);
    }

    private static final class Bucket {
        private double tokens;
        private long lastNanos = System.nanoTime();
        private Bucket(int capacity) { tokens = capacity; }
        private synchronized boolean take(int capacity, double refillPerSecond) {
            long now = System.nanoTime();
            tokens = Math.min(capacity, tokens + (now - lastNanos) / 1_000_000_000.0 * refillPerSecond);
            lastNanos = now;
            if (tokens < 1.0) return false;
            tokens -= 1.0;
            return true;
        }
    }

    private static final class LoginWindow {
        private final Deque<Long> attempts = new ArrayDeque<>();
        private long blockedUntil;
        private synchronized long lastSeen() { return attempts.isEmpty() ? blockedUntil : attempts.peekLast(); }
    }
}
