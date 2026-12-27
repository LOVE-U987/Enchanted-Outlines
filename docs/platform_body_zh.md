<!--
中文平台正文（可直接粘贴到 CurseForge / Modrinth 中文页）。
本文件手工维护；英文正文由 README.md 生成，见 docs/platform_body_en.md。
图片路径全部为绝对 URL，粘贴后立即可用（前提：docs/assets/ 已推送到 main）。
改英文正文里的技术事实时，同步检查本文件对应段落——这两份仍可能互相漂移。
-->

![横幅：模组名 + 一排彩色描边的原版物品](https://raw.githubusercontent.com/LOVE-U987/Enchanted-Outlines/main/docs/assets/banner_1920x960.jpg)

一把附魔下界合金剑和一把附魔下界合金锄，在你背包里长得一模一样：同一片紫光，
别的什么都读不出来。原版关于附魔只给了一个比特——**有没有**——然后把其余信息全丢掉了。

这个模组把那一个比特用得更值：描边的**颜色**说明是哪个附魔，描边的**形状**来自物品本身
而不是别人预画的贴图，所以模组物品装上就能用。

|  |  |
|---|---|
| **画什么** | 贴合每个物品真实剪影的彩色描边 |
| **画在哪** | 手持、背包、快捷栏、展示框、掉落物、穿戴盔甲、鞘翅、投掷中的三叉戟 |
| **谁决定颜色** | 物品上挂着哪个附魔 |
| **要你做什么** | 什么都不用——纯客户端，无服务端、无网络包 |

## 一张图讲完

四件物品，全都带附魔，全原版。左边是游戏默认给你的。

![左：四件物品共用同一片紫色附魔光。右：同一批物品分别呈金、橙、黄绿、天蓝描边](https://raw.githubusercontent.com/LOVE-U987/Enchanted-Outlines/main/docs/assets/glint_vs_outline_1920x520.jpg)

物品本身一点没变，变的只是**读起来**。锋利是金色，火焰附加橙色，耐久黄绿，保护天蓝——
映射表每一格都可改，默认值来自 `Config.ENCHANT_COLORS`：

| 锋利 | 火焰附加 | 精准采集 | 效率 | 保护 | 耐久 | 经验修补 | 默认 |
|---|---|---|---|---|---|---|---|
| `FFD700` | `FF6A00` | `F0F8FF` | `F5DEB3` | `87CEEB` | `9ACD32` | `9FE2BF` | `FFC0CB` |

## 形状从哪来

项目里没有任何一张预画或预烘的轮廓贴图。每个剪影都从渲染器已经在画的东西推导出来。
理由很实际：一旦你发了手绘轮廓，就等于默默排除了所有你没预料到的物品。

不同类型的东西用不同方式测量，而这些选择都不是随手定的：

- **扁平物品**（剑、工具、药水，一切在图集里有精灵的）——整张精灵沿四个对角方向复制，
  形状完全交给原始 alpha。平移整片而不是膨胀像素是刻意的：1 像素的细节能保住，
  不会被磨成一团；像素画那种方块质感是被**拉伸进环里**，而不是被抹平。
- **3D 物品**（方块、盾牌、三叉戟）——顶点沿**平均后**的法线外扩。"平均"是这里的承重词：
  每个 cube 角点被三个面共用，各面推自己的一份，就会面间开裂、角上鼓包。
- **盔甲与鞘翅**——逐 cube 放大，外扩量按每个 cube 的尺寸自适应。由许多小 cube 构成的
  模组盔甲，否则在同一 `thickness` 下会明显比原版胸甲细；系数按原版参考 cube 归一化，
  所以一个数值在任何地方都是同一个视觉粗细。鞘翅**故意复用**盔甲系数而不是自带一套，
  因为两组参数各自漂移就是一个 bug 单。
- **序列帧贴图**——做帧跟踪。多帧纹理武器的描边跟着动画走，不会冻在第 0 帧。
  这能做到是因为跟踪器读的是图集**实际上传了哪一帧**，因此 Sodium 的"只动画可见纹理"
  剔除也拦不住它。

**厚度单位是像素**，不是玄学数字，而且各条路径表现一致：

![五把钻石剑，thickness 分别为 1、2、3、4、6——环变粗，剪影不变](https://raw.githubusercontent.com/LOVE-U987/Enchanted-Outlines/main/docs/assets/thickness_1920x470.jpg)

## 真正的难点是模组的自绘渲染器

任何自己画物品的模组都会让"读模型"这个思路失效，因为根本没有模型可读：
GeckoLib 动画里没有静态 cube 列表，`DynamicItemRenderer` 背后没有 inventory 模型，
TaCZ 的枪械是在绘制时才决定挂了哪些配件。

与其近似，这个模组去问**渲染器自己用的同一个 hook**——同一个模型、同一张贴图、
同一套内部预变换——这样描边不可能和本体不一致。下面每一条都是这个原则的具体实例：

| 渲染器 | 描边如何拿到与本体一致的几何 |
|---|---|
| GeckoLib / AzureLib 物品与盔甲 | 骨骼遍历，逐帧重放变换（动画不会脱节；不跨帧缓存） |
| Lionfish 系武器 | 逐 cube，重放每个部件的旋转缩放链，动画部件跟着走 |
| Bedrock / BEWLR（通用，零适配） | 渲染期捕获到隔离缓冲，再经真实位姿矩阵重投影 |
| TaCZ 枪械 | 注入到枪械模型**自己的渲染调用内部**——它的第一人称路径会在任何外部代码看到之前取消原版手部渲染事件 |
| 渲染期换模型的模组/平台 | 按 display context 走本体用的同一个注册表查询 |

捕获路径带守卫，而且守卫的态度是宁可沉默：捕获几何跨度超过 64 模型单位，
或中心离手部原点超过 16 单位，**整条描边直接跳过**，并在日志里留下一条节流记录。

> 一块错位巨大的描边比没有描边更糟。这条规则确实让少数奇特的自绘渲染器没有描边，
> 我认为这是正确的取舍——那些情况日志会说明为什么放弃，而不是画个错的上去。

![展示框一排，各件物品描边颜色不同](https://media.forgecdn.net/attachments/1851/182/2026-08-08_07-36-13-png.png)
![同一排，换一套逐物品配置后的效果](https://media.forgecdn.net/attachments/1851/184/2026-08-08_07-36-35-png.png)

## 颜色，以及谁说了算

下面全部可在游戏内界面实时调整——取色器、逐物品厚度、轮廓包实时预览——保存即生效，不用重启。

解析顺序是严格的，值得完整读一遍，因为意外都藏在里面（以 `ColorResolver` 实现为准）：

1. **物品被禁用**（`disabledItems`，支持 `minecraft:*` 通配符）→ 不描边。
   检查在**所有颜色之前**，虹灯也不例外。
2. **RPG 虹灯**（`enableRPGRainbow`，默认关闭）→ 逐物品动态彩虹色，
   优先于物品固定色与附魔色。
3. **白名单**（`enabledItems`；留空 = 全部物品）→ 不在列表内则不描边。
4. **轮廓包定义** → 包的静态色或循环动画。它**故意压过程序化与配置的固定色**：
   包是玩家看得见、改得动、能开关的东西，不该被一条自己都忘了的配置行悄悄覆盖掉。
5. **物品固定色** —— 先程序化 API，后 `itemColors`。
6. **按附魔取色** —— 先程序化 API，后 `enchantColors`。
7. `defaultColor`（`FFC0CB`）兜底。

厚度单独一条链：**程序化逐物品 > 轮廓包定义 > 全局 `thickness`**。

### 玩家真正会去动的几项

| 配置 | 默认 | 作用 |
|---|---|---|
| `disableVanillaGlint` | `false` | 关掉紫色附魔光、只留描边——多数人真正想要的组合 |
| `enchantRarityAutoColor` | `false` | 未配置的附魔改按稀有度取色，而不是统一默认色 |
| `mixStrength` | `100` | 光影下：物品自身像素色相渗入描边多少 |
| `outlineOpacity` | `50` | 内缘不透明度；外缘 = 值 × 0.4，这个比例就是羽化观感 |
| `pulseEffect` | `false` | 描边强弱的缓慢呼吸动画 |

### 轮廓包——是数据，不是代码

一个包就是 `outlinepacks/` 里的一个文件夹（与 `shaderpacks/` 同一约定），可在配置界面勾选，
也可以把定义放进任意资源包。纯 JSON，F3+T 热重载：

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

`offset_ms` 让每件物品的相位错开，所以一排装备是依次流转，而不是齐刷刷一起变色。
包还可以直接替换描边核心着色器（`shaders/core/outline.fsh`）——内置的程序化算法和虹灯算法
**就是以轮廓包形式发布的**，不是硬编码特例。这是一次返工：那两个算法以前写在代码里，
每次微调都要发一个新版本。

## 光影包

通过反射在运行期检测 Iris / Oculus，无编译期依赖，未启用光影包时行为完全不变。
光影包激活时自定义核心着色器会被跳过，世界描边退回 emissive 通道保持全亮，
不被光影的重写光照压暗。

两条诚实的说明，因为它们都会变成 bug 单：

- 光影下描边颜色仍会被光影包自身的 emissive 管线做色调映射，会随画面曝光漂移。
  这是光影的行为，一个模组无法完全覆盖。
- 盒子近似的盾牌与三叉戟在光影下是**纯白**的。让它们采图集，结果盾牌会反射背后那个方块——
  纯白是较不难看的那个选择。

![夜景，模组盔甲与装备的描边在暗处依然读得清](https://media.forgecdn.net/attachments/1926/110/2026-09-06_17-30-52-jpg.jpg)
![第一人称持枪，枪身描边贴合手持姿态](https://media.forgecdn.net/attachments/2101/930/2026-10-25_08-30-27-jpg.jpg)

## 给模组开发者

通过游戏事件总线注册，模组物品与模组附魔的 id 直接可用，不需要适配层。

```java
NeoForge.EVENT_BUS.addListener(OutlineColorEvent.class, event -> {
    OutlineColorRegistry.registerEnchantmentColor(
            ResourceLocation.fromNamespaceAndPath("mymod", "magic"), 0xFFFFA500);
    OutlineColorRegistry.registerItemColor(
            ResourceLocation.fromNamespaceAndPath("mymod", "magic_sword"), 0xFF00FF00);
    OutlineColorRegistry.registerItemThickness(      // 单位像素，浮点
            ResourceLocation.fromNamespaceAndPath("mymod", "big_axe"), 2.5f);
    OutlineColorRegistry.registerItemSolid(          // 强制纯色，跳过混色
            ResourceLocation.fromNamespaceAndPath("mymod", "banner"));
    OutlineColorRegistry.disableItem(
            ResourceLocation.fromNamespaceAndPath("mymod", "special_item"));
});
```

程序注册优先于配置，配置优先于默认——所以模组可以自带一套合理配色，
而不要求玩家去改 TOML。完整参考见仓库 `API_README.md`。

## 它做不到的事

这不是免责段——以下是我选择不伪造结果的地方：

| 限制 | 为什么是这样 |
|---|---|
| 钓鱼竿、地图没有描边 | 它们的 BEWLR 模型是占位的，没有可读几何 |
| 投掷中的三叉戟无法按附魔配色 | 客户端拿不到投掷物的附魔列表，退回附魔光检查 |
| 盾牌、三叉戟、望远镜是近似的 | 盒子模型。看得出是什么，但不是真实剪影 |
| 极小物品把厚度调到很大时，四个正方向可能变细 | 四对角副本无法平铺超过面片半径。环在那里读起来略细，但不会错位 |
| 同时装两个附魔视觉模组 | 会叠在一起。加第二个之前先试 |

**某件物品没有描边**时，按这个顺序查：它是否真的带附魔、有没有被
`enabledItems` / `disabledItems` 过滤掉、以及它是否由一个强依赖自身渲染上下文的渲染器绘制
（通用捕获在那种情况下不一定恢复得出几何；它放弃时日志会说明）。

## 版本

| 线 | 状态 |
|---|---|
| **1.21.1 NeoForge** | 主线，所有功能先在这里落地 |
| **1.20.1 Forge** | 回移植分支，偶尔滞后或有差异——我宁愿提前说明，也不想你比对截图之后怀疑自己 |

## 想自己编译

需要 Java 21。

```bash
./gradlew.bat compileJava      # 编译检查
./gradlew.bat build            # 出 jar
.\verify.bat                   # 编译 + 代码规范 + 本项目渲染铁律门禁
```

特定模组的 compileOnly 依赖从 `compat-libs/` 读取（见 `build.gradle` 里的
`compileOnly fileTree`）。该目录不入库，所以全新克隆后 TaCZ 专项源码不会编译，
直到你把对应 jar 放进去——这是预期行为，不是坏了。
