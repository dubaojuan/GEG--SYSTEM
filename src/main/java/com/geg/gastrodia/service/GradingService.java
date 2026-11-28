package com.geg.gastrodia.service;

import com.geg.gastrodia.config.AppProperties;
import com.geg.gastrodia.dto.ApiResponse;
import com.geg.gastrodia.dto.SubmitRequest;
import com.geg.gastrodia.model.*;
import com.geg.gastrodia.pipeline.PipelineException;
import com.geg.gastrodia.pipeline.VisionPipeline;
import com.geg.gastrodia.repository.RecordRepository;
import com.geg.gastrodia.util.ImageStorage;
import com.geg.gastrodia.util.JsonUtil;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * 判定业务编排：把一次判定从头串到尾
 * （校验 → 上传 → 预处理 → 分割 → 特征量化 → 分级 → 解释 → 入库）。
 */
@Service
public class GradingService {

    private final AppProperties props;
    private final VisionPipeline vision;
    private final ExplanationService explanation;
    private final RecordRepository repo;
    private final DefectAnnotationService annotation;
    private final RealModelService realModel;
    private final KnowledgeBaseService kb;

    public GradingService(AppProperties props, VisionPipeline vision,
                          ExplanationService explanation, RecordRepository repo,
                          DefectAnnotationService annotation, RealModelService realModel,
                          KnowledgeBaseService kb) {
        this.props = props;
        this.vision = vision;
        this.explanation = explanation;
        this.repo = repo;
        this.annotation = annotation;
        this.realModel = realModel;
        this.kb = kb;
    }

    /** 保存上传的一张照片，返回相对路径 Map */
    public ApiResponse<Map<String, String>> upload(MultipartFile image) {
        if (image == null || image.isEmpty()) {
            return ApiResponse.fail("请提供样品照片");
        }
        try {
            String imageRel = ImageStorage.save(
                    props.getUploadPath(), image.getOriginalFilename(), image.getBytes());
            Map<String, String> data = new LinkedHashMap<>();
            data.put("image", imageRel);
            return ApiResponse.ok("上传成功", data);
        } catch (IOException e) {
            return ApiResponse.fail("保存照片失败：" + e.getMessage());
        }
    }

    /** 后端二次校验：单重/长径为可选项，留空则用像素估算 */
    private String validate(SubmitRequest req) {
        if (isBlank(req.getImage())) {
            return "缺少样品照片，请先上传照片";
        }
        String w = checkOptionalNumber(req.getWeight(), 1000, "单重");
        if (w != null) return w;
        String l = checkOptionalNumber(req.getLength(), 300, "长径");
        if (l != null) return l;
        return null;
    }

    /** 校验可选数值：留空合法；填了必须是正数且不越界 */
    private String checkOptionalNumber(String raw, double max, String name) {
        if (isBlank(raw)) return null;
        try {
            double v = Double.parseDouble(raw);
            if (v <= 0 || v > max) return name + "须为 0~" + (int) max + " 之间的数字";
        } catch (Exception e) {
            return name + "须为数字";
        }
        return null;
    }

    /** 可选数值：留空返回 0，表示需要像素估算 */
    private double optionalNumber(String raw) {
        if (isBlank(raw)) return 0;
        try { return Double.parseDouble(raw); } catch (Exception e) { return 0; }
    }

    /** 提交判定 */
    public ApiResponse<GradingRecord> submit(SubmitRequest req) {
        String err = validate(req);
        if (err != null) return ApiResponse.fail(err);

        double weight = optionalNumber(req.getWeight());
        double length = optionalNumber(req.getLength());
        boolean weightEstimated = weight <= 0;
        boolean lengthEstimated = length <= 0;

        // 组装用的中间结果（真实模式与模拟模式统一到这里）
        String referenceGrade, maskPath, maskOverlayPath, colorProfile;
        List<Defect> defects;
        double defectRatio;
        String citedCodes, confidenceSource;
        ExplanationResult exp;
        boolean needReview;
        String reviewReason;
        String engineUsed;
        boolean degraded = false;

        // ===== 真实引擎：GroundingDINO+SAM 检测分割 + Qwen 解释 =====
        RealModelService.Analysis real = null;
        if (props.isRealEngine()) {
            try {
                String featureText = "鲜天麻 单重 " + weight + " 长径 " + length;
                // 先用实测单重预判等级，让条文检索命中对应档位（留空则不预判）
                String preGrade = weight > 0 ? Grade.labelByWeight(weight) : "";
                List<Clause> clauses = kb.retrieve(preGrade, featureText, 6);
                real = realModel.analyze(req.getImage(), weight, length,
                        req.getOrigin(), req.getHarvestDate(), clauses);
            } catch (RealModelService.ModelUnavailableException e) {
                // 服务不可用 → 自动降级到模拟模式，系统不崩；但要明确告知本次不是真实检测结果
                System.err.println("[真实模型不可用，降级模拟] " + e.getMessage());
                degraded = true;
                real = null;
            }
        }

        if (real != null) {
            engineUsed = "真实GDINO+SAM+Qwen(" + real.explainMode + ")";
            referenceGrade = real.referenceGrade;
            maskPath = "";
            // 多天麻时用总览图作为主图，单天麻时Prot用该天麻叠加图
            maskOverlayPath = real.tuberCount > 1 && real.overviewRelPath != null
                    ? real.overviewRelPath : real.maskOverlayRelPath;
            defects = real.defects;
            defectRatio = real.defectRatio;
            // 用户未输入单重/长径 → 用像素估算值回填（主天麻）
            if (weightEstimated && real.estWeight > 0) weight = real.estWeight;
            if (lengthEstimated && real.estLength > 0) length = real.estLength;
            // 颜色描述用 Python 侧的颜色实测结果，而不是技术来源说明，
            // 否则解释层只能凭空写“黄白色为主”，与实际色泽脱节
            colorProfile = !isBlank(real.colorProfile) ? real.colorProfile
                    : (real.bodyDegraded ? "本体区域启发式估计(不确定)" : "GroundingDINO+SAM真实分割");
            exp = new ExplanationResult();
            exp.setGrade(real.grade);
            exp.setConfidence(real.confidence);
            exp.setBasis(real.basis);
            exp.setCitedClauseCodes(real.citedCodes);
            exp.setDefectDescription(real.defectDescription);
            exp.setSuggestion(real.suggestion);
            exp.setRawResponse(real.rawResponse);
            citedCodes = String.join(",", real.citedCodes);
            needReview = "等外".equals(real.referenceGrade)
                    || Grade.PEST.getLabel().equals(real.referenceGrade)
                    || real.discolor;
            reviewReason = real.discolor
                    ? "颜色实测显示整体发黑/褐变（" + real.colorLevel + "），疑霉变或腐烂变质，需人工确认"
                    : (needReview ? "检出疑似病虫害/瑕疵偏高，建议人工复核并单独处理" : "");
        } else {
            // ===== 模拟引擎（原链路，降级兜底）=====
            FeatureResult feature;
            try {
                feature = vision.run(req.getImage(), weight, length);
            } catch (PipelineException e) {
                return ApiResponse.fail(e.getStage() + "：" + e.getMessage());
            } catch (Exception e) {
                return ApiResponse.fail("视觉分级失败，请人工处理（" + e.getMessage() + "）");
            }
            ExplanationService.ExplainOutcome outcome = explanation.generate(
                    feature, req.getOrigin(), req.getHarvestDate());
            exp = outcome.explanation;
            engineUsed = "模拟演示";
            referenceGrade = feature.getReferenceGrade();
            // 模拟链路同样用像素估算回填，保证“个/kg”有值可展示
            if (weightEstimated && feature.getWeight() > 0) weight = feature.getWeight();
            if (lengthEstimated && feature.getLength() > 0) length = feature.getLength();
            maskPath = feature.getMaskPath();
            maskOverlayPath = feature.getMaskOverlayPath();
            defects = feature.getDefects();
            defectRatio = feature.getDefectRatio();
            colorProfile = feature.getColorProfile();
            citedCodes = String.join(",", exp.getCitedClauseCodes() == null ? List.<String>of() : exp.getCitedClauseCodes());
            needReview = outcome.needReview;
            reviewReason = outcome.reviewReason;
        }

        // 组装记录
        GradingRecord rec = new GradingRecord();
        rec.setId(UUID.randomUUID().toString());
        rec.setBatchNo(isBlank(req.getBatchNo()) ? "B-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd")) : req.getBatchNo().trim());
        rec.setImage(req.getImage());
        rec.setMaskPath(maskPath);
        rec.setMaskOverlayPath(maskOverlayPath);
        rec.setDefects(JsonUtil.write(defects));
        rec.setWeight(weight);
        rec.setLength(length);
        rec.setOrigin(req.getOrigin());
        rec.setHarvestDate(req.getHarvestDate());
        rec.setCitedCodes(citedCodes);
        rec.setReferenceGrade(referenceGrade);
        rec.setDefectRatio(defectRatio);
        rec.setColorProfile(colorProfile);
        rec.setConfidence(exp.getConfidence());
        rec.setBasis(JsonUtil.write(exp.getBasis()));
        rec.setDefectDescription(exp.getDefectDescription());
        rec.setSuggestion(exp.getSuggestion());
        rec.setRawResponse(exp.getRawResponse() + "\n[engine=" + engineUsed + "]");
        rec.setFinalGrade(needReview ? "" : (isBlank(exp.getGrade()) ? referenceGrade : exp.getGrade()));
        rec.setReviewStatus(needReview ? "待复核" : "自动通过");
        rec.setReviewReason(reviewReason);
        rec.setQaLog("[]");
        // 多天麻：把每个天麻的完整结果写入 itemsJson（前端据此渲染表格）
        if (real != null && !real.items.isEmpty()) {
            rec.setItemsJson(JsonUtil.write(real.items));
            rec.setTuberCount(real.tuberCount);
            rec.setOverviewPath(real.tuberCount > 1 ? real.overviewRelPath : null);
        } else {
            rec.setItemsJson("[]");
            rec.setTuberCount(1);
        }
        rec.setWeightEstimated(weightEstimated);
        rec.setLengthEstimated(lengthEstimated);
        rec.setCreatedAt(LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")));

        repo.insert(rec);
        String okMsg;
        if (degraded) {
            okMsg = needReview ? "判定完成（模拟演示：本地模型服务未响应，请稍后重试）"
                    : "判定完成，但本地模型服务未响应，本次为模拟演示结果，请稍后重试";
        } else {
            okMsg = needReview ? "判定完成，但需人工复核" : "判定完成（" + engineUsed + "）";
        }
        return ApiResponse.ok(okMsg, rec);
    }

    /** 采纳结论 */
    public ApiResponse<GradingRecord> adopt(String id) {
        GradingRecord rec = repo.findById(id);
        if (rec == null) return ApiResponse.fail("记录不存在");
        if (isBlank(rec.getFinalGrade())) rec.setFinalGrade(rec.getReferenceGrade());
        rec.setReviewStatus("已采纳");
        repo.update(rec);
        return ApiResponse.ok("已采纳结论", rec);
    }

    /** 人工改判（需填原因） */
    public ApiResponse<GradingRecord> override(String id, String finalGrade, String reason) {
        GradingRecord rec = repo.findById(id);
        if (rec == null) return ApiResponse.fail("记录不存在");
        if (Grade.from(finalGrade) == null) return ApiResponse.fail("等级须为特级/一级/二级/三级/四级/病虫害");
        if (isBlank(reason)) return ApiResponse.fail("人工改判须填写原因");
        rec.setFinalGrade(finalGrade);
        rec.setReviewStatus("已改判");
        rec.setReviewReason(reason);
        repo.update(rec);
        return ApiResponse.ok("已改判", rec);
    }

    /** 多天麻：逐项采纳某个天麻 */
    public ApiResponse<GradingRecord> adoptItem(String id, int index) {
        GradingRecord rec = repo.findById(id);
        if (rec == null) return ApiResponse.fail("记录不存在");
        List<Map<String, Object>> items = JsonUtil.readObjects(rec.getItemsJson());
        Map<String, Object> item = findTuber(items, index);
        if (item == null) return ApiResponse.fail("未找到天麻 " + index + " 的检测结果");
        String grade = str(item.get("referenceGrade"));
        if (grade.isBlank()) grade = str(rec.getReferenceGrade());
        item.put("finalGrade", grade);
        item.put("reviewStatus", "已采纳");
        item.put("reviewReason", "逐项采纳");
        saveMultiReview(rec, items, "已采纳天麻 " + index + "：最终等级 " + grade);
        return ApiResponse.ok("已采纳天麻 " + index + " 的判定", rec);
    }

    /** 多天麻：逐项改判某个天麻 */
    public ApiResponse<GradingRecord> overrideItem(String id, int index, String finalGrade, String reason) {
        GradingRecord rec = repo.findById(id);
        if (rec == null) return ApiResponse.fail("记录不存在");
        if (Grade.from(finalGrade) == null) return ApiResponse.fail("等级须为特级/一级/二级/三级/四级/病虫害");
        if (isBlank(reason)) return ApiResponse.fail("人工改判须填写原因");
        List<Map<String, Object>> items = JsonUtil.readObjects(rec.getItemsJson());
        Map<String, Object> item = findTuber(items, index);
        if (item == null) return ApiResponse.fail("未找到天麻 " + index + " 的检测结果");
        item.put("finalGrade", finalGrade);
        item.put("reviewStatus", "已改判");
        item.put("reviewReason", reason.trim());
        saveMultiReview(rec, items, "天麻 " + index + " 改判为" + finalGrade + "：" + reason.trim());
        return ApiResponse.ok("天麻 " + index + " 已改判", rec);
    }

    /** 多天麻：一键采纳全部天麻 */
    public ApiResponse<GradingRecord> adoptAllItems(String id) {
        GradingRecord rec = repo.findById(id);
        if (rec == null) return ApiResponse.fail("记录不存在");
        List<Map<String, Object>> items = JsonUtil.readObjects(rec.getItemsJson());
        if (items.isEmpty()) return ApiResponse.fail("该记录没有多天麻明细");
        for (Map<String, Object> item : items) {
            String grade = str(item.get("referenceGrade"));
            if (grade.isBlank()) grade = str(rec.getReferenceGrade());
            item.put("finalGrade", grade);
            item.put("reviewStatus", "已采纳");
            item.put("reviewReason", "一键采纳全部");
        }
        saveMultiReview(rec, items, "已一键采纳全部 " + items.size() + " 个天麻");
        return ApiResponse.ok("已一键采纳全部天麻", rec);
    }

    private Map<String, Object> findTuber(List<Map<String, Object>> items, int index) {
        for (Map<String, Object> item : items) {
            Object v = item.get("index");
            try {
                int i = v instanceof Number ? ((Number) v).intValue() : Integer.parseInt(str(v));
                if (i == index) return item;
            } catch (Exception ignored) {}
        }
        return null;
    }

    private void saveMultiReview(GradingRecord rec, List<Map<String, Object>> items, String reason) {
        rec.setItemsJson(JsonUtil.write(items));
        String worst = "";
        int worstRank = Integer.MAX_VALUE;   // rank 越小越差：病虫害 1 < 四级 2 < … < 特级 6
        boolean allDone = true;
        boolean anyOverride = false;
        for (Map<String, Object> item : items) {
            String grade = str(item.get("finalGrade"));
            if (grade.isBlank()) grade = str(item.get("referenceGrade"));
            if (grade.isBlank()) grade = str(rec.getReferenceGrade());
            int rank = severity(grade);
            if (rank > 0 && rank < worstRank) {
                worstRank = rank;
                worst = grade;
            }
            String status = str(item.get("reviewStatus"));
            if (!"已采纳".equals(status) && !"已改判".equals(status)) allDone = false;
            if ("已改判".equals(status)) anyOverride = true;
        }
        if (!worst.isBlank()) rec.setFinalGrade(worst);
        rec.setReviewStatus(allDone ? (anyOverride ? "已改判" : "已采纳") : "部分复核");
        rec.setReviewReason(reason);
        repo.update(rec);
    }

    /** 等级优劣（数值越大越好；0 表示无法识别） */
    private int severity(String grade) {
        Grade g = Grade.from(grade);
        return g == null ? 0 : g.rank();
    }

    private String str(Object v) {
        return v == null ? "" : String.valueOf(v).trim();
    }

    /** 追问：追加问答到记录；识别"缺陷N 错误/取消"等意图并联动标注 */
    public ApiResponse<Map<String, String>> ask(String id, String question) {
        GradingRecord rec = repo.findById(id);
        if (rec == null) return ApiResponse.fail("记录不存在");
        if (isBlank(question)) return ApiResponse.fail("请输入追问内容");

        // —— 复核意图识别（对话驱动的人工复核，真正落库）——
        ReviewIntent review = parseReviewIntent(question);
        DefectIntent intent = parseDefectIntent(question);
        String answer;
        boolean changed = false;   // 是否真正改动了数据（用于前端刷新结果块）

        // 1) 改判/采纳指令 → 调用真实复核逻辑落库
        if (review != null) {
            ApiResponse<GradingRecord> rr;
            if ("adoptAll".equals(review.action)) {
                rr = adoptAllItems(id);
            } else if ("adopt".equals(review.action)) {
                rr = isMulti(rec) ? adoptItem(id, review.index) : adopt(id);
            } else { // override
                rr = isMulti(rec)
                        ? overrideItem(id, review.index, review.grade, review.reason)
                        : override(id, review.grade, review.reason);
            }
            if (!rr.isSuccess()) {
                answer = "未能处理：" + rr.getMessage() + "。";
            } else {
                rec = rr.getData();
                changed = true;
                answer = "已按你的要求更新并保存：" + rr.getMessage()
                        + "。最终等级 " + nvl(rec.getFinalGrade(), rec.getReferenceGrade())
                        + "，复核状态 " + nvl(rec.getReviewStatus(), "待复核") + "。结果表格与历史记录已同步。";
            }
        // 2) 缺陷取消/恢复/删除指令 → 标注服务落库
        } else if (intent != null && intent.defectId > 0) {
            String reason = question;
            DefectAnnotationService.Result ar;
            if ("cancel".equals(intent.action)) {
                ar = annotation.toggle(id, intent.defectId, false, reason);
            } else if ("restore".equals(intent.action)) {
                ar = annotation.toggle(id, intent.defectId, true, reason);
            } else {
                ar = annotation.remove(id, intent.defectId);
            }
            if (!ar.success) {
                answer = "未能处理标注：" + ar.message + "。请确认缺陷编号是否正确。";
            } else {
                double pct = Math.round(ar.record.getDefectRatio() * 1000) / 10.0;
                answer = "已按你的反馈处理并保存：" + ar.message + "。当前保留 "
                        + countActive(ar.record.getDefects()) + " 处缺陷，瑕疵占比重算为 " + pct
                        + "%。结果表格、叠加图与判定依据已同步更新，最终等级仍以人工确认为准。";
                rec = ar.record; // 刷新（qaLog 需在最新对象上追加）
                changed = true;
            }
        } else if (intent != null && intent.defectId == -1) {
            answer = "我可以帮你取消或恢复标注。请指明缺陷编号，例如「缺陷1检测错误，取消标注」或「恢复缺陷2」。"
                    + "你也可以直接在图上点击编号徽标进行操作，或开启「新增标注」后点击图片添加。";
        } else {
            List<String> codes = Arrays.stream(
                            (rec.getCitedCodes() == null ? "" : rec.getCitedCodes()).split(","))
                    .filter(s -> !s.isBlank()).toList();
            // 以人工改判后的最终等级为准（若已复核），而非原始机器参考等级
            String grade = isBlank(rec.getFinalGrade()) ? rec.getReferenceGrade() : rec.getFinalGrade();
            answer = null;
            if (props.isRealEngine() && !isBlank(rec.getImage())) {
                Map<String, Object> evidence = new LinkedHashMap<>();
                evidence.put("grade", grade);
                evidence.put("referenceGrade", rec.getReferenceGrade());
                evidence.put("reviewStatus", nvl(rec.getReviewStatus(), "待复核"));
                evidence.put("weight", rec.getWeight());
                evidence.put("length", rec.getLength());
                evidence.put("perKg", Grade.perKg(rec.getWeight()));
                evidence.put("colorProfile", rec.getColorProfile());
                evidence.put("reviewReason", rec.getReviewReason());
                evidence.put("defectPercent", rec.getDefectRatio() * 100);
                evidence.put("citedCodes", codes);
                evidence.put("tuberCount", rec.getTuberCount());
                // itemsJson 已由改判/标注流程回写 finalGrade 与最新缺陷数，直接传给大模型
                evidence.put("itemsJson", rec.getItemsJson() == null ? "[]" : rec.getItemsJson());
                evidence.put("imagePath", props.getUploadPath().resolve(rec.getImage()).normalize().toString());
                try { answer = realModel.ask(question, evidence); } catch (Exception ignored) {}
            }
            if (answer == null || answer.isBlank()) {
                answer = explanation.answer(question, grade,
                        rec.getWeight(), rec.getLength(), rec.getDefectRatio() * 100, codes);
            }
        }

        // 追加问答日志
        List<Map<String, String>> qa = JsonUtil.readQaLog(rec.getQaLog());
        Map<String, String> entry = new LinkedHashMap<>();
        entry.put("q", question);
        entry.put("a", answer);
        entry.put("t", LocalDateTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss")));
        qa.add(entry);
        rec.setQaLog(JsonUtil.write(qa));
        repo.update(rec);

        // 回传更新后的记录，前端可据此刷新结果表格/状态（含改判、标注联动）
        Map<String, String> data = new LinkedHashMap<>();
        data.put("answer", answer);
        data.put("changed", changed ? "1" : "0");
        data.put("record", JsonUtil.write(rec));
        return ApiResponse.ok("回复如下", data);
    }

    /** 是否多天麻记录 */
    private boolean isMulti(GradingRecord rec) {
        return rec != null && rec.getTuberCount() > 1
                && !JsonUtil.readObjects(rec.getItemsJson()).isEmpty();
    }

    private static String nvl(String s, String def) {
        return isBlank(s) ? def : s;
    }

    /**
     * 解析对话中的改判/采纳复核意图（真正落库）。
     * 支持：天麻2改判为一级 / 天麻2改成三级 / 把天麻1改为二级 /
     *       采纳天麻3 / 天麻3采纳 / 一键采纳全部 / 全部采纳 / 采纳结论。
     * 缺陷取消/恢复由 parseDefectIntent 单独处理，这里不重复。
     */
    private ReviewIntent parseReviewIntent(String q) {
        if (q == null || q.isBlank()) return null;
        String s = q.replace(" ", "").replace("，", ",");

        // 一键采纳全部（须先于单项采纳判断）
        if (s.matches(".*(一键采纳全部|全部采纳|采纳全部|采纳所有|全部都采纳).*")) {
            return new ReviewIntent("adoptAll", 0, null, null);
        }
        // 整条记录采纳结论（未指定天麻编号）
        if (s.matches(".*(采纳结论|采纳判定|采纳结果|采纳本次).*") && !s.contains("天麻")) {
            return new ReviewIntent("adopt", 0, null, null);
        }

        // 提取天麻编号：天麻2 / 第二个天麻 / 2号天麻
        int index = extractTuberIndex(s);
        boolean mentionsTuber = index > 0;

        // 改判：优先判断，含"改判/改成/改为/判为/调整为 + 等级"
        if (s.matches(".*(改判|改成|改为|改到|判为|定为|调整为).*")) {
            String grade = extractGrade(s);
            if (grade != null) {
                String reason = "对话指令：" + q;
                if (mentionsTuber) return new ReviewIntent("override", index, grade, reason);
                // 未指明天麻：单天麻直接改判，多天麻取第一个（让大模型提示也可，这里保守处理）
                return new ReviewIntent("override", 0, grade, reason);
            }
        }
        // 单项采纳：采纳天麻N / 天麻N采纳
        if (mentionsTuber && (s.contains("采纳") || s.contains("通过"))) {
            return new ReviewIntent("adopt", index, null, null);
        }
        return null;
    }

    /** 提取天麻序号 */
    private int extractTuberIndex(String s) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("天麻\\s*(\\d+)").matcher(s);
        if (m.find()) {
            try { return Integer.parseInt(m.group(1)); } catch (Exception ignored) {}
        }
        m = java.util.regex.Pattern.compile("(\\d+)\\s*号天麻").matcher(s);
        if (m.find()) {
            try { return Integer.parseInt(m.group(1)); } catch (Exception ignored) {}
        }
        String[] cn = {"零", "一", "二", "三", "四", "五", "六", "七", "八", "九", "十"};
        for (int i = 1; i < cn.length; i++) {
            if (s.contains("第" + cn[i] + "个天麻") || s.contains("天麻" + cn[i])) return i;
        }
        return -1;
    }

    /** 从话术里抽出等级（特级/一级/二级/三级/四级/病虫害，支持“特/一/二/三/四”省略写法） */
    private String extractGrade(String s) {
        if (s.contains("病虫害")) return "病虫害";
        if (s.contains("特级") || s.matches(".*改(成|为|判).*特.*级.*")) return "特级";
        if (s.contains("一级") || s.matches(".*改(成|为|判).*一.*级.*")) return "一级";
        if (s.contains("二级") || s.matches(".*改(成|为|判).*二.*级.*")) return "二级";
        if (s.contains("三级") || s.matches(".*改(成|为|判).*三.*级.*")) return "三级";
        if (s.contains("四级") || s.matches(".*改(成|为|判).*四.*级.*")) return "四级";
        return null;
    }

    /** 解析对话中的缺陷标注意图；返回 null 表示非标注意图 */
    private DefectIntent parseDefectIntent(String q) {
        String s = q == null ? "" : q.replace(" ", "");
        if (!s.contains("缺陷") && !s.contains("标注")) return null;
        int id = extractNumber(s);
        String action = null;
        if (s.contains("恢复") || s.contains("还原")) action = "restore";
        else if (s.matches(".*(删除|删掉|移除).*")) action = "remove";
        else if (s.matches(".*(错误|误检|取消|去掉|不是缺陷|不对|误判).*")) action = "cancel";
        // 没有明确动作词（如只是问"缺陷有几个"）→ 不当作标注指令，交给大模型正常问答
        if (action == null) return null;
        // 有动作词但没指明编号 → 提示用法
        if (id <= 0) return new DefectIntent(-1, null);
        return new DefectIntent(id, action);
    }

    /** 提取缺陷编号：支持阿拉伯数字与简单中文数字 */
    private int extractNumber(String s) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("缺陷\\s*(\\d+)").matcher(s);
        if (m.find()) {
            try { return Integer.parseInt(m.group(1)); } catch (Exception ignored) {}
        }
        String[] cn = {"零", "一", "二", "三", "四", "五", "六", "七", "八", "九", "十"};
        for (int i = 1; i < cn.length; i++) {
            if (s.contains("缺陷" + cn[i])) return i;
        }
        return -1;
    }

    private static int countActive(String defectsJson) {
        int n = 0;
        for (com.geg.gastrodia.model.Defect d : JsonUtil.readDefects(defectsJson)) {
            if (d.isActive()) n++;
        }
        return n;
    }

    private static class DefectIntent {
        int defectId;
        String action;
        DefectIntent(int defectId, String action) { this.defectId = defectId; this.action = action; }
    }

    /** 对话复核意图：action=override/adopt/adoptAll，index=天麻序号，grade=目标等级 */
    private static class ReviewIntent {
        String action;
        int index;
        String grade;
        String reason;
        ReviewIntent(String action, int index, String grade, String reason) {
            this.action = action; this.index = index; this.grade = grade; this.reason = reason;
        }
    }

    public List<GradingRecord> query(String batch, String from, String to, String grade) {
        return repo.query(batch, from, to, grade);
    }

    public GradingRecord detail(String id) {
        return repo.findById(id);
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
