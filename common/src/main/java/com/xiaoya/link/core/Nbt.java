package com.xiaoya.link.core;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 极简 NBT 读取器（只读，够解析区块用）。
 * 9 = List，10 = Compound，11 = int[]，12 = long[]。
 */
public final class Nbt {

    private Nbt() {
    }

    /** 自动识别 gzip（.dat / .mca 都是 gzip NBT） */
    public static Map<String, Object> readCompressed(byte[] data) throws IOException {
        if (data != null && data.length > 2 && (data[0] & 0xFF) == 0x1F && (data[1] & 0xFF) == 0x8B) {
            java.util.zip.GZIPInputStream gz = new java.util.zip.GZIPInputStream(new ByteArrayInputStream(data));
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] b = new byte[8192];
            int n;
            while ((n = gz.read(b)) > 0) {
                out.write(b, 0, n);
            }
            gz.close();
            return read(out.toByteArray());
        }
        return read(data);
    }

    public static Map<String, Object> read(byte[] data) throws IOException {
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(data));
        int type = in.readUnsignedByte();
        if (type != 10) {
            throw new IOException("root tag 不是 compound: " + type);
        }
        in.readUTF();
        @SuppressWarnings("unchecked")
        Map<String, Object> root = (Map<String, Object>) readPayload(in, 10);
        return root;
    }

    private static Object readPayload(DataInputStream in, int type) throws IOException {
        switch (type) {
            case 1:
                return Byte.valueOf(in.readByte());
            case 2:
                return Short.valueOf(in.readShort());
            case 3:
                return Integer.valueOf(in.readInt());
            case 4:
                return Long.valueOf(in.readLong());
            case 5:
                return Float.valueOf(in.readFloat());
            case 6:
                return Double.valueOf(in.readDouble());
            case 7: {
                int len = in.readInt();
                byte[] b = new byte[Math.max(0, len)];
                in.readFully(b);
                return b;
            }
            case 8:
                return in.readUTF();
            case 9: {
                int elemType = in.readUnsignedByte();
                int len = in.readInt();
                List<Object> list = new ArrayList<Object>(Math.max(0, Math.min(len, 4096)));
                for (int i = 0; i < len; i++) {
                    list.add(readPayload(in, elemType));
                }
                return list;
            }
            case 10: {
                Map<String, Object> map = new HashMap<String, Object>();
                while (true) {
                    int t = in.readUnsignedByte();
                    if (t == 0) {
                        return map;
                    }
                    String name = in.readUTF();
                    map.put(name, readPayload(in, t));
                }
            }
            case 11: {
                int len = in.readInt();
                int[] arr = new int[Math.max(0, len)];
                for (int i = 0; i < arr.length; i++) {
                    arr[i] = in.readInt();
                }
                return arr;
            }
            case 12: {
                int len = in.readInt();
                long[] arr = new long[Math.max(0, len)];
                for (int i = 0; i < arr.length; i++) {
                    arr[i] = in.readLong();
                }
                return arr;
            }
            default:
                throw new IOException("未知 tag 类型 " + type);
        }
    }

    // ------------------------------------------------------------ 取值帮助

    @SuppressWarnings("unchecked")
    public static Map<String, Object> compound(Object o) {
        return o instanceof Map ? (Map<String, Object>) o : null;
    }

    @SuppressWarnings("unchecked")
    public static List<Object> list(Object o) {
        return o instanceof List ? (List<Object>) o : null;
    }

    public static String string(Object o) {
        return o instanceof String ? (String) o : null;
    }

    public static long[] longs(Object o) {
        return o instanceof long[] ? (long[]) o : null;
    }

    public static int intOf(Object o, int def) {
        return o instanceof Number ? ((Number) o).intValue() : def;
    }

    /** 打包数组取值：1.16+ 的块数据（不跨 long） */
    public static int packedValue(long[] data, int index, int bits) {
        if (data == null || bits <= 0) {
            return 0;
        }
        int perLong = 64 / bits;
        int longIndex = index / perLong;
        if (longIndex < 0 || longIndex >= data.length) {
            return 0;
        }
        int offset = (index % perLong) * bits;
        long mask = (1L << bits) - 1L;
        return (int) ((data[longIndex] >>> offset) & mask);
    }

    /** 打包数组取值：老式可跨 long（Heightmaps 用） */
    public static int packedSpanning(long[] data, int index, int bits) {
        if (data == null || bits <= 0) {
            return 0;
        }
        long bitIndex = (long) index * bits;
        int longIndex = (int) (bitIndex >>> 6);
        if (longIndex < 0 || longIndex >= data.length) {
            return 0;
        }
        int offset = (int) (bitIndex & 63L);
        long value = data[longIndex] >>> offset;
        if (offset + bits > 64 && longIndex + 1 < data.length) {
            value |= data[longIndex + 1] << (64 - offset);
        }
        long mask = (1L << bits) - 1L;
        return (int) (value & mask);
    }
}
