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
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * pixiv.net 原生接口客户端（搜索结果更全、带收藏/aiType/ugoira 信息）。
 * 注意：大陆网络下 www.pixiv.net 必须走代理，否则这里会抛出带指引的 NetException。
 */
@Component
public class PixivClient {

    private static final Logger log = LoggerFactory.getLogger(PixivClient.class);
    private static final String REFERER = "https://www.pixiv.net/";

    private final HttpFetcher fetcher;
    private final ObjectMapper json;

    public PixivClient(HttpFetcher fetcher, ObjectMapper json) {
        this.fetcher = fetcher;
        this.json = json;
    }

    private Map<String, String> headers(SettingsEntity s) {
        Map<String, String> h = new LinkedHashMap<>();
        h.put("Accept", "application/json");
        h.put("Referer", REFERER);
        if (s.pixivCookie != null && !s.pixivCookie.isBlank()) {
            h.put("Cookie", s.pixivCookie.trim());
        }
        return h;
    }

    /**
     * 搜索作品。type: all / illust / manga / ugoira。
     * ugoira 结果里 illustType=2 的条目才是真正的动图。
     * <p>pixiv 的搜索词只有一个，多标签时先用第一个标签搜、再在结果里按「同时包含」过滤。</p>
     */
    public List<PixivItem> search(SettingsEntity s, String keyword, List<String> tags, int page, String type) {
        String kw = keyword == null ? "" : keyword.trim();
        List<String> need = Tags.clean(tags);
        String word = !kw.isEmpty() ? kw : (need.isEmpty() ? "" : need.get(0));
        if (word.isEmpty()) {
            throw new BizException("pixiv.net 需要一个关键词或至少一个标签才能搜索");
        }
        String enc = URLEncoder.encode(word, StandardCharsets.UTF_8);
        String t = (type == null || type.isBlank()) ? "all" : type;
        String url = "https://www.pixiv.net/ajax/search/artworks/" + enc
                + "?word=" + enc + "&order=date_d&mode=all&p=" + Math.max(1, page)
                + "&s_mode=s_tag&type=" + t + "&lang=zh";
        HttpFetcher.Result r;
        try {
            r = fetcher.get(url, headers(s), s.proxy(), Duration.ofSeconds(20));
        } catch (NetException e) {
            throw new BizException("访问 pixiv.net 失败：" + e.getMessage());
        }
        if (r.status() == 403 || r.status() == 401) {
            throw new BizException("pixiv.net 拒绝访问（HTTP " + r.status() + "），请在设置里填写有效的 pixiv Cookie");
        }
        if (r.status() != 200) {
            throw new BizException("pixiv.net 返回 HTTP " + r.status() + "（大陆网络需要配置代理）");
        }
        JsonNode root = parse(r.text(), "pixiv 搜索");
        if (root.path("error").asBoolean(false)) {
            throw new BizException("pixiv 搜索报错：" + root.path("message").asText("未知错误"));
        }
        JsonNode body = root.path("body");
        JsonNode data = body.path("illustManga").path("data");
        if (!data.isArray() || data.isEmpty()) {
            data = body.path("ugoira").path("data");
        }
        List<PixivItem> out = new ArrayList<>();
        int filtered = 0;
        for (JsonNode n : data) {
            PixivItem it = new PixivItem();
            it.pid = n.path("id").asText("");
            it.page = 0;
            it.title = n.path("title").asText("");
            it.author = n.path("userName").asText("");
            it.uid = n.path("userId").asText("");
            it.width = n.path("width").asInt(0);
            it.height = n.path("height").asInt(0);
            it.tags = new ArrayList<>();
            for (JsonNode t2 : n.path("tags")) {
                String tag = t2.asText("");
                if (!tag.isBlank()) {
                    it.tags.add(tag);
                }
            }
            int illustType = n.path("illustType").asInt(0);
            it.ugoira = illustType == 2;
            it.gif = it.ugoira;
            int aiType = n.path("aiType").asInt(0);
            if (aiType == 0 && n.path("isAiGenerated").asBoolean(false)) {
                aiType = 1;
            }
            it.ai = aiType > 0;
            it.rating = RatingService.ratingOf(n.path("xRestrict").asInt(0), it.tags);
            String thumb = n.path("url").asText("");
            it.thumbUrl = thumb;
            it.imageUrl = thumb;
            it.ext = it.ugoira ? "zip" : ("gif".equalsIgnoreCase(n.path("ext").asText("")) ? "gif" : "jpg");
            it.source = "pixiv";
            if (it.pid.isBlank()) {
                continue;
            }
            if (!Tags.hasAll(it.tags, need)) {
                filtered++;
                continue;
            }
            out.add(it);
        }
        log.debug("pixiv 搜索「{}」标签{} 第 {} 页（type={}）拿到 {} 条，标签不符过滤 {} 条",
                word, need, page, t, out.size(), filtered);
        return out;
    }

    /** ugoira 元信息：zip 地址 + 每帧文件名/延时。 */
    public Map<String, Object> ugoiraMeta(SettingsEntity s, String pid) {
        String tpl = s.ugoiraTemplate();
        String url = tpl.replace("{pid}", pid);
        HttpFetcher.Result r;
        try {
            r = fetcher.get(url, headers(s), s.proxy(), Duration.ofSeconds(20));
        } catch (NetException e) {
            throw new BizException("获取动图信息失败：" + e.getMessage()
                    + "（pixiv.net 需要代理，请在设置里填写代理地址）");
        }
        if (r.status() != 200) {
            throw new BizException("获取动图信息失败：pixiv 返回 HTTP " + r.status()
                    + "（配好代理和 Cookie 后重试）");
        }
        JsonNode root = parse(r.text(), "ugoira 元信息");
        if (root.path("error").asBoolean(false)) {
            throw new BizException("动图信息报错：" + root.path("message").asText("该作品可能不是动图"));
        }
        JsonNode body = root.path("body");
        String zip = body.path("originalSrc").asText("");
        if (zip.isBlank()) {
            throw new BizException("动图信息里没有 zip 地址，PID " + pid + " 可能不是动图作品");
        }
        List<Map<String, Object>> frames = new ArrayList<>();
        for (JsonNode f : body.path("frames")) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("file", f.path("file").asText(""));
            m.put("delay", f.path("delay").asInt(60));
            frames.add(m);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("zipUrl", zip);
        out.put("frames", frames);
        out.put("posterUrl", body.path("src").asText(""));
        out.put("mimeType", body.path("mime_type").asText("image/png"));
        return out;
    }

    private JsonNode parse(String body, String what) {
        try {
            return json.readTree(body);
        } catch (Exception e) {
            throw new BizException(what + "返回的不是合法 JSON（可能被拦截或需要代理）");
        }
    }
}
