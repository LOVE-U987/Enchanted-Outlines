# compat-libs — 第三方模组编译期依赖

本目录存放**编译期专用**的第三方模组发行 jar(当前:TACZ)。约定:

- **仅 `compileOnly`**:用于编译 TaCZ 专项 mixin(`mixin/tacz/`)与走查算法
  (`outline/TaczGunOutline`)对 TaCZ 类型的直接引用。
- **不打包、不分发**:构建产物不含这些 jar;运行时由玩家环境自带对应模组。
- **不入库**:目录已被 `.gitignore` 忽略(仅本 README 入库)。新环境克隆后需手动放入
  对应 jar 才能编译,例如:

  ```
  compat-libs/tacz-neoforge-1.21.1-1.1.8-hotfix-r6.jar
  ```

- build.gradle 以 `fileTree(dir: 'compat-libs', include: ['tacz*.jar'])` 方式引用,
  版本升级只需替换文件,无需改构建脚本。
- 许可备注:TACZ 为 GPL3 / CC BY-NC-ND 4.0。本模组只通过 Mixin 注入与其互操作,
  不复制其代码、不重新分发其 jar。
