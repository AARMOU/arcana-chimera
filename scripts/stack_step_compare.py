#!/usr/bin/env python3
"""Side-by-side token stacks check (owner, Dec 13): compare two SoakTest -Dsoak.fp step files, stacks off then on.

Matches steps by turn and step (the last record of each), ignores how many copies are stacked, and prints the first
step whose players or board differ, with the cards that differ. Exit 0: every common step the same.
Usage: stack_step_compare.py off.txt on.txt
"""
import sys,re
def load(f):
    d={}; order=[]
    for l in open(f).read().splitlines():
        k=l.split(' |')[0]
        if k not in d: order.append(k)
        d[k]=l   # the last record of a step: the state just before the next step begins
    return d,order
def stk(l):
    m=re.search(r'stacked copies (\d+)',l); return int(m.group(1)) if m else 0
def parse(s): return dict((k.strip(),int(v)) for k,v in re.findall(r'([^,{}]+?)=(\d+)(?=, [^,]|}$)', s))
a,oa=load(sys.argv[1]); b,ob=load(sys.argv[2])
mx=max([stk(l) for l in b.values()]+[0])
common=[k for k in oa if k in b]
for k in common:
    x=re.sub(r' \|\| stacked copies \d+','',a[k]); y=re.sub(r' \|\| stacked copies \d+','',b[k])
    if x!=y:
        print('DIFF at', k, '(max stacked copies %d, %d steps compared)'%(mx,len(common)))
        xa=x.split(' || '); ya=y.split(' || ')
        if xa[0]!=ya[0]: print('  players off:',xa[0][:600]); print('  players on :',ya[0][:600])
        if len(xa)>1 and len(ya)>1 and xa[1]!=ya[1]:
            pa,pb=parse(xa[1]),parse(ya[1])
            for kk in sorted(set(pa)|set(pb)):
                if pa.get(kk)!=pb.get(kk): print('   ',kk,'off',pa.get(kk),'on',pb.get(kk))
        sys.exit(1)
missing=[k for k in oa if k not in b]+[k for k in ob if k not in a]
print('SAME', len(common),'steps, max stacked copies', mx, ('; steps only in one run: %s'%missing[:6]) if missing else '')
