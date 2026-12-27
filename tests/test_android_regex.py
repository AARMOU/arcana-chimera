"""Owner, Dec 19: the app crashed on every start because a Kotlin Regex had an unescaped "}" ("\\{([^}]*)}").
The desktop JVM accepts that; Android's regex engine (ICU) rejects it with PatternSyntaxException. This scans Chimera's
Kotlin overlay and app patches for Regex(...) / toRegex() patterns with a "}" that is not escaped, not inside a [...]
class and not closing a {n,m} quantifier."""
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]


def bad_braces(pattern: str) -> bool:
    i, in_class, quant = 0, False, False
    while i < len(pattern):
        c = pattern[i]
        if c == "\\":
            i += 2
            continue
        if in_class:
            in_class = c != "]"
        elif c == "[":
            in_class = True
        elif c == "{":
            quant = bool(re.match(r"\{\d+(,\d*)?\}", pattern[i:]))
            if not quant:
                return True  # a literal "{" Android also rejects
        elif c == "}":
            if not quant:
                return True
            quant = False
        i += 1
    return False


def kotlin_patterns(text: str):
    # Kotlin string literals passed to Regex(...) or .toRegex(); "\\\\" in source is one backslash in the pattern
    for m in re.finditer(r'Regex\(\s*"((?:[^"\\]|\\.)*)"|"((?:[^"\\]|\\.)*)"\.toRegex\(', text):
        raw = m.group(1) if m.group(1) is not None else m.group(2)
        yield raw.replace("\\\\", "\\"), m.start()


def test_no_android_breaking_regex_in_chimera_kotlin():
    files = list((ROOT / "arcana-overlay").rglob("*.kt")) + list((ROOT / "scripts").glob("patch_*.py"))
    problems = []
    for f in files:
        text = f.read_text(encoding="utf-8", errors="replace")
        for pattern, at in kotlin_patterns(text):
            if bad_braces(pattern):
                problems.append(f"{f.relative_to(ROOT)}:{text.count(chr(10), 0, at) + 1}: {pattern}")
    assert not problems, "Regex patterns Android rejects (escape { and } as \\\\{ \\\\}):\n" + "\n".join(problems)


def test_the_checker_catches_the_dec_19_pattern():
    assert bad_braces(r"\{([^}]*)}")
    assert not bad_braces(r"\{([^}]*)\}") and not bad_braces(r"a{2,3}") and not bad_braces(r"[{}]")
