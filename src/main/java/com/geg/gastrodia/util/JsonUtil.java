package com.geg.gastrodia.util;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.geg.gastrodia.model.Defect;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * JSON 工具：统一使用 Spring Boot 内置的 Jackson。
 */
public final class JsonUtil {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private JsonUtil() {}

    public static String write(Object obj) {
        try {
            return MAPPER.writeValueAsString(obj);
        } catch (Exception e) {
            return "null";
        }
    }

    public static <T> T read(String json, Class<T> type) {
        try {
            return MAPPER.readValue(json, type);
        } catch (Exception e) {
            return null;
        }
    }

    public static List<String> readStringList(String json) {
        try {
            if (json == null || json.isBlank()) return Collections.emptyList();
            return MAPPER.readValue(json, new TypeReference<List<String>>() {});
        } catch (Exception e) {
            return Collections.emptyList();
        }
    }

    public static List<Defect> readDefects(String json) {
        try {
            if (json == null || json.isBlank()) return Collections.emptyList();
            return MAPPER.readValue(json, new TypeReference<List<Defect>>() {});
        } catch (Exception e) {
            return Collections.emptyList();
        }
    }

    public static List<Map<String, String>> readQaLog(String json) {
        try {
            if (json == null || json.isBlank()) return Collections.emptyList();
            return MAPPER.readValue(json, new TypeReference<List<Map<String, String>>>() {});
        } catch (Exception e) {
            return Collections.emptyList();
        }
    }

    /** 读取对象数组（保留多天麻 items 中所有字段，避免回写时丢失解释信息） */
    public static List<Map<String, Object>> readObjects(String json) {
        try {
            if (json == null || json.isBlank()) return new ArrayList<>();
            return MAPPER.readValue(json, new TypeReference<List<Map<String, Object>>>() {});
        } catch (Exception e) {
            return new ArrayList<>();
        }
    }
}
