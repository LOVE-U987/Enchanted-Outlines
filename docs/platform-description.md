# 平台发布说明 · Enchanted Outlines

CurseForge / Modrinth 页面用的素材与流程说明。**本文件不含正文副本**——
正文副本会分叉（本文旧版的配色优先级链就与 `ColorResolver` 不一致过），
现在只留链接、摘要、发布清单。

## 文件分工

| 文件 | 内容 | 怎么改 |
|---|---|---|
| `README.md` | **唯一事实来源**（GitHub + 英文文案基础） | 直接编辑 |
| `docs/platform_body_en.md` | 英文平台正文 | **生成物，不要手改** |
| `docs/platform_body_zh.md` | 中文平台正文 | 手工编辑 |
| `docs/assets/` | 生成图（banner / 对比图 / 厚度阶梯 / logo） | 跑 `tools/promo_art/render_promo.py` |
| `tools/platform_body.py` | README → 英文正文的派生器 | — |

改英文文案 = 改 `README.md`，然后：

```bash
python tools/platform_body.py -o docs/platform_body_en.md
```

派生器只做三件事：剥掉 `<!-- platform:skip -->` 里的仓库专属段落、去掉正文 H1
（平台在正文上方已经显示项目名，再来一遍是重复）、把相对链接改成绝对 URL
（文档走 blob 视图，图片走 raw/，否则图片拿到的是 HTML 页面而不是像素）。
输出含坏链（残留相对路径、图片空 alt、H1 没剔干净）时报错退出。

为什么不用一个 ` ```markdown ` 围栏把正文裹进本文件：内层 ` ```json ` 带 info string
会被当成正文文本，于是 json 块收尾那句裸 ` ``` ` 会**提前关掉外层块**，
后半篇全部裸露渲染。这是实测出来的，不是推测。

中英文正文是两份手写文件，改技术事实时互相看一眼——
目前唯一防漂移的机制是 `--check`（只覆盖英文）。

## 摘要与元信息

**英文 summary**

> Colored outlines for enchanted items — one color per enchantment. Shape comes from the item model itself, not baked textures, so modded items work with no setup. Client-side.

**中文 summary**

> 按附魔给物品上彩色描边。形状由物品模型自身推导，不靠预画贴图，模组物品装上即生效。纯客户端，无服务端与网络包。

摘要里刻意不放"光影下自动纯色保护"这类实现细节——简介栏位置最贵，只放决策依据。

**标签**：Technology、Storage、Utilities（CF 现主分类 424）
**关键词**：`decoration`、`inventory`、`magic`、`client-side`、`shaders`

## 图片清单

### 生成图（`docs/assets/`，脚本产出）

| 文件 | 比例 | 用在 | 证明什么 |
|---|---|---|---|
| `banner_1920x960.jpg` | 2:1 | 中英开篇 | 整体观感 |
| `glint_vs_outline_1920x520.jpg` | 3.7:1 | 「一张图讲完」 | 核心主张，直接看 |
| `thickness_1920x470.jpg` | 4:1 | 形状来源段末 | 厚度是像素、各路径一致 |
| `logo_1024x1024.png` | 1:1 | **仅项目图标** | 故意不进正文 |
| `hero_1920x1080.jpg` | 16:9 | 仅 CF 图库 | 不进正文 |
| `palette_1920x460.jpg` | — | 未使用 | 配色已改用 markdown 表格 |

### 实拍截图（CF 图库直链，无需额外托管）

已嵌入：`1851/182`、`1851/184`（展示框双联对照）、`1926/110`（夜景装备）、
`2101/930`（第一人称持枪）。

未使用、可补：`1853/513`（白天六套盔甲）、`1851/181`、`1851/185`、`2101/931`。
`1851/188` 是 1046×225 窄条，不适合当主视觉。

### 为什么生成图能上传

Modrinth 6.2.a 禁止生成式 AI 图像做图标/横幅/图库/配图，**无披露豁免**。
`docs/assets/` 全部由脚本从 `minecraft-client.jar` 里的 16×16 原版物品贴图算出，
描边用与 `OutlineRenderer` 扁平路径同一套语义（`DIAG_OFFSETS` 四对角平移 + 外缘衰减），
属程序化生成——和 `tools/promo_icon/` 的 Blender 脚本同性质。

页面或仓库里留一句出处即可（`README.md` 结尾已有），这同时是"人工主导"的证据链。

## 还缺的实拍图

1. **鞘翅飞行中**——支撑「逐 cube 自适应」那段，现有素材无飞行状态。
2. **配置界面截图**——正文讲了一整节可定制，一张界面图都没有。

## 发布清单

1. **push `docs/assets/`**（当前未跟踪 → raw 链接 404）。我没有 commit 也没有 push（未获授权）。
   本地测 `raw.githubusercontent.com` 超时是被墙，不影响平台：海外服务器取图，
   `api.github.com` 返回 200、仓库 `public: True` 已验证。
2. **勾披露标记**。文案由我起草，按 Modrinth 6.1.d 属"页面元素用了生成式 AI"，
   需勾 `AI-generated text`；代码若判定为大量 AI 辅助另勾 `AI-generated code`。
   勾了不等于承认模组是 AI 做的——Modrinth 明确允许 AI 辅助、人工主导的项目，
   **不勾被抓到才是下架理由**。我不会写规避检测的措辞或"本文由本人手写"声明。
3. **alt 一个都别删**。Modrinth 图片缺 alt 可直接拒页面（内容规则 2.2）。
4. **图库比例**：Modrinth 强制 2:1（不符会被裁），单图 ≤ 5 MiB；CF 建议 1920×1080，
   图标 1:1 且 ≥ 400×400。**图标必须 PNG**——圆角靠 alpha，转 jpg 会填成黑边。
   传图优先用 `.jpg` 副本（各 ≤ 430 KB），PNG 版贴着 5 MiB 上限。
5. **未发布内容**。工作区里 2026-12-13 的扁平描边改动尚未发布（CF 最新 0.3.0）；
   随 0.3.0 发页面时，该段要回到旧口径。

## 技术事实的出处与已知冲突

正文里的技术描述都指到具体代码位置，方便你逐条核对：

| 正文断言 | 出处 |
|---|---|
| 颜色解析七步优先级 | `outline/ColorResolver.java` 类注释 |
| 配置键名与默认值 | `config/Config.java`（逐个 grep 过存在） |
| 捕获守卫 64 / 16 单位 | `outline/BewlrCapture.java`，`AGENTS.md` 铁律 6.8 |
| TaCZ 需内部注入 | 铁律 6.9 + `mixin/tacz/TaczGunModelMixin` |
| 鞘翅复用盔甲系数 | `ARMOR_INFLATE_PER_THICKNESS` / `ARMOR_REF_DIAG` |

**已确认的文档冲突**（范围外，只记录未修）：`API_README.md` 写"TACZ 枪械、Hazen 物品
主动停用描边"，但 `enableTaczCompat` / `enableHazenCompat` 默认 `true`，
`OutlineRenderer` 注明 2026-09-06 已重启用且有内部注入实现。**该改的是 `API_README.md`**，
两份正文都按代码写"支持且默认开启"。

其余：所有渲染观感结论**未经实机验证**，我读的是代码与 Changelog。
哪条站不住就删哪条，宁可少一个卖点。

## 自检命令

```bash
python tools/platform_body.py -o docs/platform_body_en.md --check   # 英文正文是否与 README 同步
python tools/platform_body_selftest.py                              # 派生器与校验器本身有效
python tools/promo_art/selftest_promo.py                            # 图片算法守卫有效
```

三条都已实测有效，不是摆设：
- `--check`：往生成物里手动加一行 → 报 `STALE` 且 exit 1，还原 → exit 0。另验证连续生成两次结果一致（幂等）。
- `platform_body_selftest.py`：**14 项**，逐项注入该抓的形态并断言真被抓到——
  残留相对链接、图片空 alt、点号路径、全外链图片的合法文档（早期版本误杀过这种）、
  `platform:skip` 剥离、H1 剔除（并区分 H2 与代码块内的 `# 注释`，两者早期都误判过）、
  以及嵌套链接 `[![badge](url)](#anchor)` 的目标识别（第一版正则只扫到 1/3 个锚点）。
- `selftest_promo.py`：2 项，注入“环过粗”与“内部被涂满”两个历史 bug，两个都必须被抓到
  （第一个版本只抓得到前者，因为指标把剪影像素乘掉了）。
