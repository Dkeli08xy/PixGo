package com.example.pixgobackend.net;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 图床镜像调度。
 *
 * pixiv 原图 i.pximg.net 强制校验 Referer；社区反代（i.pixiv.re / pixiv.re / i.pixiv.cat ...）
 * 经常单点抽风（实测 i.pixiv.re 会整段超时，pixiv.re 正常），所以这里维护一个候选链 +
 * 「最近失败的 host 先拉黑 N 秒」，避免每张图都等一次 10~20 秒超时。
 */
@Component
public class ImageMirrors {

    private static final Logger log = LoggerFactory.getLogger(ImageMirrors.class);

    /** 反代的候选 host，顺序即优先级（前面的挂了会自动换后面的）。 */
    public static final List<String> MIRROR_HOSTS = List.of("pixiv.re", "i.pixiv.re", "i.pixiv.cat", "i.pixiv.nl");

    /** 拉黑时长：只针对「连不上/超时」这类连通性问题，单个作品 404 不算 host 挂了。 */
    private static final long DEAD_TTL_MS = 120_000L;

    private final HttpFetcher fetcher;
    private final Map<String, Long> deadUntil = new ConcurrentHashMap<>();
    /** 最近一次成功取图的时间，用来让「刚才好用的反代」排前面。 */
    private final Map<String, Long> lastGoodAt = new ConcurrentHashMap<>();

    public ImageMirrors(HttpFetcher fetcher) {
        this.fetcher = fetcher;
    }

    public boolean alive(String host) {
        String h = host.toLowerCase(Locale.ROOT);
        Long until = deadUntil.get(h);
        if (until == null) {
            return true;
        }
        if (System.currentTimeMillis() > until) {
            deadUntil.remove(h);
            return true;
        }
        return false;
    }

    public void markDead(String host, String reason) {
        String h = host.toLowerCase(Locale.ROOT);
        deadUntil.put(h, System.currentTimeMillis() + DEAD_TTL_MS);
        log.warn("图床 {} 暂时拉黑 {} 秒：{}", h, DEAD_TTL_MS / 1000, reason);
    }

    public void markAlive(String host) {
        String h = host.toLowerCase(Locale.ROOT);
        deadUntil.remove(h);
        lastGoodAt.put(h, System.currentTimeMillis());
    }

    /** 启动探测成功：只清掉黑名单，不计入「最近成功」（否则会把声明顺序的优先级打乱）。 */
    public void probeAlive(String host) {
        deadUntil.remove(host.toLowerCase(Locale.ROOT));
    }

    /** 最近成功过的 host 优先，其余按 MIRROR_HOSTS 声明顺序。 */
    private List<String> orderedHosts() {
        List<String> hosts = new ArrayList<>(MIRROR_HOSTS);
        hosts.sort((a, b) -> Long.compare(lastGoodAt.getOrDefault(b, 0L), lastGoodAt.getOrDefault(a, 0L)));
        return hosts;
    }

    /**
     * 给出取图候选地址链。
     *
     * @param url  原始地址（lolicon / pixiv.net 返回）
     * @param pid  作品 ID（可为空）
     * @param page 页索引（0 表示第一张）
     */
    public List<String> candidates(String url, String pid, int page) {
        Set<String> out = new LinkedHashSet<>();
        String path = pathOf(url);
        // 1) 原始地址（lolicon 的 .../img-master/..._master1200.jpg 只有几百 KB，通常最快）
        if (url != null && !url.isBlank() && alive(HttpFetcher.hostOf(url))) {
            out.add(url);
        }
        // 2) {pid} 简写（pixiv.re 上的原图，文件大、但可用性最高）
        if (pid != null && pid.matches("\\d{1,12}")) {
            String mirror = firstAliveMirror();
            if (mirror != null) {
                if (page <= 0) {
                    out.add("https://" + mirror + "/" + pid + ".png");
                    out.add("https://" + mirror + "/" + pid + ".jpg");
                } else {
                    out.add("https://" + mirror + "/" + pid + "-" + (page + 1) + ".png");
                }
            }
        }
        // 3) 原始地址兜底（host 被拉黑时也让请求有机会成功）
        if (url != null && !url.isBlank()) {
            out.add(url);
        }
        // 3) 同路径换反代 host
        if (!path.isEmpty()) {
            for (String h : orderedHosts()) {
                if (!alive(h)) {
                    continue;
                }
                out.add("https://" + h + path);
            }
        }
        List<String> aliveOnly = new ArrayList<>();
        List<String> deadOnes = new ArrayList<>();
        for (String c : out) {
            if (alive(HttpFetcher.hostOf(c))) {
                aliveOnly.add(c);
            } else {
                deadOnes.add(c);
            }
        }
        // 全都被拉黑时，至少把原始地址还回去，别让请求直接失败
        if (aliveOnly.isEmpty()) {
            return deadOnes.isEmpty() ? new ArrayList<>(out) : deadOnes;
        }
        return aliveOnly;
    }

    private String firstAliveMirror() {
        for (String h : orderedHosts()) {
            if (alive(h)) {
                return h;
            }
        }
        return null;
    }

    private static String pathOf(String url) {
        if (url == null || url.isBlank()) {
            return "";
        }
        try {
            URI u = URI.create(url);
            String p = u.getRawPath();
            return p == null ? "" : p;
        } catch (RuntimeException e) {
            return "";
        }
    }

    /** 启动后异步探一次各反代（超时 5 秒），先把挂掉的拉黑，避免首屏每张图都等超时。 */
    @EventListener(ApplicationReadyEvent.class)
    public void warmup() {
        Thread t = new Thread(() -> {
            for (String h : MIRROR_HOSTS) {
                long ms = fetcher.probe("https://" + h + "/", "", Duration.ofSeconds(5));
                if (ms >= 0) {
                    probeAlive(h);
                    log.info("图床 {} 可用（{} ms）", h, ms);
                } else {
                    markDead(h, "启动探测不通");
                }
            }
        }, "image-mirror-warmup");
        t.setDaemon(true);
        t.start();
    }
}
