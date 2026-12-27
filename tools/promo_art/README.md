# tools/promo_art

项目宣传图（横幅 / 标题图 / 图标 / 配色条）的**程序化**生成脚本。

```bash
python tools/promo_art/render_promo.py    # 生成全部图 + 跑 ring-vs-plate 守卫
python tools/promo_art/selftest_promo.py  # 自检守卫真的会失败（改守卫后必跑）
```

## 为什么是代码而不是绘图模型

Modrinth Content Rules 6.2.a 明确禁止把生成式 AI 图像用作项目图标、横幅、图库或描述配图，
且**没有披露豁免**——违规图像会被直接删除。本项目上次被下架就踩在这类条款上。

这里的每一张图都由脚本算出：素材取自本地 `minecraft-client.jar` 的 16×16 原版物品贴图
（游戏资产，非生成内容），描边用与 `OutlineRenderer` 扁平路径同一套语义
（`DIAG_OFFSETS` 四对角整片平移 + 外缘衰减 + emissive 泛光）。因此这类图属于
**程序化生成**，与 `tools/promo_icon/` 的 Blender 脚本同一性质，可安全上传。

对外说明出处时写一句即可：

> Banner and icon rendered by `tools/promo_art/render_promo.py` from vanilla item
> textures; the outline is produced by the same diagonal-offset algorithm the mod uses.

## 输出

| 文件 | 尺寸 | 用途 |
|---|---|---|
| `banner_1920x960.png` / `.jpg` | 2:1 | Modrinth 图库 / 精选卡（该站图库强制 2:1，单图 ≤ 5 MiB，jpg 副本 379 KB 更稳） |
| `hero_1920x1080.png` | 16:9 | CurseForge 图库（该站建议 1920×1080） |
| `logo_1024x1024.png` | 1:1 | 项目图标（CF 要求 ≥ 400×400、1:1） |
| `palette_1920x460.png` | — | 配色证据图，可作分节头图 |

`banner` / `hero` / `palette` 另有同名 `.jpg` 副本（各 ≤ 430 KB）。Modrinth 图库单图上限 5 MiB，
而 PNG 版 hero 已到 4.79 MB，上传用 jpg 更稳。**`logo` 请用 PNG**：圆角依赖 alpha 通道，
jpg 会把四角填成不透明黑边。

## 两个刻意的设计决定

1. **图标不用钻石剑。** CurseForge 要求 logo 是原创图形，不得使用原版游戏素材或通用图形，
   因此改成 `EO` 字形 + 描边回声：轮廓由同一份 `outline_field()` 生成，图标本身就是算法的截图。
2. **描边必须是"环"而不是"板"。** 首版把偏移半径设成 ~6.5 texel 并把剪影内部并进环层，
   结果每件物品变成一块实心色板——正是模组本体反复钉死的失败模式（见 `AGENTS.md` 铁律 3.5）。
   `verify_no_plate()` 用三条不变量拦它：真实贴图的 ring/opaque 比值、镂空方框的空腔、
   以及稀疏点阵中"任何副本都到不了"的像素。第三条是关键：只检查剪影外像素的指标对
   "内部被涂满"这个 bug 完全瞎。

   附带一条对素材形态的记录：45° 斜向的贴图（钻石剑）会让四对角副本中的两个方向与剑身平行、
   在剪影内自我重叠，所以环半径必须保持很小（当前 `RING_TEXELS = 1.6`），否则斜向物品必然发板。

## 注意

`palette_1920x460.png` 里"颜色 ↔ 物品"的配对只是为了展示调色板，**不代表**默认配置里
某个附魔会出现在那件物品上；标签写的是颜色键名与十六进制值，取自 `Config.ENCHANT_COLORS` 默认值。

依赖：`numpy` + `Pillow`（不需要 scipy）。字体走系统路径（Bahnschrift / Segoe UI），
换机器渲染前先确认 `FONTS` 里的路径存在。
