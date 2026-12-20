package com.jobpilot.modules.storage.controller;

import com.jobpilot.common.api.Result;
import com.jobpilot.modules.storage.dto.StorageOverviewResponse;
import com.jobpilot.modules.storage.service.StorageOverviewService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 系统与存储 API（契约 1.29.0：数据与本地存储概览 1 个只读接口）。 */
@RestController
@RequestMapping("/api/system")
public class StorageController {

    private final StorageOverviewService storageService;

    public StorageController(StorageOverviewService storageService) {
        this.storageService = storageService;
    }

    @GetMapping("/storage")
    public Result<StorageOverviewResponse> storage() {
        return Result.ok(storageService.overview());
    }
}
