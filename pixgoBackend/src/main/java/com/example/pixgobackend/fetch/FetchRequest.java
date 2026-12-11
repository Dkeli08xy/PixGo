package com.example.pixgobackend.fetch;

import java.util.ArrayList;
import java.util.List;

/** 拉图请求：所有字段都可空，空则用设置里的值。 */
public class FetchRequest {

    /** 标签（精确匹配，可多选；多个 = 同时包含）。空 = 从设置里的标签列表随机挑一个。 */
    public List<String> tags = new ArrayList<>();
    /** 关键词（模糊搜索，单个）。空 = 不打关键词；和 tags 同时给时接口按「且」处理。 */
    public String keyword;
    /** 本次要几张（空 = 设置里的「一次拉图数量」）。 */
    public Integer count;
    /** safe / r18 / r18g，空 = 设置里的分级。 */
    public List<String> ratings = new ArrayList<>();
    /** 是否排除 AI 作品，null = 用设置值。 */
    public Boolean excludeAI;
    /** 是否允许动图，null = 用设置值。 */
    public Boolean includeGif;
    /** 只要动图，null = 用设置值。 */
    public Boolean gifOnly;
    /** 是否跳过已推送过的 PID，null = 用设置值。 */
    public Boolean avoidSeen;
    /** auto / lolicon / pixiv，null = 用设置值。 */
    public String sourceMode;
}
