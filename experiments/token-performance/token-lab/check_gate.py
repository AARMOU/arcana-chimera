"""Read pinned local source files and test ONLY the build-163 entering-watcher decision.
Usage: python3 check_gate.py path/to/patch_forge_token_stacks.py path/to/forge
No network, checkout changes or dependency installs. Requires JDK 17+.
"""
from pathlib import Path
import ast, sys, subprocess, tempfile, hashlib, json
script, forge = map(Path, sys.argv[1:])
def source(p):
    s = p.read_text('utf-8')
    print(p.name, hashlib.sha256(s.encode()).hexdigest())
    return s
p = source(script)
g = forge/'forge-game/src/main/java/forge/game'
trait = source(g/'CardTraitBase.java')
prop = source(g/'card/CardProperty.java')
card = source(forge/'forge-gui/res/cardsfolder/c/caretakers_talent.txt')
files = next(ast.literal_eval(node.value) for node in ast.parse(p).body
             if isinstance(node, ast.Assign) and getattr(node.targets[0], 'id', '') == 'NEW_FILES')
s = files['forge-game/src/main/java/forge/game/ChimeraStacks.java']
assert 'stackOf = forge.game.ChimeraStacks.startStack(moved, prototype, sa);' in p
assert 'return notStacked("watched by " + watcher);' in s
assert 'if (stackOf == null)' in p and 'forge.game.ChimeraStacks.addUnmade(stackOf, stackEnter)' in p
def method(code, signature):
    start = code.index('    ' + signature)
    return code[start:code.index('\n    }', start) + 6] + '\n'
def methods(code, sigs):
    return ''.join(method(code, s) for s in sigs)
guard = methods(s, ['private static boolean seesEntering(', 'private static String watcherOfEntering(',
                    'public static boolean couldSee(', 'private static Card notStacked('])
valid = methods(trait, ['public boolean matchesValid(final Object o, final String[] valids, final Card srcCard)',
                        'public boolean matchesValid(final Object o, final String[] valids, final Card srcCard, final Player srcPlayer)',
                        'public boolean matchesValidParam(String param, final Object o, final Card srcCard)',
                        'public boolean matchesValidParam(String param, final Object o)'])
a = prop.index('if (property.startsWith("YouCtrl"))')
controller = prop[a:prop.index(' else if', a)]
line = next(line[2:] for line in card.splitlines() if line.startswith('T:Mode$ ChangesZoneAll'))
params = dict(entry.strip().split('$ ', 1) for entry in line.split('|'))
assert params['ValidCards'] == 'Permanent.token+YouCtrl' and params['ActivationLimit'] == '1'
assert params['Execute']=='TrigDraw' and 'SVar:TrigDraw:DB$ Draw' in card
fields = '\n'.join('t.p.put('+json.dumps(k)+','+json.dumps(v)+');' for k,v in params.items())
unit = r'''
import java.util.*;
public class Gate {
    // Minimal substitutes for game state and paths outside this probe.
    static class forge {static class game {static class trigger {enum TriggerType {ChangesZone,ChangesZoneAll}}}}
    static boolean combinable(Trigger t){throw new AssertionError("Unexpected mode");}
    static Map<String,Integer> NOT_STACKED=new HashMap<>(), WATCHERS=new HashMap<>();
    static void leadersOnly(Runnable r){r.run();}
    record Player(String getName){}
    record Ability(Player getActivatingPlayer){}
    static class Game {
        Card source;
        void chimeraForEachAwakeCard(java.util.function.Predicate<Card> f){f.test(source);}
        String getZoneOf(Card c){return "Battlefield";}
    }
    static class ArrayUtils {static boolean contains(String[] a, Object o){throw new AssertionError();}}
    enum PlanarDice {X; static PlanarDice smartValueOf(String s){throw new AssertionError();}}
    enum GameLossReason {X; static GameLossReason smartValueOf(String s){throw new AssertionError();}}
    interface GameObject {boolean isValid(String[] v,Player p, Card c, Trait t);}
    static class Card implements GameObject {
        final Player controller;
        Trigger trigger;
        Card(Player p){controller=p;}
        Player getController(){return controller;}
        String getName(){return "Caretaker's Talent";}
        List<Trigger> getTriggers(){return List.of(trigger);}
        boolean fail;
        public boolean isValid(String[] valids,Player sourceController,Card c,Trait t) {
            if(fail)throw new IllegalArgumentException("simulated unknown filter");
            // Every candidate is a token permanent. Delegate the controller clause to CardProperty.
            if(valids.length!=1 || !valids[0].equals("Permanent.token+YouCtrl"))throw new AssertionError();
            String property=valids[0].split("\\+")[1];
            CONTROLLER
            return true;
        }
    }
    static class Trait {
        Map<String,String> p=new HashMap<>();
        Card host;
        Card getHostCard(){return host;}
        String getParam(String k){return p.get(k);}
        String getParamOrDefault(String k,String d){return p.getOrDefault(k,d);}
        boolean hasParam(String k){return p.containsKey(k);}
        VALID_METHODS
    }
    static class Trigger extends Trait {
        Ability getSpawningAbility(){return null;}
        forge.game.trigger.TriggerType getMode(){return forge.game.trigger.TriggerType.valueOf(getParam("Mode"));}
        boolean zonesCheck(String zone){return zone.equals(getParam("TriggerZones"));}
        int used;
        int getActivationsThisTurn(){return used;}
    }
    GUARD_METHODS
    public static void main(String[] args) {
        Game game=new Game();
        Player you=new Player("You"), b=new Player("Baylen");
        game.source=new Card(b);
        Trigger t=new Trigger();
        t.host=game.source;
        game.source.trigger=t;
        FIELDS
        for(int used: new int[]{0,1}){
            t.used=used;
            for(Player p: List.of(you,b)){
                String why=watcherOfEntering(game,new Card(p));
                if((why!=null) != (p==b))throw new AssertionError();
                System.out.println("Token="+p.getName()+" Talent used="+used+" watcher blocks grouping="+(why!=null));
            }
        }
        Card bad=new Card(you); bad.fail=true;
        if(watcherOfEntering(game,bad)==null)throw new AssertionError();
        System.out.println("Unknown filter conservatively blocks grouping.");
        // Exercise only the rejection counter, not an entire token creation.
        for(int i=0;i<22;i++){
            String why=watcherOfEntering(game,new Card(b));
            if(why!=null)notStacked("watched by "+why);
        }
        if(!NOT_STACKED.equals(Map.of("watched by Caretaker's Talent (Baylen)",22)))throw new AssertionError();
        System.out.println("22 simulated rejections -> "+NOT_STACKED);
        System.out.println("PASS. Isolated source methods with stubs. No full Forge runtime.");
    }
}'''.replace('CONTROLLER', controller).replace('VALID_METHODS',valid).replace('GUARD_METHODS',guard).replace('FIELDS',fields)
sys.stdout.flush()
with tempfile.TemporaryDirectory() as d:
    Path(d,'Gate.java').write_text(unit, encoding='utf-8')
    subprocess.run(['java','-m','jdk.compiler/com.sun.tools.javac.Main','Gate.java'],cwd=d,check=True)
    subprocess.run(['java','-Xmx32m','-cp','.', 'Gate'],cwd=d,check=True)
