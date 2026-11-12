"""整盘实景样张：棋盘和棋子在同一台相机下渲染，用来挑视角（方案 B 的定稿依据）。

用法（Blender 里跑）：
  blender -b --factory-startup -P art/angle_preview.py -- --style a --elev 45 [--persp 22] [--width 1200]
输出：art/cache/out/angles/<style>_e<elev>[_p<dist>].png

复用 render.py 的棋盘、棋子材质和灯光；只是把整盘棋子摆上去、换成一台斜着的相机。
--persp 不给 = 正交（和 App 里"每个子同一个视角的贴图"等价）；给距离（格）= 真透视。
"""
import argparse
import math
import os
import sys

import bpy
from mathutils import Matrix, Vector

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import render as R  # noqa: E402

# 意大利开局 · 双马防御（中局前几步，前后排都有子，能看出遮挡）
FEN = "r1bqk2r/pppp1ppp/2n2n2/2b1p3/2B1P3/3P1N2/PPP2PPP/RNBQK2R"
KEYS = {"K": "K", "Q": "Q", "R": "R", "B": "B", "N": "N", "P": "P"}


def board_from_fen(fen):
    out = []
    for r, row in enumerate(fen.split("/")):
        rank = 7 - r
        f = 0
        for ch in row:
            if ch.isdigit():
                f += int(ch)
                continue
            out.append((("w" if ch.isupper() else "b") + ch.upper(), f, rank))
            f += 1
    return out


def add_frame(style, width=0.42, height=0.06):
    """简单的木框：四条长方体，颜色用 seam。"""
    seam = style["board"]["seam"]
    mat = R.build_flat_material("frame", tuple(min(1.0, c * 3.0) for c in seam["color"]),
                                0.45, 0.0, 0.15)
    h = 4.0
    for (x0, y0, x1, y1) in [(-h - width, -h - width, h + width, -h),
                             (-h - width, h, h + width, h + width),
                             (-h - width, -h, -h, h), (h, -h, h + width, h)]:
        bpy.ops.mesh.primitive_cube_add(location=((x0 + x1) / 2, (y0 + y1) / 2, -height / 2 + 0.002))
        o = bpy.context.active_object
        o.scale = ((x1 - x0) / 2, (y1 - y0) / 2, height / 2)
        o.data.materials.append(mat)


def fit_camera(sc, cam, width, margin=0.03):
    """按木框四角 + 后排棋子头顶把取景收紧：先定宽（缩放），再按高度定出图高和上下平移。"""
    from bpy_extras.object_utils import world_to_camera_view
    h = 4.0 + 0.42
    pts = [Vector((x, y, 0.0)) for x in (-h, h) for y in (-h, h)]
    pts += [Vector((x, 3.5, 1.75)) for x in (-3.6, 3.6)]
    data = cam.data
    for _ in range(3):
        sc.render.resolution_x = width
        sc.render.resolution_y = width          # 先用正方形量，x/y 同一单位
        data.shift_x = data.shift_y = 0.0
        bpy.context.view_layer.update()
        v = [world_to_camera_view(sc, cam, p) for p in pts]
        xs = [q.x for q in v]
        ys = [q.y for q in v]
        span_x = (max(xs) - min(xs)) * (1 + 2 * margin)
        if data.type == "ORTHO":
            data.ortho_scale *= span_x
        else:
            data.lens /= span_x
    bpy.context.view_layer.update()
    v = [world_to_camera_view(sc, cam, p) for p in pts]
    xs = [q.x for q in v]
    ys = [q.y for q in v]
    span_y = (max(ys) - min(ys)) + 2 * margin
    sc.render.resolution_y = int(round(width * span_y))
    # shift 以画面较长边为单位（这里宽 >= 高）
    data.shift_x = ((max(xs) + min(xs)) / 2 - 0.5)
    data.shift_y = ((max(ys) + min(ys)) / 2 - 0.5)


def main():
    argv = sys.argv[sys.argv.index("--") + 1:] if "--" in sys.argv else []
    p = argparse.ArgumentParser()
    p.add_argument("--style", default="a")
    p.add_argument("--elev", type=float, default=45.0)
    p.add_argument("--persp", type=float, default=0.0)
    p.add_argument("--width", type=int, default=1200)
    p.add_argument("--samples", type=int, default=96)
    a = p.parse_args(argv)
    style = R.STYLES[a.style]

    sc = R.new_scene(style, a.samples, transparent=False)
    R.add_lights(style["lights_piece"])
    objs = R.import_chess_set()   # 会把场景里所有网格设成不渲染，所以棋盘放在它后面建
    R.build_board(style)
    add_frame(style)
    mats = {side: R.piece_material(style, side) for side in ("white", "black")}

    for key, f, rank in board_from_fen(FEN):
        side = "white" if key[0] == "w" else "black"
        src = objs[R.PIECE_OBJ[key]]
        src.data.materials.clear()
        src.data.materials.append(mats[side])
        yaw = 0.0
        if key[1] == "N":
            yaw = style["knight_yaw"] + (180.0 if key[0] == "b" else 0.0)
        R.place_piece(src, yaw)
        o = src.copy()
        sc.collection.objects.link(o)
        o.matrix_world = Matrix.Translation((-3.5 + f, -3.5 + rank, 0.0)) @ src.matrix_world
        o.hide_render = False
        src.hide_render = True

    # 相机：对准棋盘中心，从白方一侧按仰角看过去；取景宽 = 棋盘 + 木框
    elev = math.radians(a.elev)
    frame_w = 8.0 + 2 * 0.42 + 0.3
    # 竖向：棋盘投影高 = 宽 * sin(elev)，再加后排王的高度约 1.6 格 * cos(elev)
    frame_h = frame_w * math.sin(elev) + 1.7 * math.cos(elev) + 0.3
    sc.render.resolution_x = a.width
    sc.render.resolution_y = int(round(a.width * frame_h / frame_w))
    data = bpy.data.cameras.new("cam")
    data.sensor_fit = "HORIZONTAL"
    dist = a.persp if a.persp > 0 else 40.0
    # 画面中心略高于棋盘中心，给后排棋子的头留空间
    center_up = (1.7 * math.cos(elev)) / 2
    # 屏幕"向上"方向在世界里是 (0, sin e, cos e)
    target = Vector((0.0, math.sin(elev), math.cos(elev))) * center_up
    if a.persp > 0:
        data.type = "PERSP"
        data.sensor_width = 36.0
        data.lens = 36.0 * dist / frame_w
    else:
        data.type = "ORTHO"
        data.ortho_scale = frame_w
    data.clip_start = 0.1
    data.clip_end = 400.0
    cam = bpy.data.objects.new("cam", data)
    sc.collection.objects.link(cam)
    cam.location = target + Vector((0.0, -dist * math.cos(elev), dist * math.sin(elev)))
    cam.rotation_euler = (math.radians(90.0 - a.elev), 0.0, 0.0)
    sc.camera = cam
    fit_camera(sc, cam, a.width)

    out_dir = os.path.join(R.CACHE, "out", "angles")
    os.makedirs(out_dir, exist_ok=True)
    name = "%s_e%d%s.png" % (a.style, int(a.elev), ("_p%d" % int(a.persp)) if a.persp > 0 else "")
    sc.render.filepath = os.path.join(out_dir, name)
    bpy.ops.render.render(write_still=True)
    print("WROTE", sc.render.filepath)


if __name__ == "__main__":
    main()
