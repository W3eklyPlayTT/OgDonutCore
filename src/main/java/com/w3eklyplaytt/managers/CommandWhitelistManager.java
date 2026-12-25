package com.w3eklyplaytt.managers;

import com.w3eklyplaytt.utils.Utils;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerCommandSendEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** Enforces the commands listed in whitelister.yml for players. */
public final class CommandWhitelistManager implements Listener, CommandExecutor, TabCompleter {

    private static final String ADMIN_PERMISSION = "ogdonutcore.whitelister.admin";
    private static final String BYPASS_PERMISSION = "ogdonutcore.whitelister.bypass";

    private final JavaPlugin plugin;
    private final File configFile;
    private Set<String> allowedCommands = Set.of();
    private Set<String> defaultGroupCommands = Set.of();
    private Map<String, GroupRule> groupRules = Map.of();
    private boolean groupMode;
    private boolean hideTabComplete;
    private String blockedMessage;

    private CommandWhitelistManager(JavaPlugin plugin) {
        this.plugin = plugin;
        this.configFile = new File(plugin.getDataFolder(), "whitelister.yml");
    }

    public static void register(JavaPlugin plugin) {
        CommandWhitelistManager manager = new CommandWhitelistManager(plugin);
        manager.reload();
        plugin.getServer().getPluginManager().registerEvents(manager, plugin);
        PluginCommand command = plugin.getCommand("whitelister");
        if (command == null) {
            plugin.getLogger().severe("Whitelister command is missing from plugin.yml.");
            return;
        }
        command.setExecutor(manager);
        command.setTabCompleter(manager);
    }

    private void reload() {
        if (!configFile.exists()) {
            plugin.getDataFolder().mkdirs();
            FileConfiguration defaults = new YamlConfiguration();
            defaults.set("settings.hide-tab-complete", true);
            defaults.set("settings.blocked-message", "&cThat command is not on the command whitelist.");
            defaults.set("settings.group-mode", false);
            defaults.set("config-version", 30);
            defaults.set("allowed-commands", List.of(
                    "help", "spawn", "spawns", "afk", "homes", "adminshome", "bal", "balance", "money", "pay", "disablepay", "mobspawn", "namechanger", "crate", "shop", "buildmode", "sell", "sellmultipler", "sellmultiplier", "sellhistory", "worth", "settings", "whitelister", "wl", "nv", "nightvision", "media", "discord", "rules", "store", "msg", "message", "reply", "r", "togglechat", "msgtoggle", "spawner", "disablelore", "odcban", "odcunban", "odcmute", "odcunmute", "checkban", "tools", "billford"));
            defaults.set("groups.default.permission", "");
            defaults.set("groups.default.commands", List.of("nv", "nightvision", "media", "discord", "rules", "help", "store", "msg", "message", "reply", "r", "togglechat", "msgtoggle", "spawner", "homes"));
            try {
                defaults.save(configFile);
            } catch (IOException e) {
                throw new IllegalStateException("Could not create whitelister.yml", e);
            }
        }

        FileConfiguration config = YamlConfiguration.loadConfiguration(configFile);
        config.addDefault("settings.group-mode", false);
        config.addDefault("groups.default.permission", "");
        config.addDefault("groups.default.commands", List.of());
        List<String> configuredCommands = new ArrayList<>(config.getStringList("allowed-commands"));
        int configVersion = config.getInt("config-version", 1);
        if (configVersion < 2 && configuredCommands.stream()
                .noneMatch(command -> normalizeLabel(command).equals("disablepay"))) {
            configuredCommands.add("disablepay");
        }
        if (configVersion < 3 && configuredCommands.stream()
                .noneMatch(command -> normalizeLabel(command).equals("mobspawn"))) {
            configuredCommands.add("mobspawn");
        }
        if (configVersion < 4 && configuredCommands.stream()
                .noneMatch(command -> normalizeLabel(command).equals("namechanger"))) {
            configuredCommands.add("namechanger");
        }
        if (configVersion < 5 && configuredCommands.stream()
                .noneMatch(command -> normalizeLabel(command).equals("crate"))) {
            configuredCommands.add("crate");
        }
        if (configVersion < 6 && configuredCommands.stream()
                .noneMatch(command -> normalizeLabel(command).equals("shop"))) {
            configuredCommands.add("shop");
        }
        if (configVersion < 7 && configuredCommands.stream()
                .noneMatch(command -> normalizeLabel(command).equals("buildmode"))) {
            configuredCommands.add("buildmode");
        }
        if (configVersion < 8) {
            for (String sellCommand : List.of("sell", "sellmultipler", "sellmultiplier", "sellhistory", "worth")) {
                if (configuredCommands.stream().noneMatch(command -> normalizeLabel(command).equals(sellCommand))) configuredCommands.add(sellCommand);
            }
        }
        if (configVersion < 9 && configuredCommands.stream().noneMatch(command -> normalizeLabel(command).equals("settings"))) {
            configuredCommands.add("settings");
        }
        if (configVersion < 9) {
            config.set("allowed-commands", configuredCommands);
            config.set("config-version", 9);
        }
        if (configVersion < 10) {
            for (String socialCommand : List.of("nv", "nightvision", "media", "discord", "rules", "help", "store", "msg", "message", "reply", "r", "togglechat", "msgtoggle")) {
                if (configuredCommands.stream().noneMatch(command -> normalizeLabel(command).equals(socialCommand))) configuredCommands.add(socialCommand);
            }
            List<String> defaultGroupCommands = new ArrayList<>(config.getStringList("groups.default.commands"));
            for (String socialCommand : List.of("nv", "nightvision", "media", "discord", "rules", "help", "store", "msg", "message", "reply", "r", "togglechat", "msgtoggle")) {
                if (defaultGroupCommands.stream().noneMatch(command -> normalizeLabel(command).equals(socialCommand))) defaultGroupCommands.add(socialCommand);
            }
            config.set("groups.default.commands", defaultGroupCommands);
        }
        if (configVersion < 10) {
            config.set("allowed-commands", configuredCommands);
            config.set("config-version", 10);
        }
        if (configVersion < 11) {
            if (configuredCommands.stream().noneMatch(command -> normalizeLabel(command).equals("spawner"))) configuredCommands.add("spawner");
            List<String> defaultGroupCommands = new ArrayList<>(config.getStringList("groups.default.commands"));
            if (defaultGroupCommands.stream().noneMatch(command -> normalizeLabel(command).equals("spawner"))) defaultGroupCommands.add("spawner");
            config.set("groups.default.commands", defaultGroupCommands);
            config.set("allowed-commands", configuredCommands);
            config.set("config-version", 11);
        }
        if (configVersion < 12) {
            if (configuredCommands.stream().noneMatch(command -> normalizeLabel(command).equals("disablelore"))) configuredCommands.add("disablelore");
            config.set("allowed-commands", configuredCommands);
            config.set("config-version", 12);
        }
        if (configVersion < 13) {
            for(String label:List.of("odcban","odcunban","odcmute","odcunmute")) if(configuredCommands.stream().noneMatch(value->normalizeLabel(value).equals(label))) configuredCommands.add(label);
            config.set("allowed-commands",configuredCommands);
            config.set("config-version",13);
        }
        if(configVersion<14){if(configuredCommands.stream().noneMatch(value->normalizeLabel(value).equals("checkban")))configuredCommands.add("checkban");config.set("allowed-commands",configuredCommands);config.set("config-version",14);}
        if(configVersion<15){if(configuredCommands.stream().noneMatch(value->normalizeLabel(value).equals("tools")))configuredCommands.add("tools");config.set("allowed-commands",configuredCommands);config.set("config-version",15);}
        if(configVersion<16){
            if(configuredCommands.stream().noneMatch(value->normalizeLabel(value).equals("billford")))configuredCommands.add("billford");
            List<String> defaultCommands=new ArrayList<>(config.getStringList("groups.default.commands"));
            if(defaultCommands.stream().noneMatch(value->normalizeLabel(value).equals("billford")))defaultCommands.add("billford");
            config.set("groups.default.commands",defaultCommands);
            config.set("allowed-commands",configuredCommands);
            config.set("config-version",16);
        }
        if(configVersion<17){
            if(configuredCommands.stream().noneMatch(value->normalizeLabel(value).equals("afk")))configuredCommands.add("afk");
            List<String> defaultCommands=new ArrayList<>(config.getStringList("groups.default.commands"));
            if(defaultCommands.stream().noneMatch(value->normalizeLabel(value).equals("afk")))defaultCommands.add("afk");
            config.set("groups.default.commands",defaultCommands);
            config.set("allowed-commands",configuredCommands);
            config.set("config-version",17);
        }
        if(configVersion<18){
            for(String label:List.of("homes","adminshome"))if(configuredCommands.stream().noneMatch(value->normalizeLabel(value).equals(label)))configuredCommands.add(label);
            List<String> defaultCommands=new ArrayList<>(config.getStringList("groups.default.commands"));
            if(defaultCommands.stream().noneMatch(value->normalizeLabel(value).equals("homes")))defaultCommands.add("homes");
            config.set("groups.default.commands",defaultCommands);
            config.set("allowed-commands",configuredCommands);
            config.set("config-version",18);
        }
        if(configVersion<19){
            for(String label:List.of("team","teams","teamchat","tc"))if(configuredCommands.stream().noneMatch(value->normalizeLabel(value).equals(label)))configuredCommands.add(label);
            List<String> defaultCommands=new ArrayList<>(config.getStringList("groups.default.commands"));
            for(String label:List.of("team","teams","teamchat","tc"))if(defaultCommands.stream().noneMatch(value->normalizeLabel(value).equals(label)))defaultCommands.add(label);
            config.set("groups.default.commands",defaultCommands);
            config.set("allowed-commands",configuredCommands);
            config.set("config-version",19);
        }
        if(configVersion<20){
            for(String label:List.of("home","rtp","rtpzone"))if(configuredCommands.stream().noneMatch(value->normalizeLabel(value).equals(label)))configuredCommands.add(label);
            List<String> defaultCommands=new ArrayList<>(config.getStringList("groups.default.commands"));
            for(String label:List.of("home","rtp","rtpzone"))if(defaultCommands.stream().noneMatch(value->normalizeLabel(value).equals(label)))defaultCommands.add(label);
            config.set("groups.default.commands",defaultCommands);
            config.set("allowed-commands",configuredCommands);
            config.set("config-version",20);
        }
        if(configVersion<21){
            if(configuredCommands.stream().noneMatch(value->normalizeLabel(value).equals("fly")))configuredCommands.add("fly");
            config.set("allowed-commands",configuredCommands);
            config.set("config-version",21);
        }
        if(configVersion<22){
            if(configuredCommands.stream().noneMatch(value->normalizeLabel(value).equals("portal")))configuredCommands.add("portal");
            config.set("allowed-commands",configuredCommands);
            config.set("config-version",22);
        }
        if(configVersion<23){
            if(configuredCommands.stream().noneMatch(value->normalizeLabel(value).equals("baltop")))configuredCommands.add("baltop");
            List<String> defaultCommands=new ArrayList<>(config.getStringList("groups.default.commands"));
            if(defaultCommands.stream().noneMatch(value->normalizeLabel(value).equals("baltop")))defaultCommands.add("baltop");
            config.set("groups.default.commands",defaultCommands);
            config.set("allowed-commands",configuredCommands);
            config.set("config-version",23);
        }
        if(configVersion<24){
            List<String> tpaCommands=List.of("tpa","tpahere","tpaccept","tpdeny","tpacancel","tpatoggle","tpaheretoggle","tpatogglegui");
            for(String label:tpaCommands)if(configuredCommands.stream().noneMatch(value->normalizeLabel(value).equals(label)))configuredCommands.add(label);
            List<String> defaultCommands=new ArrayList<>(config.getStringList("groups.default.commands"));
            for(String label:tpaCommands)if(defaultCommands.stream().noneMatch(value->normalizeLabel(value).equals(label)))defaultCommands.add(label);
            config.set("groups.default.commands",defaultCommands);
            config.set("allowed-commands",configuredCommands);
            config.set("config-version",24);
        }
        if(configVersion<25){
            for(String label:List.of("stats","stat"))if(configuredCommands.stream().noneMatch(value->normalizeLabel(value).equals(label)))configuredCommands.add(label);
            List<String> defaultCommands=new ArrayList<>(config.getStringList("groups.default.commands"));
            for(String label:List.of("stats","stat"))if(defaultCommands.stream().noneMatch(value->normalizeLabel(value).equals(label)))defaultCommands.add(label);
            config.set("groups.default.commands",defaultCommands);
            config.set("allowed-commands",configuredCommands);
            config.set("config-version",25);
        }
        if(configVersion<26){
            for(String label:List.of("leaderboards","leaderboard","lb"))if(configuredCommands.stream().noneMatch(value->normalizeLabel(value).equals(label)))configuredCommands.add(label);
            List<String> defaultCommands=new ArrayList<>(config.getStringList("groups.default.commands"));
            for(String label:List.of("leaderboards","leaderboard","lb"))if(defaultCommands.stream().noneMatch(value->normalizeLabel(value).equals(label)))defaultCommands.add(label);
            config.set("groups.default.commands",defaultCommands);
            config.set("allowed-commands",configuredCommands);
            config.set("config-version",26);
        }
        if(configVersion<27){
            for(String label:List.of("warp","warps"))if(configuredCommands.stream().noneMatch(value->normalizeLabel(value).equals(label)))configuredCommands.add(label);
            List<String> defaultCommands=new ArrayList<>(config.getStringList("groups.default.commands"));
            for(String label:List.of("warp","warps"))if(defaultCommands.stream().noneMatch(value->normalizeLabel(value).equals(label)))defaultCommands.add(label);
            config.set("groups.default.commands",defaultCommands);
            config.set("allowed-commands",configuredCommands);
            config.set("config-version",27);
        }
        if(configVersion<28){
            for(String label:List.of("invsee","otp","endersee"))
                if(configuredCommands.stream().noneMatch(value->normalizeLabel(value).equals(label)))configuredCommands.add(label);
            config.set("allowed-commands",configuredCommands);
            config.set("config-version",28);
        }
        if(configVersion<29){
            for(String label:List.of("gmc","gms","gmsp"))
                if(configuredCommands.stream().noneMatch(value->normalizeLabel(value).equals(label)))configuredCommands.add(label);
            config.set("allowed-commands",configuredCommands);
            config.set("config-version",29);
        }
        if(configVersion<30){
            for(String label:List.of("tp","sc"))
                if(configuredCommands.stream().noneMatch(value->normalizeLabel(value).equals(label)))configuredCommands.add(label);
            config.set("allowed-commands",configuredCommands);
            config.set("config-version",30);
        }
        config.options().copyDefaults(true);
        try { config.save(configFile); }
        catch (IOException e) { plugin.getLogger().warning("Could not update whitelister.yml defaults: " + e.getMessage()); }
        allowedCommands = configuredCommands.stream()
                .map(CommandWhitelistManager::normalizeLabel)
                .filter(label -> !label.isBlank())
                .collect(Collectors.toUnmodifiableSet());
        groupMode = config.getBoolean("settings.group-mode", false);
        defaultGroupCommands = normalizeCommands(config.getStringList("groups.default.commands"));
        Map<String, GroupRule> parsedGroups = new HashMap<>();
        if (config.isConfigurationSection("groups")) {
            for (String groupName : config.getConfigurationSection("groups").getKeys(false)) {
                if (groupName.equalsIgnoreCase("default")) continue;
                String path = "groups." + groupName;
                Set<String> permissions = new HashSet<>(config.getStringList(path + ".permissions"));
                String singlePermission = config.getString(path + ".permission", "").trim();
                if (!singlePermission.isBlank()) permissions.add(singlePermission);
                Set<String> commands = normalizeCommands(config.getStringList(path + ".commands"));
                parsedGroups.put(groupName.toLowerCase(Locale.ROOT), new GroupRule(Set.copyOf(permissions), commands));
            }
        }
        groupRules = Map.copyOf(parsedGroups);
        hideTabComplete = config.getBoolean("settings.hide-tab-complete", true);
        blockedMessage = config.getString("settings.blocked-message", "&cThat command is not on the command whitelist.");
    }

    private Set<String> normalizeCommands(List<String> commands) {
        return commands.stream().map(CommandWhitelistManager::normalizeLabel)
                .filter(label -> !label.isBlank()).collect(Collectors.toUnmodifiableSet());
    }

    private Set<String> allowedFor(Player player) {
        if (!groupMode) return allowedCommands;
        Set<String> result = new HashSet<>(defaultGroupCommands);
        for (GroupRule group : groupRules.values()) {
            if (group.permissions.stream().anyMatch(player::hasPermission)) result.addAll(group.commands);
        }
        return result;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlayerCommand(PlayerCommandPreprocessEvent event) {
        Player player = event.getPlayer();
        if (player.hasPermission(BYPASS_PERMISSION) || player.hasPermission(ADMIN_PERMISSION)) return;

        String message = event.getMessage().trim();
        if (!message.startsWith("/")) return;
        String[] parts = message.substring(1).split("\\s+", 2);
        if (parts.length == 0) return;

        String label = normalizeLabel(parts[0]);
        if (label.equals("fly") && player.hasPermission("ogdontucore.fly")) return;
        if ((label.equals("portal") || label.equals("portals")) && player.hasPermission("ogdonutcore.portals.admin")) return;
        if (label.equals("helperpanel") && hasHelperAccess(player)) return;
        if (label.equals("adminshome") && player.hasPermission("ogdonutcore.homes.admin")) return;
        if (label.equals("comeback") && player.hasPermission("ogdonutcore.comeback")) return;
        if (label.equals("tools") && player.hasPermission("ogdonutcore.tools.admin")) return;
        if (label.equals("selladmin") && player.hasPermission("donutcore.sell.admin")) return;
        if (label.equals("disablelore") && player.hasPermission("donutcore.sell.admin")) return;
        if ((label.equals("odcban") || label.equals("tempban") || label.equals("ban") || label.equals("odcunban") || label.equals("unban")) && hasBanAccess(player)) return;
        if (label.equals("checkban") && hasBanAccess(player)) return;
        if ((label.equals("odcmute") || label.equals("mute") || label.equals("odcunmute") || label.equals("unmute")) && player.hasPermission("ogdonutcore.staff.mute")) return;
        if ((label.equals("invsee") || label.equals("otp")) && (player.hasPermission("ogdonutcore.staff") || player.hasPermission("mod"))) return;
        if (label.equals("gmc") && player.isOp()) return;
        if ((label.equals("gms") || label.equals("gmsp")) && player.hasPermission("ogdonutcore.staff")) return;
        if (label.equals("tp") && player.hasPermission("ogdonutcore.staff")) return;
        if (label.equals("sc") && player.hasPermission("ogdonutcore.sc")) return;
        if (label.equals("endersee") && player.hasPermission("ogdonutcore.endersee")) return;
        if (label.equals("staff") && player.hasPermission("ogdonutcore.staff")) return;
        if (label.equals("offend") && player.hasPermission("ogdonutcore.staff.offend")) return;
        if (label.equals("antiesp") && player.hasPermission("ogdonutcore.antiesp.admin")) return;
        if (label.equals("crate") && player.hasPermission("donutcore.crate.admin")) return;
        if ((label.equals("disablechat") || label.equals("enablechat")) && player.hasPermission("ogdonutcore.chat.admin")) return;
        if (label.equals("auctionhouse") || label.equals("auction") || label.equals("ah")) return;
        if (label.equals("bypasschat") && player.hasPermission("ogdonutcore.chat.bypass")) return;
        if (allowedFor(player).contains(label)) return;

        event.setCancelled(true);
        player.sendMessage(Utils.colorize(blockedMessage));
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onCommandSuggestions(PlayerCommandSendEvent event) {
        Player player = event.getPlayer();
        if (!hideTabComplete || player.hasPermission(BYPASS_PERMISSION)
                || player.hasPermission(ADMIN_PERMISSION)) return;
        Set<String> playerAllowedCommands = allowedFor(player);
        event.getCommands().removeIf(command -> command.contains(":")
                || (!playerAllowedCommands.contains(normalizeLabel(command))
                && !(normalizeLabel(command).equals("fly") && player.hasPermission("ogdontucore.fly"))
                && !((normalizeLabel(command).equals("portal") || normalizeLabel(command).equals("portals")) && player.hasPermission("ogdonutcore.portals.admin"))
                && !(normalizeLabel(command).equals("helperpanel") && hasHelperAccess(player))
                && !(normalizeLabel(command).equals("tools") && player.hasPermission("ogdonutcore.tools.admin"))
                && !(normalizeLabel(command).equals("adminshome") && player.hasPermission("ogdonutcore.homes.admin"))
                && !(normalizeLabel(command).equals("comeback") && player.hasPermission("ogdonutcore.comeback"))
                && !(normalizeLabel(command).equals("selladmin") && player.hasPermission("donutcore.sell.admin"))
                && !(normalizeLabel(command).equals("disablelore") && player.hasPermission("donutcore.sell.admin"))
                && !((normalizeLabel(command).equals("odcban") || normalizeLabel(command).equals("tempban") || normalizeLabel(command).equals("ban") || normalizeLabel(command).equals("odcunban") || normalizeLabel(command).equals("unban")) && hasBanAccess(player))
                && !(normalizeLabel(command).equals("checkban") && hasBanAccess(player))
                && !((normalizeLabel(command).equals("odcmute") || normalizeLabel(command).equals("mute") || normalizeLabel(command).equals("odcunmute") || normalizeLabel(command).equals("unmute")) && player.hasPermission("ogdonutcore.staff.mute"))
                && !((normalizeLabel(command).equals("invsee") || normalizeLabel(command).equals("otp")) && (player.hasPermission("ogdonutcore.staff") || player.hasPermission("mod")))
                && !(normalizeLabel(command).equals("gmc") && player.isOp())
                && !((normalizeLabel(command).equals("gms") || normalizeLabel(command).equals("gmsp")) && player.hasPermission("ogdonutcore.staff"))
                && !(normalizeLabel(command).equals("tp") && player.hasPermission("ogdonutcore.staff"))
                && !(normalizeLabel(command).equals("sc") && player.hasPermission("ogdonutcore.sc"))
                && !(normalizeLabel(command).equals("endersee") && player.hasPermission("ogdonutcore.endersee"))
                && !(normalizeLabel(command).equals("staff") && player.hasPermission("ogdonutcore.staff"))
                && !(normalizeLabel(command).equals("offend") && player.hasPermission("ogdonutcore.staff.offend"))
                && !(normalizeLabel(command).equals("antiesp") && player.hasPermission("ogdonutcore.antiesp.admin"))
                && !(normalizeLabel(command).equals("crate") && player.hasPermission("donutcore.crate.admin"))
                && !((normalizeLabel(command).equals("disablechat") || normalizeLabel(command).equals("enablechat")) && player.hasPermission("ogdonutcore.chat.admin"))
                && !(normalizeLabel(command).equals("auctionhouse") || normalizeLabel(command).equals("auction") || normalizeLabel(command).equals("ah"))
                && !(normalizeLabel(command).equals("bypasschat") && player.hasPermission("ogdonutcore.chat.bypass"))));
    }

    private boolean hasHelperAccess(Player player) {
        return player.hasPermission("ogdonutcore.staff.helper") || player.hasPermission("ogdonutcore.staff");
    }

    private boolean hasBanAccess(Player player) {
        return player.hasPermission("ogdonutcore.staff.ban") || player.hasPermission("mod");
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission(ADMIN_PERMISSION)) {
            sender.sendMessage(Utils.colorize("&cYou don't have permission to manage the command whitelist."));
            return true;
        }
        if (args.length == 1 && args[0].equalsIgnoreCase("reload")) {
            reload();
            sender.sendMessage(Utils.colorize("&aCommand whitelist reloaded (&b" + allowedCommands.size() + " &acommands)."));
            return true;
        }
        if (args.length == 1 && args[0].equalsIgnoreCase("list")) {
            sender.sendMessage(Utils.colorize("&bGlobal commands: &f" + String.join(", ", allowedCommands)));
            sender.sendMessage(Utils.colorize("&bGroup mode: &f" + (groupMode ? "enabled" : "disabled")
                    + "&b. Configured groups: &f" + String.join(", ", groupRules.keySet())));
            return true;
        }
        sender.sendMessage(Utils.colorize("&eUsage: /whitelister <reload|list>"));
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!sender.hasPermission(ADMIN_PERMISSION) || args.length != 1) return List.of();
        String prefix = args[0].toLowerCase(Locale.ROOT);
        return List.of("list", "reload").stream().filter(option -> option.startsWith(prefix)).toList();
    }

    private static String normalizeLabel(String input) {
        String label = input.toLowerCase(Locale.ROOT).trim();
        if (label.startsWith("/")) label = label.substring(1);
        int namespace = label.lastIndexOf(':');
        if (namespace >= 0) label = label.substring(namespace + 1);
        return label;
    }

    private record GroupRule(Set<String> permissions, Set<String> commands) { }
}
