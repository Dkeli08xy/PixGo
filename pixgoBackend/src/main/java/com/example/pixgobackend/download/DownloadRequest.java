package com.example.pixgobackend.download;

import java.util.ArrayList;
import java.util.List;

/** POST /api/download 的请求体。 */
public class DownloadRequest {

    /** 批次名（一般用关键词/标签，只用来给目录起名）。 */
    public String label;
    public List<DownloadItem> items = new ArrayList<>();
}
