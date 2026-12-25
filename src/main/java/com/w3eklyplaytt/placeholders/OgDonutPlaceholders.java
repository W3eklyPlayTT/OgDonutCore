package com.w3eklyplaytt.placeholders;

import com.w3eklyplaytt.OgDonutCore;
import com.w3eklyplaytt.economy.EcoManager;
import com.w3eklyplaytt.managers.LeaderboardManager;
import com.w3eklyplaytt.managers.TeamManager;
import com.w3eklyplaytt.managers.StatsManager;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.OfflinePlayer;
import org.bukkit.Bukkit;

import java.text.DecimalFormat;
import java.util.Locale;

/** Internal PlaceholderAPI expansion: %odc_bt1_name%, %odc_mk1_kills%, etc. */
public final class OgDonutPlaceholders extends PlaceholderExpansion {

    private static final DecimalFormat COMPACT = new DecimalFormat("0.##");
    private final OgDonutCore plugin;
    private final String identifier;

    public OgDonutPlaceholders(OgDonutCore plugin) { this(plugin, "odc"); }
    public OgDonutPlaceholders(OgDonutCore plugin, String identifier) { this.plugin = plugin; this.identifier = identifier; }

    @Override public String getIdentifier() { return identifier; }
    @Override public String getAuthor() { return String.join(", ", plugin.getDescription().getAuthors()); }
    @Override public String getVersion() { return plugin.getDescription().getVersion(); }
    @Override public boolean persist() { return true; }

    @Override
    public String onRequest(OfflinePlayer player, String params) {
        if (params.equalsIgnoreCase("online_worldname")) {
            return player == null || player.getPlayer() == null
                    ? "0" : Integer.toString(player.getPlayer().getWorld().getPlayers().size());
        }
        if (params.regionMatches(true, 0, "online_", 0, "online_".length())) {
            String worldName = params.substring("online_".length());
            if (worldName.isBlank()) return "0";
            org.bukkit.World world = Bukkit.getWorld(worldName);
            return world == null ? "0" : Integer.toString(world.getPlayers().size());
        }
        if (params.equalsIgnoreCase("team") || params.equalsIgnoreCase("team_name")) {
            if (player == null) return "N/A";
            TeamManager teams = plugin.getTeamManager();
            if (teams == null) return "N/A";
            String teamName = teams.getTeamName(player.getUniqueId());
            return teamName == null || teamName.isBlank() ? "N/A" : teamName;
        }
        if (params.equalsIgnoreCase("bal_formatted")) {
            if (player == null || !EcoManager.getInstance().isReady()) return "0";
            return EcoManager.getInstance().format(EcoManager.getInstance().getBalance(player)).toUpperCase(Locale.ROOT);
        }
        if (params.equalsIgnoreCase("keyall")) {
            return plugin.getCrateManager() == null ? "disabled" : plugin.getCrateManager().formatKeyallTime();
        }
        if (params.regionMatches(true, 0, "stats_", 0, 6)) {
            if (player == null || StatsManager.getInstance() == null) return "0";
            return StatsManager.getInstance().value(player, params.substring(6));
        }
        String[] leaderboardParts = params.toLowerCase(Locale.ROOT).split("_");
        if (leaderboardParts.length == 4 && leaderboardParts[0].equals("lb")) {
            int rank;
            try { rank = Integer.parseInt(leaderboardParts[2]); }
            catch (NumberFormatException exception) { return null; }
            LeaderboardManager.BoardEntry entry = LeaderboardManager.getInstance().entryAt(leaderboardParts[1], rank);
            if (entry == null) return "";
            return switch (leaderboardParts[3]) {
                case "name", "player" -> entry.name();
                case "value", "formatted" -> LeaderboardManager.getInstance().formatValue(leaderboardParts[1], entry.value());
                case "raw" -> Double.toString(entry.value());
                default -> null;
            };
        }
        if (params.regionMatches(true, 0, "crate_", 0, "crate_".length())) {
            if (player == null || plugin.getCrateManager() == null) return "0";
            String crateId = params.substring("crate_".length());
            if (crateId.isBlank()) return "0";
            return Long.toString(plugin.getCrateManager().getKeyCount(player, crateId));
        }
        String[] parts = params.toLowerCase(Locale.ROOT).split("_");
        if (parts.length != 2 || parts[0].length() < 3) return null;
        String board = parts[0].substring(0, 2);
        int rank;
        try { rank = Integer.parseInt(parts[0].substring(2)); }
        catch (NumberFormatException e) { return null; }

        LeaderboardManager leaderboards = LeaderboardManager.getInstance();
        return switch (board) {
            case "bt" -> {
                EcoManager.BalanceEntry entry = leaderboards.balanceAt(rank);
                if (entry == null) yield "";
                if (parts[1].equals("name")) yield entry.name();
                if (parts[1].equals("bal")) yield EcoManager.getInstance().format(entry.balance());
                yield null;
            }
            case "mk" -> {
                LeaderboardManager.Entry entry = leaderboards.mobKillsAt(rank);
                if (entry == null) yield "";
                if (parts[1].equals("name")) yield entry.name();
                if (parts[1].equals("kills")) yield compact(entry.value());
                yield null;
            }
            case "pt" -> {
                LeaderboardManager.Entry entry = leaderboards.playtimeAt(rank);
                if (entry == null) yield "";
                if (parts[1].equals("name")) yield entry.name();
                if (parts[1].equals("time")) yield formatDuration(entry.value());
                yield null;
            }
            default -> null;
        };
    }

    private static String compact(long amount) {
        if (amount < 1_000) return Long.toString(amount);
        String[] suffixes = {"k", "m", "b", "t"};
        double scaled = amount;
        int suffix = -1;
        while (scaled >= 1_000 && suffix < suffixes.length - 1) {
            scaled /= 1_000;
            suffix++;
        }
        return COMPACT.format(scaled) + suffixes[suffix];
    }

    private static String formatDuration(long seconds) {
        long days = seconds / 86_400;
        long hours = (seconds % 86_400) / 3_600;
        if (days > 0) return days + "d " + hours + "h";
        long minutes = (seconds % 3_600) / 60;
        if (hours > 0) return hours + "h " + minutes + "m";
        return minutes + "m";
    }
}
