package com.xiaoya.link.core;

import com.google.gson.Gson;
import com.google.gson.JsonObject;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 中文名称字典（服务端运行时只有 en_us，所以自己拼一份 zh_cn）：
 *   1. libraries 里的 client-extra.jar（原版中文）
 *   2. 所有 mod jar / 文件夹里的 assets/<ns>/lang/zh_cn.json
 *   3. resourcepacks 里的汉化资源包，优先级最高
 */
public final class LangDict {

    private static final Gson GSON = new Gson();
    private static volatile Map<String, String> CACHE;

    private LangDict() {
    }

    public static Map<String, String> get(Path gameDir, List<Path> modPaths) {
        Map<String, String> dict = CACHE;
        if (dict == null) {
            dict = build(gameDir, modPaths);
            CACHE = dict;
        }
        return dict;
    }

    public static void invalidate() {
        CACHE = null;
    }

    private static Map<String, String> build(Path gameDir, List<Path> modPaths) {
        Map<String, String> out = new HashMap<String, String>(8192);

        if (gameDir != null) {
            try (Stream<Path> stream = Files.walk(gameDir.resolve("libraries").resolve("net").resolve("minecraft"))) {
                List<Path> jars = stream.filter(new java.util.function.Predicate<Path>() {
                            public boolean test(Path p) {
                                String n = p.getFileName().toString();
                                return n.endsWith(".jar") && n.contains("extra");
                            }
                        })
                        .collect(Collectors.toList());
                for (Path jar : jars) {
                    readZip(jar, out);
                }
            } catch (Throwable ignored) {
            }
        }

        if (modPaths != null) {
            for (Path path : modPaths) {
                try {
                    if (path == null || !Files.exists(path)) {
                        continue;
                    }
                    if (Files.isDirectory(path)) {
                        readDir(path, out);
                    } else {
                        readZip(path, out);
                    }
                } catch (Throwable ignored) {
                }
            }
        }

        if (gameDir != null) {
            try (Stream<Path> stream = Files.list(gameDir.resolve("resourcepacks"))) {
                for (Path p : stream.collect(Collectors.toList())) {
                    if (Files.isDirectory(p)) {
                        readDir(p, out);
                    } else if (p.getFileName().toString().endsWith(".zip")) {
                        readZip(p, out);
                    }
                }
            } catch (Throwable ignored) {
            }
        }

        Log.info("中文词典词条数：" + out.size());
        return out;
    }

    private static boolean isZhLang(String name) {
        return name.startsWith("assets/") && name.endsWith("/lang/zh_cn.json");
    }

    private static void readZip(Path zip, Map<String, String> out) {
        try (ZipFile zf = new ZipFile(zip.toFile())) {
            java.util.Enumeration<? extends ZipEntry> entries = zf.entries();
            while (entries.hasMoreElements()) {
                ZipEntry e = entries.nextElement();
                if (e.isDirectory() || !isZhLang(e.getName())) {
                    continue;
                }
                try (InputStream in = zf.getInputStream(e)) {
                    readJson(in, out);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static void readDir(Path root, Map<String, String> out) {
        List<Path> files = new ArrayList<Path>();
        try (Stream<Path> stream = Files.walk(root)) {
            files.addAll(stream.collect(Collectors.toList()));
        } catch (Throwable ignored) {
            return;
        }
        for (Path p : files) {
            String rel = root.relativize(p).toString().replace('\\', '/');
            if (!isZhLang(rel)) {
                continue;
            }
            try (InputStream in = Files.newInputStream(p)) {
                readJson(in, out);
            } catch (Throwable ignored) {
            }
        }
    }

    private static void readJson(InputStream in, Map<String, String> out) {
        try (Reader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
            JsonObject obj = GSON.fromJson(reader, JsonObject.class);
            if (obj == null) {
                return;
            }
            for (String key : obj.keySet()) {
                try {
                    if (obj.get(key) != null && obj.get(key).isJsonPrimitive()) {
                        out.put(key, obj.get(key).getAsString());
                    }
                } catch (Throwable ignored) {
                }
            }
        } catch (IOException | RuntimeException ignored) {
        }
    }
}
