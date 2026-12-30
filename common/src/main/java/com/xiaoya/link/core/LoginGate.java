package com.xiaoya.link.core;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * 登录验证门：
 *  - 玩家进服后等 N tick（默认 60）向插件问一次 /api/login_check；
 *  - 插件说没开验证 → 放行；开了但没登录 → 断开并提示；
 *  - 插件连不上 → 放行（fail-open），别把整服人挡在外面。
 */
public final class LoginGate {

    private LoginGate() {
    }

    public static void schedule(final Platform platform, final String playerName, int graceTicks) {
        final BridgeConfig cfg = Core.config();
        if (!cfg.loginGate) {
            return;
        }
        final long waitMs = Math.max(1, Math.max(20, graceTicks) / 20) * 1000L;
        Thread th = new Thread(new Runnable() {
            public void run() {
                try {
                    Thread.sleep(waitMs);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
                platform.execute(new Runnable() {
                    public void run() {
                        check(platform, playerName);
                    }
                });
            }
        }, "xiaoya-link-login-gate");
        th.setDaemon(true);
        th.start();
    }

    private static void check(Platform platform, String playerName) {
        BridgeConfig cfg = Core.config();
        if (!cfg.loginGate || !platform.serverRunning()) {
            return;
        }
        boolean online = false;
        for (Platform.PlayerRef p : platform.players()) {
            if (p.name != null && p.name.equalsIgnoreCase(playerName)) {
                online = true;
                break;
            }
        }
        if (!online) {
            return;
        }
        boolean pass;
        try {
            pass = query(cfg, playerName);
        } catch (Throwable t) {
            Log.debug("登录验证查询异常，默认放行：" + t, null);
            pass = true;
        }
        if (pass) {
            return;
        }
        String msg = cfg.loginKickMessage;
        try {
            platform.kickPlayer(playerName, msg);
        } catch (Throwable t) {
            Log.warn("断开未验证玩家 " + playerName + " 失败：" + t);
        }
        Log.info("玩家 " + playerName + " 未通过登录验证，已断开");
        JsonObject obj = new JsonObject();
        obj.addProperty("type", "login_kick");
        obj.addProperty("player", playerName);
        HttpBridge b = Core.bridge();
        if (b != null) {
            b.postEvent(obj);
        }
    }

    /** 返回 true 表示允许进服 */
    private static boolean query(BridgeConfig cfg, String name) throws Exception {
        String base = cfg.astrbotUrl.endsWith("/")
                ? cfg.astrbotUrl.substring(0, cfg.astrbotUrl.length() - 1)
                : cfg.astrbotUrl;
        String url = base + "/api/login_check?name=" + URLEncoder.encode(name, "UTF-8")
                + "&token=" + URLEncoder.encode(cfg.token == null ? "" : cfg.token, "UTF-8");
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(4000);
            conn.setReadTimeout(5000);
            conn.setRequestMethod("GET");
            int code = conn.getResponseCode();
            if (code != 200) {
                return true;
            }
            java.io.InputStream in = conn.getInputStream();
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) {
                bos.write(buf, 0, n);
            }
            in.close();
            JsonObject obj = new JsonParser().parse(new String(bos.toByteArray(), StandardCharsets.UTF_8)).getAsJsonObject();
            if (obj.has("pass") && !obj.get("pass").getAsBoolean()) {
                Log.info("登录验证：" + name + " 未登录（" + (obj.has("msg") ? obj.get("msg").getAsString() : "") + "）");
                return false;
            }
            return true;
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }
}
