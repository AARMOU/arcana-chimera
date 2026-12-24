import java.io.*;
import java.math.BigInteger;

public class Trace {
    public static void main(String[] args) throws IOException {
        var input = new BufferedReader(new InputStreamReader(System.in));
        var out = new PrintWriter(new BufferedWriter(new OutputStreamWriter(System.out)));
        TokenLab lab = null;
        for (String line; (line=input.readLine())!=null;) {
            String[] f=line.split(" ");
            BigInteger n=f.length==2?new BigInteger(f[1]):BigInteger.ZERO;
            try {
                switch(f[0]) {
                    case "enter" -> lab.enter(n);
                    case "choose" -> lab.choose(n);
                    case "resolve" -> lab.resolve(n);
                    case "turn" -> lab.newTurn();
                    default -> lab=new TokenLab(TokenLab.Scene.valueOf(f[0]),n);
                }
                out.println(lab.snapshot());
            } catch(IllegalArgumentException ex) { out.println("!"+lab.snapshot()); }
        }
        out.flush();
    }
}
