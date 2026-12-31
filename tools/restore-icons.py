#!/usr/bin/env python3
"""从 tools/icons.b64.json 还原图标 PNG（仓库快照只存文本，图标以 base64 入库）。"""
import base64, json, pathlib
root = pathlib.Path(__file__).resolve().parent.parent
icons = json.loads((root / 'tools/icons.b64.json').read_text())
for rel, b64 in icons.items():
    p = root / rel
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_bytes(base64.b64decode(b64))
print('restored', len(icons), 'icons')
