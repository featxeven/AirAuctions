package com.ftxeven.airauctions.util;

import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

import java.util.function.Predicate;

// takes items out of an inventory, all or nothing
public final class ItemWithdrawal {

    private static final int NO_SLOT = -1;

    private ItemWithdrawal() {
    }

    // One item

    public static boolean has(Inventory inventory,
                              ItemStack snapshot,
                              int amount) {
        return new Plan(inventory, inventory.getContents()).reserve(snapshot::isSimilar, amount);
    }

    // drains 'preferredSlot' first
    public static boolean take(Inventory inventory,
                               ItemStack snapshot,
                               int amount,
                               int preferredSlot) {
        Plan plan = new Plan(inventory, inventory.getContents());

        if (!plan.reserve(snapshot::isSimilar, amount, preferredSlot)) {
            return false;
        }

        plan.take();
        return true;
    }

    // Several requirements

    // storage slots only, so worn armor and the offhand are safe. Single use, within the same tick
    public static Plan plan(Inventory inventory) {
        return new Plan(inventory, inventory.getStorageContents());
    }

    public static final class Plan {

        private final Inventory inventory;
        private final ItemStack[] stacks;
        private final int[] claimed;

        private Plan(Inventory inventory,
                     ItemStack[] stacks) {
            this.inventory = inventory;
            this.stacks = stacks;
            this.claimed = new int[stacks.length];
        }

        public boolean reserve(Predicate<ItemStack> matches,
                               int amount) {
            return reserve(matches, amount, NO_SLOT);
        }

        // claims out of what earlier calls left. False leaves the plan as it was
        public boolean reserve(Predicate<ItemStack> matches,
                               int amount,
                               int preferredSlot) {
            int[] next = claimed.clone();
            int needed = amount;

            if (preferredSlot >= 0 && preferredSlot < stacks.length) {
                needed = claim(next, preferredSlot, matches, needed);
            }

            for (int slot = 0; slot < stacks.length && needed > 0; slot++) {
                needed = claim(next, slot, matches, needed);
            }

            if (needed > 0) {
                return false;
            }

            System.arraycopy(next, 0, claimed, 0, next.length);
            return true;
        }

        public void take() {
            for (int slot = 0; slot < claimed.length; slot++) {
                ItemStack stack = claimed[slot] > 0 ? inventory.getItem(slot) : null;

                if (stack == null) {
                    continue;
                }

                int left = stack.getAmount() - claimed[slot];

                if (left > 0) {
                    stack.setAmount(left);
                    inventory.setItem(slot, stack);
                } else {
                    inventory.setItem(slot, null);
                }
            }
        }

        // how many are still needed after this slot
        private int claim(int[] claims,
                          int slot,
                          Predicate<ItemStack> matches,
                          int needed) {
            ItemStack stack = stacks[slot];

            if (needed <= 0 || stack == null || stack.getType().isAir() || !matches.test(stack)) {
                return needed;
            }

            int taken = Math.max(0, Math.min(needed, stack.getAmount() - claims[slot]));
            claims[slot] += taken;

            return needed - taken;
        }
    }
}