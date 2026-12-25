package com.w3eklyplaytt.managers;

import com.w3eklyplaytt.utils.Utils;
import me.clip.placeholderapi.PlaceholderAPI;
import net.milkbowl.vault.chat.Chat;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.*;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.player.*;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.io.File;
import java.io.IOException;
import java.util.*;
import java.util.regex.Pattern;

/** Public chat, private messages, information menus and night vision. */
public final class SocialChatManager implements Listener, CommandExecutor, TabCompleter {
    private final JavaPlugin plugin;
    private final StaffModerationManager moderation;
    private final File messagesFile, stateFile;
    private YamlConfiguration messages, state;
    private final Map<UUID, UUID> replies = new HashMap<>();
    private final Map<UUID, SpamState> spamStates = new HashMap<>();
    private final Set<UUID> bypass = new HashSet<>();
    private final Set<String> guiTitles = new HashSet<>();
    private final Map<UUID, String> openGuis = new HashMap<>();
    private static final Pattern EMAIL = Pattern.compile("(?i)\\b[\\w.+-]+@[\\w.-]+\\.[a-z]{2,}\\b");
    private static final Pattern IPV4 = Pattern.compile("\\b(?:\\d{1,3}\\.){3}\\d{1,3}\\b");
    private static final Pattern PHONE = Pattern.compile("(?<!\\w)(?:\\+?\\d[ .()-]?){8,15}(?!\\w)");

    public SocialChatManager(JavaPlugin plugin, StaffModerationManager moderation) {
        this.plugin = plugin;
        this.moderation = moderation;
        this.messagesFile = new File(plugin.getDataFolder(), "messages.yml");
        this.stateFile = new File(plugin.getDataFolder(), "social-chat.yml");
        saveDefault("messages.yml"); saveDefault("media-gui.yml"); saveDefault("rules-gui.yml"); saveDefault("help-gui.yml");
        reload();
        state = YamlConfiguration.loadConfiguration(stateFile);
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        for (String cmd : List.of("nv", "nightvision", "media", "discord", "rules", "help", "store", "msg", "message", "reply", "r", "togglechat", "msgtoggle", "disablechat", "enablechat", "bypasschat")) {
            PluginCommand c = plugin.getCommand(cmd);
            if (c != null) { c.setExecutor(this); c.setTabCompleter(this); }
        }
    }
    private void saveDefault(String name) {
        File f = new File(plugin.getDataFolder(), name);
        if (!f.exists()) { plugin.getDataFolder().mkdirs(); plugin.saveResource(name, false); }
    }
    private void reload() { messages = YamlConfiguration.loadConfiguration(messagesFile); }
    private void saveState() { try { state.save(stateFile); } catch (IOException e) { plugin.getLogger().warning("Could not save social chat preferences: " + e.getMessage()); } }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onChat(AsyncPlayerChatEvent event) {
        event.setCancelled(true);
        Player sender = event.getPlayer();
        String raw = event.getMessage();
        Bukkit.getScheduler().runTask(plugin, () -> handlePublicChat(sender, raw));
    }
    private void handlePublicChat(Player sender, String raw) {
        if (!sender.isOnline()) return;
        boolean staffBypass = bypass.contains(sender.getUniqueId());
        if (moderation.isMuted(sender)) {
            sender.sendMessage(moderation.mutedMessage());
            return;
        }
        if (!state.getBoolean("players." + sender.getUniqueId() + ".public-chat", true)) return;
        if (!staffBypass && !sender.hasPermission("ogdonutcore.chat.bypass") && isSpam(sender, raw)) {
            feedback(sender, "chat-filter-spam");
            return;
        }
        if (!staffBypass && messages.getBoolean("chat.filters.doxx.enabled", true)
                && (EMAIL.matcher(raw).find() || IPV4.matcher(raw).find() || PHONE.matcher(raw).find())) {
            feedback(sender, "chat-filter-doxx"); return;
        }
        if (!staffBypass && blockedByList(raw, "chat.filters.swear.words") && messages.getBoolean("chat.filters.swear.enabled", true)) {
            feedback(sender, "chat-filter-swear"); return;
        }
        if (!staffBypass && messages.getBoolean("chat.filters.swear.enabled", true)
                && blockedByRegex(raw, "chat.filters.swear.regex")) {
            feedback(sender, "chat-filter-swear"); return;
        }
        if (!staffBypass && blockedByList(raw, "chat.filters.leak.words") && messages.getBoolean("chat.filters.leak.enabled", true)) {
            feedback(sender, "chat-filter-leak"); return;
        }
        String rank = rankPrefix(sender);
        String line = messages.getString("chat.format", "%luckperms_prefix%[%player%]: &f%message%")
                .replace("%luckperms_prefix%", rank).replace("%player%", sender.getName()).replace("%name%", sender.getName()).replace("%message%", raw).replace("%prefix%", rank);
        if (Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")) line = PlaceholderAPI.setPlaceholders(sender, line);
        Component rendered = LegacyComponentSerializer.legacySection().deserialize(Utils.colorize(line.replace("&#", "#")));
        Bukkit.getOnlinePlayers().stream()
                .filter(p -> state.getBoolean("players." + p.getUniqueId() + ".public-chat", true))
                .forEach(p -> p.sendMessage(rendered));
    }
    private String rankPrefix(Player player) {
        Chat vaultChat = Bukkit.getServicesManager().load(Chat.class);
        if (vaultChat != null) {
            String prefix = vaultChat.getPlayerPrefix(player);
            if (prefix != null && !prefix.isBlank()) return prefix;
        }
        if (Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")) {
            String prefix = PlaceholderAPI.setPlaceholders(player, "%luckperms_prefix%");
            if (!prefix.equalsIgnoreCase("%luckperms_prefix%")) return prefix;
        }
        return player.getDisplayName().equals(player.getName()) ? "" : player.getDisplayName().replace(player.getName(), "").trim();
    }
    private boolean blockedByList(String text, String path) {
        for (String term : messages.getStringList(path)) if (!term.isBlank() && Pattern.compile("(?i)(?<![\\p{L}\\p{N}])" + Pattern.quote(term) + "(?![\\p{L}\\p{N}])").matcher(text).find()) return true;
        return false;
    }
    private boolean blockedByRegex(String text, String path) {
        for (String expression : messages.getStringList(path)) {
            if (expression == null || expression.isBlank()) continue;
            try {
                if (Pattern.compile(expression, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE).matcher(text).find()) return true;
            } catch (java.util.regex.PatternSyntaxException exception) {
                plugin.getLogger().warning("Ignoring invalid chat filter regex at " + path + ": " + exception.getDescription());
            }
        }
        return false;
    }
    private boolean isSpam(Player player, String raw) {
        if (!messages.getBoolean("chat.filters.spam.enabled", true)) return false;
        long now = System.currentTimeMillis();
        long minInterval = Math.max(0L, messages.getLong("chat.filters.spam.min-interval-ms", 750L));
        long repeatWindow = Math.max(1L, messages.getLong("chat.filters.spam.repeat-window-seconds", 5L)) * 1000L;
        int repeatLimit = Math.max(1, messages.getInt("chat.filters.spam.max-identical-messages", 2));
        String normalized = raw.strip().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
        SpamState previous = spamStates.get(player.getUniqueId());
        if (previous != null && now - previous.lastSentAt < minInterval) return true;

        int repeats = previous != null && now - previous.lastSentAt <= repeatWindow
                && previous.normalizedMessage.equals(normalized) ? previous.repeats + 1 : 1;
        if (repeats > repeatLimit) return true;
        spamStates.put(player.getUniqueId(), new SpamState(now, normalized, repeats));
        return false;
    }
    @EventHandler public void onQuit(PlayerQuitEvent e) { bypass.remove(e.getPlayer().getUniqueId()); replies.remove(e.getPlayer().getUniqueId()); spamStates.remove(e.getPlayer().getUniqueId()); }

    @EventHandler public void onGuiClick(InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player p)) return;
        String gui = openGuis.get(p.getUniqueId()); if (gui == null) return;
        if (!guiTitles.contains(e.getView().getTitle())) return;
        e.setCancelled(true);
        if (e.getRawSlot() >= e.getView().getTopInventory().getSize()) return;
        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(new File(plugin.getDataFolder(), gui + "-gui.yml"));
        ConfigurationSection items = cfg.getConfigurationSection("items"); if (items == null) return;
        for (String key : items.getKeys(false)) {
            ConfigurationSection item = items.getConfigurationSection(key);
            if (item != null && item.getInt("slot", -1) == e.getRawSlot()) {
                String command = item.getString("command", "").trim();
                if (!command.isBlank()) { p.closeInventory(); Bukkit.dispatchCommand(p, command.replaceFirst("^/", "")); }
                break;
            }
        }
    }
    @EventHandler public void onGuiClose(InventoryCloseEvent e) { if (e.getPlayer() instanceof Player p && openGuis.containsKey(p.getUniqueId()) && guiTitles.contains(e.getView().getTitle())) openGuis.remove(p.getUniqueId()); }

    @Override public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String cmd = label.toLowerCase(Locale.ROOT);
        if (cmd.equals("disablechat") || cmd.equals("enablechat")) {
            if (!sender.hasPermission("ogdonutcore.chat.admin")) { feedback(sender, "no-permission"); return true; }
            if (args.length != 1) { sender.sendMessage(Utils.colorize("&cUsage: /" + cmd + " <player>")); return true; }
            OfflinePlayer target = Bukkit.getOfflinePlayer(args[0]); String path = "players." + target.getUniqueId() + ".public-chat";
            boolean enabled = cmd.equals("enablechat");
            state.set(path, enabled); saveState();
            if (target.getPlayer() != null) feedback(target.getPlayer(), enabled ? "chat-enabled" : "chat-disabled-by-staff");
            sender.sendMessage(Utils.colorize((enabled ? "&aEnabled" : "&aDisabled") + " public chat for " + (target.getName() == null ? args[0] : target.getName()) + ".")); return true;
        }
        if (cmd.equals("bypasschat")) {
            if (!(sender instanceof Player p)) { sender.sendMessage("This command can only be used in game."); return true; }
            if (!p.hasPermission("ogdonutcore.chat.bypass")) { feedback(p, "no-permission"); return true; }
            if (!bypass.add(p.getUniqueId())) bypass.remove(p.getUniqueId());
            feedback(p, bypass.contains(p.getUniqueId()) ? "chat-bypass-enabled" : "chat-bypass-disabled"); return true;
        }
        if (cmd.equals("togglechat")) {
            Player target = preferenceTarget(sender, args); if (target == null) return true;
            String path = "players." + target.getUniqueId() + ".public-chat";
            boolean enabled = requestedPreference(args, target, path);
            SettingsManager.syncPreference(target.getUniqueId(), "public_chat", enabled);
            feedback(target, enabled ? "chat-enabled" : "chat-disabled");
            if (!target.equals(sender)) sender.sendMessage(Utils.colorize(enabled ? "&aPublic chat enabled for " + target.getName() + "." : "&ePublic chat disabled for " + target.getName() + "."));
            return true;
        }
        if (cmd.equals("msgtoggle")) {
            Player target = preferenceTarget(sender, args); if (target == null) return true;
            String path = "players." + target.getUniqueId() + ".private-messages";
            boolean enabled = requestedPreference(args, target, path);
            SettingsManager.syncPreference(target.getUniqueId(), "private_messages", enabled);
            feedback(target, enabled ? "messages-enabled" : "messages-disabled");
            if (!target.equals(sender)) sender.sendMessage(Utils.colorize(enabled ? "&aPrivate messages enabled for " + target.getName() + "." : "&ePrivate messages disabled for " + target.getName() + "."));
            return true;
        }
        if (cmd.equals("nv") || cmd.equals("nightvision")) {
            if (!(sender instanceof Player p)) { sender.sendMessage("This command can only be used in game."); return true; }
            boolean enabled = p.hasPotionEffect(PotionEffectType.NIGHT_VISION);
            if (enabled) p.removePotionEffect(PotionEffectType.NIGHT_VISION);
            else p.addPotionEffect(new PotionEffect(PotionEffectType.NIGHT_VISION, PotionEffect.INFINITE_DURATION, 0, false, false, false));
            actionBar(p, enabled ? "night-vision-disabled" : "night-vision-enabled"); return true;
        }
        if (cmd.equals("msg") || cmd.equals("message")) return privateMessage(sender, args);
        if (cmd.equals("reply") || cmd.equals("r")) {
            if (!(sender instanceof Player p)) { sender.sendMessage("This command can only be used in game."); return true; }
            UUID recipient = replies.get(p.getUniqueId());
            if (recipient == null || Bukkit.getPlayer(recipient) == null) { feedback(p, "no-one-to-reply"); return true; }
            return privateMessage(p, prependName(Bukkit.getPlayer(recipient).getName(), args));
        }
        if (cmd.equals("discord") || cmd.equals("store")) { sendConfigured(sender, cmd + "-message"); return true; }
        if (Set.of("media", "rules", "help").contains(cmd)) { openInfoGui(sender, cmd); return true; }
        return true;
    }
    private boolean privateMessage(CommandSender sender, String[] args) {
        if (!(sender instanceof Player p)) { sender.sendMessage("This command can only be used in game."); return true; }
        if (args.length < 2) { p.sendMessage(Utils.colorize("&cUsage: /msg <player> <message>")); return true; }
        Player target = Bukkit.getPlayerExact(args[0]); if (target == null) { feedback(p, "player-not-found"); return true; }
        if (target.equals(p)) { feedback(p, "cannot-message-yourself"); return true; }
        if (!state.getBoolean("players." + target.getUniqueId() + ".private-messages", true)) { feedback(p, "msg-disabled", Map.of("%player%", target.getName())); return true; }
        String text = String.join(" ", Arrays.copyOfRange(args, 1, args.length));
        sendConfigured(p, "private-message-sender", Map.of("%target%", target.getName(), "%receiver%", target.getName(), "%sender%", p.getName(), "%message%", text));
        sendConfigured(target, "private-message-receiver", Map.of("%target%", p.getName(), "%receiver%", p.getName(), "%sender%", p.getName(), "%message%", text));
        replies.put(p.getUniqueId(), target.getUniqueId()); replies.put(target.getUniqueId(), p.getUniqueId()); return true;
    }
    private Player preferenceTarget(CommandSender sender, String[] args) {
        if (args.length == 0 && sender instanceof Player player) return player;
        if (args.length == 1 && sender instanceof Player player && Set.of("on", "off", "true", "false", "enable", "disable", "toggle").contains(args[0].toLowerCase(Locale.ROOT))) return player;
        if ((args.length == 1 || args.length == 2) && (!(sender instanceof Player) || sender.hasPermission("ogdonutcore.chat.admin"))) {
            Player target = Bukkit.getPlayerExact(args[0]);
            if (target != null) return target;
            sender.sendMessage(Utils.colorize("&cThat player is not online.")); return null;
        }
        sender.sendMessage(Utils.colorize("&cUsage: /togglechat [player] [on|off]"));
        return null;
    }
    private boolean requestedPreference(String[] args, Player target, String path) {
        String requested = args.length == 0 ? "toggle" : args[args.length - 1].toLowerCase(Locale.ROOT);
        boolean enabled;
        if (requested.equals("on") || requested.equals("true") || requested.equals("enable")) enabled = true;
        else if (requested.equals("off") || requested.equals("false") || requested.equals("disable")) enabled = false;
        else enabled = !state.getBoolean(path, true);
        state.set(path, enabled);
        saveState();
        return enabled;
    }
    private String[] prependName(String name, String[] args) { String[] result = new String[args.length + 1]; result[0] = name; System.arraycopy(args, 0, result, 1, args.length); return result; }
    private void openInfoGui(CommandSender sender, String name) {
        if (!(sender instanceof Player p)) { sendConfigured(sender, name + "-message"); return; }
        File file = new File(plugin.getDataFolder(), name + "-gui.yml"); YamlConfiguration cfg = YamlConfiguration.loadConfiguration(file);
        int size = cfg.getInt("size", 27); if (size < 9 || size > 54 || size % 9 != 0) size = 27;
        String title = color(cfg.getString("title", name)); Inventory inv = Bukkit.createInventory(null, size, title);
        ConfigurationSection items = cfg.getConfigurationSection("items");
        if (items != null) for (String key : items.getKeys(false)) {
            ConfigurationSection item = items.getConfigurationSection(key); if (item == null) continue;
            int slot = item.getInt("slot", -1); Material mat = Material.matchMaterial(item.getString("material", "PAPER"));
            if (slot < 0 || slot >= size || mat == null) continue;
            ItemStack stack = new ItemStack(mat); ItemMeta meta = stack.getItemMeta(); meta.setDisplayName(color(item.getString("displayName", key)));
            List<String> lore = item.getStringList("lore").stream().map(this::color).toList(); if (!lore.isEmpty()) meta.setLore(lore); stack.setItemMeta(meta); inv.setItem(slot, stack);
        }
        guiTitles.add(title); openGuis.put(p.getUniqueId(), name); p.openInventory(inv);
    }
    private String color(String s) { return Utils.colorize(s == null ? "" : s.replace("&#", "#")); }
    private record SpamState(long lastSentAt, String normalizedMessage, int repeats) { }
    private void sendConfigured(CommandSender target, String key) { sendConfigured(target, key, Map.of()); }
    private void sendConfigured(CommandSender target, String key, Map<String,String> replacements) {
        if (target instanceof Player player && !SettingsManager.preferenceEnabled(player.getUniqueId(), "chat_server_messages", true)) return;
        if (!messages.getBoolean("messages." + key + ".enabled", true)) return;
        String text = messages.getString("messages." + key + ".message", "");
        for (var entry : replacements.entrySet()) text = text.replace(entry.getKey(), entry.getValue());
        if (text.isBlank()) return;
        if (messages.getString("messages." + key + ".type", "CHAT").equalsIgnoreCase("ACTION_BAR") && target instanceof Player p) {
            if (SettingsManager.preferenceEnabled(p.getUniqueId(), "hotbar_server_messages", true)) p.sendActionBar(LegacyComponentSerializer.legacySection().deserialize(color(text)));
        }
        else target.sendMessage(color(text));
    }
    private void feedback(CommandSender target, String key) { feedback(target, key, Map.of()); }
    private void feedback(CommandSender target, String key, Map<String,String> repl) { sendConfigured(target, key, repl); }
    private void actionBar(Player p, String key) { if (!SettingsManager.preferenceEnabled(p.getUniqueId(), "hotbar_server_messages", true) || !messages.getBoolean("messages." + key + ".enabled", true)) return; p.sendActionBar(LegacyComponentSerializer.legacySection().deserialize(color(messages.getString("messages." + key + ".message", "")))); }
    @Override public List<String> onTabComplete(CommandSender s, Command c, String a, String[] args) {
        if (Set.of("msg", "message", "disablechat", "enablechat").contains(a.toLowerCase(Locale.ROOT)) && args.length == 1) return Bukkit.getOnlinePlayers().stream().map(Player::getName).filter(n -> n.toLowerCase(Locale.ROOT).startsWith(args[0].toLowerCase(Locale.ROOT))).toList();
        return List.of();
    }
}
