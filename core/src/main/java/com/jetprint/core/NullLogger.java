package com.jetprint.core;

/** 什么都不做的日志实现，用于单元测试与静默场景。 */
public final class NullLogger implements PrintLogger {

    public static final NullLogger INSTANCE = new NullLogger();

    private NullLogger() {
    }

    @Override
    public void log(Level level, String tag, String message, Throwable error) {
        // no-op
    }
}
