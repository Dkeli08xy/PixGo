package com.example.pixgobackend.pixiv;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 标签工具：清洗 + 多标签「同时包含」判定。
 * 关键词（keyword，模糊搜索）和标签（tag，精确匹配）是两套独立的数据，互不替代。
 */
public final class Tags {

    /** 单次最多叠加几个标签（再多接口基本搜不到东西）。 */
    public static final int MAX_TAGS = 8;
    private static final int MAX_LEN = 60;

    private Tags() {
    }

    /** 去空、去首尾空格、去重（忽略大小写）、限长限个。 */
    public static List<String> clean(List<String> raw) {
        List<String> out = new ArrayList<>();
        if (raw == null) {
            return out;
        }
        for (String s : raw) {
            if (s == null) {
                continue;
            }
            String t = s.trim().replaceAll("\\s+", " ");
            if (t.isEmpty()) {
                continue;
            }
            if (t.length() > MAX_LEN) {
                t = t.substring(0, MAX_LEN);
            }
            boolean dup = false;
            for (String o : out) {
                if (o.equalsIgnoreCase(t)) {
                    dup = true;
                    break;
                }
            }
            if (!dup) {
                out.add(t);
            }
            if (out.size() >= MAX_TAGS) {
                break;
            }
        }
        return out;
    }

    /**
     * 作品标签是否「同时包含」全部要求。
     * 命中规则：完全相等，或作品标签里包含要求词（兼容「初音ミク生誕祭」这类后缀变体）。
     */
    public static boolean hasAll(List<String> have, List<String> need) {
        if (need == null || need.isEmpty()) {
            return true;
        }
        List<String> haveNorm = new ArrayList<>();
        if (have != null) {
            for (String h : have) {
                String n = norm(h);
                if (!n.isEmpty()) {
                    haveNorm.add(n);
                }
            }
        }
        for (String raw : need) {
            String want = norm(raw);
            if (want.isEmpty()) {
                continue;
            }
            boolean hit = false;
            for (String h : haveNorm) {
                if (h.equals(want) || h.contains(want)) {
                    hit = true;
                    break;
                }
            }
            if (!hit) {
                return false;
            }
        }
        return true;
    }

    /** 展示/存库用的一行文本，如「初音ミク + オリジナル」。 */
    public static String join(List<String> tags) {
        return tags == null ? "" : String.join(" + ", tags);
    }

    private static String norm(String s) {
        return s == null ? "" : s.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }
}
