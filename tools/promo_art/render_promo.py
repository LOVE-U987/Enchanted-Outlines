"""Programmatic promo art for Enchanted Outlines.

Pulls real vanilla 1.21.1 item textures out of the local Minecraft client jar and
reproduces the mod's flat-outline semantics (whole-quad copies offset along the 4
diagonals, original silhouette left to the item itself) to compose platform art.
No generative image model is involved: every pixel comes from game assets + this script.

Outputs (written next to this file):
  banner_1920x960.png/.jpg  2:1   Modrinth gallery / featured card
  hero_1920x1080.png        16:9  CurseForge gallery
  logo_1024x1024.png        1:1   project icon (CF asks for >= 400x400)
  palette_1920x420.png            section header / palette proof

Usage: python tools/promo_art/render_promo.py
"""

from __future__ import annotations

import math
import os
import zipfile

import numpy as np
from PIL import Image, ImageDraw, ImageFilter, ImageFont

# ------------------------------------------------------------------ constants

MC_JAR = r"C:\Users\97128\.gradle\caches\fabric-loom\1.21.1\minecraft-client.jar"
OUT_DIR = os.path.dirname(os.path.abspath(__file__))

# Copied from Config.ENCHANT_COLORS defaults (Config.java) so art matches the mod.
COLORS = {
    "sharpness": 0xFFD700,
    "fire_aspect": 0xFF6A00,
    "silk_touch": 0xF0F8FF,
    "efficiency": 0xF5DEB3,
    "protection": 0x87CEEB,
    "unbreaking": 0x9ACD32,
    "mending": 0x9FE2BF,
    "default": 0xFFC0CB,
}

LINEUP = [
    ("diamond_sword", "sharpness"),
    ("netherite_sword", "fire_aspect"),
    ("golden_apple", "silk_touch"),
    ("diamond_pickaxe", "efficiency"),
    ("diamond_chestplate", "protection"),
    ("bow", "unbreaking"),
    ("mace", "default"),
    ("elytra", "mending"),
]

DIAG_OFFSETS = [(1, 1), (1, -1), (-1, 1), (-1, -1)]  # OutlineRenderer.DIAG_OFFSETS

# Ring thickness in sprite texels. The mod uses ~1 texel at default thickness; promo art
# reads better slightly heavier, but anything above ~3 collapses into a solid plate.
RING_TEXELS = 1.6
FEATHER = 1.1
PAD = 5  # sprite-space margin so the ring is not clipped

FONTS = {
    "display": r"C:\Windows\Fonts\bahnschrift.ttf",
    "bold": r"C:\Windows\Fonts\segoeuib.ttf",
    "light": r"C:\Windows\Fonts\segoeuisl.ttf",
}

_sprite: dict[str, Image.Image] = {}
_mask: dict[str, np.ndarray] = {}


def rgb(hexv: int) -> tuple[int, int, int]:
    return (hexv >> 16) & 255, (hexv >> 8) & 255, hexv & 255


# ------------------------------------------------------------------ assets

def load_texture(name: str) -> Image.Image:
    with zipfile.ZipFile(MC_JAR) as z:
        names = set(z.namelist())
        for base in ("assets/minecraft/textures/item/", "assets/minecraft/items/"):
            path = base + name + ".png"
            if path in names:
                with z.open(path) as f:
                    im = Image.open(f)
                    im.load()
                    return im.convert("RGBA")
    raise FileNotFoundError(f"texture not in jar: {name}")


def preload() -> None:
    for name, _ in LINEUP:
        t = load_texture(name)
        _sprite[name] = t
        _mask[name] = np.asarray(t)[:, :, 3].astype(np.float32) / 255.0


# ------------------------------------------------------------------ outline

def shifted(mask: np.ndarray, sx: int, sy: int) -> np.ndarray:
    """out[y+sy, x+sx] = mask[y, x]; anything pushed out of range is discarded."""
    out = np.zeros_like(mask)
    h, w = mask.shape
    dy0, dy1 = max(0, sy), min(h, h + sy)
    dx0, dx1 = max(0, sx), min(w, w + sx)
    if dy1 <= dy0 or dx1 <= dx0:
        return out
    out[dy0:dy1, dx0:dx1] = mask[dy0 - sy:dy1 - sy, dx0 - sx:dx1 - sx]
    return out


def outline_field(mask: np.ndarray, radius: float, fade: float = 1.4) -> np.ndarray:
    """Copies of the sprite offset by +-t along the 4 diagonals, stacked with falloff.

    The silhouette interior is intentionally NOT painted by this field: the item is
    composited on top in the real renderer, and filling it here is exactly what turns
    a sparse sprite (bow, elytra) into a solid colored plate.
    """
    h, w = mask.shape
    field = np.zeros((h, w), np.float32)
    steps = max(1, int(math.ceil(radius)))
    for i in range(steps):
        off = float(i + 1)
        t = min(off, radius)
        a = (1.0 - (off - 1.0) / max(radius, 1e-6)) ** fade
        for dx, dy in DIAG_OFFSETS:
            field = np.maximum(
                field, shifted(mask, int(round(dx * t)), int(round(dy * t))) * a
            )
    return np.clip(field, 0.0, 1.0)


def color_layer(field: np.ndarray, color, px: int, alpha_scale: float, blur: int) -> Image.Image:
    arr = np.zeros((*field.shape, 4), np.uint8)
    arr[:, :, 0], arr[:, :, 1], arr[:, :, 2] = color
    arr[:, :, 3] = np.clip(field * 255 * alpha_scale, 0, 255).astype(np.uint8)
    img = Image.fromarray(arr, "RGBA").resize((px, px), Image.LANCZOS)
    if blur:
        img = img.filter(ImageFilter.GaussianBlur(blur))
    return img


def stamp(canvas: Image.Image, name: str, color_hex: int, cx: int, cy: int,
          texel: int, bloom: float = 0.5, ring_alpha: float = 1.0,
          ring: float | None = None, pad: int | None = None,
          feather: float | None = None) -> dict:
    """Draw one prop: halo, then offset ring, then the item itself.

    A sprite whose art runs along a diagonal (diamond sword) degenerates here: two of
    the four offset directions are parallel to the blade, so copies stack inside the
    silhouette and a heavy ring reads as a solid plate. Keep the ring thin and let the
    item cover the interior.
    """
    mask = _mask[name]
    sprite = _sprite[name]
    col = rgb(color_hex)
    ring = RING_TEXELS if ring is None else ring
    pad = PAD if pad is None else pad
    feather = FEATHER if feather is None else feather

    padded = np.pad(mask, pad, mode="constant")
    field = outline_field(padded, radius=ring, fade=feather)

    span = sprite.width + 2 * pad
    full = span * texel
    origin = (int(cx - full / 2), int(cy - full / 2))

    stats = {"ring_px": int((field > 0.1).sum()), "mask_px": int((mask > 0.5).sum())}

    if bloom > 0:
        bl = color_layer(field, col, int(full * 1.18), bloom * 0.7,
                         max(5, int(texel * 1.0)))
        canvas.alpha_composite(bl, (int(cx - bl.width / 2), int(cy - bl.height / 2)))

    ring_img = color_layer(field, col, full, ring_alpha, max(1, texel // 5))
    canvas.alpha_composite(ring_img, origin)

    n = sprite.resize((sprite.width * texel, sprite.height * texel), Image.NEAREST)
    off = pad * texel
    canvas.alpha_composite(n, (origin[0] + off, origin[1] + off))
    return stats


# ------------------------------------------------------------------ background

def gradient_bg(w, h, top, bottom, glow=None) -> Image.Image:
    ys = np.linspace(0.0, 1.0, h, dtype=np.float32)[:, None]
    arr = np.stack(
        [np.broadcast_to(top[i] + (bottom[i] - top[i]) * ys, (h, w)) for i in range(3)],
        axis=2,
    )
    img = Image.fromarray(np.clip(arr, 0, 255).astype(np.uint8), "RGB").convert("RGBA")
    if glow:
        g = Image.new("RGBA", (w, h), (0, 0, 0, 0))
        d = ImageDraw.Draw(g)
        d.ellipse((-w * 0.3, h * 0.0, w * 1.3, h * 2.1), fill=(*glow, 58))
        img.alpha_composite(g.filter(ImageFilter.GaussianBlur(max(w, h) // 7)))
    return img


def vignette(img, strength=0.55):
    w, h = img.size
    x = np.linspace(-1, 1, w, dtype=np.float32)[None, :]
    y = np.linspace(-1, 1, h, dtype=np.float32)[:, None]
    r = np.sqrt((x * 1.05) ** 2 + (y * 1.05) ** 2)
    m = np.clip(1.0 - (r - 0.5) * strength, 0.0, 1.0)
    a = np.asarray(img).astype(np.float32)
    a[:, :, :3] *= m[:, :, None]
    return Image.fromarray(a.astype(np.uint8), "RGBA")


def grain(img, amount=6.0, seed=11):
    rng = np.random.default_rng(seed)
    n = rng.normal(0, amount, (img.height, img.width, 3)).astype(np.float32)
    a = np.asarray(img).astype(np.float32)
    a[:, :, :3] = np.clip(a[:, :, :3] + n, 0, 255)
    return Image.fromarray(a.astype(np.uint8), "RGBA")


def grid_lines(img, step=128, alpha=10):
    ov = Image.new("RGBA", img.size, (0, 0, 0, 0))
    d = ImageDraw.Draw(ov)
    for x in range(0, img.width, step):
        d.line([(x, 0), (x, img.height)], fill=(190, 215, 255, alpha))
    for y in range(0, img.height, step):
        d.line([(0, y), (img.width, y)], fill=(190, 215, 255, alpha))
    img.alpha_composite(ov)
    return img


# ------------------------------------------------------------------ type

def font(key, size):
    return ImageFont.truetype(FONTS[key], size)


def tracked_w(d, text, f, tr):
    return sum(d.textlength(c, font=f) + tr for c in text) - tr


def draw_tracked(d, xy, text, f, fill, tr=0):
    x, y = xy
    for ch in text:
        d.text((x, y), ch, font=f, fill=fill)
        x += d.textlength(ch, font=f) + tr


def echo_text(img, xy, text, f, fill, tr, dist, blur, alpha):
    """Colored ghost copies offset on the diagonals: a text outline, the mod's own way."""
    for (dx, dy) in DIAG_OFFSETS:
        e = Image.new("RGBA", img.size, (0, 0, 0, 0))
        ed = ImageDraw.Draw(e)
        draw_tracked(ed, (xy[0] + dx * dist, xy[1] + dy * dist), text, f,
                     tuple(fill) + (alpha,), tr)
        img.alpha_composite(e.filter(ImageFilter.GaussianBlur(blur)))


def fit_font(d, text, key, start, tr, max_w, floor=40):
    size = start
    while size > floor:
        f = font(key, size)
        if tracked_w(d, text, f, tr) <= max_w:
            return f
        size -= 4
    return font(key, floor)


# ------------------------------------------------------------------ layouts

def banner():
    """2:1 — Modrinth gallery / featured card."""
    W, H = 1920, 960
    img = gradient_bg(W, H, (10, 11, 23), (32, 19, 48), (76, 32, 112))
    img = grid_lines(img, 128, 9)
    img = vignette(img, 0.45)

    TEXT_W = 880          # title block hard limit, so the grid never lands on text
    # 3x2 grid of props, kept right of TEXT_W
    cols, rows = 3, 2
    texel, gx, gy = 12, 232, 268
    cx0, top_cy = 1466, 252
    for i, (name, key) in enumerate(LINEUP[:6]):
        r, c = divmod(i, cols)
        stamp(img, name, COLORS[key], int(cx0 + (c - (cols - 1) / 2) * gx),
              int(top_cy + r * gy), texel, bloom=0.45)

    d = ImageDraw.Draw(img)
    x0, y0 = 110, 250
    f1 = fit_font(d, "ENCHANTED", "bold", 168, 11, TEXT_W)
    f2 = fit_font(d, "OUTLINES", "display", 168, 11, TEXT_W)
    tr = 11

    echo_text(img, (x0, y0), "ENCHANTED", f1, (120, 225, 255), tr, 9, 4, 130)
    echo_text(img, (x0, y0 + int(f1.size * 1.12)), "OUTLINES", f2, (250, 150, 235), tr, 9, 4, 115)
    d = ImageDraw.Draw(img)
    draw_tracked(d, (x0, y0), "ENCHANTED", f1, (245, 248, 255, 255), tr)
    lh = int(f1.size * 1.12)
    draw_tracked(d, (x0, y0 + lh), "OUTLINES", f2, (214, 226, 255, 255), tr)

    by = y0 + 2 * lh + 40
    d.line([(x0, by), (x0 + 400, by)], fill=(150, 210, 255, 220), width=4)
    ty = by + 34
    for i, (txt, key, fsz, col, lead) in enumerate([
        ("Every enchantment, its own color", "light", 46, (216, 228, 252, 255), 70),
        ("Shape comes from the model, not baked textures", "display", 30, (162, 180, 218, 255), 42),
        ("so modded items work the moment you install it", "display", 30, (162, 180, 218, 255), 52),
        ("Client-side  ·  Iris / Oculus aware  ·  1.21.1 NeoForge", "display", 25, (126, 142, 180, 255), 0),
    ]):
        f = font(key, fsz)
        while d.textlength(txt, font=f) > TEXT_W - 20 and fsz > 18:
            fsz -= 2
            f = font(key, fsz)
        d.text((x0, ty), txt, font=f, fill=col)
        ty += lead

    return grain(img, 5)


def hero():
    """16:9 — CurseForge gallery."""
    W, H = 1920, 1080
    img = gradient_bg(W, H, (12, 13, 26), (24, 15, 40), (66, 28, 100))
    img = grid_lines(img, 136, 10)
    img = vignette(img, 0.5)

    d = ImageDraw.Draw(img)
    t = "ENCHANTED OUTLINES"
    tr = 8
    ft = fit_font(d, t, "bold", 132, tr, 1560)
    tw = tracked_w(d, t, ft, tr)
    tx, ty = int((W - tw) / 2), 168
    echo_text(img, (tx, ty), t, ft, (140, 220, 255), tr, 8, 4, 120)
    d = ImageDraw.Draw(img)
    draw_tracked(d, (tx, ty), t, ft, (246, 248, 255, 255), tr)

    sub = "Per-enchantment outline colors, in every place an item can appear"
    fs = font("light", 42)
    sw = d.textlength(sub, font=fs)
    d.text((int((W - sw) / 2), ty + int(ft.size * 1.25)), sub, font=fs,
           fill=(200, 214, 246, 255))

    n = len(LINEUP)
    gap = min(240, (W - 260) // max(1, n - 1))
    x0 = (W - gap * (n - 1)) / 2
    y = 640
    for i, (name, key) in enumerate(LINEUP):
        stamp(img, name, COLORS[key], int(x0 + i * gap), y, 13, bloom=0.55)

    return grain(img, 5)


def logo():
    """1:1 icon: EO monogram carrying the mod's own contour algorithm.

    The colored ring is produced by outline_field() on the glyph mask -- the same 4
    diagonal offsets the renderer uses, unioned into one continuous contour (drawing
    four discrete ghost copies instead reads as stray rectangles, not an outline).
    The ring is swept by a horizontal palette gradient so the mark shows the mod's
    whole color idea in one shape.

    Deliberately not a vanilla sprite: CurseForge asks for an original graphic and
    forbids generic game artwork as a project logo. Must survive 64px.
    """
    S = 1024
    y, x = np.mgrid[0:S, 0:S].astype(np.float32)
    r = np.sqrt((x - S / 2) ** 2 + (y - S / 2) ** 2) / (S * 0.72)
    f = np.clip(1.0 - r, 0.0, 1.0) ** 1.3
    arr = np.stack([16 + 58 * f, 12 + 26 * f, 38 + 78 * f], axis=2)
    bg = Image.fromarray(np.clip(arr, 0, 255).astype(np.uint8), "RGB").convert("RGBA")
    m = Image.new("L", (S, S), 0)
    ImageDraw.Draw(m).rounded_rectangle((0, 0, S, S), radius=int(S * 0.2), fill=255)
    bg.putalpha(m)

    # glyph mask
    text, tr = "EO", 26
    fm = font("display", 470)
    probe = ImageDraw.Draw(Image.new("RGBA", (8, 8)))
    tw = tracked_w(probe, text, fm, tr)
    tx, ty = int((S - tw) / 2), int((S - fm.size * 1.02) / 2) - int(S * 0.02)
    gmask = Image.new("L", (S, S), 0)
    gd = ImageDraw.Draw(gmask)
    gx = tx
    for ch in text:
        gd.text((gx, ty), ch, font=fm, fill=255)
        gx += gd.textlength(ch, font=fm) + tr
    glyph = np.asarray(gmask).astype(np.float32) / 255.0

    # contour = diagonal-offset union minus the glyph interior
    contour = outline_field(glyph, radius=15.0, fade=0.30)
    ring = np.clip(contour - glyph, 0.0, 1.0)

    # horizontal palette sweep for the ring
    stops = [COLORS[k] for k in ("sharpness", "fire_aspect", "default",
                                 "protection", "mending")]
    xs = np.linspace(0.0, 1.0, S, dtype=np.float32) * (len(stops) - 1)
    i0 = np.clip(np.floor(xs).astype(int), 0, len(stops) - 2)
    frac = (xs - i0)[:, None]
    c0 = np.array([rgb(stops[i]) for i in i0], np.float32)
    c1 = np.array([rgb(stops[i + 1]) for i in i0], np.float32)
    sweep = c0 * (1 - frac) + c1 * frac                       # (S,3)

    img = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    img.alpha_composite(bg)

    ring_arr = np.zeros((S, S, 4), np.uint8)
    ring_arr[:, :, :3] = np.clip(sweep, 0, 255).astype(np.uint8)[None, :, :].repeat(S, axis=0)
    ring_arr[:, :, 3] = np.clip(ring * 255, 0, 255).astype(np.uint8)
    # soft emissive under-glow, then the crisp ring
    glow = Image.fromarray(ring_arr, "RGBA").filter(ImageFilter.GaussianBlur(26))
    glow_arr = np.asarray(glow).copy()
    glow_arr[:, :, 3] = (glow_arr[:, :, 3].astype(np.float32) * 0.55).astype(np.uint8)
    img.alpha_composite(Image.fromarray(glow_arr, "RGBA"))
    img.alpha_composite(Image.fromarray(ring_arr, "RGBA"))

    white = np.full((S, S, 3), 248, np.uint8)
    white[:, :, 1] = 250
    glyph_rgba = np.dstack([white, np.clip(glyph * 255, 0, 255).astype(np.uint8)])
    img.alpha_composite(Image.fromarray(glyph_rgba, "RGBA"))

    return grain(Image.composite(img, Image.new("RGBA", (S, S), (0, 0, 0, 0)), m), 4)


def thickness_ladder():
    """Same sprite at increasing thickness, so the config slider is visible.

    The mod maps thickness in pixels to a texel offset as thickness/2 on a 16x16 sprite
    (flatOutlineOffset = max(thickness*0.5/16, 1/texelSize)), so each label below is the
    real value a player would type, not an arbitrary artistic choice.
    """
    W, H = 1920, 470
    img = gradient_bg(W, H, (12, 13, 26), (26, 17, 42), None)
    img = grid_lines(img, 136, 8)
    d = ImageDraw.Draw(img)
    vals = [1, 2, 3, 4, 6]
    gap = W / (len(vals) + 1)
    global RING_TEXELS
    keep = RING_TEXELS
    for i, tv in enumerate(vals, start=1):
        RING_TEXELS = max(1.0, tv / 2.0)          # mod's px -> texel mapping, floored at 1
        cx = int(gap * i)
        stamp(img, "diamond_sword", COLORS["sharpness"], cx, 200, 16, bloom=0.4)
        RING_TEXELS = keep
        f = font("display", 30)
        s = f"thickness {tv:g}"
        d.text((cx - d.textlength(s, font=f) / 2, 330), s, font=f,
               fill=(206, 220, 248, 255))
    f2 = font("display", 22)
    d.text((30, 412), "16x16 vanilla sprite  ·  ring = the mod's diagonal-offset field",
           font=f2, fill=(120, 136, 176, 255))
    return grain(img, 4)


def glint_vs_outline():
    """The opening claim, shown rather than asserted.

    Left: one purple shimmer on everything (approximated with diagonal banding, since the
    real glint is an animated sheet). Right: the same items separated by enchantment color.
    """
    W, H = 1920, 520
    img = gradient_bg(W, H, (12, 13, 26), (26, 17, 42), None)
    d = ImageDraw.Draw(img)

    half = W // 2
    items = LINEUP[:4]
    names = ["sharpness", "fire_aspect", "unbreaking", "protection"]
    gap = (half - 240) / (len(items) - 1)

    def fake_glint(canvas, name, cx, cy, texel):
        """Vanilla glint stands in: item first, purple banding composited OVER it.

        The old order (banding under the sprite) made the glint invisible -- and the
        first draft of this function reproduced exactly that mistake.
        """
        n = _sprite[name].resize((_sprite[name].width * texel,
                                  _sprite[name].height * texel), Image.NEAREST)
        canvas.alpha_composite(n, (int(cx - n.width / 2), int(cy - n.height / 2)))
        g = Image.new("RGBA", n.size, (0, 0, 0, 0))
        gd = ImageDraw.Draw(g)
        step = max(7, texel * 2)
        for k in range(-g.height, g.width + step, step):
            gd.line([(k, 0), (k + g.height, g.height)], fill=(170, 80, 252, 200),
                    width=max(3, step // 3))
        ga = np.asarray(g).astype(np.float32)
        ga[:, :, 3] *= (np.asarray(n)[:, :, 3] / 255.0)  # only over painted pixels
        canvas.alpha_composite(Image.fromarray(ga.astype(np.uint8), "RGBA"),
                              (int(cx - n.width / 2), int(cy - n.height / 2)))

    for i, name in enumerate(items):
        fake_glint(img, name[0], int(120 + i * gap), 240, 11)
    for i, ((name, _), key) in enumerate(zip(items, names)):
        stamp(img, name, COLORS[key], int(half + 120 + i * gap), 240, 11, bloom=0.45)

    d = ImageDraw.Draw(img)
    d.line([(half, 70), (half, H - 70)], fill=(120, 140, 180, 90), width=2)
    f1 = font("display", 34)
    d.text((90, 424), "Vanilla: one purple shimmer, identical on all four",
           font=f1, fill=(196, 176, 232, 255))
    d.text((half + 90, 424), "Enchanted Outlines: one color per enchantment",
           font=f1, fill=(206, 220, 248, 255))
    f2 = font("display", 24)
    d.text((90, 36), "WITHOUT", font=f2, fill=(150, 140, 190, 255))
    d.text((half + 90, 36), "WITH", font=f2, fill=(150, 200, 250, 255))
    return grain(img, 4)


def palette_strip():
    """Palette proof: all eight colors with labels."""
    W, H = 1920, 460
    img = gradient_bg(W, H, (12, 13, 26), (26, 17, 42), None)
    img = grid_lines(img, 136, 8)
    d = ImageDraw.Draw(img)
    items = list(COLORS.items())
    gap = W / (len(items) + 1)
    for i, (key, col) in enumerate(items, start=1):
        cx = int(gap * i)
        name = LINEUP[(i - 1) % len(LINEUP)][0]
        stamp(img, name, col, cx, 180, 11, bloom=0.5)
        label = key.replace("_", " ")
        f = font("display", 26)
        lw = d.textlength(label, font=f)
        d.text((cx - lw / 2, 330), label, font=f, fill=(198, 212, 242, 255))
        d.text((cx - lw / 2, 366), "%06X" % col, font=font("display", 20),
               fill=(128, 144, 182, 255))
    return grain(img, 4)


# ------------------------------------------------------------------ entry

def save(img, fname):
    p = os.path.join(OUT_DIR, fname)
    img.save(p)
    print(f"  wrote {fname:24s} {img.size[0]}x{img.size[1]}  "
          f"{os.path.getsize(p) / 1024:7.0f} KB")


def verify_no_plate():
    """Regression guards for the 'outline renders as a solid plate' failure.

    Two independent invariants, because the first draft of this script produced exactly
    that bug (radius ~6.5 texel on a 16x16 sprite) and a guard that only ever passes is
    worth nothing:

    1. ring/opaque on the real sprites stays under 2.5 -- a thick diagonal-offset ring
       stacks copies over each other until the whole bounding box is colored.
    2. synthetic probes keep their interior transparent: a hollow frame's hole, and
       sparse dot centers that no shifted copy can reach. Together these catch both
       ways the first draft failed (radius blow-up, mask OR-ed into the ring).
       A solid block is useless as a probe: every interior pixel is already covered by
       some copy, so it passes either way.
    """
    bad = []

    for name, key in LINEUP:
        mask = _mask[name]
        padded = np.pad(mask, PAD, mode="constant")
        field = outline_field(padded, radius=RING_TEXELS)
        ring_only = field * (padded <= 0.05)  # ring outside the silhouette
        opaque = int((mask > 0.5).sum())
        ring = int((ring_only > 0.15).sum())
        ratio = ring / max(1, opaque)
        print(f"  {name:20s} opaque={opaque:3d}  ring={ring:3d}  ring/opaque={ratio:4.2f}  "
              f"field_fill={float(field.mean()):5.2f}")
        if ratio > 2.5:
            bad.append(f"{name} ring/opaque={ratio:.2f}")

    # hollow square: 24x24 filled frame, 8x8 transparent hole -> hole must stay clear
    hole = np.zeros((24, 24), np.float32)
    hole[4:20, 4:20] = 1.0
    hole[8:16, 8:16] = 0.0
    ring = outline_field(hole, radius=RING_TEXELS)
    center = ring[11:13, 11:13]
    print(f"  hollow-square hole max alpha = {center.max():.2f} (must stay near 0)")
    if center.max() > 0.05:
        bad.append(f"hollow hole filled to {center.max():.2f}")

    # sparse dots: pixels that NO diagonal copy can reach. A correct ring leaves them
    # empty (the item is composited on top separately); OR-ing the mask into the ring
    # layer -- the original bug -- fills them. A solid block cannot detect this, because
    # every interior pixel there is already covered by some shifted copy.
    dots = np.zeros((24, 24), np.float32)
    dots[2::4, 2::4] = 1.0
    dfield = outline_field(dots, radius=RING_TEXELS)
    hit = dfield[dots > 0.5]
    print(f"  sparse-dot centers max alpha = {hit.max():.2f} "
          f"(must stay 0: no copy reaches them)")
    if hit.max() > 0.05:
        bad.append(f"ring paints unreached silhouette pixels to {hit.max():.2f}")

    # same two probes with the historical radius blow-up re-injected: guard must fire
    if float(outline_field(hole, radius=6.5)[11:13, 11:13].max()) <= 0.05:
        bad.append("guard is blind: radius=6.5 did not fill the hollow hole")
    if float(outline_field(dots, radius=6.5)[dots > 0.5].max()) <= 0.05:
        bad.append("guard is blind: radius=6.5 did not cover sparse dots")

    if bad:
        raise AssertionError("outline reads as a plate, not a contour: " + ", ".join(bad))


def main():
    preload()
    print("textures:", ", ".join(_sprite))
    print("\n[verify] ring-vs-plate check")
    verify_no_plate()
    print("\n[render]")
    b = banner()
    save(b, "banner_1920x960.png")
    b.convert("RGB").save(os.path.join(OUT_DIR, "banner_1920x960.jpg"), "JPEG",
                          quality=90, optimize=True)
    print(f"  wrote banner jpg            1920x960   "
          f"{os.path.getsize(os.path.join(OUT_DIR, 'banner_1920x960.jpg')) / 1024:.0f} KB")
    save(hero(), "hero_1920x1080.png")
    save(logo(), "logo_1024x1024.png")
    save(palette_strip(), "palette_1920x460.png")
    save(thickness_ladder(), "thickness_1920x470.png")
    save(glint_vs_outline(), "glint_vs_outline_1920x520.png")
    for stem in ("hero_1920x1080", "palette_1920x460", "thickness_1920x470",
                 "glint_vs_outline_1920x520"):
        im = Image.open(os.path.join(OUT_DIR, stem + ".png")).convert("RGB")
        jp = os.path.join(OUT_DIR, stem + ".jpg")
        im.save(jp, "JPEG", quality=90, optimize=True)
        print(f"  wrote {stem + '.jpg':32s} {os.path.getsize(jp) / 1024:5.0f} KB")


if __name__ == "__main__":
    main()
