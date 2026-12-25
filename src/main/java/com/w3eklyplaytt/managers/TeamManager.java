package com.w3eklyplaytt.managers;

import com.w3eklyplaytt.utils.Utils;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import java.io.*;
import java.util.*;
import java.util.stream.Collectors;

/** Persistent teams, invites, shared homes, team chat and member controls. */
public final class TeamManager implements Listener, CommandExecutor, TabCompleter {
    private static final Set<String> PERMISSIONS = Set.of("edit-home", "manage-members", "toggle-pvp", "visit-home", "team-chat");
    private final JavaPlugin plugin;
    private final File dataFile, teamMenuFile, permissionMenuFile;
    private FileConfiguration data, teamMenu, permissionMenu;
    private final Map<UUID, Team> byMember = new HashMap<>();
    private final Map<String, Team> byId = new HashMap<>();
    private final Map<UUID, Invite> invites = new HashMap<>();
    private final Map<UUID, View> views = new HashMap<>();
    private final Map<UUID, Input> inputs = new HashMap<>();
    private final Map<UUID, PendingTeleport> teleports = new HashMap<>();
    private final Set<String> sortAlphabetically = new HashSet<>();
    private final Set<UUID> chatMode = new HashSet<>();

    public TeamManager(JavaPlugin plugin) {
        this.plugin = plugin;
        dataFile = new File(plugin.getDataFolder(), "teams-data.yml");
        teamMenuFile = resourceFile("Gui's/TeamMenu.yml");
        permissionMenuFile = resourceFile("Gui's/TeamPermissionMenu.yml");
        data = YamlConfiguration.loadConfiguration(dataFile);
        teamMenu = YamlConfiguration.loadConfiguration(teamMenuFile);
        permissionMenu = YamlConfiguration.loadConfiguration(permissionMenuFile);
        loadTeams();
    }

    private File resourceFile(String path) {
        File file = new File(plugin.getDataFolder(), path);
        if (!file.exists()) plugin.saveResource(path, false);
        return file;
    }

    private void loadTeams() {
        ConfigurationSection section = data.getConfigurationSection("teams");
        if (section == null) return;
        for (String id : section.getKeys(false)) {
            ConfigurationSection row = section.getConfigurationSection(id);
            if (row == null) continue;
            try {
                Team team = new Team(id, row.getString("name", id), UUID.fromString(row.getString("leader")));
                team.home = row.getLocation("home");
                team.pvp = row.getBoolean("pvp", true);
                for (String memberText : row.getStringList("members")) {
                    UUID member = UUID.fromString(memberText); team.members.add(member); byMember.put(member, team);
                }
                ConfigurationSection permissions = row.getConfigurationSection("member-permissions");
                if (permissions != null) for (String memberText : permissions.getKeys(false)) {
                    try { team.permissions.put(UUID.fromString(memberText), new HashSet<>(permissions.getStringList(memberText))); }
                    catch (IllegalArgumentException ignored) { }
                }
                team.members.add(team.leader); byMember.put(team.leader, team); byId.put(id, team);
            } catch (IllegalArgumentException ignored) { plugin.getLogger().warning("Skipping malformed team entry: " + id); }
        }
    }

    @Override public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) { sender.sendMessage("Players only."); return true; }
        if (command.getName().equalsIgnoreCase("teamchat") || label.equalsIgnoreCase("tc")) return teamChat(player, args);
        if (args.length == 0) { openTeamMenu(player, 0); return true; }
        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "create" -> createTeam(player, join(args, 1));
            case "invite" -> { if (args.length < 2) usage(player); else invite(player, args[1]); }
            case "join", "accept" -> acceptInvite(player, args.length > 1 ? join(args, 1) : null);
            case "deny", "decline" -> denyInvite(player);
            case "leave" -> leave(player);
            case "kick" -> { if (args.length < 2) usage(player); else kick(player, args[1]); }
            case "disband" -> disband(player);
            case "home" -> useHome(player);
            case "sethome" -> setHome(player);
            case "delhome", "deletehome" -> deleteHome(player);
            case "pvp" -> togglePvp(player);
            case "chat" -> teamChat(player, Arrays.copyOfRange(args, Math.min(1, args.length), args.length));
            case "info" -> showInfo(player);
            default -> usage(player);
        }
        return true;
    }

    private void createTeam(Player player, String name) {
        if (teamOf(player) != null) { msg(player, "TEAM.ALREADY-IN-TEAM", "&cYou are already in a team."); return; }
        if (name.isBlank() || name.length() > 24 || !name.matches("[A-Za-z0-9_ -]+")) { player.sendMessage(Utils.colorize("&cTeam name must be 1-24 letters, numbers, spaces or underscores.")); return; }
        String id = name.toLowerCase(Locale.ROOT).replace(' ', '_');
        if (byId.containsKey(id)) { msg(player, "TEAM.ALREADY-EXISTS", "&cYou cannot create a team with this name, it is already taken."); return; }
        Team team = new Team(id, name, player.getUniqueId()); team.members.add(player.getUniqueId()); byId.put(id, team); byMember.put(player.getUniqueId(), team); save();
        msg(player, "TEAM.TEAM-CREATED", "&aTeam created."); openTeamMenu(player, 0);
    }

    private void invite(Player inviter, String targetName) {
        Team team = teamOf(inviter);
        if (team == null) { msg(inviter, "TEAM.NO-TEAM", "&cYou don't have a team. Type /team create (name) to create a team."); return; }
        if (!isLeader(team, inviter) && !has(team, inviter, "manage-members")) { msg(inviter, "TEAM.NOT-LEADER", "&cYou are not the leader."); return; }
        Player target = Bukkit.getPlayerExact(targetName);
        if (target == null) { msg(inviter, "player-not-online", "&cThis player is not online."); return; }
        if (!SettingsManager.preferenceEnabled(target.getUniqueId(), "team_invites", true)) { msg(inviter, "invite-disabled", "&cThat player has disabled team invites."); return; }
        if (teamOf(target) != null) { msg(inviter, "TEAM.PLAYER-IN-TEAM", "&c{player} is already in a team.", "{player}", target.getName()); return; }
        if (team.members.size() >= plugin.getConfig().getInt("max-team-members", 50)) { msg(inviter, "TEAM.TEAM-FULL", "&cTeam has reached the maximum members."); return; }
        Invite existing = invites.get(target.getUniqueId());
        if (existing != null && existing.expiresAt > System.currentTimeMillis()) { msg(inviter, "invite-already-sent", "&cYou already sent an invite to this player."); return; }
        long expiry = System.currentTimeMillis() + Math.max(1, plugin.getConfig().getLong("request-expiration-minutes", 5)) * 60_000L;
        invites.put(target.getUniqueId(), new Invite(team.id, inviter.getUniqueId(), expiry));
        msg(inviter, "TEAM.INVITE-SENT", "&eYou have invited &a{player} &eto join the team.", "{player}", target.getName());
        String joinCommand = "/team join " + team.name;
        Component click = Component.text(color(message("TEAM.CLICK-TO-JOIN", "&b[Click to join]")))
                .clickEvent(ClickEvent.runCommand(joinCommand))
                .hoverEvent(HoverEvent.showText(Component.text(color(message("TEAM.HOVER-JOIN", "&eClick to join the {team} team.").replace("{team}", team.name)))));
        target.sendMessage(Component.text(color(message("TEAM.INVITED-TO-JOIN", "&7You have been invited to join the &a{team}&7 team!").replace("{team}", team.name))));
        target.sendMessage(click);
    }

    private void acceptInvite(Player player, String requestedTeam) {
        Invite invite = invites.get(player.getUniqueId());
        if (invite == null) { msg(player, "TEAM.NO-PENDING-INVITES", "&cYou have no pending invites."); return; }
        if (invite.expiresAt <= System.currentTimeMillis()) { invites.remove(player.getUniqueId()); msg(player, "invite-expired", "&cThis invite has expired."); return; }
        Team team = byId.get(invite.teamId);
        if (team == null || (requestedTeam != null && !team.id.equalsIgnoreCase(requestedTeam.replace(' ', '_')) && !team.name.equalsIgnoreCase(requestedTeam))) { msg(player, "TEAM.TEAM-NOT-EXIST", "&cUser/team does not exist."); return; }
        if (teamOf(player) != null) { msg(player, "TEAM.ALREADY-IN-TEAM", "&cYou are already in a team."); return; }
        if (team.members.size() >= plugin.getConfig().getInt("max-team-members", 50)) { invites.remove(player.getUniqueId()); msg(player, "TEAM.TEAM-FULL", "&cTeam has reached the maximum members."); return; }
        team.members.add(player.getUniqueId()); byMember.put(player.getUniqueId(), team); invites.remove(player.getUniqueId()); save();
        msg(player, "TEAM.JOIN-SUCCESS", "&aYou have joined to &e{team}&a.", "{team}", team.name);
        broadcastTeam(team, "TEAM.JOINED-BROADCAST", "&a{player} &ehas joined the team.", "{player}", player.getName());
    }

    private void denyInvite(Player player) {
        if (invites.remove(player.getUniqueId()) == null) msg(player, "TEAM.NO-PENDING-INVITES", "&cYou have no pending invites.");
        else msg(player, "invite-denied", "&7Invite denied.");
    }

    private void leave(Player player) {
        Team team = teamOf(player);
        if (team == null) { msg(player, "TEAM.NO-TEAM", "&cYou don't have a team."); return; }
        if (isLeader(team, player)) {
            if (team.members.size() == 1) { disband(player); return; }
            player.sendMessage(Utils.colorize("&cThe team leader cannot leave while members remain. Disband the team or transfer leadership first.")); return;
        }
        removeMember(team, player.getUniqueId());
        msg(player, "team-left", "&7You left the team.");
    }

    private void kick(Player sender, String targetName) {
        Team team = teamOf(sender);
        if (team == null) { msg(sender, "TEAM.NO-TEAM", "&cYou don't have a team."); return; }
        if (!isLeader(team, sender) && !has(team, sender, "manage-members")) { msg(sender, "TEAM.NOT-LEADER", "&cYou are not the leader."); return; }
        UUID targetId = team.members.stream().filter(id -> {
            OfflinePlayer op = Bukkit.getOfflinePlayer(id); return op.getName() != null && op.getName().equalsIgnoreCase(targetName);
        }).findFirst().orElse(null);
        if (targetId == null) { msg(sender, "TEAM.PLAYER-NOT-IN-TEAM", "&c{player} is not a member of your team.", "{player}", targetName); return; }
        if (targetId.equals(team.leader)) { msg(sender, "cannot-modify-leader", "&cYou cannot manage the team leader permissions."); return; }
        Player target = Bukkit.getPlayer(targetId);
        removeMember(team, targetId);
        msg(sender, "TEAM.KICK-SUCCESS", "&aSuccessfully kicked &7({player}).", "{player}", targetName);
        if (target != null) msg(target, "TEAM.KICKED-FROM-TEAM", "&aYou have been kicked from the team.");
    }

    private void disband(Player player) {
        Team team = teamOf(player);
        if (team == null) { msg(player, "TEAM.NO-TEAM", "&cYou don't have a team."); return; }
        if (!isLeader(team, player)) { msg(player, "TEAM.NOT-LEADER", "&cYou are not the leader."); return; }
        for (UUID member : team.members) byMember.remove(member);
        for (UUID member : team.members) chatMode.remove(member);
        invites.entrySet().removeIf(entry -> entry.getValue().teamId.equals(team.id));
        byId.remove(team.id); save(); msg(player, "TEAM.TEAM-DISBANDED", "&7Team disbanded."); player.closeInventory();
    }

    private void removeMember(Team team, UUID member) {
        team.members.remove(member); team.permissions.remove(member); byMember.remove(member); save();
        chatMode.remove(member);
        Player online = Bukkit.getPlayer(member); if (online != null) online.closeInventory();
    }

    private void setHome(Player player) {
        Team team = teamOf(player);
        if (team == null) { msg(player, "TEAM.NO-TEAM", "&cYou don't have a team."); return; }
        if (!isLeader(team, player) && !has(team, player, "edit-home")) { msg(player, "TEAM.NOT-LEADER", "&cYou cannot edit the team home."); return; }
        if (blockedWorld(player.getWorld())) { msg(player, "home-blocked-region", "&cYou cannot set homes on this region."); return; }
        team.home = player.getLocation().clone(); save(); msg(player, "TEAM.TEAM-HOME-SET", "&7Team home set");
    }

    /** State used by the shared /homes menu. */
    public String homeMenuState(Player player) {
        Team team = teamOf(player);
        if (team == null) return null;
        if (team.home == null) return isLeader(team, player) || has(team, player, "edit-home") ? "NO_HOME" : "NO_PERMISSION";
        return isLeader(team, player) || has(team, player, "visit-home") ? "HAS_HOME" : "NO_PERMISSION";
    }

    /** Route the shared homes-menu buttons through the same team permission checks as /team. */
    public void handleHomesClick(Player player, boolean delete) {
        Team team = teamOf(player);
        if (team == null) { msg(player, "TEAM.NO-TEAM", "&cYou don't have a team."); return; }
        if (delete) deleteHome(player);
        else if (team.home == null) setHome(player);
        else useHome(player);
    }

    private void deleteHome(Player player) {
        Team team = teamOf(player);
        if (team == null) { msg(player, "TEAM.NO-TEAM", "&cYou don't have a team."); return; }
        if (!isLeader(team, player) && !has(team, player, "edit-home")) { msg(player, "TEAM.NOT-LEADER", "&cYou cannot edit the team home."); return; }
        team.home = null; save(); msg(player, "TEAM.TEAM-HOME-DELETED", "&7Team home deleted.");
    }

    private void useHome(Player player) {
        Team team = teamOf(player);
        if (team == null) { msg(player, "TEAM.NO-TEAM", "&cYou don't have a team."); return; }
        if (!isLeader(team, player) && !has(team, player, "visit-home")) { msg(player, "TEAM.NOT-LEADER", "&cYou cannot visit the team home."); return; }
        if (team.home == null) { msg(player, "TEAM.NO-TEAM-HOME", "&7Your team does not have a home."); return; }
        startTeleport(player, team.home);
    }

    private void togglePvp(Player player) {
        Team team = teamOf(player);
        if (team == null) { msg(player, "TEAM.NO-TEAM", "&cYou don't have a team."); return; }
        if (!isLeader(team, player) && !has(team, player, "toggle-pvp")) { msg(player, "TEAM.NOT-LEADER", "&cYou cannot change team PvP."); return; }
        team.pvp = !team.pvp; save(); player.sendMessage(Utils.colorize(team.pvp ? "&aTeam PvP is now enabled." : "&cTeam PvP is now disabled.")); openTeamMenu(player, 0);
    }

    private boolean teamChat(Player player, String[] args) {
        if (!SettingsManager.preferenceEnabled(player.getUniqueId(), "team_chat", true)) { chatMode.remove(player.getUniqueId()); msg(player, "team-chat-disabled-by-settings", "&cTeam chat is disabled in your settings."); return true; }
        Team team = teamOf(player);
        if (team == null) { msg(player, "TEAM.NO-TEAM", "&cYou don't have a team."); return true; }
        if (!isLeader(team, player) && !has(team, player, "team-chat")) { msg(player, "TEAM.NOT-LEADER", "&cYou cannot use team chat."); return true; }
        if (args.length == 0) {
            boolean enabled;
            if (chatMode.remove(player.getUniqueId())) enabled = false;
            else { chatMode.add(player.getUniqueId()); enabled = true; }
            msg(player, enabled ? "TEAM.TEAM-CHAT-ENABLED" : "TEAM.TEAM-CHAT-DISABLED", enabled ? "&7You enabled team chat." : "&7You disabled team chat.");
        } else sendTeamChat(player, String.join(" ", args));
        return true;
    }

    private void sendTeamChat(Player sender, String text) {
        Team team = teamOf(sender); if (team == null) return;
        String line = color("&8[&aTeam&8] &f" + sender.getName() + "&7: &f" + text);
        for (UUID id : team.members) { Player member = Bukkit.getPlayer(id); if (member != null) member.sendMessage(line); }
    }

    @EventHandler public void chat(AsyncChatEvent event) {
        Player player = event.getPlayer();
        Input input = inputs.remove(player.getUniqueId());
        String text = PlainTextComponentSerializer.plainText().serialize(event.message()).trim();
        if (input != null) {
            event.setCancelled(true);
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (input.type == InputType.INVITE) invite(player, text);
                else {
                    Team team = teamOf(player);
                    if (team == null || !team.id.equals(input.teamId)) return;
                    UUID match = team.members.stream().filter(id -> { String name = Bukkit.getOfflinePlayer(id).getName(); return name != null && name.equalsIgnoreCase(text); }).findFirst().orElse(null);
                    if (match == null) player.sendMessage(Utils.colorize("&cNo team member named " + text + " was found."));
                    else if (isLeader(team, player)) openPermissionMenu(player, team, match);
                    else player.sendMessage(Utils.colorize("&eTeam members: " + team.members.stream().map(id -> Optional.ofNullable(Bukkit.getOfflinePlayer(id).getName()).orElse("unknown")).collect(Collectors.joining(", "))));
                }
            });
            return;
        }
        if (!SettingsManager.preferenceEnabled(player.getUniqueId(), "team_chat", true)) { chatMode.remove(player.getUniqueId()); return; }
        if (!chatMode.contains(player.getUniqueId())) return;
        Team team = teamOf(player); if (team == null) return;
        event.setCancelled(true);
        Bukkit.getScheduler().runTask(plugin, () -> sendTeamChat(player, text));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void protectTeamMembers(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Player victim)) return;
        Player attacker = event.getDamager() instanceof Player p ? p : event.getDamager() instanceof Projectile projectile && projectile.getShooter() instanceof Player p ? p : null;
        if (attacker == null) return;
        Team team = teamOf(attacker);
        if (team != null && team == teamOf(victim) && !team.pvp) event.setCancelled(true);
    }

    private void openTeamMenu(Player player, int page) {
        Team team = teamOf(player);
        if (team == null) { msg(player, "TEAM.NO-TEAM", "&cYou don't have a team. Type /team create (name) to create a team."); return; }
        int size = Math.max(9, Math.min(54, teamMenu.getInt("Size", 54)));
        Map<Integer, UUID> slots = new HashMap<>();
        List<UUID> members = new ArrayList<>(team.members);
        if (sortAlphabetically.contains(team.id)) members.sort(Comparator.comparing(id -> Optional.ofNullable(Bukkit.getOfflinePlayer(id).getName()).orElse(""), String.CASE_INSENSITIVE_ORDER));
        List<Integer> memberSlots = teamMenu.getIntegerList("teammate-slots");
        int perPage = memberSlots.size(), start = page * perPage;
        int pageCount = Math.max(1, (members.size() + Math.max(1, perPage) - 1) / Math.max(1, perPage));
        String title = teamMenu.getString("Title", "&8Team").replace("%page%", Integer.toString(page + 1)).replace("/1", "/" + pageCount);
        Inventory inv = Bukkit.createInventory(null, (size + 8) / 9 * 9, color(title));
        for (int n = 0; n < perPage && start + n < members.size(); n++) {
            UUID id = members.get(start + n); int slot = memberSlots.get(n); if (slot >= inv.getSize()) continue;
            String name = Optional.ofNullable(Bukkit.getOfflinePlayer(id).getName()).orElse("Unknown");
            ItemStack icon = new ItemStack(Material.PLAYER_HEAD); SkullMeta meta = (SkullMeta) icon.getItemMeta();
            meta.setDisplayName(color("&a" + name + (id.equals(team.leader) ? " &6★" : "")));
            meta.setLore(List.of(color(isLeader(team, player) ? "&7Click to manage this member" : "&7Team member"))); icon.setItemMeta(meta);
            inv.setItem(slot, icon); slots.put(slot, id);
        }
        ConfigurationSection icons = teamMenu.getConfigurationSection("icons");
        if (icons != null) {
            putIcon(inv, icons.getConfigurationSection("search"), 45, Map.of());
            putIcon(inv, icons.getConfigurationSection("sort"), 46, Map.of());
            putIcon(inv, icons.getConfigurationSection("invite"), 47, Map.of());
            putIcon(inv, icons.getConfigurationSection("team"), 49, Map.of("%team_name%", team.name, "%max_players%", Integer.toString(plugin.getConfig().getInt("max-team-members", 50))));
            putIcon(inv, icons.getConfigurationSection("team-home"), 52, Map.of());
            putIcon(inv, icons.getConfigurationSection(team.pvp ? "pvp-on" : "pvp-off"), 53, Map.of());
            if (page > 0) putIcon(inv, teamMenu.getConfigurationSection("Navigation.Go-Back"), 48, Map.of());
            if (start + perPage < members.size()) putIcon(inv, teamMenu.getConfigurationSection("Navigation.Next-Page"), 50, Map.of());
        }
        views.put(player.getUniqueId(), new View(inv, ViewType.MAIN, team.id, null, page, slots)); player.openInventory(inv);
    }

    private void openPermissionMenu(Player leader, Team team, UUID member) {
        String memberName = Optional.ofNullable(Bukkit.getOfflinePlayer(member).getName()).orElse("Unknown");
        Inventory inv = Bukkit.createInventory(null, permissionMenu.getInt("Size", 27), color(permissionMenu.getString("Title", "%player% permission").replace("%player%", memberName)));
        for (String key : PERMISSIONS) {
            ConfigurationSection section = permissionMenu.getConfigurationSection("icons." + key);
            if (section == null) continue;
            ItemStack item = configuredItem(section, Map.of("%player%", memberName));
            ItemMeta meta = item.getItemMeta(); List<String> lore = meta.hasLore() ? new ArrayList<>(meta.getLore()) : new ArrayList<>();
            lore.add(color(has(team, member, key) ? "&aEnabled" : "&cDisabled")); meta.setLore(lore); item.setItemMeta(meta);
            inv.setItem(section.getInt("slot"), item);
        }
        ConfigurationSection kick = permissionMenu.getConfigurationSection("icons.kick");
        if (kick != null) inv.setItem(kick.getInt("slot"), configuredItem(kick, Map.of("%player%", memberName)));
        ConfigurationSection back = permissionMenu.getConfigurationSection("icons.back");
        if (back != null) inv.setItem(back.getInt("slot"), configuredItem(back, Map.of()));
        views.put(leader.getUniqueId(), new View(inv, ViewType.PERMISSIONS, team.id, member, 0, Map.of())); leader.openInventory(inv);
    }

    @EventHandler public void click(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        View view = views.get(player.getUniqueId()); if (view == null || event.getView().getTopInventory() != view.inventory) return;
        event.setCancelled(true); if (event.getClickedInventory() != view.inventory) return;
        Team team = byId.get(view.teamId); if (team == null) { player.closeInventory(); return; }
        int slot = event.getSlot();
        if (view.type == ViewType.MAIN) {
            UUID member = view.memberSlots.get(slot);
            if (member != null) { if (isLeader(team, player)) { if (member.equals(team.leader)) msg(player, "cannot-modify-leader", "&cYou cannot manage the team leader permissions."); else openPermissionMenu(player, team, member); } else if (event.isRightClick() && has(team, player, "manage-members")) kick(player, Bukkit.getOfflinePlayer(member).getName()); return; }
            if (slot == teamMenu.getInt("icons.invite.slot", 47)) { views.remove(player.getUniqueId()); player.closeInventory(); inputs.put(player.getUniqueId(), new Input(InputType.INVITE, team.id)); player.sendMessage(Utils.colorize("&eType the player name to invite, or type cancel.")); return; }
            if (slot == teamMenu.getInt("icons.search.slot", 45)) { views.remove(player.getUniqueId()); player.closeInventory(); inputs.put(player.getUniqueId(), new Input(InputType.SEARCH, team.id)); msg(player, "search-name", "&7Type team member name to search"); return; }
            if (slot == teamMenu.getInt("icons.sort.slot", 46)) { if (!sortAlphabetically.add(team.id)) sortAlphabetically.remove(team.id); openTeamMenu(player, 0); return; }
            if (slot == teamMenu.getInt("icons.team-home.slot", 52)) { if (team.home == null) setHome(player); else useHome(player); return; }
            if (slot == teamMenu.getInt("icons.pvp-on.slot", 53)) { togglePvp(player); return; }
            if (slot == 49) { showInfo(player); return; }
            if (slot == 48 && view.page > 0) openTeamMenu(player, view.page - 1);
            else if (slot == 50) openTeamMenu(player, view.page + 1);
        } else {
            if (slot == permissionMenu.getInt("icons.back.slot", 18)) { openTeamMenu(player, 0); return; }
            if (!isLeader(team, player) || view.member == null) return;
            String permission = PERMISSIONS.stream().filter(key -> permissionMenu.getInt("icons." + key + ".slot", -1) == slot).findFirst().orElse(null);
            if (permission != null) { toggleMemberPermission(team, view.member, permission); openPermissionMenu(player, team, view.member); return; }
            if (slot == permissionMenu.getInt("icons.kick.slot", 11)) {
                if (view.member.equals(team.leader)) { msg(player, "cannot-modify-leader", "&cYou cannot manage the team leader permissions."); return; }
                String memberName = Bukkit.getOfflinePlayer(view.member).getName(); if (memberName != null) kick(player, memberName); openTeamMenu(player, 0);
            }
        }
    }

    @EventHandler public void drag(InventoryDragEvent event) {
        if (event.getWhoClicked() instanceof Player p) { View view = views.get(p.getUniqueId()); if (view != null && view.inventory == event.getView().getTopInventory()) event.setCancelled(true); }
    }
    @EventHandler public void close(InventoryCloseEvent event) {
        if (event.getPlayer() instanceof Player p) { View view = views.get(p.getUniqueId()); if (view != null && view.inventory == event.getInventory()) views.remove(p.getUniqueId()); }
    }
    @EventHandler public void quit(PlayerQuitEvent event) { chatMode.remove(event.getPlayer().getUniqueId()); inputs.remove(event.getPlayer().getUniqueId()); PendingTeleport pending=teleports.remove(event.getPlayer().getUniqueId()); if(pending!=null)pending.task.cancel(); }

    private void toggleMemberPermission(Team team, UUID member, String permission) {
        Set<String> enabled = team.permissions.computeIfAbsent(member, ignored -> new HashSet<>());
        if (!enabled.add(permission)) enabled.remove(permission); if (enabled.isEmpty()) team.permissions.remove(member); save();
    }

    private void startTeleport(Player player, Location destination) {
        if (destination == null || destination.getWorld() == null) { msg(player, "TEAM.NO-TEAM-HOME", "&7Your team does not have a home."); return; }
        PendingTeleport old = teleports.remove(player.getUniqueId()); if (old != null) old.task.cancel();
        int seconds = Math.max(0, plugin.getConfig().getInt("settings.delay-to-teleport-in-seconds", 5));
        if (seconds == 0 || player.hasPermission("home.teleport.instant")) { player.teleport(destination); sound(player, "teleport-success", Sound.ENTITY_ENDERMAN_TELEPORT); player.sendMessage(Utils.colorize(message("messages.teleport-home-success", "&7You teleported to your home"))); return; }
        player.sendMessage(Utils.colorize(message("teleporting-pending", "&7Teleporting in &b%seconds% &7seconds").replace("%seconds%", Integer.toString(seconds))));
        BukkitTask task = Bukkit.getScheduler().runTaskLater(plugin, () -> { teleports.remove(player.getUniqueId()); if (player.isOnline()) { player.teleport(destination); sound(player, "teleport-success", Sound.ENTITY_ENDERMAN_TELEPORT); player.sendMessage(Utils.colorize(message("messages.teleport-home-success", "&7You teleported to your home"))); } }, seconds * 20L);
        teleports.put(player.getUniqueId(), new PendingTeleport(task));
    }

    @EventHandler public void cancelTeleport(PlayerMoveEvent event) {
        PendingTeleport pending = teleports.get(event.getPlayer().getUniqueId()); if (pending == null || event.getTo() == null) return;
        Location from = event.getFrom(), to = event.getTo();
        if (from.getWorld() != to.getWorld() || from.getBlockX() != to.getBlockX() || from.getBlockY() != to.getBlockY() || from.getBlockZ() != to.getBlockZ()) {
            pending.task.cancel(); teleports.remove(event.getPlayer().getUniqueId()); sound(event.getPlayer(), "teleport-cancel", Sound.ENTITY_VILLAGER_NO); msg(event.getPlayer(), "teleport-move-cancel", "&cThe teleport was cancelled because you moved.");
        }
    }

    private void showInfo(Player player) {
        Team team = teamOf(player); if (team == null) return;
        player.sendMessage(Utils.colorize("&8&m-----&r &aTeam " + team.name + " &8&m-----"));
        player.sendMessage(Utils.colorize("&7Leader: &f" + Optional.ofNullable(Bukkit.getOfflinePlayer(team.leader).getName()).orElse("Unknown")));
        player.sendMessage(Utils.colorize("&7Members (&f" + team.members.size() + "&7/&f" + plugin.getConfig().getInt("max-team-members", 50) + "&7): &f" + team.members.stream().map(id -> Optional.ofNullable(Bukkit.getOfflinePlayer(id).getName()).orElse("Unknown")).collect(Collectors.joining(", "))));
        player.sendMessage(Utils.colorize("&7PvP: " + (team.pvp ? "&aON" : "&cOFF")));
    }

    private void save() {
        data.set("teams", null);
        for (Team team : byId.values()) {
            String root = "teams." + team.id;
            data.set(root + ".name", team.name); data.set(root + ".leader", team.leader.toString());
            data.set(root + ".members", team.members.stream().map(UUID::toString).toList()); data.set(root + ".home", team.home); data.set(root + ".pvp", team.pvp);
            for (var entry : team.permissions.entrySet()) data.set(root + ".member-permissions." + entry.getKey(), new ArrayList<>(entry.getValue()));
        }
        try { data.save(dataFile); } catch (IOException exception) { plugin.getLogger().severe("Could not save teams: " + exception.getMessage()); }
    }

    private void putIcon(Inventory inventory, ConfigurationSection section, int fallbackSlot, Map<String,String> replacements) {
        if (section == null) return; int slot = section.getInt("slot", fallbackSlot); if (slot >= 0 && slot < inventory.getSize()) inventory.setItem(slot, configuredItem(section, replacements));
    }
    private ItemStack configuredItem(ConfigurationSection section, Map<String,String> replacements) {
        Material material = Material.matchMaterial(section.getString("material", "STONE")); if (material == null) material = Material.STONE;
        ItemStack item = new ItemStack(material); ItemMeta meta = item.getItemMeta(); String name = section.getString("name", " ");
        for (var replacement : replacements.entrySet()) name = name.replace(replacement.getKey(), replacement.getValue());
        meta.setDisplayName(color(name)); List<String> lore = section.getStringList("lore").stream().map(line -> { for (var replacement : replacements.entrySet()) line = line.replace(replacement.getKey(), replacement.getValue()); return color(line); }).toList();
        if (!lore.isEmpty()) meta.setLore(lore); item.setItemMeta(meta); return item;
    }
    private Team teamOf(Player player) { return byMember.get(player.getUniqueId()); }
    public String getTeamName(UUID playerId) { Team team = byMember.get(playerId); return team == null ? null : team.name; }
    private boolean isLeader(Team team, Player player) { return team.leader.equals(player.getUniqueId()); }
    private boolean has(Team team, Player player, String permission) { return isLeader(team, player) || team.permissions.getOrDefault(player.getUniqueId(), Set.of()).contains(permission); }
    private boolean has(Team team, UUID member, String permission) { return team.leader.equals(member) || team.permissions.getOrDefault(member, Set.of()).contains(permission); }
    private boolean blockedWorld(World world) { for (String value : plugin.getConfig().getStringList("Blocked-Worlds")) if (value.equalsIgnoreCase(world.getName())) return true; return false; }
    private String message(String path, String fallback) { return plugin.getConfig().getString(path, fallback); }
    private void msg(Player player, String path, String fallback) { player.sendMessage(Utils.colorize(message("messages." + path, fallback))); }
    private void msg(Player player, String path, String fallback, String placeholder, String value) { player.sendMessage(Utils.colorize(message("messages." + path, fallback).replace(placeholder, value))); }
    private String color(String value) { return Utils.colorize(value == null ? "" : value); }
    private void usage(Player player) { player.sendMessage(Utils.colorize("&e/team <create|invite|join|deny|leave|kick|disband|home|sethome|delhome|pvp|chat|info>")); }
    private String join(String[] values, int start) { return start >= values.length ? "" : String.join(" ", Arrays.copyOfRange(values, start, values.length)); }
    private void broadcastTeam(Team team, String path, String fallback, String placeholder, String value) {
        String line = Utils.colorize(message("messages." + path, fallback).replace(placeholder, value));
        for (UUID member : team.members) { Player online = Bukkit.getPlayer(member); if (online != null) online.sendMessage(line); }
    }
    private void sound(Player player, String key, Sound fallback) {
        if (!SettingsManager.preferenceEnabled(player.getUniqueId(), "sounds_notifications", true)) return;
        try { player.playSound(player.getLocation(), Sound.valueOf(plugin.getConfig().getString("Sound." + key, fallback.name())), 1f, 1f); }
        catch (IllegalArgumentException exception) { player.playSound(player.getLocation(), fallback, 1f, 1f); }
    }

    @Override public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (command.getName().equalsIgnoreCase("teamchat")) return List.of();
        if (args.length == 1) return List.of("create", "invite", "join", "accept", "deny", "leave", "kick", "disband", "home", "sethome", "delhome", "pvp", "chat", "info").stream().filter(s -> s.startsWith(args[0].toLowerCase(Locale.ROOT))).toList();
        if (args.length == 2 && List.of("invite", "kick").contains(args[0].toLowerCase(Locale.ROOT))) return Bukkit.getOnlinePlayers().stream().map(Player::getName).filter(n -> n.toLowerCase(Locale.ROOT).startsWith(args[1].toLowerCase(Locale.ROOT))).toList();
        return List.of();
    }

    private static final class Team {
        final String id, name; final UUID leader; final Set<UUID> members = new LinkedHashSet<>();
        final Map<UUID, Set<String>> permissions = new HashMap<>(); Location home; boolean pvp = true;
        Team(String id, String name, UUID leader) { this.id=id; this.name=name; this.leader=leader; }
    }
    private record Invite(String teamId, UUID inviter, long expiresAt) { }
    private enum ViewType { MAIN, PERMISSIONS }
    private record View(Inventory inventory, ViewType type, String teamId, UUID member, int page, Map<Integer,UUID> memberSlots) { }
    private enum InputType { INVITE, SEARCH }
    private record Input(InputType type, String teamId) { }
    private record PendingTeleport(BukkitTask task) { }
}
