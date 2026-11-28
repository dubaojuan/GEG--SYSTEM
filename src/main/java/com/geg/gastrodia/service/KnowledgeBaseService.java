package com.geg.gastrodia.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.geg.gastrodia.config.AppProperties;
import com.geg.gastrodia.model.Clause;
import jakarta.annotation.PostConstruct;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.stereotype.Service;

import java.io.InputStream;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 条文知识库：加载条文条目，提供「关键词匹配 + 简单排序」的检索。
 * 知识库独立于模型存放，标准修订时只更新条文文件即可。
 */
@Service
public class KnowledgeBaseService {

    private final AppProperties props;
    private final ResourceLoader resourceLoader;
    private final ObjectMapper mapper = new ObjectMapper();

    private List<Clause> clauses = new ArrayList<>();

    public KnowledgeBaseService(AppProperties props, ResourceLoader resourceLoader) {
        this.props = props;
        this.resourceLoader = resourceLoader;
    }

    @PostConstruct
    public void load() {
        try {
            Resource resource = resourceLoader.getResource(props.getKnowledgeFile());
            try (InputStream in = resource.getInputStream()) {
                clauses = mapper.readValue(in, new TypeReference<List<Clause>>() {});
            }
            System.out.printf("[知识库] 已载入 %d 条文%n", clauses.size());
        } catch (Exception e) {
            System.err.println("[知识库] 加载失败: " + e.getMessage());
            clauses = Collections.emptyList();
        }
    }

    /**
     * 按等级 + 要素 + 特征描述检索条文，按命中关键词数排序，返回 topN。
     * 检索到的编号集合会传给解释层用于引用合法性校验。
     */
    public List<Clause> retrieve(String grade, String featureText, int topN) {
        String text = featureText == null ? "" : featureText;
        Map<Clause, Integer> scored = new HashMap<>();
        for (Clause c : clauses) {
            int score = 0;
            // 等级匹配权重最高
            if (grade != null && c.getGrade() != null && !c.getGrade().isBlank()) {
                if (grade.equals(c.getGrade())) score += 10;
                else score -= 3; // 其他等级条文降权但保留（便于对比）
            }
            // 逐关键词命中
            String[] kws = c.getKeywords() == null ? new String[0] : c.getKeywords().split("\\s+");
            for (String kw : kws) {
                if (!kw.isBlank() && text.contains(kw)) score += 2;
            }
            if (score > 0) scored.put(c, score);
        }
        return scored.entrySet().stream()
                .sorted((a, b) -> Integer.compare(b.getValue(), a.getValue()))
                .limit(topN)
                .map(Map.Entry::getKey)
                .collect(Collectors.toList());
    }

    /** 按编号取条文原文 */
    public Clause getByCode(String code) {
        return clauses.stream().filter(c -> c.getCode().equalsIgnoreCase(code)).findFirst().orElse(null);
    }

    /** 取若干条文原文（供问答复核拼上下文） */
    public List<Clause> getByCodes(Collection<String> codes) {
        Set<String> set = codes.stream().map(String::toUpperCase).collect(Collectors.toSet());
        return clauses.stream().filter(c -> set.contains(c.getCode().toUpperCase())).collect(Collectors.toList());
    }

    public List<Clause> getAll() {
        return Collections.unmodifiableList(clauses);
    }
}
