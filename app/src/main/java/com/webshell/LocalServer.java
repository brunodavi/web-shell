package com.webshell;

import android.util.Log;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Tiny HTTP server on 127.0.0.1 for the page. Every request is
 * handed to the page (WebShell._onRequest) and the page answers
 * through the bridge: either a small body it builds itself, or a
 * proxy target the native side streams (so video never crosses JS).
 * The shell knows no routes; the page/plugin defines them all.
 */
public class LocalServer {
    interface RequestSink {
        void onRequest(int id, JSONObject request);
    }

    private final RequestSink sink;
    private final Map<Integer, Socket> pending =
            new ConcurrentHashMap<Integer, Socket>();
    private final AtomicInteger nextId = new AtomicInteger(1);
    private ServerSocket serverSocket;
    private ExecutorService pool;

    LocalServer(RequestSink sink) {
        this.sink = sink;
    }

    /** Starts listening; returns the base URL, or "" on failure. */
    synchronized String start() {
        if (serverSocket != null && !serverSocket.isClosed()) {
            return baseUrl();
        }
        try {
            serverSocket = new ServerSocket(0, 50,
                    InetAddress.getByName("127.0.0.1"));
        } catch (IOException e) {
            Log.w("WebShell", "local server failed to start", e);
            return "";
        }
        pool = Executors.newCachedThreadPool();
        final ServerSocket socket = serverSocket;
        Thread accept = new Thread(new Runnable() {
            @Override
            public void run() {
                while (!socket.isClosed()) {
                    try {
                        final Socket client = socket.accept();
                        pool.execute(new Runnable() {
                            @Override
                            public void run() {
                                handle(client);
                            }
                        });
                    } catch (IOException e) {
                        if (!socket.isClosed()) {
                            Log.w("WebShell", "accept failed", e);
                        }
                    }
                }
            }
        });
        accept.setDaemon(true);
        accept.start();
        return baseUrl();
    }

    synchronized void stop() {
        try {
            if (serverSocket != null) serverSocket.close();
        } catch (IOException ignored) {
        }
        serverSocket = null;
        if (pool != null) pool.shutdownNow();
        pool = null;
        for (Socket client : pending.values()) {
            try {
                client.close();
            } catch (IOException ignored) {
            }
        }
        pending.clear();
    }

    private String baseUrl() {
        return "http://127.0.0.1:" + serverSocket.getLocalPort();
    }

    private void handle(Socket client) {
        try {
            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(client.getInputStream(),
                            StandardCharsets.UTF_8));
            String line = reader.readLine();
            if (line == null) {
                client.close();
                return;
            }
            String[] parts = line.split(" ");
            JSONObject request = new JSONObject();
            request.put("method", parts.length > 0 ? parts[0] : "GET");
            request.put("path", parts.length > 1 ? parts[1] : "/");
            JSONObject headers = new JSONObject();
            String header;
            while ((header = reader.readLine()) != null
                    && !header.isEmpty()) {
                int colon = header.indexOf(':');
                if (colon > 0) {
                    headers.put(header.substring(0, colon).trim()
                                    .toLowerCase(),
                            header.substring(colon + 1).trim());
                }
            }
            request.put("headers", headers);
            int id = nextId.getAndIncrement();
            pending.put(id, client);
            sink.onRequest(id, request);
        } catch (Exception e) {
            Log.w("WebShell", "request failed", e);
            try {
                client.close();
            } catch (IOException ignored) {
            }
        }
    }

    /**
     * Answers a pending request. Spec: {status, headers, body} for a
     * page-built response, or {proxy, headers} to stream a remote URL.
     */
    void respond(int id, JSONObject spec) {
        final Socket client = pending.remove(id);
        if (client == null) return;
        if (pool == null) {
            try {
                client.close();
            } catch (IOException ignored) {
            }
            return;
        }
        pool.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    if (spec.has("proxy")) {
                        proxy(client, spec);
                    } else {
                        writeResponse(client, spec.optInt("status", 200),
                                spec.optJSONObject("headers"),
                                spec.optString("body", "")
                                        .getBytes(StandardCharsets.UTF_8));
                    }
                } catch (Exception e) {
                    Log.w("WebShell", "respond failed", e);
                } finally {
                    try {
                        client.close();
                    } catch (IOException ignored) {
                    }
                }
            }
        });
    }

    private void proxy(Socket client, JSONObject spec) throws Exception {
        HttpURLConnection conn = (HttpURLConnection)
                new URL(spec.getString("proxy")).openConnection();
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(30000);
        JSONObject headers = spec.optJSONObject("headers");
        if (headers != null) {
            Iterator<String> keys = headers.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                conn.setRequestProperty(key, headers.optString(key));
            }
        }
        int status = conn.getResponseCode();
        InputStream in = status >= 400
                ? conn.getErrorStream() : conn.getInputStream();
        OutputStream out = client.getOutputStream();
        StringBuilder head = new StringBuilder();
        head.append("HTTP/1.1 ").append(status).append(" OK\r\n");
        String type = conn.getContentType();
        if (type != null) head.append("Content-Type: ").append(type).append("\r\n");
        long length = conn.getContentLengthLong();
        if (length >= 0) {
            head.append("Content-Length: ").append(length).append("\r\n");
        }
        String range = conn.getHeaderField("Content-Range");
        if (range != null) {
            head.append("Content-Range: ").append(range).append("\r\n");
        }
        head.append("Accept-Ranges: bytes\r\nConnection: close\r\n\r\n");
        out.write(head.toString().getBytes(StandardCharsets.UTF_8));
        if (in != null) {
            byte[] buffer = new byte[65536];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
            in.close();
        }
        out.flush();
        conn.disconnect();
    }

    private void writeResponse(Socket client, int status,
                               JSONObject headers, byte[] body)
            throws Exception {
        OutputStream out = client.getOutputStream();
        StringBuilder head = new StringBuilder();
        head.append("HTTP/1.1 ").append(status).append(" OK\r\n");
        if (headers != null) {
            Iterator<String> keys = headers.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                head.append(key).append(": ")
                        .append(headers.optString(key)).append("\r\n");
            }
        }
        head.append("Content-Length: ").append(body.length)
                .append("\r\nConnection: close\r\n\r\n");
        out.write(head.toString().getBytes(StandardCharsets.UTF_8));
        out.write(body);
        out.flush();
    }
}
