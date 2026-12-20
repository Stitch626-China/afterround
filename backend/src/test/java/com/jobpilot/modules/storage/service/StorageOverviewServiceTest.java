package com.jobpilot.modules.storage.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import com.jobpilot.modules.storage.dto.StorageOverviewResponse;
import com.jobpilot.modules.storage.mapper.StorageRecordMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** 数据与本地存储概览：记录条数映射、目录扫描边界与缺失目录兜底。 */
@ExtendWith(MockitoExtension.class)
class StorageOverviewServiceTest {

    @Mock
    private StorageRecordMapper recordMapper;

    @TempDir
    Path tempDir;

    @Test
    void aggregatesRecordCountsAndMapsMissingKeysToZero() {
        when(recordMapper.tableCounts()).thenReturn(Map.ofEntries(
                Map.entry("resumes", 2L),
                Map.entry("companies", 3L),
                Map.entry("job_positions", 4L),
                Map.entry("applications", 5L),
                Map.entry("offers", 1L),
                Map.entry("interview_events", 6L),
                Map.entry("review_sessions", 3L),
                Map.entry("improvement_actions", 7L),
                Map.entry("interview_sessions", 0L),
                Map.entry("chat_sessions", 2L),
                Map.entry("chat_messages", 18L),
                Map.entry("llm_call_logs", 28L),
                Map.entry("llm_eval_runs", 4L)));

        StorageOverviewResponse response = new StorageOverviewService(recordMapper, tempDir.toString()).overview();

        assertThat(response.generatedAt()).isNotNull();
        assertThat(response.records()).hasSize(14);
        assertThat(response.records()).extracting(StorageOverviewResponse.RecordCount::key)
                .containsExactly("resumes", "companies", "job_positions", "applications", "offers",
                        "interview_events", "review_sessions", "improvement_actions", "interview_sessions",
                        "chat_sessions", "chat_messages", "llm_call_logs", "llm_eval_runs", "llm_eval_baselines");
        assertThat(response.records()).extracting(StorageOverviewResponse.RecordCount::group)
                .contains("CAREER", "REVIEW", "MODEL");
        assertThat(response.records().get(0).label()).isEqualTo("简历");
        assertThat(response.records().get(0).count()).isEqualTo(2);
        // 请求里缺少的键（llm_eval_baselines）按 0 处理，不抛异常
        assertThat(response.records().get(13).count()).isZero();
    }

    @Test
    void scansOnlyKnownDirectoriesForRegularFiles() throws Exception {
        Files.createDirectories(tempDir.resolve("resumes/nested"));
        Files.write(tempDir.resolve("resumes/a.pdf"), new byte[120]);
        Files.write(tempDir.resolve("resumes/nested/ignored.pdf"), new byte[999]);
        Files.createDirectories(tempDir.resolve("job-positions"));
        Files.write(tempDir.resolve("job-positions/b.docx"), new byte[80]);
        Files.createDirectories(tempDir.resolve("reviews"));
        Files.write(tempDir.resolve("reviews/c.m4a"), new byte[50]);
        Files.write(tempDir.resolve("reviews/d.mp3"), new byte[30]);
        Files.createDirectories(tempDir.resolve("other"));
        Files.write(tempDir.resolve("other/x.txt"), new byte[500]);

        StorageOverviewResponse response = new StorageOverviewService(recordMapper, tempDir.toString()).overview();

        assertThat(response.files().categories()).extracting(StorageOverviewResponse.FileCategory::key)
                .containsExactly("resumes", "job-positions", "reviews");
        assertThat(response.files().categories().get(0).fileCount()).isEqualTo(1);
        assertThat(response.files().categories().get(0).totalBytes()).isEqualTo(120);
        assertThat(response.files().categories().get(1).fileCount()).isEqualTo(1);
        assertThat(response.files().categories().get(1).totalBytes()).isEqualTo(80);
        assertThat(response.files().categories().get(2).fileCount()).isEqualTo(2);
        assertThat(response.files().categories().get(2).totalBytes()).isEqualTo(80);
        assertThat(response.files().totalFiles()).isEqualTo(4);
        assertThat(response.files().totalBytes()).isEqualTo(280);
    }

    @Test
    void missingStorageRootReturnsZeroFileUsage() {
        when(recordMapper.tableCounts()).thenReturn(Map.of());

        StorageOverviewResponse response = new StorageOverviewService(recordMapper,
                tempDir.resolve("absent").toString()).overview();

        assertThat(response.files().totalFiles()).isZero();
        assertThat(response.files().totalBytes()).isZero();
        assertThat(response.files().categories()).hasSize(3)
                .allSatisfy(category -> {
                    assertThat(category.fileCount()).isZero();
                    assertThat(category.totalBytes()).isZero();
                });
        assertThat(response.records()).allSatisfy(item -> assertThat(item.count()).isZero());
    }
}
