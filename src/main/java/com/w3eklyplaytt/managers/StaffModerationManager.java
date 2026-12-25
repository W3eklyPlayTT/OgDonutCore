package com.w3eklyplaytt.managers;

import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import org.bukkit.OfflinePlayer;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabCompleter;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import com.w3eklyplaytt.utils.Utils;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.Map;
import java.util.HashMap;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Locale;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.concurrent.ConcurrentHashMap;
import java.security.SecureRandom;

public final class StaffModerationManager implements Listener, CommandExecutor, TabCompleter {
    private final JavaPlugin plugin;
    private final File muteFile;
    private final File reasonsFile;
    private final File banFile;
    private final Set<UUID> muted = ConcurrentHashMap.newKeySet();
    private final Map<UUID, BanRecord> bans = new ConcurrentHashMap<>();
    private final SecureRandom banIdRandom = new SecureRandom();
    private static final String BAN_ID_CHARACTERS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";
    private FileConfiguration reasons;

    public StaffModerationManager(JavaPlugin plugin) {
        this.plugin = plugin;
        muteFile = new File(plugin.getDataFolder(), "staff-mutes.yml");
        reasonsFile = new File(plugin.getDataFolder(), "staff.yml");
        banFile = new File(plugin.getDataFolder(), "staff-bans.yml");
        loadMutes();
        loadBans();
        reloadReasons();
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        for (String commandName : List.of("odcban", "odcunban", "odcmute", "odcunmute", "checkban")) {
            PluginCommand command = plugin.getCommand(commandName);
            if (command != null) { command.setExecutor(this); command.setTabCompleter(this); }
        }
    }

    public boolean isMuted(OfflinePlayer player) { return muted.contains(player.getUniqueId()); }
    public boolean isMuted(UUID playerId) { return muted.contains(playerId); }
    public String mutedMessage() { return color(reasons.getString("muted-message", "&cYou are muted and cannot chat.")); }
    public boolean mute(OfflinePlayer player) {
        UUID id = player.getUniqueId();
        if (!muted.add(id)) return false;
        if (saveMutes()) return true;
        muted.remove(id);
        return false;
    }
    public boolean unmute(OfflinePlayer player) {
        UUID id = player.getUniqueId();
        if (!muted.remove(id)) return false;
        if (saveMutes()) return true;
        muted.add(id);
        return false;
    }

    public boolean ban(OfflinePlayer player, String reason, String staff) {
        return ban(player,reason,staff,0L);
    }
    public boolean ban(OfflinePlayer player, String reason, String staff, long durationMillis) {
        UUID id=player.getUniqueId(); long expiresAt=durationMillis<=0?0:System.currentTimeMillis()+durationMillis;
        BanRecord previous=bans.put(id,new BanRecord(newBanId(),player.getName()==null?"Unknown":player.getName(),reason,staff,System.currentTimeMillis(),expiresAt));
        if(!saveBans()){if(previous==null)bans.remove(id);else bans.put(id,previous);return false;}
        Player online=player.getPlayer();if(online!=null)online.kickPlayer(banScreen(player.getName(),bans.get(id)));
        return true;
    }
    public boolean unban(OfflinePlayer player) { BanRecord old=bans.remove(player.getUniqueId());if(old==null)return false;if(saveBans())return true;bans.put(player.getUniqueId(),old);return false; }

    private String newBanId(){String id;do{StringBuilder value=new StringBuilder("#");for(int i=0;i<8;i++)value.append(BAN_ID_CHARACTERS.charAt(banIdRandom.nextInt(BAN_ID_CHARACTERS.length())));id=value.toString();}while(hasBanId(id));return id;}
    private boolean hasBanId(String id){for(BanRecord record:bans.values())if(record.id.equalsIgnoreCase(id))return true;return false;}
    private BanRecord findBan(String id){return bans.values().stream().filter(b->b.id.equalsIgnoreCase(id)).findFirst().orElse(null);}

    /** Executes built-in punishments from staff.yml regardless of command-name conflicts with other plugins. */
    public boolean executeConfiguredPunishment(CommandSender sender,String configured) {
        String normalized=configured.stripLeading().replaceFirst("^/","");String[] parts=normalized.split("\\s+",4);if(parts.length<2)return false;
        String action=parts[0].toLowerCase(Locale.ROOT);if(!Set.of("ban","odcban","unban","odcunban","mute","odcmute","unmute","odcunmute").contains(action))return false;
        @SuppressWarnings("deprecation") OfflinePlayer target=Bukkit.getOfflinePlayer(parts[1]);
        if(action.equals("unban")||action.equals("odcunban")){unban(target);return true;}
        String reason="Staff action"; long duration=0L;
        if(action.equals("ban")||action.equals("odcban")) {
            if(parts.length>=3) {
                Long parsed=parseDuration(parts[2]);
                if(parsed!=null){duration=parsed;reason=parts.length>=4?parts[3]:"Staff action";}
                else reason=normalized.substring(normalized.indexOf(parts[2])).trim();
            }
        } else if(parts.length>=3) reason=normalized.substring(normalized.indexOf(parts[2])).trim();
        String staff=sender instanceof Player p?p.getName():"Console";
        if(action.equals("mute")||action.equals("odcmute")){mute(target);if(target.getPlayer()!=null)target.getPlayer().sendMessage(color(reasons.getString("muted-message","&#ff4d4dYou have been muted.")));return true;}
        ban(target,reason,staff,duration);return true;
    }

    public void reloadReasons() {
        if (!reasonsFile.exists()) plugin.getDataFolder().mkdirs();
        reasons = YamlConfiguration.loadConfiguration(reasonsFile);
        reasons.addDefault("name-hide-skin-source", "Steve");
        reasons.addDefault("offend-reasons.example.commands", List.of("msg %player% A staff member marked you for review."));
        reasons.addDefault("ban-screen",List.of("&#ff4040&lYOU ARE BANNED","","&#eeeeeeReason: &f%reason%","&#aaaaaaAppeal on our Discord"));
        reasons.addDefault("muted-message","&#ff4d4dYou are muted and cannot chat.");
        reasons.addDefault("sign-muted-message","&#ff4d4dMuted players cannot edit signs.");
        reasons.addDefault("sign-filter-message","&#ff4d4dThat sign text is not allowed.");
        reasons.addDefault("date-format", "yyyy-MM-dd");
        reasons.addDefault("time-format", "HH:mm:ss");
        reasons.addDefault("datetime-format", "yyyy-MM-dd HH:mm:ss z");
        reasons.addDefault("ban-id-line", "&7Ban ID: &f%id%");
        reasons.options().copyDefaults(true);
        try { reasons.save(reasonsFile); }
        catch (IOException exception) { throw new IllegalStateException("Could not save staff.yml", exception); }
    }

    public Set<String> getReasons() {
        ConfigurationSection section = reasons.getConfigurationSection("offend-reasons");
        return section == null ? Set.of() : Set.copyOf(section.getKeys(false));
    }
    public List<String> getCommands(String reason) { return reasons.getStringList("offend-reasons." + reason + ".commands"); }
    public String skinSource() { return reasons.getString("name-hide-skin-source", "Steve"); }
    public String formatDate(Date date) { return formatDateValue("date-format", "yyyy-MM-dd", date); }
    public String formatTime(Date date) { return formatDateValue("time-format", "HH:mm:ss", date); }
    public String formatDateTime(Date date) { return formatDateValue("datetime-format", "yyyy-MM-dd HH:mm:ss z", date); }
    private String formatDateValue(String path,String fallback,Date date) {
        String pattern=reasons.getString(path,fallback);
        try { return new SimpleDateFormat(pattern,Locale.ROOT).format(date); }
        catch(IllegalArgumentException exception) { plugin.getLogger().warning("Invalid staff.yml "+path+" pattern; using "+fallback); return new SimpleDateFormat(fallback,Locale.ROOT).format(date); }
    }

    @EventHandler
    public void onChat(AsyncChatEvent event) {
        if (!isMuted(event.getPlayer())) return;
        event.setCancelled(true);
        event.getPlayer().sendMessage(Component.text(color(reasons.getString("muted-message","&cYou are muted and cannot chat."))));
    }

    @EventHandler(priority=org.bukkit.event.EventPriority.HIGHEST,ignoreCancelled=true)
    public void onSignChange(SignChangeEvent event) {
        if(isMuted(event.getPlayer())){event.setCancelled(true);event.getPlayer().sendMessage(color(reasons.getString("sign-muted-message","&cMuted players cannot edit signs.")));return;}
        FileConfiguration chat=org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(new File(plugin.getDataFolder(),"messages.yml"));
        List<String> prohibited=chat.getStringList("chat.filters.swear.words");
        for(String line:event.getLines()) for(String word:prohibited) if(!word.isBlank()&&line.toLowerCase(Locale.ROOT).contains(word.toLowerCase(Locale.ROOT))){event.setCancelled(true);event.getPlayer().sendMessage(color(reasons.getString("sign-filter-message","&cThat sign text is not allowed.")));return;}
    }

    @EventHandler public void onPreLogin(AsyncPlayerPreLoginEvent event) {
        BanRecord ban=bans.get(event.getUniqueId());if(ban==null)return;
        if(ban.expiresAt>0&&ban.expiresAt<=System.currentTimeMillis()){bans.remove(event.getUniqueId(),ban);saveBans();return;}
        event.disallow(AsyncPlayerPreLoginEvent.Result.KICK_BANNED,banScreen(event.getName(),ban));
    }

    private String banScreen(String name,BanRecord ban){List<String> lines=new ArrayList<>(reasons.getStringList("ban-screen"));if(lines.isEmpty())lines.addAll(List.of("&cYou are banned","&7Reason: &f%reason%"));if(lines.stream().noneMatch(line->line.contains("%id%")))lines.add(reasons.getString("ban-id-line","&7Ban ID: &f%id%"));String expires=formatBanTimeRemaining(ban.expiresAt);String text=String.join("\n",lines).replace("%player%",name==null?ban.name:name).replace("%reason%",ban.reason).replace("%staff%",ban.staff).replace("%id%","ODCBANIDTOKEN").replace("%expires%",expires).replace("%date%",formatDate(new Date(ban.createdAt))).replace("%time%",formatTime(new Date(ban.createdAt)));return color(text).replace("ODCBANIDTOKEN",ban.id);}
    private String formatBanTimeRemaining(long expiresAt){
        if(expiresAt<=0)return "Never";
        long seconds=Math.max(0,(expiresAt-System.currentTimeMillis()+999)/1000);
        long days=seconds/86_400;
        if(days>0)return days+" Days "+(seconds%86_400)/3_600+" Hours";
        long hours=seconds/3_600;
        if(hours>0)return hours+" Hours "+(seconds%3_600)+" Seconds";
        long minutes=seconds/60;
        if(minutes>0)return minutes+" Minutes "+(seconds%60)+" Seconds";
        return seconds+" Seconds";
    }
    private String colorBanIdLine(BanRecord record){return color("&cBan ID: &fODCBANIDTOKEN").replace("ODCBANIDTOKEN",record.id);}
    private String color(String text){return Utils.colorize(text==null?"":text.replaceAll("(?i)&(?=#([a-f0-9]{6}))",""));}

    @Override public boolean onCommand(CommandSender sender,Command command,String label,String[] args){
        String name=command.getName().toLowerCase(Locale.ROOT);
        if(name.equals("checkban")){
            if(!sender.hasPermission("ogdonutcore.staff.ban")&&!sender.hasPermission("mod")){sender.sendMessage(color("&cYou don't have permission."));return true;}
            if(args.length!=1){sender.sendMessage(color("&eUsage: /checkban <id>"));return true;}
            BanRecord record=findBan(args[0]);if(record==null){sender.sendMessage(color("&cNo ban found with ID &f"+args[0]+"&c."));return true;}
            String expires=record.expiresAt<=0?"Permanent":new SimpleDateFormat("yyyy-MM-dd HH:mm:ss z",Locale.ROOT).format(new Date(record.expiresAt));
            sender.sendMessage(color("&8&m--------------------"));
            sender.sendMessage(colorBanIdLine(record));sender.sendMessage(color("&7Player: &f"+record.name));sender.sendMessage(color("&7Reason: &f"+record.reason));
            sender.sendMessage(color("&7Banned by: &f"+record.staff));sender.sendMessage(color("&7Banned at: &f"+formatDateTime(new Date(record.createdAt))));sender.sendMessage(color("&7Expires: &f"+expires));sender.sendMessage(color("&8&m--------------------"));return true;
        }
        boolean isBan=name.equals("odcban"),isUnban=name.equals("odcunban"),isMute=name.equals("odcmute");
        String permission=isBan||isUnban?"ogdonutcore.staff.ban":"ogdonutcore.staff.mute";
        if(!sender.hasPermission(permission) && !sender.hasPermission("mod")){sender.sendMessage(color("&cYou don't have permission."));return true;}
        if(args.length<1){sender.sendMessage(color(isBan?"&eUsage: /odcban <player> [duration] [reason]":"&eUsage: /"+label+" <player> [reason]"));return true;}
        @SuppressWarnings("deprecation") OfflinePlayer target=Bukkit.getOfflinePlayer(args[0]);String reason="Staff action";long duration=0L;
        if(isBan&&args.length>1){Long parsed=parseDuration(args[1]);if(parsed!=null){duration=parsed;reason=args.length>2?String.join(" ",Arrays.copyOfRange(args,2,args.length)):"Staff action";}else reason=String.join(" ",Arrays.copyOfRange(args,1,args.length));}
        else if(args.length>1)reason=String.join(" ",Arrays.copyOfRange(args,1,args.length));
        boolean changed=isUnban?unban(target):isMute?mute(target):isBan?ban(target,reason,sender instanceof Player p?p.getName():"Console",duration):unmute(target);
        if(changed&&isMute&&target.getPlayer()!=null)target.getPlayer().sendMessage(color(reasons.getString("muted-message","&cYou have been muted.")));
        if(changed)sender.sendMessage(color("&a"+(isBan?"Banned ":isUnban?"Unbanned ":isMute?"Muted ":"Unmuted ")+(target.getName()==null?args[0]:target.getName())+"."));
        else sender.sendMessage(color("&cNo change was made; check the player and saved moderation data."));return true;
    }
    @Override public List<String> onTabComplete(CommandSender sender,Command command,String alias,String[] args){if(args.length==1)return Bukkit.getOnlinePlayers().stream().map(Player::getName).filter(n->n.regionMatches(true,0,args[0],0,args[0].length())).toList();if(args.length==2&&command.getName().equalsIgnoreCase("odcban"))return List.of("perm","1h","1d","7d","30d").stream().filter(v->v.startsWith(args[1].toLowerCase(Locale.ROOT))).toList();return List.of();}

    private Long parseDuration(String value){
        String raw=value.toLowerCase(Locale.ROOT);
        if(raw.equals("perm")||raw.equals("permanent"))return 0L;
        if(raw.length()<2)return null;
        char unit=raw.charAt(raw.length()-1);long multiplier=switch(unit){case 's'->1000L;case 'm'->60_000L;case 'h'->3_600_000L;case 'd'->86_400_000L;case 'w'->604_800_000L;case 'y'->31_536_000_000L;default->0L;};
        if(multiplier==0)return null;
        try{return Math.multiplyExact(Long.parseLong(raw.substring(0,raw.length()-1)),multiplier);}catch(RuntimeException ignored){return null;}
    }

    private void loadMutes() {
        if (!muteFile.exists()) {
            plugin.getDataFolder().mkdirs();
            try { muteFile.createNewFile(); }
            catch (IOException exception) { throw new IllegalStateException("Could not create staff-mutes.yml", exception); }
        }
        FileConfiguration config = YamlConfiguration.loadConfiguration(muteFile);
        for (String value : config.getStringList("muted-players")) {
            try { muted.add(UUID.fromString(value)); }
            catch (IllegalArgumentException ignored) { plugin.getLogger().warning("Ignoring invalid muted UUID: " + value); }
        }
    }

    private void loadBans(){
        if(!banFile.exists()){plugin.getDataFolder().mkdirs();try{banFile.createNewFile();}catch(IOException e){throw new IllegalStateException("Could not create staff-bans.yml",e);}}
        FileConfiguration config=YamlConfiguration.loadConfiguration(banFile);ConfigurationSection section=config.getConfigurationSection("bans");if(section==null)return;
        boolean migrated=false;
        for(String id:section.getKeys(false))try{UUID uuid=UUID.fromString(id);String path="bans."+id;String banId=config.getString(path+".id");long created=config.getLong(path+".created-at",System.currentTimeMillis());if(banId==null||!banId.matches("#[A-Za-z0-9]{8}")) {banId=newBanId();migrated=true;}if(!config.contains(path+".created-at"))migrated=true;bans.put(uuid,new BanRecord(banId,config.getString(path+".name","Unknown"),config.getString(path+".reason","Banned"),config.getString(path+".staff","Console"),created,config.getLong(path+".expires-at",0L)));}catch(IllegalArgumentException ignored){}
        if(migrated)saveBans();
    }
    private boolean saveBans(){FileConfiguration config=new YamlConfiguration();for(var e:bans.entrySet()){String path="bans."+e.getKey();config.set(path+".id",e.getValue().id);config.set(path+".name",e.getValue().name);config.set(path+".reason",e.getValue().reason);config.set(path+".staff",e.getValue().staff);config.set(path+".created-at",e.getValue().createdAt);config.set(path+".expires-at",e.getValue().expiresAt);}try{config.save(banFile);return true;}catch(IOException e){plugin.getLogger().severe("Could not save bans: "+e.getMessage());return false;}}

    private boolean saveMutes() {
        FileConfiguration config = YamlConfiguration.loadConfiguration(muteFile);
        config.set("muted-players", muted.stream().map(UUID::toString).sorted().toList());
        try { config.save(muteFile); return true; }
        catch (IOException exception) { plugin.getLogger().severe("Could not save staff mutes: " + exception.getMessage()); return false; }
    }
    private record BanRecord(String id,String name,String reason,String staff,long createdAt,long expiresAt){}
}
