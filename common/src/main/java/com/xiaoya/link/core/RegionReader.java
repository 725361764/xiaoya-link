package com.xiaoya.link.core;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import java.util.zip.InflaterInputStream;

/** 读 Anvil 区块文件（r.x.z.mca） */
public final class RegionReader {

    private static final int SECTOR = 4096;

    private RegionReader() {
    }

    /** 区块是否存在（读 4KB 偏移表，很便宜） */
    public static boolean hasChunk(File mca, int cx, int cz) {
        RandomAccessFile raf = null;
        try {
            raf = new RandomAccessFile(mca, "r");
            if (raf.length() < SECTOR * 2) {
                return false;
            }
            int i = (cx & 31) + (cz & 31) * 32;
            raf.seek(i * 4);
            int v = raf.readInt();
            return (v >>> 8) != 0;
        } catch (Throwable t) {
            return false;
        } finally {
            close(raf);
        }
    }

    /** 读并解析某个区块的 NBT；不存在/损坏返回 null */
    public static Map<String, Object> readChunk(File mca, int cx, int cz) {
        byte[] raw = readChunkBytes(mca, cx, cz);
        if (raw == null) {
            return null;
        }
        try {
            return Nbt.read(raw);
        } catch (Throwable t) {
            return null;
        }
    }

    private static byte[] readChunkBytes(File mca, int cx, int cz) {
        RandomAccessFile raf = null;
        try {
            raf = new RandomAccessFile(mca, "r");
            int i = (cx & 31) + (cz & 31) * 32;
            raf.seek(i * 4);
            int loc = raf.readInt();
            int sectorOffset = loc >>> 8;
            int sectorCount = loc & 0xFF;
            if (sectorOffset == 0 || sectorCount == 0) {
                return null;
            }
            raf.seek((long) sectorOffset * SECTOR);
            int length = raf.readInt();
            int compression = raf.readUnsignedByte();
            if (length <= 0 || length > 8 * 1024 * 1024) {
                return null;
            }
            byte[] buf = new byte[length - 1];
            raf.readFully(buf);
            InputStream in;
            if (compression == 1) {
                in = new GZIPInputStream(new java.io.ByteArrayInputStream(buf));
            } else if (compression == 2) {
                in = new InflaterInputStream(new java.io.ByteArrayInputStream(buf));
            } else if (compression == 3) {
                in = new java.io.ByteArrayInputStream(buf);
            } else {
                return null;
            }
            ByteArrayOutputStream bos = new ByteArrayOutputStream(Math.max(8192, length * 4));
            byte[] chunk = new byte[16384];
            int n;
            while ((n = in.read(chunk)) > 0) {
                bos.write(chunk, 0, n);
            }
            in.close();
            return bos.toByteArray();
        } catch (IOException e) {
            return null;
        } finally {
            close(raf);
        }
    }

    private static void close(RandomAccessFile raf) {
        if (raf != null) {
            try {
                raf.close();
            } catch (IOException ignored) {
            }
        }
    }
}
