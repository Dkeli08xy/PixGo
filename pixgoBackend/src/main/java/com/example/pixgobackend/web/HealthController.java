package com.example.pixgobackend.web;

import com.example.pixgobackend.common.ApiResponse;
import com.example.pixgobackend.config.AppPaths;
import com.example.pixgobackend.config.JsonStore;
import com.example.pixgobackend.config.PixgoVersion;
import com.example.pixgobackend.net.HttpFetcher;
import com.example.pixgobackend.pixiv.RatingService;
import com.example.pixgobackend.pixiv.StateRepository;
import com.example.pixgobackend.setting.SettingsEntity;
import com.example.pixgobackend.setting.SettingsService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

@RestController
public class HealthController {

    private final JsonStore store;
    private final SettingsService settings;
    private final StateRepository state;
    private final AppPaths paths;
    private final HttpFetcher fetcher;
    private final int port;

    public HealthController(JsonStore store, SettingsService settings, StateRepository state,
                            AppPaths paths, HttpFetcher fetcher,
                            @Value("${server.port:8080}") int port) {
        this.store = store;
        this.settings = settings;
        this.state = state;
        this.paths = paths;
        this.fetcher = fetcher;
        this.port = port;
    }

    @GetMapping("/api/health")
    public ApiResponse<Map<String, Object>> health(@RequestParam(defaultValue = "0") int probe) {
        Map<String, Object> m = new LinkedHashMap<>();
        boolean ok = store.ping();
        m.put("ok", ok);
        m.put("version", PixgoVersion.current());
        m.put("port", port);
        // db / schemaReady 沿用旧键名，含义改成「本地 JSON 存储可用 / 存储已就绪」
        m.put("db", ok);
        m.put("schemaReady", ok);
        if (store.lastError() != null) {
            m.put("dbError", store.lastError());
        }
        m.put("dataDir", paths.dataDir().toString());
        m.put("storeDir", store.dir().toString());
        if (ok) {
            SettingsEntity s = settings.get();
            Map<String, Object> cfg = new LinkedHashMap<>();
            cfg.put("sourceMode", s.sourceMode);
            cfg.put("proxy", s.proxy().isEmpty() ? "（未配置）" : s.proxy());
            cfg.put("keywords", s.keywords);
            cfg.put("tags", s.tags);
            cfg.put("fetchCount", s.fetchCount);
            cfg.put("ratings", RatingService.toTokens(s.allowedRatings));
            cfg.put("excludeAI", s.excludeAI);
            cfg.put("includeGif", s.includeGif);
            cfg.put("gifOnly", s.gifOnly);
            m.put("settings", cfg);
            m.put("seen", state.seenCount());
            m.put("dead", state.deadCount());
        }
        if (probe == 1) {
            String proxy = ok ? settings.get().proxy() : "";
            Map<String, Object> p = new LinkedHashMap<>();
            long lolicon = fetcher.probe(SettingsEntity.DEFAULT_API_BASE, proxy, Duration.ofSeconds(8));
            p.put("loliconMs", lolicon);
            p.put("loliconOk", lolicon >= 0);
            long pixivMs = fetcher.probe("https://www.pixiv.net/", proxy, Duration.ofSeconds(8));
            p.put("pixivMs", pixivMs);
            p.put("pixivOk", pixivMs >= 0);
            long reMs = fetcher.probe("https://pixiv.re/", proxy, Duration.ofSeconds(8));
            p.put("pixivReMs", reMs);
            p.put("pixivReOk", reMs >= 0);
            if (pixivMs < 0) {
                p.put("pixivHint", "pixiv.net 直连不通：大陆网络需要代理，且动图合成依赖 pixiv.net");
            }
            m.put("probe", p);
        }
        return ApiResponse.ok(m);
    }
}
