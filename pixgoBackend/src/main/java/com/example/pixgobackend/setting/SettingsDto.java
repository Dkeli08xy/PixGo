package com.example.pixgobackend.setting;

import java.util.ArrayList;
import java.util.List;

/** /api/settings 的出入参（camelCase，前端直接绑定）。 */
public class SettingsDto {

    public String proxyUrl;
    public String pixivCookie;
    public List<String> keywords = new ArrayList<>();
    /** 标签列表（与关键词互相独立）。 */
    public List<String> tags = new ArrayList<>();
    public int fetchCount = 10;
    public List<String> ratings = new ArrayList<>();
    /** 以下开关传 null = 保持原值（方便只改一个字段的部分更新）。 */
    public Boolean excludeAI;
    public Boolean includeGif;
    public Boolean gifOnly;
    public int gifMaxWidth = 720;
    public int gifDefaultDelay = 60;
    public Boolean avoidSeen;
    public String ugoiraMetaTemplate;
}
