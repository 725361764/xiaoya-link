package com.xiaoya.link;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.neoforged.fml.loading.FMLPaths;

import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

public class BridgeConfig {

    public String astrbotUrl = "http://127.0.0.1:25567";
    public String token = "xiaoya-change-me";
    public String listenHost = "0.0.0.0";
    public int listenPort = 25566;
    public int heartbeatSeconds = 30;
    public boolean syncChat = true;
    public boolean syncJoinQuit = true;
    public boolean syncDeath = true;
    public boolean announceStartStop = true;
    public String serverName = "Minecraft";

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
            XiaoyaLink.LOGGER.error("[xiaoya] config io failed, use defaults", e);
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
        if (cfg.heartbeatSeconds < 5) {
            cfg.heartbeatSeconds = 5;
        }
        return cfg;
    }
}
