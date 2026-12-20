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
import com.jobpilot.modules.job.dto.JobMatchDetailResponse;
import com.jobpilot.modules.job.dto.JobMatchResponse;
import com.jobpilot.modules.job.dto.JobPositionDetailResponse;
import com.jobpilot.modules.job.dto.JobPositionListItemResponse;
import com.jobpilot.modules.job.dto.MatchDimensionResponse;
import com.jobpilot.modules.job.service.JobMatchService;
import com.jobpilot.modules.job.service.JobPositionService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 模型对话的岗位只读工具（岗位列表 / 详情 / 匹配结果）。 */
@Configuration(proxyBeanMethods = false)
public class JobChatTools {

    private static final int MAX_LONG_TEXT = 6000;
    private static final int MAX_ITEMS = 10;
    private static final List<String> JOB_STATUS_LIST = List.of(
            "SAVED", "APPLIED", "INTERVIEWING", "OFFERED", "REJECTED");
    private static final Set<String> JOB_STATUSES = Collections.unmodifiableSet(
            new LinkedHashSet<>(JOB_STATUS_LIST));

    private final JobPositionService positionService;
    private final JobMatchService matchService;

    public JobChatTools(JobPositionService positionService, JobMatchService matchService) {
        this.positionService = positionService;
        this.matchService = matchService;
    }

    @Bean
    public ChatTool listJobPositionsTool() {
        return new ListJobPositionsTool();
    }

    @Bean
    public ChatTool getJobPositionTool() {
        return new GetJobPositionTool();
    }

    @Bean
    public ChatTool listJobMatchesTool() {
        return new ListJobMatchesTool();
    }

    private final class ListJobPositionsTool implements ChatTool {

        @Override
        public String name() {
            return "list_job_positions";
        }

        @Override
        public String label() {
            return "岗位";
        }

        @Override
        public String description() {
            return "分页查询岗位列表（按创建时间倒序），支持按状态、城市和关键词（岗位名 / 公司名）筛选；"
                    + "需要技能、职责、公司资料等详情时再用 get_job_position。";
        }

        @Override
        public Map<String, Object> parameters() {
            return ChatToolSupport.objectSchema(ChatToolSupport.properties(
                    "page", ChatToolSupport.intProp("页码，从 1 开始，默认 1", 1, 100000),
                    "size", ChatToolSupport.intProp("每页条数，默认 5，最大 10", 1, 10),
                    "status", ChatToolSupport.enumProp("岗位状态筛选", JOB_STATUS_LIST),
                    "city", ChatToolSupport.stringProp("城市筛选（精确匹配）", 64),
                    "keyword", ChatToolSupport.stringProp("关键词（匹配岗位名 / 公司名）", 100)),
                    List.of());
        }

        private Params parse(JsonNode args) {
            return new Params(
                    ChatToolSupport.intArg(args, "page", 1, 1, 100000),
                    ChatToolSupport.intArg(args, "size", 5, 1, 10),
                    ChatToolSupport.optionalEnum(args, "status", JOB_STATUSES),
                    ChatToolSupport.optionalText(args, "city", 64),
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
            PageResult<JobPositionListItemResponse> result = positionService.page(
                    params.page(), params.size(), params.status(), params.city(), params.keyword());
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("total", result.total());
            out.put("page", result.page());
            out.put("size", result.size());
            List<Map<String, Object>> items = new ArrayList<>();
            for (JobPositionListItemResponse item : result.items()) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("id", item.id());
                row.put("title", item.title());
                row.put("companyName", item.companyName());
                row.put("city", item.city());
                row.put("salaryMin", item.salaryMin());
                row.put("salaryMax", item.salaryMax());
                row.put("experience", item.experience());
                row.put("education", item.education());
                row.put("status", item.status());
                row.put("parseStatus", item.parseStatus());
                row.put("createdAt", item.createdAt());
                items.add(row);
            }
            out.put("items", items);
            return out;
        }

        private record Params(int page, int size, String status, String city, String keyword) {
        }
    }

    private final class GetJobPositionTool implements ChatTool {

        @Override
        public String name() {
            return "get_job_position";
        }

        @Override
        public String label() {
            return "岗位";
        }

        @Override
        public String description() {
            return "按 jobPositionId 查询单个岗位详情（技能要求、职责、任职要求、薪资、状态与公司资料）；"
                    + "includeRawText=true 时附带截断后的 JD 原文，默认不返回原文。";
        }

        @Override
        public Map<String, Object> parameters() {
            return ChatToolSupport.objectSchema(ChatToolSupport.properties(
                    "jobPositionId", ChatToolSupport.intProp("岗位 id（正整数）", 1, Integer.MAX_VALUE),
                    "includeRawText", ChatToolSupport.boolProp("是否附带 JD 原文（截断），默认 false")),
                    List.of("jobPositionId"));
        }

        private Params parse(JsonNode args) {
            return new Params(
                    ChatToolSupport.positiveLongArg(args, "jobPositionId"),
                    ChatToolSupport.boolArg(args, "includeRawText"));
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
            JobPositionDetailResponse detail = positionService.detail(params.jobPositionId());
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("id", detail.id());
            out.put("title", detail.title());
            out.put("companyId", detail.companyId());
            out.put("companyName", detail.companyName());
            out.put("city", detail.city());
            out.put("salaryMin", detail.salaryMin());
            out.put("salaryMax", detail.salaryMax());
            out.put("experience", detail.experience());
            out.put("education", detail.education());
            out.put("status", detail.status());
            out.put("remark", detail.remark());
            out.put("parseStatus", detail.parseStatus());
            out.put("createdAt", detail.createdAt());
            out.put("updatedAt", detail.updatedAt());
            out.put("mustHaveSkills", detail.mustHaveSkills());
            out.put("niceToHaveSkills", detail.niceToHaveSkills());
            out.put("responsibility", detail.responsibility());
            out.put("requirements", detail.requirements());
            out.put("companyIntro", detail.companyIntro());
            out.put("companyBusiness", detail.companyBusiness());
            out.put("companyIndustry", detail.companyIndustry());
            out.put("companyOwnershipType", detail.companyOwnershipType());
            out.put("companyTags", detail.companyTags());
            if (params.includeRawText() && detail.rawText() != null) {
                out.put("rawText", ChatToolSupport.truncate(detail.rawText(), MAX_LONG_TEXT));
                if (ChatToolSupport.exceeded(detail.rawText(), MAX_LONG_TEXT)) {
                    out.put("truncated", true);
                }
            }
            return out;
        }

        private record Params(long jobPositionId, boolean includeRawText) {
        }
    }

    private final class ListJobMatchesTool implements ChatTool {

        @Override
        public String name() {
            return "list_job_matches";
        }

        @Override
        public String label() {
            return "岗位匹配";
        }

        @Override
        public String description() {
            return "分页查询简历与岗位的匹配结果（按创建时间倒序），可按 resumeId 或 jobPositionId 过滤；"
                    + "返回匹配总分、三维得分、差距与准备建议。";
        }

        @Override
        public Map<String, Object> parameters() {
            return ChatToolSupport.objectSchema(ChatToolSupport.properties(
                    "page", ChatToolSupport.intProp("页码，从 1 开始，默认 1", 1, 100000),
                    "size", ChatToolSupport.intProp("每页条数，默认 5，最大 10", 1, 10),
                    "resumeId", ChatToolSupport.intProp("按简历 id 过滤（正整数）", 1, Integer.MAX_VALUE),
                    "jobPositionId", ChatToolSupport.intProp("按岗位 id 过滤（正整数）", 1, Integer.MAX_VALUE)),
                    List.of());
        }

        private Params parse(JsonNode args) {
            return new Params(
                    ChatToolSupport.intArg(args, "page", 1, 1, 100000),
                    ChatToolSupport.intArg(args, "size", 5, 1, 10),
                    ChatToolSupport.optionalPositiveLongArg(args, "resumeId"),
                    ChatToolSupport.optionalPositiveLongArg(args, "jobPositionId"));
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
            PageResult<JobMatchResponse> result = matchService.page(
                    params.page(), params.size(), params.resumeId(), params.jobPositionId());
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("total", result.total());
            out.put("page", result.page());
            out.put("size", result.size());
            List<Map<String, Object>> items = new ArrayList<>();
            for (JobMatchResponse item : result.items()) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("id", item.id());
                row.put("resumeId", item.resumeId());
                row.put("jobPositionId", item.jobPositionId());
                row.put("jobPositionTitle", item.jobPositionTitle());
                row.put("companyName", item.companyName());
                row.put("status", item.status());
                row.put("error", item.error());
                row.put("overallScore", item.overallScore());
                row.put("detail", detail(item.detail()));
                row.put("createdAt", item.createdAt());
                row.put("updatedAt", item.updatedAt());
                items.add(row);
            }
            out.put("items", items);
            return out;
        }

        private Map<String, Object> detail(JobMatchDetailResponse detail) {
            if (detail == null) {
                return null;
            }
            Map<String, Object> map = new LinkedHashMap<>();
            List<Map<String, Object>> dimensions = new ArrayList<>();
            for (MatchDimensionResponse dimension : detail.dimensions() == null
                    ? List.<MatchDimensionResponse>of() : ChatToolSupport.limit(detail.dimensions(), MAX_ITEMS)) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("key", dimension.key());
                row.put("label", dimension.label());
                row.put("score", dimension.score());
                row.put("weight", dimension.weight());
                dimensions.add(row);
            }
            map.put("dimensions", dimensions);
            map.put("gaps", ChatToolSupport.limit(detail.gaps(), MAX_ITEMS));
            map.put("preparationAdvice", ChatToolSupport.limit(detail.preparationAdvice(), MAX_ITEMS));
            return map;
        }

        private record Params(int page, int size, Long resumeId, Long jobPositionId) {
        }
    }
}
