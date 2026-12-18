import java.util.Arrays;
import java.util.List;

/**
 * 구조·조인 분석 테스트 (main 실행)
 * 실행: java -Dfile.encoding=UTF-8 -cp classes AnalyzerTest
 */
public class AnalyzerTest {

    static int pass = 0, fail = 0;

    public static void main(String[] args) {
        // ---- 카테시안 곱 의심
        SqlAnalyzer.Result r = run("select * from a, b, c where a.id = b.id");
        check("\uce74\ud14c\uc2dc\uc548 \uac10\uc9c0", r.riskCount == 1 && has(r, "C: ") && has(r, "\uce74\ud14c\uc2dc\uc548"));
        // DUAL·1행 인라인 뷰·1행 WITH 는 의도된 곱으로 본다
        r = run("with p as (select max(dt) mx from h) select * from a, dual, (select :ym ym from dual) q, p, (select count(*) c from u) z");
        check("1\ud589 \uacb0\ud569 \uc81c\uc678", r.riskCount == 0);
        // 별칭 없는 컬럼끼리 조건이 있으면 판단하지 않는다
        r = run("select * from a, b where id = b_id");
        check("\ubcc4\uce6d \uc5c6\ub294 \uc870\uac74\uc740 \ud310\ub2e8 \ubcf4\ub958", r.riskCount == 0 && has(r, "\ud310\ub2e8\ud558\uc9c0 \uc54a\uc558\uc2b5\ub2c8\ub2e4"));
        // 테이블 함수가 앞 테이블을 참조하면 이어진 것으로 본다
        r = run("select * from t, table(t.items) x, json_table(t.doc, '$' columns (a path '$.a')) j");
        check("\ud14c\uc774\ube14 \ud568\uc218 \ucc38\uc870", r.riskCount == 0);
        r = run("select * from t, lateral (select * from u where u.id = t.id) v");
        check("LATERAL", r.riskCount == 0);

        // ---- (+) 아우터 조인인데 (+) 빠진 조건
        r = run("select * from a, b where a.id = b.id(+) and b.use_yn = 'Y'");
        check("(+) \ub204\ub77d", r.riskCount == 1 && has(r, "B: (+)"));
        r = run("select * from a, b where a.id = b.id(+) and b.use_yn(+) = 'Y' and nvl(b.flag, 'N') = 'N' and b.id is null");
        check("(+)\u00b7NVL\u00b7IS NULL \uc815\uc0c1", r.riskCount == 0);

        // ---- LEFT JOIN 을 WHERE 에서 거름
        r = run("select * from a left join b on b.id = a.id where b.status = 'A' and a.x = 1");
        check("LEFT JOIN \u2192 INNER", r.riskCount == 1 && has(r, "B: LEFT JOIN"));
        r = run("select * from a left join b on b.id = a.id and b.status = 'A' where (b.k is null or b.k = 1) and coalesce(b.v, 0) = 0");
        check("LEFT JOIN \uc815\uc0c1 \uc870\uac74", r.riskCount == 0);

        // ---- ON 에 조인 대상 컬럼 없음
        r = run("select * from a join b on b.id = a.id join c on a.k = b.k");
        check("ON \ub300\uc0c1 \uceec\ub7fc \uc5c6\uc74c", r.riskCount == 1 && has(r, "C: ON"));

        // ---- 같은 테이블 여러 번 (참고)
        r = run("select * from emp a, emp b where a.mgr = b.id");
        check("\uac19\uc740 \ud14c\uc774\ube14 \ucc38\uace0", r.riskCount == 0 && has(r, "EMP \ub97c A, B \ub85c 2\ubc88"));

        // ---- 구조 개요 + 행 번호
        String sql = "with w as (select id from t) select x.id, (select max(v) from u where u.id = x.id) mv from (select id from w) x"
                + " where exists (select 1 from z where z.id = x.id) union all select id, 0 from t2";
        SqlFormatter.Result fr = new SqlFormatter().format(sql);
        r = new SqlAnalyzer(null, fr.outLines).analyze(fr.statements);
        check("\uad6c\uc870 \ub77c\ubca8", has(r, "\u25a0 WITH W") && has(r, "\uba54\uc778 \ucffc\ub9ac \u00b7 \uac08\ub798 1")
                && has(r, "SELECT \ud56d\ubaa9 MV \uc758 \uc2a4\uce7c\ub77c \uc11c\ube0c\ucffc\ub9ac") && has(r, "\uc778\ub77c\uc778 \ubdf0 X")
                && has(r, "WHERE \uc758 EXISTS \uc11c\ube0c\ucffc\ub9ac") && has(r, "UNION ALL \uac08\ub798 2"));
        check("\ube14\ub85d \uc218", r.blockCount == 6);
        String[] out = fr.output.split("\n");
        boolean linesOk = true;
        for (SqlAnalyzer.Line l : r.lines) {
            if (l.text.contains("\uc778\ub77c\uc778 \ubdf0 X")) {
                linesOk = l.line > 0 && out[l.line - 1].contains("(SELECT ID");
            }
        }
        check("\ud589 \ubc88\ud638", linesOk);

        // ---- 명세 설명 표시
        TableSpec spec = TableSpec.fromString("EMP,,\uc0ac\uc6d0\nDEPT,,\ubd80\uc11c\n");
        fr = new SqlFormatter().format("select * from emp e join dept d on d.id = e.dept_id");
        r = new SqlAnalyzer(spec, fr.outLines).analyze(fr.statements);
        check("\uba85\uc138 \uc124\uba85", has(r, "EMP \uc0ac\uc6d0") && has(r, "DEPT \ubd80\uc11c"));

        // ---- iBatis: 문장마다 펼쳐서 분석
        SqlMateEngine.Report rep = SqlMateEngine.process("<sqlMap><select id=\"a\">select * from t1 x, t2 y"
                + " <isNotEmpty property=\"k\" prepend=\"where\">x.id = y.id</isNotEmpty></select>"
                + "<select id=\"b\">select * from t3 p, t4 q where p.id = q.id(+) and q.c = #c#</select></sqlMap>", null, null);
        check("iBatis \ubd84\uc11d", rep.analysis != null && rep.analysis.riskCount == 1 && has(rep.analysis, "<select id=\"a\">")
                && has(rep.analysis, "<select id=\"b\">") && has(rep.analysis, "Q: (+)"));

        // ---- DML
        r = run("update t a set a.v = (select max(v) from u b, c where b.id = a.id) where exists (select 1 from d where d.id = a.id)");
        check("UPDATE \ud558\uc704 \uc11c\ube0c\ucffc\ub9ac", has(r, "UPDATE T A") && has(r, "SET") && r.riskCount == 1);

        // ---- 쿼리 트리
        r = run("select a.x, (select max(y) from u where u.k = a.k) my from (select k, x from t) a join v on v.k = a.k where a.x in (select x from w) order by 1");
        String tree = r.skeleton.toTree();
        check("\ucffc\ub9ac \ud2b8\ub9ac", tree.startsWith("\uba54\uc778 \ucffc\ub9ac\n\u251c SELECT X, MY  (2\uac1c)\n\u2502  \u251c X  \u2190 A.X\n\u2502  \u2514 \uc2a4\uce7c\ub77c \uc11c\ube0c\ucffc\ub9ac \u2192 MY\n")
                && tree.contains("\u251c FROM\n\u2502  \u251c A  \uc778\ub77c\uc778 \ubdf0\n\u2502  \u2502  \u251c SELECT K, X  (2\uac1c)")
                && tree.contains("\u2502  \u2514 JOIN V  ON V.K = A.K\n")
                && tree.contains("\u251c WHERE  \uc870\uac74 1\uac1c\n\u2502  \u2514 A.X IN (SELECT \u2026)\n\u2502     \u2514 IN \uc11c\ube0c\ucffc\ub9ac\n")
                && tree.endsWith("\u2514 ORDER BY 1\n"));
        // 전체 구조: 서브쿼리 없는 컬럼도 SELECT 아래 순서대로 (컬럼이 하나뿐인 SELECT 는 빼고)
        check("\ucffc\ub9ac \ud2b8\ub9ac \ucef4\ub7fc \uc21c\uc11c", tree.contains("\u2502  \u2502  \u251c SELECT K, X  (2\uac1c)\n\u2502  \u2502  \u2502  \u251c K\n\u2502  \u2502  \u2502  \u2514 X\n")
                && !tree.contains("MAX(Y)  \u2190") && !tree.contains("MAX(Y)\n\u2502  \u2502     \u2502  \u2514"));
        if (!tree.startsWith("\uba54\uc778 \ucffc\ub9ac")) {
            System.out.println(tree);
        }
        SqlMateEngine.Report rp = SqlMateEngine.process("<select id=\"q\">select a from t <isNotEmpty property=\"p\">where b = #p#</isNotEmpty></select>", null, null, false);
        String itree = rp.analysis.skeleton.toTree();
        check("iBatis \ucffc\ub9ac \ud2b8\ub9ac", itree.contains("q") && itree.contains("\u251c FROM") && itree.contains("B = #p#"));
        if (!itree.contains("B = #p#")) {
            System.out.println(itree);
        }
        // CASE 안의 서브쿼리는 "CASE → 컬럼" 아래 WHEN·ELSE 로 묶는다 (스칼라 서브쿼리로 따로 보이지 않게)
        {
            String caseQ = "SELECT O.ORDER_NO, CASE WHEN (SELECT COUNT(*) FROM TB_RETURN R WHERE R.ORDER_NO = O.ORDER_NO) > 0 THEN 'RET'"
                    + " WHEN EXISTS (SELECT 1 FROM TB_CANCEL C WHERE C.ORDER_NO = O.ORDER_NO) THEN (SELECT 'C' FROM DUAL)"
                    + " ELSE (SELECT S.STAT_NM FROM TB_STAT S WHERE S.STAT_CD = O.STAT_CD) END ORDER_STAT,"
                    + " (SELECT U.CUST_NM FROM TB_CUST U WHERE U.CUST_ID = O.CUST_ID) CUST_NM FROM TB_ORDER O";
            String ctree = SqlMateEngine.process(caseQ, null, new java.util.ArrayList<String>(), false).analysis.skeleton.toTree();
            check("CASE 안 서브쿼리 묶기", ctree.contains("CASE \u2192 ORDER_STAT\n") && ctree.contains("WHEN (SELECT \u2026) > 0\n")
                    && ctree.contains("WHEN EXISTS (SELECT \u2026)\n") && ctree.contains("THEN 서브쿼리\n") && ctree.contains("ELSE\n")
                    && !ctree.contains("스칼라 서브쿼리 \u2192 ORDER_STAT") && ctree.contains("스칼라 서브쿼리 \u2192 CUST_NM"));
            if (!ctree.contains("CASE \u2192 ORDER_STAT")) {
                System.out.println("   실제:\n" + ctree);
            }
        }
        {
            // CASE 의 WHEN 서브쿼리 안에 또 스칼라 서브쿼리가 있어도 CASE 마디에 결과 컬럼 이름이 붙는다
            String nestQ = "SELECT CASE WHEN (SELECT NVL((SELECT SUM(P.PAY_AMT) FROM TB_PAY P WHERE P.CUST_NO = C.CUST_NO), 0) FROM DUAL) > 0"
                    + " THEN 'PAID' ELSE '' END PAY_STAT FROM TB_CUST C";
            String ntree = SqlMateEngine.process(nestQ, null, new java.util.ArrayList<String>(), false).analysis.skeleton.toTree();
            check("CASE 안 겹친 서브쿼리 이름", ntree.contains("CASE \u2192 PAY_STAT\n"));
            // 한 SELECT 항목 안에 나란히 있는 서브쿼리 둘은 같은 이름(둘 다 스칼라 서브쿼리)
            String twoQ = "SELECT NVL((SELECT SUM(A.AMT) FROM TB_A A WHERE A.K = C.K), 0) + NVL((SELECT COUNT(1) FROM TB_B B WHERE B.K = C.K), 0) AS TOT FROM TB_CUST C";
            String ttree = SqlMateEngine.process(twoQ, null, new java.util.ArrayList<String>(), false).analysis.skeleton.toTree();
            int first = ttree.indexOf("\uc2a4\uce7c\ub77c \uc11c\ube0c\ucffc\ub9ac \u2192 TOT");
            check("나란한 스칼라 서브쿼리 이름 같게", first >= 0 && ttree.indexOf("\uc2a4\uce7c\ub77c \uc11c\ube0c\ucffc\ub9ac \u2192 TOT", first + 1) > first);
            if (first < 0) {
                System.out.println("   실제:\n" + ttree);
            }
            if (!ntree.contains("CASE \u2192 PAY_STAT")) {
                System.out.println("   실제:\n" + ntree);
            }
        }

        System.out.println("AnalyzerTest: \uc131\uacf5 " + pass + " / \uc2e4\ud328 " + fail);
        if (fail > 0) {
            System.exit(1);
        }
    }

    static SqlAnalyzer.Result run(String sql) {
        SqlParser p = new SqlParser(SqlTokenizer.tokenize(sql));
        List<SqlParser.Statement> sts = p.parseStatements();
        if (p.hasErrors()) {
            throw new IllegalStateException("parse error: " + Arrays.toString(p.getIssues().toArray()));
        }
        return new SqlAnalyzer(null, null).analyze(sts);
    }

    static boolean has(SqlAnalyzer.Result r, String s) {
        return r.toText().contains(s);
    }

    static void check(String name, boolean ok) {
        if (ok) {
            pass++;
        } else {
            fail++;
            System.out.println("[\uc2e4\ud328] " + name);
        }
    }
}
