package com.xiaoya.link.core;

import com.google.gson.JsonObject;
import com.sun.net.httpserver.HttpExchange;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.RandomAccessFile;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 后台地图：直接读服务端 world/region 里的区块，按地表方块取色画成一张俯视图 PNG。
 *
 *   GET /api/map              扫描进度 + 地图信息
 *   GET /api/map/image        地图 PNG（没扫完就 404）
 *   GET /api/map/scan         ?rebuild=1 重新扫描
 *
 * 一次扫描后缓存成 config/xiaoya_link_map.png，重启服务端不用重扫。
 */
public final class MapApi {

    private static final int MAX_SIDE = 4096;

    private final Platform platform;

    private volatile String status = "idle";
    private volatile int progress = 0;
    private volatile int chunksTotal = 0;
    private volatile int chunksDone = 0;
    private volatile String error = "";
    private volatile int x0 = 0;
    private volatile int z0 = 0;
    private volatile int step = 4;
    private volatile int width = 0;
    private volatile int height = 0;
    private volatile int pxPerChunk = 4;
    private volatile long generatedAt = 0L;
    private volatile byte[] pngBytes;
    private volatile File pngFile;

    private final Map<String, Integer> colorCache = new ConcurrentHashMap<String, Integer>();

    public MapApi(Platform platform) {
        this.platform = platform;
    }

    // ---------------------------------------------------------------- HTTP

    public void handle(HttpExchange exchange) {
        try {
            String path = exchange.getRequestURI().getPath();
            String query = exchange.getRequestURI().getQuery();
            if (path.endsWith("/image")) {
                serveImage(exchange);
                return;
            }
            if (path.endsWith("/scan")) {
                boolean rebuild = query != null && (query.contains("rebuild=1") || query.contains("rebuild=true"));
                String msg = startScan(rebuild);
                JsonObject o = info();
                o.addProperty("message", msg);
                respond(exchange, 200, o.toString());
                return;
            }
            respond(exchange, 200, info().toString());
        } catch (Throwable t) {
            Log.debug("地图接口异常：" + t, null);
            try {
                respond(exchange, 500, "{\"ok\":false}");
            } catch (Exception ignored) {
            }
        }
    }

    private void serveImage(HttpExchange exchange) {
        byte[] bytes = pngBytes;
        if (bytes == null) {
            File f = mapFile();
            if (f != null && f.isFile()) {
                try {
                    bytes = Files.readAllBytes(f.toPath());
                    pngBytes = bytes;
                } catch (Exception ignored) {
                }
            }
        }
        if (bytes == null) {
            try {
                exchange.sendResponseHeaders(404, -1);
            } catch (Exception ignored) {
            }
            return;
        }
        try {
            exchange.getResponseHeaders().set("Content-Type", "image/png");
            exchange.getResponseHeaders().set("Cache-Control", "public, max-age=30");
            exchange.sendResponseHeaders(200, bytes.length);
            OutputStream out = exchange.getResponseBody();
            try {
                out.write(bytes);
            } finally {
                out.close();
            }
        } catch (Exception ignored) {
        }
    }

    public JsonObject info() {
        JsonObject o = new JsonObject();
        o.addProperty("ok", true);
        o.addProperty("status", status);
        o.addProperty("progress", progress);
        o.addProperty("chunks_total", chunksTotal);
        o.addProperty("chunks_done", chunksDone);
        o.addProperty("x0", x0);
        o.addProperty("z0", z0);
        o.addProperty("step", step);
        o.addProperty("width", width);
        o.addProperty("height", height);
        o.addProperty("px_per_chunk", pxPerChunk);
        o.addProperty("generated_at", generatedAt);
        o.addProperty("has_image", pngBytes != null || (mapFile() != null && mapFile().isFile()));
        if (!error.isEmpty()) {
            o.addProperty("error", error);
        }
        return o;
    }

    private File mapFile() {
        if (pngFile != null) {
            return pngFile;
        }
        Path gameDir = Core.gameDir();
        if (gameDir == null) {
            return null;
        }
        File f = gameDir.resolve("config").resolve("xiaoya_link_map.png").toFile();
        pngFile = f;
        return f;
    }

    // ---------------------------------------------------------------- 扫描

    public synchronized String startScan(boolean rebuild) {
        if ("scanning".equals(status)) {
            return "正在扫描（" + progress + "%）";
        }
        if (!rebuild && (pngBytes != null || (mapFile() != null && mapFile().isFile()))) {
            status = "done";
            return "已有地图，可直接查看（要重扫加 rebuild=1）";
        }
        Path world = platform.worldDir();
        if (world == null && Core.gameDir() != null) {
            world = Core.gameDir().resolve("world");
        }
        if (world == null) {
            status = "error";
            error = "拿不到世界目录";
            return error;
        }
        File regionDir = world.resolve("region").toFile();
        if (!regionDir.isDirectory()) {
            status = "error";
            error = "没有找到 " + regionDir;
            return error;
        }
        final File dir = regionDir;
        status = "scanning";
        progress = 0;
        chunksDone = 0;
        chunksTotal = 0;
        error = "";
        pngBytes = null;
        generatedAt = 0L;
        Thread th = new Thread(new Runnable() {
            public void run() {
                try {
                    scan(dir);
                } catch (Throwable t) {
                    status = "error";
                    error = String.valueOf(t);
                    Log.warn("地图扫描失败：" + t);
                }
            }
        }, "xiaoya-link-map-scan");
        th.setDaemon(true);
        th.start();
        return "开始扫描 " + dir.getName();
    }

    private void scan(File regionDir) throws Exception {
        File[] files = regionDir.listFiles();
        List<File> regions = new ArrayList<File>();
        if (files != null) {
            for (File f : files) {
                if (f.getName().endsWith(".mca")) {
                    regions.add(f);
                }
            }
        }
        Collections.sort(regions, new Comparator<File>() {
            public int compare(File a, File b) {
                return a.getName().compareTo(b.getName());
            }
        });

        int minCx = Integer.MAX_VALUE, maxCx = Integer.MIN_VALUE;
        int minCz = Integer.MAX_VALUE, maxCz = Integer.MIN_VALUE;
        List<int[]> chunks = new ArrayList<int[]>(2048);
        List<File> chunkRegions = new ArrayList<File>(2048);
        for (File region : regions) {
            int[] coords = parseRegionName(region.getName());
            if (coords == null) {
                continue;
            }
            int baseCx = coords[0] * 32;
            int baseCz = coords[1] * 32;
            byte[] header = readHeader(region);
            if (header == null) {
                continue;
            }
            for (int i = 0; i < 1024; i++) {
                int v = ((header[i * 4] & 0xFF) << 24) | ((header[i * 4 + 1] & 0xFF) << 16)
                        | ((header[i * 4 + 2] & 0xFF) << 8) | (header[i * 4 + 3] & 0xFF);
                if ((v >>> 8) == 0) {
                    continue;
                }
                int cx = baseCx + (i % 32);
                int cz = baseCz + (i / 32);
                chunks.add(new int[]{cx, cz});
                chunkRegions.add(region);
                if (cx < minCx) minCx = cx;
                if (cx > maxCx) maxCx = cx;
                if (cz < minCz) minCz = cz;
                if (cz > maxCz) maxCz = cz;
            }
        }
        chunksTotal = chunks.size();
        if (chunksTotal == 0) {
            status = "error";
            error = "世界目录里还没有任何区块（还没人生成过地形？）";
            return;
        }

        int pcx = (maxCx - minCx + 1);
        int pcz = (maxCz - minCz + 1);
        int ppc = 4;
        while (ppc > 1 && (pcx * ppc > MAX_SIDE || pcz * ppc > MAX_SIDE)) {
            ppc /= 2;
        }
        pxPerChunk = ppc;
        step = 16 / ppc;
        width = pcx * ppc;
        height = pcz * ppc;
        x0 = minCx * 16;
        z0 = minCz * 16;

        BufferedImage img = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        int bg = 0xFF10141A;
        int[] buf = new int[width * height];
        java.util.Arrays.fill(buf, bg);
        img.setRGB(0, 0, width, height, buf, 0, width);

        int done = 0;
        for (int idx = 0; idx < chunks.size(); idx++) {
            int[] c = chunks.get(idx);
            File region = chunkRegions.get(idx);
            Map<String, Object> nbt = RegionReader.readChunk(region, c[0], c[1]);
            if (nbt != null) {
                drawChunk(img, nbt, c[0], c[1]);
            }
            done++;
            chunksDone = done;
            progress = (int) (done * 100L / Math.max(1, chunksTotal));
            if (done % 200 == 0) {
                Log.info("地图扫描 " + done + "/" + chunksTotal);
            }
        }

        File out = mapFile();
        if (out != null) {
            File parent = out.getParentFile();
            if (parent != null && !parent.exists()) {
                parent.mkdirs();
            }
            ImageIO.write(img, "png", out);
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            ImageIO.write(img, "png", bos);
            pngBytes = bos.toByteArray();
        }
        generatedAt = System.currentTimeMillis();
        status = "done";
        progress = 100;
        Log.info("地图完成：" + width + "x" + height + "（" + chunksTotal + " 个区块，1 px = " + step + " 格）");
    }

    private static byte[] readHeader(File region) {
        RandomAccessFile raf = null;
        try {
            raf = new RandomAccessFile(region, "r");
            byte[] header = new byte[4096];
            raf.readFully(header);
            return header;
        } catch (Throwable t) {
            return null;
        } finally {
            if (raf != null) {
                try {
                    raf.close();
                } catch (Exception ignored) {
                }
            }
        }
    }

    private static int[] parseRegionName(String name) {
        if (!name.startsWith("r.") || !name.endsWith(".mca")) {
            return null;
        }
        String[] parts = name.substring(2, name.length() - 4).split("\\.");
        if (parts.length < 2) {
            return null;
        }
        try {
            return new int[]{Integer.parseInt(parts[0]), Integer.parseInt(parts[1])};
        } catch (Exception e) {
            return null;
        }
    }

    // ---------------------------------------------------------------- 画一个区块

    private void drawChunk(BufferedImage img, Map<String, Object> chunk, int cx, int cz) {
        Map<String, Object> heightmaps = Nbt.compound(chunk.get("Heightmaps"));
        long[] motion = heightmaps == null ? null : Nbt.longs(heightmaps.get("MOTION_BLOCKING"));
        List<Object> sections = Nbt.list(chunk.get("sections"));
        if (sections == null) {
            return;
        }
        Map<Integer, Section> byY = new java.util.HashMap<Integer, Section>();
        for (Object o : sections) {
            Map<String, Object> sec = Nbt.compound(o);
            if (sec == null) {
                continue;
            }
            int sy = Nbt.intOf(sec.get("Y"), 0);
            Section s = Section.parse(sec);
            if (s != null) {
                byY.put(Integer.valueOf(sy), s);
            }
        }
        int ppc = pxPerChunk;
        int px0 = (cx - x0 / 16) * ppc;
        int pz0 = (cz - z0 / 16) * ppc;
        for (int i = 0; i < ppc; i++) {
            for (int j = 0; j < ppc; j++) {
                int lx = (int) ((i + 0.5) * 16.0 / ppc);
                int lz = (int) ((j + 0.5) * 16.0 / ppc);
                int lx2 = Math.min(15, Math.max(0, lx));
                int lz2 = Math.min(15, Math.max(0, lz));
                int y;
                if (motion != null && motion.length >= 37) {
                    y = Nbt.packedSpanning(motion, lz2 * 16 + lx2, 9) - 1;
                } else {
                    y = 64;
                }
                String block = blockAt(byY, lx2, y, lz2);
                if (block == null || block.endsWith("air")) {
                    continue;
                }
                int color = shade(colorOf(block), y);
                int px = px0 + i;
                int py = pz0 + j;
                if (px >= 0 && py >= 0 && px < img.getWidth() && py < img.getHeight()) {
                    img.setRGB(px, py, color);
                }
            }
        }
    }

    private String blockAt(Map<Integer, Section> byY, int lx, int y, int lz) {
        int sy = y >> 4;
        Section s = byY.get(Integer.valueOf(sy));
        if (s == null) {
            return null;
        }
        int localY = y & 15;
        return s.blockAt(lx, localY, lz);
    }

    private static int shade(int argb, int y) {
        double f = 0.72 + Math.max(-20, Math.min(80, y)) * 0.0045;
        if (f > 1.12) {
            f = 1.12;
        }
        int a = (argb >>> 24) & 0xFF;
        int r = (int) Math.min(255, ((argb >> 16) & 0xFF) * f);
        int g = (int) Math.min(255, ((argb >> 8) & 0xFF) * f);
        int b = (int) Math.min(255, (argb & 0xFF) * f);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    // ---------------------------------------------------------------- 取色

    private int colorOf(String blockId) {
        Integer cached = colorCache.get(blockId);
        if (cached != null) {
            return cached.intValue();
        }
        int color = resolveColor(blockId);
        colorCache.put(blockId, Integer.valueOf(color));
        return color;
    }

    private int resolveColor(String blockId) {
        String id = blockId.indexOf(':') > 0 ? blockId : "minecraft:" + blockId;
        String ns = id.substring(0, id.indexOf(':'));
        String path = id.substring(id.indexOf(':') + 1);
        String[] candidates = new String[]{
                "block/" + path,
                "block/" + path + "_top",
                "block/" + path + "_side",
                "item/" + path,
                "block/" + stripSuffix(path) + "_top"
        };
        IconApi icons = IconApi.get();
        for (String cand : candidates) {
            byte[] png = icons.pngPath(ns, cand);
            if (png == null) {
                continue;
            }
            int rgb = averageColor(png);
            if (rgb != 0) {
                return 0xFF000000 | rgb;
            }
        }
        int h = Math.abs(id.hashCode());
        int r = 70 + (h & 0x3F);
        int g = 80 + ((h >> 6) & 0x3F);
        int b = 60 + ((h >> 12) & 0x3F);
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    private static String stripSuffix(String path) {
        int i = path.lastIndexOf('_');
        return i > 0 ? path.substring(0, i) : path;
    }

    private static int averageColor(byte[] png) {
        try {
            BufferedImage im = ImageIO.read(new ByteArrayInputStream(png));
            if (im == null) {
                return 0;
            }
            long r = 0, g = 0, b = 0;
            long n = 0;
            int w = im.getWidth();
            int h = im.getHeight();
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    int argb = im.getRGB(x, y);
                    int a = (argb >>> 24) & 0xFF;
                    if (a < 32) {
                        continue;
                    }
                    r += (argb >> 16) & 0xFF;
                    g += (argb >> 8) & 0xFF;
                    b += argb & 0xFF;
                    n++;
                }
            }
            if (n == 0) {
                return 0;
            }
            return ((int) (r / n) << 16) | ((int) (g / n) << 8) | (int) (b / n);
        } catch (Throwable t) {
            return 0;
        }
    }

    /** 一个 section 的调色板 + 数据 */
    private static final class Section {
        String[] palette;
        long[] data;
        int bits;

        static Section parse(Map<String, Object> sec) {
            Map<String, Object> bs = Nbt.compound(sec.get("block_states"));
            if (bs == null) {
                return null;
            }
            List<Object> pal = Nbt.list(bs.get("palette"));
            if (pal == null || pal.isEmpty()) {
                return null;
            }
            Section s = new Section();
            s.palette = new String[pal.size()];
            for (int i = 0; i < pal.size(); i++) {
                Map<String, Object> e = Nbt.compound(pal.get(i));
                String name = e == null ? null : Nbt.string(e.get("Name"));
                s.palette[i] = name == null ? "minecraft:air" : name;
            }
            s.data = Nbt.longs(bs.get("data"));
            if (s.palette.length <= 1 || s.data == null) {
                s.bits = 0;
            } else {
                int bits = 4;
                while ((1 << bits) < s.palette.length) {
                    bits++;
                }
                s.bits = bits;
            }
            return s;
        }

        String blockAt(int lx, int ly, int lz) {
            if (palette.length == 0) {
                return null;
            }
            if (bits == 0 || data == null) {
                return palette[0];
            }
            int index = (ly * 16 + lz) * 16 + lx;
            int v = Nbt.packedValue(data, index, bits);
            if (v < 0 || v >= palette.length) {
                return palette[0];
            }
            return palette[v];
        }
    }

    static void respond(HttpExchange ex, int code, String body) throws java.io.IOException {
        byte[] data = body.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.getResponseHeaders().set("Cache-Control", "no-store");
        ex.sendResponseHeaders(code, data.length);
        java.io.OutputStream os = ex.getResponseBody();
        os.write(data);
        os.close();
    }
}
