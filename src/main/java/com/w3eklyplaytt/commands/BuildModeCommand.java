package com.w3eklyplaytt.commands;

import com.w3eklyplaytt.managers.WorldProtectionManager;
import com.w3eklyplaytt.utils.Utils;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

public final class BuildModeCommand implements CommandExecutor {
    private final WorldProtectionManager protection;

    public BuildModeCommand(WorldProtectionManager protection) { this.protection = protection; }

    @Override public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage("Only players can toggle build mode.");
            return true;
        }
        if (!player.isOp()) {
            player.sendMessage(Utils.colorize("&cOnly operators can use build mode."));
            return true;
        }
        boolean enabled = protection.toggleBuildMode(player);
        player.sendMessage(Utils.colorize(enabled
                ? "&aBuild mode enabled. You can now place and break blocks in spawn."
                : "&eBuild mode disabled. Spawn protection is active for you again."));
        return true;
    }
}
