package com.jobpilot.modules.chat.tool;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;
import com.jobpilot.common.api.PageResult;
import com.jobpilot.modules.resume.dto.AnalysisDimensionResponse;
import com.jobpilot.modules.resume.dto.CareerDirectionResponse;
import com.jobpilot.modules.resume.dto.QuoteItemResponse;
import com.jobpilot.modules.resume.dto.ResumeAnalysisReportResponse;
import com.jobpilot.modules.resume.dto.ResumeAnalysisStatusResponse;
import com.jobpilot.modules.resume.dto.ResumeBasicInfoResponse;
import com.jobpilot.modules.resume.dto.ResumeDetailResponse;
import com.jobpilot.modules.resume.dto.ResumeListItemResponse;
import com.jobpilot.modules.resume.dto.SuggestionItemResponse;
import com.jobpilot.modules.resume.service.ResumeAnalysisService;
import com.jobpilot.modules.resume.service.ResumeService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 模型对话的简历只读工具（列表 + 详情分析报告）。 */
@Configuration(proxyBeanMethods = false)
public class ResumeChatTools {

    private static final int MAX_LONG_TEXT = 6000;
    private static final int MAX_ITEMS = 10;

    private final ResumeService resumeService;
    private final ResumeAnalysisService analysisService;

    public ResumeChatTools(ResumeService resumeService, ResumeAnalysisService analysisService) {
        this.resumeService = resumeService;
        this.analysisService = analysisService;
    }

    @Bean
    public ChatTool listResumesTool() {
        return new ListResumesTool();
    }

    @Bean
    public ChatTool getResumeTool() {
        return new GetResumeTool();
    }

    private final class ListResumesTool implements ChatTool {

        @Override
        public String name() {
            return "list_resumes";
        }

        @Override
        public String label() {
            return "简历";
        }

        @Override
        public String description() {
            return "分页查询简历列表（按创建时间倒序），返回 id、文件名、分析状态与总分等摘要；"
                    + "需要分析报告详情或简历原文时再用 get_resume。";
        }

        @Override
        public Map<String, Object> parameters() {
            return ChatToolSupport.objectSchema(ChatToolSupport.properties(
                    "page", ChatToolSupport.intProp("页码，从 1 开始，默认 1", 1, 100000),
                    "size", ChatToolSupport.intProp("每页条数，默认 5，最大 10", 1, 10)), List.of());
        }

        private Params parse(JsonNode args) {
            return new Params(
                    ChatToolSupport.intArg(args, "page", 1, 1, 100000),
                    ChatToolSupport.intArg(args, "size", 5, 1, 10));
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
            PageResult<ResumeListItemResponse> result = resumeService.page(params.page(), params.size());
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("total", result.total());
            out.put("page", result.page());
            out.put("size", result.size());
            List<Map<String, Object>> items = new ArrayList<>();
            for (ResumeListItemResponse item : result.items()) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("id", item.id());
                row.put("fileName", item.fileName());
                row.put("analyzeStatus", item.analyzeStatus());
                row.put("overallScore", item.overallScore());
                row.put("createdAt", item.createdAt());
                items.add(row);
            }
            out.put("items", items);
            return out;
        }

        private record Params(int page, int size) {
        }
    }

    private final class GetResumeTool implements ChatTool {

        @Override
        public String name() {
            return "get_resume";
        }

        @Override
        public String label() {
            return "简历";
        }

        @Override
        public String description() {
            return "按 resumeId 查询单份简历详情与分析报告（总分、五维、基本信息、优势、短板、优化建议、职业方向）；"
                    + "includeText=true 时附带截断后的简历原文，默认不返回原文。";
        }

        @Override
        public Map<String, Object> parameters() {
            return ChatToolSupport.objectSchema(ChatToolSupport.properties(
                    "resumeId", ChatToolSupport.intProp("简历 id（正整数）", 1, Integer.MAX_VALUE),
                    "includeText", ChatToolSupport.boolProp("是否附带简历原文（截断），默认 false")),
                    List.of("resumeId"));
        }

        private Params parse(JsonNode args) {
            return new Params(
                    ChatToolSupport.positiveLongArg(args, "resumeId"),
                    ChatToolSupport.boolArg(args, "includeText"));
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
            ResumeDetailResponse detail = resumeService.detail(params.resumeId());
            ResumeAnalysisStatusResponse analysis = analysisService.status(params.resumeId());
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("id", detail.id());
            out.put("fileName", detail.fileName());
            out.put("fileType", detail.fileType());
            out.put("fileSize", detail.fileSize());
            out.put("analyzeStatus", detail.analyzeStatus());
            out.put("overallScore", detail.overallScore());
            out.put("createdAt", detail.createdAt());
            out.put("updatedAt", detail.updatedAt());
            out.put("analyzeError", detail.analyzeError());
            out.put("retryCount", detail.retryCount());
            out.put("analysisStatus", analysis.status());
            out.put("analysisError", analysis.error());
            out.put("report", analysis.report() == null ? null : report(analysis.report()));
            if (params.includeText() && detail.resumeText() != null) {
                out.put("resumeText", ChatToolSupport.truncate(detail.resumeText(), MAX_LONG_TEXT));
                if (ChatToolSupport.exceeded(detail.resumeText(), MAX_LONG_TEXT)) {
                    out.put("truncated", true);
                }
            }
            return out;
        }

        private Map<String, Object> report(ResumeAnalysisReportResponse report) {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("overallScore", report.overallScore());
            List<Map<String, Object>> dimensions = new ArrayList<>();
            for (AnalysisDimensionResponse dimension : report.dimensions() == null
                    ? List.<AnalysisDimensionResponse>of() : report.dimensions()) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("key", dimension.key());
                row.put("label", dimension.label());
                row.put("score", dimension.score());
                row.put("weight", dimension.weight());
                dimensions.add(row);
            }
            map.put("dimensions", dimensions);
            ResumeBasicInfoResponse basic = report.basicInfo();
            if (basic == null) {
                map.put("basicInfo", null);
            } else {
                Map<String, Object> info = new LinkedHashMap<>();
                info.put("name", basic.name());
                info.put("yearsOfExperience", basic.yearsOfExperience());
                info.put("techDirection", basic.techDirection());
                info.put("currentMonthlySalary", basic.currentMonthlySalary());
                info.put("expectedMonthlySalary", basic.expectedMonthlySalary());
                map.put("basicInfo", info);
            }
            List<Map<String, Object>> strengths = new ArrayList<>();
            for (QuoteItemResponse item : ChatToolSupport.limit(report.strengths(), MAX_ITEMS)) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("quote", item.quote());
                row.put("comment", item.comment());
                strengths.add(row);
            }
            map.put("strengths", strengths);
            List<Map<String, Object>> weaknesses = new ArrayList<>();
            for (QuoteItemResponse item : ChatToolSupport.limit(report.weaknesses(), MAX_ITEMS)) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("quote", item.quote());
                row.put("comment", item.comment());
                weaknesses.add(row);
            }
            map.put("weaknesses", weaknesses);
            List<Map<String, Object>> suggestions = new ArrayList<>();
            for (SuggestionItemResponse item : ChatToolSupport.limit(report.suggestions(), MAX_ITEMS)) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("original", item.original());
                row.put("improved", item.improved());
                row.put("reason", item.reason());
                suggestions.add(row);
            }
            map.put("suggestions", suggestions);
            List<Map<String, Object>> directions = new ArrayList<>();
            for (CareerDirectionResponse item : ChatToolSupport.limit(report.careerDirections(), MAX_ITEMS)) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("direction", item.direction());
                row.put("matchReason", item.matchReason());
                row.put("skillGaps", item.skillGaps());
                row.put("interviewFocus", item.interviewFocus());
                directions.add(row);
            }
            map.put("careerDirections", directions);
            return map;
        }

        private record Params(long resumeId, boolean includeText) {
        }
    }
}
