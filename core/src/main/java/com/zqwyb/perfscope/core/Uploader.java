package com.zqwyb.perfscope.core;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.zip.GZIPOutputStream;

/**
 * 上报器：把批次 POST 到收集端。
 *
 * <p>设计要点：
 * <ul>
 *   <li>失败进本地环形队列（上限 20 批），联网后按序补发；</li>
 *   <li>连续失败超过阈值就静默停报一段时间（玩家在地铁里没网，不该刷屏报错）；</li>
 *   <li>所有网络 IO 都在独立 daemon 线程，绝不在渲染线程阻塞。</li>
 * </ul>
 */
public final class Uploader {

    private static final int MAX_QUEUE = 20;
    private static final int TIMEOUT_MS = 15000;

    private final String endpoint;
    /** 上报前的原始 JSON 落盘位置：让玩家随时能看到到底要发什么。 */
    private Path previewFile;
    private final Deque<byte[]> queue = new ArrayDeque<>();
    private final Deque<String> queueIds = new ArrayDeque<>();
    private int consecutiveFailures;
    private long backoffUntil;
    private int backoffMinutes = 30;
    private boolean running;
    private Thread worker;

    /** 上报回调（成功/失败），用于 UI 显示状态。 */
    public interface Listener {
        void onUploaded(int bytes);

        void onFailed(String reason);
    }

    private Listener listener;

    public Uploader(String endpoint) {
        this.endpoint = endpoint == null ? "" : endpoint.trim();
    }

    public void setListener(Listener l) {
        this.listener = l;
    }

    /**
     * 设置上报前预览的文件位置。
     *
     * <p>每次上报都会把这一批的原始 JSON 写到这里（明文不压缩），
     * 玩家随时能打开检查。
     * 上传开关关着的时候也会写 —— 关掉上传不等于看不到数据。</p>
     */
    public void setPreviewFile(Path file) {
        this.previewFile = file;
    }

    public void setBackoffMinutes(int minutes) {
        this.backoffMinutes = Math.max(1, minutes);
    }

    public boolean isConfigured() {
        return !endpoint.isEmpty() && endpoint.startsWith("http");
    }

    public int queued() {
        synchronized (queue) {
            return queue.size();
        }
    }

    /**
     * 提交一批（已序列化的 JSON）。内部完成 gzip 与 POST。
     *
     * <p>无论有没有配置收集端，都会先把这一批写进预览文件 ——
     * 关掉上传不等于看不到自己上报了什么。</p>
     */
    public void submit(String batchId, String json) {
        writePreview(batchId, json);
        if (!isConfigured()) {
            return;
        }
        byte[] body;
        try {
            body = gzip(json.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            return;
        }
        synchronized (queue) {
            queue.addLast(body);
            queueIds.addLast(batchId);
            while (queue.size() > MAX_QUEUE) {
                queue.removeFirst();
                queueIds.removeFirst();
            }
        }
        ensureWorker();
    }

    /** 把这一批的原始 JSON 写到预览文件（明文，原子替换）。 */
    private void writePreview(String batchId, String json) {
        Path f = previewFile;
        if (f == null) {
            return;
        }
        try {
            Path parent = f.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Path tmp = f.resolveSibling(f.getFileName() + ".tmp");
            Files.write(tmp, json.getBytes(StandardCharsets.UTF_8));
            try {
                Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (java.nio.file.AtomicMoveNotSupportedException e) {
                Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (Exception e) {
            // 预览写失败绝不能影响采集
        }
    }

    private void ensureWorker() {
        if (running) {
            return;
        }
        running = true;
        worker = new Thread(this::loop, "perfscope-uploader");
        worker.setDaemon(true);
        worker.start();
    }

    private void loop() {
        while (running) {
            try {
                if (System.currentTimeMillis() < backoffUntil) {
                    Thread.sleep(5000);
                    continue;
                }
                byte[] body;
                String id;
                synchronized (queue) {
                    if (queue.isEmpty()) {
                        Thread.sleep(3000);
                        continue;
                    }
                    body = queue.peekFirst();
                    id = queueIds.peekFirst();
                }
                if (post(body, id)) {
                    synchronized (queue) {
                        queue.pollFirst();
                        queueIds.pollFirst();
                    }
                    consecutiveFailures = 0;
                    if (listener != null) {
                        listener.onUploaded(body.length);
                    }
                } else {
                    consecutiveFailures++;
                    if (consecutiveFailures >= 5) {
                        backoffUntil = System.currentTimeMillis() + backoffMinutes * 60000L;
                        consecutiveFailures = 0;
                        if (listener != null) {
                            listener.onFailed("连续失败，已静默暂停 " + backoffMinutes + " 分钟");
                        }
                    }
                    Thread.sleep(10000);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            } catch (Throwable t) {
                // 绝不让上传线程把整个模组带崩
                try {
                    Thread.sleep(10000);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
    }

    private boolean post(byte[] body, String batchId) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(endpoint);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(TIMEOUT_MS);
            conn.setReadTimeout(TIMEOUT_MS);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json");
            conn.setRequestProperty("Content-Encoding", "gzip");
            if (batchId != null) {
                conn.setRequestProperty("X-Batch-Id", batchId);
            }
            conn.setFixedLengthStreamingMode(body.length);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(body);
                os.flush();
            }
            int code = conn.getResponseCode();
            // 2xx 视为成功；409 也算成功（服务端按 batch_id 幂等去重）
            return (code >= 200 && code < 300) || code == 409;
        } catch (Exception e) {
            return false;
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private static byte[] gzip(byte[] raw) throws Exception {
        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream(raw.length / 2 + 64);
        try (GZIPOutputStream gz = new GZIPOutputStream(bos)) {
            gz.write(raw);
        }
        return bos.toByteArray();
    }
}
