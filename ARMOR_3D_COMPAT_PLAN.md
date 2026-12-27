# 3D Armor 兼容性计划（armor_3d / EMF CEM）

- 日期：2026-12-14
- 分支：main
- 版本：v2
- 状态：已通过（轮次 2 PASS，v2 定稿）

## 修订记录（v2，逐条回应轮次 1 问题）

| 编号 | 回应 | 修改位置 |
| --- | --- | --- |
| R1 | 补充 run 环境事实（22 个 jar 含 Sodium/Iris/GeckoLib/AzureLib/Platform）、Iris 默认开光影（iris.properties:7 enableShaders=true，:9 shaderPack=ComplementaryUnbound_r5.8.1 + EuphoriaPatches_1.9.3）、测试矩阵加入 Iris 开/关与 Sodium 开（可选关）对照 | §2.5、§3 阶段 0/1、§4 |
| R2 | 新增「阶段 2 代码修改强制约束」：铁律 3/3.6/4/6/6.5/6.7/6.10/7/8 逐条列出；无 EMF/ETF 硬依赖（反射 / compat-libs compileOnly）；不复制代码；允许清单与禁止项 | §3 阶段 2、§5 |
| R3 | 新增可勾选验收表、阶段 0 基线、逐槽位/附魔对照/鞘翅/ARMOR_UNIFORM_EXPAND 两态/生物/既有模组盔甲回归、截图路径与 analyze_screenshot.py 量化；明示鞘翅/GeckoLib/AzureLib 既有静默 catch | §3 阶段 0/1、§4 |
| R4 | 回滚改为「仅撤销本任务新增改动的块级回滚」，记录基线 HEAD 014e2fa 与脏工作区快照；Changelog 只在「未发布」段追加 | §5 |
| R5 | 修正命令控制字符为 `.\verify.bat`（原文 `.` 与 `erify.bat` 之间为 0x0B），整份检查无控制字符 | §3 阶段 3 |
| R6 | 更正许可证（EMF/ETF = LGPL-3.0，3D Armor = ARR）；更正 renderPartInflated 描述（顶层 part.visible 检查 + visit 子部件不过滤 visible）；鞘翅列入待确认假设；补 jar URL/SHA-256；补 mixin 分支（GeckoLib/AzureLib/renderGlint）回归 | §2.1、§2.2、§2.3、§2.4、§2.5 |
| R7 | 写清 EMF 通用修复影响面；写明 1.21.1 3D Armor 只有 inner/outer/elytra 生效及应对；补经验笔记落盘与 check_kb_notes.py | §2.6、§3 阶段 3、§6 |
| R8 | 生物测试具体化：僵尸/骷髅 + 1.21.1 物品组件语法穿戴；IllagersWearArmor 专用 jem 排除（run/mods 无该模组） | §3 阶段 1、§4 |

## 1. 背景

用户要求：尝试兼容 3D Armor 模组（Modrinth: armor-3d，modid `armor_3d`）。

## 2. 调查结论（证据）

### 2.1 3D Armor 的形态
- 下载 `3d-armor-0.9.4.2-mod.jar`（306454 字节，来源
  `https://cdn.modrinth.com/data/XhxKIfGG/versions/ap0X7Uod/3d-armor-0.9.4.2-mod.jar`，
  SHA-256 `c2f2cf8fd2d7a276e63af47fc178faf44c7966a567342863fb94b9e1e45edfd4`）解包检查：
  jar 内**没有任何 class 文件**，只有 `assets/<ns>/optifine/cem/*.jem` 模型 +
  `META-INF/neoforge.mods.toml` / `fabric.mod.json` / `pack.mcmeta`。
- `META-INF/neoforge.mods.toml`：modId=`armor_3d`，license=`All Rights Reserved`（ARR），
  mandatory 依赖 `entity_model_features`（EMF）>= 2.4。
- jem 文件：`helmet.jem` / `chestplate.jem` / `leggings.jem` / `boots.jem` / `inner_armor.jem` /
  `outer_armor.jem` / `elytra.jem` + 2 个 IllagersWearArmor 专用文件。
- 全部 jem：`textureSize=[64,32]`、无 `animations`、无 `texture` 覆盖；
  部件名 head / headwear / body / left_arm / right_arm / left_leg / right_leg（OptiFine 名）。

### 2.2 EMF 的渲染机制（反编译 EMF 3.3.16-1.21-neoforge，vineflower 1.10.1）
- 测试依赖 jar 来源与哈希：
  - EMF 3.3.16：`https://cdn.modrinth.com/data/4I1XuqiY/versions/aGnXZLgh/entity_model_features-3.3.16-1.21-neoforge.jar`，
    SHA-256 `6659abb43eb0ffd48c94768844330aa64e0e5794f8d4253db62a9f9bede08156`，license `LGPL-3.0`（mods.toml）。
  - ETF 7.2.10（EMF 前置，EMF mods.toml 依赖 `entity_texture_features >= 7.2.0`）：
    `https://cdn.modrinth.com/data/BVzZfTc1/versions/KzRgQ9YJ/entity_texture_features-7.2.10-1.21-neoforge.jar`，
    SHA-256 `815422e8a1bea04cd3c9e0ed8ca007e7f2b8b2f453de33056b5fc147243b4b83`，license `LGPL-3.0`（mods.toml）。
- 替换点：`MixinEntityModelLoader` 在 `EntityModelSet.bakeLayer` RETURN 调
  `EMFModelHandler.injectIntoModelRootGetter`，返回 `EMFModelPartRoot`（继承链
  `EMFModelPartVanilla → EMFModelPartWithState → EMFModelPart → ModelPart`）。
- 层名到 jem 名：`EMFModel_ID.finishAndPrepAutomatedFallbacks` 对 `*_inner_armor` / `*_outer_armor`
  追加 fallback `inner_armor` / `outer_armor`（EMFModel_ID.java:228-240）；玩家层
  `player_inner_armor` / `player_outer_armor` 与生物层 `armor/inner_armor` 均命中该规则。
- 部件挂载：`EMFModelPartRoot.addAndSetVariantOfJem` 按 jem 的 `part`（经 `EMFJemData.prepare`
  用 `EMFModelMappings.getMapOf` 映射为 vanilla 名：headwear→hat、left_arm→leftArm 等）创建
  `EMFModelPartCustom` 挂到对应 vanilla 部件的 children 上；attach=false 时清空该 vanilla 部件自身 cubes。
- 几何：`EMFModelPartCustom` 的 cubes 是 `EMFCube extends ModelPart.Cube`（构造用 accessor 设
  minX..maxZ = cubeX..cubeX+sizeX，polygons 由 jem box/uv 生成）；`EMFCube.compile(Pose, VertexConsumer,
  light, overlay, color)` 先试 `EMFSodiumVertexWriter.write`（需 Sodium 存在 + EMF 配置
  `sodiumFastVertexWriting` 默认 true + consumer 是 Sodium VertexBufferWriter），失败则
  `vertexConsumer.addVertex(x,y,z,color,u,v,overlay,light,nx,ny,nz)`（11 参，对应 NEW_ENTITY）。
- 版本边界：EMF FEATURES.md「Custom armor models for all biped mobs」——1.21.1 只有
  `MOBNAME_inner_armor.jem` / `MOBNAME_outer_armor.jem`；按槽位的 helmet/chestplate/leggings/boots 命名
  是 1.21.9+ 语义（GitHub issue #434 评论）。3D Armor 的 helmet.jem 等在 1.21.1 不生效，但
  inner_armor/outer_armor 生效，不影响结论。

### 2.3 现有描边与 EMF 模型的交互
- `HumanoidArmorLayerMixin` 在 NeoForge 12 参 `renderArmorPiece` HEAD 注入（L105）→
  `OutlineRenderer.renderArmorOutline(pose, outlineModel, texture, color, thickness, slot)`（L3483）。
  另有 render HEAD 的 GeckoLib 分支（L50，catch L88 静默）、AzureLib 分支（L145，catch L155 静默）、
  `renderGlint` HEAD 分支（L231）——阶段 2 若动 mixin 需一并回归。
- `renderArmorOutline` 先 `model.setAllVisible(false)`（L3493）：1.21.1 字节码确认
  `HumanoidModel.setAllVisible` 只设 7 个顶层字段（head/hat/body/rightArm/leftArm/rightLeg/leftLeg），
  **不递归 children** → 不会把 EMF 的 custom children 的 visible 置 false。
- `renderPartInflated`（L3565-3581）：入口先 `if (part == null || !part.visible) return;`（L3567-3568，
  **顶层槽位部件**的 visible 过滤），随后 `part.visit(pose, ...)`（L3572）；1.21.1 字节码确认 vanilla
  `ModelPart.visit` **不检查 visible**，递归 children 并应用 `translateAndRotate`；对每个 cube 算包围盒
  中心/尺寸做 T(c)·S·T(-c)，再 `cube.compile(p, consumer, FULL_BRIGHT, NO_OVERLAY, packedColor)`。
- EMF 的 `EMFModelPartCustom` 继承 ModelPart、`EMFCube` 继承 Cube → visit 会递归到 custom 部件，
  compile 走 EMF 顶点写入 → **描边理论上自动跟随 3D Armor 的 CEM 几何**。
- 描边缓冲：`outlineBuffers = MultiBufferSource.immediate(ByteBufferBuilder)`（L830）；
  `armorOutlineRenderType`（L3722 起）用 `DefaultVertexFormat.NEW_ENTITY`（L3785 / L3874，stride 36，
  与 EMF 的 Sodium EntityVertex.FORMAT 一致）；1.21.1 字节码确认 `BufferBuilder` 构造即 building=true
  → Sodium 路径无 "Not building" 风险。三分支：无光影自定义 shader / 光影 fallback 混色开 / 光影 fallback 纯色。
- 鞘翅：`ElytraLayerMixin` 在 TAIL 时机复用 `ElytraModel` 的 wing 部件（注释明确兼容 EMF 动画），
  3D Armor 的 `elytra.jem` 经 EMF 替换后**预计**同样跟随（列入 §2.4 待确认假设）。

### 2.4 待实机确认（假设，未验证）
1. 3D Armor 模型下盔甲描边是否跟随（无错位/缺失/形状异常）。
2. `EMFCube` 的 min/max 不含 grow（vanilla Cube 含 grow）→ uniform 缩放的自适应厚度可能略偏。
3. Sodium 环境下 EMF 的 Sodium 顶点写入路径与描边 buffer 是否兼容（格式/状态）。
4. `EMFModelPartVanilla.translateAndRotate` 的 in-hand 特例在盔甲渲染时应不触发
   （`EMFState.isInHandItemLayerTransform` 应为 false）。
5. `renderArmorPiece` HEAD 时机 EMF 的 variant 已是 CEM 变体（`EMFEntityRenderState.activate` →
   `doVariantCheck` 在实体渲染开始执行）。
6. 鞘翅：3D Armor 的 `elytra.jem` 在 1.21.1 EMF 下是否生效、`ElytraLayerMixin` 描边是否跟随。

### 2.5 测试环境事实（run 目录）
- `run/mods` 已有 22 个 jar：aces_spell_utils、ApothicAttributes、azurelib、caelus、cobweb、CopyID、curios、
  geckolib、hazennstuff、hazentouvelib、iris、irons_lib、Placebo、Platform、player-animation-lib、sodium、
  soul-fire-d、tacz、VanillaBackport、irons_spellbooks、prometheus、spore。
- `run/config/iris.properties:7` `enableShaders=true`，`:9` `shaderPack=ComplementaryUnbound_r5.8.1 + EuphoriaPatches_1.9.3`
  → 默认 runClient 即「Iris 光影开 + Sodium 开」。
- `.gitignore:36` 已忽略 `run/` → run/mods 增删不入库。
- 基线：HEAD `014e2fa18f601989b76b38f1decab5635edde263`；工作区已有未提交改动
  （`Changelog.md`、`OutlineRenderer.java`、`src/main/templates/META-INF/neoforge.mods.toml` 已修改；
  `src/main/java/com/enchantedoutlines/mod/compat/`、`src/main/java/com/enchantedoutlines/mod/mixin/iris/`、
  `src/main/resources/enchanted_outlines.iris.mixins.json` 等未跟踪）——属既有 v0.3.1 未发布工作，本任务不得丢弃。

### 2.6 1.21.1 上 3D Armor 的可感知效果
- 1.21.1 EMF 只加载 `*_inner_armor.jem` / `*_outer_armor.jem`（及待验证的 `elytra.jem`，见假设 6），
  3D Armor 的 `helmet/chestplate/leggings/boots.jem`（1.21.9+ 语义）不生效。
- 应对：若实机发现 3D Armor 在 1.21.1 无可感知模型效果，检查 EMF 模型加载日志（EMF 的 logModelCreationData /
  latest.log 中的 EMF 输出）与 EMF 版本，向用户说明版本边界（1.21.1 仅 inner/outer 生效，elytra 待验证）。

## 3. 实施步骤

### 阶段 0：基线采集（不改代码）
1. 记录 `git rev-parse HEAD`、`git status --short`、`git diff --stat` 快照到临时文件（不入库）。
2. 记录 `run/mods` 清单与 `run/config/iris.properties` 开关。
3. 在**未安装** EMF/ETF/3D Armor 的状态下采集基线截图与日志：
   - 原版附魔盔甲逐槽位（HEAD/CHEST/LEGS/FEET，LEGS 走 inner 模型、其余 outer）与未附魔对照；
   - 附魔鞘翅；
   - 既有模组盔甲（GeckoLib / AzureLib / Platform 相关，如 irons_spellbooks / hazennstuff 可取得者）回归基线。
   截图存 `run/screenshots/armor3d-baseline-*.png`，日志摘录存 `run/logs/latest.log` 相关片段。

### 阶段 1：实机验证现状（不改代码）
1. 测试环境（run/mods，不入库）放入（哈希见 §2.1/§2.2）：
   - `entity_texture_features-7.2.10-1.21-neoforge.jar`（ETF，EMF 前置）
   - `entity_model_features-3.3.16-1.21-neoforge.jar`
   - `3d-armor-0.9.4.2-mod.jar`
2. 测试矩阵（每项记录截图 + `latest.log` 摘录）：
   - M1 Iris 光影开 + Sodium 开（默认配置）
   - M2 Iris 光影关 + Sodium 开（`run/config/iris.properties` 改 `enableShaders=false` 后重启）
   - M3（可选）Sodium 关（临时移出 `sodium-neoforge-0.8.13+mc1.21.1.jar` 后重启）
   - 每个矩阵下测：玩家附魔盔甲逐槽位（HEAD/CHEST/LEGS/FEET）、未附魔对照（不得有描边）、
     全套 + 附魔鞘翅、`ARMOR_UNIFORM_EXPAND` 开/关两态、生物（僵尸/骷髅）穿附魔盔甲。
   - 生物穿戴方式（1.21.1 物品组件语法）：
     `/summon zombie ~ ~ ~`（或 `/summon skeleton ~ ~ ~`）；
     `/item replace entity @p hotbar.0 with diamond_chestplate[minecraft:enchantments={levels:{"minecraft:protection":1}}]`；
     `/item replace entity @e[type=zombie,limit=1] armor.chest from entity @p hotbar.0`（其余槽位同理，逐槽位替换 armor.head/armor.legs/armor.feet）。
   - IllagersWearArmor 专用 jem：run/mods 无该模组 → 排除，不作为验收项。
3. 截图存 `run/screenshots/armor3d-*.png`；量化判定可用
   `python tools/analyze_screenshot.py <截图> --color <描边色> --expect outline`。
4. 查 `run/logs/latest.log`：`logOutlineFailure` 节流 warn / crash / EMF 模型加载日志。
   注：`ElytraLayerMixin.java:94` 与 `HumanoidArmorLayerMixin.java:88,155`（GeckoLib/AzureLib 分支）
   为既有静默 catch，鞘翅与 GeckoLib/AzureLib 路径失败不会进日志 → 只能靠实机视觉判定。
5. 把实测结论（假设 1-6 + Sodium 路径 + 截图/日志路径）写入本计划新增的「实测记录」小节；实测记录须含：测试环境 jar 版本/大小与 `Get-FileHash -Algorithm SHA256` 校验输出、Iris/Sodium 开关、截图路径、日志摘录。

### 阶段 2：按实测结果处理（若需改代码，先提交「选定方向 + 触及文件 + 铁律自查」再实施）
- 若描边已跟随且无异常：不改代码；Changelog 记录「兼容 3D Armor（EMF CEM）」。
- 若存在错位/缺失/厚度异常：在 `OutlineRenderer` 盔甲描边路径内做针对性修复（保持既有铁律），
  候选方向（按实测选一）：
  - EMFCube 尺寸语义适配（uniform 缩放用尺寸）；
  - Sodium 路径兼容（必要时对 EMF cube 传非 VertexBufferWriter 的 wrapper consumer）；
  - 描边时机调整（若 EMF 状态/动画导致错位，参考鞘翅 TAIL 时机思路）。
- 阶段 2 代码修改强制约束：
  - 最小变更；只改 `OutlineRenderer` 盔甲描边路径（若必须动 mixin，需在修订说明中列明，并回归
    GeckoLib/AzureLib/renderGlint 分支）；不改变原版/现有模组盔甲形状与厚度语义
    （`ARMOR_REF_DIAG` / `ARMOR_INFLATE_PER_THICKNESS` 等参数不擅改）。
  - 保持唯一几何算法：不得新增第二套形状/放大实现；`armorOutlineRenderType` 只选采样源、
    `renderPartInflated` 为单一几何来源（铁律 3 / 3.6）。
  - 批次闭合（铁律 6.7）：所有出口 finally `flushOutlineBatch()`。
  - 描边入口 catch 一律走 `OutlineRenderer.logOutlineFailure(...)`，禁止静默 `catch (Throwable ignored)`（铁律 6.10）。
  - 逐物品覆盖：新增/改动入口 `markOutlinedItem` + finally `clearOutlinedItem`（铁律 6.5）。
  - 新缓存登记 `invalidateCaches()`（铁律 6.5）；新增配置键同步 `zh_cn.json`/`en_us.json` 的
    `<key>` 与 `<key>.tooltip`（铁律 6.5/7）；临时诊断代码完成后删除（铁律 6）。
  - 无 EMF/ETF 硬依赖：仅反射或 `compat-libs/` compileOnly（不入库不分发、缺 jar 不阻断编译）；
    不打包不强制；不复制 3D Armor（ARR）/EMF（LGPL-3.0）/ETF（LGPL-3.0）代码进仓库。
  - 不新增 mixin 包内普通类（铁律 6.10）；mixin 文件与 `OutlineRenderer` 公有门面签名变更需说明理由。
  - 若触及 mixin/描边入口：仍走 `HumanoidArmorLayer` 与同一 `ClientHooks.getArmorModel/getArmorTexture` hook（铁律 6.5）。
  - 修复宜具备失败降级/可关闭开关（新增配置键按语言键同步，见上）。

### 阶段 3：回归与收尾
- 若改代码：`.gradlew.bat compileJava`（看 BUILD SUCCESSFUL，PowerShell exit code 1 是 stderr 误报）
  + `.\verify.bat`（含编译 + Checkstyle + 铁律静态扫描 + 语言键一致性）；若改 `tools/verify.py` 必须跑
  `python tools/verify_selftest.py`。
- 更新 `Changelog.md`（只在「未发布」段追加，不改写既有条目）。
- 实机复测：阶段 1 测试矩阵（M1/M2；M3 若阶段 1 已执行则复测，跳过须在实测记录说明原因）+ 卸载 EMF/ETF/3D Armor 后回归。
- 若发现新机制/事故：写 `.md` 到 `GitHub\知识库笔记\项目经验\`，跑 `python tools/check_kb_notes.py`；
  若需新增/修改 AGENTS.md 铁律，先申请批准。
- 清理测试环境（移除 EMF/ETF/3D Armor jar，恢复 iris.properties 原值）。

## 4. 验收标准（可勾选）

| 编号 | 测试项 | 前置环境 | 期望 | 证据路径 | 结果 |
| --- | --- | --- | --- | --- | --- |
| A0 | 基线：原版附魔盔甲逐槽位 + 鞘翅 + 未附魔对照 + 既有模组盔甲（优先 irons_spellbooks / hazennstuff 的盔甲，创造物品栏获取；无法取得须在实测记录写明并给替代回归手段） | 未装 EMF/ETF/3D Armor | 记录现状（对照用） | `run/screenshots/armor3d-baseline-*.png` | [ ] |
| A1 | 玩家附魔盔甲逐槽位（HEAD/CHEST/LEGS/FEET；LEGS=inner，其余 outer） | EMF+ETF+3D Armor，M1/M2 | 描边跟随 3D 模型外形，无错位/缺失/形状异常 | `run/screenshots/armor3d-M1-*.png` / `armor3d-M2-*.png` | [ ] |
| A2 | 未附魔对照 | 同上 | 无描边 | 同上 | [ ] |
| A3 | 附魔鞘翅 | 同上 | 描边跟随（若 elytra.jem 生效）；失败需实机视觉判定（既有静默 catch） | 同上 | [ ] |
| A4 | `ARMOR_UNIFORM_EXPAND` 开/关两态 | 同上 | 厚度语义与基线一致（不因 3D Armor 崩坏） | 同上 | [ ] |
| A5 | 生物（僵尸/骷髅）穿附魔盔甲 | 同上 | 描边跟随 3D 模型外形 | 同上 | [ ] |
| A6 | 既有模组盔甲（GeckoLib/AzureLib/Platform 可取得者，同 A0 说明） | 同上 | 不回归（与 A0 基线一致） | 同上 | [ ] |
| A7 | 日志 | 同上 | `latest.log` 无 `logOutlineFailure` warn / 无 crash（鞘翅/GeckoLib/AzureLib 静默 catch 路径以实机视觉为准） | `run/logs/latest.log` 摘录 | [ ] |
| A8 | 卸载 EMF/ETF/3D Armor 回归 | 移除 3 个 jar | 与 A0 基线一致 | 同上 | [ ] |
| A9 | 静态门禁（若改代码） | — | `compileJava` BUILD SUCCESSFUL + `.\verify.bat` 通过 | 命令输出 | [ ] |
| A10 | 开/关光影双模式验证（铁律 4） | M1/M2 | 各模式下形状与颜色与该模式基线/配置预期一致（不因本任务改变） | 截图 | [ ] |

量化判定：`python tools/analyze_screenshot.py <截图> --color <描边色> --expect outline`（可用时）。

## 5. 风险与回滚
- 测试环境改动（run/mods 增删 jar、iris.properties 临时修改）不影响仓库（`.gitignore` 已忽略 `run/`）；
  结束后恢复原值。
- 基线 HEAD `014e2fa`，工作区已有未提交 v0.3.1 改动（见 §2.5）→ **不得 git revert / 不得丢弃既有改动**；
  回滚 = 仅块级撤销本任务新增/修改的内容（按本任务 diff 精确定位），`Changelog.md` 只在「未发布」段追加。
- 3D Armor 为 ARR、EMF/ETF 为 LGPL-3.0：只做互操作分析（反编译 EMF 仅为理解机制），不复制其代码进本仓库。
- EMF 通用修复（若做）会影响所有 CEM 资源包：只以 3D Armor 验收，其他 CEM 资源包不作为验收门槛但不得破坏
  （以 A0/A8 基线回归兜底）。

## 6. 不在本计划范围
- 1.21.1 不生效的 helmet/chestplate/leggings/boots.jem 槽位命名模型（1.21.9+ 语义）。
- IllagersWearArmor 专用 jem（run/mods 无该模组）。
- 其他 CEM 模组的盔甲模型兼容（若实测发现同样受益/受害再单独立项）。


## 审核结论（轮次 2）

- 审核者：plan-reviewer（独立计划审核）；轮次 1 REJECT（R1-R8）→ 轮次 2 PASS（v2）。
- PASS 范围：仅授权进入阶段 0（基线采集）与阶段 1（实机验证，不改代码）；阶段 2 代码实施前须按 §3 阶段 2 提交「选定方向 + 触及文件 + 铁律自查」修订说明（含 N1 两项：同一 ClientHooks hook、失败降级/可关闭开关）并经批准。
- 必要约束：阶段 0/1 结果写入「实测记录」小节（含 N7 校验输出）并勾选 A0-A10；阶段 2 遵守 §3 阶段 2 强制约束；收尾按 §3 阶段 3（Changelog 未发布段、经验笔记 + check_kb_notes.py、清理测试环境）。
- 审核提示（低严重度，已在 v2 定稿中落实）：N1 阶段 2 补列两条约束；N2 §2.6 elytra 改为待验证；N3 哈希引用改 §2.1/§2.2；N4 M3 口径统一（跳过须说明）；N5 生物穿戴命令改 /item replace entity with + /summon，A0/A6 具体化；N6 A10 期望改为各模式与基线一致；N7 实测记录保留 Get-FileHash 校验输出与 jar 版本/大小。
- 交接与独立证据文件已按授权删除。
