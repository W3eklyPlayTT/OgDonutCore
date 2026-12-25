package com.w3eklyplaytt.economy;

import com.w3eklyplaytt.OgDonutCore;
import org.bukkit.OfflinePlayer;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.DecimalFormat;
import java.util.UUID;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Owns OgDonutCore's persistent balances and Vault-facing economy settings. */
public class EcoManager {

    private static final EcoManager INSTANCE = new EcoManager();
    private static final DecimalFormat COMMA_FORMAT = new DecimalFormat("#,##0.##");
    private static final DecimalFormat COMPACT_FORMAT = new DecimalFormat("0.##");

    private OgDonutCore plugin;
    private File ecoFile;
    private FileConfiguration ecoConfig;
    private File balancesFile;
    private FileConfiguration balances;
    private double maxBalance;
    private String currencySymbol = "$";
    private String currencyName = "Dollars";
    private String currencyNamePlural = "Dollars";
    private int decimalPlaces = 2;

    private EcoManager() {}

    public static EcoManager getInstance() {
        return INSTANCE;
    }

    public void initialize(OgDonutCore plugin) {
        this.plugin = plugin;
        if (!plugin.getDataFolder().exists()) plugin.getDataFolder().mkdirs();
        ecoFile = new File(plugin.getDataFolder(), "eco.yml");
        if (!ecoFile.exists()) plugin.saveResource("eco.yml", false);
        balancesFile = new File(plugin.getDataFolder(), "balances.yml");
        if (!balancesFile.exists()) {
            try { balancesFile.createNewFile(); }
            catch (IOException e) { throw new IllegalStateException("Could not create balances.yml", e); }
        }
        balances = YamlConfiguration.loadConfiguration(balancesFile);
        reload(plugin);
    }

    public void reload(OgDonutCore plugin) {
        ecoConfig = YamlConfiguration.loadConfiguration(ecoFile);
        try (InputStream defStream = plugin.getResource("eco.yml")) {
            if (defStream != null) {
                YamlConfiguration defaults = YamlConfiguration.loadConfiguration(
                        new InputStreamReader(defStream, StandardCharsets.UTF_8));
                ecoConfig.setDefaults(defaults);
            }
        } catch (IOException e) {
            plugin.getLogger().warning("Could not close default economy configuration: " + e.getMessage());
        }
        maxBalance = ecoConfig.getDouble("economy.max-balance", 1_000_000_000_000.0);
        decimalPlaces = Math.max(0, Math.min(8, ecoConfig.getInt("economy.decimal-places", 2)));
        currencySymbol = ecoConfig.getString("economy.currency-symbol", "$" );
        currencyName = ecoConfig.getString("economy.currency-name", "Dollar");
        currencyNamePlural = ecoConfig.getString("economy.currency-name-plural", "Dollars");
    }

    public boolean isReady() { return balances != null; }

    public double getMaxBalance() { return maxBalance; }
    public int getDecimalPlaces() { return decimalPlaces; }
    public String getCurrencySymbol() { return currencySymbol; }
    public String getCurrencyName() { return currencyName; }
    public String getCurrencyNamePlural() { return currencyNamePlural; }

    public double getBalance(OfflinePlayer player) {
        return balances.getDouble(path(player.getUniqueId()) + ".balance", 0.0);
    }

    public List<BalanceEntry> getTopBalances(int limit) {
        List<BalanceEntry> top = new ArrayList<>();
        if (balances == null || limit <= 0) return top;
        if (balances.isConfigurationSection("players")) {
            for (String uuidText : balances.getConfigurationSection("players").getKeys(false)) {
                String base = "players." + uuidText;
                String name = balances.getString(base + ".name");
                double balance = balances.getDouble(base + ".balance", 0.0);
                if (name != null && !name.isBlank()) top.add(new BalanceEntry(name, balance));
            }
        }
        return top.stream().sorted(Comparator.comparingDouble(BalanceEntry::balance).reversed())
                .limit(limit).toList();
    }

    public record BalanceEntry(String name, double balance) {}

    public boolean isPayDisabled(OfflinePlayer player) {
        return balances.getBoolean(path(player.getUniqueId()) + ".pay-disabled", false);
    }

    public boolean setPayDisabled(OfflinePlayer player, boolean disabled) {
        String path = path(player.getUniqueId());
        boolean previous = balances.getBoolean(path + ".pay-disabled", false);
        balances.set(path + ".name", player.getName());
        balances.set(path + ".pay-disabled", disabled);
        try {
            balances.save(balancesFile);
            return true;
        } catch (IOException e) {
            balances.set(path + ".pay-disabled", previous ? true : null);
            plugin.getLogger().severe("Could not save pay preference in balances.yml: " + e.getMessage());
            return false;
        }
    }

    public boolean has(OfflinePlayer player, double amount) {
        return Double.isFinite(amount) && amount >= 0 && getBalance(player) >= amount;
    }

    public boolean deposit(OfflinePlayer player, double amount) {
        if (!Double.isFinite(amount) || amount < 0) return false;
        double current = getBalance(player);
        double updated = current + amount;
        if (!Double.isFinite(updated) || (maxBalance >= 0 && updated > maxBalance)) return false;
        return setBalance(player, updated);
    }

    public boolean withdraw(OfflinePlayer player, double amount) {
        if (!Double.isFinite(amount) || amount < 0) return false;
        double current = getBalance(player);
        if (current < amount) return false;
        return setBalance(player, current - amount);
    }

    /** Move funds between players in a single balances.yml save. */
    public boolean transfer(OfflinePlayer payer, OfflinePlayer recipient, double amount) {
        if (!Double.isFinite(amount) || amount <= 0
                || payer.getUniqueId().equals(recipient.getUniqueId())) return false;
        double payerBalance = getBalance(payer);
        double recipientBalance = getBalance(recipient);
        double recipientUpdated = recipientBalance + amount;
        if (payerBalance < amount || !Double.isFinite(recipientUpdated)
                || (maxBalance >= 0 && recipientUpdated > maxBalance)) return false;

        String payerPath = path(payer.getUniqueId());
        String recipientPath = path(recipient.getUniqueId());
        String payerName = balances.getString(payerPath + ".name");
        String recipientName = balances.getString(recipientPath + ".name");
        balances.set(payerPath + ".name", payer.getName());
        balances.set(payerPath + ".balance", payerBalance - amount);
        balances.set(recipientPath + ".name", recipient.getName());
        balances.set(recipientPath + ".balance", recipientUpdated);
        try {
            balances.save(balancesFile);
            return true;
        } catch (IOException e) {
            balances.set(payerPath + ".name", payerName);
            balances.set(payerPath + ".balance", payerBalance == 0 ? null : payerBalance);
            balances.set(recipientPath + ".name", recipientName);
            balances.set(recipientPath + ".balance", recipientBalance == 0 ? null : recipientBalance);
            plugin.getLogger().severe("Could not save payment transfer in balances.yml: " + e.getMessage());
            return false;
        }
    }

    public boolean set(OfflinePlayer player, double amount) {
        if (!Double.isFinite(amount) || amount < 0 || (maxBalance >= 0 && amount > maxBalance)) return false;
        return setBalance(player, amount);
    }

    private boolean setBalance(OfflinePlayer player, double amount) {
        String path = path(player.getUniqueId());
        double previousBalance = balances.getDouble(path + ".balance", 0.0);
        String previousName = balances.getString(path + ".name");
        balances.set(path + ".name", player.getName());
        balances.set(path + ".balance", amount);
        try {
            balances.save(balancesFile);
            return true;
        } catch (IOException e) {
            balances.set(path + ".balance", previousBalance == 0.0 ? null : previousBalance);
            balances.set(path + ".name", previousName);
            plugin.getLogger().severe("Could not save balances.yml: " + e.getMessage());
            return false;
        }
    }

    private String path(UUID uuid) { return "players." + uuid; }

    public double parseAmount(String input) {
        if (input == null || input.isBlank()) return -1;
        String value = input.toLowerCase().trim();
        try {
            double amount;
            if (value.endsWith("b")) amount = Double.parseDouble(value.substring(0, value.length() - 1)) * 1_000_000_000;
            else if (value.endsWith("m")) amount = Double.parseDouble(value.substring(0, value.length() - 1)) * 1_000_000;
            else if (value.endsWith("k")) amount = Double.parseDouble(value.substring(0, value.length() - 1)) * 1_000;
            else amount = Double.parseDouble(value);
            return Double.isFinite(amount) ? amount : -1;
        } catch (NumberFormatException e) { return -1; }
    }

    public String format(double amount) {
        if (!Double.isFinite(amount)) return "0";
        double absolute = Math.abs(amount);
        if (absolute < 1_000) return COMMA_FORMAT.format(amount);

        String[] suffixes = {"k", "m", "b", "t", "q"};
        double scaled = amount;
        int suffix = -1;
        while (Math.abs(scaled) >= 1_000 && suffix < suffixes.length - 1) {
            scaled /= 1_000;
            suffix++;
        }
        return COMPACT_FORMAT.format(scaled) + suffixes[suffix];
    }
    public FileConfiguration getEcoConfig() { return ecoConfig; }

    public String msg(String key) {
        if (ecoConfig == null) return "&cEconomy is not available.";
        String raw = ecoConfig.getString("messages." + key, "&cMissing message: " + key);
        return raw.replace("%prefix%", ecoConfig.getString("messages.prefix", ""));
    }
}
