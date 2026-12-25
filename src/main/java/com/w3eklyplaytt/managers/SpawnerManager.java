package com.w3eklyplaytt.managers;

import com.w3eklyplaytt.economy.EcoManager;
import com.w3eklyplaytt.utils.Utils;
import net.milkbowl.vault.economy.Economy;
import org.bukkit.*;
import org.bukkit.block.CreatureSpawner;
import org.bukkit.block.Block;
import org.bukkit.command.*;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.SpawnerSpawnEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.util.*;
import java.util.stream.Collectors;

/** Persistent virtual mob spawners with stacked placement and configurable drop storage. */
public final class SpawnerManager implements Listener, CommandExecutor, TabCompleter {
    private static final String ADMIN = "donutcore.spawner.admin";
    private final JavaPlugin plugin;
    private final SellManager sellManager;
    private final NamespacedKey itemTypeKey, itemCountKey;
    private final File spawnerFile, configFile, placedFile, storageGuiFile, confirmGuiFile;
    private YamlConfiguration spawners, settings, placedData, storageGui, confirmGui;
    private final Map<String, PlacedSpawner> placed = new HashMap<>();
    private final Map<UUID, View> views = new HashMap<>();
    private BukkitTask ticker;

    public SpawnerManager(JavaPlugin plugin, SellManager sellManager) {
        this.plugin = plugin;
        this.sellManager = sellManager;
        itemTypeKey = new NamespacedKey(plugin, "virtual_spawner_type");
        itemCountKey = new NamespacedKey(plugin, "virtual_spawner_count");
        spawnerFile = new File(plugin.getDataFolder(), "spawners.yml");
        configFile = new File(plugin.getDataFolder(), "spawner-config.yml");
        placedFile = new File(plugin.getDataFolder(), "placed-spawners.yml");
        storageGuiFile = new File(plugin.getDataFolder(), "spawner-storage.yml");
        confirmGuiFile = new File(plugin.getDataFolder(), "spawner-confirm.yml");
        copyDefault("spawners.yml"); copyDefault("spawner-config.yml"); copyDefault("spawner-storage.yml"); copyDefault("spawner-confirm.yml");
        reloadFiles(); loadPlaced();
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        PluginCommand cmd = plugin.getCommand("spawner");
        if (cmd != null) { cmd.setExecutor(this); cmd.setTabCompleter(this); }
        ticker = Bukkit.getScheduler().runTaskTimer(plugin, this::tickSpawners, 20L, 20L);
    }
    private void copyDefault(String name) { File f = new File(plugin.getDataFolder(), name); if (!f.exists()) { plugin.getDataFolder().mkdirs(); plugin.saveResource(name, false); } }
    private void reloadFiles() {
        spawners = YamlConfiguration.loadConfiguration(spawnerFile);
        settings = YamlConfiguration.loadConfiguration(configFile);
        storageGui = YamlConfiguration.loadConfiguration(storageGuiFile);
        confirmGui = YamlConfiguration.loadConfiguration(confirmGuiFile);
    }
    private void loadPlaced() {
        placedData = YamlConfiguration.loadConfiguration(placedFile);
        placed.clear();
        ConfigurationSection section = placedData.getConfigurationSection("placed"); if (section == null) return;
        for (String id : section.getKeys(false)) {
            String path = "placed." + id;
            try {
                PlacedSpawner value = new PlacedSpawner(placedData.getString(path + ".world"),
                        placedData.getInt(path + ".x"), placedData.getInt(path + ".y"), placedData.getInt(path + ".z"),
                        placedData.getString(path + ".type"), Math.max(1, placedData.getLong(path + ".count", 1)),
                        placedData.getString(path + ".owner", ""), placedData.getLong(path + ".next-run", System.currentTimeMillis()),
                        placedData.getLong(path + ".xp", 0), new HashMap<>());
                ConfigurationSection drops = placedData.getConfigurationSection(path + ".drops");
                if (drops != null) for (String mat : drops.getKeys(false)) value.drops.put(mat, drops.getLong(mat));
                if (value.world != null && spawners.isConfigurationSection("Spawners." + value.type)) placed.put(id, value);
            } catch (RuntimeException ignored) { plugin.getLogger().warning("Skipped invalid placed spawner record " + id); }
        }
    }
    private void savePlaced() {
        placedData = new YamlConfiguration();
        for (var entry : placed.entrySet()) {
            String p = "placed." + entry.getKey(); PlacedSpawner s = entry.getValue();
            placedData.set(p + ".world", s.world); placedData.set(p + ".x", s.x); placedData.set(p + ".y", s.y); placedData.set(p + ".z", s.z);
            placedData.set(p + ".type", s.type); placedData.set(p + ".count", s.count); placedData.set(p + ".owner", s.owner);
            placedData.set(p + ".next-run", s.nextRun); placedData.set(p + ".xp", s.xp); placedData.set(p + ".drops", s.drops);
        }
        try { placedData.save(placedFile); } catch (IOException e) { plugin.getLogger().severe("Could not save placed spawners: " + e.getMessage()); }
    }
    @Override public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) {
            if (sender instanceof Player player) openStorageList(player);
            else sender.sendMessage("Usage: /spawner <give|list|reload> ...");
            return true;
        }
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "list" -> { sender.sendMessage(color("&aSpawner types: &f" + String.join(", ", typeIds()))); return true; }
            case "reload" -> {
                if (!sender.hasPermission(ADMIN)) { sender.sendMessage(color("&cYou don't have permission.")); return true; }
                reloadFiles(); sender.sendMessage(color("&aSpawner configuration reloaded.")); return true;
            }
            case "give" -> {
                if (!sender.hasPermission(ADMIN)) { sender.sendMessage(color("&cYou don't have permission.")); return true; }
                if (args.length < 3) { sender.sendMessage(color("&cUsage: /spawner give <player> <type> [amount]")); return true; }
                Player target = Bukkit.getPlayerExact(args[1]); if (target == null) { sender.sendMessage(color("&cThat player must be online.")); return true; }
                String type = args[2].toLowerCase(Locale.ROOT); if (!spawners.isConfigurationSection("Spawners." + type)) { sender.sendMessage(color("&cUnknown spawner type. Use /spawner list.")); return true; }
                long count; try { count = args.length > 3 ? Long.parseLong(args[3]) : 1L; } catch (NumberFormatException e) { count = 0; }
                count = Math.max(1, Math.min(settings.getLong("max-spawners-per-stack", 100000), count));
                giveSpawnerStacks(target, target.getLocation(), type, count);
                sender.sendMessage(color("&aGave " + count + " " + type + " spawner(s) to " + target.getName() + ".")); return true;
            }
            default -> { sender.sendMessage(color("&cUsage: /spawner <give|list|reload> ...")); return true; }
        }
    }
    private List<String> typeIds() { ConfigurationSection s = spawners.getConfigurationSection("Spawners"); return s == null ? List.of() : new ArrayList<>(s.getKeys(false)); }
    private ItemStack makeSpawnerItem(String type, long count) {
        ConfigurationSection def = spawners.getConfigurationSection("Spawners." + type);
        Material material = material(def.getString("place-item.material", "SPAWNER"), Material.SPAWNER);
        int stackCount = (int)Math.max(1, Math.min(material.getMaxStackSize(), count));
        ItemStack item = new ItemStack(material, stackCount); ItemMeta meta = item.getItemMeta();
        String display = def.getString("place-item.name", "&7" + type + " Spawner");
        display = display.replace("%amount%", Long.toString(stackCount));
        meta.setDisplayName(color(display));
        meta.setLore(def.getStringList("place-item.lore").stream().map(line -> this.color(line.replace("%amount%", Long.toString(stackCount)))).collect(Collectors.toCollection(ArrayList::new)));
        meta.setMaxStackSize(material.getMaxStackSize());
        meta.getPersistentDataContainer().set(itemTypeKey, PersistentDataType.STRING, type);
        item.setItemMeta(meta); return item;
    }
    private String itemType(ItemStack item) { return item == null || !item.hasItemMeta() ? null : item.getItemMeta().getPersistentDataContainer().get(itemTypeKey, PersistentDataType.STRING); }
    private long itemCount(ItemStack item) { if(item==null||!item.hasItemMeta())return 0;long legacy=item.getItemMeta().getPersistentDataContainer().getOrDefault(itemCountKey,PersistentDataType.LONG,0L);return legacy>0?legacy:item.getAmount(); }
    private long legacyItemCount(ItemStack item) { return item==null||!item.hasItemMeta()?0:item.getItemMeta().getPersistentDataContainer().getOrDefault(itemCountKey,PersistentDataType.LONG,0L); }
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        ItemStack hand = e.getItemInHand(); String type = itemType(hand); if (type == null) return;
        Block block = e.getBlockPlaced(); if (!(block.getState() instanceof CreatureSpawner spawner)) { e.setCancelled(true); return; }
        spawner.setSpawnedType(entity(type)); spawner.update(true, false);
        Location l = block.getLocation(); long legacyCount = legacyItemCount(hand);
        // Every physical spawner block represents one spawner. Convert any old virtual-count item
        // into ordinary spawner items so its remaining count is not lost during placement.
        if (legacyCount > 1) {
            Player player = e.getPlayer();
            Bukkit.getScheduler().runTask(plugin,
                    () -> giveSpawnerStacks(player, player.getLocation(), type, legacyCount - 1));
        }
        placed.put(key(l), new PlacedSpawner(l.getWorld().getName(), l.getBlockX(), l.getBlockY(), l.getBlockZ(), type, 1, e.getPlayer().getUniqueId().toString(), System.currentTimeMillis() + interval(type), 0, new HashMap<>()));
        savePlaced();
    }
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onInteract(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getClickedBlock() == null) return;
        String id = key(e.getClickedBlock().getLocation()); PlacedSpawner sp = placed.get(id); if (sp == null) return;
        e.setCancelled(true);
        if (settings.getBoolean("ownership-enabled", false) && !owns(e.getPlayer(), sp)) { message(e.getPlayer(), "not-owner", "&cYou do not own this spawner!"); return; }
        String handType = itemType(e.getItem());
        if (handType != null) {
            if (!handType.equals(sp.type)) { e.getPlayer().sendMessage(color("&cThat spawner type doesn't match.")); return; }
            long max = settings.getLong("max-spawners-per-stack", 100000); long toAdd = Math.min(itemCount(e.getItem()), Math.max(0, max - sp.count));
            if (toAdd <= 0) { message(e.getPlayer(), "stack-limit", "&cSpawner stack is at the limit (%max%).", Map.of("%max%", Long.toString(max))); return; }
            sp.count += toAdd; consume(e.getPlayer(), e.getHand(), toAdd); savePlaced();
            message(e.getPlayer(), "add-spawner-actionbar", "&eAdded spawners! Stack: %total%", Map.of("%total%", Long.toString(sp.count))); return;
        }
        openStorage(e.getPlayer(), sp, 0);
    }
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onSpawnerSpawn(SpawnerSpawnEvent e) { if (placed.containsKey(key(e.getSpawner().getLocation()))) e.setCancelled(true); }
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityExplosion(EntityExplodeEvent e) {
        if (settings.getBoolean("can-spawner-blow-up", false)) return;
        e.blockList().removeIf(block -> placed.containsKey(key(block.getLocation())));
    }
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockExplosion(BlockExplodeEvent e) {
        if (settings.getBoolean("can-spawner-blow-up", false)) return;
        e.blockList().removeIf(block -> placed.containsKey(key(block.getLocation())));
    }
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        Location l = e.getBlock().getLocation(); String id = key(l); PlacedSpawner sp = placed.get(id); if (sp == null) return;
        Player p = e.getPlayer();
        if (settings.getBoolean("ownership-enabled", false) && !owns(p, sp)) { message(p, "not-owner", "&cYou do not own this spawner!"); e.setCancelled(true); return; }
        boolean silkRequired = settings.getBoolean("silktouch-needed", true);
        if (silkRequired && !p.getInventory().getItemInMainHand().containsEnchantment(org.bukkit.enchantments.Enchantment.SILK_TOUCH)) { message(p, "no-silk", "&cYou need Silk Touch to break this spawner!"); e.setCancelled(true); return; }
        long mined=Math.min(sp.count,p.isSneaking()?64L:1L);
        long remaining=sp.count-mined;
        if(remaining>0){
            e.setCancelled(true);
            sp.count=remaining;
            savePlaced();
            giveSpawnerStacks(p,l,sp.type,mined);
            return;
        }
        e.setDropItems(false); placed.remove(id); savePlaced();
        giveSpawnerStacks(p,l,sp.type,mined);
    }

    private void giveSpawnerStacks(Player player,Location dropLocation,String type,long amount){
        long remaining=amount;
        while(remaining>0){int stackAmount=(int)Math.min(64,remaining);Map<Integer,ItemStack> overflow=player.getInventory().addItem(makeSpawnerItem(type,stackAmount));overflow.values().forEach(drop->dropLocation.getWorld().dropItemNaturally(dropLocation,drop));remaining-=stackAmount;}
    }
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onClick(InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player p)) return; View v = views.get(p.getUniqueId()); if (v == null || e.getView().getTopInventory() != v.inventory) return;
        e.setCancelled(true); if (e.getClickedInventory() != e.getView().getTopInventory()) return;
        int slot = e.getRawSlot();
        if (v.confirm) {
            if (slot == confirmSlot("items.decline.slot", 11)) { openStorage(p, v.spawner, v.page); return; }
            if (slot == confirmSlot("items.confirm.slot", 15)) { sellAll(p, v.spawner); openStorage(p, v.spawner, v.page); return; }
            return;
        }
        int size = v.inventory.getSize();
        if (slot == storageSlot("items.drop-all.slot", 50)) { dropPage(p, v.spawner, v.storageSlots); openStorage(p, v.spawner, v.page); return; }
        if (slot == storageSlot("items.sell-all.slot", 48)) { openConfirm(p, v.spawner, v.page); return; }
        if (slot == storageSlot("items.spawner-icon.slot", 49)) { if (v.spawner.xp > 0) { int collected = (int)Math.min(Integer.MAX_VALUE, v.spawner.xp); p.giveExp(collected); v.spawner.xp -= collected; savePlaced(); openStorage(p, v.spawner, v.page); } return; }
        if (slot == storageSlot("Navigation.Next-Page.slot", 53)) { openStorage(p, v.spawner, v.page + 1); return; }
        if (slot == storageSlot("Navigation.Prev-Page.slot", 45)) { openStorage(p, v.spawner, Math.max(0, v.page - 1)); return; }
        StoredStack selected = v.storageSlots.get(slot);
        if (selected != null) withdraw(p, v.spawner, selected);
    }
    @EventHandler public void onDrag(InventoryDragEvent e) { if (e.getWhoClicked() instanceof Player p) { View v = views.get(p.getUniqueId()); if (v != null && e.getView().getTopInventory() == v.inventory) e.setCancelled(true); } }
    @EventHandler public void onClose(InventoryCloseEvent e) { if (e.getPlayer() instanceof Player p) { View v=views.get(p.getUniqueId()); if(v!=null && e.getInventory()==v.inventory) Bukkit.getScheduler().runTask(plugin,()->{if(views.get(p.getUniqueId())==v)views.remove(p.getUniqueId());}); } }

    private void tickSpawners() {
        long now = System.currentTimeMillis(); boolean changed = false;
        for (PlacedSpawner sp : placed.values()) {
            World world = Bukkit.getWorld(sp.world); if (world == null || !world.isChunkLoaded(sp.x >> 4, sp.z >> 4)) continue;
            long interval = interval(sp.type); if (now < sp.nextRun) continue;
            ConfigurationSection def = spawnerDef(sp.type); if (def == null) continue;
            long available = Math.max(1, def.getLong("max-items", 5760));
            ConfigurationSection drops = def.getConfigurationSection("item.drops"); if (drops != null) {
                Location dropLocation = new Location(world, sp.x + 0.5, sp.y - 0.25, sp.z + 0.5);
                for (String materialName : drops.getKeys(false)) {
                    if (available <= 0) break;
                    Material material = Material.matchMaterial(materialName);
                    if (material == null || material.isAir()) continue;
                    long configuredAmount = Math.max(0, drops.getLong(materialName, 1));
                    long produced;
                    try { produced = Math.multiplyExact(configuredAmount, sp.count); }
                    catch (ArithmeticException ignored) { produced = available; }
                    long amount = Math.min(available, produced);
                    if (amount > 0) sp.drops.merge(material.name(), amount, (current, added) -> {
                        try { return Math.addExact(current, added); }
                        catch (ArithmeticException ignored) { return Long.MAX_VALUE; }
                    });
                    available -= amount;
                }
            }
            sp.xp = Math.min(Integer.MAX_VALUE, sp.xp + (long) def.getInt("xp-amount", 0) * sp.count);
            sp.nextRun = now + interval; changed = true;
        }
        if (changed) savePlaced();
    }
    private void openStorageList(Player p) { p.sendMessage(color("&eHold a spawner item to place it. Right-click your placed spawner to manage its stored drops.")); }
    private void openStorage(Player p, PlacedSpawner sp, int page) {
        int size = Math.max(9, Math.min(54, storageGui.getInt("Size", 54))); size = (size + 8) / 9 * 9;
        String guiTitle=spawnerDef(sp.type).getString("title","&8Spawner Storage").replace("%amount%",Long.toString(sp.count));
        Inventory inv = Bukkit.createInventory(null, size, color(storageGui.getString("Title", guiTitle)));
        int contentSize=size-9, start=Math.max(0,page)*contentSize;
        List<StoredStack> storageStacks = storageStacks(sp);
        Map<Integer,StoredStack> visibleStacks = new HashMap<>();
        for(int index=start;index<Math.min(storageStacks.size(),start+contentSize);index++) {
            StoredStack stored=storageStacks.get(index); ItemStack stack=new ItemStack(stored.material,stored.amount); ItemMeta meta=stack.getItemMeta();
            double unitWorth=spawnerDef(sp.type).getDouble("item.prices."+stored.materialName,0);
            String worth=sellManager.worthLore(p,unitWorth,stored.material); if(worth!=null)meta.setLore(List.of(worth)); stack.setItemMeta(meta);
            int slot=index-start; inv.setItem(slot,stack); visibleStacks.put(slot,stored);
        }
        ConfigurationSection d=storageGui.getConfigurationSection("items.drop-all"), s=storageGui.getConfigurationSection("items.sell-all");
        if(d!=null) putConfigured(inv,d,storageGui.getInt("items.drop-all.slot",50),1,Map.of());
        if(s!=null) putConfigured(inv,s,storageGui.getInt("items.sell-all.slot",48),1,Map.of());
        ConfigurationSection icon=storageGui.getConfigurationSection("items.spawner-icon"); if(icon!=null) { ConfigurationSection def=spawnerDef(sp.type); ConfigurationSection guiIcon=def.getConfigurationSection("gui-icon"); Material mat=material(def.getString("gui-icon.material","SPAWNER"),Material.SPAWNER); ItemStack it=new ItemStack(mat); ItemMeta m=it.getItemMeta(); m.setDisplayName(color(def.getString("gui-icon.name", sp.type+" Spawner").replace("%amount%",Long.toString(sp.count)))); long stored=sp.drops.values().stream().mapToLong(Long::longValue).sum(); double maxItems=Math.max(1,def.getDouble("max-items",5760)); List<String> lore=guiIcon==null?new ArrayList<>():guiIcon.getStringList("lore").stream().map(line->color(line.replace("%fill-percentage%",String.format(Locale.US,"%.1f",Math.min(100,stored*100.0/maxItems))))).collect(Collectors.toCollection(ArrayList::new)); lore.add(color("&7Stored XP: &e"+sp.xp)); m.setLore(lore); it.setItemMeta(m); inv.setItem(storageGui.getInt("items.spawner-icon.slot",49),it); }
        if(page>0) putConfigured(inv,storageGui.getConfigurationSection("Navigation.Prev-Page"),storageSlot("Navigation.Prev-Page.slot",45),1,Map.of());
        if(start+contentSize<storageStacks.size()) putConfigured(inv,storageGui.getConfigurationSection("Navigation.Next-Page"),storageSlot("Navigation.Next-Page.slot",53),1,Map.of());
        views.put(p.getUniqueId(),new View(inv,sp,page,false,visibleStacks));p.openInventory(inv);
    }
    private void openConfirm(Player p,PlacedSpawner sp,int page) {
        int size=Math.max(9,Math.min(54,confirmGui.getInt("Size",27))); size=(size+8)/9*9;
        String title=color(confirmGui.getString("Title","&8Confirm sell")); Inventory inv=Bukkit.createInventory(null,size,title);
        ConfigurationSection all=confirmGui.getConfigurationSection("items"); double value=storageValue(sp);
        if(all!=null) for(String key:all.getKeys(false)) { ConfigurationSection item=all.getConfigurationSection(key); if(item==null)continue; int slot=item.getInt("slot",-1); if(slot<0||slot>=size)continue;
            if(key.equals("contents")) { Map<String,String> repl=Map.of("%amount%",Long.toString(sp.drops.values().stream().mapToLong(Long::longValue).sum()),"%item%","stored drops"); putConfigured(inv,item,slot,1,repl); }
            else putConfigured(inv,item,slot,1,Map.of("%items-value%",EcoManager.getInstance().format(value))); }
        views.put(p.getUniqueId(),new View(inv,sp,page,true,Map.of()));p.openInventory(inv);
    }
    private void putConfigured(Inventory inv,ConfigurationSection item,int slot,int amount,Map<String,String> repl) {
        if(item==null||slot<0||slot>=inv.getSize())return; Material mat=material(item.getString("material","PAPER"),Material.PAPER); ItemStack stack=new ItemStack(mat,Math.min(mat.getMaxStackSize(),Math.max(1,amount))); ItemMeta meta=stack.getItemMeta();
        String name=item.getString("display-name",item.getString("name")); if(name!=null)meta.setDisplayName(color(replace(name,repl)));
        List<String> lore=item.getStringList("lore").stream().map(x->color(replace(x,repl))).toList();if(!lore.isEmpty())meta.setLore(lore);stack.setItemMeta(meta);inv.setItem(slot,stack);
    }
    private List<StoredStack> storageStacks(PlacedSpawner sp) {
        List<StoredStack> result=new ArrayList<>();
        for(var entry:sp.drops.entrySet()) { Material mat=material(entry.getKey(),Material.BARRIER);long left=entry.getValue();while(left>0){int amount=(int)Math.min(64,left);result.add(new StoredStack(entry.getKey(),mat,amount));left-=amount;} }
        return result;
    }
    private void withdraw(Player p,PlacedSpawner sp,StoredStack stack) { long stored=sp.drops.getOrDefault(stack.materialName,0L);int amount=(int)Math.min(stored,stack.amount);if(amount<=0)return;ItemStack item=new ItemStack(stack.material,amount);Map<Integer,ItemStack> overflow=p.getInventory().addItem(item);int given=amount-(overflow.isEmpty()?0:overflow.values().stream().mapToInt(ItemStack::getAmount).sum());if(given<=0){p.sendMessage(color("&cYour inventory is full."));return;}long left=stored-given;if(left==0)sp.drops.remove(stack.materialName);else sp.drops.put(stack.materialName,left);savePlaced();openStorage(p,sp,views.get(p.getUniqueId()).page); }
    private void dropPage(Player p, PlacedSpawner sp, Map<Integer, StoredStack> pageStacks) {
        Location target = p.getEyeLocation();
        var hit = p.getWorld().rayTraceBlocks(target, target.getDirection(), 6.0);
        Location dropLocation = hit == null
                ? target.add(target.getDirection().multiply(3.0))
                : hit.getHitPosition().toLocation(p.getWorld());

        boolean dropped = false;
        for (StoredStack stack : pageStacks.values()) {
            long stored = sp.drops.getOrDefault(stack.materialName, 0L);
            int amount = (int) Math.min(stored, stack.amount);
            if (amount <= 0) continue;

            p.getWorld().dropItem(dropLocation, new ItemStack(stack.material, amount));
            long remaining = stored - amount;
            if (remaining == 0) sp.drops.remove(stack.materialName);
            else sp.drops.put(stack.materialName, remaining);
            dropped = true;
        }
        if (!dropped) p.sendMessage(color("&cThere is no loot on this page to drop."));
        savePlaced();
    }
    private void sellAll(Player p,PlacedSpawner sp) { Economy eco=Bukkit.getServicesManager().load(Economy.class);double value=storageValue(sp);if(eco==null||value<=0){p.sendMessage(color("&cNo sellable items or economy provider is available."));return;} if(!eco.depositPlayer(p,value).transactionSuccess()){p.sendMessage(color("&cCould not deposit the sale."));return;}sp.drops.clear();savePlaced();p.sendMessage(color(settings.getString("messages.sell-chat","&#38f616+$%amount%").replace("%amount%",EcoManager.getInstance().format(value)))); }
    private double storageValue(PlacedSpawner sp) { ConfigurationSection prices=spawnerDef(sp.type)==null?null:spawnerDef(sp.type).getConfigurationSection("item.prices");double total=0;if(prices!=null)for(var e:sp.drops.entrySet())total+=prices.getDouble(e.getKey(),0)*e.getValue();return Double.isFinite(total)?total:0; }
    private long interval(String type) { return Math.max(1,spawnerDef(type)==null?60:spawnerDef(type).getLong("time",60))*1000L; }
    private ConfigurationSection spawnerDef(String type) { return spawners.getConfigurationSection("Spawners."+type); }
    private EntityType entity(String type) { try{return EntityType.valueOf(spawnerDef(type).getString("spawner-name",type).toUpperCase(Locale.ROOT));}catch(Exception e){return EntityType.PIG;} }
    private boolean owns(Player p,PlacedSpawner s) { return s.owner.equals(p.getUniqueId().toString())||p.hasPermission(ADMIN); }
    private void consume(Player p,EquipmentSlot hand,long count) { ItemStack item=hand==EquipmentSlot.OFF_HAND?p.getInventory().getItemInOffHand():p.getInventory().getItemInMainHand();long legacy=legacyItemCount(item);if(legacy>0){long left=legacy-count;if(left<=0){if(hand==EquipmentSlot.OFF_HAND)p.getInventory().setItemInOffHand(null);else p.getInventory().setItemInMainHand(null);}else{ItemMeta m=item.getItemMeta();m.getPersistentDataContainer().set(itemCountKey,PersistentDataType.LONG,left);item.setItemMeta(m);}return;}int left=item.getAmount()-(int)count;if(left<=0){if(hand==EquipmentSlot.OFF_HAND)p.getInventory().setItemInOffHand(null);else p.getInventory().setItemInMainHand(null);}else item.setAmount(left); }
    private String key(Location l) { return l.getWorld().getName()+":"+l.getBlockX()+":"+l.getBlockY()+":"+l.getBlockZ(); }
    private int storageSlot(String p,int d) { return storageGui.getInt(p,d); } private int confirmSlot(String p,int d) { return confirmGui.getInt(p,d); }
    private String pretty(String s) { String t=s.toLowerCase(Locale.ROOT).replace('_',' ');return Character.toUpperCase(t.charAt(0))+t.substring(1); }
    private String replace(String s,Map<String,String> r) { for(var e:r.entrySet())s=s.replace(e.getKey(),e.getValue());return s; }
    private Material material(String n,Material fallback) { Material m=n==null?null:Material.matchMaterial(n);return m==null?fallback:m; }
    private String color(String s) { return Utils.colorize(s==null?"":s.replaceAll("(?i)&(?=#([a-f0-9]{6}))","")); }
    private void message(Player p,String key,String fallback) { message(p,key,fallback,Map.of()); }
    private void message(Player p,String key,String fallback,Map<String,String> repl) { String text=settings.getString("messages."+key,fallback);p.sendMessage(color(replace(text,repl))); }
    @Override public List<String> onTabComplete(CommandSender s,Command c,String a,String[] args) { if(args.length==1)return List.of("give","list","reload").stream().filter(x->x.startsWith(args[0].toLowerCase(Locale.ROOT))).toList(); if(args.length==2&&args[0].equalsIgnoreCase("give"))return Bukkit.getOnlinePlayers().stream().map(Player::getName).filter(x->x.toLowerCase(Locale.ROOT).startsWith(args[1].toLowerCase(Locale.ROOT))).toList();if(args.length==3&&args[0].equalsIgnoreCase("give"))return typeIds().stream().filter(x->x.startsWith(args[2].toLowerCase(Locale.ROOT))).toList();return List.of(); }
    public void close() { if(ticker!=null)ticker.cancel();savePlaced(); }
    private static final class PlacedSpawner { final String world;final int x,y,z;final String type,owner;long count,nextRun,xp;final Map<String,Long> drops;PlacedSpawner(String w,int x,int y,int z,String t,long c,String o,long n,long xp,Map<String,Long>d){world=w;this.x=x;this.y=y;this.z=z;type=t;count=c;owner=o;nextRun=n;this.xp=xp;drops=d;} }
    private record StoredStack(String materialName,Material material,int amount) { }
    private record View(Inventory inventory,PlacedSpawner spawner,int page,boolean confirm,Map<Integer,StoredStack> storageSlots) { }
}
