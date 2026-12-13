"""RPG 虹灯图标后期：裁切居中 / 透明主图 / 暗底海报 / 色相周期条。

只做排版与背景，不改动 Blender 渲出的像素（泛光已在 Blender 合成器里做好）。
"""

import os

from PIL import Image, ImageDraw, ImageFilter, ImageFont

OUT_DIR = os.path.dirname(os.path.abspath(__file__))
SRC = os.path.join(OUT_DIR, "icon_gradient_2048.png")
SIZE = 2048
MARGIN_RATIO = 0.055


def trim(img, threshold=6):
    alpha = img.getchannel("A")
    bbox = alpha.point(lambda v: 255 if v > threshold else 0).getbbox()
    return img.crop(bbox) if bbox else img


def center_on_canvas(img, size, margin_ratio):
    inner = int(size * (1 - 2 * margin_ratio))
    w, h = img.size
    scale = min(inner / w, inner / h)
    new = (max(1, int(w * scale)), max(1, int(h * scale)))
    resized = img.resize(new, Image.LANCZOS)
    canvas = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    canvas.paste(resized, ((size - new[0]) // 2, (size - new[1]) // 2), resized)
    return canvas


def radial_background(size, inner=(14, 18, 32), outer=(3, 4, 9)):
    bg = Image.new("RGB", (size, size))
    px = bg.load()
    cx = cy = size / 2.0
    max_d = (cx ** 2 + cy ** 2) ** 0.5
    for y in range(size):
        for x in range(0, size):
            d = (((x - cx) ** 2 + (y - cy) ** 2) ** 0.5) / max_d
            t = min(1.0, d ** 1.15)
            px[x, y] = (
                int(inner[0] + (outer[0] - inner[0]) * t),
                int(inner[1] + (outer[1] - inner[1]) * t),
                int(inner[2] + (outer[2] - inner[2]) * t),
            )
    return bg


def main():
    src = Image.open(SRC).convert("RGBA")
    trimmed = trim(src)
    icon = center_on_canvas(trimmed, SIZE, MARGIN_RATIO)
    icon_path = os.path.join(OUT_DIR, "enchanted_outlines_rpg_rainbow_icon_2048.png")
    icon.save(icon_path)

    # 暗底海报：径向渐变 + 轻微暗角
    poster = radial_background(SIZE).convert("RGBA")
    poster.alpha_composite(icon)
    vignette = Image.new("L", (SIZE, SIZE), 0)
    dv = ImageDraw.Draw(vignette)
    dv.ellipse([-int(SIZE * 0.25), -int(SIZE * 0.25), int(SIZE * 1.25), int(SIZE * 1.25)], fill=255)
    vignette = vignette.filter(ImageFilter.GaussianBlur(SIZE * 0.12))
    dark = Image.new("RGBA", (SIZE, SIZE), (0, 0, 0, 0))
    dark.paste((0, 0, 0, 90), (0, 0, SIZE, SIZE), Image.eval(vignette, lambda v: 255 - v))
    poster.alpha_composite(dark)
    poster_path = os.path.join(OUT_DIR, "enchanted_outlines_rpg_rainbow_poster_2048.png")
    poster.convert("RGB").save(poster_path)

    # 色相周期条：5 帧真实时间样张横排
    frames = []
    for k in range(5):
        p = os.path.join(OUT_DIR, "cycle_t%ds.png" % k)
        if os.path.exists(p):
            frames.append((k, trim(Image.open(p).convert("RGBA"))))
    if frames:
        cell = 640
        gap = 24
        pad = 28
        label_h = 56
        strip_w = pad * 2 + cell * len(frames) + gap * (len(frames) - 1)
        strip_h = pad * 2 + cell + label_h
        strip = Image.new("RGBA", (strip_w, strip_h), (7, 9, 16, 255))
        draw = ImageDraw.Draw(strip)
        font = None
        for candidate in (r"C:\Windows\Fonts\arialbd.ttf", r"C:\Windows\Fonts\arial.ttf"):
            if os.path.exists(candidate):
                font = ImageFont.truetype(candidate, 34)
                break
        for i, (k, img) in enumerate(frames):
            inner = cell - 24
            w, h = img.size
            scale = min(inner / w, inner / h)
            resized = img.resize((max(1, int(w * scale)), max(1, int(h * scale))), Image.LANCZOS)
            ox = pad + i * (cell + gap) + (cell - resized.size[0]) // 2
            oy = pad + (cell - resized.size[1]) // 2
            strip.alpha_composite(resized, (ox, oy))
            if font:
                label = "%ds" % k
                tw = draw.textlength(label, font=font)
                draw.text((pad + i * (cell + gap) + (cell - tw) / 2, pad + cell + 8),
                          label, font=font, fill=(190, 200, 220, 255))
        strip_path = os.path.join(OUT_DIR, "enchanted_outlines_rpg_rainbow_cycle_strip.png")
        strip.convert("RGB").save(strip_path)
    else:
        strip_path = None

    print("icon:", icon_path)
    print("poster:", poster_path)
    print("strip:", strip_path)
    print("trimmed bbox:", trimmed.size, "-> canvas", icon.size)


if __name__ == "__main__":
    main()
