# Enchanted Outlines Changelog

---
## v0.3.0

## 未发布

### 修复:同一物品「手持 vs 世界」描边外形不一致 —— 混色退回单一烘焙(2026-12-13 实机收官)

- **现象(用户三轮定位)**:钻石长矛手持与世界(展示框/GROUND)描边外形不一致;
  **虹灯算法下外形正确**;六种长矛中"只有钻石长矛"异常。
- **客观事实(离线核对)**:六种长矛(`iron/golden/netherite/copper/stone/diamond`)
  的 `_in_hand` 贴图 **alpha 掩码逐像素完全相同(差异 0 像素)** → 不是贴图/模型问题。
- **根因(两处)**:
  1. 混色曾走<b>第二套独立烘焙</b>(`edgeColorShapeTexture` + 自带 BFS),与虹灯/纯色的
     `shapeTextureFor` 是两份代码。公式看似一致,实现天然有差异 → 同一物品在不同上下文
     外形对不上。用户的判定信号「虹灯下正确」直接指向此处(虹灯走 `shapeTextureFor`)。
  2. 混色写回用 `(a<<24)|(R<<16)|(G<<8)|B`,而 `setPixelRGBA` 收 **ABGR**
     (`(a<<24)|(B<<16)|(G<<8)|R`)→ 红蓝互换(青色描边显示成橙色)。
- **修复**:
  - 删除 `edgeColorShapeTexture` / `bakeEdgeColorShape` / `spreadColorSource` /
    `colorSpread` —— 混色回归 `shapeTextureFor(..., mix=true)` <b>唯一形状来源</b>;
  - `computeDistanceField` 升级为 `computeEdgeField`:<b>一次 BFS</b>同时产出
    「距离 + 最近轮廓像素索引」,alpha 渐隐与色相强度共用,结构上不可能分叉;
  - 色相源改为<b>最近轮廓像素</b>(`mixEdgeHue`),实现"投影从轮廓开始、逐 texel 方块状";
  - 修正 ABGR 通道打包;
  - 新增 `flatOutlineOffset` 位移下限 <b>1 texel</b>(thickness=1 在 16×16 贴图上原本只有
    0.5 texel → 亚 texel 采样到半透明边缘 → 描边破碎发白);
  - 读图失败返回 `null` 由调用方跳过(禁止 `WHITE_TEXTURE` 白块),三处调用加 null 守卫。
- **铁律**:AGENTS.md 3.5 重写为「外形与纹理投影必须解耦,且<b>只允许一套烘焙实现</b>」,
  并把「两套实现 = 两个外形」「ABGR 通道」「位移下限 1 texel」写入事故条款。
- **清理**:临时诊断(`logFlatGeoDiag` / `logFlatDiag` / `FLAT_GEO_DIAG` /
  `PATH_DIAG_THROTTLE`)全部删除(铁律 6);常驻 `logShapeFallback` 保留。
- **验证**:`compileJava` BUILD SUCCESSFUL;`verify --no-compile` 0 错误(1 条既有 mixin warn);
  离线 BFS 复刻确认同一 `dist` 同时驱动 alpha 与色相强度。

### 变更:扁平描边「外形与纹理投影解耦」——投影只改颜色,不改外形(2026-12-13 定稿)

- **用户口径(定稿)**:"纹理投影应该只影响轮廓的颜色,而不是影响轮廓的外形"。
  前几版把"方块状"做成了<b>外形</b>(alpha 逐 texel 膨胀 + quad 整体放大),外形被纹理
  改写,实机连续三轮反馈"问题依旧"。
- **最终实现**(`renderFlatOutlineShape`):
  1. <b>外形</b>回到 v0.3.0 基线:`DIAG_OFFSETS` 4 对角平移整张 quad 叠加,形状完全由
     本体贴图 alpha 决定;不放大几何、不做 texel 膨胀、不做 padding UV 重映射;
  2. <b>颜色</b>新增 `edgeColorShapeTexture` / `bakeEdgeColorShape`:alpha 仍取本体贴图
     原样,只把 RGB 换成"描边色 × <b>最近轮廓像素</b>色相"的混合(4 邻接多源 BFS,
     强度按距离由内到外衰减到 0)→ 投影从轮廓开始、逐 texel 呈方块状;
  3. `emitQuadShape` 回归精灵相对 UV,并<b>钳制 [0,1]</b>(模组 [0,1] 全图 UV 先归一化,
     不钳制会采到图集相邻精灵 = 整块色块)。
- **删除**:膨胀几何设施(`DilateGrid` / `bakeDilatedShape` / `outsideMask` /
  `writeDilatedPixels` / `expandFor` / `FlatExpand` / `flatDilationPixels` /
  `BASE_TEXEL_SIZE`)与临时诊断 `logOutlinePath` —— 外形不再由纹理布局决定。
- **混色语义不变**:「混色强度」默认 100,0 = 全路径纯色(含盔甲/Geo/BEWLR 分支门禁);
  混色烘焙仍按距离衰减,内缘封顶 70%。
- **铁律**:AGENTS.md 3.5 改写为「外形用对角平移,纹理投影只管颜色」,并明令禁止
  用"几何放大 / alpha 膨胀 / padding 重映射"实现纹理投影;4.5 同步本表使用范围。
- **验证**:`compileJava` BUILD SUCCESSFUL;`verify --no-compile` 0 错误。

### 修复:内置算法(程序化轮廓 / RPG 虹灯)抽包后颜色二次衰减与每帧重烘(2026-12-13 反馈)

- **现象**:两个内置算法(v0.3.1 起升格为内置轮廓包卡)描边整体比 v0.3.0 发暗发灰,
  虹灯"不如从前"。
- **根因(三处,都在抽包重构对"颜色 / 纹理"分工的改动落点)**:
  1. 扁平路径 `renderFlatOutlineShape` 的 `reduce` 由 v0.3.0 的 `false` 改成 `!mix`
     → 不开光影的用户首次被按物品亮度压暗扁平描边(静态色烘进纹理,没有第二处补偿);
     动画色更糟:烘白再压暗 = 白 × 系数 = 灰,顶点色(虹灯/cycle 色)再乘一次
     → 颜色被**二次衰减**。
  2. `armorOutlineRenderType` / `geoOutlineRenderType` 对动画色把**当前帧颜色**烘进
     形状纹理,而顶点色本来就是同一个颜色 → 输出 = `color × color`(色相偏移 +
     亮度平方衰减);且颜色逐帧变化 → `ShapeKey` 每帧不同 → 每帧重读 PNG + 重烘 +
     注册纹理(2026-11-08 已修的缓存爆炸回归),影响盔甲/鞘翅/投掷物/Geo/BEWLR/TACZ。
  3. `shapeTexture` 允许"烘白 + 压暗"组合;一旦两处缓存键口径不一致,外层缓存永不
     命中 → 每次调用重读 PNG。
- **修复**:
  - `renderFlatOutlineShape` 恒不压暗(v0.3.0 语义,静态/动画一致);
  - 动画色(虹灯 / 资源包 cycle)在盔甲与 Geo 路径一律**烘白**,颜色只走顶点色;
  - `shapeTexture` 与 `shapeTextureForLocation` 统一不变量"rgb=0xFFFFFF 恒不压暗"
    (含缓存键口径);3D 纯色路径对动画色与星空跳过 `darkenByLuma`;
  - 虹灯取色抽为 `ColorResolver.rainbowColorAt`,预览屏复用同一入口(此前预览用
    `itemId.toString().hashCode()`,与渲染 `itemId.hashCode()` 相位不同 → 预览与实机
    颜色不一致)。
- **虹灯算法优化(仍为纯代码实现,不依赖任何资源包/JSON)**:
  - 去掉 `java.awt.Color.HSBtoRGB`(渲染线程首次调用触发 AWT 类初始化),改自实现
    HSB→RGB 纯函数 + 显式相位回绕;
  - 每件物品相位改由 hash 经 32 位 avalanche 混合后归一化(旧实现用 `hashCode` 直接比值:
    同命名空间物品共享大段高位 → 多件物品挤在相邻色段,同屏"好几把剑同色";
    直接乘常数也测过,实测多件原版物品相位仍挤在 0.3 宽小区间,改用 finalize 混合)。
- **验证**:`gradlew.bat compileJava` BUILD SUCCESSFUL;`tools/verify.py --no-compile`
  0 错误(1 条既有的原版 mixin 目标 warn)。Checkstyle 存量基线仅同步 `shapeTexture`
  行号(同一方法,未新增豁免)。渲染观感需实机确认(见下)。

### 修复:光影下第一/第三人称手持描边时隐时现闪烁(2026-12-13 反馈)

- **根因**:`needVanillaShaderFallback()` 原判定为 `isShaderPackInUse() &&
  !isUnknownShadersAllowed()` —— Iris 侧 `allowUnknownShaders=true` 时仍走自定义
  core shader。Iris 对未知 shader 不跳过时会把渲染目标绑回 gbuffer
  (`MixinShaderInstance.onTail → bindDefault()`),而 `outline.fsh` 只有一个输出
  (location 0)→ 只写 colortex0,colortex1..N(法线/光照/材质)保留上一次地形/实体
  绘制的脏数据 → 光影 composite 结果随视角/背景跳变 = 闪烁。不开光影没有 gbuffer,
  自定义 shader 直写主 framebuffer,故正常。
- **修复**:光影激活时**恒走内置 emissive 兼容通道**(vanilla shader 被 Iris 替换为
  gbuffer 程序,写完整 gbuffer),不再参考 Iris 的 `allowUnknownShaders` —— 该开关在
  `config/iris.properties`,模组配置无法覆盖,正是「所有配置项都修不好」的原因。
- **全自动,无开关**(2026-12-13 用户决策):删除 `irisShaderCompat` 配置项与配套的
  Iris 强制放行 mixin 整套(`IrisShaderSkipMixin` / `IrisMixinPlugin` /
  `IrisShaderCompat` / `enchanted_outlines.iris.mixins.json` / mods.toml 注册) ——
  光影下走哪条通道由检测结果决定,玩家零配置;旧 TOML 里的
  `irisShaderCompat = true` 会被忽略(NeoForge 丢弃未知键)。
- 新增常驻诊断日志:光影状态变化时打一条 `shaderPackInUse` / `allowUnknownShaders` /
  实际描边通道,报障附 latest.log 即可定位走的是哪条路径(未安装 Iris 不打)。
- 已知取舍:光影下描边为 emissive 半透明发光样式(alpha boost / 纯色实心只在无光影
  下生效)。

### 变更:轮廓包图标优先 + 预览屏 + 统一按钮主题(round 2,2026-12-06,计划经独立评审 PASS)

- **轮廓包界面图标优先**:内置大卡与外部行以包图标为主视觉(内置 = JAR 资源图标,
  外部 = pack.png);卡/行新增「预览」小按钮(命中优先于选卡,预览不改变选中状态);
  卡内实时预览移出。
- **新增轮廓包预览屏**:左侧大预览台(LIVE)+ 右侧物品选择;平面物品(钻石剑/弓/
  附魔书/经验瓶)为放大物品图标;盔甲(头盔/胸甲/护腿/靴子)为 **3D 盔甲架实体**
  (客户端假 ArmorStand 不入世界,穿附魔钻石件,经 InventoryScreen 实体渲染,
  旋转跟随鼠标;盔甲描边走真实 HumanoidArmorLayer 链路,与穿戴 100% 同源,
  评审实证 ArmorStandRenderer 注册该层)。取色按包类型分流:内置 = 当前默认色,
  虹灯 = 逐帧彩虹(白色烘培缓存稳定),外部 = 不覆盖自然取色(未选中的包显示
  默认色并注明)。主菜单(player/level null)降级为无描边图标 + 提示(评审 #3)。
- **统一按钮主题**:新增 ThemedButton(常规/悬停/主操作/禁用四态,深海暗底 +
  琥珀金),替换配置界面/轮廓包界面/长文本编辑屏/色板屏的全部原版灰按钮。
- **细节动效**:分类切换逐行错峰淡入(40ms 步进 easeOutCubic);两处列表滚动惯性
  (render 帧驱动指数衰减,滚轮改加速度,拖动滚动条绕过);滑条拖块悬停增亮。
- 盔甲/鞘翅描边取色点(HumanoidArmorLayerMixin ×2、ElytraLayerMixin ×1)接入预览
  覆盖(非预览时 PREVIEW_COLOR 为 null,逐值原语义,零行为变化)。
- **预览热加载架构(v3.2,用户方向"更快的热加载")**:废弃模拟式预览,改为被预览包
  资源**热装进预览管线、零全量重载** —— 打开/切换预览即时生效。机制:预览屏按包
  组装 ResourceProvider(被预览包 PathPackResources/FilePackResources 优先,当前栈
  兜底),惰性编译预览着色器(程序名唯一化 `outline_preview` + Gson 字段级改写
  json 的 vertex/fragment,绕开 Program 静态同名缓存 —— 同名会静默复用主程序,评审
  blocker);meta 覆盖经 `OutlinePackMeta.PreviewMeta` ThreadLocal(effect/armor/
  exposure 三 getter 先查预览);厚度经 `markPreviewThickness/ArmorThickness`(包
  def.thickness → 全局兜底)。资源重载挂钩 closePreviewShader(reloadShaders 会
  close 全部静态 Program);预览屏 removed() 统一释放(shader/zip 句柄/meta)。
- **内置预览不再被已加载包污染(实机反馈修复)**:内置程序化卡预览曾受已加载包的
  shader 覆盖(顶包胜出)与逐物品厚度定义影响,显示的是"包的效果"而非内置算法。
  修复:RegisterShadersEvent 额外从<b>模组自身 classpath</b> 编译一份内置预览着色器
  (setOutlineBuiltinShader,同一源码不经资源包覆盖),内置预览窗口经 activeGuiShader
  路由绑定该实例(OutlineAlphaBoost/OutlineCutout/OutlineBlend 三个 uniform 同步
  双写);厚度在预览期间回退全局滑条(ColorResolver bypass)。注册失败仅降级为
  活跃着色器,不影响正常描边。
- **预览以轮廓包为准(实机反馈修复)**:外部包预览直接读<b>被预览包自身</b>的物品
  颜色定义(`OutlinePackManager.readPackOutlineDef`,文件夹/zip 均支持,init 一次性
  读入缓存),不再取当前加载资源栈 —— 未选中的第三方包也能预览其真实颜色;
  动画(cycle)定义逐帧求值(白色焦培 + 顶点色路径,缓存稳定);未定义的物品回退
  默认色。预览窗口放行 entity==null(主菜单预览有轮廓,与 JEI 幽灵同路径)。

### 变更:配置中心滑条化 + 轮廓包「双区展柜」界面(2026-12-06,计划经独立评审 PASS)

- **混色强度滑条(替代死配置 itemPixelColorGlint)**:新配置 `mixStrength`
  (0–100,默认 100)。0 = 纯描边色(等价旧开关 false);100 = 现行混色观感
  (HUE_MIX_STRENGTH_MAX=0.70 封顶不变);烘培强度 = 滑条% × 距离场衰减。
  形状纹理缓存键(ShapeKey)中的强度/不透明度均按 **10% 量化**,拖动滑条不会逐 1%
  爆纹理;超限由现有 LRU(shapeTextureCacheLimit)驱逐。
  **存量迁移**:NeoForge 在 Loading 事件前即以 spec.correct() 清除 spec 外未知键
  (评审实证),故保留旧键一版作迁移载体:加载时发现 `itemPixelColorGlint=false`
  → 写入 `mixStrength=0` 并把旧键置回 true(一次性标记);下一版本删键。
- **描边不透明度滑条**:新配置 `outlineOpacity`(10–100,默认 50 = 现行观感)。
  数值 = 内缘不透明度;外缘 = 值 × 0.4(默认 50 与 v0.3.1 渐隐常量 0.5/0.2 逐值
  等价,评审实证);展示框等硬切不透明路径不受影响。
- **轮廓包选择界面改版「双区展柜」**(用户选定方案 A):顶部固定「内置效果」两张大卡
  (程序化轮廓 / RPG 虹灯),卡内 **真实物品实时预览**(固定钻石剑,经
  GuiGraphics.renderItem 走本模组 GUI 描边管线:程序化卡显示当前颜色/厚度/不透明度/
  混色,虹灯卡逐帧变色;预览取色经 OutlineRenderer 预览 ThreadLocal 覆盖,
  finally 清除,批次闭合沿既有 try/finally);主菜单(player=null)下降级为内置
  程序图标。外部包改紧凑行(图标 + 名称 + 描述一行,宽屏双列,悬停完整描述
  tooltip),滚动/拖放/打开文件夹/单选语义不变;外部包仍显示真实 pack.png。
- **主配置界面数值行全部滑条化**(自绘 OutlineSlider:拖动实时生效仅内存 set,
  松开才写盘,避免拖动期间逐帧整文件 save);展示框/掉落物厚度滑条最左端 =
  「跟随全局」(-1);分类内新增分组小标题(通用「厚度」、颜色「基础/颜色映射/
  动态效果」),配色与入场动画沿用。
- 包元数据 `outline_meta.json` 的 `itemPixelColorGlint` 字段废弃(残留字段被忽略);
  `armorPixelColorGlint` / `outlineExposureReduce` 保留。
- 兼容性:配置文件新增两个 double 键,旧 TOML 无需手工迁移;GUI/世界描边默认观感
  与改版前逐值一致(滑条默认值 = 现行常量),不改变任何已发布资源路径/注册名。

### 新增:确定性门禁三层落地(2026-12-06,蒸馏笔记《3 个 AI 高手的反常识玩法》工具层动作)

- **Checkstyle 代码规范门禁**：50 行方法 / 命名 / 未用 import / TODO 残留由 lint 强制,
  不再依赖自然语言细则。规则 `config/checkstyle/checkstyle.xml`;由 `tools/check_lint.py`
  直调 `tools/lib/checkstyle-*-all.jar`(jar 不入库,下载见 `tools/lib/README.md`;曾尝试
  Gradle 插件路线,依赖解析在本机网络下超时弃用)。MethodLength 存量基线
  `config/checkstyle/suppressions.xml` 只减不增;本轮顺手清理 10 处无用 import。
- **mixin 目标存在性校验**(`tools/check_mixins.py`,已接入 verify rules 组)：解析
  mixins.json 与注入注解,目标类在仓库源码 → 源码比对;在 compat-libs jar → javap
  比对(现覆盖 TaczGunModelMixin → BedrockGunModel);原版/NeoForge 目标汇总为 1 条
  warn。版本升级签名变化导致的注入静默失效在此暴露。负向自测通过(注入
  `noSuchMethodExists` 目标 → exit 1)。
- **知识库笔记格式校验**(`tools/check_kb_notes.py`,独立运行)：文件名《[日期][项目名] 主题》、
  日期合法、蒸馏笔记必含来源与许可证、「未经用户验证的猜测」提示。存量违规已清零
  (2026-12-06：6 篇《》包裹文件名去书名号重命名并重建知识库索引；
  「来源与版本：」格式经校验器正则放宽后正常识别，Qliphoth 笔记无需改动)。
- verify.py 新增 lint 分组并接入 mixin 目标检查;REQUIRED_TOOLS 同步扩到 8 个工具;
  AGENTS.md 铁律 8 已更新。全量 `verify --no-compile` 0 错误,`verify_selftest` 11/11
  通过且未污染工作区,compileJava BUILD SUCCESSFUL。

### 新增:资源包 fallbackCycle 全局动画色 —— shader 覆盖包的光影兼容近似(2026-12-06 用户决策)

- **背景(实机反馈)**:avaritia-cosmic-pack 实测 GUI 描边命中、手持/世界未命中。
  根因为 Iris 平台限制而非资源包缺陷:Bliss 激活时世界/手持描边走模组光影兼容
  fallback(内置 `entity_translucent_emissive` 通道,纯配置色),Iris 跳过未知
  core shader → 包内 cosmic GLSL 无法运行(GUI 不经光影,恒走自定义 shader 故命中);
  `allowUnknownShaders=true` 路线已于 2026-12-05 实测证伪(输出进 gbuffer 被
  composite 丢弃,描边整体消失)。用户决策:授权改模组,光影下做近似动画色。
- **OutlinePackMeta**:meta 新增可选 `fallbackCycle` 对象(结构与逐物品轮廓定义
  一致,复用 `OutlineDef.parse` 全套校验;static 单色同样合法 = 包级全局静态色)。
- **ColorResolver**:`resolve` / `resolveFoilOnly` 在逐物品定义之后、固定色之前
  接入 `packFallbackCycleColor`(按帧求值,零缓存,与虹灯/cycle 同款设计)。
  优先级:逐物品定义 > 包级 fallbackCycle > 物品固定色;`isSolidOutline` 强制
  纯色物品不参与;RPG 虹灯(优先级 1)不受影响。
- **为什么可无条件输出(零分流成本)**:无光影时自定义描边 shader 忽略顶点色 RGB
  (颜色程序化生成,只吃 alpha 链),fallbackCycle 色无视觉影响;光影 fallback 的
  emissive 通道按顶点色着色 → 呈现包声明的流动色。无需在 ColorResolver 里做
  Iris 状态检测。
- **avaritia-cosmic-pack**:补 `outline_meta.json` 声明 `#4F96C7 → #4AADB0 →
  #478C99 → #456CAB`,20s smooth 循环(颜色取自 tools_sim 对 cosmic 场呼吸周期
  4 相位的实测平均色 ×1.6 提亮);README/SKILL 随包副本同步更新。已知限制:
  均匀色无空间星图细节(逐像素星尘在 emissive 通道无法表达);盔甲开混色时
  动画色与盔甲纹理相乘(色调随纹理偏移,可接受)。
- **二次修复(实机反馈"描边可见但呈内置观感")**:全部动画判定点
  (`renderHandOutline`/`renderFlatOutlineShape`/`armorOutlineRenderType`)原先只认
  逐物品 cycle 与虹灯,不认包级 fallbackCycle → 盔甲 fallback 走"原纹理采样"分支
  (texel.rgb × 顶点色,盔甲纹理色把动画色调制淹没),扁平路径按静态色烘焙
  (烘焙色入 ShapeKey 缓存键,动画色逐帧变 = 每帧重读 PNG + 重烘,缓存爆炸)。
  修复:抽中央判定 `isAnimatedColor`(逐物品 cycle ∪ 虹灯 ∪ fallbackCycle),
  三处统一替换;盔甲纯色分支动画时烘白(键恒定)+ 顶点色(白 texel × 顶点色 =
  纯动画色,数学等价)。suppressions.xml 两条 OutlineRenderer 基线因行号漂移
  机械更新(1122→1152,1763→1789,非新增豁免)。
- 验证:`compileJava` BUILD SUCCESSFUL;`verify --no-compile` 0 错误(16 通过,
  含 Checkstyle 与语言键一致性)。光影下观感待实机确认。

### 修复:光影下描边"纯色、无星点、无脉动"(2026-12-06 实机反馈)

- **症状**:光影(Iris)下轮廓已出现,但呈<b>纯色</b>,没有星点、没有脉动。
- **根因(CPU 星空烘焙饱和)**:`Starfield.brightness` 用
  `BASE + 0.28 * Σ(16 层)` 并钳到 1.0 —— 16 层叠加后几乎所有像素都到顶:
  javac 沙盒实测 16×16 纹理 <b>90% 像素 = 最亮、avg 0.88</b> → 纹理近似常量
  → emissive 输出 `texel × 顶点色` = **纯调色板色**。GPU 路径不受影响(它是
  彩色 glyph 叠加,饱和后仍是彩色星点),所以只有光影下"变纯色"。
- **修复**:累加结果改为<b>阈值化星核</b> ——
  `star = clamp((sum - 1.15) / 0.38, 0, 1)`,`brightness = base + (1-base)*star`,
  底色 `BASE = 0.70`。实测星点密度 14~26%(原 90%),四帧布局互不相同(闪烁跳变)。
- **脉动补齐**:Path B 无法逐像素连续动画 → 新增<b>逐帧底色呼吸</b>
  `BREATHE = {1.00, 0.93, 0.86, 0.93}`(4 帧 = 1.6s 一次),帧切换时整体明暗起伏;
  仍是 4 张预烘纹理,零额外开销。另说明:`pulseEffect`(alpha 脉动)是独立配置,
  当前配置为 false。
- **示例包调参**:`outline_meta.json` 改为 4 个高对比色 + `period_ms` 20s→10s,
  让调色板流动肉眼可见(仍整除 24000 刻,Path A 日循环无缝)。
- 验证:javac 沙盒复算 `Starfield` 亮度统计(4 帧 base 0.70/0.65/0.60/0.65,
  brightPx 37/61/26/59);`compileJava` BUILD SUCCESSFUL;`verify` 0 错误。

### 新增:轮廓效果双路径转换器 —— 一份声明自动兼容光影/无光影(2026-12-06 二期)

- **需求(用户)**:做一份"内置转换器",资源包只提供一份效果,模组自动兼容光影与
  无光影的扁平物品、盔甲、展示框物品、三叉戟等实体。
- **落地 `outline/OutlineEffectConverter`**:效果声明的唯一真相源,产出两条路径的
  等价实现 ——
  - Path A(无光影):`uploadGpu(...)` 把 palette/参数写进内置 outline.fsh 的
    `EffectMode`/`EffectColor0..3`/`EffectParams`(mode=1 程序化星空);
  - Path B(光影/Iris):`starfieldActive`/`starfieldFrameFor` 决定是否烘
    `Starfield` 亮度图帧、由顶点色流动染色。
- **覆盖矩阵(Path B 收口点)**:扁平物品与世界 3D 走形状纹理路径;盔甲、鞘翅、
  三叉戟与投掷物、GeckoLib/AzureLib 装备、BEWLR 自绘武器、TaCZ 枪械**统一经
  `armorOutlineRenderType`** → 该函数现在询问转换器,新增内容类天然获得双路径支持。
- **顺带修复的真 bug**:`isAnimatedColor` 把"逐物品 cycle / RPG 虹灯"也算作动画,
  导致这些物品在光影下被烘成**星空纹理**(默认参数)→ 凭空长星星。转换器严格以
  `effect` 声明为准(`starfieldActive`),动画色语义(烘白+顶点色,缓存键恒定)
  保持不变。
- **一致性修正**:世界 3D fallback 的曝光压暗(`darkenByLuma`)在效果激活时跳过
  —— 否则调色板流动色会被按物品亮度压暗,星空整体发灰(与 CPU 烘焙
  `reduce = starfieldFrame < 0` 对齐)。
- 文档:包 SKILL.md / README 增加"双路径自动兼容"覆盖矩阵与约束(仅 effect 声明
  才长星;强制纯色物品两路径均无星;自定义 GLSL 只作用于 Path A,建议保留 effect
  声明供 Path B 转换)。示例包 `run/outlinepacks/` 副本同步。

### 修复:世界/手持/盔甲描边全部消失 —— mixin 包内放普通类(2026-12-06 实机四轮定位)

- **症状**:无光影下 GUI 描边正常,手持/世界/盔甲描边全部消失,且**无任何报错**。
- **根因**:上一轮把 `IrisShaderCompat`(普通类)放进了 mixin 包
  `com.enchantedoutlines.mod.mixin.iris`(由 `enchanted_outlines.iris.mixins.json`
  声明)→ Mixin 抛
  `IllegalClassLoadError: ... is in a defined mixin package ... cannot be referenced
  directly`。`needVanillaShaderFallback()` 一调用即抛异常,而世界/手持/盔甲描边
  入口全部 `catch (Throwable)` 兜底(设计正确:描边不得影响本体)→ **异常被静默吞掉,
  世界侧描边全灭**。GUI 因 `needVanillaShaderFallback` 在 `isInGuiRender()` 处提前
  return、完全没碰到该类而幸免 —— 与"仅 UI 有"的症状逐点吻合。
- **修复**:`IrisShaderCompat` 迁到 `com.enchantedoutlines.mod.compat`(普通类绝不
  放进 mixin 包;mixin 内 `markActive()` 公开),两个引用点同步更新。
- **诊断能力加固(本次教训:静默吞异常 = 无从定位)**:
  - 三个描边入口的 `catch (Throwable)` 增加**常驻节流 warn**
    `logOutlineFailure(path, item, t)`(5s/路径#物品)—— 用户报障附 latest.log 即可定位,
    不再需要一轮轮埋临时日志;
  - `verify.py` 的「mixin 包内有未注册类」由 warn **升级为 error**
    (普通类放 mixin 包必然 IllegalClassLoadError);`verify_selftest` 对应用例同步改为
    expect_error。
- **定位方法论留痕**:临时入口级诊断(`hand-color` / `armor-gate` / `armor-in` /
  `bewlr` / `*-exc`)按铁律 6 全部清理;过程中排除的假设:GUI/世界共用同一 shader 与
  uniform(`effect-uni` 证明 uniform 全就位)、手持未附魔(`ench=false` 属正常门禁)、
  armor 判定通过但渲染器提前返回(实为异常)。另:玩家实测时手持 `lime_wool`
  无附魔 → 手持"无描边"是预期行为,非 bug。
- 验证:`compileJava` BUILD SUCCESSFUL;`verify --no-compile` 0 错误(16 通过);
  `verify_selftest` 11/11 通过且未污染工作区。**需实机确认**:附魔物品手持/盔甲/
  展示框描边恢复,且呈 effect 星空。

### 新增:Iris 强制应用 mixin + 声明式效果系统("完美支持着色器"一期,2026-12-06)

- **背景(用户决策)**:制作轮廓资源包"太慢太费神"(手写 GLSL + 无缝推导 +
  双路径同步),且要求光影下也支持着色器效果。
- **Iris 强制应用(实验性)**:反编译走查 Iris 1.8.14(`MixinShaderInstance#
  iris$shouldSkipThis` —— 默认对非 Iris 程序恒 skip)与同行先例
  AvaritiaNeo(35 万下载,同款机制强制 `avaritia` 命名空间不跳过)→
  新增 `enchanted_outlines.iris.mixins.json`(plugin 条件应用:探测
  `mixins.iris.json` 资源,零类加载;config priority=2000 保证后于 Iris
  主 config 应用)+ `IrisShaderSkipMixin`(对 `enchanted_outlines` 命名空间
  shader 强制 `shouldSkipThis=false`;构造 TAIL 置位生效标志;name 判定
  try-catch,绝不影响第三方 shader)。联动:`needVanillaShaderFallback`
  在生效标志 + 新配置 `irisShaderCompat`(默认 true,保险丝)时不再切换
  emissive 通道 → 光影下描边尝试运行自定义 shader。**待实机判定**:
  若 Iris 对未知程序的世界绘制缺 gbuffer 语义(2026-12-05 曾实测消失),
  关掉配置即回退内置通道(降级安全)。
- **声明式效果系统(制作省神)**:outline_meta.json 新增 `effect` 声明
  (palette 循环 + star_density/star_size/twinkle_s),模组双路径自动实现,
  **包作者零 GLSL**:
  - 无光影:内置 outline.fsh 扩展 EffectMode/EffectColor0..3/EffectParams
    uniforms(mode=0 原路径逐位不变);effect 物品 mode=1 → palette 底色
    4 相循环 + 参数化星空(密度/尺寸/闪烁);
  - 光影:CPU 端 `Starfield` 亮度图帧烘焙参数化(密度/尺寸与 GPU 同源),
    顶点色 = palette 循环(fallbackCycle 机制并入 effect,旧键名兼容别名);
  - 接线:OutlineEffect(解析/钳制)、OutlinePackMeta.parseEffect、
    ColorResolver.packEffectColor、setOutlineAlphaBoost 公共入口统一喂
    uniform(每绘制 ~7 次 set,低成本);OutlineDef 增 color(i)/periodTicks()
    访问器;ShapeKey/星空帧缓存机制不变。
- **avaritia-cosmic-pack 改造为纯声明式**:删除包内 shaders/core/*
  (GLSL 覆盖),outline_meta.json 改用 effect 声明 —— 升级后包体积只含
  meta/png/README,效果由模组内置实现。
- **修复(实机反馈"非光影下轮廓丢失")**:effect uniforms 在 outline.json 里
  用了 `"type": "vec4"` —— vanilla `Uniform.getTypeFromString` 只认
  `int`/`float`/`matrix*`,vec4 解析为 -1 → 以 GL_INT 上传 vec4 location →
  INVALID_OPERATION → EffectColor*/EffectParams 恒 0 → mode=1(cosmic 包)下
  palette 全黑 → 星空描边画成黑色带 = 视觉"轮廓丢失"。修复:改用 vanilla
  惯例 `"type": "float", "count": 4`(同 ColorModulator/FogColor,上传走
  glUniform4f,与 GLSL vec4 声明匹配)。教训:shader json 的 uniform type
  不是 GLSL 类型名,fsh/json 交叉检查工具需补"type 字符串合法性"检查。
- 验证:`compileJava` BUILD SUCCESSFUL;效果 uniform 在旧覆盖包(未声明
  EffectMode)下 getUniform 返回 null → 静默跳过,向后兼容。**实机待验**:
  ① 光影下(Bliss)描边是否可见(mixin 生效性);② 无光影下 effect 包观感
  与 v2 一致性。

### 调参+新增:cosmic 包 v2 亮底星尘 + 光影星空帧纹理(2026-12-06 实机反馈三轮)

- **实机反馈**:无光影下"动态但不明显、总体太暗";光影下只有均匀色"看不到星星"。
- **fsh v2(无光影观感)**:底色由原版暗红紫改为 **4 相亮色循环**(#4F96C7 系,
  20s);星符命中率 10/101→10/33(≈30%)、半径 +40%、配色提亮、闪烁 50s→8.3s、
  漂移 1/3600→1/900(4×)。无缝约束重推:每日行数 = 16×scale = 8×mult+44 =
  新哈希周期 P(cosmic_sim.py 断言同步:哈希行零翻转 ✓、命中率 ✓、preview 重渲染)。
- **光影星空帧纹理(模组新能力,`outline/Starfield.java`)**:星空亮度图按帧
  预烘焙进形状纹理 RGB(底 0.72 灰 + 星符亮斑),emissive 输出 = 亮度图 × 顶点色
  (fallbackCycle 流动色)→ 光影下描边 = 流动色调 + 星星亮斑。帧语义 = 原版
  mcmeta 帧跳变风格:4 帧、帧 f 的 v 偏移恰为 f×(2×mult+11) 整数行(哈希周期
  的 1/4)→ 1.6s 循环无缝;CPU 算法与 fsh 逐条对应(哈希/符号 SDF/配色/深度)。
  接线:ShapeKey 加 starfieldFrame 维度(缓存键含帧,4 键/源轮换,不爆缓存);
  shapeTexture/shapeTextureFor/shapeTextureForLocation 加参;盔甲纯色分支、
  Geo 纯白分支、扁平、世界 3D 四路动画判定点传帧;alpha 管线(渐隐/硬切)复用
  不变;顶点色机制不变(零调用点改动)。曝光压暗对星空模式不参与(亮度观感由
  顶点色承担)。Checkstyle:layerContribution 53 行超限 → 拆 rotateFlip helper;
  suppressions 基线随行号漂移机械更新(1860→1866)。
- **fallbackCycle 色提亮 1.35×**(#6BCBFF 系):光影下 亮度图底 0.72 × 顶点色 ≈
  fsh 底色,两边观感同源。已知折衷:亮度图无色相,光影下星星 = 流动色的亮版
  (同色系星空),非原版粉白青多彩星(色相需逐帧彩色纹理,当前架构未做)。
- 验证:`compileJava` BUILD SUCCESSFUL;`verify --no-compile` 0 错误(16 通过);
  cosmic_sim 断言全过。实机观感待确认。

### 新增:无尽之剑 cosmic 轮廓资源包(测试资源,2026-12-06)

- **avaritia-cosmic-pack**(`test-resources/`):把无尽贪婪(AvaritiaNeo 1.3.1,
  1.21.1 NeoForge)「无尽之剑」的 cosmic 着色器(`cosmic.fsh`,反编译走查)复刻为
  轮廓 shader 覆盖包 —— 深暗红紫底色(20s 呼吸)+ 16 层漂移彩色星符。逐字保留
  原版层结构/tile 哈希/配色公式/深度权重;为轮廓管线改写四处(形状遮罩用内置
  alpha 链、星图坐标改物品贴图空间、符号改程序化 SDF、时间源改 GameTime)。
- **日循环无缝设计**:GameTime 每游戏日(24000 刻)归零,漂移速度取 1/3600 行/刻
  使每层日漂移恰为 4×scale = 2×mult+11 行(整数),tile 哈希行索引取模该值 →
  换日内容零重排(`tools_sim/cosmic_sim.py` numpy float32 移植断言:哈希行零翻转、
  符号命中率 ≈10/101、渲染预览 preview.png)。
- 随包附带 `SKILL.md`(轮廓资源包开发 skill 文档)。不携带 outline_meta.json
  (颜色全由 shader 决定,混色/曝光跟随用户配置)。已知限制同 vivid-shader-pack:
  Iris 下世界内描边回落内置通道,GUI 恒走本 shader;动画相位绑定世界日内时间。

### 新增:轮廓资源包一期 —— shader 覆盖 + 资源包算法开关(2026-11-08)

- **outline_meta.json 算法开关**：轮廓资源包可在 `assets/enchanted_outlines/outline_meta.json`
  声明 `itemPixelColorGlint` / `armorPixelColorGlint` / `outlineExposureReduce`，
  覆盖全局配置的同名开关（未声明的字段跟随配置）。新增 `outline/OutlinePackMeta`，
  由 `OutlineResources#apply` 在每次资源重载时刷新；解析失败回落配置。
  混色/曝光决策点（OutlineRenderer 6 处 + 形状纹理烘焙）改查 OutlinePackMeta。
- **shader 覆盖验证**：核心 shader 经 `RegisterShadersEvent` 的 ResourceProvider
  解析，资源包同路径覆盖 `assets/enchanted_outlines/shaders/core/outline.fsh`
  即可替换描边着色器（原版 core shader 覆盖语义，无需额外代码）。新增演示包
  `test-resources/vivid-shader-pack`（对角扫描线 + 描边提亮，保持完整 uniform 契约）。
- **轮廓包选择器（光影包式卡片界面，单选）**：`outlinepacks/` 文件夹（同 shaderpacks
  惯例，支持文件夹包与 zip 包）；配置界面「轮廓包」分类的「选择轮廓包…」按钮打开
  `OutlinePackSelectScreen` —— 卡片网格（3 列）：每张卡片显示包图标（pack.png，
  ImageIO 读取注册 DynamicTexture）+ 包名 + 描述（pack.mcmeta），配色与配置界面
  同源（深海暗色 + 琥珀金），选中卡片琥珀金描边 + 角标；**单选语义**（一次只启用
  一个，点击已选中卡片 = 停用）；像素级滚动 + 可拖动滚动条；拖放 zip/文件夹即复制
  添加；「打开轮廓包文件夹…」/ 取消 / 应用 / 完成。选中包经 `AddPackFindersEvent`
  注入为隐藏 vanilla 资源包 → JSON 定义 / outline_meta / shader 覆盖全部经完整
  资源栈生效；应用即触发资源重载（无变更不重载）。
  ### 调查:光影下描边颜色随环境变化(2026-12-05,定性为光影管线特性)

- 现象:开光影(Bliss 等)时,描边颜色随场景环境漂移(露天暗/洞穴亮、色调随环境偏移)。
- 排查(源码级):`allowUnknownShaders=true` 让 EO 自定义 core shader 在世界 pass
  绘制,但输出进入 Iris 的 gbuffer 而非主 framebuffer → 缺少 gbuffer 材质语义,
  composite 阶段丢弃 → **描边整体消失**(实测复现,已回退该配置)。
  光影下世界描边只能走被光影认识的程序通道:
  `rendertype_entity_translucent_emissive` → ShaderKey.ENTITIES_EYES_TRANS →
  ProgramId.SpiderEyes → Bliss `gbuffers_spidereyes`(all_vanilla_emissives.fsh,
  SPIDER_EYES 分支)。
- 根因(Bliss 源码):该分支的
  `autoBrightnessAdjust = mix(0.5, 100.0, exp(-10×exposure))` —— exposure 是
  光影的全屏自适应曝光(从 colortex4 读取),露天≈0.5、暗处最高 100 倍;叠加
  toLinear + composite 色调映射 → 描边颜色随环境曝光/色温漂移。**属光影管线
  对 emissive 元素的固有处理,非 EO 颜色数学问题**(GUI 渲染不经光影管线,
  颜色恒定佐证)。
- 处置:保持 fallback 通道(有描边优先);颜色漂移属光影特性,已在本 README
  已知限制说明。烘焙混色(见下条)已使漂移幅度显著减小。

### 新增:描边整体半透明 + 外缘渐隐(2026-12-05 用户决策)

- 需求演进:"轮廓半透明化"→ 首版外缘渐隐(100%→50%)实机不可感知 → 用户明确
  "内部 50% 透明度、外部 80% 透明度"。
- 实现:非硬切路径(手持/掉落物/世界半透明描边)的形状纹理 alpha = 原值 ×
  系数插值——内缘 ×`FEATHER_INNER_ALPHA=0.5`(50% 透明),随距离场线性降到
  外缘 ×`FEATHER_OUTER_ALPHA=0.2`(80% 透明);渐隐半径与色相混色共用同一
  距离场/影响半径(观感同步收敛)。
- 展示框(binaryAlpha 硬切)不渐隐——背景物体需要完全不透明的轮廓(语义不变)。
- 曲线(16px 精灵,半径 2px):50% → 57% → 65% → 72% → 80% 透明。
- 修复(同日):距离场原先只在色相混色(mix=true)时计算,导致混色关闭时渐隐分支
  (`distanceField != null` 判定)永不触发 —— "描边完全不透明"的根因。现改为
  非硬切路径(binaryAlpha=false)恒计算(展示框不需要),与 mix 解耦。

### 新增:混色强度由内到外递减(距离场,2026-12-05 用户决策)

- 需求:色相混合强度"由内到外递减",且内缘不到 100%(用户批注)。
- 实现:烘焙时对源贴图计算 **BFS 距离场**(每像素到最近不透明像素的曼哈顿距离),
  描边像素按距离线性衰减色相混合强度:内缘(dist=0)= **70%**(封顶常量
  `HUE_MIX_STRENGTH_MAX`,用户决策"不需要内部100%"),随距离线性衰减,
  影响半径 = 贴图最大边 ÷8(16px 精灵=2px),超出半径=纯描边色。
- 距离场在源贴图空间计算(BFS 一次 O(w×h),烘焙一次性成本,结果随 ShapeKey 缓存);
  亮度/饱和度仍恒 = 描边色(衰减只作用于色相)。BFS 用 java.util.ArrayDeque,
  无递归,像素级安全。

### 新增:色相混合(HSL)—— 亮度恒定的混色(2026-12-05 终版用户决策)

- 用户需求:"混色模式但完全不改变亮度和透明度"。旧 RGB 乘法混色被物品暗像素拖黑
  (暗金/棕),纯色又失去物品联动感。
- 方案:**HSL 色相混合**——描边的亮度(L)与饱和度(S)恒取纯描边色,色相(H)取自
  物品像素。观感 = 纯色的均匀亮度/透明度 + 色相随物品像素流动(剑刃青偏、剑柄棕偏,
  不再发黑)。灰色像素(饱和度<0.15)不掺入(保持描边色相,避免灰区噪声)。
- 实现:`mixHue`/`rgbToHsl`/`hslToRgb` 烘焙端纯函数;3D 光影路径恢复混色分支
  (mixWanted 判定)走色相混合纹理,石质盒模型与展示框仍恒纯色;扁平路径 mix 恢复
  同判定。曝光压暗(exposureReduce)对色相混合恒关(亮度已恒定,再压暗破坏语义)。
- ShapeKey(mix 维度)区分纯色/色相混合两种烘焙,缓存互不污染。

### 变更:光影下全部描边统一纯色(混色烘焙废弃,2026-12-05 终版用户决策)

- 用户实机对比:3D 物品(钻石块,烘白形状纹理+顶点色=纯描边色)观感好;扁平物品
  (钻石剑,混色烘焙=描边色×贴图像素色)被暗像素(剑柄棕/剑刃暗青)拖成暗金/棕。
- 终版语义:**光影下所有类型描边颜色 = 纯描边色**(过 outlineExposureReduce 压暗),
  物品贴图色不再参与。废弃本轮早前的"烘焙混色"中间方案(1.20.1 `65ba4e1`
  的移植到 1.21.1 随之回退)。
- 变更点:扁平光影路径 `mix` 恒 false(烘焙纯色+reduce);3D 光影路径移除混色分支,
  恒走 renderWorld3dShapeMasked(烘白+顶点色);ShapeKey.mix 维度保留向后兼容
  (不再有 true 调用)。铁律 3 语义未动(几何算法/形状来源不变,仅颜色来源统一)。
- `itemPixelColorGlint` 配置项现仅对"不开光影时的自定义 shader"无影响(恒纯色),
  光影下也无效果 —— 该配置实际已无生效路径,保留键位向后兼容(下版本评估移除)。

### 修复:光影下 3D 描边混色发暗(暗金/琥珀色)—— 移植 1.20.1 烘焙混色语义(2026-12-05)

- 现象:开光影 + 混色开启时,3D 物品描边呈"暗金/深琥珀"(`颜色 = 描边色 × 物品贴图`),
  比 1.20.1 版本线同期明显更暗。
- 根因:1.21.1 光影 fallback 的 3D 混色走 **emissive 采样 BLOCK_SHEET 原纹理**
  (`texel.rgb × vertexColor` = 物品色 × 描边色),金色描边被物品贴图整体染暗 ——
  1.20.1 线在 12-04(`65ba4e1`)已修过同一问题:混色的正确打开方式是**形状纹理
  烘焙**(mix=true → 形状纹理 rgb 烘为"描边色×贴图像素色",alpha 遮罩不变),
  不触发 emissive 采原纹理的染暗副作用;1.21.1 一直未同步。
- 修复:光影 + 混色开的 3D 路径改为逐 sprite 采样"烘焙混色形状纹理"
  (`shapeTextureFor(sprite, color, reduce, mix=true, binaryAlpha)`),顶点色白;
  展示框/石质/关混色/强制纯色/动画色物品(虹灯、资源包 cycle)仍走纯白形状纹理
  (renderWorld3dShapeMasked)—— 与 1.20.1 `65ba4e1` 语义逐条对齐。
- 曝光压暗语义(2026-12-05 用户决策):**混色模式完全不压暗**(3D 烘焙分支与
  扁平 mix 烘焙的 reduce 恒 false —— 纹理自带物品色调制,再叠 darken 会过暗);
  **纯色模式保持压暗**(renderWorld3dShapeMasked / shapeTextureForLocation /
  darkenByLuma 均不变,`outlineExposureReduce` 只对纯色生效)。
- 迁移说明:观感变化 = 光影下 3D 混色描边从"暗金/棕"变为"描边色 × 贴图像素色的
  烘焙混色"(更亮更纯,与 1.20.1 一致);如需旧观感关 `itemPixelColorGlint`。

### 修复:虹灯/动画色物品 3D 描边与物品贴图过度渗透发暗(2026-12-05)

- 现象:选中「RPG 虹灯效果」内置包后,3D 物品(方块/三叉戟等)描边颜色发暗浑浊,
  呈"物品颜色过度渗透"观感;盔甲在光影兼容模式同样受影响。
- 根因:虹灯/资源包 cycle 定义的色相逐帧变化,而 **3D 描边路径恒采样 BLOCK_SHEET
  (物品贴图)× 顶点色**,虹灯随机色相 × 物品暗色贴图 = 浑浊脏色 —— 与扁平路径
  "动画色不参与混色"的既定语义不一致(注释原话"动画色再乘物体色无意义",
  扁平早已排除,3D 漏对齐);虹灯从偶发手动开关变为常驻内置包后暴露。
- 修复:3D 描边(自定义 shader 路径新增 `handOutlinePureRenderType` 采 WHITE;
  光影 fallback 路径 `pureWhite` 判定加 animated)与盔甲 fallback 混色分支
  对动画色物品一律走纯色;新缓存已登记 invalidateCaches。
- 注:非动画物品的 3D 混色行为不变(itemPixelColorGlint 语义不受影响)。

- **RPG 虹灯升格为内置轮廓包（与内置程序化轮廓并列）**：配置项 `enableRPGRainbow`
  的动态彩虹算法升格为第二个内置包卡「RPG 虹灯效果」（程序生成彩虹环图标），
  选择器单选语义：内置程序化轮廓 / 内置 RPG 虹灯 / 外部包三选一，互斥。
  新增 `Config.rainbowModeActive()` 统一判定（ColorResolver + OutlineRenderer 接线）；
  旧配置（未选过任何条目）仍跟随 `enableRPGRainbow` 开关，向后兼容。
- **内置程序化轮廓算法抽离为"内置资源包"卡**：选择器首位固定"内置 · 程序化轮廓"卡
  （程序生成图标 + 翻译描述），选中 = 停用全部覆盖、描边回到 mod 内置
  outline shader —— 与 Iris 的内置项语义一致；UI 层完成"内置算法 = 内置资源包"
  的等价表达（本体仍是 mod 内置资源 + 资源栈覆盖,不重复打包资源）。
  新增 `outline/OutlinePackManager` 与 `Config.outlinePacks` 配置项；
  tools/verify.py 铁律 1 检查新增 UI 图标白名单（registerIcon，非遮罩语义，
  已过 verify_selftest）。
- 新增测试包 `tierline-pack` / `emerald-pulse-pack` / `neon-city-pack`（定义格式
  三分支：static / smoothstep 呼吸 + 厚度覆盖 / linear 快扫）。

---
## v0.3.0

### 修复:平台渲染期模型替换物品的手持描边错位(2026-11-08,issue #4)

- 现象:Vanilla Backport 等模组的矛(注册了"渲染期模型替换"的物品)手持描边
  形状/朝向/比例与本体完全错位,被误认为"高分辨率贴图物品描边缩放错误"。
- 根因:Blackgear Platform 在 `ItemRenderer.render` 的 `@ModifyVariable` 里对手持
  context 提交专用模型(如 `<material>_spear_in_hand`,32x32 贴图 + 专属 display
  变换),而 `ItemRenderer.getModel` 的 `@ModifyVariable` 只咨询 `renderThirdPerson`
  (矛恒 pass)→ 描边侧经 `getModel` 只拿到 GUI 平面模型(16x16),本体却渲染
  in_hand 模型 → 描边 = GUI 剪影套手持本体。
- 修复:新增 `outline/PlatformCompat`(反射零硬依赖,句柄静态缓存,平台缺席零成本),
  在三个描边入口(GUI / 掉落物与展示框 / 第一与第三人称手持)镜像本体 render 期的
  模型解析(同一注册表、同一 `renderFirstPerson`、同一 `ItemModelShaper`,幂等);
  平台全自定义渲染(`DynamicItemRenderer`)物品跳过平面描边(宁可无描边,不画错位)。
- 边界:注入点不变(issue #2 铁律);平台未注册的物品与未安装平台的用户行为零变化。

### 修复:开启 RPG 虹灯时扁平描边每帧重烘形状纹理(2026-11-08)

- 现象:开启 `enableRPGRainbow` 后,GUI/手持/掉落物中的附魔扁平物品每帧对整张
  精灵贴图逐像素重烘一次形状纹理并注册/驱逐 GPU 纹理(虹灯色含时间分量,每帧
  不同 → `ShapeKey` 的 color 维度每帧 miss),满背包附魔物品时开销显著。
- 修复:虹灯路径复用资源包 cycle 动画同款"白色烘焙 + 顶点色"策略 —— 形状纹理
  恒烘 rgb=白(缓存键恒定,命中现有 `ShapeKey`),当前虹灯色经顶点色传入
  (shader 输出 `vertexColor×白texel` 与烘焙色数学等价,alpha 遮罩不变,铁律 3
  语义不受影响)。虹灯开启时 `ColorResolver.resolve` 对全部描边物品恒返回虹灯色
  (优先级仅次禁用),故在 `renderFlatOutlineShape` 按配置全局判定。
- 附带语义:虹灯物品与动画定义物品一致,混色烘焙模式下视为纯色(混色烘焙同样
  会按帧爆纹理,动画色再乘物体色无意义)。

### 修复:光影下平面/十字模型物品描边变成实心方块(2026-11-08,实机反馈)

- 现象:开启光影(Iris)且「光影像素混色」关闭时,杜鹃花等平面/十字模型原版物品的
  描边在下部稀疏贴图区透出整块实心矩形("方形轮廓")。无光影下不可见(采样
  `BLOCK_SHEET`,自带物品 alpha 遮罩)。
- 根因(两层):① 这类模型全部由零厚度贴片构成,正反面法线相反、按位置聚合后为零
  → `prepareExpand` 不外扩 → 描边 quad 与本体 quad 完全同位;② 光影 fallback 的
  纯白分支绑定 1×1 不透明 `WHITE_TEXTURE`,形状只靠几何外扩 → 本体贴图透明处把
  实心矩形透出来。杜鹃花贴图上部 10/16 行致密叶团遮住描边,下部 6/16 行稀疏茎干区
  暴露,故表现为"下部方形"。
- 修复:fallback 纯白路径改为逐 sprite 绑定"烘白形状纹理(源贴图 alpha)+ 顶点色"
  (复用虹灯/资源包动画定义的既有机制),颜色经顶点色传入(`白texel × vertexColor`
  = 纯描边色);几何算法不变(仍是顶点法线外扩,铁律 3)—— 实心物品贴图 alpha 恒满
  → 输出与旧行为完全一致,仅消除"透明区被实心描边填满"的伪影,观感与无光影路径
  对齐。盾牌/三叉戟盒模型(stone 精灵)保持纯白纹理不变。
- 附带:两个"形状纹理不可用 → 回退纯白矩形"的静默分支补节流诊断日志
  (10s/原因#纹理,info 级),"方形"类报障可直接从 latest.log 定位纹理与原因。
- 已知残留:零厚度贴片模型在纯白路径下本无有效外扩环(几何退化,不外扩),本次只
  保证"不再画错";这类物品的描边宽度仍接近 0,与无光影路径同款限制。若需要给平面
  模型补外扩环,须专门设计面内偏移方案(不在本次范围)。


- 现象:Hazen'N Stuff 的 GeckoLib 武器(`hazennstuff:soul_reaper` / `skyscorcher`)放在
  展示框/基座上时,描边渲染成整块实心矩形(实机截图确认)。
- 根因(与同日"平面/十字模型方形"是**两条独立链路**):这些武器走 `BewlrCapture` 旁路
  捕获,捕获几何 `solid=0 / zeroThick=180`(全部零厚度贴片)。GeckoLib 零厚度 cube
  (某轴 size=0)的盒式 UV 在零宽面上必然退化(`u0==u1` 或 `v0==v1`);零厚度路径以
  捕获 UV 采样武器贴图 alpha 作遮罩,退化轴上的采样被拉成**均匀色带** → 整个 quad
  不透明 → 实心矩形。
- 修复(方案 A,铁律 6.9"宁可无描边,不画错位"):零厚度贴片路径与全平坦路径统一加
  `isDegenerateUv()` 守卫,UV 在任一轴跨度 < `UV_DEGENERATE_EPS`(1e-4)的 quad 不发射
  描边;武器有立体/正常 UV 的部分照常描边。
- 诊断:现有的 `mix 节流` / `flat 节流` 日志新增 `degUV=<n>`,可直接看出每个 BEWLR
  物品被跳过的退化贴片数量,便于后续定位同类模组。

### 修复:模组盔甲描边比原版厚(2026-11-01,实机反馈)

- 根因:GeckoLib/AzureLib 盔甲走顶点法线外扩,外扩量直接用了全量 offset
  (`thickness×THICKNESS_SCALE×ARMOR_INFLATE`);原版盔甲路径是"绕部件中心放大壳
  + 均匀自适应",有效外扩还要乘参考半对角线 `ARMOR_REF_DIAG`(0.468)—— 模组
  盔甲的视觉环宽因此是原版的约 2.14 倍。
- 修复:Geo 盔甲路径外扩量乘 `ARMOR_REF_DIAG` 对齐原版视觉;`ARMOR_REF_DIAG`
  改包内可见(Geo 子模块对齐用)。法线外扩恒定即为均匀外扩语义,不依赖
  `armorUniformExpand` 开关。

### 修复:长文本编辑屏(2026-11-01,实机反馈)

- 长文本配置(命名空间适配器等)二级编辑屏的 tooltip 原为单行居中绘制,过长时
  溢出面板被裁切;改为 font.split 按面板宽度分行,最多 6 行,超出省略号截断。
- 编辑框由单行 EditBox 升级为 MultiLineEditBox(自带纵向滚动条、无 maxLength
  截断),长配置可纵向滚动查看与编辑。

### 修复:ThreadLocal 标记异常滞留(2026-11-01)

- `GuiGraphicsMixin`/`ItemInHandRendererMixin` 的 IN_GUI_RENDER / 手持标记原由
  RETURN 注入恢复:目标方法体异常时 RETURN 不执行,标记永久滞留(开光影用户的世界
  描边整体失效)。改用 MixinExtras `@WrapOperation` 包住本体渲染调用,finally 恢复
  对异常路径全覆盖;HEAD 注入补空物品早退(避免空物品时标记无人恢复)。

### 质量:缓存登记与节流上限(2026-11-01)

- 三叉戟 mixin 的 cachedTridentRoot 改自校验(记录 EntityModelSet 归属,资源重载自动重烘);
- SodiumCompat.MODEL_SPRITES 接入 invalidateCaches 失效链;
- 两个节流日志表(纹理读取失败/捕获守卫)加 256 条容量兜底。

### 质量:注释残留与死代码清理(2026-11-01)

- OutlineRenderer:3 处孤儿 javadoc 删除(BEWLR_3D_SCALE "默认 0.3" 矛盾注释修正为
  0.1 并归位方法、鞘翅系数历史注释、序列图旧版双 javadoc);4 个死 import;
- armorRenderTypes 双生产方(WHITE key 共写)补审计注记;
- GeoOutline 死 import;配置界面 CategoryButton 死参数。

### 新增:关闭原版紫光保留描边(2026-11-01)

- 新配置 `disableVanillaGlint`(默认 false):开启后拦截 ItemRenderer 三个 foil
  buffer 静态中枢(getFoilBuffer/getFoilBufferDirect/getArmorFoilBuffer,覆盖物品/
  盾牌/三叉戟/BEWLR/投掷物/鞘翅)+ HumanoidArmorLayer.renderGlint HEAD 取消
  (盔甲紫光不经中枢)。新 mixin `ItemRendererFoilMixin`。只影响视觉,附魔逻辑不变。

### 新增:稀有度自动取色(2026-11-01)

- 新配置 `enchantRarityAutoColor`(默认 false)+ `rarityColors`(common,uncommon,
  rare,epic 四色,默认沿用原版稀有度名色)。取色链:逐物品 > 逐附魔 > 稀有度 > 默认;
  附魔稀有度按 definition().weight() 映射(<=1 史诗 / 2 稀有 / 3-4 非凡 / >=5 常见)。

### 新增:描边呼吸脉动(2026-11-01)

- 新配置 `pulseEffect`(默认 false)+ `pulseSpeed`(0.2-3.0)。走 OutlineAlphaBoost
  uniform 乘法调制(0.75..1.0 正弦);硬切不透明路径输出 alpha 恒 1,天然不呼吸。

### 新增:形状纹理缓存 LRU 上限(2026-11-01)

- 新配置 `shapeTextureCacheLimit`(32-2048,默认 256):shapeTextures 改 accessOrder
  LinkedHashMap,超限驱逐最久未用条目并 TextureManager.release 注销,防显存泄漏。

### 新增:配置界面重排 + 颜色选择器(2026-11-01)

- 4 分类 → 6 分类(通用/颜色与取色/逐物品规则/光影兼容/模组兼容/高级),实验性
  分类删除,RPG 虹灯转正;多附魔取色移入颜色分类;
- defaultColor 行新增色块入口 + ColorSwatchScreen 色板选择器(25 预设色网格 +
  hex 输入 + 预览三向同步);新增整数输入行类型。

### 工具:VERIFY 新增铁律 6.9 检查(2026-11-01)

- 新检查「描边厚度语义一致」:thickness 与裸数字字面量相乘即 error(厚度系数必须
  走具名常量/配置;历史事故:鞘翅独立系数 0.09)。verify_selftest 已加注入用例。
