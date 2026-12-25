package com.w3eklyplaytt.commands;

import com.w3eklyplaytt.managers.StaffModerationManager;
import com.w3eklyplaytt.utils.Utils;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Date;

public final class OffendCommand implements CommandExecutor, TabCompleter {
    private final StaffModerationManager moderation;
    public OffendCommand(StaffModerationManager moderation) { this.moderation = moderation; }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission("ogdonutcore.staff.offend") && !sender.hasPermission("mod")) {
            sender.sendMessage(Utils.colorize("&cYou don't have permission to use /offend."));
            return true;
        }
        if (args.length == 1 && args[0].equalsIgnoreCase("reload")) {
            moderation.reloadReasons();
            sender.sendMessage(Utils.colorize("&aReloaded staff.yml."));
            return true;
        }
        if (args.length != 2) {
            sender.sendMessage(Utils.colorize("&eUsage: /offend <player> <reason> | /offend reload"));
            sender.sendMessage(Utils.colorize("&7Reasons: &f" + String.join(", ", moderation.getReasons())));
            return true;
        }
        Player target = Bukkit.getPlayerExact(args[0]);
        if (target == null) { sender.sendMessage(Utils.colorize("&cThat player is not online.")); return true; }
        String reason = args[1].toLowerCase(Locale.ROOT);
        List<String> commands = moderation.getCommands(reason);
        if (!moderation.getReasons().contains(reason) || commands.isEmpty()) {
            sender.sendMessage(Utils.colorize("&cUnknown reason or no commands configured: " + reason));
            return true;
        }
        String staff = sender instanceof Player player ? player.getName() : "Console";
        Date appliedAt = new Date();
        String date = moderation.formatDate(appliedAt);
        String time = moderation.formatTime(appliedAt);
        String dateTime = moderation.formatDateTime(appliedAt);
        for (String configured : commands) {
            String expanded = configured.replace("%player%", target.getName()).replace("%staff%", staff).replace("%reason%", reason)
                    .replace("%date%", date).replace("%time%", time).replace("%datetime%", dateTime).replace("%timestamp%", Long.toString(appliedAt.getTime()));
            if (!moderation.executeConfiguredPunishment(sender, expanded))
                Bukkit.dispatchCommand(Bukkit.getConsoleSender(), expanded.startsWith("/") ? expanded.substring(1) : expanded);
        }
        sender.sendMessage(Utils.colorize("&aApplied '&e" + reason + "&a' to &e" + target.getName() + "&a."));
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!sender.hasPermission("ogdonutcore.staff.offend") && !sender.hasPermission("mod")) return List.of();
        if (args.length == 1) {
            List<String> choices = new ArrayList<>(List.of("reload"));
            Bukkit.getOnlinePlayers().forEach(player -> choices.add(player.getName()));
            return choices.stream().filter(v -> v.regionMatches(true, 0, args[0], 0, args[0].length())).toList();
        }
        if (args.length == 2 && Bukkit.getPlayerExact(args[0]) != null) {
            return moderation.getReasons().stream().filter(v -> v.regionMatches(true, 0, args[1], 0, args[1].length())).toList();
        }
        return List.of();
    }
}
