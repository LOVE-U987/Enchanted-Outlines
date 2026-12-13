"""
导出内置轮廓包卡的图标 PNG（与 mod 内程序绘制的图标逐像素一致）。

背景：内置包卡（内置算法 / RPG 虹灯）的图标资源打包在 mod JAR 内
（OutlinePackSelectScreen#registerBuiltinIconFromResource 经 ResourceManager
读取），玩家可通过**资源包（resource pack）**同名路径覆盖自定义：

    assets/enchanted_outlines/textures/outlinepack_icon/builtin_procedural.png
    assets/enchanted_outlines/textures/builtin_rpg_rainbow.png

本工具把「程序绘制的原图」导出成 PNG，作为资源包覆盖的底稿。

📁 权威副本（随 JAR 打包）位于：
    src/main/resources/assets/enchanted_outlines/textures/outlinepack_icon/
        builtin_procedural.png
        builtin_rpg_rainbow.png
本工具默认就写到这个目录。

⚠️ 通道打包：Java 侧调用 `NativeImage.setPixelRGBA(x, y, argb)`，该 API 收的是
**ABGR** 打包值（低字节=R，次低=G，第三=B，最高=A）。源码里若写成 RGB 序的
`0xFFFFE578`（注释写"金环"），屏幕上实际显示的是 R=0x78 G=0xE5 B=0xFF
（浅蓝），不是金色。2026-12-06 已把 Java 常量修正为 ABGR 口径的 `0xFF78E5FF`
（= 真金 #FFE578），本脚本同步按该口径还原像素，保证「导出 → 替换」零视觉差异。

用法：

    python tools/export_builtin_pack_icons.py
    python tools/export_builtin_pack_icons.py --out "C:\\path\\to\\resourcepack\\assets\\enchanted_outlines\\textures\\outlinepack_icon"
"""

from __future__ import annotations

import argparse
import math
from pathlib import Path

from PIL import Image

SIZE = 128

# ── 内置算法卡（金环 + 暗底扫描线）──────────────────────────────
# 注意：下列常量是 **NativeImage.setPixelRGBA 的 ABGR 打包值**，
# 导出时按真实显示通道还原（见 _abgr_to_rgba）。
BUILTIN_RING_ABGR = 0xFF78E5FF  # 真金 #FFE578(A=FF B=78 G=E5 R=FF)
BUILTIN_BASE_A_ABGR = 0xFF322828
BUILTIN_BASE_B_ABGR = 0xFF201414

# ── RPG 虹灯卡（HSB 彩虹环 + 暗色内盘）──────────────────────────
RAINBOW_CENTER_ABGR = 0xFF181C22
RAINBOW_BG_ABGR = 0xFF241E2E


def _abgr_to_rgba(abgr: int) -> tuple[int, int, int, int]:
    """把 NativeImage.setPixelRGBA 用的 ABGR 打包值转成 Pillow 的 RGBA。"""
    return (
        abgr & 0xFF,
        (abgr >> 8) & 0xFF,
        (abgr >> 16) & 0xFF,
        (abgr >> 24) & 0xFF,
    )


def hsb_to_rgb(hue: float, saturation: float, brightness: float) -> int:
    """Java `java.awt.Color.HSBtoRGB` 的等价实现（返回 0xRRGGBB）。"""
    if saturation == 0.0:
        value = int(brightness * 255.0 + 0.5)
        return (value << 16) | (value << 8) | value
    h = (hue - math.floor(hue)) * 6.0
    f = h - math.floor(h)
    p = brightness * (1.0 - saturation)
    q = brightness * (1.0 - saturation * f)
    t = brightness * (1.0 - saturation * (1.0 - f))
    r = g = b = 0
    case = int(h)
    if case == 0:
        r, g, b = brightness, t, p
    elif case == 1:
        r, g, b = q, brightness, p
    elif case == 2:
        r, g, b = p, brightness, t
    elif case == 3:
        r, g, b = p, q, brightness
    elif case == 4:
        r, g, b = t, p, brightness
    else:
        r, g, b = brightness, p, q
    return (
        (int(r * 255.0 + 0.5) << 16)
        | (int(g * 255.0 + 0.5) << 8)
        | int(b * 255.0 + 0.5)
    )


def build_builtin_icon() -> Image.Image:
    """内置算法卡：暗底扫描线 + 金环（与 Java 实现同坐标公式）。"""
    img = Image.new("RGBA", (SIZE, SIZE), (0, 0, 0, 0))
    px = img.load()
    half = SIZE // 2
    for y in range(SIZE):
        for x in range(SIZE):
            dx = x - half
            dy = y - half
            dist = math.sqrt(dx * dx + dy * dy)
            if 56 < dist < 62:
                px[x, y] = _abgr_to_rgba(BUILTIN_RING_ABGR)
            elif ((x + y) // 12) % 2 == 0:
                px[x, y] = _abgr_to_rgba(BUILTIN_BASE_A_ABGR)
            else:
                px[x, y] = _abgr_to_rgba(BUILTIN_BASE_B_ABGR)
    return img


def build_rainbow_icon() -> Image.Image:
    """RPG 虹灯卡：HSB 彩虹环 + 暗色内盘（与 Java 实现同坐标公式）。"""
    img = Image.new("RGBA", (SIZE, SIZE), (0, 0, 0, 0))
    px = img.load()
    cx = SIZE // 2
    cy = SIZE // 2
    for y in range(SIZE):
        for x in range(SIZE):
            dx = x - cx
            dy = y - cy
            dist = math.sqrt(dx * dx + dy * dy)
            if 44 < dist < 60:
                hue = (math.atan2(dy, dx) / (2 * math.pi) + 1.0) % 1.0
                rgb = hsb_to_rgb(hue, 1.0, 1.0)
                # Java: argb = 0xFF000000 | rgb → setPixelRGBA 走 ABGR → R/B 互换
                px[x, y] = (rgb & 0xFF, (rgb >> 8) & 0xFF, (rgb >> 16) & 0xFF, 0xFF)
            elif dist < 26:
                px[x, y] = _abgr_to_rgba(RAINBOW_CENTER_ABGR)
            else:
                px[x, y] = _abgr_to_rgba(RAINBOW_BG_ABGR)
    return img


def main() -> int:
    parser = argparse.ArgumentParser(
        prog="export_builtin_pack_icons",
        description="导出内置轮廓包卡图标 PNG（与 mod 内程序绘制逐像素一致）",
    )
    default_out = Path("src/main/resources/assets/enchanted_outlines/textures/outlinepack_icon")
    parser.add_argument(
        "--out",
        default=str(default_out),
        help=f"输出目录（默认：{default_out}）",
    )
    args = parser.parse_args()

    out_dir = Path(args.out)
    out_dir.mkdir(parents=True, exist_ok=True)

    targets = {
        "builtin_procedural.png": build_builtin_icon(),
        "builtin_rpg_rainbow.png": build_rainbow_icon(),
    }
    for name, img in targets.items():
        path = out_dir / name
        # 存 RGBA 真彩（禁 palette+tRNS：铁律 1 的 alpha 丢失事故）
        img.save(path, format="PNG")
        print(f"写入 {path}  ({img.width}x{img.height} RGBA)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
