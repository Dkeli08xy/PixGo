package com.example.pixgobackend.tag;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 标签树的「模糊匹配」核心：一个标签可以有很多种打字方式——
 * <ul>
 *   <li>直接子串：{@code 初} → {@code 初音ミク}；</li>
 *   <li>中文拼音：{@code c} / {@code chu} / {@code chuyin} → {@code 初音ミク}（表在 resources/pinyin.txt）；</li>
 *   <li>假名罗马字：{@code はつね みく} 的 {@code ha} / {@code hatsune}；片假名会自动折成平假名；</li>
 *   <li>汉字日语读音：{@code 初 → はつ}、{@code 音 → ね}，所以 {@code ha} 也能提示到 {@code 初音ミク}；</li>
 *   <li>词首缩写：{@code cym} → {@code 初音ミク}。</li>
 * </ul>
 * 这里只做纯计算（不碰数据库），方便单元测试和复用。
 */
public final class TagTree {

    private static final Logger log = LoggerFactory.getLogger(TagTree.class);

    /** 汉字 → 拼音（首个为常用读音）。 */
    private static final Map<Character, String[]> PINYIN = loadPinyin();

    /** 汉字 → 日语读音（平假名训读 / 片假名音读），来自 Unihan。 */
    private static final Map<Character, String[]> KANA_READINGS = loadKanaReadings();

    /** 平假名 → 罗马字。 */
    private static final Map<Character, String> KANA = buildKana();

    /** 假名的组合音（きゃ / しゃ / ちゃ …）。 */
    private static final Map<String, String> KANA_COMBO = buildCombo();

    private static final Set<String> SMALL = Set.of("ゃ", "ゅ", "ょ");

    private TagTree() {
    }

    /** 一条标签（连同它的各种可匹配写法）。 */
    public record Entry(String tag, int uses, String source, List<String> keys, List<String> tokens) {

        /** 相似度打分，-1 表示不匹配。分数越高越靠前。 */
        public int score(String q) {
            if (q.isEmpty()) {
                return -1;
            }
            int best = rank(q);
            // 查询串本身就是假名时，先转成罗马字再比一遍（「はつ」→ hatsu）
            String roma = romanize(q);
            if (!roma.equals(q) && !roma.isEmpty()) {
                best = Math.max(best, rank(roma));
            }
            return best;
        }

        private int rank(String q) {
            int best = -1;
            for (String k : keys) {
                if (k.equals(q)) {
                    best = Math.max(best, 100);
                } else if (k.startsWith(q)) {
                    best = Math.max(best, 85);
                } else if (k.contains(q)) {
                    best = Math.max(best, 70);
                }
            }
            for (String t : tokens) {
                if (t.startsWith(q)) {
                    best = Math.max(best, 60);
                } else if (t.contains(q)) {
                    best = Math.max(best, 50);
                }
            }
            return best;
        }
    }

    public static Entry entry(String tag, int uses, String source) {
        String norm = normalize(tag);
        Set<String> keys = new LinkedHashSet<>();
        Set<String> tokens = new LinkedHashSet<>();
        add(keys, norm.replace(" ", ""));
        add(keys, romanize(norm));
        String pinyin = pinyinOf(norm);
        if (!pinyin.isEmpty()) {
            add(keys, pinyin.replace(" ", ""));
        }
        String initials = initialsOf(norm);
        if (initials.length() > 1) {
            add(keys, initials);
        }
        tokens.addAll(Arrays.asList(norm.split(" ")));
        tokens.addAll(Arrays.asList(romanize(norm).split(" ")));
        tokens.addAll(Arrays.asList(pinyin.split(" ")));
        tokens.addAll(romanizeParts(norm));
        tokens.addAll(kanaReadingsOf(norm));
        tokens.remove("");
        return new Entry(tag, uses, source, new ArrayList<>(keys), new ArrayList<>(tokens));
    }

    public static String normalize(String raw) {
        if (raw == null) {
            return "";
        }
        String s = Normalizer.normalize(raw, Normalizer.Form.NFKC)
                .replace('　', ' ')
                .replaceAll("[\\p{Cntrl}]", "")
                .trim()
                .replaceAll("\\s+", " ")
                .toLowerCase(Locale.ROOT);
        return s;
    }

    /** 查询串也归一化一次（去空白，拼音/罗马字都是无空格形式）。 */
    public static String query(String raw) {
        return normalize(raw).replace(" ", "");
    }

    private static void add(Set<String> set, String v) {
        String s = v == null ? "" : v.trim();
        if (!s.isEmpty()) {
            set.add(s);
        }
    }

    // ---------------------------------------------------------------- 拼音

    private static String pinyinOf(String norm) {
        StringBuilder sb = new StringBuilder();
        for (char c : norm.toCharArray()) {
            String[] py = PINYIN.get(c);
            if (py != null) {
                if (sb.length() > 0) {
                    sb.append(' ');
                }
                sb.append(py[0]);
            }
        }
        return sb.toString();
    }

    private static String initialsOf(String norm) {
        StringBuilder sb = new StringBuilder();
        for (char c : norm.toCharArray()) {
            String[] py = PINYIN.get(c);
            if (py != null) {
                sb.append(py[0].charAt(0));
            }
        }
        return sb.toString();
    }

    private static Map<Character, String[]> loadPinyin() {
        Map<Character, String[]> map = new HashMap<>(1 << 16);
        try (InputStream in = TagTree.class.getResourceAsStream("/pinyin.txt")) {
            if (in == null) {
                log.warn("找不到 /pinyin.txt，拼音提示将不可用");
                return map;
            }
            BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            String line;
            while ((line = r.readLine()) != null) {
                if (line.isEmpty() || line.charAt(0) == '#') {
                    continue;
                }
                int sp = line.indexOf(' ');
                if (sp <= 0 || sp + 1 >= line.length()) {
                    continue;
                }
                // 只收 BMP 以内的汉字：这类表里混着大量扩展 B 区生僻字，
                // 按 char 取首字符会撞成同一批代理对，反而污染索引
                if (line.codePointAt(0) > 0xFFFF) {
                    continue;
                }
                String[] syllables = line.substring(sp + 1).split(",");
                if (syllables.length > 0 && !syllables[0].isEmpty()) {
                    map.put(line.charAt(0), syllables);
                }
            }
            log.info("拼音表载入 {} 个汉字", map.size());
        } catch (Exception e) {
            log.warn("读取 /pinyin.txt 失败：{}", e.getMessage());
        }
        return map;
    }

    /**
     * 汉字的日语读音转罗马字（{@code 初 → はつ → hatsu}、{@code 音 → ね → ne}）。
     * 有了它，{@code ha} 也能提示到 {@code 初音ミク}——只是没法把 はつね 拼成一个整词
     * （一个汉字有多个读音，拼哪个都可能是错的），所以只当音节前缀用。
     */
    private static List<String> kanaReadingsOf(String norm) {
        Set<String> out = new LinkedHashSet<>();
        for (char c : norm.toCharArray()) {
            String[] reads = KANA_READINGS.get(c);
            if (reads == null) {
                continue;
            }
            for (String r : reads) {
                String roma = romanize(r);
                if (roma.length() > 1) {
                    out.add(roma);
                }
            }
        }
        return new ArrayList<>(out);
    }

    private static Map<Character, String[]> loadKanaReadings() {
        Map<Character, String[]> map = new HashMap<>(1 << 15);
        try (InputStream in = TagTree.class.getResourceAsStream("/kana.txt")) {
            if (in == null) {
                log.warn("找不到 /kana.txt，日语读音提示将不可用");
                return map;
            }
            BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            String line;
            while ((line = r.readLine()) != null) {
                if (line.isEmpty() || line.charAt(0) == '#') {
                    continue;
                }
                int sp = line.indexOf(' ');
                if (sp <= 0 || sp + 1 >= line.length()) {
                    continue;
                }
                if (line.codePointAt(0) > 0xFFFF) {
                    continue;
                }
                String[] reads = line.substring(sp + 1).split(",");
                if (reads.length > 0) {
                    map.put(line.charAt(0), reads);
                }
            }
            log.info("日语读音表载入 {} 个汉字", map.size());
        } catch (Exception e) {
            log.warn("读取 /kana.txt 失败：{}", e.getMessage());
        }
        return map;
    }

    // ---------------------------------------------------------------- 假名罗马字

    /** 片假名折成平假名 + 汉字拼音保留，假名部分转罗马字。非假名字符原样保留。 */
    public static String romanize(String norm) {
        StringBuilder sb = new StringBuilder();
        StringBuilder hangul = new StringBuilder();
        int i = 0;
        while (i < norm.length()) {
            char raw = norm.charAt(i);
            char c = toHiragana(raw);
            String single = KANA.get(c);
            if (single == null) {
                if (hangul.length() > 0) {
                    sb.append(hangul);
                    hangul.setLength(0);
                }
                sb.append(raw);
                i++;
                continue;
            }
            if (c == 'っ') {
                // 促音：把下一个音的首字母叠一次
                int j = i + 1;
                if (j < norm.length()) {
                    String next = KANA.get(toHiragana(norm.charAt(j)));
                    if (next != null && !next.isEmpty() && "aeioun".indexOf(next.charAt(0)) < 0) {
                        hangul.append(next.charAt(0));
                    }
                }
                i++;
                continue;
            }
            if (c == 'ー' || c == '〜') {
                // 长音：重复上一个元音
                for (int k = hangul.length() - 1; k >= 0; k--) {
                    char ch = hangul.charAt(k);
                    if ("aeiou".indexOf(ch) >= 0) {
                        hangul.append(ch);
                        break;
                    }
                }
                i++;
                continue;
            }
            if (i + 1 < norm.length() && SMALL.contains(String.valueOf(toHiragana(norm.charAt(i + 1))))) {
                String combo = KANA_COMBO.get(String.valueOf(c) + toHiragana(norm.charAt(i + 1)));
                if (combo != null) {
                    hangul.append(combo);
                    i += 2;
                    continue;
                }
            }
            hangul.append(single);
            i++;
        }
        if (hangul.length() > 0) {
            sb.append(hangul);
        }
        return sb.toString();
    }

    /** 只取假名部分的罗马字片段（用于词首匹配）。 */
    private static List<String> romanizeParts(String norm) {
        List<String> out = new ArrayList<>();
        StringBuilder run = new StringBuilder();
        for (char raw : norm.toCharArray()) {
            char c = toHiragana(raw);
            if (KANA.containsKey(c) || c == 'ー') {
                run.append(c);
            } else if (run.length() > 0) {
                String r = romanize(run.toString()).trim();
                if (!r.isEmpty()) {
                    out.add(r);
                }
                run.setLength(0);
            }
        }
        if (run.length() > 0) {
            String r = romanize(run.toString()).trim();
            if (!r.isEmpty()) {
                out.add(r);
            }
        }
        return out;
    }

    private static char toHiragana(char c) {
        if (c >= 0x30A1 && c <= 0x30F6) {
            return (char) (c - 0x60);
        }
        return c;
    }

    private static Map<Character, String> buildKana() {
        Map<Character, String> m = new HashMap<>();
        String table = "あa いi うu えe おo かka きki くku けke こko さsa しshi すsu せse そso "
                + "たta ちchi つtsu てte とto なna にni ぬnu ねne のno はha ひhi ふfu へhe ほho "
                + "まma みmi むmu めme もmo やya ゆyu よyo らra りri るru れre ろro わwa をwo んn "
                + "がga ぎgi ぐgu げge ごgo ざza じji ずzu ぜze ぞzo だda ぢji づzu でde どdo "
                + "ばba びbi ぶbu べbe ぼbo ぱpa ぴpi ぷpu ぺpe ぽpo "
                + "ぁa ぃi ぅu ぇe ぉo ゃya ゅyu ょyo ゔbu";
        for (String pair : table.split(" ")) {
            m.put(pair.charAt(0), pair.substring(1));
        }
        return m;
    }

    private static Map<String, String> buildCombo() {
        Map<String, String> m = new HashMap<>();
        String[] rows = {"き", "し", "ち", "に", "ひ", "み", "り", "ぎ", "じ", "び", "ぴ"};
        String[] first = {"k", "sh", "ch", "n", "h", "m", "r", "g", "j", "b", "p"};
        char[] small = {'ゃ', 'ゅ', 'ょ'};
        char[] vowel = {'a', 'u', 'o'};
        for (int i = 0; i < rows.length; i++) {
            for (int j = 0; j < small.length; j++) {
                m.put(rows[i] + small[j], first[i] + vowel[j]);
            }
        }
        m.put("ぢゃ", "ja");
        m.put("ぢゅ", "ju");
        m.put("ぢょ", "jo");
        return Collections.unmodifiableMap(m);
    }
}
