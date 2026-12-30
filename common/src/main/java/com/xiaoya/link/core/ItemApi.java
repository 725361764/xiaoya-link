package com.xiaoya.link.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;

/**
 * 数据接口（默认 listenPort + 1 端口）：
 *   GET /api/items?token=...      物品/附魔清单
 *   GET /api/playtime?token=...   玩家时长
 *   GET /api/inventory?player=..  玩家背包（含背包 mod / Curios）
 *   GET /api/players?token=...    在线玩家 + 坐标
 *   GET /api/icon?id=..           物品图标 png
 *   GET /api/map[/image|/scan]    世界地图
 */
public final class ItemApi {

    private final BridgeConfig cfg;
    private final Platform platform;
    private HttpServer httpServer;
    private volatile String cacheJson;
    private PlayerDataApi dataApi;
    private MapApi mapApi;

    public ItemApi(BridgeConfig cfg, Platform platform) {
        this.cfg = cfg;
        this.platform = platform;
    }

    public synchronized void start() {
        this.cacheJson = null;
        int port = cfg.itemPort > 0 ? cfg.itemPort : Math.max(1, cfg.listenPort + 1);
        try {
            httpServer = HttpServer.create(new InetSocketAddress(cfg.listenHost, port), 0);
            httpServer.createContext("/api/items", this::handleItems);
            httpServer.createContext("/api/ping", this::handlePing);
            dataApi = new PlayerDataApi(cfg, platform);
            mapApi = new MapApi(platform);
            httpServer.createContext("/api/playtime", dataApi::handlePlaytime);
            httpServer.createContext("/api/inventory", dataApi::handleInventory);
            httpServer.createContext("/api/players", dataApi::handlePlayers);
            httpServer.createContext("/api/icon", IconApi.get()::handle);
            httpServer.createContext("/api/map", mapApi::handle);
            httpServer.setExecutor(Executors.newFixedThreadPool(4, new java.util.concurrent.ThreadFactory() {
                public Thread newThread(Runnable r) {
                    Thread t = new Thread(r, "xiaoya-link-items");
                    t.setDaemon(true);
                    return t;
                }
            }));
            httpServer.start();
            Log.info("数据接口已监听 " + cfg.listenHost + ":" + port);
        } catch (Exception e) {
            Log.error("数据接口启动失败（端口 " + port + "）：" + e, e);
        }
    }

    public synchronized void stop() {
        if (httpServer != null) {
            httpServer.stop(0);
            httpServer = null;
        }
        cacheJson = null;
    }

    private boolean tokenOk(HttpExchange exchange) {
        String expected = cfg.token == null ? "" : cfg.token;
        if (expected.isEmpty()) {
            return true;
        }
        String got = exchange.getRequestHeaders().getFirst("X-Token");
        if (got == null) {
            String query = exchange.getRequestURI().getQuery();
            if (query != null && query.contains("token=")) {
                got = query.substring(query.indexOf("token=") + 6);
                int amp = got.indexOf('&');
                if (amp >= 0) {
                    got = got.substring(0, amp);
                }
            }
        }
        return expected.equals(got);
    }

    private void handleItems(HttpExchange exchange) {
        try {
            if (!tokenOk(exchange)) {
                respond(exchange, 401, "{\"ok\":false,\"error\":\"bad token\"}");
                return;
            }
            String q = exchange.getRequestURI().getQuery();
            if (q != null && (q.contains("refresh=1") || q.contains("refresh=true"))) {
                cacheJson = null;
                LangDict.invalidate();
            }
            String json = cacheJson;
            if (json == null) {
                json = build();
                cacheJson = json;
            }
            respond(exchange, 200, json);
        } catch (Throwable t) {
            Log.error("生成物品清单失败", t);
            respond(exchange, 500, "{\"ok\":false,\"error\":\"internal\"}");
        }
    }

    private void handlePing(HttpExchange exchange) {
        respond(exchange, 200, "{\"ok\":true,\"api\":\"data\"}");
    }

    private String build() {
        JsonObject root = new JsonObject();
        root.addProperty("ok", true);
        Map<String, String> zh = LangDict.get(Core.gameDir(), Core.modPaths());

        JsonArray items = new JsonArray();
        try {
            List<Platform.ItemRef> list = platform.items();
            if (list != null) {
                for (Platform.ItemRef it : list) {
                    JsonObject o = new JsonObject();
                    o.addProperty("id", it.id);
                    o.addProperty("name", it.desc == null ? it.id : it.desc);
                    String zhName = lookupZh(zh, it.descId);
                    if (zhName == null && it.descId != null && it.descId.startsWith("item.")) {
                        zhName = lookupZh(zh, "block." + it.descId.substring(5));
                    }
                    if (zhName != null && !zhName.isEmpty() && !zhName.equals(it.desc)) {
                        o.addProperty("zh", zhName);
                    }
                    items.add(o);
                }
            }
        } catch (Throwable t) {
            Log.warn("读取物品注册表失败：" + t);
        }
        root.add("items", items);
        root.addProperty("itemCount", items.size());

        JsonArray enchants = new JsonArray();
        try {
            List<Platform.EnchantRef> list = platform.enchants();
            if (list != null) {
                for (Platform.EnchantRef e : list) {
                    JsonObject o = new JsonObject();
                    o.addProperty("id", e.id);
                    o.addProperty("max", e.maxLevel <= 0 ? 5 : e.maxLevel);
                    String path = e.id;
                    int colon = path.indexOf(':');
                    if (colon > 0) {
                        path = path.substring(colon + 1);
                    }
                    o.addProperty("name", path);
                    String zhName = lookupZh(zh, "enchantment." + e.id.replace(':', '.'));
                    if (zhName != null && !zhName.isEmpty()) {
                        o.addProperty("zh", zhName);
                    }
                    enchants.add(o);
                }
            }
        } catch (Throwable t) {
            Log.warn("读取附魔注册表失败：" + t);
        }
        root.add("enchants", enchants);
        root.addProperty("enchantCount", enchants.size());
        root.addProperty("zhEntries", zh.size());
        return root.toString();
    }

    private static String lookupZh(Map<String, String> zh, String descId) {
        if (descId == null || descId.isEmpty() || zh == null) {
            return null;
        }
        String hit = zh.get(descId);
        if (hit != null) {
            return hit;
        }
        if (descId.indexOf('/') >= 0) {
            hit = zh.get(descId.replace('/', '.'));
            if (hit != null) {
                return hit;
            }
        }
        if (descId.indexOf('.') >= 0) {
            hit = zh.get(descId.replace('.', '/'));
            if (hit != null) {
                return hit;
            }
        }
        return null;
    }

    private static void respond(HttpExchange exchange, int code, String body) {
        try {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
            exchange.sendResponseHeaders(code, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        } catch (Exception ignored) {
        }
    }
}
