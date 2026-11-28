package com.geg.gastrodia.model;

/**
 * 判定记录：围绕可追溯设计，字段对应文档 3.4 节数据设计。
 */
public class GradingRecord {
    private String id;                  // 记录编号（UUID）
    private String batchNo;             // 批次号
    private String image;               // 样品图像相对路径
    private String maskPath;            // 分割掩码路径
    private String maskOverlayPath;     // 掩码叠加图路径
    private String defects;             // 缺陷标注列表（JSON 数组字符串）
    private double weight;              // 单重（克）
    private double length;              // 最大长径（毫米）
    private String origin;              // 产地
    private String harvestDate;         // 采挖日期
    private String citedCodes;          // 命中的条文编号（逗号分隔）
    private String referenceGrade;      // 视觉模型参考等级
    private double defectRatio;         // 瑕疵占比 R
    private String colorProfile;        // 颜色分布
    private double confidence;          // 大模型置信度
    private String basis;               // 判定依据（JSON 数组字符串）
    private String defectDescription;   // 缺陷语义描述
    private String suggestion;          // 处理建议
    private String rawResponse;         // 大模型原始返回
    private String finalGrade;          // 最终等级（采纳或人工改判后）
    private String reviewStatus;        // 复核状态：自动通过 / 待复核 / 已采纳 / 已改判
    private String reviewReason;        // 复核原因（待复核时）或人工改判原因（已改判时）
    private String qaLog;               // 追问问答记录（JSON 数组字符串）
    private String itemsJson;           // 多天麻结果数组（JSON 字符串；每个元素含等级/瑕疵/估重/掩码/解释）
    private boolean weightEstimated;    // 单重是否为像素估算
    private boolean lengthEstimated;    // 长径是否为像素估算
    private String overviewPath;        // 多天麻总览叠加图（相对 uploads）
    private int tuberCount;             // 检出的天麻数量
    private String createdAt;           // 创建时间

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getBatchNo() { return batchNo; }
    public void setBatchNo(String batchNo) { this.batchNo = batchNo; }
    public String getImage() { return image; }
    public void setImage(String image) { this.image = image; }
    public String getMaskPath() { return maskPath; }
    public void setMaskPath(String maskPath) { this.maskPath = maskPath; }
    public String getMaskOverlayPath() { return maskOverlayPath; }
    public void setMaskOverlayPath(String maskOverlayPath) { this.maskOverlayPath = maskOverlayPath; }
    public String getDefects() { return defects; }
    public void setDefects(String defects) { this.defects = defects; }
    public double getWeight() { return weight; }
    public void setWeight(double weight) { this.weight = weight; }
    public double getLength() { return length; }
    public void setLength(double length) { this.length = length; }
    public String getOrigin() { return origin; }
    public void setOrigin(String origin) { this.origin = origin; }
    public String getHarvestDate() { return harvestDate; }
    public void setHarvestDate(String harvestDate) { this.harvestDate = harvestDate; }
    public String getCitedCodes() { return citedCodes; }
    public void setCitedCodes(String citedCodes) { this.citedCodes = citedCodes; }
    public String getReferenceGrade() { return referenceGrade; }
    public void setReferenceGrade(String referenceGrade) { this.referenceGrade = referenceGrade; }
    public double getDefectRatio() { return defectRatio; }
    public void setDefectRatio(double defectRatio) { this.defectRatio = defectRatio; }
    public String getColorProfile() { return colorProfile; }
    public void setColorProfile(String colorProfile) { this.colorProfile = colorProfile; }
    public double getConfidence() { return confidence; }
    public void setConfidence(double confidence) { this.confidence = confidence; }
    public String getBasis() { return basis; }
    public void setBasis(String basis) { this.basis = basis; }
    public String getDefectDescription() { return defectDescription; }
    public void setDefectDescription(String defectDescription) { this.defectDescription = defectDescription; }
    public String getSuggestion() { return suggestion; }
    public void setSuggestion(String suggestion) { this.suggestion = suggestion; }
    public String getRawResponse() { return rawResponse; }
    public void setRawResponse(String rawResponse) { this.rawResponse = rawResponse; }
    public String getFinalGrade() { return finalGrade; }
    public void setFinalGrade(String finalGrade) { this.finalGrade = finalGrade; }
    public String getReviewStatus() { return reviewStatus; }
    public void setReviewStatus(String reviewStatus) { this.reviewStatus = reviewStatus; }
    public String getReviewReason() { return reviewReason; }
    public void setReviewReason(String reviewReason) { this.reviewReason = reviewReason; }
    public String getQaLog() { return qaLog; }
    public void setQaLog(String qaLog) { this.qaLog = qaLog; }
    public String getItemsJson() { return itemsJson; }
    public void setItemsJson(String itemsJson) { this.itemsJson = itemsJson; }
    public boolean isWeightEstimated() { return weightEstimated; }
    public void setWeightEstimated(boolean weightEstimated) { this.weightEstimated = weightEstimated; }
    public boolean isLengthEstimated() { return lengthEstimated; }
    public void setLengthEstimated(boolean lengthEstimated) { this.lengthEstimated = lengthEstimated; }
    public String getOverviewPath() { return overviewPath; }
    public void setOverviewPath(String overviewPath) { this.overviewPath = overviewPath; }
    public int getTuberCount() { return tuberCount; }
    public void setTuberCount(int tuberCount) { this.tuberCount = tuberCount; }
    public String getCreatedAt() { return createdAt; }
    public void setCreatedAt(String createdAt) { this.createdAt = createdAt; }
}
