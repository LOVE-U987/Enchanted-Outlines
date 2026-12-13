"""
知识库笔记 · 格式校验（第 2 层护栏：防止沉淀本身劣化）。

依据《[2026-12-06][AI 规则] 视频「3 个 AI 高手的反常识玩法」蒸馏笔记》：
「知识库笔记格式可加校验脚本（标题、日期、必填段落），防止沉淀本身劣化」。
AI 会大量参考既有笔记，格式劣化的笔记会被当作正确示范复制 —— 在入口处拦截。

校验范围：`C:\\Users\\97128\\Documents\\GitHub\\知识库笔记\\项目经验\\*.md`
（路径不存在或为空时告警退出，不视为门禁失败）。

规则（依据 `.ai/rules/knowledge.md` 与项目经验库使用约定）：
- 文件名必须为《[YYYY-MM-DD][项目名/模组名] 主题》格式，日期合法且不晚于今天；
- 「蒸馏笔记」类（文件名含“蒸馏”）：必须记录来源（链接/出处）与许可证
  （知识.md：引用外部实现须注明来源与许可证）；
- 「BUG 修复」类（文件名含“修复”）：正文须含根因分析（warn 级提示）；
- 禁止入库未经用户验证的猜测：含“猜测待验证”标记的笔记记 warn。

用法：
    python tools/check_kb_notes.py
"""

from __future__ import annotations

import datetime
import os
import re
import sys

TOOLS_DIR = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(TOOLS_DIR)
# 知识库与仓库同级（GitHub\知识库笔记\项目经验\）
KB_DIR = os.path.join(os.path.dirname(ROOT), "知识库笔记", "项目经验")

_FILENAME_RE = re.compile(r"^\[(\d{4}-\d{2}-\d{2})\]\[([^\[\]]+)\]\s*(.+)\.md$")
_DATE_RE = re.compile(r"^\d{4}-\d{2}-\d{2}$")


def check_notes(report) -> None:
    """执行格式校验，结论写入 report（ok/warn/error 接口同 Reporter）。"""
    if not os.path.isdir(KB_DIR):
        report.warn("知识库笔记", f"目录不存在: {KB_DIR}（本机未启用知识库，跳过）")
        return
    files = [fn for fn in os.listdir(KB_DIR) if fn.endswith(".md")]
    if not files:
        report.warn("知识库笔记", f"目录为空: {KB_DIR}")
        return

    today = datetime.date.today()
    errors = warns = 0
    for fn in sorted(files):
        path = os.path.join(KB_DIR, fn)
        m = _FILENAME_RE.match(fn)
        if not m:
            report.error("知识库笔记",
                         "文件名不符合《[YYYY-MM-DD][项目名] 主题》格式", path)
            errors += 1
            continue
        date_s, project, title = m.groups()
        if not _DATE_RE.match(date_s):
            report.error("知识库笔记", f"日期非法: {date_s}", path)
            errors += 1
            continue
        d = datetime.date.fromisoformat(date_s)
        if d > today:
            report.error("知识库笔记", f"日期在未来: {date_s}（今天的日期是 {today}）", path)
            errors += 1
            continue
        if not project.strip() or not title.strip():
            report.error("知识库笔记", "项目名或主题为空", path)
            errors += 1
            continue

        try:
            with open(path, encoding="utf-8", errors="replace") as fh:
                text = fh.read()
        except OSError as exc:
            report.error("知识库笔记", f"读取失败: {exc}", path)
            errors += 1
            continue

        if "蒸馏" in title or "蒸馏" in fn:
            has_source = bool(re.search(r"(来源|出处|Source)[^:\n]{0,8}[:：]", text)) or \
                bool(re.search(r"https?://", text) or re.search(r"(BV[0-9A-Za-z]+|curseforge|modrinth|github\.com)", text, re.I))
            if not has_source:
                report.error("知识库笔记", "蒸馏笔记缺「来源」（链接/出处）", path)
                errors += 1
            has_license = bool(re.search(r"(许可|License|CC0|CC-BY|MIT|Apache|LGPL|GPL|ARR|All Rights)", text, re.I))
            if not has_license:
                report.error("知识库笔记", "蒸馏笔记缺「许可证」记录（知识.md：引用外部实现须注明来源与许可证）", path)
                errors += 1
        if "修复" in title:
            if not re.search(r"根因|原因|Root cause", text):
                report.warn("知识库笔记", "BUG 修复笔记未见「根因」段落（约定：现象→根因→修复→防复发）", path)
                warns += 1
        if re.search(r"猜测.{0,3}待验证|未经\s*验证", text):
            report.warn("知识库笔记", "疑似「未经用户验证的猜测」（知识.md：禁止入库）——请确认已验证或删除该表述", path)
            warns += 1

    if not errors:
        report.ok("知识库笔记", f"{len(files)} 篇笔记格式合规（error 0 · warn {warns}）")


def main() -> int:
    """独立入口。"""
    sys.path.insert(0, TOOLS_DIR)
    import verify_common as vc  # noqa: PLC0415

    vc.enable_utf8_stdout()
    reporter = vc.Reporter(color=vc.supports_color())
    reporter.section("知识库笔记格式校验")
    check_notes(reporter)
    print(reporter.render())
    return reporter.exit_code


if __name__ == "__main__":
    sys.exit(main())
