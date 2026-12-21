package com.ftxeven.airauctions.gui.action;

import com.ftxeven.airauctions.core.gui.action.Action;
import com.ftxeven.airauctions.core.gui.action.ActionContext;
import com.ftxeven.airauctions.economy.EconomyProvider;
import com.ftxeven.airauctions.gui.ListingGuiManager;
import com.ftxeven.airauctions.gui.SessionKeys;
import com.ftxeven.airauctions.model.Listing;
import com.ftxeven.airauctions.service.ActionResult;
import com.ftxeven.airauctions.service.listing.workflow.BidService;
import com.ftxeven.airauctions.util.Placeholders;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.OptionalDouble;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.DoubleConsumer;
import java.util.function.DoubleSupplier;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

// [amount]              asks for a value
// [amount] +N | -N      steps the current one
// [amount] to:<value>   sets it, read the way a typed answer is (such as 'to:%input_price%')
public final class AmountAction implements Action {

    private static final String SET_PREFIX = "to:";

    // what '[amount]' works on. A screen with a number on it installs one
    public record Editor(String prompt,
                         BooleanSupplier valid,
                         DoubleConsumer step,
                         BiConsumer<Player, String> typed) {

        public static Editor money(ListingGuiManager guis,
                                   String prompt,
                                   DoubleSupplier current,
                                   DoubleConsumer apply,
                                   Supplier<EconomyProvider> provider,
                                   BooleanSupplier valid) {
            return new Editor(
                    prompt,
                    valid,
                    delta -> apply.accept(Math.max(0, current.getAsDouble() + delta)),
                    (viewer, raw) -> {
                        OptionalDouble parsed = guis.services().economy().parsePrice(raw, provider.get());

                        if (parsed.isPresent()) {
                            apply.accept(parsed.getAsDouble());
                        } else {
                            guis.messenger().send(viewer, guis.configs().lang().get("errors.economy.invalid-price"));
                        }
                    });
        }

        public static Editor quantity(ListingGuiManager guis,
                                      IntSupplier current,
                                      IntConsumer apply,
                                      IntSupplier max,
                                      BooleanSupplier valid) {
            DoubleConsumer set = value ->
                    apply.accept(Math.clamp(Math.round(value), 1, Math.max(1, max.getAsInt())));

            return new Editor(
                    "quantity",
                    valid,
                    delta -> set.accept(current.getAsInt() + delta),
                    (viewer, raw) -> {
                        try {
                            set.accept(Integer.parseInt(raw.trim()));
                        } catch (NumberFormatException e) {
                            guis.messenger().send(viewer, guis.configs().lang().get("errors.economy.invalid-amount"));
                        }
                    });
        }

        public static Editor directBid(ListingGuiManager guis, Supplier<Listing.Bid> bid) {
            return new Editor(
                    "bid",
                    () -> bid.get() != null,
                    delta -> {
                    },
                    (viewer, raw) -> placeTyped(guis, viewer, bid.get(), raw));
        }

        private static void placeTyped(ListingGuiManager guis,
                                       Player viewer,
                                       Listing.@Nullable Bid bid,
                                       String raw) {
            if (bid == null) {
                return;
            }

            EconomyProvider provider = guis.services().economy().get(bid.info().economy()).orElse(null);

            if (provider == null) {
                return;
            }

            OptionalDouble parsed = guis.services().economy().parsePrice(raw, provider);

            if (parsed.isEmpty()) {
                guis.messenger().send(viewer, guis.configs().lang().get("errors.economy.invalid-price"));
                return;
            }

            ActionResult<BidService.PlaceBidSuccess> result =
                    guis.services().bids().placeBid(viewer, bid, parsed.getAsDouble());

            if (result instanceof ActionResult.Denied<BidService.PlaceBidSuccess> denied) {
                guis.messenger().send(viewer, guis.configs().lang().get(denied.langKey()), denied.placeholders());
            }
        }
    }

    private final Notices notices;

    AmountAction(Notices notices) {
        this.notices = notices;
    }

    @Override
    public void execute(ActionContext context, String args) {
        Editor editor = context.session().attribute(SessionKeys.AMOUNT_EDITOR, Editor.class);

        if (editor == null) {
            context.logger().warning("[amount] action used on item '" + context.itemKey() + "' in GUI '"
                    + context.guiId() + "' but that GUI has nothing to change");
            return;
        }

        if (!editor.valid().getAsBoolean()) {
            notices.unavailable(context);
            return;
        }

        String change = args.trim();

        if (change.isEmpty()) {
            ask(context, editor);
            return;
        }

        if (change.startsWith(SET_PREFIX)) {
            String value = Placeholders.apply(
                    context.viewer(), change.substring(SET_PREFIX.length()), context.placeholders());

            editor.typed().accept(context.viewer(), value.trim());
        } else {
            Double delta = delta(change);

            if (delta == null) {
                context.logger().warning("[amount] action has an invalid argument '" + change + "' on item '"
                        + context.itemKey() + "' in GUI '" + context.guiId()
                        + "', expected '+<number>', '-<number>' or 'to:<value>'");
                return;
            }

            editor.step().accept(delta);
        }

        context.manager().refresh(context.viewer());
    }

    static void ask(ActionContext context, Editor editor) {
        context.manager().prompts().request(context, editor.prompt(), raw -> {
            editor.typed().accept(context.viewer(), raw);
            context.manager().resume(context.viewer());
        });
    }

    private static @Nullable Double delta(String raw) {
        if (raw.charAt(0) != '+' && raw.charAt(0) != '-') {
            return null;
        }

        try {
            double value = Double.parseDouble(raw);
            return Double.isFinite(value) ? value : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }
}