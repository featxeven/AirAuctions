package com.ftxeven.airauctions.core.gui.render;

import com.ftxeven.airauctions.core.animation.AnimationManager;
import com.ftxeven.airauctions.core.condition.ConditionEvaluator;
import com.ftxeven.airauctions.core.gui.config.ItemConfig;
import com.ftxeven.airauctions.core.gui.config.ItemConfig.ClickType;
import com.ftxeven.airauctions.core.gui.config.Props;
import com.ftxeven.airauctions.core.gui.config.Schemas.ItemFields;
import com.ftxeven.airauctions.core.gui.config.Tiered;
import com.ftxeven.airauctions.core.message.Messenger;
import com.ftxeven.airauctions.util.Placeholders;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import org.bukkit.Color;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.inventory.meta.PotionMeta;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.logging.Logger;

// Items in two stages. 'resolve' settles priority tiers and animation frames against the viewer's placeholders;
// 'build' turns settled props into an ItemStack. Dialog body items use 'build' with their props directly
public final class Items {

    private final ConditionEvaluator conditions;
    private final MaterialResolver materials;
    private final Messenger messenger;
    private final AnimationManager animations; // only its shared tick clock is reused here.
    private final Logger logger;

    public Items(ConditionEvaluator conditions,
                 MaterialResolver materials,
                 Messenger messenger,
                 AnimationManager animations,
                 Logger logger) {
        this.conditions = conditions;
        this.materials = materials;
        this.messenger = messenger;
        this.animations = animations;
        this.logger = logger;
    }

    public record Resolved(Props props,
                           Function<String, String> flagResolver,
                           @Nullable Integer animationInterval) {

        public Map<ClickType, List<String>> actions() {
            return props.get(ItemFields.ACTIONS, Map.of());
        }

        public double cooldown() {
            return props.get(ItemFields.COOLDOWN, 0.0);
        }

        public @Nullable String cooldownMessage() {
            return props.get(ItemFields.COOLDOWN_MESSAGE);
        }

        public boolean animated() {
            return animationInterval != null;
        }
    }

    // Stage 1. Null when there is nothing to draw (no material, and no base item to start from)
    public @Nullable Resolved resolve(Tiered template,
                                      Player viewer,
                                      Map<String, String> placeholders,
                                      Function<String, String> flagResolver,
                                      long openTick,
                                      @Nullable ItemStack baseItem) {
        Function<String, String> resolver = Placeholders.resolver(viewer, placeholders);
        Props effective = template.resolve(required -> conditions.evaluate(required, resolver));

        int interval = -1;
        ItemConfig.Animation animation = effective.get(ItemFields.ANIMATION);

        if (animation != null && !animation.frames().isEmpty()) {
            interval = animation.interval();
            effective = effective.overlay(frame(animation, openTick));
        }

        interval = merge(interval, embeddedTagInterval(effective));

        if (effective.get(ItemFields.MATERIAL) == null && baseItem == null) {
            return null;
        }

        return new Resolved(effective, flagResolver, interval < 0 ? null : interval);
    }

    // Stage 2.
    public ItemStack build(Resolved resolved,
                           Player viewer,
                           Map<String, String> placeholders,
                           boolean trimLore,
                           String context,
                           long startTick,
                           @Nullable ItemStack baseItem) {
        return build(resolved.props(), viewer, placeholders, resolved.flagResolver(), trimLore, context, startTick, baseItem);
    }

    public ItemStack build(Props props,
                           Player viewer,
                           Map<String, String> placeholders,
                           Function<String, String> flagResolver,
                           boolean trimLore,
                           String context,
                           long startTick,
                           @Nullable ItemStack baseItem) {
        ItemStack stack = baseStack(props, viewer, placeholders, context, baseItem);
        Integer amount = props.get(ItemFields.AMOUNT);

        if (amount != null) {
            stack.setAmount(Math.max(1, amount));
        }

        ItemMeta meta = stack.getItemMeta();

        if (meta != null) {
            applyMeta(meta, props, viewer, placeholders, flagResolver, trimLore, context, startTick);
            stack.setItemMeta(meta);
        }

        return stack;
    }

    private ItemStack baseStack(Props props,
                                Player viewer,
                                Map<String, String> placeholders,
                                String context,
                                @Nullable ItemStack baseItem) {
        String material = props.get(ItemFields.MATERIAL);

        if (material == null) {
            return baseItem != null ? baseItem.clone() : new ItemStack(Material.STONE);
        }

        ItemStack resolved = materials.resolve(Placeholders.apply(viewer, material, placeholders), context);

        return resolved != null ? resolved : new ItemStack(Material.STONE);
    }

    private void applyMeta(ItemMeta meta,
                           Props props,
                           Player viewer,
                           Map<String, String> placeholders,
                           Function<String, String> flagResolver,
                           boolean trimLore,
                           String context,
                           long startTick) {
        String name = props.get(ItemFields.DISPLAY_NAME);

        if (name != null) {
            meta.displayName(messenger.renderLine(viewer, name, placeholders, startTick));
        }

        List<String> lore = props.get(ItemFields.LORE);

        if (lore != null) {
            List<String> expanded = Lines.expand(viewer, Lines.gate(lore, flagResolver), placeholders);

            meta.lore(messenger.renderLines(viewer, trimLore ? Lines.trim(expanded) : expanded, placeholders, startTick));
        }

        if (props.is(ItemFields.HIDE_TOOLTIP)) {
            meta.setHideTooltip(true);
        }

        if (props.is(ItemFields.UNBREAKABLE)) {
            meta.setUnbreakable(true);
        }

        if (props.is(ItemFields.GLOW)) {
            meta.setEnchantmentGlintOverride(true);
        }

        String modelData = props.get(ItemFields.CUSTOM_MODEL_DATA);

        if (modelData != null) {
            Integer value = materials.resolveCustomModelData(modelData, context);

            if (value != null) {
                meta.setCustomModelData(value);
            }
        }

        String itemModel = props.get(ItemFields.ITEM_MODEL);

        if (itemModel != null) {
            NamespacedKey key = materials.resolveItemModel(itemModel, context);

            if (key != null) {
                meta.setItemModel(key);
            } else {
                logger.warning("Invalid item-model '" + itemModel + "' in " + context);
            }
        }

        String tooltipStyle = props.get(ItemFields.TOOLTIP_STYLE);

        if (tooltipStyle != null) {
            NamespacedKey key = NamespacedKey.fromString(tooltipStyle.toLowerCase(Locale.ROOT));

            if (key != null) {
                meta.setTooltipStyle(key);
            } else {
                logger.warning("Invalid tooltip-style '" + tooltipStyle + "' in " + context);
            }
        }

        for (String flag : props.get(ItemFields.ITEM_FLAGS, List.of())) {
            try {
                meta.addItemFlags(ItemFlag.valueOf(flag.trim().toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException e) {
                logger.warning("Unknown item-flag '" + flag + "' in " + context);
            }
        }

        applyEnchants(meta, props.get(ItemFields.ENCHANTS, List.of()), context);

        Integer damage = props.get(ItemFields.DAMAGE);

        if (damage != null && meta instanceof Damageable damageable) {
            damageable.setDamage(damage);
        }

        String leather = props.get(ItemFields.LEATHER_COLOR);

        if (leather != null && meta instanceof LeatherArmorMeta armor) {
            applyColor(leather, context, armor::setColor);
        }

        String potion = props.get(ItemFields.POTION_COLOR);

        if (potion != null && meta instanceof PotionMeta effect) {
            applyColor(potion, context, effect::setColor);
        }
    }

    private void applyEnchants(ItemMeta meta,
                               List<String> entries,
                               String context) {
        for (String entry : entries) {
            int sep = entry.indexOf(':');
            String id = (sep < 0 ? entry : entry.substring(0, sep)).trim().toLowerCase(Locale.ROOT);
            int level = 1;

            if (sep >= 0) {
                try {
                    level = Integer.parseInt(entry.substring(sep + 1).trim());
                } catch (NumberFormatException e) {
                    logger.warning("Invalid enchant level in '" + entry + "' in " + context + ", using 1");
                }
            }

            NamespacedKey key = NamespacedKey.fromString(id);
            Enchantment enchant = key != null
                    ? RegistryAccess.registryAccess().getRegistry(RegistryKey.ENCHANTMENT).get(key)
                    : null;

            if (enchant == null) {
                logger.warning("Unknown enchantment '" + id + "' in " + context);
            } else {
                meta.addEnchant(enchant, level, true);
            }
        }
    }

    private void applyColor(String hex,
                            String context,
                            Consumer<Color> setter) {
        try {
            setter.accept(Color.fromRGB(Integer.parseInt(hex.startsWith("#") ? hex.substring(1) : hex, 16)));
        } catch (Exception e) {
            logger.warning("Invalid hex color '" + hex + "' in " + context);
        }
    }

    private Props frame(ItemConfig.Animation animation,
                        long openTick) {
        long step = Math.max(0, animations.currentTick() - openTick) / animation.interval();
        List<Props> frames = animation.frames();
        int index = animation.loop()
                ? (int) (step % frames.size())
                : (int) Math.min(step, frames.size() - 1);

        return frames.get(index);
    }

    private int embeddedTagInterval(Props props) {
        int smallest = -1;
        String name = props.get(ItemFields.DISPLAY_NAME);

        if (name != null) {
            smallest = merge(smallest, animations.minInterval(name));
        }

        for (String line : props.get(ItemFields.LORE, List.of())) {
            smallest = merge(smallest, animations.minInterval(line));
        }

        return smallest;
    }

    private static int merge(int current,
                             int candidate) {
        if (candidate < 0) {
            return current;
        }

        return current < 0 ? candidate : Math.min(current, candidate);
    }
}