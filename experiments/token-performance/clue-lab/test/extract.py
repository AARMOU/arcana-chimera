"""Run two variants of the pinned host's priority loop against the same fixture objects.
Expects a trusted, local ArcanaForgeHost.java. Never writes to a checkout.
"""
from pathlib import Path
import sys, hashlib, subprocess, tempfile
root=Path(__file__).resolve().parents[1]
text=Path(sys.argv[1]).read_text(encoding="utf-8")
digest=hashlib.sha256(text.encode()).hexdigest()
if digest!="092c6ee136c7a1074026c2061c48160beda884c3dddb23a5c3c3a684fef39b6c":
    sys.exit("Expected the d3471ea build-163 host with LF line endings. Review a new revision before using it.")
lines=text.splitlines(keepends=True)
def sl(a,b):return ''.join(lines[a-1:b])
body=sl(2521,2523)+sl(2525,2571)
assert "if (priority)" in body and "legal.put(offer)" in body and "finally" not in body
alloc=sl(2540,2541)
assert 'JSONObject a = ' in alloc and body.count(alloc)==1
marker='                        JSONObject offer = action(type, label, a)'
assert body.count(marker)==1
insert=(root/'test/pack.inc').read_text()
changed=body.replace(alloc,'').replace(marker,insert+alloc+marker)
assert changed.replace(insert+alloc,'').replace(sl(2542,2542),alloc+sl(2542,2542))==body
helpers=sl(1218,1228)+sl(1230,1267)+sl(2734,2736)+sl(3289,3291)
template=(root/'test/Host.in').read_text()
for k,v in dict(HELPERS=helpers,BASELINE=body,COMPACT=changed,SELECT=sl(1098,1103)).items():
    assert template.count("/*"+k+"*/")==1
    template=template.replace("/*"+k+"*/",v)
print("Extracting build 163 / SHA-256",digest,flush=True)
with tempfile.TemporaryDirectory() as temp:
    file=Path(temp)/'Host.java'
    file.write_text(template,encoding='utf-8')
    subprocess.run(['java','-m','jdk.compiler/com.sun.tools.javac.Main','-source','17','-target','17',
                    '-Xlint:-options','-d',temp,root/'src/ClueMenu.java',file,root/'test/Compare.java'],check=True)
    subprocess.run(['java','-Xmx96m','-cp',temp,'org.arcanachimera.forgehost.Compare',root/'results'],check=True)
