"""Owner, Dec 5: Rulebreaker - the reader's patterns (taken from ChimeraRulebreaker.kt) against the eight real cards."""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
SRC = (ROOT / "arcana-overlay/app/src/main/java/com/arcanatable/ChimeraRulebreaker.kt").read_text(encoding="utf-8")

# Oracle text as in Forge 2.0.16 (forge-gui/res/cardsfolder), first line = the Rulebreaker.
ORACLES = ['Rulebreaker — A deck with this commander can have any land cards.\\nWhenever Grizzlegom attacks, create a 1/1 white Soldier creature token for each Plains you control. Draw a card for each Island you control. Each opponent loses 1 life for each Swamp you control. Put a +1/+1 counter on Grizzlegom for each Mountain you control. You gain 1 life for each Forest you control.', 'Rulebreaker — A deck with this commander can have creature cards with mana value 7 or greater of any color identity and any basic land cards.\\nWhenever a creature you control with mana value 7 or greater attacks, double its power and toughness until end of turn.', 'Rulebreaker — A deck with this commander can have Angel cards of any color identity and any basic land cards.\\nFlying\\nWhenever Seluma deals combat damage to a player, return target Angel creature card from your graveyard to the battlefield.', 'Rulebreaker — A deck with this commander can have artifact creature and Equipment cards of any color identity and any basic land cards.\\nWhenever you cast an artifact creature or Equipment spell, you may copy that spell. Do this only once each turn. (The copy becomes a token.)', 'Rulebreaker — A deck with this commander can have Aura cards of any color identity and any basic land cards.\\n+1: Add one mana of any color. When you spend this mana to cast an Aura spell this turn, create a 1/1 red Gremlin creature token.\\n−3: Discard your hand, then draw cards equal to twice the number of Auras you control. For each Aura attached to you, attach it to an opponent of your choice.\\nThe Unluckiest Planeswalker can be your commander.', "Rulebreaker — If Tolabow, Loch Rascal is your commander, the color identity of instant and sorcery cards in your deck can include one color of your choice not in your commander's color identity, and your deck can have any basic land cards.\\nWhenever you cast an instant or sorcery spell, create a 1/1 blue and red Otter creature token with prowess. (Whenever you cast a noncreature spell, it gets +1/+1 until end of turn.)", 'Rulebreaker — A deck with this commander can have Phyrexian cards of any color identity and any basic land cards.\\nPhyrexian creatures you control have menace and lifelink.', 'Rulebreaker — A deck with this commander has no maximum deck size.\\n{3}, {T}: You draw a card and gain 1 life. This ability costs {3} less to activate if you had 200 or more cards in your starting deck.']


def kotlin_regex(name):
    m = re.search(r'private val %s = Regex\("((?:[^"\\]|\\.)*)"' % name, SRC)
    assert m, name
    return re.compile(m.group(1).encode().decode("unicode_escape").encode("latin-1").decode("utf-8"), re.I if name == "RULE" else 0)


RULE, GROUP, EXTRA, MV, SPLIT, SPLIT_TYPES = (kotlin_regex(n) for n in ("RULE", "GROUP", "EXTRA", "MANA_VALUE", "SPLIT", "SPLIT_TYPES"))


def read(oracle):
    out = {"noMax": False, "anyLand": False, "anyBasic": False, "groups": [], "extra": None, "unknown": []}
    for m in RULE.finditer(oracle.replace("\\n", "\n")):
        t = m.group(1).strip().lower().rstrip(".")
        known = False
        if "no maximum deck size" in t: out["noMax"] = known = True
        if "can have any land cards" in t: out["anyLand"] = known = True
        if "any basic land cards" in t: out["anyBasic"] = known = True
        g = GROUP.search(t)
        if g:
            for part in [p.strip() for p in SPLIT.split(g.group(1)) if p.strip()]:
                mv = MV.search(part)
                words = [w for w in MV.sub(" ", part).split(" ") if w.strip() and w not in ("cards", "card")]
                out["groups"].append((words, int(mv.group(1)) if mv else None)); known = True
        e = EXTRA.search(t)
        if e:
            out["extra"] = ([p for p in SPLIT_TYPES.split(e.group(1)) if p], e.group(2)); known = True
        if not known: out["unknown"].append(t)
    return out


class RulebreakerReaderTests(unittest.TestCase):
    def test_eight_cards(self):
        r = [read(o) for o in ORACLES]
        grizzlegom, maular, seluma, everforger, unlucky, tolabow, valko, whtz = r
        self.assertTrue(grizzlegom["anyLand"])
        self.assertEqual(maular["groups"], [(["creature"], 7)]); self.assertTrue(maular["anyBasic"])
        self.assertEqual(seluma["groups"], [(["angel"], None)])
        self.assertEqual(everforger["groups"], [(["artifact", "creature"], None), (["equipment"], None)])
        self.assertEqual(unlucky["groups"], [(["aura"], None)])
        self.assertEqual(tolabow["extra"], (["instant", "sorcery"], "one")); self.assertTrue(tolabow["anyBasic"])
        self.assertEqual(valko["groups"], [(["phyrexian"], None)])
        self.assertTrue(whtz["noMax"]); self.assertFalse(whtz["anyBasic"])
        self.assertTrue(all(not x["unknown"] for x in r))

    def test_unknown_wording_is_reported(self):
        self.assertTrue(read("Rulebreaker \u2014 A deck with this commander can have four copies of each card.")["unknown"])

    def test_no_rulebreaker(self):
        self.assertEqual(read("Flying\\nWhen this enters, draw a card."), read(""))

    def test_build_and_overlay_wiring(self):
        build = (ROOT / "scripts/build_arcana_forge_apk.sh").read_text(encoding="utf-8")
        self.assertLess(build.index("patch_card_marks.py"), build.index("patch_rulebreaker.py"))
        imp = (ROOT / "arcana-overlay/app/src/main/java/com/arcanatable/ChimeraDeckImport.kt").read_text(encoding="utf-8")
        self.assertNotIn("1..99)", imp)


if __name__ == "__main__":
    unittest.main()
