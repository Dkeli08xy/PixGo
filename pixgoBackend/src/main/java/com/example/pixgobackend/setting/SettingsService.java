package com.example.pixgobackend.setting;

import com.example.pixgobackend.common.BizException;
import com.example.pixgobackend.config.JsonStore;
import com.example.pixgobackend.pixiv.RatingService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** 设置存在 data/store/settings.json，读写都是一次小文件操作。 */
@Service
public class SettingsService {

    private static final Logger log = LoggerFactory.getLogger(SettingsService.class);
    private static final String FILE = "settings.json";
    private static final int MAX_KEYWORD_LEN = 60;
    private static final int MAX_KEYWORDS = 50;

    private final JsonStore store;

    public SettingsService(JsonStore store) {
        this.store = store;
    }

    public SettingsEntity get() {
        SettingsEntity e = store.read(FILE, SettingsEntity.class);
        if (e == null) {
            e = new SettingsEntity();
            store.write(FILE, e);
        }
        if (e.sourceMode == null || e.sourceMode.isBlank()) {
            e.sourceMode = "auto";
        }
        if (e.keywords == null) {
            e.keywords = new ArrayList<>();
        }
        if (e.tags == null) {
            e.tags = new ArrayList<>();
        }
        if (e.allowedRatings == null || e.allowedRatings.isEmpty()) {
            e.allowedRatings = new LinkedHashSet<>(Set.of(RatingService.SAFE));
        }
        if (e.fetchCount <= 0) {
            e.fetchCount = 10;
        }
        return e;
    }

    public SettingsDto toDto(SettingsEntity e) {
        SettingsDto d = new SettingsDto();
        d.proxyUrl = e.proxyUrl;
        d.pixivCookie = e.pixivCookie;
        d.keywords = e.keywords;
        d.tags = e.tags;
        d.fetchCount = e.fetchCount;
        d.ratings = RatingService.toTokens(e.allowedRatings);
        d.excludeAI = e.excludeAI;
        d.includeGif = e.includeGif;
        d.gifOnly = e.gifOnly;
        d.gifMaxWidth = e.gifMaxWidth;
        d.gifDefaultDelay = e.gifDefaultDelay;
        d.avoidSeen = e.avoidSeen;
        d.ugoiraMetaTemplate = e.ugoiraTemplate();
        return d;
    }

    public SettingsDto save(SettingsDto dto) {
        SettingsEntity cur = get();
        SettingsEntity next = new SettingsEntity();
        next.id = 1;
        // 数据源策略界面上已固定 auto，这里不接受前端覆盖
        next.sourceMode = cur.sourceMode;
        next.proxyUrl = normalizeProxy(dto.proxyUrl, cur.proxyUrl);
        next.pixivCookie = dto.pixivCookie == null ? cur.pixivCookie : dto.pixivCookie.trim();
        if (next.pixivCookie.length() > 1900) {
            throw new BizException("Cookie 太长（上限 1900 字符）");
        }
        // keywords / tags 传 null = 保持原值，传空数组 = 清空（两者互相独立）
        next.keywords = dto.keywords == null ? new ArrayList<>(cur.keywords) : cleanKeywords(dto.keywords);
        next.tags = dto.tags == null ? new ArrayList<>(cur.tags) : cleanKeywords(dto.tags);
        next.fetchCount = clamp(dto.fetchCount <= 0 ? cur.fetchCount : dto.fetchCount, 1, 50, "一次拉图数量");
        Set<Integer> ratings = RatingService.parseTokens(dto.ratings);
        if (ratings.isEmpty()) {
            if (dto.ratings != null && !dto.ratings.isEmpty()) {
                throw new BizException("分级取值不认识：" + dto.ratings + "（可选 safe / r18 / r18g）");
            }
            ratings = cur.allowedRatings;
        }
        next.allowedRatings = ratings;
        next.excludeAI = keep(dto.excludeAI, cur.excludeAI);
        next.includeGif = keep(dto.includeGif, cur.includeGif);
        next.gifOnly = keep(dto.gifOnly, cur.gifOnly) && next.includeGif;
        next.gifMaxWidth = clamp(dto.gifMaxWidth <= 0 ? cur.gifMaxWidth : dto.gifMaxWidth, 160, 1920, "动图最大宽度");
        next.gifDefaultDelay = clamp(dto.gifDefaultDelay <= 0 ? cur.gifDefaultDelay : dto.gifDefaultDelay, 20, 1000,
                "动图默认帧时长");
        next.avoidSeen = keep(dto.avoidSeen, cur.avoidSeen);
        next.ugoiraMetaTemplate = (dto.ugoiraMetaTemplate == null || dto.ugoiraMetaTemplate.isBlank())
                ? cur.ugoiraTemplate() : dto.ugoiraMetaTemplate.trim();
        requireHttpUrl(next.ugoiraMetaTemplate.replace("{pid}", "1"), "动图元信息地址");
        if (!next.ugoiraMetaTemplate.contains("{pid}")) {
            throw new BizException("动图元信息地址里必须包含 {pid} 占位符");
        }

        store.write(FILE, next);
        log.info("设置已更新：分级={} 数量={} AI={} 动图={} 关键词={} 标签={}",
                RatingService.joinTokens(next.allowedRatings), next.fetchCount, next.excludeAI ? "排除" : "包含",
                next.includeGif ? (next.gifOnly ? "仅动图" : "允许") : "关闭", next.keywords, next.tags);
        return toDto(get());
    }

    private static boolean keep(Boolean val, boolean cur) {
        return val == null ? cur : val;
    }

    private static String normalizeProxy(String raw, String cur) {
        String v = raw == null ? (cur == null ? "" : cur) : raw.trim();
        if (v.isEmpty()) {
            return "";
        }
        String probe = v.contains("://") ? v : "http://" + v;
        if (!probe.startsWith("http://") && !probe.startsWith("https://")) {
            throw new BizException("代理只支持 http://（如 http://127.0.0.1:7890）");
        }
        requireHttpUrl(probe, "代理地址");
        if (v.length() > 200) {
            throw new BizException("代理地址太长");
        }
        return v;
    }

    private static void requireHttpUrl(String url, String what) {
        if (url == null || url.isBlank()) {
            return;
        }
        String u = url.trim().toLowerCase(Locale.ROOT);
        if (!u.startsWith("http://") && !u.startsWith("https://")) {
            throw new BizException(what + "必须以 http:// 或 https:// 开头：" + url);
        }
    }

    private static int clamp(int v, int min, int max, String what) {
        if (v < min || v > max) {
            throw new BizException(what + " 需要在 " + min + " ~ " + max + " 之间");
        }
        return v;
    }

    public static List<String> cleanKeywords(List<String> raw) {
        List<String> out = new ArrayList<>();
        if (raw == null) {
            return out;
        }
        for (String s : raw) {
            if (s == null) {
                continue;
            }
            String v = s.trim().replaceAll("\\s+", " ");
            if (v.isEmpty()) {
                continue;
            }
            if (v.length() > MAX_KEYWORD_LEN) {
                v = v.substring(0, MAX_KEYWORD_LEN);
            }
            if (!out.contains(v)) {
                out.add(v);
            }
            if (out.size() >= MAX_KEYWORDS) {
                break;
            }
        }
        return out;
    }
}
