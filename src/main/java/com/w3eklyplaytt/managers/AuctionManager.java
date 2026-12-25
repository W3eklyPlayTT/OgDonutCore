package com.w3eklyplaytt.managers;

import com.w3eklyplaytt.economy.EcoManager;
import com.w3eklyplaytt.utils.Utils;
import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** Persistent, Vault-backed player auction house. */
public final class AuctionManager implements CommandExecutor, TabCompleter, Listener {
    private static final int PAGE_SIZE = 45;
    private static final int PAGE_PREVIOUS = 45;
    private static final int PAGE_NEXT = 53;
    private final JavaPlugin plugin;
    private final File dataFile;
    private final Map<Integer, Listing> listings = new LinkedHashMap<>();
    private final Map<UUID, View> views = new HashMap<>();
    private int nextId = 1;

    public AuctionManager(JavaPlugin plugin) {
        this.plugin = plugin;
        this.dataFile = new File(plugin.getDataFolder(), "auction-data.yml");
        load();
        PluginCommand command = plugin.getCommand("ah");
        if (command != null) {
            command.setExecutor(this);
            command.setTabCompleter(this);
        }
        Bukkit.getPluginManager().registerEvents(this, plugin);
    }

    private void load() {
        YamlConfiguration data = YamlConfiguration.loadConfiguration(dataFile);
        nextId = Math.max(1, data.getInt("next-id", 1));
        ConfigurationSection section = data.getConfigurationSection("listings");
        if (section == null) return;
        for (String rawId : section.getKeys(false)) {
            try {
                int id = Integer.parseInt(rawId);
                UUID owner = UUID.fromString(data.getString("listings." + rawId + ".owner", ""));
                ItemStack item = data.getItemStack("listings." + rawId + ".item");
                double price = data.getDouble("listings." + rawId + ".price", -1);
                String seller = data.getString("listings." + rawId + ".seller", "Player");
                if (item == null || item.getType().isAir() || !Double.isFinite(price) || price <= 0) continue;
                listings.put(id, new Listing(id, owner, seller, price, item));
                nextId = Math.max(nextId, id + 1);
            } catch (IllegalArgumentException ignored) {
                plugin.getLogger().warning("Ignoring invalid auction listing " + rawId + ".");
            }
        }
    }

    private void save() {
        YamlConfiguration data = new YamlConfiguration();
        data.set("next-id", nextId);
        for (Listing listing : listings.values()) {
            String path = "listings." + listing.id;
            data.set(path + ".owner", listing.owner.toString());
            data.set(path + ".seller", listing.seller);
            data.set(path + ".price", listing.price);
            data.set(path + ".item", listing.item);
        }
        try {
            File parent = dataFile.getParentFile();
            if (parent != null) parent.mkdirs();
            data.save(dataFile);
        } catch (IOException exception) {
            plugin.getLogger().severe("Could not save auction listings: " + exception.getMessage());
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage("Auction House commands are for players.");
            return true;
        }
        if (args.length == 0 || args[0].equalsIgnoreCase("open")) {
            open(player, 0);
            return true;
        }
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "sell", "list", "create" -> listItem(player, args);
            case "buy" -> buyCommand(player, args);
            case "cancel", "remove" -> cancelCommand(player, args);
            case "help" -> help(player);
            default -> help(player);
        }
        return true;
    }

    private void listItem(Player player, String[] args) {
        if (args.length != 2) { player.sendMessage(color("&eUsage: /ah sell <price>")); return; }
        double price;
        try { price = Double.parseDouble(args[1]); }
        catch (NumberFormatException exception) { player.sendMessage(color("&cEnter a valid price.")); return; }
        if (!Double.isFinite(price) || price <= 0 || price > 1.0e12) {
            player.sendMessage(color("&cPrice must be greater than 0 and no more than 1,000,000,000,000."));
            return;
        }
        ItemStack hand = player.getInventory().getItemInMainHand();
        if (hand.getType().isAir()) { player.sendMessage(color("&cHold the item you want to auction.")); return; }
        int id = nextId++;
        listings.put(id, new Listing(id, player.getUniqueId(), player.getName(), price, hand.clone()));
        player.getInventory().setItemInMainHand(null);
        save();
        player.sendMessage(color("&aListed your item as auction &e#" + id + " &afor &e" + format(price) + "&a."));
    }

    private void buyCommand(Player player, String[] args) {
        if (args.length != 2) { player.sendMessage(color("&eUsage: /ah buy <id>")); return; }
        Integer id = parseId(player, args[1]);
        if (id == null) return;
        purchase(player, id, 0);
    }

    private void cancelCommand(Player player, String[] args) {
        if (args.length != 2) { player.sendMessage(color("&eUsage: /ah cancel <id>")); return; }
        Integer id = parseId(player, args[1]);
        if (id == null) return;
        Listing listing = listings.get(id);
        if (listing == null) { player.sendMessage(color("&cThat auction no longer exists.")); return; }
        if (!listing.owner.equals(player.getUniqueId())) { player.sendMessage(color("&cYou can only cancel your own auctions.")); return; }
        listings.remove(id);
        giveItem(player, listing.item);
        save();
        player.sendMessage(color("&aAuction &e#" + id + " &acancelled."));
    }

    private Integer parseId(Player player, String raw) {
        try { return Integer.parseInt(raw.replace("#", "")); }
        catch (NumberFormatException exception) { player.sendMessage(color("&cEnter a valid auction ID.")); return null; }
    }

    private void purchase(Player buyer, int id, int page) {
        Listing listing = listings.get(id);
        if (listing == null) { buyer.sendMessage(color("&cThat auction no longer exists.")); open(buyer, page); return; }
        if (listing.owner.equals(buyer.getUniqueId())) { buyer.sendMessage(color("&cYou cannot buy your own listing. Use /ah cancel " + id + " to retrieve it.")); return; }
        Economy economy = Bukkit.getServicesManager().load(Economy.class);
        if (economy == null) { buyer.sendMessage(color("&cThe economy service is unavailable.")); return; }

        ItemStack[] originalContents = buyer.getInventory().getStorageContents();
        Map<Integer, ItemStack> overflow = buyer.getInventory().addItem(listing.item.clone());
        if (!overflow.isEmpty()) {
            buyer.getInventory().setStorageContents(originalContents);
            buyer.sendMessage(color("&cYour inventory does not have enough room."));
            return;
        }
        EconomyResponse withdrawal = economy.withdrawPlayer(buyer, listing.price);
        if (!withdrawal.transactionSuccess()) {
            buyer.getInventory().setStorageContents(originalContents);
            buyer.sendMessage(color("&cYou do not have enough money."));
            return;
        }
        OfflinePlayer seller = Bukkit.getOfflinePlayer(listing.owner);
        EconomyResponse deposit = economy.depositPlayer(seller, listing.price);
        if (!deposit.transactionSuccess()) {
            economy.depositPlayer(buyer, listing.price);
            buyer.getInventory().setStorageContents(originalContents);
            buyer.sendMessage(color("&cThe seller could not be paid. The purchase was cancelled."));
            return;
        }
        listings.remove(id);
        save();
        buyer.sendMessage(color("&aBought auction &e#" + id + " &afor &e" + format(listing.price) + "&a."));
        Player onlineSeller = Bukkit.getPlayer(listing.owner);
        if (onlineSeller != null) onlineSeller.sendMessage(color("&aYour auction &e#" + id + " &awas sold for &e" + format(listing.price) + "&a."));
        open(buyer, page);
    }

    private void giveItem(Player player, ItemStack item) {
        Map<Integer, ItemStack> overflow = player.getInventory().addItem(item.clone());
        overflow.values().forEach(stack -> player.getWorld().dropItemNaturally(player.getLocation(), stack));
    }

    private void open(Player player, int page) {
        List<Listing> sorted = listings.values().stream().sorted(Comparator.comparingInt((Listing listing) -> listing.id).reversed()).toList();
        int maxPage = Math.max(0, (sorted.size() - 1) / PAGE_SIZE);
        int currentPage = Math.max(0, Math.min(page, maxPage));
        Inventory inventory = Bukkit.createInventory(null, 54, color("&8ᴀᴜᴄᴛɪᴏɴ (Page " + (currentPage + 1) + ")"));
        Map<Integer, Integer> atSlots = new HashMap<>();
        int start = currentPage * PAGE_SIZE;
        for (int index = start; index < Math.min(sorted.size(), start + PAGE_SIZE); index++) {
            Listing listing = sorted.get(index);
            ItemStack display = listing.item.clone();
            ItemMeta meta = display.getItemMeta();
            if (meta != null) {
                List<String> lore = meta.hasLore() ? new ArrayList<>(meta.getLore()) : new ArrayList<>();
                lore.add(color("#fbe74e⏺ &fSeller: #fbe74e" + listing.seller));
                lore.add(color("#fbe74e⏺ &fTime Left: #fbe74e24h"));
                lore.add(color("#fbe74e⏺ &fPrice: #fbe74e$" + format(listing.price)));
                lore.add(color("&7Auction ID: &e#" + listing.id));
                lore.add(color(listing.owner.equals(player.getUniqueId()) ? "&eClick to cancel and retrieve" : "&aClick to buy"));
                meta.setLore(lore);
                display.setItemMeta(meta);
            }
            int slot = index - start;
            inventory.setItem(slot, display);
            atSlots.put(slot, listing.id);
        }
        inventory.setItem(45, button(Material.ARROW, "#28f886ʙᴀᴄᴋ", "§fClick to go to the previous page."));
        inventory.setItem(46, button(Material.CAULDRON, "#28f886ꜱᴏʀᴛ", "§fClick to sort listings."));
        inventory.setItem(47, button(Material.HOPPER, "#28f886ꜰɪʟᴛᴇʀ", "§fClick to filter listings."));
        inventory.setItem(48, button(Material.OAK_SIGN, "#28f886ꜱᴇᴀʀᴄʜ", "§fClick to search."));
        inventory.setItem(49, button(Material.ANVIL, "#28f886ᴀᴜᴄᴛɪᴏɴ", "§fClick to refresh."));
        inventory.setItem(50, button(Material.CHEST, "#28f886ʏᴏᴜʀ ɪᴛᴇᴍꜱ", "§fClick to view your listed items."));
        inventory.setItem(51, button(Material.BLACK_STAINED_GLASS_PANE, " "));
        inventory.setItem(52, button(Material.WRITABLE_BOOK, "#28f886ᴛʀᴀɴꜱᴀᴄᴛɪᴏɴꜱ", "§fClick to view auction history."));
        inventory.setItem(53, button(Material.ARROW, "#28f886ɴᴇxᴛ", "§fClick to go to the next page."));
        views.put(player.getUniqueId(), new View(inventory, currentPage, atSlots));
        player.openInventory(inventory);
    }

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        View view = views.get(player.getUniqueId());
        if (view == null || event.getView().getTopInventory() != view.inventory) return;
        event.setCancelled(true);
        if (event.getClickedInventory() != view.inventory) return;
        if (event.getRawSlot() == PAGE_PREVIOUS) { open(player, view.page - 1); return; }
        if (event.getRawSlot() == PAGE_NEXT) { open(player, view.page + 1); return; }
        Integer id = view.listingsBySlot.get(event.getRawSlot());
        if (id == null) return;
        Listing listing = listings.get(id);
        if (listing == null) { open(player, view.page); return; }
        if (listing.owner.equals(player.getUniqueId())) {
            cancelCommand(player, new String[]{"cancel", Integer.toString(id)});
            open(player, view.page);
        }
        else purchase(player, id, view.page);
    }

    @EventHandler
    public void onClose(InventoryCloseEvent event) {
        View view = views.get(event.getPlayer().getUniqueId());
        if (view != null && event.getInventory() == view.inventory) views.remove(event.getPlayer().getUniqueId());
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) return List.of("sell", "buy", "cancel", "help").stream()
                .filter(value -> value.startsWith(args[0].toLowerCase(Locale.ROOT))).toList();
        if (args.length == 2 && (args[0].equalsIgnoreCase("buy") || args[0].equalsIgnoreCase("cancel"))) {
            String prefix = args[1].replace("#", "");
            return listings.keySet().stream().map(String::valueOf).filter(id -> id.startsWith(prefix)).toList();
        }
        return List.of();
    }

    private void help(Player player) {
        player.sendMessage(color("&e/ah &7- Browse auctions"));
        player.sendMessage(color("&e/ah sell <price> &7- List the item in your hand"));
        player.sendMessage(color("&e/ah buy <id> &7- Buy a listing"));
        player.sendMessage(color("&e/ah cancel <id> &7- Cancel your listing"));
    }

    private ItemStack button(Material material, String name, String... lore) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        meta.setDisplayName(color(name));
        if (lore.length > 0) meta.setLore(java.util.Arrays.stream(lore).map(this::color).toList());
        item.setItemMeta(meta);
        return item;
    }

    private String format(double amount) {
        return EcoManager.getInstance().format(amount);
    }

    private String color(String value) { return Utils.colorize(value); }

    private record Listing(int id, UUID owner, String seller, double price, ItemStack item) { }
    private record View(Inventory inventory, int page, Map<Integer, Integer> listingsBySlot) { }
}
