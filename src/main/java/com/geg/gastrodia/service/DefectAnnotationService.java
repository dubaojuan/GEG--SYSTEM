package com.geg.gastrodia.service;

import com.geg.gastrodia.config.AppProperties;
import com.geg.gastrodia.model.Defect;
import com.geg.gastrodia.model.GradingRecord;
import com.geg.gastrodia.pipeline.Segmentor;
import com.geg.gastrodia.repository.RecordRepository;
import com.geg.gastrodia.util.ImageStorage;
import com.geg.gastrodia.util.JsonUtil;
import org.springframework.stereotype.Service;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 缺陷标注编辑服务：人工取消/恢复/新增缺陷后，重绘叠加图、重算瑕疵占比并持久化。
 * 所有坐标使用归一化 0~1，前端放大/缩放时位置保持一致。
 */
@Service
public class DefectAnnotationService {

    private final AppProperties props;
    private final RecordRepository repo;
    private final Segmentor segmentor;

    public DefectAnnotationService(AppProperties props, RecordRepository repo, Segmentor segmentor) {
        this.props = props;
        this.repo = repo;
        this.segmentor = segmentor;
    }

    /** 返回记录的全部缺陷标注 */
    public List<Defect> list(String recordId) {
        GradingRecord r = repo.findById(recordId);
        return r == null ? List.of() : JsonUtil.readDefects(r.getDefects());
    }

    /** 取消（或恢复）某个缺陷标注。active 由调用方给出，null 表示切换。 */
    public Result toggle(String recordId, int defectId, Boolean active, String reason) {
        GradingRecord r = repo.findById(recordId);
        if (r == null) return Result.fail("记录不存在");
        List<Defect> defects = JsonUtil.readDefects(r.getDefects());
        Defect target = find(defects, defectId);
        if (target == null) return Result.fail("缺陷编号 " + defectId + " 不存在");

        boolean newActive = active == null ? !target.isActive() : active;
        target.setActive(newActive);
        target.setReason(reason == null ? "" : reason);
        return applyAndSave(r, defects,
                (newActive ? "已恢复缺陷 " : "已取消缺陷 ") + defectId + " 标注");
    }

    /** 人工新增缺陷标注（坐标为归一化 0~1） */
    public Result add(String recordId, double cx, double cy, String reason) {
        GradingRecord r = repo.findById(recordId);
        if (r == null) return Result.fail("记录不存在");
        if (cx < 0 || cx > 1 || cy < 0 || cy > 1) return Result.fail("标注坐标须在 0~1 之间");
        List<Defect> defects = JsonUtil.readDefects(r.getDefects());

        int newId = 1;
        for (Defect d : defects) newId = Math.max(newId, d.getId() + 1);
        Defect d = new Defect(newId, cx, cy, 0.03, 0.04, "MANUAL");
        d.setActive(true);
        d.setReason(reason == null ? "人工新增" : reason);
        defects.add(d);
        return applyAndSave(r, defects, "已新增缺陷 " + newId + " 标注（人工）");
    }

    /** 删除某个缺陷标注（从图中彻底移除） */
    public Result remove(String recordId, int defectId) {
        GradingRecord r = repo.findById(recordId);
        if (r == null) return Result.fail("记录不存在");
        List<Defect> defects = JsonUtil.readDefects(r.getDefects());
        boolean removed = defects.removeIf(d -> d.getId() == defectId);
        if (!removed) return Result.fail("缺陷编号 " + defectId + " 不存在");
        return applyAndSave(r, defects, "已删除缺陷 " + defectId + " 标注");
    }

    /** 按当前标注重绘叠加图、重算瑕疵占比与缺陷描述，写回数据库 */
    private Result applyAndSave(GradingRecord r, List<Defect> defects, String message) {
        // 1) 重绘叠加图（编号会随当前激活标注重新生成）
        //    多天麻记录的叠加图是 Python 生成的"多目标总览图"，由前端 DOM 标记层反映标注状态，
        //    此处不再用 Java 启发式从原图重绘（否则会丢失多天麻轮廓与编号），保留原图路径即可。
        if (r.getTuberCount() <= 1) {
            String newOverlay = redrawOverlay(r.getImage(), defects);
            if (newOverlay == null) return Result.fail("重绘叠加图失败，请检查原图是否存在");
            r.setMaskOverlayPath(newOverlay);
        }

        // 2) 重算瑕疵占比（按激活缺陷面积）
        double areaSum = 0;
        for (Defect d : defects) if (d.isActive()) areaSum += Math.PI * d.getRx() * d.getRy();
        double ratio = Math.min(0.12, Math.max(0.0, areaSum * 1.6));
        double percent = Math.round(ratio * 1000) / 10.0;

        // 3) 更新记录字段
        r.setDefects(JsonUtil.write(defects));
        r.setDefectRatio(ratio);
        r.setDefectDescription(describe(defects, percent));
        r.setBasis(JsonUtil.write(List.of(
                "缺陷标注经人工复核：当前保留 " + countActive(defects) + " 处缺陷",
                "瑕疵占比按保留缺陷面积重算为 " + percent + "%",
                "测量值与条文判定不变，最终等级以人工确认为准")));
        // 4) 同步多天麻明细：按 tuber 分组重算每个天麻的缺陷数/占比，
        //    否则前端表格与问答证据仍显示取消标注前的原始值。
        syncItemsJson(r, defects);
        repo.updateDefects(r);

        return Result.ok(message, r);
    }

    /** 把当前缺陷标注状态回写到 items_json 的每个天麻条目（多天麻场景） */
    private void syncItemsJson(GradingRecord r, List<Defect> defects) {
        List<Map<String, Object>> items = JsonUtil.readObjects(r.getItemsJson());
        if (items.isEmpty()) return;
        for (Map<String, Object> item : items) {
            int index = toInt(item.get("index"), -1);
            if (index < 0) continue;
            int activeCount = 0;
            double areaSum = 0;
            for (Defect d : defects) {
                if (!d.isActive()) continue;
                int tuber = d.getTuber() == null ? 0 : d.getTuber();
                if (tuber == index) {
                    activeCount++;
                    areaSum += Math.PI * d.getRx() * d.getRy();
                }
            }
            item.put("defectCount", activeCount);
            // 每个天麻的瑕疵占比按其保留缺陷面积重算（与主记录同公式）
            double pct = Math.round(Math.min(12.0, areaSum * 1.6 * 100) * 10) / 10.0;
            item.put("defectPercent", pct);
        }
        r.setItemsJson(JsonUtil.write(items));
    }

    private static int toInt(Object v, int def) {
        if (v == null) return def;
        try {
            return v instanceof Number ? ((Number) v).intValue() : Integer.parseInt(String.valueOf(v).trim());
        } catch (Exception e) {
            return def;
        }
    }

    /** 读取原图并重绘叠加图，返回新的相对路径 */
    private String redrawOverlay(String imageRel, List<Defect> defects) {
        try {
            Path upload = props.getUploadPath();
            Path imgPath = ImageStorage.resolve(upload, imageRel);
            BufferedImage src = ImageIO.read(imgPath.toFile());
            if (src == null) return null;
            BufferedImage overlay = segmentor.drawOverlay(src, defects, src.getWidth(), src.getHeight());
            String name = ImageStorage.newMaskName("overlay");
            ImageIO.write(overlay, "png", upload.resolve("masks").resolve(name).toFile());
            return "masks/" + name;
        } catch (Exception e) {
            return null;
        }
    }

    private static int countActive(List<Defect> defects) {
        int n = 0;
        for (Defect d : defects) if (d.isActive()) n++;
        return n;
    }

    private static String describe(List<Defect> defects, double percent) {
        int active = countActive(defects);
        if (active == 0) return "经人工复核，未保留缺陷标注，表面性状正常，瑕疵占比 " + percent + "%。";
        return "经人工复核，保留 " + active + " 处缺陷标注（编号："
                + activeIds(defects) + "），瑕疵占比 " + percent + "%。";
    }

    private static String activeIds(List<Defect> defects) {
        StringBuilder sb = new StringBuilder();
        for (Defect d : defects) {
            if (d.isActive()) {
                if (sb.length() > 0) sb.append("、");
                sb.append(d.getId());
            }
        }
        return sb.toString();
    }

    private static Defect find(List<Defect> defects, int id) {
        for (Defect d : defects) if (d.getId() == id) return d;
        return null;
    }

    /** 服务返回结果 */
    public static class Result {
        public boolean success;
        public String message;
        public GradingRecord record;
        public List<Defect> defects;

        public static Result ok(String msg, GradingRecord r) {
            Result x = new Result();
            x.success = true; x.message = msg; x.record = r;
            x.defects = JsonUtil.readDefects(r.getDefects());
            return x;
        }
        public static Result fail(String msg) {
            Result x = new Result();
            x.success = false; x.message = msg;
            x.defects = new ArrayList<>();
            return x;
        }
    }
}
