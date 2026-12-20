package com.jobpilot.modules.chat.tool;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;
import com.jobpilot.common.api.PageResult;
import com.jobpilot.common.llm.ToolDefinition;
import com.jobpilot.modules.job.dto.JobMatchDetailResponse;
import com.jobpilot.modules.job.dto.JobMatchResponse;
import com.jobpilot.modules.job.dto.JobPositionDetailResponse;
import com.jobpilot.modules.job.dto.JobPositionListItemResponse;
import com.jobpilot.modules.job.dto.MatchDimensionResponse;
import com.jobpilot.modules.job.service.JobMatchService;
import com.jobpilot.modules.job.service.JobPositionService;
import com.jobpilot.modules.resume.dto.ResumeAnalysisReportResponse;
import com.jobpilot.modules.resume.dto.ResumeAnalysisStatusResponse;
import com.jobpilot.modules.resume.dto.ResumeDetailResponse;
import com.jobpilot.modules.resume.dto.ResumeListItemResponse;
import com.jobpilot.modules.resume.service.ResumeAnalysisService;
import com.jobpilot.modules.resume.service.ResumeService;
import com.jobpilot.modules.review.dto.ImprovementActionDraftResponse;
import com.jobpilot.modules.review.dto.ImprovementActionResponse;
import com.jobpilot.modules.review.dto.ReviewAnalysisResponse;
import com.jobpilot.modules.review.dto.ReviewQuestionResponse;
import com.jobpilot.modules.review.dto.ReviewSessionDetailResponse;
import com.jobpilot.modules.review.dto.ReviewSessionListItemResponse;
import com.jobpilot.modules.review.dto.ReviewSummaryResponse;
import com.jobpilot.modules.review.dto.ReviewTagResponse;
import com.jobpilot.modules.review.service.ImprovementActionService;
import com.jobpilot.modules.review.service.ReviewSessionService;
import org.junit.jupiter.api.Test;

class ChatToolRegistryTest {

    private static JsonNode args(String json) {
        return ChatToolSupport.parseArguments(json);
    }

    private static String json(ChatTool tool, String argsJson) {
        JsonNode args = args(argsJson);
        tool.validate(args);
        return ChatToolSupport.toJson(tool.execute(args));
    }

    @Test
    void definitionsContainAllEightReadOnlyTools() {
        ResumeChatTools resumes = new ResumeChatTools(mock(ResumeService.class), mock(ResumeAnalysisService.class));
        JobChatTools jobs = new JobChatTools(mock(JobPositionService.class), mock(JobMatchService.class));
        ReviewChatTools reviews = new ReviewChatTools(mock(ReviewSessionService.class),
                mock(ImprovementActionService.class));
        List<ChatTool> tools = List.of(
                resumes.listResumesTool(), resumes.getResumeTool(),
                jobs.listJobPositionsTool(), jobs.getJobPositionTool(), jobs.listJobMatchesTool(),
                reviews.listReviewSessionsTool(), reviews.getReviewSessionTool(), reviews.listImprovementActionsTool());
        ChatToolRegistry registry = new ChatToolRegistry(tools);

        assertThat(registry.size()).isEqualTo(8);
        assertThat(registry.definitions()).extracting(ToolDefinition::name).containsExactly(
                "list_resumes", "get_resume", "list_job_positions", "get_job_position", "list_job_matches",
                "list_review_sessions", "get_review_session", "list_improvement_actions");
        assertThat(registry.find("not_exists")).isNull();
        assertThat(registry.definitions().get(0).parameters()).containsEntry("additionalProperties", false);
    }

    @Test
    void duplicateToolNamesAreRejected() {
        ChatTool a = mock(ChatTool.class);
        ChatTool b = mock(ChatTool.class);
        when(a.name()).thenReturn("same");
        when(b.name()).thenReturn("same");
        assertThatThrownBy(() -> new ChatToolRegistry(List.of(a, b)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("重复");
    }

    @Test
    void resumeToolsReturnCuratedFieldsAndHideHash() {
        ResumeService resumeService = mock(ResumeService.class);
        ResumeAnalysisService analysisService = mock(ResumeAnalysisService.class);
        OffsetDateTime now = OffsetDateTime.now();
        when(resumeService.page(1, 5)).thenReturn(PageResult.of(List.of(
                new ResumeListItemResponse(1L, "a.pdf", "PDF", 100L, "COMPLETED", 88, now, now)), 1, 1, 5));
        when(resumeService.detail(1L)).thenReturn(new ResumeDetailResponse(
                1L, "a.pdf", "PDF", 100L, "COMPLETED", 88, now, now, "secret-hash",
                "简历原文", null, 0));
        ResumeAnalysisReportResponse report = new ResumeAnalysisReportResponse(
                88, List.of(), null, List.of(), List.of(), List.of(), List.of(), "p", "m");
        when(analysisService.status(1L)).thenReturn(
                new ResumeAnalysisStatusResponse(1L, "COMPLETED", null, 0, report));

        ResumeChatTools tools = new ResumeChatTools(resumeService, analysisService);
        String list = json(tools.listResumesTool(), "{\"page\":1,\"size\":5}");
        assertThat(list).contains("a.pdf").contains("88").doesNotContain("secret-hash");

        String detail = json(tools.getResumeTool(), "{\"resumeId\":1}");
        assertThat(detail).contains("\"overallScore\":88").doesNotContain("secret-hash")
                .doesNotContain("resumeText");
        String withText = json(tools.getResumeTool(), "{\"resumeId\":1,\"includeText\":true}");
        assertThat(withText).contains("简历原文");
    }

    @Test
    void jobToolsApplyFiltersAndMapMatchDetails() {
        JobPositionService positionService = mock(JobPositionService.class);
        JobMatchService matchService = mock(JobMatchService.class);
        OffsetDateTime now = OffsetDateTime.now();
        when(positionService.page(1, 5, "SAVED", "上海", "Java")).thenReturn(PageResult.of(List.of(
                new JobPositionListItemResponse(2L, "TEXT", "Java 后端", 9L, "某公司", "上海", 20, 30,
                        "3 年", "本科", "SAVED", null, "COMPLETED", 0, now, now)), 1, 1, 5));
        when(positionService.detail(2L)).thenReturn(new JobPositionDetailResponse(
                2L, "Java 后端", 9L, "某公司", "上海", 20, 30, "3 年", "本科", "SAVED", "备注", "COMPLETED",
                0, now, now, "TEXT", "jd.txt", "JD 原文", List.of("Java"), List.of("Redis"),
                "职责", "要求", "简介", "业务", "互联网", "PRIVATE", "公司原文", List.of("标签"),
                null, "p", "m"));
        when(matchService.page(1, 5, null, 2L)).thenReturn(PageResult.of(List.of(
                new JobMatchResponse(3L, 1L, 2L, "Java 后端", "某公司", "COMPLETED", null, 0, 80,
                        new JobMatchDetailResponse(List.of(new MatchDimensionResponse("skillMatch", "技能匹配", 90, 50)),
                                List.of("经验不足"), List.of("补充项目")),
                        "p", "m", now, now)), 1, 1, 5));

        JobChatTools tools = new JobChatTools(positionService, matchService);
        assertThat(json(tools.listJobPositionsTool(),
                "{\"status\":\"SAVED\",\"city\":\"上海\",\"keyword\":\"Java\"}"))
                .contains("Java 后端").contains("某公司");
        assertThat(json(tools.getJobPositionTool(), "{\"jobPositionId\":2,\"includeRawText\":true}"))
                .contains("JD 原文").contains("PRIVATE");
        assertThat(json(tools.listJobMatchesTool(), "{\"jobPositionId\":2}"))
                .contains("经验不足").contains("\"overallScore\":80");

        assertThatThrownBy(() -> tools.listJobPositionsTool().validate(args("{\"status\":\"UNKNOWN\"}")))
                .isInstanceOf(ToolArgumentException.class)
                .hasMessageContaining("status");
    }

    @Test
    void reviewToolsHideInternalFieldsUnlessTranscriptRequested() {
        ReviewSessionService reviewService = mock(ReviewSessionService.class);
        ImprovementActionService actionService = mock(ImprovementActionService.class);
        OffsetDateTime now = OffsetDateTime.now();
        when(reviewService.page(1, 5, "READY", null, "字节")).thenReturn(PageResult.of(List.of(
                new ReviewSessionListItemResponse(4L, 10L, 8L, "某公司", "后端", 1, "TECH", "TEXT",
                        "READY", "COMPLETED", "COMPLETED", 0, 0, null, "命中片段", now, now)), 1, 1, 5));
        ReviewAnalysisResponse analysis = new ReviewAnalysisResponse(
                List.of(new ReviewQuestionResponse(1, "问题", "回答", 70, List.of(), List.of("Java"),
                        List.of("depth"), "证据", "反馈", "参考")),
                List.of(new ReviewTagResponse("Java", "Java", 0.9, "e")),
                List.of(new ReviewTagResponse("depth", "深度不足", 0.8, "e")),
                new ReviewSummaryResponse("总结", List.of("优势"), List.of("改进"), List.of("准备")),
                List.of(new ImprovementActionDraftResponse("行动", "知识", "原因")),
                "v2", "r1", "t1", true, false, "p", "m");
        when(reviewService.detail(4L)).thenReturn(new ReviewSessionDetailResponse(
                4L, 10L, 8L, "某公司", "后端", 1, "TECH", "TEXT", "READY", "COMPLETED", "COMPLETED",
                0, 0, null, null, now, now, "很长的转写", List.of(), analysis, true, null, null, "audio.mp3"));
        when(actionService.page(1, 5, "TODO", 4L)).thenReturn(PageResult.of(List.of(
                new ImprovementActionResponse(5L, 4L, 10L, 8L, "补充深度", "知识", "TODO", now, null,
                        "证据文本", now, now)), 1, 1, 5));

        ReviewChatTools tools = new ReviewChatTools(reviewService, actionService);
        assertThat(json(tools.listReviewSessionsTool(), "{\"status\":\"READY\",\"keyword\":\"字节\"}"))
                .contains("某公司").contains("命中片段");
        String detail = json(tools.getReviewSessionTool(), "{\"reviewSessionId\":4}");
        assertThat(detail).contains("深度不足").doesNotContain("audio.mp3")
                .doesNotContain("transcriptSegments").doesNotContain("很长的转写");
        String withTranscript = json(tools.getReviewSessionTool(),
                "{\"reviewSessionId\":4,\"includeTranscript\":true}");
        assertThat(withTranscript).contains("很长的转写").doesNotContain("audio.mp3");
        assertThat(json(tools.listImprovementActionsTool(), "{\"status\":\"TODO\",\"sourceReviewId\":4}"))
                .contains("补充深度").contains("证据文本");
    }

    @Test
    void invalidArgumentsAndTypesAreRejected() {
        ResumeChatTools tools = new ResumeChatTools(mock(ResumeService.class), mock(ResumeAnalysisService.class));
        assertThatThrownBy(() -> tools.getResumeTool().validate(args("{}")))
                .isInstanceOf(ToolArgumentException.class)
                .hasMessageContaining("resumeId");
        assertThatThrownBy(() -> tools.getResumeTool().validate(args("{\"resumeId\":0}")))
                .isInstanceOf(ToolArgumentException.class)
                .hasMessageContaining("正整数");
        assertThatThrownBy(() -> tools.listResumesTool().validate(args("{\"page\":4294967297}")))
                .isInstanceOf(ToolArgumentException.class)
                .hasMessageContaining("page");
        assertThatThrownBy(() -> tools.getResumeTool().validate(args("{\"resumeId\":9223372036854775808}")))
                .isInstanceOf(ToolArgumentException.class)
                .hasMessageContaining("resumeId");
        assertThatThrownBy(() -> ChatToolSupport.parseArguments("not-json"))
                .isInstanceOf(ToolArgumentException.class);
        assertThatThrownBy(() -> ChatToolSupport.parseArguments("[1,2]"))
                .isInstanceOf(ToolArgumentException.class)
                .hasMessageContaining("JSON 对象");
        assertThat(ChatToolSupport.errorJson("E", "M")).contains("\"error\":\"E\"");
    }

    @Test
    void normalizedArgumentsMapEquivalentDefaultsAndWhitespaceToSameKey() {
        ResumeChatTools resumes = new ResumeChatTools(mock(ResumeService.class), mock(ResumeAnalysisService.class));
        ChatTool listResumes = resumes.listResumesTool();
        assertThat(ChatToolSupport.canonical(listResumes.normalize(args("{}"))))
                .isEqualTo(ChatToolSupport.canonical(listResumes.normalize(args("{\"page\":1,\"size\":5}"))));

        ReviewChatTools reviews = new ReviewChatTools(mock(ReviewSessionService.class),
                mock(ImprovementActionService.class));
        ChatTool listReviews = reviews.listReviewSessionsTool();
        assertThat(ChatToolSupport.canonical(listReviews.normalize(args("{\"keyword\":\" 复盘 \"}"))))
                .isEqualTo(ChatToolSupport.canonical(listReviews.normalize(args("{\"keyword\":\"复盘\"}"))));
    }
}
