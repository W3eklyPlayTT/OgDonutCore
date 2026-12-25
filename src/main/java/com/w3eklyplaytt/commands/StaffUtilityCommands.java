package com.w3eklyplaytt.commands;

import com.w3eklyplaytt.utils.Utils;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Locale;

/** Staff-only player teleport and permission-scoped staff chat commands. */
public final class StaffUtilityCommands implements CommandExecutor, TabCompleter {
    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String name = command.getName().toLowerCase(Locale.ROOT);
        if (name.equals("tp")) return teleport(sender, args);
        if (name.equals("sc")) return staffChat(sender, args);
        return false;
    }

    private boolean teleport(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) { sender.sendMessage("This command can only be used in game."); return true; }
        if (!player.hasPermission("ogdonutcore.staff")) {
            player.sendMessage(Utils.colorize("&cYou don't have permission to use staff teleport.")); return true;
        }
        if (args.length != 1) { player.sendMessage(Utils.colorize("&eUsage: /tp <player>")); return true; }
        Player target = Bukkit.getPlayerExact(args[0]);
        if (target == null) { player.sendMessage(Utils.colorize("&cThat player is not online.")); return true; }
        if (target.equals(player)) { player.sendMessage(Utils.colorize("&cYou are already at your location.")); return true; }
        player.teleport(target.getLocation());
        player.sendMessage(Utils.colorize("&aTeleported to &f" + target.getName() + "&a."));
        return true;
    }

    private boolean staffChat(CommandSender sender, String[] args) {
        if (!sender.hasPermission("ogdonutcore.sc")) {
            sender.sendMessage(Utils.colorize("&cYou don't have permission to use staff chat.")); return true;
        }
        if (args.length == 0) { sender.sendMessage(Utils.colorize("&eUsage: /sc <message>")); return true; }
        String message = Utils.colorize("&8[&cStaff&8] &f" + sender.getName() + "&7: &f" + String.join(" ", args));
        Bukkit.getOnlinePlayers().stream().filter(player -> player.hasPermission("ogdonutcore.sc"))
                .forEach(player -> player.sendMessage(message));
        if (!(sender instanceof Player)) sender.sendMessage(message);
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (command.getName().equalsIgnoreCase("tp") && args.length == 1
                && sender.hasPermission("ogdonutcore.staff")) {
            String prefix = args[0].toLowerCase(Locale.ROOT);
            return Bukkit.getOnlinePlayers().stream().map(Player::getName)
                    .filter(name -> name.toLowerCase(Locale.ROOT).startsWith(prefix)).sorted().toList();
        }
        return List.of();
    }
}
