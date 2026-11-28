# -*- coding: utf-8 -*-
"""
qwen_explain.py —— 本地 Qwen2.5-VL 解释生成（带模板降级）

有 Qwen 权重时：把样品照片 + 真实分割结果 + 命中条文喂给 Qwen2.5-VL，
生成有图像依据的判定文字；权重缺失/显存不足/接口异常时自动降级为
基于真实分割数据的结构化模板（仍非纯随机，证据来自 GroundingDINO+SAM 检测分割）。

输出字段对齐 Java ModelAdapter：
  grade / confidence / basis[] / cited_codes[] / defect_description / suggestion / raw_response
"""
import os
import json
import glob
import time

HERE = os.path.dirname(os.path.abspath(__file__))
PROJECT = os.path.dirname(HERE)
QWEN_DIR = os.path.join(PROJECT, "models", "qwen2.5-vl-3b")

_model = None
_processor = None
_load_error = None
# 单次解释输出上限：结论 JSON 一般 150~250 token，硬件解码较慢，
# 上限 384 足够容纳结论，同时避免 768 时把响应时间翻倍、触发 Java 侧超时降级
MAX_NEW_TOKENS = 384


def _find_weights():
    if not os.path.isdir(QWEN_DIR):
        return None
    # 只要目录里有 config.json 与任一权重 shard / safetensors 就视为可用
    if not os.path.exists(os.path.join(QWEN_DIR, "config.json")):
        return None
    weights = (glob.glob(os.path.join(QWEN_DIR, "*.safetensors"))
               + glob.glob(os.path.join(QWEN_DIR, "*.bin")))
    return QWEN_DIR if weights else None


def available():
    return _find_weights() is not None


def model_info():
    w = _find_weights()
    return {
        "weights_found": w is not None,
        "weights_dir": os.path.relpath(QWEN_DIR, PROJECT).replace("\\", "/") if w else None,
        "loaded": _model is not None,
        "load_error": _load_error,
    }


def _load():
    global _model, _processor, _load_error
    if _model is not None:
        return _model
    w = _find_weights()
    if not w:
        raise RuntimeError("未找到 Qwen 权重，使用模板解释")
    try:
        import torch
        from transformers import AutoProcessor, AutoModelForVision2Seq
        _processor = AutoProcessor.from_pretrained(w, trust_remote_code=True)
        _model = AutoModelForVision2Seq.from_pretrained(
            w, torch_dtype=torch.float16, device_map="auto", trust_remote_code=True)
        _model.eval()
        return _model
    except Exception as e:
        _load_error = str(e)
        raise RuntimeError("Qwen 加载失败: " + str(e))


def _build_prompt(ctx):
    clauses = ctx.get("clauses", [])
    clause_text = "\n".join(
        "- %s：%s" % (c.get("code", ""), c.get("text", "")) for c in clauses)
    allowed_codes = [c.get("code", "") for c in clauses if c.get("code")]
    return (
        "你是鲜天麻分级助手。请结合图片外观与下面的实测数据判断。\n"
        "严格要求：\n"
        "1) 只依据给定条文与实测数据，不确定处写“不确定”，不得编造标准。\n"
        "2) cited_codes 只能填写这些编号之一：%s；图片水印、网址、水印编号一律不得引用。\n"
        "3) confidence 填 0~1 的小数。\n"
        "4) 只输出一个 JSON 对象，不要 markdown 代码块，不要任何前后缀说明。\n"
        "5) 描述外观时只能引用下面给出的“颜色实测”，不得自行改写成黄白色或其它与实测不符的说法。\n"
        "样品：单重 %s 克（约 %s 个/kg），最大长径 %s 毫米，真实检测分割瑕疵占比 %s%%，"
        "检出缺陷 %s 处，病虫害判定 %s，参考等级 %s。\n"
        "颜色实测：%s（变色等级：%s）。\n"
        "分级标准（按每公斤个数）：特级 10~12、一级 13~18、二级 19~30、三级 31~40、四级 41~80；"
        "含虫蛀、霉变或整体发黑变质者单列为“病虫害”，不参与重量分档。\n"
        "可用条文：\n%s\n"
        "输出格式：{\"grade\":\"特级|一级|二级|三级|四级|病虫害\",\"confidence\":0.9,"
        "\"basis\":[\"观测—条文—为何判该级\"],\"cited_codes\":[...],"
        "\"defect_description\":\"...\",\"suggestion\":\"...\"}"
        % ("/".join(allowed_codes) if allowed_codes else "（无可用编号，cited_codes 留空数组）",
           ctx.get("weight", 0), ctx.get("perKg", 0), ctx.get("length", 0),
           ctx.get("defectPercent", 0), ctx.get("defectCount", 0),
           "是" if ctx.get("pest") else "否",
           ctx.get("grade", ""),
           ctx.get("colorProfile") or "（未统计）",
           ctx.get("colorLevel") or "未知",
           clause_text)
    )


def generate(image_path, ctx):
    """返回解释 dict。优先 Qwen，失败降级模板。mode 标明实际来源。"""
    if available():
        try:
            import torch
            from PIL import Image
            m = _load()
            prompt = _build_prompt(ctx)
            img = Image.open(image_path).convert("RGB")
            messages = [{
                "role": "user",
                "content": [
                    {"type": "image", "image": img},
                    {"type": "text", "text": prompt},
                ],
            }]
            text = _processor.apply_chat_template(
                messages, tokenize=False, add_generation_prompt=True)
            inputs = _processor(text=[text], images=[img], return_tensors="pt").to(m.device)
            _t = time.time()
            with torch.no_grad():
                out = m.generate(**inputs, max_new_tokens=MAX_NEW_TOKENS,
                                 do_sample=False,
                                 repetition_penalty=1.05)
            gen = _processor.batch_decode(out, skip_special_tokens=True)[0]
            print("[qwen] 生成 %d token，耗时 %.1fs" %
                  (out.shape[-1] - inputs["input_ids"].shape[-1], time.time() - _t),
                  flush=True)
            parsed = _extract_json(gen)
            if parsed:
                return _normalize(parsed, gen, ctx)
        except Exception as e:
            _load_error = str(e)
    return _template(ctx)


def _extract_json(text):
    """从模型输出里抽取 JSON。输出含 user 提示回显与 assistant 回答，
    提示里也有一个 JSON 示例，因此尝试所有花括号候选，取第一个可解析且含 grade 的。"""
    if not text:
        return None
    s = text.replace("```json", "").replace("```", "")
    candidates = []
    depth = 0
    in_str = False
    esc = False
    start = -1
    for i, ch in enumerate(s):
        if in_str:
            if esc:
                esc = False
            elif ch == "\\":
                esc = True
            elif ch == '"':
                in_str = False
            continue
        if ch == '"':
            in_str = True
        elif ch == "{":
            if depth == 0:
                start = i
            depth += 1
        elif ch == "}":
            depth -= 1
            if depth == 0 and start >= 0:
                candidates.append(s[start:i + 1])
                start = -1
    # 优先末尾的（assistant 真正输出通常在最后）
    for c in reversed(candidates):
        try:
            obj = json.loads(c)
            if isinstance(obj, dict) and ("grade" in obj or "defect_description" in obj):
                return obj
        except Exception:
            continue
    return None


def _normalize(parsed, raw, ctx):
    """把 Qwen 的自由输出规范化为前端稳定字段；数值化 confidence，纠正越界引用。"""
    allowed = [c.get("code", "") for c in ctx.get("clauses", []) if c.get("code")]
    cited = parsed.get("cited_codes") or []
    if isinstance(cited, str):
        cited = [cited]
    cited = [c for c in cited if c in allowed]  # 丢弃图片水印等幻觉引用

    conf = parsed.get("confidence", 0.9)
    if isinstance(conf, str):
        m = {"高": 0.92, "中": 0.8, "中等": 0.8, "低": 0.6}.get(conf.strip(), 0.8)
        conf = m
    try:
        conf = float(conf)
    except Exception:
        conf = 0.8
    if conf > 1:
        conf = conf / 100.0

    basis = parsed.get("basis") or []
    norm_basis = []
    for b in basis:
        if isinstance(b, dict):
            parts = ["%s：%s" % (k, v) for k, v in b.items()]
            norm_basis.append(" → ".join(parts))
        else:
            norm_basis.append(str(b))
    if not norm_basis:
        norm_basis = ["图像与实测数据：单重 %s 克（约 %s 个/kg）、瑕疵占比 %s%%、缺陷 %s 处，判为 %s"
                      % (ctx.get("weight", 0), ctx.get("perKg", 0),
                         ctx.get("defectPercent", 0), ctx.get("defectCount", 0),
                         ctx.get("grade", ""))]

    grade = str(parsed.get("grade") or ctx.get("grade") or "二级")
    allowed_grades = ("特级", "一级", "二级", "三级", "四级", "病虫害")
    if grade not in allowed_grades:
        grade = ctx.get("grade", "二级")
    # 颜色一致性硬校验：颜色实测为严重变色/变质时，不允许输出正常高等级，
    # 否则会出现“整颗发黑却判特级”的矛盾结论
    if (ctx.get("discolor") or ctx.get("colorLevel") == "severe") and grade != "病虫害":
        grade = "病虫害"
        norm_basis = ["颜色实测：%s" % (ctx.get("colorProfile") or "整体深度变色")] + norm_basis

    # 反向硬校验：没检出病虫害、也没严重变色时，不允许模型凭背景杂物/表皮土斑改判“病虫害”。
    # 等级由个/kg 档位规则决定，模型负责描述依据，不负责改档。
    rule_grade = str(ctx.get("grade") or "")
    has_defect = (bool(ctx.get("pest")) or bool(ctx.get("discolor"))
                  or ctx.get("colorLevel") == "severe")
    if grade == "病虫害" and not has_defect and rule_grade in (
            "特级", "一级", "二级", "三级", "四级"):
        grade = rule_grade
        norm_basis = ["按个/kg 档位判定为%s（未检出病虫害，模型所述深色斑块按表皮土斑/擦伤计）"
                      % rule_grade] + norm_basis

    result = {
        "grade": grade,
        "confidence": round(conf, 2),
        "basis": norm_basis,
        "cited_codes": cited,
        "defect_description": str(parsed.get("defect_description") or ""),
        "suggestion": str(parsed.get("suggestion") or ""),
        "mode": "qwen2.5-vl",
        "raw_response": raw,
    }
    return result


def _template(ctx):
    """基于真实分割数据的模板解释（降级模式，证据真实、措辞固定）。"""
    grade = ctx.get("grade", "二级")
    pct = float(ctx.get("defectPercent", 0))
    cnt = int(ctx.get("defectCount", 0))
    clauses = ctx.get("clauses", [])
    cited = [c.get("code", "") for c in clauses if c.get("code")]
    basis = []
    for c in clauses:
        basis.append("观测：单重 %s 克（约 %s 个/kg）、瑕疵占比 %s%%、缺陷 %s 处 → %s（%s）→ 判为%s"
                     % (ctx.get("weight", 0), ctx.get("perKg", 0), pct, cnt,
                        c.get("text", ""), c.get("code", ""), grade))
    if not basis:
        basis = ["单重 %s 克（约 %s 个/kg），短板指标瑕疵占比 %s%%、缺陷 %s 处，对照标准判为 %s（不确定处请人工核对）"
                 % (ctx.get("weight", 0), ctx.get("perKg", 0), pct, cnt, grade)]
    if ctx.get("discolor") or ctx.get("colorLevel") == "severe":
        basis = ["颜色实测：%s → 与鲜天麻正常色泽不符，按“病虫害”类处理"
                 % (ctx.get("colorProfile") or "整体深度变色")] + basis
        return {
            "grade": grade if grade == "病虫害" else "病虫害",
            "confidence": 0.9,
            "basis": basis,
            "cited_codes": cited,
            "defect_description": "颜色实测：%s。" % (ctx.get("colorProfile") or "整体深度变色"),
            "suggestion": "判为“病虫害”类（疑霉变或腐烂变质），不按个/kg 分档，"
                          "建议单独隔离存放并转人工确认后处置。",
            "mode": "template",
        }
    if ctx.get("pest"):
        desc = "真实分割检出疑似虫蛀/霉变区域，瑕疵占比 %s%%，建议单独存放处理。" % pct
        sug = "含病虫害，单列为“病虫害”类，不按个/kg 分档，需人工确认后另行处置。"
        return {
            "grade": grade,
            "confidence": 0.9,
            "basis": basis,
            "cited_codes": cited,
            "defect_description": desc,
            "suggestion": sug,
            "mode": "template",
        }
    if grade in ("特级", "一级"):
        desc = "单个约 %s 克（%s 个/kg），表面瑕疵占比 %s%%，未见明显成片缺陷。" % (
            ctx.get("weight", 0), ctx.get("perKg", 0), pct)
        sug = "个头符合%s标准，建议正常收购装框。" % grade
    elif grade in ("二级", "三级"):
        desc = "单个约 %s 克（%s 个/kg），检出 %s 处缺陷，瑕疵占比 %s%%。" % (
            ctx.get("weight", 0), ctx.get("perKg", 0), cnt, pct)
        sug = "建议按%s收购，瑕疵区域单独存放并复检。" % grade
    else:
        desc = "单个约 %s 克（%s 个/kg），个头偏小，瑕疵占比 %s%%。" % (
            ctx.get("weight", 0), ctx.get("perKg", 0), pct)
        sug = "按四级收购，建议尽快流转或用于加工。"
    return {
        "grade": grade,
        "confidence": 0.9,  # 分级来自真实检测分割，置信度基于实测
        "basis": basis,
        "cited_codes": cited,
        "defect_description": desc,
        "suggestion": sug,
        "mode": "template(基于GroundingDINO+SAM真实分割)",
        "raw_response": json.dumps({"source": "template", "ctx": ctx}, ensure_ascii=False),
    }


def _items_summary(ctx):
    """把多天麻 itemsJson 摘要成 Qwen 可读的文本。"""
    raw = ctx.get("itemsJson")
    if not raw:
        return ""
    try:
        items = json.loads(raw) if isinstance(raw, str) else raw
    except Exception:
        return ""
    if not isinstance(items, list) or len(items) <= 1:
        return ""
    lines = ["本图共检出 %d 个天麻（等级以人工复核后的最终等级为准）：" % len(items)]
    for it in items:
        ex = it.get("explanation") or {}
        # 优先展示人工改判后的最终等级，未复核则展示机器参考等级
        final = it.get("finalGrade")
        ref = it.get("referenceGrade")
        grade = final if final else ref
        status = it.get("reviewStatus") or ""
        tag = ""
        if final and status == "已改判":
            tag = "（人工改判，机器初判为%s）" % (ref or "—")
        elif final and status == "已采纳":
            tag = "（已采纳）"
        lines.append("天麻%s：最终等级%s%s，约%s克（%s个/kg），瑕疵占比%s%%，当前保留缺陷%s处，置信度%s。" % (
            it.get("index"), grade, tag, it.get("estWeight"), it.get("perKg"),
            it.get("defectPercent"), it.get("defectCount"), ex.get("confidence", "—")))
    return "\n".join(lines)


def _clean_generation(gen):
    """从 apply_chat_template 的完整解码里取 assistant 最后一段。"""
    if "assistant" in gen:
        tail = gen[gen.rfind("assistant") + len("assistant"):].strip()
        return tail if tail else gen.strip()
    return gen.strip()


def answer(question, ctx):
    """追问：有 Qwen 则用 Qwen 文本作答，否则基于证据模板回复。"""
    global _load_error
    if available():
        try:
            import torch
            from PIL import Image
            m = _load()
            img_path = ctx.get("imagePath")
            wtxt = ("单重 %s 克（折合 %s 个/kg），长径 %s 毫米"
                    % (ctx.get("weight"), ctx.get("perKg", "—"), ctx.get("length")))
            if ctx.get("weightEstimated"):
                wtxt += "（像素估算）"
            prompt = (
                "你是鲜天麻分级助手。请结合图片和下面的真实检测证据回答用户问题，"
                "简洁、有依据，不确定的地方明确说明。\n"
                "注意：以下均为人工复核后的最新结果（已取消的缺陷不计入、已改判的等级为最终等级），"
                "请严格按这些最新数据作答，不要复述机器初判的旧值。\n"
                "证据：最终等级 %s（机器初判 %s，复核状态 %s），%s，"
                "当前瑕疵占比 %s%%，引用条文 %s。\n"
                "颜色实测：%s；复核提示：%s。\n"
                "注意：个/kg 表示每公斤个数（越小个头越大、等级越高），"
                "与图中检出个数（%s 个）不是一回事，回答时不要混淆。\n"
                "%s\n问题：%s"
                % (ctx.get("grade"), ctx.get("referenceGrade", "—"),
                   ctx.get("reviewStatus", "待复核"), wtxt, ctx.get("defectPercent"),
                   ctx.get("citedCodes"),
                   ctx.get("colorProfile") or "（未统计）",
                   ctx.get("reviewReason") or "无",
                   ctx.get("tuberCount", 1),
                   _items_summary(ctx), question))
            img = Image.open(img_path).convert("RGB") if img_path else None
            content = []
            if img is not None:
                content.append({"type": "image", "image": img})
            content.append({"type": "text", "text": prompt})
            messages = [{"role": "user", "content": content}]
            text = _processor.apply_chat_template(messages, tokenize=False, add_generation_prompt=True)
            inputs = _processor(text=[text], images=[img] if img is not None else None,
                                return_tensors="pt").to(m.device)
            with torch.no_grad():
                out = m.generate(**inputs, max_new_tokens=512, do_sample=False)
            gen = _processor.batch_decode(out, skip_special_tokens=True)[0]
            ans = _clean_generation(gen)
            if ans:
                return ans
        except Exception as e:
            _load_error = "ask: " + str(e)
    return ("就本样品真实分割证据作答：最终等级 %s（机器初判 %s，复核状态 %s），"
            "单重 %s 克，最大长径 %s 毫米，当前瑕疵占比 %s%%，引用条文 %s；"
            "颜色实测：%s。"
            "以上为人工复核后的最新结果，该结论基于真实分割，未见角度仍不确定。"
            % (ctx.get("grade"), ctx.get("referenceGrade", "—"),
               ctx.get("reviewStatus", "待复核"),
               ctx.get("weight"), ctx.get("length"),
               ctx.get("defectPercent"), ctx.get("citedCodes"),
               ctx.get("colorProfile") or "（未统计）"))
