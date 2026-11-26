package com.jetprint.core;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 落盘日志：每行格式 `2026-11-26 20:41:03.128  INFO   [TAG] 消息`。
 * 线程安全；每次写入立即 flush，保证崩溃前的日志不丢。
 */
public final class FilePrintLogger implements PrintLogger, AutoCloseable {

    private final File file;
    private final Writer writer;
    private final SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US);
    private final Object lock = new Object();
    private volatile boolean closed;

    public FilePrintLogger(File file) throws IOException {
        this.file = file;
        File parent = file.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new IOException("无法创建日志目录: " + parent);
        }
        this.writer = new BufferedWriter(new OutputStreamWriter(
                new FileOutputStream(file, true), StandardCharsets.UTF_8));
    }

    public File file() {
        return file;
    }

    /** 写入一条分隔线与标题，便于在一份日志里区分多个任务。 */
    public void banner(String title) {
        synchronized (lock) {
            try {
                writer.write("\n========== " + title + " ==========\n");
                writer.flush();
            } catch (IOException ignored) {
                // 日志失败不能影响主流程
            }
        }
    }

    @Override
    public void log(Level level, String tag, String message, Throwable error) {
        synchronized (lock) {
            if (closed) {
                return;
            }
            try {
                writer.write(format.format(new Date()));
                writer.write("  ");
                writer.write(pad(level.name()));
                writer.write(" [");
                writer.write(tag);
                writer.write("] ");
                writer.write(message == null ? "" : message);
                writer.write('\n');
                if (error != null) {
                    writer.write("        ");
                    writer.write(error.getClass().getName());
                    writer.write(": ");
                    writer.write(String.valueOf(error.getMessage()));
                    writer.write('\n');
                    for (StackTraceElement el : error.getStackTrace()) {
                        writer.write("        at ");
                        writer.write(el.toString());
                        writer.write('\n');
                    }
                }
                writer.flush();
            } catch (IOException ignored) {
                // 日志失败不能影响主流程
            }
        }
    }

    private static String pad(String level) {
        StringBuilder sb = new StringBuilder(level);
        while (sb.length() < 5) {
            sb.append(' ');
        }
        return sb.toString();
    }

    @Override
    public void close() {
        synchronized (lock) {
            if (closed) {
                return;
            }
            closed = true;
            try {
                writer.flush();
                writer.close();
            } catch (IOException ignored) {
                // ignore
            }
        }
    }
}
