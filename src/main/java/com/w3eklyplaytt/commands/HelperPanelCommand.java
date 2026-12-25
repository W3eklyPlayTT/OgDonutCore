package com.w3eklyplaytt.commands;

import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

public final class HelperPanelCommand implements CommandExecutor {
    private final StaffCommand staffCommand;

    public HelperPanelCommand(StaffCommand staffCommand) { this.staffCommand = staffCommand; }

    @Override public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage("Only players can open the helper panel.");
            return true;
        }
        staffCommand.openHelperPanel(player);
        return true;
    }
}
