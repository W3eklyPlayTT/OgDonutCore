package com.w3eklyplaytt.managers;

import com.w3eklyplaytt.utils.Utils;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.Chest;
import org.bukkit.command.*;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.Vector;

import java.io.File;
import java.io.IOException;
import java.util.*;

/** Custom server tools: timed 3x3 drill, chest sellaxe and connected-log treeaxe. */
public final class ToolsManager implements Listener, CommandExecutor, TabCompleter {
    private static final String ADMIN="ogdonutcore.tools.admin";
    private static final Set<String> TYPES=Set.of("drill","sellaxe","treeaxe");
    private final JavaPlugin plugin;
    private final SellManager sellManager;
    private final NamespacedKey toolKey,expiresKey;
    private final File configFile;
    private YamlConfiguration config;
    private final Set<UUID> processing= new HashSet<>();

    public ToolsManager(JavaPlugin plugin,SellManager sellManager){
        this.plugin=plugin;this.sellManager=sellManager;
        toolKey=new NamespacedKey(plugin,"custom_tool");expiresKey=new NamespacedKey(plugin,"tool_expires_at");
        configFile=new File(plugin.getDataFolder(),"tools.yml");
        if(!configFile.exists()){plugin.getDataFolder().mkdirs();plugin.saveResource("tools.yml",false);}
        reload();plugin.getServer().getPluginManager().registerEvents(this,plugin);
        PluginCommand command=plugin.getCommand("tools");if(command!=null){command.setExecutor(this);command.setTabCompleter(this);}
    }
    private void reload(){config=YamlConfiguration.loadConfiguration(configFile);}
    @Override public boolean onCommand(CommandSender sender,Command command,String label,String[] args){
        if(args.length==1&&args[0].equalsIgnoreCase("reload")){
            if(!sender.hasPermission(ADMIN)){sender.sendMessage(color("&cYou don't have permission."));return true;}
            reload();sender.sendMessage(color("&aTools configuration reloaded."));return true;
        }
        if(args.length<2||!args[0].equalsIgnoreCase("give")){sender.sendMessage(color("&eUsage: /tools give <type> [player] [hours]"));return true;}
        if(!sender.hasPermission(ADMIN)){sender.sendMessage(color("&cYou don't have permission."));return true;}
        String type;Player target;String amountArg=null;
        if(TYPES.contains(args[1].toLowerCase(Locale.ROOT))){
            type=args[1].toLowerCase(Locale.ROOT);
            if(sender instanceof Player player)target=player;
            else if(args.length>=3&&(target=Bukkit.getPlayerExact(args[2]))!=null){if(args.length>=4)amountArg=args[3];}
            else {sender.sendMessage(color("&cConsole usage: /tools give <type> <player> [hours]"));return true;}
            if(sender instanceof Player&&args.length>=3){Player named=Bukkit.getPlayerExact(args[2]);if(named!=null){target=named;if(args.length>=4)amountArg=args[3];}else amountArg=args[2];}
        }else if(args.length>=3&&TYPES.contains(args[2].toLowerCase(Locale.ROOT))){
            target=Bukkit.getPlayerExact(args[1]);if(target==null){sender.sendMessage(color("&cThat player must be online."));return true;}type=args[2].toLowerCase(Locale.ROOT);if(args.length>=4)amountArg=args[3];
        }else{sender.sendMessage(color("&cUnknown tool type. Choose drill, sellaxe, or treeaxe."));return true;}
        long hours=Math.max(1,config.getLong("tools.drill.default-hours",48));
        if(type.equals("drill")&&amountArg!=null)try{hours=Math.max(1,Math.min(87600,Long.parseLong(amountArg)));}catch(NumberFormatException e){sender.sendMessage(color("&cHours must be a whole number."));return true;}
        ItemStack item=createTool(type,hours);
        Map<Integer,ItemStack> overflow=target.getInventory().addItem(item);
        for(ItemStack stack:overflow.values())target.getWorld().dropItemNaturally(target.getLocation(),stack);
        sender.sendMessage(color("&aGave &f"+type+"&a to &f"+target.getName()+(type.equals("drill")?" &7("+hours+" hours)":"")+"."));return true;
    }
    @Override public List<String> onTabComplete(CommandSender sender,Command command,String alias,String[] args){
        if(args.length==1)return List.of("give","reload").stream().filter(x->x.startsWith(args[0].toLowerCase(Locale.ROOT))).toList();
        if(args.length==2&&args[0].equalsIgnoreCase("give"))return TYPES.stream().sorted().filter(x->x.startsWith(args[1].toLowerCase(Locale.ROOT))).toList();
        if(args.length==3&&args[0].equalsIgnoreCase("give")&&TYPES.contains(args[1].toLowerCase(Locale.ROOT)))return Bukkit.getOnlinePlayers().stream().map(Player::getName).filter(x->x.regionMatches(true,0,args[2],0,args[2].length())).toList();
        return List.of();
    }
    private ItemStack createTool(String type,long hours){
        ConfigurationSection section=config.getConfigurationSection("tools."+type);Material material=material(section==null?null:section.getString("material"),switch(type){case "drill"->Material.NETHERITE_PICKAXE;case "sellaxe"->Material.NETHERITE_AXE;default->Material.DIAMOND_AXE;});
        ItemStack item=new ItemStack(material);ItemMeta meta=item.getItemMeta();
        String display=section==null?null:section.getString("display-name");meta.setDisplayName(color(display==null?"&b"+type:display));
        List<String> lore=section==null?new ArrayList<>():new ArrayList<>(section.getStringList("lore"));long expires=0;
        if(type.equals("drill")){expires=System.currentTimeMillis()+hours*3_600_000L;}
        if(section!=null){lore=new ArrayList<>(section.getStringList("lore"));}
        if(type.equals("drill")){List<String> timed=config.getStringList("tools.drill.lore");lore=new ArrayList<>();for(String line:timed)lore.add(line.replace("%hours%",Long.toString(hours)));}
        if(!lore.isEmpty())meta.setLore(lore.stream().map(this::color).toList());
        if(type.equals("drill")){meta.addEnchant(Enchantment.SILK_TOUCH,1,true);meta.addEnchant(Enchantment.UNBREAKING,3,true);meta.addEnchant(Enchantment.MENDING,1,true);meta.getPersistentDataContainer().set(expiresKey,PersistentDataType.LONG,expires);}
        meta.getPersistentDataContainer().set(toolKey,PersistentDataType.STRING,type);item.setItemMeta(meta);return item;
    }
    private String toolType(ItemStack item){return item==null||!item.hasItemMeta()?null:item.getItemMeta().getPersistentDataContainer().get(toolKey,PersistentDataType.STRING);}
    private long expiresAt(ItemStack item){return item==null||!item.hasItemMeta()?0:item.getItemMeta().getPersistentDataContainer().getOrDefault(expiresKey,PersistentDataType.LONG,0L);}

    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void onBreak(BlockBreakEvent event){
        if(event.getBlock().getType()==Material.BEDROCK){event.setCancelled(true);return;}
        Player player=event.getPlayer();if(processing.contains(player.getUniqueId()))return;
        ItemStack tool=player.getInventory().getItemInMainHand();String type=toolType(tool);if(type==null)return;
        if(type.equals("drill")&&isDrillProtected(event.getBlock().getType())){event.setCancelled(true);return;}
        if(type.equals("drill")&&expired(tool)){event.setCancelled(true);player.getInventory().setItemInMainHand(null);player.sendMessage(color(config.getString("messages.drill-expired","&cYour drill has expired.")));return;}
        if(type.equals("sellaxe")&&event.getBlock().getState() instanceof Chest chest){
            event.setCancelled(true);
            sellManager.sellContainerContents(player,chest.getInventory());
            return;
        }
        if(type.equals("drill")){mine3x3(event,player,tool);return;}
        if(type.equals("treeaxe")&&Tag.LOGS.isTagged(event.getBlock().getType()))mineTree(event,player,tool);
    }
    private void mine3x3(BlockBreakEvent event,Player player,ItemStack tool){
        Block center=event.getBlock();List<Vector> offsets=new ArrayList<>();
        if(player.getLocation().getPitch()>45){
            // While looking down, mine a 1x3 strip for three blocks downward: a 1x3x3 shaft.
            BlockFace facing=player.getFacing();
            boolean northSouth=facing==BlockFace.NORTH||facing==BlockFace.SOUTH;
            for(int depth=0;depth<3;depth++)for(int across=-1;across<=1;across++){
                if(depth!=0||across!=0)offsets.add(northSouth
                        ?new Vector(across,-depth,0)
                        :new Vector(0,-depth,across));
            }
        }
        else {BlockFace facing=player.getFacing();boolean northSouth=facing==BlockFace.NORTH||facing==BlockFace.SOUTH;for(int a=-1;a<=1;a++)for(int b=-1;b<=1;b++)if(a!=0||b!=0)offsets.add(northSouth?new Vector(a,b,0):new Vector(0,b,a));}
        processing.add(player.getUniqueId());try{for(Vector offset:offsets){Block block=center.getRelative(offset.getBlockX(),offset.getBlockY(),offset.getBlockZ());breakExtra(block,player,tool);}}finally{processing.remove(player.getUniqueId());}
    }
    private void mineTree(BlockBreakEvent event,Player player,ItemStack tool){
        int limit=Math.max(1,Math.min(1024,config.getInt("tools.treeaxe.max-logs",256)));
        Set<Block> seen=new LinkedHashSet<>();ArrayDeque<Block> queue=new ArrayDeque<>();queue.add(event.getBlock());seen.add(event.getBlock());
        while(!queue.isEmpty()&&seen.size()<limit){Block current=queue.removeFirst();for(int dx=-1;dx<=1;dx++)for(int dy=-1;dy<=1;dy++)for(int dz=-1;dz<=1;dz++){
            if(dx==0&&dy==0&&dz==0)continue;Block next=current.getRelative(dx,dy,dz);
            if(Tag.LOGS.isTagged(next.getType())&&seen.add(next)&&seen.size()<limit)queue.addLast(next);
        }}
        processing.add(player.getUniqueId());try{for(Block block:seen)if(!block.equals(event.getBlock()))breakExtra(block,player,tool);}finally{processing.remove(player.getUniqueId());}
    }
    private void breakExtra(Block block,Player player,ItemStack tool){
        if(block.getType().isAir()||block.getType()==Material.BEDROCK||isDrillProtected(block.getType()))return;
        BlockBreakEvent extra=new BlockBreakEvent(block,player);Bukkit.getPluginManager().callEvent(extra);if(extra.isCancelled())return;
        Collection<ItemStack> drops=block.getDrops(tool,player);Location location=block.getLocation().add(0.5,0.5,0.5);block.setType(Material.AIR,false);
        for(ItemStack drop:drops)if(drop!=null&&!drop.getType().isAir())block.getWorld().dropItemNaturally(location,drop);
    }
    private boolean isDrillProtected(Material material){return config.getStringList("tools.drill.block-blacklist").stream().anyMatch(value->value.equalsIgnoreCase(material.name()));}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void onPlace(BlockPlaceEvent event){if(toolType(event.getItemInHand())!=null)event.setCancelled(true);}
    private boolean expired(ItemStack tool){long expires=expiresAt(tool);return expires>0&&System.currentTimeMillis()>=expires;}
    private Material material(String name,Material fallback){Material result=name==null?null:Material.matchMaterial(name);return result==null?fallback:result;}
    private String color(String text){return Utils.colorize(text==null?"":text.replaceAll("(?i)&(?=#([a-f0-9]{6}))",""));}
}
