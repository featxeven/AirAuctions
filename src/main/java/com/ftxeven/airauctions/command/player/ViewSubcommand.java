package com.ftxeven.airauctions.command.player;

import com.ftxeven.airauctions.command.BaseCommand;
import com.ftxeven.airauctions.command.Scopes.Scope;
import com.ftxeven.airauctions.command.Scopes.ScopeAccess;
import com.ftxeven.airauctions.core.command.CommandDispatch;
import com.ftxeven.airauctions.core.gui.GuiManager;
import com.ftxeven.airauctions.core.gui.GuiSession;
import com.ftxeven.airauctions.core.gui.OpenOptions;
import com.ftxeven.airauctions.core.gui.flag.FlagGate;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class ViewSubcommand extends BaseCommand {

    private final String selfId;
    private final String targetId;
    private final ScopeAccess access;
    private final GuiManager guis;

    public ViewSubcommand(Context ctx,
                          String key,
                          String selfId,
                          String targetId,
                          GuiManager guis) {
        super(ctx, key);
        this.selfId = selfId;
        this.targetId = targetId;
        this.access = ScopeAccess.othersOnly(key);
        this.guis = guis;
    }

    @Override
    public boolean playerOnly() { return true; }

    @Override
    public int maxArgs(CommandSender sender) {
        return access.canTargetOthers(sender) ? 1 : 0;
    }

    @Override
    public String usage(CommandSender sender) {
        return CommandDispatch.usage(config(), access.canTargetOthers(sender));
    }

    @Override
    public void execute(CommandSender sender,
                        String label,
                        String subLabel,
                        String[] args) {
        Player player = (Player) sender;
        String typed = args.length > 0 ? args[0] : null;

        resolveScope(sender, typed, access, scope -> {
            if (!(scope instanceof Scope.Single target)) {
                return;
            }

            if (target.self()) {
                guis.open(player, selfId, new HashMap<>(), OpenOptions.DEFAULT);
                return;
            }

            Map<String, String> placeholders = new HashMap<>();
            placeholders.put(
                    "seller",
                    target.name()
            );

            Map<String, Object> attributes = new HashMap<>();
            attributes.put(
                    GuiSession.ATTR_TARGET,
                    target.uuid()
            );

            guis.open(
                    player,
                    targetId,
                    placeholders,
                    new OpenOptions(
                            FlagGate.NO_FLAGS,
                            attributes,
                            OpenOptions.Kind.ENTRY,
                            List.of()
                    )
            );
        });
    }
}