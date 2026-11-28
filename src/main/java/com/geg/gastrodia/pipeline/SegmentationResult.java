package com.geg.gastrodia.pipeline;

import com.geg.gastrodia.model.Defect;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;

/**
 * 分割结果：主体掩码 + 缺陷掩码 + 叠加图。
 */
public class SegmentationResult {
    private BufferedImage maskOverlay;   // 半透明叠加在原图上的可视化图
    private BufferedImage bodyMask;      // 主体掩码
    private String overlayRelativePath;  // 叠加图相对 uploads 路径
    private String maskRelativePath;     // 主体掩码相对 uploads 路径
    private List<Defect> defects = new ArrayList<>();  // 结构化缺陷标注

    public List<Defect> getDefects() { return defects; }
    public void setDefects(List<Defect> defects) { this.defects = defects; }

    public BufferedImage getMaskOverlay() { return maskOverlay; }
    public void setMaskOverlay(BufferedImage maskOverlay) { this.maskOverlay = maskOverlay; }
    public BufferedImage getBodyMask() { return bodyMask; }
    public void setBodyMask(BufferedImage bodyMask) { this.bodyMask = bodyMask; }
    public String getOverlayRelativePath() { return overlayRelativePath; }
    public void setOverlayRelativePath(String overlayRelativePath) { this.overlayRelativePath = overlayRelativePath; }
    public String getMaskRelativePath() { return maskRelativePath; }
    public void setMaskRelativePath(String maskRelativePath) { this.maskRelativePath = maskRelativePath; }
}
