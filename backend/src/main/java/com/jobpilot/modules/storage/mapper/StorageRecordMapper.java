package com.jobpilot.modules.storage.mapper;

import java.util.Map;

import org.apache.ibatis.annotations.Select;

/**
 * 数据概览聚合查询：各业务表精确记录条数。
 * 单条 SQL、单次数据库往返，不做 JOIN、不加载实体；表名均为静态常量，不接受外部输入。
 */
public interface StorageRecordMapper {

    @Select("""
            SELECT
                (SELECT COUNT(*) FROM resumes) AS resumes,
                (SELECT COUNT(*) FROM companies) AS companies,
                (SELECT COUNT(*) FROM job_positions) AS job_positions,
                (SELECT COUNT(*) FROM applications) AS applications,
                (SELECT COUNT(*) FROM offers) AS offers,
                (SELECT COUNT(*) FROM interview_events) AS interview_events,
                (SELECT COUNT(*) FROM review_sessions) AS review_sessions,
                (SELECT COUNT(*) FROM improvement_actions) AS improvement_actions,
                (SELECT COUNT(*) FROM interview_sessions) AS interview_sessions,
                (SELECT COUNT(*) FROM chat_sessions) AS chat_sessions,
                (SELECT COUNT(*) FROM chat_messages) AS chat_messages,
                (SELECT COUNT(*) FROM llm_call_logs) AS llm_call_logs,
                (SELECT COUNT(*) FROM llm_eval_runs) AS llm_eval_runs,
                (SELECT COUNT(*) FROM llm_eval_baselines) AS llm_eval_baselines
            """)
    Map<String, Object> tableCounts();
}
