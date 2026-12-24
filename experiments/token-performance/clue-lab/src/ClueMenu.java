package org.arcanachimera.forgehost;

import java.util.*;

/**
 * Compact presentation of already evaluated Clue offers in one priority window.
 * The authority stays with Forge. This never infers whether an ability is legal,
 * never generates missing copies, and never chooses a default source for the player.
 */
public final class ClueMenu {
    public record Key(String player, String label, boolean tapped, boolean payable, String family) {
        public Key {
            Objects.requireNonNull(player);
            Objects.requireNonNull(label);
            Objects.requireNonNull(family);
        }
    }
    public record Pick(int slot, int source, int ability) {}
    private static final class Span {
        final int slot, source, ability;
        int n=1;
        Span(int slot,int source,int ability){this.slot=slot;this.source=source;this.ability=ability;}
        boolean append(int s,int c,int a){
            if((long)slot+n!=s || (long)source+n!=c || (long)ability+n!=a)return false;
            n++;
            return true;
        }
    }
    private static final class Group {
        final Key key;
        final List<Span> spans=new ArrayList<>();
        int count;
        Group(Key key){this.key=key;}
        void add(int slot,int c,int a){
            if(spans.isEmpty() || !spans.get(spans.size()-1).append(slot,c,a))
                spans.add(new Span(slot,c,a));
            count++;
        }
        Map<String,Object> encode(){
            Map<String,Object> g=new LinkedHashMap<>();
            g.put("playerId",key.player);
            g.put("description",key.label);
            g.put("tapped",key.tapped);
            g.put("isAffordable",key.payable);
            g.put("count",count);
            List<int[]> runs=new ArrayList<>(spans.size());
            for(Span x:spans)runs.add(new int[]{x.slot,x.source,x.ability,x.n});
            g.put("runs",runs);
            return g;
        }
    }

    private final Map<Key,Group> byKey=new LinkedHashMap<>();
    private final ArrayList<Group> rows=new ArrayList<>();
    private int total=0,lastSlot=-1;
    public int total(){return total;}
    public int groups(){return rows.size();}
    public int spanCount(){int n=0;for(Group g:rows)n+=g.spans.size();return n;}

    /** Pass the original zero-based slot, including ordinary offers and PassPriority. */
    public void add(Key key,int slot,int source,int ability){
        if(key==null || slot<=lastSlot || source<0 || ability<0 || total==Integer.MAX_VALUE)
            throw new IllegalArgumentException("Expected a new slot and non-negative IDs");
        Group row=byKey.get(key);
        if(row==null){row=new Group(key);rows.add(row);byKey.put(key,row);}
        row.add(slot,source,ability);
        lastSlot=slot;
        total++;
    }

    /** Check a pair against the indicated current row. A current engine lookup is still required. */
    public Optional<Pick> select(int row,String seat,int source,int ability){
        if(row<0 || row>=rows.size())return Optional.empty();
        Group g=rows.get(row);
        if(!g.key.payable || !g.key.player.equals(seat))return Optional.empty();
        for(Span s:g.spans){
            long k=(long)source-s.source;
            if(k>=0 && k<s.n && s.ability+k==ability)
                return Optional.of(new Pick((int)(s.slot+k),source,ability));
        }
        return Optional.empty();
    }
    /** Add this field only when nonempty and only for a consumer of this format. */
    public List<Map<String,Object>> wire(){
        List<Map<String,Object>> result=new ArrayList<>(rows.size());
        for(Group g:rows)result.add(g.encode());
        return result;
    }
}
