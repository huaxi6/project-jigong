#!/usr/bin/env python3
"""把仓库里拆分的 .partNN 文件拼回原文件（大文件分片入库，构建前还原）。"""
import glob
import os
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
TARGETS = ["www/app.js", "tools/icons.b64.json", "tests/ui-check.js"]


def main():
    for rel in TARGETS:
        parts = sorted(glob.glob(os.path.join(ROOT, rel + ".part*")))
        if not parts:
            continue
        data = b"".join(open(p, "rb").read() for p in parts)
        with open(os.path.join(ROOT, rel), "wb") as f:
            f.write(data)
        for part in parts:
            os.remove(part)
        print(f"reassembled {rel} from {len(parts)} parts ({len(data)} bytes)")


if __name__ == "__main__":
    sys.exit(main())
