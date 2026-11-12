#!/usr/bin/env python3
"""Chessy 棋子/棋盘离线渲染脚本（Blender Python，无界面运行）。

用法见 art/README.md。核心约定（App 侧按这些约定摆放图片）：

* 棋盘 ``board.png``：正交俯视，8x8 格正好铺满整张 2048x2048 图片，
  没有边框和坐标。格子边界落在 k/8 * 2048 像素上。
* 棋子 ``pieces/{w,b}{K,Q,R,B,N,P}.png``：12 张同样相机、同样框（frame）的
  透视图，透明背景。所有棋子图片的尺寸、相机位置、焦距完全一致，
  所以按同一个宽度绘制时大小比例就是真实比例。
* 阴影 ``pieces/shadow_{K,Q,R,B,N,P}.png``：同一个相机、同样框，只有
  接触阴影（半透明黑），黑白共用。
* ``pieces/anchors.json``：每张图里"棋子底座中心"的像素坐标和相对格子
  宽度的建议绘制宽度。

渲染风格（A/B/C）的参数都在下面的 STYLES 字典里，改材质、灯光、曝光
只改那里。
"""

import argparse
import json
import math
import os
import sys
import time

import bpy
import numpy as np
from mathutils import Matrix, Vector

# --------------------------------------------------------------------------
# 路径
# --------------------------------------------------------------------------

ART = os.path.dirname(os.path.abspath(__file__))
CACHE = os.path.join(ART, "cache")
SET_GLTF = os.path.join(CACHE, "chess_set", "chess_set_2k.gltf")
TEXDIR = os.path.join(CACHE, "tex")
HDRIDIR = os.path.join(CACHE, "hdri")

# Poly Haven chess_set 模型里一格边长的世界单位（米）。棋子按 1/SQUARE
# 放大后，1 个世界单位 = 1 个棋格，后面所有尺寸都用"格"作单位。
SQUARE = 0.05788809061050415

# ---- 棋子相机 / 出图框 -------------------------------------------------
PX_W, PX_H = 512, 800          # 单张棋子图的渲染分辨率（导出时再裁切缩放）
                               # PX_H 比 T-4 的 680 高，只为在底座下面多留出
                               # 投影/接触阴影的空间，取景（仰角、焦距、框宽）没变
FRAME_W = 1.55                 # 出图框宽度（格）——和 T-4 原型一致
CAM_ELEV = 55.0                # 仰角（度）。0.4.1 起整盘统一 55° 正交：棋盘图按 sin55 竖向压扁，
                               # 棋子也用同一台正交相机，投影完全一致（35° 透视那版见 git 历史）
CAM_DIST = 14.0                # 相机到瞄准点的距离（格）——长焦小透视
BASE_Y_FRAC = 0.755            # 底座中心落在图片高度的 75.5% 处。
                               # 这个数是从 T-4 原型反推的：T-4 是 PX_H=680、
                               # BASE_Y_FRAC=0.80，瞄准点 z_aim=0.754 格；换成
                               # PX_H=800 后要让 z_aim 还是 0.754（焦距、距离、
                               # 取景才和原型一模一样），BASE_Y_FRAC 得取
                               # 0.5 + 0.6176/2.4219 = 0.755

BOARD_PX = 2048                # 棋盘图边长
BOARD_GAP = 0.0035             # 格与格之间的缝（格），2048 下约 1 像素
                             # （风格里可以用 "gap" 覆盖，C 用宽一点做黄铜嵌线）

SAMPLES_BOARD = 160
SAMPLES_PIECE = 192


# --------------------------------------------------------------------------
# 风格参数
# --------------------------------------------------------------------------

def _tex(name, kind, res="2k"):
    """Poly Haven texture 的本地文件名。kind: diff / rough / nor / arm。"""
    return os.path.join(TEXDIR, "%s_%s_%s.jpg" % (name, kind, res))


def _ptex(which, kind):
    """chess_set 模型自带的棋子贴图（white/black + diff/arm/nor_gl）。"""
    return os.path.join(CACHE, "chess_set", "textures",
                        "chess_set_pieces_%s_%s_2k.jpg" % (which, kind))


STYLES = {
    # ------------------------------------------------------------------
    # A 经典木质：Poly Haven 原套材质，胡桃木 / 枫木格子，深色木 vs 黄杨木棋子
    # ------------------------------------------------------------------
    "a": {
        "label": "A 经典木质",
        "exposure": 0.0,
        "view_transform": "Khronos PBR Neutral",
        "world": dict(hdri="studio_small_09_2k.hdr", strength=0.70,
                      rot_z=20, tint=(1.00, 0.95, 0.88)),
        "board": {
            "light": dict(texture=_tex("white_maple_veneer", "diff"),
                          rough_tex=_tex("white_maple_veneer", "rough"),
                          nor_tex=_tex("white_maple_veneer", "nor"),
                          uv=(0.03, 0.05, 0.63, 0.79), swap=False,
                          tint=(1.00, 0.985, 0.955), rough_mul=0.85),
            "dark": dict(texture=_tex("american_walnut_veneer", "diff"),
                         rough_tex=_tex("american_walnut_veneer", "rough"),
                         nor_tex=_tex("american_walnut_veneer", "nor"),
                         uv=(0.06, 0.04, 0.70, 0.82), swap=True,
                         tint=(0.90, 0.80, 0.70), rough_mul=0.9),
            "seam": dict(color=(0.035, 0.026, 0.020), rough=0.55, metal=0.0),
        },
        "pieces": {
            "white": dict(raw="white"),
            "black": dict(raw="black"),
        },
        "lights_piece": [
            dict(loc=(-4.5, 4.5, 11.0), size=3.5, power=3000,
                 color=(1.00, 0.93, 0.82)),
            dict(loc=(-2.0, -8.0, 6.0), size=8.0, power=320,
                 color=(0.98, 0.97, 1.00)),
            dict(loc=(6.5, 1.0, 7.0), size=2.5, power=700,
                 color=(1.00, 0.95, 0.86)),
        ],
        "lights_board": [
            dict(loc=(0.0, 0.0, 14.0), size=24.0, power=2500,
                 color=(1.00, 0.96, 0.90)),
            dict(loc=(-6.0, -6.0, 10.0), size=14.0, power=500,
                 color=(1.00, 0.94, 0.86)),
        ],
        "knight_yaw": -100.0,
    },

    # ------------------------------------------------------------------
    # B 大理石：白 / 墨绿大理石格子，象牙白 vs 乌木黑（亮油），冷光
    # ------------------------------------------------------------------
    "b": {
        "label": "B 大理石",
        "exposure": 0.0,
        "view_transform": "Khronos PBR Neutral",
        "world": dict(hdri="studio_kontrast_03_2k.hdr", strength=0.78,
                      rot_z=110, tint=(0.88, 0.94, 1.00)),
        "board": {
            "light": dict(marble=dict(base=(0.800, 0.786, 0.757),
                                      vein=(0.47, 0.485, 0.50),
                                      accent=(0.680, 0.672, 0.652),
                                      vein_scale=0.055, warp=0.85, warp_scale=0.34,
                                      ramp=(0.445, 0.500, 0.555), mottle=0.55,
                                      angle=18.0, rough=0.18, coat=0.16),
                          uv=(0, 0, 1, 1), swap=False, tint=(1, 1, 1)),
            "dark": dict(marble=dict(base=(0.200, 0.340, 0.250),
                                     vein=(0.62, 0.68, 0.60),
                                     accent=(0.150, 0.270, 0.190),
                                     vein_scale=0.050, warp=1.05, warp_scale=0.28,
                                     ramp=(0.450, 0.505, 0.560), mottle=0.55,
                                     angle=-12.0, rough=0.30, coat=0.10),
                         uv=(0, 0, 1, 1), swap=True, tint=(1, 1, 1)),
            "seam": dict(color=(0.012, 0.014, 0.013), rough=0.25, metal=0.0),
        },
        "pieces": {
            "white": dict(color=(0.86, 0.83, 0.76), rough=0.30, metal=0.0,
                          coat=0.45, coat_rough=0.06,
                          nor_tex=_ptex("white", "nor_gl"),
                          nor_strength=0.25),
            "black": dict(color=(0.032, 0.030, 0.028), rough=0.20, metal=0.0,
                          coat=0.60, coat_rough=0.04,
                          nor_tex=_ptex("black", "nor_gl"),
                          nor_strength=0.25),
        },
        "lights_piece": [
            dict(loc=(-4.0, 4.0, 11.0), size=2.5, power=4200,
                 color=(0.92, 0.96, 1.00)),
            dict(loc=(-2.0, -8.0, 6.0), size=8.0, power=300,
                 color=(0.88, 0.94, 1.00)),
            dict(loc=(6.5, 1.0, 7.0), size=2.0, power=950,
                 color=(0.95, 0.97, 1.00)),
        ],
        "lights_board": [
            dict(loc=(0.0, 0.0, 14.0), size=22.0, power=2300,
                 color=(0.94, 0.97, 1.00)),
            dict(loc=(-6.0, -6.0, 11.0), size=14.0, power=700,
                 color=(0.90, 0.95, 1.00)),
        ],
        "knight_yaw": -100.0,
    },

    # ------------------------------------------------------------------
    # C 现代暗色：哑光深色木格 + 黄铜嵌线，哑光白 vs 哑光黑棋子，
    #    对比度最高，适合夜间
    # ------------------------------------------------------------------
    "c": {
        "label": "C 现代暗色",
        "exposure": 0.15,
        "view_transform": "Khronos PBR Neutral",
        "world": dict(hdri="studio_kontrast_01_2k.hdr", strength=0.52,
                      rot_z=250, tint=(0.80, 0.86, 1.00)),
        "board": {
            "light": dict(texture=_tex("black_walnut_veneer_01", "diff"),
                          rough_tex=_tex("black_walnut_veneer_01", "rough"),
                          nor_tex=_tex("black_walnut_veneer_01", "nor"),
                          uv=(0.02, 0.02, 0.60, 0.86), swap=False,
                          tint=(0.350, 0.346, 0.342), rough_mul=1.25),
            "dark": dict(texture=_tex("black_walnut_veneer_01", "diff"),
                         rough_tex=_tex("black_walnut_veneer_01", "rough"),
                         nor_tex=_tex("black_walnut_veneer_01", "nor"),
                         uv=(0.30, 0.05, 0.92, 0.55), swap=True,
                         tint=(0.050, 0.049, 0.052), rough_mul=1.35),
            "seam": dict(color=(0.62, 0.46, 0.20), rough=0.28, metal=1.0),
            "gap": 0.011,
        },
        "pieces": {
            "white": dict(color=(0.80, 0.80, 0.79), rough=0.62, metal=0.0,
                          coat=0.05, coat_rough=0.4,
                          nor_tex=_ptex("white", "nor_gl"),
                          nor_strength=0.35),
            "black": dict(color=(0.030, 0.030, 0.033), rough=0.55, metal=0.0,
                          coat=0.08, coat_rough=0.35,
                          nor_tex=_ptex("black", "nor_gl"),
                          nor_strength=0.35),
        },
        "lights_piece": [
            dict(loc=(-4.5, 4.0, 10.0), size=2.0, power=3600,
                 color=(0.92, 0.95, 1.00)),
            dict(loc=(-2.0, -8.0, 5.0), size=8.0, power=250,
                 color=(0.80, 0.88, 1.00)),
            dict(loc=(6.5, 0.5, 6.5), size=1.8, power=1700,
                 color=(0.92, 0.96, 1.00)),
        ],
        "lights_board": [
            dict(loc=(0.0, 0.0, 14.0), size=20.0, power=1700,
                 color=(0.92, 0.95, 1.00)),
            dict(loc=(-7.0, -5.0, 12.0), size=12.0, power=560,
                 color=(0.90, 0.94, 1.00)),
        ],
        "knight_yaw": -100.0,
    },
}


# --------------------------------------------------------------------------
# 文件 / 模型里各棋子的对象名
# --------------------------------------------------------------------------

PIECE_OBJ = {
    "wK": "piece_king_white",
    "wQ": "piece_queen_white",
    "wR": "piece_rook_white_01",
    "wB": "piece_bishop_white_01",
    "wN": "piece_knight_white_01",
    "wP": "piece_pawn_white_01",
    "bK": "piece_king_black",
    "bQ": "piece_queen_black",
    "bR": "piece_rook_black_01",
    "bB": "piece_bishop_black_01",
    "bN": "piece_knight_black_01",
    "bP": "piece_pawn_black_01",
}
# 另一只马的模型（朝向可能相反），用 --knight-probe 检查
KNIGHT_ALT = {"wN": "piece_knight_white_02", "bN": "piece_knight_black_02"}
PIECE_ORDER = ["K", "Q", "R", "B", "N", "P"]


# --------------------------------------------------------------------------
# 工具
# --------------------------------------------------------------------------

def log(*a):
    print("[render]", *a, flush=True)


def load_image(path):
    img = bpy.data.images.load(path, check_existing=True)
    return img


def srgb_to_linear(c):
    out = []
    for v in c:
        out.append(v / 12.92 if v <= 0.04045 else ((v + 0.055) / 1.055) ** 2.4)
    return tuple(out)


# --------------------------------------------------------------------------
# 场景
# --------------------------------------------------------------------------

def new_scene(style, samples, transparent):
    bpy.ops.wm.read_factory_settings(use_empty=True)
    sc = bpy.context.scene
    sc.render.engine = "CYCLES"
    sc.render.resolution_percentage = 100
    sc.render.film_transparent = transparent
    sc.render.image_settings.file_format = "PNG"
    sc.render.image_settings.color_mode = "RGBA" if transparent else "RGB"
    sc.render.image_settings.color_depth = "8"
    sc.render.image_settings.compression = 30
    sc.view_settings.view_transform = style["view_transform"]
    sc.view_settings.look = "None"
    sc.view_settings.exposure = style["exposure"]

    c = sc.cycles
    c.device = "GPU"
    c.samples = samples
    c.use_adaptive_sampling = True
    c.adaptive_threshold = 0.008
    c.use_denoising = True
    c.denoiser = "OPENIMAGEDENOISE"
    c.denoising_input_passes = "RGB"
    c.denoising_prefilter = "ACCURATE"
    c.max_bounces = 8
    c.diffuse_bounces = 3
    c.glossy_bounces = 3
    c.transmission_bounces = 2
    c.blur_glossy = 1.0
    c.sample_clamp_indirect = 6.0

    _enable_gpu()
    setup_world(sc, **style["world"])
    return sc


def _enable_gpu():
    try:
        prefs = bpy.context.preferences.addons["cycles"].preferences
        prefs.compute_device_type = "METAL"
        prefs.get_devices()
        found = False
        for d in prefs.devices:
            d.use = (d.type == "METAL")
            found = found or d.use
        if not found:
            bpy.context.scene.cycles.device = "CPU"
            log("没有 Metal 设备，退回 CPU")
    except Exception as e:  # pragma: no cover - 只在非 Metal 机器上
        bpy.context.scene.cycles.device = "CPU"
        log("Metal 初始化失败，退回 CPU：", e)


def setup_world(sc, hdri, strength, rot_z, tint):
    w = bpy.data.worlds.new("World")
    sc.world = w
    w.use_nodes = True
    nt = w.node_tree
    nt.nodes.clear()

    out = nt.nodes.new("ShaderNodeOutputWorld")
    bg = nt.nodes.new("ShaderNodeBackground")
    env = nt.nodes.new("ShaderNodeTexEnvironment")
    img = load_image(os.path.join(HDRIDIR, hdri))
    for cs in ("Linear Rec.709", "Linear"):
        try:
            img.colorspace_settings.name = cs
            break
        except TypeError:
            continue
    env.image = img

    coord = nt.nodes.new("ShaderNodeTexCoord")
    mapping = nt.nodes.new("ShaderNodeMapping")
    mapping.inputs["Rotation"].default_value = (0.0, 0.0, math.radians(rot_z))
    nt.links.new(coord.outputs["Generated"], mapping.inputs["Vector"])
    nt.links.new(mapping.outputs["Vector"], env.inputs["Vector"])

    mul = nt.nodes.new("ShaderNodeVectorMath")
    mul.operation = "MULTIPLY"
    mul.inputs[1].default_value = tint
    nt.links.new(env.outputs["Color"], mul.inputs[0])
    nt.links.new(mul.outputs["Vector"], bg.inputs["Color"])

    bg.inputs["Strength"].default_value = strength
    nt.links.new(bg.outputs["Background"], out.inputs["Surface"])


def add_lights(rig):
    for L in rig:
        data = bpy.data.lights.new("area", "AREA")
        data.shape = "SQUARE"
        data.size = L["size"]
        data.energy = L["power"]
        data.color = L["color"]
        obj = bpy.data.objects.new("area", data)
        bpy.context.scene.collection.objects.link(obj)
        obj.location = L["loc"]
        d = -Vector(L["loc"])
        obj.rotation_euler = d.to_track_quat("-Z", "Y").to_euler()


# --------------------------------------------------------------------------
# 材质
# --------------------------------------------------------------------------

def _principled(nt):
    bsdf = nt.nodes.get("Principled BSDF")
    if bsdf is None:
        bsdf = nt.nodes.new("ShaderNodeBsdfPrincipled")
        out = nt.nodes.new("ShaderNodeOutputMaterial")
        nt.links.new(bsdf.outputs["BSDF"], out.inputs["Surface"])
    return bsdf


def make_material(name):
    mat = bpy.data.materials.new(name)
    mat.use_nodes = True
    return mat


def add_image(nt, path, non_color=False, uv=True):
    node = nt.nodes.new("ShaderNodeTexImage")
    node.image = load_image(path)
    node.image.colorspace_settings.name = "Non-Color" if non_color else "sRGB"
    node.interpolation = "Cubic"
    if uv:
        tc = nt.nodes.new("ShaderNodeTexCoord")
        nt.links.new(tc.outputs["UV"], node.inputs["Vector"])
    return node


def apply_tint(nt, color_socket, tint):
    mul = nt.nodes.new("ShaderNodeMix")
    mul.data_type = "RGBA"
    mul.blend_type = "MULTIPLY"
    mul.inputs[0].default_value = 1.0
    nt.links.new(color_socket, mul.inputs[6])
    mul.inputs[7].default_value = (tint[0], tint[1], tint[2], 1.0)
    return mul.outputs[2]


def build_texture_material(name, spec):
    """Poly Haven PBR 贴图材质（棋盘格用）。"""
    mat = make_material(name)
    nt = mat.node_tree
    bsdf = _principled(nt)

    diff = add_image(nt, spec["texture"])
    base = apply_tint(nt, diff.outputs["Color"], spec.get("tint", (1, 1, 1)))
    nt.links.new(base, bsdf.inputs["Base Color"])

    if spec.get("rough_tex"):
        r = add_image(nt, spec["rough_tex"], non_color=True)
        mul = nt.nodes.new("ShaderNodeMath")
        mul.operation = "MULTIPLY"
        mul.inputs[1].default_value = spec.get("rough_mul", 1.0)
        nt.links.new(r.outputs["Color"], mul.inputs[0])
        nt.links.new(mul.outputs[0], bsdf.inputs["Roughness"])
    else:
        bsdf.inputs["Roughness"].default_value = spec.get("rough", 0.5)

    if spec.get("nor_tex"):
        nmap = nt.nodes.new("ShaderNodeNormalMap")
        nmap.inputs["Strength"].default_value = spec.get("nor_strength", 1.0)
        ni = add_image(nt, spec["nor_tex"], non_color=True)
        nt.links.new(ni.outputs["Color"], nmap.inputs["Color"])
        nt.links.new(nmap.outputs["Normal"], bsdf.inputs["Normal"])

    bsdf.inputs["Metallic"].default_value = spec.get("metal", 0.0)
    if "coat" in spec:
        bsdf.inputs["Coat Weight"].default_value = spec["coat"]
        bsdf.inputs["Coat Roughness"].default_value = spec.get("coat_rough", 0.1)
    return mat


def build_marble_material(name, spec):
    """程序化大理石（方向 B）。

    Poly Haven 唯一的 polished marble（marble_01）是 20cm 长方砖贴图，去掉
    砖缝后最大干净区域只有约 300x200 像素，铺满整块棋盘会糊掉，所以这里用
    Wave + Noise 程序化生成矿脉。颜色是 sRGB，脉的密度/弯曲度/角度都在
    STYLES["b"]["board"] 的 "marble" 里改。
    """
    mat = make_material(name)
    nt = mat.node_tree
    bsdf = _principled(nt)

    tc = nt.nodes.new("ShaderNodeTexCoord")
    m = nt.nodes.new("ShaderNodeMapping")
    m.inputs["Rotation"].default_value = (0.0, 0.0, math.radians(spec["angle"]))
    nt.links.new(tc.outputs["Object"], m.inputs["Vector"])

    # 低频噪声把坐标推歪，矿脉才不是平行直线
    warp_noise = nt.nodes.new("ShaderNodeTexNoise")
    warp_noise.inputs["Scale"].default_value = spec.get("warp_scale", 0.30)
    warp_noise.inputs["Detail"].default_value = 4.0
    warp_noise.inputs["Roughness"].default_value = 0.55
    nt.links.new(m.outputs["Vector"], warp_noise.inputs["Vector"])
    sub = nt.nodes.new("ShaderNodeVectorMath")
    sub.operation = "SUBTRACT"
    sub.inputs[1].default_value = (0.5, 0.5, 0.5)
    nt.links.new(warp_noise.outputs["Color"], sub.inputs[0])
    amp = nt.nodes.new("ShaderNodeVectorMath")
    amp.operation = "MULTIPLY"
    amp.inputs[1].default_value = (spec["warp"],) * 3
    nt.links.new(sub.outputs["Vector"], amp.inputs[0])
    addv = nt.nodes.new("ShaderNodeVectorMath")
    addv.operation = "ADD"
    nt.links.new(m.outputs["Vector"], addv.inputs[0])
    nt.links.new(amp.outputs["Vector"], addv.inputs[1])

    wave = nt.nodes.new("ShaderNodeTexWave")
    wave.wave_type = "BANDS"
    wave.bands_direction = "X"
    wave.wave_profile = "SIN"
    wave.inputs["Scale"].default_value = spec["vein_scale"]
    wave.inputs["Distortion"].default_value = 0.0
    wave.inputs["Detail"].default_value = 0.0
    nt.links.new(addv.outputs["Vector"], wave.inputs["Vector"])

    ramp = nt.nodes.new("ShaderNodeValToRGB")
    ramp.color_ramp.interpolation = "EASE"
    p0, p1, p2 = spec.get("ramp", (0.34, 0.48, 0.60))
    e = ramp.color_ramp.elements
    e[0].position = p0
    e[0].color = (0, 0, 0, 1)
    e[1].position = p1
    e[1].color = (1, 1, 1, 1)
    e2 = ramp.color_ramp.elements.new(p2)
    e2.color = (0, 0, 0, 1)
    nt.links.new(wave.outputs["Fac"], ramp.inputs["Fac"])

    mix_vein = nt.nodes.new("ShaderNodeMix")
    mix_vein.data_type = "RGBA"
    mix_vein.inputs[6].default_value = srgb_to_linear(spec["base"]) + (1.0,)
    mix_vein.inputs[7].default_value = srgb_to_linear(spec["vein"]) + (1.0,)
    nt.links.new(ramp.outputs["Color"], mix_vein.inputs[0])

    # 大面积色斑，让石头不匀
    base_noise = nt.nodes.new("ShaderNodeTexNoise")
    base_noise.inputs["Scale"].default_value = 0.55
    base_noise.inputs["Detail"].default_value = 5.0
    nt.links.new(m.outputs["Vector"], base_noise.inputs["Vector"])
    mix_mottle = nt.nodes.new("ShaderNodeMix")
    mix_mottle.data_type = "RGBA"
    mix_mottle.inputs[6].default_value = srgb_to_linear(spec["accent"]) + (1.0,)
    mf = nt.nodes.new("ShaderNodeMath")
    mf.operation = "MULTIPLY"
    mf.inputs[1].default_value = spec.get("mottle", 0.3)
    nt.links.new(base_noise.outputs["Fac"], mf.inputs[0])
    nt.links.new(mf.outputs[0], mix_mottle.inputs[0])
    nt.links.new(mix_vein.outputs[2], mix_mottle.inputs[7])
    nt.links.new(mix_mottle.outputs[2], bsdf.inputs["Base Color"])

    bsdf.inputs["Roughness"].default_value = spec["rough"]
    bsdf.inputs["Coat Weight"].default_value = spec["coat"]
    bsdf.inputs["Coat Roughness"].default_value = 0.03

    bump = nt.nodes.new("ShaderNodeBump")
    bump.inputs["Strength"].default_value = 0.05
    bump.inputs["Distance"].default_value = 0.02
    nt.links.new(warp_noise.outputs["Fac"], bump.inputs["Height"])
    nt.links.new(bump.outputs["Normal"], bsdf.inputs["Normal"])
    return mat


def build_flat_material(name, color, rough, metal=0.0, coat=0.0, coat_rough=0.1,
                        nor_tex=None, nor_strength=0.0):
    mat = make_material(name)
    nt = mat.node_tree
    bsdf = _principled(nt)
    bsdf.inputs["Base Color"].default_value = tuple(srgb_to_linear(color)) + (1.0,)
    bsdf.inputs["Roughness"].default_value = rough
    bsdf.inputs["Metallic"].default_value = metal
    if coat:
        bsdf.inputs["Coat Weight"].default_value = coat
        bsdf.inputs["Coat Roughness"].default_value = coat_rough
    if nor_tex and nor_strength:
        nmap = nt.nodes.new("ShaderNodeNormalMap")
        nmap.inputs["Strength"].default_value = nor_strength
        ni = add_image(nt, nor_tex, non_color=True, uv=True)
        nt.links.new(ni.outputs["Color"], nmap.inputs["Color"])
        nt.links.new(nmap.outputs["Normal"], bsdf.inputs["Normal"])
    return mat


def build_original_piece_material(name, which):
    """方向 A：[chess_set] 自带的白/黑棋子木材贴图。"""
    mat = make_material(name)
    nt = mat.node_tree
    bsdf = _principled(nt)
    diff = add_image(nt, _ptex(which, "diff"))
    nt.links.new(diff.outputs["Color"], bsdf.inputs["Base Color"])

    arm = add_image(nt, _ptex(which, "arm"), non_color=True)
    sep = nt.nodes.new("ShaderNodeSeparateColor")
    nt.links.new(arm.outputs["Color"], sep.inputs["Color"])
    nt.links.new(sep.outputs["Green"], bsdf.inputs["Roughness"])

    nmap = nt.nodes.new("ShaderNodeNormalMap")
    nmap.inputs["Strength"].default_value = 0.8
    ni = add_image(nt, _ptex(which, "nor_gl"), non_color=True)
    nt.links.new(ni.outputs["Color"], nmap.inputs["Color"])
    nt.links.new(nmap.outputs["Normal"], bsdf.inputs["Normal"])
    return mat


def piece_material(style, side):
    spec = style["pieces"][side]
    if spec.get("raw"):
        return build_original_piece_material("piece_%s" % side, spec["raw"])
    return build_flat_material(
        "piece_%s" % side, spec["color"], spec["rough"], spec.get("metal", 0.0),
        spec.get("coat", 0.0), spec.get("coat_rough", 0.1),
        spec.get("nor_tex"), spec.get("nor_strength", 0.0),
    )


# --------------------------------------------------------------------------
# 棋盘
# --------------------------------------------------------------------------

def build_board(style):
    b = style["board"]
    mat_light = (build_marble_material("board_light", b["light"]["marble"])
                 if "marble" in b["light"]
                 else build_texture_material("board_light", b["light"]))
    mat_dark = (build_marble_material("board_dark", b["dark"]["marble"])
                if "marble" in b["dark"]
                else build_texture_material("board_dark", b["dark"]))

    half = 4.0
    g = b.get("gap", BOARD_GAP) * 0.5
    verts, faces, uv, mat_idx = [], [], [], []
    spec_l, spec_d = b["light"], b["dark"]

    for row in range(8):          # rank 1..8  -> y
        for col in range(8):      # file a..h  -> x
            x0, x1 = -half + col, -half + col + 1
            y0, y1 = -half + row, -half + row + 1
            li = g if col > 0 else 0.0
            ri = g if col < 7 else 0.0
            bi = g if row > 0 else 0.0
            ti = g if row < 7 else 0.0
            i0 = len(verts)
            quad = [(x0 + li, y0 + bi), (x1 - ri, y0 + bi),
                    (x1 - ri, y1 - ti), (x0 + li, y1 - ti)]
            # UV 用格子的理论边界，保证纹理跨格连续
            src = [(x0, y0), (x1, y0), (x1, y1), (x0, y1)]
            light = (col + row) % 2 == 1
            spec = spec_l if light else spec_d
            u0, v0, u1, v1 = spec["uv"]
            for (vx, vy), (sx, sy) in zip(quad, src):
                verts.append((vx, vy, 0.0))
                fx = (sx + half) / 8.0
                fy = (sy + half) / 8.0
                if spec.get("swap"):
                    uv.append((u0 + (u1 - u0) * fy, v0 + (v1 - v0) * fx))
                else:
                    uv.append((u0 + (u1 - u0) * fx, v0 + (v1 - v0) * fy))
            faces.append((i0, i0 + 1, i0 + 2, i0 + 3))
            mat_idx.append(0 if light else 1)

    me = bpy.data.meshes.new("board")
    me.from_pydata(verts, [], faces)
    me.update()
    me.materials.append(mat_light)
    me.materials.append(mat_dark)
    for i, p in enumerate(me.polygons):
        p.material_index = mat_idx[i]
    layer = me.uv_layers.new(name="UVMap")
    for i, d in enumerate(layer.data):
        d.uv = uv[i]
    obj = bpy.data.objects.new("board", me)
    bpy.context.scene.collection.objects.link(obj)

    seam = b["seam"]
    bp = bpy.data.meshes.new("underlay")
    bp.from_pydata([(-half, -half, -0.006), (half, -half, -0.006),
                    (half, half, -0.006), (-half, half, -0.006)], [],
                   [(0, 1, 2, 3)])
    bp.update()
    bp.materials.append(build_flat_material(
        "seam", seam["color"], seam["rough"], seam.get("metal", 0.0),
        seam.get("coat", 0.0)))
    uo = bpy.data.objects.new("underlay", bp)
    bpy.context.scene.collection.objects.link(uo)
    return obj



SHADOW_STRENGTH = 0.70        # 阴影图层最深处的不透明度
SHADOW_GAMMA = 1.05           # >1 让边缘衰减更快
SHADOW_BLUR = 5               # 三次 box blur 的半径（像素），近似高斯
SHADOW_BLUR_PASSES = 3


def _box_blur_1d(a, r, axis):
    if r <= 0:
        return a
    a = np.moveaxis(a, axis, -1)
    n = a.shape[-1]
    cs = np.cumsum(a, axis=-1)
    zero = np.zeros(cs.shape[:-1] + (1,), dtype=cs.dtype)
    cs = np.concatenate([zero, cs], axis=-1)
    hi = np.minimum(np.arange(n) + r + 1, n)
    lo = np.maximum(np.arange(n) - r, 0)
    out = (cs[..., hi] - cs[..., lo]) / (hi - lo)
    return np.moveaxis(out, -1, axis)


def _blur(a, r, passes):
    for _ in range(passes):
        a = _box_blur_1d(a, r, 1)
        a = _box_blur_1d(a, r, 0)
    return a


def _edge_window(h, w, frac=0.07):
    """边缘淡出窗：让阴影在画布四边平滑归零，被裁的地方不会出现硬边。"""
    def ramp(n):
        i = np.minimum(np.arange(n), n - 1 - np.arange(n)).astype(np.float32)
        t = np.clip(i / max(1.0, n * frac), 0.0, 1.0)
        return t * t * (3.0 - 2.0 * t)
    return np.outer(ramp(h), ramp(w))


def finalize_shadow(path, strength=SHADOW_STRENGTH, gamma=SHADOW_GAMMA):
    """把渲染出来的接触阴影重写一遍：RGB 全黑，alpha 柔化后压到 ~0.7。

    Cycles 的 shadow catcher 在棋子正下方给的是 alpha≈1（物理上确实完全挡住了
    光），直接当图层用会黑得像块补丁，边缘也很硬；App 之后还要把阴影放大变淡，
    所以这里先模糊、再压暗，得到一张能直接用的"半透明黑"接触阴影。
    """
    img = bpy.data.images.load(path)
    w, h = img.size
    buf = np.empty(w * h * 4, dtype=np.float32)
    img.pixels.foreach_get(buf)
    src = buf.reshape(h, w, 4)
    alpha = np.clip(src[..., 3], 0.0, 1.0)
    alpha = _blur(alpha, SHADOW_BLUR, SHADOW_BLUR_PASSES)
    alpha = np.clip(alpha, 0.0, 1.0) ** gamma * strength
    alpha = alpha * _edge_window(h, w)
    out = np.zeros((h, w, 4), dtype=np.float32)
    out[..., 3] = alpha
    new = bpy.data.images.new("shadow", width=w, height=h, alpha=True,
                              float_buffer=False)
    new.colorspace_settings.name = "Non-Color"
    new.pixels.foreach_set(out.ravel())
    new.filepath_raw = path
    new.file_format = "PNG"
    new.save()
    bpy.data.images.remove(img)
    bpy.data.images.remove(new)


def render_board(style, out_path, preview=False):
    sc = new_scene(style, 48 if preview else SAMPLES_BOARD, transparent=False)
    sc.render.resolution_x = 512 if preview else BOARD_PX
    sc.render.resolution_y = 512 if preview else BOARD_PX
    build_board(style)
    add_lights(style["lights_board"])

    cam_data = bpy.data.cameras.new("bcam")
    cam_data.type = "ORTHO"
    cam_data.ortho_scale = 8.0
    cam_data.clip_start = 0.1
    cam_data.clip_end = 100.0
    cam = bpy.data.objects.new("bcam", cam_data)
    sc.collection.objects.link(cam)
    cam.location = (0.0, 0.0, 10.0)
    cam.rotation_euler = (0.0, 0.0, 0.0)
    sc.camera = cam

    sc.render.filepath = out_path
    t0 = time.time()
    bpy.ops.render.render(write_still=True)
    log("board %.1fs -> %s" % (time.time() - t0, out_path))


# --------------------------------------------------------------------------
# 棋子
# --------------------------------------------------------------------------

def import_chess_set():
    bpy.ops.import_scene.gltf(filepath=SET_GLTF)
    bpy.context.view_layer.update()
    objs = {o.name: o for o in bpy.data.objects if o.type == "MESH"}
    for o in objs.values():
        o.hide_render = True
    return objs


def base_info(obj):
    """返回 (base_cx, base_cy, z_min, width_x, width_y, height)，模型单位。"""
    mw = obj.matrix_world
    pts = [mw @ v.co for v in obj.data.vertices]
    zmin = min(p.z for p in pts)
    zmax = max(p.z for p in pts)
    thr = zmin + (zmax - zmin) * 0.05
    low = [p for p in pts if p.z <= thr]
    cx = sum(p.x for p in low) / len(low)
    cy = sum(p.y for p in low) / len(low)
    wx = max(p.x for p in pts) - min(p.x for p in pts)
    wy = max(p.y for p in pts) - min(p.y for p in pts)
    return cx, cy, zmin, wx, wy, (zmax - zmin)


_BASE_MATRIX = {}


def place_piece(obj, yaw_deg=0.0):
    if obj.name not in _BASE_MATRIX:
        _BASE_MATRIX[obj.name] = obj.matrix_world.copy()
    obj.matrix_world = _BASE_MATRIX[obj.name]
    cx, cy, zmin, wx, wy, h = base_info(obj)
    k = 1.0 / SQUARE
    mw = obj.matrix_world.copy()
    M = (Matrix.Rotation(math.radians(yaw_deg), 4, "Z")
         @ Matrix.Scale(k, 4)
         @ Matrix.Translation((-cx, -cy, -zmin))
         @ mw)
    obj.matrix_world = M
    obj.hide_render = False
    bpy.context.view_layer.update()
    return dict(base_width_squares=wx / SQUARE, base_depth_squares=wy / SQUARE,
                height_squares=h / SQUARE)


def setup_piece_camera(sc):
    elev = math.radians(CAM_ELEV)
    frame_h = FRAME_W * PX_H / PX_W
    v_off = (0.5 - BASE_Y_FRAC) * frame_h
    z_aim = -v_off / math.cos(elev)
    target = Vector((0.0, 0.0, z_aim))
    loc = target + Vector((0.0, -CAM_DIST * math.cos(elev),
                           CAM_DIST * math.sin(elev)))
    data = bpy.data.cameras.new("pcam")
    data.type = "ORTHO"
    data.sensor_fit = "HORIZONTAL"
    data.ortho_scale = FRAME_W
    data.clip_start = 0.05
    data.clip_end = 200.0
    cam = bpy.data.objects.new("pcam", data)
    sc.collection.objects.link(cam)
    cam.location = loc
    cam.rotation_euler = (math.radians(90.0 - CAM_ELEV), 0.0, 0.0)
    sc.camera = cam
    return cam


def project(cam, sc, co, w=None, h=None):
    from bpy_extras.object_utils import world_to_camera_view
    w = w or sc.render.resolution_x
    h = h or sc.render.resolution_y
    v = world_to_camera_view(sc, cam, Vector(co))
    return v.x * w, (1.0 - v.y) * h


def add_shadow_ground(style):
    me = bpy.data.meshes.new("ground")
    s = 30.0
    me.from_pydata([(-s, -s, 0), (s, -s, 0), (s, s, 0), (-s, s, 0)], [],
                   [(0, 1, 2, 3)])
    me.update()
    mat = make_material("ground")
    bsdf = _principled(mat.node_tree)
    bsdf.inputs["Base Color"].default_value = (1, 1, 1, 1)
    bsdf.inputs["Roughness"].default_value = 1.0
    bsdf.inputs["Specular IOR Level"].default_value = 0.0
    me.materials.append(mat)
    obj = bpy.data.objects.new("ground", me)
    bpy.context.scene.collection.objects.link(obj)
    obj.is_shadow_catcher = True
    obj.hide_render = True
    return obj


def render_pieces(style, out_dir, only=None, preview=False):
    sc = new_scene(style, 40 if preview else SAMPLES_PIECE, transparent=True)
    sc.render.resolution_x = 256 if preview else PX_W
    sc.render.resolution_y = int(round(sc.render.resolution_x * PX_H / PX_W))
    cam = setup_piece_camera(sc)
    add_lights(style["lights_piece"])
    objs = import_chess_set()
    ground = add_shadow_ground(style)

    mats = {side: piece_material(style, side) for side in ("white", "black")}

    # 相机标定：底座中心在图片里的像素 + 一格在图片里的像素宽度
    ax, ay = project(cam, sc, (0, 0, 0))
    bx, _ = project(cam, sc, (1, 0, 0))
    px_per_square = bx - ax
    draw_w = sc.render.resolution_x / px_per_square
    log("anchor (%.1f, %.1f) pxPerSquare %.2f drawWidth %.4f squares"
        % (ax, ay, px_per_square, draw_w))

    anchors = {
        "style": style["label"],
        "imageWidth": sc.render.resolution_x,
        "imageHeight": sc.render.resolution_y,
        "pxPerSquare": round(px_per_square, 3),
        "drawWidthSquares": round(draw_w, 4),
        "camera": {
            "elevationDeg": CAM_ELEV,
            "distanceSquares": CAM_DIST,
            "projection": "ortho",
            "frameWidthSquares": FRAME_W,
        },
        "notes": ("drawWidthSquares 是整张图相对格子宽度的建议绘制宽度；"
                  "把图片按这个宽度缩放后，anchor 像素落在格子中心偏下的位置，"
                  "各棋子的大小比例就是真实比例。"),
        "pieces": {},
    }
    os.makedirs(os.path.join(out_dir, "pieces"), exist_ok=True)

    for key in ["wK", "wQ", "wR", "wB", "wN", "wP",
                "bK", "bQ", "bR", "bB", "bN", "bP"]:
        if only and key != only:
            continue
        side = "white" if key[0] == "w" else "black"
        obj = objs[PIECE_OBJ[key]]
        obj.data.materials.clear()
        obj.data.materials.append(mats[side])
        yaw = 0.0
        if key[1] == "N":
            # chess_set 里黑马是白马的 180° 版本（两只马朝向相反），
            # 黑马多转 180° 才能和白马朝向一致。
            yaw = style["knight_yaw"] + (180.0 if key[0] == "b" else 0.0)
        info = place_piece(obj, yaw)
        path = os.path.join(out_dir, "pieces", key + ".png")
        sc.render.filepath = path
        t0 = time.time()
        bpy.ops.render.render(write_still=True)
        log("%s %.1fs  base %.3f x %.3f sq, h %.3f sq -> %s"
            % (key, time.time() - t0, info["base_width_squares"],
               info["base_depth_squares"], info["height_squares"], path))
        anchors["pieces"][key] = {
            "anchor": [round(ax, 2), round(ay, 2)],
            "drawWidthRatio": round(draw_w, 4),
            "baseWidthSquares": round(info["base_width_squares"], 4),
            "heightSquares": round(info["height_squares"], 4),
        }

        # --- 接触阴影 ---
        obj.visible_camera = False
        ground.hide_render = False
        spath = os.path.join(out_dir, "pieces", "shadow_%s.png" % key[1])
        sc.render.filepath = spath
        t0 = time.time()
        bpy.ops.render.render(write_still=True)
        finalize_shadow(spath)
        log("shadow_%s %.1fs -> %s" % (key[1], time.time() - t0, spath))
        obj.visible_camera = True
        ground.hide_render = True
        obj.hide_render = True

    if not only:
        with open(os.path.join(out_dir, "pieces", "anchors.json"), "w") as f:
            json.dump(anchors, f, indent=2, ensure_ascii=False)
        log("anchors.json written")


def probe_knights(style, out_dir, yaws=(0.0,)):
    """把马在不同 yaw 下渲出来，人工确认马头朝哪边。"""
    sc = new_scene(style, 32, transparent=True)
    sc.render.resolution_x = 220
    sc.render.resolution_y = 292
    setup_piece_camera(sc)
    add_lights(style["lights_piece"])
    objs = import_chess_set()
    mats = {s: piece_material(style, s) for s in ("white", "black")}
    os.makedirs(out_dir, exist_ok=True)
    for key in ("wN", "bN"):
        for name in (PIECE_OBJ[key], KNIGHT_ALT[key]):
            obj = objs[name]
            obj.data.materials.clear()
            obj.data.materials.append(mats["white" if key[0] == "w" else "black"])
            for yaw in yaws:
                place_piece(obj, yaw)
                sc.render.filepath = os.path.join(
                    out_dir, "probe_%s_%s_%d.png" % (key, name[-2:], int(yaw)))
                bpy.ops.render.render(write_still=True)
            obj.hide_render = True
    log("knight probe done")


# --------------------------------------------------------------------------
# main
# --------------------------------------------------------------------------

def main():
    argv = sys.argv
    argv = argv[argv.index("--") + 1:] if "--" in argv else []
    p = argparse.ArgumentParser()
    p.add_argument("--style", default="a", choices=sorted(STYLES))
    p.add_argument("--out", default=None)
    p.add_argument("--only", default=None)
    p.add_argument("--preview", action="store_true")
    p.add_argument("--board-only", action="store_true")
    p.add_argument("--pieces-only", action="store_true")
    p.add_argument("--knight-probe", action="store_true")
    p.add_argument("--yaws", default="0")
    args = p.parse_args(argv)

    style = STYLES[args.style]
    out = args.out or os.path.join(CACHE, "out", args.style)
    os.makedirs(out, exist_ok=True)
    t0 = time.time()
    log("style %s -> %s" % (args.style, out))

    if args.knight_probe:
        probe_knights(style, os.path.join(out, "probe"),
                      [float(v) for v in args.yaws.split(",")])
    else:
        if not args.pieces_only:
            render_board(style, os.path.join(out, "board.png"), args.preview)
        if not args.board_only:
            render_pieces(style, out, args.only, args.preview)

    log("done in %.1fs" % (time.time() - t0))


if __name__ == "__main__":
    main()
