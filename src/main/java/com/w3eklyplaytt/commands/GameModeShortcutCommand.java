package com.w3eklyplaytt.commands;

import com.w3eklyplaytt.utils.Utils;
import org.bukkit.GameMode;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.Locale;

/** Staff shortcuts for Creative, Survival, and Spectator game modes. */
public final class GameModeShortcutCommand implements CommandExecutor {
    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage("This command can only be used in game.");
            return true;
        }
        boolean authorized = command.getName().equalsIgnoreCase("gmc")
                ? player.isOp()
                : player.hasPermission("ogdonutcore.staff");
        if (!authorized) {
            player.sendMessage(Utils.colorize("&cYou don't have permission to use staff gamemode commands."));
            return true;
        }
        if (args.length != 0) {
            player.sendMessage(Utils.colorize("&eUsage: /" + label));
            return true;
        }
        GameMode mode = switch (command.getName().toLowerCase(Locale.ROOT)) {
            case "gmc" -> GameMode.CREATIVE;
            case "gms" -> GameMode.SURVIVAL;
            case "gmsp" -> GameMode.SPECTATOR;
            default -> null;
        };
        if (mode == null) return false;
        player.setGameMode(mode);
        player.sendMessage(Utils.colorize("&aYour gamemode is now " + mode.name().toLowerCase(Locale.ROOT) + "."));
        return true;
    }
}
