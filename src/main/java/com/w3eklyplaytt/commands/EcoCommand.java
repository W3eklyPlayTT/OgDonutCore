package com.w3eklyplaytt.commands;

import com.w3eklyplaytt.economy.EcoManager;
import com.w3eklyplaytt.OgDonutCore;
import com.w3eklyplaytt.utils.Utils;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * /eco give|take|set|reset <player> [amount]
 * Staff-only admin economy tool.
 */
public class EcoCommand implements CommandExecutor, TabCompleter {

    private static final List<String> SUBS = Arrays.asList("give", "take", "set", "reset", "reload");
    private final OgDonutCore plugin;

    public EcoCommand(OgDonutCore plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        EcoManager eco = EcoManager.getInstance();

        if (!sender.hasPermission("donutcore.eco.admin")) {
            sender.sendMessage(Utils.colorize(eco.msg("error-no-permission")));
            return true;
        }

        if (args.length < 1) {
            sender.sendMessage(Utils.colorize("&cUsage: /eco <give|take|set|reset> <player> <amount> or /eco reload"));
            return true;
        }

        String sub = args[0].toLowerCase();

        // ── reload ────────────────────────────────────────────────────────────
        if (sub.equals("reload")) {
            if (args.length != 1) {
                sender.sendMessage(Utils.colorize("&cUsage: /eco reload"));
                return true;
            }
            eco.reload(plugin);
            sender.sendMessage(Utils.colorize("&aEconomy configuration reloaded."));
            return true;
        }

        if (!eco.isReady()) {
            sender.sendMessage(Utils.colorize("&cEconomy is not available (Vault provider missing)."));
            return true;
        }

        if (args.length < 2) {
            sender.sendMessage(Utils.colorize("&cUsage: /eco <give|take|set|reset> <player> <amount>"));
            return true;
        }

        if (!List.of("give", "take", "set", "reset").contains(sub)) {
            sender.sendMessage(Utils.colorize("&cUnknown sub-command. Try give, take, set, reset, or reload."));
            return true;
        }

        // ── resolve player ────────────────────────────────────────────────────
        @SuppressWarnings("deprecation")
        OfflinePlayer target = Bukkit.getOfflinePlayer(args[1]);
        if (!target.hasPlayedBefore() && !target.isOnline()) {
            sender.sendMessage(Utils.colorize(
                    eco.msg("error-player-offline").replace("%input%", args[1])));
            return true;
        }

        String targetName = target.getName() != null ? target.getName() : args[1];

        switch (sub) {

            case "give": {
                if (args.length < 3) { sender.sendMessage(Utils.colorize("&cUsage: /eco give <player> <amount>")); return true; }
                double amount = eco.parseAmount(args[2]);
                if (amount <= 0) { sender.sendMessage(Utils.colorize(eco.msg("error-invalid-amount"))); return true; }
                double maxBal = eco.getMaxBalance();
                if (maxBal >= 0 && eco.getBalance(target) + amount > maxBal) {
                    sender.sendMessage(Utils.colorize(
                            eco.msg("error-max-balance").replace("%max%", eco.format(maxBal))));
                    return true;
                }
                eco.deposit(target, amount);
                sender.sendMessage(Utils.colorize(eco.msg("eco-give")
                        .replace("%amount%", eco.format(amount))
                        .replace("%target%", targetName)));
                // Notify online target
                if (target.isOnline() && target.getPlayer() != null) {
                    target.getPlayer().sendMessage(Utils.colorize(
                            eco.msg("pay-received")
                                    .replace("%amount%", eco.format(amount))
                                    .replace("%sender%", "the server")));
                }
                break;
            }

            case "take": {
                if (args.length < 3) { sender.sendMessage(Utils.colorize("&cUsage: /eco take <player> <amount>")); return true; }
                double amount = eco.parseAmount(args[2]);
                if (amount <= 0) { sender.sendMessage(Utils.colorize(eco.msg("error-invalid-amount"))); return true; }
                double actual = Math.min(amount, eco.getBalance(target));
                eco.withdraw(target, actual);
                sender.sendMessage(Utils.colorize(eco.msg("eco-take")
                        .replace("%amount%", eco.format(actual))
                        .replace("%target%", targetName)));
                break;
            }

            case "set": {
                if (args.length < 3) { sender.sendMessage(Utils.colorize("&cUsage: /eco set <player> <amount>")); return true; }
                double amount = eco.parseAmount(args[2]);
                if (amount < 0) { sender.sendMessage(Utils.colorize(eco.msg("error-invalid-amount"))); return true; }
                double maxBal = eco.getMaxBalance();
                if (maxBal >= 0 && amount > maxBal) {
                    sender.sendMessage(Utils.colorize(
                            eco.msg("error-max-balance").replace("%max%", eco.format(maxBal))));
                    return true;
                }
                eco.set(target, amount);
                sender.sendMessage(Utils.colorize(eco.msg("eco-set")
                        .replace("%amount%", eco.format(amount))
                        .replace("%target%", targetName)));
                break;
            }

            case "reset": {
                eco.set(target, 0);
                sender.sendMessage(Utils.colorize(eco.msg("eco-reset")
                        .replace("%target%", targetName)));
                break;
            }

            default:
                sender.sendMessage(Utils.colorize("&cUnknown sub-command. Try give, take, set, reset."));
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command cmd, String alias, String[] args) {
        if (!sender.hasPermission("donutcore.eco.admin")) return Collections.emptyList();
        if (args.length == 1) return SUBS;
        if (args.length == 2) return null; // player names
        if (args.length == 3) return List.of("100", "1k", "10k", "100k", "1m", "1b");
        return Collections.emptyList();
    }
}
