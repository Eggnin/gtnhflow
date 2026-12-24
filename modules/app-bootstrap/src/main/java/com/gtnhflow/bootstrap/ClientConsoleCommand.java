package com.gtnhflow.bootstrap;

import java.util.function.Consumer;

import net.minecraft.command.CommandBase;
import net.minecraft.command.ICommandSender;

/** Only registered in Forge's client command handler. Never send, echo or retain chat text. */
final class ClientConsoleCommand extends CommandBase {

    private final Consumer<ICommandSender> request;

    ClientConsoleCommand(Consumer<ICommandSender> request) {
        this.request = request;
    }

    @Override
    public String getCommandName() {
        return "gtnhflow";
    }

    @Override
    public String getCommandUsage(ICommandSender sender) {
        return "/gtnhflow";
    }

    @Override
    public int getRequiredPermissionLevel() {
        return 0;
    }

    @Override
    public boolean canCommandSenderUseCommand(ICommandSender sender) {
        return true;
    }

    @Override
    public void processCommand(ICommandSender sender, String[] args) {
        if (args.length == 0) {
            request.accept(sender);
        }
    }
}
