package com.example.pixgobackend.pixiv;

import com.example.pixgobackend.common.BizException;
import com.example.pixgobackend.net.HttpFetcher;
import com.example.pixgobackend.net.NetException;
import com.example.pixgobackend.setting.SettingsEntity;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * lolicon v2 接口客户端（默认 https://api.lolicon.app/setu/v2）。
 * 接口地址固定为 {@link SettingsEntity#DEFAULT_API_BASE}（无需 Key），并对 429 做退避重试。
 */
@Component
public class LoliconClient {

    private static final Logger log = LoggerFactory.getLogger(LoliconClient.class);

    /** lolicon 单次最多返回 20 条，超过会返回空数据或限流错误。 */
    public static final int MAX_NUM = 20;

    /** 一次最多叠加几个标签（与 {@link Tags#MAX_TAGS} 一致）。 */
    public static final int MAX_TAGS = Tags.MAX_TAGS;

    /** 限流提示文案（命中后不重试，直接给用户明确建议）。 */
    private static final java.util.regex.Pattern RATE_LIMITED =
            java.util.regex.Pattern.compile("太快|频繁|429|rate|limit", java.util.regex.Pattern.CASE_INSENSITIVE);

    private final HttpFetcher fetcher;
    private final ObjectMapper json;

    public LoliconClient(HttpFetcher fetcher, ObjectMapper json) {
        this.fetcher = fetcher;
        this.json = json;
    }

    /**
     * 拼请求地址。标签用重复的 tag= 传（实测 tag=a&amp;tag=b 是「同时包含」，tag[]= 反而被忽略），
     * 关键词用 keyword= 传，两者同时给时接口按「且」处理。
     */
    public String buildUrl(SettingsEntity s, List<String> tags, String keyword, int num, int page,
                           Set<Integer> allowed, boolean excludeAI) {
        List<String[]> q = new ArrayList<>();
        for (String tag : cleanTags(tags)) {
            q.add(new String[]{"tag", tag});
        }
        String kw = keyword == null ? "" : keyword.trim();
        if (!kw.isEmpty()) {
            q.add(new String[]{"keyword", kw});
        }
        // 实测 num 上限就是 20：>20 返回空 data，>=30 直接报「请求的太快啦」
        q.add(new String[]{"num", String.valueOf(Math.max(1, Math.min(MAX_NUM, num)))});
        if (page > 1) {
            q.add(new String[]{"p", String.valueOf(page)});
        }
        q.add(new String[]{"r18", RatingService.loliconR18(allowed)});
        q.add(new String[]{"size", "regular"});
        if (excludeAI) {
            q.add(new String[]{"excludeAI", "true"});
        }
        StringBuilder sb = new StringBuilder(SettingsEntity.DEFAULT_API_BASE);
        sb.append('?');
        boolean first = true;
        for (String[] e : q) {
            if (!first) {
                sb.append('&');
            }
            first = false;
            sb.append(enc(e[0])).append('=').append(enc(e[1]));
        }
        return sb.toString();
    }

    /** 标签清洗（去空/去重/限长），规则见 {@link Tags#clean}。 */
    public static List<String> cleanTags(List<String> tags) {
        return Tags.clean(tags);
    }

    private static String enc(String v) {
        return URLEncoder.encode(v, StandardCharsets.UTF_8);
    }

    private Map<String, String> headers() {
        Map<String, String> h = new LinkedHashMap<>();
        h.put("Accept", "application/json");
        return h;
    }

    /** 一次搜索（内部含 429/5xx 重试）。 */
    public List<PixivItem> search(SettingsEntity s, List<String> tags, String keyword, int num, int page,
                                  Set<Integer> allowed, boolean excludeAI) {
        String url = buildUrl(s, tags, keyword, num, page, allowed, excludeAI);
        String urlForLog = url.replaceAll("([?&](?:key|api_key|apikey|token)=)[^&]+", "$1***");
        String lastError = "";
        for (int attempt = 1; attempt <= 3; attempt++) {
            HttpFetcher.Result r;
            try {
                r = fetcher.get(url, headers(), s.proxy(), java.time.Duration.ofSeconds(25));
            } catch (NetException e) {
                lastError = e.getMessage();
                log.warn("lolicon 第 {} 次请求失败：{}", attempt, lastError);
                if (attempt == 3) {
                    break;
                }
                sleep(500L * attempt);
                continue;
            }
            if (r.status() == 200) {
                return parse(r.text());
            }
            if (r.status() == 429) {
                lastError = "接口限流（HTTP 429），已重试 " + attempt + " 次";
                log.warn("lolicon 限流，第 {} 次退避 {} ms", attempt, 900L * attempt);
                if (attempt == 3) {
                    break;
                }
                sleep(900L * attempt);
                continue;
            }
            if (r.status() >= 500) {
                lastError = "接口故障（HTTP " + r.status() + "）";
                if (attempt == 3) {
                    break;
                }
                sleep(700L * attempt);
                continue;
            }
            throw new BizException("图片接口返回 HTTP " + r.status() + "，地址：" + urlForLog);
        }
        throw new BizException("调用图片接口失败：" + lastError + "（地址：" + urlForLog + "）");
    }

    private void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private List<PixivItem> parse(String body) {
        JsonNode root;
        try {
            root = json.readTree(body);
        } catch (Exception e) {
            throw new BizException("图片接口返回的不是合法 JSON（可能被运营商劫持或需要代理）");
        }
        String error = root.path("error").asText("");
        if (!error.isBlank()) {
            throw new BizException(RATE_LIMITED.matcher(error).find()
                    ? "接口限流了（" + error + "），请把「一次拉图数量」调小一点，或隔几秒再试"
                    : "图片接口报错：" + error);
        }
        List<PixivItem> out = new ArrayList<>();
        for (JsonNode n : root.path("data")) {
            PixivItem it = new PixivItem();
            it.pid = n.path("pid").asText("");
            it.page = n.path("p").asInt(0);
            it.title = n.path("title").asText("");
            it.author = n.path("author").asText("");
            it.uid = n.path("uid").asText("");
            it.width = n.path("width").asInt(0);
            it.height = n.path("height").asInt(0);
            it.ext = n.path("ext").asText("jpg");
            it.gif = "gif".equalsIgnoreCase(it.ext);
            it.ai = n.path("aiType").asInt(0) > 0;
            it.uploadDate = n.path("uploadDate").asLong(0);
            it.tags = new ArrayList<>();
            for (JsonNode t : n.path("tags")) {
                String tag = t.asText("");
                if (!tag.isBlank()) {
                    it.tags.add(tag);
                }
            }
            int xRestrict = n.path("r18").asBoolean(false) ? 1 : 0;
            it.rating = RatingService.ratingOf(xRestrict, it.tags);
            JsonNode urls = n.path("urls");
            it.imageUrl = firstNonBlank(urls, "regular", "original", "small", "thumb");
            it.thumbUrl = firstNonBlank(urls, "small", "thumb", "regular", "original");
            it.source = "lolicon";
            if (!it.pid.isBlank() && !it.imageUrl.isBlank()) {
                out.add(it);
            }
        }
        return out;
    }

    private static String firstNonBlank(JsonNode urls, String... keys) {
        for (String k : keys) {
            String v = urls.path(k).asText("");
            if (!v.isBlank()) {
                return v;
            }
        }
        return "";
    }
}
