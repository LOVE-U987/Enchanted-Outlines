<div align="center">

# Enchanted Outlines

**Colored outlines for enchanted items — one color per enchantment, one shape per model.**

[![CurseForge](https://img.shields.io/curseforge/dt/1643642?style=flat-square&label=downloads&color=b15a2d)](https://www.curseforge.com/minecraft/mc-mods/enchanted-outlines)
[![MC](https://img.shields.io/badge/MC-1.21.1%20%7C%201.20.1-orange?style=flat-square)](#versions)
[![Loader](https://img.shields.io/badge/loader-NeoForge%20%7C%20Forge-yellowgreen?style=flat-square)](#versions)
[![Side](https://img.shields.io/badge/side-client%20only-blue?style=flat-square)](#what-it-does-not-do)
[![License](https://img.shields.io/badge/license-MIT-green?style=flat-square)](https://www.curseforge.com/minecraft/mc-mods/enchanted-outlines)

![Banner: the mod name above a grid of outlined items, each ring a different color](docs/assets/banner_1920x960.jpg)

</div>

---

An enchanted netherite sword and an enchanted netherite hoe look identical in your
inventory. One purple shimmer, nothing else. Vanilla gives you exactly one bit of
information about enchantment — *whether* there is any — and throws the rest away.

This mod spends that bit better. The outline around an item carries its enchantment, and
its shape comes from the item itself rather than from a texture someone pre-drew, so
modded gear works the moment you install it.

| | |
|---|---|
| **What it draws** | Colored outline hugging each item's real silhouette |
| **Where** | Hands, inventory, hotbar, item frames, drops, worn armor, elytra, thrown tridents |
| **What decides the color** | Which enchantment is on the item |
| **What it needs from you** | Nothing — client-side, no server, no packets |
| **What it does not touch** | Vanilla enchantment glow is left alone unless you turn it off |

---

## The whole pitch, in one image

Four items, all enchanted, all vanilla. Left is what the game gives you.

![Left: four items under the same purple glint. Right: the same items with gold, orange, green and blue outlines](docs/assets/glint_vs_outline_1920x520.jpg)

Nothing about the items changed. Only the way they *read* did. Sharpness is gold, Fire
Aspect orange, Unbreaking yellow-green, Protection sky blue — the mapping is
[configurable down to the last item](#colors-and-who-wins), and the default table comes
from `Config.ENCHANT_COLORS`:

| Sharpness | Fire Aspect | Silk Touch | Efficiency | Protection | Unbreaking | Mending | Default |
|---|---|---|---|---|---|---|---|
| `FFD700` | `FF6A00` | `F0F8FF` | `F5DEB3` | `87CEEB` | `9ACD32` | `9FE2BF` | `FFC0CB` |

---

## Where the shape comes from

No outline texture is authored or baked anywhere in this project. Every silhouette is
derived from what the renderer is already drawing, because the moment you ship a
hand-drawn outline you have silently excluded every item you did not know about.

Each kind of thing is measured differently, and the choice is not cosmetic:

**Flat items** — swords, tools, potions, anything with a sprite in the atlas. The whole
sprite is copied along four diagonals and the original alpha does the rest. Offsetting
the entire quad rather than dilating pixels is deliberate: it keeps 1px details crisp
instead of smearing them into a blob, and it means the blocky character of a pixel-art
texture is *stretched into* the ring rather than smoothed away.

**3D items** — blocks, shields, tridents. Vertices extrude along their **averaged**
normals. Averaging is the load-bearing word: each cube corner is shared by three faces,
and if every face pushed its own copy you get cracks between faces and bulges at corners.

**Armor and elytra** — inflated per cube, with the amount adapted to each cube's size.
A modded set built from many small cubes would otherwise get a visibly thinner outline
than a vanilla chestplate at the same `thickness`; the coefficient is normalized against
a vanilla reference cube so one setting means one visual weight everywhere. Elytra
deliberately reuse the armor coefficient rather than carrying their own, because two
tunings that drift apart is a bug report waiting to happen.

**Animated texture sheets** — frame-tracked. A weapon on a multi-frame sheet gets an
outline that follows the animation instead of freezing on frame 0. This only works
because the tracker reads which frame the atlas actually uploaded, so it survives
Sodium's "animate visible textures only" culling.

**Thickness** is pixels, not a magic number, and it behaves the same on every path:

![Five diamond swords at thickness 1, 2, 3, 4 and 6 — the ring grows, the silhouette stays](docs/assets/thickness_1920x470.jpg)

---

## Modded renderers are the actual hard part

Any mod that draws an item *itself* breaks the naive approach, because there is no model
to read. There are no static cube lists in a GeckoLib animation, no inventory model
behind a `DynamicItemRenderer`, and a TaCZ gun resolves its attachments at draw time.

Rather than approximate, this mod asks the **same hook the renderer itself uses** — same
model, same texture, same internal pre-transform — so the outline cannot disagree with
the thing it is outlining. That single rule is what each of these is an instance of:

| Renderer | How the outline gets the same geometry |
|---|---|
| GeckoLib / AzureLib items & armor | Skeletal walk, transforms replayed per frame (so animation stays attached; nothing is cached across frames) |
| Lionfish-based weapons | Per-cube, with each part's rotate/scale chain replayed, so animated parts follow |
| Bedrock / BEWLR (generic, zero adapter) | Render capture into an isolated buffer, then re-projected through the real pose matrices |
| TaCZ guns | Injected *inside* the gun model's own render call — its first-person path cancels the vanilla hand event before anything external can observe it |
| Mods that swap models at render time | The swap is queried through the same registry the item body uses, per display context |

The capture path is guarded, and the guard errs hard toward silence: if captured geometry
spans more than 64 model units or its center sits more than 16 units from the hand origin,
**the outline is skipped entirely** and a throttled line goes to the log.

> A misplaced giant outline is worse than no outline. This rule has cost me a few missing
> outlines on exotic self-drawn renderers and I consider that the right trade — those cases
> log why, rather than rendering something wrong.

![Item frames against a wall, each with its own outline color](https://media.forgecdn.net/attachments/1851/182/2026-08-08_07-36-13-png.png)
![The same row with a different per-item configuration](https://media.forgecdn.net/attachments/1851/184/2026-08-08_07-36-35-png.png)

---

## Colors, and who wins

Everything below is live-adjustable from the in-game screen — color picker, per-item
thickness, live preview of outline packs — and saves without a restart.

Resolution order is strict, and worth reading once because the surprises are in it
(as implemented in `ColorResolver`):

1. **Item disabled** (`disabledItems`, supports `minecraft:*` wildcards) → no outline.
   Checked *before* everything else, including rainbow.
2. **RPG rainbow** (`enableRPGRainbow`, off by default) → animated color per item.
   Wins over fixed and enchantment colors.
3. **Whitelist** (`enabledItems`; empty means all items) → not listed, no outline.
4. **Outline pack definition** → pack color or cycle animation. Deliberately outranks a
   programmatic or config fixed color: a pack is something the player can see, edit and
   toggle, and should not be silently overridden by a config line they forgot about.
5. **Item fixed color** — programmatic API, then `itemColors`.
6. **Per-enchantment color** — programmatic API, then `enchantColors`.
7. `defaultColor` (`FFC0CB`).

Thickness resolves separately: **per-item programmatic > pack definition > global
`thickness`**.

### Two settings people actually reach for

| Setting | Default | What it does |
|---|---|---|
| `disableVanillaGlint` | `false` | Suppress the purple shimmer and keep only the outline — the combination most people want |
| `enchantRarityAutoColor` | `false` | Unmapped enchantments take a rarity-derived color instead of the default |
| `mixStrength` | `100` | Under shader packs: how much of the item's own pixel hue bleeds into the ring |
| `outlineOpacity` | `50` | Only used by the built-in Translucent Outline pack: silhouette-rim opacity, feathering inward to `value × 0.4` (other packs draw solid outlines and ignore it) |
| `pulseEffect` | `false` | Slow breathing animation on outline intensity |

### Outline packs — data, not code

A pack is a folder in `outlinepacks/` (same convention as `shaderpacks/`), selectable in
the config screen, or definitions inside any resource pack. Plain JSON, hot-reloaded
with F3+T:

<details>
<summary><code>assets/enchanted_outlines/outlines/minecraft/netherite_sword.json</code></summary>

```json
{
  "mode": "cycle",
  "colors": ["#9D00FF", "#FF0055", "#00E5FF"],
  "period_ms": 5000,
  "offset_ms": 600,
  "easing": "smooth",
  "thickness": 1.5
}
```

`offset_ms` staggers the phase per item so a row of gear cycles out of step rather than
flashing in unison. A pack may also replace the outline core shader itself
(`shaders/core/outline.fsh`), which is how the built-in procedural and rainbow algorithms
are shipped — they are packs, not hardcoded special cases. That was a rework: those two
algorithms used to be inline code and every tweak meant a new release.
</details>

---

## Shader packs

Iris and Oculus are detected at runtime through reflection — no compile-time dependency,
and nothing changes when no pack is active. When one is, custom core shaders get skipped,
so world outlines fall back to an emissive render type and stay full-bright instead of
being swallowed by the pack's lighting rewrite.

Two honest caveats, because both arrive as bug reports:

- Under a shader pack, outline colors are still tone-mapped by the pack's own emissive
  pipeline, so they shift with scene exposure. That is shader behavior; a mod cannot fully
  override it.
- The box-approximated shield and trident render **pure white** under shader packs.
  Sampling the block atlas made a shield reflect whichever block happened to be behind it.
  White is the lesser evil.

![Night scene, modded armor and gear reading clearly against the dark](https://media.forgecdn.net/attachments/1926/110/2026-09-06_17-30-52-jpg.jpg)
![First-person gun with its outline following the held pose](https://media.forgecdn.net/attachments/2101/930/2026-10-25_08-30-27-jpg.jpg)

---

## For mod developers

Registration goes through the game event bus; modded item and enchantment ids work
directly, no adapter.

```java
NeoForge.EVENT_BUS.addListener(OutlineColorEvent.class, event -> {
    OutlineColorRegistry.registerEnchantmentColor(
            ResourceLocation.fromNamespaceAndPath("mymod", "magic"), 0xFFFFA500);
    OutlineColorRegistry.registerItemColor(
            ResourceLocation.fromNamespaceAndPath("mymod", "magic_sword"), 0xFF00FF00);
    OutlineColorRegistry.registerItemThickness(          // pixels, float
            ResourceLocation.fromNamespaceAndPath("mymod", "big_axe"), 2.5f);
    OutlineColorRegistry.registerItemSolid(              // force flat color, skip mixing
            ResourceLocation.fromNamespaceAndPath("mymod", "banner"));
    OutlineColorRegistry.disableItem(
            ResourceLocation.fromNamespaceAndPath("mymod", "special_item"));
});
```

Programmatic registration beats config, which beats defaults — so a mod can ship sensible
colors without the player editing a TOML. Full reference: [API_README.md](API_README.md).

---

## What it does not do

Not a disclaimer section — these are the places where I chose not to fake a result:

| Limitation | Why it is like that |
|---|---|
| Fishing rods and maps get no outline | Their BEWLR models are placeholders with no geometry to read |
| Thrown tridents are not colored per enchantment | The client has no access to a thrown pickup's enchantment list; falls back to the glint check |
| Shields, tridents, spyglasses are approximated | Box models. Reads correctly, is not the exact silhouette |
| Extreme thickness on tiny items can gap at the cardinal directions | Four diagonal copies cannot tile past the quad radius. The ring reads thinner; it does not misalign |
| Two enchantment-visual mods together | They overlay. Test before adding a second one |

**An item with no outline** — check in this order: does it carry an enchantment, is it
filtered by `enabledItems`/`disabledItems`, and is it drawn by a renderer that depends on
its own render context (the generic capture cannot always recover geometry there; the log
says so when it declines).

---

## Versions

| Line | Status |
|---|---|
| **1.21.1 NeoForge** | Main line. Everything lands here first |
| **1.20.1 Forge** | Backport. Occasionally lags or differs — I would rather say so than have you compare screenshots and doubt yourself |

## Building

Requires Java 21.

```bash
./gradlew.bat compileJava      # compile check
./gradlew.bat build            # jar
.\verify.bat                   # compile + style + this project's render-rule gates
```

Mod-specific compile-only jars are read from `compat-libs/` (see the `compileOnly
fileTree` line in `build.gradle`). That directory is gitignored, so on a fresh clone the
TaCZ-specific sources will not compile until you drop the jar there — expected, not broken.

---

<div align="center">

**Every enchanted item deserves to be worth telling apart.**

</div>

<sub>Visual direction inspired by the
[Enchantment Outlines](https://modrinth.com/resourcepack/glowing-glints) resource pack.
`docs/assets/` images are generated by `tools/promo_art/render_promo.py` from vanilla item
textures using the same diagonal-offset field the mod renders with — no generative image
model was used.</sub>

<!-- platform:skip:start -->
<sub>`logo_1024x1024.png` is the project icon and is intentionally not placed in the body.
**To publish this page**: run `python tools/platform_body.py -o docs/platform_body_en.md`
— it rewrites the relative `docs/assets/…` paths into absolute URLs for you (relative paths
do not render on either site). Do not hand-edit the generated file, and keep every alt text:
Modrinth can reject a page whose images lack one.</sub>
<!-- platform:skip:end -->
