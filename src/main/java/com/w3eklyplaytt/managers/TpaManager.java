package com.w3eklyplaytt.managers;

import com.w3eklyplaytt.utils.Utils;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.time.LocalDate;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Player-to-player teleport requests, confirmations and safe delayed teleports. */
public final class TpaManager implements Listener, CommandExecutor, TabCompleter {
    private final JavaPlugin plugin;
    private final File configFile;
    private final File dataFile;
    private final FileConfiguration config;
    private final FileConfiguration data;
    private final Map<RequestKey, TpaRequest> requests = new HashMap<>();
    private final Map<UUID, MenuView> menus = new HashMap<>();
    private final Map<UUID, PendingTeleport> pending = new HashMap<>();
    private final Map<String, Long> cooldowns = new HashMap<>();
    private final Map<UUID, Integer> dailyCounts = new HashMap<>();
    private LocalDate countsDate = LocalDate.now();
    private static final Pattern MINI_CLICK = Pattern.compile("<click:run_command:[^>]+>(.*?)</click>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

    public TpaManager(JavaPlugin plugin) {
        this.plugin = plugin;
        this.configFile = new File(plugin.getDataFolder(), "tpa.yml");
        this.dataFile = new File(plugin.getDataFolder(), "tpa-data.yml");
        if (!configFile.exists()) plugin.saveResource("tpa.yml", false);
        for (String gui : List.of("tpa-inv.yml", "tpa-here-inv.yml", "tpa-request-inv.yml", "tpa-here-request-inv.yml")) {
            File f = new File(new File(plugin.getDataFolder(), "Gui's"), gui);
            if (!f.exists()) plugin.saveResource("Gui's/" + gui, false);
        }
        config = YamlConfiguration.loadConfiguration(configFile);
        // Apply the requested server-wide cooldown even when upgrading an existing config.
        config.set("tpa.request-cooldown-seconds", 10);
        try { config.save(configFile); }
        catch (IOException exception) { plugin.getLogger().warning("Could not update tpa.yml cooldown: " + exception.getMessage()); }
        if (!dataFile.exists()) {
            try { plugin.getDataFolder().mkdirs(); dataFile.createNewFile(); }
            catch (IOException exception) { throw new IllegalStateException("Could not create tpa-data.yml", exception); }
        }
        data = YamlConfiguration.loadConfiguration(dataFile);
        loadDailyCounts();
        for (String commandName : List.of("tpa", "tpahere", "tpaccept", "tpdeny", "tpacancel", "tpatoggle", "tpaheretoggle", "tpatogglegui")) {
            var command = plugin.getCommand(commandName);
            if (command != null) { command.setExecutor(this); command.setTabCompleter(this); }
        }
        Bukkit.getPluginManager().registerEvents(this, plugin);
        long expireTicks = Math.max(1, config.getLong("data.clear-time", 120)) * 20L;
        Bukkit.getScheduler().runTaskTimer(plugin, this::expireRequests, 20L, Math.min(20L, expireTicks));
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String cmd = label.toLowerCase(Locale.ROOT);
        if (cmd.equals("tpatoggle") || cmd.equals("tpaheretoggle") || cmd.equals("tpatogglegui")) return togglePreference(sender, cmd, args);
        if (!(sender instanceof Player player)) {
            if (args.length >= 2 && (cmd.equals("tpatoggle") || cmd.equals("tpaheretoggle"))) {
                Player target = Bukkit.getPlayerExact(args[0]);
                if (target == null) { sender.sendMessage("That player is not online."); return true; }
                String pref = cmd.equals("tpatoggle") ? "tpa_requests" : "tpa_here_requests";
                Boolean value = explicitBoolean(args[1]);
                if (value == null) { sender.sendMessage("Usage: /" + cmd + " <player> <on|off>"); return true; }
                SettingsManager.syncPreference(target.getUniqueId(), pref, value);
                send(target, config.getString(value ? (cmd.equals("tpatoggle") ? "messages.tpa-toggle-on" : "messages.tpa-here-toggle-on")
                        : (cmd.equals("tpatoggle") ? "messages.tpa-toggle-off" : "messages.tpa-here-toggle-off"), "&aPreference updated."), Map.of());
                sender.sendMessage("Updated " + pref + " for " + target.getName() + " to " + (value ? "on" : "off") + ".");
                return true;
            }
            sender.sendMessage("Players only.");
            return true;
        }
        return switch (cmd) {
            case "tpa" -> requestCommand(player, args, RequestType.TO_PLAYER);
            case "tpahere" -> requestCommand(player, args, RequestType.TO_REQUESTER);
            case "tpaccept" -> acceptCommand(player, args);
            case "tpdeny" -> denyCommand(player, args);
            case "tpacancel" -> cancelCommand(player);
            default -> true;
        };
    }

    private boolean requestCommand(Player sender, String[] args, RequestType type) {
        if (args.length != 1) { tell(sender, "&cUsage: /" + (type == RequestType.TO_PLAYER ? "tpa" : "tpahere") + " <player>"); return true; }
        Player target = Bukkit.getPlayerExact(args[0]);
        if (target == null) { send(sender, config.getString("messages.user-not-found", "&cPlayer not found."), Map.of("%player%", args[0])); return true; }
        if (sender.equals(target)) { send(sender, config.getString("messages.self-teleport", "&cYou cannot teleport to yourself."), Map.of()); return true; }
        refreshDailyCounts();
        int dailyLimit = config.getInt("teleport-limitations", -1);
        if (dailyLimit >= 0 && dailyCounts.getOrDefault(sender.getUniqueId(), 0) >= dailyLimit) {
            send(sender, config.getString("messages.teleport-limit-reached", "&cYou have reached your daily teleport limit."), Map.of("%limit%", Integer.toString(dailyLimit)));
            return true;
        }
        String targetPreference = type == RequestType.TO_PLAYER ? "tpa_requests" : "tpa_here_requests";
        if (!SettingsManager.preferenceEnabled(target.getUniqueId(), targetPreference, true)) {
            send(sender, config.getString(type == RequestType.TO_PLAYER ? "messages.block-tpa-request" : "messages.block-tphere-request", "&cThat player is not accepting requests."), Map.of());
            return true;
        }
        long now = System.currentTimeMillis();
        String cooldownKey = sender.getUniqueId() + ":" + target.getUniqueId() + ":" + type.name();
        long cooldown = Math.max(0, config.getLong("tpa.request-cooldown-seconds", 3)) * 1000L;
        long left = cooldowns.getOrDefault(cooldownKey, 0L) - now;
        if (left > 0) { send(sender, config.getString("messages.request-cooldown", "&cWait before sending another request."), Map.of("%time%", Long.toString((left + 999) / 1000))); return true; }
        cooldowns.put(cooldownKey, now + cooldown);
        if (SettingsManager.preferenceEnabled(sender.getUniqueId(), "tpa_confirm_menu", false)) {
            openOutgoing(sender, target, type);
        } else {
            sendRequest(sender, target, type);
        }
        return true;
    }

    private boolean togglePreference(CommandSender sender, String command, String[] args) {
        Player target;
        String stateArg = null;
        if (args.length == 0 && sender instanceof Player player) target = player;
        else if (args.length == 1 && sender instanceof Player player && explicitBoolean(args[0]) != null) { target = player; stateArg = args[0]; }
        else if ((args.length == 1 || args.length == 2) && (!(sender instanceof Player) || sender.hasPermission("ogdonutcore.tpa.admin"))) {
            target = Bukkit.getPlayerExact(args[0]);
            if (target == null) { sender.sendMessage("That player is not online."); return true; }
            if (args.length == 2) stateArg = args[1];
        } else { sender.sendMessage("Usage: /" + command + " [player] [on|off]"); return true; }
        String key = command.equals("tpatoggle") ? "tpa_requests" : command.equals("tpaheretoggle") ? "tpa_here_requests" : "tpa_confirm_menu";
        boolean old = SettingsManager.preferenceEnabled(target.getUniqueId(), key, false);
        Boolean explicit = explicitBoolean(stateArg);
        boolean enabled = stateArg == null ? !old : explicit != null && explicit;
        if (stateArg != null && explicit == null) { sender.sendMessage("Usage: /" + command + " [player] [on|off]"); return true; }
        SettingsManager.syncPreference(target.getUniqueId(), key, enabled);
        String messageKey = key.equals("tpa_requests") ? (enabled ? "messages.tpa-toggle-on" : "messages.tpa-toggle-off")
                : key.equals("tpa_here_requests") ? (enabled ? "messages.tpa-here-toggle-on" : "messages.tpa-here-toggle-off") : "messages.tpa-gui-toggle";
        send(target, config.getString(messageKey, enabled ? "&aEnabled." : "&cDisabled."), Map.of("%mode%", enabled ? "enabled" : "disabled"));
        if (!target.equals(sender)) sender.sendMessage(Utils.colorize("&aUpdated " + key + " for " + target.getName() + "."));
        return true;
    }

    private Boolean explicitBoolean(String value) {
        if (value == null) return null;
        if (Set.of("on", "true", "yes", "enable", "enabled").contains(value.toLowerCase(Locale.ROOT))) return true;
        if (Set.of("off", "false", "no", "disable", "disabled").contains(value.toLowerCase(Locale.ROOT))) return false;
        return null;
    }

    private void sendRequest(Player sender, Player target, RequestType type) {
        String pref = type == RequestType.TO_PLAYER ? "tpa_requests" : "tpa_here_requests";
        if (!SettingsManager.preferenceEnabled(target.getUniqueId(), pref, true)) {
            send(sender, config.getString(type == RequestType.TO_PLAYER ? "messages.block-tpa-request" : "messages.block-tphere-request", "&cRequests are disabled."), Map.of());
            return;
        }
        RequestKey key = new RequestKey(target.getUniqueId(), sender.getUniqueId(), type);
        long now = System.currentTimeMillis();
        long expires = now + Math.max(1, config.getLong("data.clear-time", 120)) * 1000L;
        requests.put(key, new TpaRequest(key, expires, now));
        String sentKey = type == RequestType.TO_PLAYER ? "messages.sent-request" : "messages.sent-here-request";
        String receiveKey = type == RequestType.TO_PLAYER ? "messages.receive-request" : "messages.receive-here-request";
        send(sender, config.getString(sentKey, "&7Teleport request sent to %player%."), Map.of("%player%", target.getName()));
        sendRequestPrompt(target, sender, type, config.getString(receiveKey, "&7%player% sent you a teleport request."));
        String senderBar = config.getString(type == RequestType.TO_PLAYER ? "messages.tpa-request-sender-actionbar" : "messages.tpa-here-request-sender-actionbar", "");
        String targetBar = config.getString(type == RequestType.TO_PLAYER ? "messages.tpa-request-requester-actionbar" : "messages.tpa-here-request-requester-actionbar", "");
        if (SettingsManager.preferenceEnabled(sender.getUniqueId(), "hotbar_server_messages", true) && !senderBar.isBlank()) sender.sendActionBar(legacy(senderBar.replace("%player%", target.getName())));
        if (SettingsManager.preferenceEnabled(target.getUniqueId(), "hotbar_server_messages", true) && !targetBar.isBlank()) target.sendActionBar(legacy(targetBar.replace("%player%", sender.getName())));
        play(sender, "sounds.information-click", Sound.ENTITY_ENDERMAN_TELEPORT);
        play(target, "sounds.information-click", Sound.ENTITY_ENDERMAN_TELEPORT);
    }

    private void sendRequestPrompt(Player target, Player sender, RequestType type, String configured) {
        String text = configured.replace("%player%", sender.getName()).replace("%world%", worldName(sender.getWorld()));
        Matcher matcher = MINI_CLICK.matcher(text);
        StringBuffer plain = new StringBuffer();
        while (matcher.find()) matcher.appendReplacement(plain, Matcher.quoteReplacement(matcher.group(1)));
        matcher.appendTail(plain);
        target.sendMessage(legacy(plain.toString()));
        String label = type == RequestType.TO_PLAYER ? "[ACCEPT]" : "[ACCEPT HERE]";
        Component accept = Component.text(label).color(NamedTextColor.GREEN)
                .clickEvent(ClickEvent.runCommand("/tpaccept " + sender.getName()));
        Component deny = Component.text(" [DENY]").color(NamedTextColor.RED)
                .clickEvent(ClickEvent.runCommand("/tpdeny " + sender.getName()));
        target.sendMessage(accept.append(deny));
    }

    private boolean acceptCommand(Player target, String[] args) {
        TpaRequest request = findRequest(target, args);
        if (request == null) { send(target, config.getString("messages.no-requests-found", "&cNo teleport requests."), Map.of()); return true; }
        accept(target, request.key);
        return true;
    }

    private boolean denyCommand(Player target, String[] args) {
        TpaRequest request = findRequest(target, args);
        if (request == null) { send(target, config.getString("messages.no-requests-found", "&cNo teleport requests."), Map.of()); return true; }
        deny(target, request.key);
        return true;
    }

    private TpaRequest findRequest(Player target, String[] args) {
        List<TpaRequest> candidates = requests.values().stream().filter(r -> r.key.receiver.equals(target.getUniqueId()))
                .sorted(Comparator.comparingLong((TpaRequest r) -> r.createdAt).reversed()).toList();
        if (args.length == 0) return candidates.isEmpty() ? null : candidates.get(0);
        if (args.length != 1) return null;
        return candidates.stream().filter(r -> {
            Player requester = Bukkit.getPlayer(r.key.requester);
            return requester != null && requester.getName().equalsIgnoreCase(args[0]);
        }).findFirst().orElse(null);
    }

    private boolean cancelCommand(Player player) {
        int before = requests.size();
        requests.values().removeIf(request -> request.key.requester.equals(player.getUniqueId()));
        if (before == requests.size()) send(player, config.getString("messages.cancel-requests-failed", "&cYou have no pending requests."), Map.of());
        else send(player, config.getString("messages.cancel-requests", "&aCancelled your pending requests."), Map.of());
        return true;
    }

    private void accept(Player receiver, RequestKey key) {
        TpaRequest request = requests.remove(key);
        Player requester = Bukkit.getPlayer(key.requester);
        if (request == null || requester == null) { send(receiver, config.getString("messages.non-valid-request", "&cThat request no longer exists."), Map.of()); return; }
        send(receiver, config.getString("messages.accepted-teleport", "&7You accepted this teleport."), Map.of());
        send(requester, config.getString("messages.target-accepted-teleport", "&a%player% accepted your request."), Map.of("%player%", receiver.getName()));
        Player traveler = key.type == RequestType.TO_PLAYER ? requester : receiver;
        Player destination = key.type == RequestType.TO_PLAYER ? receiver : requester;
        beginTeleport(traveler, destination, requester);
    }

    private void deny(Player receiver, RequestKey key) {
        requests.remove(key);
        Player requester = Bukkit.getPlayer(key.requester);
        send(receiver, config.getString("messages.cancelled-request", "&cDeclined %player%'s request."), Map.of("%player%", requestName(key.requester)));
        if (requester != null) send(requester, config.getString("messages.cancelled-request-sender", "&c%player% declined your request."), Map.of("%player%", receiver.getName()));
    }

    private void beginTeleport(Player traveler, Player destination, Player requester) {
        cancelPending(traveler.getUniqueId(), false);
        Location origin = traveler.getLocation().clone();
        int seconds = Math.max(0, plugin.getConfig().getInt("settings.delay-to-teleport-in-seconds", 5));
        PendingTeleport tele = new PendingTeleport(traveler.getUniqueId(), destination.getUniqueId(), requester.getUniqueId(), origin, seconds);
        pending.put(traveler.getUniqueId(), tele);
        tele.task = Bukkit.getScheduler().runTaskTimer(plugin, () -> tickTeleport(tele), 0L, 20L);
    }

    private void tickTeleport(PendingTeleport tele) {
        Player traveler = Bukkit.getPlayer(tele.traveler);
        Player destination = Bukkit.getPlayer(tele.destination);
        if (traveler == null || destination == null || !traveler.isOnline() || !destination.isOnline()) { cancelPending(tele.traveler, true); return; }
        if (!sameBlock(traveler.getLocation(), tele.origin)) { cancelPending(tele.traveler, true); return; }
        if (tele.secondsLeft <= 0) {
            Location at = safeDestination(destination.getLocation());
            if (at == null) { cancelPending(tele.traveler, true); send(traveler, config.getString("messages.non-valid-request", "&cCould not find a safe destination."), Map.of()); return; }
            pending.remove(tele.traveler);
            tele.task.cancel();
            traveler.teleport(at, PlayerTeleportEvent.TeleportCause.PLUGIN);
            play(traveler, "sounds.accept-teleport", Sound.ENTITY_EXPERIENCE_ORB_PICKUP);
            refreshDailyCounts();
            dailyCounts.merge(tele.requester, 1, Integer::sum);
            saveDailyCounts();
            return;
        }
        Map<String, String> vars = Map.of("%time%", Integer.toString(tele.secondsLeft));
        send(traveler, config.getString("messages.teleport-countdown", "&7Teleporting in %time% seconds."), vars);
        traveler.sendActionBar(legacy(config.getString("messages.teleport-countdown-actionbar", "&7Teleporting in %time% seconds.").replace("%time%", Integer.toString(tele.secondsLeft))));
        play(traveler, "sounds.count-down", Sound.BLOCK_TRIPWIRE_CLICK_ON);
        tele.secondsLeft--;
    }

    private Location safeDestination(Location target) {
        Location current = target.clone();
        if (!config.getBoolean("safe-teleport", true)) return current;
        Block feet = current.getBlock();
        if (feet.isPassable() && feet.getRelative(0, 1, 0).isPassable() && feet.getRelative(0, -1, 0).getType().isSolid()) return current;
        World world = target.getWorld();
        int x = target.getBlockX(), z = target.getBlockZ();
        for (int y = Math.min(world.getMaxHeight() - 2, target.getBlockY() + 32); y >= world.getMinHeight() + 1; y--) {
            Block floor = world.getBlockAt(x, y - 1, z);
            Block feetBlock = world.getBlockAt(x, y, z);
            Block headBlock = world.getBlockAt(x, y + 1, z);
            if (floor.getType().isSolid() && feetBlock.isPassable() && headBlock.isPassable()) {
                return new Location(world, x + .5, y, z + .5, target.getYaw(), target.getPitch());
            }
        }
        return null;
    }

    private void openOutgoing(Player player, Player target, RequestType type) {
        String path = type == RequestType.TO_PLAYER ? "Gui's/tpa-inv.yml" : "Gui's/tpa-here-inv.yml";
        FileConfiguration gui = YamlConfiguration.loadConfiguration(new File(plugin.getDataFolder(), path));
        Inventory inventory = buildGui(gui, target, "outgoing");
        menus.put(player.getUniqueId(), new MenuView(inventory, MenuType.OUTGOING, type, target.getUniqueId(), null));
        player.openInventory(inventory);
    }

    private void openIncoming(Player target, RequestKey key) {
        Player requester = Bukkit.getPlayer(key.requester);
        if (requester == null) return;
        String path = key.type == RequestType.TO_PLAYER ? "Gui's/tpa-request-inv.yml" : "Gui's/tpa-here-request-inv.yml";
        FileConfiguration gui = YamlConfiguration.loadConfiguration(new File(plugin.getDataFolder(), path));
        Inventory inventory = buildGui(gui, requester, "incoming");
        menus.put(target.getUniqueId(), new MenuView(inventory, MenuType.INCOMING, key.type, requester.getUniqueId(), key));
        target.openInventory(inventory);
    }

    private Inventory buildGui(FileConfiguration gui, Player target, String mode) {
        int size = gui.getInt("Size", 27);
        if (size < 9 || size > 54 || size % 9 != 0) size = 27;
        Inventory inventory = Bukkit.createInventory(null, size, color(gui.getString("Title", "&8TPA")));
        ConfigurationSection icons = gui.getConfigurationSection("icons");
        if (icons == null) return inventory;
        Map<String, String> replacements = Map.of(
                "%player%", target.getName(),
                "%world%", worldName(target.getWorld()),
                "%is_flying%", target.isFlying() ? "&aYes" : "&cNo"
        );
        for (String id : icons.getKeys(false)) {
            ConfigurationSection icon = icons.getConfigurationSection(id);
            if (icon == null) continue;
            int slot = icon.getInt("slot", -1);
            Material material = Material.matchMaterial(icon.getString("material", "PAPER"));
            if (slot < 0 || slot >= size || material == null || material.isAir()) continue;
            ItemStack item = new ItemStack(material);
            ItemMeta meta = item.getItemMeta();
            if (meta == null) continue;
            String name = replace(icon.getString("display-name", id), replacements);
            meta.setDisplayName(color(name));
            List<String> lore = icon.getStringList("lore").stream().map(line -> color(replace(line, replacements))).toList();
            if (!lore.isEmpty()) meta.setLore(lore);
            if (meta instanceof SkullMeta skull) skull.setOwningPlayer(target);
            item.setItemMeta(meta);
            inventory.setItem(slot, item);
        }
        return inventory;
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        MenuView view = menus.get(player.getUniqueId());
        if (view == null || event.getView().getTopInventory() != view.inventory) return;
        event.setCancelled(true);
        if (event.getClickedInventory() != view.inventory) return;
        FileConfiguration gui = YamlConfiguration.loadConfiguration(new File(plugin.getDataFolder(), view.type == MenuType.OUTGOING
                ? (view.requestType == RequestType.TO_PLAYER ? "Gui's/tpa-inv.yml" : "Gui's/tpa-here-inv.yml")
                : (view.requestType == RequestType.TO_PLAYER ? "Gui's/tpa-request-inv.yml" : "Gui's/tpa-here-request-inv.yml")));
        ConfigurationSection icons = gui.getConfigurationSection("icons");
        if (icons == null) return;
        int slot = event.getRawSlot();
        if (view.type == MenuType.OUTGOING) {
            if (slot == icons.getInt("cancel-icon.slot", 10)) { menus.remove(player.getUniqueId()); player.closeInventory(); return; }
            if (slot == icons.getInt("confirm-icon.slot", 16)) {
                Player target = Bukkit.getPlayer(view.target);
                menus.remove(player.getUniqueId()); player.closeInventory();
                if (target == null) { send(player, config.getString("messages.user-not-found", "&cPlayer not found."), Map.of("%player%", requestName(view.target))); return; }
                sendRequest(player, target, view.requestType);
            }
            return;
        }
        if (slot == icons.getInt("cancel-icon.slot", 10)) { menus.remove(player.getUniqueId()); player.closeInventory(); deny(player, view.requestKey); }
        else if (slot == icons.getInt("confirm-icon.slot", 16)) { menus.remove(player.getUniqueId()); player.closeInventory(); accept(player, view.requestKey); }
    }

    @EventHandler public void onInventoryDrag(InventoryDragEvent event) {
        if (event.getWhoClicked() instanceof Player player) {
            MenuView view = menus.get(player.getUniqueId());
            if (view != null && event.getView().getTopInventory() == view.inventory) event.setCancelled(true);
        }
    }

    @EventHandler public void onInventoryClose(InventoryCloseEvent event) {
        if (event.getPlayer() instanceof Player player) {
            MenuView view = menus.get(player.getUniqueId());
            if (view != null && event.getInventory() == view.inventory) menus.remove(player.getUniqueId());
        }
    }

    @EventHandler public void onMove(PlayerMoveEvent event) {
        PendingTeleport tele = pending.get(event.getPlayer().getUniqueId());
        if (tele != null && event.getTo() != null && !sameBlock(event.getFrom(), event.getTo())) cancelPending(tele.traveler, true);
    }

    @EventHandler public void onDamage(EntityDamageEvent event) {
        if (event.getEntity() instanceof Player player && pending.containsKey(player.getUniqueId())) cancelPending(player.getUniqueId(), true);
    }

    @EventHandler public void onQuit(PlayerQuitEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        menus.remove(id);
        cancelPending(id, false);
        requests.values().removeIf(request -> request.key.requester.equals(id) || request.key.receiver.equals(id));
    }

    private void cancelPending(UUID id, boolean message) {
        PendingTeleport tele = pending.remove(id);
        if (tele == null) return;
        if (tele.task != null) tele.task.cancel();
        Player player = Bukkit.getPlayer(id);
        if (player != null && message) {
            send(player, config.getString("messages.teleport-cancelled", "&cTeleportation cancelled."), Map.of());
            player.sendActionBar(legacy(config.getString("messages.teleport-movement-cancellation-action-bar", "&cTeleportation has been cancelled because you moved.")));
            play(player, "sounds.error", Sound.ENTITY_VILLAGER_NO);
        }
    }

    private void expireRequests() {
        long now = System.currentTimeMillis();
        List<RequestKey> expired = requests.values().stream().filter(r -> r.expiresAt <= now).map(r -> r.key).toList();
        for (RequestKey key : expired) {
            requests.remove(key);
            Player player = Bukkit.getPlayer(key.receiver);
            if (player != null) send(player, config.getString("messages.non-valid-request", "&cTeleport request expired."), Map.of());
        }
        cooldowns.entrySet().removeIf(entry -> entry.getValue() <= now);
    }

    private boolean sameBlock(Location a, Location b) {
        return a.getWorld() == b.getWorld() && a.getBlockX() == b.getBlockX() && a.getBlockY() == b.getBlockY() && a.getBlockZ() == b.getBlockZ();
    }

    private String worldName(World world) { return config.getString("world-nicknames." + world.getName(), world.getName()); }
    private String requestName(UUID id) { Player p = Bukkit.getPlayer(id); String name = p == null ? Bukkit.getOfflinePlayer(id).getName() : p.getName(); return name == null ? "player" : name; }
    private String replace(String text, Map<String, String> replacements) { for (var entry : replacements.entrySet()) text = text.replace(entry.getKey(), entry.getValue()); return text; }
    private String color(String input) { return Utils.colorize(input == null ? "" : input); }
    private Component legacy(String input) { return LegacyComponentSerializer.legacySection().deserialize(color(input)); }
    private void tell(Player player, String text) { player.sendMessage(legacy(text)); }
    private void send(Player player, String template, Map<String, String> replacements) { if (player != null && template != null && !template.isBlank()) player.sendMessage(legacy(replace(template, replacements))); }
    private void play(Player player, String key, Sound fallback) {
        if (!SettingsManager.preferenceEnabled(player.getUniqueId(), "sounds_notifications", true)) return;
        try { player.playSound(player.getLocation(), Sound.valueOf(config.getString(key, fallback.name())), 1f, 1f); }
        catch (IllegalArgumentException exception) { player.playSound(player.getLocation(), fallback, 1f, 1f); }
    }

    private void loadDailyCounts() {
        String today = countsDate.toString();
        ConfigurationSection section = data.getConfigurationSection("daily." + today);
        if (section == null) return;
        for (String id : section.getKeys(false)) try { dailyCounts.put(UUID.fromString(id), section.getInt(id)); }
        catch (IllegalArgumentException ignored) { }
    }

    private void saveDailyCounts() {
        refreshDailyCounts();
        String today = countsDate.toString();
        for (var entry : dailyCounts.entrySet()) data.set("daily." + today + "." + entry.getKey(), entry.getValue());
        for (String date : new HashSet<>(data.getConfigurationSection("daily") == null ? Set.of() : data.getConfigurationSection("daily").getKeys(false))) {
            if (!date.equals(today)) data.set("daily." + date, null);
        }
        try { data.save(dataFile); } catch (IOException exception) { plugin.getLogger().warning("Could not save TPA daily limits: " + exception.getMessage()); }
    }

    private void refreshDailyCounts() {
        LocalDate today = LocalDate.now();
        if (!today.equals(countsDate)) { countsDate = today; dailyCounts.clear(); }
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        String cmd = alias.toLowerCase(Locale.ROOT);
        if ((cmd.equals("tpa") || cmd.equals("tpahere")) && args.length == 1) {
            return Bukkit.getOnlinePlayers().stream().filter(p -> !p.equals(sender)).map(Player::getName)
                    .filter(name -> name.toLowerCase(Locale.ROOT).startsWith(args[0].toLowerCase(Locale.ROOT))).sorted().collect(Collectors.toList());
        }
        if ((Set.of("tpaccept", "tpdeny").contains(cmd) && args.length == 1) || (Set.of("tpatoggle", "tpaheretoggle", "tpatogglegui").contains(cmd) && args.length == 1 && !(sender instanceof Player))) {
            return Bukkit.getOnlinePlayers().stream().map(Player::getName)
                    .filter(name -> name.toLowerCase(Locale.ROOT).startsWith(args[0].toLowerCase(Locale.ROOT))).sorted().collect(Collectors.toList());
        }
        if (Set.of("tpatoggle", "tpaheretoggle", "tpatogglegui").contains(cmd) && args.length == 2) return List.of("on", "off");
        return List.of();
    }

    private record RequestKey(UUID receiver, UUID requester, RequestType type) { }
    private record TpaRequest(RequestKey key, long expiresAt, long createdAt) { }
    private enum RequestType { TO_PLAYER, TO_REQUESTER }
    private enum MenuType { OUTGOING, INCOMING }
    private record MenuView(Inventory inventory, MenuType type, RequestType requestType, UUID target, RequestKey requestKey) { }
    private static final class PendingTeleport {
        final UUID traveler, destination, requester;
        final Location origin;
        int secondsLeft;
        BukkitTask task;
        PendingTeleport(UUID traveler, UUID destination, UUID requester, Location origin, int secondsLeft) {
            this.traveler = traveler; this.destination = destination; this.requester = requester; this.origin = origin; this.secondsLeft = secondsLeft;
        }
    }
}
