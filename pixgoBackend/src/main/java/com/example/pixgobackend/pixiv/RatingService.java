package com.example.pixgobackend.pixiv;

import com.example.pixgobackend.common.BizException;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 分级（全年龄 / R18 / R18G）。
 *
 * 判定顺序与参考插件一致：xRestrict 给底档，作品标签把档位往上顶（R-18G 标签能把 1 顶到 2）。
 * 只有被用户勾选的档才会返回 —— 全年龄也是显式选项，不隐含。
 */
public final class RatingService {

    public static final int SAFE = 0;
    public static final int R18 = 1;
    public static final int R18G = 2;

    private static final Pattern R18G_TAG = Pattern.compile("^(r-?18g|guro|リョナ|グロ|猟奇|猎奇)", Pattern.CASE_INSENSITIVE);
    private static final Pattern R18_TAG = Pattern.compile("^(r-?18|成人向?|エロ)", Pattern.CASE_INSENSITIVE);

    private RatingService() {
    }

    public static int ratingOf(int xRestrict, List<String> tags) {
        int r = 0;
        if (xRestrict >= 2) {
            r = R18G;
        } else if (xRestrict == 1) {
            r = R18;
        }
        if (tags != null) {
            for (String raw : tags) {
                if (raw == null) {
                    continue;
                }
                String t = raw.trim();
                if (t.isEmpty()) {
                    continue;
                }
                if (R18G_TAG.matcher(t).find()) {
                    r = Math.max(r, R18G);
                } else if (R18_TAG.matcher(t).find()) {
                    r = Math.max(r, R18);
                }
            }
        }
        return r;
    }

    public static String label(int rating) {
        return switch (rating) {
            case R18G -> "R18G";
            case R18 -> "R18";
            default -> "全年龄";
        };
    }

    public static String token(int rating) {
        return switch (rating) {
            case R18G -> "r18g";
            case R18 -> "r18";
            default -> "safe";
        };
    }

    /** "safe,r18,r18g" / ["safe","R18"] → {0,1,2}；认不出来的一律忽略。 */
    public static Set<Integer> parseTokens(List<String> tokens) {
        Set<Integer> set = new LinkedHashSet<>();
        if (tokens != null) {
            for (String raw : tokens) {
                if (raw == null) {
                    continue;
                }
                for (String piece : raw.split("[,| ]+")) {
                    Integer v = tokenToInt(piece);
                    if (v != null) {
                        set.add(v);
                    }
                }
            }
        }
        return set;
    }

    public static Integer tokenToInt(String raw) {
        if (raw == null) {
            return null;
        }
        String t = raw.trim().toLowerCase(Locale.ROOT);
        if (t.isEmpty()) {
            return null;
        }
        return switch (t) {
            case "safe", "全年龄", "一般", "all-ages", "0" -> SAFE;
            case "r18", "r-18", "成人", "1" -> R18;
            case "r18g", "r-18g", "猎奇", "2" -> R18G;
            default -> null;
        };
    }

    /** 前端传的 ratings（数组/CSV）→ 集合；为空则报错，避免"静默什么都不发"。 */
    public static Set<Integer> requireAllowed(List<String> raw, Set<Integer> fallback) {
        Set<Integer> parsed = parseTokens(raw);
        if (parsed.isEmpty()) {
            if (fallback != null && !fallback.isEmpty()) {
                return new LinkedHashSet<>(fallback);
            }
            throw new BizException("请至少选择一个分级（全年龄 / R18 / R18G）");
        }
        return parsed;
    }

    public static List<String> toTokens(Set<Integer> allowed) {
        List<String> out = new ArrayList<>();
        for (Integer i : new ArrayList<>(new LinkedHashSet<>(allowed))) {
            out.add(token(i));
        }
        return out;
    }

    public static String joinTokens(Set<Integer> allowed) {
        List<String> l = toTokens(allowed);
        return String.join(",", l);
    }

    /** lolicon 的 r18 参数：0 只全年龄 / 1 只成人 / 2 混合。 */
    public static String loliconR18(Set<Integer> allowed) {
        boolean adult = allowed.contains(R18) || allowed.contains(R18G);
        return adult ? "2" : "0";
    }
}
