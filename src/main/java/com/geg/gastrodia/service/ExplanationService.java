package com.geg.gastrodia.service;

import com.geg.gastrodia.config.AppProperties;
import com.geg.gastrodia.llm.ModelAdapter;
import com.geg.gastrodia.llm.ModelException;
import com.geg.gastrodia.model.Clause;
import com.geg.gastrodia.model.ExplanationResult;
import com.geg.gastrodia.model.FeatureResult;
import com.geg.gastrodia.model.Grade;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * 大模型解释层统一入口：把「准备材料—检索条文—调用适配层—解析返回—输出校验—记录日志」封装。
 * 包含三个接入点：分级依据生成、缺陷语义描述、问答复核，共用同一模型适配接口。
 */
@Service
public class ExplanationService {

    private final ModelAdapter model;
    private final KnowledgeBaseService kb;
    private final AppProperties props;

    public ExplanationService(ModelAdapter model, KnowledgeBaseService kb, AppProperties props) {
        this.model = model;
        this.kb = kb;
        this.props = props;
    }

    /** 判定结果：解释 + 是否需转人工复核 + 原因 */
    public static class ExplainOutcome {
        public ExplanationResult explanation;
        public boolean needReview;
        public String reviewReason;
    }

    /**
     * 接入点一、二：分级依据生成 + 缺陷语义描述（一次调用合并生成）。
     */
    public ExplainOutcome generate(FeatureResult feature, String origin, String harvestDate) {
        ExplainOutcome outcome = new ExplainOutcome();

        // 1) 准备材料 + 检索条文（按参考等级与特征描述）
        String featureText = feature.getReferenceGrade() + " " + feature.getColorProfile()
                + " 单重 " + feature.getWeight() + " 长径 " + feature.getLength()
                + " 瑕疵 " + feature.getDefectPercent() + "%";
        List<Clause> clauses = kb.retrieve(feature.getReferenceGrade(), featureText, 6);
        // 只保留与参考等级一致或通用条文，避免跨等级噪声
        clauses.removeIf(c -> c.getGrade() != null && !c.getGrade().isBlank()
                && !c.getGrade().equals(feature.getReferenceGrade()));

        Map<String, Object> ctx = new LinkedHashMap<>();
        ctx.put("grade", feature.getReferenceGrade());
        ctx.put("weight", feature.getWeight());
        ctx.put("length", feature.getLength());
        ctx.put("defectPercent", feature.getDefectPercent());
        ctx.put("colorProfile", feature.getColorProfile());
        ctx.put("origin", origin);
        ctx.put("harvestDate", harvestDate);
        ctx.put("clauses", clauses);

        String systemPrompt = buildSystemPrompt();

        // 2) 调用适配层（失败重试一次），任一失败转人工
        Map<String, Object> parsed = null;
        ModelException lastError = null;
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                parsed = model.generate(systemPrompt, ctx);
                lastError = null;
                break;
            } catch (ModelException e) {
                lastError = e;
            }
        }
        if (parsed == null) {
            outcome.needReview = true;
            outcome.reviewReason = "解释生成失败（" + (lastError == null ? "未知" : lastError.getMessage()) + "），已转人工处理";
            outcome.explanation = fallback(feature, "判定失败，请人工处理");
            return outcome;
        }

        // 3) 解析 + 输出校验
        ExplanationResult exp = parse(parsed);
        outcome.explanation = exp;

        // 校验：等级枚举、置信度范围、引用编号存在性、建议长度上限
        Set<String> allowedCodes = new HashSet<>();
        for (Clause c : clauses) allowedCodes.add(c.getCode());
        List<String> reasons = new ArrayList<>();

        if (Grade.from(exp.getGrade()) == null) reasons.add("等级不在预设枚举内");
        if (exp.getConfidence() < 0 || exp.getConfidence() > 1) reasons.add("置信度越界");
        if (exp.getCitedClauseCodes() != null) {
            for (String code : exp.getCitedClauseCodes()) {
                if (!allowedCodes.contains(code)) { reasons.add("引用编号 " + code + " 不在本次检索结果"); break; }
            }
        }
        if (exp.getSuggestion() != null && exp.getSuggestion().length() > 200) reasons.add("建议文本超长");

        // 低置信 / 测量值与图像描述明显冲突 → 待复核
        if (exp.getConfidence() < props.getLowConfidenceThreshold()) {
            reasons.add("置信度偏低（" + String.format("%.2f", exp.getConfidence()) + "）");
        }
        if (conflicts(feature, exp)) reasons.add("测量值与图像描述存在冲突");

        if (!reasons.isEmpty()) {
            outcome.needReview = true;
            outcome.reviewReason = String.join("；", reasons);
        } else {
            outcome.needReview = false;
            outcome.reviewReason = "";
        }
        return outcome;
    }

    /**
     * 接入点三：问答复核，复用同一条链路，带当前样品证据与条文。
     */
    public String answer(String question, String grade, double weight, double length,
                         double defectPercent, List<String> citedCodes) {
        Map<String, Object> evidence = new LinkedHashMap<>();
        evidence.put("grade", grade);
        evidence.put("weight", weight);
        evidence.put("length", length);
        evidence.put("defectPercent", defectPercent);
        evidence.put("citedCodes", citedCodes == null ? Collections.emptyList() : citedCodes);
        try {
            return model.answer(question, evidence);
        } catch (ModelException e) {
            return "问答服务暂时不可用（" + e.getMessage() + "），请人工核对条文后处理。";
        }
    }

    private ExplanationResult parse(Map<String, Object> parsed) {
        ExplanationResult e = new ExplanationResult();
        if (parsed.get("grade") != null) e.setGrade(String.valueOf(parsed.get("grade")));
        if (parsed.get("confidence") != null) {
            try { e.setConfidence(((Number) parsed.get("confidence")).doubleValue()); }
            catch (Exception ignored) { e.setConfidence(0); }
        }
        e.setBasis(asStringList(parsed.get("basis")));
        e.setCitedClauseCodes(asStringList(parsed.get("cited_codes")));
        if (parsed.get("defect_description") != null) e.setDefectDescription(String.valueOf(parsed.get("defect_description")));
        if (parsed.get("suggestion") != null) e.setSuggestion(String.valueOf(parsed.get("suggestion")));
        if (parsed.get("raw_response") != null) e.setRawResponse(String.valueOf(parsed.get("raw_response")));
        return e;
    }

    @SuppressWarnings("unchecked")
    private List<String> asStringList(Object o) {
        if (o instanceof List<?> list) {
            List<String> r = new ArrayList<>();
            for (Object x : list) r.add(String.valueOf(x));
            return r;
        }
        return new ArrayList<>();
    }

    /** 测量值与图像描述明显冲突的启发式判断（演示） */
    private boolean conflicts(FeatureResult f, ExplanationResult e) {
        String desc = e.getDefectDescription() == null ? "" : e.getDefectDescription();
        // 图像描述称"未见明显缺陷"，但量化瑕疵占比却很高
        if (desc.contains("未见明显缺陷") && f.getDefectPercent() > 5) return true;
        // 图像描述称"斑痕较多"，但瑕疵占比很低
        if (desc.contains("斑痕较多") && f.getDefectPercent() < 2) return true;
        return false;
    }

    private ExplanationResult fallback(FeatureResult f, String msg) {
        ExplanationResult e = new ExplanationResult();
        e.setGrade(f.getReferenceGrade());
        e.setConfidence(0);
        e.setBasis(List.of(msg));
        e.setCitedClauseCodes(Collections.emptyList());
        e.setDefectDescription(msg);
        e.setSuggestion("请人工核对照片与条文后定级");
        e.setRawResponse("{}");
        return e;
    }

    private String buildSystemPrompt() {
        return """
            你是鲜天麻分级助手。只依据给定条文判断，不确定处明确写出"不确定"，
            不得自行补充未提供的标准。输出固定字段：等级、置信度、判定依据、
            引用条文编号、缺陷描述、处理建议；依据须按"观测性状—对应条文—为何判该级"逐条说明，
            并区分"测量值可核对的项"与"据图观察的项"。
            """;
    }
}
