package com.example.pixgobackend.fetch;

import com.example.pixgobackend.common.BizException;
import com.example.pixgobackend.pixiv.LoliconClient;
import com.example.pixgobackend.pixiv.PixivClient;
import com.example.pixgobackend.pixiv.PixivItem;
import com.example.pixgobackend.pixiv.RatingService;
import com.example.pixgobackend.pixiv.StateRepository;
import com.example.pixgobackend.pixiv.Tags;
import com.example.pixgobackend.setting.SettingsEntity;
import com.example.pixgobackend.setting.SettingsService;
import com.example.pixgobackend.tag.TagTreeService;
import tools.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 拉图主流程。关键词（keyword，模糊）与标签（tag，精确、可多选）互相独立：
 * 传了标签就按「同时包含」搜，传了关键词就按模糊搜，两个都给时接口按「且」处理；
 * 两个都不给就从设置里随机挑一个（标签优先）。
 */
@Service
public class FetchService {

    private static final Logger log = LoggerFactory.getLogger(FetchService.class);

    private final SettingsService settings;
    private final LoliconClient lolicon;
    private final PixivClient pixiv;
    private final StateRepository state;
    private final TagTreeService tree;
    private final ObjectMapper json;

    /** lolicon 限流很凶（连续请求直接 429），这里保证两次调用至少间隔 1.1 秒。 */
    private static final long LOLICON_MIN_GAP_MS = 1100L;
    private final Object rateLock = new Object();
    private long lastLoliconCall = 0L;

    public FetchService(SettingsService settings, LoliconClient lolicon, PixivClient pixiv,
                        StateRepository state, TagTreeService tree, ObjectMapper json) {
        this.settings = settings;
        this.lolicon = lolicon;
        this.pixiv = pixiv;
        this.state = state;
        this.tree = tree;
        this.json = json;
    }

    public Map<String, Object> fetch(FetchRequest req) {
        if (req == null) {
            req = new FetchRequest();
        }
        long t0 = System.currentTimeMillis();
        SettingsEntity s = settings.get();

        List<String> tags = LoliconClient.cleanTags(req.tags);
        String keyword = req.keyword == null ? "" : req.keyword.trim();
        if (tags.isEmpty() && keyword.isEmpty()) {
            // 都没指定：标签优先，其次关键词（都从设置里随机挑一个）
            tags = pickRandom(LoliconClient.cleanTags(s.tags));
            if (tags.isEmpty()) {
                keyword = pickRandom(SettingsService.cleanKeywords(s.keywords)).stream().findFirst().orElse("");
            }
        }
        if (tags.isEmpty() && keyword.isEmpty()) {
            throw new BizException("还没有关键词和标签：请先在设置页添加至少一个标签或关键词");
        }
        String label = tags.isEmpty() ? keyword : Tags.join(tags);

        int count = clamp(req.count == null || req.count <= 0 ? s.fetchCount : req.count, 1, 50);
        Set<Integer> allowed = (req.ratings == null || req.ratings.isEmpty())
                ? new LinkedHashSet<>(s.allowedRatings) : RatingService.parseTokens(req.ratings);
        if (allowed.isEmpty()) {
            throw new BizException("分级取值不认识，可选 safe / r18 / r18g");
        }
        boolean excludeAI = req.excludeAI == null ? s.excludeAI : req.excludeAI;
        boolean includeGif = req.includeGif == null ? s.includeGif : req.includeGif;
        boolean gifOnly = (req.gifOnly == null ? s.gifOnly : req.gifOnly) && includeGif;
        boolean avoidSeen = req.avoidSeen == null ? s.avoidSeen : req.avoidSeen;
        String source = (req.sourceMode == null || req.sourceMode.isBlank()) ? s.sourceMode : req.sourceMode.trim();

        Set<String> seen = avoidSeen ? state.seenPids() : Set.of();
        state.purgeDead();
        Set<String> dead = state.deadPids();

        List<PixivItem> picked = new ArrayList<>();
        Set<String> pickedKeys = new HashSet<>();
        List<String> warnings = new ArrayList<>();
        Map<String, Integer> skipped = new LinkedHashMap<>();
        skipped.put("seen", 0);
        skipped.put("dead", 0);
        skipped.put("rating", 0);
        skipped.put("ai", 0);
        skipped.put("gif", 0);
        skipped.put("tag", 0);
        skipped.put("dup", 0);

        int scanned = 0;
        String usedSource = "";
        String lastError = "";
        // 单轮多要点（接口单次上限 20），但别超过接口能力
        int perRound = Math.min(LoliconClient.MAX_NUM, Math.max(10, count * 2));

        for (int round = 1; round <= 4 && picked.size() < count; round++) {
            if (round > 1) {
                // 上一轮筛掉的太多，说明要多翻几页；两轮之间歇一下，避免 429
                sleepQuietly(600);
            }
            List<PixivItem> batch = null;
            String roundSource = null;
            try {
                if ("pixiv".equals(source)) {
                    batch = pixiv.search(s, keyword, tags, round, gifOnly ? "ugoira" : "all");
                    roundSource = "pixiv";
                } else if ("lolicon".equals(source)) {
                    batch = loliconSearch(s, tags, keyword, perRound, round, allowed, excludeAI);
                    roundSource = "lolicon";
                } else {
                    // auto：内置接口优先（大陆免代理），动图则先试 pixiv
                    if (gifOnly) {
                        try {
                            batch = pixiv.search(s, keyword, tags, round, "ugoira");
                            roundSource = "pixiv";
                        } catch (RuntimeException e) {
                            lastError = e.getMessage();
                            batch = loliconSearch(s, tags, keyword, perRound, round, allowed, excludeAI);
                            roundSource = "lolicon";
                        }
                    } else {
                        try {
                            batch = loliconSearch(s, tags, keyword, perRound, round, allowed, excludeAI);
                            roundSource = "lolicon";
                        } catch (RuntimeException e) {
                            lastError = e.getMessage();
                            batch = pixiv.search(s, keyword, tags, round, "all");
                            roundSource = "pixiv";
                        }
                    }
                }
            } catch (RuntimeException e) {
                lastError = e.getMessage();
                log.warn("第 {} 轮拉图失败：{}", round, lastError);
                break;
            }
            if (batch == null || batch.isEmpty()) {
                continue;
            }
            if (usedSource.isEmpty()) {
                usedSource = roundSource;
            }
            for (PixivItem it : batch) {
                if (picked.size() >= count) {
                    break;
                }
                scanned++;
                if (!Tags.hasAll(it.tags, tags)) {
                    // 多标签要求「同时包含」：pixiv 只能按第一个标签搜，靠这里兜底
                    bump(skipped, "tag");
                    continue;
                }
                if (dead.contains(it.pid)) {
                    bump(skipped, "dead");
                    continue;
                }
                if (!allowed.contains(it.rating)) {
                    bump(skipped, "rating");
                    continue;
                }
                if (excludeAI && it.ai) {
                    bump(skipped, "ai");
                    continue;
                }
                if (!includeGif && it.gif) {
                    bump(skipped, "gif");
                    continue;
                }
                if (gifOnly && !it.gif) {
                    bump(skipped, "gif");
                    continue;
                }
                if (avoidSeen && seen.contains(it.pid)) {
                    bump(skipped, "seen");
                    continue;
                }
                String key = it.pid + "#" + it.page;
                if (!pickedKeys.add(key)) {
                    bump(skipped, "dup");
                    continue;
                }
                picked.add(it);
            }
        }

        if (picked.isEmpty()) {
            if (!lastError.isEmpty()) {
                warnings.add(lastError);
            }
            warnings.add("本次扫描 " + scanned + " 张，没有符合条件的作品：去重跳过 " + skipped.get("seen")
                    + " 张、分级跳过 " + skipped.get("rating") + " 张、AI 过滤 " + skipped.get("ai")
                    + " 张、动图过滤 " + skipped.get("gif") + " 张、标签不符 " + skipped.get("tag")
                    + " 张。可以放宽条件或清空已推送记录后重试。");
            if (skipped.get("tag") > 0 && tags.size() > 1) {
                warnings.add("多标签是「同时包含」：标签越多越难命中，试试减到 2 个标签。");
            }
            if (gifOnly) {
                warnings.add("动图（ugoira）只能从 pixiv.net 取，需要先在设置里配置可用代理；"
                        + "内置的 lolicon 接口基本不返回动图。");
            }
        }
        if (avoidSeen) {
            for (PixivItem it : picked) {
                state.markSeen(it, label);
            }
        }
        // 标签树：把这批图片自带的标签，以及本次查询用的标签/关键词都收进去
        collectTags(picked, tags, keyword);

        List<Map<String, Object>> views = new ArrayList<>();
        List<Map<String, Object>> cacheViews = new ArrayList<>();
        for (PixivItem it : picked) {
            views.add(it.toView());
            cacheViews.add(it.toCacheView());
        }
        String itemsJson = "[]";
        try {
            itemsJson = json.writeValueAsString(cacheViews);
        } catch (Exception e) {
            log.warn("序列化拉图记录失败：{}", e.getMessage());
        }
        try {
            state.logFetch(keyword, Tags.join(tags), count, scanned, picked.size(),
                    RatingService.joinTokens(allowed), excludeAI, includeGif, itemsJson);
        } catch (RuntimeException e) {
            log.warn("写拉图记录失败：{}", e.getMessage());
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("keyword", keyword);
        out.put("tags", tags);
        out.put("tagText", Tags.join(tags));
        out.put("label", label);
        out.put("source", usedSource.isEmpty() ? source : usedSource);
        out.put("requested", count);
        out.put("scanned", scanned);
        out.put("returned", picked.size());
        out.put("ratings", RatingService.toTokens(allowed));
        out.put("excludeAI", excludeAI);
        out.put("includeGif", includeGif);
        out.put("gifOnly", gifOnly);
        out.put("avoidSeen", avoidSeen);
        out.put("filtered", skipped);
        out.put("elapsedMs", System.currentTimeMillis() - t0);
        out.put("warnings", warnings);
        out.put("items", views);
        return out;
    }

    /** 把标签写进标签树。失败只记日志，绝不影响拉图结果。 */
    private void collectTags(List<PixivItem> picked, List<String> tags, String keyword) {
        try {
            Set<String> found = new LinkedHashSet<>();
            for (PixivItem it : picked) {
                if (it.tags != null) {
                    found.addAll(it.tags);
                }
            }
            tree.record(found, "image");
            tree.record(tags, "tag");
            if (keyword != null && !keyword.isBlank()) {
                tree.record(List.of(keyword), "keyword");
            }
        } catch (RuntimeException e) {
            log.debug("收集标签失败：{}", e.getMessage());
        }
    }

    /** 带全局限速的 lolicon 调用。 */
    private List<PixivItem> loliconSearch(SettingsEntity s, List<String> tags, String keyword, int num, int page,
                                          Set<Integer> allowed, boolean excludeAI) {
        synchronized (rateLock) {
            long wait = LOLICON_MIN_GAP_MS - (System.currentTimeMillis() - lastLoliconCall);
            if (wait > 0) {
                sleepQuietly(wait);
            }
            lastLoliconCall = System.currentTimeMillis();
        }
        return lolicon.search(s, tags, keyword, num, page, allowed, excludeAI);
    }

    private static void sleepQuietly(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void bump(Map<String, Integer> m, String k) {
        m.merge(k, 1, Integer::sum);
    }

    /** 从设置列表里随机挑一个（返回单元素列表，方便和 tags 统一处理）。 */
    private static List<String> pickRandom(List<String> values) {
        if (values == null || values.isEmpty()) {
            return new ArrayList<>();
        }
        List<String> one = new ArrayList<>(1);
        one.add(values.get(ThreadLocalRandom.current().nextInt(values.size())));
        return one;
    }

    private static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }
}
