package com.ftxeven.airauctions.core.command;

import com.ftxeven.airauctions.core.util.Scheduler;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.concurrent.CompletableFuture;

public final class CommandExecution {

    private CommandExecution() {
    }

    public static CompletableFuture<Void> asConsole(String command) {
        CompletableFuture<Void> done = new CompletableFuture<>();

        Scheduler.runGlobal(() -> dispatch(Bukkit.getConsoleSender(), command, done));

        return done;
    }

    public static CompletableFuture<Void> asPlayer(Player player,
                                                   String command) {
        CompletableFuture<Void> done = new CompletableFuture<>();

        Scheduler.runTargetAware(player, () -> dispatch(player, command, done));

        return done;
    }

    private static void dispatch(CommandSender sender,
                                 String command,
                                 CompletableFuture<Void> done) {
        try {
            Bukkit.dispatchCommand(sender, command);
            done.complete(null);
        } catch (Throwable failure) {
            done.completeExceptionally(failure);
        }
    }
}