package com.xiaoya.link.forge1201;

import com.google.gson.JsonObject;
import com.xiaoya.link.core.Core;
import com.xiaoya.link.core.Log;
import com.xiaoya.link.core.LoginGate;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.ServerChatEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.loading.FMLPaths;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Forge 1.20.1 入口：只做事件转发 + 两条指令，逻辑全在 common 里 */
@Mod(XiaoyaLinkForge.MODID)
public final class XiaoyaLinkForge {

    public static final String MODID = "xiaoya_link";

    private static final ForgePlatform PLATFORM = new ForgePlatform();

    public XiaoyaLinkForge() {
        Core.init(PLATFORM, FMLPaths.CONFIGDIR.get(), FMLPaths.GAMEDIR.get(), modFiles());
        MinecraftForge.EVENT_BUS.addListener(this::onServerStarted);
        MinecraftForge.EVENT_BUS.addListener(this::onServerStopping);
        MinecraftForge.EVENT_BUS.addListener(this::onRegisterCommands);
        MinecraftForge.EVENT_BUS.addListener(XiaoyaLinkForge::onTick);
        MinecraftForge.EVENT_BUS.addListener(XiaoyaLinkForge::onChat);
        MinecraftForge.EVENT_BUS.addListener(XiaoyaLinkForge::onLogin);
        MinecraftForge.EVENT_BUS.addListener(XiaoyaLinkForge::onLogout);
        MinecraftForge.EVENT_BUS.addListener(XiaoyaLinkForge::onDeath);
    }

    private static List<Path> modFiles() {
        List<Path> out = new ArrayList<Path>();
        try {
            Object files = ModList.get().getModFiles();
            for (Object info : (Iterable<?>) files) {
                try {
                    Object file = info.getClass().getMethod("getFile").invoke(info);
                    Object path = file.getClass().getMethod("getFilePath").invoke(file);
                    if (path instanceof Path) {
                        out.add((Path) path);
                    }
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable t) {
            Log.debug("读取 mod 文件列表失败：" + t, null);
        }
        return out;
    }

    private void onServerStarted(ServerStartedEvent event) {
        PLATFORM.setServer(event.getServer());
        Core.serverStarted();
    }

    private void onServerStopping(ServerStoppingEvent event) {
        Core.serverStopping();
        PLATFORM.setServer(null);
    }

    private static void onTick(TickEvent.ServerTickEvent event) {
        if (event.phase == TickEvent.Phase.END) {
            Core.tick();
        }
    }

    private static void onChat(ServerChatEvent event) {
        if (!Core.config().syncChat) {
            return;
        }
        try {
            ServerPlayer player = event.getPlayer();
            JsonObject obj = new JsonObject();
            obj.addProperty("type", "chat");
            obj.addProperty("player", player.getGameProfile().getName());
            obj.addProperty("uuid", player.getStringUUID());
            obj.addProperty("message", event.getMessage().getString());
            post(obj);
        } catch (Throwable t) {
            Log.debug("聊天同步失败：" + t, null);
        }
    }

    private static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        try {
            if (!(event.getEntity() instanceof ServerPlayer)) {
                return;
            }
            ServerPlayer player = (ServerPlayer) event.getEntity();
            String name = player.getGameProfile().getName();
            if (Core.config().syncJoinQuit) {
                JsonObject obj = new JsonObject();
                obj.addProperty("type", "join");
                obj.addProperty("player", name);
                obj.addProperty("uuid", player.getStringUUID());
                post(obj);
            }
            LoginGate.schedule(PLATFORM, name, Core.config().loginGraceTicks);
        } catch (Throwable t) {
            Log.debug("上线同步失败：" + t, null);
        }
    }

    private static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (!Core.config().syncJoinQuit) {
            return;
        }
        try {
            if (!(event.getEntity() instanceof ServerPlayer)) {
                return;
            }
            ServerPlayer player = (ServerPlayer) event.getEntity();
            JsonObject obj = new JsonObject();
            obj.addProperty("type", "leave");
            obj.addProperty("player", player.getGameProfile().getName());
            obj.addProperty("uuid", player.getStringUUID());
            post(obj);
        } catch (Throwable t) {
            Log.debug("下线同步失败：" + t, null);
        }
    }

    private static void onDeath(LivingDeathEvent event) {
        if (!Core.config().syncDeath) {
            return;
        }
        try {
            if (!(event.getEntity() instanceof ServerPlayer)) {
                return;
            }
            ServerPlayer player = (ServerPlayer) event.getEntity();
            JsonObject obj = new JsonObject();
            obj.addProperty("type", "death");
            obj.addProperty("player", player.getGameProfile().getName());
            obj.addProperty("message", player.getCombatTracker().getDeathMessage().getString());
            obj.addProperty("pos", String.format("%d, %d, %d",
                    player.getBlockX(), player.getBlockY(), player.getBlockZ()));
            post(obj);
        } catch (Throwable t) {
            Log.debug("死亡同步失败：" + t, null);
        }
    }

    private static void post(JsonObject obj) {
        if (Core.bridge() != null) {
            Core.bridge().postEvent(obj);
        }
    }

    private void onRegisterCommands(RegisterCommandsEvent event) {
        event.getDispatcher().register(
                Commands.literal("xiaoyalink")
                        .then(Commands.literal("reload")
                                .executes(ctx -> {
                                    ctx.getSource().sendSuccess(
                                            () -> Component.literal("[小雅互联] 正在重载配置…"), false);
                                    reloadAsync();
                                    return 1;
                                }))
                        .then(Commands.literal("status")
                                .executes(ctx -> {
                                    ctx.getSource().sendSuccess(
                                            () -> Component.literal("[小雅互联] " + Core.statusLine()), false);
                                    return 1;
                                }))
        );
    }

    private static void reloadAsync() {
        new Thread(() -> {
            try {
                Thread.sleep(300L);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            try {
                Log.info(Core.reload(FMLPaths.CONFIGDIR.get()));
            } catch (Throwable t) {
                Log.error("重载失败", t);
            }
        }, "xiaoya-link-reload").start();
    }
}
