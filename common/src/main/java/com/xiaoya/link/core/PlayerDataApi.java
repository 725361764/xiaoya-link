package com.xiaoya.link.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 玩家数据接口：
 *   GET /api/players          在线玩家 + 坐标（给地图页实时标点）
 *   GET /api/playtime         累计游戏时长（读世界原生统计，精确到 tick）+ 本次在线时长
 *   GET /api/inventory?player=名字   背包（原版槽位 + Curios + 背包/容器里的东西）
 */
public final class PlayerDataApi {

    private static final double TICKS_PER_SECOND = 20.0;

    private final BridgeConfig cfg;
    private final Platform platform;

    private final Map<String, Long> playtimeCache = new ConcurrentHashMap<String, Long>();
    private volatile long playtimeCacheAt = 0L;

    public PlayerDataApi(BridgeConfig cfg, Platform platform) {
        this.cfg = cfg;
        this.platform = platform;
    }

    // ------------------------------------------------------------ /api/playtime

    public void handlePlaytime(HttpExchange ex) throws java.io.IOException {
        try {
            Map<String, Long> totals = playtimeTicks();
            Map<String, String> online = onlineNames();
            List<JsonObject> rows = new ArrayList<JsonObject>();
            for (Map.Entry<String, Long> e : totals.entrySet()) {
                String key = e.getKey();
                JsonObject o = new JsonObject();
                o.addProperty("name", displayName(key, online));
                long total = e.getValue().longValue();
                long session = 0L;
                if (online.containsKey(key)) {
                    long since = Core.onlineSince(key);
                    if (since > 0L) {
                        session = (System.currentTimeMillis() - since) / 1000L;
                    }
                }
                long seconds = Math.max(0L, Math.round(total / TICKS_PER_SECOND)) + session;
                o.addProperty("seconds", seconds);
                o.addProperty("hours", Math.round(seconds / 36.0) / 100.0);
                o.addProperty("online", online.containsKey(key));
                o.addProperty("session_seconds", session);
                rows.add(o);
            }
            for (Map.Entry<String, String> e : online.entrySet()) {
                boolean found = false;
                for (JsonObject o : rows) {
                    if (o.get("name").getAsString().equalsIgnoreCase(e.getValue())) {
                        found = true;
                        break;
                    }
                }
                if (!found) {
                    JsonObject o = new JsonObject();
                    long since = Core.onlineSince(e.getKey());
                    long session = since > 0L ? (System.currentTimeMillis() - since) / 1000L : 0L;
                    o.addProperty("name", e.getValue());
                    o.addProperty("seconds", session);
                    o.addProperty("hours", Math.round(session / 36.0) / 100.0);
                    o.addProperty("online", true);
                    o.addProperty("session_seconds", session);
                    rows.add(o);
                }
            }
            Collections.sort(rows, new Comparator<JsonObject>() {
                public int compare(JsonObject a, JsonObject b) {
                    return Long.compare(b.get("seconds").getAsLong(), a.get("seconds").getAsLong());
                }
            });
            JsonObject root = new JsonObject();
            root.addProperty("ok", true);
            root.addProperty("server", platform.loaderName() + " / " + platform.mcVersion());
            JsonArray arr = new JsonArray();
            for (JsonObject o : rows) {
                arr.add(o);
            }
            root.add("players", arr);
            root.addProperty("total", arr.size());
            send(ex, 200, root.toString());
        } catch (Throwable t) {
            Log.warn("读取时长失败：" + t);
            send(ex, 500, "{\"ok\":false,\"msg\":\"" + esc(String.valueOf(t)) + "\"}");
        }
    }

    private Map<String, Long> playtimeTicks() {
        long now = System.currentTimeMillis();
        if (now - playtimeCacheAt < 20000L && !playtimeCache.isEmpty()) {
            return playtimeCache;
        }
        Path world = platform.worldDir();
        if (world == null) {
            return playtimeCache;
        }
        Map<String, String> uuidToName = uuidToName(world);
        File statsDir = world.resolve("stats").toFile();
        Map<String, Long> out = new HashMap<String, Long>();
        File[] files = statsDir.listFiles();
        if (files != null) {
            for (File f : files) {
                String fn = f.getName();
                if (!fn.endsWith(".json")) {
                    continue;
                }
                String hex = fn.substring(0, fn.length() - 5).toLowerCase();
                String name = uuidToName.get(hex);
                if (name == null) {
                    continue;
                }
                long ticks = readPlayTicks(f);
                if (ticks > 0L) {
                    out.put(name.toLowerCase(), Long.valueOf(ticks));
                }
            }
        }
        if (!out.isEmpty()) {
            playtimeCache.clear();
            playtimeCache.putAll(out);
            playtimeCacheAt = now;
        }
        return playtimeCache;
    }

    private long readPlayTicks(File f) {
        InputStream in = null;
        try {
            in = new FileInputStream(f);
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] b = new byte[8192];
            int n;
            while ((n = in.read(b)) > 0) {
                buf.write(b, 0, n);
            }
            JsonObject o = JsonParser.parseString(new String(buf.toByteArray(), StandardCharsets.UTF_8)).getAsJsonObject();
            if (o.has("stats") && o.get("stats").isJsonObject()) {
                JsonObject st = o.getAsJsonObject("stats");
                if (st.has("minecraft:play_time")) {
                    return st.get("minecraft:play_time").getAsLong();
                }
                if (st.has("stat.playOneMinute")) {
                    return st.get("stat.playOneMinute").getAsLong() * 20L;
                }
            }
        } catch (Throwable ignored) {
        } finally {
            close(in);
        }
        return 0L;
    }

    private Map<String, String> uuidToName(Path world) {
        Map<String, String> map = new HashMap<String, String>();
        Path cache = world.resolve("usercache.json");
        if (!cache.toFile().isFile()) {
            Path alt = Core.gameDir() == null ? null : Core.gameDir().resolve("usercache.json");
            if (alt != null) {
                cache = alt;
            }
        }
        InputStream in = null;
        try {
            in = new FileInputStream(cache.toFile());
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] b = new byte[8192];
            int n;
            while ((n = in.read(b)) > 0) {
                buf.write(b, 0, n);
            }
            JsonArray arr = JsonParser.parseString(new String(buf.toByteArray(), StandardCharsets.UTF_8)).getAsJsonArray();
            for (int i = 0; i < arr.size(); i++) {
                JsonObject o = arr.get(i).getAsJsonObject();
                String name = o.has("name") ? o.get("name").getAsString() : "";
                String uuid = o.has("uuid") ? o.get("uuid").getAsString() : "";
                if (!name.isEmpty() && !uuid.isEmpty()) {
                    map.put(uuid.replace("-", "").toLowerCase(), name);
                }
            }
        } catch (Throwable ignored) {
        } finally {
            close(in);
        }
        return map;
    }

    private Map<String, String> onlineNames() {
        Map<String, String> out = new LinkedHashMap<String, String>();
        List<Platform.PlayerRef> list = onlinePlayers();
        for (Platform.PlayerRef p : list) {
            out.put(p.name.toLowerCase(), p.name);
        }
        return out;
    }

    private List<Platform.PlayerRef> onlinePlayers() {
        List<Platform.PlayerRef> list = MainThread.call(platform, new java.util.concurrent.Callable<List<Platform.PlayerRef>>() {
            public List<Platform.PlayerRef> call() {
                return platform.players();
            }
        });
        return list == null ? new ArrayList<Platform.PlayerRef>() : list;
    }

    private String displayName(String lower, Map<String, String> online) {
        String n = online.get(lower);
        return n == null ? lower : n;
    }

    // ------------------------------------------------------------ /api/players

    public void handlePlayers(HttpExchange ex) throws java.io.IOException {
        try {
            JsonObject root = new JsonObject();
            root.addProperty("ok", true);
            JsonArray arr = new JsonArray();
            List<Platform.PlayerRef> list = onlinePlayers();
            for (Platform.PlayerRef p : list) {
                JsonObject o = new JsonObject();
                o.addProperty("name", p.name);
                o.addProperty("uuid", p.uuid == null ? "" : p.uuid);
                o.addProperty("dim", p.dim == null ? "" : p.dim);
                o.addProperty("x", p.x);
                o.addProperty("y", p.y);
                o.addProperty("z", p.z);
                o.addProperty("yaw", p.yaw);
                long since = Core.onlineSince(p.name);
                o.addProperty("online_seconds", since > 0L ? (System.currentTimeMillis() - since) / 1000L : 0L);
                arr.add(o);
            }
            root.add("players", arr);
            root.addProperty("count", arr.size());
            send(ex, 200, root.toString());
        } catch (Throwable t) {
            Log.warn("读取在线玩家失败：" + t);
            send(ex, 500, "{\"ok\":false,\"msg\":\"" + esc(String.valueOf(t)) + "\"}");
        }
    }

    // ------------------------------------------------------------ /api/inventory

    public void handleInventory(HttpExchange ex) throws java.io.IOException {
        Map<String, String> q = query(ex);
        String player = q.get("player");
        if (player == null || player.trim().isEmpty()) {
            send(ex, 400, "{\"ok\":false,\"msg\":\"缺少 player 参数\"}");
            return;
        }
        player = player.trim();
        boolean forceOffline = "1".equals(q.get("offline"));
        try {
            final String who = player;
            if (!forceOffline) {
                boolean isOnline = false;
                List<Platform.PlayerRef> list = onlinePlayers();
                for (Platform.PlayerRef p : list) {
                    if (p.name.equalsIgnoreCase(who)) {
                        isOnline = true;
                        break;
                    }
                }
                if (isOnline) {
                    List<Platform.SlotRef> slots = MainThread.call(platform, new java.util.concurrent.Callable<List<Platform.SlotRef>>() {
                        public List<Platform.SlotRef> call() {
                            return platform.inventory(who);
                        }
                    }, 5000L);
                    if (slots != null) {
                        send(ex, 200, buildInventory(who, slots, "online", ""));
                        return;
                    }
                    send(ex, 200, "{\"ok\":false,\"reason\":\"busy\",\"msg\":\"服务器主线程忙，稍后重试\"}");
                    return;
                }
            }
            String r = readSaveInventory(who);
            if (r == null) {
                send(ex, 200, "{\"ok\":false,\"reason\":\"no_save\",\"msg\":\"没有找到该玩家的存档\"}");
                return;
            }
            send(ex, 200, r);
        } catch (Throwable t) {
            Log.warn("读取背包失败：" + t);
            send(ex, 500, "{\"ok\":false,\"msg\":\"" + esc(String.valueOf(t)) + "\"}");
        }
    }

    private String buildInventory(String player, List<Platform.SlotRef> slots, String source, String note) {
        JsonObject root = new JsonObject();
        root.addProperty("ok", true);
        root.addProperty("player", player);
        root.addProperty("source", source);
        if (note != null && !note.isEmpty()) {
            root.addProperty("note", note);
        }
        JsonArray groups = new JsonArray();
        Map<String, JsonObject> byGroup = new LinkedHashMap<String, JsonObject>();
        int total = 0;
        for (Platform.SlotRef s : slots) {
            if (s == null) {
                continue;
            }
            String g = s.group == null || s.group.isEmpty() ? "main" : s.group;
            JsonObject gObj = byGroup.get(g);
            if (gObj == null) {
                gObj = new JsonObject();
                gObj.addProperty("group", g);
                gObj.addProperty("label", groupLabel(g));
                JsonArray items = new JsonArray();
                gObj.add("items", items);
                byGroup.put(g, gObj);
                groups.add(gObj);
            }
            if (s.stack == null || s.stack.count <= 0) {
                continue;
            }
            JsonObject it = stackJson(s.stack, s.index, s.label);
            gObj.getAsJsonArray("items").add(it);
            total++;
        }
        JsonObject rootObj = new JsonObject();
        rootObj.add("groups", groups);
        rootObj.addProperty("total", total);
        root.add("inventory", rootObj);
        return root.toString();
    }

    private JsonObject stackJson(Platform.StackRef st, int index, String label) {
        JsonObject o = new JsonObject();
        o.addProperty("id", st.id);
        o.addProperty("count", st.count);
        o.addProperty("desc", st.desc);
        o.addProperty("desc_id", st.descId);
        o.addProperty("index", index);
        if (label != null && !label.isEmpty()) {
            o.addProperty("label", label);
        }
        if (st.damage > 0 || st.maxDamage > 0) {
            o.addProperty("damage", st.damage);
            o.addProperty("max_damage", st.maxDamage);
        }
        if (st.enchants != null && !st.enchants.isEmpty()) {
            JsonArray ea = new JsonArray();
            for (String e : st.enchants) {
                ea.add(e);
            }
            o.add("enchants", ea);
        }
        if (st.contents != null && !st.contents.isEmpty()) {
            JsonArray ca = new JsonArray();
            int sum = 0;
            for (Platform.StackRef c : st.contents) {
                ca.add(stackJson(c, 0, ""));
                sum += c.count;
            }
            o.add("contents", ca);
            o.addProperty("contents_count", st.contents.size());
            o.addProperty("contents_total", sum);
        }
        return o;
    }

    private String groupLabel(String g) {
        if ("hotbar".equals(g)) {
            return "快捷栏";
        }
        if ("main".equals(g)) {
            return "背包";
        }
        if ("armor".equals(g)) {
            return "护甲";
        }
        if ("offhand".equals(g)) {
            return "副手";
        }
        if ("curios".equals(g)) {
            return "饰品";
        }
        if ("enderc".equals(g)) {
            return "末影箱";
        }
        if (g.startsWith("bag:")) {
            return "精妙背包 " + g.substring(4);
        }
        return g;
    }

    /** 离线读存档，返回 JSON 或 null（没有存档） */
    private String readSaveInventory(String player) {
        Path world = platform.worldDir();
        if (world == null) {
            return null;
        }
        Map<String, String> uuidToName = uuidToName(world);
        String target = null;
        String targetUuid = null;
        for (Map.Entry<String, String> e : uuidToName.entrySet()) {
            if (e.getValue().equalsIgnoreCase(player)) {
                target = e.getValue();
                targetUuid = e.getKey();
                break;
            }
        }
        File dir = world.resolve("playerdata").toFile();
        File file = null;
        if (targetUuid != null) {
            File f = new File(dir, targetUuid + ".dat");
            if (f.isFile()) {
                file = f;
            }
        }
        if (file == null) {
            return null;
        }
        Map<String, Object> nbt = readDatFile(file);
        if (nbt == null) {
            return null;
        }
        Object invObj = nbt.get("Inventory");
        if (!(invObj instanceof List)) {
            return buildInventory(target == null ? player : target, new ArrayList<Platform.SlotRef>(), "save", "存档里没有背包数据");
        }
        List<?> list = (List<?>) invObj;
        List<Platform.SlotRef> slots = new ArrayList<Platform.SlotRef>();
        for (Object o : list) {
            if (!(o instanceof Map)) {
                continue;
            }
            Map<?, ?> m = (Map<?, ?>) o;
            Object slotObj = m.get("Slot");
            int slot = slotObj instanceof Number ? ((Number) slotObj).intValue() : 0;
            Platform.StackRef st = stackFromNbt(m, new HashMap<String, String>());
            if (st == null) {
                continue;
            }
            Platform.SlotRef sr = new Platform.SlotRef();
            sr.index = slot;
            if (slot >= 0 && slot <= 8) {
                sr.group = "hotbar";
                sr.label = "快捷栏 " + (slot + 1);
            } else if (slot >= 9 && slot <= 35) {
                sr.group = "main";
                sr.label = "背包 " + (slot - 8);
            } else if (slot >= 100 && slot <= 103) {
                sr.group = "armor";
                sr.label = "护甲 " + (slot - 99);
            } else if (slot == -106) {
                sr.group = "offhand";
                sr.label = "副手";
            } else {
                sr.group = "main";
                sr.label = "槽位 " + slot;
            }
            sr.stack = st;
            slots.add(sr);
        }
        return buildInventory(target == null ? player : target, slots, "save", "");
    }

    /** 读 gzip NBT（玩家存档） */
    @SuppressWarnings("unchecked")
    private Map<String, Object> readDatFile(File f) {
        InputStream in = null;
        try {
            in = new FileInputStream(f);
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] b = new byte[8192];
            int n;
            while ((n = in.read(b)) > 0) {
                buf.write(b, 0, n);
            }
            return Nbt.readCompressed(buf.toByteArray());
        } catch (Throwable t) {
            Log.warn("读取存档失败 " + f.getName() + "：" + t);
            return null;
        } finally {
            close(in);
        }
    }

    @SuppressWarnings("unchecked")
    private Platform.StackRef stackFromNbt(Map<?, ?> m, Map<String, String> langMap) {
        Object idObj = m.get("id");
        if (!(idObj instanceof String)) {
            return null;
        }
        Platform.StackRef st = new Platform.StackRef();
        st.id = (String) idObj;
        Object cnt = m.get("count");
        if (cnt == null) {
            cnt = m.get("Count");
        }
        st.count = cnt instanceof Number ? ((Number) cnt).intValue() : 1;
        if (st.count <= 0) {
            return null;
        }
        st.desc = st.id;
        st.descId = st.id;
        Object dmg = m.get("Damage");
        if (dmg instanceof Number) {
            st.damage = ((Number) dmg).intValue();
        }
        Object comps = m.get("components");
        if (comps instanceof Map) {
            Map<String, Object> cm = (Map<String, Object>) comps;
            Object dn = cm.get("minecraft:custom_name");
            if (dn instanceof String) {
                st.desc = (String) dn;
            }
            Object mx = cm.get("minecraft:max_damage");
            if (mx instanceof Number) {
                st.maxDamage = ((Number) mx).intValue();
            }
            Object cont = cm.get("minecraft:container");
            if (cont instanceof List) {
                st.contents = contentsFromNbt((List<?>) cont);
            }
            Object beData = cm.get("minecraft:block_entity_data");
            if (beData instanceof Map) {
                Object items = ((Map<?, ?>) beData).get("Items");
                if (items instanceof List) {
                    st.contents = contentsFromNbt((List<?>) items);
                }
            }
        }
        Object tag = m.get("tag");
        if (tag instanceof Map) {
            Object items = ((Map<?, ?>) tag).get("Items");
            if (items instanceof List) {
                st.contents = contentsFromNbt((List<?>) items);
            }
            Object display = ((Map<?, ?>) tag).get("display");
            if (display instanceof Map && st.desc.equals(st.id)) {
                Object nm = ((Map<?, ?>) display).get("Name");
                if (nm instanceof String) {
                    st.desc = (String) nm;
                }
            }
            Object ench = ((Map<?, ?>) tag).get("Enchantments");
            if (ench instanceof List) {
                List<String> es = new ArrayList<String>();
                for (Object e : (List<?>) ench) {
                    if (e instanceof Map) {
                        Object id = ((Map<?, ?>) e).get("id");
                        Object lv = ((Map<?, ?>) e).get("lvl");
                        if (id instanceof String) {
                            es.add(id + " " + (lv instanceof Number ? ((Number) lv).intValue() : 1));
                        }
                    }
                }
                st.enchants = es;
            }
        }
        return st;
    }

    @SuppressWarnings("unchecked")
    private List<Platform.StackRef> contentsFromNbt(List<?> list) {
        List<Platform.StackRef> out = new ArrayList<Platform.StackRef>();
        for (Object o : list) {
            if (!(o instanceof Map)) {
                continue;
            }
            Map<?, ?> m = (Map<?, ?>) o;
            Object item = m.get("item");
            Map<?, ?> src = m;
            if (item instanceof Map) {
                src = (Map<?, ?>) item;
            }
            Platform.StackRef st = stackFromNbt(src, new HashMap<String, String>());
            if (st != null) {
                out.add(st);
            }
        }
        return out;
    }

    // ------------------------------------------------------------ 工具

    private Map<String, String> query(HttpExchange ex) {
        Map<String, String> out = new HashMap<String, String>();
        String q = ex.getRequestURI().getRawQuery();
        if (q == null || q.isEmpty()) {
            return out;
        }
        for (String part : q.split("&")) {
            int i = part.indexOf('=');
            if (i <= 0) {
                continue;
            }
            try {
                String k = java.net.URLDecoder.decode(part.substring(0, i), "UTF-8");
                String v = java.net.URLDecoder.decode(part.substring(i + 1), "UTF-8");
                out.put(k, v);
            } catch (Throwable ignored) {
            }
        }
        return out;
    }

    private void send(HttpExchange ex, int code, String body) throws java.io.IOException {
        byte[] data = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.getResponseHeaders().set("Cache-Control", "no-store");
        ex.sendResponseHeaders(code, data.length);
        OutputStream os = ex.getResponseBody();
        os.write(data);
        os.close();
    }

    private static String esc(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static void close(InputStream in) {
        if (in != null) {
            try {
                in.close();
            } catch (Throwable ignored) {
            }
        }
    }
}
