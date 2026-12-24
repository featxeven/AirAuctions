package com.ftxeven.airauctions.core.action;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.MemoryConfiguration;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;

// an action list as YAML writes it: '[key] ...' lines, and blocks around more of them
public record ActionList(List<Node> nodes) {

    public static final ActionList EMPTY = new ActionList(List.of());

    public ActionList {
        nodes = List.copyOf(nodes);
    }

    // lines only, no blocks
    public static ActionList of(List<String> lines) {
        return new ActionList(lines.stream().<Node>map(Line::new).toList());
    }

    public static ActionList read(@Nullable Object raw,
                                  Consumer<String> errors) {
        List<Node> nodes = new ArrayList<>();

        for (Object item : list(raw)) {
            Node node = node(item, errors);

            if (node != null) {
                nodes.add(node);
            }
        }

        return new ActionList(nodes);
    }

    public boolean isEmpty() {
        return nodes.isEmpty();
    }

    // every node, the ones inside blocks too
    public void walk(Consumer<Node> visitor) {
        for (Node node : nodes) {
            visitor.accept(node);
            node.children().forEach(child -> child.walk(visitor));
        }
    }

    // Reading

    private static @Nullable Node node(@Nullable Object item,
                                       Consumer<String> errors) {
        if (item instanceof String line) {
            return new Line(line);
        }

        if (!(item instanceof Map<?, ?> || item instanceof ConfigurationSection)) {
            errors.accept("an action must be a '[key] ...' line or a block, found '" + item + "'");
            return null;
        }

        ConfigurationSection block = section(item);

        if (block.isSet("conditions")) {
            return new When(
                    strings(block.get("conditions")),
                    read(block.get("actions"), errors),
                    read(block.get("else"), errors));
        }

        if (block.isSet("random")) {
            return new Random(list(block.get("random")).stream()
                    .map(entry -> branch(section(entry), errors))
                    .toList());
        }

        if (block.isSet("each")) {
            return new Each(String.valueOf(block.get("each")), read(block.get("actions"), errors));
        }

        errors.accept("unknown action block " + block.getKeys(false) + ", expected 'conditions', 'random' or 'each'");
        return null;
    }

    private static Branch branch(ConfigurationSection block,
                                 Consumer<String> errors) {
        return new Branch(
                block.getInt("weight", 1),
                strings(block.get("conditions")),
                read(block.get("actions"), errors));
    }

    // a single value counts as a list of one
    private static List<?> list(@Nullable Object raw) {
        if (raw instanceof List<?> list) {
            return list;
        }

        return raw != null ? List.of(raw) : List.of();
    }

    private static List<String> strings(@Nullable Object raw) {
        return list(raw).stream()
                .filter(Objects::nonNull)
                .map(String::valueOf)
                .toList();
    }

    private static ConfigurationSection section(@Nullable Object raw) {
        return raw instanceof ConfigurationSection section
                ? section
                : new MemoryConfiguration().createSection("block", raw instanceof Map<?, ?> map ? map : Map.of());
    }

    // Types

    public sealed interface Node {

        default List<ActionList> children() {
            return List.of();
        }
    }

    public record Line(String raw) implements Node {}

    public record When(List<String> conditions,
                       ActionList then,
                       ActionList otherwise) implements Node {

        @Override
        public List<ActionList> children() {
            return List.of(then, otherwise);
        }
    }

    public record Random(List<Branch> branches) implements Node {

        @Override
        public List<ActionList> children() {
            return branches.stream().map(Branch::actions).toList();
        }
    }

    public record Each(String members,
                       ActionList actions) implements Node {

        @Override
        public List<ActionList> children() {
            return List.of(actions);
        }
    }

    public record Branch(int weight,
                         List<String> conditions,
                         ActionList actions) {}
}