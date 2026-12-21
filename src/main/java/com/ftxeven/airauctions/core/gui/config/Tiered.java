package com.ftxeven.airauctions.core.gui.config;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Predicate;

// A block's base props plus its 'priority': chains of tiers, where the first tier of each chain whose conditions all
// pass is laid over the props
public record Tiered(Props base,
                     List<List<Tier>> chains) {

    public static final Tiered EMPTY = of(Props.EMPTY);

    public record Tier(List<String> conditions,
                       Props props,
                       List<List<Tier>> nested) {
        public Tier {
            conditions = List.copyOf(conditions);
            nested = nested.stream().map(List::copyOf).toList();
        }
    }

    public Tiered {
        chains = chains.stream().map(List::copyOf).toList();
    }

    public static Tiered of(Props base) {
        return new Tiered(base, List.of());
    }

    public boolean hasTiers() {
        return !chains.isEmpty();
    }

    public Props resolve(Predicate<List<String>> matches) {
        return resolve(base, chains, matches);
    }

    // every shape the block can take, for checks that have to hold whichever tiers win: each chain adds one of its
    // tiers or none, on top of whatever the chains before it left
    public List<Props> variants() {
        return variants(base, chains);
    }

    // every text of the block and its tiers. 'conditions' are only included on request: they decide whether
    // something is shown, they are not part of it
    public void texts(boolean conditions, Consumer<String> sink) {
        base.texts(sink);
        walk(chains, conditions, sink);
    }

    private static Props resolve(Props base, List<List<Tier>> chains, Predicate<List<String>> matches) {
        Props result = base;

        for (List<Tier> chain : chains) {
            for (Tier tier : chain) {
                if (matches.test(tier.conditions())) {
                    result = resolve(result.overlay(tier.props()), tier.nested(), matches);
                    break;
                }
            }
        }

        return result;
    }

    private static List<Props> variants(Props base, List<List<Tier>> chains) {
        List<Props> shapes = List.of(base);

        for (List<Tier> chain : chains) {
            List<Props> extended = new ArrayList<>(shapes);

            for (Props shape : shapes) {
                for (Tier tier : chain) {
                    extended.addAll(variants(shape.overlay(tier.props()), tier.nested()));
                }
            }

            shapes = extended;
        }

        return shapes;
    }

    private static void walk(List<List<Tier>> chains, boolean conditions, Consumer<String> sink) {
        for (List<Tier> chain : chains) {
            for (Tier tier : chain) {
                if (conditions) {
                    tier.conditions().forEach(sink);
                }

                tier.props().texts(sink);
                walk(tier.nested(), conditions, sink);
            }
        }
    }
}