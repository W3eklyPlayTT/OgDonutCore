package com.w3eklyplaytt.commands;

import com.w3eklyplaytt.economy.EcoManager;
import com.w3eklyplaytt.utils.Utils;
import com.w3eklyplaytt.managers.SettingsManager;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;

import java.util.Collections;
import java.util.List;

/**
 * /pay <player-name> <amount>
 * Supports 1k / 1m / 1b shorthands.
 * Online players support partial names; offline players require an exact name.
 */
public class PayCommand implements CommandExecutor, TabCompleter {

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!(sender instanceof Player)) {
            sender.sendMessage(Utils.colorize("&cOnly players can use /pay."));
            return true;
        }

        EcoManager eco = EcoManager.getInstance();
        if (!eco.isReady()) {
            sender.sendMessage(Utils.colorize("&cOgDonutCore economy is not available."));
            return true;
        }

        if (!sender.hasPermission("donutcore.eco.pay")) {
            sender.sendMessage(Utils.colorize(eco.msg("error-no-permission")));
            return true;
        }

        if (args.length < 2) {
            sender.sendMessage(Utils.colorize("&cUsage: /pay <player> <amount>"));
            return true;
        }

        Player payer = (Player) sender;

        // ── partial name match ────────────────────────────────────────────────
        OfflinePlayer target = findTarget(args[0], payer);
        if (target == null) {
            String msg = eco.msg("error-player-offline").replace("%input%", args[0]);
            sender.sendMessage(Utils.colorize(msg));
            return true;
        }

        if (target.getUniqueId().equals(payer.getUniqueId())) {
            sender.sendMessage(Utils.colorize(eco.msg("error-self-pay")));
            return true;
        }

        if (eco.isPayDisabled(target) || !SettingsManager.preferenceEnabled(target.getUniqueId(), "payments", true)) {
            sender.sendMessage(Utils.colorize("&cThat player has disabled incoming payments."));
            return true;
        }

        // ── parse amount ──────────────────────────────────────────────────────
        double amount = eco.parseAmount(args[1]);
        if (amount <= 0) {
            sender.sendMessage(Utils.colorize(eco.msg("error-invalid-amount")));
            return true;
        }

        // ── max balance guard ─────────────────────────────────────────────────
        double maxBal = eco.getMaxBalance();
        if (maxBal >= 0 && eco.getBalance(target) + amount > maxBal) {
            String msg = eco.msg("error-max-balance")
                    .replace("%max%", eco.format(maxBal));
            sender.sendMessage(Utils.colorize(msg));
            return true;
        }

        // ── funds check ───────────────────────────────────────────────────────
        if (!eco.has(payer, amount)) {
            sender.sendMessage(Utils.colorize(eco.msg("error-not-enough")));
            return true;
        }

        if (!eco.transfer(payer, target, amount)) {
            sender.sendMessage(Utils.colorize("&cPayment could not be saved. No money was moved."));
            return true;
        }

        // ── messages ──────────────────────────────────────────────────────────
        String targetName = target.getName() != null ? target.getName() : args[0];
        String sentMsg = eco.msg("pay-sent")
                .replace("%amount%", eco.format(amount))
                .replace("%target%", targetName);
        payer.sendMessage(Utils.colorize(sentMsg));

        if (target.isOnline() && target.getPlayer() != null && SettingsManager.preferenceEnabled(target.getUniqueId(), "pay_alerts", true)) {
            String recvMsg = eco.msg("pay-received")
                    .replace("%amount%", eco.format(amount))
                    .replace("%sender%", payer.getName());
            target.getPlayer().sendMessage(Utils.colorize(recvMsg));
        }

        return true;
    }

    /** Match online names flexibly, then allow exact known offline player names. */
    @SuppressWarnings("deprecation")
    private OfflinePlayer findTarget(String input, Player exclude) {
        String lower = input.toLowerCase();
        Player exact = Bukkit.getPlayerExact(input);
        if (exact != null && !exact.equals(exclude)) return exact;

        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.equals(exclude)) continue;
            if (p.getName().toLowerCase().startsWith(lower)) return p;
        }
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.equals(exclude)) continue;
            if (p.getName().toLowerCase().contains(lower)) return p;
        }
        OfflinePlayer offline = Bukkit.getOfflinePlayer(input);
        return offline.hasPlayedBefore() || offline.isOnline() ? offline : null;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command cmd, String alias, String[] args) {
        if (args.length == 1) return null; // online player names
        if (args.length == 2) return List.of("100", "1k", "10k", "100k", "1m", "1b");
        return Collections.emptyList();
    }
}
