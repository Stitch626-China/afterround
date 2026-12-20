package com.jobpilot.modules.storage.dto;

import java.time.OffsetDateTime;
import java.util.List;

/** 数据与本地存储概览（1.29.0）：只读聚合业务记录条数与本地磁盘占用，不返回绝对路径。 */
public record StorageOverviewResponse(OffsetDateTime generatedAt, List<RecordCount> records, FileUsage files) {

    public record RecordCount(String key, String group, String label, long count) {
    }

    public record FileUsage(int totalFiles, long totalBytes, List<FileCategory> categories) {
    }

    public record FileCategory(String key, String label, int fileCount, long totalBytes) {
    }
}
