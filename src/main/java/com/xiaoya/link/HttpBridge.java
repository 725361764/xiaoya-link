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
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * 双向通信桥（v1.0.3）
 *  - 内置轻量 HTTP 服务，接收 AstrBot 推来的群消息/指令；
 *  - 用 JDK HttpClient 把游戏事件推给 AstrBot 插件；
 *  - 状态快照：只统计"这个服务端自己"的占用（进程 CPU / RSS），整机指标仅作参考；
 *  - 世界天数直接取主世界游戏刻计算，不依赖 /time 指令。
 */
public class HttpBridge {

    private static final double MB = 1024.0 * 1024.0;

    private final BridgeConfig cfg;
    private final Gson gson = new Gson();
    private final HttpClient httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    private HttpServer httpServer;
    private ScheduledExecutorService heartbeatExec;
    private ScheduledExecutorService sampleExec;

    private volatile MinecraftServer server;
    private volatile JsonObject statusCache = new JsonObject();
    private long startTimeMs = System.currentTimeMillis();

    private final long[] tickSamples = new long[200];
    private int tickIndex = 0;
    private int tickSampleCount = 0;
    private long lastTickNanos = 0L;
    private long tickCounter = 0L;

    // 本进程指标（Linux /proc）
    private volatile double procCpuPercent = -1.0;
    private volatile long procMemMb = -1L;
    private volatile int procThreads = -1;
    private long lastProcCpuTicks = -1L;
    private long lastProcWallNanos = 0L;

    // TPS：按 tick 计数自采样
    private volatile double tpsCounter = -1.0;
    private int lastTickCount = -1;
    private long lastTickCountWall = 0L;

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
            httpServer.setExecutor(Executors.newFixedThreadPool(2, r -> daemon(r, "xiaoya-link-http")));
            httpServer.start();
            XiaoyaLink.LOGGER.info("[小雅互联] HTTP 服务已监听 {}:{}", cfg.listenHost, cfg.listenPort);
        } catch (Exception e) {
            XiaoyaLink.LOGGER.error("[小雅互联] HTTP 服务启动失败（端口 {} 可能被占用）：{}", cfg.listenPort, e.toString());
        }

        heartbeatExec = Executors.newSingleThreadScheduledExecutor(r -> daemon(r, "xiaoya-link-heartbeat"));
        heartbeatExec.scheduleAtFixedRate(this::sendHeartbeat, 3, Math.max(5, cfg.heartbeatSeconds), TimeUnit.SECONDS);

        sampleExec = Executors.newSingleThreadScheduledExecutor(r -> daemon(r, "xiaoya-link-sampler"));
        sampleExec.scheduleAtFixedRate(this::sampleProcess, 1, 1, TimeUnit.SECONDS);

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
        if (sampleExec != null) {
            sampleExec.shutdownNow();
            sampleExec = null;
        }
        if (httpServer != null) {
            httpServer.stop(0);
            httpServer = null;
        }
        server = null;
        statusCache = new JsonObject();
    }

    private static Thread daemon(Runnable r, String name) {
        Thread t = new Thread(r, name);
        t.setDaemon(true);
        return t;
    }

    // ---------------------------------------------------------------- 模组 -> 插件

    public void postEvent(JsonObject obj) {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(trimSlash(cfg.astrbotUrl) + "/api/event"))
                    .timeout(Duration.ofSeconds(5))
                    .header("Content-Type", "application/json; charset=utf-8")
                    .header("X-Token", cfg.token == null ? "" : cfg.token)
                    .POST(HttpRequest.BodyPublishers.ofString(gson.toJson(obj), StandardCharsets.UTF_8))
                    .build();
            httpClient.sendAsync(request, HttpResponse.BodyHandlers.ofString()).whenComplete((resp, err) -> {
                if (err != null) {
                    XiaoyaLink.LOGGER.debug("[小雅互联] 推送 {} 失败：{}", obj.get("type"), err.toString());
                } else if (resp.statusCode() >= 400) {
                    XiaoyaLink.LOGGER.warn("[小雅互联] 推送 {} 被拒绝，HTTP {}（token 是否一致？）", obj.get("type"), resp.statusCode());
                }
            });
        } catch (Exception e) {
            XiaoyaLink.LOGGER.debug("[小雅互联] 推送事件异常：{}", e.toString());
        }
    }

    private void sendHeartbeat() {
        try {
            if (server == null) {
                return;
            }
            JsonObject obj = new JsonObject();
            obj.addProperty("type", "heartbeat");
            JsonObject st = statusCache;
            obj.add("status", st == null || st.size() == 0 ? buildStatus() : st);
            postEvent(obj);
        } catch (Throwable t) {
            XiaoyaLink.LOGGER.debug("[小雅互联] 心跳异常：{}", t.toString());
        }
    }

    // ---------------------------------------------------------------- 插件 -> 模组

    private void handlePush(HttpExchange exchange) {
        try {
            if (!tokenOk(exchange)) {
                respondJson(exchange, 401, o -> o.addProperty("error", "bad token"));
                return;
            }
            if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
                respondJson(exchange, 405, o -> o.addProperty("error", "method not allowed"));
                return;
            }
            JsonObject in;
            try {
                in = JsonParser.parseString(readBody(exchange)).getAsJsonObject();
            } catch (Exception e) {
                respondJson(exchange, 400, o -> o.addProperty("error", "bad json"));
                return;
            }
            MinecraftServer srv = server;
            if (srv == null) {
                respondJson(exchange, 200, o -> o.addProperty("error", "server not running"));
                return;
            }
            String type = str(in, "type");
            if ("command".equals(type)) {
                CompletableFuture<String> future = new CompletableFuture<>();
                String command = str(in, "command");
                String who = str(in, "name");
                srv.execute(() -> {
                    try {
                        future.complete(QqCommand.run(srv, command, who));
                    } catch (Throwable t) {
                        future.complete("执行失败：" + t.getMessage());
                    }
                });
                String reply;
                try {
                    reply = future.get(5, TimeUnit.SECONDS);
                } catch (Exception e) {
                    reply = "指令执行超时";
                }
                final String out = reply == null ? "" : reply;
                respondJson(exchange, 200, o -> o.addProperty("reply", out));
                return;
            }
            if ("broadcast".equals(type)) {
                String text = str(in, "text");
                srv.execute(() -> ChatSync.broadcast(srv, text));
                respondJson(exchange, 200, null);
                return;
            }
            if ("chat".equals(type)) {
                String name = str(in, "name");
                String text = str(in, "text");
                srv.execute(() -> ChatSync.groupChat(srv, name, text));
                respondJson(exchange, 200, null);
                return;
            }
            respondJson(exchange, 200, o -> o.addProperty("error", "unknown type"));
        } catch (Throwable t) {
            XiaoyaLink.LOGGER.error("[小雅互联] 处理 /api/push 出错", t);
            respondJson(exchange, 500, o -> o.addProperty("error", "internal error"));
        }
    }

    private void handleStatus(HttpExchange exchange) {
        try {
            if (!tokenOk(exchange)) {
                respondJson(exchange, 401, o -> o.addProperty("error", "bad token"));
                return;
            }
            JsonObject st = statusCache;
            if (st == null || st.size() == 0) {
                st = buildStatus();
            }
            final JsonObject data = st;
            respondJson(exchange, 200, o -> o.add("data", data));
        } catch (Throwable t) {
            XiaoyaLink.LOGGER.error("[小雅互联] 处理 /api/status 出错", t);
            respondJson(exchange, 500, null);
        }
    }

    private void handlePing(HttpExchange exchange) {
        respondJson(exchange, 200, o -> o.addProperty("mod", "xiaoya_link"));
    }

    // ---------------------------------------------------------------- Tick 采集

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
                XiaoyaLink.LOGGER.debug("[小雅互联] 状态采集异常：{}", t.toString());
            }
        }
    }

    // ---------------------------------------------------------------- 状态快照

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
        List<String> names = new ArrayList<>();
        try {
            for (ServerPlayer p : srv.getPlayerList().getPlayers()) {
                String name = p.getGameProfile().getName();
                names.add(name);
                players.add(name);
            }
            s.addProperty("max_players", srv.getPlayerList().getMaxPlayers());
        } catch (Throwable ignored) {
        }
        s.add("players", players);
        s.addProperty("player_count", names.size());

        double mspt = averageMspt();
        double tps = tpsCounter > 0 ? tpsCounter : (mspt > 0 ? Math.min(20.0, 1000.0 / mspt) : 20.0);
        s.addProperty("mspt", round2(mspt));
        s.addProperty("tps", round2(tps));

        double cpu = -1.0;
        long sysTotal = 0L;
        long sysFree = 0L;
        try {
            java.lang.management.OperatingSystemMXBean bean = ManagementFactory.getOperatingSystemMXBean();
            if (bean instanceof com.sun.management.OperatingSystemMXBean sun) {
                cpu = sun.getCpuLoad();
                sysTotal = sun.getTotalMemorySize();
                sysFree = sun.getFreeMemorySize();
            }
        } catch (Throwable ignored) {
        }

        Runtime rt = Runtime.getRuntime();
        long used = rt.totalMemory() - rt.freeMemory();
        // 本服务端口径
        s.addProperty("proc_cpu", round2(procCpuPercent));
        s.addProperty("proc_mem_mb", procMemMb);
        s.addProperty("proc_threads", procThreads);
        s.addProperty("cores", rt.availableProcessors());
        s.addProperty("jvm_heap_used", round2(used / MB));
        s.addProperty("jvm_heap_max", round2(rt.maxMemory() / MB));
        s.addProperty("jvm_heap_committed", round2(rt.totalMemory() / MB));
        // 兼容旧字段
        s.addProperty("mem_used", round2(used / MB));
        s.addProperty("mem_max", round2(rt.maxMemory() / MB));
        s.addProperty("process_cpu", round2(procCpuPercent < 0 ? -1 : procCpuPercent / Math.max(1, rt.availableProcessors())));
        // 整机参考
        s.addProperty("cpu", round2(cpu));
        s.addProperty("sys_total", round2(sysTotal / MB));
        s.addProperty("sys_used", round2((sysTotal - sysFree) / MB));
        s.addProperty("uptime", (System.currentTimeMillis() - startTimeMs) / 1000L);
        // 世界天数直接算：总刻 / 24000（+1 由插件侧负责），不依赖 /time 指令
        try {
            long gametime = srv.overworld().getGameTime();
            s.addProperty("game_days", (int) (gametime / 24000L));
            s.addProperty("game_time", gametime);
        } catch (Throwable ignored) {
        }
        return s;
    }

    private double averageMspt() {
        if (tickSampleCount <= 0) {
            return -1.0;
        }
        long sum = 0L;
        for (int i = 0; i < tickSampleCount; i++) {
            sum += tickSamples[i];
        }
        return (sum / (double) tickSampleCount) / 1_000_000.0;
    }

    // ---------------------------------------------------------------- 本进程指标

    private void sampleProcess() {
        sampleCpuAndMem();
        sampleTickRate();
    }

    private void sampleCpuAndMem() {
        try {
            long wall = System.nanoTime();
            java.nio.file.Path stat = java.nio.file.Paths.get("/proc/self/stat");
            if (java.nio.file.Files.isReadable(stat)) {
                String line = new String(java.nio.file.Files.readAllBytes(stat), StandardCharsets.UTF_8).trim();
                int close = line.lastIndexOf(')');
                if (close > 0 && close + 2 < line.length()) {
                    String[] f = line.substring(close + 2).split(" ");
                    long utime = Long.parseLong(f[11]);
                    long stime = Long.parseLong(f[12]);
                    procThreads = Integer.parseInt(f[17]);
                    long total = utime + stime;
                    if (lastProcCpuTicks >= 0 && lastProcWallNanos > 0) {
                        double dTicks = (double) (total - lastProcCpuTicks);
                        double dWallTicks = (wall - lastProcWallNanos) / 1.0e9 * 100.0;
                        if (dWallTicks > 0.1) {
                            int cores = Runtime.getRuntime().availableProcessors();
                            procCpuPercent = Math.max(0.0, Math.min(100.0 * cores, dTicks / dWallTicks * 100.0));
                        }
                    }
                    lastProcCpuTicks = total;
                    lastProcWallNanos = wall;
                }
            }
            java.nio.file.Path statusP = java.nio.file.Paths.get("/proc/self/status");
            if (java.nio.file.Files.isReadable(statusP)) {
                for (String l : java.nio.file.Files.readAllLines(statusP)) {
                    if (l.startsWith("VmRSS:")) {
                        String v = l.substring(6).trim();
                        int sp = v.indexOf(' ');
                        if (sp > 0) {
                            v = v.substring(0, sp);
                        }
                        procMemMb = Long.parseLong(v) / 1024L;
                        break;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private void sampleTickRate() {
        MinecraftServer srv = server;
        if (srv == null) {
            return;
        }
        int tc = tickCountOf(srv);
        if (tc < 0) {
            return;
        }
        long wall = System.nanoTime();
        if (lastTickCount >= 0 && lastTickCountWall > 0 && tc >= lastTickCount) {
            double dt = (wall - lastTickCountWall) / 1.0e9;
            if (dt > 0.2) {
                tpsCounter = Math.max(0.0, Math.min(20.0, (tc - lastTickCount) / dt));
            }
        }
        lastTickCount = tc;
        lastTickCountWall = wall;
    }

    private static int tickCountOf(MinecraftServer srv) {
        String[] candidates = {"getTickCount", "getTicks"};
        for (String name : candidates) {
            try {
                java.lang.reflect.Method m = srv.getClass().getMethod(name);
                m.setAccessible(true);
                Object v = m.invoke(srv);
                if (v instanceof Number n) {
                    return n.intValue();
                }
            } catch (Throwable ignored) {
            }
        }
        return -1;
    }

    // ---------------------------------------------------------------- 工具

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

    private void respondJson(HttpExchange exchange, int code, Consumer<JsonObject> filler) {
        JsonObject out = new JsonObject();
        out.addProperty("ok", code < 400);
        if (filler != null) {
            filler.accept(out);
        }
        respond(exchange, code, gson.toJson(out));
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
