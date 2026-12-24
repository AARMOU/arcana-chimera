package org.arcanachimera.forgehost;

import static org.arcanachimera.forgehost.Host.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

public final class Compare {
    static int boards, rows, pairs, blocked;
    static void check(boolean ok){if(!ok)throw new AssertionError("board="+boards+" checked="+rows);}
    // Compact UTF-8 JSON for the fixture types. Same writer for the baseline and grouped forms.
    static String json(Object v){
        if(v instanceof String s)return "\""+s.replace("\\","\\\\").replace("\"","\\\"").replace("\n","\\n")+"\"";
        if(v instanceof Number || v instanceof Boolean)return v.toString();
        if(v instanceof int[] a)return Arrays.toString(a).replace(" ","");
        if(v instanceof Map<?,?> m){
            StringJoiner j=new StringJoiner(",","{","}");
            m.forEach((k,x)->j.add(json(k)+":"+json(x)));return j.toString();
        }
        if(v instanceof List<?> list){
            StringJoiner j=new StringJoiner(",","[","]");
            list.forEach(x->j.add(json(x)));return j.toString();
        }
        throw new IllegalArgumentException("unexpected fixture value");
    }
    static int bytes(Object v){return json(v).getBytes(StandardCharsets.UTF_8).length;}
    static JSONObject cmd(int c,int a){
        return new JSONObject().put("type","ActivateAbility").put("playerId",SEAT)
           .put("abilityId","sa"+a).put("sourceId","f"+c);
    }
    record Pair(Host base,Host opt){}
    // Invert the wire data with no access to the original array. Check every slot and route.
    static Pair compare(Player p)throws Exception{
        Host base=Host.build(p,false), opt=Host.build(p,true);
        check(base.offered.equals(opt.offered));
        check(base.priceCalls==opt.priceCalls);
        check(base.allocs-opt.allocs==2*opt.menu.total());
        Object[] expanded=new Object[opt.legal.size()+opt.menu.total()];
        int row=0;
        for(Map<String,Object> g:opt.menu.wire()){
            int count=0;
            boolean paid=(Boolean)g.get("isAffordable");
            check(SEAT.equals(g.get("playerId")));
            for(Object v:(List<?>)g.get("runs")){
                int[] r=(int[])v;
                check(r.length==4 && r[3]>0);
                for(int j=0;j<r[3];j++){
                    int slot=r[0]+j,c=r[1]+j,a=r[2]+j;
                    check(slot>=0 && slot<expanded.length && expanded[slot]==null);
                    JSONObject action=cmd(c,a);
                    expanded[slot]=new JSONObject().put("actionType","ActivateAbility")
                       .put("description",g.get("description")).put("action",action).put("isAffordable",paid);
                    var pick=opt.menu.select(row,SEAT,c,a);
                    check(pick.isPresent()==paid);
                    if(paid)check(pick.get().slot()==slot);
                    check(opt.menu.select(row,"other-seat",c,a).isEmpty());
                    check(opt.menu.select(row,SEAT,c,a+1).isEmpty());
                    check(opt.route(cmd(c,a+1))==null);
                    var b=base.route(action);var o=opt.route(action);
                    check(b==o);
                    if(paid){
                        check(o!=null && o.id==a && o.card.id==c && o.card.tapped==(boolean)g.get("tapped"));
                        pairs++;
                    }else{check(o==null);blocked++;}
                    count++;
                }
            }
            check(count==(int)g.get("count"));
            row++;
        }
        int ordinary=0;
        for(int i=0;i<expanded.length;i++)if(expanded[i]==null)expanded[i]=opt.legal.get(ordinary++);
        check(ordinary==opt.legal.size());
        check(Arrays.asList(expanded).equals(base.legal));
        rows+=expanded.length;
        boards++;
        return new Pair(base,opt);
    }
    static Card plain(Player p,int id){return new Card(id,84000+id,p);}
    static Player plain(int n){
        Player p=new Player(1);
        for(int i=1;i<=n;i++)plain(p,i);
        return p;
    }
    static void other(Player p,int id){
        Card c=new Card(id,200000+id,p);c.name="Other source";c.token=false;
        var a=c.own.get(0);a.text="Independent option";a.draw=false;
    }
    static Map<String,Object> summary(String name,Pair pair){
        Host b=pair.base,h=pair.opt;
        Map<String,Object> m=new LinkedHashMap<>();
        m.put("name",name);
        m.put("before",b.legal.size());m.put("after",h.legal.size()+h.menu.groups());
        m.put("eligible",h.menu.total());m.put("groups",h.menu.groups());m.put("spans",h.menu.spanCount());
        m.put("beforeBytes",bytes(b.envelope()));m.put("afterBytes",bytes(h.envelope()));
        m.put("beforeJSONObjects",b.allocs);m.put("afterJSONObjects",h.allocs);
        m.put("offeredKeys",h.offered.size());m.put("priceCalls",h.priceCalls);
        return m;
    }
    static Player randomBoard(Random rnd){
        Player p=new Player(1),other=new Player(2);
        int n=1+rnd.nextInt(60),s=2,a=4000;
        boolean paid=rnd.nextBoolean();
        for(int i=0;i<n;i++){
            s+=1+rnd.nextInt(4);a+=1+rnd.nextInt(7);
            Card c=new Card(s,a,p);SpellAbility sa=c.own.get(0);
            c.tapped=rnd.nextBoolean();
            int mode=rnd.nextInt(29);
            sa.affordable=paid;
            switch(mode){
                case 0 -> c.owner=other;
                case 1 -> {c.controller=other;p.external.add(c);}
                case 2 -> c.face=true;
                case 3 -> c.attached=true;
                case 4 -> c.counters=true;
                case 5 -> c.hasAttachment=true;
                case 6 -> c.phased=true;
                case 7 -> c.stack=4;
                case 8 -> c.creature=true;
                case 9 -> {sa.text="Other text";sa.draw=false;}
                case 10 -> {c.name="Mana source";sa.mana=true;sa.draw=false;sa.text="Add mana";}
                case 11 -> {c.name="Land";c.zone=ZoneType.Hand;c.token=false;sa.land=true;}
                case 12 -> {c.name="Alternate";c.zone=ZoneType.Hand;c.token=false;sa.spell=true;sa.text="Cast";
                     var second=new SpellAbility(700000+a,c);second.spell=true;second.text="Alternate cost";c.own.add(second);}
                case 13 -> {c.own.clear();c.granted.add(sa);}
                case 14 -> {var second=new SpellAbility(700000+a,c);second.text="Second ability";c.own.add(second);}
                case 15 -> {sa.sub=true;}
                case 16 -> c.zone=ZoneType.Exile;
                case 17 -> c.name="Food Token";
                case 18 -> c.token=false;
                case 19 -> {p.external.add(c);}
                case 20 -> {c.own.clear();}
                default -> {}
            }
        }
        if(rnd.nextBoolean())Collections.shuffle(p.cards,rnd);
        return p;
    }
    public static void main(String[] args)throws Exception{
        Path out=Path.of(args[0]);
        List<Map<String,Object>> stats=new ArrayList<>();
        Map<String,Object> browser=new LinkedHashMap<>();
        Player p=plain(500);
        var five=compare(p);
        stats.add(summary("500 plain Clues",five));
        check(five.opt.menu.groups()==1 && five.opt.menu.spanCount()==1 && five.opt.legal.size()==1);
        check(five.opt.offered.size()==500 && five.base.priceCalls==1);
        browser.put("plain",five.opt.envelope());
        check(five.opt.route(cmd(250,84250))==p.cards.get(249).own.get(0));
        p.cards.remove(249);
        var hole=compare(p);
        check(hole.opt.route(cmd(250,84250))==null);
        check(hole.opt.menu.select(0,SEAT,250,84250).isEmpty());
        check(hole.opt.menu.spanCount()==2 && hole.opt.menu.groups()==1);
        check(hole.opt.route(cmd(251,84251)).card.id==251);
        stats.add(summary("After removing 250",hole));
        browser.put("removed",hole.opt.envelope());
        p=plain(500);
        for(Card c:p.cards)c.own.get(0).affordable=false;
        var locked=compare(p);
        check(locked.opt.offered.isEmpty() && locked.opt.menu.total()==500);
        browser.put("locked",locked.opt.envelope());
        stats.add(summary("500 unavailable",locked));
        Player mixed=new Player(1);
        for(int i=0;i<8;i++){
            var c=new Card(new int[]{3,5,6,10,12,13,33,40}[i],new int[]{50,62,63,73,85,86,211,98}[i],mixed);
            if(i==3||i==6)c.tapped=true;
            if(i==4)c.counters=true;
        }
        var m=compare(mixed);
        check(m.opt.menu.groups()==2 && m.opt.menu.total()==7 && m.opt.legal.size()==2);
        browser.put("mixed",m.opt.envelope());
        stats.add(summary("Gaps, tapped, one marked",m));
        Player scattered=new Player(1);
        for(int i=1;i<=500;i++)new Card(i*3,50000+7*i,scattered);
        var sc=compare(scattered);
        check(sc.opt.menu.spanCount()==500 && sc.opt.menu.total()==500);
        stats.add(summary("500 nonadjacent pairs",sc));
        for(int n:new int[]{0,3,500}){
            var board=plain(n);
            for(int i=n+1;i<=1180;i++)other(board,i);
            var bm=compare(board);
            check(bm.base.legal.size()==1181);
            stats.add(summary("1181 offers, "+n+" plain Clues",bm));
        }
        // A deliberately ineligible board. Check each guard rather than relying on a round trip alone.
        var guards=plain(16);
        List<Card> v=guards.cards;
        v.get(0).owner=new Player(2);v.get(1).face=true;v.get(2).creature=true;
        v.get(3).phased=true;v.get(4).counters=true;v.get(5).stack=3;
        v.get(6).hasAttachment=true;v.get(7).attached=true;v.get(8).token=false;
        v.get(9).own.get(0).mana=true;v.get(10).own.get(0).text="Different effect";
        v.get(11).own.get(0).sub=true;v.get(12).own.add(new SpellAbility(888888,v.get(12)));
        v.get(13).own.get(0).draw=false;v.get(14).zone=ZoneType.Command;v.get(15).name="Other";
        check(compare(guards).opt.menu.total()==0);
        Random rng=new Random(163);
        for(int i=0;i<500;i++)compare(randomBoard(rng));
        Files.writeString(out.resolve("measurements.json"),json(stats));
        Files.writeString(out.resolve("fixtures.json"),json(browser));
        System.out.println("PASS | "+boards+" boards, "+rows+" original offers recovered in order");
        System.out.println("PASS | "+pairs+" exact routed pairs, "+blocked+" unaffordable pairs blocked");
        System.out.println("PASS | 500 seeded mixed boards plus fixed guards, gaps, lookup and removal");
        System.out.println("PASS | same offered maps and pricing call counts across all comparisons");
        System.out.println("PASS | missing and mismatched pairs rejected, wrong-seat menu lookup refused");
        System.out.println("Extracted Java offer and lookup logic with test doubles. No Android or full Forge simulation.");
    }
}
