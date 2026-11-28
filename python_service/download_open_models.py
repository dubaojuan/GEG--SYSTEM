# -*- coding: utf-8 -*-
"""
download_open_models.py —— 从 hf-mirror 下载开放词汇检测 + 分割模型到项目目录

模型：
  1. IDEA-Research/grounding-dino-tiny  (~700MB) 文字提示 -> 检测框
  2. facebook/sam-vit-base             (~600MB) 检测框提示 -> 像素级掩码

用法：
  python download_open_models.py
"""
import os
import sys
import time

os.environ.setdefault("HF_ENDPOINT", "https://hf-mirror.com")

from huggingface_hub import snapshot_download

HERE = os.path.dirname(os.path.abspath(__file__))
PROJECT = os.path.dirname(HERE)
MODELS = os.path.join(PROJECT, "models")

IGNORE = [
    "*.onnx", "*.msgpack", "*.h5", "*.ot", "*.mlmodel",
    "*tf_model*", "*flax_model*", "*.pth",  # pth 只保留 safetensors/bin
    "*.md", ".gitattributes",
]

JOBS = [
    ("IDEA-Research/grounding-dino-tiny", "grounding-dino-tiny"),
    ("facebook/sam-vit-base", "sam-vit-base"),
]


def main():
    for repo, folder in JOBS:
        target = os.path.join(MODELS, folder)
        print("\n[DOWNLOAD] %s -> %s" % (repo, target), flush=True)
        t0 = time.time()
        try:
            path = snapshot_download(
                repo_id=repo,
                local_dir=target,
                ignore_patterns=IGNORE,
                max_workers=4,
            )
            print("[OK] %s 完成，耗时 %.1fs -> %s" % (folder, time.time() - t0, path), flush=True)
        except Exception as e:
            print("[FAIL] %s : %s" % (folder, e), flush=True)
            return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
