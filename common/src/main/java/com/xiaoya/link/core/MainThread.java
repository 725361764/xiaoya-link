package com.xiaoya.link.core;

import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** 把任务丢到 MC 主线程并同步等待结果（HTTP 线程读玩家数据时用） */
public final class MainThread {

    private MainThread() {
    }

    public static <T> T call(Platform platform, Callable<T> task) {
        return call(platform, task, 3000L);
    }

    public static <T> T call(Platform platform, final Callable<T> task, long timeoutMs) {
        if (platform == null || !platform.serverRunning()) {
            return null;
        }
        final AtomicReference<T> ref = new AtomicReference<T>();
        final CountDownLatch latch = new CountDownLatch(1);
        try {
            platform.execute(new Runnable() {
                public void run() {
                    try {
                        ref.set(task.call());
                    } catch (Throwable ignored) {
                    } finally {
                        latch.countDown();
                    }
                }
            });
        } catch (Throwable t) {
            return null;
        }
        try {
            latch.await(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return ref.get();
    }
}
