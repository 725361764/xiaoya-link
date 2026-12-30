package com.xiaoya.link.neoforge;

import com.xiaoya.link.core.Log;
import com.xiaoya.link.core.Platform;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/** NeoForge 1.21.1 的适配层 */
public final class NeoForgePlatform implements Platform {

    private volatile MinecraftServer server;

    void setServer(MinecraftServer s) {
        this.server = s;
    }

    public String loaderName() {
        return "mc1.21.1-neoforge";
    }

    public String mcVersion() {
        return "1.21.1";
    }

    public boolean serverRunning() {
        return server != null;
    }

    public int maxPlayers() {
        MinecraftServer s = server;
        return s == null ? 0 : s.getPlayerList().getMaxPlayers();
    }

    public List<PlayerRef> players() {
        List<PlayerRef> out = new ArrayList<PlayerRef>();
        MinecraftServer s = server;
        if (s == null) {
            return out;
        }
        for (ServerPlayer p : s.getPlayerList().getPlayers()) {
            out.add(new PlayerRef(p.getGameProfile().getName(), p.getStringUUID()));
        }
        return out;
    }

    public long gameTime() {
        MinecraftServer s = server;
        if (s == null) {
            return -1L;
        }
        try {
            return s.overworld().getGameTime();
        } catch (Throwable t) {
            return -1L;
        }
    }

    public void execute(Runnable task) {
        MinecraftServer s = server;
        if (s != null) {
            s.execute(task);
        }
    }

    public String runCommand(String command, String who) {
        MinecraftServer s = server;
        if (s == null) {
            return "服务端未就绪";
        }
        String cmd = command == null ? "" : command.trim();
        if (cmd.startsWith("/")) {
            cmd = cmd.substring(1);
        }
        if (cmd.isEmpty()) {
            return "空指令";
        }
        String name = "QQ-" + (who == null ? "" : who);
        Recorder recorder = new Recorder();
        CommandSourceStack stack = new CommandSourceStack(
                recorder,
                Vec3.ZERO,
                Vec2.ZERO,
                s.overworld(),
                4,
                name,
                Component.literal(name),
                s,
                null
        );
        try {
            s.getCommands().performPrefixedCommand(stack, cmd);
        } catch (Throwable t) {
            return "执行出错：" + t.getMessage();
        }
        StringBuilder sb = new StringBuilder();
        for (String line : recorder.lines) {
            if (line == null || line.trim().isEmpty()) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append(line);
            if (sb.length() > 1200) {
                sb.append("\n…");
                break;
            }
        }
        return sb.length() == 0 ? ("✅ 已执行：/" + cmd) : sb.toString();
    }

    public void chatToGame(String name, String text) {
        MinecraftServer s = server;
        if (s == null) {
            return;
        }
        String body = text == null ? "" : text;
        if (body.length() > 256) {
            body = body.substring(0, 256) + "…";
        }
        Component c = Component.literal("[QQ] ").withStyle(ChatFormatting.AQUA)
                .append(Component.literal((name == null ? "" : name) + ": ").withStyle(ChatFormatting.YELLOW))
                .append(Component.literal(body).withStyle(ChatFormatting.WHITE));
        s.getPlayerList().broadcastSystemMessage(c, false);
    }

    public void broadcast(String text) {
        MinecraftServer s = server;
        if (s == null) {
            return;
        }
        Component c = Component.literal("[群公告] ").withStyle(ChatFormatting.GOLD)
                .append(Component.literal(text == null ? "" : text).withStyle(ChatFormatting.YELLOW));
        s.getPlayerList().broadcastSystemMessage(c, false);
    }

    public void kickPlayer(String playerName, String message) {
        MinecraftServer s = server;
        if (s == null) {
            return;
        }
        ServerPlayer p = s.getPlayerList().getPlayerByName(playerName);
        if (p == null) {
            return;
        }
        p.connection.disconnect(Component.literal(message == null ? "" : message));
    }

    public List<ItemRef> items() {
        List<ItemRef> out = new ArrayList<ItemRef>(16000);
        for (ResourceLocation key : BuiltInRegistries.ITEM.keySet()) {
            String id = key.toString();
            String desc = id;
            String descId = null;
            try {
                Item item = BuiltInRegistries.ITEM.get(key);
                if (item != null) {
                    desc = item.getDescription().getString();
                    descId = item.getDescriptionId();
                }
            } catch (Throwable ignored) {
            }
            out.add(new ItemRef(id, desc, descId));
        }
        return out;
    }

    public List<EnchantRef> enchants() {
        List<EnchantRef> out = new ArrayList<EnchantRef>();
        MinecraftServer s = server;
        if (s == null) {
            return out;
        }
        try {
            Registry<Enchantment> registry = s.registryAccess().registryOrThrow(Registries.ENCHANTMENT);
            for (ResourceLocation key : registry.keySet()) {
                int max = 5;
                try {
                    Enchantment e = registry.get(key);
                    if (e != null) {
                        max = e.getMaxLevel();
                    }
                } catch (Throwable ignored) {
                }
                out.add(new EnchantRef(key.toString(), max));
            }
        } catch (Throwable t) {
            Log.warn("读取附魔注册表失败：" + t);
        }
        return out;
    }

    /** 只负责收集指令输出 */
    static final class Recorder implements CommandSource {

        final List<String> lines = new ArrayList<String>();

        public void sendSystemMessage(Component component) {
            if (component != null) {
                lines.add(component.getString());
            }
        }

        public boolean acceptsSuccess() {
            return true;
        }

        public boolean acceptsFailure() {
            return true;
        }

        public boolean shouldInformAdmins() {
            return false;
        }
    }
}
