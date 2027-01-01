# Enchanted Outlines 项目规则 (AGENTS.md)

> 项目专属开发规则,优先级高于个人全局规则。所有 AI 助手在改动本仓库前必须阅读本文件。
>
> **个人全局规则**:必须同时遵守 `C:\Users\97128\Documents\GitHub\AGENTS.md`
> (含交互偏好、开发约定、自动沉淀规则等;本项目规则与之冲突时,以本文件为准)。

## 渲染架构铁律(违反即产生"正方形/立方体"描边 bug)

### 1. 形状纹理的 PNG 读取必须用 ImageIO,禁止 NativeImage.read
- **事故(2026-08-08, v0.1.3)**:`shapeTextureForLocation` 用 `NativeImage.read(InputStream)`
  读取盔甲/鞘翅贴图 → **palette(索引色)+ tRNS 透明** 的 PNG(原版盔甲/鞘翅/多数物品贴图都是)
  透明信息被丢失,解码后全像素 alpha=255 → 形状纹理 100% 实心 → 描边变成实心立方体。
- **规则**:读取独立纹理 PNG 时,一律用
  `javax.imageio.ImageIO.read(in)` 得到 `BufferedImage`,再逐像素 `getRGB(x,y)` 转 ABGR
  写入 `NativeImage.setPixelRGBA`。`NativeImage.read` 只可用于已确认 RGBA 格式的图片。
- 参考实现:`OutlineRenderer.shapeTextureForLocation`。

### 1.5 CPU 端读贴图必须 mcmeta 感知;序列图只取首帧
- **事故(2026-09-25, v0.2.1)**:Hazen 序列图武器(volcano 64×320=5 帧等,`.png.mcmeta`
  逐帧动画)描边渲染成<b>整张 sheet 全帧并集巨块</b>。geo 模型 UV 空间只有单帧,本体
  GPU 采样逐帧轮换的活纹理;描边 CPU 端 ImageIO 读原始 PNG 文件 = 整张 sheet,GPU 路径
  绑定的注册纹理同样是整张 sheet(AzureLib 自管逐帧)→ 三种采样模式全中招。
- **规则**:
  - 任何 CPU 端读独立纹理 PNG(形状烘焙/透明检测)一律经 `readTextureFrame`:
    ImageIO(铁律 1)+ `cropAnimationFrame0`(解析 `.png.mcmeta` animation,取首帧);
  - GPU 采样模式(emissive/自定义 shader)对 mcmeta 动画纹理经 `animatedSampleTexture`
    <b>按注册纹理活性分流</b>(2026-09-26 修订):注册纹理是 AzureLib AnimatableTexture
    (管线每帧 setAndUpdate 推 GPU 帧)→ <b>绑原 location</b>,描边采样当前帧、与本体
    动画<b>同步</b>(一律烘帧 0 会让描边静止脱节,用户实测;判定时的 getTexture 还会
    触发 AzureLib mixin 建立动画纹理,治愈本体注册链);普通 SimpleTexture(整张
    sheet、无 mixin 推帧)→ 绑首帧烘焙动态纹理(缓存登记 invalidateCaches);
    非序列图零开销;
  - atlas 精灵版(`shapeTextureFor`)**帧感知(2026-10-25)**:`SpriteContentsAnimatedTextureMixin`
    在原版 `AnimatedTexture.uploadFrame` HEAD 捕获当前帧格(spriteFrameTracker;
    ⚠️ 所属 SpriteContents 由 OutlineRenderer 运行期按字段类型解析 —— 合成外类
    字段 this$0 经 remap/distclean 后名字不可靠,@Shadow 按名匹配会启动即崩,
    禁止改回按名 Shadow),形状缓存键含帧号、帧切换重烘 → 描边随本体序列纹理
    动画;miss = 帧 0(未切换过帧/单帧纹理,与旧行为一致);
  - 首帧烘焙是静态近似:仅用于"无 mixin 推帧"的死注册;活动画路径描边实时同步
    (且 `animatedSampleTexture` 的死注册缓存带重校验:注册纹理升级为
    AnimatableTexture 后自动改绑原 location);
    独立纹理路径(readTextureFrame,盔甲/鞘翅/投掷物)恒为帧 0 静态,接受;
  - **Sodium 动画纹理兼容(2026-10-25)**:Sodium 0.8 `animate_only_visible_textures`
    对附魔物品渲染路径的可见性标记失效 → atlas 精灵动画冻结(根因实测确认,
    知识库 2026-10-25 条目)。`SodiumCompat` 在三个物品渲染 mixin HEAD 对附魔
    物品精灵调用 Sodium 公开 API `SpriteUtil.markSpriteActive`(反射,无硬依赖),
    配置 `sodiumAnimatedTextureCompat`(默认 true),**独立于描边总开关**。

### 2. 亮度计算必须归一化到 0..1
- **事故(同上)**:`averageLuma` 的 Rec.601 加权平均后忘了 `÷255`,`exposureScale` 算出
  `scale≈113.9` → RGB 乘巨大值溢出 32 位 int → 颜色完全错乱。
- **规则**:任何像素亮度/颜色统计,输出必须归一化到 **0..1**(除以 255);返回 -1 表示失败。

### 3. 形状算法是"统一轮廓"设计,不得拆分
- 扁平物品 = 形状纹理(alpha 遮罩);3D 物品 = 几何外扩;盔甲/鞘翅/投掷物 = 逐 cube 放大壳。
- 这三条路径的**形状来源与几何**保持 v0.1.2 设计,任何优化(缓存/预处理)不得改变其语义。

### 3.5 扁平物品描边:外形与纹理投影必须解耦,且**只允许一套烘焙实现**
- **事故 A(2026-08-16)**:扁平描边旧实现 `emitQuad` 直接把模型 quad 的 UV 交给着色器采样
  BLOCK_SHEET。原版扁平物品(剑/工具)烘焙后的 quad UV 是精灵在 atlas 的<b>绝对 UV</b>,
  采样正确 → 剑形轮廓;但<b>模组扁平模型</b>(BEWLR 平面变体/手写模型)的 UV 常是 [0,1]
  全图,采样越出精灵区域 → 整块 quad 全不透明 → <b>描边变成平面正方形</b>。
- **事故 B(2026-12-13,「只有钻石长矛有问题」)**:混色曾走<b>另一套独立烘焙</b>
  (`edgeColorShapeTexture` + 自己的 BFS),与虹灯/纯色的 `shapeTextureFor` 是两份代码。
  公式看着一样,实现天然有差异 → 同一物品在<b>手持与世界环境</b>下描边外形对不上;
  用户的判定信号是「**虹灯算法下外形正确**」(虹灯走的是 `shapeTextureFor`)。
  连带查出通道打包错误:写回用 `(a<<24)|(R<<16)|(G<<8)|B`,而 `setPixelRGBA` 收
  **ABGR**(`(a<<24)|(B<<16)|(G<<8)|R`)→ 红蓝互换。
- **规则(v0.3.1 未发布调整,2026-12-13 定稿)**:
  > 纹理投影<b>只影响轮廓的颜色,不影响轮廓的外形</b>;外形与颜色必须走<b>同一份</b> alpha 计算。
  1. <b>外形</b> = `DIAG_OFFSETS` 4 对角平移整张 quad 叠加(v0.3.0 基线),形状完全由
     本体贴图 alpha 决定;<b>禁止</b>放大几何、禁止把 alpha 做 texel 膨胀、禁止用
     padding 纹理重映射 UV —— 任何改变 alpha 布局的做法都会改写外形(实机多轮反馈)。
  2. <b>颜色</b> = `shapeTextureFor(..., mix=true)` 烘焙时把 RGB 换成「描边色 ×
     <b>最近轮廓像素</b>色相」;混色距离场由 `computeEdgeField` <b>一次 BFS</b>产出
     「距离 + 最近轮廓像素索引」(色相强度衰减用);<b>alpha 渐隐</b>改用独立的
     `computeInteriorEdgeField`(播种=形状轮廓边缘像素、向物品内部 BFS,2027-01-01 回补)：
     旧实现两者共用 `computeEdgeField`(a>0 播种) → 不透明像素 dist 恒 0、渐隐退化成
     统一乘系数;拆开后不改变已验证的光影混色/精细度口径。**alpha 渐隐/半透明仅内置轮廓包
     「半透明轮廓」(`_builtin_translucent`)生效**(2027-01-02,`Config.translucentModeActive()`)：
     默认内置程序化包 / RPG 虹灯 / 外部轮廓包一律实心(形状纹理 alpha = 贴图原值,不乘系数不渐隐,
     `opacityQuantized()` 返回 0 哨兵);`outlineOpacity` 只被半透明包消费。
  3. `emitQuadShape` 输出<b>精灵相对 UV 并钳制到 [0,1]</b>:模组 [0,1] 全图 UV 必须先
     归一化,不钳制会采到图集相邻精灵(整块色块事故)。
  4. <b>厚度线性可调（2026-12-19 取消旧 1 texel 位移下限）</b>：
     `flatOutlineOffset` = `thickness×0.5/16`（相对物品宽度，不再有旧 `max(..., 1/贴图边长)`
     下限 —— 旧下限使 16×16 贴图 thickness<2 全被抬到 1 texel，厚度无法调细）。
     亚 texel 平移的采样发虚由<b>形状纹理 4× 最近邻超采样</b>（`FLAT_SHAPE_UPSCALE`，
     仅 atlas 精灵形状纹理）解决：alpha 边界过渡从 1 texel 缩到 0.25 texel，形状逐 texel 不变。
- **禁止**:
  - 为某个颜色模式<b>另写一套形状烘焙</b>(事故 B:两套实现 = 两个外形);
  - 用<b>模型原始 UV</b> 直接采样图集;把动态色(虹灯/cycle)烘进形状纹理缓存键
    (烘白 + 顶点色,见 2026-11-08 事故);用"膨胀/放大"实现纹理投影;
  - 读图失败时回退 `WHITE_TEXTURE`(alpha 全满 → 实心白块,返回 null 让调用方跳过)。
- 3D 物品(方块/盾牌/三叉戟)仍走几何外扩(`renderVertexNormalExpand`/`renderGui3dInflate`),
  不受影响。
- 参考实现:`OutlineRenderer.renderFlatOutlineShape` / `flatOutlineOffset` /
  `shapeTextureFor` / `shapeTexture` / `bakeShapeTexture` / `mixEdgeHue` /
  `computeEdgeField` / `emitQuadShape`(全部单一来源,禁止再分叉)。
- ⚠️ 形状纹理缓存键(`ShapeKey`)含颜色/混色档位/帧/不透明度,LRU 由
  `shapeTextureCacheLimit` 控制;资源重载经 `invalidateCaches` 统一清理。
- ⚠️ 若贴图 alpha 读取失败(见铁律 1/5)调用方会跳过该 sprite(不画白矩形);改扁平描边
  前先确认 ImageIO 与 `spriteOriginalImage` 父类链查找未被破坏。

### 3.6 Geo 骨骼描边统一采样本体贴图轮廓;贴图透明部件无描边
- **事故与方案演进(2026-08-16)**:Geo 物品(武器/法杖)与盔甲(GeckoLib/AzureLib 骨骼)
  的描边形状经历了多次试错:
  <ol>
    <li>纯几何(`geoOutlineRenderType`):扁平 cube(某维度 0 的 2D 贴片)外扩成<b>平面方形</b>;</li>
    <li>采样贴图:模组贴图<b>大部分透明</b>(柠檬神贴图 61372 透明 vs 4164 不透明)
      → 扁平部件(光环)无描边;</li>
    <li>混合双渲染(几何层 + 贴图层叠加):几何层把 cube 填成实心方形,<b>破坏轮廓</b>;</li>
    <li>几何边框线(只描边主平面 4 条边):显示模型几何轮廓,<b>不贴合纹理</b>;</li>
    <li><b>最终:纯采样贴图</b>(`armorOutlineRenderType(texture)`)——所有 cube 采样本体
      贴图 alpha 做形状:贴图有内容的部件描边(剑形/符号/盔甲主体),贴图全透明的部件
      (如柠檬神光环 spin,贴图区域 0/1024 像素不透明)无描边。</li>
  </ol>
- **规则**:Geo 物品与盔甲统一 `armorOutlineRenderType(texture, color)` 采样贴图轮廓,
  不再用纯几何/边框线/混合双渲染。贴图透明区域无描边是贴图本身的限制,接受。
- 参考实现:`OutlineRenderer.renderGeoModelOutline` / `renderAzureLibArmorOutline` /
  `renderGeckoLibArmorOutline` 全部用 `armorOutlineRenderType`。

### 3.6.1 3D 描边壳只发射朝向相机的面(2027-01-02,背面/内部面剔除)
- **事故**:所有描边 RenderType 均 `NO_CULL`(扁平形状纹理需要双面),3D 壳把 6 个面全发射 →
  半透明轮廓包下正/背/内部面叠加成「一层半透明保护层」并透出内部结构(用户反馈)。
- **规则**:
  - 全部 3D 描边壳发射器只发射**朝向相机**的面,背面与朝内面丢弃(所有轮廓包生效,无开关);
    判据唯一来源 `OutlineRenderer.isFacingCamera(n, c, gui)`:世界相机空间 `dot(n,c) < 0`;
    GUI 正交空间 `n.z > 0`(GUI pose z 越大越靠近观察者:ortho `setOrtho(0,w,h,0,1000,far)`
    + modelview `10000-far`;库存方块 `Rx(30)·Ry(225)` 下 UP/NORTH/EAST 为 n.z>0);
  - 包裹点:`FrontFaceCullConsumer`(包私有,原 `BackFaceCullConsumer` 翻转语义 + `gui` 旗标)
    用于 `renderArmorOutline`(世界与 GUI 预览)、`renderEntityModelOutline`、`TaczGunOutline.emitCubeOutline`;
    `renderVertexNormalExpand` / `GeoOutline.writeGeoVertices` / `LionfishOutline.renderLionfishCube` /
    `BewlrCapture` v2 立体段按 quad 判定(法线经 `Pose.transformNormal` 变换;Geo/Lionfish/BEWLR
    用「几何法线 × 角点法线和」定向外法线);
  - **禁止**恢复全 6 面发射;新增 3D 描边壳发射器必须走同一 `isFacingCamera` 判定;
    扁平形状纹理 4 对角拷贝、BEWLR 平坦捕获 v2.1、展示框薄片不剔除(单面片需双面可见);
  - 已知缺口(回退路径不剔除):`LionfishOutline.renderInflated`、`BewlrCapture` v1;
  - 静态门禁:`check_outline_algorithm.py` 的 `face-cull-rule`(判据公式)与 `face-cull-use`
    (`renderVertexNormalExpand` 必须调用 `isFacingCamera`)。

### 3.7 光影 fallback 的纯白路径必须逐 sprite 绑定 alpha 形状纹理(零厚度贴片模型)
- **事故(2026-11-08)**:光影(Iris)+ 混色关时,杜鹃花等平面/十字模型物品描边在下部稀疏贴图区
  透出整块实心矩形。两层根因缺一不可:① 几何层:零厚度贴片正反面法线和=0 → `prepareExpand`
  外扩量恒为零(根本没有外扩环);② 纹理层:光影 fallback 的"纯白纯色"分支整模型绑 1×1 不透明
  `WHITE_TEXTURE`,本体贴图透明处把实心矩形透出来。
- **规则**:fallback 纯白路径必须逐 sprite 绑定"烘白形状纹理(源贴图 alpha)+ 顶点色"
  (`shapeTextureFor(sprite, 0xFFFFFFFF, false, false, opaque)` → `worldEmissiveOutlineRenderType(shapeTex)`);
  `renderVertexNormalExpand` 按 quad 子集发射(`ModelGeometry.spriteQuadIndices`);
  无 sprite 的 quad 防御性沿用纯白外扩;盾牌/三叉戟(全不透明 stone 精灵)保持 WHITE 纹理不变。
- 排查"描边画成实心块/方形"三层:① 形状来源(alpha 遮罩有没有) → ② 采样纹理(是否绑了无遮罩的
  纯白/1×1) → ③ 几何外扩是否退化(零厚度贴片法线和为零)。
- 降级分支必须留痕:静默 WHITE 回退一律带节流日志(`logShapeFallback` / `logTextureReadFailure`)。

### 3.8 颜色只能由一处承担(顶点色带色 → 纹理必须烘白;动态值不进形状缓存键)
- **事故(2026-12-13)**:抽包重构把 `renderFlatOutlineShape` 的 reduce 改成 `!mix` → 无光影静态
  扁平描边被压暗;动画色在盔甲/Geo 路径被烘进纹理(顶点色又乘同一个颜色 → 颜色二次衰减 +
  ShapeKey 含颜色 → 每帧重烘)。
- **规则**:顶点色承担颜色时必须烘白;纹理承担颜色时顶点色必须为白;`shapeTexture` 与
  `shapeTextureForLocation` 缓存键同一口径且 `rgb=0xFFFFFF` 恒不压暗;动态色(虹灯/cycle)永远
  不进形状缓存键(烘白 + 顶点色);3D 纯色路径对动画色跳过 `darkenByLuma`。
- 修颜色来源这类横切逻辑前先按语义表逐路径过一遍(GUI / 无光影 / 光影×混色开关),禁止过度修复
  把正当的混色功能写死;「混色不明显」先用 PIL 算贴图平均亮度(0.29 vs 0.7+ 一目了然)。
- 抽包/重构的"等价改写"必须逐参数对照(编译过、检查过、无异常依然可能悄悄改掉颜色)。

### 3.9 资源包自定义轮廓(逐物品 json 覆盖)只认固定命名空间的扫描
- **事故(2026-10-31)**:`SimpleJsonResourceReloadListener` 的目录参数相对**任意命名空间** ——
  传 `"enchanted_outlines/outlines"` 扫的是 `assets/<任意ns>/enchanted_outlines/outlines/**`
  (多一层嵌套) → 定义静默零命中、无任何报错。
- **规则**:固定命名空间子目录扫描继承 `SimplePreparableReloadListener`,用
  `FileToIdConverter.json("outlines").listMatchingResources(rm)` 全命名空间列出后按
  key 命名空间 == enchanted_outlines 过滤;路径映射(命名空间/目录/文件)逐层核对;
  自定义 reload listener 必须打"已加载 N 个"日志(N>0)作诊断信号。
- 动画色路径:形状纹理缓存键含烘焙色 → 动画物品烘 rgb=白形状纹理 + 顶点色逐帧染色
  (`emitQuadShape` argb 参数)。
- 次要事实:1.21.1 无 `GsonHelper.getInt`(用 `getAsInt`);`RegisterClientReloadListenersEvent`
  方法名是 `registerReloadListener`;资源包 pack_format(1.21.1)= 34。

### 6.10 mixin 包里不得放普通类(违反即世界描边静默全灭)
- **事故(2026-12-06)**:`IrisShaderCompat`(普通辅助类)被放进 mixin 包
  `com.enchantedoutlines.mod.mixin.iris` → Mixin 抛
  `IllegalClassLoadError: ... is in a defined mixin package ... cannot be referenced
  directly`。`needVanillaShaderFallback()` 每次调用即抛,而世界/手持/盔甲描边入口
  的 `catch (Throwable)`(描边不得影响本体,设计正确)把它**静默吞掉** →
  **世界/手持/盔甲描边全部消失且日志无任何报错**,仅 GUI 因提前 return 幸免。
- **规则**:
  - mixin 包里**只放 mixin 类**;任何被普通代码引用的辅助类放包外
    (如 `mod.compat` / `mod.outline`);
  - 描边入口的 `catch (Throwable)` 必须走 `OutlineRenderer.logOutlineFailure(...)`
    (常驻 5s 节流 warn),**禁止纯静默 `catch (Throwable ignored)`** —— 静默吞异常
    会让"描边消失"完全无从定位;
  - `verify.py` 的「mixin 包内有未注册类」已是 error 级门禁(普通类必然触发
    IllegalClassLoadError),新增 mixin 包时注意不要把辅助类放进去。

### 6.11 MixinExtras @WrapOperation 的第 0 参是 INVOKE 的 owner(不是宿主类)
- **事故(2026-11-01)**:给 `@WrapOperation` 写 wrapper 时把第 0 参写成宿主 mixin 类 → 启动 FATAL
  `InvalidInjectionException ... Found unexpected argument type GuiGraphics at index 0, expected ItemRenderer`。
- **规则**:`@At("INVOKE")` 包裹实例方法调用时,wrapper 第 0 参 = 被调用方法的接收者类型(owner),
  不是所在类;静态方法无 owner 参;`@Inject` handler = 目标方法自身参数 + CallbackInfo。
- 编译期不报错(纯运行期字节码签名比对),静态门禁抓不到 → 改了 `@WrapOperation` 必须实机启动验证。

### 6.12 世界描边必须写深度并沿相机视线后推(违反即展示框背板/云朵/水面盖住描边)
- **事故(2026-12-19 实机反馈)**:①物品展示框里的描边在背景是展示框背板时透明(侧看正常,有无光影均有);
  ②光影下轮廓背景是云朵时透明(部分光影包水面同现)。
- **根因**:世界描边 RenderType 全部 `WriteMaskState(COLOR_WRITE)`(不写深度)。
  展示框背板(`Sheets.solidBlockSheet()`)在共享 BufferSource 中后于描边 flush → 背板盖掉描边;
  Iris/Photon composite 用 `depthtex1 == 1.0` 判天空(云端 `clouds_apparent_distance < view_distance`
  时把云合在 translucent 层之上)→ 不写深度 = 远平面 = 被当成天空 → 云/水盖住描边。
- **规则**:
  - 世界描边 RenderType(GUI 除外)一律 `COLOR_DEPTH_WRITE`,并登记到
    `OutlineRenderer.worldDepthWriteTypes`;描边专用 `OutlineBufferSource` 对登记 RT 返回
    `DepthPushConsumer`,把顶点位置以相机为原点缩放 `p × (1 + push/|p|)`(透视下屏幕 x/y
    与 UV 不变,仅视距 +push);
  - **push 必须 > 外扩壳朝相机的最大世界位移**（否则本体后画被描边深度挡住）：新增外扩发射器
    必须调用 `raiseWorldDepthPushForShell(...)`（按 pose 矩阵逐角点算世界 z 位移并除以
    径向深度增益 `cosθ=|z|/|p|`，加 0.01 边距）；**禁止**只传局部模型空间位移 ——
    忽略 pose 缩放（EMF CEM 部件 scale 1.3~1.4、嵌套相乘）与屏幕边缘 cosθ 打折会导致
    3D Armor 盔甲描边在转动时冒到本体之上（2027-01-01 事故）；每入口 `setOutlineAlphaBoost` 重置为 0.02;
  - 自定义 shader 无 GL alpha test → `outline.fsh` 新增 `OutlineDepthWrite` uniform 并在为 1 时
    丢弃 `a < 0.05`(否则整块矩形 quad 写深度);GUI 路径恒为 0;旧包覆盖的 `outline.fsh`
    缺该 uniform 时世界 RT 退回 `COLOR_WRITE`(向后兼容);
  - GUI / preview 路径用独立 COLOR_WRITE RT(`handOutlineRenderType` / `guiOutlineRenderType` /
    `armorGuiRenderTypes` / `geoGuiRenderTypes`),禁止把 GUI RT 登记进后推集合;
    `renderHandOutline` 的 3D 手持分支必须按 `isInGuiRender()` 选 GUI/世界版 RT(否则背包小人
    预览手持 3D 附魔物品会写脏 GUI 深度);
  - GUI 判定必须覆盖<b>整个 Screen 渲染窗口</b>(`ScreenEvent.Render.Pre/Post` 置 GUI 标记,嵌套计数):
    GUI 实体预览(背包角色小人)不经 `renderItem`,漏标会走世界深度写入 —— GUI 坐标量级大,
    深度后推≈0 → 外扩壳挡住本体,盔甲整块变实心色块(2027-01-01 事故);
  - 光影 fallback 通道默认 `entity_translucent_emissive`(`Config.IRIS_EMISSIVE_FALLBACK` 默认 true,
    0.3.0 亮眼/泛光观感);仅当手持描边时隐时现闪烁时设 false 改用 `entity_translucent`
    (translucent 会被光影包按世界光照打光 → 夜间发暗无泛光,2027-01-01 实机对比确认);
  - 新缓存均须在 `invalidateCaches()` 清空(`worldDepthWriteTypes` / `worldShapeRenderTypes` /
    `armorGuiRenderTypes` / `geoRenderTypes` / `geoGuiRenderTypes` / 世界版手持 RT 字段)。

## 性能优化纪律

### 4. 几何缓存不得改变渲染结果
- `ModelGeometry`(WeakHashMap)缓存 quads/法线外扩预处理/亮度是安全的,但:
  - **只缓存与帧无关的输入**(顶点坐标/UV/法线),帧内仍做矩阵变换;
  - 优化后必须在开启/关闭光影两种模式下验证形状与颜色不变。

### 4.5 扁平描边 4 对角环 + 外扩 ε 推挤(2026-10-02 统合自 Enchantment Glint Outline)
- **来源**: 赛道头部模组 Enchantment Glint Outline(CC0,106 万下载)反编译源码
  (`thickenQuad`/`growVert`);完整行业情报见知识库「项目经验」《[2026-10-02] 行业情报》。
- **4 对角环**:`DIAG_OFFSETS`(4 对角)替代旧 8 方向 —— 对角拷贝(位移 ±t)任一轴
  范围与基向拷贝一致(t ≤ 面片半径时基向 4 拷贝纯冗余)→ 环范围不变、绘制量减半、
  边中点双重 alpha 叠加消失。极端 t > 面片半径有细缝,接受(非错位)。
  ⚠️ 2026-12-13 定稿:<b>扁平标准描边与 BEWLR v2.1 平坦捕获都用本表</b>;纹理投影
  只改颜色不改外形(见铁律 3.5),禁止把本表换成几何放大/alpha 膨胀。
- **ε 推挤**:`NORMAL_EPSILON`(1e-4 模型单位)—— 外扩顶点额外沿法线推一点,描边面
  与本体表面永不共面(防 z-fighting 边界情况)。已应用于 `renderVertexNormalExpand` +
  捕获发射器;Lionfish/Geo/armor 路径可后续按需加。
- **教训(方法论)**:下载 JAR 反编译(Modrinth CDN 可达,绕墙)是读同行源码的可靠
  路径;CC0 许可证学习借鉴无法律风险。

### 5. 反射缓存的字段查找
- `spriteOriginalImage` 的 `originalImage` 字段:用 `findOriginalImageField` **沿父类链查找**
  + 按类缓存 Field;直接用 `getDeclaredField` 遇 SpriteContents 子类会 NoSuchFieldException。
- Iris 反射检测(`needVanillaShaderFallback`)可按 500ms 间隔缓存(热路径),切换光影包
  最多延迟半秒生效,可接受。

## 调试与提交纪律

### 6. 临时诊断代码(TestHook / ShapeDiag)必须清理
- 定位问题加的 tick 钩子、一次性日志、每帧打印,修复确认后**必须删除**,禁止留在代码里。
- 日志打印有性能成本,`LOGGER.info` 每帧刷屏会掩盖真实日志。

### 6.5 模组盔甲/物品描边必须"跟随本体"渲染逻辑(违反即缺角/实心/无描边)
- **事故(2026-08-09, v0.1.6)**:永恒星光热泉石盔甲描边缺角+实心、月弧长枪无描边。
- **盔甲**:本体在 `HumanoidArmorLayer.renderArmorPiece` 方法体内(HEAD 之后)通过
  NeoForge hook 替换模型/纹理(`ClientHooks.getArmorModel` / `ClientHooks.getArmorTexture`)。
  描边必须调用**同一 hook** 获取与本体一致的模型与纹理,禁止用 HEAD 参数的原版模型 +
  `ArmorMaterial.Layer.texture()` 标准路径(自定义模型/纹理的模组盔甲必然错)。
  hook 默认实现即原逻辑,原版盔甲行为不变;返回非 HumanoidModel 时回退原模型。
- **BEWLR 物品**(`model.isCustomRenderer()`):GUI/GROUND/FIXED 下本体由模组/原版在
  `ItemRenderer.render` 内替换为平面 inventory 模型渲染,描边用
  `OutlineRenderer.inventoryModelFor(stack)`(按 `<itemId>#inventory`、
  `<itemId>_inventory#inventory` 约定探测,过滤 missing 与 builtin/entity 占位)取同一
  模型;找不到则跳过。手持 BEWLR 物品本体是实体模型无平面几何,一律跳过。
- **BEWLR 手持物品 3D 描边**(v0.1.6+):本体手持由 BEWLR 渲染自定义实体模型,
  `renderBewlrEntityOutline` 反射其模型做放大壳——标准 Mojang Model(root 是
  ModelPart,永恒星光)→ 逐 cube 放大壳;LionfishAPI 骨骼(root 是 AdvancedModelBox,
  灾变)→ 默认<b>逐 cube 顶点法线外扩</b>(v0.1.7+),整体包围盒放大壳降级为
  回退路径(见下方铁律)。模型字段按物品路径大写 + `_MODEL` 从适配类静态字段
  读取(`ESItemStackRenderer`/`CMItemstackRenderer`),缺失时触发一次 BEWLR 渲染初始化。
  新模组 BEWLR 适配 = 把持有模型静态字段的类加入 `BewlrModelResolver.BEWLR_MODEL_HOLDER_CLASSES`
  (2026-09-25 拆分后该表已移至 `outline/BewlrModelResolver`,见"BEWLR 子模块结构")。
- **BEWLR 内部预变换铁律**(违反即描边错位/镜像):模组 BEWLR 渲染器在 display
  transform 之后、renderToBuffer 之前会对模型套一层内部预变换(实测:永恒星光
  `scale(1,-1,-1)`;灾变 `translate(0.5,0.5,0.5)+scale(1,-1,-1)`)。描边必须在<b>同一
  预变换之后</b>做放大壳 —— `BewlrModel.preTransform`(ES_FLIP/CM_CENTER_FLIP)+
  `applyBewlrPreTransform` 复刻。新增模组 BEWLR 适配时,必须先反编译其
  renderByItem 确认内部 translate/scale,再登记预变换类别。
- **LionfishAPI 逐 cube 顶点法线外扩铁律**(v0.1.7+,违反即描边错位/裂缝/不贴合):
  灾变 Lionfish 武器 3D 描边默认走 `renderLionfishPerCube`(逐 cube 顶点法线外扩):
  - <b>变换链必须逐部件复刻本体</b> `BasicModelPart.render`:pushPose →
    translate(rotationPointX/Y/Z ÷16) → mulPose(rotationZYX(z,y,x)) →
    scale(xScale,yScale,zScale) → [cubes] → [children 递归] → popPose。
    rotationPoint 与 cube 坐标都是<b>像素单位,渲染时 ÷16</b>;rotateAngle 帧内
    实时读,动画部件才能与本体同步。禁止用整体 AABB 一次放大代替。
  - <b>顶点法线必须按位置聚合</b>:cube 24 个 quad 顶点按位置(float 精确相等)
    归并成 8 个角点,累加相邻 3 面法线归一化 —— 共享顶点在所有面上外扩方向一致,
    否则面间裂缝。UV 直接复用 `PositionTextureVertex.textureU/V`(构造时已算好的
    归一化 UV,与本体完全一致),禁止自己重算 UV。
  - <b>静态几何可缓存</b>:位置/UV/聚合法线与帧无关,按 cube 存
    WeakHashMap(`ExpandedLionfishCube`),每帧只做矩阵变换与顶点写入,零反射;
    部件变换必须仍由 PoseStack 每帧提供,不得入缓存。
- **LionfishAPI 整体壳 AABB 铁律**(v0.1.6 旧算法,仅 `bewlr3dPerCube=false` 回退用;
  违反即描边壳偏出本体):Lionfish cube 坐标是
  <b>像素单位</b>(渲染时内部 ÷16),AABB 中心必须 ÷16 转模型单位;且 cube 是相对所属
  部件的局部坐标,必须沿父链累加每级部件 `rotationPointX/Y/Z`(公开字段,像素)
  得全局 AABB,否则多部件武器整体中心算错。`lionfishBounds(part, ox, oy, oz)`
  递归累加,`renderLionfishInflated` 中心 ÷16。
- **BEWLR 描边颜色混合**:BEWLR 3D 描边应采样<b>本体纹理</b>(颜色=贴图×描边色)而非
  纯白 —— `BewlrModel.texture` 反射读取持有类 `<ID>_TEXTURE` 或模型类 `TEXTURE`
  静态字段(灾变 THE_IMMOLATOR_TEXTURE 等、永恒星光 CrescentSpearModel.TEXTURE),
  拿不到回退 WHITE_TEXTURE。
- **BEWLR 3D 描边配置化**:3D 描边几何放大系数 —— 读 `Config.BEWLR_3D_SCALE`
  (默认 0.1)而非硬编码;`Config.BEWLR_3D_PER_CUBE`
  (默认 true)控制灾变 Lionfish 用逐 cube 顶点法线外扩(等厚贴身)还是整体放大壳
  (端部膨胀)。改动缩放需同时看混色/曝光配置。
- **GUI/GROUND/FIXED 必须优先平面描边铁律**(v0.1.7,违反即背包/掉落物轮廓错位):
  有平面 inventory 变体的 BEWLR 物品(长枪),本体在 GUI/GROUND/FIXED 下就是平面
  模型 —— 描边必须无条件优先平面(`inventoryModelFor`),<b>禁止</b>因为任何配置
  (曾有过 `bewlr3dPrefer`,已废弃移除)改成 3D 放大壳,否则 3D 壳套平面本体错位。
  3D 放大壳只用于手持(本体 3D)与无平面变体的物品(灾变,GUI 本体就是 BEWLR 3D)。
- **Lionfish 逐 cube 失败回退铁律**(v0.1.7+):`renderLionfishPerCube` 反射失败或
  无 quads 时必须返回 false,由 `renderBewlrEntityOutline` 回退
  `renderLionfishInflated` 整体壳 —— 保证任意 LionfishAPI 版本都有描边,不静默
  无描边。`renderLionfishPart` 返回实际渲染 cube 数(drawn),drawn=0 即失败。
- **盔甲描边均匀外扩铁律**(v0.1.7+):盔甲"逐 cube 放大壳"外扩量 = (scale-1)×cube
  半对角线,模组细分盔甲(热泉石套装)cube 小 → 描边明显偏薄。修复:仅盔甲路径
  (传 `uniform=true`)按 cube 尺寸自适应 perCubeScale = 1+(scale-1)×refDiag/自身
  半对角线(refDiag=0.468 = 原版胸甲参考)→ 原版盔甲视觉不变、模组细分盔甲补足
  到相同厚度;鞘翅/投掷物/BEWLR 长枪共用 `renderPartInflated` 但传 `false` 保持
  原视觉。开关 `Config.ARMOR_UNIFORM_EXPAND`(默认 true)。
  <b>自定义 Cube 子类(3D Armor 经 EMF CEM 注入的 EMFCube 等多小 cube 模型,2027-01-01)</b>:
  uniform 时改走 `inflateCustomCube` 逐面恒定 δ 外扩(sx = 1 + 2δ/extent,δ = (scale-1)×refDiag/(2√3)),
  不再用对角比例自适应 —— 后者对非立方体薄板/细条长轴位移远大于薄轴,相邻不同形状 cube
  外壳错位 → 肩甲/边缘锯齿毛刺(鞘翅经 `renderPartInflated` uniform 路径同理)。原版 `ModelPart.Cube`
  本体路径逐值不变;自定义分支仅依赖 `getClass() != ModelPart.Cube.class`(无 EMF 硬依赖)。
- **鞘翅描边与盔甲同一系数铁律**(v0.1.7+):鞘翅描边<b>必须复用盔甲</b>的
  `ARMOR_INFLATE_PER_THICKNESS`(0.04)+ `ARMOR_REF_DIAG`(0.468)+ 均匀外扩
  (uniform=true),使同一 armorThickness 下鞘翅与盔甲外扩像素完全一致。
  事故(v0.1.7):鞘翅曾用独立系数 0.09 + refDiag 0.701 → 外扩 ≈ thickness×0.504,
  是盔甲(≈thickness×0.15)的 3 倍多,实测"盔甲 8 清晰、鞘翅 8 很宽"。
  ⚠️ 不要为鞘翅单独调大系数/参考对角线;投掷物/长枪仍走固定放大壳(false)。
- **配置界面语言键必须同步**:`EnchantedConfigScreen` 新增任何行(addBooleanRow/
  addDoubleRow/... 的 key)都必须同步补 `zh_cn.json`/`en_us.json` 的
  `enchanted_outlines.config.<key>` 与 `<key>.tooltip`,否则界面显示原始键名。
- **手持物品描边注入点铁律(v0.1.7+,违反即描边不跟随 Better Combat/PlayerAnimator
  动画)**:玩家手持(第一/第三人称)描边<b>必须</b>在 `ItemInHandRenderer.renderItem`
  (7 参)HEAD 渲染(`ItemInHandRendererMixin`),<b>禁止</b>移回 `ItemRenderer.render`
  (8 参)HEAD —— 攻击动画变换由 PlayerAnimator 在 `renderItem` 调用<b>之前</b>应用到
  PoseStack(ItemInHandLayer 手部变换之后),8 参 render 的 HEAD 拿不到动画变换,
  描边会留在原版静态位置。`ItemInHandRendererMixin` 用 ThreadLocal 标记
  `IN_ITEM_IN_HAND_RENDERER`(HEAD 设 true / RETURN 恢复),`ItemRendererMixin` 玩家
  手持分支检查标记跳过(避免"静态描边 + 动画描边"重复);GROUND/FIXED 不经
  ItemInHandRenderer,仍由 `ItemRendererMixin` 处理。模型解析 seed 必须与本体
  `renderStatic` 一致(`entity.getId() + context.ordinal()`)。
- **逐物品覆盖决策点(v0.2.0,2026-10-02)**:per-item 厚度(`itemThicknesses` 映射,
  程序化 `registerItemThickness` > 配置 > 全局)与 per-item 强制纯色(`solidColorItems`
  列表 + `registerItemSolid`,仅光影模式混色决策生效)。深层混色决策(flat mix /
  armor 光影纹理选择 / 3D fallback 纯白判定)拿不到 stack → 经
  `CURRENT_OUTLINED_ITEM` ThreadLocal 传递(7 个 mixin 描边入口 set / finally clear,
  与 IN_GUI_RENDER 同款模式)—— 新增混色决策点必须用
  `ColorResolver.isSolidOutline(currentOutlinedItem())` 接线;新增 mixin 入口必须
  set/clear 该标记。
- **渲染缓存必须随进出世界/资源重载清理(v0.1.7+,违反即多人"退出后重进渲染错误")**:
  新增缓存必须登记到 `OutlineRenderer.invalidateCaches()`(统一清空 shapeTextures /
  lumaCache / RenderType 缓存 / shieldModel / tridentModel / 几何缓存);资源重载
  (`setOutlineShader`)与进出世界(`LevelEvent.Load` / `ClientPlayerNetworkEvent.LoggingOut`,
  挂 `NeoForge.EVENT_BUS` 游戏总线)都会调用它。禁止新增"永不清理"的实例缓存。
- **描边着色器颜色来源(OutlineBlend uniform)**:`outline.fsh` 颜色 =
  `vertexColor.rgb × mix(1, texel.rgb, OutlineBlend)`。扁平"形状纹理"路径
  `renderFlatOutlineShape` 必须走 blend=1(顶点色是白、色烘焙进贴图),否则白色描边;
  盔甲/鞘翅/投掷物自定义 shader 路径(`armorOutlineRenderType`)按
  `Config.ARMOR_PIXEL_COLOR_GLINT` 设 blend(<b>2026-10-02 语义修正,用户决策:
  不开光影时代码级强制纯色(blend 恒 0、扁平 mix 恒 false,无视混色开关),混色仅在
  光影兼容模式依据配置(默认 true 不变)</b>)。uniform 全局、每批 flush 前设置。
  <b>cutout 硬切变体(2026-11-01)</b>:物品展示框(FIXED,opaque=true)的光影 fallback
  改走原版 <code>rendertype_entity_cutout_no_cull</code> 硬切(alpha 阈值 discard、
  无混合;统一工厂 worldOutlineRenderType(tex, cutout) + worldCutoutRenderTypes
  独立缓存,与 emissive 缓存分表),轮廓完全不透明 —— 旧"fallback 下统一半透明"
  已废弃。非 emissive → 乘 lightmap,描边随环境光变暗,接受。
- **TACZ 专项(2026-10-18 推倒重做:TaCZ 内部注入走查,`Config.ENABLE_TACZ_COMPAT`
  默认 true)**:TACZ 枪械是自绘 Bedrock BEWLR(`GunItemRendererWrapper`,
  jar-in-jar simplebedrockmodel)。旧"通用捕获"对 TaCZ 无用的两大根因(反编译
  实证,2026-10-18):
  <ol>
    <li><b>第一人称被旁路</b>:simplebedrockmodel IFP 系统在
        `FirstPersonRenderHandler.onRenderHand` 直接取消原版 `RenderHandEvent`
        后自调 `renderFirstPerson` —— 原版 `ItemInHandRenderer.renderItem`
        (旧注入点)在第一人称<b>根本不执行</b>;且 TaCZ 以 GameRenderer mixin 改
        bob/FOV(手持 FOV 与世界 FOV 分离),渲染 pass 外猜 pose 必错位。</li>
    <li><b>第三人称几何被代码级修改</b>:LOD 按距离换模 / 附件动态挂载 / 改枪
        (Refit)实时变换 —— 资源与实际渲染不同步;v2 identity pose 调
        `renderByItem` → LOD 距离判定失真 → 捕获模型与本体不一致。</li>
  </ol>
  <b>新算法</b>:<b>注入 TaCZ 内部</b>,`TaczGunModelMixin`(新配置
  `enchanted_outlines.tacz.mixins.json` + `TaczMixinPlugin` 条件应用,TACZ 缺席
  时不应用任何 mixin)打在 `BedrockGunModel.render` <b>六参重载 HEAD</b> ——
  第一人称(`renderFirstPersonInner`)与第三人称/GROUND/FIXED(`renderByItem`)
  两条渲染链的唯一汇聚点,此刻 PoseStack 即本体最终变换(视角摆动/开镜/后座/
  动画/LOD 选模全部就位;方法体内挂载块 push/pop 平衡)。⚠️ <b>必须 HEAD 不得
  TAIL(实机反馈修复,2026-10-18)</b>:描边统一绘制顺序 = <b>描边先画(壳不写
  深度)→ 本体后画盖住壳中心 → 只露外扩环</b>;TAIL 注入顺序倒置 → 无光影描边
  糊在枪身上、光影下与本体深度竞争(z-fight 闪烁/穿出)。
  `TaczGunOutline` 在该 pose 下遍历
  `getShouldRender()`:逐部件<b>直调公开方法</b> `translateAndRotateAndScale`
  (零复刻误差),逐 cube 绕包围盒中心放大壳后调公开方法 `cube.compile` 让
  TaCZ 顶点代码向描边 buffer 发射(顶点写法与本体 100% 同源);RenderType 走
  `armorOutlineRenderType`(贴图 alpha 形状,铁律 3.6)。对 Accelerated
  Rendering 加速渲染环境天然兼容(只读模型数据)。<b>功能件节点必须跳过(实机
  反馈修复,2026-10-18)</b>:手臂(lefthand_pos/righthand_pos)/枪口火焰/护木
  变体是模型树内的 `FunctionalBedrockPart` 功能渲染器节点 —— 本体<b>从不</b>
  编译其 cubes/children(只渲染功能件输出),走查必须镜像该语义跳过这些节点,
  否则描边本体不可见的隐藏几何(枪模包预置的手臂方块曾被描出)。
  <b>派发分工(2026-10-18)</b>:世界 context(第一/第三人称/GROUND/FIXED)由走查
  mixin 全权接管,`renderBewlrEntityOutline` 对 TaCZ 非 GUI context 返回 false
  (避免双描边);<b>GUI 仍走 v2.1 平坦捕获</b>(SlotModel 单面 quad 本就正常,
  用户决策保留)。已知限制:附件(瞄具/弹匣)与功能件输出(原版手臂等)第一版
  无描边(二期);LOD 远距描边贴图取高模(形状遮罩近似);光影包 GPU 侧手部
  动画(如 EuphoriaPatches breathing hand)只作用于本体着色程序时,描边可能存在
  与待机浮动同幅度的小偏移(本体盖中心语义下不产生 z-fight)。
  <b>编译期依赖</b>:TaCZ 发行
  jar 放 `compat-libs/`(compileOnly,不入库不分发,见 compat-libs/README.md),
  缺 jar 时 TaCZ 专项源码无法编译属预期。Hazen 用 `Config.ENABLE_HAZEN_COMPAT`。
  捕获路径仍统一有 `CAPTURE_MAX_SPAN`(64 模型单位)尺寸守卫 + 手持 context
  中心距离守卫(`CAPTURE_MAX_CENTER_DIST`=16,见铁律 6.8),捕获到异常包围盒
  一律跳过并走 `logCaptureReject` 节流日志留痕(宁可无描边,不画错位巨壳);
  走查路径读模型树结构,无"垃圾几何"来源,不适用捕获守卫。姿态错位可经对应
  开关关闭回到"无描边"。
- 捕获描边本身已在 `renderBewlrCapturedOutline` 用<b>顶点法线平均外扩</b>(与
  `prepareExpand/renderVertexNormalExpand` 同构):共享顶点沿相邻面法线均匀外扩、
  形状贴合、端部不鼓,替代旧 AABB 中心放大壳(端部膨胀/易错位)。
- **渲染期模型替换铁律(v0.3.1 未发布,2026-11-08,issue #4)**:平台/模组可能在
  `ItemRenderer.render`(8 参)的 `@ModifyVariable` 里按 display context 替换本体模型
  (实测:Blackgear Platform 的 `ItemRendererRegistry` —— `renderFirstPerson` 对手持
  context 提交 `<材质>_spear_in_hand` 模型),而 `getModel` 上的替换 hook 只咨询
  `renderThirdPerson`(恒 pass) → <b>只经 `getModel` 解析的描边拿到 GUI 平面模型</b>,
  描边 = GUI 剪影套手持本体(issue #4:Vanilla Backport 矛,曾被误判为"高分辨率
  贴图缩放错误")。规则:
  - 描边模型解析必须<b>镜像本体 render 期的最终模型</b>:三个入口(GUI/手持/
    GROUND+FIXED)统一调用同一解析入口(参考 `outline/PlatformCompat.resolveRenderModel`),
    按 context 探测各替换机制;只经公开注册表反射镜像、禁止复制内部逻辑、失败即回退;
  - 本体为全自绘型(`DynamicItemRenderer`/cancel 后自绘)时跳过描边(宁可无描边,
    不画错位描边,与铁律 6.9 同源);
  - 排查方法论:分别记录描边入口解析的模型与本体 render 8 参 HEAD 的 `model` 参数,
    <b>不等即模型不一致(适用本条)</b>;相等再查 UV/形状纹理/display 变换;
  - 新增同类兼容时以<b>运行时 jar 反编译</b>核对 hook 语义 —— 目标模组源码分支
    可能对应其它 MC 版本(Platform main 分支 = 1.20.1 旧架构,与 1.21.1 jar 完全不同),
    按源码推理会得出错误结论。
- 原则:本体怎么渲染,描边就怎么渲染 —— 一切自定义渲染(模型替换/纹理替换)必须
  走与本体相同的 hook/解析路径,不得硬编码原版假设。

### 6.7 描边批次必须在所有退出路径闭合(违反即"头顶/远处巨大模型")
- **事故(2026-09-25,v0.2.0)**:描边路径 `getBuffer` 写入顶点后,中途异常被顶层
  `catch (Throwable ignored)` 吞掉且无 `endBatch`,半写脏批滞留共享 builder
  (`outlineBuffers` = `MultiBufferSource.immediate`,vanilla 语义:getBuffer 到
  <b>不同</b> RenderType 时滞留批被<b>当场以当时的 GL 状态/坐标系画出</b>,同
  RenderType 则续写合并)→ 手持局部空间顶点在世界渲染阶段上屏,表现为"巨大模型
  出现在玩家头顶/天上"。确凿现场:`renderLionfishInflated` 反射调用模组自己的
  render,异常被吞无 flush;三个 mixin 顶层 catch 是把一切中途异常变成脏批的总闸门。
- **规则**:
  - 所有 mixin 顶层描边入口统一 `try { 描边 } catch (Throwable ignored) {}
    finally { OutlineRenderer.flushOutlineBatch(); }` —— finally 强制 flush,
    空批 no-op(正常路径已 endBatch,再 flush 零视觉影响零开销);
  - 新增描边渲染路径:`getBuffer` 之后的所有出口(提前 return/catch)必须保证该批
    被 endBatch;易失败操作(反射查找/可访问化)尽量放到 getBuffer <b>之前</b>;
    必须在 getBuffer 之后反射调用模组代码的,失败分支就地 endBatch(参考
    `renderLionfishInflated` / `renderTaczBedrockModel`);
  - "取了 buffer 没写顶点就退出"是空批,vanilla 不绘制,无害;只有"写了顶点未
    endBatch"才是泄漏。

### 6.8 捕获守卫必须校验"位置"而非只校验"大小";拒绝必须留痕
- **事故(2026-09-25,v0.2.0)**:`CAPTURE_MAX_SPAN` 只查 AABB 跨度。某些自绘 BEWLR
  在第一/第三人称把顶点整体抬到相机/世界空间 —— <b>形状不大(跨度<64)但中心离
  视角原点很远</b>,守卫放行 → 描边壳画在远处 = "巨大模型出现在玩家头顶"。
- **规则**:`renderBewlrCapturedOutline` 必须同时执行两道守卫,且每次拒绝走
  `logCaptureReject` 节流诊断日志:
  - <b>跨度守卫</b>(>64 拒绝)—— 拦"巨大";
  - <b>手持 context 中心距离守卫</b>(第一/第三人称 |AABB 中心|>16 拒绝;GUI 是
    像素空间、GROUND/FIXED 可合法离相机数十单位,<b>不适用</b>本守卫)—— 拦"错位";
  - 节流日志(10s/原因#物品#context,info 级)是<b>常驻诊断</b>而非临时调试代码
    (铁律 6 的例外:拒绝是低频事件,info 不刷屏),用户报障直接附 latest.log
    即可定位问题模组与 context。

### 6.9 规范化捕获(v2)铁律(违反即回到"每个模组一套补丁"的老路)
- **落地(2026-09-25,v0.2.0)**:`BewlrCapture.renderCapturedV2` —— 空 PoseStack
  (identity)捕获 renderByItem 输出 → 本地模型空间守卫(全 context 统一)→ 兄弟路径
  像素语义外扩 → 真实 pose 矩阵重放。v1(复制 pose 捕获最终坐标)保留为回退。
- **规则**:
  - <b>v2 捕获必须用 identity PoseStack</b>(空栈),禁止把真实 pose 传进捕获 —— 传了
    就退化回 v1 的"别人家坐标系"问题,守卫全部失效;
  - <b>v2 守卫在本地空间全 context 统一</b>(span>64 或 |中心|>16 拒绝,GUI 也适用),
    禁止再加"仅手持/仅 GUI"的 context 例外 —— 本地空间没有那些例外存在的原因;
  - <b>v2 外扩量必须与兄弟路径像素语义一致</b>:GUI = thickness×THICKNESS_SCALE/16
    (对齐 renderGui3dInflate),世界 context = thickness×THICKNESS_SCALE×
    BEWLR_3D_SCALE(对齐 Lionfish renderPerCube);禁止恢复 ∝maxSpan;
  - <b>重放必须用真实 pose 矩阵 transformPosition</b>(与 renderVertexNormalExpand
    同构),禁止让顶点"自带变换";
  - <b>全局缓冲防护(统一,2026-10-02 审计升级)</b>:<b>所有</b>捕获(capturePlain)
    的调用窗口内恒替换 RenderBuffers.bufferSource → CaptureBufferSource,finally
    还原 —— 直写全局型渲染器(TACZ BedrockModel.render)无论写传入 buffer 还是取
    全局都进捕获器:<b>未替换时它们会把顶点漏进真实渲染管线</b>(identity 捕获泄漏
    本地坐标 → flush 时被解释为相机/GUI 空间 → 视野错位图形;real-pose 捕获重复
    渲染浪费),且统一后 TACZ 由 v2 直接捕获(每帧 1 次渲染调用,原 v2/v1/v1-swap
    三次降为一次)。pose 语义按调用方分流:v1 传真实 pose(捕获 = 最终绘制坐标,
    原样发射零重放);v2 传 identity(本地空间垃圾由守卫拦下,不重试);
    <b>经 Config.BEWLR_GLOBAL_BUFFER_SWAP 门禁(默认开启;关闭 = 降级纯捕获,
    直写全局渲染器拿不到几何 → 无描边)</b>,开启后捕获统计走 swap-stats 节流日志;
  - <b>平坦几何双发射</b>(v2.1):捕获几何单薄一轴(GUI slot 贴片/扁平 2D 武器)→
    面内 8 方向偏移 + 捕获纹理贴图形状(法线外扩对薄面片屏幕上不可见);立体几何 →
    顶点法线外扩 + WHITE 纯几何;<b>贴图提取失败禁止退 WHITE</b>(白矩形环 = 实心
    "方形背景"事故;2026-10-11 起标准路径同源加固:shapeTextureForLocation 读失败
    返回 null,调用方降级 GPU 采样原纹理;readTextureFrame 三种失败节流留痕)→
    回退 v1,最终无描边;
  - <b>混合几何双发射 + 捕获分层(2026-10-11,Hazen 方形/光斑四级根因)</b>:
    捕获按 RenderType 记录请求顺序(rtOrder)与每 quad 来源层(quadSources)——
    附魔物品双绘(VertexMultiConsumer glint+main)的<b>跨层重复 = 叠绘</b>(非基础
    层副本跳过,保留基础层一份),<b>同层重复 = 零厚度贴片正反面</b>(GeckoLib
    8×8×0 型装饰 quad);混合几何按 quadHash(量化 1e-4,XOR 顺序无关)分类:
    有体积 quad → 法线外扩,零厚度贴片 → 面内 8 方向 + 贴图 alpha 形状;采样纹理
    按 getBuffer 顺序取<b>首个非 glint</b> 纹理(<b>glint 层半透明噪声图禁作
    alpha 遮罩源</b>,否则形状遮罩失效 → 紫色光斑);平坦判定辅以 isFlatGeometry
    法线平行度(±同轴,18° 锥角);验证信号 = "混合几何双发射"节流日志
    (solid/zeroThick/overlaySkip/tex 四计数;⚠️ 节流 key 不进日志正文,grep 要
    grep detail 文本而非 key);
  - <b>回退边界</b>:v2 捕获为空(渲染器强依赖真实 pose)→ 回退 v1;v2 守卫拒绝
    (本地空间垃圾)→ <b>不回退 v1</b>(垃圾在 v1 也是垃圾)。

### 7. 配置界面改动必须失效解析缓存
- `Config.markChanged()`(配置界面保存)必须调用 `Config.invalidateCache()`,否则颜色/开关
  改动不生效直到重启。解析缓存只在 `ModConfigEvent` 时自动失效。

### 8. 验证工具优先用 Python;提交前必须过 VERIFY 门禁
- **一键门禁**:`.\verify.bat`(或 `python tools/verify.py`)—— 编译门禁 +
  Checkstyle 代码规范(50行/命名/未用import/TODO,2026-12-06 落地)+
  上文铁律静态扫描(铁律 1/1.5/2/6/6.7/6.9/7/8、缓存登记、mixin 注册、
  mixin 目标存在性:注入目标须在仓库源码或 compat-libs jar 中真实存在)+
  zh_cn/en_us 配置键一致性。选项:`--no-compile`(跳过 gradle,秒级)、
  `--only lint`、`--only rules`、`--json`、`--list`、`--install-hook`(装 git pre-commit,可选)。
  确凿违规退出码 1(可用于 CI/pre-commit),启发式提示只告警不阻塞。
  Checkstyle 直调 `tools/lib/checkstyle-*-all.jar`(jar 不入库,下载见 `tools/lib/README.md`);
  MethodLength 存量基线 `config/checkstyle/suppressions.xml` **只减不增**。
  **改动渲染代码后、提交前先跑它。**
- **检查本身要自检**:`python tools/verify_selftest.py` —— 向仓库临时注入已知违规,
  断言每条检查真的能抓到,再无条件还原并复查干净仓库 0 错误。**改动
  `tools/verify.py` 的检查逻辑后必须跑一次** —— 一个永远通过的检查等于没有检查。
- 贴图格式/alpha 验证用 `tools/check_png_format.py`(存储形态:索引色+tRNS 高危、
  序列图帧数)、`tools/check_texture_alpha.py`(alpha 组成 → 形状纹理可用性)、
  `tools/check_png_trns.py`(tRNS 专项,`--scan <目录>` 批量审计),基于 Pillow,
  不要手写 PNG 解码或猜。
- 知识库笔记格式校验用 `python tools/check_kb_notes.py`(文件名《[日期][项目名] 主题》、
  日期合法、蒸馏笔记必含来源与许可证;沉淀入库前先跑)。
- 截图分析用 `tools/analyze_screenshot.py`(统计描边色像素密度判断实心/轮廓;
  `--expect outline|solid` 可作回归断言,判定不符退出码 1)。
- 离线轮廓算法检查用 `tools/check_outline_algorithm.py`(**非 jar 环境**、纯 Python 复刻
  扁平描边算法):源码不变量校验(厚度/4 对角平移/形状烘焙/色相上限/ABGR 打包/曝光/
  alpha 阈值)+ 渲染路径支持矩阵与跳过条件 + 贴图离线模拟,输出 **AI 可读**的 ASCII
  轮廓网格与 JSON(`-t <png/目录> --json --out file.json`);不依赖 AI 读图。
- ⚠️ VERIFY 只做**静态**验证,**不替代实机跑游戏**(见下方"构建与测试")。
  渲染视觉结论一律以实机为准,静态门禁只保证"不违反已知铁律 + 能编译"。

## BEWLR 子模块结构(2026-09-25 行为保持拆分,v0.2.0)

`outline.OutlineRenderer` 保留渲染管线核心(shader/uniform/RenderType 工厂/描边缓冲
`outlineBuffers`/`invalidateCaches` 统一失效)与 BEWLR 统一派发入口
(`renderBewlrEntityOutline`);BEWLR 家族拆为<b>同包独立类</b>(经构造注入 renderer
引用访问共享设施,共享成员为包私有):

- `BewlrCapture` —— 通用渲染捕获(任意模组零适配):<b>v2 规范化捕获已落地</b>(见
  铁律 6.9,`Config.BEWLR_CAPTURE_V2` 默认开启,渲染器强依赖真实 pose 时自动回退
  v1 旧算法)+ 双守卫(铁律 6.8)+ 节流诊断日志;<b>v2 的迭代只允许改这个类</b>;
  <b>全局缓冲防护已统一并入 capturePlain</b>(2026-10-02:所有捕获窗口内恒替换
  RenderBuffers.bufferSource,直写全局渲染器的顶点泄漏/重复渲染根治,见铁律 6.9);
- `LionfishOutline` —— 灾变(LionfishAPI)逐 cube 顶点法线外扩 / 整体壳回退;
- `TaczOutline` —— TACZ/Hazen 命名空间判定(纯静态)。TACZ 世界 context(第一/
  第三人称/GROUND/FIXED)描边由 **TaCZ 内部注入走查**接管(2026-10-18 重做:
  `mixin/tacz/TaczGunModelMixin` 打 `BedrockGunModel.render` TAIL +
  `outline/TaczGunOutline` 模型树走查,mixin 经 `TaczMixinPlugin` 条件应用);
  GUI 仍走捕获(v2.1 平坦);旧"第一人称跳过"已删除;
  受 ENABLE_TACZ_COMPAT 总开关门禁。namespace 注册表
	  (Config.bewlrNamespaceAdapters,详见②)可作为该命名空间下任一命名的细粒度
	  适配控制,在 enableTaczCompat/hazenCompat 总开关之上进一步限制/重排适配路径;
- `GeoOutline` —— GeckoLib/AzureLib 物品+盔甲(OutlineRenderer 保留 mixin 所需
  公有门面:`isAzureLibArmor`/`isGeckoLibArmor`/`renderAzureLibArmorOutline`/
  `renderGeckoLibArmorOutline`)。<b>骨骼列表/纹理不得缓存</b>(2026-09-26:AzureLib/
  GeckoLib 管线每帧把动画姿态应用到渲染上下文的烘焙模型,缓存解析时刻的骨骼引用
  → 描边与本体动画脱节;`geoItemModel` 只缓存"种类"判定,每帧重新解析);
- `BewlrModelResolver` —— 静态字段模型解析(持有类表/灾变精确映射表/预变换类别,
  纯静态)。

**新模组 BEWLR 适配改哪里**:静态字段模型 → `BewlrModelResolver`;GeckoLib/AzureLib
骨骼 → `GeoOutline` 自动覆盖不用改;自绘模型(通用)→ `BewlrCapture` 零适配;
TaCZ 型(自绘 + IFP 第一人称旁路 + LOD/附件代码级换模)→ `TaczGunOutline` 专项
走查(mixin/tacz/ 注入,TACZ 缺席时不应用)。
拆分是<b>行为保持</b>的:渲染语义/批次闭合/缓存清理纪律逐条对照铁律自查;
mixin 文件与 OutlineRenderer 公有门面签名不得动(mixin 零改动约定)。

## 1.20.1 Forge 移植分支铁律(milestone/1.20.1-forge)

> 适用:在 `milestone/1.20.1-forge` 分支工作、或改动 1.20.1 共享代码时。来源:2026-11-29 移植批次。

### P1. 按名字符串反射原版类 = SRG 雷(dev 正常、正式静默失败)
- 1.20.1 正式环境跑 SRG 名(dev 跑官方名) → `getDeclaredField|getField|getMethod` 凡是 Class 来自
  `net.minecraft.*` 的按名反射全部改双名候选/类型解析;有公开 getter(如 Forge 自加的
  `getOriginalImage()`)优先走 getter;SRG 名从 `build/createSrgToMcp/output.srg` 查。
- 移植后全模块 grep `getDeclaredField|getField|getMethod` 复检。

### P2. jarJar 产出未 reobf —— dev 全绿 / 生产全炸
- ForgeGradle 6:`jarJar` 打的是未重映射 class;`reobfJar` 不触发 jarJar → 部署必须用
  `reobfJarJar` 产物(或 `-all.jar` 含 `META-INF/jarjar/mixinextras-forge-*.jar`)。
- 部署 jar 自检:`unzip -p <jar> '.../OutlineRenderer.class' | grep -c 'm_[0-9]*_'` 必须 > 0
  (`forge-1.20.1/build.gradle` 已有 `verifyReobfJarJar` 字节码门禁)。
- `reobfJar` 增量失效:出部署 jar 后必须核对 jar 内 class 条目时间戳(`unzip -l`),
  不只看 `build/libs` 目录时间;必要时 `clean reobfJar`。

### P3. static final 反射缓存会被类加载时序钉死
- `static final` 在类加载瞬间求值(mod 构造期,早于 Oculus 就绪)→ 失败后永久钉死 null →
  光影检测恒 false → 光影下走错路径且日志无异常。
- 反射面必须**懒加载**(渲染期首次调用解析,双重检查锁 + volatile);
  「反射失败」与「未解析」分开建模。

### P4. 顶点格式与 RenderType 是运行期契约(编译期查不出)
- 1.20.1 `BufferBuilder.endVertex()`(SRG `m_5752_`)强校验元素填满:少写 →
  `IllegalStateException("Not filled all elements of the vertex")`,多写错位。
- `ModelPart.Cube.compile` / TaCZ `cube.compile` 写 14 参全格式(NEW_ENTITY)→ 只能用 NEW_ENTITY RT;
  自写顶点的路径可用 `POSITION_COLOR_TEX` 三元素。
- 同一方法内三处状态(混色门禁 / RT 选择 / 发射格式)必须来自**同一个 `fallback` 局部变量**;
  每次改 RT 手工核对「RT 格式 ↔ 发射格式」。

### P5. 光影下只画 Iris 认识映射的原版程序;采样纹理决定颜色
- Iris/Oculus gbuffer 阶段跳过未映射的基础程序(`position_color_tex` 世界上下文消失、GUI 屏幕空间正常)
  → 「GUI 里能看到」不能证明世界里能画。
- emissive fsh = `texel.rgb × vertexColor` → 采样物品原纹理必然染色(混色);
  采样形状纹理(纯描边色 + alpha 遮罩)才恒纯色 —— 纯色语义靠「采样哪张纹理」保证,不靠「选哪个 shader」。
- 「光影兼容模式专属」的行为(`outlineExposureReduce` 压暗)加 `&& needVanillaShaderFallback()` 门禁,
  移植后逐条核对(漏过 → 盾牌比剑暗)。

### P6. 1.20.1 core shader JSON / 判定日志 / 排查
- 1.20.1 core shader JSON **必须有 `"attributes"` 数组**(1.21.1 已移除);原版实体 vsh 的
  UV1/UV2 是 `in ivec2` → core shader JSON 不能跨版本共享。
- 1.20.1 暂全线禁用自定义 outline shader,走原版 emissive + 烘焙描边色的形状纹理(v2 实机验证)。
- 「日志无异常 + 视觉完全消失」→ 先怀疑某分支根本没执行;光影类问题加节流判定日志一次定论,
  用完删除。
- 1.20.1 源码:`forge-<ver>-decomp.jar`(SRG 名 .java);正式实例用 minecraft-launcher-lib +
  Forge installer `--installClient` 搭本地正式实例验证。

## 构建与测试

- **提交前门禁**:`.\verify.bat` —— 编译 + 铁律静态扫描 + 配置/语言键一致性一步到位
  (详见铁律 8;秒级,`--no-compile` 更快)。改了检查逻辑就跑
  `python tools/verify_selftest.py` 自检检查本身。
- 编译检查:`.\gradlew.bat compileJava`(PowerShell 的 exit code 1 是 gradle stderr 误报,
  看 BUILD SUCCESSFUL)。
- 运行:`.\gradlew.bat runClient "-PdevArgs=--quickPlaySingleplayer 新的世界"`。
- 渲染改动必须实际跑游戏验证,不能只编译通过就提交。截图后可量化判定:
  `python tools/analyze_screenshot.py <截图> --color <描边色> --expect outline`
  (实心/轮廓不符即退出码 1);贴图侧疑问先用 `check_png_format.py` 确认
  是否"索引色+tRNS"(会导致 alpha 丢失 → 描边变实心)。
