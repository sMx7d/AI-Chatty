package com.itemsage;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * Tiny HTTP helper built on java.base only. Connections are NOT closed after a successful
 * request, so the JDK can reuse them (saves a TLS handshake on every API round trip).
 * Tracks the active streaming connection so the player can cancel a hung request immediately.
 */
final class Http {
    record Resp(int status, String body, String retryAfter) {}

    private static final AtomicReference<HttpURLConnection> ACTIVE_STREAM = new AtomicReference<>();
    private static volatile boolean cancelFlag = false;

    private Http() {}

    /** Cancels any active streaming HTTP request immediately. */
    static boolean cancelActive() {
        cancelFlag = true;
        HttpURLConnection c = ACTIVE_STREAM.getAndSet(null);
        if (c != null) {
            try { c.disconnect(); } catch (Throwable ignored) {}
            return true;
        }
        return false;
    }

    static boolean isCancelled() { return cancelFlag; }

    static void clearCancel() { cancelFlag = false; }

    private static HttpURLConnection open(String method, String url, Map<String, String> headers, String body,
                                          int connectMs, int readMs) throws IOException {
        HttpURLConnection c;
        try {
            c = (HttpURLConnection) URI.create(url).toURL().openConnection();
        } catch (IllegalArgumentException e) {
            throw new IOException("Invalid URL: " + url, e);
        }
        c.setRequestMethod(method);
        c.setConnectTimeout(connectMs);
        c.setReadTimeout(readMs);
        for (Map.Entry<String, String> h : headers.entrySet()) c.setRequestProperty(h.getKey(), h.getValue());
        if (body != null) {
            byte[] b = body.getBytes(StandardCharsets.UTF_8);
            c.setDoOutput(true);
            c.setFixedLengthStreamingMode(b.length);
            try (OutputStream o = c.getOutputStream()) { o.write(b); }
        }
        return c;
    }

    static Resp request(String method, String url, Map<String, String> headers, String body,
                        int connectMs, int readMs) throws IOException {
        HttpURLConnection c = open(method, url, headers, body, connectMs, readMs);
        try {
            int code = c.getResponseCode();
            InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
            String text = in == null ? "" : new String(in.readAllBytes(), StandardCharsets.UTF_8);
            return new Resp(code, text, c.getHeaderField("Retry-After"));
        } catch (IOException e) {
            c.disconnect();
            throw e;
        }
    }

    /** Like request(), but for a successful response it feeds each line to onLine as it arrives (SSE streaming). */
    static Resp stream(String method, String url, Map<String, String> headers, String body,
                       int connectMs, int readMs, Consumer<String> onLine) throws IOException {
        cancelFlag = false;
        HttpURLConnection c = open(method, url, headers, body, connectMs, readMs);
        ACTIVE_STREAM.set(c);
        try {
            int code = c.getResponseCode();
            String ra = c.getHeaderField("Retry-After");
            if (code >= 400) {
                InputStream in = c.getErrorStream();
                return new Resp(code, in == null ? "" : new String(in.readAllBytes(), StandardCharsets.UTF_8), ra);
            }
            try (BufferedReader br = new BufferedReader(new InputStreamReader(c.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) {
                    if (cancelFlag) {
                        c.disconnect();
                        throw new IOException("Request cancelled by user");
                    }
                    onLine.accept(line);
                }
            }
            return new Resp(code, "", ra);
        } catch (IOException e) {
            c.disconnect();
            throw e;
        } finally {
            ACTIVE_STREAM.compareAndSet(c, null);
        }
    }
}
