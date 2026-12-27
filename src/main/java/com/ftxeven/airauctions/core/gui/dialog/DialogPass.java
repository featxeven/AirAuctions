package com.ftxeven.airauctions.core.gui.dialog;

import com.ftxeven.airauctions.core.gui.config.DialogConfig.Grid;
import com.ftxeven.airauctions.core.gui.config.ItemConfig.ClickType;
import com.ftxeven.airauctions.core.gui.config.Props;
import com.ftxeven.airauctions.core.gui.config.Tiered;
import com.ftxeven.airauctions.core.gui.render.Items;
import com.ftxeven.airauctions.core.gui.render.RenderEntry;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.function.Function;

import static com.ftxeven.airauctions.core.gui.config.Schemas.*;

// one showing of a dialog: turns each element into the copies that are shown, settling its 'repeat', 'source',
// 'priority' and 'hidden'. Each list of the screen is asked for once
final class DialogPass {

    // where an element sits: what it is called, the corner it is placed from, the counters and placeholders of the
    // copies around it and the entry they are about
    record Spot(String id,
                String name,
                int x,
                int y,
                Map<String, String> counters,
                Map<String, String> vars,
                ResolvedDialog.@Nullable Sourced about) {

        static Spot root(String id, String name) {
            return new Spot(id, name, 0, 0, Map.of(), Map.of(), null);
        }

        Spot child(int number, String key) {
            return new Spot(id + "." + number, name + "." + key, x, y, counters, vars, about);
        }

        Spot at(int left, int top) {
            return new Spot(id, name, left, top, counters, vars, about);
        }
    }

    // one copy of an element, settled. 'index' is its number among all copies, shown or not, and 'sourced' the entry
    // its own 'source' took
    record Copy(Spot spot,
                int index,
                @Nullable Grid grid,
                DialogScope scope,
                Props props,
                ResolvedDialog.@Nullable Sourced sourced) {

        Items.@Nullable Resolved drawn() {
            return sourced != null ? sourced.resolved() : null;
        }

        // what a left click on its entry runs in an inventory
        List<String> leftClick() {
            Items.Resolved drawn = drawn();
            return drawn != null ? drawn.actions().getOrDefault(ClickType.LEFT, List.of()) : List.of();
        }

        // what it writes, otherwise its entry's
        double cooldown() {
            Items.Resolved drawn = drawn();
            return props.get(COOLDOWN, drawn != null ? drawn.cooldown() : 0.0);
        }

        @Nullable String cooldownMessage() {
            Items.Resolved drawn = drawn();
            return props.get(COOLDOWN_MESSAGE, drawn != null ? drawn.cooldownMessage() : null);
        }

        // what answers the '=flag' prefixes of its lines
        Function<String, String> flags(Function<String, String> dialog) {
            return spot.about() != null ? spot.about().entry().flags() : dialog;
        }
    }

    private final DialogSource source;
    private final DialogScope scope;
    private final Items items;
    private final Map<String, List<RenderEntry>> lists = new HashMap<>();

    DialogPass(DialogSource source,
               DialogScope scope,
               Items items) {
        this.source = source;
        this.scope = scope;
        this.items = items;
    }

    DialogSource source() {
        return source;
    }

    DialogScope scope() {
        return scope;
    }

    // every copy of an element that is shown. One with a 'source' takes the entry of its own number, and is left out
    // when the list has nothing there
    List<Copy> copies(Tiered element,
                      Spot parent) {
        DialogScope outer = scope.and(parent.vars());
        Grid grid = Grid.of(outer.numbers(outer.resolve(element).get(REPEAT)));
        String list = element.base().get(SOURCE); // the loader makes sure no tier changes it
        int total = Grid.sizeOf(grid);
        List<Copy> copies = new ArrayList<>(total);

        for (int i = 0; i < total; i++) {
            ResolvedDialog.Sourced sourced = list != null ? take(list, i) : null;

            if (list != null && sourced == null) {
                continue;
            }

            Map<String, String> counters = new HashMap<>(parent.counters());

            if (grid != null) {
                grid.count(counters, i);
            }

            Map<String, String> vars = new HashMap<>(parent.vars());

            if (sourced != null) {
                vars.putAll(sourced.entry().placeholders());
                vars.put("entry_kind", Objects.requireNonNullElse(sourced.entry().kind(), ""));
            }

            vars.putAll(counters); // a counter wins over an entry's placeholder of its name, as it does in the pack

            DialogScope own = scope.and(vars);
            Props props = own.resolve(element); // its tiers see the entry

            if (props.is(HIDDEN)) {
                continue;
            }

            Spot spot = new Spot(
                    grid != null ? parent.id() + "_" + i : parent.id(),
                    sourced != null ? parent.name() + "#" + (i + 1) : parent.name(),
                    parent.x(),
                    parent.y(),
                    counters,
                    vars,
                    sourced != null ? sourced : parent.about());

            copies.add(new Copy(spot, i, grid, own, props, sourced));
        }

        return copies;
    }

    // the entry at 'index' of the screen's list, as it would draw it. Null when there is none
    private ResolvedDialog.@Nullable Sourced take(String list,
                                                  int index) {
        List<RenderEntry> entries = lists.computeIfAbsent(list,
                name -> Objects.requireNonNullElse(source.entries().apply(name), List.of()));

        if (index >= entries.size()) {
            return null;
        }

        RenderEntry entry = entries.get(index);
        Items.Resolved resolved = items.resolve(entry.template(), scope.viewer(), entry.placeholders(), entry.flags(),
                source.openTick(), entry.baseItem());

        return resolved != null ? new ResolvedDialog.Sourced(entry, resolved) : null;
    }
}