package com.jobpilot.modules.storage.service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import com.jobpilot.modules.storage.dto.StorageOverviewResponse;
import com.jobpilot.modules.storage.mapper.StorageRecordMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * 数据与本地存储概览（1.29.0）：只读聚合业务记录条数与 STORAGE_ROOT 磁盘占用。
 *
 * <p>性能约束：计数在单条 SQL 完成；文件只遍历三个已知一级目录的常规文件元信息，
 * 不递归、不跟随符号链接、不读取文件内容；目录缺失或个别文件不可读时按 0 / 跳过处理。
 */
@Service
public class StorageOverviewService {

    private static final List<RecordDef> RECORD_DEFS = List.of(
            new RecordDef("resumes", "CAREER", "简历"),
            new RecordDef("companies", "CAREER", "公司"),
            new RecordDef("job_positions", "CAREER", "岗位"),
            new RecordDef("applications", "CAREER", "投递"),
            new RecordDef("offers", "CAREER", "Offer"),
            new RecordDef("interview_events", "REVIEW", "面试轮次"),
            new RecordDef("review_sessions", "REVIEW", "面试复盘"),
            new RecordDef("improvement_actions", "REVIEW", "改进行动"),
            new RecordDef("interview_sessions", "REVIEW", "模拟面试"),
            new RecordDef("chat_sessions", "MODEL", "模型对话"),
            new RecordDef("chat_messages", "MODEL", "对话消息"),
            new RecordDef("llm_call_logs", "MODEL", "模型调用日志"),
            new RecordDef("llm_eval_runs", "MODEL", "评测运行"),
            new RecordDef("llm_eval_baselines", "MODEL", "评测基线")
    );

    private static final List<FileDef> FILE_DEFS = List.of(
            new FileDef("resumes", "resumes", "简历原文件"),
            new FileDef("job-positions", "job-positions", "岗位原文件"),
            new FileDef("reviews", "reviews", "面试音频")
    );

    private final StorageRecordMapper recordMapper;
    private final Path storageRoot;

    public StorageOverviewService(StorageRecordMapper recordMapper,
                                  @Value("${app.storage.root:./data/files}") String storageRoot) {
        this.recordMapper = recordMapper;
        this.storageRoot = Path.of(storageRoot).toAbsolutePath().normalize();
    }

    public StorageOverviewResponse overview() {
        Map<String, Object> counts = recordMapper.tableCounts();
        List<StorageOverviewResponse.RecordCount> records = RECORD_DEFS.stream()
                .map(def -> new StorageOverviewResponse.RecordCount(def.key(), def.group(), def.label(),
                        count(counts, def.key())))
                .toList();
        List<StorageOverviewResponse.FileCategory> categories = FILE_DEFS.stream()
                .map(this::scanCategory)
                .toList();
        int totalFiles = categories.stream().mapToInt(StorageOverviewResponse.FileCategory::fileCount).sum();
        long totalBytes = categories.stream().mapToLong(StorageOverviewResponse.FileCategory::totalBytes).sum();
        return new StorageOverviewResponse(OffsetDateTime.now(), records,
                new StorageOverviewResponse.FileUsage(totalFiles, totalBytes, categories));
    }

    private StorageOverviewResponse.FileCategory scanCategory(FileDef def) {
        Path dir = storageRoot.resolve(def.dirName()).normalize();
        if (!dir.startsWith(storageRoot) || !Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) {
            return new StorageOverviewResponse.FileCategory(def.key(), def.label(), 0, 0L);
        }
        int files = 0;
        long bytes = 0L;
        try (Stream<Path> entries = Files.list(dir)) {
            Iterator<Path> iterator = entries.iterator();
            while (iterator.hasNext()) {
                Path entry = iterator.next();
                try {
                    if (Files.isRegularFile(entry, LinkOption.NOFOLLOW_LINKS)) {
                        files++;
                        bytes += Files.size(entry);
                    }
                } catch (IOException | SecurityException ex) {
                    // 扫描期间文件被删除或不可读：跳过该文件，不影响整体统计
                }
            }
        } catch (IOException | SecurityException ex) {
            // 目录不可读时按空目录处理，接口保持可用
        }
        return new StorageOverviewResponse.FileCategory(def.key(), def.label(), files, bytes);
    }

    private static long count(Map<String, Object> row, String key) {
        Object value = row == null ? null : row.get(key);
        return value instanceof Number number ? number.longValue() : 0L;
    }

    private record RecordDef(String key, String group, String label) {
    }

    private record FileDef(String key, String dirName, String label) {
    }
}
