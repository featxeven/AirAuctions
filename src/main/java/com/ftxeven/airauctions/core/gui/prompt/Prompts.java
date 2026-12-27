package com.ftxeven.airauctions.core.gui.prompt;

import com.ftxeven.airauctions.core.gui.action.ActionContext;
import com.ftxeven.airauctions.core.gui.config.DialogConfig;
import com.ftxeven.airauctions.core.gui.config.GuiSettings;
import com.ftxeven.airauctions.core.gui.config.PromptConfig;
import com.ftxeven.airauctions.core.gui.config.SharedConfig;
import com.ftxeven.airauctions.core.gui.dialog.DialogSource;
import com.ftxeven.airauctions.core.gui.dialog.ResolvedDialog;
import com.ftxeven.airauctions.core.gui.load.PromptReader;
import com.ftxeven.airauctions.core.message.Messenger;
import com.ftxeven.airauctions.core.message.Messenger.Message;
import com.ftxeven.airauctions.core.util.Scheduler;
import io.papermc.paper.dialog.DialogResponseView;
import io.papermc.paper.event.packet.UncheckedSignChangeEvent;
import io.papermc.paper.event.player.AsyncChatEvent;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Sign;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.sign.Side;
import org.bukkit.block.sign.SignSide;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.logging.Logger;
import java.util.stream.Stream;

// Asks a player to type a value by chat, sign or dialog
public final class Prompts {

    private static final int SIGN_INPUT_LINE = 0;
    private static final int SIGN_PROTOCOL = 763; // 1.20
    private static final ClickCallback.Options ONCE = ClickCallback.Options.builder().uses(1).build();

    private final Logger logger;
    private final Path folder;
    private final Messenger messenger;
    private final Map<UUID, PendingPrompt> pending = new ConcurrentHashMap<>();
    private volatile Map<PromptType, Map<String, ? extends PromptConfig>> prompts = Map.of();

    public Prompts(JavaPlugin plugin,
                   Messenger messenger) {
        this.logger = plugin.getLogger();
        this.folder = plugin.getDataFolder().toPath().resolve("guis").resolve(".prompts");
        this.messenger = messenger;
    }

    public boolean load(SharedConfig shared) {
        PromptReader reader = new PromptReader(logger, shared);
        Map<PromptType, Map<String, ? extends PromptConfig>> loaded = new EnumMap<>(PromptType.class);
        boolean ok = true;

        for (PromptType type : PromptType.values()) {
            try {
                YamlConfiguration yaml = new YamlConfiguration();
                yaml.load(folder.resolve(type.file()).toFile());

                loaded.put(type, switch (type) {
                    case CHAT -> reader.readChat(yaml);
                    case SIGN -> reader.readSign(yaml);
                    case DIALOG -> reader.readDialog(yaml);
                });
            } catch (IOException | InvalidConfigurationException e) {
                logger.severe("Could not read guis/.prompts/" + type.file() + ": " + e.getMessage());
                ok = false;
            }
        }

        prompts = loaded;
        return ok;
    }

    // the dialog of every prompt asked with one, by name
    public Map<String, DialogConfig> dialogs() {
        Map<String, DialogConfig> dialogs = new LinkedHashMap<>();

        prompts.getOrDefault(PromptType.DIALOG, Map.of()).forEach((name, prompt) -> {
            if (prompt instanceof PromptConfig.Dialog dialog) {
                dialogs.put(name, dialog.config());
            }
        });

        return dialogs;
    }

    public void request(ActionContext context,
                        String name,
                        Consumer<String> onSubmit) {
        PromptType type = typeFor(context);
        PromptConfig prompt = prompts.getOrDefault(type, Map.of()).get(name);

        if (prompt == null) {
            context.logger().warning("No prompt '" + name + "' in guis/.prompts/" + type.file() + ", asked for by item '"
                    + context.itemKey() + "' in GUI '" + context.guiId() + "'");
            return;
        }

        Player viewer = context.viewer();
        Location signAt = prompt instanceof PromptConfig.Sign ? viewer.getLocation() : null;
        PendingPrompt request = new PendingPrompt(context, name, prompt, onSubmit, signAt);
        PendingPrompt replaced = pending.put(viewer.getUniqueId(), request);

        if (replaced != null) {
            dismiss(replaced);
        }

        context.manager().pauseForPrompt(viewer);
        ask(request);
    }

    public void disconnect(UUID uuid) {
        PendingPrompt request = pending.remove(uuid);

        if (request != null) {
            dismiss(request);
        }
    }

    // Answers

    public void handleChat(AsyncChatEvent event) {
        Player viewer = event.getPlayer();
        PendingPrompt request = pending.get(viewer.getUniqueId());

        if (request == null || !(request.prompt() instanceof PromptConfig.Chat chat) || !take(request)) {
            return;
        }

        event.setCancelled(true);
        String message = PlainTextComponentSerializer.plainText().serialize(event.message()).trim();

        Scheduler.runEntityLater(viewer, () -> {
            if (message.equalsIgnoreCase(chat.cancelKey())) {
                request.cancel();
            } else {
                request.submit(message);
            }
        }, 1L);
    }

    public void handleSign(UncheckedSignChangeEvent event) {
        PendingPrompt request = pending.get(event.getPlayer().getUniqueId());

        if (request == null || !(request.prompt() instanceof PromptConfig.Sign) || !take(request)) {
            return;
        }

        event.setCancelled(true);

        Component line = event.lines().get(SIGN_INPUT_LINE);
        String answer = line == null ? "" : PlainTextComponentSerializer.plainText().serialize(line).trim();

        if (answer.isEmpty()) {
            request.cancel();
        } else {
            request.submit(answer);
        }
    }

    private void answerDialog(PendingPrompt request,
                              PromptConfig.Dialog prompt,
                              ResolvedDialog dialog,
                              ResolvedDialog.Button button,
                              DialogResponseView response) {
        if (pending.get(request.viewer().getUniqueId()) != request) {
            return; // answered, replaced or dropped in the meantime
        }

        if (button.name().equals(PromptConfig.Dialog.CANCEL)) {
            if (take(request)) {
                request.cancel();
            }

            return;
        }

        Map<String, String> typed = dialog.read(response);

        if (typed == null) {
            return;
        }

        Map<String, String> errors = dialog.errors(typed);

        if (!errors.isEmpty()) {
            askDialog(request, prompt, typed, errors);
        } else if (take(request)) {
            request.submit(typed.get(PromptConfig.Dialog.VALUE));
        }
    }

    // Asking

    // The method the GUI is set to use, or its fallback, or chat.
    private PromptType typeFor(ActionContext context) {
        GuiSettings.Prompt settings = context.session().definition().settings().prompt();

        return Stream.of(settings.type(), settings.fallback())
                .filter(type -> supports(type, context))
                .findFirst()
                .orElse(PromptType.CHAT);
    }

    private static boolean supports(PromptType type,
                                    ActionContext context) {
        return switch (type) {
            case CHAT -> true;
            case DIALOG -> context.manager().supportsDialogs(context.viewer());
            case SIGN -> {
                int protocol = context.viewer().getProtocolVersion();
                yield protocol < 0 || protocol >= SIGN_PROTOCOL;
            }
        };
    }

    private void ask(PendingPrompt request) {
        switch (request.prompt()) {
            case PromptConfig.Chat chat -> {
                Map<String, String> placeholders = new LinkedHashMap<>(request.context().display());
                placeholders.put("cancel_key", chat.cancelKey());
                messenger.send(request.viewer(), Message.of(chat.lines(), placeholders));
            }
            case PromptConfig.Sign sign -> askSign(request, sign);
            case PromptConfig.Dialog dialog -> askDialog(request, dialog, Map.of(), Map.of());
        }
    }

    private void askSign(PendingPrompt request,
                         PromptConfig.Sign prompt) {
        Player viewer = request.viewer();
        Location location = request.signAt();
        BlockData data = Material.OAK_SIGN.createBlockData();
        Sign sign = (Sign) data.createBlockState();
        SignSide front = sign.getSide(Side.FRONT);
        long openTick = request.context().session().openTick();

        prompt.lines().forEach((line, text) ->
                front.line(line, messenger.renderLine(viewer, text, request.context().display(), openTick)));
        front.line(SIGN_INPUT_LINE, Component.empty());

        viewer.sendBlockChange(location, data);
        viewer.sendBlockUpdate(location, sign);
        viewer.openVirtualSign(location, Side.FRONT);
    }

    private void askDialog(PendingPrompt request,
                           PromptConfig.Dialog prompt,
                           Map<String, String> typed,
                           Map<String, String> errors) {
        ActionContext context = request.context();
        DialogSource source = new DialogSource("prompt/" + request.name(), prompt.config(), prompt.settings(), context.display(), context.session().openTick(), context.flagResolver(), name -> null);

        ResolvedDialog shown = context.manager().dialogs().show(request.viewer(), source, typed, errors,
                (dialog, button) -> DialogAction.customClick(
                        (response, audience) -> answerDialog(request, prompt, dialog, button, response), ONCE));

        if (shown == null && take(request)) {
            request.cancel();
        }
    }

    // Ending

    // ends 'request' if it is still the one waiting
    private boolean take(PendingPrompt request) {
        if (!pending.remove(request.viewer().getUniqueId(), request)) {
            return false;
        }

        dismiss(request);
        return true;
    }

    private static void dismiss(PendingPrompt request) {
        Player viewer = request.viewer();

        if (!viewer.isOnline()) {
            return;
        }

        if (request.prompt() instanceof PromptConfig.Dialog) {
            viewer.closeDialog();
        } else if (request.signAt() != null) {
            viewer.sendBlockChange(request.signAt(), request.signAt().getBlock().getBlockData());
        }
    }
}