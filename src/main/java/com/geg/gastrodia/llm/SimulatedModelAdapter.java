package com.geg.gastrodia.llm;

import com.geg.gastrodia.model.Clause;
import org.springframework.stereotype.Component;

import java.util.*;

/**
 * 模拟模型适配器：不加载真实权重，基于结构化证据按固定模板生成可解析的字段输出。
 * 行为与真实模型适配接口一致（准备材料→推理→解析→日志），供课程演示开箱即跑。
 *
 * <p>输出严格限定在给定证据范围内：判定依据逐条对应命中条文，
 * 不确定处写明「不确定」，不自行补充未提供的标准。</p>
 */
@Component
public class SimulatedModelAdapter implements ModelAdapter {

    @Override
    public Map<String, Object> generate(String systemPrompt, Map<String, Object> ctx) throws ModelException {
        try {
            String grade = String.valueOf(ctx.getOrDefault("grade", "二级"));
            double weight = ((Number) ctx.getOrDefault("weight", 0.0)).doubleValue();
            double length = ((Number) ctx.getOrDefault("length", 0.0)).doubleValue();
            double defectPercent = ((Number) ctx.getOrDefault("defectPercent", 0.0)).doubleValue();
            String color = String.valueOf(ctx.getOrDefault("colorProfile", ""));
            @SuppressWarnings("unchecked")
            List<Clause> clauses = (List<Clause>) ctx.getOrDefault("clauses", Collections.emptyList());

            // 依据：把每个命中条文按「观测性状—对应条文—为何判该级」组织
            List<String> basis = new ArrayList<>();
            List<String> cited = new ArrayList<>();
            for (Clause c : clauses) {
                cited.add(c.getCode());
                basis.add(observationFor(c.getElement(), weight, length, defectPercent, color)
                        + " → " + c.getText() + "（" + c.getCode() + "，据图/测量判断符合" + grade + "）");
            }
            if (basis.isEmpty()) {
                basis.add("本次检索未命中明确条文，判定依据不足（不确定），建议人工核对标准后处理。");
            }

            // 置信度：证据越充分、瑕疵越低，置信度越高；演示区间 0.55~0.93
            double confidence = 0.55 + Math.min(0.30, clauses.size() * 0.06) + Math.max(0.0, 0.08 - defectPercent * 0.01);
            confidence = Math.min(0.95, confidence);

            String defectDesc = defectDescription(defectPercent, length);
            String suggestion = suggestionFor(grade, defectPercent);

            // 原始返回（模拟 JSON，便于复盘）
            Map<String, Object> raw = new LinkedHashMap<>();
            raw.put("grade", grade);
            raw.put("confidence", round2(confidence));
            raw.put("basis", basis);
            raw.put("cited_codes", cited);
            raw.put("defect_description", defectDesc);
            raw.put("suggestion", suggestion);
            String rawJson = com.geg.gastrodia.util.JsonUtil.write(raw);

            Map<String, Object> out = new LinkedHashMap<>();
            out.put("grade", grade);
            out.put("confidence", confidence);
            out.put("basis", basis);
            out.put("cited_codes", cited);
            out.put("defect_description", defectDesc);
            out.put("suggestion", suggestion);
            out.put("raw_response", rawJson);
            return out;
        } catch (Exception e) {
            throw new ModelException("模型生成失败：" + e.getMessage(), e);
        }
    }

    @Override
    public String answer(String question, Map<String, Object> evidence) throws ModelException {
        try {
            String grade = String.valueOf(evidence.getOrDefault("grade", "二级"));
            double weight = ((Number) evidence.getOrDefault("weight", 0.0)).doubleValue();
            double length = ((Number) evidence.getOrDefault("length", 0.0)).doubleValue();
            double defectPercent = ((Number) evidence.getOrDefault("defectPercent", 0.0)).doubleValue();
            @SuppressWarnings("unchecked")
            List<String> codes = (List<String>) evidence.getOrDefault("citedCodes", Collections.emptyList());

            StringBuilder sb = new StringBuilder();
            sb.append("就本样品现有证据作答：参考等级 ").append(grade)
                    .append("，单重 ").append(fmt(weight)).append(" 克，最大长径 ").append(fmt(length))
                    .append(" 毫米，瑕疵占比 ").append(fmt(defectPercent)).append("%；")
                    .append("本次引用条文 ").append(codes.isEmpty() ? "无" : String.join("、", codes)).append("。\n");

            String q = question == null ? "" : question;
            if (q.contains("为什么") || q.contains("理由") || q.contains("依据") || q.contains("凭什么")) {
                sb.append("判为").append(grade).append("的理由是：测量值与外观性状综合后与该等级条文描述相符；")
                        .append("具体逐条依据见上方判定依据卡片。若某项不满足，应以下方条文原文为准复核。");
            } else if (q.contains("改") || q.contains("一级") || q.contains("调高") || q.contains("调低")) {
                sb.append("可以人工改判并记录原因。系统仅给出参考结论，最终等级以收购员判断为准；")
                        .append("但改判时请对照引用条文，确认测量值或外观确有支持。");
            } else if (q.contains("缺陷") || q.contains("斑") || q.contains("瑕疵")) {
                sb.append("缺陷描述基于本次分割掩码：").append(defectDescription(defectPercent, length))
                        .append("。该描述仅依据当前这张照片，未见的角度无法判断（不确定）。");
            } else {
                sb.append("你的问题：").append(q).append("。回答仅限本次样品证据范围内；")
                        .append("若涉及知识库之外的标准，系统无法给出结论，请人工核对。");
            }
            return sb.toString();
        } catch (Exception e) {
            throw new ModelException("问答生成失败：" + e.getMessage(), e);
        }
    }

    @Override
    public String name() {
        return "SimulatedAdapter(演示模拟)";
    }

    private String observationFor(String element, double weight, double length, double defectPercent, String color) {
        if (element == null) return "观测性状";
        return switch (element) {
            case "单重" -> "测得单重 " + fmt(weight) + " 克";
            case "长径" -> "测得最大长径 " + fmt(length) + " 毫米";
            case "瑕疵", "缺陷" -> "瑕疵占比约 " + fmt(defectPercent) + "%";
            case "外观", "性状", "质地" -> "表面" + (color.isBlank() ? "色泽正常" : color);
            default -> "观测" + element;
        };
    }

    private String defectDescription(double defectPercent, double length) {
        if (defectPercent < 2) return "表面黄白，未见明显缺陷，建议正常装框。";
        if (defectPercent < 5) return "边缘少量表皮褐斑，面积较小，未见扩散，建议单独装框。";
        if (defectPercent < 8) return "表皮可见数处褐斑，面积中等，建议挑选后单独存放并复检。";
        return "表皮斑痕较多、面积偏大，建议剔除或降级处理并人工复核。";
    }

    private String suggestionFor(String grade, double defectPercent) {
        if ("一级".equals(grade) && defectPercent < 2) return "符合一级参考，建议按一级收购，正常装框。";
        if ("三级".equals(grade)) return "品质偏低或瑕疵较多，建议降级收购，单独存放并尽快流转。";
        return "建议按二级参考收购；若瑕疵超标或有霉变迹象，转人工复核后定级。";
    }

    private static String fmt(double v) { return String.format("%.1f", v); }
    private static double round2(double v) { return Math.round(v * 100.0) / 100.0; }
}
