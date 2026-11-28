# -*- coding: utf-8 -*-
"""
download_qwen.py —— 从 hf-mirror 下载 Qwen2.5-VL-3B-Instruct 权重到项目目录

保存到 models/qwen2.5-vl-3b/，qwen_explain.py 检测到权重后自动启用真实大模型解释。
用 hf_hub_download 逐个文件下载，规避 snapshot_download 在 Windows 上的临时文件删除拦截。

用法：python download_qwen.py
"""
import os
import sys
import time

os.environ.setdefault("HF_ENDPOINT", "https://hf-mirror.com")

from huggingface_hub import hf_hub_download

REPO = "Qwen/Qwen2.5-VL-3B-Instruct"
HERE = os.path.dirname(os.path.abspath(__file__))
PROJECT = os.path.dirname(HERE)
TARGET = os.path.join(PROJECT, "models", "qwen2.5-vl-3b")

FILES = [
    "config.json",
    "generation_config.json",
    "preprocessor_config.json",
    "chat_template.json",
    "tokenizer_config.json",
    "tokenizer.json",
    "vocab.json",
    "merges.txt",
    "model.safetensors.index.json",
    "model-00001-of-00002.safetensors",
    "model-00002-of-00002.safetensors",
]


def main():
    os.makedirs(TARGET, exist_ok=True)
    for fn in FILES:
        dst = os.path.join(TARGET, fn)
        if os.path.exists(dst) and os.path.getsize(dst) > 0:
            print("[SKIP] %s (%.1f MB)" % (fn, os.path.getsize(dst) / 1e6), flush=True)
            continue
        print("[DOWNLOAD] %s ..." % fn, flush=True)
        t0 = time.time()
        try:
            p = hf_hub_download(repo_id=REPO, filename=fn, local_dir=TARGET,
                                local_dir_use_symlinks=False)
            print("[OK] %s %.1f MB in %.1fs" % (
                fn, os.path.getsize(p) / 1e6, time.time() - t0), flush=True)
        except Exception as e:
            print("[FAIL] %s : %s" % (fn, e), flush=True)
            return 1
    print("\n[ALL DONE] 权重目录:", TARGET, flush=True)
    return 0


if __name__ == "__main__":
    sys.exit(main())
