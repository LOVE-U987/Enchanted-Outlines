# 第三方模组编译依赖（不入库）

本目录存放**编译期**需要的第三方模组 jar。它们**不随仓库分发**（`.gitignore` 已排除
`compat-libs/`），运行时也不需要本模组携带 —— 玩家环境自行安装对应模组即可。

## 为什么不入库

- 体积：TaCZ 的 jar 约 65 MB，第三方模组 jar 不应由本仓库二次分发；
- 许可：第三方模组各自遵循其许可协议，重新分发需遵守原始授权。

## TaCZ（Timeless & Classics: Zero）

`forge-1.20.1` 构建需要它做**编译期**依赖（`compileOnly`）：本模组的 TaCZ 兼容层
（`mixin/tacz/TaczGunModelMixin`、`outline/TaczGunOutline`）直接引用 TaCZ 的公开类型。

缺失时 `compileJava` 会报「找不到 com.tacz.* 类」。

### 获取方式

从 Modrinth 下载（项目 `timeless-and-classics-zero`，1.20.1 / Forge 分支）：

- 版本：`1.2.0-hotfix`
- 文件名：`tacz-forge-1.20.1-1.2.0-hotfix.jar`
- 直链：
  `https://cdn.modrinth.com/data/SzzJttH8/versions/4yAbMXbz/tacz-forge-1.20.1-1.2.0-hotfix.jar`

放入本目录后即可正常编译：

```bat
mkdir forge-1.20.1\compat-libs
curl -L -o forge-1.20.1\compat-libs\tacz-forge-1.20.1-1.2.0-hotfix.jar ^
  https://cdn.modrinth.com/data/SzzJttH8/versions/4yAbMXbz/tacz-forge-1.20.1-1.2.0-hotfix.jar
```

CI（`.github/workflows/build.yml` 的 `build-forge-1_20_1` job）已内置同样的下载步骤。

### 兼容性说明

TaCZ **不存在时本模组照常工作** —— TaZC 兼容层由独立的 mixin 配置
（`enchanted_outlines.tacz.mixins.json` + `TaczMixinPlugin`）控制，插件在 TaCZ 不在
类路径时整体跳过该配置内的 mixin，不会导致加载失败。
