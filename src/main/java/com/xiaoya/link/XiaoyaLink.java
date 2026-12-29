package com.xiaoya.link;

import com.mojang.logging.LogUtils;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.slf4j.Logger;

/**
 * 小雅互联 —— 服务端模组入口
 *
 * 只装在服务端（服务端 mods 目录），客户端无需安装。
 */
@Mod(XiaoyaLink.MODID)
public class XiaoyaLink {

    public static final String MODID = "xiaoya_link";
    public static final Logger LOGGER = LogUtils.getLogger();

    private static volatile BridgeConfig config = new BridgeConfig();
    private static volatile HttpBridge bridge = new HttpBridge(config);
    private static volatile MinecraftServer currentServer;
    private static volatile ItemApi itemApi;

    public XiaoyaLink(IEventBus modEventBus, ModContainer modContainer) {
        config = BridgeConfig.load();
        bridge = new HttpBridge(config);
        LOGGER.info("[小雅互联] 加载完成，AstrBot 地址 = {}", config.astrbotUrl);

        NeoForge.EVENT_BUS.addListener(this::onServerStarted);
        NeoForge.EVENT_BUS.addListener(this::onServerStopping);
        NeoForge.EVENT_BUS.addListener(this::onRegisterCommands);
        NeoForge.EVENT_BUS.addListener(XiaoyaLink::onTick);
        NeoForge.EVENT_BUS.addListener(ChatSync::onChat);
        NeoForge.EVENT_BUS.addListener(ChatSync::onLogin);
        NeoForge.EVENT_BUS.addListener(ChatSync::onLogout);
        NeoForge.EVENT_BUS.addListener(LoginGate::onLogin);
        NeoForge.EVENT_BUS.addListener(ChatSync::onDeath);
    }

    private void onServerStarted(ServerStartedEvent event) {
        currentServer = event.getServer();
        bridge.start(event.getServer());
        try {
            itemApi = new ItemApi(config);
            itemApi.start(event.getServer());
        } catch (Throwable t) {
            LOGGER.warn("[小雅互联] 物品接口启动异常：{}", t.toString());
        }
    }

    private void onServerStopping(ServerStoppingEvent event) {
        try {
            ItemApi api = itemApi;
            if (api != null) {
                api.stop();
            }
        } catch (Throwable ignored) {
        }
        itemApi = null;
        bridge.shutdown();
        currentServer = null;
    }

    /** tick 转发给当前桥实例（热重载会换实例，所以不能直接绑定旧对象） */
    private static void onTick(ServerTickEvent.Post event) {
        HttpBridge b = bridge;
        if (b != null) {
            b.onTick(event);
        }
    }

    /**
     * 指令：
     *   /xiaoyalink reload  —— 热重载 config/xiaoya_link.json，不重启服务端
     *   /xiaoyalink status  —— 显示当前生效的地址与心跳
     */
    private void onRegisterCommands(RegisterCommandsEvent event) {
        event.getDispatcher().register(
                Commands.literal("xiaoyalink")
                        .then(Commands.literal("reload")
                                .executes(ctx -> {
                                    ctx.getSource().sendSuccess(
                                            () -> Component.literal("[小雅互联] 正在重载配置…"), false);
                                    reloadAsync(ctx.getSource().getServer());
                                    return 1;
                                }))
                        .then(Commands.literal("status")
                                .executes(ctx -> {
                                    BridgeConfig c = config;
                                    ctx.getSource().sendSuccess(() -> Component.literal(
                                            "[小雅互联] 监听 " + c.listenHost + ":" + c.listenPort
                                                    + " → " + c.astrbotUrl
                                                    + "，心跳 " + c.heartbeatSeconds + "s"
                                                    + "，token " + (c.token == null || c.token.isEmpty() ? "(空)" : "已设置")
                                                    + "，登录验证 " + (c.loginGate ? "开" : "关")
                                    ), false);
                                    return 1;
                                }))
        );
    }

    /**
     * 热重载：重读配置文件 → 关掉旧桥（静默，不播报关服）→ 用新配置起新桥（静默）→ 替换静态引用。
     * 插件侧 `#xiaoyalink reload`、控制台 `/xiaoyalink reload` 都走这里。
     */
    public static synchronized String reloadNow(MinecraftServer srv) {
        MinecraftServer target = srv != null ? srv : currentServer;
        if (target == null) {
            return "服务端未就绪，跳过重载";
        }

        BridgeConfig oldCfg = config;
        HttpBridge old = bridge;
        boolean announce = oldCfg.announceStartStop;

        oldCfg.announceStartStop = false;   // 旧桥静默关闭，避免群里收到"服务器已关闭"
        try {
            old.shutdown();
        } catch (Throwable t) {
            LOGGER.warn("[小雅互联] 旧桥关闭时出错：{}", t.toString());
        }

        try {
            ItemApi oldApi = itemApi;
            if (oldApi != null) {
                oldApi.stop();
            }
        } catch (Throwable ignored) {
        }

        BridgeConfig fresh = BridgeConfig.load();
        fresh.announceStartStop = false;    // 新桥静默启动，避免群里收到"服务器已启动"
        HttpBridge nextBridge = new HttpBridge(fresh);
        nextBridge.start(target);

        fresh.announceStartStop = announce; // 恢复配置值，留给下次真正的开关服
        oldCfg.announceStartStop = announce;
        config = fresh;
        bridge = nextBridge;
        try {
            itemApi = new ItemApi(fresh);
            itemApi.start(target);
        } catch (Throwable t) {
            LOGGER.warn("[小雅互联] 重载后物品接口启动异常：{}", t.toString());
        }

        int itemPort = fresh.itemPort > 0 ? fresh.itemPort : fresh.listenPort + 1;
        String msg = "已重载：监听 " + fresh.listenHost + ":" + fresh.listenPort
                + "（物品接口 " + itemPort + "）→ " + fresh.astrbotUrl
                + "，心跳 " + fresh.heartbeatSeconds + "s";
        LOGGER.info("[小雅互联] {}", msg);
        return msg;
    }

    private static void reloadAsync(MinecraftServer srv) {
        new Thread(() -> {
            try {
                Thread.sleep(300L);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            try {
                LOGGER.info("[小雅互联] {}", reloadNow(srv));
            } catch (Throwable t) {
                LOGGER.error("[小雅互联] 重载失败", t);
            }
        }, "xiaoya-link-reload").start();
    }

    public static BridgeConfig config() {
        return config;
    }

    public static HttpBridge bridge() {
        return bridge;
    }
}
