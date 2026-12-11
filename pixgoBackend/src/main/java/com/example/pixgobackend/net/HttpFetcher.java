package com.example.pixgobackend.net;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 统一的 HTTP 抓取器：
 *  · 支持按设置里的 proxyUrl 走 HTTP 代理（pixiv.net / i.pximg.net 在大陆需要它）；
 *  · 统一超时与中文错误提示；
 *  · 支持流式落盘（动图 zip 可能几十 MB，不整块进内存）。
 */
@Component
public class HttpFetcher {

    private static final Logger log = LoggerFactory.getLogger(HttpFetcher.class);

    public static final String UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

    private final Map<String, HttpClient> clients = new ConcurrentHashMap<>();

    public record Result(int status, String contentType, byte[] body, String finalUrl) {
        public boolean ok() {
            return status >= 200 && status < 300;
        }

        public String text() {
            return body == null ? "" : new String(body, java.nio.charset.StandardCharsets.UTF_8);
        }
    }

    private HttpClient client(String proxy) {
        String key = proxy == null ? "" : proxy.trim();
        HttpClient cached = clients.get(key);
        if (cached != null) {
            return cached;
        }
        // 必须锁死 HTTP/1.1：默认的 HTTP/2（ALPN）会被 i.pixiv.re 这类反代直接 RST_STREAM，
        // 报 "Received RST_STREAM: Protocol error"；curl 走 1.1 就正常。
        HttpClient.Builder b = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(12))
                .followRedirects(HttpClient.Redirect.NORMAL);
        if (!key.isEmpty()) {
            URI u = URI.create(key.contains("://") ? key : "http://" + key);
            int port = u.getPort() > 0 ? u.getPort() : 7890;
            b.proxy(ProxySelector.of(new InetSocketAddress(u.getHost(), port)));
            log.info("为代理 {} 建立新的 HTTP 客户端", u.getHost() + ":" + port);
        }
        HttpClient c = b.build();
        if (clients.size() < 8) {
            clients.put(key, c);
        }
        return c;
    }

    public static String hostOf(String url) {
        try {
            String h = URI.create(url).getHost();
            return h == null ? url : h;
        } catch (RuntimeException e) {
            return url;
        }
    }

    private HttpRequest.Builder base(String url, Map<String, String> headers, Duration timeout) {
        URI uri;
        try {
            uri = URI.create(url);
        } catch (RuntimeException e) {
            throw new NetException("地址不合法：" + url);
        }
        HttpRequest.Builder rb = HttpRequest.newBuilder(uri)
                .timeout(timeout == null ? Duration.ofSeconds(20) : timeout)
                .header("User-Agent", UA)
                .header("Accept-Language", "zh-CN,zh;q=0.9,ja;q=0.8,en;q=0.7");
        if (headers != null) {
            headers.forEach((k, v) -> {
                if (k != null && v != null && !v.isBlank()) {
                    rb.header(k, v);
                }
            });
        }
        return rb;
    }

    public Result get(String url, Map<String, String> headers, String proxy, Duration timeout) {
        HttpRequest.Builder rb = base(url, headers, timeout);
        if (headers == null || !headers.containsKey("Accept")) {
            rb.header("Accept", "*/*");
        } else {
            rb.setHeader("Accept", headers.get("Accept"));
        }
        return send(rb.GET().build(), proxy, url, timeout);
    }

    private Result send(HttpRequest req, String proxy, String url, Duration timeout) {
        long t0 = System.currentTimeMillis();
        try {
            HttpResponse<byte[]> resp = client(proxy).send(req, HttpResponse.BodyHandlers.ofByteArray());
            String ct = resp.headers().firstValue("content-type").orElse("");
            log.debug("GET {} -> {} ({}ms, {}B)", url, resp.statusCode(), System.currentTimeMillis() - t0,
                    resp.body().length);
            return new Result(resp.statusCode(), ct, resp.body(), resp.uri().toString());
        } catch (HttpTimeoutException e) {
            throw new NetException("请求超时：" + hostOf(url) + "（" + timeoutSeconds(timeout)
                    + " 秒无响应，若访问的是 pixiv.net 请在设置里配置代理）");
        } catch (IOException e) {
            throw new NetException("网络不可达：" + hostOf(url) + " — " + e.getClass().getSimpleName()
                    + (e.getMessage() == null ? "" : "：" + e.getMessage()));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new NetException("请求被中断：" + hostOf(url));
        }
    }

    private static long timeoutSeconds(Duration d) {
        return d == null ? 20 : d.toSeconds();
    }

    /** 流式下载到文件，超过 maxBytes 直接放弃（防止被超大 zip 拖死）。 */
    public long download(String url, Map<String, String> headers, String proxy, Path target, long maxBytes) {
        HttpRequest.Builder rb = base(url, headers, Duration.ofSeconds(60));
        if (headers == null || !headers.containsKey("Accept")) {
            rb.header("Accept", "*/*");
        }
        Path tmp = target.resolveSibling(target.getFileName() + ".part");
        try {
            Files.createDirectories(target.getParent());
            HttpResponse<InputStream> resp = client(proxy).send(rb.GET().build(),
                    HttpResponse.BodyHandlers.ofInputStream());
            int status = resp.statusCode();
            if (status < 200 || status >= 300) {
                try (InputStream ignored = resp.body()) {
                    throw new NetException("下载失败 HTTP " + status + "（" + hostOf(url) + "）");
                }
            }
            long total = 0;
            try (InputStream in = resp.body();
                 var out = Files.newOutputStream(tmp)) {
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) > 0) {
                    total += n;
                    if (total > maxBytes) {
                        throw new NetException("文件超过 " + (maxBytes / 1024 / 1024) + "MB，已放弃（" + hostOf(url) + "）");
                    }
                    out.write(buf, 0, n);
                }
            }
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            return total;
        } catch (HttpTimeoutException e) {
            cleanup(tmp);
            throw new NetException("下载超时：" + hostOf(url) + "（动图 zip 较大，可稍后重试）");
        } catch (IOException e) {
            cleanup(tmp);
            throw new NetException("下载失败：" + hostOf(url) + " — " + e.getClass().getSimpleName());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            cleanup(tmp);
            throw new NetException("下载被中断：" + hostOf(url));
        }
    }

    private static void cleanup(Path p) {
        try {
            Files.deleteIfExists(p);
        } catch (IOException ignored) {
            // 忽略
        }
    }

    /** 只做连通性探测，吞掉异常，返回毫秒耗时；失败返回 -1。 */
    public long probe(String url, String proxy, Duration timeout) {
        long t0 = System.currentTimeMillis();
        try {
            get(url, Map.of("Accept", "*/*"), proxy, timeout);
            return System.currentTimeMillis() - t0;
        } catch (RuntimeException e) {
            return -1;
        }
    }
}
