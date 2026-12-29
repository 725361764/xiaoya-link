package com.xiaoya.link;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/**
 * 登录验证门（v1.0.6）
 *
 * 玩家进服后延迟几秒向 AstrBot 插件问一次 /api/login_check：
 *  - 插件说这个玩家没开登录验证 → 放行；
 *  - 开了验证但没在群里发过「登录」 → 直接断开并提示；
 *  - 插件连不上（插件没开/网络不通）→ 放行，避免把整服玩家挡在外面。
 */
public final class LoginGate {

    private static final HttpClient CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(4))
            .build();

    private LoginGate() {
    }

    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        BridgeConfig cfg = XiaoyaLink.config();
        if (!cfg.loginGate) {
            return;
        }
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        MinecraftServer srv = player.getServer();
        if (srv == null) {
            return;
        }
        String name = player.getGameProfile().getName();
        int grace = Math.max(20, cfg.loginGraceTicks);
        try {
            srv.execute(() -> schedule(srv, name, grace));
        } catch (Throwable t) {
            XiaoyaLink.LOGGER.debug("[小雅互联] 登录验证排程失败：{}", t.toString());
        }
    }

    private static void schedule(MinecraftServer srv, String name, int graceTicks) {
        Thread th = new Thread(() -> {
            try {
                Thread.sleep(Math.max(1, graceTicks / 20) * 1000L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
            try {
                srv.execute(() -> check(srv, name));
            } catch (Throwable t) {
                XiaoyaLink.LOGGER.debug("[小雅互联] 登录验证回调失败：{}", t.toString());
            }
        }, "xiaoya-link-login-gate");
        th.setDaemon(true);
        th.start();
    }

    private static void check(MinecraftServer srv, String name) {
        BridgeConfig cfg = XiaoyaLink.config();
        if (!cfg.loginGate) {
            return;
        }
        ServerPlayer player = srv.getPlayerList().getPlayerByName(name);
        if (player == null) {
            return;
        }
        boolean pass;
        try {
            pass = query(cfg, name);
        } catch (Throwable t) {
            XiaoyaLink.LOGGER.debug("[小雅互联] 登录验证查询异常，默认放行：{}", t.toString());
            pass = true;
        }
        if (pass) {
            return;
        }
        ServerPlayer again = srv.getPlayerList().getPlayerByName(name);
        if (again == null) {
            return;
        }
        String msg = cfg.loginKickMessage == null || cfg.loginKickMessage.isBlank()
                ? "请先在 QQ 群发送「登录」完成验证，再进服"
                : cfg.loginKickMessage;
        try {
            again.connection.disconnect(Component.literal(msg));
        } catch (Throwable t) {
            XiaoyaLink.LOGGER.warn("[小雅互联] 断开未验证玩家 {} 失败：{}", name, t.toString());
        }
        XiaoyaLink.LOGGER.info("[小雅互联] 玩家 {} 未通过登录验证，已断开", name);
        JsonObject obj = new JsonObject();
        obj.addProperty("type", "login_kick");
        obj.addProperty("player", name);
        XiaoyaLink.bridge().postEvent(obj);
    }

    /** 返回 true 表示允许进服 */
    private static boolean query(BridgeConfig cfg, String name) throws Exception {
        String base = cfg.astrbotUrl.endsWith("/")
                ? cfg.astrbotUrl.substring(0, cfg.astrbotUrl.length() - 1)
                : cfg.astrbotUrl;
        String url = base + "/api/login_check?name="
                + URLEncoder.encode(name, StandardCharsets.UTF_8)
                + "&token=" + URLEncoder.encode(cfg.token == null ? "" : cfg.token, StandardCharsets.UTF_8);
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(5))
                .GET()
                .build();
        HttpResponse<String> resp = CLIENT.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (resp.statusCode() != 200) {
            return true;
        }
        JsonObject obj = JsonParser.parseString(resp.body()).getAsJsonObject();
        if (obj.has("pass") && !obj.get("pass").getAsBoolean()) {
            XiaoyaLink.LOGGER.info("[小雅互联] 登录验证：{} 未登录（{}）", name,
                    obj.has("msg") ? obj.get("msg").getAsString() : "");
            return false;
        }
        return true;
    }
}
