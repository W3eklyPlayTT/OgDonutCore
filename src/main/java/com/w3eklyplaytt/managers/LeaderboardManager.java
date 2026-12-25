package com.w3eklyplaytt.managers;

import com.w3eklyplaytt.OgDonutCore;
import com.w3eklyplaytt.economy.EcoManager;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.Statistic;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.bukkit.scheduler.BukkitTask;

/** Cached rankings used by the leaderboard GUI, PAPI and balance leaderboard. */
public final class LeaderboardManager {
    public record Entry(String name, long value) { }
    public record BoardEntry(String name, OfflinePlayer player, double value) { }

    private static final int BALANCE_LIMIT = 10_000;
    private static final int LEGACY_STAT_LIMIT = 10;
    private static final LeaderboardManager INSTANCE = new LeaderboardManager();
    private List<EcoManager.BalanceEntry> balances = List.of();
    private List<Entry> mobKills = List.of();
    private List<Entry> playtime = List.of();
    private Map<String, List<BoardEntry>> boards = Map.of();
    private int cacheSize = 100;
    private OgDonutCore plugin;
    private File configFile;
    private BukkitTask statsRefreshTask;

    private LeaderboardManager() { }

    public static LeaderboardManager getInstance() { return INSTANCE; }

    public void initialize(OgDonutCore plugin) {
        this.plugin = plugin;
        configFile = new File(plugin.getDataFolder(), "leaderboards.yml");
        if (!configFile.exists()) plugin.saveResource("leaderboards.yml", false);
        reloadConfiguration();
        refreshBalances();
        plugin.getServer().getScheduler().runTaskTimer(plugin, this::refreshBalances, 1200L, 1200L);
        scheduleStatsRefresh();
    }

    private void scheduleStatsRefresh() {
        if (plugin == null) return;
        YamlConfiguration config = YamlConfiguration.loadConfiguration(configFile);
        cacheSize = Math.max(1, Math.min(10_000, config.getInt("cache-size", 100)));
        long period = Math.max(60, config.getLong("refresh-rate", 300)) * 20L;
        if (statsRefreshTask != null) statsRefreshTask.cancel();
        statsRefreshTask = plugin.getServer().getScheduler().runTaskTimer(plugin, this::refreshRankings, 20L, period);
    }

    public void reloadConfiguration() {
        if (configFile == null || !configFile.exists()) return;
        scheduleStatsRefresh();
        refreshBalances();
        refreshRankings();
    }

    private void refreshBalances() { balances = EcoManager.getInstance().getTopBalances(BALANCE_LIMIT); }

    private void refreshRankings() {
        StatsManager stats = StatsManager.getInstance();
        if (stats == null) return;
        List<String> types = List.of("money", "kills", "deaths", "mobs-killed", "blocks-broken", "blocks-placed", "play-time", "money-spent", "sells-made", "shards");
        Map<String, List<BoardEntry>> refreshed = new HashMap<>();
        for (String type : types) {
            List<BoardEntry> entries = new ArrayList<>();
            Iterable<? extends OfflinePlayer> players = java.util.Arrays.asList(Bukkit.getOfflinePlayers());
            for (OfflinePlayer player : players) {
                String name = player.getName();
                if (name == null || name.isBlank()) continue;
                double value = stats.numericValue(player, type);
                if (Double.isFinite(value) && value > 0) entries.add(new BoardEntry(name, player, value));
            }
            entries.sort(Comparator.comparingDouble(BoardEntry::value).reversed().thenComparing(BoardEntry::name, String.CASE_INSENSITIVE_ORDER));
            refreshed.put(type, entries.stream().limit(cacheSize).toList());
        }
        boards = Map.copyOf(refreshed);
        List<BoardEntry> mobs = boards.getOrDefault("mobs-killed", List.of());
        mobKills = mobs.stream().limit(LEGACY_STAT_LIMIT).map(entry -> new Entry(entry.name(), (long) entry.value())).toList();
        List<BoardEntry> times = boards.getOrDefault("play-time", List.of());
        playtime = times.stream().limit(LEGACY_STAT_LIMIT).map(entry -> new Entry(entry.name(), (long) entry.value())).toList();
    }

    public void refreshNow() { refreshBalances(); refreshRankings(); }
    public List<EcoManager.BalanceEntry> topBalances() { return balances; }
    public List<BoardEntry> entries(String type) { return boards.getOrDefault(type.toLowerCase(Locale.ROOT), List.of()); }
    public int cacheSize() { return cacheSize; }

    public BoardEntry entryAt(String type, int rank) {
        List<BoardEntry> entries = entries(type);
        return rank > 0 && rank <= entries.size() ? entries.get(rank - 1) : null;
    }

    public String formatValue(String type, double value) {
        if (List.of("money", "money-spent").contains(type)) return EcoManager.getInstance().format(value);
        if (type.equals("play-time")) {
            long seconds = (long) value;
            long days = seconds / 86_400, hours = seconds % 86_400 / 3_600, minutes = seconds % 3_600 / 60;
            if (days > 0) return days + "d " + hours + "h";
            if (hours > 0) return hours + "h " + minutes + "m";
            return minutes + "m";
        }
        return String.format(Locale.US, "%,d", Math.round(value));
    }

    public EcoManager.BalanceEntry balanceAt(int rank) {
        return rank > 0 && rank <= balances.size() ? balances.get(rank - 1) : null;
    }
    public Entry mobKillsAt(int rank) { return rank > 0 && rank <= mobKills.size() ? mobKills.get(rank - 1) : null; }
    public Entry playtimeAt(int rank) { return rank > 0 && rank <= playtime.size() ? playtime.get(rank - 1) : null; }
}
