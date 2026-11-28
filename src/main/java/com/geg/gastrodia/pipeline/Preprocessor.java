package com.geg.gastrodia.pipeline;

import org.springframework.stereotype.Component;

import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.file.Path;
import javax.imageio.ImageIO;

/**
 * 预处理组件：统一尺寸、轻度去噪并检查清晰度。
 * 演示版用拉普拉斯方差近似评估清晰度，严重模糊（近纯色）图像直接拦截。
 */
@Component
public class Preprocessor {

    private static final int TARGET_SIZE = 512;
    private static final double MIN_SHARPNESS = 3.0;   // 经验阈值，仅用于演示

    public PreprocessResult process(Path imagePath) {
        PreprocessResult result = new PreprocessResult();
        BufferedImage src;
        try {
            File f = imagePath.toFile();
            src = ImageIO.read(f);
            if (src == null) {
                throw new PipelineException("预处理", "图像无法解码，请更换照片");
            }
        } catch (Exception e) {
            if (e instanceof PipelineException) throw (PipelineException) e;
            throw new PipelineException("预处理", "读取图像失败：" + e.getMessage());
        }

        // 统一尺寸（保持比例，缩放至最长边 TARGET_SIZE）
        BufferedImage normalized = resize(src, TARGET_SIZE);
        // 轻度去噪：3x3 均值（保边简化，仅演示）
        BufferedImage denoised = lightDenoise(normalized);
        // 清晰度评估
        double sharpness = laplacianVariance(denoised);

        result.setImage(denoised);
        result.setWidth(denoised.getWidth());
        result.setHeight(denoised.getHeight());
        result.setSharpness(sharpness);

        if (sharpness < MIN_SHARPNESS) {
            result.setPassQuality(false);
            result.setQualityMessage("图像过于模糊（清晰度 %.1f），请重新拍摄清晰照片".formatted(sharpness));
        } else {
            result.setPassQuality(true);
            result.setQualityMessage("质量检查通过（清晰度 %.1f）".formatted(sharpness));
        }
        return result;
    }

    private BufferedImage resize(BufferedImage src, int target) {
        int w = src.getWidth(), h = src.getHeight();
        double scale = Math.min((double) target / w, (double) target / h);
        int nw = Math.max(1, (int) (w * scale));
        int nh = Math.max(1, (int) (h * scale));
        BufferedImage out = new BufferedImage(nw, nh, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        g.drawImage(src, 0, 0, nw, nh, null);
        g.dispose();
        return out;
    }

    /** 简单 3x3 均值去噪，避免锯齿感 */
    private BufferedImage lightDenoise(BufferedImage src) {
        int w = src.getWidth(), h = src.getHeight();
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        int[] pixels = src.getRGB(0, 0, w, h, null, 0, w);
        int[] dst = new int[pixels.length];
        for (int y = 1; y < h - 1; y++) {
            for (int x = 1; x < w - 1; x++) {
                int r = 0, g = 0, b = 0, n = 0;
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dx = -1; dx <= 1; dx++) {
                        int p = pixels[(y + dy) * w + (x + dx)];
                        r += (p >> 16) & 0xFF;
                        g += (p >> 8) & 0xFF;
                        b += p & 0xFF;
                        n++;
                    }
                }
                // 与原像素按 7:3 混合，轻度处理
                int p = pixels[y * w + x];
                int pr = (p >> 16) & 0xFF, pg = (p >> 8) & 0xFF, pb = p & 0xFF;
                r = (int) (r * 0.3 / n + pr * 0.7);
                g = (int) (g * 0.3 / n + pg * 0.7);
                b = (int) (b * 0.3 / n + pb * 0.7);
                dst[y * w + x] = (0xFF << 24) | (r << 16) | (g << 8) | b;
            }
        }
        // 边界直接复制
        for (int x = 0; x < w; x++) { dst[x] = pixels[x]; dst[(h - 1) * w + x] = pixels[(h - 1) * w + x]; }
        for (int y = 0; y < h; y++) { dst[y * w] = pixels[y * w]; dst[y * w + w - 1] = pixels[y * w + w - 1]; }
        out.setRGB(0, 0, w, h, dst, 0, w);
        return out;
    }

    /** 拉普拉斯方差近似：灰度二阶差分方差 */
    private double laplacianVariance(BufferedImage img) {
        int w = img.getWidth(), h = img.getHeight();
        int[] px = img.getRGB(0, 0, w, h, null, 0, w);
        int[] gray = new int[w * h];
        for (int i = 0; i < px.length; i++) {
            int p = px[i];
            gray[i] = (int) (0.299 * ((p >> 16) & 0xFF) + 0.587 * ((p >> 8) & 0xFF) + 0.114 * (p & 0xFF));
        }
        long sum = 0, sumSq = 0, count = 0;
        for (int y = 1; y < h - 1; y++) {
            for (int x = 1; x < w - 1; x++) {
                int i = y * w + x;
                int lap = 4 * gray[i] - gray[i - 1] - gray[i + 1] - gray[i - w] - gray[i + w];
                sum += lap;
                sumSq += (long) lap * lap;
                count++;
            }
        }
        if (count == 0) return 0;
        double mean = (double) sum / count;
        return (double) sumSq / count - mean * mean;
    }
}
