#!/usr/bin/env python3
"""
离线描边算法检查（非 jar 环境 · 纯 Python 复刻 · AI 可读轮廓数据）。

不启动游戏、不构建 jar，仅靠仓库源码与 PNG 贴图回答三个问题：

1. **算法是否正确**：从 `OutlineRenderer.java` 源码校验描边算法不变量
   （厚度位移、4 对角平移、形状纹理烘焙、色相混合上限、ABGR 打包方向、
   曝光压暗、alpha 阈值……），任何一项被改动即报 error；
2. **是否有不支持渲染**：静态扫描 mixin / 派发链，输出渲染路径支持矩阵
   （GUI 扁平/3D/BEWLR、手持、掉落物、展示框、盔甲、鞘翅、投掷三叉戟、
   TaCZ、Geo、捕获……）与已知跳过条件；
3. **外形是否贴合、颜色是否一致**：用纯 Python 复刻扁平描边算法
   （`computeEdgeField` → `bakeShapeTexture` → 4 对角平移合成），
   对贴图输出 **AI 可读** 的轮廓数据（ASCII 网格 + 颜色图例 + 指标 + 判定），
   不依赖 AI 读图。

AI 读图能力弱，因此本工具的输出全部是文本/JSON：
- `ascii.body` / `ascii.composite` / `ascii.color_map` 逐格描述轮廓；
- `metrics` 给出贴合度/填充率/连通性等可判定数值；
- `checks` 给出 ok / warn / error 结论与原因。

用法：

    python tools/check_outline_algorithm.py                        # 源码不变量 + 路径矩阵 + 内置合成用例
    python tools/check_outline_algorithm.py --texture a.png        # 再加一张贴图的离线模拟（单张默认带 ASCII）
    python tools/check_outline_algorithm.py -t run\\tex\\sword.png --ascii --mix 100
    python tools/check_outline_algorithm.py -t 贴图目录 --json --out outline.json
    python tools/check_outline_algorithm.py --skip-selftest        # 只看源码

退出码：0 通过（可含 warn）· 1 存在 error（算法不变量破坏 / 路径缺失 / 轮廓异常）· 2 环境问题。
"""

from __future__ import annotations

import argparse
import json
import math
import os
import re
import sys
from collections import deque
from dataclasses import dataclass
from typing import Optional

import verify_common as vc


# ==================================================================
# 一、算法规格常量（与 AGENTS.md 铁律 3.5 / OutlineRenderer 对齐）
# ==================================================================

#: 厚度缩放系数（OutlineRenderer.THICKNESS_SCALE）
THICKNESS_SCALE = 0.5
#: 厚度基准贴图边长（OutlineRenderer.BASE_TEXELS）
BASE_TEXELS = 16.0
#: 扁平形状纹理超采样倍率（OutlineRenderer.FLAT_SHAPE_UPSCALE）
FLAT_SHAPE_UPSCALE = 4
#: 4 个对角平移方向（OutlineRenderer.DIAG_OFFSETS）
DIAG_OFFSETS = ((1, 1), (1, -1), (-1, 1), (-1, -1))
#: 色相混合强度上限（OutlineRenderer.HUE_MIX_STRENGTH_MAX）
HUE_MIX_STRENGTH_MAX = 0.70
#: 灰色像素保护阈值（mixHue：pixelHsl[1] < 0.15 不掺入）
HUE_MIX_MIN_SATURATION = 0.15
#: 硬切 alpha 门槛（OutlineRenderer.BINARY_ALPHA_MIN）
BINARY_ALPHA_MIN = 32
#: 距离场影响半径下限与除数（mixRange = max(1.5, max(w,h)/8)）
MIX_RANGE_MIN = 1.5
MIX_RANGE_DIVISOR = 8.0
#: 外缘不透明度系数（opacityOuter = opacityInner * 0.4）
OPACITY_OUTER_FACTOR = 0.4
#: 曝光压暗系数（exposureScale = 0.35 + 0.65 * luma）
EXPOSURE_BASE = 0.35
EXPOSURE_GAIN = 0.65
#: 配置默认描边色（Config.defaultColor = "FFC0CB"）
DEFAULT_COLOR = (255, 192, 203)
#: 判定阈值：并集填充率 ≥ 此值视为退化成包围盒矩形
SOLID_UNION_FILL = 0.95
#: 判定阈值：边界覆盖率 ≥ 此值视为描边贴合
HUG_COVERAGE_MIN = 0.90
#: ASCII 网格最大边长（超过则按块降采样）
DEFAULT_ASCII_SIZE = 48

#: 源码根（mod 包）
MOD_JAVA = os.path.join(vc.MOD_ROOT)
#: 描边算法源码（不变量检查对象）
RENDERER_JAVA = os.path.join(vc.OUTLINE_DIR, "OutlineRenderer.java")


# ==================================================================
# 二、颜色公式（与 OutlineRenderer 同公式）
# ==================================================================


def java_round(value: float) -> int:
    """Java `Math.round(float)` 语义（正数 floor(x+0.5)，区别于 Python 银行家舍入）。

    :param value: 待取整浮点数
    :return: 取整结果
    """
    return math.floor(value + 0.5)


def rgb_to_hsl(r: int, g: int, b: int) -> tuple[float, float, float]:
    """RGB(0..255) → HSL(各 0..1)，与 OutlineRenderer.rgbToHsl 同公式。

    :param r: 红通道 0..255
    :param g: 绿通道 0..255
    :param b: 蓝通道 0..255
    :return: (H, S, L)，各 0..1
    """
    rf, gf, bf = r / 255.0, g / 255.0, b / 255.0
    mx = max(rf, gf, bf)
    mn = min(rf, gf, bf)
    light = (mx + mn) / 2.0
    if mx == mn:
        return 0.0, 0.0, light
    delta = mx - mn
    sat = delta / (2.0 - mx - mn) if light > 0.5 else delta / (mx + mn)
    if mx == rf:
        hue = (gf - bf) / delta + (6.0 if gf < bf else 0.0)
    elif mx == gf:
        hue = (bf - rf) / delta + 2.0
    else:
        hue = (rf - gf) / delta + 4.0
    return hue / 6.0, sat, light


def hue_to_rgb(p: float, q: float, t: float) -> float:
    """HSL→RGB 单通道辅助（与 OutlineRenderer.hueToRgb 同公式）。

    :param p: 暗端分量
    :param q: 亮端分量
    :param t: 色相位置（可超出 0..1，内部回绕）
    :return: 单通道 0..1
    """
    tt = t
    if tt < 0.0:
        tt += 1.0
    if tt > 1.0:
        tt -= 1.0
    if tt < 1.0 / 6.0:
        return p + (q - p) * 6.0 * tt
    if tt < 0.5:
        return q
    if tt < 2.0 / 3.0:
        return p + (q - p) * (2.0 / 3.0 - tt) * 6.0
    return p


def hsl_to_rgb(h: float, s: float, light: float) -> tuple[int, int, int]:
    """HSL(0..1) → RGB(0..255)，与 OutlineRenderer.hslToRgb 同公式。

    :param h: 色相 0..1
    :param s: 饱和度 0..1
    :param light: 亮度 0..1
    :return: (R, G, B)，各 0..255
    """
    if s == 0.0:
        v = java_round(light * 255.0)
        return v, v, v
    q = light * (1.0 + s) if light < 0.5 else light + s - light * s
    p = 2.0 * light - q
    return (
        java_round(hue_to_rgb(p, q, h + 1.0 / 3.0) * 255.0),
        java_round(hue_to_rgb(p, q, h) * 255.0),
        java_round(hue_to_rgb(p, q, h - 1.0 / 3.0) * 255.0),
    )


def mix_hue(br: int, bg: int, bb: int, pr: int, pg: int, pb: int,
            strength: float) -> tuple[int, int, int]:
    """色相混合（与 OutlineRenderer.mixHue 同公式）。

    描边色与物品像素都转 HSL，色相沿最短弧按 strength 插值（上限 0.70），
    S/L 恒取描边色；物品像素饱和度过低（<0.15）时返回纯描边色。

    :param br: 描边色 R
    :param bg: 描边色 G
    :param bb: 描边色 B
    :param pr: 物品像素 R
    :param pg: 物品像素 G
    :param pb: 物品像素 B
    :param strength: 混合强度 0..1
    :return: 混合后的 (R, G, B)
    """
    oh, osat, olight = rgb_to_hsl(br, bg, bb)
    ph, psat, _ = rgb_to_hsl(pr, pg, pb)
    if psat < HUE_MIX_MIN_SATURATION or strength <= 0.0:
        return br, bg, bb
    k = min(strength, HUE_MIX_STRENGTH_MAX)
    dh = ph - oh
    if dh > 0.5:
        dh -= 1.0
    elif dh < -0.5:
        dh += 1.0
    hue = (oh + dh * k + 1.0) % 1.0
    return hsl_to_rgb(hue, osat, olight)


def hex_of(rgb: tuple[int, int, int]) -> str:
    """RGB → `#RRGGBB` 文本。

    :param rgb: (R, G, B)
    :return: 十六进制颜色文本
    """
    return f"#{rgb[0]:02X}{rgb[1]:02X}{rgb[2]:02X}"


def parse_hex_color(text: str) -> Optional[tuple[int, int, int]]:
    """解析 `RRGGBB` / `#RRGGBB` 颜色。

    :param text: 颜色文本
    :return: (R, G, B)；非法返回 None
    """
    value = text.strip().lstrip("#")
    if len(value) != 6:
        return None
    try:
        return int(value[0:2], 16), int(value[2:4], 16), int(value[4:6], 16)
    except ValueError:
        return None


# ==================================================================
# 三、贴图载入（ImageIO 等价：Pillow 读 RGBA + mcmeta 首帧裁剪）
# ==================================================================


@dataclass
class TextureData:
    """载入后的贴图像素与格式信息（帧 0 已裁剪）。

    :param path: 贴图路径
    :param width: 帧宽（像素）
    :param height: 帧高（像素）
    :param pixels: 逐像素 RGBA，行优先（长度 = width * height）
    :param png_info: PNG 原始分块信息；解析失败为 None
    :param anim_frames: 动画帧数（非序列图为 1）
    :param anim_frame_size: 单帧尺寸 (宽, 高)
    :param source_size: 原图尺寸 (宽, 高)
    """

    path: str
    width: int
    height: int
    pixels: list[tuple[int, int, int, int]]
    png_info: Optional[vc.PngInfo]
    anim_frames: int
    anim_frame_size: tuple[int, int]
    source_size: tuple[int, int]


def _animation_info(path: str, width: int, height: int) -> tuple[int, int, int, int]:
    """解析 `.png.mcmeta`（与 `cropAnimationFrame0` 同口径）。

    :param path: PNG 文件路径
    :param width: 原图宽
    :param height: 原图高
    :return: (帧宽, 帧高, 首帧索引, 帧数)；非动画返回 (width, height, 0, 1)
    """
    meta_path = path + ".mcmeta"
    if not os.path.isfile(meta_path):
        return width, height, 0, 1
    try:
        with open(meta_path, "r", encoding="utf-8-sig") as fh:
            meta = json.load(fh)
    except (OSError, ValueError):
        return width, height, 0, 1
    anim = meta.get("animation")
    if not isinstance(anim, dict):
        return width, height, 0, 1
    fw = int(anim.get("width", width) or width)
    fh = int(anim.get("height", width) or width)  # 缺省方帧：帧高 = 图宽
    if fw <= 0 or fh <= 0 or fw > width or fh > height:
        return width, height, 0, 1
    frame_index = 0
    frames = anim.get("frames")
    if isinstance(frames, list) and frames:
        first = frames[0]
        if isinstance(first, dict):
            frame_index = int(first.get("index", 0) or 0)
        elif isinstance(first, (int, float)):
            frame_index = int(first)
    frame_count = max(1, height // fh)
    return fw, fh, frame_index, frame_count


def load_texture(path: str) -> TextureData:
    """载入贴图（RGBA + PNG 结构 + mcmeta 首帧裁剪）。

    :param path: PNG 文件路径
    :return: TextureData
    :raises RuntimeError: Pillow 缺失或解码失败
    """
    img = vc.load_rgba(path)
    src_w, src_h = img.size
    with open(path, "rb") as fh:
        png_info = vc.parse_png(fh.read())
    fw, fh, frame_index, frame_count = _animation_info(path, src_w, src_h)
    if frame_count > 1 or (fw, fh) != (src_w, src_h):
        y0 = frame_index * fh
        if y0 + fh > src_h:
            y0 = 0
        img = img.crop((0, y0, fw, y0 + fh))
    w, h = img.size
    pixels = list(img.getdata())
    return TextureData(path, w, h, pixels, png_info, frame_count, (fw, fh), (src_w, src_h))


# ==================================================================
# 四、算法模拟：距离场 → 形状纹理烘焙 → 4 对角合成
# ==================================================================


@dataclass
class SimParams:
    """模拟参数（默认值对应 Config 默认：厚度 1.0 / 不透明度 50%）。

    :param color: 描边色 (R, G, B)
    :param thickness: 描边厚度（相对物品宽度）
    :param mix_strength: 混色强度 0..100（仅光影 fallback 世界路径生效）
    :param opacity: 描边不透明度 10..100（剪影外沿；向物品内侧渐隐到 值 × 0.4；仅 translucent）
    :param binary_alpha: true = 展示框硬切（alpha 二值化）
    :param reduce: true = 按贴图平均亮度压暗（独立纹理路径；扁平路径恒 false）
    :param translucent: true = 半透明渐隐风格（内置轮廓包「半透明轮廓」）；
                        false = 实心（alpha = 贴图原值，不乘系数不渐隐，命令行 --solid）
    """

    color: tuple[int, int, int] = DEFAULT_COLOR
    thickness: float = 1.0
    mix_strength: float = 0.0
    opacity: float = 50.0
    binary_alpha: bool = False
    reduce: bool = False
    translucent: bool = True

    def mix_q(self) -> int:
        """混色强度量化档位（0..10，10% 一档）。

        :return: 量化后的整数档位
        """
        return int(java_round(max(0.0, min(100.0, self.mix_strength)) / 10.0))

    def opacity_q(self) -> int:
        """不透明度量化档位（0..10，10% 一档）：0 = 实心哨兵（非半透明轮廓包）。

        :return: 量化后的整数档位
        """
        if not self.translucent:
            return 0
        return int(java_round(max(10.0, min(100.0, self.opacity)) / 10.0))


@dataclass
class BakedShape:
    """形状纹理烘焙结果（与 bakeShapeTexture 逐像素同公式）。

    :param width: 宽
    :param height: 高
    :param dist: 混色距离场（computeEdgeField：每像素到最近不透明像素的曼哈顿距离）
    :param fade_dist: alpha 渐隐距离场（computeInteriorEdgeField：轮廓边缘=0，向内部递增）
    :param nearest: 最近不透明像素索引（-1 = 无）
    :param rgb: 烘焙后 RGB
    :param alpha: 烘焙后 alpha（0..255）
    :param mix_range: 距离场影响半径
    :param opacity_inner: 内缘不透明度
    :param opacity_outer: 外缘不透明度
    :param mix_scale: 混色强度 0..1
    :param color_scale: 纯色曝光系数
    :param pure_rgb: 纯色路径烘焙出的 RGB
    :param luma: 贴图平均亮度（-1 = 未计算/失败）
    """

    width: int
    height: int
    dist: list[int]
    fade_dist: list[int]
    nearest: list[int]
    rgb: list[tuple[int, int, int]]
    alpha: list[int]
    mix_range: float
    opacity_inner: float
    opacity_outer: float
    mix_scale: float
    color_scale: float
    pure_rgb: tuple[int, int, int]
    luma: float


@dataclass
class Composite:
    """4 对角平移合成的扁平描边结果（含 padding 网格）。

    :param width: 网格宽（含 padding）
    :param height: 网格高（含 padding）
    :param pad: 四周 padding（texel）
    :param dx: 水平平移（texel）
    :param dy: 垂直平移（texel）
    :param alpha: 合成后 alpha（0..255 浮点）
    :param rgb: 合成后 RGB
    :param body: 本体掩码（本体后画覆盖中心）
    :param visible: 可见描边掩码（合成有 alpha 且非本体）
    """

    width: int
    height: int
    pad: int
    dx: float
    dy: float
    alpha: list[list[float]]
    rgb: list[list[tuple[int, int, int]]]
    body: list[list[bool]]
    visible: list[list[bool]]


def compute_edge_field(alpha: list[int], w: int, h: int) -> tuple[list[int], list[int]]:
    """复刻 `computeEdgeField`：4 邻接 BFS 距离场 + 最近轮廓像素索引。

    :param alpha: 逐像素 alpha（行优先，长度 w*h）
    :param w: 宽
    :param h: 高
    :return: (dist, nearest)；无任何不透明像素时 dist 为大值、nearest 全 -1
    """
    inf = 1 << 30
    dist = [inf] * (w * h)
    nearest = [-1] * (w * h)
    queue: deque[int] = deque()
    for idx, a in enumerate(alpha):
        if a > 0:
            dist[idx] = 0
            nearest[idx] = idx
            queue.append(idx)
    while queue:
        idx = queue.popleft()
        cx, cy = idx % w, idx // w
        base = dist[idx] + 1
        for nx, ny in ((cx - 1, cy), (cx + 1, cy), (cx, cy - 1), (cx, cy + 1)):
            if 0 <= nx < w and 0 <= ny < h:
                ni = ny * w + nx
                if dist[ni] > base:
                    dist[ni] = base
                    nearest[ni] = nearest[idx]
                    queue.append(ni)
    return dist, nearest


def compute_interior_edge_field(alpha: list[int], w: int, h: int) -> list[int]:
    """复刻 `computeInteriorEdgeField`：alpha 渐隐专用的「轮廓边缘向内」距离场。

    种子 = 不透明且（4 邻接透明或位于贴图边界）的像素，dist=0；仅在不透明像素内
    向内部 BFS（4 邻接曼哈顿）；透明像素不参与。

    :param alpha: 逐像素 alpha（行优先，长度 w*h）
    :param w: 宽
    :param h: 高
    :return: 距离数组（轮廓边缘=0，向内递增；全透明贴图无种子，值为大数）
    """
    inf = 1 << 30
    dist = [inf] * (w * h)
    queue: deque[int] = deque()
    for y in range(h):
        for x in range(w):
            idx = y * w + x
            if alpha[idx] <= 0:
                continue
            if x == 0 or y == 0 or x == w - 1 or y == h - 1:
                boundary = True
            else:
                boundary = (alpha[idx - 1] == 0 or alpha[idx + 1] == 0
                            or alpha[idx - w] == 0 or alpha[idx + w] == 0)
            if boundary:
                dist[idx] = 0
                queue.append(idx)
    while queue:
        idx = queue.popleft()
        cx, cy = idx % w, idx // w
        base = dist[idx] + 1
        for nx, ny in ((cx - 1, cy), (cx + 1, cy), (cx, cy - 1), (cx, cy + 1)):
            if 0 <= nx < w and 0 <= ny < h:
                ni = ny * w + nx
                if alpha[ni] > 0 and dist[ni] > base:
                    dist[ni] = base
                    queue.append(ni)
    return dist


def average_luma(pixels: list[tuple[int, int, int, int]], w: int, h: int) -> float:
    """平均感知亮度（复刻 `averageLuma`：Rec.601 按 alpha 加权，输出 0..1）。

    :param pixels: 逐像素 RGBA
    :param w: 宽
    :param h: 高
    :return: 0..1 的亮度；全透明返回 -1
    """
    step = max(1, (w * h) // 4096)
    total = 0
    count = 0
    for y in range(0, h, step):
        for x in range(0, w, step):
            r, g, b, a = pixels[y * w + x]
            if a == 0:
                continue
            total += (299 * r + 587 * g + 114 * b) * a
            count += a
    if count == 0:
        return -1.0
    return total / (count * 1000.0 * 255.0)


def exposure_scale(luma: float) -> float:
    """纯色描边曝光压暗系数（复刻 `exposureScale`，输出 0.35..1.0）。

    :param luma: 平均亮度 0..1；-1 表示无法读取（不压暗）
    :return: 曝光系数
    """
    if luma < 0.0:
        return 1.0
    return EXPOSURE_BASE + EXPOSURE_GAIN * luma


def flat_offset_texels(thickness: float, w: int, h: int) -> tuple[float, float]:
    """扁平描边对角平移量换算到贴图 texel（复刻 `flatOutlineOffset` × 贴图边长）。

    模型空间 `t = thickness × 0.5 / 16`（线性，2026-12-19 已取消 1 texel 下限；
    亚 texel 采样发虚由形状纹理 FLAT_SHAPE_UPSCALE× 最近邻超采样解决）；贴图 1 个
    模型单位对应 w×h texel，故 texel 位移 = t × (w, h)。

    :param thickness: 描边厚度
    :param w: 贴图宽
    :param h: 贴图高
    :return: (dx, dy) texel 位移
    """
    if thickness <= 0.0:
        return 0.0, 0.0
    t = thickness * THICKNESS_SCALE / BASE_TEXELS
    return t * w, t * h


def bake_shape(tex: TextureData, params: SimParams) -> BakedShape:
    """形状纹理烘焙（复刻 `shapeTexture` + `bakeShapeTexture` 的逐像素规则）。

    :param tex: 贴图数据
    :param params: 模拟参数
    :return: BakedShape
    """
    w, h = tex.width, tex.height
    alpha = [p[3] for p in tex.pixels]
    dist, nearest = compute_edge_field(alpha, w, h)
    fade_dist = compute_interior_edge_field(alpha, w, h)
    mix_range = max(MIX_RANGE_MIN, max(w, h) / MIX_RANGE_DIVISOR)
    opacity_inner = params.opacity_q() / 10.0
    opacity_outer = opacity_inner * OPACITY_OUTER_FACTOR
    mix_scale = params.mix_q() / 10.0
    base_r, base_g, base_b = params.color
    luma = average_luma(tex.pixels, w, h) if params.reduce else -1.0
    color_scale = (exposure_scale(luma)
                   if params.reduce and params.color != (255, 255, 255) else 1.0)
    pure = (int(base_r * color_scale), int(base_g * color_scale), int(base_b * color_scale))
    rgb: list[tuple[int, int, int]] = [pure] * (w * h)
    baked_a = [0] * (w * h)
    for idx in range(w * h):
        a = alpha[idx]
        d = dist[idx]
        baked_a[idx] = _baked_alpha(a, fade_dist[idx], mix_range, opacity_inner, opacity_outer,
                                    params.binary_alpha)
        if mix_scale > 0.0:
            strength = mix_scale * (1.0 - min(1.0, d / mix_range))
            ni = nearest[idx]
            hue = tex.pixels[ni] if ni >= 0 else tex.pixels[idx]
            rgb[idx] = mix_hue(base_r, base_g, base_b, hue[0], hue[1], hue[2], strength)
    return BakedShape(w, h, dist, fade_dist, nearest, rgb, baked_a, mix_range,
                      opacity_inner, opacity_outer, mix_scale, color_scale, pure, luma)


def _baked_alpha(a: int, dist: int, mix_range: float, inner: float, outer: float,
                 binary: bool) -> int:
    """单像素烘焙 alpha（复刻 bakeShapeTexture 的 alpha 分支）。

    :param a: 源 alpha
    :param dist: 渐隐距离（轮廓边缘=0，向物品内部递增）
    :param mix_range: 距离场影响半径
    :param inner: 剪影外沿不透明度（0 = 实心，不渐隐）
    :param outer: 内侧不透明度
    :param binary: true = 硬切二值化
    :return: 烘焙后 alpha 0..255
    """
    if binary:
        return 0xFF if a >= BINARY_ALPHA_MIN else 0
    if a <= 0:
        return 0
    if inner <= 0.0:
        return a  # 实心风格：不乘系数、不渐隐（贴图原 alpha）
    fade = min(1.0, dist / mix_range)
    k = inner + (outer - inner) * fade
    return java_round(a * k)


def compose_flat(baked: BakedShape, body_alpha: list[int], w: int, h: int,
                 dx: float, dy: float) -> Composite:
    """4 对角平移合成（复刻 renderFlatOutlineShape：4 份形状纹理拷贝叠加，本体后画覆盖）。

    2026-12-19：形状纹理经 FLAT_SHAPE_UPSCALE× 最近邻超采样，亚 texel 位移（取消
    1 texel 位移下限后的 thickness<2）在子像素网格上模拟（位移量化到
    1/FLAT_SHAPE_UPSCALE texel），再归并回原始 texel 网格输出指标。

    :param baked: 烘焙后的形状纹理
    :param body_alpha: 源贴图 alpha（行优先）
    :param w: 贴图宽
    :param h: 贴图高
    :param dx: 水平平移（texel）
    :param dy: 垂直平移（texel）
    :return: Composite（含 padding 网格，原 texel 粒度）
    """
    f = FLAT_SHAPE_UPSCALE
    pad = max(1, int(math.ceil(max(dx, dy))))
    # 子像素网格（超采样形状纹理）尺寸
    sw, sh = w * f, h * f
    spad = pad * f
    sgw, sgh = sw + 2 * spad, sh + 2 * spad
    # 1) 烘焙结果最近邻展开到子像素网格（与 upsampleNearest 语义一致）
    s_alpha = [0] * (sw * sh)
    s_rgb = [(0, 0, 0)] * (sw * sh)
    for idx, a in enumerate(baked.alpha):
        if a <= 0:
            continue
        x, y = idx % w, idx // w
        rgb = baked.rgb[idx]
        for v in range(f):
            for u in range(f):
                si = (y * f + v) * sw + (x * f + u)
                s_alpha[si] = a
                s_rgb[si] = rgb
    # 2) 4 对角平移叠加（子像素单位；位移四舍五入到 1/f texel）
    acc_a = [0.0] * (sgw * sgh)
    acc_r = [0.0] * (sgw * sgh)
    acc_g = [0.0] * (sgw * sgh)
    acc_b = [0.0] * (sgw * sgh)
    opaque = [i for i, a in enumerate(s_alpha) if a > 0]
    for sx, sy in DIAG_OFFSETS:
        ox = int(math.floor(-sx * dx * f + 0.5))
        oy = int(math.floor(-sy * dy * f + 0.5))
        for idx in opaque:
            gx = (idx % sw) + spad - ox
            gy = (idx // sw) + spad - oy
            if not (0 <= gx < sgw and 0 <= gy < sgh):
                continue
            a_in = s_alpha[idx] / 255.0
            di = gy * sgw + gx
            a_acc = acc_a[di]
            new_a = a_in + a_acc * (1.0 - a_in)
            r0, g0, b0 = s_rgb[idx]
            acc_r[di] = (r0 * a_in + acc_r[di] * a_acc * (1.0 - a_in)) / new_a
            acc_g[di] = (g0 * a_in + acc_g[di] * a_acc * (1.0 - a_in)) / new_a
            acc_b[di] = (b0 * a_in + acc_b[di] * a_acc * (1.0 - a_in)) / new_a
            acc_a[di] = new_a
    # 3) 子像素可见性并归并回原 texel 网格（任一子像素可见 → 该 texel 可见）
    gw, gh = w + 2 * pad, h + 2 * pad
    body = [[body_alpha[(gy - pad) * w + (gx - pad)] > 0
             if pad <= gx < pad + w and pad <= gy < pad + h else False
             for gx in range(gw)] for gy in range(gh)]
    alpha: list[list[float]] = []
    rgb: list[list[tuple[int, int, int]]] = []
    visible: list[list[bool]] = []
    for gy in range(gh):
        row_a: list[float] = []
        row_rgb: list[tuple[int, int, int]] = []
        row_vis: list[bool] = []
        for gx in range(gw):
            is_body = body[gy][gx]
            best_a = 0.0
            best_rgb = (0, 0, 0)
            vis = False
            for v in range(f):
                sy_ = (gy - pad) * f + v + spad
                for u in range(f):
                    sx_ = (gx - pad) * f + u + spad
                    if not (0 <= sx_ < sgw and 0 <= sy_ < sgh):
                        continue
                    di = sy_ * sgw + sx_
                    a_val = acc_a[di] * 255.0
                    if a_val > best_a:
                        best_a = a_val
                        best_rgb = (java_round(acc_r[di]), java_round(acc_g[di]),
                                    java_round(acc_b[di]))
                    if a_val > 0.0 and not is_body:
                        vis = True
            row_a.append(best_a)
            row_rgb.append(best_rgb if best_a > 0.0 else (0, 0, 0))
            row_vis.append(vis)
        alpha.append(row_a)
        rgb.append(row_rgb)
        visible.append(row_vis)
    return Composite(gw, gh, pad, dx, dy, alpha, rgb, body, visible)


# ==================================================================
# 五、指标与检查
# ==================================================================


@dataclass
class Check:
    """一条检查结论。

    :param id: 检查项标识
    :param level: ok / warn / error
    :param message: 结论说明
    :param evidence: 证据位置（文件:行号）
    """

    id: str
    level: str
    message: str
    evidence: str = ""

    def to_dict(self) -> dict:
        """转成 JSON 友好字典。

        :return: 字典
        """
        return {"id": self.id, "level": self.level, "message": self.message,
                "evidence": self.evidence}


def _chebyshev_distance(mask: list[list[bool]], gw: int, gh: int) -> list[list[int]]:
    """到最近 True 格子的切比雪夫距离（两趟 chamfer 扫描，与 8 邻接 BFS 等价）。

    :param mask: 布尔网格
    :param gw: 宽
    :param gh: 高
    :return: 距离网格（无源为大值）
    """
    inf = 1 << 30
    dist = [0 if mask[y][x] else inf for y in range(gh) for x in range(gw)]
    for y in range(gh):
        base = y * gw
        prev = base - gw
        for x in range(gw):
            i = base + x
            d = dist[i]
            if x > 0 and dist[i - 1] + 1 < d:
                d = dist[i - 1] + 1
            if y > 0:
                if dist[prev + x] + 1 < d:
                    d = dist[prev + x] + 1
                if x > 0 and dist[prev + x - 1] + 1 < d:
                    d = dist[prev + x - 1] + 1
                if x + 1 < gw and dist[prev + x + 1] + 1 < d:
                    d = dist[prev + x + 1] + 1
            dist[i] = d
    for y in range(gh - 1, -1, -1):
        base = y * gw
        nxt = base + gw
        for x in range(gw - 1, -1, -1):
            i = base + x
            d = dist[i]
            if x + 1 < gw and dist[i + 1] + 1 < d:
                d = dist[i + 1] + 1
            if y + 1 < gh:
                if dist[nxt + x] + 1 < d:
                    d = dist[nxt + x] + 1
                if x + 1 < gw and dist[nxt + x + 1] + 1 < d:
                    d = dist[nxt + x + 1] + 1
                if x > 0 and dist[nxt + x - 1] + 1 < d:
                    d = dist[nxt + x - 1] + 1
            dist[i] = d
    return [dist[y * gw:(y + 1) * gw] for y in range(gh)]


def _body_boundary(body: list[list[bool]], gw: int, gh: int) -> list[tuple[int, int]]:
    """本体边界格（4 邻接存在非本体或越界）。

    :param body: 本体掩码网格
    :param gw: 宽
    :param gh: 高
    :return: 边界格坐标列表
    """
    out: list[tuple[int, int]] = []
    for y in range(gh):
        row = body[y]
        up = body[y - 1] if y > 0 else None
        down = body[y + 1] if y + 1 < gh else None
        for x in range(gw):
            if not row[x]:
                continue
            if (x == 0 or not row[x - 1] or x == gw - 1 or not row[x + 1]
                    or up is None or not up[x] or down is None or not down[x]):
                out.append((x, y))
    return out


def _components(mask: list[list[bool]], gw: int, gh: int) -> int:
    """8 邻接连通块数量。

    :param mask: 布尔网格
    :param gw: 宽
    :param gh: 高
    :return: 连通块数
    """
    seen = [False] * (gw * gh)
    count = 0
    for y in range(gh):
        row = mask[y]
        base = y * gw
        for x in range(gw):
            i = base + x
            if not row[x] or seen[i]:
                continue
            count += 1
            seen[i] = True
            stack = [i]
            while stack:
                cur = stack.pop()
                cx, cy = cur % gw, cur // gw
                for ny in range(max(0, cy - 1), min(gh - 1, cy + 1) + 1):
                    nrow = ny * gw
                    mrow = mask[ny]
                    for nx in range(max(0, cx - 1), min(gw - 1, cx + 1) + 1):
                        ni = nrow + nx
                        if mrow[nx] and not seen[ni]:
                            seen[ni] = True
                            stack.append(ni)
    return count


def _radius_of(dx: float, dy: float) -> int:
    """贴合判定的搜索半径（texel）：等于对角平移量的向上取整（至少 1）。

    :param dx: 水平平移（texel）
    :param dy: 垂直平移（texel）
    :return: 半径
    """
    return max(1, int(math.ceil(max(dx, dy))))


def _isolated_visible_components(comp: Composite, radius: int,
                                 dist_body: list[list[int]]) -> int:
    """距本体超过 radius 的可见描边连通块数（真正孤立的碎片）。

    :param comp: 合成结果
    :param radius: 允许的最大距离（= 对角平移量）
    :param dist_body: 每格到最近本体格的切比雪夫距离
    :return: 孤立碎片数量
    """
    gw, gh = comp.width, comp.height
    seen = [False] * (gw * gh)
    isolated = 0
    for y in range(gh):
        row = comp.visible[y]
        base = y * gw
        for x in range(gw):
            i = base + x
            if not row[x] or seen[i]:
                continue
            near = False
            seen[i] = True
            stack = [i]
            while stack:
                cur = stack.pop()
                cx, cy = cur % gw, cur // gw
                if dist_body[cy][cx] <= radius:
                    near = True
                for ny in range(max(0, cy - 1), min(gh - 1, cy + 1) + 1):
                    vrow = comp.visible[ny]
                    nbase = ny * gw
                    for nx in range(max(0, cx - 1), min(gw - 1, cx + 1) + 1):
                        ni = nbase + nx
                        if vrow[nx] and not seen[ni]:
                            seen[ni] = True
                            stack.append(ni)
            if not near:
                isolated += 1
    return isolated


def _enclosed_holes(body_alpha: list[int], w: int, h: int) -> set[int]:
    """源贴图内被本体包围的透明像素（4 邻接从边界 BFS 不可达）。

    :param body_alpha: 源贴图 alpha（行优先）
    :param w: 宽
    :param h: 高
    :return: 孔洞像素索引集合
    """
    reachable = [False] * (w * h)
    queue: deque[int] = deque()
    for x in range(w):
        for y in (0, h - 1):
            idx = y * w + x
            if body_alpha[idx] == 0 and not reachable[idx]:
                reachable[idx] = True
                queue.append(idx)
    for y in range(h):
        for x in (0, w - 1):
            idx = y * w + x
            if body_alpha[idx] == 0 and not reachable[idx]:
                reachable[idx] = True
                queue.append(idx)
    while queue:
        idx = queue.popleft()
        cx, cy = idx % w, idx // w
        for nx, ny in ((cx - 1, cy), (cx + 1, cy), (cx, cy - 1), (cx, cy + 1)):
            if 0 <= nx < w and 0 <= ny < h:
                ni = ny * w + nx
                if body_alpha[ni] == 0 and not reachable[ni]:
                    reachable[ni] = True
                    queue.append(ni)
    return {idx for idx in range(w * h) if body_alpha[idx] == 0 and not reachable[idx]}


def compute_metrics(comp: Composite, tex: TextureData, dx: float, dy: float) -> dict:
    """计算轮廓形状指标（贴合度、填充率、连通性、孔洞）。

    :param comp: 合成结果
    :param tex: 贴图数据
    :param dx: 水平平移（texel）
    :param dy: 垂直平移（texel）
    :return: 指标字典
    """
    gw, gh = comp.width, comp.height
    w, h = tex.width, tex.height
    body_alpha = [p[3] for p in tex.pixels]
    body_px = sum(1 for a in body_alpha if a > 0)
    outline_px = sum(1 for row in comp.visible for v in row if v)
    union_px = sum(1 for y in range(gh) for x in range(gw)
                   if comp.body[y][x] or comp.visible[y][x])
    bbox = _bbox_of(comp)
    bbox_area = ((bbox[2] - bbox[0] + 1) * (bbox[3] - bbox[1] + 1)) if bbox else 0
    corners = _corner_fill(comp, bbox)
    radius = _radius_of(dx, dy)
    dist_body = _chebyshev_distance(comp.body, gw, gh)
    coverage = _boundary_coverage(comp, radius)
    hug_max, hug_mean = _hug_stats(comp, dist_body)
    union_mask = [[comp.body[y][x] or comp.visible[y][x] for x in range(gw)] for y in range(gh)]
    body_comp = _components(comp.body, gw, gh)
    union_comp = _components(union_mask, gw, gh)
    isolated = _isolated_visible_components(comp, radius, dist_body)
    hole_pixels, hole_covered, deep_covered = _hole_stats(comp, tex, dx, dy)
    return {
        "body_pixels": body_px,
        "outline_pixels": outline_px,
        "union_pixels": union_px,
        "bbox": bbox,
        "bbox_area": bbox_area,
        "body_bbox_fill": _body_bbox_fill(body_alpha, w),
        "fill_ratio": round(outline_px / bbox_area, 4) if bbox_area else 0.0,
        "union_fill": round(union_px / bbox_area, 4) if bbox_area else 0.0,
        "corner_fill": corners,
        "boundary_coverage": round(coverage, 4),
        "hug_max": hug_max,
        "hug_mean": round(hug_mean, 3),
        "radius_texels": radius,
        "body_components": body_comp,
        "union_components": union_comp,
        "isolated_components": isolated,
        "hole_pixels": hole_pixels,
        "hole_covered": hole_covered,
        "deep_hole_covered": deep_covered,
        "offset_texels": [round(dx, 4), round(dy, 4)],
        "transparent_ratio": round(sum(1 for a in body_alpha if a == 0) / max(1, w * h), 4),
    }


def _body_bbox_fill(body_alpha: list[int], w: int) -> float:
    """本体在自身包围盒内的填充率（≥0.9 视为矩形形状，描边沿矩形外沿属预期）。

    :param body_alpha: 源贴图 alpha（行优先）
    :param w: 宽（用于把行优先索引换算回 x 坐标）
    :return: 填充率 0..1
    """
    xs: list[int] = []
    ys: list[int] = []
    for idx, a in enumerate(body_alpha):
        if a > 0:
            xs.append(idx % w)
            ys.append(idx // w)
    if not xs:
        return 0.0
    area = (max(xs) - min(xs) + 1) * (max(ys) - min(ys) + 1)
    return len(xs) / area if area else 0.0


def _bbox_of(comp: Composite) -> Optional[list[int]]:
    """并集（本体 ∪ 可见描边）包围盒。

    :param comp: 合成结果
    :return: [x0, y0, x1, y1]；空返回 None
    """
    xs: list[int] = []
    ys: list[int] = []
    for y in range(comp.height):
        for x in range(comp.width):
            if comp.body[y][x] or comp.visible[y][x]:
                xs.append(x)
                ys.append(y)
    if not xs:
        return None
    return [min(xs), min(ys), max(xs), max(ys)]


def _corner_fill(comp: Composite, bbox: Optional[list[int]]) -> int:
    """包围盒四角被占用的数量（0..4；全占=退化成矩形）。

    :param comp: 合成结果
    :param bbox: 包围盒
    :return: 占用角数
    """
    if not bbox:
        return 0
    x0, y0, x1, y1 = bbox
    hits = 0
    for cx, cy in ((x0, y0), (x1, y0), (x0, y1), (x1, y1)):
        if comp.body[cy][cx] or comp.visible[cy][cx]:
            hits += 1
    return hits


def _boundary_coverage(comp: Composite, radius: int) -> float:
    """本体边界格 radius 邻域内存在可见描边的比例（0..1）。

    :param comp: 合成结果
    :param radius: 搜索半径（= 对角平移量，至少 1）
    :return: 覆盖率
    """
    boundary = _body_boundary(comp.body, comp.width, comp.height)
    if not boundary:
        return 1.0
    dist_vis = _chebyshev_distance(comp.visible, comp.width, comp.height)
    covered = sum(1 for bx, by in boundary if dist_vis[by][bx] <= radius)
    return covered / len(boundary)


def _hug_stats(comp: Composite, dist_body: list[list[int]]) -> tuple[int, float]:
    """可见描边到最近本体格的切比雪夫距离（max / mean）。

    :param comp: 合成结果
    :param dist_body: 每格到最近本体格的切比雪夫距离
    :return: (max, mean)
    """
    values = [dist_body[y][x] for y in range(comp.height) for x in range(comp.width)
              if comp.visible[y][x]]
    if not values:
        return 0, 0.0
    return max(values), sum(values) / len(values)


def _hole_stats(comp: Composite, tex: TextureData, dx: float, dy: float) -> tuple[int, int, int]:
    """孔洞统计：孔洞总数 / 被描边侵入数 / 深处被填数。

    :param comp: 合成结果
    :param tex: 贴图数据
    :param dx: 水平平移（texel）
    :param dy: 垂直平移（texel）
    :return: (孔洞像素数, 被描边覆盖数, 深处被覆盖数)
    """
    body_alpha = [p[3] for p in tex.pixels]
    holes = _enclosed_holes(body_alpha, tex.width, tex.height)
    if not holes:
        return 0, 0, 0
    src_body = [[body_alpha[y * tex.width + x] > 0 for x in range(tex.width)]
                for y in range(tex.height)]
    src_dist = _chebyshev_distance(src_body, tex.width, tex.height)
    limit = int(math.ceil(max(dx, dy)))
    covered = 0
    deep = 0
    for idx in holes:
        x, y = idx % tex.width, idx // tex.width
        if comp.visible[y + comp.pad][x + comp.pad]:
            covered += 1
            if src_dist[y][x] > limit:
                deep += 1
    return len(holes), covered, deep


def build_texture_checks(tex: TextureData, params: SimParams, baked: BakedShape,
                         comp: Composite, metrics: dict) -> list[Check]:
    """生成单张贴图的全部检查结论。

    :param tex: 贴图数据
    :param params: 模拟参数
    :param baked: 烘焙结果
    :param comp: 合成结果
    :param metrics: 指标
    :return: Check 列表
    """
    checks: list[Check] = []
    alphas = [p[3] for p in tex.pixels]
    has_alpha = any(a < 255 for a in alphas)
    has_body = any(a > 0 for a in alphas)
    checks.extend(_texture_form_checks(tex, alphas, has_alpha, has_body))
    if params.thickness <= 0.0:
        checks.append(Check("thickness-zero", "warn",
                            "厚度 ≤ 0：renderOutline/renderHandOutline 会提前 return（不描边，符合预期）"))
        return checks
    checks.extend(_shape_checks(metrics, has_alpha, has_body))
    checks.extend(_color_checks(tex, params, baked, comp))
    return checks


def _texture_form_checks(tex: TextureData, alphas: list[int],
                         has_alpha: bool, has_body: bool) -> list[Check]:
    """贴图形态类检查（透明区域 / PNG 存储形态 / 序列图）。

    :param tex: 贴图数据
    :param alphas: 逐像素 alpha
    :param has_alpha: 是否存在非 255 的 alpha
    :param has_body: 是否存在 alpha > 0 的像素
    :return: Check 列表
    """
    out: list[Check] = []
    transparent = sum(1 for a in alphas if a == 0)
    partial = sum(1 for a in alphas if 0 < a < 255)
    if not has_body:
        out.append(Check("texture-empty", "warn", "贴图全透明：无描边（预期跳过）"))
    elif not has_alpha:
        out.append(Check("texture-opaque", "warn",
                         "贴图全不透明：没有 alpha 形状信息，轮廓只能沿矩形外沿（贴图限制，非算法错误）"))
    else:
        out.append(Check("texture-alpha", "ok",
                         f"贴图含透明区域：透明 {transparent} px / 半透明 {partial} px → 形状遮罩有效"))
    info = tex.png_info
    if info is not None:
        if info.alpha_via_trns_only:
            out.append(Check("png-trns", "warn",
                             f"索引色/tRNS 透明（color_type={info.color_type}，铁律 1 高危形态）："
                             "CPU 端必须走 ImageIO；离线模拟已按 RGBA 正确读取"))
        else:
            out.append(Check("png-format", "ok",
                             f"PNG color_type={info.color_type}（{info.color_type_name}）"))
    if tex.anim_frames > 1:
        fw, fh = tex.anim_frame_size
        out.append(Check("animation-frame0", "ok",
                         f"序列图 {tex.anim_frames} 帧（单帧 {fw}×{fh}）：CPU 端只取首帧（铁律 1.5），已按首帧模拟"))
    return out


def _shape_checks(metrics: dict, has_alpha: bool, has_body: bool) -> list[Check]:
    """外形贴合类检查（贴合 / 非实心 / 连通 / 孔洞）。

    :param metrics: 指标
    :param has_alpha: 贴图是否含透明区域
    :param has_body: 贴图是否有不透明像素
    :return: Check 列表
    """
    out: list[Check] = []
    if not has_body:
        return out
    dx, dy = metrics["offset_texels"]
    hug_limit = max(1, int(math.ceil(max(dx, dy))))
    cov = metrics["boundary_coverage"]
    if cov >= HUG_COVERAGE_MIN and metrics["hug_max"] <= hug_limit:
        out.append(Check("shape-hugs", "ok",
                         f"描边贴合本体：边界覆盖 {cov:.0%}，最大贴合距离 {metrics['hug_max']} texel（上限 {hug_limit}）"))
    else:
        out.append(Check("shape-hugs", "error",
                         f"描边未贴合本体：边界覆盖 {cov:.0%}（阈值 {HUG_COVERAGE_MIN:.0%}）"
                         f"或最大贴合距离 {metrics['hug_max']} > {hug_limit}"))
    if not has_alpha:
        out.append(Check("shape-not-solid", "ok",
                         "贴图全不透明：形状=整块矩形（见 texture-opaque），不参与实心退化判定"))
    elif metrics["body_bbox_fill"] >= 0.9:
        out.append(Check("shape-not-solid", "ok",
                         f"本体本身为矩形（包围盒填充 {metrics['body_bbox_fill']:.0%}）："
                         "描边沿矩形外沿，非退化"))
    elif metrics["union_fill"] >= SOLID_UNION_FILL:
        out.append(Check("shape-not-solid", "error",
                         f"描边退化为包围盒矩形：并集填充率 {metrics['union_fill']:.0%}"
                         f"（四角占用 {metrics['corner_fill']}/4）—— 形状纹理 alpha 丢失/未生效"))
    else:
        out.append(Check("shape-not-solid", "ok",
                         f"非实心：可见描边填充率 {metrics['fill_ratio']:.0%}，"
                         f"并集填充率 {metrics['union_fill']:.0%}，包围盒四角占用 {metrics['corner_fill']}/4"))
    if metrics["isolated_components"] == 0:
        out.append(Check("shape-connected", "ok",
                         f"描边连通：本体 {metrics['body_components']} 块 / 并集 "
                         f"{metrics['union_components']} 块，无孤立描边碎片"))
    else:
        out.append(Check("shape-connected", "error",
                         f"存在 {metrics['isolated_components']} 处孤立描边碎片（未贴合本体）"))
    if metrics["hole_pixels"]:
        if metrics["deep_hole_covered"] == 0:
            out.append(Check("shape-hole", "ok",
                             f"孔洞保留：{metrics['hole_pixels']} px 孔洞中 "
                             f"{metrics['hole_covered']} px 被描边侵入，深处 0 px 被填"))
        else:
            out.append(Check("shape-hole", "error",
                             f"孔洞被填实：{metrics['deep_hole_covered']} px 深处孔洞被描边覆盖"))
    return out


def _color_checks(tex: TextureData, params: SimParams, baked: BakedShape,
                  comp: Composite) -> list[Check]:
    """颜色一致性检查（纯色 / 混色 / alpha 公式 / 通道方向）。

    :param tex: 贴图数据
    :param params: 模拟参数
    :param baked: 烘焙结果
    :param comp: 合成结果
    :return: Check 列表
    """
    out: list[Check] = []
    expected = baked.pure_rgb
    observed = _visible_colors(comp)
    if not observed:
        return out
    if params.mix_q() == 0:
        out.append(_pure_color_check(expected, observed, params))
    else:
        out.append(_mix_color_check(tex, params, baked))
    out.append(_alpha_check(tex, params, baked))
    return out


def _visible_colors(comp: Composite) -> dict[tuple[int, int, int], int]:
    """可见描边像素的颜色直方图。

    :param comp: 合成结果
    :return: {RGB: 像素数}
    """
    hist: dict[tuple[int, int, int], int] = {}
    for y in range(comp.height):
        for x in range(comp.width):
            if comp.visible[y][x]:
                rgb = comp.rgb[y][x]
                hist[rgb] = hist.get(rgb, 0) + 1
    return hist


def _pure_color_check(expected: tuple[int, int, int],
                      observed: dict[tuple[int, int, int], int],
                      params: SimParams) -> Check:
    """纯色路径颜色检查（含红蓝通道互换识别）。

    :param expected: 预期纯色
    :param observed: 可见描边颜色直方图
    :param params: 模拟参数
    :return: Check
    """
    if set(observed) == {expected}:
        return Check("color-pure", "ok",
                     f"纯色描边：可见描边全部为 {hex_of(expected)}（与配置色 {hex_of(params.color)} 一致）")
    swapped = (expected[2], expected[1], expected[0])
    if set(observed) == {swapped} and swapped != expected:
        return Check("color-pure", "error",
                     f"红蓝通道互换：预期 {hex_of(expected)}，实际 {hex_of(swapped)}（ABGR 打包方向错误）")
    top = sorted(observed.items(), key=lambda kv: -kv[1])[:3]
    detail = ", ".join(f"{hex_of(rgb)}×{cnt}" for rgb, cnt in top)
    return Check("color-pure", "error",
                 f"纯色描边颜色不符：预期 {hex_of(expected)}，实际 {detail}")


def _mix_color_check(tex: TextureData, params: SimParams, baked: BakedShape) -> Check:
    """混色路径颜色检查（逐像素比对 mixHue 公式 + 色相偏移上限）。

    :param tex: 贴图数据
    :param params: 模拟参数
    :param baked: 烘焙结果
    :return: Check
    """
    br, bg, bb = params.color
    mismatches = 0
    max_shift = 0.0
    grey_guard = 0
    base_h = rgb_to_hsl(br, bg, bb)[0]
    for idx, pixel in enumerate(tex.pixels):
        if pixel[3] <= 0:
            continue
        expected = mix_hue(br, bg, bb, pixel[0], pixel[1], pixel[2], baked.mix_scale)
        if baked.rgb[idx] != expected:
            mismatches += 1
        if rgb_to_hsl(pixel[0], pixel[1], pixel[2])[1] < HUE_MIX_MIN_SATURATION:
            grey_guard += 1
        out_h = rgb_to_hsl(*baked.rgb[idx])[0]
        dh = abs(out_h - base_h)
        dh = min(dh, 1.0 - dh)
        max_shift = max(max_shift, dh)
    if mismatches:
        return Check("color-mix", "error",
                     f"混色与 mixHue 公式不符：{mismatches} 个像素（强度 {baked.mix_scale:.1f}）")
    if max_shift > HUE_MIX_STRENGTH_MAX * 0.5 + 0.01:
        return Check("color-mix", "error",
                     f"色相偏移 {max_shift:.3f} 超过上限 {HUE_MIX_STRENGTH_MAX * 0.5:.3f}（0.70 × 半环）")
    return Check("color-mix", "ok",
                 f"混色一致：强度 {baked.mix_scale:.1f}（封顶 {HUE_MIX_STRENGTH_MAX:.2f}），"
                 f"最大色相偏移 {max_shift:.3f}，灰色保护命中 {grey_guard} px")


def _alpha_check(tex: TextureData, params: SimParams, baked: BakedShape) -> Check:
    """烘焙 alpha 公式检查（渐隐 / 硬切阈值）。

    :param tex: 贴图数据
    :param params: 模拟参数
    :param baked: 烘焙结果
    :return: Check
    """
    mismatches = 0
    for idx, pixel in enumerate(tex.pixels):
        a = pixel[3]
        if a <= 0:
            continue
        expected = _baked_alpha(a, baked.fade_dist[idx], baked.mix_range,
                                baked.opacity_inner, baked.opacity_outer, params.binary_alpha)
        if baked.alpha[idx] != expected:
            mismatches += 1
    if mismatches:
        return Check("alpha-formula", "error", f"烘焙 alpha 与公式不符：{mismatches} 个像素")
    if params.binary_alpha:
        return Check("alpha-formula", "ok",
                     f"硬切 alpha：阈值 {BINARY_ALPHA_MIN}，非透明像素 alpha=255")
    if baked.opacity_inner <= 0.0:
        return Check("alpha-formula", "ok", "实心风格：alpha = 贴图原值，不乘系数、不渐隐")
    return Check("alpha-formula", "ok",
                 f"alpha 渐隐：外沿 {baked.opacity_inner:.2f} / 内侧 {baked.opacity_outer:.2f}"
                 f"（距离场半径 {baked.mix_range:.1f} texel）")


# ==================================================================
# 六、ASCII 轮廓数据（AI 可读）
# ==================================================================


def _downsample(lines: list[list[str]], max_dim: int, priority: str) -> list[str]:
    """按块降采样字符网格（块内取 priority 中靠前的字符）。

    :param lines: 二维字符网格
    :param max_dim: 最大边长
    :param priority: 优先级字符串（靠前优先级高）
    :return: 字符串行列表
    """
    gh = len(lines)
    gw = len(lines[0]) if gh else 0
    if gw == 0:
        return []
    step = max(1, int(math.ceil(max(gw, gh) / max_dim)))
    if step == 1:
        return ["".join(row) for row in lines]
    rank = {ch: i for i, ch in enumerate(priority)}
    out: list[str] = []
    for y in range(0, gh, step):
        row_chars: list[str] = []
        for x in range(0, gw, step):
            best = priority[-1]
            for yy in range(y, min(gh, y + step)):
                for xx in range(x, min(gw, x + step)):
                    ch = lines[yy][xx]
                    if rank.get(ch, len(priority)) < rank.get(best, len(priority)):
                        best = ch
            row_chars.append(best)
        out.append("".join(row_chars))
    return out


def build_ascii(tex: TextureData, comp: Composite, max_dim: int) -> dict:
    """生成 AI 可读的 ASCII 轮廓数据（源 alpha / 合成图 / 颜色图）。

    :param tex: 贴图数据
    :param comp: 合成结果
    :param max_dim: 网格最大边长（≤0 = 不生成网格，只留图例/尺寸）
    :return: 字典（含 body / composite / color_legend / color_map）
    """
    gw, gh = comp.width, comp.height
    if max_dim <= 0:
        return {"size": [gw, gh], "legend": "", "body": [], "composite": [],
                "color_legend": [], "color_map": []}
    pad = comp.pad
    body_grid = [[_body_char(tex, x - pad, y - pad) for x in range(gw)] for y in range(gh)]
    comp_grid = [[_comp_char(comp, x, y) for x in range(gw)] for y in range(gh)]
    legend = _color_legend(comp)
    symbol_of = {rgb: sym for rgb, sym, _ in legend}
    color_grid = [[_color_char(comp, symbol_of, x, y) for x in range(gw)] for y in range(gh)]
    color_priority = "B" + "".join(sym for _, sym, _ in legend) + "?."
    return {
        "size": [gw, gh],
        "legend": "B=本体 o=可见描边 .=空（源 alpha: '#'=不透明 '+'=半透明 '.'=透明）",
        "body": _downsample(body_grid, max_dim, "#+."),
        "composite": _downsample(comp_grid, max_dim, "Bo."),
        "color_legend": [{"symbol": sym, "rgb": hex_of(rgb), "count": cnt}
                         for rgb, sym, cnt in legend],
        "color_map": _downsample(color_grid, max_dim, color_priority),
    }


def _body_char(tex: TextureData, x: int, y: int) -> str:
    """源贴图 alpha 字符。

    :param tex: 贴图数据
    :param x: 贴图坐标 x
    :param y: 贴图坐标 y
    :return: '#' / '+' / '.'
    """
    if not (0 <= x < tex.width and 0 <= y < tex.height):
        return "."
    a = tex.pixels[y * tex.width + x][3]
    if a >= 128:
        return "#"
    return "+" if a > 0 else "."


def _comp_char(comp: Composite, x: int, y: int) -> str:
    """合成图字符。

    :param comp: 合成结果
    :param x: 网格坐标 x
    :param y: 网格坐标 y
    :return: 'B' 本体 / 'o' 可见描边 / '.' 空
    """
    if comp.body[y][x]:
        return "B"
    return "o" if comp.visible[y][x] else "."


def _color_legend(comp: Composite) -> list[tuple[tuple[int, int, int], str, int]]:
    """可见描边颜色图例（按出现次数降序；符号 0-9a-z，避开本体符号 B）。

    :param comp: 合成结果
    :return: [(RGB, 符号, 像素数)]
    """
    hist = _visible_colors(comp)
    ordered = sorted(hist.items(), key=lambda kv: (-kv[1], kv[0]))
    symbols = "0123456789abcdefghijklmnopqrstuvwxyz"
    return [(rgb, symbols[i] if i < len(symbols) else "?", cnt)
            for i, (rgb, cnt) in enumerate(ordered)]


def _color_char(comp: Composite, symbol_of: dict[tuple[int, int, int], str],
                x: int, y: int) -> str:
    """颜色图单格字符。

    :param comp: 合成结果
    :param symbol_of: RGB → 图例符号
    :param x: 网格坐标 x
    :param y: 网格坐标 y
    :return: 图例符号 / 'B' 本体 / '.' 空
    """
    if comp.body[y][x]:
        return "B"
    if not comp.visible[y][x]:
        return "."
    return symbol_of.get(comp.rgb[y][x], "?")


# ==================================================================
# 七、源码不变量检查（OutlineRenderer.java）
# ==================================================================


@dataclass
class Invariant:
    """一条源码不变量。

    :param id: 检查项标识
    :param message: 期望说明
    :param patterns: 必须全部命中的正则（骨架文本）
    :param method: 限定方法名（None = 全文件）
    """

    id: str
    message: str
    patterns: tuple[str, ...]
    method: Optional[str] = None


SOURCE_INVARIANTS: tuple[Invariant, ...] = (
    Invariant("const-thickness-scale", "THICKNESS_SCALE = 0.5f（厚度语义：thickness×0.5 px）",
              (r"THICKNESS_SCALE\s*=\s*0\.5f",)),
    Invariant("const-base-texels", "BASE_TEXELS = 16.0f（厚度基准贴图边长）",
              (r"BASE_TEXELS\s*=\s*16\.0f",)),
    Invariant("const-flat-upsample", "FLAT_SHAPE_UPSCALE = 4（扁平形状纹理 4× 最近邻超采样，取消 1 texel 下限的配套）",
              (r"FLAT_SHAPE_UPSCALE\s*=\s*4",)),
    Invariant("flat-upsample-use", "扁平形状纹理烘焙必须传 FLAT_SHAPE_UPSCALE（shapeTextureFor）",
              (r"shapeTexture\s*\([^;]*FLAT_SHAPE_UPSCALE\s*\)\s*;",),
              method="shapeTextureFor"),
    Invariant("const-diag-offsets", "DIAG_OFFSETS 必须为 4 个对角方向 {1,1}{1,-1}{-1,1}{-1,-1}",
              (r"DIAG_OFFSETS\s*=\s*\{\s*\{\s*1\s*,\s*1\s*\}\s*,\s*\{\s*1\s*,\s*-\s*1\s*\}\s*,\s*"
               r"\{\s*-\s*1\s*,\s*1\s*\}\s*,\s*\{\s*-\s*1\s*,\s*-\s*1\s*\}\s*\}",)),
    Invariant("flat-offset-formula", "flatOutlineOffset = thickness×0.5/16（线性，已取消 1 texel 下限）",
              (r"return\s+thickness\s*\*\s*THICKNESS_SCALE\s*/\s*BASE_TEXELS\s*;",),
              method="flatOutlineOffset"),
    Invariant("flat-diag-translate", "扁平描边必须 4 对角平移整张 quad（off[0]*t, off[1]*t）",
              (r"for\s*\(\s*float\[\]\s*off\s*:\s*DIAG_OFFSETS\s*\)",
               r"pose\.translate\s*\(\s*off\[0\]\s*\*\s*t\s*,\s*off\[1\]\s*\*\s*t\s*,")),
    Invariant("flat-mix-rule", "混色判定：fallback && !GUI && 混色强度>0 && 非强制纯色 && 非动画色",
              (r"boolean\s+mix\s*=\s*fallback\s*&&\s*!isInGuiRender\(\)\s*&&\s*"
               r"mixStrengthQuantized\(\)\s*>\s*0\s*&&\s*!ColorResolver\.isSolidOutline\([^;]*?\)\s*"
               r"&&\s*!animated\s*;",)),
    Invariant("flat-blend", "扁平形状纹理路径必须 setOutlineBlend(1.0f)（顶点色白 × texel.rgb）",
              (r"setOutlineBlend\s*\(\s*1\.0f\s*\)",),
              method="renderFlatOutlineShape"),
    Invariant("flat-reduce-false", "扁平路径 shapeTextureFor 第 4 参 reduce=false（不压暗纯色）",
              (r"shapeTextureFor\s*\(\s*sprite\s*,\s*animated\s*\?\s*0xFFFFFFFF\s*:\s*color\s*,\s*"
               r"false\s*,\s*mix\s*,",)),
    Invariant("mix-cap-const", "HUE_MIX_STRENGTH_MAX = 0.70f（内缘封顶 70%）",
              (r"HUE_MIX_STRENGTH_MAX\s*=\s*0\.70f",)),
    Invariant("mix-cap-use", "mixHue 必须 Math.min(strength, HUE_MIX_STRENGTH_MAX)",
              (r"Math\.min\s*\(\s*strength\s*,\s*HUE_MIX_STRENGTH_MAX\s*\)",),
              method="mixHue"),
    Invariant("mix-grey-guard", "mixHue 灰色保护：pixelHsl[1] < 0.15f 返回纯描边色",
              (r"pixelHsl\[1\]\s*<\s*0\.15f",),
              method="mixHue"),
    Invariant("mix-range", "mixRange = Math.max(1.5f, Math.max(w, h) / 8f)",
              (r"Math\.max\s*\(\s*1\.5f\s*,\s*Math\.max\s*\(\s*w\s*,\s*h\s*\)\s*/\s*8f\s*\)",),
              method="shapeTexture"),
    Invariant("opacity-outer", "opacityOuter = spec.opacityInner() * 0.4f（外缘 40%）",
              (r"opacityOuter\s*=\s*spec\.opacityInner\(\)\s*\*\s*0\.4f",),
              method="bakeShapeTexture"),
    Invariant("opacity-solid", "opacityQuantized 非半透明风格返回 0(实心哨兵：alpha = 贴图原值)",
              (r"if\s*\(\s*!\s*translucentStyleActive\s*\(\s*\)\s*\)\s*\{\s*return\s+0\s*;",),
              method="opacityQuantized"),
    Invariant("face-cull-rule", "3D 描边壳面剔除判据：GUI 正交空间 nz > 0f；世界相机空间 dot(n,c) < 0f",
              (r"return\s+gui\s*\?\s*nz\s*>\s*0f\s*:\s*"
               r"nx\s*\*\s*cx\s*\+\s*ny\s*\*\s*cy\s*\+\s*nz\s*\*\s*cz\s*<\s*0f\s*;",),
              method="isFacingCamera"),
    Invariant("face-cull-use", "renderVertexNormalExpand 必须调用 isFacingCamera(（3D 壳不允许回退成全 quad 发射）",
              (r"isFacingCamera\s*\(",),
              method="renderVertexNormalExpand"),
    Invariant("alpha-fade", "alpha 渐隐：fade=min(1, fadeDist/mixRange)，a=round(a*k)",
              (r"fade\s*=\s*Math\.min\s*\(\s*1f\s*,\s*fadeDist\s*/\s*spec\.mixRange\(\)\s*\)",
               r"a\s*=\s*Math\.round\s*\(\s*a\s*\*\s*k\s*\)"),
              method="bakeShapeTexture"),
    Invariant("binary-alpha", "硬切阈值 BINARY_ALPHA_MIN = 32，a>=32 → 0xFF",
              (r"BINARY_ALPHA_MIN\s*=\s*32",
               r"a\s*>=\s*BINARY_ALPHA_MIN\s*\?\s*0xFF\s*:\s*0")),
    Invariant("pack-pure", "纯色烘焙 ABGR 打包：(a<<24)|(b<<16)|(g<<8)|r",
              (r"setPixelRGBA\s*\(\s*x\s*,\s*y\s*,\s*\(\s*a\s*<<\s*24\s*\)\s*\|\s*"
               r"\(\s*b\s*<<\s*16\s*\)\s*\|\s*\(\s*g\s*<<\s*8\s*\)\s*\|\s*r\s*\)",),
              method="bakeShapeTexture"),
    Invariant("pack-mix", "混色烘焙 ABGR 打包不互换 R/B（rgbOut&0xFF→bit16，rgbOut>>16→bit0）",
              (r"\(a\s*<<\s*24\)\s*\|\s*\(\(rgbOut\s*&\s*0xFF\)\s*<<\s*16\)\s*\|\s*"
               r"\(\(\(rgbOut\s*>>\s*8\)\s*&\s*0xFF\)\s*<<\s*8\)\s*\|\s*"
               r"\(\(rgbOut\s*>>\s*16\)\s*&\s*0xFF\)",),
              method="bakeShapeTexture"),
    Invariant("exposure-scale", "exposureScale = 0.35f + 0.65f * luma（输出 0.35..1.0）",
              (r"return\s+0\.35f\s*\+\s*0\.65f\s*\*\s*luma\s*;",),
              method="exposureScale"),
    Invariant("fade-edge-seed", "computeInteriorEdgeField 以轮廓边缘像素（不透明且 4 邻接透明/贴图边界）播种（dist=0, queue.add）",
              (r"if\s*\(\s*alphaAt\s*\(\s*src\s*,\s*x\s*,\s*y\s*\)\s*>\s*0\s*&&\s*"
               r"isShapeBoundary\s*\(\s*src\s*,\s*x\s*,\s*y\s*,\s*w\s*,\s*h\s*\)\s*\)\s*\{\s*"
               r"dist\[idx\]\s*=\s*0f\s*;\s*queue\.add\s*\(\s*idx\s*\)\s*;",),
              method="computeInteriorEdgeField"),
    Invariant("edge-seed", "computeEdgeField 以 a>0 播种（dist=0, srcIndex=idx）",
              (r"if\s*\(\s*a\s*>\s*0\s*\)\s*\{\s*dist\[idx\]\s*=\s*0f\s*;\s*"
               r"srcIndex\[idx\]\s*=\s*idx\s*;",),
              method="computeEdgeField"),
    Invariant("uv-clamp", "emitQuadShape 精灵相对 UV 必须 clamp01 到 [0,1]",
              (r"clamp01\s*\(\s*\(\s*u\s*-\s*u0\s*\)\s*/\s*uw\s*\)",
               r"clamp01\s*\(\s*\(\s*v\s*-\s*v0\s*\)\s*/\s*vh\s*\)",),
              method="emitQuadShape"),
    Invariant("luma-normalized", "averageLuma 必须 ÷255 归一化（count*1000*255）",
              (r"count\s*\*\s*1000\s*\*\s*255",),
              method="averageLuma"),
    Invariant("loc-reduce-rule", "shapeTextureForLocation：reduce = 非星空 && 非白 && exposureReduce()",
              (r"boolean\s+reduce\s*=\s*starfieldFrame\s*<\s*0\s*&&\s*rgb\s*!=\s*0xFFFFFF\s*&&\s*"
               r"OutlinePackMeta\.exposureReduce\(\)\s*;",),
              method="shapeTextureForLocation"),
)


def _method_ranges(skel: str, name: str) -> list[tuple[int, int]]:
    """定位同名方法的全部方法体区间（重载方法可能多个）。

    :param skel: 骨架文本
    :param name: 方法名
    :return: [(body_start, body_end)]（花括号下标）
    """
    out: list[tuple[int, int]] = []
    for m in re.finditer(r"\b" + re.escape(name) + r"\s*\(", skel):
        i = m.end() - 1
        depth = 0
        j = i
        while j < len(skel):
            ch = skel[j]
            if ch == "(":
                depth += 1
            elif ch == ")":
                depth -= 1
                if depth == 0:
                    break
            j += 1
        if j >= len(skel):
            continue
        brace = skel.find("{", j)
        semi = skel.find(";", j)
        if brace < 0 or (0 <= semi < brace):
            continue
        out.append((brace, vc.brace_match(skel, brace)))
    return out


def _find_all(text: str, patterns: tuple[str, ...]) -> int:
    """全部正则都命中时返回首个命中下标，否则 -1。

    :param text: 待搜索文本
    :param patterns: 正则列表
    :return: 首个命中下标；未全命中返回 -1
    """
    first = -1
    for pat in patterns:
        m = re.search(pat, text)
        if not m:
            return -1
        if first < 0:
            first = m.start()
    return first


def _locate_invariant(skel: str, inv: Invariant) -> int:
    """定位一条不变量在源码中的行号。

    :param skel: 骨架文本
    :param inv: 不变量
    :return: 行号；未命中返回 -1（方法不存在也返回 -1）
    """
    if inv.method is None:
        off = _find_all(skel, inv.patterns)
        return vc.line_of(skel, off) if off >= 0 else -1
    for start, end in _method_ranges(skel, inv.method):
        off = _find_all(skel[start:end + 1], inv.patterns)
        if off >= 0:
            return vc.line_of(skel, start + off)
    return -1


def check_source_invariants() -> list[Check]:
    """检查 OutlineRenderer.java 的描边算法不变量。

    :return: Check 列表
    """
    raw = vc.read_text(RENDERER_JAVA)
    if not raw:
        return [Check("source-missing", "error", "OutlineRenderer.java 不存在或为空",
                      os.path.relpath(RENDERER_JAVA, vc.ROOT))]
    skel = vc.strip_java(raw)
    rel = os.path.relpath(RENDERER_JAVA, vc.ROOT)
    out: list[Check] = []
    for inv in SOURCE_INVARIANTS:
        line = _locate_invariant(skel, inv)
        if line < 0:
            where = f"{inv.method}()" if inv.method else "文件"
            out.append(Check(inv.id, "error",
                             f"算法不变量被破坏（{where} 未命中）：{inv.message}", rel))
        else:
            out.append(Check(inv.id, "ok", inv.message, f"{rel}:{line}"))
    out.append(_single_bake_check(skel, rel))
    return out


def _single_bake_check(skel: str, rel: str) -> Check:
    """铁律 3.5：形状烘焙只允许一套实现（computeEdgeField / bakeShapeTexture 各 1 个定义）。

    :param skel: 骨架文本
    :param rel: 相对路径（证据）
    :return: Check
    """
    edge_defs = len(re.findall(r"float\[\]\[\]\s+computeEdgeField\s*\(", skel))
    bake_defs = len(re.findall(r"NativeImage\s+bakeShapeTexture\s*\(", skel))
    if edge_defs == 1 and bake_defs == 1:
        return Check("single-bake", "ok",
                     "形状烘焙单一来源：computeEdgeField ×1、bakeShapeTexture ×1（铁律 3.5）", rel)
    return Check("single-bake", "error",
                 f"形状烘焙实现分叉：computeEdgeField ×{edge_defs}、bakeShapeTexture ×{bake_defs}"
                 "（铁律 3.5 禁止两套形状烘焙）", rel)


# ==================================================================
# 八、渲染路径支持矩阵 + 跳过条件
# ==================================================================


@dataclass
class PathSpec:
    """一条渲染路径的支持定义。

    :param id: 路径标识
    :param name: 中文名
    :param steps: ((相对 mod/ 的 java 文件, 方法名, 必须命中的正则), ...)
    :param note: 说明
    """

    id: str
    name: str
    steps: tuple[tuple[str, str, str], ...]
    note: str = ""


RENDER_PATHS: tuple[PathSpec, ...] = (
    PathSpec("gui-flat", "GUI 扁平物品",
             (("mixin/GuiGraphicsMixin.java", "renderOutlineInner", r"\brenderOutline\s*\("),
              ("outline/OutlineRenderer.java", "renderOutline", r"\brenderFlatOutlineShape\s*\(")),
             "背包/容器/快捷栏 2D 图标 → 形状纹理 + 4 对角平移"),
    PathSpec("gui-3d", "GUI 3D 物品",
             (("outline/OutlineRenderer.java", "renderOutline", r"\brenderGui3dInflate\s*\("),
              ("outline/OutlineRenderer.java", "renderGui3dInflate", r"\brenderVertexNormalExpand\s*\(")),
             "方块/铁砧等 isGui3d 物品 → 顶点法线外扩"),
    PathSpec("gui-bewlr-flat", "GUI BEWLR 平面变体",
             (("mixin/GuiGraphicsMixin.java", "renderOutlineInner", r"\binventoryModelFor\s*\("),),
             "有 <itemId>#inventory 平面模型的 BEWLR 物品"),
    PathSpec("gui-bewlr-3d", "GUI BEWLR 3D 放大壳",
             (("mixin/GuiGraphicsMixin.java", "renderOutlineInner", r"\brenderBewlrEntityOutline\s*\("),),
             "无平面变体的 BEWLR 物品（如灾变武器）"),
    PathSpec("hand-flat", "第一/第三人称手持（扁平）",
             (("mixin/ItemInHandRendererMixin.java", "enchantedoutlines$renderHandOutline",
               r"\brenderItemOutline\s*\("),
              ("mixin/ItemInHandRendererMixin.java", "renderItemOutline", r"\brenderHandOutline\s*\("),
              ("outline/OutlineRenderer.java", "renderHandOutline", r"\brenderFlatOutlineShape\s*\(")),
             "ItemInHandRenderer.renderItem HEAD（含 Better Combat/PlayerAnimator 动画）"),
    PathSpec("hand-3d", "第一/第三人称手持（3D）",
             (("outline/OutlineRenderer.java", "renderHandOutline", r"\brenderVertexNormalExpand\s*\("),
              ("outline/OutlineRenderer.java", "renderHand3dFallback", r"\brenderWorld3dShapeMasked\s*\(")),
             "isGui3d 物品 + 光影 fallback"),
    PathSpec("hand-bewlr", "手持 BEWLR 3D 描边",
             (("mixin/ItemInHandRendererMixin.java", "renderItemOutline",
               r"\brenderBewlrEntityOutline\s*\("),),
             "长枪/灾变武器等 BEWLR 实体模型"),
    PathSpec("ground-fixed", "掉落物 / 物品展示框",
             (("mixin/ItemRendererMixin.java", "enchantedoutlines$renderHandOutline",
               r"ItemDisplayContext\.GROUND"),
              ("mixin/ItemRendererMixin.java", "enchantedoutlines$renderHandOutline",
               r"ItemDisplayContext\.FIXED"),
              ("mixin/ItemRendererMixin.java", "enchantedoutlines$renderHandOutline",
               r"\brenderHandOutline\s*\(")),
             "GROUND / FIXED 上下文（FIXED 用 boost=2.0）"),
    PathSpec("armor-vanilla", "盔甲（原版 / NeoForge hook）",
             (("mixin/HumanoidArmorLayerMixin.java", "enchantedoutlines$armorOutline",
               r"\brenderArmorOutline\s*\("),),
             "renderArmorPiece HEAD → 逐 cube 放大壳"),
    PathSpec("armor-geckolib", "盔甲（GeckoLib）",
             (("mixin/HumanoidArmorLayerMixin.java", "enchantedoutlines$geckoLibArmorOutline",
               r"\brenderGeckoLibArmorOutline\s*\("),),
             "HumanoidArmorLayer.render HEAD"),
    PathSpec("armor-azurelib", "盔甲（AzureLib）",
             (("mixin/HumanoidArmorLayerMixin.java", "enchantedoutlines$armorOutline",
               r"\brenderAzureLibArmorOutline\s*\("),),
             "renderArmorPiece HEAD"),
    PathSpec("elytra", "鞘翅",
             (("mixin/ElytraLayerMixin.java", "enchantedoutlines$elytraOutline",
               r"\brenderElytraOutline\s*\("),),
             "ElytraLayer.render HEAD"),
    PathSpec("thrown-trident", "投掷三叉戟实体",
             (("mixin/ThrownTridentRendererMixin.java", "enchantedoutlines$thrownTridentOutline",
               r"\brenderEntityModelOutline\s*\("),),
             "ThrownTridentRenderer.render HEAD"),
    PathSpec("shield-model", "盾牌近似盒模型",
             (("outline/OutlineRenderer.java", "shieldModel", r"\baddBox\s*\("),
              ("mixin/ItemRendererMixin.java", "enchantedoutlines$renderHandOutline",
               r"\bshieldModel\s*\("),
              ("mixin/ItemInHandRendererMixin.java", "renderItemOutline", r"\bshieldModel\s*\(")),
             "BEWLR 盾牌用近似盒模型"),
    PathSpec("trident-model", "三叉戟近似盒/平面模型",
             (("outline/OutlineRenderer.java", "tridentModel", r"\baddBox\s*\("),
              ("mixin/ItemRendererMixin.java", "enchantedoutlines$renderHandOutline",
               r"\btridentModel\s*\("),
              ("mixin/ItemInHandRendererMixin.java", "renderItemOutline", r"\btridentModel\s*\(")),
             "手持用盒模型，GUI/掉落物/展示框用 TRIDENT_MODEL"),
    PathSpec("spyglass-model", "望远镜平面模型",
             (("mixin/ItemRendererMixin.java", "enchantedoutlines$renderHandOutline",
               r"SPYGLASS_MODEL"),),
             "GUI/GROUND/FIXED 用 SPYGLASS_MODEL"),
    PathSpec("bewlr-capture", "BEWLR 通用捕获（零适配兜底）",
             (("outline/OutlineRenderer.java", "renderBewlrEntityOutline", r"\brenderCaptured\s*\("),
              ("outline/BewlrCapture.java", "renderCaptured", r"\brenderCapturedV2\s*\(")),
             "捕获优先 → 反射/Geo 回退"),
    PathSpec("bewlr-lionfish", "LionfishAPI 骨骼（灾变）",
             (("outline/OutlineRenderer.java", "renderResolverFallback", r"\brenderPerCube\s*\("),
              ("outline/OutlineRenderer.java", "renderResolverFallback", r"\brenderInflated\s*\(")),
             "逐 cube 顶点法线外扩 / 整体壳回退"),
    PathSpec("bewlr-static-model", "静态字段模型（永恒星光/灾变映射表）",
             (("outline/OutlineRenderer.java", "renderResolverFallback", r"BewlrModelResolver\.find\s*\("),),
             "BewlrModelResolver 精确映射"),
    PathSpec("geo-item", "Geo 物品（GeckoLib/AzureLib）",
             (("outline/OutlineRenderer.java", "renderResolverFallback", r"geoOutline\.renderItem\s*\("),),
             "GeoOutline 贴图取样"),
    PathSpec("tacz-world", "TaCZ 枪械（世界 context）",
             (("mixin/tacz/TaczGunModelMixin.java", "enchantedoutlines$taczGunOutline",
               r"TaczGunOutline\.onGunModelRenderTail\s*\("),),
             "BedrockGunModel.render HEAD 走查（TaCZ 存在时才应用 mixin）"),
    PathSpec("tacz-gui", "TaCZ 枪械（GUI 捕获）",
             (("outline/OutlineRenderer.java", "renderBewlrEntityOutline",
               r"ItemDisplayContext\.GUI"),),
             "非 GUI 交给走查 mixin，GUI 仍走捕获"),
    PathSpec("sodium-anim-tex", "Sodium 动画纹理兼容",
             (("mixin/ItemRendererMixin.java", "enchantedoutlines$renderHandOutline",
               r"SodiumCompat\.markStackSprites\s*\("),
              ("mixin/ItemInHandRendererMixin.java", "enchantedoutlines$renderHandOutline",
               r"SodiumCompat\.markStackSprites\s*\("),
              ("mixin/GuiGraphicsMixin.java", "enchantedoutlines$renderOutline",
               r"SodiumCompat\.markStackSprites\s*\(")),
             "附魔物品精灵标记 active（独立于描边总开关）"),
)

#: 已知跳过条件（(id, 说明, 相对 mod/ 的文件, 正则, 是否允许在原文匹配)）
SKIP_CONDITIONS: tuple[tuple[str, str, str, str, bool], ...] = (
    ("no-enchant", "未附魔 / 被禁用 → ColorResolver.resolve 返回 -1（不描边）",
     "outline/ColorResolver.java",
     r"if\s*\(\s*enchantments\.isEmpty\(\)\s*\)\s*\{\s*return\s+-1\s*;", False),
    ("config-disabled", "总开关关闭 → Config.ENABLE（不描边）",
     "mixin/ItemRendererMixin.java", r"!\s*Config\.ENABLE\.get\(\)", False),
    ("thickness-zero", "厚度 ≤ 0 → 提前 return（不描边）",
     "outline/OutlineRenderer.java", r"thickness\s*<=\s*0f", False),
    ("shader-null", "描边着色器未加载 → 提前 return（不描边）",
     "outline/OutlineRenderer.java", r"this\.outlineShader\s*==\s*null", False),
    ("platform-dynamic", "平台全自绘物品（DynamicItemRenderer）→ 跳过描边",
     "outline/PlatformCompat.java", r"hasDynamicRenderer", False),
    ("capture-span-guard", "捕获几何跨度 > CAPTURE_MAX_SPAN(64) → 拒绝",
     "outline/BewlrCapture.java", r"CAPTURE_MAX_SPAN\s*=\s*64\.0f", False),
    ("capture-center-guard", "手持捕获中心距离 > CAPTURE_MAX_CENTER_DIST(16) → 拒绝",
     "outline/BewlrCapture.java", r"CAPTURE_MAX_CENTER_DIST\s*=\s*16\.0f", False),
    ("tacz-compat-off", "TaCZ/Hazen 兼容开关关闭 → 跳过",
     "outline/OutlineRenderer.java", r"ENABLE_TACZ_COMPAT|ENABLE_HAZEN_COMPAT", False),
    ("namespace-adapter-off", "命名空间适配器配置为 off → 跳过",
     "outline/OutlineRenderer.java", r'"off"\.equals', True),
    ("shape-read-fail", "贴图读取失败 → 该 sprite 无描边（不画白矩形）",
     "outline/OutlineRenderer.java", r"logShapeFallback", False),
    ("tacz-functional-node", "TaCZ 功能件节点（手臂/枪口/护木）不描边",
     "outline/TaczGunOutline.java", r"isFunctionalNode", False),
    ("geo-model-missing", "Geo 物品找不到 GeckoLib/AzureLib 模型 → 返回 false 跳过",
     "outline/GeoOutline.java", r"if\s*\(\s*data\s*==\s*null\s*\)\s*\{\s*return\s+false\s*;", False),
    ("bewlr-no-inventory", "BEWLR 无平面 inventory 变体 → 走 3D 放大壳",
     "mixin/GuiGraphicsMixin.java", r"if\s*\(\s*inventoryModel\s*==\s*null\s*\)", False),
)


#: 非描边入口的 mixin（不参与支持矩阵，但出现在 mixins.json 里属正常）
NON_OUTLINE_MIXINS: dict[str, str] = {
    "ItemRendererFoilMixin": "接管/禁用原版附魔光效（非描边入口）",
    "SpriteContentsAnimatedTextureMixin": "记录序列纹理当前帧（形状纹理帧感知）",
    "ElytraModelAccessor": "鞘翅模型 accessor（配合 ElytraLayerMixin）",
    "ElytraLayerAccessor": "鞘翅层 accessor（配合 ElytraLayerMixin）",
    "IrisShaderSkipMixin": "Iris 光影兼容（强制放行自定义描边 shader）",
}


def _registered_mixins() -> set[str]:
    """读取全部 `*.mixins.json` 的已注册 mixin 类名。

    :return: 类名集合
    """
    out: set[str] = set()
    if not os.path.isdir(vc.RESOURCES_DIR):
        return out
    for fn in sorted(os.listdir(vc.RESOURCES_DIR)):
        if not fn.endswith(".mixins.json"):
            continue
        try:
            data = json.loads(vc.read_text(os.path.join(vc.RESOURCES_DIR, fn)))
        except ValueError:
            continue
        for key in ("client", "server", "mixins"):
            for name in data.get(key, []) or []:
                out.add(str(name))
    return out


def check_mixin_coverage() -> list[Check]:
    """mixin 注册覆盖：路径矩阵引用的 mixin 必须已注册；未归类的 mixin 告警。

    :return: Check 列表
    """
    registered = _registered_mixins()
    used: dict[str, str] = {}
    for spec in RENDER_PATHS:
        for rel, _method, _pattern in spec.steps:
            if rel.startswith("mixin/"):
                used[os.path.basename(rel)[:-5]] = spec.id
    out: list[Check] = []
    for name, pid in sorted(used.items()):
        if name in registered:
            out.append(Check(f"mixin-{name}", "ok", f"mixin {name} 已注册（{pid} 依赖）"))
        else:
            out.append(Check(f"mixin-{name}", "error",
                             f"mixin {name} 未在任何 *.mixins.json 注册 → {pid} 注入不生效（该路径不支持渲染）"))
    for name in sorted(registered):
        if name in used or name in NON_OUTLINE_MIXINS:
            continue
        out.append(Check(f"mixin-unclassified-{name}", "warn",
                         f"新增 mixin {name} 未纳入支持矩阵（请确认是否新增描边渲染路径）"))
    return out


def check_render_paths() -> list[Check]:
    """检查渲染路径支持矩阵（每条路径的入口方法 + 关键调用是否存在）。

    :return: Check 列表（ok = 支持 / error = 缺失或不完整）
    """
    out: list[Check] = []
    for spec in RENDER_PATHS:
        status, evidence, missing = _eval_path(spec)
        if status == "支持":
            out.append(Check(f"path-{spec.id}", "ok",
                             f"支持 {spec.name}：{spec.note}", " ".join(evidence)))
        else:
            out.append(Check(f"path-{spec.id}", "error",
                             f"{status} {spec.name}：{'；'.join(missing)}（{spec.note}）",
                             " ".join(evidence)))
    return out


def _eval_path(spec: PathSpec) -> tuple[str, list[str], list[str]]:
    """评估一条渲染路径。

    :param spec: 路径定义
    :return: (状态, 证据列表, 缺失说明列表)
    """
    evidence: list[str] = []
    missing: list[str] = []
    status = "支持"
    for rel, method, pattern in spec.steps:
        path = os.path.join(MOD_JAVA, rel)
        skel = vc.strip_java(vc.read_text(path)) if os.path.isfile(path) else ""
        if not skel:
            status = "缺失"
            missing.append(f"{rel} 不存在")
            continue
        if rel.startswith("mixin/") and os.path.basename(rel)[:-5] not in _registered_mixins():
            status = "缺失"
            missing.append(f"{rel} 未注册到 mixins.json（注入不生效）")
            continue
        ranges = _method_ranges(skel, method)
        if not ranges:
            status = "缺失"
            missing.append(f"{rel}::{method} 不存在")
            continue
        hit = -1
        for start, end in ranges:
            m = re.search(pattern, skel[start:end + 1])
            if m:
                hit = vc.line_of(skel, start + m.start())
                break
        if hit < 0:
            if status == "支持":
                status = "不完整"
            missing.append(f"{rel}::{method} 缺少 {pattern}")
        else:
            evidence.append(f"{os.path.basename(rel)}:{hit}")
    return status, evidence, missing


def check_skip_conditions() -> list[Check]:
    """检查已知跳过条件是否仍存在于源码（语义漂移告警）。

    :return: Check 列表
    """
    out: list[Check] = []
    for sid, desc, rel, pattern, on_raw in SKIP_CONDITIONS:
        path = os.path.join(MOD_JAVA, rel)
        raw = vc.read_text(path)
        if not raw:
            out.append(Check(f"skip-{sid}", "warn", f"{desc}（源码文件不存在：{rel}）", rel))
            continue
        text = raw if on_raw else vc.strip_java(raw)
        m = re.search(pattern, text)
        if m:
            out.append(Check(f"skip-{sid}", "ok", desc,
                             f"{os.path.relpath(path, vc.ROOT)}:{vc.line_of(text, m.start())}"))
        else:
            out.append(Check(f"skip-{sid}", "warn",
                             f"跳过条件锚点未命中（语义可能已变化，请确认）：{desc}",
                             os.path.relpath(path, vc.ROOT)))
    return out


# ==================================================================
# 九、内置合成用例（自检）
# ==================================================================


def _blank(w: int = 16, h: int = 16) -> list[tuple[int, int, int, int]]:
    """生成全透明 RGBA 画布。

    :param w: 宽
    :param h: 高
    :return: RGBA 像素列表
    """
    return [(0, 0, 0, 0)] * (w * h)


def _paint(pixels: list[tuple[int, int, int, int]], w: int, h: int,
           x: int, y: int, rgb: tuple[int, int, int] = (200, 200, 210), a: int = 255) -> None:
    """画一个像素（越界忽略）。

    :param pixels: 像素列表
    :param w: 宽
    :param h: 高
    :param x: 坐标 x
    :param y: 坐标 y
    :param rgb: 颜色
    :param a: alpha
    """
    if 0 <= x < w and 0 <= y < h:
        pixels[y * w + x] = (rgb[0], rgb[1], rgb[2], a)


def synthetic_sword() -> list[tuple[int, int, int, int]]:
    """16×16 剑形：2px 斜向剑身 + 护手 + 剑柄。

    :return: RGBA 像素列表
    """
    px = _blank()
    for i in range(10):
        x, y = 3 + i, 12 - i
        _paint(px, 16, 16, x, y, (190, 200, 220))
        _paint(px, 16, 16, x + 1, y, (160, 170, 200))
        _paint(px, 16, 16, x, y - 1, (150, 160, 190))
    for i in range(3):
        _paint(px, 16, 16, 4 + i, 13 - i, (120, 90, 60))
        _paint(px, 16, 16, 3 - i, 14 + i, (110, 80, 50))
    return px


def synthetic_thin_line() -> list[tuple[int, int, int, int]]:
    """16×16 1px 竖线（细特征必须仍有描边）。

    :return: RGBA 像素列表
    """
    px = _blank()
    for y in range(2, 14):
        _paint(px, 16, 16, 8, y, (230, 120, 120))
    return px


def synthetic_donut() -> list[tuple[int, int, int, int]]:
    """16×16 方环（含 6×6 中心孔洞）。

    :return: RGBA 像素列表
    """
    px = _blank()
    for y in range(2, 14):
        for x in range(2, 14):
            if 5 <= x <= 10 and 5 <= y <= 10:
                continue
            _paint(px, 16, 16, x, y, (120, 200, 160))
    return px


def synthetic_two_parts() -> list[tuple[int, int, int, int]]:
    """16×16 两块分离形状（连通性按本体块数对齐）。

    :return: RGBA 像素列表
    """
    px = _blank()
    for y in range(2, 6):
        for x in range(2, 6):
            _paint(px, 16, 16, x, y, (200, 160, 120))
    for y in range(10, 14):
        for x in range(10, 14):
            _paint(px, 16, 16, x, y, (120, 160, 200))
    return px


def synthetic_solid() -> list[tuple[int, int, int, int]]:
    """16×16 全不透明方块（贴图无 alpha → 退化为矩形外沿，应告警）。

    :return: RGBA 像素列表
    """
    return [(180, 180, 180, 255)] * 256


def synthetic_semi_edge() -> list[tuple[int, int, int, int]]:
    """16×16 方块带半透明边缘（抗锯齿像素）。

    :return: RGBA 像素列表
    """
    px = _blank()
    for y in range(2, 14):
        for x in range(2, 14):
            edge = x in (2, 13) or y in (2, 13)
            _paint(px, 16, 16, x, y, (160, 160, 220), 128 if edge else 255)
    return px


SYNTHETIC_CASES = (
    ("sword", synthetic_sword, True),
    ("thin-line", synthetic_thin_line, True),
    ("donut", synthetic_donut, True),
    ("two-parts", synthetic_two_parts, True),
    ("semi-edge", synthetic_semi_edge, True),
    ("solid-square", synthetic_solid, False),
)


def _synthetic_texture(name: str, pixels: list[tuple[int, int, int, int]]) -> TextureData:
    """把合成像素包装成 TextureData。

    :param name: 用例名
    :param pixels: RGBA 像素列表
    :return: TextureData
    """
    return TextureData(f"<synthetic:{name}>", 16, 16, pixels, None, 1, (16, 16), (16, 16))


def run_selftest() -> list[Check]:
    """内置合成用例自检：好形状必须通过全部形状/颜色检查，全不透明必须告警。

    :return: Check 列表
    """
    out: list[Check] = []
    params = SimParams()
    for name, builder, expect_shape_ok in SYNTHETIC_CASES:
        tex = _synthetic_texture(name, builder())
        baked = bake_shape(tex, params)
        dx, dy = flat_offset_texels(params.thickness, tex.width, tex.height)
        comp = compose_flat(baked, [p[3] for p in tex.pixels], tex.width, tex.height, dx, dy)
        metrics = compute_metrics(comp, tex, dx, dy)
        checks = build_texture_checks(tex, params, baked, comp, metrics)
        bad = [c for c in checks if c.level == "error"]
        if expect_shape_ok:
            if bad:
                detail = "；".join(f"{c.id}:{c.message}" for c in bad)
                out.append(Check(f"selftest-{name}", "error", f"合成用例 {name} 未通过：{detail}"))
            else:
                out.append(Check(f"selftest-{name}", "ok",
                                 f"合成用例 {name} 通过（贴合 {metrics['boundary_coverage']:.0%}，"
                                 f"填充率 {metrics['fill_ratio']:.0%}）"))
        else:
            has_warn = any(c.id == "texture-opaque" and c.level == "warn" for c in checks)
            if bad or not has_warn:
                out.append(Check(f"selftest-{name}", "error",
                                 f"合成用例 {name} 应触发 texture-opaque 告警且无 error"))
            else:
                out.append(Check(f"selftest-{name}", "ok", "合成用例 solid-square 正确告警（贴图全不透明）"))
    out.append(_selftest_invariant_matcher())
    return out


def _selftest_invariant_matcher() -> Check:
    """检查本身的自检：向骨架文本注入已知违规，断言不变量检查能抓到。

    :return: Check
    """
    raw = vc.read_text(RENDERER_JAVA)
    if not raw:
        return Check("selftest-matcher", "warn", "OutlineRenderer.java 缺失，跳过不变量匹配器自检")
    skel = vc.strip_java(raw)
    mutations = (
        ("const-thickness-scale", r"THICKNESS_SCALE\s*=\s*0\.5f", "THICKNESS_SCALE = 0.9f"),
        ("const-diag-offsets", r"\{\s*\{\s*1\s*,\s*1\s*\}[^;]*?\}", "{{1, 0}, {0, 1}}"),
        ("mix-cap-const", r"HUE_MIX_STRENGTH_MAX\s*=\s*0\.70f", "HUE_MIX_STRENGTH_MAX = 0.95f"),
        ("pack-pure", r"\(b\s*<<\s*16\)\s*\|\s*\(g\s*<<\s*8\)\s*\|\s*r",
         "(r << 16) | (g << 8) | b"),
        ("opacity-solid", r"!\s*translucentStyleActive\s*\(\s*\)\s*\)\s*\{\s*return\s+0\s*;",
         "!translucentStyleActive()) { return 1;"),
        ("face-cull-rule", r"gui\s*\?\s*nz\s*>\s*0f", "gui ? nz < 0f"),
    )
    inv_by_id = {inv.id: inv for inv in SOURCE_INVARIANTS}
    missed: list[str] = []
    for inv_id, pattern, repl in mutations:
        inv = inv_by_id[inv_id]
        mutated = re.sub(pattern, repl, skel, count=1)
        if mutated == skel or _locate_invariant(mutated, inv) >= 0:
            missed.append(inv_id)
    if missed:
        return Check("selftest-matcher", "error",
                     f"不变量检查抓不到注入违规：{', '.join(missed)}")
    return Check("selftest-matcher", "ok",
                 f"不变量检查自检通过：{len(mutations)} 个注入违规均被捕获")


# ==================================================================
# 十、报告与 CLI
# ==================================================================


@dataclass
class TextureResult:
    """单张贴图的完整模拟结果。

    :param texture: 贴图数据
    :param params: 模拟参数
    :param baked: 烘焙结果
    :param comp: 合成结果
    :param metrics: 指标
    :param checks: 检查结论
    :param ascii: ASCII 轮廓数据
    """

    texture: TextureData
    params: SimParams
    baked: BakedShape
    comp: Composite
    metrics: dict
    checks: list[Check]
    ascii: dict

    @property
    def verdict(self) -> str:
        """判定：PASS / FAIL。

        :return: 判定文本
        """
        return "FAIL" if any(c.level == "error" for c in self.checks) else "PASS"

    def to_dict(self) -> dict:
        """转成 JSON 友好字典。

        :return: 字典
        """
        tex = self.texture
        png = tex.png_info
        return {
            "path": _rel(tex.path),
            "size": [tex.width, tex.height],
            "source_size": list(tex.source_size),
            "png": {
                "color_type": png.color_type if png else None,
                "color_type_name": png.color_type_name if png else None,
                "palette": bool(png and png.is_palette),
                "trns": bool(png and png.has_trns),
                "needs_imageio": bool(png and png.alpha_via_trns_only),
            },
            "animation": {"frames": tex.anim_frames, "frame_size": list(tex.anim_frame_size)},
            "params": {
                "color": hex_of(self.params.color),
                "thickness": self.params.thickness,
                "mix_strength": self.params.mix_strength,
                "mix_q": self.params.mix_q(),
                "opacity": self.params.opacity,
                "opacity_inner": self.baked.opacity_inner,
                "opacity_outer": self.baked.opacity_outer,
                "mix_range": self.baked.mix_range,
                "binary_alpha": self.params.binary_alpha,
                "reduce": self.params.reduce,
                "color_scale": round(self.baked.color_scale, 4),
                "luma": round(self.baked.luma, 4),
                "offset_texels": [round(self.comp.dx, 4), round(self.comp.dy, 4)],
                "expected_pure_rgb": hex_of(self.baked.pure_rgb),
            },
            "ascii": self.ascii,
            "metrics": self.metrics,
            "checks": [c.to_dict() for c in self.checks],
            "verdict": self.verdict,
        }


def _rel(path: str) -> str:
    """仓库内路径转相对路径。

    :param path: 绝对或相对路径
    :return: 相对仓库根的路径（仓库外保持绝对）
    """
    try:
        rel = os.path.relpath(path, vc.ROOT)
    except ValueError:
        return path
    return path if rel.startswith("..") else rel


def evaluate_texture(path: str, params: SimParams, ascii_size: int) -> TextureResult:
    """对单张贴图执行完整离线模拟。

    :param path: 贴图路径
    :param params: 模拟参数
    :param ascii_size: ASCII 网格最大边长
    :return: TextureResult
    """
    tex = load_texture(path)
    baked = bake_shape(tex, params)
    dx, dy = flat_offset_texels(params.thickness, tex.width, tex.height)
    comp = compose_flat(baked, [p[3] for p in tex.pixels], tex.width, tex.height, dx, dy)
    metrics = compute_metrics(comp, tex, dx, dy)
    checks = build_texture_checks(tex, params, baked, comp, metrics)
    ascii_data = build_ascii(tex, comp, ascii_size)
    return TextureResult(tex, params, baked, comp, metrics, checks, ascii_data)


def render_checks(checks: list[Check]) -> list[str]:
    """把检查结论渲染成文本行。

    :param checks: Check 列表
    :return: 文本行列表
    """
    symbols = {"ok": "✓", "warn": "⚠", "error": "✗"}
    lines: list[str] = []
    for c in checks:
        where = f"  {c.evidence}" if c.evidence else ""
        lines.append(f"  {symbols[c.level]} {c.id:<22} {c.message}{where}")
    return lines


def render_ascii_section(res: TextureResult) -> list[str]:
    """渲染单张贴图的 ASCII 轮廓数据。

    :param res: 模拟结果
    :return: 文本行列表
    """
    a = res.ascii
    if not a["body"]:
        return ["  （ASCII 网格已关闭：--no-ascii）"]
    lines = ["  [源贴图 alpha] '#'=不透明 '+'=半透明 '.'=透明"]
    lines.extend("    " + row for row in a["body"])
    lines.append("  [扁平描边合成] 'B'=本体 'o'=可见描边 '.'=空")
    lines.extend("    " + row for row in a["composite"])
    if a["color_legend"]:
        legend = "  ".join(f"{e['symbol']}={e['rgb']}×{e['count']}" for e in a["color_legend"])
        lines.append(f"  [颜色图例] {legend}")
        lines.extend("    " + row for row in a["color_map"])
    return lines


def render_texture_text(res: TextureResult, show_ascii: bool) -> list[str]:
    """渲染单张贴图的人类可读报告。

    :param res: 模拟结果
    :param show_ascii: 是否输出 ASCII 网格
    :return: 文本行列表
    """
    tex = res.texture
    lines = [f"── 贴图：{_rel(tex.path)}  {tex.width}×{tex.height}（原图 {tex.source_size[0]}×{tex.source_size[1]}）"]
    opacity_text = (f"不透明度 {res.params.opacity:g}% "
                    f"(外沿 {res.baked.opacity_inner:.2f}/内侧 {res.baked.opacity_outer:.2f})"
                    if res.params.translucent
                    else "实心风格（贴图原 alpha，不渐隐）")
    lines.append(
        f"  参数：描边色 {hex_of(res.params.color)} · 厚度 {res.params.thickness:g} · "
        f"平移 {res.comp.dx:.2f}×{res.comp.dy:.2f} texel · 混色 {res.params.mix_strength:g}% "
        f"(档 {res.params.mix_q()}) · {opacity_text} · "
        f"硬切 {'是' if res.params.binary_alpha else '否'} · 压暗 {'是' if res.params.reduce else '否'}"
    )
    info = tex.png_info
    fmt = (f"PNG color_type={info.color_type}（{info.color_type_name}）"
           f" · 索引色+tRNS={'是' if info.alpha_via_trns_only else '否'}"
           if info else "PNG 结构未知")
    lines.append(f"  格式：{fmt} · 动画 {tex.anim_frames} 帧 · 帧尺寸 {tex.anim_frame_size[0]}×{tex.anim_frame_size[1]}")
    if show_ascii:
        lines.extend(render_ascii_section(res))
    m = res.metrics
    lines.append(
        f"  指标：本体 {m['body_pixels']} px · 可见描边 {m['outline_pixels']} px · "
        f"填充率 {m['fill_ratio']:.0%} · 并集填充 {m['union_fill']:.0%} · 四角 {m['corner_fill']}/4"
    )
    lines.append(
        f"        边界覆盖 {m['boundary_coverage']:.0%} · 贴合距离 max {m['hug_max']} "
        f"mean {m['hug_mean']:.2f} · 孤立描边 {m['isolated_components']} · "
        f"孔洞 {m['hole_pixels']} px（深处被填 {m['deep_hole_covered']}）"
    )
    lines.extend(render_checks(res.checks))
    lines.append(f"  结论：{res.verdict}")
    return lines


def expand_texture_paths(items: list[str]) -> list[str]:
    """展开贴图参数（目录 → 递归全部 .png）。

    :param items: 用户传入的路径列表
    :return: 展开后的 PNG 文件列表
    """
    out: list[str] = []
    for item in items:
        if os.path.isdir(item):
            for dirpath, dirnames, filenames in os.walk(item):
                dirnames.sort()
                for fn in sorted(filenames):
                    if fn.lower().endswith(".png"):
                        out.append(os.path.join(dirpath, fn))
        elif os.path.isfile(item):
            out.append(item)
        else:
            raise RuntimeError(f"贴图路径不存在: {item}")
    return out


def build_report(args) -> tuple[dict, list[str]]:
    """运行全部检查并组装报告。

    :param args: 命令行参数
    :return: (JSON 字典, 文本行列表)
    """
    sections: list[str] = []
    data: dict = {"tool": "check_outline_algorithm", "version": 1}

    source_checks: list[Check] = []
    path_checks: list[Check] = []
    skip_checks: list[Check] = []
    selftest_checks: list[Check] = []
    texture_results: list[TextureResult] = []

    if not args.skip_source:
        source_checks = check_source_invariants()
        sections.append("=== 1. 源码算法不变量（OutlineRenderer.java）===")
        sections.extend(render_checks(source_checks))
    if not args.skip_paths:
        path_checks = check_render_paths() + check_mixin_coverage()
        skip_checks = check_skip_conditions()
        sections.append("")
        sections.append("=== 2. 渲染路径支持矩阵 ===")
        sections.extend(render_checks(path_checks))
        sections.append("  ── 已知跳过条件（不描边，属预期/记录）──")
        sections.extend(render_checks(skip_checks))
    if not args.skip_selftest:
        selftest_checks = run_selftest()
        sections.append("")
        sections.append("=== 3. 内置合成用例自检 ===")
        sections.extend(render_checks(selftest_checks))

    if args.texture:
        paths = expand_texture_paths(args.texture)
        for p in paths:
            texture_results.append(evaluate_texture(p, args.sim_params, args.ascii_size))
        sections.append("")
        sections.append(f"=== 4. 贴图离线模拟（{len(texture_results)} 张）===")
        show_all = args.ascii or len(texture_results) == 1
        for res in texture_results:
            sections.extend(render_texture_text(res, show_all or args.ascii))
            sections.append("")

    data["source"] = {"checks": [c.to_dict() for c in source_checks]}
    data["paths"] = {
        "render_paths": [c.to_dict() for c in path_checks],
        "skip_conditions": [c.to_dict() for c in skip_checks],
    }
    data["selftest"] = {"checks": [c.to_dict() for c in selftest_checks]}
    data["textures"] = [r.to_dict() for r in texture_results]

    all_checks = source_checks + path_checks + selftest_checks + \
        [c for r in texture_results for c in r.checks]
    errors = sum(1 for c in all_checks if c.level == "error")
    warns = sum(1 for c in all_checks if c.level == "warn")
    data["summary"] = {
        "ok": sum(1 for c in all_checks if c.level == "ok"),
        "warnings": warns,
        "errors": errors,
        "verdict": "FAIL" if errors else "PASS",
    }
    sections.append("")
    sections.append(f"总结：ok {data['summary']['ok']} · warn {warns} · error {errors} → "
                    f"{data['summary']['verdict']}")
    return data, sections


def build_parser() -> argparse.ArgumentParser:
    """构造命令行解析器。

    :return: ArgumentParser
    """
    parser = argparse.ArgumentParser(
        prog="check_outline_algorithm",
        description="离线描边算法检查：源码不变量 + 渲染路径矩阵 + 贴图模拟（AI 可读轮廓数据）",
    )
    parser.add_argument("-t", "--texture", nargs="+", action="extend", default=[],
                        help="贴图路径（PNG 文件或目录，可多个/多次）")
    parser.add_argument("--color", default=None, help="描边色 RRGGBB（默认读 Config.defaultColor，回退 FFC0CB）")
    parser.add_argument("--thickness", type=float, default=1.0, help="描边厚度（默认 1.0）")
    parser.add_argument("--mix", type=float, default=0.0, help="混色强度 0..100（默认 0 = 纯色）")
    parser.add_argument("--opacity", type=float, default=50.0,
                        help="描边不透明度 10..100（默认 50；仅半透明风格生效，--solid 时忽略）")
    parser.add_argument("--solid", action="store_true",
                        help="实心风格模拟（非半透明轮廓包：alpha = 贴图原值，不乘系数不渐隐）")
    parser.add_argument("--binary", action="store_true", help="硬切 alpha（展示框 FIXED 形状纹理二值化）")
    parser.add_argument("--reduce", action="store_true", help="按贴图平均亮度压暗（独立纹理路径）")
    parser.add_argument("--ascii", action="store_true", help="强制输出 ASCII 轮廓网格（多张时默认只输出摘要）")
    parser.add_argument("--no-ascii", action="store_true", help="不生成 ASCII 网格（JSON 体积小，适合批量）")
    parser.add_argument("--ascii-size", type=int, default=DEFAULT_ASCII_SIZE,
                        help=f"ASCII 网格最大边长（默认 {DEFAULT_ASCII_SIZE}）")
    parser.add_argument("--json", action="store_true", help="输出 JSON（AI 可读，含 ASCII 网格）")
    parser.add_argument("--out", default=None, help="把 JSON 写入指定文件")
    parser.add_argument("--skip-source", action="store_true", help="跳过源码不变量检查")
    parser.add_argument("--skip-paths", action="store_true", help="跳过渲染路径支持矩阵")
    parser.add_argument("--skip-selftest", action="store_true", help="跳过内置合成用例自检")
    return parser


def _default_color() -> tuple[int, int, int]:
    """读取 Config.defaultColor（解析失败回退 FFC0CB）。

    :return: (R, G, B)
    """
    raw = vc.read_text(vc.CONFIG_JAVA)
    m = re.search(r'defaultColor"\s*,\s*"([0-9A-Fa-f]{6})"', raw)
    if m:
        parsed = parse_hex_color(m.group(1))
        if parsed:
            return parsed
    return DEFAULT_COLOR


def main(argv: list[str] | None = None) -> int:
    """命令行入口。

    :param argv: 参数列表（默认 sys.argv[1:]）
    :return: 退出码（0 通过 / 1 存在 error / 2 环境问题）
    """
    parser = build_parser()
    args = parser.parse_args(argv)
    vc.enable_utf8_stdout()

    color = DEFAULT_COLOR
    if args.color:
        parsed = parse_hex_color(args.color)
        if parsed is None:
            print("--color 需要 RRGGBB 形式的十六进制颜色", file=sys.stderr)
            return 2
        color = parsed
    else:
        color = _default_color()
    args.sim_params = SimParams(color=color, thickness=args.thickness, mix_strength=args.mix,
                                opacity=args.opacity, binary_alpha=args.binary, reduce=args.reduce,
                                translucent=not args.solid)
    args.ascii_size = 0 if args.no_ascii else max(8, args.ascii_size)

    try:
        data, lines = build_report(args)
    except RuntimeError as exc:
        print(f"错误: {exc}", file=sys.stderr)
        return 2

    if args.json:
        print(json.dumps(data, ensure_ascii=False, indent=2))
    else:
        print("\n".join(lines))
    if args.out:
        try:
            with open(args.out, "w", encoding="utf-8") as fh:
                json.dump(data, fh, ensure_ascii=False, indent=2)
        except OSError as exc:
            print(f"写入 {args.out} 失败: {exc}", file=sys.stderr)
            return 2
    return 1 if data["summary"]["errors"] else 0


if __name__ == "__main__":
    sys.exit(main())
