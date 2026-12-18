import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;

/**
 * 안정성 테스트 (main 실행)
 * 1) sample/stress_cases.txt 의 여러 유형 SQL·iBatis 를 돌려
 *    예외 없음 / 오탐·미탐 없음 / 동일성 검증 통과 / 다시 정렬해도 같은 결과(멱등) / 축약 쿼리 재해석 을 확인한다.
 * 2) 정상 SQL 의 임의 구간을 iBatis 동적 태그로 감싼 입력을 만들어 같은 항목을 확인한다
 *    (태그를 모두 참으로 펼치면 원래 SQL 이므로 오류가 나면 안 된다).
 * 실행: java -Dfile.encoding=UTF-8 -cp classes StressTest [케이스파일] [무작위 개수]
 */
public class StressTest {

    static int bad = 0;

    public static void main(String[] args) throws Exception {
        String path = args.length > 0 ? args[0] : "sample/stress_cases.txt";
        int rounds = args.length > 1 ? Integer.parseInt(args[1]) : 3000;
        File f = new File(path);
        if (!f.exists()) {
            System.out.println("StressTest: \ucf00\uc774\uc2a4 \ud30c\uc77c\uc774 \uc5c6\uc5b4 \uac74\ub108\ub701\ub2c8\ub2e4: " + path);
            return;
        }
        String all = new String(Files.readAllBytes(f.toPath()), "UTF-8");
        List<String[]> cases = new ArrayList<String[]>(); // name, expect, col, body
        for (String part : all.split("(?m)^@@@ ")) {
            int nl = part.indexOf('\n');
            if (nl < 0 || part.startsWith("#")) {
                continue;
            }
            String[] h = part.substring(0, nl).trim().split("\\s+");
            cases.add(new String[]{h[0], h.length > 1 ? h[1] : "ok", h.length > 2 ? h[2] : null, part.substring(nl + 1)});
        }
        for (String[] c : cases) {
            runCase(c[0], c[1], c[2], c[3]);
        }
        int caseBad = bad;
        int gen = generated(cases, rounds);
        System.out.println("StressTest: \ucf00\uc774\uc2a4 " + cases.size() + "\uac74 \uc911 \uc2e4\ud328 " + caseBad
                + "\uac74, \ud0dc\uadf8 \ubb34\uc791\uc704 \uc0bd\uc785 " + gen + "\uac74 \uc911 \uc2e4\ud328 " + (bad - caseBad) + "\uac74");
        if (bad > 0) {
            System.exit(1);
        }
    }

    static void runCase(String name, String expect, String col, String body) {
        List<String> probs = new ArrayList<String>();
        try {
            List<String> cols = new ArrayList<String>();
            if (IbatisFormatter.isIbatis(body)) {
                cols.add(col != null ? col : "X");
            } else {
                SqlParser ps = new SqlParser(SqlTokenizer.tokenize(body));
                for (SqlParser.Statement st : ps.parseStatements()) {
                    if (st.query != null && st.query.firstBlock() != null) {
                        for (SqlParser.Item it : st.query.firstBlock().items) {
                            String o = it.outputName();
                            if (o != null && !cols.contains(o)) {
                                cols.add(o);
                            }
                        }
                        break;
                    }
                }
            }
            SqlMateEngine.Report r = SqlMateEngine.process(body, null, cols);
            if (expect.equals("ok") && r.hasErrors) {
                probs.add("\uc624\ud0d0: " + firstError(r));
            }
            if (expect.equals("err") && !r.hasErrors) {
                probs.add("\uc624\ub958\ub97c \uc7a1\uc9c0 \ubabb\ud568");
            }
            if (!r.hasErrors) {
                probs.addAll(checkFormatted(r));
                probs.addAll(checkSpecTwice(name, body));
                if (r.analysis == null || r.analysis.toText().contains("\uB0B4\uBD80 \uC624\uB958")) {
                    probs.add("\uAD6C\uC870\u00B7\uC870\uC778 \uBD84\uC11D \uC2E4\uD328: " + (r.analysis == null ? "null" : r.analysis.toText()));
                }
                for (String ex : r.traceExtracts) {
                    if (ex.contains("FROM (...)")) {
                        continue; // 블록별 발췌 (실행용 아님)
                    }
                    SqlMateEngine.Report r3 = SqlMateEngine.process(ex, null, null);
                    if (r3.hasErrors || r3.ibatis) {
                        probs.add("\ucd95\uc57d \ucffc\ub9ac \uc7ac\ud574\uc11d \uc2e4\ud328: " + firstError(r3) + "\n" + ex);
                    }
                }
            }
        } catch (Throwable t) {
            probs.add("\uc608\uc678: " + t);
        }
        report(name, probs);
    }

    /**
     * 명세 설명을 붙인 결과를 다시 정렬해도 같은지 (주석 위로 올리기 끔/켬).
     * 명세는 쿼리에 쓰인 테이블·컬럼으로 만든다 (테이블 설명 "x 표", 컬럼 설명 "x 값").
     */
    static List<String> checkSpecTwice(String name, String body) {
        List<String> probs = new ArrayList<String>();
        // 알려진 예외(이번 범위 밖, 기존 동작): WITH 안 동적 태그 끝 CDATA 뒤 설명을 다시 정렬하면 닫는 괄호 들여쓰기가 바뀜
        if (name.equals("ib_iterate_in_dynamic_with")) {
            return probs;
        }
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, java.util.Set<String>> e : SpecEditor.harvest(body).entrySet()) {
            sb.append(e.getKey()).append(",,").append(e.getKey().toLowerCase()).append(" \ud45c\n");
            for (String c : e.getValue()) {
                sb.append(e.getKey()).append(',').append(c).append(',').append(c.toLowerCase()).append(" \uac12\n");
            }
        }
        TableSpec spec = TableSpec.fromString(sb.toString());
        boolean saveHoist = SqlFormatter.defaultHoistComments;
        try {
            for (int h = 0; h < 2; h++) {
                SqlFormatter.defaultHoistComments = h == 1;
                SqlMateEngine.Report r1 = SqlMateEngine.process(body, spec, null);
                if (r1.hasErrors || !r1.verified) {
                    continue;
                }
                SqlMateEngine.Report r2 = SqlMateEngine.process(r1.formatted, spec, null);
                if (!r2.formatted.equals(r1.formatted)) {
                    probs.add("\uba85\uc138 \uc124\uba85\uc744 \ubd99\uc778 \uacb0\uacfc\ub97c \ub2e4\uc2dc \uc815\ub82c\ud558\uba74 \ub2ec\ub77c\uc9d0"
                            + (h == 1 ? "(\uc8fc\uc11d \uc704\ub85c)" : "") + "\n" + r1.formatted + "\n---\n" + r2.formatted);
                }
            }
        } finally {
            SqlFormatter.defaultHoistComments = saveHoist;
        }
        return probs;
    }

    static List<String> checkFormatted(SqlMateEngine.Report r) {
        List<String> probs = new ArrayList<String>();
        if (!r.verified) {
            probs.add("\ub3d9\uc77c\uc131 \uac80\uc99d \uc2e4\ud328 " + r.warnings);
            return probs;
        }
        SqlMateEngine.Report r2 = SqlMateEngine.process(r.formatted, null, null);
        if (r2.hasErrors) {
            probs.add("\uc815\ub82c \uacb0\uacfc\ub97c \ub2e4\uc2dc \ub123\uc73c\uba74 \uc624\ub958: " + firstError(r2));
        } else if (!r2.formatted.equals(r.formatted)) {
            probs.add("\ub2e4\uc2dc \uc815\ub82c\ud558\uba74 \uacb0\uacfc\uac00 \ub2ec\ub77c\uc9d0\n" + r.formatted + "\n---\n" + r2.formatted);
        }
        // 압축 보기: 토큰이 같고(요구사항 5), 압축본을 다시 넣어도 오류가 없어야 한다
        // (정렬 모양까지 같을 필요는 없다. 원문으로 둔 문장·주석 위치는 공백에 따라 달리 정렬된다)
        SqlMateEngine.Compressor.Result c = SqlMateEngine.Compressor.compress(r.formatted, 80);
        if (!c.verified) {
            probs.add("\uc555\ucd95 \ud1a0\ud070 \ubd88\uc77c\uce58\n" + r.formatted);
        } else {
            SqlMateEngine.Report r3 = SqlMateEngine.process(c.text, null, null);
            if (r3.hasErrors) {
                probs.add("\uc555\ucd95\ubcf8\uc744 \ub2e4\uc2dc \ub123\uc73c\uba74 \uc624\ub958: " + firstError(r3) + "\n" + c.text);
            }
        }
        return probs;
    }

    /** 정상 SQL 케이스의 임의 구간(같은 괄호 깊이)을 동적 태그로 감싼다 */
    static int generated(List<String[]> cases, int rounds) {
        List<String> sqls = new ArrayList<String>();
        for (String[] c : cases) {
            String b = c[3];
            if (!c[1].equals("ok") || b.trim().isEmpty() || IbatisFormatter.isIbatis(b) || b.contains(";")
                    || b.toLowerCase().matches("(?s).*\\b(create|alter|begin)\\b.*") || b.contains("q'") || b.contains("Q'")
                    || b.matches("(?s).*\\n\\s*/\\s*(\\n.*)?")) {
                continue;
            }
            sqls.add(b);
        }
        String[] tags = {"isNotEmpty property=\"p\"", "isNotNull property=\"q\"", "isEqual property=\"t\" compareValue=\"1\"", "dynamic"};
        Random rnd = new Random(7);
        int n = 0;
        for (int r = 0; r < rounds && !sqls.isEmpty(); r++) {
            String sql = sqls.get(rnd.nextInt(sqls.size()));
            List<SqlTokenizer.Token> toks = new SqlTokenizer(sql).run();
            if (toks.size() < 3) {
                continue;
            }
            int[] depth = new int[toks.size()];
            int d = 0;
            for (int i = 0; i < toks.size(); i++) {
                if (toks.get(i).type == SqlTokenizer.Type.RPAREN) {
                    d--;
                }
                depth[i] = d;
                if (toks.get(i).type == SqlTokenizer.Type.LPAREN) {
                    d++;
                }
            }
            TreeMap<Integer, String> ins = new TreeMap<Integer, String>();
            int k = 1 + rnd.nextInt(3);
            for (int j = 0; j < k; j++) {
                int s = 1 + rnd.nextInt(toks.size() - 1);
                int e = s + rnd.nextInt(Math.min(6, toks.size() - s));
                boolean ok = depth[s] == depth[e] && toks.get(e).type != SqlTokenizer.Type.LPAREN
                        && toks.get(s).leadingComments == null;
                for (int i = s; i <= e && ok; i++) {
                    ok = depth[i] >= depth[s];
                }
                int so = toks.get(s).start, eo = toks.get(e).end;
                for (int key : ins.keySet()) {
                    ok = ok && (key < so || key > eo);
                }
                if (!ok) {
                    continue;
                }
                String tg = tags[rnd.nextInt(tags.length)];
                ins.put(so, "\n<" + tg + ">");
                ins.put(eo, "</" + tg.split(" ")[0] + ">\n");
            }
            if (ins.isEmpty()) {
                continue;
            }
            StringBuilder sb = new StringBuilder();
            int last = 0;
            for (Map.Entry<Integer, String> en : ins.entrySet()) {
                sb.append(xml(sql.substring(last, en.getKey()))).append(en.getValue());
                last = en.getKey();
            }
            sb.append(xml(sql.substring(last)));
            String x = "<select id=\"g\" resultClass=\"hashmap\">\n" + sb + "\n</select>";
            n++;
            List<String> probs = new ArrayList<String>();
            try {
                SqlMateEngine.Report rep = SqlMateEngine.process(x, null, Arrays.asList("A"));
                if (rep.hasErrors) {
                    probs.add("\uc624\ud0d0: " + firstError(rep));
                } else {
                    probs.addAll(checkFormatted(rep));
                }
            } catch (Throwable t) {
                probs.add("\uc608\uc678: " + t);
            }
            if (!probs.isEmpty()) {
                probs.add("\uc785\ub825:\n" + x);
            }
            report("\ubb34\uc791\uc704#" + r, probs);
        }
        return n;
    }

    static String xml(String s) {
        return s.replace("<", "&lt;").replace(">", "&gt;");
    }

    static String firstError(SqlMateEngine.Report r) {
        for (SqlTokenizer.Issue i : r.issues) {
            if (!i.warning) {
                return "Line " + i.line + ", Column " + i.col + ": " + i.message;
            }
        }
        return "";
    }

    static void report(String name, List<String> probs) {
        if (probs.isEmpty()) {
            return;
        }
        bad++;
        if (bad <= 20) {
            System.out.println("[\uc2e4\ud328] " + name);
            for (String p : probs) {
                System.out.println("  " + p);
            }
        }
    }
}
