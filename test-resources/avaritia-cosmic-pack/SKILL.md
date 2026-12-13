# Outline Resource Pack Development (Enchanted Outlines)

Author custom **Enchanted Outlines** outline resource packs: JSON definitions
that set per-item outline color, color-cycle animation, and thickness. Pure
client-side; standard vanilla resource pack format; no Java or code required.

## When to use

Use when the user wants to create, edit, validate, or debug an outline
resource pack for Enchanted Outlines (NeoForge 1.21.1), e.g. "make my sword
glow rainbow", "why doesn't my outline pack work".

## Pack structure

A pack is a normal vanilla resource pack (`pack.mcmeta` required,
`pack_format: 34` for 1.21.1). Definitions live under:

```
assets/enchanted_outlines/outlines/<item_namespace>/<item_path>.json
```

The file path **is** the item id: `outlines/minecraft/netherite_boots.json`
defines the outline of `minecraft:netherite_boots`. Nested subfolders are
invalid (item paths never contain `/`). Definitions only apply to the
`enchanted_outlines` namespace.

## Definition format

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

| Field | Values | Notes |
|---|---|---|
| `mode` | `static` (default) or `cycle` | `static` uses `color`; `cycle` uses `colors` |
| `color` | `#RRGGBB` or `#AARRGGBB` | static mode; alpha forced opaque |
| `colors` | array of the same format | cycle mode; 1 entry = static; palette wraps around |
| `period_ms` | 250 – 600000, default 5000 | values are silently clamped, not rejected |
| `offset_ms` | integer, default 0 | stagger pieces of a set (e.g. +600 per piece) for a flowing effect |
| `easing` | `linear` (default) or `smooth` | smoothstep interpolation between keyframes |
| `thickness` | non-negative float, optional | pins the item's outline thickness in pixels |

Unknown fields are ignored (forward compatible). Parse failures or
nonexistent item ids log a warning and skip that file only.

## Thickness priority

Programmatic API (`OutlineColorRegistry.registerItemThickness`) > pack
definition > config (global `thickness` / `itemThicknesses`). Omitting
`thickness` means full in-game config control — omit it unless the pack
must pin the width.

## Hard rules and gotchas

- **Enchanted gate stands**: outlines only appear on items that have an
  enchantment (or are otherwise outlined by the mod). A definition never
  adds an outline to a plain item.
- **Reload with F3+T** after editing JSONs; no restart needed.
- Animation rendering is "evaluate per frame, no cache": keep palettes
  small (2–8 colors) and periods >= 250 ms to avoid flicker.
- Animated items always render as **pure color** in the shader-pack compat
  path (mixing with item pixels is bypassed for animations).
- The pack cannot change outline geometry or blending algorithm — only
  color/animation/thickness, **except** two advanced overrides (below).
- Works in all contexts: GUI, hand, ground, item frames, worn armor (armor
  follows the color of the worn piece's item id).

## Pack selection (outlinepacks folder, v0.3.1)

Besides the vanilla resource-pack list, the mod scans the game directory's
`outlinepacks/` folder (same convention as `shaderpacks/`). Folders with a
`pack.mcmeta` and `.zip` files are listed in a dedicated selector screen
(Iris shader-pack style: config screen -> Outline Packs -> Select Outline
Packs; click to toggle, drop zip/folder into the window to add, "Open
Outline Pack Folder..." button). Selection is multi-select with stacking —
earlier in the list = higher priority (top pack wins for same-path files).

Selected packs are injected as hidden vanilla resource packs, so **all**
consumers work through them: outline definitions, `outline_meta.json`, and
the core-shader override. Toggling triggers a resource reload automatically.
Manual order control lives in the "Enabled Packs (Manual Order)" text row.

## Algorithm toggles (outline_meta.json)

A pack can override the mod's mixing/exposure algorithm switches by shipping
`assets/enchanted_outlines/outline_meta.json` (top pack wins; omitted fields
follow the global config; parse failure = all follow config):

```json
{
  "armorPixelColorGlint": false,
  "outlineExposureReduce": true
}
```

Field semantics match the same-named config options; these only matter in
shader-compat mode (no-shader mode is always pure color). Use it when mixing
looks bad for your pack's palette.

### Declarative effects (v2, recommended — zero GLSL)

Since the effect system (2026-12-06), a pack can declare an `effect` object
in `outline_meta.json` and get a full animated effect on **both** render
paths with **no shader code at all**:

```json
{
  "effect": {
    "mode": "cycle",
    "colors": ["#6BCBFF", "#64E6EE", "#60BDCF", "#5D92E7"],
    "period_ms": 20000,
    "easing": "smooth",
    "star_density": 0.30,
    "star_size": 1.0,
    "twinkle_s": 8.33
  }
}
```

- Color fields reuse the per-item definition schema (`mode`/`colors`/
  `period_ms`/`offset_ms`/`easing`) — the palette drives a smooth color
  cycle (vertex color flow).
- `star_density` (0.05–0.5, tile hit rate), `star_size` (0.5–3.0, glyph
  scale), `twinkle_s` (1–120 s, star blink period) tune the **starfield**.
- Without shader packs: the mod's built-in outline shader renders the
  starfield procedurally (palette background cycle + colorful glyphs).
- With shader packs (Iris): world/hand outlines render through the built-in
  emissive channel; the mod bakes starfield **brightness-map frame textures**
  (4 frames, vanilla-mcmeta-style jumps, seamless 1.6 s loop) from the same
  parameters, tinted by the flowing vertex color.
- `fallbackCycle` (older key) is accepted as an alias with default star
  parameters.
- Currently built-in effect type: starfield (Avaritia "Sword of the Cosmos"
  replica algorithm). Custom GLSL shader overrides still work for advanced
  packs and additionally benefit from the Iris force-apply experiment
  (`irisShaderCompat` config, default on).

### Dual-path converter: one declaration, every content class

The mod ships a **built-in dual-path converter** (`OutlineEffectConverter`).
You declare the effect **once**; the mod produces equivalent visuals on both
render paths and for every content class — you never write path branches.

| Content class | Path A (no shader pack) | Path B (Iris shader pack active) |
|---|---|---|
| Flat items (GUI / hand / ground) | built-in outline shader (uniform mode=1) | shape texture + baked starfield brightness frames + flowing vertex color |
| World 3D items (blocks, shields) | same shader, geometry expand | vertex-normal expand + starfield shape texture |
| Armor (vanilla humanoid) | same shader, per-cube shell | `armorOutlineRenderType` → starfield brightness texture |
| Elytra | same shader | same `armorOutlineRenderType` |
| Tridents / projectiles / entities | same shader | same `armorOutlineRenderType` |
| Item frames (FIXED, opaque) | shader + OutlineCutout hard cut | binary-alpha starfield shape texture |
| GeckoLib / AzureLib armor & weapons | same shader | same `armorOutlineRenderType` |
| BEWLR custom-rendered weapons | same shader | captured geometry + `armorOutlineRenderType` |
| TaCZ guns | same shader (injected walk) | same `armorOutlineRenderType` |

Notes:

- Path B cannot execute your GLSL (Iris skips unknown core shaders), so the
  converter **re-derives the effect on the CPU**: starfield brightness frames
  (`Starfield`, 4 frames, seamless 1.6 s loop) tinted by the palette cycle via
  vertex color. Only declared effects get this treatment — sets that only use
  a per-item colour cycle or the RPG rainbow keep plain colour (no accidental
  stars).
- Items pinned solid (`solidColorItems` / `registerItemSolid`) never get the
  starfield on either path.
- Advanced packs may still ship custom GLSL (`shaders/core/outline.fsh`) —
  that only affects Path A; keep an `effect` declaration around so Path B has
  something to convert.

### Fallback cycle (legacy alias of `effect`)

A shader-override pack can also declare an optional `fallbackCycle` object
(same schema as a per-item definition: `mode`/`colors`/`period_ms`/
`offset_ms`/`easing`). While an Iris shader pack is active, world/hand
outlines render through the mod's built-in emissive fallback (custom core
shaders are skipped by Iris, so the pack's GLSL cannot run there);
`fallbackCycle` makes the outline color animate over time via vertex colors,
approximating the pack's visual theme. Without shaders the custom outline
shader ignores vertex-color RGB, so this declaration has no visual effect.
Priority: per-item definitions > `fallbackCycle` > fixed item colors;
items pinned solid (per-item solid list) never animate. Requires the mod
build that introduced it (2026-12-06); older mods silently ignore it. (The legacy `itemPixelColorGlint` field is
ignored since v0.3.1 — item hue-mix strength is the player-facing `mixStrength`
slider, 0-100, and cannot be overridden by packs.)

## Shader override (advanced)

The outline core shader resolves through the vanilla resource stack, so a
pack can replace `assets/enchanted_outlines/shaders/core/outline.fsh` (and
optionally `outline.vsh` / `outline.json`) by shipping the same path. The
custom shader must keep the uniform contract: `Sampler0`, `ColorModulator`,
`OutlineAlphaBoost`, `OutlineCutout`, `OutlineBlend` (all declared in
`outline.json`), inputs `vertexColor`/`texCoord0`, output `fragColor`,
format `NEW_ENTITY`. A shader that fails to compile disables custom-shader
outlines for that session (falls back to the shader-compat path) — check
`logs/latest.log`. See `test-resources/vivid-shader-pack` for a working
demo (diagonal scanlines).

## Validation workflow

1. Confirm every JSON parses (`python -m json.tool <file>`).
2. Confirm each file path maps to a real registered item id.
3. Copy the pack into `.minecraft/resourcepacks/` (dev: `run/resourcepacks/`),
   enable, enchant the target items, check GUI / hand / ground contexts.
4. Check `logs/latest.log` for `[OutlineResources]` warnings — a warn names
   the exact file and reason (bad path, unknown item, parse error).
