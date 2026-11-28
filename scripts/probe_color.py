# -*- coding: utf-8 -*-
"""临时诊断脚本：直接调用本地 /analyze，打印逐项颜色统计。"""
import json
import sys
import os
import urllib.request

PROJECT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))


def run(rel, weight=0):
    payload = {
        "image_path": os.path.join(PROJECT, "uploads", rel.replace("/", os.sep)),
        "overlay_dir": os.path.join(PROJECT, "uploads", "masks"),
        "prefix": "probe",
        "ctx": {"weight": weight},
    }
    req = urllib.request.Request(
        "http://127.0.0.1:8000/analyze",
        data=json.dumps(payload).encode("utf-8"),
        headers={"Content-Type": "application/json"},
    )
    with urllib.request.urlopen(req, timeout=300) as r:
        d = json.loads(r.read().decode("utf-8"))
    s = d["segment"]
    print("---", rel, "count=", s["count"], "grade=", s["reference_grade"],
          "discolor=", s["discolor"], "pest=", s["pest"])
    for i, it in enumerate(s["items"], 1):
        c = it["color_stats"]
        print("   #%d box=%s dark=%.2f V=%.2f pale=%.2f level=%s"
              % (i, it["body_box"], c["dark_ratio"], c["mean_v"],
                 c["pale_ratio"], c["level"]))


if __name__ == "__main__":
    run(sys.argv[1], float(sys.argv[2]) if len(sys.argv) > 2 else 0)
