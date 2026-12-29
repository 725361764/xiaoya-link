package com.xiaoya.link;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import net.neoforged.fml.ModList;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforgespi.locating.IModFile;
import net.neoforged.neoforgespi.locating.IModFileInfo;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 中文名称字典。
 *
 * 服务端运行时只有 en_us 语言表，直接取物品名会全是英文，所以在服务端自己拼一份 zh_cn：
 *   1. NeoForge 自带的 client-extra.jar（原版物品的中文）
 *   2. 所有 mod jar / 文件夹里的 assets/<ns>/lang/zh_cn.json
 *   3. resourcepacks 目录下的汉化资源包（zip 或文件夹），优先级最高
 */
final class LangDict {

    private static final Gson GSON = new Gson();
    private static volatile Map<String, String> CACHE;
    private static volatile int CACHE_KEYS;

    private LangDict() {
    }

    static Map<String, String> get() {
        Map<String, String> dict = CACHE;
        if (dict == null) {
            dict = build();
            CACHE = dict;
            CACHE_KEYS = dict.size();
        }
        return dict;
    }

    static int size() {
        get();
        return CACHE_KEYS;
    }

    static void invalidate() {
        CACHE = null;
    }

    private static Map<String, String> build() {
        Map<String, String> out = new HashMap<>(8192);
        Path gameDir = FMLPaths.GAMEDIR.get();

        // 1) 原版：libraries 里的 client-extra.jar
        try (Stream<Path> stream = Files.walk(gameDir.resolve("libraries").resolve("net").resolve("minecraft"))) {
            List<Path> jars = stream.filter(p -> p.getFileName().toString().endsWith(".jar")
                            && p.getFileName().toString().contains("extra"))
                    .collect(Collectors.toList());
            for (Path jar : jars) {
                readZip(jar, out);
            }
        } catch (Throwable ignored) {
        }

        // 2) 所有 mod 自带的 zh_cn
        try {
            for (IModFileInfo info : ModList.get().getModFiles()) {
                IModFile file = info.getFile();
                if (file == null) {
                    continue;
                }
                Path path = file.getFilePath();
                if (path == null) {
                    continue;
                }
                if (Files.isDirectory(path)) {
                    readDir(path, out);
                } else {
                    readZip(path, out);
                }
            }
        } catch (Throwable t) {
            XiaoyaLink.LOGGER.warn("[小雅互联] 读取 mod 语言文件出错：{}", t.toString());
        }

        // 3) resourcepacks 里的汉化包，优先级最高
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

        XiaoyaLink.LOGGER.info("[小雅互联] 中文词典词条数：{}", out.size());
        return out;
    }

    private static boolean isZhLang(String name) {
        return name.startsWith("assets/") && name.endsWith("/lang/zh_cn.json");
    }

    private static void readZip(Path zip, Map<String, String> out) {
        try (ZipFile zf = new ZipFile(zip.toFile())) {
            var entries = zf.entries();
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
        try (Stream<Path> stream = Files.walk(root)) {
            for (Path p : stream.collect(Collectors.toList())) {
                String rel = root.relativize(p).toString().replace('\\', '/');
                if (!isZhLang(rel)) {
                    continue;
                }
                try (InputStream in = Files.newInputStream(p)) {
                    readJson(in, out);
                }
            }
        } catch (Throwable ignored) {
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
