package com.jobpilot.modules.chat.tool;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

/** 工具参数解析、JSON 序列化、错误结果与 JSON Schema 构造的公共支持。 */
public final class ChatToolSupport {

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    private ChatToolSupport() {
    }

    /** 解析模型给出的 arguments 字符串；空串视为空对象，非对象 / 非法 JSON 抛参数异常。 */
    public static JsonNode parseArguments(String raw) {
        if (raw == null || raw.isBlank()) {
            return MAPPER.createObjectNode();
        }
        try {
            JsonNode node = MAPPER.readTree(raw);
            if (node == null || !node.isObject()) {
                throw new ToolArgumentException("工具参数必须是 JSON 对象");
            }
            return node;
        } catch (ToolArgumentException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new ToolArgumentException("工具参数不是合法 JSON");
        }
    }

    public static int intArg(JsonNode args, String name, int defaultValue, int min, int max) {
        JsonNode node = field(args, name);
        if (node == null) {
            return defaultValue;
        }
        if (!node.isIntegralNumber() || !node.canConvertToInt()) {
            throw new ToolArgumentException(name + " 必须是整数");
        }
        int value = node.asInt();
        if (value < min || value > max) {
            throw new ToolArgumentException(name + " 必须在 " + min + " 到 " + max + " 之间");
        }
        return value;
    }

    public static long positiveLongArg(JsonNode args, String name) {
        JsonNode node = field(args, name);
        if (node == null) {
            throw new ToolArgumentException(name + " 不能为空");
        }
        return positiveLong(node, name);
    }

    public static Long optionalPositiveLongArg(JsonNode args, String name) {
        JsonNode node = field(args, name);
        return node == null ? null : positiveLong(node, name);
    }

    public static String optionalText(JsonNode args, String name, int maxLength) {
        JsonNode node = field(args, name);
        if (node == null) {
            return null;
        }
        if (!node.isTextual()) {
            throw new ToolArgumentException(name + " 必须是字符串");
        }
        String value = node.asText().trim();
        if (value.isBlank()) {
            return null;
        }
        if (value.length() > maxLength) {
            throw new ToolArgumentException(name + " 不能超过 " + maxLength + " 个字符");
        }
        return value;
    }

    public static String optionalEnum(JsonNode args, String name, Set<String> allowed) {
        String value = optionalText(args, name, 64);
        if (value == null) {
            return null;
        }
        if (!allowed.contains(value)) {
            throw new ToolArgumentException(name + " 取值非法，可选：" + String.join(" / ", allowed));
        }
        return value;
    }

    public static boolean boolArg(JsonNode args, String name) {
        JsonNode node = field(args, name);
        if (node == null) {
            return false;
        }
        if (!node.isBoolean()) {
            throw new ToolArgumentException(name + " 必须是布尔值");
        }
        return node.asBoolean();
    }

    public static String toJson(Object value) {
        try {
            return MAPPER.writeValueAsString(value);
        } catch (Exception ex) {
            throw new IllegalStateException("工具结果序列化失败", ex);
        }
    }

    /** 对象转为 JsonNode（用于工具参数归一化等场景）。 */
    public static JsonNode toNode(Object value) {
        return MAPPER.valueToTree(value);
    }

    /**
     * 结果超过上限时生成合法 JSON 的截断包装：保留原始 JSON 前缀作为 partial 并标注 truncated，
     * 避免单条详情类工具因结果过长而永远失败。
     */
    public static String truncatedJson(String json, int maxChars) {
        String raw = json == null ? "" : json;
        int keep = Math.max(0, Math.min(raw.length(), maxChars - 200));
        while (true) {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("truncated", true);
            body.put("message", "查询结果过长，已截断，仅保留前部内容；请基于已有数据回答");
            body.put("partial", raw.substring(0, keep));
            String out = toJson(body);
            if (out.length() <= maxChars || keep == 0) {
                return out;
            }
            keep = Math.max(0, keep - Math.max(1, out.length() - maxChars));
        }
    }

    /** 规范化参数 JSON（对象键排序），用于重复调用判定。 */
    public static String canonical(JsonNode args) {
        try {
            Object converted = MAPPER.convertValue(args == null ? MAPPER.createObjectNode() : args, Object.class);
            return MAPPER.writer().with(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
                    .writeValueAsString(converted);
        } catch (Exception ex) {
            return args == null ? "{}" : args.toString();
        }
    }

    public static String errorJson(String code, String message) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("error", code);
        body.put("message", message);
        return toJson(body);
    }

    public static String truncatedErrorJson(String code, String message) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("error", code);
        body.put("message", message);
        body.put("truncated", true);
        return toJson(body);
    }

    public static String truncate(String value, int maxChars) {
        if (value == null || value.length() <= maxChars) {
            return value;
        }
        return value.substring(0, maxChars);
    }

    public static boolean exceeded(String value, int maxChars) {
        return value != null && value.length() > maxChars;
    }

    public static <T> List<T> limit(List<T> values, int max) {
        if (values == null || values.size() <= max) {
            return values == null ? List.of() : values;
        }
        return values.subList(0, max);
    }

    public static Map<String, Object> objectSchema(Map<String, Object> properties, List<String> required) {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", properties);
        if (required != null && !required.isEmpty()) {
            schema.put("required", required);
        }
        schema.put("additionalProperties", false);
        return schema;
    }

    public static Map<String, Object> intProp(String description, int min, int max) {
        Map<String, Object> prop = new LinkedHashMap<>();
        prop.put("type", "integer");
        prop.put("description", description);
        prop.put("minimum", min);
        prop.put("maximum", max);
        return prop;
    }

    public static Map<String, Object> stringProp(String description, int maxLength) {
        Map<String, Object> prop = new LinkedHashMap<>();
        prop.put("type", "string");
        prop.put("description", description);
        prop.put("maxLength", maxLength);
        return prop;
    }

    public static Map<String, Object> boolProp(String description) {
        Map<String, Object> prop = new LinkedHashMap<>();
        prop.put("type", "boolean");
        prop.put("description", description);
        return prop;
    }

    public static Map<String, Object> enumProp(String description, List<String> values) {
        Map<String, Object> prop = new LinkedHashMap<>();
        prop.put("type", "string");
        prop.put("description", description);
        prop.put("enum", values);
        return prop;
    }

    public static Map<String, Object> properties(Object... keyValues) {
        Map<String, Object> props = new LinkedHashMap<>();
        for (int index = 0; index + 1 < keyValues.length; index += 2) {
            props.put(String.valueOf(keyValues[index]), keyValues[index + 1]);
        }
        return props;
    }

    private static long positiveLong(JsonNode node, String name) {
        if (!node.isIntegralNumber() || !node.canConvertToLong()) {
            throw new ToolArgumentException(name + " 必须是正整数");
        }
        long value = node.asLong();
        if (value <= 0) {
            throw new ToolArgumentException(name + " 必须为正整数");
        }
        return value;
    }

    private static JsonNode field(JsonNode args, String name) {
        if (args == null || !args.isObject()) {
            return null;
        }
        JsonNode node = args.get(name);
        return node == null || node.isNull() ? null : node;
    }
}
