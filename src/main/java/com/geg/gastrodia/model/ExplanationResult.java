package com.geg.gastrodia.model;

import java.util.List;

/**
 * 大模型解释层的结构化输出。
 * 固定字段：等级、置信度、判定依据、引用条文编号、处理建议；另含缺陷语义描述。
 */
public class ExplanationResult {
    /** 模型给出的等级（须落在枚举内） */
    private String grade;
    /** 置信度 0~1 */
    private double confidence;
    /** 判定依据（逐条：观测性状—对应条文—为何判该级） */
    private List<String> basis;
    /** 引用条文编号 */
    private List<String> citedClauseCodes;
    /** 缺陷语义描述 */
    private String defectDescription;
    /** 处理建议 */
    private String suggestion;
    /** 模型原始返回（JSON 字符串，单独保留便于复盘提示词效果） */
    private String rawResponse;

    public String getGrade() { return grade; }
    public void setGrade(String grade) { this.grade = grade; }
    public double getConfidence() { return confidence; }
    public void setConfidence(double confidence) { this.confidence = confidence; }
    public List<String> getBasis() { return basis; }
    public void setBasis(List<String> basis) { this.basis = basis; }
    public List<String> getCitedClauseCodes() { return citedClauseCodes; }
    public void setCitedClauseCodes(List<String> citedClauseCodes) { this.citedClauseCodes = citedClauseCodes; }
    public String getDefectDescription() { return defectDescription; }
    public void setDefectDescription(String defectDescription) { this.defectDescription = defectDescription; }
    public String getSuggestion() { return suggestion; }
    public void setSuggestion(String suggestion) { this.suggestion = suggestion; }
    public String getRawResponse() { return rawResponse; }
    public void setRawResponse(String rawResponse) { this.rawResponse = rawResponse; }
}
