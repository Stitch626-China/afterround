package com.jobpilot.modules.chat.tool;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.fasterxml.jackson.databind.JsonNode;
import com.jobpilot.common.api.PageResult;
import com.jobpilot.modules.review.dto.ImprovementActionDraftResponse;
import com.jobpilot.modules.review.dto.ImprovementActionResponse;
import com.jobpilot.modules.review.dto.ReviewAnalysisResponse;
import com.jobpilot.modules.review.dto.ReviewDimensionScoreResponse;
import com.jobpilot.modules.review.dto.ReviewQuestionResponse;
import com.jobpilot.modules.review.dto.ReviewSessionDetailResponse;
import com.jobpilot.modules.review.dto.ReviewSessionListItemResponse;
import com.jobpilot.modules.review.dto.ReviewSummaryResponse;
import com.jobpilot.modules.review.dto.ReviewTagResponse;
import com.jobpilot.modules.review.service.ImprovementActionService;
import com.jobpilot.modules.review.service.ReviewSessionService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 模型对话的复盘只读工具（复盘列表 / 详情 / 改进行动）。 */
@Configuration(proxyBeanMethods = false)
public class ReviewChatTools {

    private static final int MAX_LONG_TEXT = 6000;
    private static final int MAX_ITEMS = 10;
    private static final List<String> REVIEW_STATUS_LIST = List.of(
            "UPLOADED", "TRANSCRIBING", "ANALYZING", "READY", "FAILED");
    private static final Set<String> REVIEW_STATUSES = Collections.unmodifiableSet(
            new LinkedHashSet<>(REVIEW_STATUS_LIST));
    private static final List<String> ACTION_STATUS_LIST = List.of(
            "TODO", "IN_PROGRESS", "VERIFIED", "DROPPED");
    private static final Set<String> ACTION_STATUSES = Collections.unmodifiableSet(
            new LinkedHashSet<>(ACTION_STATUS_LIST));

    private final ReviewSessionService reviewService;
    private final ImprovementActionService actionService;

    public ReviewChatTools(ReviewSessionService reviewService, ImprovementActionService actionService) {
        this.reviewService = reviewService;
        this.actionService = actionService;
    }

    @Bean
    public ChatTool listReviewSessionsTool() {
        return new ListReviewSessionsTool();
    }

    @Bean
    public ChatTool getReviewSessionTool() {
        return new GetReviewSessionTool();
    }

    @Bean
    public ChatTool listImprovementActionsTool() {
        return new ListImprovementActionsTool();
    }

    private final class ListReviewSessionsTool implements ChatTool {

        @Override
        public String name() {
            return "list_review_sessions";
        }

        @Override
        public String label() {
            return "复盘";
        }

        @Override
        public String description() {
            return "分页查询面试复盘列表（按创建时间倒序），可按状态和关键词（转写 / 笔记 / 公司 / 岗位）筛选；"
                    + "需要逐题分析、失分标签与总结时再用 get_review_session。";
        }

        @Override
        public Map<String, Object> parameters() {
            return ChatToolSupport.objectSchema(ChatToolSupport.properties(
                    "page", ChatToolSupport.intProp("页码，从 1 开始，默认 1", 1, 100000),
                    "size", ChatToolSupport.intProp("每页条数，默认 5，最大 10", 1, 10),
                    "status", ChatToolSupport.enumProp("复盘状态筛选", REVIEW_STATUS_LIST),
                    "keyword", ChatToolSupport.stringProp("关键词（转写 / 笔记 / 公司 / 岗位）", 100)),
                    List.of());
        }

        private Params parse(JsonNode args) {
            return new Params(
                    ChatToolSupport.intArg(args, "page", 1, 1, 100000),
                    ChatToolSupport.intArg(args, "size", 5, 1, 10),
                    ChatToolSupport.optionalEnum(args, "status", REVIEW_STATUSES),
                    ChatToolSupport.optionalText(args, "keyword", 100));
        }

        @Override
        public void validate(JsonNode args) {
            parse(args);
        }

        @Override
        public JsonNode normalize(JsonNode args) {
            return ChatToolSupport.toNode(parse(args));
        }

        @Override
        public Object execute(JsonNode args) {
            Params params = parse(args);
            PageResult<ReviewSessionListItemResponse> result = reviewService.page(
                    params.page(), params.size(), params.status(), null, params.keyword());
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("total", result.total());
            out.put("page", result.page());
            out.put("size", result.size());
            List<Map<String, Object>> items = new ArrayList<>();
            for (ReviewSessionListItemResponse item : result.items()) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("id", item.id());
                row.put("companyName", item.companyName());
                row.put("jobTitle", item.jobTitle());
                row.put("roundNo", item.roundNo());
                row.put("roundType", item.roundType());
                row.put("inputType", item.inputType());
                row.put("status", item.status());
                row.put("analyzeStatus", item.analyzeStatus());
                row.put("matchSnippet", ChatToolSupport.truncate(item.matchSnippet(), 500));
                row.put("createdAt", item.createdAt());
                row.put("updatedAt", item.updatedAt());
                items.add(row);
            }
            out.put("items", items);
            return out;
        }

        private record Params(int page, int size, String status, String keyword) {
        }
    }

    private final class GetReviewSessionTool implements ChatTool {

        @Override
        public String name() {
            return "get_review_session";
        }

        @Override
        public String label() {
            return "复盘";
        }

        @Override
        public String description() {
            return "按 reviewSessionId 查询单场复盘详情与分析（总结、逐题点评、知识点、失分标签、改进草稿）；"
                    + "includeTranscript=true 时附带截断后的转写文本，默认不返回转写。";
        }

        @Override
        public Map<String, Object> parameters() {
            return ChatToolSupport.objectSchema(ChatToolSupport.properties(
                    "reviewSessionId", ChatToolSupport.intProp("复盘 id（正整数）", 1, Integer.MAX_VALUE),
                    "includeTranscript", ChatToolSupport.boolProp("是否附带截断后的转写，默认 false")),
                    List.of("reviewSessionId"));
        }

        private Params parse(JsonNode args) {
            return new Params(
                    ChatToolSupport.positiveLongArg(args, "reviewSessionId"),
                    ChatToolSupport.boolArg(args, "includeTranscript"));
        }

        @Override
        public void validate(JsonNode args) {
            parse(args);
        }

        @Override
        public JsonNode normalize(JsonNode args) {
            return ChatToolSupport.toNode(parse(args));
        }

        @Override
        public Object execute(JsonNode args) {
            Params params = parse(args);
            ReviewSessionDetailResponse detail = reviewService.detail(params.reviewSessionId());
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("id", detail.id());
            out.put("interviewEventId", detail.interviewEventId());
            out.put("applicationId", detail.applicationId());
            out.put("companyName", detail.companyName());
            out.put("jobTitle", detail.jobTitle());
            out.put("roundNo", detail.roundNo());
            out.put("roundType", detail.roundType());
            out.put("inputType", detail.inputType());
            out.put("status", detail.status());
            out.put("asrStatus", detail.asrStatus());
            out.put("analyzeStatus", detail.analyzeStatus());
            out.put("createdAt", detail.createdAt());
            out.put("updatedAt", detail.updatedAt());
            out.put("confirmed", detail.confirmed());
            out.put("analysis", analysis(detail.analysis()));
            if (params.includeTranscript() && detail.transcript() != null) {
                out.put("transcript", ChatToolSupport.truncate(detail.transcript(), MAX_LONG_TEXT));
                if (ChatToolSupport.exceeded(detail.transcript(), MAX_LONG_TEXT)) {
                    out.put("truncated", true);
                }
            }
            return out;
        }

        private Map<String, Object> analysis(ReviewAnalysisResponse analysis) {
            if (analysis == null) {
                return null;
            }
            Map<String, Object> map = new LinkedHashMap<>();
            List<Map<String, Object>> questions = new ArrayList<>();
            for (ReviewQuestionResponse question : ChatToolSupport.limit(analysis.questions(), MAX_ITEMS)) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("questionIndex", question.questionIndex());
                row.put("question", question.question());
                row.put("answerSummary", question.answerSummary());
                row.put("score", question.score());
                List<Map<String, Object>> dimensions = new ArrayList<>();
                for (ReviewDimensionScoreResponse dimension : question.dimensions() == null
                        ? List.<ReviewDimensionScoreResponse>of() : question.dimensions()) {
                    Map<String, Object> d = new LinkedHashMap<>();
                    d.put("dimension", dimension.dimension());
                    d.put("label", dimension.label());
                    d.put("score", dimension.score());
                    dimensions.add(d);
                }
                row.put("dimensions", dimensions);
                row.put("topics", question.topics());
                row.put("lossTags", question.lossTags());
                row.put("evidence", question.evidence());
                row.put("feedback", question.feedback());
                row.put("referenceAnswer", question.referenceAnswer());
                questions.add(row);
            }
            map.put("questions", questions);
            map.put("topics", tags(analysis.topics()));
            map.put("lossTags", tags(analysis.lossTags()));
            map.put("summary", summary(analysis.summary()));
            List<Map<String, Object>> actions = new ArrayList<>();
            for (ImprovementActionDraftResponse action : ChatToolSupport.limit(analysis.actions(), MAX_ITEMS)) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("action", action.action());
                row.put("category", action.category());
                row.put("reason", action.reason());
                actions.add(row);
            }
            map.put("actions", actions);
            map.put("confirmed", analysis.confirmed());
            map.put("degraded", analysis.degraded());
            map.put("promptVersion", analysis.promptVersion());
            map.put("rubricVersion", analysis.rubricVersion());
            map.put("taxonomyVersion", analysis.taxonomyVersion());
            return map;
        }

        private List<Map<String, Object>> tags(List<ReviewTagResponse> tags) {
            List<Map<String, Object>> list = new ArrayList<>();
            for (ReviewTagResponse tag : ChatToolSupport.limit(tags, MAX_ITEMS)) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("tag", tag.tag());
                row.put("label", tag.label());
                row.put("confidence", tag.confidence());
                list.add(row);
            }
            return list;
        }

        private Map<String, Object> summary(ReviewSummaryResponse summary) {
            if (summary == null) {
                return null;
            }
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("overall", summary.overall());
            map.put("strengths", ChatToolSupport.limit(summary.strengths(), MAX_ITEMS));
            map.put("improvements", ChatToolSupport.limit(summary.improvements(), MAX_ITEMS));
            map.put("nextPreparation", ChatToolSupport.limit(summary.nextPreparation(), MAX_ITEMS));
            return map;
        }

        private record Params(long reviewSessionId, boolean includeTranscript) {
        }
    }

    private final class ListImprovementActionsTool implements ChatTool {

        @Override
        public String name() {
            return "list_improvement_actions";
        }

        @Override
        public String label() {
            return "改进动作";
        }

        @Override
        public String description() {
            return "分页查询改进行动列表（按创建时间倒序），可按状态或来源复盘 id 过滤；"
                    + "返回行动内容、分类、状态、截止时间与验证证据。";
        }

        @Override
        public Map<String, Object> parameters() {
            return ChatToolSupport.objectSchema(ChatToolSupport.properties(
                    "page", ChatToolSupport.intProp("页码，从 1 开始，默认 1", 1, 100000),
                    "size", ChatToolSupport.intProp("每页条数，默认 5，最大 10", 1, 10),
                    "status", ChatToolSupport.enumProp("改进行动状态筛选", ACTION_STATUS_LIST),
                    "sourceReviewId", ChatToolSupport.intProp("按来源复盘 id 过滤（正整数）", 1, Integer.MAX_VALUE)),
                    List.of());
        }

        private Params parse(JsonNode args) {
            return new Params(
                    ChatToolSupport.intArg(args, "page", 1, 1, 100000),
                    ChatToolSupport.intArg(args, "size", 5, 1, 10),
                    ChatToolSupport.optionalEnum(args, "status", ACTION_STATUSES),
                    ChatToolSupport.optionalPositiveLongArg(args, "sourceReviewId"));
        }

        @Override
        public void validate(JsonNode args) {
            parse(args);
        }

        @Override
        public JsonNode normalize(JsonNode args) {
            return ChatToolSupport.toNode(parse(args));
        }

        @Override
        public Object execute(JsonNode args) {
            Params params = parse(args);
            PageResult<ImprovementActionResponse> result = actionService.page(
                    params.page(), params.size(), params.status(), params.sourceReviewId());
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("total", result.total());
            out.put("page", result.page());
            out.put("size", result.size());
            List<Map<String, Object>> items = new ArrayList<>();
            for (ImprovementActionResponse item : result.items()) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("id", item.id());
                row.put("sourceReviewId", item.sourceReviewId());
                row.put("sourceEventId", item.sourceEventId());
                row.put("applicationId", item.applicationId());
                row.put("action", item.action());
                row.put("category", item.category());
                row.put("status", item.status());
                row.put("dueAt", item.dueAt());
                row.put("verifiedEventId", item.verifiedEventId());
                row.put("evidence", ChatToolSupport.truncate(item.evidence(), 1000));
                row.put("createdAt", item.createdAt());
                row.put("updatedAt", item.updatedAt());
                items.add(row);
            }
            out.put("items", items);
            return out;
        }

        private record Params(int page, int size, String status, Long sourceReviewId) {
        }
    }
}
