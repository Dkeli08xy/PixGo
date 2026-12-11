package com.example.pixgobackend.tag;

import com.example.pixgobackend.common.ApiResponse;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 标签树接口。前端启动时拉一次 {@code GET /api/tags} 建缓存，
 * 输入时打 {@code GET /api/tags/suggest} 取提示。
 */
@RestController
@RequestMapping("/api/tags")
public class TagController {

    private final TagTreeService tree;

    public TagController(TagTreeService tree) {
        this.tree = tree;
    }

    /** 全量标签（后端已按 ASCII 升序排好）。 */
    @GetMapping
    public ApiResponse<Map<String, Object>> all() {
        List<Map<String, Object>> tags = tree.all();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("tags", tags);
        out.put("total", tags.size());
        return ApiResponse.ok(out);
    }

    /** 输入提示。q 支持汉字片段、拼音、拼音缩写、假名/罗马字。 */
    @GetMapping("/suggest")
    public ApiResponse<Map<String, Object>> suggest(@RequestParam(value = "q", required = false) String q,
                                                    @RequestParam(value = "limit", required = false) Integer limit) {
        String query = q == null ? "" : q.trim();
        List<Map<String, Object>> items = tree.suggest(query, limit == null ? 12 : limit);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("q", query);
        out.put("items", items);
        out.put("total", items.size());
        return ApiResponse.ok(out);
    }

    /** 手动新增标签：{"tag": "双马尾"} 或 {"tags": ["双马尾", "ツインテール"]}。 */
    @PostMapping
    public ApiResponse<Map<String, Object>> add(@RequestBody Map<String, Object> body) {
        List<String> tags = new ArrayList<>();
        Object one = body == null ? null : body.get("tag");
        if (one instanceof String s && !s.isBlank()) {
            tags.add(s);
        }
        Object many = body == null ? null : body.get("tags");
        if (many instanceof List<?> list) {
            for (Object o : list) {
                if (o instanceof String s && !s.isBlank()) {
                    tags.add(s);
                }
            }
        }
        String source = body != null && body.get("source") instanceof String s && !s.isBlank()
                ? s : "manual";
        int added = 0;
        int touched = 0;
        for (String t : tags) {
            added += tree.add(t, source);
            touched++;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("added", added);
        out.put("touched", touched);
        out.put("total", tree.count());
        return ApiResponse.ok(out);
    }

    /** 删除标签：DELETE /api/tags?tag=双马尾 */
    @DeleteMapping
    public ApiResponse<Map<String, Object>> delete(@RequestParam("tag") String tag) {
        boolean removed = tree.delete(tag);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("removed", removed ? 1 : 0);
        out.put("total", tree.count());
        return ApiResponse.ok(out);
    }
}
