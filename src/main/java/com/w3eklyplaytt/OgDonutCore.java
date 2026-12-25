package com.w3eklyplaytt;

import com.w3eklyplaytt.commands.BalCommand;
import com.w3eklyplaytt.commands.BuildModeCommand;
import com.w3eklyplaytt.commands.GameModeShortcutCommand;
import com.w3eklyplaytt.commands.StaffUtilityCommands;
import com.w3eklyplaytt.commands.HelperPanelCommand;
import com.w3eklyplaytt.commands.DelSpawnCommand;
import com.w3eklyplaytt.commands.DisablePayCommand;
import com.w3eklyplaytt.commands.MobSpawnCommand;
import com.w3eklyplaytt.commands.NameChangerCommand;
import com.w3eklyplaytt.commands.StaffCommand;
import com.w3eklyplaytt.commands.OffendCommand;
import com.w3eklyplaytt.commands.EcoCommand;
import com.w3eklyplaytt.commands.PayCommand;
import com.w3eklyplaytt.commands.SetSpawnCommand;
import com.w3eklyplaytt.commands.SpawnCommand;
import com.w3eklyplaytt.commands.SpawnListCommand;
import com.w3eklyplaytt.economy.EcoManager;
import com.w3eklyplaytt.economy.OgDonutEconomyProvider;
import net.milkbowl.vault.economy.Economy;
import org.bukkit.plugin.ServicePriority;
import com.w3eklyplaytt.gui.SpawnGUIListener;
import com.w3eklyplaytt.listeners.PlayerListener;
import com.w3eklyplaytt.managers.PluginManager;
import com.w3eklyplaytt.managers.CommandWhitelistManager;
import com.w3eklyplaytt.managers.LeaderboardManager;
import com.w3eklyplaytt.managers.BaltopManager;
import com.w3eklyplaytt.managers.MobSpawnManager;
import com.w3eklyplaytt.managers.SpawnTeleportManager;
import com.w3eklyplaytt.managers.WorldProtectionManager;
import com.w3eklyplaytt.placeholders.OgDonutPlaceholders;
import com.w3eklyplaytt.managers.SpawnManager;
import com.w3eklyplaytt.managers.StaffModerationManager;
import com.w3eklyplaytt.managers.StaffOfflineToolsManager;
import com.w3eklyplaytt.managers.StaffDisguiseManager;
import com.w3eklyplaytt.managers.AdvancementAnnouncementManager;
import com.w3eklyplaytt.managers.CrateManager;
import com.w3eklyplaytt.managers.ShopManager;
import com.w3eklyplaytt.managers.AuctionManager;
import com.w3eklyplaytt.managers.AntiDdosManager;
import com.w3eklyplaytt.managers.AntiEspManager;
import com.w3eklyplaytt.managers.VoiceChatModerationManager;
import com.w3eklyplaytt.managers.SellManager;
import com.w3eklyplaytt.managers.ToolsManager;
import com.w3eklyplaytt.managers.SettingsManager;
import com.w3eklyplaytt.managers.SettingsEffectsManager;
import com.w3eklyplaytt.managers.SocialChatManager;
import com.w3eklyplaytt.managers.CombatManager;
import com.w3eklyplaytt.managers.EnderChestManager;
import com.w3eklyplaytt.managers.BillfordManager;
import com.w3eklyplaytt.managers.DoubleJumpManager;
import com.w3eklyplaytt.managers.HomeManager;
import com.w3eklyplaytt.managers.ComebackCinematicManager;
import com.w3eklyplaytt.managers.TeamManager;
import com.w3eklyplaytt.managers.RtpManager;
import com.w3eklyplaytt.managers.FlyManager;
import com.w3eklyplaytt.managers.PortalManager;
import com.w3eklyplaytt.managers.TpaManager;
import com.w3eklyplaytt.managers.StatsManager;
import com.w3eklyplaytt.managers.LeaderboardsMenuManager;
import com.w3eklyplaytt.managers.SpawnerManager;
import com.w3eklyplaytt.managers.WarpManager;
import org.bukkit.plugin.java.JavaPlugin;

public class OgDonutCore extends JavaPlugin {

    private OgDonutPlaceholders placeholderExpansion;
    private OgDonutPlaceholders donutcorePlaceholderExpansion;
    private StaffCommand staffCommand;
    private StaffDisguiseManager staffDisguiseManager;
    private CrateManager crateManager;
    private SpawnerManager spawnerManager;
    private ComebackCinematicManager comebackCinematicManager;
    private TeamManager teamManager;
    private StatsManager statsManager;
    private SettingsEffectsManager settingsEffectsManager;
    private VoiceChatModerationManager voiceChatModerationManager;
    private AntiEspManager antiEspManager;

    @Override
    public void onEnable() {

        // Initialize managers
        PluginManager.getInstance().initialize();
        SpawnManager.getInstance().initialize(this);
        EcoManager.getInstance().initialize(this);
        LeaderboardManager.getInstance().initialize(this);
        new BaltopManager(this);
        MobSpawnManager mobSpawnManager = new MobSpawnManager(this);
        mobSpawnManager.initialize();
        getServer().getServicesManager().register(
                Economy.class, new OgDonutEconomyProvider(), this, ServicePriority.Highest);
        getLogger().info("Registered OgDonutCore as the Vault economy provider.");
        voiceChatModerationManager = new VoiceChatModerationManager(this);
        CommandWhitelistManager.register(this);
        new AntiDdosManager(this);
        new WarpManager(this);
        new AdvancementAnnouncementManager(this);
        crateManager = new CrateManager(this);
        getCommand("crate").setExecutor(crateManager);
        getCommand("crate").setTabCompleter(crateManager);
        ShopManager shopManager = new ShopManager(this);
        getCommand("shop").setExecutor(shopManager);
        getCommand("shop").setTabCompleter(shopManager);
        new AuctionManager(this);
        SellManager sellManager = new SellManager(this);
        new ToolsManager(this, sellManager);
        for (String sellCommand : java.util.List.of("sell", "sellmultipler", "sellhistory", "selladmin", "worth")) {
            getCommand(sellCommand).setExecutor(sellManager);
            getCommand(sellCommand).setTabCompleter(sellManager);
        }
        getCommand("disablelore").setExecutor(sellManager);
        getCommand("disablelore").setTabCompleter(sellManager);
        SettingsManager settingsManager = new SettingsManager(this);
        getCommand("settings").setExecutor(settingsManager);
        getCommand("settingsapply").setExecutor(settingsManager);
        if (getServer().getPluginManager().isPluginEnabled("packetevents")) {
            try { settingsEffectsManager = new SettingsEffectsManager(this); }
            catch (RuntimeException | LinkageError exception) {
                getLogger().warning("Per-player particle and explosion sound settings are unavailable: " + exception.getMessage());
            }
            try {
                antiEspManager = new AntiEspManager(this);
                getCommand("antiesp").setExecutor(antiEspManager);
            } catch (RuntimeException | LinkageError exception) {
                antiEspManager = null;
                getLogger().severe("Could not initialize anti-ESP protection: " + exception.getMessage());
            }
        } else getLogger().warning("Totem/explosion effects and anti-ESP protection require PacketEvents.");
        statsManager = new StatsManager(this);
        new LeaderboardsMenuManager(this);
        StaffModerationManager staffModeration = new StaffModerationManager(this);
        new SocialChatManager(this, staffModeration);
        new TpaManager(this);
        spawnerManager = new SpawnerManager(this, sellManager);
        CombatManager combatManager = new CombatManager(this);
        getServer().getPluginManager().registerEvents(combatManager, this);
        EnderChestManager enderChestManager = new EnderChestManager(this);
        getServer().getPluginManager().registerEvents(enderChestManager, this);
        getCommand("enderchest").setExecutor(enderChestManager);
        getCommand("endersee").setExecutor(enderChestManager);
        getCommand("endersee").setTabCompleter(enderChestManager);
        StaffOfflineToolsManager staffOfflineToolsManager = new StaffOfflineToolsManager(this);
        for (String commandName : java.util.List.of("invsee", "otp")) {
            getCommand(commandName).setExecutor(staffOfflineToolsManager);
            getCommand(commandName).setTabCompleter(staffOfflineToolsManager);
        }
        BillfordManager billfordManager = new BillfordManager(this);
        getServer().getPluginManager().registerEvents(billfordManager, this);
        getCommand("billford").setExecutor(billfordManager);
        getCommand("billford").setTabCompleter(billfordManager);
        RtpManager rtpManager = new RtpManager(this);
        FlyManager flyManager = new FlyManager(this);
        getServer().getPluginManager().registerEvents(flyManager, this);
        getCommand("fly").setExecutor(flyManager);
        DoubleJumpManager doubleJumpManager = new DoubleJumpManager(this, rtpManager, flyManager);
        getServer().getPluginManager().registerEvents(doubleJumpManager, this);
        new PortalManager(this);
        comebackCinematicManager = new ComebackCinematicManager(this);
        getServer().getPluginManager().registerEvents(comebackCinematicManager, this);
        getCommand("comeback").setExecutor(comebackCinematicManager);
        teamManager = new TeamManager(this);
        getServer().getPluginManager().registerEvents(teamManager, this);
        getCommand("team").setExecutor(teamManager);
        getCommand("team").setTabCompleter(teamManager);
        getCommand("teamchat").setExecutor(teamManager);
        getCommand("teamchat").setTabCompleter(teamManager);
        HomeManager homeManager = new HomeManager(this, teamManager);
        getServer().getPluginManager().registerEvents(homeManager, this);
        getCommand("homes").setExecutor(homeManager);
        getCommand("homes").setTabCompleter(homeManager);
        getCommand("adminshome").setExecutor(homeManager);
        getCommand("adminshome").setTabCompleter(homeManager);

        // Register listeners
        getServer().getPluginManager().registerEvents(new PlayerListener(), this);
        com.w3eklyplaytt.gui.SpawnGUI.initialize(this);
        SpawnTeleportManager spawnTeleportManager = new SpawnTeleportManager(this);
        getServer().getPluginManager().registerEvents(new SpawnGUIListener(spawnTeleportManager), this);
        WorldProtectionManager worldProtection = new WorldProtectionManager(this);
        getCommand("buildmode").setExecutor(new BuildModeCommand(worldProtection));

        // Register spawn commands
        SpawnCommand spawnCmd = new SpawnCommand(spawnTeleportManager);
        getCommand("spawn").setExecutor(spawnCmd);
        getCommand("spawn").setTabCompleter(spawnCmd);
        getCommand("afk").setExecutor(spawnCmd);
        getCommand("afk").setTabCompleter(spawnCmd);

        SetSpawnCommand setSpawnCmd = new SetSpawnCommand();
        getCommand("setspawn").setExecutor(setSpawnCmd);

        DelSpawnCommand delSpawnCmd = new DelSpawnCommand();
        getCommand("delspawn").setExecutor(delSpawnCmd);
        getCommand("delspawn").setTabCompleter(delSpawnCmd);

        getCommand("spawnlist").setExecutor(new SpawnListCommand());

        // Register economy commands
        BalCommand balCmd = new BalCommand();
        getCommand("bal").setExecutor(balCmd);
        getCommand("bal").setTabCompleter(balCmd);

        PayCommand payCmd = new PayCommand();
        getCommand("pay").setExecutor(payCmd);
        getCommand("pay").setTabCompleter(payCmd);

        getCommand("disablepay").setExecutor(new DisablePayCommand());
        getCommand("mobspawn").setExecutor(new MobSpawnCommand(mobSpawnManager));
        getCommand("namechanger").setExecutor(new NameChangerCommand(this));
        GameModeShortcutCommand gameModeShortcut = new GameModeShortcutCommand();
        for (String commandName : java.util.List.of("gmc", "gms", "gmsp"))
            getCommand(commandName).setExecutor(gameModeShortcut);
        StaffUtilityCommands staffUtilityCommands = new StaffUtilityCommands();
        for (String commandName : java.util.List.of("tp", "sc")) {
            getCommand(commandName).setExecutor(staffUtilityCommands);
            getCommand(commandName).setTabCompleter(staffUtilityCommands);
        }

        if (voiceChatModerationManager != null) voiceChatModerationManager.setMuteCheck(staffModeration::isMuted);
        if (getServer().getPluginManager().isPluginEnabled("packetevents")) {
            try { staffDisguiseManager = new StaffDisguiseManager(this); }
            catch (RuntimeException | LinkageError exception) {
                getLogger().warning("Staff name hide is unavailable: " + exception.getMessage());
            }
        }
        staffCommand = new StaffCommand(this, staffModeration, staffDisguiseManager);
        getCommand("staff").setExecutor(staffCommand);
        getCommand("helperpanel").setExecutor(new HelperPanelCommand(staffCommand));
        OffendCommand offendCommand = new OffendCommand(staffModeration);
        getCommand("offend").setExecutor(offendCommand);
        getCommand("offend").setTabCompleter(offendCommand);

        EcoCommand ecoCmd = new EcoCommand(this);
        getCommand("eco").setExecutor(ecoCmd);
        getCommand("eco").setTabCompleter(ecoCmd);

        if (getServer().getPluginManager().getPlugin("PlaceholderAPI") != null) {
            placeholderExpansion = new OgDonutPlaceholders(this);
            if (placeholderExpansion.register()) {
                getLogger().info("Registered OgDonutCore PlaceholderAPI expansion (odc).");
            } else {
                getLogger().warning("Could not register the OgDonutCore PlaceholderAPI expansion.");
            }
            donutcorePlaceholderExpansion = new OgDonutPlaceholders(this, "donutcore");
            if (donutcorePlaceholderExpansion.register()) {
                getLogger().info("Registered the DonutCore stats placeholder alias.");
            }
        }

        getLogger().info(getDescription().getName() + " has been enabled!");
    }

    @Override
    public void onDisable() {
        if (voiceChatModerationManager != null) voiceChatModerationManager.close();
        if (antiEspManager != null) antiEspManager.close();
        if (comebackCinematicManager != null) comebackCinematicManager.shutdown();
        if (crateManager != null) crateManager.close();
        if (spawnerManager != null) spawnerManager.close();
        if (statsManager != null) statsManager.shutdown();
        if (staffCommand != null) staffCommand.shutdown();
        if (staffDisguiseManager != null) staffDisguiseManager.close();
        if (settingsEffectsManager != null) settingsEffectsManager.close();
        if (placeholderExpansion != null) {
            placeholderExpansion.unregister();
            placeholderExpansion = null;
        }
        if (donutcorePlaceholderExpansion != null) {
            donutcorePlaceholderExpansion.unregister();
            donutcorePlaceholderExpansion = null;
        }
        getLogger().info(getDescription().getName() + " has been disabled!");
    }

    public CrateManager getCrateManager() { return crateManager; }
    public TeamManager getTeamManager() { return teamManager; }
}
