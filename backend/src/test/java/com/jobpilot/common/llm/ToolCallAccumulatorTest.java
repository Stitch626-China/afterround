package com.jobpilot.common.llm;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

class ToolCallAccumulatorTest {

    @Test
    void mergesFragmentsByIdAndIndex() {
        ToolCallAccumulator accumulator = new ToolCallAccumulator();
        accumulator.add(new ToolCallDelta(0, "call_a", "list_resumes", "{\"page\":"));
        accumulator.add(new ToolCallDelta(1, "call_b", "list_job_positions", "{\"status\":\"SAVED\"}"));
        accumulator.add(new ToolCallDelta(0, null, null, "1}"));
        accumulator.add(new ToolCallDelta(null, null, null, ""));

        assertThat(accumulator.build()).containsExactly(
                new ToolCall("call_a", "list_resumes", "{\"page\":1}"),
                new ToolCall("call_b", "list_job_positions", "{\"status\":\"SAVED\"}"));
    }

    @Test
    void missingIndexFallsBackToPositionAndMissingIdGetsStableId() {
        ToolCallAccumulator accumulator = new ToolCallAccumulator();
        accumulator.add(new ToolCallDelta(null, null, "get_resume", "{\"resumeId\":1}"));

        List<ToolCall> calls = accumulator.build();
        assertThat(calls).containsExactly(new ToolCall("call_0", "get_resume", "{\"resumeId\":1}"));
        assertThat(accumulator.isEmpty()).isFalse();
    }

    @Test
    void ignoresBlankNamesAndNullDelta() {
        ToolCallAccumulator accumulator = new ToolCallAccumulator();
        accumulator.add(null);
        accumulator.add(new ToolCallDelta(0, "call_x", " ", "{}"));
        assertThat(accumulator.isEmpty()).isFalse();
        assertThat(accumulator.build()).isEmpty();
    }
}
