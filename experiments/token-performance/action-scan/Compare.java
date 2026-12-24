package probe;

import java.util.*;
import static probe.Fixture.*;
import probe.Fixture.forge.game.ability.ApiType;

public class Compare {
    static int boards,offers,matches,decisions,endChecks,edgeChecks;
    static String mode;
    static boolean fastKeys,fastQuiet;
    static void check(boolean test,String reason){
        if(!test)throw new AssertionError(mode+" board "+boards+" / "+reason);
    }
    static Player clues(int n){
        Player p=new Player(1);
        for(int i=1;i<=n;i++)new Card(i,p);
        return p;
    }
    static void clearActors(Player p){
        for(Card c:p.cards){
            if(c.permanent!=null)c.permanent.setActivatingPlayer(null);
            for(SpellAbility s:c.currentState.abilities){
                s.setActivatingPlayer(null);
                if(s.extra!=null)s.extra.setActivatingPlayer(null);
            }
            for(SpellAbility s:c.granted)s.setActivatingPlayer(null);
        }
    }
    static List<Player> actors(Player p){
        List<Player> out=new ArrayList<>();
        for(Card c:p.cards){
            if(c.permanent!=null)out.add(c.permanent.activatingPlayer);
            for(SpellAbility s:c.currentState.abilities)out.add(s.activatingPlayer);
            for(SpellAbility s:c.granted)out.add(s.activatingPlayer);
        }
        return out;
    }
    static SpellAbility answer(Card c,ApiType api){
        var a=new SpellAbility(174000+c.id,c);
        a.text="Granted response "+api;a.api=api;a.intrinsic=false;
        c.granted.add(a);return a;
    }
    static int oldDifferences;
    static Fixture prior(Player p){return mode.equals("verify")?new Individual(p):new Baseline(p);}
    static void menu(Fixture left,Fixture right,Player p,boolean print)throws Exception{
        boards++;
        // In verify mode the left hand host is itself the per-source reference.
        // Always compute a reference with no reuse between cards, even if the two cached paths agree.
        Fixture reference=new Individual(p);
        clearActors(p);reset();reference.menu();
        clearActors(p);reset();left.menu();var old=counts();
        clearActors(p);reset();right.menu();var now=counts();
        boolean same=left.legal.equals(reference.legal)&&left.offered.equals(reference.offered);
        if(!same)oldDifferences++;
        Fixture expected=fastKeys?reference:left;
        check(expected.legal.equals(right.legal),"ordered offers vs "+expected.getClass().getSimpleName());
        check(expected.offered.equals(right.offered),"registry by ability object");
        if(!fastKeys)check(old.equals(now),"unchanged menu when disabled");
        offers+=right.legal.size();
        for(int i=1;i<right.legal.size();i++){
            JSONObject item=(JSONObject)right.legal.get(i);
            JSONObject command=(JSONObject)item.get("action");
            SpellAbility a=expected.route(command),b=right.route(command);
            check(a==b && (a!=null)==(boolean)item.get("isAffordable"),"lookup or affordability");
            if(a!=null)matches++;
        }
        if(print){
            System.out.println("ordinary menu, 500 Clues | before "+old+" | after "+now);
            check(old.full()==1 && old.lists()==2001 && old.prices()==1 && old.stateReads()==1000,"baseline counts");
            check(now.lists()==504 && now.stateReads()==501 && right.legal.size()==501 && now.full()==1 && now.prices()==1,"menu counts");
        }
    }
    static void payments()throws Exception{
        for(int failed:new int[]{0,1}){
            Player p=clues(3);
            Fixture b=new Candidate(p), individual=new Individual(p);
            SpellAbility paidFor=p.cards.get(failed).draw;
            b.markFailure(paidFor);individual.markFailure(paidFor);
            b.menu();individual.menu();
            check(individual.offered.size()==2 && !individual.offered.containsValue(paidFor),"isolated failed payment");
            if(fastKeys){
                check(individual.legal.equals(b.legal) && individual.offered.equals(b.offered),"payment tainted another price");
            } else {
                check(!individual.legal.equals(b.legal),"old failed-payment collision should reproduce");
            }
            if(!mode.equals("verify")){
                Fixture original=new Baseline(p);
                original.markFailure(paidFor);original.menu();
                check(original.offered.size()==(failed==0?0:3),"old first-price behavior");
            }
            b.resources="new mana";individual.resources="new mana";
            b.menu();individual.menu();
            check(b.offered.size()==3 && individual.offered.equals(b.offered),"mana changed, retry all");
            if(fastKeys)check(b.failedPayments.isEmpty(),"stale failure was not cleared");
        }
        if(mode.equals("both"))System.out.println("PASS | failed payment on first or second of 3 Clues: only that Clue disabled, all 3 retried after mana changed");
    }
    static void reproduce()throws Exception{
        Player p=clues(2);
        Card changed=p.cards.get(1);
        changed.currentState.abilities.clear();
        SpellAbility denied=answer(changed,ApiType.Destroy);
        denied.playable=false;
        Fixture old=new Baseline(p),candidate=new Candidate(p),reference=new Individual(p);
        if(mode.equals("verify")){
            boolean caught=false;
            try{old.menu();}catch(IllegalStateException ex){
                if(!ex.getMessage().contains("playable kind"))throw ex;
                caught=true;
            }
            check(caught,"original diagnostic must catch matching sizes with differing abilities");
            System.out.println("PASS | build 163 checkKinds rejected the equal-count reproducer as expected");
        }else{
            old.menu();
            check(old.offered.containsValue(denied),"original collision must be reproducible");
        }
        reference.menu();candidate.menu();
        check(!reference.offered.containsValue(denied),"uncached excludes unusable ability");
        check(candidate.offered.containsValue(denied)==!fastKeys,"new guard expected");
        if(fastKeys)check(candidate.legal.equals(reference.legal),"exact correction");
        if(mode.equals("both"))System.out.println("PASS | equal-count case: old offered the disabled grant, individual and candidate both excluded it");
        Collections.reverse(p.cards);
        if(!mode.equals("verify")){
            old.menu();check(!old.offered.containsValue(p.cards.get(1).draw),"old collision in reverse");
        }
        reference.menu();candidate.menu();
        check(reference.offered.containsValue(p.cards.get(1).draw),"normal activation available in reverse");
        if(fastKeys)check(candidate.legal.equals(reference.legal),"reverse order correction");
        if(mode.equals("both"))System.out.println("PASS | reverse order: old hid a legal draw, individual and candidate both kept it");
    }
    static Counts decision(Fixture left,Fixture right,Player p,Game game,Boolean expected,boolean print){
        decisions++;
        clearActors(p);reset();boolean a=left.quiet(game);var old=counts();var who=actors(p);
        clearActors(p);reset();boolean b=right.quiet(game);var now=counts();
        check(a==b && (expected==null || expected==a),"expected="+expected+" old="+a+" new="+b+" guard="+edgeChecks);
        check(who.equals(actors(p)),"on-board activating players");
        check(old.prices()==now.prices() && old.full()>=now.full(),"response checks");
        if(!fastQuiet)check(old.equals(now),"quiet shortcut disabled");
        if(print){
            System.out.println("quiet opponent turn, 500 Clues | before "+old+" | after "+now);
            check(old.full()==500 && old.plays()==1000 && old.alternatives()==1000,"baseline quiet");
            check(now.full()==0 && now.plays()==0 && now.alternatives()==0 && now.lists()==500,"quiet counts");
        }
        return now;
    }
    static void endpoint(Fixture left,Fixture right,Player p,Boolean expected){
        clearActors(p);reset();boolean a=left.endStop();var old=counts();
        clearActors(p);reset();boolean b=right.endStop();var now=counts();
        check(a==b && old.equals(now) && (expected==null||a==expected),"end-step stop");
        endChecks++;
    }
    static void fixed()throws Exception{
        Player other=new Player(2), p=clues(500);
        Game game=new Game(other);
        Fixture a=prior(p),b=new Candidate(p);
        boolean print=mode.equals("both");
        menu(a,b,p,print);
        decision(a,b,p,game,true,print);
        endpoint(a,b,p,true);
        var last=p.cards.get(499);
        var granted=answer(last,ApiType.Destroy);
        var stop=decision(a,b,p,game,false,false);
        if(fastQuiet)check(stop.full()==1 && stop.prices()==1,"missed last-source answer");
        if(print)System.out.println("499 plain Clues plus a granted Destroy on the last | stopped for response | full calls 500 -> "+stop.full());
        menu(a,b,p,false);
        check(b.offered.containsValue(granted),"missing granted answer");
        granted.affordable=false;
        decision(a,b,p,game,true,false);
        menu(a,b,p,false);check(!b.offered.containsValue(granted),"unpayable grant retained");
        last.granted.clear();
        // Use the same host objects for multiple menus. Removed IDs must never survive.
        JSONObject prev=(JSONObject)((JSONObject)a.legal.get(250)).get("action");
        var removed=p.cards.remove(249);
        check(removed.id==250,"fixture IDs");
        menu(a,b,p,false);
        check(a.route(prev)==null && b.route(prev)==null,"stale activation");
        for(Card c:p.cards)c.draw.affordable=false;
        endpoint(a,b,p,false);
        menu(a,b,p,false);check(b.offered.isEmpty(),"price cache reused across states");
        game.push(other,true);
        var target=decision(a,b,p,game,false,false);
        check(target.full()==0 && target.lists()==0,"target protection");
        game.push(other,false);
        decision(a,b,p,game,false,false);
        game.stack.clear();game.push(other,false);
        a.quietOpponentTurns=b.quietOpponentTurns=false;
        decision(a,b,p,game,false,false);
        a.quietOpponentTurns=b.quietOpponentTurns=true;
        game.turn=new Phase(p);
        decision(a,b,p,game,false,false);
        game.turn=new Phase(other);game.push(p,false);
        decision(a,b,p,game,true,false);
        a.respondToOwnStack=b.respondToOwnStack=true;
        decision(a,b,p,game,false,false);
        game.stack.clear();decision(a,b,p,game,false,false);
        // Only the quiet branch gets the early filter. The normal menu still runs Forge.
        p=clues(1);game=new Game(other);a=prior(p);b=new Candidate(p);
        Card c=p.cards.get(0);
        c.bad=true;
        decision(a,b,p,game,false,false); // uncertainty keeps the stop
        c.bad=false;
        var chained=new SpellAbility(40001,c);chained.api=ApiType.Counter;
        c.draw.subAbility=chained;
        decision(a,b,p,game,false,false);
        c.draw.subAbility=null;
        c.draw.extra=new SpellAbility(40101,c);
        c.draw.extra.text="Cost-only copy of Draw";
        decision(a,b,p,game,true,false);
        menu(a,b,p,false);check(b.offered.size()==2,"cost variant lost");
        c.draw.extra=null;
        var x=answer(c,ApiType.ChangeZone);x.params.put("Origin","Battlefield");
        decision(a,b,p,game,false,false);
        x.params.put("Origin","Library");decision(a,b,p,game,true,false);
        x.api=ApiType.Pump;x.params.put("KW","Indestructible");
        decision(a,b,p,game,false,false);
        x.params.clear();decision(a,b,p,game,true,false);
        c.granted.clear();
        c.permanent=null;
        decision(a,b,p,game,true,false);
        // Same name and same ability count, but a different actual ability.
        c.draw.api=ApiType.Counter;
        decision(a,b,p,game,false,false);
        for(int n=0;n<20;n++){
            p=clues(1);c=p.cards.get(0);
            switch(n){
                case 0 -> c.owner=other;
                case 1 -> c.counters=true;
                case 2 -> c.attached=true;
                case 3 -> c.hasAttachment=true;
                case 4 -> c.face=true;
                case 5 -> c.phased=true;
                case 6 -> c.stack=3;
                case 7 -> c.creature=true;
                case 8 -> c.modal=true;
                case 9 -> c.alternate=true;
                case 10 -> c.draw.intrinsic=false;
                case 11 -> c.draw.params.put("AlternateCost","one");
                case 12 -> c.token=false;
                case 13 -> c.zone=ZoneType.Exile;
                case 14 -> c.name="Other";
                case 15 -> {c.controller=other;p.external.add(c);}
                case 16 -> c.draw.api=null;
                case 17 -> c.draw.params.put("ActivationLimit","1");
                case 18 -> c.draw.params.put("Cost","Other");
                case 19 -> c.draw.suppressed=true;
            }
            // The exiled fixture permits a cast, which must stop automatic passing.
            var count=decision(new Baseline(p),new Candidate(p),p,game,n!=13,false);
            check(count.full()==1,"did not fall back for guard "+n);edgeChecks++;
        }
    }
    static void random()throws Exception{
        var r=new Random(6734898);
        Player other=new Player(2);
        for(int i=0;i<500;i++){
            Player p=clues(r.nextInt(60)+1);
            boolean payable=r.nextBoolean();
            for(Card c:p.cards){
                c.tapped=r.nextBoolean();
                c.draw.affordable=payable;
                switch(r.nextInt(27)){
                    case 0 -> c.owner=other;
                    case 1 -> c.counters=true;
                    case 2 -> c.attached=true;
                    case 3 -> c.hasAttachment=true;
                    case 4 -> c.face=true;
                    case 5 -> c.phased=true;
                    case 6 -> c.stack=3;
                    case 7 -> c.creature=true;
                    case 8 -> c.permanent=null;
                    case 9 -> {c.token=false;c.zone=ZoneType.Hand;c.draw.spell=true;c.draw.text="Flash";c.permanent=null;}
                    case 10 -> c.name="Food Token";
                    case 11 -> {c.token=false;c.draw.land=true;c.draw.affordable=true;}
                    case 12 -> {c.controller=other;p.external.add(c);}
                    case 13 -> {c.token=false;c.draw.mana=true;c.draw.affordable=true;}
                    case 14 -> {c.draw.subAbility=new SpellAbility(3000+c.id,c);c.draw.subAbility.api=ApiType.Destroy;}
                    case 15 -> {var x=answer(c,ApiType.Counter);x.affordable=payable;}
                    case 16 -> {var x=answer(c,ApiType.PumpAll);x.params.put("KWChoice","Ward");}
                    case 17 -> {c.token=false;c.draw.extra=new SpellAbility(4000+c.id,c);}
                    case 18 -> c.currentState.abilities.clear();
                    case 19 -> {c.token=false;c.draw.playable=false;}
                    case 20 -> {c.token=false;c.zone=ZoneType.Hand;c.permanent=null;c.draw.spell=true;
                        var alt=answer(c,ApiType.Other);alt.spell=true;alt.text="Alternative cast";}
                    default -> {}
                }
            }
            Collections.shuffle(p.cards,r);
            Game g=new Game(other);
            if(r.nextInt(10)==0)g.push(other,true);
            Fixture l=prior(p),f=new Candidate(p);
            menu(l,f,p,false);
            decision(l,f,p,g,null,false);
            endpoint(l,f,p,null);
        }
    }
    public static void main(String[]args)throws Exception{
        mode=args[0];
        fastKeys=mode.equals("both")||mode.equals("keys")||mode.equals("verify");
        fastQuiet=mode.equals("both")||mode.equals("quiet");
        reproduce();payments();fixed();random();
        if(mode.equals("both"))System.out.println("Build 163 differences vs individual scans in main suite: "+oldDifferences+" / "+boards+"; candidate differences: 0");
        System.out.printf("PASS | %s | %d menu comparisons (%d ordered entries, %d playable bindings), %d priority decisions, %d end-step checks, %d fallback guards%n",mode,boards,offers,matches,decisions,endChecks,edgeChecks);
    }
}
