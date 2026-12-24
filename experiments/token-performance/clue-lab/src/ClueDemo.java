package org.arcanachimera.forgehost;

public final class ClueDemo {
    public static void main(String[] args){
        int n=args.length==0?500:Integer.parseInt(args[0]);
        if(n<1 || n>10_000_000)throw new IllegalArgumentException("Use 1 to 10000000");
        int chosen=(n+1)/2;
        String seat="offline-you";
        var key=new ClueMenu.Key(seat,"{2}, Sacrifice this token: Draw a card.",false,true,"base");
        var menu=new ClueMenu();
        for(int i=1;i<=n;i++)menu.add(key,i,i,84000+i);
        var p=menu.select(0,seat,chosen,84000+chosen).orElseThrow();
        if(menu.groups()!=1 || menu.spanCount()!=1 || p.slot()!=chosen)throw new AssertionError();
        System.out.println("Presentation only | "+n+" eligible Clues -> "+menu.groups()+" row, "+menu.spanCount()+" range");
        System.out.println("Chosen source f"+p.source()+" / ability sa"+p.ability());
        var after=new ClueMenu();
        int slot=0;
        for(int i=1;i<=n;i++)if(i!=chosen)after.add(key,++slot,i,84000+i);
        if(after.select(0,seat,chosen,84000+chosen).isPresent() || after.total()!=n-1)throw new AssertionError();
        System.out.println("Removed f"+chosen+" | remaining "+after.total()+" | ranges "+after.spanCount()+" | second use rejected");
        System.out.println("Only the compact menu runs here. No Forge board or card objects in this stress test.");
    }
}
