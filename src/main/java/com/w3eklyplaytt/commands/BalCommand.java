package com.w3eklyplaytt.commands;

import com.w3eklyplaytt.economy.EcoManager;
import com.w3eklyplaytt.utils.Utils;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * /bal [player]   — check own or another player's balance
 * /balance        — alias
 */
public class BalCommand implements CommandExecutor, TabCompleter {

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        EcoManager eco = EcoManager.getInstance();
        if (!eco.isReady()) {
            sender.sendMessage(Utils.colorize("&cOgDonutCore economy is not available."));
            return true;
        }

        // /bal with no args — self
        if (args.length == 0) {
            if (!(sender instanceof Player)) {
                sender.sendMessage(Utils.colorize("&cConsole must specify a player: /bal <player>"));
                return true;
            }
            Player p = (Player) sender;
            double bal = eco.getBalance(p);
            String msg = eco.msg("balance-self")
                    .replace("%balance%", eco.format(bal));
            sender.sendMessage(Utils.colorize(msg));
            return true;
        }

        // /bal <player>
        if (!sender.hasPermission("donutcore.eco.bal")) {
            sender.sendMessage(Utils.colorize(eco.msg("error-no-permission")));
            return true;
        }

        @SuppressWarnings("deprecation")
        OfflinePlayer target = Bukkit.getOfflinePlayer(args[0]);
        if (!target.hasPlayedBefore() && !target.isOnline()) {
            String msg = eco.msg("error-player-offline")
                    .replace("%input%", args[0]);
            sender.sendMessage(Utils.colorize(msg));
            return true;
        }

        double bal = eco.getBalance(target);
        String msg = eco.msg("balance-other")
                .replace("%target%", target.getName() != null ? target.getName() : args[0])
                .replace("%balance%", eco.format(bal));
        sender.sendMessage(Utils.colorize(msg));
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command cmd, String alias, String[] args) {
        if (args.length == 1) {
            return null; // Bukkit auto-fills online player names
        }
        return Collections.emptyList();
    }
}
