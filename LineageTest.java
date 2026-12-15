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
        check("대상 컬럼", "SAL_GRADE".equals(r.target));
        check("1단계", t.steps.get(0).depth == 1 && t.steps.get(0).location.equals("[메인 쿼리]")
                && t.steps.get(0).expr.equals("X.SAL_GRADE"));
        check("2단계", t.steps.get(1).depth == 2 && t.steps.get(1).location.equals("[인라인 뷰 X]")
                && t.steps.get(1).expr.equals("CASE WHEN NVL(B.SAL, 0) >= 5000 THEN 'H' ELSE 'L' END"));
        check("원천 SALARY.SAL", t.origins.size() == 1 && t.origins.contains("SALARY.SAL"));
        check("가공 로직", t.logic.size() == 1
                && t.logic.get(0).equals("SAL 값이 NULL이면 0으로 바꾼 뒤, 5000 이상이면 'H', 그 밖에는 'L'로 바꿉니다."));
        check("영향 조건(LEFT JOIN)", t.conditions.get(0).startsWith(
                "- LEFT JOIN SALARY B ON A.EMP_ID = B.EMP_ID AND B.YEAR = '2026'"));
        check("영향 조건(WHERE)", t.conditions.get(1).startsWith("- WHERE A.USE_YN = 'Y'"));
        check("관련 쿼리 발췌", t.extracts.size() == 1 && t.extracts.get(0).equals(
                "SELECT CASE WHEN NVL(B.SAL, 0) >= 5000 THEN 'H'\n"
                        + "            ELSE 'L'\n"
                        + "       END AS SAL_GRADE\n"
                        + "  FROM EMP A\n"
                        + "  LEFT JOIN SALARY B\n"
                        + "    ON A.EMP_ID = B.EMP_ID\n"
                        + "   AND B.YEAR   = '2026'\n"
                        + " WHERE A.USE_YN = 'Y'"));

        // ---- 명세가 있으면 설명을 붙인다
        TableSpec spec = TableSpec.fromString("SALARY,SAL,급여\nSALARY,EMP_ID,사원ID\nSALARY,YEAR,연도\n");
        r = trace(sql, "sal_grade", spec);
        check("명세 설명 사용", r.traces.get(0).logic.get(0).startsWith("급여(SAL) 값이 NULL이면 0으로"));

        // ---- 없는 컬럼 → 후보 목록
        r = trace(sql, "nope", null);
        check("후보 목록", r.message != null && r.candidates.contains("EMP_NM") && r.candidates.contains("SAL_GRADE"));

        // ---- 같은 이름이 둘 → 애매함
        r = trace("select a.x, b.x from a, b where a.k = b.k", "x", null);
        check("애매한 컬럼", r.message != null && r.candidates.size() == 2);

        // ---- WITH 절 + 집계
        r = trace("with s as (select d.dept_id, sum(nvl(e.sal,0)) tot from dept d, emp e where d.dept_id = e.dept_id(+) group by d.dept_id) "
                + "select s.dept_id, s.tot from s", "tot", null);
        t = r.traces.get(0);
        check("WITH 경로", t.steps.size() == 2 && t.steps.get(1).location.equals("[WITH절 S]"));
        check("WITH 원천", t.origins.contains("EMP.SAL"));
        check("집계 설명", t.logic.get(0).contains("합계"));
        boolean outer = false, group = false;
        for (String c : t.conditions) {
            outer |= c.contains("(+)") && c.contains("아우터 조인");
            group |= c.startsWith("- GROUP BY D.DEPT_ID");
        }
        check("(+) 아우터 조인/GROUP BY 조건", outer && group);

        // ---- UNION 은 블록마다
        r = trace("select a.nm from emp a union all select b.nm2 from emp_hist b", "nm", null);
        check("UNION 블록별 추적", r.traces.size() == 2 && r.traces.get(0).origins.contains("EMP.NM")
                && r.traces.get(1).origins.contains("EMP_HIST.NM2"));

        // ---- SELECT * : 명세 없으면 확인 불가
        r = trace("select x.nm from (select * from emp) x", "nm", null);
        check("SELECT * 확인 불가", firstOrigin(r).startsWith("확인 불가"));
        r = trace("select x.nm from (select * from emp) x", "nm", TableSpec.fromString("EMP,NM,이름"));
        check("SELECT * + 명세 → 확인", r.traces.get(0).origins.contains("EMP.NM"));

        // ---- 별칭 없는 컬럼, 테이블 여럿 → 확인 불가
        r = trace("select nm from emp a, dept b where a.k = b.k", "nm", null);
        check("소속 불명 컬럼 확인 불가", firstOrigin(r).startsWith("확인 불가"));

        // ---- 스칼라 서브쿼리
        r = trace("select a.id, (select max(b.amt) from pay b where b.id = a.id) max_amt from emp a", "max_amt", null);
        check("스칼라 서브쿼리 추적", r.traces.get(0).origins.contains("PAY.AMT"));

        System.out.println(trace(sql, "sal_grade", null).toText());
        System.out.println("LineageTest: 성공 " + pass + " / 실패 " + fail);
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
            System.out.println("[실패] " + name);
        }
    }
}
