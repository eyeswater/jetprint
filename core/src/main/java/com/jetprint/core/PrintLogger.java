package com.jetprint.core;

/**
 * 统一日志接口。core 模块是纯 JVM 代码，Android 侧与 PC 侧自检共用同一套记录格式。
 */
public interface PrintLogger {

    enum Level { DEBUG, INFO, WARN, ERROR }

    void log(Level level, String tag, String message, Throwable error);

    default void d(String tag, String message) { log(Level.DEBUG, tag, message, null); }

    default void i(String tag, String message) { log(Level.INFO, tag, message, null); }

    default void w(String tag, String message) { log(Level.WARN, tag, message, null); }

    default void w(String tag, String message, Throwable error) { log(Level.WARN, tag, message, error); }

    default void e(String tag, String message) { log(Level.ERROR, tag, message, null); }

    default void e(String tag, String message, Throwable error) { log(Level.ERROR, tag, message, error); }
}
