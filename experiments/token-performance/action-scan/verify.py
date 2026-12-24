"""Validate patch against the exact build in a throwaway tree. No network or live checkout writes."""
import hashlib,sys,subprocess,tempfile
from pathlib import Path
root=Path(__file__).resolve().parent
hostpath=Path("forge-host/src/main/java/org/arcanachimera/forgehost/ArcanaForgeHost.java")
def read(p,h):
    code=p.read_text(encoding="utf-8")
    if hashlib.sha256(code.encode()).hexdigest()!=h: raise ValueError("Review changed input before extracting "+str(p))
    return code
def region(x,a,b):
    start=x.index(a)
    return x[start:x.index(b,start)]
def method(x,signature):
    return region(x,'    '+signature,'\n    }')+'\n    }\n'
def make_host(h,name):
    helper=region(h,"    private static List<Card> playSources(","    private boolean affordable(")
    helper+=method(h,"private boolean autoPassStack(")
    if "private static boolean drawOnlyClue" in h:
        helper+=method(h,"private static int plainDrawSlot(")+method(h,"private static boolean drawOnlyClue(")
    helper+=region(h,"    private boolean canRespond(","    /*\n     * Owner, Dec 13 (turn 21")
    helper+=region(h,"    private static String payKey(","    private static String manaNow(")
    helper+="    void markFailure(SpellAbility a){ failedPayments.put(payKey(a),resources); }\n"
    helper+=region(h,"    private boolean affordable(SpellAbility sa, Player me)", "        if (asksWhilePricing(sa))").replace("String failed =", "prices++; String failed =")
    helper+="        return sa.affordable;\n    }\n"
    helper+=method(h,"private boolean canActNow(")+method(h,"private static JSONObject action(")
    helper+=region(h,"    private static String cardId(Card c)","\n\n")
    body=region(h,"        offered.clear();\n        pricedKinds.clear();","        if (combatInput) legal.put(")
    body+=region(h,"        if (priority) {\n            Player me = you.getPlayer();\n            legal.put(action(","        } finally {\n            forge.ai.ComputerUtilMana.endPricing();")
    select=region(h,"        SpellAbility sa = offered.get(key(type,",'\n    }')
    return '''package probe;
import java.util.*;
final class NAME extends Fixture {
    NAME(Player p){super(p);}
    HELPERS
    void menu()throws Exception{
        legal.clear();
        MENU
    }
    boolean quiet(Game game){return autoPassStack(game,you.getPlayer());}
    boolean endStop(){return canActNow(you.getPlayer());}
    private void submit(JSONObject action){
        String type=action.optString("type");
        SELECT
    }
    SpellAbility route(JSONObject action){you.input.selected=null;submit(action);return you.input.selected;}
}
'''.replace("NAME",name).replace("HELPERS",helper).replace("MENU",body).replace("SELECT",select)
def fixture(game):
    card=read(game/'card/Card.java',"da8a41ea32b337663596174ab810567adf0a145c1c862b26da669a7537e38fc5")
    state=read(game/'card/CardState.java',"7ab6f62aa9201504b7bb8059996538ef28d4c0b4bc12c02819ebb3ca5b010802")
    sa=read(game/'spellability/SpellAbility.java',"573dea2cdd80b86d4607b23a662b6271dc993ca77a6a268863a4600023f43f62")
    collect=method(state,'public final FCollectionView<SpellAbility> getSpellAbilities()')
    collect=collect.replace('FCollection<SpellAbility> newCol =','lists++; FCollection<SpellAbility> newCol =')
    c=method(card,'public final FCollectionView<SpellAbility> getSpellAbilities()')
    c+=method(card,'public List<SpellAbility> getAllPossibleAbilities(final Player player, final boolean removeUnplayable)')
    c+=method(card,'public List<SpellAbility> getAllPossibleAbilities(final Player player, final boolean removeUnplayable, final Multimap')
    c=c.replace('CardState oState =','full++; CardState oState =')
    assert c.count('full++;')==1 and collect.count('lists++;')==1
    return (root/'Fixture.in').read_text().replace('/*CARD*/',c).replace('/*COLLECT*/',collect).replace('/*ACTOR*/',method(sa,'public void setActivatingPlayer(final Player player)'))
def run(*args,**kw):
    return subprocess.run(args,check=True,**kw)
if len(sys.argv)!=3:raise SystemExit("Usage: python3 verify.py /path/to/baseline /path/to/forge")
h=read(Path(sys.argv[1])/hostpath,"092c6ee136c7a1074026c2061c48160beda884c3dddb23a5c3c3a684fef39b6c")
frame=fixture(Path(sys.argv[2])/'forge-game/src/main/java/forge/game')
with tempfile.TemporaryDirectory() as td:
    d=Path(td)
    fast=(root.parents[2]/hostpath).read_text(encoding="utf-8")
    if fast==h or 'chimera.fastTokenKeys' not in fast or 'chimera.fastClueResponse' not in fast:
        raise ValueError("Missing branch changes in host")
    print("PASS | pinned inputs and branch host found",flush=True)
    # Independent per-source reference. Keep the loop and pricing logic, remove cross-card caches.
    oracle=make_host(h,'Individual').replace("String kind = z == ZoneType.Battlefield && c.isToken() && !c.isFaceDown() ? twinCard(c) : null;", "String kind = null;").replace("String kind = z == ZoneType.Battlefield && c.isToken() ? twinKind(c, sa) : null;", "String kind = null;")
    assert oracle.count("String kind = null;")==2
    for name,s in [('Individual',oracle),('Baseline',make_host(h,'Baseline')),('Candidate',make_host(fast,'Candidate')),('Fixture',frame)]:
        (d/(name+'.java')).write_text(s)
    run('java','-m','jdk.compiler/com.sun.tools.javac.Main','-source','17','-target','17','-Xlint:-options','-d',d,
        d/'Fixture.java',d/'Individual.java',d/'Baseline.java',d/'Candidate.java',root/'Compare.java')
    for mode in ("off","keys","quiet","both","verify"):
        flags=[]
        if mode in ("keys","both","verify"):flags+=["-Dchimera.fastTokenKeys=true"]
        if mode in ("quiet","both","verify"):flags+=["-Dchimera.fastClueResponse=true"]
        if mode=="verify":flags+=["-Dchimera.checkKinds=true"]
        run('java','-Xmx96m',*flags,'-cp',d,'probe.Compare',mode)
