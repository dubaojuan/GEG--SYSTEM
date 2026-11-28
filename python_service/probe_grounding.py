# -*- coding: utf-8 -*-
"""探测 GroundingDINO 对天麻图的提示词响应，用于确定最佳提示。"""
import os
import sys
import torch
from PIL import Image
from transformers import AutoProcessor, AutoModelForZeroShotObjectDetection

HERE = os.path.dirname(os.path.abspath(__file__))
PROJECT = os.path.dirname(HERE)
GD_DIR = os.path.join(PROJECT, "models", "grounding-dino-tiny")
DEVICE = torch.device("cuda" if torch.cuda.is_available() else "cpu")

img_path = sys.argv[1] if len(sys.argv) > 1 else os.path.join(
    PROJECT, "uploads", "20261117", "77115171b96b4409808813faa7c7ba69.jpg")

print("loading GroundingDINO on", DEVICE, flush=True)
processor = AutoProcessor.from_pretrained(GD_DIR)
model = AutoModelForZeroShotObjectDetection.from_pretrained(GD_DIR).to(DEVICE).eval()

image = Image.open(img_path).convert("RGB")
w, h = image.size
print("image", os.path.basename(img_path), w, h, flush=True)

PROMPTS = [
    "gastrodia . gastrodia tuber .",
    "tuber . root vegetable . potato .",
    "brown oval root .",
    "blemish . dark spot . damage . rot .",
    "spot . scar . lesion .",
    "brown spot on root .",
]
for text in PROMPTS:
    inputs = processor(images=image, text=text, return_tensors="pt").to(DEVICE)
    with torch.no_grad():
        outputs = model(**inputs)
    res = processor.post_process_grounded_object_detection(
        outputs, inputs.input_ids, threshold=0.15, text_threshold=0.10,
        target_sizes=torch.tensor([[h, w]]))[0]
    print("\nPROMPT:", text, flush=True)
    if len(res["boxes"]) == 0:
        print("  (no detection)", flush=True)
    for box, score, label in zip(res["boxes"][:8], res["scores"][:8], res["labels"][:8]):
        xy = [round(float(v), 1) for v in box]
        print("  %-24s score=%.3f box=%s" % (label, float(score), xy), flush=True)
