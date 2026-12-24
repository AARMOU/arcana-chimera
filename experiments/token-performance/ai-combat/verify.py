#!/usr/bin/env python3
"""Offline extraction and differential test. All writes are in a temporary directory."""
import ast
import hashlib
import json
from pathlib import Path
import subprocess
import sys
from tempfile import TemporaryDirectory

HERE = Path(__file__).resolve().parent
CHIMERA = HERE.parents[2]
AI = 'forge-ai/src/main/java/forge/ai/'
COMBAT = AI+'ComputerUtilCombat.java'
BLOCK = AI+'AiBlockController.java'
PLAN = AI+'simulation/AssaultCombatPlan.java'
GAME = 'forge-game/src/main/java/forge/game/'
STATIC = GAME+'staticability/StaticAbilitySources.java'
STEPS = ['scripts/patch_forge_'+s+'.py' for s in
         ('storm_speed','ai_combat_speed','ai_board_speed','token_stacks','upstream_ai_speed')]


def require(condition, message):
    if not condition:
        raise RuntimeError(message)


def read_parts():
    if len(sys.argv) != 3:
        raise SystemExit('Usage: python3 verify.py /path/to/baseline /path/to/forge')
    roots = {'chimera':Path(sys.argv[1]), 'forge':Path(sys.argv[2])}
    result = {}
    for path,digest in json.loads((HERE/'sources.json').read_text(encoding='utf8'))['sha256'].items():
        repo,name=path.split('/',1)
        raw=(roots[repo]/name).read_text(encoding='utf8')
        require(hashlib.sha256(raw.encode()).hexdigest()==digest,'Source version mismatch '+path)
        result[name]=raw
    return result


def literals(src, key):
    # Read patch data only. Never execute downloaded Python.
    for node in ast.parse(src).body:
        if isinstance(node,ast.Assign) and getattr(node.targets[0],'id',None)==key:
            return ast.literal_eval(node.value)
    raise ValueError(key)


def apply(script, java):
    for path,old,new in literals(script,'PATCHES'):
        if path not in java or new in java[path]:
            continue
        require(java[path].count(old)==1, 'Anchor mismatch in '+path+' '+old[:90])
        java[path]=java[path].replace(old,new)


def prepare(src):
    patched=(CHIMERA/STEPS[-1]).read_text(encoding="utf8")
    compile(patched,STEPS[-1],"exec")
    start={k:src[k] for k in (COMBAT,BLOCK,PLAN)}
    start[STATIC]=literals(src[STEPS[0]],'NEW_FILES')[STATIC]
    for name in STEPS[:-1]:
        apply(src[name],start)
    require(all(k in start for k,old,new in literals(patched,'PATCHES')), 'Missing patch target')
    base=dict(start)
    apply(src[STEPS[-1]],base)
    # Also prove the branch's Static Scan edit leaves the AI preparation inputs unchanged.
    layered=dict(start)
    apply((CHIMERA/STEPS[3]).read_text(encoding="utf8"),layered)
    require(layered==start,'Static Scan changed AI input')
    fast=dict(layered)
    apply(patched,fast)
    require({k for k in base if base[k]!=fast[k]}=={COMBAT,STATIC},'Unexpected changed classes')
    again=dict(fast)
    apply(patched,again)
    upgrade=dict(base)
    apply(patched,upgrade)
    require(again==fast==upgrade,'Repeat application or upgrade mismatch')
    print('PASS  Pinned sources, branch script, Java substitutions, repeat and upgrade.',flush=True)
    return base,fast


def until(s,start,end):
    i=s.index(start)
    return s[i:s.index(end,i+len(start))]


def method(s,sig):
    return until(s,'    '+sig,'\n    }')+'\n    }\n'


def one(s,a,b):
    require(s.count(a)==1,'Probe mismatch '+a[:80])
    return s.replace(a,b)


def generate(work,src,base,fast):
    for path,text in src.items():
        if path.endswith(('/FCollection.java','/FCollectionView.java')):
            (work/Path(path).name).write_text(text,encoding='utf8')
    (work/'FCollectionReader.java').write_text(
        'package forge.util.collect; public interface FCollectionReader<T> {void readAll(FCollection<T> dst);}\n')
    sas=fast[STATIC]
    scope=until(sas,'    public static final boolean CHECK','    /**\n     * Chimera, Dec 12 (speed only): the cards that hold any replacement')
    for sig in ['public static void begin(', 'public static void end(', 'public static Object suspend(',
                'public static void resume(']:
        scope+=method(sas,sig)
    stacks=literals(src[STEPS[3]],'NEW_FILES')[GAME+'ChimeraStacks.java']
    modes=until(stacks,'    private static volatile boolean enabled','    /**\n     * True when stacks may be acted on')
    modes+=until(stacks,'    public static boolean isLeadersOnly()', '\n')+'\n'
    allsa=method(src[GAME+'card/Card.java'],'public final FCollectionView<SpellAbility> getAllSpellAbilities()')
    allsa=one(allsa,'        final FCollection<SpellAbility> res =','        stats.reads++;\n        final FCollection<SpellAbility> res =')
    def decision(s):
        code=''
        for who in ('Attacker','Blocker'):
            start='    public static boolean canDestroy'+who+'(Player ai,'
            code+=until(s,start,'    private static boolean damageDestroys'+who+'(')
            code+=method(s,'private static boolean damageDestroys'+who+'(')
        for sig in ('public final static int getDamageToKill(', 'public final static boolean dealsFirstStrikeDamage(',
                    'public final static boolean hasKeyword(','public final static boolean canGainKeyword('):
            code+=method(s,sig)
        return one(code,'final List<String> keywords, final Combat combat) {',
                   'final List<String> keywords, final Combat combat) {\n        stats.questions++;')
    blockers=method(base[BLOCK],'private List<Card> getSafeBlockers(')+method(base[BLOCK],'private List<Card> getKillingBlockers(')
    fixture=(HERE/'Fixture.in').read_text(encoding='utf8')
    for key,body in {'SCOPE':scope,'STACKS':modes,'ALLSA':allsa,'LEGACY':decision(base[COMBAT]),
                     'OPTIMIZED':decision(fast[COMBAT]),'BLOCKERS':blockers,
                     'CASES':(HERE/'Cases.in').read_text(encoding='utf8')}.items():
        for fq in ['forge.game.ChimeraStacks','forge.game.staticability.StaticAbilitySources','forge.game.card.CardCollectionView']:
            body=body.replace(fq,fq.split('.')[-1])
        fixture=one(fixture,'@@'+key+'@@',body)
    (work/'Probe.java').write_text(fixture,encoding='utf8')


def main():
    sources=read_parts()
    with TemporaryDirectory(prefix='arcana-ai-') as tmp:
        work=Path(tmp)
        base,fast=prepare(sources)
        generate(work,sources,base,fast)
        subprocess.run(['java','-m','jdk.compiler/com.sun.tools.javac.Main','-source','17','-target','17',
                        '-Xlint:-options','-encoding','UTF-8','-d','.',*sorted(p.name for p in work.glob('*.java'))],
                       cwd=work,check=True)
        for fast,check in (('false','false'),('true','false'),('true','true')):
            subprocess.run(['java','-Xmx96m','-ea','-Dchimera.aiKeywordSources='+fast,
                            '-Dchimera.checkStatics='+check,'-cp','.', 'probe.Probe'],cwd=work,check=True)


if __name__=='__main__':
    main()
