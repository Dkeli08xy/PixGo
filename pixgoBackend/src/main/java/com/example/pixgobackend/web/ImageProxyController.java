package com.example.pixgobackend.web;

import com.example.pixgobackend.net.ImageService;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;

/**
 * 图片代理入口：i.pximg.net 强制校验 Referer，浏览器直连会被拦；反代又经常超时，
 * 真正的候选链 / 落盘缓存 / single-flight 都在 {@link ImageService} 里。
 */
@RestController
public class ImageProxyController {

    private final ImageService images;

    public ImageProxyController(ImageService images) {
        this.images = images;
    }

    @GetMapping("/api/img")
    public ResponseEntity<byte[]> img(@RequestParam("u") String u,
                                      @RequestParam(value = "pid", required = false) String pid,
                                      @RequestParam(value = "p", defaultValue = "0") int page) {
        ImageService.Image image = images.get(u, pid, page);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(image.contentType()))
                .cacheControl(CacheControl.maxAge(Duration.ofDays(7)).cachePublic())
                .body(image.data());
    }
}
