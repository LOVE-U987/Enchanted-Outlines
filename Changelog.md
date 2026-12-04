# Enchanted Outlines Changelog

---
## v0.3.0-forge.1(Forge 1.20.1 版本线)

### 新增:Forge 1.20.1 版本线(2026-11-29)

- 从 NeoForge 1.21.1 主线移植出独立的 Forge 1.20.1 构建(`forge-1.20.1/`,独立
  Gradle 工程),不继承已废弃的 `1.20.1-forge` 旧分支(0.1.x 时代移植,落后主线
  21 个提交,仅作 API 迁移清单参考)。
- 架构:同仓库双构建 + 共享源码 `common/`(ratchet 式 —— 两侧都能编译才移入
  common);算法层零改动,平台差异经门面隔离(顶点写入 / 附魔数据源 / 平台门面)。
- 兼容范围:核心功能 + TaCZ + GeckoLib/AzureLib + Hazen'N Stuff + Cataclysm;
  Sodium 开关在 1.20.1 删除(该版本对应 Embeddium)。
- 版本号与元数据独立(`0.3.0-forge.1`,Forge 47.4.28 / Java 17)。

### 修复:生产环境启动崩溃(dev 正常 / 生产炸)(2026-11-29)

- 现象:开发环境(ForgeGradle runClient)完全正常,打成 jar 放进正式客户端却在
  初始化期崩溃(`ItemRenderer.<clinit>` → `NoSuchMethodError:
  ResourceLocation.tryBuild`;另一处 `FileToIdConverter.json`)。
- 根因:**ForgeGradle 6 的打包任务产出未重映射的 jar** —— class 里仍是
  official(mojmap) 方法名,而生产运行的是 SRG 名的 Minecraft jar,所有
  `net.minecraft.*` 调用在运行时找不到目标。开发环境恰好跑 official 映射,
  名字全对 → 永远看不到这个坑。
  (`ResourceLocation.tryBuild` / `FileToIdConverter.json` 在 1.20.1 的 official
  映射里存在、SRG 侧是 `m_214293_` / `m_246568_` 等另一套名字,属同一类双映射差异。)
- 修复:部署产物改用 `reobfJar` 任务(整体重映射为 SRG 名);
  `build.gradle` 新增 `verifyReobfJarJar` 任务做字节码门禁(产物不含 SRG 名直接
  构建失败),杜绝再次打包出未重映射的 jar。
- 附带:1.20.1 侧改用两边都原生的等价 API(`new ResourceLocation(...)`、
  `resourceManager.listResources(dir, 谓词)` + 手工剥路径),避开映射口径差异。

### 修复:光影激活时描边形态异常(混色 / 方形 / 消失)(2026-11-29)

- 现象一:光影(Oculus 1.8.0 + Solas)下平面物品(钻石剑等)描边**完全消失**;
  现象二:盾牌等 3D 物品在光影与无光影下均为**方形轮廓 + 混色**;
  现象三:无光影下模组武器(Hazen'N Stuff 等)仍是**混色**,原版物品正常。
- 根因(三层,逐层定位):
  ① **检测时序** —— Iris/Oculus 反射面用 `static final` 缓存,在 OutlineRenderer
  类加载瞬间(mod 构造期,早于 Oculus 就绪)求值,失败后被永久钉死为 null →
  `isShaderPackInUse()` 恒 false → 光影下走错路径;
  ② **混色根源是采样纹理而非 shader** —— 内置 emissive 的 fsh 是
  `texel.rgb × vertexColor`,采样**物品原纹理**时 RGB 是物品色 → 金色描边被染成
  暗金/棕;而**形状纹理**(rgb 已烘焙为纯描边色、alpha 为源贴图 alpha)输出恒为
  纯色,且形状由 alpha 决定(零厚度贴片不再呈实心矩形 → 方形轮廓同时解决);
  ③ **Iris 程序白名单** —— Iris 在 gbuffer 阶段只绘制它认识映射的原版程序,
  `position_color_tex` 在世界上下文被跳过(GUI 屏幕空间不经光影故正常)。
- 修复:
  ① 反射面改**懒加载**(渲染期首次使用时解析,双重检查锁),"未解析"与"解析失败"
  分开建模;
  ② 全部路径改采样**形状纹理**(扁平 / 3D / 盔甲 / 鞘翅 / 投掷物 / Geo / BEWLR
  捕获统一),纯色语义由纹理保证,与 shader 选择解耦;
  ③ 双 RT 分工:无光影与 GUI 用原版 `position_color_tex`(采样直出,最纯),
  光影世界用内置 emissive(Iris 认识)—— 顶点格式与 RT 格式严格配套
  (1.20.1 `endVertex` 强校验元素填满,混配会运行期抛异常);
  ④ 「按物体颜色降低曝光」恢复为**光影兼容模式专属**(emissive 全亮才需压暗
  防过曝),消除"3D 物品比扁平物品暗"的割裂观感。
- 边界:形状算法(顶点法线外扩 / 8 方向平移)零改动,铁律 3 语义不受影响。

### 新增:诊断日志开关(2026-11-29)

- 新增配置项 `diagnosticLogging`(默认关闭):控制纹理读取失败、形状纹理降级、
  BEWLR 捕获守卫拒绝与捕获统计等低频诊断日志;排障时开启,平时静默。
  1.21.1 与 1.20.1 两侧同步。

---
## v0.3.0

## 未发布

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
