"""
Enchanted Outlines · Checkstyle 门禁（确定性代码检查，第 2 层护栏）。

依据《[2026-12-06][AI 规则] 视频「3 个 AI 高手的反常识玩法」蒸馏笔记》差距第三节：
把 code-style.md 中可机械判定的规范（50 行方法 / 命名 / 未用 import / TODO 残留）
从自然语言细则移到 lint 强制 ——「提醒变护栏」。

实现方式：直调 tools/lib/checkstyle-*-all.jar（构建期 Gradle 依赖解析在本机网络
下超时不可用；all-in-one jar 一次下载，离线可跑，秒级完成）。
规则：config/checkstyle/checkstyle.xml（MethodLength 存量基线见 suppressions.xml）。

用法：
    python tools/check_lint.py            # 全量扫描
    python tools/check_lint.py --json     # 供 verify.py / CI 消费

退出码：存在 ERROR 违规返回 1（阻塞门禁）；WARN 不阻塞。
"""

from __future__ import annotations

import argparse
import glob
import json
import os
import re
import subprocess
import sys

TOOLS_DIR = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(TOOLS_DIR)
CONFIG = os.path.join(ROOT, "config", "checkstyle", "checkstyle.xml")
SCAN_DIRS = [os.path.join(ROOT, "src", "main", "java"), os.path.join(ROOT, "common", "src", "main", "java")]

# checkstyle 输出行（默认布局）：
# [ERROR] <abs path>:<line>:<col>: <中文消息> [RuleName]
_LINE_RE = re.compile(r"^\[(?P<level>ERROR|WARN|INFO)\] (?P<path>.+?):(?P<line>\d+)(?::\d+)?: (?P<msg>.+) \[(?P<rule>\w+)\]$")


def find_jar() -> str | None:
    """定位 tools/lib 下的 checkstyle all-in-one jar（任一版本）。"""
    jars = sorted(glob.glob(os.path.join(TOOLS_DIR, "lib", "checkstyle-*-all.jar")))
    return jars[-1] if jars else None


def collect_sources() -> list[str]:
    """收集全部待检 .java 文件（存在才返回）。"""
    files: list[str] = []
    for d in SCAN_DIRS:
        for dirpath, _dirnames, filenames in os.walk(d):
            for fn in filenames:
                if fn.endswith(".java"):
                    files.append(os.path.join(dirpath, fn))
    return sorted(files)


def run_lint() -> tuple[list[dict], list[str]]:
    """执行 checkstyle。

    :return: (违规列表 [{level, rule, file, line, msg}], 环境错误消息列表)
    """
    jar = find_jar()
    if jar is None:
        return [], ["tools/lib 下没有 checkstyle-*-all.jar —— 见 tools/lib/README.md 的下载命令"]
    sources = collect_sources()
    if not sources:
        return [], ["未找到任何 .java 源文件（src/main/java 与 common/src/main/java 均不存在）"]
    env = dict(os.environ, config_loc=os.path.join(ROOT, "config", "checkstyle"))
    cmd = ["java", f"-Dconfig_loc={env['config_loc']}", "-jar", jar,
           "-c", CONFIG, *sources]
    try:
        proc = subprocess.run(cmd, capture_output=True, text=True, encoding="utf-8",
                              errors="replace", env=env, cwd=ROOT, timeout=120)
    except FileNotFoundError:
        return [], ["找不到 java 可执行文件 —— JDK 21 未安装或不在 PATH"]
    except subprocess.TimeoutExpired:
        return [], ["checkstyle 执行超时（>120s）"]

    findings: list[dict] = []
    for line in (proc.stdout or "").splitlines():
        m = _LINE_RE.match(line.strip())
        if m:
            findings.append({
                "level": m.group("level").lower(),
                "rule": m.group("rule"),
                "file": os.path.relpath(m.group("path"), ROOT),
                "line": int(m.group("line")),
                "msg": m.group("msg"),
            })
    errors: list[str] = []
    if proc.returncode not in (0, 1):  # 0=干净 1=有违规；其余是执行失败
        errors.append(f"checkstyle 异常退出（code={proc.returncode}）：{(proc.stderr or proc.stdout or '')[:500]}")
    return findings, errors


def main(argv: list[str] | None = None) -> int:
    """独立入口：打印结果，违规 ERROR 返回 1。"""
    parser = argparse.ArgumentParser(prog="check_lint", description="Checkstyle 代码规范门禁")
    parser.add_argument("--json", action="store_true", help="输出 JSON")
    args = parser.parse_args(argv)

    findings, errors = run_lint()
    if args.json:
        print(json.dumps({"findings": findings, "errors": errors,
                          "ok": not errors and not any(f["level"] == "error" for f in findings)},
                         ensure_ascii=False, indent=2))
    else:
        for e in errors:
            print(f"[error] {e}")
        for f in findings:
            print(f"[{f['level']}] {f['rule']} {f['file']}:{f['line']}: {f['msg']}")
        n_err = sum(1 for f in findings if f["level"] == "error")
        n_warn = sum(1 for f in findings if f["level"] == "warn")
        if not errors:
            print(f"checkstyle: 错误 {n_err} · 告警 {n_warn}（源文件 {len(collect_sources())} 个）")
    return 1 if errors or any(f["level"] == "error" for f in findings) else 0


if __name__ == "__main__":
    sys.exit(main())
