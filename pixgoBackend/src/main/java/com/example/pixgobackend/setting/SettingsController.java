package com.example.pixgobackend.setting;

import com.example.pixgobackend.common.ApiResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/settings")
public class SettingsController {

    private final SettingsService settings;

    public SettingsController(SettingsService settings) {
        this.settings = settings;
    }

    @GetMapping
    public ApiResponse<SettingsDto> get() {
        return ApiResponse.ok(settings.toDto(settings.get()));
    }

    @PutMapping
    public ApiResponse<SettingsDto> put(@RequestBody SettingsDto dto) {
        return ApiResponse.ok(settings.save(dto), "设置已保存");
    }
}
