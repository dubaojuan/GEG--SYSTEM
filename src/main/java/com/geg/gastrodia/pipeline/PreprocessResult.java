package com.geg.gastrodia.pipeline;

import java.awt.image.BufferedImage;

/**
 * 预处理结果：归一化图像 + 质量信息。
 */
public class PreprocessResult {
    private BufferedImage image;
    private int width;
    private int height;
    private double sharpness;      // 清晰度指标（拉普拉斯方差近似）
    private boolean passQuality;   // 是否通过质量检查
    private String qualityMessage;

    public BufferedImage getImage() { return image; }
    public void setImage(BufferedImage image) { this.image = image; }
    public int getWidth() { return width; }
    public void setWidth(int width) { this.width = width; }
    public int getHeight() { return height; }
    public void setHeight(int height) { this.height = height; }
    public double getSharpness() { return sharpness; }
    public void setSharpness(double sharpness) { this.sharpness = sharpness; }
    public boolean isPassQuality() { return passQuality; }
    public void setPassQuality(boolean passQuality) { this.passQuality = passQuality; }
    public String getQualityMessage() { return qualityMessage; }
    public void setQualityMessage(String qualityMessage) { this.qualityMessage = qualityMessage; }
}
