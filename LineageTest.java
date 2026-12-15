import java.util.List;

/**
 * 4단계 Lineage(컬럼 추적) 테스트 (main 실행)
 * 컴파일: javac -encoding UTF-8 SqlTokenizer.java SqlParser.java TableSpec.java SqlFormatter.java SqlLineage.java LineageTest.java
 * 실행  : java LineageTest
 */
public class LineageTest {

    static int pass = 0, fail = 0;

    public static void main(String[] args) {
        // ---- 예시 2
        String sql = "select x.emp_nm, x.sal_grade from (select a.emp_nm, case when nvl(b.sal,0) >= 5000 then 'H' else 'L' end as sal_grade "
                + "from emp a left join salary b on a.emp_id=b.emp_id and b.year='2026' where a.use_yn='Y') x";
        SqlLineage.Result r = trace(sql, "sal_grade", null);
        SqlLineage.Trace t = r.traces.get(0);
        check("\uB300\uC0C1 \uCEEC\uB7FC", "SAL_GRADE".equals(r.target));
        check("1\uB2E8\uACC4", t.steps.get(0).depth == 1 && t.steps.get(0).location.equals("[\uBA54\uC778 \uCFFC\uB9AC]")
                && t.steps.get(0).expr.equals("X.SAL_GRADE"));
        check("2\uB2E8\uACC4", t.steps.get(1).depth == 2 && t.steps.get(1).location.equals("[\uC778\uB77C\uC778 \uBDF0 X]")
                && t.steps.get(1).expr.equals("CASE WHEN NVL(B.SAL, 0) >= 5000 THEN 'H' ELSE 'L' END"));
        check("\uC6D0\uCC9C SALARY.SAL", t.origins.size() == 1 && t.origins.contains("SALARY.SAL"));
        check("\uAC00\uACF5 \uB85C\uC9C1", t.logic.size() == 1
                && t.logic.get(0).equals("SAL \uAC12\uC774 NULL\uC774\uBA74 0\uC73C\uB85C \uBC14\uAFBC \uB4A4, 5000 \uC774\uC0C1\uC774\uBA74 'H', \uADF8 \uBC16\uC5D0\uB294 'L'\uB85C \uBC14\uAFC9\uB2C8\uB2E4."));
        check("\uC601\uD5A5 \uC870\uAC74(LEFT JOIN)", t.conditions.get(0).startsWith(
                "- LEFT JOIN SALARY B ON A.EMP_ID = B.EMP_ID AND B.YEAR = '2026'"));
        check("\uC601\uD5A5 \uC870\uAC74(WHERE)", t.conditions.get(1).startsWith("- WHERE A.USE_YN = 'Y'"));
        check("\uAD00\uB828 \uCFFC\uB9AC \uBC1C\uCDCC", t.extracts.size() == 1 && t.extracts.get(0).equals(
                "SELECT CASE WHEN NVL(B.SAL, 0) >= 5000 THEN 'H'\n"
                        + "            ELSE 'L'\n"
                        + "       END AS SAL_GRADE\n"
                        + "  FROM EMP A\n"
                        + "  LEFT JOIN SALARY B\n"
                        + "    ON A.EMP_ID = B.EMP_ID\n"
                        + "   AND B.YEAR   = '2026'\n"
                        + " WHERE A.USE_YN = 'Y'"));

        // ---- 명세가 있으면 설명을 붙인다
        TableSpec spec = TableSpec.fromString("SALARY,SAL,\uAE09\uC5EC\nSALARY,EMP_ID,\uC0AC\uC6D0ID\nSALARY,YEAR,\uC5F0\uB3C4\n");
        r = trace(sql, "sal_grade", spec);
        check("\uBA85\uC138 \uC124\uBA85 \uC0AC\uC6A9", r.traces.get(0).logic.get(0).startsWith("\uAE09\uC5EC(SAL) \uAC12\uC774 NULL\uC774\uBA74 0\uC73C\uB85C"));

        // ---- 없는 컬럼 → 후보 목록
        r = trace(sql, "nope", null);
        check("\uD6C4\uBCF4 \uBAA9\uB85D", r.message != null && r.candidates.contains("EMP_NM") && r.candidates.contains("SAL_GRADE"));

        // ---- 같은 이름이 둘 → 애매함
        r = trace("select a.x, b.x from a, b where a.k = b.k", "x", null);
        check("\uC560\uB9E4\uD55C \uCEEC\uB7FC", r.message != null && r.candidates.size() == 2);

        // ---- WITH 절 + 집계
        r = trace("with s as (select d.dept_id, sum(nvl(e.sal,0)) tot from dept d, emp e where d.dept_id = e.dept_id(+) group by d.dept_id) "
                + "select s.dept_id, s.tot from s", "tot", null);
        t = r.traces.get(0);
        check("WITH \uACBD\uB85C", t.steps.size() == 2 && t.steps.get(1).location.equals("[WITH\uC808 S]"));
        check("WITH \uC6D0\uCC9C", t.origins.contains("EMP.SAL"));
        check("\uC9D1\uACC4 \uC124\uBA85", t.logic.get(0).contains("\uD569\uACC4"));
        boolean outer = false, group = false;
        for (String c : t.conditions) {
            outer |= c.contains("(+)") && c.contains("\uC544\uC6B0\uD130 \uC870\uC778");
            group |= c.startsWith("- GROUP BY D.DEPT_ID");
        }
        check("(+) \uC544\uC6B0\uD130 \uC870\uC778/GROUP BY \uC870\uAC74", outer && group);

        // ---- UNION 은 블록마다
        r = trace("select a.nm from emp a union all select b.nm2 from emp_hist b", "nm", null);
        check("UNION \uBE14\uB85D\uBCC4 \uCD94\uC801", r.traces.size() == 2 && r.traces.get(0).origins.contains("EMP.NM")
                && r.traces.get(1).origins.contains("EMP_HIST.NM2"));

        // ---- SELECT * : 명세 없으면 확인 불가
        r = trace("select x.nm from (select * from emp) x", "nm", null);
        check("SELECT * \uD655\uC778 \uBD88\uAC00", firstOrigin(r).startsWith("\uD655\uC778 \uBD88\uAC00"));
        r = trace("select x.nm from (select * from emp) x", "nm", TableSpec.fromString("EMP,NM,\uC774\uB984"));
        check("SELECT * + \uBA85\uC138 \u2192 \uD655\uC778", r.traces.get(0).origins.contains("EMP.NM"));

        // ---- 별칭 없는 컬럼, 테이블 여럿 → 확인 불가
        r = trace("select nm from emp a, dept b where a.k = b.k", "nm", null);
        check("\uC18C\uC18D \uBD88\uBA85 \uCEEC\uB7FC \uD655\uC778 \uBD88\uAC00", firstOrigin(r).startsWith("\uD655\uC778 \uBD88\uAC00"));

        // ---- 스칼라 서브쿼리
        r = trace("select a.id, (select max(b.amt) from pay b where b.id = a.id) max_amt from emp a", "max_amt", null);
        check("\uC2A4\uCE7C\uB77C \uC11C\uBE0C\uCFFC\uB9AC \uCD94\uC801", r.traces.get(0).origins.contains("PAY.AMT"));

        // ---- \uCD95\uC57D \uCFFC\uB9AC: \uCD94\uC801 \uCEEC\uB7FC\uB9CC \uB0A8\uAE30\uACE0 \uD615\uC81C SELECT \uD56D\uBAA9\uC740 \uC81C\uAC70, \uC601\uD5A5 \uC808(WHERE \uC804\uCCB4)\uC740 \uC720\uC9C0
        r = trace("select a, b, c from t where a > 1 and b < 2", "a", null);
        check("\uCD95\uC57D: \uD615\uC81C \uCEEC\uB7FC \uC81C\uAC70", r.traces.get(0).extracts.get(0).equals(
                "SELECT A\n  FROM T\n WHERE A > 1\n   AND B < 2"));

        // ---- \uCD95\uC57D \uCFFC\uB9AC: DISTINCT \uAC00 \uC788\uC73C\uBA74 \uCD9C\uB825 \uBCF4\uC874\uC744 \uC704\uD574 \uCEEC\uB7FC\uC744 \uC81C\uAC70\uD558\uC9C0 \uC54A\uB294\uB2E4
        r = trace("select distinct a, b from t where c = 1", "a", null);
        String distExtract = r.traces.get(0).extracts.get(0);
        check("\uCD95\uC57D: DISTINCT \uCD9C\uB825 \uBCF4\uC874",
                distExtract.contains("SELECT DISTINCT A\n     , B\n") && distExtract.startsWith("-- DISTINCT"));

        System.out.println(trace(sql, "sal_grade", null).toText());
        System.out.println("LineageTest: \uC131\uACF5 " + pass + " / \uC2E4\uD328 " + fail);
        if (fail > 0) {
            System.exit(1);
        }
    }

    static String firstOrigin(SqlLineage.Result r) {
        return r.traces.isEmpty() || r.traces.get(0).origins.isEmpty() ? "" : r.traces.get(0).origins.iterator().next();
    }

    static SqlLineage.Result trace(String sql, String col, TableSpec spec) {
        SqlParser p = new SqlParser(SqlTokenizer.tokenize(sql));
        List<SqlParser.Statement> sts = p.parseStatements();
        return new SqlLineage(spec).trace(sts.get(0), col);
    }

    static void check(String name, boolean ok) {
        if (ok) {
            pass++;
        } else {
            fail++;
            System.out.println("[\uC2E4\uD328] " + name);
        }
    }
}
