#!/usr/bin/env python3
"""Ищет русские надписи интерфейса, для которых нет перевода в EnDict.kt.

Запуск из корня проекта:  python3 tools/check_i18n.py
Проверяет строки в Text, Chip, Primary, Secondary, Label, Tool, say(...), Segmented(listOf(...))
и присваивания статусов (aiStatus, trStatus, status, msg).
Подстановки вида ${x} и $x приводятся к виду {0}, {1}, как в словаре.
Это эвристика: тексты ИИ, подсказки и журналы сюда не попадают.
"""
import re
import sys
from pathlib import Path

SRC = Path("app/src/main/java/app/kliper")
CYR = re.compile(r"[А-Яа-яЁё]")
STR = r'"((?:[^"\\]|\\.)*)"'
CALLS = re.compile(r"\b(?:Text|Chip|Primary|Secondary|Label|Tool|Toggle|say)\(\s*" + STR)
# Статусы и сообщения, которые потом показываются в интерфейсе
ASSIGN = re.compile(r"\b(?:aiStatus|trStatus|status|msg|res|logMsg)\s*=\s*" + STR)
SEG = re.compile(r"\bSegmented\(\s*listOf\(([^)]*)\)")


def unescape(s: str) -> str:
    return s.replace('\\"', '"').replace("\\n", "\n").replace("\\\\", "\\")


def normalize(s: str) -> str:
    """Подстановки Kotlin превращаем в {0}, {1}."""
    n = [0]

    def rep(_m):
        k = n[0]
        n[0] += 1
        return "{" + str(k) + "}"

    return re.sub(r"\$\{[^}]*\}|\$[A-Za-z_][A-Za-z_0-9]*", rep, s)


def dictionary() -> set:
    text = (SRC / "EnDict.kt").read_text(encoding="utf-8")
    keys = set()
    for m in re.finditer(r'm\["((?:[^"\\]|\\.)*)"\]\s*=', text):
        keys.add(unescape(m.group(1)))
    return keys


def main() -> int:
    keys = dictionary()
    missing = {}
    for f in sorted(SRC.glob("*.kt")):
        if f.name in ("EnDict.kt", "I18n.kt"):
            continue
        text = f.read_text(encoding="utf-8")
        found = []
        for m in CALLS.finditer(text):
            found.append(m.group(1))
        for m in ASSIGN.finditer(text):
            found.append(m.group(1))
        for m in SEG.finditer(text):
            found += re.findall(STR, m.group(1))
        for raw in found:
            if not CYR.search(raw):
                continue
            s = normalize(unescape(raw)).strip()
            if s in ("Русский",) or "Regex(" in s:
                continue  # название языка показывается как есть; обрывок сложного шаблона
            if s in keys or raw in keys:
                continue
            # цифры и единицы: "30 с", "5 мин" покрывает правило единиц
            if re.fullmatch(r"[\d{}\s.,+−-]*\s*(с|мин|мс|ч|кб|мб|px|%)?", s):
                continue
            missing.setdefault(f.name, set()).add(s)
    total = sum(len(v) for v in missing.values())
    for name, items in missing.items():
        print(f"== {name} ({len(items)})")
        for s in sorted(items):
            print("   ", s)
    print(f"\nБез перевода: {total}")
    return 1 if total else 0


if __name__ == "__main__":
    sys.exit(main())
