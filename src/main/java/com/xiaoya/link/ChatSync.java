package com.xiaoya.link;

import com.google.gson.JsonObject;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.event.ServerChatEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;

public final class ChatSync {

    private ChatSync() {
    }

    public static void onChat(ServerChatEvent event) {
        if (!XiaoyaLink.config().syncChat) {
            return;
        }
        try {
            Player player = event.getPlayer();
            String text = event.getMessage().getString();
            JsonObject obj = new JsonObject();
            obj.addProperty("type", "chat");
            obj.addProperty("player", player.getGameProfile().getName());
            obj.addProperty("uuid", player.getStringUUID());
            obj.addProperty("message", text);
            XiaoyaLink.bridge().postEvent(obj);
        } catch (Throwable t) {
            XiaoyaLink.LOGGER.debug("[xiaoya] chat sync failed: {}", t.toString());
        }
    }

    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (!XiaoyaLink.config().syncJoinQuit) {
            return;
        }
        try {
            if (!(event.getEntity() instanceof ServerPlayer player)) {
                return;
            }
            JsonObject obj = new JsonObject();
            obj.addProperty("type", "join");
            obj.addProperty("player", player.getGameProfile().getName());
            obj.addProperty("uuid", player.getStringUUID());
            XiaoyaLink.bridge().postEvent(obj);
        } catch (Throwable t) {
            XiaoyaLink.LOGGER.debug("[xiaoya] join sync failed: {}", t.toString());
        }
    }

    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (!XiaoyaLink.config().syncJoinQuit) {
            return;
        }
        try {
            if (!(event.getEntity() instanceof ServerPlayer player)) {
                return;
            }
            JsonObject obj = new JsonObject();
            obj.addProperty("type", "leave");
            obj.addProperty("player", player.getGameProfile().getName());
            obj.addProperty("uuid", player.getStringUUID());
            XiaoyaLink.bridge().postEvent(obj);
        } catch (Throwable t) {
            XiaoyaLink.LOGGER.debug("[xiaoya] leave sync failed: {}", t.toString());
        }
    }

    public static void onDeath(LivingDeathEvent event) {
        if (!XiaoyaLink.config().syncDeath) {
            return;
        }
        try {
            if (!(event.getEntity() instanceof ServerPlayer player)) {
                return;
            }
            String message = player.getCombatTracker().getDeathMessage().getString();
            JsonObject obj = new JsonObject();
            obj.addProperty("type", "death");
            obj.addProperty("player", player.getGameProfile().getName());
            obj.addProperty("message", message);
            obj.addProperty("pos", String.format("%d, %d, %d", player.getBlockX(), player.getBlockY(), player.getBlockZ()));
            XiaoyaLink.bridge().postEvent(obj);
        } catch (Throwable t) {
            XiaoyaLink.LOGGER.debug("[xiaoya] death sync failed: {}", t.toString());
        }
    }

    public static void groupChat(MinecraftServer srv, String name, String text) {
        if (text == null) {
            text = "";
        }
        if (text.length() > 256) {
            text = text.substring(0, 256) + "...";
        }
        Component component = Component.literal("[QQ] ").withStyle(ChatFormatting.AQUA)
                .append(Component.literal(name + ": ").withStyle(ChatFormatting.YELLOW))
                .append(Component.literal(text).withStyle(ChatFormatting.WHITE));
        srv.getPlayerList().broadcastSystemMessage(component, false);
    }

    public static void broadcast(MinecraftServer srv, String text) {
        if (text == null) {
            text = "";
        }
        Component component = Component.literal("[announce] ").withStyle(ChatFormatting.GOLD)
                .append(Component.literal(text).withStyle(ChatFormatting.YELLOW));
        srv.getPlayerList().broadcastSystemMessage(component, false);
    }
}
