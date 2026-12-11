package com.example.pixgobackend.download;

import com.example.pixgobackend.common.ApiResponse;
import com.example.pixgobackend.net.ImageService;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * 下载相关接口：
 * <ul>
 *   <li>POST /api/download           把前端拿到的图落到本机 downloads 目录（不打包 zip）；</li>
 *   <li>GET  /api/download/file      取回单个文件（带 disposition，手机上点一下就能存）；</li>
 *   <li>GET  /api/download/batches   最近的下载批次；</li>
 *   <li>POST /api/download/open      在资源管理器里打开下载目录（可带 batch）。</li>
 * </ul>
 */
@RestController
public class DownloadController {

    private final DownloadService downloads;

    public DownloadController(DownloadService downloads) {
        this.downloads = downloads;
    }

    @PostMapping("/api/download")
    public ApiResponse<Map<String, Object>> download(@RequestBody DownloadRequest req) {
        Map<String, Object> data = downloads.run(req);
        Object saved = data.get("saved");
        Object failed = data.get("failed");
        String msg = "已保存 " + saved + " 张";
        if (failed instanceof Number n && n.intValue() > 0) {
            msg += "，失败 " + n.intValue() + " 张";
        }
        return ApiResponse.ok(data, msg);
    }

    @GetMapping("/api/download/file")
    public ResponseEntity<Resource> file(@RequestParam("name") String name,
                                         @RequestParam(defaultValue = "0") int inline) throws IOException {
        Path p = downloads.resolve(name);
        Resource res = new FileSystemResource(p);
        ContentDisposition cd = (inline == 1 ? ContentDisposition.inline() : ContentDisposition.attachment())
                .filename(p.getFileName().toString(), StandardCharsets.UTF_8)
                .build();
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(ImageService.contentTypeOf(name)))
                .contentLength(res.contentLength())
                .header(HttpHeaders.CONTENT_DISPOSITION, cd.toString())
                .body(res);
    }

    @PostMapping("/api/download/open")
    public ApiResponse<Map<String, Object>> open(@RequestParam(value = "batch", required = false) String batch) {
        Map<String, Object> data = downloads.openFolder(batch);
        String msg = Boolean.TRUE.equals(data.get("opened"))
                ? "已打开下载文件夹" : "打不开资源管理器，下载目录：" + data.get("dir");
        return ApiResponse.ok(data, msg);
    }

    @GetMapping("/api/download/batches")
    public ApiResponse<List<Map<String, Object>>> batches(@RequestParam(defaultValue = "10") int limit) {
        return ApiResponse.ok(downloads.batches(limit));
    }
}
