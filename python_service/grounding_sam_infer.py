# -*- coding: utf-8 -*-
"""
grounding_sam_infer.py —— 零训练开放词汇检测 + 精确分割管线（支持一张图多个天麻）

思路（无需任何天麻标注/微调）：
  1. GroundingDINO（IDEA-Research/grounding-dino-tiny）用英文文字提示检出
     所有「天麻主体」框和「表面斑点缺陷」框 —— 别人在海量图文上预训练的通用能力。
  2. SAM（facebook/sam-vit-base）把每个框细化成像素级掩码 —— 同样零训练。
  3. 每个天麻单独统计主体内缺陷占比、连通域编号、生成叠加图；未输入单重/长径时
     按主体像素面积做经验估算（明确标注为估算）。

兼容：segment()/segment_to_file() 仍返回单个天麻结果（取面积最大者）；
      新增 segment_multi() 返回所有天麻的 items 数组。
"""
import os
import sys
import uuid
import cv2
import numpy as np
import torch
from PIL import Image
from transformers import AutoProcessor, AutoModelForZeroShotObjectDetection
from transformers import SamProcessor, SamModel

HERE = os.path.dirname(os.path.abspath(__file__))
PROJECT = os.path.dirname(HERE)
GD_DIR = os.path.join(PROJECT, "models", "grounding-dino-tiny")
SAM_DIR = os.path.join(PROJECT, "models", "sam-vit-base")

DEVICE = torch.device("cuda" if torch.cuda.is_available() else "cpu")

BODY_PROMPT = os.environ.get(
    "TIANMA_BODY_PROMPT", "brown oval root . gastrodia tuber .")
DEFECT_PROMPT = os.environ.get(
    "TIANMA_DEFECT_PROMPT", "brown spot on root . dark blemish . lesion .")
# 病虫害（虫蛀 / 霉变 / 腐烂）单独提示词：命中后该天麻单列为“病虫害”，不参与重量分档
PEST_PROMPT = os.environ.get(
    "TIANMA_PEST_PROMPT", "insect hole on tuber . wormhole . mildew . mold . decayed area .")

BODY_THRESHOLD = 0.25
DEFECT_THRESHOLD = 0.20
PEST_THRESHOLD = 0.35      # 病虫害框要求更高置信度，避免褐色表皮被误判成霉变
PEST_MAX_FRAC = 0.10       # 病虫害框最大占主体框面积（超过多半是整颗误标）
PEST_MIN_FRAC = 0.002
TEXT_THRESHOLD = 0.10
MAX_DEFECTS = 12
MAX_TUBERS = 12

# 像素估重经验系数（课程演示用，非计量标准）：
#   估重(g) = 主体占图比例 × 100 × WEIGHT_SCALE
#   估长径(mm) = 主体框长边像素 × MM_PER_PX
WEIGHT_SCALE = float(os.environ.get("TIANMA_WEIGHT_SCALE", "3.0"))
MM_PER_PX = float(os.environ.get("TIANMA_MM_PER_PX", "0.11"))

D_Q1, D_Q2, D_Q3 = 0.005, 0.02, 0.06

# ===== 颜色画像阈值（用于识别整体变色/变质，独立于病虫害文本框） =====
BG_TOL = float(os.environ.get("TIANMA_BG_TOL", "20"))          # 与背景色的 Lab 距离容差
BG_MIN_CONTRAST = float(os.environ.get("TIANMA_BG_CONTRAST", "26"))  # 前景/背景色差下限
DARK_V = 0.40                      # 明度低于此值记为“暗部”
# 阈值按实测校准：正常鲜天麻平均明度 0.72~0.83、暗部占比 ≤2%；
# 变质发黑样本 0.53 / 17%，两者差距很大，取中间的保守值。
SEVERE_DARK_RATIO = float(os.environ.get("TIANMA_SEVERE_DARK", "0.14"))   # 暗部占比 ≥14% → 严重变色
SEVERE_MEAN_V = float(os.environ.get("TIANMA_SEVERE_MEAN_V", "0.58"))     # 且平均明度 <0.58
SLIGHT_DARK_RATIO = float(os.environ.get("TIANMA_SLIGHT_DARK", "0.045"))  # 暗部占比 ≥4.5% → 轻度褐变
SLIGHT_MEAN_V = float(os.environ.get("TIANMA_SLIGHT_MEAN_V", "0.70"))     # 或平均明度 <0.70

# ===== 分级标准（本系统采用）：按每公斤个数（个/kg）分档 =====
#   特级 10~12、一级 13~18、二级 19~30、三级 31~40、四级 41~80
#   个/kg 越小 → 单个越重 → 等级越高；超出上限（<12.5 g）仍归四级
GRADE_BANDS = [
    ("特级", 1000.0 / 12),   # 单重 >= 83.3 g
    ("一级", 1000.0 / 18),   # 单重 >= 55.6 g
    ("二级", 1000.0 / 30),   # 单重 >= 33.3 g
    ("三级", 1000.0 / 40),   # 单重 >= 25.0 g
]
PEST_GRADE = "病虫害"

# 等级优劣（用于多天麻取最差）：数值越大越好
GRADE_RANK = {"特级": 6, "一级": 5, "二级": 4, "三级": 3, "四级": 2, PEST_GRADE: 1}

_gd_processor = _gd_model = _sam_processor = _sam_model = None
_load_error = None


def _ensure_models():
    global _gd_processor, _gd_model, _sam_processor, _sam_model, _load_error
    if _gd_model is not None and _sam_model is not None:
        return
    if not os.path.exists(os.path.join(GD_DIR, "config.json")):
        raise RuntimeError("缺少 GroundingDINO 权重，请先运行 download_open_models.py")
    if not os.path.exists(os.path.join(SAM_DIR, "model.safetensors")):
        raise RuntimeError("缺少 SAM 权重，请先运行 download_open_models.py")
    _gd_processor = AutoProcessor.from_pretrained(GD_DIR)
    _gd_model = AutoModelForZeroShotObjectDetection.from_pretrained(GD_DIR).to(DEVICE).eval()
    _sam_processor = SamProcessor.from_pretrained(SAM_DIR)
    _sam_model = SamModel.from_pretrained(SAM_DIR).to(DEVICE).eval()


def load_model():
    _ensure_models()
    return _gd_model


def model_info():
    return {
        "loaded": _gd_model is not None and _sam_model is not None,
        "device": str(DEVICE),
        "cuda_available": torch.cuda.is_available(),
        "engine": "GroundingDINO(grounding-dino-tiny) + SAM(sam-vit-base)",
        "multi_tuber": True,
        "weight_estimate": "像素估算（仅供参考）",
        "body_prompt": BODY_PROMPT,
        "defect_prompt": DEFECT_PROMPT,
        "load_error": _load_error,
    }


def _detect(pil_rgb, text, threshold):
    inputs = _gd_processor(images=pil_rgb, text=text, return_tensors="pt").to(DEVICE)
    with torch.no_grad():
        outputs = _gd_model(**inputs)
    res = _gd_processor.post_process_grounded_object_detection(
        outputs, inputs.input_ids, threshold=threshold,
        text_threshold=TEXT_THRESHOLD,
        target_sizes=torch.tensor([[pil_rgb.height, pil_rgb.width]]))[0]
    boxes = [[round(float(v), 1) for v in b] for b in res["boxes"]]
    scores = [round(float(s), 4) for s in res["scores"]]
    labels = list(res["text_labels"])
    return boxes, scores, labels


def _sam_masks(pil_rgb, boxes):
    if not boxes:
        return []
    inputs = _sam_processor(pil_rgb, input_boxes=[[b for b in boxes]],
                            return_tensors="pt").to(DEVICE)
    with torch.no_grad():
        outputs = _sam_model(**inputs, multimask_output=False)
    masks = _sam_processor.image_processor.post_process_masks(
        outputs.pred_masks.cpu(),
        inputs["original_sizes"].cpu(),
        inputs["reshaped_input_sizes"].cpu(),
    )
    return [m[0].numpy().astype(bool) for m in masks[0]]


def _iou(a, b):
    ix = max(0, min(a[2], b[2]) - max(a[0], b[0]))
    iy = max(0, min(a[3], b[3]) - max(a[1], b[1]))
    inter = ix * iy
    if inter <= 0:
        return 0.0
    aa = max(1, (a[2] - a[0]) * (a[3] - a[1]))
    ab = max(1, (b[2] - b[0]) * (b[3] - b[1]))
    return inter / (aa + ab - inter)


def _nms(items, iou_thresh=0.5):
    """items: [(box, score, label)]，按 score 排序后 NMS。"""
    order = sorted(range(len(items)), key=lambda i: items[i][1], reverse=True)
    keep = []
    for i in order:
        if all(_iou(items[i][0], items[j][0]) < iou_thresh for j in keep):
            keep.append(i)
    return [items[i] for i in keep]


def per_kg(weight_g):
    """单个天麻每公斤个数，用于对照分级标准表。"""
    if not weight_g or weight_g <= 0:
        return 0.0
    return round(1000.0 / float(weight_g), 1)


def grade_by_weight(weight_g, pest=False, discolor=False):
    """按个/kg 标准判级；含病虫害或整体变色的单列“病虫害”，不参与重量分档。"""
    if pest or discolor:
        return PEST_GRADE
    if not weight_g or weight_g <= 0:
        return "四级"
    for name, min_g in GRADE_BANDS:
        if weight_g >= min_g:
            return name
    return "四级"


def grade_rule_text(weight_g, pest=False, discolor=False):
    """判级依据的可读说明，写入结果供前端/解释使用。"""
    if pest:
        return "检出疑似虫蛀/霉变，单列为病虫害，不参与个/kg 分档"
    if discolor:
        return "表面深度变色（发黑/褐变），疑霉变或腐烂变质，单列为病虫害类，不参与个/kg 分档"
    pk = per_kg(weight_g)
    if pk and pk < 10:
        return "单个约 %.1f g，折合 %.1f 个/kg，已超出标准表上限（低于 10 个/kg），按特级上限处理并建议人工核对" % (
            weight_g, pk)
    return "单个约 %.1f g，折合 %.1f 个/kg，对照标准判为 %s" % (
        weight_g, pk, grade_by_weight(weight_g))


def _grade(r):
    """旧接口保留：仅按瑕疵占比给参考（新标准下不作为定级依据）。"""
    if r <= D_Q1:
        return "特级"
    if r <= D_Q2:
        return "一级"
    if r <= D_Q3:
        return "二级"
    return "三级"


def _body_boxes(pil, w, h):
    """检出所有独立天麻主体框（按面积降序），过滤全图框与噪声框。"""
    boxes, scores, labels = _detect(pil, BODY_PROMPT, BODY_THRESHOLD)
    img_area = w * h
    cand = []
    for box, score, label in zip(boxes, scores, labels):
        area = (box[2] - box[0]) * (box[3] - box[1])
        frac = area / img_area
        if frac < 0.01 or frac > 0.92:      # 太小=噪声，太大=整图误检
            continue
        cand.append((box, score, label))
    cand = _nms(cand, iou_thresh=0.35)
    cand.sort(key=lambda c: (c[0][2] - c[0][0]) * (c[0][3] - c[0][1]), reverse=True)
    return cand[:MAX_TUBERS]


def _refine_body_mask(rgb, mask, box):
    """净化 SAM 主体掩码。

    SAM 对"深色样品 + 浅色背景"常常把大片背景一并吞进掩码，后果是三重的：
    主体面积偏大 → 估重偏高 → 个/kg 偏小 → 等级虚高；
    瑕疵面积被背景稀释 → 瑕疵占比偏低；
    颜色统计被背景冲淡 → 明明发黑却报"黄白色为主"。

    做法：把框内掩码像素按明度分成亮部与暗部，两者色差足够大时
    （说明样品与背景确实可分），以亮部颜色为背景参考，剔除与之接近的像素；
    色差不够大（白底浅样品等）时保留原掩码，避免把样品当背景删掉。
    """
    h, w = mask.shape
    x0, y0, x1, y1 = [int(round(v)) for v in box]
    x0, y0 = max(0, x0), max(0, y0)
    x1, y1 = min(w, x1), min(h, y1)
    if x1 - x0 < 8 or y1 - y0 < 8:
        return mask

    sub = mask[y0:y1, x0:x1]
    if int(sub.sum()) < 300:
        return mask
    px = rgb[y0:y1, x0:x1][sub].astype(np.float32)
    val = px.max(axis=1)

    hi = px[val >= np.percentile(val, 85)]
    lo = px[val <= np.percentile(val, 40)]
    bg_ref = np.median(hi, axis=0)
    fg_ref = np.median(lo, axis=0)
    lab_bg = cv2.cvtColor(np.uint8([[bg_ref]]), cv2.COLOR_RGB2LAB).astype(np.float32)[0, 0]
    lab_fg = cv2.cvtColor(np.uint8([[fg_ref]]), cv2.COLOR_RGB2LAB).astype(np.float32)[0, 0]
    contrast = float(np.linalg.norm(lab_bg - lab_fg))
    if contrast < BG_MIN_CONTRAST:
        return mask

    lab = cv2.cvtColor(rgb, cv2.COLOR_RGB2LAB).astype(np.float32)
    dist_bg = np.linalg.norm(lab - lab_bg, axis=2)
    keep = (mask & (dist_bg > BG_TOL)).astype(np.uint8)

    keep = cv2.morphologyEx(keep, cv2.MORPH_CLOSE, np.ones((9, 9), np.uint8))
    keep = cv2.morphologyEx(keep, cv2.MORPH_OPEN, np.ones((5, 5), np.uint8))
    n, lbs, stats, _ = cv2.connectedComponentsWithStats(keep, 8)
    if n > 1:
        big = 1 + int(np.argmax(stats[1:, 4]))
        keep = (lbs == big).astype(np.uint8)

    cnts, _ = cv2.findContours(keep, cv2.RETR_EXTERNAL, cv2.CHAIN_APPROX_SIMPLE)
    filled = np.zeros_like(keep)
    cv2.drawContours(filled, cnts, -1, 1, -1)

    # 净化过头（把样品当背景剔掉）时回退原掩码，宁可偏大也不要丢失主体
    if int(filled.sum()) < int(mask.sum()) * 0.08:
        return mask
    return filled.astype(bool)


def _color_stats(rgb, mask):
    """统计主体内部色相/明度/饱和度，给出可解释的颜色画像与变色等级。"""
    mask = mask.astype(np.uint8)
    # 先向内腐蚀一圈：掩码边缘常混进背景/两麻之间的阴影，会把暗部占比顶高，
    # 造成“正常天麻被当成变质”。腐蚀后只统计主体内部像素（变质是整颗发黑，不受影响）。
    ys, xs = np.where(mask > 0)
    if len(xs) > 2:
        bw = int(xs.max() - xs.min() + 1)
        bh = int(ys.max() - ys.min() + 1)
        k = max(3, int(min(bw, bh) * 0.08))
        if k % 2 == 0:
            k += 1
        er = cv2.erode(mask, np.ones((k, k), np.uint8), iterations=1)
        if int(er.sum()) >= max(200, int(0.35 * int(mask.sum()))):
            mask = er
    mask = mask.astype(bool)
    if int(mask.sum()) < 50:
        mask = np.ones(mask.shape, bool)
    hsv = cv2.cvtColor(rgb, cv2.COLOR_RGB2HSV).astype(np.float32)
    hue = hsv[..., 0][mask] * 2.0          # OpenCV H 为 0~179，转成 0~360 度
    sat = hsv[..., 1][mask] / 255.0
    val = hsv[..., 2][mask] / 255.0

    mean_h = float(hue.mean())
    mean_s = float(sat.mean())
    mean_v = float(val.mean())
    dark = float((val < DARK_V).mean())                       # 暗部占比
    brown = float(((hue >= 12) & (hue < 42) & (sat > 0.35) & (val < 0.65)).mean())
    pale = float(((val >= 0.62) & (sat <= 0.45)).mean())      # 黄白部占比

    if dark >= SEVERE_DARK_RATIO and mean_v < SEVERE_MEAN_V:
        level = "severe"
        desc = ("整体呈深褐至黑褐色（暗部占 %.0f%%，平均明度 %.2f），"
                "与鲜天麻黄白至淡棕的色泽明显不符，疑为霉变、腐烂或加工变质"
                % (dark * 100, mean_v))
    elif dark >= SLIGHT_DARK_RATIO or mean_v < SLIGHT_MEAN_V:
        level = "slight"
        desc = ("表面黄褐偏深（暗部占 %.0f%%，平均明度 %.2f），存在局部褐变，色泽欠佳"
                % (dark * 100, mean_v))
    else:
        level = "normal"
        desc = ("表面黄白至淡棕（暗部占 %.0f%%，平均明度 %.2f），色泽正常"
                % (dark * 100, mean_v))

    return {
        "mean_h": round(mean_h, 1),
        "mean_s": round(mean_s, 3),
        "mean_v": round(mean_v, 3),
        "v_p10": round(float(np.percentile(val, 10)), 3),
        "dark_ratio": round(dark, 3),
        "brown_ratio": round(brown, 3),
        "pale_ratio": round(pale, 3),
        "level": level,
        "desc": desc,
    }


def _analyze_tuber(pil, rgb, w, h, body_box, body_score, d_boxes, d_scores, d_labels,
                   pest_boxes=None):
    """分析单个天麻：分割、缺陷统计、分级、估重、生成叠加图 ndarray。"""
    body_masks = _sam_masks(pil, [body_box])
    raw_body = body_masks[0] if body_masks else np.zeros((h, w), bool)
    body = _refine_body_mask(rgb, raw_body, body_box) if raw_body.any() else raw_body

    # 缺陷框：只保留落在该主体框内、且明显小于主体的
    body_box_area = max(1, (body_box[2] - body_box[0]) * (body_box[3] - body_box[1]))
    cand = []
    for box, score, label in zip(d_boxes, d_scores, d_labels):
        area = (box[2] - box[0]) * (box[3] - box[1])
        if area > body_box_area * 0.35:
            continue
        cx, cy = (box[0] + box[2]) / 2, (box[1] + box[3]) / 2
        if not (body_box[0] - 6 <= cx <= body_box[2] + 6
                and body_box[1] - 6 <= cy <= body_box[3] + 6):
            continue
        cand.append((box, score, label))
    cand = _nms(cand, iou_thresh=0.5)[:MAX_DEFECTS]

    defect_union = np.zeros((h, w), bool)
    if cand:
        for m in _sam_masks(pil, [c[0] for c in cand]):
            defect_union |= m
    defect_inside = defect_union & body
    body_area = int(body.sum())
    defect_area = int(defect_inside.sum())
    ratio = defect_area / max(body_area, 1)

    n, labels, stats, cents = cv2.connectedComponentsWithStats(
        defect_inside.astype(np.uint8), 8)
    min_area = max(20, int(w * h * 0.0003))
    comps = []
    for lab in range(1, n):
        area = int(stats[lab, 4])
        if area < min_area:
            continue
        bw, bh = int(stats[lab, 2]), int(stats[lab, 3])
        cx, cy = cents[lab]
        comps.append({"area": area, "bw": bw, "bh": bh,
                      "cx": float(cx), "cy": float(cy)})
    comps.sort(key=lambda c: c["area"], reverse=True)
    defects = []
    for idx, c in enumerate(comps[:MAX_DEFECTS], 1):
        defects.append({
            "id": idx,
            "cx": round(c["cx"] / w, 4),
            "cy": round(c["cy"] / h, 4),
            "rx": round(c["bw"] / 2 / w, 4),
            "ry": round(c["bh"] / 2 / h, 4),
            "area_px": c["area"],
            "area_share": round(c["area"] / max(defect_area, 1), 4),
            "reason": "GroundingDINO+SAM 开放词汇检出",
        })

    # 像素估算（未输入实测值时使用）
    area_frac = body_area / max(w * h, 1)
    est_weight = round(area_frac * 100 * WEIGHT_SCALE, 1)
    bw = body_box[2] - body_box[0]
    bh = body_box[3] - body_box[1]
    est_length = round(max(bw, bh) * MM_PER_PX, 1)

    # 病虫害判定：仅当虫蛀/霉变框中心落在该主体内、面积远小于主体、
    # 且不与主体框大幅重合（避免整颗天麻被误标成病虫害）时成立
    pest_hit = False
    body_box_area = max(1, (body_box[2] - body_box[0]) * (body_box[3] - body_box[1]))
    if pest_boxes:
        for pb in pest_boxes:
            pcx, pcy = (pb[0] + pb[2]) / 2, (pb[1] + pb[3]) / 2
            if not (body_box[0] - 6 <= pcx <= body_box[2] + 6
                    and body_box[1] - 6 <= pcy <= body_box[3] + 6):
                continue
            frac = (pb[2] - pb[0]) * (pb[3] - pb[1]) / body_box_area
            if frac < PEST_MIN_FRAC or frac > PEST_MAX_FRAC:
                continue
            if _iou(pb, body_box) >= 0.5:
                continue
            pest_hit = True
            break

    # 颜色画像：在净化后的主体掩码内统计 HSV。
    # 整颗发黑/褐变不是"局部病斑"，GroundingDINO 的病虫害提示词检不到，
    # 必须由颜色统计兜住；这也是"表面黄白色为主"这类错判的根治点。
    color = _color_stats(rgb, body)
    discolor = color["level"] == "severe"

    # 叠加图：主体绿色轮廓 + 缺陷红色填充 + 编号
    overlay = rgb.copy()
    contours, _ = cv2.findContours(body.astype(np.uint8), cv2.RETR_EXTERNAL,
                                   cv2.CHAIN_APPROX_SIMPLE)
    cv2.drawContours(overlay, contours, -1, (60, 200, 120), 2, cv2.LINE_AA)
    if defect_inside.any():
        tint = np.zeros_like(overlay)
        tint[:, :, 0] = 230
        ovf = overlay.astype(np.float32)
        m = defect_inside
        ovf[m] = ovf[m] * 0.35 + tint[m] * 0.65
        overlay = np.clip(ovf, 0, 255).astype(np.uint8)
    for d in defects:
        px, py = int(d["cx"] * w), int(d["cy"] * h)
        cv2.circle(overlay, (px, py), 11, (25, 25, 25), -1, cv2.LINE_AA)
        cv2.putText(overlay, str(d["id"]), (px - 5, py + 5),
                    cv2.FONT_HERSHEY_SIMPLEX, 0.5, (255, 255, 255), 2, cv2.LINE_AA)

    return {
        "defect_ratio": round(float(ratio), 6),
        "defect_percent": round(float(ratio * 100), 2),
        "reference_grade": grade_by_weight(est_weight, pest_hit, discolor),
        "per_kg": per_kg(est_weight),
        "pest": pest_hit,
        "discolor": discolor,
        "color_profile": color["desc"],
        "color_stats": color,
        "grade_rule": grade_rule_text(est_weight, pest_hit, discolor),
        "defect_count": len(defects),
        "defects": defects,
        "body_degraded": False,
        "body_area_px": body_area,
        "body_area_raw_px": int(raw_body.sum()),
        "defect_area_px": defect_area,
        "body_box": [round(float(v), 1) for v in body_box],
        "body_score": round(float(body_score), 4),
        "est_weight": est_weight,
        "est_length": est_length,
        "est_note": "未输入实测值，按主体像素面积经验估算（仅供参考）",
        "image_size": [w, h],
        "overlay": overlay,
    }


def _draw_marks(img, defects, w, h):
    """在图上绘制缺陷红色填充 + 全局编号圆点。defects 的 cx/cy 为 0~1 归一化。"""
    for d in defects:
        cx, cy = int(d["cx"] * w), int(d["cy"] * h)
        gx, gy = int(d.get("gx", d["cx"]) * w), int(d.get("gy", d["cy"]) * h)
        rx = max(6, int(d.get("rx", 0.03) * w))
        ry = max(6, int(d.get("ry", 0.04) * h))
        # 红色半透明区域
        roi = img[max(0, cy - ry):min(h, cy + ry), max(0, cx - rx):min(w, cx + rx)]
        if roi.size:
            blend = (roi.astype(np.float32) * 0.4
                     + np.array([230, 40, 40], np.float32) * 0.6)
            img[max(0, cy - ry):min(h, cy + ry),
                max(0, cx - rx):min(w, cx + rx)] = np.clip(blend, 0, 255).astype(np.uint8)
        # 全局编号圆点（黑色底、白字）
        cv2.circle(img, (gx, gy), 11, (25, 25, 25), -1, cv2.LINE_AA)
        cv2.putText(img, str(d.get("gid", d["id"])), (gx - 6, gy + 5),
                    cv2.FONT_HERSHEY_SIMPLEX, 0.5, (255, 255, 255), 2, cv2.LINE_AA)


def _save_overlays(items, out_dir, prefix, base_rgb=None, w=0, h=0):
    """把每个天麻的叠加图 + 总览图写到 out_dir，返回文件名。

    总览图基于**原图**重新绘制：每个天麻用不同颜色画轮廓+框+编号，
    并把所有天麻的缺陷都用唯一全局编号标出（解决只标出天麻1缺陷的问题）。
    """
    os.makedirs(out_dir, exist_ok=True)
    colors = [(60, 200, 120), (90, 160, 240), (240, 180, 60),
              (200, 100, 220), (240, 120, 120), (80, 210, 200)]

    # 总览：原图为底，逐个天麻画框 + 天麻序号。
    # 缺陷编号不画进 PNG，改由前端 DOM 标记层统一渲染（支持取消/新增交互），
    # 主记录 defects 已合并所有天麻的全局编号缺陷，前端据此在总览图上叠加标记。
    overview = base_rgb.copy() if base_rgb is not None else None
    if overview is not None and w and h:
        for i, it in enumerate(items):
            c = colors[i % len(colors)]
            x1, y1, x2, y2 = [int(v) for v in it["body_box"]]
            cv2.rectangle(overview, (x1, y1), (x2, y2), c, 3, cv2.LINE_AA)
            cv2.putText(overview, str(i + 1), (x1 + 4, y1 + 26),
                        cv2.FONT_HERSHEY_SIMPLEX, 0.9, c, 2, cv2.LINE_AA)

    overview_file = None
    if overview is not None:
        overview_file = prefix + "_overview.png"
        Image.fromarray(overview).save(os.path.join(out_dir, overview_file))

    for i, it in enumerate(items, 1):
        name = "%s_%d_overlay.png" % (prefix, i)
        Image.fromarray(it.pop("overlay")).save(os.path.join(out_dir, name))
        it["overlay_file"] = name
    return overview_file


def segment_multi(image_path, out_dir, prefix=None):
    """检测一张图里的所有天麻，分别分析。返回 items 数组 + 总览图文件名。"""
    _ensure_models()
    pil = Image.open(image_path).convert("RGB")
    w, h = pil.size
    rgb = np.array(pil)

    d_boxes, d_scores, d_labels = _detect(pil, DEFECT_PROMPT, DEFECT_THRESHOLD)
    p_boxes, _, _ = _detect(pil, PEST_PROMPT, PEST_THRESHOLD)
    bodies = _body_boxes(pil, w, h)
    if not bodies:
        raise RuntimeError("未检出天麻主体，可尝试调整 TIANMA_BODY_PROMPT")

    items = []
    gid = 0
    all_defects = []
    for idx, (box, score, label) in enumerate(bodies, 1):
        it = _analyze_tuber(pil, rgb, w, h, box, score, d_boxes, d_scores, d_labels,
                            pest_boxes=p_boxes)
        it["index"] = idx
        # 给每个天麻的缺陷分配全局唯一编号 gid，并记录归一化中心 gx/gy 供叠加图标注
        for d in it["defects"]:
            gid += 1
            d["gid"] = gid
            d["gx"] = d["cx"]
            d["gy"] = d["cy"]
            d["tuber"] = idx
            d["id"] = gid  # 前端标注 ID 使用全局编号
            all_defects.append(dict(d))
        items.append(it)

    prefix = prefix or uuid.uuid4().hex
    overview_file = _save_overlays(items, out_dir, prefix, base_rgb=rgb, w=w, h=h)

    # 标记“不完整个体”：贴图像边缘且明显偏小的框，多是被摄主体后面的背景天麻，
    # 只入镜一角，既测不准重量也没有完整表皮，不能拿来当主记录、更不能据此判病虫害。
    max_area = max([it["body_area_px"] for it in items] or [1])
    for it in items:
        x1, y1, x2, y2 = it["body_box"]
        touch_edge = (x1 <= w * 0.02 or y1 <= h * 0.02
                      or x2 >= w * 0.98 or y2 >= h * 0.98)
        it["partial"] = bool(
            (touch_edge and it["body_area_px"] < 0.5 * max_area)
            or it["body_area_px"] < 0.2 * max_area)

    # 主记录代表：等级最差的天麻（含病虫害优先），但只在完整个体里挑
    pool = [it for it in items if not it.get("partial")] or items
    worst = min(pool, key=lambda x: GRADE_RANK.get(x["reference_grade"], 0))
    return {
        "count": len(items),
        "main_index": worst.get("index"),
        "items": items,
        "overview_file": overview_file,
        "image_size": [w, h],
        "defect_ratio": worst["defect_ratio"],
        "defect_percent": worst["defect_percent"],
        "reference_grade": worst["reference_grade"],
        "per_kg": worst["per_kg"],
        "pest": worst["pest"],
        "discolor": worst["discolor"],
        "color_profile": worst["color_profile"],
        "color_stats": worst["color_stats"],
        "grade_rule": worst["grade_rule"],
        "defect_count": len(all_defects),
        # 多天麻：主记录携带全部缺陷（全局编号），单天麻退化为自身缺陷
        "defects": all_defects if len(items) > 1 else worst["defects"],
        "body_degraded": worst["body_degraded"],
        "body_area_px": worst["body_area_px"],
        "defect_area_px": worst["defect_area_px"],
        "body_box": worst["body_box"],
        "body_score": worst["body_score"],
        "est_weight": worst["est_weight"],
        "est_length": worst["est_length"],
    }


def segment(image_path):
    """兼容旧接口：返回单个天麻（面积最大者）结果，含 overlay ndarray。"""
    _ensure_models()
    pil = Image.open(image_path).convert("RGB")
    w, h = pil.size
    rgb = np.array(pil)
    bodies = _body_boxes(pil, w, h)
    if not bodies:
        raise RuntimeError("未检出天麻主体")
    box, score, label = bodies[0]
    d_boxes, d_scores, d_labels = _detect(pil, DEFECT_PROMPT, DEFECT_THRESHOLD)
    return _analyze_tuber(pil, rgb, w, h, box, score, d_boxes, d_scores, d_labels)


def segment_to_file(image_path, out_png):
    res = segment(image_path)
    overlay = res.pop("overlay")
    os.makedirs(os.path.dirname(out_png), exist_ok=True)
    Image.fromarray(overlay).save(out_png)
    return res
