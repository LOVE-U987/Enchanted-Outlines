"""
Enchanted Outlines · Mixin 目标存在性校验（「提醒变护栏」，第 2 层）。

依据《[2026-12-06][AI 规则] 视频「3 个 AI 高手的反常识玩法」蒸馏笔记》：
「Mixin 目标存在性校验可自动化（先查源码再注入）」。Mixin 目标在版本升级后
签名变化 → 注入静默失效（全局 AGENTS.md 常见坑第 2 条），此检查把
「注入前先读源码确认」从纪律变成门禁。

校验逻辑（按可判定性分级）：
- target 类在本仓库源码内 → 目标方法/字段必须存在，缺失记 **error**；
- target 类能在 compat-libs/（compileOnly 依赖 jar，如 TaCZ）中找到
  → 用 javap 提取成员签名比对，缺失记 **error**（升级后过期的 mixin 在此暴露）；
- 其余（原版/NeoForge 类，源码不在仓库）→ 记 **warn**（可查范围外，不阻塞；
  这类目标由编译期 Mojang mappings 与实机验证兜底）。

用法：
    python tools/check_mixins.py
"""

from __future__ import annotations

import json
import os
import re
import subprocess
import sys
import zipfile

TOOLS_DIR = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(TOOLS_DIR)
SRC_DIRS = [os.path.join(ROOT, "src", "main", "java"), os.path.join(ROOT, "common", "src", "main", "java")]
RESOURCES_DIR = os.path.join(ROOT, "src", "main", "resources")
COMPAT_LIBS = os.path.join(ROOT, "compat-libs")

#: 支持 method= 目标的注入注解（method 属性语义一致）
INJECTION_ANNOTATIONS = ("Inject", "Redirect", "ModifyArg", "ModifyArgs",
                         "ModifyVariable", "ModifyConstant", "WrapOperation")

_ANNOT_RE = re.compile(r"@(\w+)\s*(\(\s*(.*?)\s*\))?\s*(?=\n\s*(?:@\w+|private|public|protected|static|final|abstract))",
                       re.DOTALL)
_MIXIN_RE = re.compile(r"@Mixin\s*\((.*?)\)\s*(?:public\s+)?(?:abstract\s+)?(?:class|interface)\s+(\w+)", re.DOTALL)
_METHOD_DECL_RE = re.compile(r"(?:private|public|protected)[\w\s<>\[\],?]*\s(\w+)\s*\(")


def _read(path: str) -> str:
    """读源文件（UTF-8，容忍 BOM）。"""
    with open(path, encoding="utf-8", errors="replace") as fh:
        return fh.read()


def _find_source(fqn: str) -> str | None:
    """按 FQN 在仓库源码中定位类文件。"""
    rel = fqn.replace(".", "/") + ".java"
    for d in SRC_DIRS:
        p = os.path.join(d, rel)
        if os.path.isfile(p):
            return p
    return None


class _JarIndex:
    """compat-libs jar 的类名 → jar 路径索引（惰性构建，一次会话复用）。"""

    def __init__(self) -> None:
        self._map: dict[str, str] | None = None

    def _build(self) -> dict[str, str]:
        result: dict[str, str] = {}
        if not os.path.isdir(COMPAT_LIBS):
            return result
        for fn in sorted(os.listdir(COMPAT_LIBS)):
            if not fn.endswith(".jar"):
                continue
            jar = os.path.join(COMPAT_LIBS, fn)
            try:
                with zipfile.ZipFile(jar) as zf:
                    for name in zf.namelist():
                        if name.endswith(".class") and "$" not in os.path.basename(name):
                            result.setdefault(name[:-6], jar)  # 外部类沿用外层类
            except (OSError, zipfile.BadZipFile):
                continue
        return result

    def jar_of(self, fqn: str) -> str | None:
        """返回包含该类的 jar 路径；找不到返回 None。"""
        if self._map is None:
            self._map = self._build()
        return self._map.get(fqn.replace(".", "/"))


_jars = _JarIndex()


def _javap_exe() -> str | None:
    """定位 javap（PATH → JAVA_HOME → 常见 JDK 安装位 → java 同目录）。"""
    import shutil  # noqa: PLC0415

    found = shutil.which("javap")
    if found:
        return found
    candidates = [
        os.path.join(os.environ.get("JAVA_HOME", ""), "bin", "javap.exe"),
        r"C:\Program Files\Java\jdk-21\bin\javap.exe",
    ]
    java = shutil.which("java")
    if java:
        candidates.insert(0, os.path.join(os.path.dirname(os.path.abspath(java)), "javap.exe"))
    for c in candidates:
        if c and os.path.isfile(c):
            return c
    return None


def _javap_members(fqn: str, jar: str) -> set[str] | None:
    """javap 提取 jar 内类的全部成员名（字段 + 方法）。"""
    javap = _javap_exe()
    if javap is None:
        return None
    cmd = [javap, "-p", "-classpath", jar, fqn]
    try:
        proc = subprocess.run(cmd, capture_output=True, text=True, errors="replace", timeout=60)
    except (OSError, subprocess.TimeoutExpired):
        return None
    if proc.returncode != 0:
        return None
    members: set[str] = set()
    for line in proc.stdout.splitlines():
        line = line.strip()
        m = re.search(r"\b(\w+)\s*\(", line)  # 方法
        if m:
            members.add(m.group(1))
        else:
            fm = re.match(r"[\w<>[\],. ?]+\s(\w+)\s*(;|=)", line)  # 字段
            if fm:
                members.add(fm.group(1))
    return members


def _imports(text: str) -> dict[str, str]:
    """提取 import 表：简单名 → FQN（不含通配符）。"""
    out: dict[str, str] = {}
    for m in re.finditer(r"^\s*import\s+(?:static\s+)?([\w.]+)\s*;", text, re.MULTILINE):
        fqn = m.group(1)
        out.setdefault(fqn.rsplit(".", 1)[-1], fqn)
    return out


def _target_of(mixin_text: str) -> str | None:
    """提取 @Mixin 目标类 FQN（.class 引用或 targets = "..." 字符串）。"""
    m = _MIXIN_RE.search(mixin_text)
    if not m:
        return None
    payload = m.group(1)
    s = re.search(r'targets\s*=\s*"([^"]+)"', payload)
    if s:
        return s.group(1)
    c = re.search(r"([\w.]+)\.class", payload)
    if c:
        ref = c.group(1)
        if "." in ref:
            return ref
        # 简单名：经 import 表转 FQN
        return _imports(mixin_text).get(ref)
    return None


def _targets_in_annotation(annotation: str) -> list[tuple[str, int]]:
    """从注解体提取 (方法名, 该注解在文件中的行号)；method= 可含描述符与多个名。"""
    names: list[tuple[str, int]] = []
    for m in re.finditer(r'method\s*=\s*"([^"]+)"', annotation):
        for one in m.group(1).split(","):
            one = one.strip()
            if not one:
                continue
            name = one.split("(", 1)[0].split("<", 1)[0].strip()
            if name:
                names.append((name, 0))
    return names


def _annotated_blocks(text: str) -> list[tuple[str, str]]:
    """粗切注解块：返回 [(注解体含 @Shadow 的原文片段, 行号)]。

    按 `@Xxx(` 逐个定位，注解体取到下一个注解/修饰符为止；足够覆盖本仓库
    简单排版（每个注入注解独立块），无需完整 Java 解析。
    """
    results: list[tuple[str, int]] = []
    for m in re.finditer(r"@\w+\s*\(", text):
        # 从 @ 开始向后扫描到平衡的右括号
        depth = 0
        i = m.start()
        while i < len(text):
            if text[i] == "(":
                depth += 1
            elif text[i] == ")":
                depth -= 1
                if depth == 0:
                    break
            i += 1
        line = text.count("\n", 0, m.start()) + 1
        results.append((text[m.start():i + 1], line))
    return results


def _shadow_member_names(text: str) -> list[str]:
    """提取 @Shadow 声明的字段/方法名（@Shadow 修饰符行内的标识符）。"""
    names: list[str] = []
    for m in re.finditer(r"@Shadow[\s\S]{0,200}?(?:;|\))", text):
        seg = m.group(0)
        if "(" in seg:
            dm = _METHOD_DECL_RE.search(seg)
            if dm:
                names.append(dm.group(1))
        else:
            fm = re.search(r"[\w<>[\],. ?]+\s(\w+)\s*(?:=|;)", seg)
            if fm:
                names.append(fm.group(1))
    return names


def check_all(report) -> None:
    """执行全部 mixin 目标存在性检查，结论写入 report（ok/warn/error 接口同 Reporter）。"""
    # 1. 收集 mixins.json 声明的 mixin 类
    declared: list[tuple[str, str, str]] = []  # (config, className, javaPath)
    cfgs = [fn for fn in os.listdir(RESOURCES_DIR) if fn.endswith(".mixins.json")]
    if not cfgs:
        report.error("mixin 目标", f"{RESOURCES_DIR} 下无 *.mixins.json")
        return
    for cfg in cfgs:
        path = os.path.join(RESOURCES_DIR, cfg)
        try:
            data = json.loads(_read(path))
        except (OSError, json.JSONDecodeError) as exc:
            report.error("mixin 目标", f"{cfg} 解析失败: {exc}", path)
            continue
        package = data.get("package", "")
        for section in ("mixins", "client", "server"):
            for name in data.get(section, []):
                fqn = f"{package}.{name}"
                src = _find_source(fqn)
                if src is None:
                    report.error("mixin 目标", f"{cfg} 声明了 {name} 但源文件缺失", path)
                else:
                    declared.append((cfg, name, src))
    if report.has_error:
        return

    # 2. 逐 mixin 校验目标与注入点
    checked_own = checked_jar = external = 0
    externals: list[str] = []
    for _cfg, name, src in declared:
        text = _read(src)
        target = _target_of(text)
        if target is None:
            report.warn("mixin 目标", f"{name}: 未解析到 @Mixin 目标类，请人工确认", src)
            continue

        members: set[str] | None = None
        if _find_source(target) is not None:
            members = _members_from_source(_find_source(target))
            checked_own += 1
            origin = "仓库源码"
        else:
            jar = _jars.jar_of(target)
            if jar:
                members = _javap_members(target, jar)
                checked_jar += 1
                origin = os.path.relpath(jar, ROOT)
            else:
                external += 1
                externals.append(name)
                continue
        if members is None:
            report.warn("mixin 目标", f"{name} → {target}: 成员提取失败，请人工确认", src)
            continue

        expect = list(_shadow_member_names(text))
        for block, _line in _annotated_blocks(text):
            head = block.split("(", 1)[0]
            if any(anno in head for anno in INJECTION_ANNOTATIONS) or "Accessor" in head or "Invoker" in head:
                expect.extend(n for n, _ in _targets_in_annotation(block))
        missing = [n for n in expect if n not in members]
        if missing:
            report.error("mixin 目标",
                         f"{name} → {target}: 目标不存在 {sorted(set(missing))}（{origin}）—— "
                         "版本升级签名变化，注入会静默失效，先读源码再注入", src)
        else:
            report.ok("mixin 目标", f"{name} → {target}: {len(set(expect))} 个注入目标全部存在"
                      f"（{origin}）", src)

    if externals:
        report.warn("mixin 目标",
                    f"{external} 个 mixin 指向原版/NeoForge 类，超出可查范围"
                    "（由 mappings 编译与实机验证兜底）：" + ", ".join(externals))
    report.ok("mixin 目标",
              f"可验证覆盖：仓库源码 {checked_own} + compat-libs javap {checked_jar}；"
              f"范围外 {external}（warn）")


def _members_from_source(path: str) -> set[str]:
    """从仓库源码提取类的方法与字段名（regex 近似，足够成员存在性比对）。"""
    text = _read(path)
    members: set[str] = set()
    for m in _METHOD_DECL_RE.finditer(text):
        members.add(m.group(1))
    for m in re.finditer(r"(?:private|public|protected|static|final)\s+(?:[\w<>[\],.?]+\s+)+(\w+)\s*(?:=|;)",
                         text):
        members.add(m.group(1))
    return members


def main() -> int:
    """独立入口。"""
    sys.path.insert(0, TOOLS_DIR)
    import verify_common as vc  # noqa: PLC0415

    vc.enable_utf8_stdout()
    reporter = vc.Reporter(color=vc.supports_color())
    reporter.section("mixin 目标存在性校验")
    check_all(reporter)
    print(reporter.render())
    return reporter.exit_code


if __name__ == "__main__":
    sys.exit(main())
