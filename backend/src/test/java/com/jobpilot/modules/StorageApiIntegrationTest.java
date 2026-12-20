package com.jobpilot.modules;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Comparator;
import java.util.stream.Stream;

import com.jobpilot.AbstractIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * 数据与本地存储概览端到端测试：真实 PostgreSQL 计数 + 本地临时存储目录的文件数与字节统计。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "app.storage.root=target/test-storage-overview")
@EnabledIf("com.jobpilot.AbstractIntegrationTest#dockerAvailable")
class StorageApiIntegrationTest extends AbstractIntegrationTest {

    private static final Path STORAGE_ROOT = Path.of("target/test-storage-overview").toAbsolutePath().normalize();

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcTemplate jdbc;

    private WebTestClient client;

    @BeforeEach
    void setUp() throws IOException {
        client = WebTestClient.bindToServer().baseUrl("http://127.0.0.1:" + port)
                .responseTimeout(Duration.ofSeconds(30)).build();
        if (Files.exists(STORAGE_ROOT)) {
            try (Stream<Path> paths = Files.walk(STORAGE_ROOT)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                    Files.deleteIfExists(path);
                }
            }
        }
        Files.createDirectories(STORAGE_ROOT.resolve("resumes"));
        Files.createDirectories(STORAGE_ROOT.resolve("job-positions"));
        Files.createDirectories(STORAGE_ROOT.resolve("reviews"));
    }

    @Test
    @DisplayName("数据与本地存储概览：真实表计数、目录扫描与嵌套文件忽略")
    void returnsDatabaseCountsAndDiskUsage() throws IOException {
        Files.write(STORAGE_ROOT.resolve("resumes/a.pdf"), new byte[1000]);
        Files.write(STORAGE_ROOT.resolve("resumes/b.pdf"), new byte[2000]);
        Files.write(STORAGE_ROOT.resolve("job-positions/c.docx"), new byte[512]);
        Files.write(STORAGE_ROOT.resolve("reviews/d.m4a"), new byte[4096]);
        Files.createDirectories(STORAGE_ROOT.resolve("resumes/nested"));
        Files.write(STORAGE_ROOT.resolve("resumes/nested/ignored.pdf"), new byte[9999]);

        int resumes = count("resumes");
        int chatMessages = count("chat_messages");
        int callLogs = count("llm_call_logs");

        client.get().uri("/api/system/storage").exchange().expectStatus().isOk()
                .expectBody()
                .jsonPath("$.code").isEqualTo(0)
                .jsonPath("$.data.generatedAt").isNotEmpty()
                .jsonPath("$.data.records.length()").isEqualTo(14)
                .jsonPath("$.data.records[0].key").isEqualTo("resumes")
                .jsonPath("$.data.records[0].group").isEqualTo("CAREER")
                .jsonPath("$.data.records[0].label").isEqualTo("简历")
                .jsonPath("$.data.records[0].count").isEqualTo(resumes)
                .jsonPath("$.data.records[10].key").isEqualTo("chat_messages")
                .jsonPath("$.data.records[10].count").isEqualTo(chatMessages)
                .jsonPath("$.data.records[11].key").isEqualTo("llm_call_logs")
                .jsonPath("$.data.records[11].count").isEqualTo(callLogs)
                .jsonPath("$.data.files.totalFiles").isEqualTo(4)
                .jsonPath("$.data.files.totalBytes").isEqualTo(7608)
                .jsonPath("$.data.files.categories[0].key").isEqualTo("resumes")
                .jsonPath("$.data.files.categories[0].fileCount").isEqualTo(2)
                .jsonPath("$.data.files.categories[0].totalBytes").isEqualTo(3000)
                .jsonPath("$.data.files.categories[1].key").isEqualTo("job-positions")
                .jsonPath("$.data.files.categories[1].fileCount").isEqualTo(1)
                .jsonPath("$.data.files.categories[1].totalBytes").isEqualTo(512)
                .jsonPath("$.data.files.categories[2].key").isEqualTo("reviews")
                .jsonPath("$.data.files.categories[2].fileCount").isEqualTo(1)
                .jsonPath("$.data.files.categories[2].totalBytes").isEqualTo(4096);

        assertThat(STORAGE_ROOT.resolve("resumes")).exists();
    }

    private int count(String table) {
        Integer value = jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
        return value == null ? 0 : value;
    }
}
