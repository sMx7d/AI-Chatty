package com.itemsage;

import com.mojang.logging.LogUtils;
import net.neoforged.fml.loading.FMLPaths;
import org.slf4j.Logger;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/** Logs to the normal game log AND to logs/aichatty.log. Never logs API keys. */
public final class Log {
    private static final Logger LOG = LogUtils.getLogger();
    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static Path file;
    private static volatile String secret = "";

    private Log() {}

    static void init() {
        try {
            Path dir = FMLPaths.GAMEDIR.get().resolve("logs");
            Files.createDirectories(dir);
            file = dir.resolve("aichatty.log");
            if (Files.exists(file) && Files.size(file) > 2_000_000) {
                Files.move(file, dir.resolve("aichatty.old.log"), StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (Exception e) {
            LOG.error("[AI Chatty] could not create log file", e);
        }
    }

    static Path file() { return file; }

    static void setSecret(String s) { secret = s == null ? "" : s; }

    static void info(String msg) { write("INFO", msg, null); LOG.info("[AI Chatty] {}", redact(msg)); }

    static void warn(String msg) { write("WARN", msg, null); LOG.warn("[AI Chatty] {}", redact(msg)); }

    static void error(String msg, Throwable t) {
        write("ERROR", msg, t);
        LOG.error("[AI Chatty] {}", redact(msg), t);
    }

    static String redact(String s) {
        if (s == null) return "";
        String out = s;
        String sec = secret;
        if (sec.length() > 6) out = out.replace(sec, "***");
        out = out.replaceAll("(?i)(Bearer\\s+)[A-Za-z0-9._\\-]{8,}", "$1***");
        out = out.replaceAll("\\b(?:sk|gsk|xai|or)-[A-Za-z0-9_\\-]{10,}", "***");
        out = out.replaceAll("\\bAIza[A-Za-z0-9_\\-]{20,}", "AIza***");
        return out;
    }

    private static synchronized void write(String level, String msg, Throwable t) {
        if (file == null) return;
        try (PrintWriter pw = new PrintWriter(Files.newBufferedWriter(file,
                StandardOpenOption.CREATE, StandardOpenOption.APPEND))) {
            pw.println(LocalDateTime.now().format(TS) + " [" + level + "] [" + Thread.currentThread().getName() + "] " + redact(msg));
            if (t != null) {
                StringWriter sw = new StringWriter();
                t.printStackTrace(new PrintWriter(sw));
                pw.print(redact(sw.toString()));
            }
        } catch (IOException ignored) {
            // logging must never throw
        }
    }
}
