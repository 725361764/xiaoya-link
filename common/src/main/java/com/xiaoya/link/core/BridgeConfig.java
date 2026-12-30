package com.xiaoya.link.core;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** 模组配置，保存为 config/xiaoya_link.json，首次启动自动生成。 */
public class BridgeConfig {

    /** AstrBot 插件监听的地址，插件默认端口 25567 */
    public String astrbotUrl = "http://127.0.0.1:25567";

    /** 通信密钥，必须和 AstrBot 插件里填的完全一致 */
    public String token = "xiaoya-change-me";

    /** 模组 HTTP 服务监听地址 */
    public String listenHost = "0.0.0.0";

    /** 模组 HTTP 服务监听端口，插件要连这个端口 */
    public int listenPort = 25566;

    /** 物品清单接口端口，0 表示自动用 listenPort + 1 */
    public int itemPort = 0;

    /** 心跳间隔（秒） */
    public int heartbeatSeconds = 30;

    public boolean syncChat = true;

    public boolean syncJoinQuit = true;

    public boolean syncDeath = true;

    /** 开服/关服时向 AstrBot 推送通知 */
    public boolean announceStartStop = true;

    /** 登录验证门：玩家在插件侧开启验证后，进服必须在 QQ 群发「登录」 */
    public boolean loginGate = true;

    /** 进服后等多少 tick 再问插件（默认 60 tick ≈ 3 秒） */
    public int loginGraceTicks = 60;

    public String loginKickMessage = "请先在 QQ 群发送「登录」完成验证，再进服";

    /** 服务器名称，仅用于日志与通知展示 */
    public String serverName = "Minecraft 服务器";

    public static BridgeConfig load(Path configDir) {
        Path path = configDir.resolve("xiaoya_link.json");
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
            Files.createDirectories(configDir);
            try (Writer writer = Files.newBufferedWriter(path, StandardCharsets.UTF_8)) {
                gson.toJson(cfg, writer);
            }
        } catch (Exception e) {
            Log.error("配置文件读写失败，使用默认配置", e);
        }
        cfg.normalize();
        return cfg;
    }

    public void normalize() {
        if (listenHost == null || listenHost.trim().isEmpty()) {
            listenHost = "0.0.0.0";
        }
        if (token == null) {
            token = "";
        }
        if (astrbotUrl == null || astrbotUrl.trim().isEmpty()) {
            astrbotUrl = "http://127.0.0.1:25567";
        }
        if (itemPort < 0) {
            itemPort = 0;
        }
        if (heartbeatSeconds < 5) {
            heartbeatSeconds = 5;
        }
        if (loginGraceTicks < 20) {
            loginGraceTicks = 60;
        }
        if (loginKickMessage == null || loginKickMessage.trim().isEmpty()) {
            loginKickMessage = "请先在 QQ 群发送「登录」完成验证，再进服";
        }
        if (serverName == null || serverName.trim().isEmpty()) {
            serverName = "Minecraft 服务器";
        }
    }
}
