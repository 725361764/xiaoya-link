package com.xiaoya.link;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import net.minecraft.SharedConstants;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.io.InputStream;
import java.io.OutputStream;
import java.lang.management.ManagementFactory;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

public class HttpBridge {

    private static final double BYTES_PER_MB = 1024.0 * 1024.0;

    private final BridgeConfig cfg;
    private final Gson gson = new Gson();
    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    private HttpServer httpServer;
    private ScheduledExecutorService heartbeatExec;

    private volatile MinecraftServer server;
    private volatile JsonObject statusCache = new JsonObject();
    private long startTimeMs = System.currentTimeMillis();

    private final long[] tickSamples = new long[200];
    private int tickIndex = 0;
    private int tickSampleCount = 0;
    private long lastTickNanos = 0L;
    private long tickCounter = 0L;

    public HttpBridge(BridgeConfig cfg) {
        this.cfg = cfg;
    }

    public void start(MinecraftServer srv) {
        this.server = srv;
        this.startTimeMs = System.currentTimeMillis();
        this.lastTickNanos = 0L;
        this.tickSampleCount = 0;
        this.tickIndex = 0;

        try {
            httpServer = HttpServer.create(new InetSocketAddress(cfg.listenHost, cfg.listenPort), 0);
            httpServer.createContext("/api/push", this::handlePush);
            httpServer.createContext("/api/status", this::handleStatus);
            httpServer.createContext("/api/ping", this::handlePing);
            httpServer.setExecutor(Executors.newFixedThreadPool(2, r -> {
                Thread t = new Thread(r, "xiaoya-link-http");
                t.setDaemon(true);
                return t;
            }));
            httpServer.start();
            XiaoyaLink.LOGGER.info("[xiaoya] http listening on {}:{}", cfg.listenHost, cfg.listenPort);
        } catch (Exception e) {
            XiaoyaLink.LOGGER.error("[xiaoya] http start failed, port {} maybe used", cfg.listenPort, e);
        }

        heartbeatExec = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "xiaoya-link-heartbeat");
            t.setDaemon(true);
            return t;
        });
        heartbeatExec.scheduleAtFixedRate(this::sendHeartbeat, 3, Math.max(5, cfg.heartbeatSeconds), TimeUnit.SECONDS);

        if (cfg.announceStartStop) {
            JsonObject obj = new JsonObject();
            obj.addProperty("type", "start");
            obj.addProperty("motd", cfg.serverName);
            postEvent(obj);
        }
    }

    public void shutdown() {
        if (cfg.announceStartStop) {
            JsonObject obj = new JsonObject();
            obj.addProperty("type", "stop");
            postEvent(obj);
        }
        if (heartbeatExec != null) {
            heartbeatExec.shutdownNow();
            heartbeatExec = null;
        }
        if (httpServer != null) {
            httpServer.stop(0);
            httpServer = null;
        }
        server = null;
        statusCache = new JsonObject();
    }

    public void postEvent(JsonObject obj) {
        try {
            String body = gson.toJson(obj);
            HttpRequest request = HttpRequest.newBuilder(URI.create(trimSlash(cfg.astrbotUrl) + "/api/event"))
                    .timeout(Duration.ofSeconds(5))
                    .header("Content-Type", "application/json; charset=utf-8")
                    .header("X-Token", cfg.token == null ? "" : cfg.token)
                    .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                    .build();
            httpClient.sendAsync(request, HttpResponse.BodyHandlers.ofString())
                    .whenComplete((resp, err) -> {
                        if (err != null) {
                            XiaoyaLink.LOGGER.debug("[xiaoya] push {} failed: {}", obj.get("type"), err.toString());
                        } else if (resp.statusCode() >= 400) {
                            XiaoyaLink.LOGGER.warn("[xiaoya] push {} rejected, http {} (token mismatch?)", obj.get("type"), resp.statusCode());
                        }
                    });
        } catch (Exception e) {
            XiaoyaLink.LOGGER.debug("[xiaoya] push error: {}", e.toString());
        }
    }

    private void sendHeartbeat() {
        try {
            if (server == null) {
                return;
            }
            JsonObject obj = new JsonObject();
            obj.addProperty("type", "heartbeat");
            JsonObject status = statusCache;
            if (status == null || status.size() == 0) {
                status = buildStatus();
            }
            obj.add("status", status);
            postEvent(obj);
        } catch (Throwable t) {
            XiaoyaLink.LOGGER.debug("[xiaoya] heartbeat error: {}", t.toString());
        }
    }

    private void handlePush(HttpExchange exchange) {
        try {
            if (!tokenOk(exchange)) {
                respondJson(exchange, 401, error("bad token"));
                return;
            }
            if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
                respondJson(exchange, 405, error("method not allowed"));
                return;
            }
            JsonObject in;
            try {
                in = JsonParser.parseString(readBody(exchange)).getAsJsonObject();
            } catch (Exception e) {
                respondJson(exchange, 400, error("bad json"));
                return;
            }

            String type = str(in, "type");
            MinecraftServer srv = server;
            if (srv == null) {
                respondJson(exchange, 200, error("server not running"));
                return;
            }

            if ("command".equals(type)) {
                String command = str(in, "command");
                String who = str(in, "name");
                CompletableFuture<String> future = new CompletableFuture<>();
                srv.execute(() -> {
                    try {
                        future.complete(QqCommand.run(srv, command, who));
                    } catch (Throwable t) {
                        future.complete("failed: " + t.getMessage());
                    }
                });
                String reply;
                try {
                    reply = future.get(5, TimeUnit.SECONDS);
                } catch (Exception e) {
                    reply = "command timeout";
                }
                JsonObject out = new JsonObject();
                out.addProperty("ok", true);
                out.addProperty("reply", reply);
                respondJson(exchange, 200, out);
                return;
            }

            if ("broadcast".equals(type)) {
                String text = str(in, "text");
                srv.execute(() -> ChatSync.broadcast(srv, text));
                respondJson(exchange, 200, ok());
                return;
            }

            if ("chat".equals(type)) {
                String name = str(in, "name");
                String text = str(in, "text");
                srv.execute(() -> ChatSync.groupChat(srv, name, text));
                respondJson(exchange, 200, ok());
                return;
            }

            respondJson(exchange, 200, error("unknown type"));
        } catch (Throwable t) {
            XiaoyaLink.LOGGER.error("[xiaoya] /api/push failed", t);
            respondJson(exchange, 500, error("internal error"));
        }
    }

    private void handleStatus(HttpExchange exchange) {
        try {
            if (!tokenOk(exchange)) {
                respondJson(exchange, 401, error("bad token"));
                return;
            }
            JsonObject status = statusCache;
            if (status == null || status.size() == 0) {
                status = buildStatus();
            }
            JsonObject out = new JsonObject();
            out.addProperty("ok", true);
            out.add("data", status);
            respondJson(exchange, 200, out);
        } catch (Throwable t) {
            XiaoyaLink.LOGGER.error("[xiaoya] /api/status failed", t);
            respondJson(exchange, 500, error("internal error"));
        }
    }

    private void handlePing(HttpExchange exchange) {
        JsonObject out = new JsonObject();
        out.addProperty("ok", true);
        out.addProperty("mod", "xiaoya_link");
        respondJson(exchange, 200, out);
    }

    public void onTick(ServerTickEvent.Post event) {
        long now = System.nanoTime();
        if (lastTickNanos != 0L) {
            tickSamples[tickIndex] = now - lastTickNanos;
            tickIndex = (tickIndex + 1) % tickSamples.length;
            if (tickSampleCount < tickSamples.length) {
                tickSampleCount++;
            }
        }
        lastTickNanos = now;
        tickCounter++;
        if (tickCounter % 20L == 0L) {
            try {
                statusCache = buildStatus();
            } catch (Throwable t) {
                XiaoyaLink.LOGGER.debug("[xiaoya] status build error: {}", t.toString());
            }
        }
    }

    private JsonObject buildStatus() {
        JsonObject s = new JsonObject();
        MinecraftServer srv = server;
        if (srv == null) {
            s.addProperty("online", false);
            return s;
        }
        s.addProperty("online", true);
        s.addProperty("mc_version", SharedConstants.getCurrentVersion().getName());
        s.addProperty("server_name", cfg.serverName);

        JsonArray players = new JsonArray();
        int playerCount = 0;
        try {
            List<ServerPlayer> list = srv.getPlayerList().getPlayers();
            for (ServerPlayer p : list) {
                players.add(p.getGameProfile().getName());
            }
            playerCount = list.size();
            s.addProperty("max_players", srv.getPlayerList().getMaxPlayers());
        } catch (Throwable ignored) {
        }
        s.add("players", players);
        s.addProperty("player_count", playerCount);

        double mspt = averageMspt();
        s.addProperty("mspt", round2(mspt));
        s.addProperty("tps", round2(mspt <= 0 ? 20.0 : Math.min(20.0, 1000.0 / mspt)));

        double cpu = -1.0;
        double processCpu = -1.0;
        long sysTotal = 0L;
        long sysFree = 0L;
        try {
            java.lang.management.OperatingSystemMXBean bean = ManagementFactory.getOperatingSystemMXBean();
            if (bean instanceof com.sun.management.OperatingSystemMXBean sun) {
                cpu = sun.getCpuLoad();
                processCpu = sun.getProcessCpuLoad();
                sysTotal = sun.getTotalMemorySize();
                sysFree = sun.getFreeMemorySize();
            }
        } catch (Throwable ignored) {
        }
        s.addProperty("cpu", round2(cpu));
        s.addProperty("process_cpu", round2(processCpu));

        Runtime rt = Runtime.getRuntime();
        long used = rt.totalMemory() - rt.freeMemory();
        s.addProperty("mem_used", round2(used / BYTES_PER_MB));
        s.addProperty("mem_max", round2(rt.maxMemory() / BYTES_PER_MB));
        s.addProperty("sys_total", round2(sysTotal / BYTES_PER_MB));
        s.addProperty("sys_used", round2((sysTotal - sysFree) / BYTES_PER_MB));
        s.addProperty("uptime", (System.currentTimeMillis() - startTimeMs) / 1000L);
        return s;
    }

    private double averageMspt() {
        if (tickSampleCount <= 0) {
            return 50.0;
        }
        long sum = 0L;
        for (int i = 0; i < tickSampleCount; i++) {
            sum += tickSamples[i];
        }
        return (sum / (double) tickSampleCount) / 1_000_000.0;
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

    private static String readBody(HttpExchange exchange) throws java.io.IOException {
        try (InputStream in = exchange.getRequestBody()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private void respondJson(HttpExchange exchange, int code, JsonObject body) {
        try {
            byte[] bytes = gson.toJson(body).getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
            exchange.sendResponseHeaders(code, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        } catch (Exception ignored) {
        }
    }

    private static JsonObject ok() {
        JsonObject o = new JsonObject();
        o.addProperty("ok", true);
        return o;
    }

    private static JsonObject error(String message) {
        JsonObject o = new JsonObject();
        o.addProperty("ok", false);
        o.addProperty("error", message);
        return o;
    }

    private static String str(JsonObject obj, String key) {
        try {
            return obj.has(key) && !obj.get(key).isJsonNull() ? obj.get(key).getAsString() : "";
        } catch (Exception e) {
            return "";
        }
    }

    private static double round2(double v) {
        if (Double.isNaN(v) || Double.isInfinite(v)) {
            return -1.0;
        }
        return Math.round(v * 100.0) / 100.0;
    }

    private static String trimSlash(String url) {
        String u = url == null ? "" : url.trim();
        while (u.endsWith("/")) {
            u = u.substring(0, u.length() - 1);
        }
        return u;
    }
}
