package com.xiaoya.link;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.enchantment.Enchantment;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.Executors;

/**
 * 物品/附魔清单接口（给 AstrBot 控制台的「背包」用）。
 *
 * 单独占用一个端口（默认 listenPort + 1），不改动主桥，避免互相影响。
 *   GET /api/items?token=...      -> {ok, itemCount, items:[{id,name,zh}], enchants:[{id,max,zh}]}
 *   GET /api/items?...&refresh=1  -> 丢弃缓存并重建（换了汉化包后用）
 *   GET /api/ping
 */
public final class ItemApi {

    private final BridgeConfig cfg;
    private HttpServer httpServer;
    private volatile MinecraftServer server;
    private volatile String cacheJson;

    public ItemApi(BridgeConfig cfg) {
        this.cfg = cfg;
    }

    public synchronized void start(MinecraftServer srv) {
        this.server = srv;
        this.cacheJson = null;
        int port = cfg.itemPort > 0 ? cfg.itemPort : Math.max(1, cfg.listenPort + 1);
        try {
            httpServer = HttpServer.create(new InetSocketAddress(cfg.listenHost, port), 0);
            httpServer.createContext("/api/items", this::handleItems);
            httpServer.createContext("/api/ping", this::handlePing);
            httpServer.setExecutor(Executors.newFixedThreadPool(2, r -> {
                Thread t = new Thread(r, "xiaoya-link-items");
                t.setDaemon(true);
                return t;
            }));
            httpServer.start();
            XiaoyaLink.LOGGER.info("[小雅互联] 物品接口已监听 {}:{}", cfg.listenHost, port);
        } catch (Exception e) {
            XiaoyaLink.LOGGER.error("[小雅互联] 物品接口启动失败（端口 {}）：{}", port, e.toString());
        }
    }

    public synchronized void stop() {
        if (httpServer != null) {
            httpServer.stop(0);
            httpServer = null;
        }
        server = null;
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
            XiaoyaLink.LOGGER.error("[小雅互联] 生成物品清单失败", t);
            respond(exchange, 500, "{\"ok\":false,\"error\":\"internal\"}");
        }
    }

    private void handlePing(HttpExchange exchange) {
        respond(exchange, 200, "{\"ok\":true,\"api\":\"items\"}");
    }

    private String build() {
        JsonObject root = new JsonObject();
        root.addProperty("ok", true);
        Map<String, String> zh = LangDict.get();

        JsonArray items = new JsonArray();
        try {
            for (ResourceLocation key : BuiltInRegistries.ITEM.keySet()) {
                JsonObject o = new JsonObject();
                o.addProperty("id", key.toString());
                String name;
                String zhName = null;
                try {
                    Item item = BuiltInRegistries.ITEM.get(key);
                    if (item == null) {
                        name = key.toString();
                    } else {
                        name = item.getDescription().getString();
                        String descId = item.getDescriptionId();
                        zhName = lookupZh(zh, descId);
                        if (zhName == null && descId.startsWith("item.")) {
                            zhName = lookupZh(zh, "block." + descId.substring(5));
                        }
                    }
                } catch (Throwable t) {
                    name = key.toString();
                }
                o.addProperty("name", name);
                if (zhName != null && !zhName.isEmpty() && !zhName.equals(name)) {
                    o.addProperty("zh", zhName);
                }
                items.add(o);
            }
        } catch (Throwable t) {
            XiaoyaLink.LOGGER.warn("[小雅互联] 读取物品注册表失败：{}", t.toString());
        }
        root.add("items", items);
        root.addProperty("itemCount", items.size());

        JsonArray enchants = new JsonArray();
        MinecraftServer srv = server;
        if (srv != null) {
            try {
                var registry = srv.registryAccess().registryOrThrow(Registries.ENCHANTMENT);
                for (ResourceLocation key : registry.keySet()) {
                    JsonObject o = new JsonObject();
                    o.addProperty("id", key.toString());
                    int max = 5;
                    try {
                        Enchantment e = registry.get(key);
                        if (e != null) {
                            max = e.getMaxLevel();
                        }
                    } catch (Throwable ignored) {
                    }
                    o.addProperty("max", max);
                    o.addProperty("name", key.getPath());
                    String zhName = lookupZh(zh, "enchantment." + key.getNamespace() + "." + key.getPath());
                    if (zhName != null && !zhName.isEmpty()) {
                        o.addProperty("zh", zhName);
                    }
                    enchants.add(o);
                }
            } catch (Throwable t) {
                XiaoyaLink.LOGGER.warn("[小雅互联] 读取附魔注册表失败：{}", t.toString());
            }
        }
        root.add("enchants", enchants);
        root.addProperty("enchantCount", enchants.size());
        root.addProperty("zhEntries", zh.size());
        return root.toString();
    }

    /** 语言键可能有 点分 / 斜杠 两种写法，都试一遍 */
    private static String lookupZh(Map<String, String> zh, String descId) {
        if (descId == null || descId.isEmpty()) {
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
