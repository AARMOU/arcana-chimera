#!/usr/bin/env python3
"""Run locally against two source trees. Never modify either checkout."""
from pathlib import Path
import ast
import hashlib
import json
import subprocess
import sys
import tempfile

HERE = Path(__file__).resolve().parent
CHIMERA = HERE.parents[2]
SCRIPTS = ['scripts/patch_forge_' + s + '.py' for s in ('big_decks', 'lazy_library', 'token_stacks')]
ROOT = 'forge-game/src/main/java/forge/game/'
SA = ROOT + 'staticability/StaticAbilityContinuous.java'
CP = ROOT + 'card/CardProperty.java'
ZONE = ROOT + 'zone/Zone.java'


def require(test, message):
    if not test:
        raise RuntimeError(message)


def assignments(src, name):
    # Only read literal data. No downloaded patch script is executed.
    for item in ast.parse(src).body:
        if isinstance(item, ast.Assign) and getattr(item.targets[0], 'id', '') == name:
            return ast.literal_eval(item.value)
    raise ValueError(name)


def apply(script, sources):
    for path, old, new in assignments(script, 'PATCHES'):
        if path not in sources or new in sources[path]:
            continue
        require(sources[path].count(old) == 1, f'Unexpected source anchor in {path}: {old[:90]}')
        sources[path] = sources[path].replace(old, new)


def read_sources():
    if len(sys.argv) != 3:
        raise SystemExit('Usage: python3 verify.py /path/to/baseline /path/to/forge')
    roots = dict(zip(('chimera', 'forge'), map(Path, sys.argv[1:])))
    files = {}
    for path, target in json.loads((HERE/'sources.json').read_text())['sha256'].items():
        tree, rel = path.split('/', 1)
        contents = (roots[tree]/rel).read_text(encoding='utf-8')
        require(hashlib.sha256(contents.encode()).hexdigest() == target, 'Wrong source revision: '+path)
        files[rel] = contents
    return files


def prepare(files):
    changed = (CHIMERA / SCRIPTS[-1]).read_text(encoding="utf-8")
    compile(changed, SCRIPTS[-1], "exec")
    raw = {name:files[name] for name in (SA, CP, ZONE)}
    for script in SCRIPTS[:-1]:
        apply(files[script], raw)
    original = dict(raw)
    apply(files[SCRIPTS[-1]], original)
    fast = dict(raw)
    apply(changed, fast)
    require(all(fast[k] != original[k] for k in (SA, CP)), 'Missing static optimizations')
    require(fast[ZONE] == original[ZONE], 'Zone implementation should not change')
    again = dict(fast)
    apply(changed, again)
    require(again == fast, 'Non-idempotent token script entries')
    updated = dict(original)
    apply(changed, updated)
    require(updated == fast, 'Cannot upgrade an already patched source')
    print('PASS  Source digests, branch script, target substitutions, repeat, in-place upgrade.', flush=True)
    return original, fast


def between(s, first, last):
    a = s.index(first)
    return s[a:s.index(last, a + len(first))]


def method(s, sig):
    return between(s, '    ' + sig, '\n    }')+'\n    }\n'


def one(s, needle, replacement):
    require(s.count(needle) == 1, 'Bad probe anchor: '+needle[:72])
    return s.replace(needle, replacement)


def selection(s):
    part = s[s.index('    private static final Set<String> LIBRARY_SCANNERS'):s.rindex('\n}')]
    call = 'affectedCards.addAll(forge.game.ChimeraStacks.leadersOnly(() -> game.getCardsIn(ZoneType.Battlefield)));'
    return one(part, call, call.replace('affectedCards.addAll(', 'countedAdd(affectedCards, '))


def property_excerpt(s, patched):
    # Retain the original dispatch for the properties under test. Unknowns fail loudly.
    sig = '    public static boolean cardHasProperty('
    start = '    private static final boolean CHIMERA_SHORT_PROPERTIES' if patched else sig
    body = between(s, start, '        if (property.equals("noName"))')
    body += '        if (false) {\n'
    marker = '        } else if (property.startsWith("'
    for first, last in [('YouCtrl','YourTeamCtrl'), ('YouDontCtrl','OppCtrl'),
                        ('StrictlyOther','ExiledByYou'), ('tapped','faceDown'), ('token','copiedSpell')]:
        body += between(s, marker+first+'"', marker+last+'"')
    return body + '        } else throw new AssertionError("Unmodelled property " + property);\n        return true;\n    }\n'


def generate(out, files, base, new):
    java = {Path(k).stem:v for k,v in files.items() if k.endswith('.java')}
    for name in ('FCollection', 'FCollectionView', 'CardCollection', 'CardCollectionView'):
        src = java[name].replace('package forge.game.card;', 'package probe;\nimport probe.Fixture.Card;')
        (out/(name+'.java')).write_text(src, encoding='utf-8')
    (out/'FCollectionReader.java').write_text(
        'package forge.util.collect; public interface FCollectionReader<T> { void readAll(FCollection<T> c); }\n')
    def methods(name, *signatures):
        return ''.join(method(java[name], sign) for sign in signatures)
    card = between(java['Card'], '    private static final class ParsedRestriction', '    public final boolean isEmblem()')
    card = one(card, '        final ParsedRestriction parsed =', '        validCall();\n        final ParsedRestriction parsed =')
    game = methods('Game', 'public CardCollectionView getCardsIn(final ZoneType zone)',
                   'public final Card getChangeZoneLKIInfo(Card c)')
    game = one(game, 'return getPlayers().getCardsIn(zone);',
               'if (zone == ZoneType.Battlefield) { check(ChimeraStacks.depth > 0, "unscoped snapshot"); meter.boards++; }\n'
               '        return getPlayers().getCardsIn(zone);')
    game = one(game, 'getChangeZoneLKIInfo(Card c) {', 'getChangeZoneLKIInfo(Card c) { meter.lki++;')
    chunks = {
        'BASE': selection(base[SA]), 'NEW': selection(new[SA]),
        'OLDPROP':property_excerpt(base[CP], False), 'NEWPROP':property_excerpt(new[CP], True),
        'OBJECT':methods('GameObject', 'default boolean isValid(final String[] restrictions,'),
        'CARD':card + methods('GameEntity','public final boolean equals(Object o)', 'public final int hashCode()')
                  + methods('Card','public boolean equalsWithGameTimestamp(Card c)', 'public boolean isInZone(final ZoneType zone)'),
        'PREDICATES':methods('CardPredicates','public static Predicate<Card> restriction(final String[] restrictions,',
                            'public static Predicate<Card> inZone(final ZoneType zt)', 'public static Predicate<Card> inZone(final Iterable<ZoneType> zt)',
                            'public static Predicate<Card> phasedIn()'),
        'LISTS':methods('CardLists', 'public static CardCollection getValidCards(Iterable<Card> cardList, String restriction,',
                         'public static CardCollection filter(Iterable<Card> cardList, Predicate<Card> filt)'),
        'FILTER':methods('IterableUtil','public static <T> Iterable<T> filter(Iterable<T> iterable, Predicate<? super T> filter)'),
        'BATTLEFIELD':methods('PlayerZoneBattlefield', 'public final CardCollectionView getCards(final boolean filter)'),
        'LEADERS':method(new[ZONE], 'public final CardCollectionView chimeraLeaders()'),
        'PLAYERS':methods('PlayerCollection','public final CardCollection getCardsIn(ZoneType zone)'),
        'GAME':game, 'TESTS':(HERE/'Cases.in').read_text(encoding='utf-8')
    }
    fixture = (HERE/'Fixture.in').read_text(encoding='utf-8')
    for key, body in chunks.items():
        # Keep compilable names in the reduced environment.
        for ref in ('forge.game.ChimeraStacks', 'forge.game.staticability.StaticAbility', 'forge.game.zone.Zone'):
            body = body.replace(ref, ref.split('.')[-1])
        fixture = one(fixture, '@@'+key+'@@', body)
    (out/'Fixture.java').write_text(fixture, encoding='utf-8')


def main():
    files = read_sources()
    with tempfile.TemporaryDirectory(prefix='arcana-statics-') as work:
        out = Path(work)
        original, fast = prepare(files)
        generate(out, files, original, fast)
        subprocess.run(['java','-m','jdk.compiler/com.sun.tools.javac.Main', '-source','17','-target','17','-Xlint:-options','-encoding','UTF-8',
                        '-d','.', *sorted(p.name for p in out.glob('*.java'))], cwd=out, check=True)
        profile = subprocess.run(['java','-Xmx96m','-ea','-Dchimera.profileStatics=true','-cp','.', 'probe.Fixture'],
                                 cwd=out, check=True, capture_output=True, text=True).stdout.splitlines()
        expected = 'total=64 self=16 broad=16 fallback=32'
        require(len(profile) == 1 and profile[0].endswith(expected), 'Unexpected counters: '+repr(profile))
        print('PASS  Profile alone, original work counts preserved. '+expected, flush=True)
        for direct, props, verify in [(0,0,0),(1,0,0),(0,1,0),(1,1,0),(1,1,1)]:
            flags = ['-Dchimera.'+key+'=true' for key, state in zip(
                ('directStatics','staticProperties','checkStatics'), (direct, props, verify)) if state]
            subprocess.run(['java','-Xmx96m','-ea', *flags, '-cp','.', 'probe.Fixture'], cwd=out, check=True)


if __name__ == '__main__':
    main()
