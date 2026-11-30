package com.jobpilot.modules.eval.core;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.jobpilot.common.api.ErrorCode;
import com.jobpilot.common.exception.BizException;
import com.jobpilot.modules.job.ai.AiJobPositionParse;
import com.jobpilot.modules.llm.dto.LlmScene;
import com.jobpilot.modules.resume.ai.AiResumeAnalysis;
import com.jobpilot.modules.review.ai.AiReviewAnalysis;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * 3 个评测场景的元数据与语料：场景 → 提示词 key、模型作用域、输出 DTO。
 *
 * <p>语料优先从 {@code app.eval.corpus-dir}（仓库外私有目录）加载；未配置时回退 classpath 内置公开样例。
 * 哈希用于可比性判定。
 */
@Component
public class EvalSceneCatalog {

    private static final Logger log = LoggerFactory.getLogger(EvalSceneCatalog.class);

    public record EvalScene(String key, String name, String promptKey, LlmScene llmScene, boolean globalModel,
                            Class<?> outputType) {
    }

    private static final List<EvalScene> SCENES = List.of(
            new EvalScene("resume-analysis", "简历分析", "resume-analysis",
                    LlmScene.RESUME_ANALYZE, false, AiResumeAnalysis.class),
            new EvalScene("jd-parse", "JD 解析", "job-position-parse", null, true, AiJobPositionParse.class),
            new EvalScene("review-analyze", "复盘分析", "review-analyze",
                    LlmScene.REVIEW_ANALYZE, false, AiReviewAnalysis.class));

    private final List<EvalCase> cases;
    private final Map<String, String> hashes = new LinkedHashMap<>();

    /** 测试与无外部目录场景使用 classpath 内置语料。 */
    public EvalSceneCatalog() {
        this("");
    }

    @Autowired
    public EvalSceneCatalog(@Value("${app.eval.corpus-dir:}") String corpusDir) {
        if (StringUtils.hasText(corpusDir)) {
            Path root = Path.of(corpusDir.trim());
            if (!Files.isDirectory(root)) {
                throw new IllegalStateException("评测语料目录不存在: " + root);
            }
            this.cases = EvalCorpus.load(root);
            if (this.cases.isEmpty()) {
                throw new IllegalStateException("评测语料目录未加载到任何 case: " + root);
            }
            log.info("已从外部目录加载评测语料 {} 份: {}", cases.size(), root);
        } else {
            this.cases = EvalCorpus.load(new PathMatchingResourcePatternResolver());
            log.info("已从 classpath 加载内置评测语料 {} 份", cases.size());
        }
        SCENES.forEach(scene -> hashes.put(scene.key(), hash(scene.key())));
    }

    public List<EvalScene> all() {
        return SCENES;
    }

    public EvalScene get(String key) {
        return SCENES.stream().filter(scene -> scene.key().equals(key)).findFirst()
                .orElseThrow(() -> BizException.of(ErrorCode.BAD_REQUEST, "不支持的评测场景: " + key));
    }

    /** 指定场景的全部语料，顺序稳定（场景顺序 + case id）。 */
    public List<EvalCase> cases(List<String> scenes) {
        return cases.stream().filter(item -> scenes.contains(item.scene())).toList();
    }

    public int caseCount(String scene) {
        return (int) cases.stream().filter(item -> item.scene().equals(scene)).count();
    }

    public String corpusHash(String scene) {
        return hashes.get(scene);
    }

    /** 运行级语料指纹：按场景顺序拼接，场景子集不同即不可比。 */
    public String combinedCorpusHash(List<String> scenes) {
        StringBuilder builder = new StringBuilder();
        SCENES.stream().map(EvalScene::key).filter(scenes::contains)
                .forEach(key -> builder.append(key).append('=').append(hashes.get(key)).append('\n'));
        return sha256(builder.toString());
    }

    private String hash(String scene) {
        StringBuilder builder = new StringBuilder();
        cases.stream().filter(item -> item.scene().equals(scene)).forEach(item -> {
            builder.append(item.id()).append('\n').append(item.input()).append('\n')
                    .append(item.meta()).append('\n').append(item.expect()).append('\n');
            // 可选背景材料同样会进入模型输入，必须计入语料指纹
            item.files().forEach((name, text) -> builder.append(name).append('=').append(text).append('\n'));
        });
        return sha256(builder.toString());
    }

    public static String sha256(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 不可用", ex);
        }
    }
}
