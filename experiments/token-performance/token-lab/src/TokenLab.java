import java.math.BigInteger;
import java.util.*;
import static java.math.BigInteger.ONE;
import static java.math.BigInteger.ZERO;

/**
 * A closed experiment. Each session contains one kind and controller.
 * CAT_YOU: only your Haliya entry ability. CAT_BAYLEN: only Baylen's
 * level-one Talent. CLUE: an existing pile with paid, resolved activations.
 * Never call as an eligibility check for real Forge cards.
 */
public final class TokenLab {
    enum Scene { CAT_YOU, CAT_BAYLEN, CLUE }
    record State(boolean tapped, boolean fresh) {}
    record Range(BigInteger first, BigInteger last, State state) {
        BigInteger size(){ return last.subtract(first).add(ONE); }
        boolean has(BigInteger id){ return first.compareTo(id)<=0 && last.compareTo(id)>=0; }
    }
    final Scene scene;
    private List<Range> ranges = new ArrayList<>();
    private BigInteger issued=ZERO, live=ZERO, pending=ZERO, resolved=ZERO;
    private boolean talentUsed;
    private int turn=1;

    public TokenLab(Scene scene, BigInteger n) {
        this.scene = Objects.requireNonNull(scene);
        if(scene == Scene.CLUE) allocate(n,false);
        else enter(n);
    }
    private static void require(boolean ok) {
        if(!ok) throw new IllegalArgumentException("Outside this scenario");
    }
    private static void put(List<Range> a, BigInteger first, BigInteger last, State state){
        if(first.compareTo(last)>0) return;
        if(!a.isEmpty()){
            Range tail = a.get(a.size()-1);
            if(tail.state.equals(state) && tail.last.add(ONE).equals(first)){
                a.set(a.size()-1,new Range(tail.first,last,state));
                return;
            }
        }
        a.add(new Range(first,last,state));
    }
    private void allocate(BigInteger n, boolean fresh){
        require(n.signum()>0);
        put(ranges,issued.add(ONE),issued.add(n),new State(false,fresh));
        issued=issued.add(n);
        live=live.add(n);
    }
    // One simultaneous entry. Trigger counts are obligations, not resolved effects.
    public void enter(BigInteger n){
        require(scene!=Scene.CLUE);
        allocate(n,true);
        if(scene==Scene.CAT_YOU) pending=pending.add(n);
        else if(!talentUsed){
            talentUsed=true;
            pending=pending.add(ONE);
        }
    }
    public void resolve(BigInteger n){
        require(n.signum()>0 && n.compareTo(pending)<=0);
        pending=pending.subtract(n);
        resolved=resolved.add(n);
    }
    // A new observer window (could be an opponent's turn), with no untap simulation.
    public void newTurn(){
        require(scene!=Scene.CLUE && pending.signum()==0);
        List<Range> a = new ArrayList<>();
        for(Range r:ranges) put(a,r.first,r.last,new State(r.state.tapped,false));
        ranges=a;
        turn++;
        talentUsed=false;
    }
    // Individual target with a persistent ID. Tapping models a state change by an effect.
    // In CLUE the operation instead models a paid, resolved sacrifice/draw.
    public void choose(BigInteger id){
        int i=0;
        while(i<ranges.size() && !ranges.get(i).has(id)) i++;
        require(i<ranges.size());
        Range target=ranges.get(i);
        List<Range> a=new ArrayList<>(ranges.size()+2);
        a.addAll(ranges.subList(0,i));
        put(a,target.first,id.subtract(ONE),target.state);
        if(scene==Scene.CLUE){
            live=live.subtract(ONE);
            resolved=resolved.add(ONE);
        } else {
            put(a,id,id,new State(!target.state.tapped,target.state.fresh));
        }
        put(a,id.add(ONE),target.last,target.state);
        for(int j=i+1;j<ranges.size();j++){
            Range r=ranges.get(j);
            put(a,r.first,r.last,r.state);
        }
        ranges=a;
    }
    public Map<State,BigInteger> piles(){
        Map<State,BigInteger> groups = new LinkedHashMap<>();
        for(Range r:ranges) groups.merge(r.state,r.size(),BigInteger::add);
        return groups;
    }
    public BigInteger count(){ return live; }
    public BigInteger pending(){ return pending; }
    public BigInteger resolved(){ return resolved; }
    public List<Range> ranges(){ return List.copyOf(ranges); }
    public int turn(){return turn;}
    public boolean talentUsed(){return talentUsed;}
    public BigInteger issued(){return issued;}
    public String snapshot(){
        StringBuilder out=new StringBuilder();
        out.append(live).append('/').append(issued).append('/').append(pending).append('/').append(resolved)
           .append('/').append(turn).append('/').append(talentUsed?1:0).append('/').append(piles().size());
        for(Range r:ranges) out.append('|').append(r.first).append('-').append(r.last)
                     .append(r.state.tapped?'T':'U').append(r.state.fresh?'F':'O');
        return out.toString();
    }
    static void show(String label,TokenLab lab){
        System.out.println(label+" | tokens="+lab.live+" groups="+lab.piles().size()+" ranges="+lab.ranges.size()+
                " pending="+lab.pending+" resolved="+lab.resolved);
    }
    public static void main(String[] args){
        BigInteger n=new BigInteger(args.length==0?"6734898":args[0]);
        BigInteger id=n.add(ONE).divide(BigInteger.TWO);
        System.out.println("Arcana / isolated Java model. No Forge process or APK.");
        TokenLab you=new TokenLab(Scene.CAT_YOU,n);
        show("Your Cats / Haliya",you);
        you.choose(id);
        show("Tapped #"+id,you);
        System.out.println("Piles: "+you.piles());
        you.choose(id);
        show("Untapped #"+id,you);
        you.resolve(ONE);
        show("Resolve one +1 life trigger",you);
        if(you.pending.signum()>0) you.resolve(you.pending);
        show("Resolve rest assuming no responses",you);
        TokenLab b=new TokenLab(Scene.CAT_BAYLEN,n);
        show("Baylen's Cats / Talent",b);
        b.resolve(ONE);
        b.enter(n);
        show("Same turn, another batch",b);
        b.newTurn();
        b.enter(ONE);
        show("Next turn, one more",b);
        TokenLab clues=new TokenLab(Scene.CLUE,BigInteger.valueOf(3));
        System.out.println("Model: three pre-existing Clues plus 999 unspecified permanents.");
        for(int i=1;i<=3;i++){
            clues.choose(BigInteger.valueOf(i));
            show("Sacrificed #"+i+" board="+clues.count().add(BigInteger.valueOf(999)),clues);
        }
    }
}
