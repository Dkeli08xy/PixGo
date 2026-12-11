package com.example.pixgobackend.web;

import com.example.pixgobackend.common.ApiResponse;
import com.example.pixgobackend.fetch.FetchRequest;
import com.example.pixgobackend.fetch.FetchService;
import com.example.pixgobackend.pixiv.StateRepository;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api")
public class FetchController {

    private final FetchService fetchService;
    private final StateRepository state;

    public FetchController(FetchService fetchService, StateRepository state) {
        this.fetchService = fetchService;
        this.state = state;
    }

    @PostMapping("/fetch")
    public ApiResponse<Map<String, Object>> fetch(@RequestBody(required = false) FetchRequest req) {
        Map<String, Object> data = fetchService.fetch(req);
        int n = (Integer) data.get("returned");
        return ApiResponse.ok(data, n > 0 ? "拿到 " + n + " 张" : "没有符合条件的作品");
    }

    @GetMapping("/history")
    public ApiResponse<List<Map<String, Object>>> history(@RequestParam(defaultValue = "20") int limit) {
        return ApiResponse.ok(state.history(limit));
    }

    @DeleteMapping("/history")
    public ApiResponse<Integer> clearHistory() {
        return ApiResponse.ok(state.clearHistory(), "历史已清空");
    }

    @GetMapping("/state")
    public ApiResponse<Map<String, Object>> state() {
        return ApiResponse.ok(Map.of("seen", state.seenCount(), "dead", state.deadCount()));
    }

    @PostMapping("/seen/reset")
    public ApiResponse<Integer> resetSeen() {
        int n = state.seenCount();
        state.resetSeen();
        return ApiResponse.ok(n, "已清空 " + n + " 条推送记录");
    }

    @PostMapping("/dead/purge")
    public ApiResponse<Void> purgeDead() {
        state.purgeDead();
        return ApiResponse.ok(null, "已清理过期黑名单");
    }
}
