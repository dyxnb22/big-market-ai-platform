package com.dyx.market.types.util;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.ArrayList;
import java.util.List;

/**
 * 平台唯一 JSON 门面：统一使用 Jackson，取代历史 fastjson 双栈。
 * <p>
 * 解析行为对齐原 fastjson 语义：未知字段忽略、空/空白输入返回 null、
 * 序列化省略 null 字段；导航型读取使用 {@link JsonNode} 辅助方法。
 */
public final class JsonUtils {

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
            // 对齐 fastjson：无属性的透明对象（如 new Object()）序列化为 {} 而非报错。
            .configure(SerializationFeature.FAIL_ON_EMPTY_BEANS, false)
            .setSerializationInclusion(JsonInclude.Include.NON_NULL);

    private JsonUtils() {
    }

    public static ObjectMapper mapper() {
        return MAPPER;
    }

    public static String toJSONString(Object value) {
        if (value == null) return null;
        try {
            return MAPPER.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalStateException("JSON serialize failed", e);
        }
    }

    public static <T> T parseObject(String json, Class<T> type) {
        if (json == null || json.isBlank()) return null;
        try {
            return MAPPER.readValue(json, type);
        } catch (Exception e) {
            throw new IllegalStateException("JSON parse failed: " + e.getMessage(), e);
        }
    }

    public static <T> T parseObject(String json, TypeReference<T> type) {
        if (json == null || json.isBlank()) return null;
        try {
            return MAPPER.readValue(json, type);
        } catch (Exception e) {
            throw new IllegalStateException("JSON parse failed: " + e.getMessage(), e);
        }
    }

    public static <T> List<T> parseArray(String json, Class<T> elementType) {
        if (json == null || json.isBlank()) return null;
        try {
            return MAPPER.readValue(json, MAPPER.getTypeFactory().constructCollectionType(List.class, elementType));
        } catch (Exception e) {
            throw new IllegalStateException("JSON parse failed: " + e.getMessage(), e);
        }
    }

    /** 解析为树；空/非法输入返回 null（由调用方决定兜底），与原 fastjson 返回 null 语义一致。 */
    public static JsonNode parseTree(String json) {
        if (json == null || json.isBlank()) return null;
        try {
            return MAPPER.readTree(json);
        } catch (Exception e) {
            return null;
        }
    }

    public static String text(JsonNode node, String field) {
        if (node == null) return null;
        JsonNode v = node.path(field);
        return v.isMissingNode() || v.isNull() ? null : v.asText();
    }

    public static Long longValue(JsonNode node, String field) {
        if (node == null) return null;
        JsonNode v = node.path(field);
        return v.isMissingNode() || v.isNull() || !v.canConvertToLong() ? null : v.asLong();
    }

    /** 对齐 fastjson {@code getLongValue}：缺失或非数值时返回 0。 */
    public static long longOrZero(JsonNode node, String field) {
        Long v = longValue(node, field);
        return v == null ? 0L : v;
    }

    public static Boolean boolValue(JsonNode node, String field) {
        if (node == null) return null;
        JsonNode v = node.path(field);
        return v.isMissingNode() || v.isNull() ? null : v.asBoolean();
    }

    public static List<String> stringList(JsonNode node, String field) {
        if (node == null) return List.of();
        JsonNode v = node.path(field);
        if (!v.isArray()) return List.of();
        List<String> out = new ArrayList<>();
        v.forEach(item -> out.add(item.asText()));
        return out;
    }
}
