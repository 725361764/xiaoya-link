package com.xiaoya.link.core;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 核心状态：配置、HTTP 桥、物品接口。
 * 各版本入口（@Mod 类）只负责：init → 把 MC 事件转发到这里。
 */
public final class Core {

    private static volatile BridgeConfig config = new BridgeConfig();
    private static volatile HttpBridge bridge;
    private static volatile ItemApi itemApi;
    private static volatile Platform platform;
    private static volatile Path gameDir;
    private static volatile List<Path> modPaths = new ArrayList<Path>();

    private Core() {
    }

    public static void init(Platform p, Path configDir, Path gameDirectory, List<Path> modJars) {
        platform = p;
        gameDir = gameDirectory;
        modPaths = modJars == null ? new ArrayList<Path>() : modJars;
        config = BridgeConfig.load(configDir);
        bridge = new HttpBridge(config, p);
        Log.info("加载完成：" + p.loaderName() + "（MC " + p.mcVersion() + "），AstrBot 地址 = " + config.astrbotUrl);
    }

    public static void serverStarted() {
        BridgeConfig cfg = config;
        HttpBridge b = bridge;
        if (b == null) {
            b = new HttpBridge(cfg, platform);
            bridge = b;
        }
        b.start();
        try {
            ItemApi api = new ItemApi(cfg, platform);
            api.start();
            itemApi = api;
        } catch (Throwable t) {
            Log.warn("物品接口启动异常：" + t);
        }
    }

    public static void serverStopping() {
        try {
            ItemApi api = itemApi;
            if (api != null) {
                api.stop();
            }
        } catch (Throwable ignored) {
        }
        itemApi = null;
        HttpBridge b = bridge;
        if (b != null) {
            b.shutdown();
        }
    }

    public static void tick() {
        HttpBridge b = bridge;
        if (b != null) {
            b.onTick();
        }
    }

    public static synchronized String reload(Path configDir) {
        if (platform == null || !platform.serverRunning()) {
            return "服务端未就绪，跳过重载";
        }
        BridgeConfig oldCfg = config;
        HttpBridge old = bridge;
        boolean announce = oldCfg.announceStartStop;

        oldCfg.announceStartStop = false;
        try {
            if (old != null) {
                old.shutdown();
            }
        } catch (Throwable t) {
            Log.warn("旧桥关闭时出错：" + t);
        }
        try {
            ItemApi api = itemApi;
            if (api != null) {
                api.stop();
            }
        } catch (Throwable ignored) {
        }
        itemApi = null;

        BridgeConfig fresh = BridgeConfig.load(configDir);
        fresh.announceStartStop = false;
        HttpBridge next = new HttpBridge(fresh, platform);
        next.start();

        fresh.announceStartStop = announce;
        oldCfg.announceStartStop = announce;
        config = fresh;
        bridge = next;
        try {
            ItemApi api = new ItemApi(fresh, platform);
            api.start();
            itemApi = api;
        } catch (Throwable t) {
            Log.warn("重载后物品接口启动异常：" + t);
        }

        int itemPort = fresh.itemPort > 0 ? fresh.itemPort : fresh.listenPort + 1;
        String msg = "已重载：监听 " + fresh.listenHost + ":" + fresh.listenPort
                + "（物品接口 " + itemPort + "）→ " + fresh.astrbotUrl
                + "，心跳 " + fresh.heartbeatSeconds + "s";
        Log.info(msg);
        return msg;
    }

    public static String statusLine() {
        BridgeConfig c = config;
        return "监听 " + c.listenHost + ":" + c.listenPort
                + " → " + c.astrbotUrl
                + "，心跳 " + c.heartbeatSeconds + "s"
                + "，token " + (c.token == null || c.token.isEmpty() ? "(空)" : "已设置")
                + "，登录验证 " + (c.loginGate ? "开" : "关")
                + "，平台 " + (platform == null ? "?" : platform.loaderName());
    }

    public static BridgeConfig config() {
        return config;
    }

    public static HttpBridge bridge() {
        return bridge;
    }

    public static Platform platform() {
        return platform;
    }

    public static Path gameDir() {
        return gameDir;
    }

    public static List<Path> modPaths() {
        return modPaths;
    }

    // ------------------------------------------------------------ 本次在线时段

    private static final java.util.Map<String, Long> ONLINE_SINCE =
            new java.util.concurrent.ConcurrentHashMap<String, Long>();

    public static void playerJoined(String name) {
        if (name == null || name.isEmpty()) {
            return;
        }
        ONLINE_SINCE.put(name.toLowerCase(), Long.valueOf(System.currentTimeMillis()));
    }

    public static void playerLeft(String name) {
        if (name == null || name.isEmpty()) {
            return;
        }
        ONLINE_SINCE.remove(name.toLowerCase());
    }

    /** 本次上线的时间戳（毫秒），不在线返回 0 */
    public static long onlineSince(String name) {
        if (name == null || name.isEmpty()) {
            return 0L;
        }
        Long v = ONLINE_SINCE.get(name.toLowerCase());
        return v == null ? 0L : v.longValue();
    }

    public static void clearSessions() {
        ONLINE_SINCE.clear();
    }
}
