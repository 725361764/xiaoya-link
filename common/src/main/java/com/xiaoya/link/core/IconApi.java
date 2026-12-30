package com.xiaoya.link.core;

import com.sun.net.httpserver.HttpExchange;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 物品图标接口：直接从 mods 里的 jar 取纹理 png（服务端没有贴图，但 jar 里都是原图）。
 *
 *   GET /api/icon?id=minecraft:stone            -> 原始 png
 *   GET /api/icon?id=tfc:food/bread&kind=item    -> 指定优先层
 *
 * 找不到就 404，前端会退化成颜色块 + 首字母。
 */
public final class IconApi {

    private static final IconApi INSTANCE = new IconApi();

    public static IconApi get() {
        return INSTANCE;
    }

    private IconApi() {
    }

    /** key = "ns:path"（path 不含 textures/ 和 .png）-> [jar 绝对路径, 条目名] */
    private volatile Map<String, String[]> index;
    private final Map<String, ZipFile> openJars = new ConcurrentHashMap<String, ZipFile>();

    // ---------------------------------------------------------------- 索引

    public Map<String, String[]> index() {
        Map<String, String[]> idx = index;
        if (idx != null) {
            return idx;
        }
        synchronized (this) {
            if (index != null) {
                return index;
            }
            Map<String, String[]> built = new HashMap<String, String[]>(1 << 15);
            for (Path jar : Core.modPaths()) {
                try {
                    ZipFile zf = zip(jar);
                    if (zf == null) {
                        continue;
                    }
                    String jarPath = jar.toAbsolutePath().toString();
                    java.util.Enumeration<? extends ZipEntry> en = zf.entries();
                    while (en.hasMoreElements()) {
                        ZipEntry e = en.nextElement();
                        String n = e.getName();
                        if (!n.startsWith("assets/") || !n.endsWith(".png")) {
                            continue;
                        }
                        int tex = n.indexOf("/textures/");
                        if (tex <= 0) {
                            continue;
                        }
                        String ns = n.substring("assets/".length(), tex);
                        if (ns.indexOf('/') >= 0) {
                            continue;
                        }
                        String rest = n.substring(tex + "/textures/".length(), n.length() - 4);
                        if (rest.isEmpty()) {
                            continue;
                        }
                        String key = ns + ":" + rest;
                        if (!built.containsKey(key)) {
                            built.put(key, new String[]{jarPath, n});
                        }
                    }
                } catch (Throwable t) {
                    Log.debug("扫描 " + jar + " 纹理失败：" + t, null);
                }
            }
            index = built;
            Log.info("图标索引就绪：" + built.size() + " 张纹理（来自 " + Core.modPaths().size() + " 个 jar）");
            return built;
        }
    }

    public void invalidate() {
        index = null;
    }

    private ZipFile zip(Path jar) {
        String key = jar.toAbsolutePath().toString();
        ZipFile zf = openJars.get(key);
        if (zf != null) {
            return zf;
        }
        try {
            zf = new ZipFile(jar.toFile());
            openJars.put(key, zf);
        } catch (Throwable t) {
            return null;
        }
        return zf;
    }

    // ---------------------------------------------------------------- 取图

    /** 取某张纹理的 png 字节；没有返回 null */
    public byte[] png(String id) {
        byte[] b = png(id, "item");
        if (b == null) {
            b = png(id, "block");
        }
        return b;
    }

    public byte[] png(String id, String kind) {
        if (id == null || id.isEmpty()) {
            return null;
        }
        String key = id.indexOf(':') > 0 ? id : "minecraft:" + id;
        String path = key.substring(key.indexOf(':') + 1);
        return pngPath(key.substring(0, key.indexOf(':')), kind + "/" + path);
    }

    /** 取 assets/&lt;ns&gt;/textures/&lt;rest&gt;.png */
    public byte[] pngPath(String ns, String rest) {
        if (ns == null || rest == null || rest.isEmpty()) {
            return null;
        }
        Map<String, String[]> idx = index();
        String[] hit = idx.get(ns + ":" + rest);
        if (hit == null && !ns.equals("minecraft")) {
            hit = idx.get("minecraft:" + rest);
        }
        if (hit == null) {
            return null;
        }
        ZipFile zf = openJars.get(hit[0]);
        if (zf == null) {
            zf = zip(java.nio.file.Paths.get(hit[0]));
        }
        if (zf == null) {
            return null;
        }
        InputStream in = null;
        try {
            ZipEntry e = zf.getEntry(hit[1]);
            if (e == null) {
                return null;
            }
            in = zf.getInputStream(e);
            ByteArrayOutputStream bos = new ByteArrayOutputStream(Math.max(1024, (int) e.getSize()));
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                bos.write(buf, 0, n);
            }
            return bos.toByteArray();
        } catch (Throwable t) {
            return null;
        } finally {
            try {
                if (in != null) {
                    in.close();
                }
            } catch (Exception ignored) {
            }
        }
    }

    // ---------------------------------------------------------------- HTTP

    public void handle(HttpExchange exchange) {
        try {
            String q = exchange.getRequestURI().getQuery();
            String id = param(q, "id");
            String kind = param(q, "kind");
            if (id == null || id.isEmpty()) {
                exchange.sendResponseHeaders(400, -1);
                return;
            }
            byte[] png;
            if ("block".equals(kind)) {
                String key = id.indexOf(':') > 0 ? id : "minecraft:" + id;
                png = pngPath(key.substring(0, key.indexOf(':')), "block/" + key.substring(key.indexOf(':') + 1));
            } else {
                png = png(id);
            }
            if (png == null) {
                exchange.sendResponseHeaders(404, -1);
                return;
            }
            exchange.getResponseHeaders().set("Content-Type", "image/png");
            exchange.getResponseHeaders().set("Cache-Control", "public, max-age=86400");
            exchange.sendResponseHeaders(200, png.length);
            OutputStream out = exchange.getResponseBody();
            try {
                out.write(png);
            } finally {
                out.close();
            }
        } catch (Throwable t) {
            try {
                exchange.sendResponseHeaders(500, -1);
            } catch (Exception ignored) {
            }
        }
    }

    static String param(String query, String name) {
        if (query == null) {
            return null;
        }
        String needle = name + "=";
        int i = query.indexOf(needle);
        if (i < 0) {
            return null;
        }
        String v = query.substring(i + needle.length());
        int amp = v.indexOf('&');
        if (amp >= 0) {
            v = v.substring(0, amp);
        }
        try {
            return java.net.URLDecoder.decode(v, "UTF-8");
        } catch (Exception e) {
            return v;
        }
    }
}
