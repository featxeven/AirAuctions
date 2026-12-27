package com.ftxeven.airauctions.core.gui.config;

import com.ftxeven.airauctions.core.gui.load.ConfigReader;
import com.ftxeven.airauctions.core.gui.load.Sections;
import net.kyori.adventure.key.Key;
import org.bukkit.configuration.ConfigurationSection;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.function.Consumer;

// The values of one configured block (an item, a dialog entry, a priority tier), each under the field that read it:
// two fields sharing a key, such as the 'actions' of an item and of a button, can't be mistaken for each other
public final class Props {

    public static final Props EMPTY = new Props(Map.of());

    // Implemented by structured values that hold text of their own (what '%input_<key>%' checks scan)
    public interface Texts {
        void texts(Consumer<String> sink);
    }

    // A typed key and how to read it
    public record Field<T>(String key,
                           Reading<T> reading) {

        @FunctionalInterface
        public interface Reading<R> {
            @Nullable R read(ConfigReader reader,
                             ConfigurationSection sec,
                             String key,
                             String label);
        }

        public @Nullable T read(ConfigReader reader,
                                ConfigurationSection sec,
                                String label) {
            return reading.read(reader, sec, key, label);
        }

        public static Field<String> text(String key) {
            return new Field<>(key, (r, sec, k, label) -> sec.getString(k));
        }

        // text with '$alias' expanded
        public static Field<String> alias(String key) {
            return new Field<>(key, (r, sec, k, label) -> r.aliases().expand(sec.getString(k, ""), label + " " + k));
        }

        // A string or a list of lines, aliases expanded
        public static Field<List<String>> lines(String key) {
            return new Field<>(key, (r, sec, k, label) ->
                    r.aliases().expandAll(Sections.lines(sec, k), label + " " + k));
        }

        // between 'min' and 'max' numbers, each of them written as such or as a placeholder
        public static Field<List<String>> numbers(String key,
                                                  int min,
                                                  int max) {
            return new Field<>(key, (r, sec, k, label) -> r.numbers(sec, k, min, max, label));
        }

        // a font of the resource pack, as 'namespace:name'
        public static Field<Key> font(String key) {
            return new Field<>(key, (r, sec, k, label) -> r.font(sec, k, label));
        }

        public static Field<List<String>> list(String key) {
            return new Field<>(key, (r, sec, k, label) -> sec.getStringList(k));
        }

        public static Field<Boolean> bool(String key) {
            return new Field<>(key, (r, sec, k, label) -> sec.getBoolean(k));
        }

        public static Field<Integer> integer(String key) {
            return new Field<>(key, (r, sec, k, label) -> sec.getInt(k));
        }

        public static Field<Integer> ranged(String key,
                                            int min,
                                            int max) {
            return new Field<>(key, (r, sec, k, label) -> r.range(sec, k, min, max, label));
        }

        public static Field<Double> decimal(String key) {
            return new Field<>(key, (r, sec, k, label) -> sec.getDouble(k));
        }

        public static <T> Field<T> custom(String key,
                                          Reading<T> reading) {
            return new Field<>(key, reading);
        }
    }

    // The fields a kind of block has. 'template' and 'priority' (and 'type' when typed) are structural keys
    public record Schema(List<Field<?>> fields,
                         Set<String> structural) {

        public static Schema of(Field<?>... fields) {
            return new Schema(List.of(fields), Set.of("template", "priority"));
        }

        public Schema typed() {
            Set<String> keys = new LinkedHashSet<>(structural);
            keys.add("type");
            return new Schema(fields, Set.copyOf(keys));
        }

        public Schema plus(Field<?>... more) {
            List<Field<?>> all = new ArrayList<>(fields);
            all.addAll(List.of(more));
            return new Schema(List.copyOf(all), structural);
        }

        public Schema minus(String... keys) {
            Set<String> gone = Set.of(keys);
            return new Schema(fields.stream().filter(field -> !gone.contains(field.key())).toList(), structural);
        }

        public Set<String> keys() {
            Set<String> keys = new LinkedHashSet<>(structural);
            fields.forEach(field -> keys.add(field.key()));
            return Collections.unmodifiableSet(keys);
        }

        // what a block nested in one of these (a priority tier, a frame) may hold: 'without' one key, 'with' more
        public Set<String> nestedKeys(String without,
                                      String... with) {
            Set<String> keys = new LinkedHashSet<>(keys());
            keys.remove(without);
            keys.addAll(List.of(with));
            return keys;
        }
    }

    private final Map<Field<?>, Object> values;

    private Props(Map<Field<?>, Object> values) {
        this.values = values;
    }

    public static Props of(Map<Field<?>, Object> values) {
        return values.isEmpty() ? EMPTY : new Props(Map.copyOf(values));
    }

    @SuppressWarnings("unchecked")
    public <T> @Nullable T get(Field<T> field) {
        return (T) values.get(field);
    }

    public <T> T get(Field<T> field,
                     T fallback) {
        T value = get(field);
        return value != null ? value : fallback;
    }

    public boolean is(Field<Boolean> field) {
        return Boolean.TRUE.equals(get(field));
    }

    public Props overlay(Props override) {
        if (override.values.isEmpty()) {
            return this;
        }

        if (values.isEmpty()) {
            return override;
        }

        Map<Field<?>, Object> merged = new LinkedHashMap<>(values);
        merged.putAll(override.values);

        return new Props(Map.copyOf(merged));
    }

    // every text the block holds, however deep
    public void texts(Consumer<String> sink) {
        values.values().forEach(value -> collect(value, sink));
    }

    private static void collect(Object value, Consumer<String> sink) {
        switch (value) {
            case String text -> sink.accept(text);
            case Iterable<?> items -> items.forEach(item -> collect(item, sink));
            case Map<?, ?> map -> map.values().forEach(item -> collect(item, sink));
            case Texts texts -> texts.texts(sink);
            default -> {
            }
        }
    }
}