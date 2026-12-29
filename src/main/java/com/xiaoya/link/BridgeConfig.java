package com.xiaoya.link;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.neoforged.fml.loading.FMLPaths;

import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 模组配置，保存为 config/xiaoya_link.json，首次启动自动生成。
 */
public class BridgeConfig {

    /** AstrBot 插件监听的地址，插件默认端口 25567 */
    public String astrbotUrl = "http://127.0.0.1:25567";

    /** 通信密钥，必须和 AstrBot 插件里填的完全一致 */
    public String token = "xiaoya-change-me";

    /** 模组 HTTP 服务监听地址 */
    public String listenHost = "0.0.0.0";

    /** 模组 HTTP 服务监听端口，插件要连这个端口 */
    public int listenPort = 25566;

    /** 物品清单接口端口，0 表示自动用 listenPort + 1（这个口只给控制台「背包」拉物品表用） */
    public int itemPort = 0;

    /** 心跳间隔（秒），AstrBot 靠它感知服务器在线状态 */
    public int heartbeatSeconds = 30;

    /** 同步游戏聊天到群 */
    public boolean syncChat = true;

    /** 同步玩家上下线 */
    public boolean syncJoinQuit = true;

    /** 同步玩家死亡信息 */
    public boolean syncDeath = true;

    /** 开服/关服时向 AstrBot 推送通知 */
    public boolean announceStartStop = true;

    /** 服务器名称，仅用于日志与通知展示 */
    public String serverName = "Minecraft 服务器";

    public static BridgeConfig load() {
        Path path = FMLPaths.CONFIGDIR.get().resolve("xiaoya_link.json");
        Gson gson = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
        BridgeConfig cfg = new BridgeConfig();
        try {
            if (Files.exists(path)) {
                try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
                    BridgeConfig loaded = gson.fromJson(reader, BridgeConfig.class);
                    if (loaded != null) {
                        cfg = loaded;
                    }
                }
            }
            try (Writer writer = Files.newBufferedWriter(path, StandardCharsets.UTF_8)) {
                gson.toJson(cfg, writer);
            }
        } catch (Exception e) {
            XiaoyaLink.LOGGER.error("[小雅互联] 配置文件读写失败，使用默认配置", e);
        }
        if (cfg.listenHost == null || cfg.listenHost.isBlank()) {
            cfg.listenHost = "0.0.0.0";
        }
        if (cfg.token == null) {
            cfg.token = "";
        }
        if (cfg.astrbotUrl == null || cfg.astrbotUrl.isBlank()) {
            cfg.astrbotUrl = "http://127.0.0.1:25567";
        }
        if (cfg.itemPort < 0) {
            cfg.itemPort = 0;
        }
        if (cfg.heartbeatSeconds < 5) {
            cfg.heartbeatSeconds = 5;
        }
        return cfg;
    }
}
