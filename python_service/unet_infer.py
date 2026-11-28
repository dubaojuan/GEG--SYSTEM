# -*- coding: utf-8 -*-
"""
unet_infer.py —— 真实天麻瑕疵分割推理（复用 unet_tianma 训练成果）

加载 unet_tianma_best.pth，对输入图片做与训练完全一致的
CLAHE(L 通道) + Resize(256) + Normalize 预处理，输出：
  - 瑕疵二值掩码（原图尺寸）
  - 瑕疵占比 R（瑕疵像素 / 本体区域像素）
  - 缺陷连通域列表（编号、归一化中心/半径、面积占比）
  - 参考等级（按 R 分档，对齐 svm_grading.py 的 quartiles）

本体区域：优先用颜色启发式估计天麻主体（偏黄褐、非白背景），
若无本体掩码标注文件，则退化为整图，并在结果中标注该不确定性。
"""
import os
import sys
import cv2
import numpy as np
import torch
from PIL import Image

HERE = os.path.dirname(os.path.abspath(__file__))
PROJECT = os.path.dirname(HERE)
sys.path.insert(0, os.path.join(PROJECT, "models", "unet"))
from model import UNet  # noqa: E402

WEIGHT_PATH = os.path.join(PROJECT, "models", "unet", "unet_tianma_best.pth")
IMG_SIZE = 256
# 与 svm_grading.py 的 R 四分位阈值一致（由 476 张训练样本统计得到）
R_Q1, R_Q2, R_Q3 = 0.00000, 0.00023, 0.01197

# 与 torchvision transform 等价的纯 cv2/numpy 实现（避免依赖 torchvision）
_MEAN = np.array([0.485, 0.456, 0.406], dtype=np.float32)
_STD = np.array([0.229, 0.224, 0.225], dtype=np.float32)


def _to_tensor(pil_rgb):
    arr = np.array(pil_rgb.resize((IMG_SIZE, IMG_SIZE))).astype(np.float32) / 255.0
    arr = (arr - _MEAN) / _STD
    return torch.from_numpy(arr.transpose(2, 0, 1).copy()).unsqueeze(0)


_model = None
_device = None


def _get_device():
    return torch.device("cuda" if torch.cuda.is_available() else "cpu")


def load_model():
    global _model, _device
    if _model is not None:
        return _model
    _device = _get_device()
    model = UNet(in_channels=3, out_channels=2).to(_device)
    if not os.path.exists(WEIGHT_PATH):
        raise RuntimeError("找不到 U-Net 权重: " + WEIGHT_PATH)
    state = torch.load(WEIGHT_PATH, map_location=_device, weights_only=True)
    model.load_state_dict(state)
    model.eval()
    _model = model
    return _model


def model_info():
    return {
        "loaded": _model is not None,
        "device": str(_device) if _device else str(_get_device()),
        "cuda_available": torch.cuda.is_available(),
        "weight": os.path.relpath(WEIGHT_PATH, PROJECT).replace("\\", "/"),
    }


def _clahe_rgb(pil_rgb):
    img_cv = np.array(pil_rgb)
    lab = cv2.cvtColor(img_cv, cv2.COLOR_RGB2LAB)
    l, a, b = cv2.split(lab)
    l = cv2.createCLAHE(clipLimit=2.0, tileGridSize=(8, 8)).apply(l)
    return Image.fromarray(cv2.cvtColor(cv2.merge((l, a, b)), cv2.COLOR_LAB2RGB))


def _estimate_body_mask(rgb_np):
    """启发式估计天麻主体区域：Lab 中偏黄褐(a/b 偏高)、非纯白背景。

    返回 bool 掩码。若估计面积过小(<1%)或过大(>95%)，退化为整图。
    """
    lab = cv2.cvtColor(rgb_np, cv2.COLOR_RGB2LAB)
    l, a, b = cv2.split(lab)
    # 天麻块茎：黄褐色 -> a 略高(偏红)、b 高(偏黄)、亮度中等
    body = ((b > 128) & (a > 125) & (l < 235)).astype(np.uint8)
    # 形态学清理：闭运算填小孔，开运算去噪
    k = cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (9, 9))
    body = cv2.morphologyEx(body, cv2.MORPH_CLOSE, k)
    body = cv2.morphologyEx(body, cv2.MORPH_OPEN, k)
    # 保留最大连通域（主体）
    n, labels, stats, _ = cv2.connectedComponentsWithStats(body, 8)
    if n > 1:
        largest = 1 + np.argmax(stats[1:, cv2.CC_STAT_AREA])
        body = (labels == largest).astype(np.uint8)
    frac = float(body.sum()) / body.size
    if frac < 0.01 or frac > 0.95:
        return np.ones_like(body, dtype=bool), True  # 退化为整图
    return body.astype(bool), False


def grade_from_ratio(r):
    if r <= R_Q1:
        return "一级"
    if r <= R_Q2:
        return "二级"
    if r <= R_Q3:
        return "三级"
    return "等外"


def segment(image_path):
    """对一张图片做真实分割，返回结构化结果。"""
    model = load_model()
    pil = Image.open(image_path).convert("RGB")
    orig_w, orig_h = pil.size
    enhanced = _clahe_rgb(pil)
    tensor = _to_tensor(enhanced).to(_device)

    with torch.no_grad():
        out = model(tensor)
        pred = torch.argmax(out, dim=1).squeeze(0).cpu().numpy().astype(np.uint8)

    # 还原到原图尺寸
    pred_full = cv2.resize(pred, (orig_w, orig_h), interpolation=cv2.INTER_NEAREST)
    defect = (pred_full == 1)

    rgb_np = np.array(pil)
    body, degraded = _estimate_body_mask(rgb_np)
    body_area = int(body.sum())
    defect_inside = defect & body
    defect_area = int(defect_inside.sum())
    ratio = defect_area / max(body_area, 1)

    # 缺陷连通域（只在主体内统计），过滤过小的噪声点
    n, labels, stats, cents = cv2.connectedComponentsWithStats(
        defect_inside.astype(np.uint8), 8)
    min_area = max(12, int(orig_w * orig_h * 0.0002))
    defects = []
    idx = 1
    for lab in range(1, n):
        area = int(stats[lab, cv2.CC_STAT_AREA])
        if area < min_area:
            continue
        x, y, w, h = stats[lab, cv2.CC_STAT_X], stats[lab, cv2.CC_STAT_Y], \
            stats[lab, cv2.CC_STAT_WIDTH], stats[lab, cv2.CC_STAT_HEIGHT]
        cx, cy = cents[lab]
        defects.append({
            "id": idx,
            "cx": round(float(cx) / orig_w, 4),
            "cy": round(float(cy) / orig_h, 4),
            "rx": round(float(w) / 2 / orig_w, 4),
            "ry": round(float(h) / 2 / orig_h, 4),
            "area_px": area,
            "area_share": round(area / max(defect_area, 1), 4),
        })
        idx += 1

    # 生成叠加图：主体半透明绿 + 缺陷半透明红 + 编号
    overlay = rgb_np.copy()
    # 主体区域叠半透明绿（RGB 中 G 通道=1）
    green_mask = body
    ov_f = overlay.astype(np.float32)
    ov_f[green_mask] = ov_f[green_mask] * 0.78 + np.array([0, 255, 0], np.float32) * 0.22
    # 缺陷区域叠半透明红（RGB 中 R 通道=2）
    defect_rgb = np.zeros_like(ov_f)
    defect_rgb[:, :, 0] = 220  # R
    ov_f[defect_inside] = ov_f[defect_inside] * 0.4 + defect_rgb[defect_inside] * 0.6
    overlay = np.clip(ov_f, 0, 255).astype(np.uint8)
    for d in defects:
        px, py = int(d["cx"] * orig_w), int(d["cy"] * orig_h)
        cv2.circle(overlay, (px, py), 11, (30, 30, 30), -1)
        cv2.putText(overlay, str(d["id"]), (px - 5, py + 5),
                    cv2.FONT_HERSHEY_SIMPLEX, 0.5, (255, 255, 255), 2, cv2.LINE_AA)

    return {
        "defect_ratio": round(float(ratio), 6),
        "defect_percent": round(float(ratio * 100), 2),
        "reference_grade": grade_from_ratio(ratio),
        "defect_count": len(defects),
        "defects": defects,
        "body_degraded": degraded,
        "body_area_px": body_area,
        "defect_area_px": defect_area,
        "image_size": [orig_w, orig_h],
        "overlay": overlay,  # numpy BGR? 实际为 RGB，保存时用 PIL
    }


def segment_to_file(image_path, out_png):
    """分割并把叠加图写到 out_png，返回不含 overlay 数组的 JSON 结果。"""
    res = segment(image_path)
    overlay = res.pop("overlay")
    Image.fromarray(overlay).save(out_png)
    return res
