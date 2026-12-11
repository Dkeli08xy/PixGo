package com.example.pixgobackend.pixiv;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 一张作品（统一内部形态，lolicon / pixiv.net 都映射到这里）。 */
public class PixivItem {

    public String pid = "";
    public int page = 0;
    public String title = "";
    public String author = "";
    public String uid = "";
    public List<String> tags = new ArrayList<>();
    /** 0 全年龄 / 1 R18 / 2 R18G */
    public int rating = RatingService.SAFE;
    public boolean ai = false;
    /** 动图：ugoira（帧序列，需要后端合成）或 .gif 静态动图。 */
    public boolean gif = false;
    /** 是否为 pixiv ugoira（zip 帧序列，需要 /api/gif 合成）。 */
    public boolean ugoira = false;
    public int width = 0;
    public int height = 0;
    public long uploadDate = 0;
    /** 实际取图地址（i.pixiv.re 反代，浏览器可直接访问）。 */
    public String imageUrl = "";
    public String thumbUrl = "";
    public String ext = "jpg";
    /** 数据来源：lolicon / pixiv */
    public String source = "lolicon";

    public String pixivUrl() {
        return "https://www.pixiv.net/artworks/" + pid;
    }

    public static String proxyOf(String url) {
        return proxyOf(url, null, 0);
    }

    /**
     * 代理地址。带上 pid/page 后，后端可以在原始反代挂掉时改用 pixiv.re/{pid}.png 候选链。
     */
    public static String proxyOf(String url, String pid, int page) {
        if (url == null || url.isBlank()) {
            return "";
        }
        StringBuilder sb = new StringBuilder("/api/img?u=").append(URLEncoder.encode(url, StandardCharsets.UTF_8));
        if (pid != null && !pid.isBlank()) {
            sb.append("&pid=").append(URLEncoder.encode(pid, StandardCharsets.UTF_8));
        }
        if (page > 0) {
            sb.append("&p=").append(page);
        }
        return sb.toString();
    }

    /** 前端实际展示用的地址：动图走合成接口，其它走图片代理。 */
    public String displayUrl() {
        if (ugoira) {
            return "/api/gif/" + pid;
        }
        return proxyOf(imageUrl, pid, page);
    }

    public Map<String, Object> toView() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("pid", pid);
        m.put("page", page);
        m.put("title", title == null || title.isBlank() ? "（无题）" : title);
        m.put("author", author);
        m.put("uid", uid);
        m.put("tags", tags);
        m.put("rating", rating);
        m.put("ratingLabel", RatingService.label(rating));
        m.put("r18", rating > RatingService.SAFE);
        m.put("ai", ai);
        m.put("gif", gif);
        m.put("ugoira", ugoira);
        m.put("width", width);
        m.put("height", height);
        m.put("uploadDate", uploadDate);
        m.put("imageUrl", imageUrl);
        m.put("thumbUrl", thumbUrl == null || thumbUrl.isBlank() ? imageUrl : thumbUrl);
        m.put("proxyUrl", proxyOf(imageUrl, pid, page));
        m.put("thumbProxyUrl", proxyOf(thumbUrl == null || thumbUrl.isBlank() ? imageUrl : thumbUrl, pid, page));
        m.put("displayUrl", displayUrl());
        m.put("pixivUrl", pixivUrl());
        m.put("ext", ext);
        m.put("source", source);
        return m;
    }

    public Map<String, Object> toCacheView() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("pid", pid);
        m.put("page", page);
        m.put("title", title);
        m.put("author", author);
        m.put("uid", uid);
        m.put("tags", tags);
        m.put("rating", rating);
        m.put("ai", ai);
        m.put("gif", gif);
        m.put("ugoira", ugoira);
        m.put("width", width);
        m.put("height", height);
        m.put("uploadDate", uploadDate);
        m.put("imageUrl", imageUrl);
        m.put("thumbUrl", thumbUrl);
        m.put("ext", ext);
        m.put("source", source);
        return m;
    }
}
