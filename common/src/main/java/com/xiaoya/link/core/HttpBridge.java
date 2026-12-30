package com.xiaoya.link.core;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.InputStream;
import java.io.OutputStream;
import java.lang.management.ManagementFactory;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;

/**
 * 双向通信桥：
 *  - 内置轻量 HTTP 服务（com.sun.net.httpserver），接收 AstrBot 推来的群消息/指令；
 *  - 用 HttpURLConnection 异步把游戏事件推给插件（Java 8 也能跑，1.16.5 服务端是 Java 8）；
 *  - 状态快照：本进程 CPU / RSS 从 /proc 读，TPS 与 MSPT 由 tick 自采样。
 *
 * 不依赖任何 MC 类，版本差异都压在 Platform 里。
 */
public final class HttpBridge {

    private static final double MB = 1024.0 * 1024.0;

    private final BridgeConfig cfg;
    private final Platform platform;
    private final Gson gson = new Gson();

    private HttpServer httpServer;
    private ScheduledExecutorService heartbeatExec;
    private ScheduledExecutorService sampleExec;
    private ExecutorService eventExec;

    private volatile JsonObject statusCache = new JsonObject();
    private long startTimeMs = System.currentTimeMillis();

    private final long[] tickSamples = new long[200];
    private int tickIndex = 0;
    private int tickSampleCount = 0;
    private long lastTickNanos = 0L;
    private long tickCounter = 0L;

    private volatile double procCpuPercent = -1.0;
    private volatile long procMemMb = -1L;
    private volatile int procThreads = -1;
    private long lastProcCpuTicks = -1L;
    private long lastProcWallNanos = 0L;

    /** 每秒采样一次 tick 增量算 TPS */
    private volatile long tpsWindowTicks = 0L;
    private volatile double tpsCounter = -1.0;

    public HttpBridge(BridgeConfig cfg, Platform platform) {
        this.cfg = cfg;
        this.platform = platform;
    }

    public void start() {
        this.startTimeMs = System.currentTimeMillis();
        this.lastTickNanos = 0L;
        this.tickSampleCount = 0;
        this.tickIndex = 0;
        this.tickCounter = 0L;
        this.tpsWindowTicks = 0L;

        eventExec = Executors.newSingleThreadExecutor(daemonFactory("xiaoya-link-push"));

        try {
            httpServer = HttpServer.create(new InetSocketAddress(cfg.listenHost, cfg.listenPort), 0);
            httpServer.createContext("/api/push", this::handlePush);
            httpServer.createContext("/api/status", this::handleStatus);
            httpServer.createContext("/api/ping", this::handlePing);
            httpServer.setExecutor(Executors.newFixedThreadPool(2, daemonFactory("xiaoya-link-http")));
            httpServer.start();
            Log.info("HTTP 服务已监听 " + cfg.listenHost + ":" + cfg.listenPort);
        } catch (Exception e) {
            Log.error("HTTP 服务启动失败（端口 " + cfg.listenPort + " 可能被占用）：" + e, e);
        }

        heartbeatExec = Executors.newSingleThreadScheduledExecutor(daemonFactory("xiaoya-link-heartbeat"));
        heartbeatExec.scheduleAtFixedRate(new Runnable() {
            public void run() {
                sendHeartbeat();
            }
        }, 3, Math.max(5, cfg.heartbeatSeconds), TimeUnit.SECONDS);

        sampleExec = Executors.newSingleThreadScheduledExecutor(daemonFactory("xiaoya-link-sampler"));
        sampleExec.scheduleAtFixedRate(new Runnable() {
            public void run() {
                sampleProcess();
            }
        }, 1, 1, TimeUnit.SECONDS);

        if (cfg.announceStartStop) {
            JsonObject obj = new JsonObject();
            obj.addProperty("type", "start");
            obj.addProperty("motd", cfg.serverName);
            postEvent(obj);
        }
    }

    public void shutdown() {
        if (cfg.announceStartStop && platform.serverRunning()) {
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
        if (eventExec != null) {
            eventExec.shutdown();
            eventExec = null;
        }
        if (httpServer != null) {
            httpServer.stop(0);
            httpServer = null;
        }
        statusCache = new JsonObject();
    }

    private static ThreadFactory daemonFactory(final String name) {
        return new ThreadFactory() {
            public Thread newThread(Runnable r) {
                Thread t = new Thread(r, name);
                t.setDaemon(true);
                return t;
            }
        };
    }

    // ---------------------------------------------------------------- 模组 -> 插件

    public void postEvent(final JsonObject obj) {
        final String body = gson.toJson(obj);
        final String type = safeGet(obj, "type");
        ExecutorService exec = eventExec;
        if (exec == null) {
            return;
        }
        try {
            exec.execute(new Runnable() {
                public void run() {
                    HttpURLConnection conn = null;
                    try {
                        URL url = new URL(trimSlash(cfg.astrbotUrl) + "/api/event");
                        conn = (HttpURLConnection) url.openConnection();
                        conn.setConnectTimeout(5000);
                        conn.setReadTimeout(5000);
                        conn.setRequestMethod("POST");
                        conn.setDoOutput(true);
                        conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                        conn.setRequestProperty("X-Token", cfg.token == null ? "" : cfg.token);
                        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                        conn.setFixedLengthStreamingMode(bytes.length);
                        OutputStream os = conn.getOutputStream();
                        try {
                            os.write(bytes);
                        } finally {
                            os.close();
                        }
                        int code = conn.getResponseCode();
                        if (code >= 400) {
                            Log.warn("推送 " + type + " 被拒绝，HTTP " + code + "（token 是否一致？）");
                        }
                    } catch (Throwable t) {
                        Log.debug("推送 " + type + " 失败：" + t, null);
                    } finally {
                        if (conn != null) {
                            conn.disconnect();
                        }
                    }
                }
            });
        } catch (Throwable t) {
            Log.debug("提交推送任务失败：" + t, null);
        }
    }

    private void sendHeartbeat() {
        try {
            if (!platform.serverRunning()) {
                return;
            }
            JsonObject obj = new JsonObject();
            obj.addProperty("type", "heartbeat");
            JsonObject st = statusCache;
            if (st == null || st.size() == 0) {
                st = buildStatus();
            }
            obj.add("status", st);
            postEvent(obj);
        } catch (Throwable t) {
            Log.debug("心跳异常：" + t, null);
        }
    }

    // ---------------------------------------------------------------- 插件 -> 模组

    private void handlePush(HttpExchange exchange) {
        try {
            if (!tokenOk(exchange)) {
                respondJson(exchange, 401, "error", "bad token");
                return;
            }
            if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
                respondJson(exchange, 405, "error", "method not allowed");
                return;
            }
            JsonObject in;
            try {
                in = new JsonParser().parse(readBody(exchange)).getAsJsonObject();
            } catch (Exception e) {
                respondJson(exchange, 400, "error", "bad json");
                return;
            }
            if (!platform.serverRunning()) {
                respondJson(exchange, 200, "error", "server not running");
                return;
            }
            String type = str(in, "type");
            if ("command".equals(type)) {
                final String command = str(in, "command");
                final String who = str(in, "name");
                StringBuilder box = new StringBuilder();
                boolean ok = runOnServer(command, who, box);
                if (!ok) {
                    respondJson(exchange, 200, "reply", "指令执行超时");
                    return;
                }
                respondJson(exchange, 200, "reply", box.toString());
                return;
            }
            if ("broadcast".equals(type)) {
                final String text = str(in, "text");
                platform.execute(new Runnable() {
                    public void run() {
                        platform.broadcast(text);
                    }
                });
                respondJson(exchange, 200, null, null);
                return;
            }
            if ("chat".equals(type)) {
                final String name = str(in, "name");
                final String text = str(in, "text");
                platform.execute(new Runnable() {
                    public void run() {
                        platform.chatToGame(name, text);
                    }
                });
                respondJson(exchange, 200, null, null);
                return;
            }
            respondJson(exchange, 200, "error", "unknown type");
        } catch (Throwable t) {
            Log.error("处理 /api/push 出错", t);
            respondJson(exchange, 500, "error", "internal error");
        }
    }

    /** 在服务端线程执行指令，最多等 5 秒 */
    private boolean runOnServer(final String command, final String who, final StringBuilder box) {
        final Object lock = new Object();
        final boolean[] done = new boolean[]{false};
        platform.execute(new Runnable() {
            public void run() {
                String out;
                try {
                    out = platform.runCommand(command, who);
                } catch (Throwable t) {
                    out = "执行失败：" + t.getMessage();
                }
                synchronized (lock) {
                    box.append(out == null ? "" : out);
                    done[0] = true;
                    lock.notifyAll();
                }
            }
        });
        synchronized (lock) {
            long deadline = System.currentTimeMillis() + 5000L;
            while (!done[0]) {
                long left = deadline - System.currentTimeMillis();
                if (left <= 0) {
                    return false;
                }
                try {
                    lock.wait(left);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return false;
                }
            }
        }
        return true;
    }

    private void handleStatus(HttpExchange exchange) {
        try {
            if (!tokenOk(exchange)) {
                respondJson(exchange, 401, "error", "bad token");
                return;
            }
            JsonObject st = statusCache;
            if (st == null || st.size() == 0) {
                st = buildStatus();
            }
            JsonObject out = new JsonObject();
            out.addProperty("ok", true);
            out.add("data", st);
            respond(exchange, 200, gson.toJson(out));
        } catch (Throwable t) {
            Log.error("处理 /api/status 出错", t);
            respondJson(exchange, 500, null, null);
        }
    }

    private void handlePing(HttpExchange exchange) {
        respondJson(exchange, 200, "mod", "xiaoya_link");
    }

    // ---------------------------------------------------------------- Tick 采集

    /** 服务端每 tick 调一次 */
    public void onTick() {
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
        tpsWindowTicks++;
        if (tickCounter % 20L == 0L) {
            try {
                statusCache = buildStatus();
            } catch (Throwable t) {
                Log.debug("状态采集异常：" + t, null);
            }
        }
    }

    // ---------------------------------------------------------------- 状态快照

    private JsonObject buildStatus() {
        JsonObject s = new JsonObject();
        if (!platform.serverRunning()) {
            s.addProperty("online", false);
            return s;
        }
        s.addProperty("online", true);
        s.addProperty("mc_version", platform.mcVersion());
        s.addProperty("loader", platform.loaderName());
        s.addProperty("server_name", cfg.serverName);

        JsonArray players = new JsonArray();
        int count = 0;
        try {
            List<Platform.PlayerRef> list = platform.players();
            if (list != null) {
                for (Platform.PlayerRef p : list) {
                    players.add(p.name);
                    count++;
                }
            }
            s.addProperty("max_players", platform.maxPlayers());
        } catch (Throwable ignored) {
        }
        s.add("players", players);
        s.addProperty("player_count", count);

        double mspt = averageMspt();
        double tps = tpsCounter > 0 ? tpsCounter : (mspt > 0 ? Math.min(20.0, 1000.0 / mspt) : 20.0);
        s.addProperty("mspt", round2(mspt));
        s.addProperty("tps", round2(tps));

        double cpu = -1.0;
        long sysTotal = 0L;
        long sysFree = 0L;
        try {
            java.lang.management.OperatingSystemMXBean bean = ManagementFactory.getOperatingSystemMXBean();
            if (bean instanceof com.sun.management.OperatingSystemMXBean) {
                com.sun.management.OperatingSystemMXBean sun = (com.sun.management.OperatingSystemMXBean) bean;
                // Java 8 ~ 21 都有的老名字（getCpuLoad 是 14+ 才有的，1.16.5 跑在 Java 8 上）
                cpu = sun.getSystemCpuLoad();
                sysTotal = sun.getTotalPhysicalMemorySize();
                sysFree = sun.getFreePhysicalMemorySize();
            }
        } catch (Throwable ignored) {
        }

        Runtime rt = Runtime.getRuntime();
        long used = rt.totalMemory() - rt.freeMemory();
        s.addProperty("proc_cpu", round2(procCpuPercent));
        s.addProperty("proc_mem_mb", procMemMb);
        s.addProperty("proc_threads", procThreads);
        s.addProperty("cores", rt.availableProcessors());
        s.addProperty("jvm_heap_used", round2(used / MB));
        s.addProperty("jvm_heap_max", round2(rt.maxMemory() / MB));
        s.addProperty("jvm_heap_committed", round2(rt.totalMemory() / MB));
        s.addProperty("mem_used", round2(used / MB));
        s.addProperty("mem_max", round2(rt.maxMemory() / MB));
        s.addProperty("process_cpu", round2(procCpuPercent < 0 ? -1 : procCpuPercent / Math.max(1, rt.availableProcessors())));
        s.addProperty("cpu", round2(cpu));
        s.addProperty("sys_total", round2(sysTotal / MB));
        s.addProperty("sys_used", round2((sysTotal - sysFree) / MB));
        s.addProperty("uptime", (System.currentTimeMillis() - startTimeMs) / 1000L);

        try {
            long gametime = platform.gameTime();
            if (gametime >= 0) {
                s.addProperty("game_days", (int) (gametime / 24000L));
                s.addProperty("game_time", gametime);
            }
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

    private void sampleTickRate() {
        long ticks = tpsWindowTicks;
        tpsWindowTicks = 0L;
        if (!platform.serverRunning()) {
            tpsCounter = -1.0;
            return;
        }
        tpsCounter = Math.max(0.0, Math.min(20.0, (double) ticks));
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
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) {
                bos.write(buf, 0, n);
            }
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private void respondJson(HttpExchange exchange, int code, String key, String value) {
        JsonObject out = new JsonObject();
        out.addProperty("ok", code < 400);
        if (key != null) {
            out.addProperty(key, value);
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

    private static String safeGet(JsonObject obj, String key) {
        try {
            return obj.has(key) && !obj.get(key).isJsonNull() ? obj.get(key).getAsString() : "";
        } catch (Exception e) {
            return "";
        }
    }

    private static String str(JsonObject obj, String key) {
        return safeGet(obj, key);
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
