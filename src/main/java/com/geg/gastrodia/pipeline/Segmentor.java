package com.geg.gastrodia.pipeline;

import com.geg.gastrodia.model.Defect;
import org.springframework.stereotype.Component;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * 分割组件（模拟实现）：用颜色/亮度聚类近似提取天麻主体轮廓（替代固定椭圆），
 * 在主体内生成可复现的缺陷区域，输出结构化缺陷列表并绘制带编号的叠加图。
 *
 * <p>真实系统中此组件应调用 Pytorch-UNet 载入公开权重推理；本演示只约定输入输出，
 * 未来可无缝替换。种子由图像文件名决定，同一图片结果一致。</p>
 */
@Component
public class Segmentor {

    /** 主体包围盒（归一化），供缺陷采样与前端参考 */
    public static class Bounds {
        public double minX, minY, maxX, maxY;
    }

    /**
     * @param pre  预处理结果
     * @param seed 确定性种子（样品图像文件名）
     */
    public SegmentationResult segment(PreprocessResult pre, String seed) {
        BufferedImage src = pre.getImage();
        int w = src.getWidth(), h = src.getHeight();

        long hash = seed == null ? 12345L : seed.hashCode();
        Random rnd = new Random(hash);

        // 1) 从图像颜色提取主体掩膜（贴合天麻真实轮廓）
        boolean[] body = extractBody(src, w, h);
        Bounds bounds = boundsOf(body, w, h);

        // 2) 生成主体半透明掩膜（仅在主体像素上着色）
        BufferedImage bodyMask = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        Graphics2D mg = bodyMask.createGraphics();
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                if (body[y * w + x]) {
                    mg.setColor(new Color(46, 204, 113, 110));
                    mg.fillRect(x, y, 1, 1);
                }
            }
        }
        mg.dispose();

        // 3) 在主体内生成 2~5 个缺陷，带编号
        int blobCount = 2 + rnd.nextInt(4);
        List<Defect> defects = new ArrayList<>();
        for (int i = 0; i < blobCount; i++) {
            double cxN = lerp(bounds.minX + 0.08, bounds.maxX - 0.08, rnd.nextDouble());
            double cyN = lerp(bounds.minY + 0.08, bounds.maxY - 0.08, rnd.nextDouble());
            double rxN = (0.025 + rnd.nextDouble() * 0.035);   // 相对图宽
            double ryN = (0.035 + rnd.nextDouble() * 0.045);   // 相对图高
            // 保证缺陷中心落在主体内，否则往中心收拢
            int px = (int) (cxN * w), py = (int) (cyN * h);
            if (!body[Math.min(h - 1, Math.max(0, py)) * w + Math.min(w - 1, Math.max(0, px))]) {
                cxN = (bounds.minX + bounds.maxX) / 2 + (rnd.nextDouble() - 0.5) * 0.1;
                cyN = (bounds.minY + bounds.maxY) / 2 + (rnd.nextDouble() - 0.5) * 0.1;
            }
            Defect d = new Defect(i + 1, cxN, cyN, rxN, ryN, "AUTO");
            defects.add(d);
        }

        // 4) 绘制叠加图：原图 + 主体轮廓描边 + 编号缺陷
        BufferedImage overlay = drawOverlay(src, body, defects, w, h);

        SegmentationResult result = new SegmentationResult();
        result.setBodyMask(bodyMask);
        result.setMaskOverlay(overlay);
        result.setDefects(defects);
        return result;
    }

    /** 用颜色/亮度阈值提取主体：主体是画面中偏暖、中等亮度的连通区域 */
    private boolean[] extractBody(BufferedImage src, int w, int h) {
        int[] px = src.getRGB(0, 0, w, h, null, 0, w);
        boolean[] cand = new boolean[w * h];
        long satSum = 0, darkSum = 0, warmSum = 0, n = 0;
        // 统计全局特征，自适应背景（对白/灰/黑底都尽量鲁棒）
        for (int i = 0; i < px.length; i += 7) { // 采样加速
            int r = (px[i] >> 16) & 0xFF, g = (px[i] >> 8) & 0xFF, b = px[i] & 0xFF;
            int mx = Math.max(r, Math.max(g, b)), mn = Math.min(r, Math.min(g, b));
            satSum += (mx == 0 ? 0 : (mx - mn) * 255 / mx);
            darkSum += (r + g + b) / 3;
            warmSum += (r - b);
            n++;
        }
        double avgSat = (double) satSum / n;
        double avgBright = (double) darkSum / n;
        double avgWarm = (double) warmSum / n;

        // 天麻主体：偏黄褐（暖色 r>b）、非极亮非极暗、有一定饱和度
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int i = y * w + x;
                int r = (px[i] >> 16) & 0xFF, g = (px[i] >> 8) & 0xFF, b = px[i] & 0xFF;
                int mx = Math.max(r, Math.max(g, b)), mn = Math.min(r, Math.min(g, b));
                int sat = (mx == 0 ? 0 : (mx - mn) * 255 / mx);
                int bright = (r + g + b) / 3;
                boolean warm = r > b + 6;                 // 黄褐色倾向
                boolean notWhite = bright < 235;           // 排除白底
                boolean notBlack = bright > 35;            // 排除黑底
                boolean textured = sat > 18 || (avgSat > 12 && sat > 8);
                cand[i] = warm && notWhite && notBlack && textured;
            }
        }

        // 形态学去噪：去除孤立小点（3x3 邻域至少 2 个候选）
        boolean[] cleaned = new boolean[w * h];
        for (int y = 1; y < h - 1; y++) {
            for (int x = 1; x < w - 1; x++) {
                int cnt = 0;
                for (int dy = -1; dy <= 1; dy++)
                    for (int dx = -1; dx <= 1; dx++)
                        if (cand[(y + dy) * w + (x + dx)]) cnt++;
                cleaned[y * w + x] = cnt >= 3;
            }
        }

        // 若提取结果异常（太少或几乎全图），退化为居中的竖直椭圆（贴合天麻柱状形态）
        int trueCount = 0;
        for (boolean b : cleaned) if (b) trueCount++;
        double ratio = (double) trueCount / (w * h);
        if (ratio < 0.02 || ratio > 0.85) {
            return fallbackEllipse(w, h);
        }
        return cleaned;
    }

    private boolean[] fallbackEllipse(int w, int h) {
        boolean[] m = new boolean[w * h];
        int bw = (int) (w * 0.42), bh = (int) (h * 0.76);
        int cx = w / 2, cy = h / 2;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                double dx = (double) (x - cx) / (bw / 2.0);
                double dy = (double) (y - cy) / (bh / 2.0);
                m[y * w + x] = dx * dx + dy * dy <= 1.0;
            }
        }
        return m;
    }

    private Bounds boundsOf(boolean[] mask, int w, int h) {
        Bounds b = new Bounds();
        int minX = w, minY = h, maxX = 0, maxY = 0;
        boolean found = false;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                if (mask[y * w + x]) {
                    found = true;
                    minX = Math.min(minX, x); maxX = Math.max(maxX, x);
                    minY = Math.min(minY, y); maxY = Math.max(maxY, y);
                }
            }
        }
        if (!found) { minX = 0; minY = 0; maxX = w - 1; maxY = h - 1; }
        b.minX = (double) minX / w; b.maxX = (double) maxX / w;
        b.minY = (double) minY / h; b.maxY = (double) maxY / h;
        return b;
    }

    /** 绘制叠加图：原图 + 主体半透明填充 + 编号缺陷斑块 */
    public BufferedImage drawOverlay(BufferedImage src, List<Defect> defects, int w, int h) {
        boolean[] body = extractBody(src, w, h);
        return drawOverlay(src, body, defects, w, h);
    }

    private BufferedImage drawOverlay(BufferedImage src, boolean[] body, List<Defect> defects, int w, int h) {
        BufferedImage overlay = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = overlay.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.drawImage(src, 0, 0, null);

        // 主体：半透明浅绿填充（贴合真实轮廓）
        g.setComposite(AlphaComposite.SrcOver.derive(0.16f));
        g.setColor(new Color(46, 204, 113));
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                if (body[y * w + x]) g.fillRect(x, y, 1, 1);
            }
        }
        g.setComposite(AlphaComposite.SrcOver);

        // 缺陷：半透明红褐斑块 + 编号徽标
        for (Defect d : defects) {
            if (!d.isActive()) continue;
            int cx = (int) (d.getCx() * w), cy = (int) (d.getCy() * h);
            int rx = Math.max(5, (int) (d.getRx() * w)), ry = Math.max(5, (int) (d.getRy() * h));
            g.setComposite(AlphaComposite.SrcOver.derive(0.5f));
            g.setColor(new Color(192, 57, 43));
            g.fillOval(cx - rx, cy - ry, rx * 2, ry * 2);
            g.setComposite(AlphaComposite.SrcOver);
            // 编号圆点
            int tagR = 11;
            g.setColor("MANUAL".equals(d.getSource()) ? new Color(41, 128, 185) : new Color(192, 57, 43));
            g.fillOval(cx - tagR, cy - tagR, tagR * 2, tagR * 2);
            g.setColor(Color.WHITE);
            g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 13));
            String label = String.valueOf(d.getId());
            FontMetrics fm = g.getFontMetrics();
            g.drawString(label, cx - fm.stringWidth(label) / 2, cy + fm.getAscent() / 2 - 2);
        }
        g.dispose();
        return overlay;
    }

    private static double lerp(double a, double b, double t) {
        return a + (b - a) * t;
    }
}
