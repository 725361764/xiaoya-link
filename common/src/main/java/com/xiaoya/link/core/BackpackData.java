package com.xiaoya.link.core;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/**
 * 读「精妙背包（Sophisticated Backpacks）」里的东西。
 * 它不走物品 NBT，而是按背包 UUID 存在存档的 SavedData 里：
 *   &lt;world&gt;/data/backpackContents.dat（gzip NBT）
 * 所以这里直接读文件，不依赖那个 mod 的类，换版本也能用。
 */
public final class BackpackData {

    private BackpackData() {
    }

    /** 把某个背包 UUID 里的东西塞进 out；读不到就什么也不加 */
    public static void collect(Path worldDir, String uuid, List<Platform.StackRef> out) {
        if (worldDir == null || uuid == null || uuid.isEmpty() || out == null) {
            return;
        }
        File file = worldDir.resolve("data").resolve("backpackContents.dat").toFile();
        if (!file.isFile()) {
            return;
        }
        Map<String, Object> root = readGzip(file);
        if (root == null) {
            return;
        }
        Map<String, Object> data = Nbt.compound(root.get("data"));
        if (data == null) {
            data = root;
        }
        Object bag = null;
        String want = uuid.toLowerCase().replace("-", "");
        for (Map.Entry<String, Object> e : data.entrySet()) {
            String k = e.getKey() == null ? "" : e.getKey().toLowerCase().replace("-", "");
            if (k.equals(want)) {
                bag = e.getValue();
                break;
            }
        }
        if (bag == null) {
            return;
        }
        harvest(bag, out, 0);
    }

    private static void harvest(Object node, List<Platform.StackRef> out, int depth) {
        if (depth > 6 || node == null) {
            return;
        }
        Map<String, Object> map = Nbt.compound(node);
        if (map != null) {
            String id = Nbt.string(map.get("id"));
            int count = Nbt.intOf(map.get("count"), 0);
            if (id != null && count > 0) {
                Platform.StackRef st = new Platform.StackRef();
                st.id = id;
                st.count = count;
                out.add(st);
                return;
            }
            for (Object v : map.values()) {
                harvest(v, out, depth + 1);
            }
            return;
        }
        List<Object> list = Nbt.list(node);
        if (list != null) {
            for (Object v : list) {
                harvest(v, out, depth + 1);
            }
        }
    }

    private static Map<String, Object> readGzip(File file) {
        InputStream in = null;
        try {
            in = new GZIPInputStream(new FileInputStream(file));
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) {
                bos.write(buf, 0, n);
            }
            return Nbt.read(bos.toByteArray());
        } catch (Throwable t) {
            Log.debug("读 backpackContents.dat 失败：" + t, null);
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
}
