package com.example.pixgobackend.setting;

import com.example.pixgobackend.pixiv.RatingService;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** 设置的内部形态（data/store/settings.json 一个对象）。 */
public class SettingsEntity {

    /** 接口地址固定为 lolicon 公开接口（大陆可直连、不需要代理，也没有 AI Key 概念）。 */
    public static final String DEFAULT_API_BASE = "https://api.lolicon.app/setu/v2";
    public static final String DEFAULT_UGOIRA_TEMPLATE = "https://www.pixiv.net/ajax/illust/{pid}/ugoira_meta?lang=zh";

    public int id = 1;
    /** auto / lolicon / pixiv：界面上已固定为 auto，只有手工改 settings.json 才会变。 */
    public String sourceMode = "auto";
    /** HTTP 代理，例如 http://127.0.0.1:7890；只有访问 pixiv.net 时才需要。 */
    public String proxyUrl = "";
    /** pixiv.net 的 Cookie（有 R18 或想看自己收藏/受限作品时填）。 */
    public String pixivCookie = "";
    /** 关键词（模糊搜索，单次只用其中一个）。 */
    public List<String> keywords = new ArrayList<>();
    /** 标签（精确匹配，拉图时可选多个，多个=同时包含）。 */
    public List<String> tags = new ArrayList<>();
    public int fetchCount = 10;
    public Set<Integer> allowedRatings = new LinkedHashSet<>(Set.of(RatingService.SAFE));
    public boolean excludeAI = false;
    public boolean includeGif = true;
    public boolean gifOnly = false;
    public int gifMaxWidth = 720;
    public int gifDefaultDelay = 60;
    public boolean avoidSeen = true;
    public String ugoiraMetaTemplate = DEFAULT_UGOIRA_TEMPLATE;

    public String ugoiraTemplate() {
        return (ugoiraMetaTemplate == null || ugoiraMetaTemplate.isBlank())
                ? DEFAULT_UGOIRA_TEMPLATE : ugoiraMetaTemplate.trim();
    }

    public String proxy() {
        return proxyUrl == null ? "" : proxyUrl.trim();
    }
}
