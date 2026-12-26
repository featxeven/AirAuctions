package com.ftxeven.airauctions.service.economy;

import com.ftxeven.airauctions.config.ConfigManager;
import com.ftxeven.airauctions.config.ExpansionsConfig;
import com.ftxeven.airauctions.core.message.MiniText;
import com.ftxeven.airauctions.economy.EconomyProvider;
import com.ftxeven.airauctions.economy.EconomyRegistry;
import com.ftxeven.airauctions.permission.PermissionTiers;
import com.ftxeven.airauctions.permission.Permissions;
import com.ftxeven.airauctions.service.Outcome;
import org.bukkit.entity.Player;
import org.bukkit.permissions.Permissible;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;

// currencies: finding them, writing amounts, and the rules for prices and charges
public final class EconomyService {

    private final EconomyRegistry registry;
    private final ConfigManager configs;

    public EconomyService(EconomyRegistry registry,
                          ConfigManager configs) {
        this.registry = registry;
        this.configs = configs;
    }

    // Providers

    public Optional<EconomyProvider> get(String economyId) {
        return registry.get(economyId);
    }

    public Optional<EconomyProvider> defaultProvider() {
        return get(config().defaultCurrency());
    }

    public List<EconomyProvider> providers() {
        return List.copyOf(registry.providers().values());
    }

    // by the key a player types (such as "Money"), not the stored id (such as "vault")
    public Optional<EconomyProvider> findByKey(String key) {
        String needle = key.trim();

        return providers().stream()
                .filter(provider -> provider.key().equalsIgnoreCase(needle))
                .findFirst();
    }

    public List<String> economyKeys() {
        return providers().stream().map(EconomyProvider::key).toList();
    }

    public boolean multiCurrency() {
        return config().multiCurrency();
    }

    // the raw id when that provider is no longer active
    public String displayName(String economyId) {
        return get(economyId).map(EconomyProvider::displayName).orElse(economyId);
    }

    // Formatting

    public String format(String economyId,
                         double amount) {
        String number = number(economyId, amount, config().numberFormat());
        return get(economyId).map(provider -> provider.format(number)).orElse(number);
    }

    // %key%, %key_plain%, %key_number% and %key_raw%
    public void formatInto(Map<String, String> placeholders,
                           String key,
                           String economyId,
                           double amount) {
        String formatted = format(economyId, amount);

        put(placeholders, key, formatted,
                MiniText.plain(formatted),
                number(economyId, amount, config().numberFormat()),
                number(economyId, amount, ExpansionsConfig.NumberFormat.RAW));
    }

    // the same, showing the lang text of 'emptyKey' when there is no amount
    public void formatInto(Map<String, String> placeholders,
                           String key,
                           String economyId,
                           OptionalDouble amount,
                           String emptyKey) {
        if (amount.isPresent()) {
            formatInto(placeholders, key, economyId, amount.getAsDouble());
            return;
        }

        String empty = configs.lang().get(emptyKey).getFirst();
        String plain = MiniText.plain(empty);
        put(placeholders, key, empty, plain, plain, plain);
    }

    public void formatInto(Map<String, String> placeholders,
                           String key,
                           String economyId,
                           ChargeResult charge) {
        formatCharge(placeholders, key, economyId, charge.kind(), charge.amount());
    }

    // %tax% of a sale that has been worked out
    public void formatTax(Map<String, String> placeholders,
                          String economyId,
                          double tax) {
        formatCharge(placeholders, "tax", economyId, ChargeKind.TAX, tax);
    }

    // %economy%, %economy_plain% and %economy_id%
    public void formatEconomy(Map<String, String> placeholders,
                              String economyId) {
        String name = displayName(economyId);

        placeholders.put("economy_id", economyId);
        placeholders.put("economy", name);
        placeholders.put("economy_plain", MiniText.plain(name));
    }

    public void formatEconomy(Map<String, String> placeholders,
                              EconomyProvider provider) {
        formatEconomy(placeholders, provider.id());
    }

    // Prices

    public OptionalDouble parsePrice(String raw,
                                     EconomyProvider provider) {
        ExpansionsConfig.Economy config = config();
        OptionalDouble parsed = NumberConverter.parse(
                raw, config.allowShorthandInput(), config.numberFormatSuffixes());

        if (parsed.isEmpty()) {
            return parsed;
        }

        double value = parsed.getAsDouble();

        if (!provider.allowDecimals() && value != Math.floor(value)) {
            if (config.decimalHandling() == ExpansionsConfig.DecimalHandling.REJECT) {
                return OptionalDouble.empty();
            }

            value = Math.floor(value);
        }

        return value > 0 ? OptionalDouble.of(value) : OptionalDouble.empty();
    }

    public double minPrice() {
        return config().minPrice();
    }

    public double maxPrice() {
        return config().maxPrice();
    }

    public double minPartialPrice() {
        return config().minPartialPrice();
    }

    public boolean meetsMinPrice(double price) {
        return price >= minPrice();
    }

    public boolean meetsMaxPrice(double price) {
        return maxPrice() < 0 || price <= maxPrice();
    }

    public Outcome<Void> checkPrice(double price,
                                    EconomyProvider provider) {
        boolean tooLow = !meetsMinPrice(price);

        if (!tooLow && meetsMaxPrice(price)) {
            return Outcome.success();
        }

        Map<String, String> placeholders = new HashMap<>();
        formatInto(placeholders, tooLow ? "min" : "max", provider.id(), tooLow ? minPrice() : maxPrice());

        return Outcome.denied(
                tooLow ? "errors.economy.price-too-low" : "errors.economy.price-too-high",
                placeholders);
    }

    // Charges

    // charged to the seller when a listing is created
    public ChargeResult fee(Permissible seller,
                            EconomyProvider provider,
                            double price) {
        return resolve(ChargeKind.FEE, config().listingFee(), seller, provider, price);
    }

    // deducted from the seller's payout when a sale completes
    public ChargeResult tax(Permissible seller,
                            EconomyProvider provider,
                            double price) {
        return resolve(ChargeKind.TAX, config().salesTax(), seller, provider, price);
    }

    // a percentage tax is worked out again on the final price. A negative rate means the stored tax is final
    public double finalizeTax(EconomyProvider provider,
                              double taxRate,
                              double storedTax,
                              double finalPrice) {
        return taxRate < 0
                ? storedTax
                : amount(provider, config().salesTax(), taxRate, finalPrice, true);
    }

    public boolean charge(Player payer,
                          EconomyProvider provider,
                          ChargeResult charge) {
        return charge.waived() || provider.withdraw(payer, charge.amount());
    }

    public Outcome<Void> checkFee(Player seller,
                                  EconomyProvider provider,
                                  ChargeResult fee) {
        return fee.waived() || provider.has(seller, fee.amount())
                ? Outcome.success()
                : Outcome.denied("errors.economy.insufficient-funds-fee", feeShortfall(seller, provider, fee));
    }

    // %amount% is what the payer is short of 'required'. Mutable, for the caller to add to
    public Map<String, String> shortfall(Player payer,
                                         EconomyProvider provider,
                                         double required) {
        Map<String, String> placeholders = new HashMap<>();
        formatInto(placeholders, "amount", provider.id(), Math.max(0, required - provider.balance(payer)));
        return placeholders;
    }

    // the same for a listing fee, along with %fee%
    public Map<String, String> feeShortfall(Player payer,
                                            EconomyProvider provider,
                                            ChargeResult fee) {
        Map<String, String> placeholders = shortfall(payer, provider, fee.amount());
        formatInto(placeholders, "fee", provider.id(), fee);
        return placeholders;
    }

    // Internals

    private ExpansionsConfig.Economy config() {
        return configs.expansions().economy();
    }

    private ChargeResult resolve(ChargeKind kind,
                                 ExpansionsConfig.Charge charge,
                                 Permissible seller,
                                 EconomyProvider provider,
                                 double price) {
        if (!charge.enabled() || seller.hasPermission(kind.bypassPermission)) {
            return new ChargeResult(kind, 0, -1, true);
        }

        double value = PermissionTiers.resolve(seller, kind.bypassPermission, PermissionTiers.Pick.LOWEST)
                .orElse(charge.defaultValue());
        boolean percentage = charge.type() == ExpansionsConfig.ChargeType.PERCENTAGE;

        return new ChargeResult(
                kind, amount(provider, charge, value, price, percentage), percentage ? value : -1, false);
    }

    private static double amount(EconomyProvider provider,
                                 ExpansionsConfig.Charge charge,
                                 double value,
                                 double price,
                                 boolean percentage) {
        double amount = value;

        if (percentage) {
            amount = price * (value / 100.0);
            amount = charge.max() < 0
                    ? Math.max(amount, charge.min())
                    : Math.clamp(amount, charge.min(), charge.max());
        }

        return provider.allowDecimals() ? amount : Math.round(amount);
    }

    private String number(String economyId,
                          double amount,
                          ExpansionsConfig.NumberFormat mode) {
        boolean decimals = get(economyId).map(EconomyProvider::allowDecimals).orElse(true);
        return NumberConverter.format(amount, mode, config().numberFormatSuffixes(), decimals);
    }

    private void formatCharge(Map<String, String> placeholders,
                              String key,
                              String economyId,
                              ChargeKind kind,
                              double amount) {
        OptionalDouble present = amount > 0 ? OptionalDouble.of(amount) : OptionalDouble.empty();
        formatInto(placeholders, key, economyId, present, kind.emptyKey);
    }

    private static void put(Map<String, String> placeholders,
                            String key,
                            String formatted,
                            String plain,
                            String number,
                            String raw) {
        placeholders.put(key, formatted);
        placeholders.put(key + "_plain", plain);
        placeholders.put(key + "_number", number);
        placeholders.put(key + "_raw", raw);
    }

    // Types

    public enum ChargeKind {
        FEE(Permissions.Bypass.FEE, "placeholders.empty.fee"),
        TAX(Permissions.Bypass.TAX, "placeholders.empty.tax");

        private final String bypassPermission;
        private final String emptyKey;

        ChargeKind(String bypassPermission,
                   String emptyKey) {
            this.bypassPermission = bypassPermission;
            this.emptyKey = emptyKey;
        }
    }

    public record ChargeResult(ChargeKind kind,
                               double amount,
                               double rate,
                               boolean waived) {

        public boolean applies() {
            return amount > 0;
        }
    }
}