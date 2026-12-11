package com.example.pixgobackend.pixiv;

import com.example.pixgobackend.config.JsonStore;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 已推送过的 PID（去重）、取图失败的 PID（临时拉黑）、拉图历史，全部存在 data/store/state.json。
 * 单用户本地应用，直接整文件读写即可；历史只保留最近 {@link #MAX_LOG} 条，避免文件无限增长。
 */
@Repository
public class StateRepository {

    private static final String FILE = "state.json";
    private static final int MAX_LOG = 200;
    private static final int MAX_ITEMS_JSON = 20_000;
    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final JsonStore store;

    public StateRepository(JsonStore store) {
        this.store = store;
    }

    public synchronized Set<String> seenPids() {
        Set<String> set = new HashSet<>();
        for (Seen s : load().seen) {
            if (s.pid != null && !s.pid.isBlank()) {
                set.add(s.pid);
            }
        }
        return set;
    }

    public synchronized void markSeen(PixivItem it, String keyword) {
        if (it == null || it.pid == null || it.pid.isBlank()) {
            return;
        }
        StateFile f = load();
        for (Seen s : f.seen) {
            if (it.pid.equals(s.pid)) {
                return;
            }
        }
        Seen s = new Seen();
        s.pid = it.pid;
        s.keyword = keyword == null ? "" : keyword;
        s.title = truncate(it.title, 200);
        s.firstSeen = LocalDateTime.now().format(TS);
        f.seen.add(s);
        save(f);
    }

    public synchronized Set<String> deadPids() {
        long now = System.currentTimeMillis();
        Set<String> set = new HashSet<>();
        for (Dead d : load().dead) {
            if (d.pid != null && !d.pid.isBlank() && (d.expiresAt <= 0 || d.expiresAt > now)) {
                set.add(d.pid);
            }
        }
        return set;
    }

    public synchronized void markDead(String pid, String reason, int ttlHours) {
        if (pid == null || pid.isBlank()) {
            return;
        }
        StateFile f = load();
        Dead d = null;
        for (Dead x : f.dead) {
            if (pid.equals(x.pid)) {
                d = x;
                break;
            }
        }
        if (d == null) {
            d = new Dead();
            d.pid = pid;
            f.dead.add(d);
        }
        d.reason = truncate(reason, 200);
        d.markedAt = System.currentTimeMillis();
        d.expiresAt = ttlHours <= 0 ? 0L : d.markedAt + ttlHours * 3_600_000L;
        save(f);
    }

    public synchronized int seenCount() {
        return load().seen.size();
    }

    public synchronized int deadCount() {
        long now = System.currentTimeMillis();
        int n = 0;
        for (Dead d : load().dead) {
            if (d.expiresAt <= 0 || d.expiresAt > now) {
                n++;
            }
        }
        return n;
    }

    public synchronized void resetSeen() {
        StateFile f = load();
        f.seen = new ArrayList<>();
        save(f);
    }

    public synchronized void purgeDead() {
        long now = System.currentTimeMillis();
        StateFile f = load();
        f.dead.removeIf(d -> d.expiresAt > 0 && d.expiresAt <= now);
        save(f);
    }

    public synchronized void logFetch(String keyword, String tags, int requested, int scanned, int returned,
                                      String ratings, boolean excludeAI, boolean includeGif, String itemsJson) {
        StateFile f = load();
        LogEntry e = new LogEntry();
        e.id = f.nextLogId;
        f.nextLogId = f.nextLogId + 1;
        e.keyword = keyword;
        e.tags = truncate(tags, 500);
        e.requested = requested;
        e.scanned = scanned;
        e.returned = returned;
        e.ratings = ratings;
        e.excludeAI = excludeAI;
        e.includeGif = includeGif;
        e.itemsJson = truncate(itemsJson, MAX_ITEMS_JSON);
        e.createdAt = LocalDateTime.now().format(TS);
        f.log.add(e);
        if (f.log.size() > MAX_LOG) {
            f.log = new ArrayList<>(f.log.subList(f.log.size() - MAX_LOG, f.log.size()));
        }
        save(f);
    }

    /** 最近 limit 条拉图记录（新的在前），键名保持与旧接口一致。 */
    public synchronized List<Map<String, Object>> history(int limit) {
        List<LogEntry> log = load().log;
        int n = Math.max(1, Math.min(100, limit));
        List<Map<String, Object>> out = new ArrayList<>();
        for (int i = log.size() - 1; i >= 0 && out.size() < n; i--) {
            LogEntry e = log.get(i);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", e.id);
            m.put("keyword", e.keyword);
            m.put("tags", e.tags);
            m.put("requested", e.requested);
            m.put("scanned", e.scanned);
            m.put("returned", e.returned);
            m.put("ratings", e.ratings);
            m.put("exclude_ai", e.excludeAI ? 1 : 0);
            m.put("include_gif", e.includeGif ? 1 : 0);
            m.put("created_at", e.createdAt);
            out.add(m);
        }
        return out;
    }

    public synchronized int clearHistory() {
        StateFile f = load();
        int n = f.log.size();
        f.log = new ArrayList<>();
        save(f);
        return n;
    }

    /** 历史记录里出现过的标签（用于首次启动给标签树播种）。 */
    public synchronized List<String> historyTags() {
        List<String> out = new ArrayList<>();
        for (LogEntry e : load().log) {
            if (e.tags == null || e.tags.isBlank()) {
                continue;
            }
            for (String part : e.tags.split(" \\+ ")) {
                if (!part.isBlank() && !out.contains(part)) {
                    out.add(part);
                }
            }
        }
        return out;
    }

    // ------------------------------------------------------------ 文件结构

    public static class Seen {
        public String pid;
        public String keyword;
        public String title;
        public String firstSeen;
    }

    public static class Dead {
        public String pid;
        public String reason;
        public long markedAt;
        /** epoch 毫秒，0 = 永不过期。 */
        public long expiresAt;
    }

    public static class LogEntry {
        public int id;
        public String keyword;
        public String tags;
        public int requested;
        public int scanned;
        public int returned;
        public String ratings;
        public boolean excludeAI;
        public boolean includeGif;
        public String itemsJson;
        public String createdAt;
    }

    public static class StateFile {
        public List<Seen> seen = new ArrayList<>();
        public List<Dead> dead = new ArrayList<>();
        public List<LogEntry> log = new ArrayList<>();
        public int nextLogId = 1;
    }

    private StateFile load() {
        StateFile f = store.read(FILE, StateFile.class);
        if (f == null) {
            f = new StateFile();
        }
        if (f.seen == null) {
            f.seen = new ArrayList<>();
        }
        if (f.dead == null) {
            f.dead = new ArrayList<>();
        }
        if (f.log == null) {
            f.log = new ArrayList<>();
        }
        if (f.nextLogId <= 0) {
            f.nextLogId = f.log.isEmpty() ? 1 : f.log.get(f.log.size() - 1).id + 1;
        }
        return f;
    }

    private void save(StateFile f) {
        store.write(FILE, f);
    }

    private static String truncate(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() <= max ? s : s.substring(0, max);
    }
}
