package com.geg.gastrodia.pipeline;

import com.geg.gastrodia.model.Defect;
import com.geg.gastrodia.model.FeatureResult;
import com.geg.gastrodia.util.ImageStorage;
import com.geg.gastrodia.config.AppProperties;
import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Random;

/**
 * 特征量化组件：基于掩码统计瑕疵占比 R、颜色分布，结合单重、长径给出参考等级。
 * 输出固定字段的特征表（FeatureResult）。
 */
@Component
public class FeatureQuantifier {

    private final AppProperties props;

    public FeatureQuantifier(AppProperties props) {
        this.props = props;
    }

    public FeatureResult quantify(SegmentationResult seg, double weight, double length, String seed) {
        long hash = seed == null ? 999L : seed.hashCode();
        Random rnd = new Random(hash ^ 0x5eedL);

        // 未输入实测值时用掩码像素估算（与 Python 侧经验系数一致，仅供演示）
        double w = weight > 0 ? weight : estimateWeight(seg);
        double len = length > 0 ? length : estimateLength(seg);

        // 瑕疵占比 R：按各缺陷椭圆面积占全图比例累加（归一化坐标，π·rx·ry）
        List<Defect> defects = seg.getDefects() == null ? List.<Defect>of() : seg.getDefects();
        double defectAreaSum = 0;
        for (Defect d : defects) {
            if (d.isActive()) defectAreaSum += Math.PI * d.getRx() * d.getRy();
        }
        // 放大到演示区间，避免面积过小导致占比失真；上限 12%
        double ratio = Math.min(0.12, Math.max(0.004, defectAreaSum * 1.6));
        double percent = Math.round(ratio * 1000) / 10.0;   // 如 3.2

        // 主体占比（演示值）
        double bodyRatio = 0.70 + rnd.nextDouble() * 0.12;
        // 颜色分布（演示值）
        // 模拟链路没有真实图像色彩统计，如实标注，避免解释层把“黄白色”当成实测结论
        String colorProfile = "模拟演示：未做颜色量化（按黄白至淡棕估计）";

        FeatureResult f = new FeatureResult();
        f.setDefectRatio(ratio);
        f.setDefectPercent(percent);
        f.setBodyRatio(bodyRatio);
        f.setColorProfile(colorProfile);
        f.setWeight(w);
        f.setLength(len);
        f.setReferenceGrade(referenceGrade(w));
        f.setDefects(new java.util.ArrayList<>(defects));

        // 保存掩码与叠加图
        try {
            Path upload = props.getUploadPath();
            String maskName = ImageStorage.newMaskName("mask");
            String overlayName = ImageStorage.newMaskName("overlay");
            ImageIO.write(seg.getBodyMask(), "png", upload.resolve("masks").resolve(maskName).toFile());
            ImageIO.write(seg.getMaskOverlay(), "png", upload.resolve("masks").resolve(overlayName).toFile());
            f.setMaskPath("masks/" + maskName);
            f.setMaskOverlayPath("masks/" + overlayName);
        } catch (IOException e) {
            throw new PipelineException("特征量化", "保存掩码失败：" + e.getMessage());
        }
        return f;
    }

    /**
     * 参考等级规则：按每公斤个数（个/kg）分档，特级 10~12、一级 13~18、
     * 二级 19~30、三级 31~40、四级 41~80；个数越少等级越高。
     * 换算关系：个/kg = 1000 / 单重(g)，故按单重阈值判级。
     */
    private String referenceGrade(double weight) {
        return com.geg.gastrodia.model.Grade.labelByWeight(weight);
    }

    /** 掩码前景占图比例换算单重（经验系数 3.0，与 Python 侧一致） */
    private double estimateWeight(SegmentationResult seg) {
        double frac = maskAreaFraction(seg);
        if (frac <= 0) return 0;
        return Math.round(frac * 100 * 3.0 * 10) / 10.0;
    }

    /** 掩码包围盒长边换算长径（经验系数 0.11 mm/px） */
    private double estimateLength(SegmentationResult seg) {
        BufferedImage mask = seg.getBodyMask();
        if (mask == null) return 0;
        int w = mask.getWidth(), h = mask.getHeight();
        int minX = w, minY = h, maxX = -1, maxY = -1;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                if ((mask.getRGB(x, y) >>> 24) > 0) {
                    if (x < minX) minX = x;
                    if (y < minY) minY = y;
                    if (x > maxX) maxX = x;
                    if (y > maxY) maxY = y;
                }
            }
        }
        if (maxX < 0) return 0;
        int edge = Math.max(maxX - minX + 1, maxY - minY + 1);
        return Math.round(edge * 0.11 * 10) / 10.0;
    }

    private double maskAreaFraction(SegmentationResult seg) {
        BufferedImage mask = seg.getBodyMask();
        if (mask == null) return 0;
        int w = mask.getWidth(), h = mask.getHeight();
        long on = 0;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                if ((mask.getRGB(x, y) >>> 24) > 0) on++;
            }
        }
        return (double) on / Math.max(1, (long) w * h);
    }
}
