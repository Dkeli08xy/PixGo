package com.example.pixgobackend.web;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * 前端用 history 路由（/gallery、/settings），刷新页面时要把这些路径交回 index.html，
 * 其余静态资源仍由 classpath:/static 直接提供。
 */
@Controller
public class SpaController {

    @GetMapping({"/", "/gallery", "/settings"})
    public String index() {
        return "forward:/index.html";
    }
}
