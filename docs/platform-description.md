# 平台介绍文案 · Enchanted Outlines

给 CurseForge / Modrinth 页面用的成稿。三块：英文正文、中文正文、短摘要与元信息。
图片槽位用的是项目图库里已上传的实拍截图（CurseForge Project ID 1643642），
链接直接可贴；换图只需替换同一位置的 URL。

写作约束（也是复查清单）：全文不用 emoji 标题、不用排比口号、不出现
"seamless / ultimate / take it to the next level / crafted with love" 一类词；
每条特性带一个具体的取舍或失败原因；限制部分主动自曝。

---

## 一、英文正文（页面 description）

```markdown
![Six armor sets, one outline color each](https://media.forgecdn.net/attachments/1853/513/2026-08-09_07-22-17-jpg.jpg)

Every enchanted item in this game looks the same: one purple shimmer, whether you're
holding a sword that cuts deeper or one that just lasts longer. Enchanted Outlines
separates them by color. Sharpness goes gold, Fire Aspect orange, Mending a pale mint,
Protection sky blue — and the outline is drawn around the item's actual shape, in every
place the item can appear: hands, inventory, hotbar, item frames, dropped on the ground,
worn as armor, spread as elytra in flight, mid-throw as a trident.

## The shape comes from the model, not from textures

I didn't want to ship an outline texture pack that happens to have a mod attached to it.
No silhouette is authored or baked anywhere in this project. The shape is derived from
whatever the game is already drawing, which is what makes modded items work the moment
you install it:

- **Flat items** (swords, tools, potions) grow outward from the sprite's own alpha mask.
  The outline starts at the silhouette edge, so the texture's blocky pixel character is
  stretched into the ring instead of being smoothed away.
- **3D items and armor** extrude along averaged vertex normals. Averaging matters: it's
  what keeps corners from ballooning and stops the shell from cracking between faces.
- **Armor and elytra** scale per cube, with the amount adapted to each cube's size. A
  finely subdivided modded set would otherwise get a much thinner outline than a vanilla
  chestplate at the same thickness setting. Elytra deliberately share the armor coefficient
  so both agree at any value.
- **Animated texture sheets** are frame-tracked, so an outline on a gun or a weapon with a
  multi-frame texture follows the animation rather than freezing on frame 0.

## Custom renderers are the hard part, and they're handled individually

Any mod that draws an item itself breaks a naive outline, because there is no model to
read. Rather than approximate, this mod asks the same hook the renderer itself uses —
same model, same texture, same internal pre-transform — so the outline can't drift from
the thing it's outlining.

- GeckoLib and AzureLib items and armor
- Lionfish-based weapons, per cube, with the rotation and scale chain replayed per part so
  animated pieces stay attached
- Bedrock/BEWLR renderers via a generic geometry capture, guarded by bounding-box and
  center-distance checks — if the captured geometry looks wrong, the outline is skipped
  instead of being drawn as a misplaced slab
- TaCZ guns needed a different answer entirely: their first-person path cancels the vanilla
  hand render event before anything external can see it, so the outline is generated from
  inside the gun model's own render call, after attachments and LOD have been resolved

![Per-enchantment colors on identical swords](https://media.forgecdn.net/attachments/1851/182/2026-08-08_07-36-13-png.png)
![Same row, configured differently](https://media.forgecdn.net/attachments/1851/184/2026-08-08_07-36-35-png.png)

## Making it yours

- **Config screen** — per-enchantment and per-item color, per-item thickness, a disable
  list, and a color picker. Changes apply immediately; no restart.
- **Rarity auto-coloring** — if you'd rather not map enchantments by hand, outlines can be
  derived from item rarity instead.
- **Vanilla glint off, outline on** — you can suppress the purple shimmer and keep only the
  outline, which is the combination most people actually want.
- **Breathing pulse** — optional slow intensity animation.
- **Outline packs** — plain JSON, no code, drop into an `outlinepacks/` folder: per-item
  color, color cycling with keyframes, easing curves and phase offsets, per-item thickness.
  Edit a file, press F3+T, see it. A pack can also replace the core outline shader itself,
  so the outline algorithm is open for other people to redesign.
- **API** — other mods register colors, thicknesses and exclusions through the event bus.
  Programmatic registration wins over packs, packs win over config, config wins over defaults.

![Modded gear at night, outlines reading against the dark](https://media.forgecdn.net/attachments/1926/110/2026-09-06_17-30-52-jpg.jpg)

## Shader packs

Iris and Oculus are detected at runtime by reflection — there is no dependency, and nothing
changes when no pack is active. When one is, custom core shaders get skipped, so world
outlines fall back to an emissive render type and stay full-bright instead of being darkened
by the pack's lighting rewrite. Two sliders then become relevant: hue-mix strength (how much
of the item's own pixel color bleeds into the outline) and opacity. Under a shader pack,
outline colors are still tone-mapped by the pack's emissive pipeline, so they shift with
scene exposure. That is shader behavior, not something I can fully override from a mod.

![First-person gun outline](https://media.forgecdn.net/attachments/2101/930/2026-10-25_08-30-27-jpg.jpg)

## Purely client-side

No server code, no network packets, no world data. Join any server or realm, and anyone
playing without it sees an unmodified game.

## What it does not do

- **Fishing rods and maps get no outline.** Their renderer models are placeholders with no
  geometry to work from. There is no fix I'm willing to fake.
- **A thrown trident can't be colored by enchantment.** The client has no access to the
  enchantment list of a thrown pickup, so it falls back to the glint check and uses the
  item's fixed color.
- **Shields, tridents and spyglasses are approximated with box models.** Close enough to
  read, not identical to the real silhouette.
- **Under shader packs those boxes render pure white.** Sampling the block atlas made a
  shield reflect whatever block was behind it, which I judged the uglier failure.
- **Thickness beyond ~0.25 model units on very small items** can leave thin gaps in the ring
  at the four cardinal directions. The ring reads slightly thinner there; it doesn't misalign.
- **Two enchantment-visual mods together** will overlay. Test before adding a second one.

## Version notes

- 1.21.1 / NeoForge is the main line.
- 1.20.1 / Forge is maintained as a backport branch; features land on 1.21.1 first, and the
  two occasionally differ. I'd rather say so than have you compare screenshots and wonder.

Bug reports are more useful with your Minecraft version, loader version and mod list —
outline problems are almost always an interaction with something else, not with the mod alone.
```

---

## 二、中文正文（国内站 / 中文页）

```markdown
## 每个附魔，一种颜色

我的世界里的附魔物品长得都一样：一把砍得更深的剑和一把更耐久的剑，共用同一片紫光。
Enchanted Outlines 把它们分开——锋利是金色，火焰附加是橙色，经验修补是浅薄荷绿，
保护是天蓝。描边贴合物品自身的形状，并且出现在物品能出现的任何地方：
手持、背包、快捷栏、展示框、掉落物、穿在身上的盔甲、飞行中展开的鞘翅、投出去的三叉戟。

## 形状来自模型，不来自贴图

我不想做一个"顺便带个 mod 的描边资源包"。项目里没有任何一张预画的轮廓贴图：
形状全部由游戏已经在画的东西推导出来，这也是它能自动兼容模组物品的原因。

- **扁平物品**（剑、工具、药水）从精灵自己的 alpha 遮罩向外生长，描边从轮廓边缘起笔，
  贴图那种方块状像素感被拉进环里，而不是被磨平。
- **3D 物品与盔甲**沿平均后的顶点法线外扩。"平均"这步不能省：它决定了拐角不会鼓包、
  面与面之间不会开裂。
- **盔甲与鞘翅**逐 cube 缩放，外扩量按每个 cube 的尺寸自适应。细分程度高的模组盔甲
  否则会明显比原版胸甲细。鞘翅刻意复用盔甲系数，同一个厚度值下两者严格一致。
- **序列帧贴图**做帧跟踪，多帧纹理的武器描边跟着动画走，不会冻在第 0 帧。

## 难点在自绘渲染器，我按模组逐个处理

任何自己画物品的模组都会让"读模型"的描边失效，因为根本没有模型可读。
与其近似，不如去问渲染器自己用的同一个 hook——同一个模型、同一张贴图、同一套内部预变换——
这样描边不可能和本体错位。

- GeckoLib / AzureLib 的物品与盔甲
- Lionfish 系武器逐 cube，逐部件重放旋转与缩放链，动画部件不会脱离
- Bedrock/BEWLR 走通用几何捕获，并带包围盒与中心距离守卫；捕获结果可疑时直接跳过描边，
  也不画一块错位的大板子
- TaCZ 枪械只能另找办法：它的第一人称路径会在任何外部代码看到之前取消原版手部渲染事件，
  所以描边改在枪械模型自己的渲染调用内部生成，此时配件与 LOD 都已确定

## 可定制的部分

- **配置界面**：按附魔、按物品设颜色，按物品设厚度，屏蔽列表，带取色器。改完立即生效，不用重启。
- **按稀有度自动取色**：不想手动逐个映射，就直接按物品稀有度上色。
- **关原版紫光、留描边**：多数人真正想要的组合。
- **呼吸脉动**：可选的缓慢强弱动画。
- **轮廓包**：纯 JSON、零代码，放进 `outlinepacks/` 目录即可。支持按物品颜色、关键帧配色循环
  （缓动曲线、相位偏移）、按物品厚度。改完按 F3+T 就能看到。轮廓包还能替换描边核心着色器本身——
  算法对我来说不是封闭的，欢迎别人重做一套。
- **API**：其他模组通过事件总线注册颜色、厚度、排除项。优先级：程序注册 > 轮廓包 > 配置 > 默认。

## 光影包

通过反射在运行期检测 Iris / Oculus，没有硬依赖；未开启光影包时行为完全不变。
光影包激活时自定义核心着色器会被跳过，世界描边退回 emissive 通道保持全亮，
不被光影的重写光照压暗。此时有两个滑条开始起作用：混色强度（本体像素颜色渗入描边多少）
与不透明度。需要说明的是，光影下描边颜色仍会被光影包自身的 emissive 管线做色调映射，
会随画面曝光漂移——这属于光影的行为，不是我能完全覆盖的。

## 纯客户端

无服务端代码、无网络包、不碰存档数据。任何服务器和 Realm 都能进；
没装这个模组的玩家看到的是未被改动的游戏。

## 它做不到的事

- **钓鱼竿、地图没有描边。** 它们的渲染器模型是占位的，没有可用几何。我不打算靠伪造糊过去。
- **投掷中的三叉戟无法按附魔配色。** 客户端拿不到投掷物的附魔列表，退回附魔光检查，用物品固定色。
- **盾牌、三叉戟、望远镜用盒子近似。** 看得出是什么，和真实剪影不一样。
- **光影下这些盒子是纯白的。** 采图集会让盾牌反射背后方块，我认为那个结果更难看。
- **厚度调到很大且物品很小时**，四个正方向可能出现细缝：环在那里略细，不会错位。
- **同时装两个附魔视觉模组**会叠在一起。加第二个之前请先试。

## 版本说明

- 1.21.1 / NeoForge 是主线。
- 1.20.1 / Forge 是回移植分支，功能先在 1.21.1 落地，两者偶尔会有差异。
  我宁愿提前说明，也不想你比对截图之后怀疑自己。

反馈问题时请带上 Minecraft 版本、加载器版本和模组列表——
描边问题几乎总是"和别的东西打架"，很少是这个模组单独的问题。
```

---

## 三、摘要与元信息

**英文 summary**（简介栏，先核对你账号下的实际字数上限再贴）

> Colored outlines for enchanted items, keyed per enchantment. Shape comes from the model, not baked textures, so modded items work. Armor, elytra, tridents, TaCZ guns, shaders. Client-side.

**中文 summary**

> 按附魔给物品上彩色描边。形状由模型推导，不靠预画贴图，模组物品自动生效。覆盖盔甲、鞘翅、三叉戟、TaCZ 枪械，兼容光影。纯客户端。

**JAR mods.toml 的 description**（游戏内 Mod 列表；当前模板里中英混排，建议拆开）

```
Colored outlines for enchanted items, assigned per enchantment.
The outline shape is derived from the item's own model or sprite, so modded items
work without authored textures. Covers hands, inventory, item frames, dropped items,
armor, elytra and thrown tridents. Client-side only, no network packets.
```

**标签 / 分类建议**：Technology、Storage、Utilities（CF 主分类沿用现有 424）；
关键词 `decoration`, `inventory`, `magic`, `client-side`, `shaders`。

---

## 四、图库配合方案（按页面顺序）

现有 9 张实拍截图，映射到正文位置如下。全部是游戏内截图，
不含任何生成式图像，符合 Modrinth 6.2.a。

| 位置 | 截图 | 原图 URL |
|---|---|---|
| 开篇首图（白天，六套盔甲排面，一色一套） | s6 | `attachments/1853/513/2026-08-09_07-22-17-jpg.jpg` |
| 「按附魔配色」双联对照（同一排剑，两种配色方案） | s2 + s3 | `attachments/1851/182/…` / `attachments/1851/184/…` |
| 可定制段之后（夜景装备，暗处仍读得出颜色） | s7 | `attachments/1926/110/2026-09-06_17-30-52-jpg.jpg` |
| 光影段之后（第一人称持枪描边） | s8 | `attachments/2101/930/2026-10-25_08-30-27-jpg.jpg` |
| 收尾（展示框小物件，含盔甲件） | s9 | `attachments/2101/931/2026-10-25_08-31-13-jpg.jpg` |

已逐张核对内容：s6 白天 / s7 夜晚 / s8 第一人称枪械 HUD 可见 / s9 夜间展示框小件。
s1（暗墙五套盔甲、青绿描边）和 s4（展示框药水+工具一排）当前未被引用，
可作为「扁平物品形状」段落的补充图。s5 是 1046×225 的窄条（背包截图），太小，不适合当主视觉。

**建议重拍三张**（现有素材覆盖不到的卖点）：

1. **背包 + 快捷栏同框**，关掉原版紫光、只留描边——s5 是 1046×225 的窄条，太小，
   不适合当主视觉；这张是"最容易被理解的对比图"。
2. **盔甲与鞘翅在飞行中**，用来支撑"逐 cube 自适应"那段，现在没有飞行状态的图。
3. **配置界面截图**，现在页面正文完全没提到界面长什么样。

**Banner / 图标**：`tools/promo_icon/` 是 Blender 场景（`blender_build.py` + `.blend`）
渲染的，属于程序化生成，不是生成式图像，合规。建议在页面或仓库留一行出处，例如
"icon rendered from `tools/promo_icon/blender_build.py`"——既是透明度，也是"人工主导"的证据链。

---

## 五、发布前请你亲手过一遍

1. **披露标记照实勾。** 这份文案是我起草的，按 Modrinth 6.1.d 属于
   "页面元素使用了生成式 AI"，需要勾 `AI-generated text`。勾了不等于承认模组是 AI 做的：
   Modrinth 明确允许 AI 辅助、人工主导的项目。不勾被抓到才是下架的理由。
2. **技术段以你的实现为准。** 我从 `Changelog.md`、`AGENTS.md` 和 `Config.java` 的默认配色
   （sharpness=FFD700、fire_aspect=FF6A00、mending=9FE2BF、protection=87CEEB 等）
   提取事实，没跑游戏验证。若某条描述与实际渲染语义不符，直接改掉；
   宁可少写一条卖点，不要写一条站不住的。
3. **未发布内容注意。** 工作区里 2026-12-13 的"轮廓膨胀"改动尚未发布（CF 上最新是 0.3.0）。
   英文版扁平物品那段用的是这个新语义，如果打算随 0.3.0 的页面一起发，
   要么改成旧描述，要么等发版再更新页面。
4. **1.20.1 Forge 分支的描述**我按"回移植、功能先落 1.21.1"写的。
   如果两边差异比我写的更大，这段要加重。
