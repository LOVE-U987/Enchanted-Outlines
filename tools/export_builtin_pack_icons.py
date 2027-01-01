"""
导出内置轮廓包卡的图标 PNG（与 mod 内程序绘制的图标逐像素一致）。

背景：内置包卡（内置算法 / RPG 虹灯）的图标资源打包在 mod JAR 内
（OutlinePackSelectScreen#registerBuiltinIconFromResource 经 ResourceManager
读取），玩家可通过**资源包（resource pack）**同名路径覆盖自定义：

    assets/enchanted_outlines/textures/outlinepack_icon/builtin_procedural.png
    assets/enchanted_outlines/textures/builtin_rpg_rainbow.png

本工具导出「程序绘制的兜底原图」为 PNG。

📁 权威副本（随 JAR 打包）位于：
    src/main/resources/assets/enchanted_outlines/textures/outlinepack_icon/
        builtin_translucent.png
⚠️ 2027-01-02 起：本脚本**只导出 `builtin_translucent.png`**（半透明轮廓卡 128×128 RGBA
兜底图）。`builtin_procedural.png`（1080×1080 RGB）与 `builtin_rpg_rainbow.png`（1071×1080 RGBA）
是 1080 美术图、不由本脚本生成，**脚本不得覆盖它们**。旧函数 build_builtin_icon /
build_rainbow_icon 仅保留作美术底稿参考，不参与导出。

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

# ── 半透明轮廓卡（金色 #E0A54F 渐隐环：内 α=0.5 → 外 α=0.2）────────
TRANSLUCENT_RING_INNER = 30.0
TRANSLUCENT_RING_OUTER = 60.0
TRANSLUCENT_CENTER_ABGR = 0xFF1C212B
TRANSLUCENT_BG_ABGR = 0xFF0A0D12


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


def translucent_pixel_abgr(dist: float) -> int:
    """半透明轮廓兜底图标单像素（与 Java OutlinePackSelectScreen.translucentIconPixel 同公式）。

    :param dist: 到图标中心的像素距离
    :return: ABGR 打包像素
    """
    if TRANSLUCENT_RING_INNER < dist < TRANSLUCENT_RING_OUTER:
        t = (dist - TRANSLUCENT_RING_INNER) / (TRANSLUCENT_RING_OUTER - TRANSLUCENT_RING_INNER)
        # Java Math.round(double) = floor(v + 0.5)（Python round 为银行家舍入，不可直接用）
        alpha = int(math.floor(255.0 * (0.5 - 0.3 * t) + 0.5))
        return (alpha << 24) | (0x4F << 16) | (0xA5 << 8) | 0xE0
    if dist <= TRANSLUCENT_RING_INNER:
        return TRANSLUCENT_CENTER_ABGR
    return TRANSLUCENT_BG_ABGR


def build_translucent_icon() -> Image.Image:
    """半透明轮廓卡：金色渐隐环 + 暗内盘/暗底（与 Java 兜底实现同公式）。"""
    img = Image.new("RGBA", (SIZE, SIZE), (0, 0, 0, 0))
    px = img.load()
    cx = SIZE // 2
    cy = SIZE // 2
    for y in range(SIZE):
        for x in range(SIZE):
            dx = x - cx
            dy = y - cy
            dist = math.sqrt(dx * dx + dy * dy)
            px[x, y] = _abgr_to_rgba(translucent_pixel_abgr(dist))
    return img


def _argb_to_abgr(argb: int) -> int:
    """复刻 Java OutlinePackSelectScreen.argbToAbgr（ImageIO getRGB ARGB → NativeImage ABGR）。

    :param argb: ARGB 打包值
    :return: ABGR 打包值
    """
    return (argb & 0xFF000000) | ((argb & 0xFF) << 16) | (argb & 0xFF00) | ((argb >> 16) & 0xFF)


def selftest_translucent(icon: Image.Image) -> None:
    """资源路径自检：PNG 像素经 getRGB(ARGB) → argbToAbgr 后与 Java 兜底像素逐点一致。

    :param icon: build_translucent_icon() 的产物
    :raises AssertionError: 存在不一致像素
    """
    half = SIZE // 2
    for y in range(SIZE):
        for x in range(SIZE):
            r, g, b, a = icon.getpixel((x, y))
            argb = (a << 24) | (r << 16) | (g << 8) | b
            dx = x - half
            dy = y - half
            expected = translucent_pixel_abgr(math.sqrt(dx * dx + dy * dy))
            if _argb_to_abgr(argb) != expected:
                raise AssertionError(f"像素({x},{y}) 资源路径与 Java 兜底不一致")


def build_builtin_icon() -> Image.Image:
    """旧版程序图：暗底扫描线 + 金环（仅供美术底稿参考，不参与导出）。"""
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
    """旧版程序图：HSB 彩虹环 + 暗色内盘（仅供美术底稿参考，不参与导出）。"""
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

    # 只导出半透明轮廓卡（两张 1080 美术图不由本脚本生成，禁止覆盖）
    icon = build_translucent_icon()
    selftest_translucent(icon)
    print("自检通过：资源路径 ARGB→ABGR 与 Java 兜底逐像素一致")
    targets = {
        "builtin_translucent.png": icon,
    }
    for name, img in targets.items():
        path = out_dir / name
        # 存 RGBA 真彩（禁 palette+tRNS：铁律 1 的 alpha 丢失事故）
        img.save(path, format="PNG")
        print(f"写入 {path}  ({img.width}x{img.height} RGBA)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
