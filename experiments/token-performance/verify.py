#!/usr/bin/env python3
"""Offline lab and source checks. No Android build, downloads, or checkout writes."""
import argparse
import json
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile

HERE = Path(__file__).resolve().parent
REPO = HERE.parents[1]
BASE = 'd3471ea325a12183d694d2decb0144d870244d5f'
HOST = 'forge-host/src/main/java/org/arcanachimera/forgehost/ArcanaForgeHost.java'
SUITES = ('action-scan', 'static-scan', 'ai-combat')


def run(*args, cwd=HERE):
    subprocess.run(args, check=True, cwd=cwd)


def baseline(folder):
    # Read just the pinned files. A separate checkout can also be passed to --base.
    paths = {HOST}
    for suite in ('ai-combat', 'static-scan'):
        manifest = json.loads((HERE/suite/'sources.json').read_text(encoding='utf-8'))
        if manifest['Chimera'] != BASE:
            raise ValueError('Unexpected baseline for '+suite)
        paths.update(k.split('/', 1)[1] for k in manifest['sha256'] if k.startswith('chimera/'))
    for path in sorted(paths):
        dst = folder/path
        dst.parent.mkdir(parents=True, exist_ok=True)
        data = subprocess.check_output(['git', 'show', BASE+':'+path], cwd=REPO)
        dst.write_bytes(data)
    return folder


def labs(folder, base):
    token = folder/'token-lab'
    clue = folder/'clue-lab'
    for work in (token, clue):
        shutil.copytree(HERE/work.name, work)
    for work in (token, clue):
        classes = work/'classes'
        classes.mkdir()
        run('java', '-m', 'jdk.compiler/com.sun.tools.javac.Main', '-source', '17',
            '-target', '17', '-Xlint:-options', '-encoding', 'UTF-8', '-d', classes,
            *sorted((work/'src').glob('*.java')), cwd=work)
    run('java', '-Xmx32m', '-cp', 'classes', 'TokenLab', cwd=token)
    run(sys.executable, '-B', 'src/build.py', cwd=token)
    run('node', '--max-old-space-size=64', 'src/test.js', 'classes', cwd=token)
    run('node', 'src/ui-test.js', cwd=token)
    for n in (500, 6734898):
        run('java', '-Xmx32m', '-cp', 'classes', 'org.arcanachimera.forgehost.ClueDemo', str(n), cwd=clue)
    if base:
        run(sys.executable, '-B', 'test/extract.py', base/HOST, cwd=clue)
        for f in ('measurements.json', 'fixtures.json'):
            rel = Path('clue-lab/results')/f
            if json.loads((folder/rel).read_text()) != json.loads((HERE/rel).read_text()):
                raise ValueError('Clue example differs from the pinned host fixture in '+f)
    run(sys.executable, '-B', 'test/build.py', cwd=clue)
    run('node', 'test/consumer.js', cwd=clue)
    run('node', 'test/buttons.js', cwd=clue)
    for rel in ('token-lab/Arcana-Token-Lab.html', 'clue-lab/Arcana-Clue-Lab.html'):
        if (HERE/rel).read_text(encoding='utf-8') != (folder/rel).read_text(encoding='utf-8'):
            raise ValueError('Rebuild the offline example '+rel)
    print('PASS  Both standalone labs match their sources.', flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--forge', type=Path, help='run the three comparisons with a pinned Forge source tree')
    parser.add_argument('--base', type=Path, help='optional original Chimera source tree if Git history is unavailable')
    args = parser.parse_args()
    with tempfile.TemporaryDirectory(prefix='chimera-token-tests-') as tmp:
        work = Path(tmp)
        base = args.base.resolve() if args.base else None
        if args.forge and not base:
            base = baseline(work/'base')
        labs(work, base)
        if args.forge:
            run(sys.executable, '-B', HERE/'token-lab/check_gate.py',
                REPO/'scripts/patch_forge_token_stacks.py', args.forge.resolve())
            for suite in SUITES:
                print('Checking '+suite, flush=True)
                run(sys.executable, '-B', HERE/suite/'verify.py', base, args.forge.resolve())
        else:
            print('Labs only. Supply --forge for the host and Forge comparisons.')


if __name__ == '__main__':
    main()
