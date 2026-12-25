package com.w3eklyplaytt.economy;

import net.milkbowl.vault.economy.AbstractEconomy;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;

import java.util.Collections;
import java.util.List;

/** Vault adapter backed by OgDonutCore's own UUID-based balance store. */
@SuppressWarnings("deprecation")
public final class OgDonutEconomyProvider extends AbstractEconomy {

    private final EcoManager economy = EcoManager.getInstance();

    @Override public boolean isEnabled() { return economy.isReady(); }
    @Override public String getName() { return "OgDonutCore"; }
    @Override public boolean hasBankSupport() { return false; }
    @Override public int fractionalDigits() { return economy.getDecimalPlaces(); }
    @Override public String format(double amount) { return economy.getCurrencySymbol() + economy.format(amount); }
    @Override public String currencyNamePlural() { return economy.getCurrencyNamePlural(); }
    @Override public String currencyNameSingular() { return economy.getCurrencyName(); }
    @Override public List<String> getBanks() { return Collections.emptyList(); }
    @Override public EconomyResponse createBank(String name, String player) { return unsupportedBank(); }
    @Override public EconomyResponse deleteBank(String name) { return unsupportedBank(); }
    @Override public EconomyResponse bankBalance(String name) { return unsupportedBank(); }
    @Override public EconomyResponse bankHas(String name, double amount) { return unsupportedBank(); }
    @Override public EconomyResponse bankWithdraw(String name, double amount) { return unsupportedBank(); }
    @Override public EconomyResponse bankDeposit(String name, double amount) { return unsupportedBank(); }
    @Override public EconomyResponse isBankOwner(String name, String player) { return unsupportedBank(); }
    @Override public EconomyResponse isBankMember(String name, String player) { return unsupportedBank(); }

    @Override public boolean hasAccount(String playerName) {
        OfflinePlayer player = Bukkit.getOfflinePlayer(playerName);
        return economy.getBalance(player) > 0 || player.hasPlayedBefore() || player.isOnline();
    }

    @Override public boolean hasAccount(OfflinePlayer player) {
        return economy.getBalance(player) > 0 || player.hasPlayedBefore() || player.isOnline();
    }

    @Override public boolean hasAccount(String playerName, String worldName) { return hasAccount(playerName); }
    @Override public boolean hasAccount(OfflinePlayer player, String worldName) { return hasAccount(player); }

    @Override public double getBalance(String playerName) {
        return economy.getBalance(Bukkit.getOfflinePlayer(playerName));
    }

    @Override public double getBalance(OfflinePlayer player) {
        return economy.getBalance(player);
    }

    @Override public double getBalance(String playerName, String worldName) { return getBalance(playerName); }
    @Override public double getBalance(OfflinePlayer player, String worldName) { return getBalance(player); }

    @Override public boolean has(String playerName, double amount) {
        return economy.has(Bukkit.getOfflinePlayer(playerName), amount);
    }

    @Override public boolean has(OfflinePlayer player, double amount) {
        return economy.has(player, amount);
    }

    @Override public boolean has(String playerName, String worldName, double amount) {
        return has(playerName, amount);
    }

    @Override public boolean has(OfflinePlayer player, String worldName, double amount) {
        return has(player, amount);
    }

    @Override public EconomyResponse withdrawPlayer(String playerName, double amount) {
        return withdrawPlayer(Bukkit.getOfflinePlayer(playerName), amount);
    }

    @Override public EconomyResponse withdrawPlayer(OfflinePlayer player, double amount) {
        if (!validAmount(amount)) return failure(amount, economy.getBalance(player), "Amount must be finite and non-negative.");
        if (!economy.has(player, amount)) return failure(amount, economy.getBalance(player), "Insufficient funds.");
        if (!economy.withdraw(player, amount)) return failure(amount, economy.getBalance(player), "Could not withdraw funds.");
        return success(amount, economy.getBalance(player));
    }

    @Override public EconomyResponse withdrawPlayer(String playerName, String worldName, double amount) {
        return withdrawPlayer(playerName, amount);
    }

    @Override public EconomyResponse withdrawPlayer(OfflinePlayer player, String worldName, double amount) {
        return withdrawPlayer(player, amount);
    }

    @Override public EconomyResponse depositPlayer(String playerName, double amount) {
        return depositPlayer(Bukkit.getOfflinePlayer(playerName), amount);
    }

    @Override public EconomyResponse depositPlayer(OfflinePlayer player, double amount) {
        if (!validAmount(amount)) return failure(amount, economy.getBalance(player), "Amount must be finite and non-negative.");
        if (!economy.deposit(player, amount)) return failure(amount, economy.getBalance(player), "Maximum balance reached or balance could not be saved.");
        return success(amount, economy.getBalance(player));
    }

    @Override public EconomyResponse depositPlayer(String playerName, String worldName, double amount) {
        return depositPlayer(playerName, amount);
    }

    @Override public EconomyResponse depositPlayer(OfflinePlayer player, String worldName, double amount) {
        return depositPlayer(player, amount);
    }

    @Override public boolean createPlayerAccount(String playerName) {
        return createPlayerAccount(Bukkit.getOfflinePlayer(playerName));
    }

    @Override public boolean createPlayerAccount(OfflinePlayer player) {
        return economy.set(player, economy.getBalance(player));
    }

    @Override public boolean createPlayerAccount(String playerName, String worldName) {
        return createPlayerAccount(playerName);
    }

    @Override public boolean createPlayerAccount(OfflinePlayer player, String worldName) {
        return createPlayerAccount(player);
    }

    private boolean validAmount(double amount) { return Double.isFinite(amount) && amount >= 0; }

    private EconomyResponse success(double amount, double balance) {
        return new EconomyResponse(amount, balance, EconomyResponse.ResponseType.SUCCESS, null);
    }

    private EconomyResponse failure(double amount, double balance, String error) {
        return new EconomyResponse(amount, balance, EconomyResponse.ResponseType.FAILURE, error);
    }

    private EconomyResponse unsupportedBank() {
        return failure(0, 0, "OgDonutCore does not support bank accounts.");
    }
}
