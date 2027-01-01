# Enchanted Outlines Changelog

***

## v1.0.2

### 改进:配置界面整理——跨分类搜索、拨动开关、依赖项置灰与缺失项补齐(2027-01-02)

- **动机**:配置项已有 38 项、7 个分类,找单项要在分类间来回切换;布尔项原为
  「<开启>/<关闭>」循环按钮,开/关只有文字差异;选中分类底色与面板几乎同色;
  父开关关闭时子项仍可编辑,无法区分「当前生效」与「当前无效」。
- **改动**:
  - 顶部右侧搜索框(`EditBox`,Ctrl+F 聚焦,ESC 先清空再关界面,框内叉号清除):
    输入即跨分类实时筛选(匹配配置键 / 中文名 / 英文名 / tooltip 说明文字;分类名
    本身命中时整类展示),命中按所属分类插入分类标题行;无结果显示「未找到匹配的
    设置项」;清空或点击任一分类退出搜索回到分类浏览;行装配抽到 `rebuildRows`
    (分类切换与搜索筛选共用,移除旧行控件前先解除聚焦,避免按键送往旧控件);
  - 新增 `ThemedToggle`(布尔配置拨动开关):开启 = 琥珀金边框/文字/轨道 + 滑块靠右,
    关闭 = 暗灰边框/文字/轨道 + 滑块靠左,禁用态整体降灰;替换全部布尔行的
    `ThemedCycleButton`(仅「多附魔取色」枚举行保留循环按钮);
  - 分类侧栏选中态三重区分:提亮底色(`0xFF1F2735`)+ 琥珀金竖条 + 整体描边,
    选中文字琥珀金;搜索模式下侧栏不显示选中态(点击任一分类 = 退出搜索并切换);
  - 内容区新增标题行:当前分类名 + 项数(搜索模式为「搜索 “词”：N 项匹配」+ 分隔线),
    行起始偏移常量 `CONTENT_HEADER`(滚动可视高度 / 滚动条上限同步);
  - 行依赖置灰(`ROW_DEPS`):`pulseSpeed` ← `pulseEffect`、`rarityColors` ←
    `enchantRarityAutoColor`、`taczFirstPersonThicknessScale` ← `taczCompat`、
    `outlineOpacity` ← `Config.translucentModeActive()`;未满足时控件禁用、标签降灰、
    tooltip 追加 `config.dep.<key>` 说明,父开关切换后下一帧自动生效(无需重建行);
  - 补齐界面缺失项 `armorUniformExpand`(置于「通用 → 厚度」,复用已有 zh/en 文案,
    默认值不变);
  - 语言键新增:search.label / search.hint / search.results / search.empty /
    content.count / dep.\*(4 条),zh\_cn 与 en\_us 同步。
- **验证**:`gradlew.bat compileJava` BUILD SUCCESSFUL;`python tools/verify.py --no-compile`
  0 错误(Checkstyle 0 违规;38 个配置行语言键齐备,两语言各 137 项一致)。
  **需实机确认**:打开配置界面核对——搜索“光影/厚度/outline”结果与分类标题、无结果
  提示、清除叉号、ESC 先清空、Ctrl+F;布尔开关开/关观感;侧栏选中态;依赖置灰
  (关闭呼吸脉动后脉动速度变灰;选择内置半透明轮廓后不透明度滑条恢复可拖);
  「通用 → 厚度」新行位置;小窗口缩放(GUI Scale)下搜索框与标题/副标题不重叠。

### 修复:3D 描边壳把背面/内部面也画出来(2027-01-02 反馈,面剔除)

- **现象**:半透明轮廓包下,3D 物品(背包方块/手持方块)、盔甲(世界与 GUI 预览)等描边像
  「物体外一层半透明保护层」并透出内部结构 —— 正/背/内部面全部叠加。
- **根因**:所有描边 RenderType 均为 `NO_CULL`(扁平形状纹理需要双面),各 3D 壳发射器
  (`renderVertexNormalExpand` / `renderPartInflated` 逐 cube 放大壳 / Geo / Lionfish 逐 cube /
  BEWLR 捕获 v2 / TaCZ 逐 cube)把 6 个面全发射;仅世界穿戴盔甲有 `BackFaceCullConsumer`
  (2027-01-02 倒置壳,只留**背向**相机面,方向与「只渲染可见面」相反),GUI 盔甲预览直接跳过过滤。
- **改动(用户决策:统一只留朝向相机的面,所有轮廓包生效)**:
  - 唯一判据 `OutlineRenderer.isFacingCamera(n, c, gui)`:世界相机空间 `dot(n,c) < 0`;
    GUI 正交空间 `n.z > 0`(GameRenderer GUI ortho `setOrtho(0,w,h,0,1000,far)` +
    modelview `10000-far` → pose z 越大越靠近观察者;库存方块 display `Rx(30)·Ry(225)`
    验算 UP/NORTH/EAST = n.z>0);
  - `BackFaceCullConsumer` → `FrontFaceCullConsumer`(包私有,语义翻转为只留朝相机面,
    新增 `gui` 旗标;盔甲两遍法 recorder 只记录通过的朝相机面顶点);盔甲世界与 GUI 预览、
    `renderEntityModelOutline`(鞘翅/投掷物/三叉戟/BEWLR Mojang Model)统一包裹;
  - `renderVertexNormalExpand`(3D 物品世界/GUI/fallback)、`GeoOutline.writeGeoVertices`、
    `LionfishOutline.renderLionfishCube`、`BewlrCapture` v2 立体段、`TaczGunOutline.emitCubeOutline`
    按 quad/面判定,背向与朝内面不发射;法线统一经法线矩阵(`Pose.transformNormal`)变换;
    Geo/Lionfish/BEWLR 用「几何法线 × 角点法线和」定向外法线;
  - 工具:`check_outline_algorithm.py` 新增 `face-cull-rule` / `face-cull-use` 源码不变量
    (+ 匹配器自检注入 `nz > 0f` → `nz < 0f`);`config/checkstyle/suppressions.xml` 同步存量
    MethodLength 行号(BewlrCapture 1110/1186、GeoOutline 586/975、LionfishOutline 309);
  - 限制:回退路径 `LionfishOutline.renderInflated` 与 `BewlrCapture` v1 不剔除;
    扁平形状纹理 4 对角拷贝 / BEWLR 平坦捕获 v2.1 / 展示框薄片不剔除;几何/alpha/颜色/厚度/
    深度后推/两遍法公式零改动。
- **验证**:`gradlew.bat compileJava` BUILD SUCCESSFUL;`python tools/verify.py` 0 错误;
  `python tools/verify_selftest.py` 11/11 通过且还原 0 错误;`python tools/check_outline_algorithm.py`
  PASS(含 2 条新不变量,ok 66)。
  **需实机确认**:半透明轮廓包下背包方块 / 背包小人盔甲 / 预览屏盔甲架 / 背包小人手持 3D 物品
  只出现朝相机壳面环、无背面与内部叠加;实心模式观感不变;3D Armor 侧面被覆盖与网格细边
  两项回归不复发;有/无光影各扫一遍。

### 新增:内置轮廓包「半透明轮廓」——半透明渐隐风格改为可选包,默认恢复实心描边(2027-01-02)

- **现象/动机**:1.0.x 起描边默认整体半透明(剪影外沿 50% → 向物品内侧 20% 渐隐,`outlineOpacity`
  默认 50),1.0.1 修复渐隐后实机观感变成「物体外一层半透明保护层」;与 0.3.0 的实心描边是两种
  不同风格,玩家需要自由切换(用户决策)。
- **改动(半透明升格为内置轮廓包)**:
  - 新增内置轮廓包条目 `_builtin_translucent`(显示名「内置 · 半透明轮廓」,轮廓包界面第三张
    内置卡;内置展柜改单行三列紧凑竖排,卡片宽 < 96 时隐藏 mini 预览按钮防压住图标,
    极小窗口外区高度 <= 0 时跳过外部区绘制/scissor);
  - `Config.translucentModeActive()` 单点判定:仅选中 `_builtin_translucent` 时形状纹理走
    半透明渐隐烘焙(`opacityQuantized()` = 1..10,消费 `outlineOpacity`;默认 50 → 外沿 0.5 /
    内侧 0.2 = 1.0.1 逐值一致);其它任何条目(内置程序化 / RPG 虹灯 / 外部轮廓包 / 旧配置空值)
    为实心 —— 形状纹理 alpha = 贴图原值(不乘系数不渐隐,`opacityQuantized()` 返回 0 哨兵,
    `shapeTexture` 同时跳过渐隐距离场 BFS);`bakeShapeTexture` 渐隐分支加
    `spec.opacityInner() > 0f` 双保险(不改渐隐公式行);
  - 预览屏 `Kind.TRANSLUCENT` + `OutlineRenderer.markPreviewTranslucent`(ThreadLocal,
    `clearPreview()` 统一清理):预览三张内置卡观感与卡片一致,与当前选中状态无关;
  - 语言键:新增 `builtinTranslucent.name/desc`;`outlineOpacity` tooltip 改写为「仅选中内置
    『半透明轮廓』时生效」并修正旧文案「外缘约 40%」为外沿 50% / 内侧 20%;`outlinePacks.tooltip`
    补 `_builtin_translucent`;`preview.hint` 注明不透明度滑条仅半透明包生效;三张内置卡描述
    精简至 2 行内;
  - 附修:`OutlinePackSelectScreen` 图标读入 `ImageIO.getRGB`(ARGB)→ `NativeImage.setPixelRGBA`
    (ABGR) 漏转换导致红蓝互换(与 AGENTS.md 3.5 事故 B 同源),内置/外部包图标统一经
    `argbToAbgr` 转换(现有两张 1080 图标为浅紫粉系,视觉差异小);
  - 新增内置卡图标 `builtin_translucent.png`(128×128 RGBA;导出脚本改为只导出这一张,
    不覆盖两张 1080 美术图);
  - `tools/check_outline_algorithm.py`:新增 `--solid` 实心模拟(0 哨兵)、`opacity-solid` 源码
    不变量(含匹配器自检注入)与实心模式文案;`AGENTS.md` 3.5、`README.md`、
    `docs/platform_body_zh.md` 同步,`docs/platform_body_en.md` 重生成。
- **验证**:`gradlew.bat compileJava` BUILD SUCCESSFUL;`python tools/verify.py` 0 错误;
  `python tools/check_outline_algorithm.py` PASS;`python tools/platform_body.py --check -o
  docs/platform_body_en.md` exit 0。
  **需实机确认**:默认实心描边;选「半透明轮廓」恢复半透明渐隐(GUI 扁平可见;盔甲/鞘翅/投掷物/
  Geo/BEWLR/手持 3D 的 boost=2.0 路径 1.0.1 本就抬成实心,非回归);预览屏三张卡观感一致;
  轮廓包界面常规/窄窗布局;图标颜色。

### 修复:盔甲描边贴脸看有方形小格子(2027-01-02 反馈,两遍法)

- **现象**:靠近穿戴 3D Armor 的盔甲观察时,轮廓区域内出现规则网格/方形小格子(薄板边缘细线)。
- **根因**:3D Armor CEM 模型 97% 是零厚度薄板(头盔 62 盒里 60 块),拼接成盔甲表面;
  逐薄板外扩壳的轮廓边落在本体表面上若干像素之前,本体后画时因为"壳更近"盖不住 → 每块
  薄板都多一圈细边。只要轮廓仍写深度,任何深度比较都只能看到"更近的壳"而无法知道它
  在整体 2D 剪影内部。
- **新算法(两遍法,仅穿戴盔甲世界路径)**:
  - 第一遍(HEAD,本体前):`COLOR_WRITE` 只写颜色不写深度 → 本体后画时无论壳多近都
    直接覆盖它(无深度记录) → 内部所有薄板缝自然消失,只剩整体 2D 剪影环;同时用
    `ArmorSealRecorder` 记录已通过的背面壳顶点。
  - 第二遍(新 `HumanoidArmorLayerMixin` `renderArmorPiece` RETURN):把记录顶点回放到
    `DEPTH_WRITE` 只写深度 RenderType → 仅给仍可见的外轮廓环补深度,水面/云层/光影合成
    遮挡行为与旧版一致。无额外模型遍历/剔除开销。
  - 兼容:自定义 shader 路径新增只写颜色/只写深度 RT 缓存;光影 fallback 路径第一遍
    `COLOR_WRITE` + 第二遍用原版 cutout 实体程序(alpha 丢弃避免透明区域写脏深度);
    旧轮廓包 shader 无 OutlineDepthWrite(无 alpha 丢弃)时退回单遍 COLOR\_WRITE。
  - 校验:新缓存已登记 `invalidateCaches`;mixin 入口 `cancelArmorSeal()` 清理异常
    中途退出残留。
- **修复:两遍法回归(远处整盔甲冒方格,同日反馈)** —— 盔甲本体顶点在实体共享缓冲里是
  延迟 flush 的(非固定 RenderType 共用一个 builder,`endLastBatch()` 前未上屏):
  原版第二遍在 RETURN 直接写深度,既没先用 `endLastBatch()` 把本体 flush 上屏,
  又因深度 RT 未登记世界后推而与共面零厚度薄板本体 z-fighting → 远处整片盔甲冒方格。
  修正:RETURN 先调 `BufferSource.endLastBatch()` 让本体上屏,再恢复第一遍壳位移抬高的
  视线后推量(`armorSealDepthPush`)重放深度 RT(深度 RT 登记入 `worldDepthWriteTypes`,
  经 DepthPushConsumer 推到本体后方);非 `BufferSource` 包装缓冲时放弃补写。
- **验证**:`gradlew.bat compileJava` BUILD SUCCESSFUL;`python tools/verify.py` 0 错误。
  **需实机确认**:贴脸看 3D Armor 盔甲无网格细边;远处整盔甲无方格;背后是天空/水面时轮廓不被盖掉。

### 修复:3D Armor 盔甲侧面被描边覆盖(2027-01-02 反馈,背面轮廓壳算法)

- **现象**:装 3D Armor + EMF CEM 后,玩家盔甲侧面整片只剩描边色,看不到盔甲本体颜色。
- **根因**:旧算法依赖「深度后推」隐藏壳的朝相机面 —— 旧实现把放大壳正/背两面全发射,
  先画后靠本体后画的深度覆盖壳中心;后推量 `raiseWorldDepthPushForShell` 按 pose 矩阵 +
  立方体几何估算,遇到 EMF CEM 自定义 Cube(`EMFCube` 内部缩放/多小 cube)或贴脸视角会
  低估 → 壳的朝相机面比本体更近 → 整片盖住盔甲。
- **新算法(inverted hull / 背面轮廓壳)**:`OutlineRenderer.BackFaceCullConsumer` 在盔甲
  世界描边顶点进入缓冲前缓冲每个 quad,按「面法线 · 面位置」判定(顶点与法线均为相机
  空间,相机在原点):朝向相机的壳面直接丢弃,只写背向相机的壳面。背向面外扩只会更远,
  本体后画必能覆盖,不再依赖后推量精确估算;剪影外沿仍由背面壳外扩边形成等宽描边环,
  缓存/纹理/颜色/厚度公式零改动。GUI 预览(`isInGuiRender`)不过滤(顶点非相机空间,且
  GUI 不写深度本就由本体覆盖)。
- **验证**:`gradlew.bat compileJava` BUILD SUCCESSFUL;`python tools/verify.py` 0 错误
  (Checkstyle 0 违规 + 铁律扫描通过);`tools/check_outline_algorithm.py` PASS。
  **需实机确认**:夜间/LOD 下看 3D Armor 侧面能看到盔甲纹理,同时剪影外沿描边环仍完整。

### 新增:光影下描边「发光强度」滑条 `outlineGlowStrength`(2027-01-01)

- **动机**:开启光影后描边过曝刺眼 —— emissive 通道 (`entity_translucent_emissive`) 被 Iris
  映射到光影包的发光程序,由光影包按像素亮度叠加泛光/曝光;此前只有按物品亮度自动压暗的
  开关 `outlineExposureReduce`,没有手动可调的亮度旋钮。
- **改动**:新增配置 `outlineGlowStrength` (double,0.1\~1.0,默认 1.0;配置界面「光影兼容」页滑条,
  步进 0.05) + `OutlineRenderer.glowTinted(argb)`:仅光影兼容的<b>世界自发光通道</b>
  (`needVanillaShaderFallback()` 且 `irisEmissiveFallback` 开启,非 GUI)把描边顶点色 RGB
  乘以该系数 (alpha 不变 → 色相、透明度不变)。只在各条 fallback 路径的顶点色注入
  (扁平形状/手持 3D/盔甲/鞘翅投掷物/Geo/Lionfish 逐 cube/BEWLR 捕获/TACZ), <b>不烘进形状纹理</b> → ShapeKey 与发光强度无关,拖动即时生效、不重烘纹理。
- **验证**:`gradlew.bat compileJava` BUILD SUCCESSFUL;`python tools/verify.py` 0 错误
  (编译 + Checkstyle + 铁律扫描 + zh/en 语言键 37 行齐备);`check_outline_algorithm.py` PASS。
  **需实机确认**:开光影把滑条拖到 0.5 左右描边泛光变弱、色相不变;GUI 与无光影描边不受影响。

### 优化:RPG 虹灯 —— OKLCh 极光色环 + 沿长度空间彩虹 + 流动(2027-01-01 起,2027-01-02 反馈修订)

- **反馈与动机**:① 旧 HSB 全饱和彩虹黄/绿/青过曝、蓝偏暗(sRGB luma 跨度 0.856);
  ② 第一版极光色环(L 0.63\~0.78 + 10% 亮度呼吸)实机后「轮廓有时突然亮一下」;
  ③ 想要「同一件武器上同时看到多种颜色」—— 像彩虹那样沿武器长度变化。
- **最终实现**:
  - **色环**(`ColorResolver.RAINBOW_RING`,与 `outline.fsh` 同表逐值一致):10 个 OKLCh 关键点
    品红→橙→金→黄绿(快掠, 占 4% 圈长)→薄荷→青→天蓝→靛蓝→紫→品红;关键点彩度按
    「该色相在 sRGB 色域内可用最大彩度」取比例(离线固化);**L 拉平到 0.685\~0.72**、
    **去掉亮度呼吸**(修 ②),整圈 sRGB luma 跨度 0.856 → 0.087;
    关键点间线性插值 (hue, L, C) → OKLCh→sRGB,越色域按 0.90 降彩度重试(不硬钳通道);
  - **空间彩虹渐变(③)**:`spatial = (u + 1 - v) / 2`(剑/工具贴图 = 剑柄→剑尖),沿长度铺满
    1 圈色环;`hue = 相位 + spatial * RAINBOW_SPREAD(1.0)`;
    - 无光影(GPU):`outline.fsh` 新增 **EffectMode=2**,`RainbowParams`(x=相位, y=圈数)
      由 `OutlineRenderer.setEffectUniforms` 喂入;`outline.json` 补声明;
    - 光影 fallback(只能用顶点色):`OutlineBufferSource.getBuffer` 套
      `RainbowGradientConsumer` —— 重写 8 参 `addVertex` 按 uv 同公式改写顶点色
      (原版 `ModelPart.Cube.compile` 与 TaCZ `BedrockCubeBox.compile` 都走该重载 →
      盔甲/鞘翅/投掷物/Geo/Lionfish/TACZ/BEWLR 全覆盖);链式写入路径拿不到 uv 不改;
    - CPU 侧新增 `rainbowPhaseAt` / `rainbowSpatialOffset` / `rainbowColorAtPhase` /
      `rainbowColorAtUv` + 512 项 `RAINBOW_LUT`(逐顶点查表,不重算 OKLCh);
      `rainbowColorAt` 保留为单色回退(旧覆盖包/不支持 effect 时同源)。
  - **流动/错落**:相位 = 时间相位 × 物品速度(0.88~1.12) + 物品相位,叠 `0.02*sin(4pi*u)`
    缓动(单调不倒流);同屏物品既不同色也不同速。
- **不变**:`RAINBOW_PERIOD_MS`=5000、`rainbowColorAt(itemId[, timeMs])` 签名、`itemPhase`
  结果不变;无新增配置项;`hsbToRgb` 删除(无引用)。
- **验证**:`gradlew.bat compileJava` BUILD SUCCESSFUL;`tools/verify.py --no-compile` 0 错误;
  离线采样(独立 Java/Python 复刻)luma 跨度 0.087、无越色域/NaN、相邻步无跳变;
  TaCZ jar 反编译确认 `BedrockCubeBox.compile` 走 8 参 `addVertex`。
  **需实机确认**:① 武器描边沿长度同时多色并缓慢流动;② 不再有整条描边突然变亮;
  ③ 光影下同样渐变;④ 预览屏(无 EffectMode 的 previewShader)靠顶点色也应显示渐变。

### 修复:3D Armor 盔甲描边在玩家转动时冒到装备本体之上(2027-01-01 反馈)

- **现象**:装 3D Armor 后,装备表层描边随玩家/视角转动时有出现,盖在装备本体之上
  (按设计描边壳应先画、本体后画盖住中心,只露出外扩环)。
- **根因**:深度后推量 (`raiseWorldDepthPush`) 用的是**局部模型空间**的外扩位移,
  但 3D Armor 经 EMF CEM 的部件带 `scale` (1.3\~1.4,嵌套子模型还会相乘) → 外扩壳
  世界位移被放大 30%+;且径向后推 `p×(1+push/|p|)` 的 z 深度增益只有
  `push×cosθ = push×|z|/|p|`,屏幕边缘/斜视角 cosθ 变小。两者叠加时部分角点的外扩壳
  深度比本体更近 → 本体 LEQUAL 深度测试失败 → 描边留在本体之上;转动时角度变化 → 时隐时现。
- **修复**:新增 `raiseWorldDepthPushForShell`(inflateCube / inflateCustomCube 共用):
  逐角点用当前 pose 矩阵变换本体/壳角点,取 `(Δz + margin) / cosθ` 最大值
  (cosθ 夹紧 ≥0.15),把外扩壳推到本体后方;`margin=0.01`。
- **同步**:`AGENTS.md` 6.12 push 规则改为必须用 `raiseWorldDepthPushForShell`。
- **验证**:`compileJava` BUILD SUCCESSFUL;`verify.py --no-compile` 0 错误;
  `check_outline_algorithm.py` PASS。**需实机确认**:3D Armor 下转动玩家/视角时描边不再
  盖到装备本体上,外扩环仍正常可见。

### 修复:描边半透明渐隐未生效 —— 独立「轮廓边缘向内」距离场(2027-01-01)

- **现象**:`outlineOpacity` 滑条只有整体乘系数效果(默认 50 → 所有描边像素统一半透明),
  没有设计的「轮廓边缘 滑条% → 向物品内部 滑条%×0.4」渐变层次。
- **根因**:`computeEdgeField` 以全部 a>0 像像素播种 dist=0,而渐隐分支只对 a>0 像素生效
  → `fade` 恒为 0,`k` 恒等于 `opacityInner`(不透明度渐变退化为统一乘法)。
- **修复**:新增 `computeInteriorEdgeField`(种子 = 形状轮廓边缘像素:不透明且 4 邻接透明/
  贴图边界,仅在不透明像素内向内 BFS)专供 alpha 渐隐;`computeEdgeField` 保留给混色
  (色相强度/最近轮廓像素)不动 → **不改变已验证的 t2 混色/精细度口径**;
  `ShapeTexSpec` 同时携带 `distanceField`(混色)与 `fadeField`(渐隐)。
- **同步**:`tools/check_outline_algorithm.py`(复刻 `compute_interior_edge_field`、
  `_alpha_check` 改用 fade 场、新增 `fade-edge-seed` 不变量与 alpha-fade 正则)、`AGENTS.md` 3.5。
- **验证**:`compileJava` BUILD SUCCESSFUL;`check_outline_algorithm.py` PASS;`verify.py` 0 错误。
  **需实机确认**:默认 `outlineOpacity=50` 时轮廓边缘→内部半透明渐变可见;若主目录配置为 100 则为 100%→40%。

### 修复:开光影时描边缺「方形纹理」且不亮眼——retrace 定位为 fallback shader 被换(2027-01-01)

- **现象**:开 Iris 光影时,手持/世界描边比 0.3.0 缺细节:轮廓上逐 texel 的贴图明暗
  「方形纹理」没了,且不再亮眼(夜间发暗、无泛光);关光影正常。
- **retrace 定位(从 0.3.0 建分支重走 `ff00cb2 → 014e2fa → 6db0fec`)**:
  - ① 基线 0.3.0 正常;② `014e2fa` 出现「透明度丢失 + 精细度丢失」;③ `6db0fec` 出现
    「发光度丢失,但透明度回归、精细度部分回归」;
  - 拆分实验:step2 仅把 fallback shader 改回 `entity_translucent_emissive` → **完全修复**;
    step2 仅关闭 4× 近邻超采样 → 精细度回归失败(轮廓更像模型);step2 仅把混色改回
    0.3.0 RGB 乘法 → 不可用(发光、精细度丢失)。
  - 结论:根因是 `6db0fec`(2026-12-18)把 fallback shader 从 `entity_translucent_emissive`
    换成 `entity_translucent` → 描边被光影包按世界光照/法线打光(夜间发暗、无泛光);
    `014e2fa` 的 HSL 混色与 `6db0fec` 的 4× 超采样是 1.0.0 精细度的正确组成,**保留**。
- **修复**:两个世界 fallback RenderType 工厂默认使用 `entity_translucent_emissive`,新增配置
  `irisEmissiveFallback`(默认 true = 0.3.0 亮眼/泛光;若第一/第三人称手持描边时隐时现闪烁
  则设 false 切回 `entity_translucent`);两套 RT 分表缓存(`worldEmissiveGlowRenderTypes`,
  已登记 `invalidateCaches`);`Config` 注释、配置界面「光影兼容」开关、zh/en 语言键、`AGENTS.md` 6.12 同步。
- **验证**:`compileJava` BUILD SUCCESSFUL;`verify.py --no-compile` 0 错误;retrace 分支实测
  `retrace/t2-step2-emissive` 在 Complementary+Euphoria 下修复完成。

### 修复:背包角色小人预览盔甲变实心色块(2027-01-01 反馈)

- **现象**:背包界面角色小人预览里,附魔盔甲整块变成实心描边色(图 1)。
- **根因**:`isInGuiRender()` 只在 `GuiGraphics.renderItem` 置位, GUI 实体预览
  (`InventoryScreen.renderEntityInInventory`)不经 renderItem → `armorOutlineRenderType`
  判定为世界描边写深度(`COLOR_DEPTH_WRITE` + `DepthPushConsumer`,而 GUI 坐标量级下
  `push/|p|`≈0)→ 外扩壳写入比本体更近的深度挡住盔甲本体。
- **修复**:GUI 标记改为嵌套计数(`GUI_RENDER_DEPTH`),`EnchantedOutlinesClient` 监听
  `ScreenEvent.Render.Pre/Post`(Pre 带 receiveCanceled=true 与 Post 配对)把整个 Screen
  渲染窗口(含容器屏/GUI 层)标为 GUI → 小人预览走 `armorGuiRenderTypes`(COLOR\_WRITE);
  `renderHandOutline` 的 3D 手持分支按 `isInGuiRender()` 选 GUI/世界版 RT。
- **需实机确认**:背包小人盔甲预览恢复正常、手持 3D 附魔物品预览不写脏 GUI 深度。

### 兼容:3D Armor(EMF CEM 多小 cube 盔甲模型)描边锯齿毛刺(2027-01-01 反馈)

- **现象**:与 3D Armor(armor\_3d + EMF CEM)一起使用时,盔甲肩甲/边缘描边出现锯齿流苏状「毛刺」。
- **根因**:原版 `renderPartInflated` 逐 cube 绕自身中心按比例放大壳,`uniform=true` 时
  `perCubeScale = 1+(scale-1)×ARMOR_REF_DIAG/diag`（按对角位移为常数分配）。3D Armor 的 CEM 模型是大量
  非立方体薄板/细条 cube：长轴位移远大于薄轴,相邻不同形状 cube 外壳错位 → 毛刺。
- **修复**:`renderPartInflated` 对自定义 Cube 子类（如 EMF `EMFCube`,非 `ModelPart.Cube` 本体）在 `uniform`
  时改走 `inflateCustomCube`：逐面恒定 δ 外扩（`sx = 1 + 2δ/extent`, `δ = (scale-1)×refDiag/(2√3)`,立方体时与原版
  面外扩量逐值一致）;无 EMF 硬依赖（仅 `getClass()` 判定）,原版/现有模组盔甲 `ModelPart.Cube` 路径逐值不变;
  零厚度轴不放大。
- **验证**:`compileJava` BUILD SUCCESSFUL;`verify.py --no-compile` 0 错误;`check_outline_algorithm.py` PASS。
  **需实机确认**:装 EMF+ETF+3D Armor 后肩甲毛刺是否消失、原版盔甲回归。

### 修复:轮廓包界面图标只显示贴图一部分 / zip 图标与描述未读 / 非 ASCII 包名图标失败(2027-01-01 反馈)

- **现象**:
  1. 轮廓包选择界面里,内置卡图标(实际 1080×1080)与外部包 `pack.png`(如 64×64)
     只显示左上角一块,看不到完整图标;
  2. zip 轮廓包不显示图标(画占位块)、描述为空;包名含中文/大写/空格的包不显示图标。
- **根因**:
  1. `OutlinePackSelectScreen` 使用 9 参
     `GuiGraphics.blit(icon, x, y, 0, 0, w, h, texW, texH)`:该重载把 `w/h` 同时当作屏幕尺寸与
     纹理取样区域,传入显示尺寸(64/36)而贴图更大时 UV 只覆盖左上角一小片;内置卡还把
     纹理尺寸硬编码为 `128×128`(实际资源为 1080×1080 / 1071×1080);
  2. `rebuildCards` 对 zip 包把图标路径置 null 不读压缩包内 `pack.png`,且仍以
     `root.resolve("pack.mcmeta")` 读描述(zip 路径拼子路径必然不存在);
  3. 图标纹理 id 直接拼包名 `outlinepack_icon/<包名>`,`ResourceLocation` 路径仅允许
     `[a-z0-9/._-]`,中文/大写/空格会抛 `ResourceLocationException`(仅 warn,无图标)。
- **修复**:
  - 新增 `blitFullIcon` 走 11 参 blit(`width/height` = 屏幕方框,
    `uWidth/vHeight` = 整张纹理尺寸)把整图缩放到图标方框;内置卡纹理尺寸改从 `iconSizes`
    读取,程序绘制兜底路径同步登记 128×128;
  - `registerIcon` 对 zip 包经 `ZipFile` 读压缩包内 `pack.png`(文件夹包仍读包根文件);
  - `OutlinePackManager` 新增 `readDescription(packRoot, zip)` 重载:zip 包经 `ZipFile`
    读压缩包内 `pack.mcmeta`,JSON 解析抽为共用 `parseDescription`(文件夹与 zip 同一口径);
    选择界面改调新重载,原 `readDescription(mcmetaPath)` 保留;
  - 外部包纹理 id 改为 `outlinepack_icon/external_<序号>`,经 `iconIds`(包名 → id)映射
    供渲染与释放找回,不再拼接包名。
- **验证**:`compileJava` BUILD SUCCESSFUL;`python tools/verify.py --no-compile` 0 错误
  (1 条既有 mixin 告警);独立 Java 脚本按 `registerIcon` zip 分支读取中文名 zip 内
  `pack.png` → `OK 64x64`;直接调用编译产物 `OutlinePackManager.readDescription(Path, boolean)`
  → zip 中文描述 `中文描述 · 测试 zip`、文件夹包描述正常、缺失 zip 返回空串。
  **需实机确认**:轮廓包界面内置卡、文件夹包、zip 包、中文包名的图标与描述均正常显示。

***

## v1.0.0

### 修复:扁平描边厚度无法调细 —— 取消 1 texel 位移下限,改形状纹理 4× 超采样(2026-12-19 反馈)

- **现象**:`thickness` 调到小于 2 时平面物品描边宽度不再变化(16×16 贴图上 0.5/1/1.5/2 全部
  看起来一样) —— 2026-12-13 加入的 `flatOutlineOffset` 下限 `max(thickness×0.5/16, 1/贴图边长)`
  把所有小于 1 texel 的位移抬到 1 texel。
- **根因**:亚 texel 平移会让 16×16 形状遮罩经 GPU 双线性采样落在 1 texel 宽度的渐变区 →
  描边破碎发白(当时实机);但直角切线式下限把正常调细也封死了。
- **修复**:
  - `flatOutlineOffset(thickness)` 改为纯线性 `thickness × 0.5 / 16`(删除 `MIN_OUTLINE_TEXELS`);
  - 新增 `FLAT_SHAPE_UPSCALE = 4`:atlas 精灵形状纹理烘焙后经 `upsampleNearest` 最近邻
    放大 4× 再注册(形状逐 texel 不变,alpha 边界过渡从 1 texel 缩到 0.25 texel),
    亚 texel 位移也能清晰成像;独立纹理(盔甲/鞘翅/三联戟/BEWLR,×1)不变;
  - `ShapeKey` 的旧占位字段 `dilate` 改名为 `upscale` 入键,纹理名加 `_u4` 后缴;
  - 同步 `tools/check_outline_algorithm.py` 的 `flat_offset_texels` 与不变量
    (`flat-offset-formula` 改线性 + 新增 `const-flat-upsample` / `flat-upsample-use`,
    删除 `const-min-texels`),AGENTS.md 3.5 第 4 条同步。
- **验证**:`compileJava` BUILD SUCCESSFUL;`python tools/verify.py` 0 错误;
  `python tools/check_outline_algorithm.py` PASS。**需实机确认**:thickness 0.5/1/1.5 描边
  能否逐档变细且不破碎发白。

### 修复:世界描边不写深度导致展示框背板 / 云朵 / 水面盖住轮廓(2026-12-19 实机反馈)

- **现象**:
  1. 物品展示框里的描边在背景是展示框本体(背板)时透明,侧看(背景不在背板上)正常;有无光影均有;
  2. 光影下轮廓背景是云朵时轮廓变透明(部分光影包水面同现)。
- **根因**:世界描边 RenderType 全部 `WriteMaskState(COLOR_WRITE)`(不写深度)。
  - 展示框:背板(`Sheets.solidBlockSheet()`)在共享 BufferSource 里后于描边 flush,背板
    深度比描边近且描边无深度 → 背板直接盖掉描边;背景不是背板时无物遮盖所以可见;
  - 光影云朵/水面:Iris/Photon 的 composite 用 `depthtex1 == 1.0` 判天空(Photon
    `c1_blend_layers.fsh: is_sky = back_depth == 1.0`,且 `clouds_apparent_distance <
    view_distance` 时把云合在 translucent 层之上);不写深度 → 深度仍是远平面 1.0 →
    云被判定在描边前面覆盖之。半透明地形(水)后画同理。
- **修复**:世界描边一律写深度(`COLOR_DEPTH_WRITE`),顶点沿相机视线后推
  `worldDepthPush`(以相机为原点缩放位置 `p × (1 + push/|p|)`:透视投影下屏幕 x/y
  与纹理坐标完全不变,仅视距增加 push):
  - `OutlineBufferSource`(描边专用 BufferSource 子类):对登记在 `worldDepthWriteTypes`
    的世界描边 RenderType 返回 `DepthPushConsumer`(逐顶点后推);
  - 后推量必须 > 外扩壳朝相机的最大位移(否则本体后画时被描边写入的深度挡住):
    `renderVertexNormalExpand`(offset+ε)、`renderPartInflated`((perCubeScale-1)×半对角线)、
    `GeoOutline`、`LionfishOutline`、`BewlrCapture` v1/v2、`TaczGunOutline` 各自
    `raiseWorldDepthPush(...)`;每次绘制入口 `setOutlineAlphaBoost` 重置为 `0.02`;
  - 自定义 shader 无 GL alpha test → `outline.fsh` 新增 `OutlineDepthWrite` uniform:
    为 1 时 `a < 0.05` 的透明像素 `discard`(否则整块矩形 quad 都写深度);GUI 路径恒 0;
    旧轮廓包覆盖的 `outline.fsh` 未声明该 uniform → 世界 RT 退回 `COLOR_WRITE`(旧行为);
  - GUI / preview 路径保持 `COLOR_WRITE` 与原有 RT(`handOutlineRenderType` /
    `guiOutlineRenderType` / `armorGuiRenderTypes` / `geoGuiRenderTypes`),不进后推集合。
- **铁律**:AGENTS.md 新增 6.12「世界描边必须写深度并沿相机视线后推」;Checkstyle
  MethodLength 存量基线仅同步行号(`suppressions.xml`),未新增豁免。
- **验证**:`compileJava` BUILD SUCCESSFUL;`python tools/verify.py` 0 错误(1 条既有 mixin
  warn);**需实机确认**:展示框(有无光影)、光影下云朵/水面背景的描边可见。

### 新增:离线轮廓算法检查脚本 —— 非 jar 环境 · AI 可读轮廓数据(2026-12-18)

- **新工具**:`tools/check_outline_algorithm.py`(不启动游戏/不构建 jar,纯 Python + Pillow + 源码静态扫描)。
- **算法不变量**:从 `OutlineRenderer.java` 骨架文本校验 24 项不变量(THICKNESS\_SCALE / 4 对角
  `DIAG_OFFSETS` / `flatOutlineOffset` 公式 / 混色判定与 0.70 封顶 / 灰色保护 / 距离场半径 /
  alpha 渐隐与 `BINARY_ALPHA_MIN=32` / ABGR 打包不互换 R-B / 曝光压暗 0.35..1.0 /
  `computeEdgeField` 播种 / UV clamp01 / 单一烘焙来源);不经游戏即可发现"改坏算法"。
- **渲染路径支持矩阵**:静态扫描 mixin 与派发链,校验 GUI 扁平/3D/BEWLR、手持(含
  BEWLR/3D)、GROUND/FIXED、盔甲(原版/GeckoLib/AzureLib)、鞘翅、投掷三叉戟、盾牌/三叉戟/
  望远镜近似模型、捕获/Lionfish/静态模型/Geo、TaCZ 走查、Sodium 动画纹理兼容均有描边入口;
  同时校验路径依赖的 mixin 已注册(未注册即注入失效 = 不支持渲染),列出 13 条已知跳过条件。
- **贴图离线模拟**:纯 Python 复刻 `computeEdgeField → bakeShapeTexture → 4 对角平移`,输出
  **AI 可读**轮廓数据(`ascii.body` / `ascii.composite` / `ascii.color_map` + 颜色图例)、
  指标(贴合距离/边界覆盖率/填充率/孤立碎片/孔洞)与检查结论(`shape-hugs`/`shape-not-solid`/
  `shape-connected`/`shape-hole`/`color-pure`/`color-mix`/`alpha-formula`);支持
  `--texture <png|目录>`、`--color/--thickness/--mix/--opacity/--binary/--reduce`、
  `--json --out file.json`。
- **自检**:内置 6 个合成用例(剑形/1px 细线/方环/两块分离/半透明边/全不透明)+ 不变量
  匹配器负向注入(4 个注入违规均被捕获);`check_kb_notes` 同款思路——检查本身也要能抓到违规。
- **登记**:`tools/verify_common.py::REQUIRED_TOOLS` 加入该工具;`tools/README.md`、
  `AGENTS.md` 铁律 8 补充说明;`verify --no-compile` 0 错误(1 条既有 mixin warn)。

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
  3. `emitQuadShape` 回归精灵相对 UV,并<b>钳制 \[0,1]</b>(模组 \[0,1] 全图 UV 先归一化,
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

### 修复:光影下第一/第三人称手持描边时隐时现闪烁(2026-12-13 反馈,2026-12-18 定稿)

- **现象**:开光影包(Photon / Complementary + Euphoria 等)时,第一/第三人称手持附魔
  物品的描边时隐时现;观感像「两层,一层在闪一层稳定」;不开光影正常。
- **根因(反编译 Iris 1.8.14 + 光影包源码)**：光影激活时世界/手持描边退到内置
  `entity_translucent_emissive` 通道,而 `MixinGameRenderer#iris$overrideEntityTranslucentEmissiveShader`
  把它覆盖为 `ShaderKey.ENTITIES_EYES_TRANS` → `ProgramId.SpiderEyes` → 光影包的
  **`gbuffers_spidereyes`** 程序。该程序在各包里写的 gbuffer 都不完整：
  - Complementary/Euphoria:只写 `DRAWBUFFERS:06`(albedo + emissive),并把
    colortex6 写成 `vec4(0,0,0,1)`(光照/材质数据清零);
  - 其余 gbuffer(法线/光照/材质)保留背景绘制留下的脏数据 → composite 打光
    结果随背景/视角跳变 → 描边闪烁。
- **修复**：内置兼容通道的 shader 从 `RENDERTYPE_ENTITY_TRANSLUCENT_EMISSIVE_SHADER`
  换成 `RENDERTYPE_ENTITY_TRANSLUCENT_SHADER`(`worldEmissiveOutlineRenderType` 两个工厂,
  方法名保留)。Iris 把它映射到 `ENTITIES_TRANSLUCENT` / `HAND_CUTOUT_DIFFUSE`
  (光影包的 entities / hand 程序,写完整 gbuffer);顶点 lightmap 仍传 `FULL_BRIGHT`
  → 全亮观感不变;原版 fsh 的 `alpha<0.1 discard` 不会裁到烘焙形状纹理
  (默认不透明度 50 → alpha 0.2\~0.5)。不改几何/形状来源,符合铁律 3.5。
- **全自动、玩家零配置**:不新增任何配置项;`allowUnknownShaders` 仅作诊断日志字段,
  不参与判定;`needVanillaShaderFallback()` 仍为「光影激活 → 内置通道」。
- **已证伪/回退的思路**:恢复 Iris 强制放行 mixin 让自定义描边 shader 在光影下绘制
  (与 `allowUnknownShaders=true` 等效) —— 2026-12-05 已实测在 Bliss 上输出进 gbuffer
  缺材质语义被 composite 丢弃、描边消失;该次“true 后正常”的测试也是旧代码,不再采用。
- 常驻诊断日志:光影状态变化时打一条 `shaderPackInUse` / `allowUnknownShaders` /
  实际描边通道,报障附 latest.log 即可定位。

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
  覆盖(非预览时 PREVIEW\_COLOR 为 null,逐值原语义,零行为变化)。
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
  (HUE\_MIX\_STRENGTH\_MAX=0.70 封顶不变);烘培强度 = 滑条% × 距离场衰减。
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
- **知识库笔记格式校验**(`tools/check_kb_notes.py`,独立运行)：文件名《\[日期]\[项目名] 主题》、
  日期合法、蒸馏笔记必含来源与许可证、「未经用户验证的猜测」提示。存量违规已清零
  (2026-12-06：6 篇《》包裹文件名去书名号重命名并重建知识库索引；
  「来源与版本：」格式经校验器正则放宽后正常识别，Qliphoth 笔记无需改动)。
- verify.py 新增 lint 分组并接入 mixin 目标检查;REQUIRED\_TOOLS 同步扩到 8 个工具;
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
- **avaritia-cosmic-pack**:补 `outline_meta.json` 声明 `#4F96C7 → #4AADB0 → #478C99 → #456CAB`,20s smooth 循环(颜色取自 tools\_sim 对 cosmic 场呼吸周期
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
  底色 `BASE = 0.70`。实测星点密度 14\~26%(原 90%),四帧布局互不相同(闪烁跳变)。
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
    expect\_error。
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
- **声明式效果系统(制作省神)**:outline\_meta.json 新增 `effect` 声明
  (palette 循环 + star\_density/star\_size/twinkle\_s),模组双路径自动实现,
  **包作者零 GLSL**:
  - 无光影:内置 outline.fsh 扩展 EffectMode/EffectColor0..3/EffectParams
    uniforms(mode=0 原路径逐位不变);effect 物品 mode=1 → palette 底色
    4 相循环 + 参数化星空(密度/尺寸/闪烁);
  - 光影:CPU 端 `Starfield` 亮度图帧烘焙参数化(密度/尺寸与 GPU 同源),
    顶点色 = palette 循环(fallbackCycle 机制并入 effect,旧键名兼容别名);
  - 接线:OutlineEffect(解析/钳制)、OutlinePackMeta.parseEffect、
    ColorResolver.packEffectColor、setOutlineAlphaBoost 公共入口统一喂
    uniform(每绘制 \~7 次 set,低成本);OutlineDef 增 color(i)/periodTicks()
    访问器;ShapeKey/星空帧缓存机制不变。
- **avaritia-cosmic-pack 改造为纯声明式**:删除包内 shaders/core/\*
  (GLSL 覆盖),outline\_meta.json 改用 effect 声明 —— 升级后包体积只含
  meta/png/README,效果由模组内置实现。
- **修复(实机反馈"非光影下轮廓丢失")**:effect uniforms 在 outline.json 里
  用了 `"type": "vec4"` —— vanilla `Uniform.getTypeFromString` 只认
  `int`/`float`/`matrix*`,vec4 解析为 -1 → 以 GL\_INT 上传 vec4 location →
  INVALID\_OPERATION → EffectColor\*/EffectParams 恒 0 → mode=1(cosmic 包)下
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
  新哈希周期 P(cosmic\_sim.py 断言同步:哈希行零翻转 ✓、命中率 ✓、preview 重渲染)。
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
  cosmic\_sim 断言全过。实机观感待确认。

### 新增:无尽之剑 cosmic 轮廓资源包(测试资源,2026-12-06)

- **avaritia-cosmic-pack**(`test-resources/`):把无尽贪婪(AvaritiaNeo 1.3.1,
  1.21.1 NeoForge)「无尽之剑」的 cosmic 着色器(`cosmic.fsh`,反编译走查)复刻为
  轮廓 shader 覆盖包 —— 深暗红紫底色(20s 呼吸)+ 16 层漂移彩色星符。逐字保留
  原版层结构/tile 哈希/配色公式/深度权重;为轮廓管线改写四处(形状遮罩用内置
  alpha 链、星图坐标改物品贴图空间、符号改程序化 SDF、时间源改 GameTime)。
- **日循环无缝设计**:GameTime 每游戏日(24000 刻)归零,漂移速度取 1/3600 行/刻
  使每层日漂移恰为 4×scale = 2×mult+11 行(整数),tile 哈希行索引取模该值 →
  换日内容零重排(`tools_sim/cosmic_sim.py` numpy float32 移植断言:哈希行零翻转、
  符号命中率 ≈10/101、渲染预览 preview\.png)。
- 随包附带 `SKILL.md`(轮廓资源包开发 skill 文档)。不携带 outline\_meta.json
  (颜色全由 shader 决定,混色/曝光跟随用户配置)。已知限制同 vivid-shader-pack:
  Iris 下世界内描边回落内置通道,GUI 恒走本 shader;动画相位绑定世界日内时间。

### 新增:轮廓资源包一期 —— shader 覆盖 + 资源包算法开关(2026-11-08)

- **outline\_meta.json 算法开关**：轮廓资源包可在 `assets/enchanted_outlines/outline_meta.json`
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
  注入为隐藏 vanilla 资源包 → JSON 定义 / outline\_meta / shader 覆盖全部经完整
  资源栈生效；应用即触发资源重载（无变更不重载）。
  ### 调查:光影下描边颜色随环境变化(2026-12-05,定性为光影管线特性)
- 现象:开光影(Bliss 等)时,描边颜色随场景环境漂移(露天暗/洞穴亮、色调随环境偏移)。
- 排查(源码级):`allowUnknownShaders=true` 让 EO 自定义 core shader 在世界 pass
  绘制,但输出进入 Iris 的 gbuffer 而非主 framebuffer → 缺少 gbuffer 材质语义,
  composite 阶段丢弃 → **描边整体消失**(实测复现,已回退该配置)。
  光影下世界描边只能走被光影认识的程序通道:
  `rendertype_entity_translucent_emissive` → ShaderKey.ENTITIES\_EYES\_TRANS →
  ProgramId.SpiderEyes → Bliss `gbuffers_spidereyes`(all\_vanilla\_emissives.fsh,
  SPIDER\_EYES 分支)。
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
- 根因:1.21.1 光影 fallback 的 3D 混色走 **emissive 采样 BLOCK\_SHEET 原纹理**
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
- 根因:虹灯/资源包 cycle 定义的色相逐帧变化,而 **3D 描边路径恒采样 BLOCK\_SHEET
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
  已过 verify\_selftest）。
- 新增测试包 `tierline-pack` / `emerald-pulse-pack` / `neon-city-pack`（定义格式
  三分支：static / smoothstep 呼吸 + 厚度覆盖 / linear 快扫）。
