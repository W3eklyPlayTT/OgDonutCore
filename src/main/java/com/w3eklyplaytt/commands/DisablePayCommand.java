package com.w3eklyplaytt.commands;

import com.w3eklyplaytt.economy.EcoManager;
import com.w3eklyplaytt.utils.Utils;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

public final class DisablePayCommand implements CommandExecutor {

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(Utils.colorize("&cOnly players can change their payment preference."));
            return true;
        }
        if (args.length != 0) {
            player.sendMessage(Utils.colorize("&eUsage: /disablepay"));
            return true;
        }

        EcoManager economy = EcoManager.getInstance();
        boolean disabled = !economy.isPayDisabled(player);
        if (!economy.setPayDisabled(player, disabled)) {
            player.sendMessage(Utils.colorize("&cCould not save your payment preference. Please try again."));
            return true;
        }

        player.sendMessage(Utils.colorize(disabled
                ? "&cIncoming /pay payments are now disabled. Run /disablepay again to enable them."
                : "&aIncoming /pay payments are now enabled."));
        return true;
    }
}
