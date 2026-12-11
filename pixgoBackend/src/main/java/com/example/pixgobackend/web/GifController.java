package com.example.pixgobackend.web;

import com.example.pixgobackend.common.ApiResponse;
import com.example.pixgobackend.pixiv.PixivClient;
import com.example.pixgobackend.pixiv.UgoiraService;
import com.example.pixgobackend.setting.SettingsEntity;
import com.example.pixgobackend.setting.SettingsService;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/** pixiv 动图（ugoira）→ 动图 GIF。镜像浏览器扩展「Pixiv工具箱」的做法，只是放到后端合成。 */
@RestController
public class GifController {

    private final UgoiraService ugoira;
    private final PixivClient pixiv;
    private final SettingsService settings;

    public GifController(UgoiraService ugoira, PixivClient pixiv, SettingsService settings) {
        this.ugoira = ugoira;
        this.pixiv = pixiv;
        this.settings = settings;
    }

    @GetMapping("/api/gif/{pid}")
    public ResponseEntity<byte[]> gif(@PathVariable String pid,
                                     @RequestParam(required = false) Integer w,
                                     @RequestParam(required = false) Integer d) throws IOException {
        SettingsEntity s = settings.get();
        UgoiraService.Result r = ugoira.build(s, pid, w == null ? 0 : w, d == null ? 0 : d);
        Path file = r.file();
        byte[] bytes = Files.readAllBytes(file);
        return ResponseEntity.ok()
                .contentType(MediaType.IMAGE_GIF)
                .cacheControl(CacheControl.maxAge(Duration.ofDays(7)).cachePublic())
                .header("X-Gif-Frames", String.valueOf(r.frames()))
                .header("X-Gif-Cached", String.valueOf(r.cached()))
                .body(bytes);
    }

    /** 只取元信息，不下载 zip：用于诊断「这个 PID 到底有没有动图」。 */
    @GetMapping("/api/gif/{pid}/meta")
    public ApiResponse<Map<String, Object>> meta(@PathVariable String pid) {
        return ApiResponse.ok(pixiv.ugoiraMeta(settings.get(), pid));
    }

    @GetMapping("/api/gif/{pid}/cache")
    public ApiResponse<Map<String, Object>> cache(@PathVariable String pid,
                                                  @RequestParam(required = false) Integer w,
                                                  @RequestParam(required = false) Integer d) {
        SettingsEntity s = settings.get();
        Path p = ugoira.cachePath(pid, w == null || w <= 0 ? s.gifMaxWidth : w,
                d == null || d <= 0 ? s.gifDefaultDelay : d);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("path", p.toString());
        boolean exists = Files.isRegularFile(p);
        m.put("exists", exists);
        try {
            m.put("bytes", exists ? Files.size(p) : 0);
        } catch (IOException e) {
            m.put("bytes", 0);
        }
        return ApiResponse.ok(m);
    }
}
