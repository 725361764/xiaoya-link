package com.xiaoya.link;

import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

public final class QqCommand {

    private QqCommand() {
    }

    public static String run(MinecraftServer server, String raw, String who) {
        String command = raw == null ? "" : raw.trim();
        if (command.startsWith("/")) {
            command = command.substring(1);
        }
        if (command.isEmpty()) {
            return "empty command";
        }

        Recorder recorder = new Recorder();
        CommandSourceStack stack = new CommandSourceStack(
                recorder,
                Vec3.ZERO,
                Vec2.ZERO,
                server.overworld(),
                4,
                "QQ-" + (who == null ? "" : who),
                Component.literal("QQ-" + (who == null ? "" : who)),
                server,
                null
        );

        try {
            server.getCommands().performPrefixedCommand(stack, command);
        } catch (Throwable t) {
            return "failed: " + t.getMessage();
        }

        StringBuilder sb = new StringBuilder();
        for (String line : recorder.lines) {
            if (line == null || line.isBlank()) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append(line);
            if (sb.length() > 1200) {
                sb.append("\n...");
                break;
            }
        }
        if (sb.length() == 0) {
            return "OK: /" + command;
        }
        return sb.toString();
    }

    static final class Recorder implements CommandSource {

        final List<String> lines = new ArrayList<>();

        @Override
        public void sendSystemMessage(Component component) {
            if (component != null) {
                lines.add(component.getString());
            }
        }

        @Override
        public boolean acceptsSuccess() {
            return true;
        }

        @Override
        public boolean acceptsFailure() {
            return true;
        }

        @Override
        public boolean shouldInformAdmins() {
            return false;
        }
    }
}
