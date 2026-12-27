"""Owner, Dec 13 diagnostics: no picture for "Emblem — Tezzeret, Cruel Captain".

Forge names every emblem "Emblem — <planeswalker>"; Scryfall names it "<planeswalker> Emblem". ChimeraPictures.emblem
searches Scryfall by that name. These checks run the Kotlin regexes over every emblem name in Forge's card scripts.
"""
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "arcana-overlay/app/src/main/java/com/arcanatable/engine/ChimeraPictures.kt"
CARDS = ROOT / "third_party/forge/forge-gui/res/cardsfolder"


def kotlin_regexes():
    text = SRC.read_text(encoding="utf-8")
    body = text[text.index("internal fun emblemBase"):]
    found = re.findall(r'Regex\("((?:[^"\\]|\\.)*)"\)', body)[:2]
    assert len(found) == 2, found
    return [re.compile(f.encode().decode("unicode_escape").encode("latin-1").decode("utf-8")) for f in found]


def emblem_base(name, head, tail):
    m = head.search(name.strip())
    if not m:
        return None
    base = tail.sub("", m.group(1)).strip()
    return base or None


def forge_emblem_names():
    names = set()
    for f in CARDS.rglob("*.txt"):
        for m in re.finditer(r"Name\$ (Emblem[^|]*)", f.read_text(encoding="utf-8", errors="replace")):
            names.add(m.group(1).strip())
    return names


def test_lookup_wired_before_tokens_and_name_lookup():
    text = SRC.read_text(encoding="utf-8")
    assert "?: emblem(name) ?: token(name) ?: com.arcanatable.artByName(name, false)" in text
    assert 't:emblem include:extras' in text


def test_examples():
    head, tail = kotlin_regexes()
    assert emblem_base("Emblem — Tezzeret, Cruel Captain", head, tail) == "Tezzeret, Cruel Captain"
    assert emblem_base("Emblem - Chandra, Torch of Defiance", head, tail) == "Chandra, Torch of Defiance"
    assert emblem_base("Emblem — Davriel, Soul Broker (Offer 5)", head, tail) == "Davriel, Soul Broker"
    assert emblem_base("Emblematic Bird", head, tail) is None
    assert emblem_base("Soldier Token", head, tail) is None


def test_every_forge_emblem_gets_a_scryfall_name():
    if not CARDS.exists():
        import pytest
        pytest.skip("Forge checkout not present")
    head, tail = kotlin_regexes()
    names = forge_emblem_names()
    assert len(names) > 50
    for n in names:
        base = emblem_base(n, head, tail)
        assert base, n
        assert "(" not in base and "—" not in base, (n, base)
