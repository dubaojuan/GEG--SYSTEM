package com.geg.gastrodia.model;

import java.util.ArrayList;
import java.util.List;

/**
 * 特征量化结果：固定字段的特征表。
 */
public class FeatureResult {
    /** 瑕疵占比 R（0~1） */
    private double defectRatio;
    /** 瑕疵占比百分比（展示用，如 3.2） */
    private double defectPercent;
    /** 主体像素占比 */
    private double bodyRatio;
    /** 颜色分布描述 */
    private String colorProfile;
    /** 单重（克） */
    private double weight;
    /** 最大长径（毫米） */
    private double length;
    /** 参考等级 */
    private String referenceGrade;
    /** 掩码叠加图相对路径 */
    private String maskOverlayPath;
    /** 主体掩码相对路径 */
    private String maskPath;
    /** 缺陷标注列表 */
    private List<Defect> defects = new ArrayList<>();

    public List<Defect> getDefects() { return defects; }
    public void setDefects(List<Defect> defects) { this.defects = defects; }

    public double getDefectRatio() { return defectRatio; }
    public void setDefectRatio(double defectRatio) { this.defectRatio = defectRatio; }
    public double getDefectPercent() { return defectPercent; }
    public void setDefectPercent(double defectPercent) { this.defectPercent = defectPercent; }
    public double getBodyRatio() { return bodyRatio; }
    public void setBodyRatio(double bodyRatio) { this.bodyRatio = bodyRatio; }
    public String getColorProfile() { return colorProfile; }
    public void setColorProfile(String colorProfile) { this.colorProfile = colorProfile; }
    public double getWeight() { return weight; }
    public void setWeight(double weight) { this.weight = weight; }
    public double getLength() { return length; }
    public void setLength(double length) { this.length = length; }
    public String getReferenceGrade() { return referenceGrade; }
    public void setReferenceGrade(String referenceGrade) { this.referenceGrade = referenceGrade; }
    public String getMaskOverlayPath() { return maskOverlayPath; }
    public void setMaskOverlayPath(String maskOverlayPath) { this.maskOverlayPath = maskOverlayPath; }
    public String getMaskPath() { return maskPath; }
    public void setMaskPath(String maskPath) { this.maskPath = maskPath; }
}
