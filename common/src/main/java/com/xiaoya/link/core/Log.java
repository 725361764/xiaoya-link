package com.xiaoya.link.core;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** 统一日志（Java 8 兼容，各加载器运行时都有 slf4j）。 */
public final class Log {

    private static final Logger LOG = LoggerFactory.getLogger("xiaoya_link");

    private Log() {
    }

    public static void info(String msg) {
        LOG.info("[小雅互联] " + msg);
    }

    public static void warn(String msg) {
        LOG.warn("[小雅互联] " + msg);
    }

    public static void error(String msg, Throwable t) {
        if (t == null) {
            LOG.error("[小雅互联] " + msg);
        } else {
            LOG.error("[小雅互联] " + msg, t);
        }
    }

    public static void debug(String msg, Throwable t) {
        if (LOG.isDebugEnabled()) {
            LOG.debug("[小雅互联] " + msg, t);
        }
    }

    public static void debug(String msg) {
        if (LOG.isDebugEnabled()) {
            LOG.debug("[小雅互联] " + msg);
        }
    }
}
