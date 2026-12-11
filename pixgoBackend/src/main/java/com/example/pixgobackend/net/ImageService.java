package com.example.pixgobackend.net;

import com.example.pixgobackend.common.BizException;
import com.example.pixgobackend.config.AppPaths;
import com.example.pixgobackend.pixiv.StateRepository;
import com.example.pixgobackend.setting.SettingsService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * 取图核心（供 /api/img 代理与「下载到本地」共用）：
 * <ul>
 *   <li>统一走 ImageMirrors 的候选链，失败自动换下一个；</li>
 *   <li>取到的图按 URL 落盘缓存，第二次直接 0.02 秒返回；</li>
 *   <li>同一地址的并发请求合并成一次下载（single-flight），避免卡片和大图重复打图床；</li>
 *   <li>所有反代都失败时把 pid 记成失效 24 小时，后续拉图跳过。</li>
 * </ul>
 */
@Service
public class ImageService {

    private static final Logger log = LoggerFactory.getLogger(ImageService.class);
    private static final long MAX_BYTES = 60L * 1024 * 1024;
    /** 第一个候选给足时间（原图动辄 5~20MB，反代要现场回源）。 */
    private static final Duration FIRST_TIMEOUT = Duration.ofSeconds(25);
    /** 后续候选快速失败，避免一张图等好几分钟。 */
    private static final Duration NEXT_TIMEOUT = Duration.ofSeconds(20);
    private static final Duration PROXY_TIMEOUT = Duration.ofSeconds(45);
    /** 一张图最多试几个候选。 */
    private static final int MAX_ATTEMPTS = 4;
    /** 等待别人正在下的同一张图的最长时间。 */
    private static final long SHARED_WAIT_SECONDS = 120;

    public record Image(byte[] data, String contentType) {
    }

    private final HttpFetcher fetcher;
    private final ImageMirrors mirrors;
    private final SettingsService settings;
    private final AppPaths paths;
    private final StateRepository state;
    /** url -> 正在进行的下载，同一张图只打一次图床。 */
    private final Map<String, CompletableFuture<Image>> inflight = new ConcurrentHashMap<>();

    public ImageService(HttpFetcher fetcher, ImageMirrors mirrors, SettingsService settings,
                        AppPaths paths, StateRepository state) {
        this.fetcher = fetcher;
        this.mirrors = mirrors;
        this.settings = settings;
        this.paths = paths;
        this.state = state;
    }

    /** 校验地址（只允许 pixiv 图床）+ 缓存 + single-flight + 候选链，返回图片字节。 */
    public Image get(String url, String pid, int page) {
        String u = url == null ? "" : url.trim();
        if (!u.startsWith("http://") && !u.startsWith("https://")) {
            throw new BizException("图片地址不合法");
        }
        String host = HttpFetcher.hostOf(u).toLowerCase(Locale.ROOT);
        if (!allowedHost(host)) {
            throw new BizException("只允许代理 pixiv 图床地址，收到：" + host);
        }
        Path cache = cacheFile(u);
        if (Files.isRegularFile(cache)) {
            try {
                return new Image(Files.readAllBytes(cache), contentTypeOf(cache.getFileName().toString()));
            } catch (IOException e) {
                log.warn("读图片缓存失败：{}", cache);
            }
        }

        CompletableFuture<Image> mine = new CompletableFuture<>();
        CompletableFuture<Image> running = inflight.putIfAbsent(u, mine);
        if (running != null) {
            // 已经有人在取这张图，等它的结果，别重复打图床
            return awaitShared(running);
        }
        try {
            Image image = download(u, pid, page);
            try {
                Files.createDirectories(cache.getParent());
                Files.write(cache, image.data());
            } catch (IOException e) {
                log.warn("写图片缓存失败：{}", e.getMessage());
            }
            mine.complete(image);
            return image;
        } catch (RuntimeException e) {
            mine.completeExceptionally(e);
            throw e;
        } finally {
            inflight.remove(u, mine);
        }
    }

    private Image awaitShared(CompletableFuture<Image> running) {
        try {
            return running.get(SHARED_WAIT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BizException("取图被中断");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            throw cause instanceof BizException biz ? biz : new BizException("取图失败：" + e.getMessage());
        } catch (TimeoutException e) {
            throw new BizException("取图超时：同一张图已经下载超过 " + SHARED_WAIT_SECONDS + " 秒");
        }
    }

    /** 依次尝试候选地址，返回第一张能用的图。 */
    private Image download(String url, String pid, int page) {
        String proxy = settings.get().proxy();
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Referer", "https://www.pixiv.net/");
        headers.put("Accept", "image/avif,image/webp,image/apng,image/*,*/*;q=0.8");

        List<String> candidates = mirrors.candidates(url, pid, page);
        List<String> tried = new ArrayList<>();
        String lastError = "";
        int attempt = 0;
        for (String candidate : candidates) {
            if (attempt >= MAX_ATTEMPTS) {
                break;
            }
            Duration timeout = attempt == 0 ? FIRST_TIMEOUT : NEXT_TIMEOUT;
            attempt++;
            String cHost = HttpFetcher.hostOf(candidate).toLowerCase(Locale.ROOT);
            tried.add(cHost);
            long started = System.currentTimeMillis();
            HttpFetcher.Result r;
            try {
                r = fetchOne(candidate, headers, proxy, cHost.endsWith("pximg.net"), timeout);
            } catch (NetException e) {
                lastError = e.getMessage();
                // 超时 / 连不上才算 host 有问题
                mirrors.markDead(cHost, e.getMessage());
                continue;
            }
            if (r.status() != 200 || r.body() == null || r.body().length == 0) {
                lastError = "HTTP " + r.status() + "（" + cHost + "）";
                // 404/403 只说明这个作品在该反代上没有（作品被删 / 多页编号不对），不是 host 挂了
                if (r.status() >= 500) {
                    mirrors.markDead(cHost, lastError);
                }
                continue;
            }
            String ct = r.contentType() == null ? "" : r.contentType();
            if (!ct.startsWith("image/")) {
                String sniffed = sniff(r.body());
                if (sniffed == null) {
                    lastError = "返回的不是图片（" + cHost + " / " + (ct.isBlank() ? "未知 content-type" : ct) + "）";
                    mirrors.markDead(cHost, lastError);
                    continue;
                }
                ct = sniffed;
            }
            if (r.body().length > MAX_BYTES) {
                throw new BizException("图片超过 60MB，已放弃");
            }
            mirrors.markAlive(cHost);
            log.info("取图成功 host={} bytes={} 用时={} ms（第 {} 个候选）",
                    cHost, r.body().length, System.currentTimeMillis() - started, attempt);
            return new Image(r.body(), ct.split(";")[0].trim());
        }
        // 所有反代都拿不到，基本是作品被删 / 私密 / 多页编号不对：把这个 pid 记成失效，
        // 之后的拉图会跳过它，前端也不会反复为同一张坏图等十几秒。
        if (pid != null && pid.matches("\\d{1,12}")) {
            state.markDead(pid, "取图失败：" + lastError, 24);
            log.warn("作品 {} 记为失效 24 小时：{}", pid, lastError);
        }
        throw new BizException("取图失败（已尝试 " + String.join(" → ", tried) + "）：" + lastError);
    }

    private HttpFetcher.Result fetchOne(String url, Map<String, String> headers, String proxy,
                                        boolean needsProxy, Duration timeout) {
        if (!proxy.isBlank() && needsProxy) {
            try {
                return fetcher.get(url, headers, proxy, PROXY_TIMEOUT);
            } catch (NetException e) {
                log.warn("经代理取图失败，改直连：{} — {}", HttpFetcher.hostOf(url), e.getMessage());
            }
        }
        try {
            return fetcher.get(url, headers, "", timeout);
        } catch (NetException e) {
            if (proxy.isBlank() || needsProxy) {
                throw e;
            }
            log.warn("直连取图失败，改走代理：{} — {}", HttpFetcher.hostOf(url), e.getMessage());
            return fetcher.get(url, headers, proxy, PROXY_TIMEOUT);
        }
    }

    public static boolean allowedHost(String host) {
        return host.endsWith("pixiv.re") || host.endsWith("pximg.net") || host.endsWith("pixiv.net");
    }

    private static String sniff(byte[] body) {
        if (body.length > 3 && (body[0] & 0xFF) == 0xFF && (body[1] & 0xFF) == 0xD8) {
            return "image/jpeg";
        }
        if (body.length > 8 && (body[0] & 0xFF) == 0x89 && body[1] == 'P') {
            return "image/png";
        }
        if (body.length > 6 && body[0] == 'G' && body[1] == 'I' && body[2] == 'F') {
            return "image/gif";
        }
        if (body.length > 12 && body[0] == 'R' && body[1] == 'I' && body[2] == 'F' && body[3] == 'F') {
            return "image/webp";
        }
        return null;
    }

    public static String contentTypeOf(String fileName) {
        String n = fileName == null ? "" : fileName.toLowerCase(Locale.ROOT);
        if (n.endsWith(".png")) {
            return "image/png";
        }
        if (n.endsWith(".gif")) {
            return "image/gif";
        }
        if (n.endsWith(".webp")) {
            return "image/webp";
        }
        if (n.endsWith(".json")) {
            return "application/json";
        }
        if (n.endsWith(".zip")) {
            return "application/zip";
        }
        return "image/jpeg";
    }

    /** 按 content-type 猜文件后缀（下载落盘用）。 */
    public static String extOf(String contentType) {
        String ct = contentType == null ? "" : contentType.toLowerCase(Locale.ROOT);
        if (ct.contains("png")) {
            return "png";
        }
        if (ct.contains("gif")) {
            return "gif";
        }
        if (ct.contains("webp")) {
            return "webp";
        }
        return "jpg";
    }

    /** 缓存文件路径：按 URL 的 SHA-1 分两级目录，后缀跟 URL 走。 */
    public Path cacheFile(String url) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            byte[] d = md.digest(url.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) {
                sb.append(String.format("%02x", b));
            }
            String lower = url.toLowerCase(Locale.ROOT);
            String ext = ".jpg";
            if (lower.contains(".png")) {
                ext = ".png";
            } else if (lower.contains(".gif")) {
                ext = ".gif";
            } else if (lower.contains(".webp")) {
                ext = ".webp";
            }
            return paths.imgCacheDir().resolve(sb.substring(0, 2)).resolve(sb + ext);
        } catch (Exception e) {
            throw new BizException("缓存路径计算失败：" + e.getMessage());
        }
    }
}
