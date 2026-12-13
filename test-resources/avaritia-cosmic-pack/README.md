# avaritia-cosmic-pack(测试资源包)

Enchanted Outlines「轮廓 shader 覆盖」功能的复刻演示包:**把无尽贪婪(AvaritiaNeo)
「无尽之剑」(Sword of the Cosmos)的 cosmic 着色器复刻为轮廓着色器** —— 启用后,
所有描边变成无尽之剑剑刃的观感:深暗红紫底色(20 秒呼吸脉动)+ 多层漂移彩色星符
(圆点/圆环/菱形/四角星/十字/三角/方框/新月/八角闪/短杠,粉白青蓝柔和配色)。

启用前/后效果对比见 `preview.png`(验证脚本渲染的 16px 剑轮廓 × 漂移三帧)。

## 复刻来源与算法

原版实现:AvaritiaNeo 1.3.1(1.21.1 NeoForge,Modrinth `avaritianeo`)的
`assets/avaritia/shaders/core/cosmic.fsh`——视射线→球面映射 → 多层缩放/滚动 →
16×16 平铺伪随机选取符号 → 逐层伪随机配色叠加 → mask 纹理限制在剑刃。

本包逐字保留的部分:

- 层结构(16 层,`scale = mult*0.5 + 2.75`)、tile 哈希常数、符号命中率(10/101)、
  旋转/翻转语义、深度权重(`0.5 + 1/mult`);
- 配色公式(`mod(rand1,29)/29` 系列三行,原版逐字);
- 暗红紫底色与 20s 呼吸脉动(`pulse = mod(time,400)/400`);
- 时间语义:`time` = 游戏刻(ticks)。

为适配轮廓管线做的改写(详见 `outline.fsh` 头注释):

| 项 | 原版 | 本包 | 原因 |
|---|---|---|---|
| 形状遮罩 | 剑的 mask 纹理(`col.a *= mask.r`) | 内置 alpha 链(texel.a × vertexColor.a × Boost + Cutout) | 轮廓天然自带遮罩,无需 mask 纹理 |
| 星图坐标 | 相机射线 + 玩家 yaw/pitch 球面映射(世界锚定) | 物品贴图空间(`texCoord0`)映射 | shader 无 CPU 钩子;贴图空间在 GUI/手持/掉落/展示框/盔甲/捕获全部路径下稳定,密度按原版每件 3~9 tile 校准 |
| 符号来源 | cosmic_0..4.png 动态符号表 | 程序化 SDF 符号(10 种) | 不引入额外纹理与采样器(轮廓 RenderType 只绑一张纹理) |
| 时间源 | CPU 每帧喂 uniform | 原版自动填充的 `GameTime`(世界时间/24000) | 同上,无 CPU 钩子 |
| 旋转哈希 | `pow(tu,tv)`(含 pow(0,0) UB 与精度问题) | 安全整式 | 等价观感,行为确定 |

**日循环无缝设计**(资源包无 CPU 钩子,只能用 GameTime,它每游戏日 24000 刻归零):
漂移速度取 `1/3600` 行/刻 → 每层每日漂移恰为 `4×scale = 2×mult+11` 行(整数),且
tile 哈希的行索引取模该值 → 换日瞬间星图内容逐像素归位,只有 ulp 级亚像素边缘噪声
(已由 `tools_sim/cosmic_sim.py` 断言验证)。底色呼吸 400 刻、闪烁 1000 刻同样整除。

## 文件结构

```
pack.mcmeta
pack.png
preview.png                      验证脚本渲染的预期效果(非游戏截图)
SKILL.md                         轮廓资源包开发 skill(本包随附,便于二次开发)
assets/enchanted_outlines/outline_meta.json   effect 效果声明(全包唯一内容物)

v2 起**不再携带 GLSL**:`effect` 声明 → 模组内置参数化 shader(无光影)与
CPU 星空亮度图帧烘焙(光影)双路径自动实现。旧版(v0.3.x 早期)的
shaders/core/outline.fsh 覆盖已删除 —— 声明即得,升级无需任何 GLSL。
    outline.fsh                  cosmic 轮廓着色器(核心)
    outline.vsh                  与模组内置逐字一致(成套携带)
    outline.json                 内置声明 + GameTime uniform(供 shader 自动取时)
tools_sim/cosmic_sim.py          验真脚本(numpy float32 移植,断言 + 预览渲染)
```

携带 `outline_meta.json` 的 **`fallbackCycle`** 声明(需模组支持该字段,见下):
`#6BCBFF → #64E6EE → #60BDCF → #5D92E7`,20 秒 smooth 循环(v2 提亮 1.35×,
补偿光影亮度图底色 0.72 灰度系数)。作用:**光影(Iris)激活时的光影兼容近似** ——
光影下世界/手持描边走模组内置 emissive 通道(自定义 shader 被 Iris 跳过,包内
GLSL 无法运行),模组把**星空亮度图按帧烘焙进形状纹理**(底 0.72 灰 + 星符亮斑,
4 帧整幅跳变,原版 mcmeta 风格,1.6s 循环无缝),顶点色按本声明流动染色:
输出 = 亮度图 × 顶点色 → 底色 = 暗版流动色、星星 = 亮版流动色 —— 光影下同样
"有星星、会流动"。无光影时自定义 shader 程序化生成彩色星空(忽略顶点色 RGB),
底色 = fsh 内同款 4 相色循环 —— 两边观感同源。
`armorPixelColorGlint` / `outlineExposureReduce` 未声明,跟随用户全局配置。

> 模组版本要求:`fallbackCycle` 为 2026-12-06 新增(模组侧 OutlinePackMeta +
> ColorResolver + 全路径动画判定支持),旧版模组会忽略该字段(仅失去光影下的
> 流动色近似;且旧版下盔甲会因原纹理采样呈内置观感)。

## 安装

- 游戏目录 `outlinepacks/` 文件夹(配置界面 → 轮廓包 → 选择轮廓包,点击卡片启用);
- 或 `.minecraft/resourcepacks/`(开发环境 `run/resourcepacks/`)后按普通资源包启用。

## 验收要点

- 描边仍要求物品带附魔(资源包不解除"有附魔才描边"门禁)。
- 四种场景均应呈星尘描边:物品栏 GUI、手持、掉落物、物品展示框;盔甲按穿戴件。
- 底色 = 4 相亮色循环(20s,v2 由暗红紫改亮 —— 实机反馈"太暗");星符高密度
  (≈30% tile 命中)、大尺寸(+40%)、8.3s 闪烁、4× 漂移;静置观察 20 分钟,
  换日瞬间不应出现星图整体重排(允许亚像素级边缘噪声)。
- **光影下**:描边 = 流动色调(顶点色,period_ms 循环)+ 稀疏星点(亮度图帧,
  4 帧整幅跳变 = 1.6s)+ **底色呼吸**(帧间明暗起伏,1.6s 一次,视觉上等同"脉动")。
  星星颜色 = 流动色的亮版(灰度亮度图 × 顶点色;亮度图无色相,故为"同色系星空")。
- 注意:`pulseEffect`(描边整体 alpha 脉动)是**独立配置项**,默认关闭;想要更强的
  呼吸感可在配置界面开启,它与 effect 的底色呼吸叠加。
- 若觉得星点太少/太多:调 `star_density`(0.05~0.5,越大越密);星点大小调
  `star_size`;闪烁快慢调 `twinkle_s`(越小越快)。
- `/time set` 会跳变相位(GameTime 是世界日内时间,这是 GameTime 方案的固有语义,
  见"已知限制")。
- 修改 fsh 后按 F3+T 重载;若 shader 编译失败,latest.log 会报错并回落
  shader 兼容路径(描边变纯色)。
- 本包不含逐物品 JSON 定义,厚度等仍由游戏内配置控制。

## 可调参数(outline.fsh 顶部 #define)

| 参数 | 默认 | 说明 |
|---|---|---|
| `STAR_LAYERS` | 16 | 星尘层数(原版同值);调小更省 GPU、更稀疏 |
| `TILE_ANISOTROPY` | 0.6 | v 轴压缩(原版同值;符号纵向拉伸 1/0.6) |
| `DRIFT_UNIT` | 1/900 | 漂移速度(行/刻,v2 提速 4×);改值需重推日循环整除关系(每日行数 = 24000×DRIFT×0.6×scale = 16×scale = 8×mult+44 = 哈希周期 P),见 fsh 注释 |
| `CYCLE_TICKS` | 400 | 底色 4 相色循环周期(刻 = 20s;整除 24000 无缝) |
| `BG_STRENGTH` | 1.0 | 底色强度(0 = 关底色只留星符) |
| `GLYPH_SHARP` | 0.05 | 符号边缘抗锯齿宽度(tile 空间) |
| `TWINKLE_RATE` | 144 | 闪烁速率(周期数/游戏日 ≈ 8.3s;整数保证无缝) |
| 命中率 | 10/33 | tile 命中符号概率(v2 由 10/101 提到 ≈30%),fsh `symbol % 33u` |
| 符号尺寸 | v2 +40% | `glyphSDF` 内半径常数 |

## 双路径自动兼容(转换器)

模组内置转换器(`OutlineEffectConverter`)**一份 effect 声明**在两条路径、
全部内容类上产出等价观感,包作者不写任何路径分支:

| 内容类 | 无光影(Path A) | 光影(Path B,Iris) |
|---|---|---|
| 扁平物品(GUI/手持/掉落) | 内置 shader(uniform mode=1) | 形状纹理 + 星空亮度图帧 + 顶点色流动 |
| 世界 3D 物品(方块/盾) | 同 shader + 几何外扩 | 法线外扩 + 星空形状纹理 |
| 盔甲(原版人形) | 同 shader + 逐 cube 壳 | `armorOutlineRenderType` → 星空亮度纹理 |
| 鞘翅 | 同 shader | 同上 |
| 三叉戟/投掷物/实体 | 同 shader | 同上 |
| 物品展示框(FIXED) | shader + OutlineCutout 硬切 | 二值 alpha 星空形状纹理 |
| GeckoLib/AzureLib 装备 | 同 shader | 同上 |
| BEWLR 自绘武器 | 同 shader | 捕获几何 + 同上 |
| TaCZ 枪械 | 同 shader(注入走查) | 同上 |

- 只有**声明了 effect** 的物品/包会获得星空;仅逐物品 cycle 或 RPG 虹灯的
  套装不会被烘成星空(无"凭空长星星")。
- 强制纯色物品(`solidColorItems`)两条路径都无星空。
- 自定义 GLSL 覆盖仍可用,但只影响 Path A;建议同时保留 effect 声明让
  Path B 有可转换的效果。

## 已知限制

- **光影(Iris)下世界内描边不走本 shader**:Iris 默认跳过未知核心 shader,
  世界内描边回落内置 emissive 通道;GUI 内描边恒走本 shader。这是模组 shader
  覆盖机制的既有边界(vivid-shader-pack 同),非本包缺陷。本包经 `fallbackCycle`
  声明在光影下近似 cosmic 色调流动(均匀色,无空间星图细节 —— 逐像素星尘在
  emissive 通道中无法表达,这是模组光影兼容路径的形状/颜色分工所限)。
- 主菜单无描边渲染;单人暂停时 ticks 冻结 → 动画随之暂停。
- 动画相位与**世界日内时间**绑定(`/time set` 跳相、不同存档相位不同)。
  原版是"自开机起的 ticks",资源包方案拿不到该时钟,已选择最接近的可得信号。
- 盾牌/三叉戟近似盒模型等特殊路径的 UV 空间不同,星图密度观感可能略有差异。
