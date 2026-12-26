package com.ftxeven.airauctions.command.player;

import com.ftxeven.airauctions.command.BaseCommand;
import com.ftxeven.airauctions.config.MainConfig;
import com.ftxeven.airauctions.core.command.argument.ArgLayout;
import com.ftxeven.airauctions.core.command.argument.ArgLayout.Presence;
import com.ftxeven.airauctions.economy.EconomyProvider;
import com.ftxeven.airauctions.gui.GuiIds;
import com.ftxeven.airauctions.gui.SessionKeys;
import com.ftxeven.airauctions.model.ListingDraft;
import com.ftxeven.airauctions.service.Denial;
import com.ftxeven.airauctions.service.Notices;
import com.ftxeven.airauctions.service.economy.EconomyService;
import com.ftxeven.airauctions.util.ItemDisplay;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.*;

// The flow behind "/ah sell" and "/ah bid": parse, confirm, create.
// E is whatever a listing type takes after its price
public abstract class CreateListingCommand<E> extends BaseCommand {

    private final String langPrefix;

    protected CreateListingCommand(Context ctx,
                                   String key,
                                   String langPrefix) {
        super(ctx, key);
        this.langPrefix = langPrefix;
    }

    // Hooks

    protected abstract MainConfig.ListingFlow flow();

    protected boolean takesExtra() {
        return false;
    }

    // empty once the seller has been told what is wrong
    protected abstract Optional<E> parseExtra(Player seller,
                                              @Nullable String token);

    protected abstract Map<String, String> previewPlaceholders(Player seller,
                                                               E extra);

    protected abstract ListingDraft draft(Request<E> request);

    // CommandHandler

    @Override
    public final boolean playerOnly() {
        return true;
    }

    @Override
    public final Arity arity(CommandSender sender) {
        return layout().arity();
    }

    // tab-complete is configured by declared position, whatever is switched off right now
    @Override
    public final List<String> tabComplete(CommandSender sender,
                                          String[] args) {
        return super.tabComplete(sender, layout().declared(args));
    }

    @Override
    public final void execute(Invocation invocation) {
        Player player = invocation.player();
        List<String> args = List.of(invocation.args());
        Optional<Request<E>> pending = services().confirmations().take(player.getUniqueId(), key());

        if (pending.isPresent() && pending.get().args().equals(args)) {
            create(player, pending.get());
        } else {
            request(player, invocation.args());
        }
    }

    private ArgLayout<Param> layout() {
        ArgLayout<Param> layout = ArgLayout.of(1); // the price

        if (takesExtra()) {
            layout.slot(Param.EXTRA, Presence.OPTIONAL);
        }

        Presence amount = switch (configs().main().listings().amountMode()) {
            case REQUIRED -> Presence.REQUIRED;
            case OPTIONAL -> Presence.OPTIONAL;
            case DISABLED -> Presence.DISABLED;
        };
        Presence economy = services().economy().multiCurrency() ? Presence.OPTIONAL : Presence.DISABLED;

        return layout
                .slot(Param.AMOUNT, amount)
                .slot(Param.ECONOMY, economy);
    }

    // Steps

    private void request(Player player,
                         String[] args) {
        ArgLayout<Param> layout = layout();

        Optional<EconomyProvider> provider = provider(player, layout.read(args, Param.ECONOMY));
        if (provider.isEmpty()) {
            return;
        }

        OptionalDouble price = price(player, args[0], provider.get());
        if (price.isEmpty()) {
            return;
        }

        Optional<E> extra = parseExtra(player, layout.read(args, Param.EXTRA));
        if (extra.isEmpty()) {
            return;
        }

        ItemStack held = player.getInventory().getItemInMainHand();
        if (held.getType().isAir()) {
            feedback().send(player, "errors.item.holding-air");
            return;
        }

        int heldSlot = player.getInventory().getHeldItemSlot();

        OptionalInt amount = amount(player, layout.read(args, Param.AMOUNT), held);
        if (amount.isEmpty()) {
            return;
        }

        Request<E> request = new Request<>(
                List.of(args),
                held.clone(),
                heldSlot,
                amount.getAsInt(),
                price.getAsDouble(),
                provider.get(),
                extra.get()
        );

        // creating runs every check itself
        if (!flow().requireConfirmation()) {
            create(player, request);
            return;
        }

        // checked up front too, so nobody is asked to confirm what would be refused
        ListingDraft draft = draft(request);

        if (notices().report(player, services().validator().checkList(player, draft), itemPlaceholders(request))) {
            return;
        }

        services().validator().checkLimitsAsync(player, limits -> {
            if (!notices().report(player, limits, itemPlaceholders(request))) {
                openConfirmation(player, request, draft);
            }
        });
    }

    private void openConfirmation(Player player,
                                  Request<E> request,
                                  ListingDraft draft) {
        String guiId = GuiIds.draft(draft.type());

        if (guiEnabled(guiId)) {
            openGui(player, guiId, Map.of(SessionKeys.DRAFT, draft));
        } else {
            askConfirmation(player, request);
        }
    }

    private void askConfirmation(Player player,
                                 Request<E> request) {
        EconomyService economy = services().economy();
        EconomyService.ChargeResult fee = economy.fee(player, request.provider(), request.price());
        int timeout = flow().confirmationTimeout();

        services().confirmations().request(
                player,
                key(),
                timeout,
                request,
                () -> feedback().send(player, langPrefix + ".confirmation.expired", itemPlaceholders(request))
        );

        Map<String, String> placeholders = itemPlaceholders(request);
        economy.formatInto(placeholders, "price", request.provider().id(), request.price());
        economy.formatInto(placeholders, "fee", request.provider().id(), fee);
        placeholders.putAll(previewPlaceholders(player, request.extra()));
        placeholders.put("timeout", formatTimeout(timeout));

        feedback().send(player, langPrefix + ".confirmation.request", placeholders);
    }

    private void create(Player player,
                        Request<E> request) {
        services().creation().create(player, draft(request), itemPlaceholders(request));
    }

    private Map<String, String> itemPlaceholders(Request<E> request) {
        return ItemDisplay.placeholders(request.item(), request.amount(), configs().lang());
    }

    // Parsing

    private Optional<EconomyProvider> provider(Player player,
                                               @Nullable String key) {
        EconomyService economy = services().economy();
        Optional<EconomyProvider> provider = key == null ? economy.defaultProvider() : economy.findByKey(key);

        if (provider.isEmpty()) {
            feedback().send(player, "errors.economy.not-found");
        }

        return provider;
    }

    private OptionalDouble price(Player player,
                                 String raw,
                                 EconomyProvider provider) {
        EconomyService economy = services().economy();
        OptionalDouble price = economy.parsePrice(raw, provider);

        if (price.isEmpty()) {
            notices().send(player, Denial.INVALID_PRICE);
            return price;
        }

        return notices().report(player, economy.checkPrice(price.getAsDouble(), provider))
                ? OptionalDouble.empty()
                : price;
    }

    private OptionalInt amount(Player player,
                               @Nullable String raw,
                               ItemStack held) {
        if (raw == null) {
            return OptionalInt.of(held.getAmount());
        }

        int amount;

        try {
            amount = Integer.parseInt(raw);
        } catch (NumberFormatException e) {
            amount = 0;
        }

        if (amount <= 0) {
            notices().send(player, Denial.INVALID_AMOUNT);
        } else if (amount > held.getAmount()) {
            feedback().send(player, "errors.item.insufficient", Map.of("holding", String.valueOf(held.getAmount())));
        } else {
            return OptionalInt.of(amount);
        }

        return OptionalInt.empty();
    }

    private Notices notices() {
        return services().notices();
    }

    // Types

    private enum Param {
        EXTRA,
        AMOUNT,
        ECONOMY
    }

    // for listing types that take nothing after the price
    protected record None() {}

    // what was asked for, kept until it is confirmed. The item is only ever handed out as a copy
    protected record Request<E>(List<String> args,
                                ItemStack item,
                                int slot,
                                int amount,
                                double price,
                                EconomyProvider provider,
                                E extra
    ) {
        @Override
        public ItemStack item() {
            return item.clone();
        }
    }
}