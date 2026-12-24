import java.math.BigInteger;
import java.util.Arrays;
import static java.math.BigInteger.ONE;
import static java.math.BigInteger.TWO;

/** Indicative warmed local loop. Never use as a prediction of phone or Forge latency. */
public class Bench {
    static volatile TokenLab blackhole;
    static volatile BigInteger checksum;
    static void trial(BigInteger n, BigInteger id) {
        TokenLab t=new TokenLab(TokenLab.Scene.CAT_YOU,n);
        blackhole=t;
        t.choose(id);
        checksum=t.piles().get(new TokenLab.State(false,true));
        t.choose(id);
        t.resolve(ONE);
        t.resolve(t.pending());
        if(!checksum.add(ONE).equals(n) || !t.resolved().equals(n) || t.ranges().size()!=1)
            throw new AssertionError();
    }
    public static void main(String[] args) {
        final BigInteger[] sizes={BigInteger.valueOf(1000),BigInteger.valueOf(6734898),BigInteger.valueOf(1000000000)};
        final int rounds=51, runs=256;
        BigInteger[] ids=Arrays.stream(sizes).map(n->n.divide(TWO)).toArray(BigInteger[]::new);
        System.out.println("Isolated local loop. Java "+System.getProperty("java.version")+
                " / max heap "+Runtime.getRuntime().maxMemory()/1048576+" MiB");
        System.out.println("One trial creates N Cats, taps the middle one, groups, untaps, resolves 1 then the rest, and checks the result.");
        System.out.println("Same 1 -> 3 -> 1 ID ranges at every size. No Forge, rule discovery, UI, AI, or Android.");
        for(int i=0;i<30000;i++)trial(sizes[i%3],ids[i%3]);
        long[][] times=new long[3][rounds];
        for(int r=0;r<rounds;r++) for(int j=0;j<3;j++){
            int i=(r+j)%3;
            long start=System.nanoTime();
            for(int m=0;m<runs;m++)trial(sizes[i],ids[i]);
            times[i][r]=(System.nanoTime()-start)/runs;
        }
        System.out.println("Median of "+rounds+" block averages, "+runs+" trials per block. For repeatability checks only.");
        for(int i=0;i<3;i++){
            Arrays.sort(times[i]);
            System.out.println(sizes[i]+" tokens | "+times[i][rounds/2]+" ns per model trial");
        }
    }
}
