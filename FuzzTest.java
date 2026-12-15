/**
 * 견고성 테스트: 무작위 토큰 조합을 넣어 예외 없이 끝나는지, 포매팅 결과가 항상 토큰 비교를 통과하는지 확인한다.
 * 실행: java -cp classes FuzzTest
 */
import java.util.*;
public class FuzzTest {
    public static void main(String[] a) {
        String[] parts = {"select","from","where","and","or","(",")",",","a.x","b","'s'","1","=","<=","case","when","then","else","end","group","by","order","union","all","join","left","on","nvl","--c\n","/*c*/","#p#",":v","in","exists","with","as","*","+","-","||","over","partition","between","is","null","not","distinct",";","<isNotEmpty property=\"x\">","</isNotEmpty>","<![CDATA[","]]>"};
        Random r = new Random(42);
        int exc = 0, unverified = 0, formatted = 0;
        for (int i = 0; i < 5000; i++) {
            StringBuilder sb = new StringBuilder();
            int n = 3 + r.nextInt(25);
            if (r.nextBoolean()) sb.append("select a.x, b from t a where ");
            for (int k = 0; k < n; k++) sb.append(parts[r.nextInt(parts.length)]).append(r.nextInt(4)==0?"\n":" ");
            String s = sb.toString();
            try {
                SqlFormatterMain.Report rep = SqlFormatterMain.process(s, null, Arrays.asList("x"));
                if (!rep.hasErrors) { formatted++; if (!rep.verified) { unverified++; if (unverified < 4) System.out.println("UNVERIFIED: " + s + "\n" + rep.warnings); } }
            } catch (Throwable t) { exc++; if (exc < 4) { System.out.println("EXC: " + s); t.printStackTrace(System.out);} }
        }
        System.out.println("FuzzTest: \uBB34\uC791\uC704 \uC785\uB825 5000\uAC74, \uC608\uC678 " + exc + "\uAC74, \uD3EC\uB9E4\uD305 " + formatted + "\uAC74 \uC911 \uAC80\uC99D \uC2E4\uD328 " + unverified + "\uAC74");
        if (exc > 0 || unverified > 0) {
            System.exit(1);
        }
    }
}
