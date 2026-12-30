#!/usr/bin/env python3
"""将 MTR mod (Minecraft Transit Railway, MIT) 的 bbmodel 列车模型转换为
原版 Minecraft 物品模型 (供 ItemDisplay 实体渲染), 车体与车门分离以便开门动画。

MTR 模型按部件组织 (head/door/window/end 等组, 外观组 *_exterior),
本脚本按真实编组顺序拼装一节车厢:
  [head][door][window][door][window][door][window][door][end]
半宽组 (x>=0) 自动镜像到另一侧; 旋转角按原版模型限制 (-45..45, 22.5 步进) 取整。

用法: convert_mtr_model.py <bbmodel> <texture.png> <type-id> <输出资源包目录>
模型来源: https://github.com/Minecraft-Transit-Railway/Minecraft-Transit-Railway (MIT)
"""
import json, os, shutil, sys

# 每种车型的部件组配置: (组名, 是否镜像半宽)
TYPES = {
    "sp1900": {
        "head":   [("head_exterior", False), ("headlights", False)],
        "door":   [("door_exterior_1", False), ("door_exterior_2", False),
                   ("roof_exterior", True)],
        "window": [("window_exterior_1", False), ("window_exterior_2", False),
                   ("roof_exterior", True)],
        "end":    [("end_exterior", False), ("roof_end_exterior", False)],
        "doors": {  # (侧, 滑动方向): 组名列表
            ("l", "p"): ["door_left_exterior_1"], ("l", "m"): ["door_right_exterior_1"],
            ("r", "p"): ["door_left_exterior_2"], ("r", "m"): ["door_right_exterior_2"],
        },
        "widths": {"head": 64, "door": 32, "window": 36, "end": 36},
    },
    "mlr": {
        "head":   [("head_exterior", False), ("headlights", False)],
        "door":   [("door_exterior", True), ("roof_exterior", True)],
        "window": [("window_exterior_1", True), ("roof_exterior", True)],
        "end":    [("end_exterior", False), ("roof_end_exterior", False)],
        "doors": {
            ("l", "p"): [], ("l", "m"): [],
            ("r", "p"): ["door_left_exterior"], ("r", "m"): ["door_right_exterior"],
        },
        "door_mirror": True,  # mlr 车门只有一侧建模, 镜像生成另一侧
        "widths": {"head": 64, "door": 32, "window": 36, "end": 36},
    },
    "r211": {
        "head":   [("head_exterior", False), ("headlights", False)],
        "door":   [("door_exterior", True), ("roof_door", True)],
        "window": [("window_exterior", True), ("roof_exterior", True)],
        "end":    [("end_exterior", False), ("roof_end", False)],
        "doors": {
            ("l", "p"): [], ("l", "m"): [],
            ("r", "p"): ["door_left_exterior"], ("r", "m"): ["door_right_exterior"],
        },
        "door_mirror": True,
        "widths": {"head": 48, "door": 32, "window": 54, "end": 24},
    },
}
PATTERN = ["end", "door", "window", "door", "window", "door", "window", "door", "head"]


def load_groups(bbmodel):
    d = json.load(open(bbmodel))
    els = {e["uuid"]: e for e in d["elements"]}
    groups = {}
    def collect(o):
        out = []
        for c in o.get("children", []):
            if isinstance(c, str):
                if c in els: out.append(els[c])
            else:
                out += collect(c)
        return out
    for o in d.get("outliner", []):
        if isinstance(o, dict):
            groups[o["name"]] = collect(o)
    return d, groups


def round_angle(a):
    if a == 0: return 0
    # 90/180 已在坐标变换中处理; 其余按 22.5 取整并钳制
    r = round(a / 22.5) * 22.5
    return max(-45, min(45, r))


def convert_element(e, z_off, mirror, res_w, res_h, tex_index=0):
    """bbmodel 元素 -> 原版模型元素。坐标: x 宽, y 高, z 长; 整体平移使车厢中心对齐 (8,8,8) 在组装后处理。"""
    f = list(e["from"]); t = list(e["to"])
    rot = list(e.get("rotation") or [0, 0, 0])
    origin = list(e.get("origin") or [0, 0, 0])
    # 绕 Y 轴 180: 坐标取反
    if rot[1] in (180, -180):
        f[0], t[0] = -t[0], -f[0]
        f[2], t[2] = -t[2], -f[2]
        origin[0], origin[2] = -origin[0], -origin[2]
        rot[1] = 0
        rot[2] = -rot[2]
    if mirror:
        f[0], t[0] = -t[0], -f[0]
        origin[0] = -origin[0]
        rot[2] = -rot[2]
    f[2] += z_off; t[2] += z_off; origin[2] += z_off
    faces = {}
    for face_name, face in e.get("faces", {}).items():
        if face.get("texture") is None: continue
        if face.get("texture") != tex_index: continue
        uv = face["uv"]
        name = face_name
        if mirror:
            if name == "east": name = "west"
            elif name == "west": name = "east"
        faces[name] = {"uv": [uv[0] / res_w * 16, uv[1] / res_h * 16,
                              uv[2] / res_w * 16, uv[3] / res_h * 16],
                       "texture": "#0"}
    if not faces:
        return None
    # 零厚度面片加厚避免 z-fighting/不可见
    for i in range(3):
        if abs(t[i] - f[i]) < 0.05:
            t[i] = f[i] + 0.05
    el = {"from": f, "to": t, "faces": faces}
    # 旋转: 取主导轴
    axis_idx = max(range(3), key=lambda i: abs(rot[i]))
    angle = round_angle(rot[axis_idx])
    if angle != 0:
        el["rotation"] = {"origin": origin, "axis": "xyz"[axis_idx], "angle": angle}
    return el


def assemble(bbmodel, type_id):
    cfg = TYPES[type_id]
    d, groups = load_groups(bbmodel)
    res = d.get("resolution", {"width": 16, "height": 16})
    widths = cfg["widths"]
    total = sum(widths[s] for s in PATTERN)
    body, doors = [], {k: [] for k in cfg["doors"]}
    z_cursor = -total / 2
    for seg in PATTERN:
        w = widths[seg]
        z_center = z_cursor + w / 2
        for group_name, mirror_half in cfg[seg]:
            for e in groups.get(group_name, []):
                el = convert_element(e, z_center, False, res["width"], res["height"])
                if el: body.append(el)
                if mirror_half:
                    el = convert_element(e, z_center, True, res["width"], res["height"])
                    if el: body.append(el)
        if seg == "door":
            for key, group_names in cfg["doors"].items():
                for group_name in group_names:
                    for e in groups.get(group_name, []):
                        el = convert_element(e, z_center, False, res["width"], res["height"])
                        if el: doors[key].append(el)
                if cfg.get("door_mirror") and key[0] == "r":
                    mirror_key = ("l", "m" if key[1] == "p" else "p")
                    for group_name in group_names:
                        for e in groups.get(group_name, []):
                            el = convert_element(e, z_center, True, res["width"], res["height"])
                            if el: doors[mirror_key].append(el)
        z_cursor += w
    return body, doors, total


def center_elements(elements):
    """平移使模型中心位于原版模型坐标 (8,8,8), 车底 y 对齐 8。"""
    for el in elements:
        for i, off in enumerate([8, 8, 8]):
            el["from"][i] += off
            el["to"][i] += off
        if "rotation" in el:
            for i, off in enumerate([8, 8, 8]):
                el["rotation"]["origin"][i] += off
    return elements


def write_model(path, elements, texture_ref):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    model = {"textures": {"0": texture_ref}, "elements": elements,
             "display": {"fixed": {"rotation": [0, 0, 0], "translation": [0, 0, 0],
                                   "scale": [1, 1, 1]}}}
    json.dump(model, open(path, "w"))


def main():
    bbmodel, texture, type_id, pack_dir = sys.argv[1:5]
    body, doors, total = assemble(bbmodel, type_id)
    tex_ref = f"zerexa:train/{type_id}"
    base = os.path.join(pack_dir, "assets", "zerexa")
    shutil.copy(texture, os.path.join(base, "textures", "train", f"{type_id}.png")) \
        if os.path.exists(os.path.join(base, "textures", "train")) else None
    os.makedirs(os.path.join(base, "textures", "train"), exist_ok=True)
    shutil.copy(texture, os.path.join(base, "textures", "train", f"{type_id}.png"))
    write_model(os.path.join(base, "models", "train", f"{type_id}_body.json"),
                center_elements(body), tex_ref)
    counts = {"body": len(body)}
    for (side, direction), elements in doors.items():
        name = f"{type_id}_door_{side}{direction}"
        write_model(os.path.join(base, "models", "train", f"{name}.json"),
                    center_elements(elements), tex_ref)
        counts[name] = len(elements)
    # item definitions
    os.makedirs(os.path.join(base, "items"), exist_ok=True)
    for name in [f"{type_id}_body"] + [f"{type_id}_door_{s}{d}" for s, d in doors]:
        json.dump({"model": {"type": "minecraft:model", "model": f"zerexa:train/{name}"}},
                  open(os.path.join(base, "items", f"train_{name}.json"), "w"))
    print(f"{type_id}: carriage length {total} units = {total/16:.2f} blocks, elements {counts}")


if __name__ == "__main__":
    main()
