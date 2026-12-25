package com.w3eklyplaytt.commands;

import com.w3eklyplaytt.managers.StaffDisguiseManager;
import com.w3eklyplaytt.managers.StaffModerationManager;
import com.w3eklyplaytt.utils.Utils;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Set;
import java.util.UUID;

/** Staff menu, helper moderation, viewer-only suspect controls and vanish. */
public final class StaffCommand implements CommandExecutor, Listener {
    private static final String MAIN = "§8Staff Panel";
    private static final String PICK = "§8Staff: Select Player";
    private static final String HELPERS = "§2Helper: Mute Panel";
    private static final String SUSPECTS = "§4Staff: Suspects";
    private final JavaPlugin plugin;
    private final StaffModerationManager moderation;
    private final StaffDisguiseManager disguises;
    private final Set<UUID> vanished = new HashSet<>();
    private final Map<UUID, Session> sessions = new HashMap<>();
    private final Map<UUID, Menu> menus = new HashMap<>();
    private final Map<UUID, Suspect> suspects = new HashMap<>();

    public StaffCommand(JavaPlugin plugin, StaffModerationManager moderation, StaffDisguiseManager disguises) {
        this.plugin = plugin;
        this.moderation = moderation;
        this.disguises = disguises;
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        registerAntiCheat("TotemGuard", "com.deathmotion.totemguard.api.events.FlagEvent", true);
        registerGrimAlerts();
    }

    public void shutdown() {
        for (UUID id : new ArrayList<>(sessions.keySet())) {
            Player staff = Bukkit.getPlayer(id);
            if (staff != null) unspec(staff);
        }
        for (UUID id : new HashSet<>(vanished)) {
            Player player = Bukkit.getPlayer(id);
            if (player != null) for (Player viewer : Bukkit.getOnlinePlayers()) viewer.showPlayer(plugin, player);
        }
        vanished.clear();
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        boolean admin = sender.hasPermission("ogdonutcore.staff") || sender.hasPermission("mod");
        if (!admin) { sender.sendMessage(Utils.colorize("&cYou don't have permission to use staff tools.")); return true; }
        if (!(sender instanceof Player player)) { sender.sendMessage("Only players can open the staff panel."); return true; }
        if (args.length == 0) { openMain(player); return true; }
        switch (args[0].toLowerCase(java.util.Locale.ROOT)) {
            case "spec" -> pick(player, Action.SPEC);
            case "tp", "teleport" -> pick(player, Action.TP);
            case "invsee", "inventory" -> pick(player, Action.INVSEE);
            case "sus", "suspects" -> openSuspects(player);
            case "vanish" -> toggleVanish(player);
            case "unspec" -> unspec(player);
            case "namehide" -> {
                if (args.length < 2) player.sendMessage(Utils.colorize("&e/staff namehide <player>"));
                else {
                    Player target = Bukkit.getPlayerExact(args[1]);
                    if (target == null) player.sendMessage(Utils.colorize("&cThat player is not online."));
                    else nameHide(player, target);
                }
            }
            default -> player.sendMessage(Utils.colorize("&e/staff [spec|tp|invsee|sus|vanish|unspec|namehide <player>]"));
        }
        return true;
    }

    private void openMain(Player player) {
        Inventory gui = Bukkit.createInventory(null, 27, MAIN);
        gui.setItem(10, button(Material.ENDER_EYE, "&bSpectate player"));
        gui.setItem(11, button(Material.CHEST, "&6View inventory"));
        gui.setItem(12, button(Material.COMPASS, "&aTeleport to player"));
        gui.setItem(14, button(Material.POTION, vanished.contains(player.getUniqueId()) ? "&aUnvanish" : "&eVanish"));
        gui.setItem(16, button(Material.REDSTONE, "&cSuspect list"));
        gui.setItem(22, button(Material.BARRIER, "&cStop spectating"));
        menus.put(player.getUniqueId(), new Menu(Action.MAIN));
        player.openInventory(gui);
    }

    public void openHelperPanel(Player player) {
        if (!player.hasPermission("ogdonutcore.staff.helper") && !player.hasPermission("ogdonutcore.staff") && !player.hasPermission("mod")) {
            player.sendMessage(Utils.colorize("&cYou don't have permission to use the helper panel."));
            return;
        }
        openHelpers(player);
    }

    private void openHelpers(Player player) {
        Inventory gui = Bukkit.createInventory(null, 54, HELPERS);
        List<? extends Player> online = Bukkit.getOnlinePlayers().stream().filter(p -> !p.equals(player))
                .sorted(Comparator.comparing(Player::getName, String.CASE_INSENSITIVE_ORDER)).toList();
        int slot = 0;
        for (Player target : online) {
            if (slot >= gui.getSize()) break;
            ItemStack head = new ItemStack(Material.PLAYER_HEAD);
            SkullMeta meta = (SkullMeta) head.getItemMeta();
            meta.setOwningPlayer(target);
            meta.setDisplayName("§e" + target.getName());
            meta.setLore(List.of(moderation.isMuted(target) ? "§cClick to unmute" : "§aClick to mute"));
            head.setItemMeta(meta);
            gui.setItem(slot++, head);
        }
        menus.put(player.getUniqueId(), new Menu(Action.HELPER));
        player.openInventory(gui);
    }

    private void pick(Player staff, Action action) {
        Inventory gui = Bukkit.createInventory(null, 54, PICK);
        int slot = 0;
        for (Player target : Bukkit.getOnlinePlayers().stream().filter(p -> !p.equals(staff))
                .sorted(Comparator.comparing(Player::getName, String.CASE_INSENSITIVE_ORDER)).toList()) {
            if (slot >= gui.getSize()) break;
            ItemStack head = new ItemStack(Material.PLAYER_HEAD);
            SkullMeta meta = (SkullMeta) head.getItemMeta();
            meta.setOwningPlayer(target);
            meta.setDisplayName("§e" + target.getName());
            meta.setLore(List.of("§7Click to select"));
            head.setItemMeta(meta);
            gui.setItem(slot++, head);
        }
        menus.put(staff.getUniqueId(), new Menu(action));
        staff.openInventory(gui);
    }

    private void openSuspects(Player staff) {
        Inventory gui = Bukkit.createInventory(null, 54, SUSPECTS);
        List<Suspect> list = suspects.values().stream().sorted(Comparator.comparingLong((Suspect s) -> s.time).reversed()).limit(54).toList();
        int slot = 0;
        for (Suspect suspect : list) {
            Player online = Bukkit.getPlayer(suspect.id);
            if (online == null) continue;
            ItemStack head = new ItemStack(Material.PLAYER_HEAD);
            SkullMeta meta = (SkullMeta) head.getItemMeta();
            meta.setOwningPlayer(online);
            meta.setDisplayName("§c" + online.getName());
            meta.setLore(List.of("§7Flags: §e" + suspect.flags, "§aClick to name hide and spectate"));
            head.setItemMeta(meta);
            gui.setItem(slot++, head);
        }
        if (slot == 0) gui.setItem(22, button(Material.GRAY_DYE, "&7No GrimAC/TotemGuard alerts yet"));
        menus.put(staff.getUniqueId(), new Menu(Action.SUSPECTS));
        staff.openInventory(gui);
    }

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        Menu menu = menus.get(player.getUniqueId());
        if (menu == null) return;
        event.setCancelled(true);
        if (event.getClickedInventory() != event.getView().getTopInventory()) return;
        ItemStack item = event.getCurrentItem();
        if (item == null || !item.hasItemMeta()) return;
        String name = item.getItemMeta().getDisplayName();
        if (menu.action == Action.MAIN) {
            switch (event.getSlot()) {
                case 10 -> pick(player, Action.SPEC);
                case 11 -> pick(player, Action.INVSEE);
                case 12 -> pick(player, Action.TP);
                case 14 -> toggleVanish(player);
                case 16 -> openSuspects(player);
                case 22 -> unspec(player);
            }
            return;
        }
        if (menu.action == Action.HELPER) {
            Player target = Bukkit.getPlayerExact(org.bukkit.ChatColor.stripColor(name));
            if (target == null) { player.sendMessage(Utils.colorize("&cPlayer is no longer online.")); return; }
            boolean changed = moderation.isMuted(target) ? moderation.unmute(target) : moderation.mute(target);
            if (!changed) { player.sendMessage(Utils.colorize("&cCould not save mute state.")); return; }
            target.sendMessage(Utils.colorize(moderation.isMuted(target) ? "&cYou have been muted by staff." : "&aYou have been unmuted."));
            openHelpers(player);
            return;
        }
        Player target = Bukkit.getPlayerExact(org.bukkit.ChatColor.stripColor(name));
        if (target == null) return;
        player.closeInventory();
        switch (menu.action) {
            case SPEC -> spectate(player, target);
            case TP -> player.teleport(target.getLocation());
            case INVSEE -> player.openInventory(target.getInventory());
            case SUSPECTS -> nameHide(player, target);
            default -> { }
        }
    }

    @EventHandler
    public void onClose(InventoryCloseEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        Bukkit.getScheduler().runTask(plugin, () -> {
            Player p = Bukkit.getPlayer(id);
            if (p == null || !List.of(MAIN, PICK, HELPERS, SUSPECTS).contains(p.getOpenInventory().getTitle())) menus.remove(id);
        });
    }

    private void spectate(Player staff, Player target) {
        if (staff.equals(target)) return;
        if (sessions.containsKey(staff.getUniqueId())) { staff.sendMessage(Utils.colorize("&cUse /staff unspec first.")); return; }
        Session session = new Session(staff.getLocation().clone(), staff.getGameMode(), staff.getInventory());
        session.target = target.getUniqueId();
        sessions.put(staff.getUniqueId(), session);
        staff.setGameMode(GameMode.SPECTATOR);
        staff.teleport(target.getLocation());
        // Keep staff in free spectator flight instead of attaching their camera
        // to the target. An attached camera follows every fall and can pull the
        // staff member down with the player being reviewed.
        staff.sendMessage(Utils.colorize("&aSpectating &e" + target.getName() + "&a. Use /staff unspec to return."));
    }

    private void unspec(Player staff) {
        Session session = sessions.remove(staff.getUniqueId());
        if (session == null) { staff.sendMessage(Utils.colorize("&cYou are not spectating.")); return; }
        Player target = Bukkit.getPlayer(session.target);
        if (target != null && disguises != null) disguises.clear(staff, target);
        staff.setSpectatorTarget(null);
        staff.setGameMode(session.mode);
        staff.teleport(session.location);
        session.restore(staff.getInventory());
    }

    @EventHandler
    public void forceSpectator(PlayerGameModeChangeEvent event) {
        if (sessions.containsKey(event.getPlayer().getUniqueId()) && event.getNewGameMode() != GameMode.SPECTATOR) {
            event.setCancelled(true);
            event.getPlayer().sendMessage(Utils.colorize("&cUse /staff unspec to leave spectator mode."));
        }
    }

    private void nameHide(Player staff, Player target) {
        if (disguises == null) { staff.sendMessage(Utils.colorize("&cName hide needs PacketEvents enabled.")); return; }
        if (sessions.containsKey(staff.getUniqueId())) { staff.sendMessage(Utils.colorize("&cUse /staff unspec before starting another review.")); return; }
        Suspect suspect = suspects.get(target.getUniqueId());
        int flags = suspect == null ? 0 : suspect.flags;
        disguises.disguise(staff, target, flags, moderation.skinSource());
        spectate(staff, target);
    }

    private void toggleVanish(Player player) {
        if (vanished.remove(player.getUniqueId())) {
            for (Player viewer : Bukkit.getOnlinePlayers()) viewer.showPlayer(plugin, player);
            player.sendMessage(Utils.colorize("&aYou are visible again."));
        } else {
            vanished.add(player.getUniqueId());
            for (Player viewer : Bukkit.getOnlinePlayers()) if (!canSee(viewer) && !viewer.equals(player)) viewer.hidePlayer(plugin, player);
            player.sendMessage(Utils.colorize("&aYou are vanished."));
        }
    }

    private boolean canSee(Player player) {
        return player.hasPermission("ogdonutcore.staff") || player.hasPermission("ogdonutcore.staff.helper") || player.hasPermission("mod");
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player joining = event.getPlayer();
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            for (UUID id : vanished) {
                Player hidden = Bukkit.getPlayer(id);
                if (hidden == null) continue;
                if (canSee(joining)) joining.showPlayer(plugin, hidden);
                else if (!joining.equals(hidden)) joining.hidePlayer(plugin, hidden);
            }
        }, 1L);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        vanished.remove(id);
        menus.remove(id);
        if (disguises != null) disguises.forget(id);
        if (sessions.containsKey(id)) unspec(event.getPlayer());
        for (Map.Entry<UUID, Session> entry : new ArrayList<>(sessions.entrySet())) {
            if (id.equals(entry.getValue().target)) {
                Player staff = Bukkit.getPlayer(entry.getKey());
                if (staff != null) unspec(staff);
            }
        }
    }

    private void registerAntiCheat(String pluginName, String className, boolean totem) {
        if (!Bukkit.getPluginManager().isPluginEnabled(pluginName)) return;
        try {
            Class<?> type = Class.forName(className, true, plugin.getClass().getClassLoader());
            if (!org.bukkit.event.Event.class.isAssignableFrom(type)) return;
            @SuppressWarnings("unchecked") Class<? extends org.bukkit.event.Event> eventType = (Class<? extends org.bukkit.event.Event>) type;
            Bukkit.getPluginManager().registerEvent(eventType, this, org.bukkit.event.EventPriority.MONITOR,
                    (listener, event) -> {
                        try {
                            Object user = event.getClass().getMethod("getTotemUser").invoke(event);
                            String name = String.valueOf(user.getClass().getMethod("getName").invoke(user));
                            Object check = event.getClass().getMethod("getCheck").invoke(event);
                            String checkName = String.valueOf(check.getClass().getMethod("getCheckName").invoke(check));
                            recordFlag(name, pluginName, checkName);
                        } catch (ReflectiveOperationException ignored) { }
                    }, plugin, true);
            plugin.getLogger().info("Connected staff suspects to " + pluginName + " alerts.");
        } catch (ReflectiveOperationException | LinkageError exception) {
            plugin.getLogger().warning("Could not connect " + pluginName + " alerts: " + exception.getMessage());
        }
    }

    private void registerGrimAlerts() {
        if (!Bukkit.getPluginManager().isPluginEnabled("GrimAC")) return;
        try {
            ClassLoader loader = plugin.getClass().getClassLoader();
            Class<?> provider = Class.forName("ac.grim.grimac.api.GrimAPIProvider", true, loader);
            Object api = provider.getMethod("get").invoke(null);
            Object bus = api.getClass().getMethod("getEventBus").invoke(api);
            Class<?> eventType = Class.forName("ac.grim.grimac.api.event.events.FlagEvent", true, loader);
            Object channel = bus.getClass().getMethod("get", Class.class).invoke(bus, eventType);
            Object owner = api.getClass().getMethod("getGrimPlugin", Object.class).invoke(api, plugin);
            Method onFlag = null;
            for (Method method : channel.getClass().getMethods()) {
                if (method.getName().equals("onFlag") && method.getParameterCount() == 2
                        && method.getParameterTypes()[1].isInterface()) { onFlag = method; break; }
            }
            if (onFlag == null) throw new NoSuchMethodException("Grim FlagEvent handler not found");
            Class<?> callbackType = onFlag.getParameterTypes()[1];
            InvocationHandler handler = (proxy, method, args) -> {
                if (method.getDeclaringClass() == Object.class) return switch (method.getName()) {
                    case "toString" -> "OgDonutCore Grim flag listener";
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == (args == null ? null : args[0]);
                    default -> null;
                };
                if (args != null && args.length >= 2) {
                    Object user = args[0];
                    Object check = args[1];
                    String name = String.valueOf(user.getClass().getMethod("getName").invoke(user));
                    String checkName = String.valueOf(check.getClass().getMethod("getCheckName").invoke(check));
                    recordFlag(name, "GrimAC", checkName);
                    if (method.getReturnType() == boolean.class || method.getReturnType() == Boolean.class) {
                        return args[args.length - 1] instanceof Boolean cancelled && cancelled;
                    }
                }
                return null;
            };
            Object callback = Proxy.newProxyInstance(callbackType.getClassLoader(), new Class<?>[]{callbackType}, handler);
            onFlag.invoke(channel, owner, callback);
            plugin.getLogger().info("Connected staff suspects to GrimAC alerts.");
        } catch (ReflectiveOperationException | LinkageError exception) {
            plugin.getLogger().warning("Could not connect GrimAC alerts: " + exception.getMessage());
        }
    }

    private void recordFlag(String playerName, String source, String check) {
        Bukkit.getScheduler().runTask(plugin, () -> {
            Player player = Bukkit.getPlayerExact(playerName);
            if (player == null) return;
            Suspect suspect = suspects.computeIfAbsent(player.getUniqueId(), id -> new Suspect(id));
            suspect.flags++;
            suspect.time = System.currentTimeMillis();
            suspect.checks.add(source + ": " + check);
            if (disguises != null) disguises.updateFlagCount(player, suspect.flags);
        });
    }

    private ItemStack button(Material type, String name) {
        ItemStack item = new ItemStack(type);
        ItemMeta meta = item.getItemMeta();
        meta.setDisplayName(Utils.colorize(name));
        item.setItemMeta(meta);
        return item;
    }

    private enum Action { MAIN, HELPER, SPEC, TP, INVSEE, SUSPECTS }
    private record Menu(Action action) { }
    private static final class Suspect { private final UUID id; private final Set<String> checks = new HashSet<>(); private int flags; private long time; private Suspect(UUID id) { this.id = id; } }
    private static final class Session {
        final Location location; final GameMode mode; final ItemStack[] storage; final ItemStack[] armor; final ItemStack offhand; UUID target;
        Session(Location location, GameMode mode, PlayerInventory inventory) {
            this.location = location; this.mode = mode; storage = cloneItems(inventory.getStorageContents());
            armor = cloneItems(inventory.getArmorContents()); offhand = cloneItem(inventory.getItemInOffHand());
        }
        void restore(PlayerInventory inventory) { inventory.clear(); inventory.setStorageContents(cloneItems(storage)); inventory.setArmorContents(cloneItems(armor)); inventory.setItemInOffHand(cloneItem(offhand)); }
        private static ItemStack[] cloneItems(ItemStack[] input) { ItemStack[] copy = new ItemStack[input.length]; for (int i=0;i<input.length;i++) copy[i]=cloneItem(input[i]); return copy; }
        private static ItemStack cloneItem(ItemStack item) { return item == null ? null : item.clone(); }
    }
}
