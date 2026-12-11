package com.example.pixgobackend.tag;

import com.example.pixgobackend.config.JsonStore;
import com.example.pixgobackend.pixiv.StateRepository;
import com.example.pixgobackend.setting.SettingsEntity;
import com.example.pixgobackend.setting.SettingsService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 标签树：data/store/tags.json 里只有「标签原文 + 出现次数」，各种模糊写法（拼音 / 罗马字 / 首字母）
 * 由 {@link TagTree} 现算，不落盘——省事、不会脏，标签量级也完全撑得住。
 */
@Service
public class TagTreeService {

    private static final Logger log = LoggerFactory.getLogger(TagTreeService.class);
    private static final String FILE = "tags.json";

    /** 缓存 30 秒，避免每次输入提示都读一遍文件。 */
    private static final long CACHE_TTL_MS = 30_000L;

    private static final int MAX_TAG_LEN = 120;
    private static final int MAX_BATCH = 200;
    private static final int DEFAULT_LIMIT = 12;
    private static final int MAX_LIMIT = 50;

    private final JsonStore store;
    private final SettingsService settings;
    private final StateRepository state;

    private volatile List<TagTree.Entry> cache = List.of();
    private volatile long cacheAt = 0L;

    public TagTreeService(JsonStore store, SettingsService settings, StateRepository state) {
        this.store = store;
        this.settings = settings;
        this.state = state;
    }

    // ------------------------------------------------------------ 读

    /** 全部标签，按标签名 ASCII 升序。 */
    public List<Map<String, Object>> all() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (TagTree.Entry e : entries()) {
            out.add(view(e));
        }
        out.sort(Comparator.comparing(m -> String.valueOf(m.get("tag"))));
        return out;
    }

    /** 输入提示：分数降序 → 出现次数降序 → 标签升序。 */
    public List<Map<String, Object>> suggest(String raw, int limit) {
        String q = TagTree.query(raw);
        int max = limit <= 0 ? DEFAULT_LIMIT : Math.min(limit, MAX_LIMIT);
        List<TagTree.Entry> list = entries();
        if (q.isEmpty()) {
            List<TagTree.Entry> hot = new ArrayList<>(list);
            hot.sort(Comparator.comparing(TagTree.Entry::uses).reversed()
                    .thenComparing(TagTree.Entry::tag));
            return slice(hot, max, 0);
        }
        List<int[]> scored = new ArrayList<>(list.size());
        for (int i = 0; i < list.size(); i++) {
            int s = list.get(i).score(q);
            if (s >= 0) {
                scored.add(new int[]{i, s});
            }
        }
        scored.sort((a, b) -> {
            if (a[1] != b[1]) {
                return b[1] - a[1];
            }
            TagTree.Entry ea = list.get(a[0]);
            TagTree.Entry eb = list.get(b[0]);
            if (ea.uses() != eb.uses()) {
                return eb.uses() - ea.uses();
            }
            return ea.tag().compareTo(eb.tag());
        });
        List<Map<String, Object>> out = new ArrayList<>();
        for (int[] pair : scored) {
            if (out.size() >= max) {
                break;
            }
            Map<String, Object> m = view(list.get(pair[0]));
            m.put("score", pair[1]);
            out.add(m);
        }
        return out;
    }

    /** 现在有多少个标签。 */
    public int count() {
        return entries().size();
    }

    // ------------------------------------------------------------ 写

    /** 新增一个标签（已存在就次数 +1）。返回 1 表示新增、0 表示已存在。 */
    public synchronized int add(String rawTag, String source) {
        String tag = clean(rawTag);
        if (tag.isEmpty()) {
            return 0;
        }
        TagFile f = load();
        boolean exists = upsert(f, List.of(tag), source);
        save(f);
        return exists ? 0 : 1;
    }

    /** 批量记录一批标签（拉图后把图片标签和查询条件都收进来）。返回实际写入的条数。 */
    public synchronized int record(Collection<String> tags, String source) {
        Set<String> clean = new LinkedHashSet<>();
        if (tags != null) {
            for (String t : tags) {
                String c = clean(t);
                if (!c.isEmpty()) {
                    clean.add(c);
                }
                if (clean.size() >= MAX_BATCH) {
                    break;
                }
            }
        }
        if (clean.isEmpty()) {
            return 0;
        }
        TagFile f = load();
        upsert(f, new ArrayList<>(clean), source);
        save(f);
        return clean.size();
    }

    public synchronized boolean delete(String rawTag) {
        String tag = clean(rawTag);
        if (tag.isEmpty()) {
            return false;
        }
        TagFile f = load();
        boolean removed = f.tags.removeIf(r -> tag.equals(r.tag));
        if (removed) {
            save(f);
        }
        return removed;
    }

    /** 累加出现次数（不存在则新增）；返回 true 表示原本就存在。 */
    private boolean upsert(TagFile f, List<String> tags, String source) {
        String src = source == null || source.isBlank() ? "image" : source.trim();
        boolean anyExists = false;
        for (String t : tags) {
            TagRow row = null;
            for (TagRow r : f.tags) {
                if (t.equals(r.tag)) {
                    row = r;
                    break;
                }
            }
            if (row == null) {
                row = new TagRow();
                row.tag = t;
                row.source = src;
                f.tags.add(row);
            } else {
                anyExists = true;
            }
            row.uses = row.uses + 1;
        }
        return anyExists && tags.size() == 1;
    }

    private void invalidate() {
        cacheAt = 0L;
    }

    // ------------------------------------------------------------ 内部

    private List<TagTree.Entry> entries() {
        long now = System.currentTimeMillis();
        if (cacheAt != 0L && now - cacheAt < CACHE_TTL_MS) {
            return cache;
        }
        synchronized (this) {
            if (cacheAt != 0L && System.currentTimeMillis() - cacheAt < CACHE_TTL_MS) {
                return cache;
            }
            List<TagTree.Entry> list = new ArrayList<>();
            for (TagRow r : load().tags) {
                if (r.tag == null || r.tag.isBlank()) {
                    continue;
                }
                list.add(TagTree.entry(r.tag, r.uses, r.source));
            }
            list.sort(Comparator.comparing(TagTree.Entry::tag));
            cache = list;
            cacheAt = System.currentTimeMillis();
            return cache;
        }
    }

    private static List<Map<String, Object>> slice(List<TagTree.Entry> list, int max, int score) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (TagTree.Entry e : list) {
            if (out.size() >= max) {
                break;
            }
            Map<String, Object> m = view(e);
            if (score > 0) {
                m.put("score", score);
            }
            out.add(m);
        }
        return out;
    }

    private static Map<String, Object> view(TagTree.Entry e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("tag", e.tag());
        m.put("uses", e.uses());
        m.put("source", e.source());
        return m;
    }

    /** 清洗单个标签：去首尾空白、空白压缩、截断超长。 */
    public static String clean(String raw) {
        if (raw == null) {
            return "";
        }
        String s = raw.replace('\u3000', ' ').replaceAll("\\s+", " ").trim();
        if (s.length() > MAX_TAG_LEN) {
            s = s.substring(0, MAX_TAG_LEN).trim();
        }
        return s;
    }

    /**
     * 首次启动时用「设置里的标签/关键词 + 历史拉图的标签」播种，
     * 否则用户第一次打开画廊时输入提示是空的。
     */
    @EventListener(ApplicationReadyEvent.class)
    public synchronized void seedFromHistory() {
        try {
            TagFile f = load();
            if (!f.tags.isEmpty()) {
                return;
            }
            Set<String> seed = new LinkedHashSet<>();
            SettingsEntity s = settings.get();
            if (s != null) {
                seed.addAll(SettingsService.cleanKeywords(s.tags));
                seed.addAll(SettingsService.cleanKeywords(s.keywords));
            }
            seed.addAll(state.historyTags());
            for (String t : seed) {
                String c = clean(t);
                if (c.isEmpty()) {
                    continue;
                }
                TagRow row = new TagRow();
                row.tag = c;
                row.uses = 1;
                row.source = "seed";
                f.tags.add(row);
            }
            if (f.tags.isEmpty()) {
                return;
            }
            save(f);
            log.info("标签树初始化：从设置与历史记录播种 {} 个标签", f.tags.size());
        } catch (RuntimeException e) {
            log.warn("标签树播种失败：{}", e.getMessage());
        }
    }

    /** 供调试用：把查询串的各种写法打出来（日志级别 info 才看得到）。 */
    public void debugQuery(String raw) {
        if (!log.isInfoEnabled()) {
            return;
        }
        String norm = TagTree.normalize(raw);
        log.info("标签查询 '{}' → 归一化 '{}'、罗马字 '{}'、拼音 '{}'、缩写 '{}'",
                raw, norm, TagTree.romanize(norm).toLowerCase(Locale.ROOT),
                TagTree.entry(norm, 0, "debug").tokens(), TagTree.query(raw));
    }

    // ------------------------------------------------------------ 文件结构

    public static class TagRow {
        public String tag;
        public int uses = 1;
        public String source = "image";
    }

    public static class TagFile {
        public List<TagRow> tags = new ArrayList<>();
    }

    private TagFile load() {
        TagFile f = store.read(FILE, TagFile.class);
        if (f == null) {
            f = new TagFile();
        }
        if (f.tags == null) {
            f.tags = new ArrayList<>();
        }
        return f;
    }

    private void save(TagFile f) {
        store.write(FILE, f);
        invalidate();
    }
}
