package com.example.pixgobackend.download;

import java.util.ArrayList;
import java.util.List;

/** 下载清单里的单项（前端把拉到的图原样回传，字段和 PixivItem.toView() 对齐）。 */
public class DownloadItem {

    public String pid;
    /** 第几张（0 起）。 */
    public int page;
    /** 原图地址（pixiv 图床或反代地址）。 */
    public String imageUrl;
    /** 原始后缀（jpg/png/gif/zip），实际以后端识别到的 content-type 为准。 */
    public String ext;
    /** 是否 pixiv 动图（ugoira）：下载时合成 GIF。 */
    public boolean ugoira;
    /** 是否动图/GIF。 */
    public boolean gif;
    public String title;
    public String author;
    public String pixivUrl;
    public List<String> tags = new ArrayList<>();
}
