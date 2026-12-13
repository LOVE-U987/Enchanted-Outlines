# tools/lib —— 本地工具依赖（不入库）

此目录存放体积大、许可证独立或网络拉取不稳定的本地工具依赖，**不提交到 git**（.gitignore 已排除）。

## checkstyle

代码规范门禁（tools/check_lint.py）使用的 all-in-one jar，任一 10.x 版本均可：

```powershell
# 推荐（GitHub Release，跟随重定向）
curl.exe -L -o tools\lib\checkstyle-10.24.0-all.jar `
  https://github.com/checkstyle/checkstyle/releases/download/checkstyle-10.24.0/checkstyle-10.24.0-all.jar

# 校验
java -jar tools\lib\checkstyle-10.24.0-all.jar --version
```

说明：曾尝试经 Gradle 插件解析（build.gradle `id 'checkstyle'`），本机网络下依赖解析
超时（maven.aliyun.com 镜像可用但 Gradle JVM 侧仍拉不到 jar），故改为直调 jar。
许可证：LGPL-2.1（工具本身，不入库不分发，仅本地运行）。
