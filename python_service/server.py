# -*- coding: utf-8 -*-
"""
server.py —— 真实模型推理 HTTP 服务

检测/分割引擎：GroundingDINO (开放词汇检测) + SAM (像素级掩码) —— 零天麻标注/零微调
解释引擎：本地 Qwen2.5-VL（有权重时）或基于真实分割数据的结构化模板（降级）

端点：
  GET  /health              健康检查 + 各模型加载状态
  POST /segment             检测+分割，返回结构化结果 + 叠加图路径
  POST /explain             解释生成
  POST /ask                 追问问答
  POST /analyze             一站式：分割 + 解释（Java 主用）

启动：
  python server.py --host 127.0.0.1 --port 8000
"""
import os
import sys
import time
import argparse
from datetime import datetime

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
PROJECT = os.path.dirname(HERE)

from fastapi import FastAPI, HTTPException
from fastapi.responses import JSONResponse
import uvicorn

import grounding_sam_infer as engine
import qwen_explain

app = FastAPI(title="鲜天麻真实模型推理服务", version="2.0")


@app.get("/health")
def health():
    return {
        "ok": True,
        "time": datetime.now().isoformat(timespec="seconds"),
        "engine": engine.model_info(),
        "qwen": qwen_explain.model_info(),
        "unet_legacy": "已弃用（权重为香蕉数据，保留文件仅作对照）",
    }


@app.post("/segment")
def segment(payload: dict):
    image_path = payload.get("image_path")
    overlay_out = payload.get("overlay_out")
    if not image_path or not os.path.isfile(image_path):
        raise HTTPException(400, "image_path 不存在: %s" % image_path)
    try:
        if overlay_out:
            res = engine.segment_to_file(image_path, overlay_out)
            res["overlay_path"] = overlay_out
        else:
            res = engine.segment(image_path)
            res.pop("overlay", None)
        return JSONResponse(res)
    except Exception as e:
        raise HTTPException(500, "检测分割失败: %s" % e)


@app.post("/explain")
def explain(payload: dict):
    image_path = payload.get("image_path")
    ctx = payload.get("ctx", {})
    if not image_path or not os.path.isfile(image_path):
        raise HTTPException(400, "image_path 不存在")
    try:
        return JSONResponse(qwen_explain.generate(image_path, ctx))
    except Exception as e:
        raise HTTPException(500, "解释生成失败: %s" % e)


@app.post("/ask")
def ask(payload: dict):
    question = payload.get("question", "")
    ctx = payload.get("ctx", {})
    try:
        return JSONResponse({"answer": qwen_explain.answer(question, ctx)})
    except Exception as e:
        raise HTTPException(500, "问答失败: %s" % e)


@app.post("/analyze")
def analyze(payload: dict):
    """一站式：真实检测分割（支持多天麻）+ 解释。Java 侧主调用。"""
    image_path = payload.get("image_path")
    overlay_dir = payload.get("overlay_dir")
    prefix = payload.get("prefix")
    overlay_out = payload.get("overlay_out")  # 兼容旧参数（单图）
    ctx = payload.get("ctx", {})
    if not image_path or not os.path.isfile(image_path):
        raise HTTPException(400, "image_path 不存在: %s" % image_path)
    try:
        t0 = time.time()
        if overlay_dir:
            seg = engine.segment_multi(image_path, overlay_dir, prefix=prefix)
        elif overlay_out:
            seg = engine.segment_to_file(image_path, overlay_out)
            seg["overlay_file"] = os.path.basename(overlay_out)
            seg["count"] = 1
            seg["items"] = [dict(seg)]
            seg["overview_file"] = seg["overlay_file"]
        else:
            seg = engine.segment(image_path)
            seg.pop("overlay", None)
            seg["count"] = 1
            seg["items"] = [dict(seg)]

        # 实测单重优先：用户输入了单重则按实测重判每一项，否则沿用量价估算值
        try:
            w_real = float(ctx.get("weight") or 0)
        except (TypeError, ValueError):
            w_real = 0.0
        items = seg.get("items", [])
        # 主记录只在“完整个体”里挑：背景里只入镜一角的天麻（partial）测不准，
        # 不能让它替整批样品定级，更不能据它的病斑把整批判成病虫害
        pool = [it for it in items if not it.get("partial")] or items
        if w_real > 0:
            for it in items:
                pest = bool(it.get("pest"))
                discolor = bool(it.get("discolor"))
                it["per_kg"] = engine.per_kg(w_real)
                it["grade_rule"] = engine.grade_rule_text(w_real, pest, discolor)
                it["reference_grade"] = engine.grade_by_weight(w_real, pest, discolor)
        if pool:
            worst = min(pool, key=lambda x: engine.GRADE_RANK.get(x["reference_grade"], 0))
            seg["reference_grade"] = worst["reference_grade"]
            seg["per_kg"] = worst.get("per_kg", 0)
            seg["pest"] = worst.get("pest", False)
            seg["discolor"] = worst.get("discolor", False)
            seg["color_profile"] = worst.get("color_profile", "")
            seg["color_stats"] = worst.get("color_stats") or {}
            seg["grade_rule"] = worst.get("grade_rule", "")
            seg["defect_ratio"] = worst.get("defect_ratio", 0)
            seg["defect_percent"] = worst.get("defect_percent", 0)
            seg["main_index"] = worst.get("index")

        # 解释：Qwen 单次生成约 20~50 秒，为免层层叠加超时，按“最省调用”生成：
        #   单颗 → 只调用一次，主解释与明细共用同一份
        #   多颗 → 只给等级最差的 MAX_QWEN 颗调用 Qwen，其余用结构化模板，
        #          主解释直接复用最差那颗（主记录本身就取最差等级）
        def _ctx_for(it, est_weight=0):
            ic = dict(ctx)
            ic["grade"] = it["reference_grade"]
            ic["defectPercent"] = it["defect_percent"]
            ic["defectCount"] = it["defect_count"]
            ic["perKg"] = it.get("per_kg", 0)
            ic["pest"] = it.get("pest", False)
            ic["discolor"] = it.get("discolor", False)
            ic["colorProfile"] = it.get("color_profile", "")
            ic["colorLevel"] = (it.get("color_stats") or {}).get("level", "")
            ic["gradeRule"] = it.get("grade_rule", "")
            ic["weight"] = (ctx.get("weight") or it.get("est_weight") or est_weight or 0)
            ic["length"] = (ctx.get("length") or it.get("est_length") or 0)
            return ic

        def _pack(ie, fallback_grade):
            return {
                "grade": ie.get("grade", fallback_grade),
                "confidence": ie.get("confidence", 0.9),
                "basis": ie.get("basis", []),
                "defect_description": ie.get("defect_description", ""),
                "suggestion": ie.get("suggestion", ""),
                "mode": ie.get("mode"),
            }

        MAX_QWEN = 3
        t_exp = time.time()
        items = seg.get("items", [])
        if len(items) <= 1:
            ectx = _ctx_for(seg, seg.get("est_weight") or 0)
            exp = qwen_explain.generate(image_path, ectx)
            if items:
                items[0]["explanation"] = _pack(exp, items[0]["reference_grade"])
        else:
            pool_ids = set(id(it) for it in pool)
            order = sorted(
                range(len(items)),
                key=lambda i: (0 if id(items[i]) in pool_ids else 1,
                               engine.GRADE_RANK.get(items[i]["reference_grade"], 0)))
            for pos, i in enumerate(order):
                it = items[i]
                ic = _ctx_for(it)
                ie = (qwen_explain.generate(image_path, ic)
                      if pos < MAX_QWEN else qwen_explain._template(ic))
                it["explanation"] = _pack(ie, it["reference_grade"])
            # 主解释取“完整个体里最差的那颗”，与 seg 主记录保持同源
            exp = dict(items[order[0]]["explanation"])
        print("[analyze] 分割 %.1fs，解释 %.1fs（天麻 %d 颗，Qwen 调用 %d 次）"
              % (t_exp - t0, time.time() - t_exp, len(items), min(len(items), MAX_QWEN)),
              flush=True)

        return JSONResponse({
            "segment": seg,
            "explanation": exp,
            "engine": {
                "detection": "GroundingDINO(grounding-dino-tiny)",
                "segmentation": "SAM(sam-vit-base)",
                "explain_mode": exp.get("mode"),
                "multi_tuber": seg.get("count", 1) > 1,
                "note": "开放词汇零训练检测；旧 U-Net 因训练数据为香蕉已弃用",
            },
        })
    except Exception as e:
        raise HTTPException(500, "分析失败: %s" % e)


if __name__ == "__main__":
    ap = argparse.ArgumentParser()
    ap.add_argument("--host", default="127.0.0.1")
    ap.add_argument("--port", type=int, default=8000)
    args = ap.parse_args()
    try:
        engine.load_model()
        print("[OK] GroundingDINO + SAM 已加载:", engine.model_info(), flush=True)
    except Exception as e:
        print("[WARN] 检测分割模型加载失败:", e, flush=True)
    # 预加载 Qwen：否则第一个 /analyze 要额外等 20 秒装载权重，容易被 Java 侧判成超时降级
    try:
        qwen_explain._load()
        print("[OK] Qwen2.5-VL 已预加载", flush=True)
    except Exception as e:
        print("[WARN] Qwen 预加载失败（首请求时会再试）:", e, flush=True)
    print("[INFO] Qwen 状态:", qwen_explain.model_info(), flush=True)
    uvicorn.run(app, host=args.host, port=args.port, log_level="info")
