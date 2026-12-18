package com.ftxeven.airauctions.database.query;

import com.ftxeven.airauctions.model.ListingScope;
import com.ftxeven.airauctions.model.ListingType;
import org.jetbrains.annotations.Nullable;

import java.time.Instant;
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.ToIntFunction;

public record ListingQuery(UUID owner,
                           Set<ListingScope> scopes,
                           ListingType listingType,
                           String category,
                           String economy,
                           String search,
                           ListingSort sort,
                           int page,
                           int pageSize,
                           @Nullable Instant validAsOf,
                           Map<ListingScope, Integer> purgeDelays
) implements FilterableQuery<ListingQuery> {

    public ListingQuery {
        scopes = Collections.unmodifiableSet(EnumSet.copyOf(scopes)); // enum order = lifecycle order
        purgeDelays = Map.copyOf(purgeDelays);
        page = Math.max(1, page);
        pageSize = Math.max(1, pageSize);
    }

    public static Builder builder(ListingScope scope, int pageSize) {
        return new Builder(scope, pageSize);
    }

    public static ListingQuery owned(UUID owner, ListingScope scope) {
        return builder(scope, 1)
                .owner(owner)
                .build();
    }

    // The one scope of a single-scope query, for stores that answer a single bucket at a time
    public ListingScope scope() {
        if (scopes.size() != 1) {
            throw new IllegalStateException("query spans several scopes: " + scopes);
        }

        return scopes.iterator().next();
    }

    public int purgeDelaySeconds(ListingScope scope) {
        return purgeDelays.getOrDefault(scope, -1);
    }

    public ListingQuery withoutCategory() {
        return new ListingQuery(
                owner,
                scopes,
                listingType,
                null,
                economy,
                search,
                sort,
                page,
                pageSize,
                validAsOf,
                purgeDelays
        );
    }

    public ListingQuery withoutListingType() {
        return new ListingQuery(
                owner,
                scopes,
                null,
                category,
                economy,
                search,
                sort,
                page,
                pageSize,
                validAsOf,
                purgeDelays
        );
    }

    public ListingQuery withoutEconomy() {
        return new ListingQuery(
                owner,
                scopes,
                listingType,
                category,
                null,
                search,
                sort,
                page,
                pageSize,
                validAsOf,
                purgeDelays
        );
    }

    public ListingQuery validAsOf(Instant now,
                                  ToIntFunction<ListingScope> purgeDelay) {
        Map<ListingScope, Integer> delays = new EnumMap<>(ListingScope.class);

        for (ListingScope scope : scopes) {
            delays.put(scope, purgeDelay.applyAsInt(scope));
        }

        return new ListingQuery(
                owner,
                scopes,
                listingType,
                category,
                economy,
                search,
                sort,
                page,
                pageSize,
                now,
                delays
        );
    }

    public static final class Builder {

        private final Set<ListingScope> scopes;
        private final int pageSize;

        private UUID owner;
        private ListingType listingType;
        private String category;
        private String economy;
        private String search;
        private ListingSort sort = ListingSort.NEWEST;
        private int page = 1;

        private Builder(ListingScope scope, int pageSize) {
            this.scopes = EnumSet.of(scope);
            this.pageSize = pageSize;
        }

        // Draw from another scope as well as the one the builder started with
        public Builder include(ListingScope scope) {
            scopes.add(scope);
            return this;
        }

        public Builder owner(UUID owner) {
            this.owner = owner;
            return this;
        }

        public Builder listingType(ListingType listingType) {
            this.listingType = listingType;
            return this;
        }

        public Builder category(String category) {
            this.category = category;
            return this;
        }

        public Builder economy(String economy) {
            this.economy = economy;
            return this;
        }

        public Builder search(String search) {
            this.search = search;
            return this;
        }

        public Builder sort(ListingSort sort) {
            this.sort = sort;
            return this;
        }

        public Builder page(int page) {
            this.page = page;
            return this;
        }

        public ListingQuery build() {
            return new ListingQuery(
                    owner,
                    scopes,
                    listingType,
                    category,
                    economy,
                    search,
                    sort,
                    page,
                    pageSize,
                    null,
                    Map.of()
            );
        }
    }
}