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

        // ---- 축약 쿼리: 추적 컬럼만 남기고 형제 SELECT 항목은 제거, 영향 절(WHERE 전체)은 유지
        r = trace("select a, b, c from t where a > 1 and b < 2", "a", null);
        check("\uCD95\uC57D: \uD615\uC81C \uCEEC\uB7FC \uC81C\uAC70", r.traces.get(0).extracts.get(0).equals(
                "SELECT A\n  FROM T\n WHERE A > 1\n   AND B < 2"));

        // ---- 축약 쿼리: DISTINCT 가 있으면 출력 보존을 위해 컬럼을 제거하지 않는다
        r = trace("select distinct a, b from t where c = 1", "a", null);
        String distExtract = r.traces.get(0).extracts.get(0);
        check("\uCD95\uC57D: DISTINCT \uCD9C\uB825 \uBCF4\uC874",
                distExtract.contains("SELECT DISTINCT A\n     , B\n") && distExtract.startsWith("-- DISTINCT"));

        // ---- 실행 가능한 축약: 예시 2 는 인라인 뷰 구조를 유지하고 X.EMP_NM, 뷰 안의 EMP_NM 을 뺀다
        r = trace(sql, "sal_grade", null);
        check("\uc2e4\ud589 \uac00\ub2a5 \ucd95\uc57d: \uc608\uc2dc 2", r.executable != null && r.executable.equals(
                "SELECT X.SAL_GRADE\n"
                        + "  FROM (SELECT CASE WHEN NVL(B.SAL, 0) >= 5000 THEN 'H'\n"
                        + "                    ELSE 'L'\n"
                        + "               END AS SAL_GRADE\n"
                        + "          FROM EMP A\n"
                        + "          LEFT JOIN SALARY B\n"
                        + "            ON A.EMP_ID = B.EMP_ID\n"
                        + "           AND B.YEAR   = '2026'\n"
                        + "         WHERE A.USE_YN = 'Y') X"));

        // ---- 실행 가능한 축약: WITH 의 조인용 컬럼은 남기고 안 쓰는 컬럼·WITH 항목·ORDER BY 는 뺀다
        r = trace("with rp as (select p.emp_id, max(p.pay_dt) last_dt, sum(p.amt) tot from pay p group by p.emp_id),"
                + " unused as (select 1 x from dual)"
                + " select e.emp_id, e.emp_nm, rp.tot from emp e left join rp on rp.emp_id = e.emp_id"
                + " where e.use_yn = 'Y' order by e.emp_nm", "tot", null);
        String ex = r.executable;
        check("\uc2e4\ud589 \uac00\ub2a5 \ucd95\uc57d: WITH \uc815\ub9ac", ex != null && ex.contains("SELECT P.EMP_ID\n")
                && ex.contains("SUM(P.AMT) TOT") && !ex.contains("LAST_DT") && !ex.contains("UNUSED")
                && ex.contains(" ORDER BY E.EMP_NM") && ex.contains("SELECT RP.TOT\n") && ex.contains("GROUP BY P.EMP_ID"));
        check("\uc2e4\ud589 \uac00\ub2a5 \ucd95\uc57d: \ub2e4\uc2dc \ud574\uc11d\ud574\ub3c4 \uc624\ub958 \uc5c6\uc74c", ex != null && reparseOk(ex));

        // ---- 최종 ORDER BY 는 남긴다(행 순서 같게). 뺀 컬럼의 별칭·번호는 원래 식으로, 남은 컬럼 번호는 새 번호로
        r = trace("select a.cust_no, b.cust_nm nm, sum(a.amt) amt from tb_ord a, tb_cust b where a.cust_no = b.cust_no"
                + " group by a.cust_no, b.cust_nm order by nm, a.cust_no desc", "amt", null);
        ex = r.executable;
        check("ORDER BY \uc720\uc9c0: \ube80 \ubcc4\uce6d\uc740 \uc6d0\ub798 \uc2dd", ex != null && ex.endsWith(" ORDER BY B.CUST_NM\n     , A.CUST_NO DESC")
                && ex.startsWith("SELECT SUM(A.AMT) AMT\n") && reparseOk(ex)
                && r.executableNotes.toString().contains("\uc6d0\ubcf8\uacfc \uac19\uc740 \ud589 \uc21c\uc11c"));
        r = trace("select a.cust_no, a.amt from tb_ord a order by 2 desc, 1 nulls last, cust_no", "amt", null);
        ex = r.executable;
        check("ORDER BY \uc720\uc9c0: \uc704\uce58 \ubc88\ud638", ex != null
                && ex.endsWith(" ORDER BY 1 DESC\n     , A.CUST_NO NULLS LAST\n     , A.CUST_NO") && reparseOk(ex));
        // 인라인 뷰 컬럼으로 정렬하면 그 컬럼은 뷰 안에 남는다
        r = trace("select v.cust_no, v.amt from (select x.cust_no, x.amt, x.reg_dt, x.etc from tb_ord x) v order by v.reg_dt",
                "amt", null);
        ex = r.executable;
        check("ORDER BY \uc720\uc9c0: \uc778\ub77c\uc778 \ubdf0 \uc815\ub82c \uceec\ub7fc", ex != null && ex.contains("X.REG_DT") && !ex.contains("X.ETC")
                && !ex.contains("X.CUST_NO") && ex.endsWith(" ORDER BY V.REG_DT"));
        // UNION ALL: 남은 컬럼 번호는 고치고, ORDER BY 가 가리키는 컬럼은 정렬용으로 함께 남긴다
        r = trace("select a.cust_no, a.amt from tb_ord a union all select b.cust_no, b.amt from tb_ord2 b order by 2", "amt", null);
        ex = r.executable;
        check("ORDER BY \uc720\uc9c0: UNION ALL \ubc88\ud638", ex != null && ex.endsWith(" ORDER BY 1") && reparseOk(ex));
        r = trace("select a.cust_no, a.amt from tb_ord a union all select b.cust_no, b.amt from tb_ord2 b order by cust_no", "amt", null);
        ex = r.executable;
        check("ORDER BY \uc720\uc9c0: UNION ALL \uc815\ub82c\uc6a9 \uceec\ub7fc", ex != null && ex.contains("ORDER BY CUST_NO") && ex.contains("B.CUST_NO") && reparseOk(ex)
                && r.executableNotes.toString().contains("\uc815\ub82c\uc6a9\uc73c\ub85c \ub0a8\uae40: CUST_NO"));
        // UNION ALL + 합계 줄(GROUP BY 없는 집계): 정렬 번호가 가리키는 컬럼을 남기고 두 갈래 모두 줄인다
        r = trace("select 1 dv, a.dt, sum(a.amt) amt, sum(a.qty) qty from tb_ord a group by a.dt union all select 2, 'T', sum(b.amt), sum(b.qty) from tb_ord b order by 1, 2", "amt", null);
        ex = r.executable;
        check("UNION ALL \ud569\uacc4 \uc904\ub3c4 \uc904\uc784", ex != null && !ex.contains("QTY") && ex.contains("SUM(B.AMT)") && ex.contains("ORDER BY 1") && reparseOk(ex));
        // $치환$ 정렬·정렬 식 안의 뺀 별칭은 무엇을 가리킬지 확신할 수 없어 뺀다
        r = trace("select a.cust_no, a.amt from tb_ord a order by $sortCol$", "amt", null);
        ex = r.executable;
        check("ORDER BY \ube8c: $\uce58\ud658$", ex != null && !ex.contains("ORDER BY")
                && r.executableNotes.toString().contains("$\uce58\ud658$ \uc73c\ub85c \uc815\ub82c"));
        r = trace("select a.cust_no no, a.amt from tb_ord a order by nvl(no, 0)", "amt", null);
        ex = r.executable;
        check("ORDER BY \ube8c: \uc815\ub82c \uc2dd \uc548\uc758 \ube80 \ubcc4\uce6d", ex != null && !ex.contains("ORDER BY"));

        // ---- 안 쓰이고 한 건만 붙는 LEFT JOIN 은 뺀다 (GROUP BY 키 = ON, WITH 도), 아니면 남긴다
        r = trace("with rp as (select p.emp_id, max(p.pay_dt) last_dt from pay p group by p.emp_id)"
                + " select e.emp_nm, rp.last_dt, s.cnt from emp e left join rp on rp.emp_id = e.emp_id"
                + " left join (select dept_id, count(*) cnt from emp group by dept_id) s on s.dept_id = e.dept_id"
                + " left join bonus b on b.emp_id = e.emp_id", "emp_nm", null);
        ex = r.executable;
        check("\uc548 \uc4f0\ub294 \ud55c \uac74 LEFT JOIN \ube7c\uae30", ex != null && !ex.contains("RP") && !ex.contains("CNT") && !ex.contains("WITH")
                && ex.contains("LEFT JOIN BONUS B") && reparseOk(ex));
        r = trace("select e.emp_nm from emp e left join (select dept_id, loc, count(*) c from emp group by dept_id, loc) s on s.dept_id = e.dept_id", "emp_nm", null);
        check("\ud0a4\uac00 \ubaa8\uc790\ub77c\uba74 LEFT JOIN \uc720\uc9c0", r.executable != null && r.executable.contains("LEFT JOIN"));
        r = trace("select e.emp_nm from emp e left join (select dept_id, count(*) c from emp group by dept_id) s on s.dept_id = e.dept_id where s.c > 1", "emp_nm", null);
        check("WHERE \uc5d0\uc11c \uc4f0\uba74 LEFT JOIN \uc720\uc9c0", r.executable != null && r.executable.contains("LEFT JOIN"));

        // ---- 실행 가능한 축약: UNION(중복 제거)·DISTINCT 는 결과 컬럼을 줄이지 않는다
        r = trace("select a, b from t union select a, b from u", "a", null);
        check("\uc2e4\ud589 \uac00\ub2a5 \ucd95\uc57d: UNION \ubcf4\uc874", r.executable != null && r.executable.contains("SELECT A\n     , B\n  FROM T"));
        r = trace("select x.a, x.b from (select * from t) x", "a", null);
        check("\uc2e4\ud589 \uac00\ub2a5 \ucd95\uc57d: * \uc778\ub77c\uc778 \ubdf0 \ubcf4\uc874", r.executable != null && r.executable.contains("(SELECT *"));

        // ---- iBatis 바인드는 축약 쿼리에서도 입력 그대로 둔다
        r = trace("select a from t where b = #b:VARCHAR# and c in (#list[].id#)", "a", null);
        check("\ubc14\uc778\ub4dc \uc6d0\ubb38 \uc720\uc9c0", r.executable != null && r.executable.contains("#b:VARCHAR#")
                && r.executable.contains("#list[].id#") && !r.executable.contains(":b"));

        System.out.println(trace(sql, "sal_grade", null).toText());
        // ---- 괄호로 묶인 집합 연산: 예외 없이 결과 컬럼 유지
        r = trace("(select a from t1 union all select a from t2) minus (select a from t3)", "a", null);
        check("\uAD04\uD638 \uC9D1\uD569 \uC5F0\uC0B0", r.message == null);
        r = trace("select v.a from (select a, b from t1 union all (select a, b from t2)) v", "a", null);
        check("\uAD04\uD638 \uAC08\uB798 \uC778\uB77C\uC778 \uBDF0", r.message == null && r.executable != null && reparseOk(r.executable));
        // ---- 최종 SELECT * (페이징) 도 축약
        r = trace("select * from (select rownum rn, a.* from (select id, nm from t where nm like #nm# || '%' order by id) a"
                + " where rownum <= #end#) where rn > #start#", "nm", null);
        check("SELECT * \uCD95\uC57D", r.executable != null && r.executable.startsWith("SELECT NM\n")
                && r.executable.contains("#end#") && r.executable.contains("#start#") && reparseOk(r.executable));
        // ---- XML 엔티티 연산자도 입력 그대로 둔다
        r = trace("select id from t where a &lt; 1 and b &gt;= 2", "id", null);
        check("\uC5D4\uD2F0\uD2F0 \uC720\uC9C0", r.executable != null && r.executable.contains("A &lt; 1") && r.executable.contains("B &gt;= 2"));

        // ---- INSERT ... SELECT: 대상 컬럼은 INSERT 컬럼 목록의 위치로 SELECT 항목과 짝짓는다
        r = trace("insert into s (dt, br, cnt, tot) select #d#, a.br, count(*), sum(a.stk) from t a group by a.br", "tot", null);
        check("INSERT \uB300\uC0C1 \uCEEC\uB7FC \uC704\uCE58 \uB9E4\uD551", r.message == null && r.insertNote != null
                && r.executable != null && r.executable.startsWith("SELECT SUM(A.STK)\n") && reparseOk(r.executable));
        // ---- X.* 를 꺼내는 인라인 뷰: 안 쓰이는 스칼라 컬럼과 안쪽 컬럼도 뺀다
        r = trace("select v.b from (select t.*, (select count(*) from u where u.k = t.k) c from (select x.k, sum(x.b) b, max(x.d) d"
                + " from x group by x.k) t) v", "b", null);
        check("T.* \uC544\uB798 \uCEEC\uB7FC \uC904\uC774\uAE30", r.executable != null && !r.executable.contains("COUNT(*)")
                && !r.executable.contains("MAX(X.D)") && !r.executable.contains("X.K\n") && r.executable.contains("GROUP BY X.K")
                && reparseOk(r.executable));
        // ---- 위치로 쓰이는 * (IN 서브쿼리) / DISTINCT / UNION 은 줄이지 않는다
        r = trace("select v.a from (select distinct w.* from (select x.a, x.b from x) w) v", "a", null);
        check("DISTINCT w.* \uC720\uC9C0", r.executable != null && r.executable.contains("X.B"));
        r = trace("select v.a from (select w.* from (select x.a, x.b from x) w union all select y.a, y.b from y) v", "a", null);
        check("UNION \uAC08\uB798 w.* \uC720\uC9C0", r.executable != null && r.executable.contains("X.B"));
        // ---- $치환$ 이 있으면 인라인 뷰 컬럼을 줄이지 않는다 (어느 컬럼이든 될 수 있음)
        r = trace("select v.a from (select x.a, x.b from x order by $sortCol$) v", "a", null);
        check("$\uCE58\uD658$ \uC788\uC73C\uBA74 \uC720\uC9C0", r.executable != null && r.executable.contains("X.B"));
        // ---- 페이징 껍데기(SELECT * 로 넘기는 인라인 뷰) 안의 $치환$: 줄이지 않은 이유를 적는다
        r = trace("select * from (select rownum as rnum, a.* from (select x.a, x.b from x order by $sortCol$) a where rownum <= 10) where rnum > 0", "a", null);
        check("\uD398\uC774\uC9D5 \uAECD\uB370\uAE30 $\uCE58\uD658$ \uC548\uB0B4", r.executable != null && r.executable.contains("X.B") && String.join("\n", r.executableNotes).contains("$\uCE58\uD658$ \uC774 \uC788\uC5B4 \uC778\uB77C\uC778 \uBDF0"));
        r = trace("select v.a from (select x.a, x.b from tb_log_$ym$ x) v", "a", null);
        check("\uD14C\uC774\uBE14\uBA85 $\uCE58\uD658$ \uC740 \uBB34\uAD00", r.executable != null && !r.executable.contains("X.B"));

        // ---- C41: (+)\u00B7LEFT JOIN \uCABD\uC5D0 (+) \uC5C6\uB294 WHERE \uC870\uAC74\uC774 \uC788\uC73C\uBA74 \uC2E4\uC81C\uB85C\uB294 \uC774\uB108 \uC870\uC778
        String c41 = "select a.item_no, nvl(c.cust_nm,'\uBBF8\uB4F1\uB85D') cust_nm from tb_item a, tb_cust c where a.cust_no = c.cust_no(+) and ";
        t = trace(c41 + "c.use_yn = 'Y'", "cust_nm", null).traces.get(0);
        check("C41 (+) \uB204\uB77D \u2192 \uC774\uB108 \uC870\uC778", t.conditions.get(0).contains("\uC2E4\uC81C\uB85C\uB294 \uC77C\uBC18(\uC774\uB108) \uC870\uC778")
                && t.conditions.get(0).contains("'\uBBF8\uB4F1\uB85D'\uC774 \uB418\uB294 \uACBD\uC6B0\uB294 \uC0DD\uAE30\uC9C0 \uC54A\uC2B5\uB2C8\uB2E4")
                && !t.conditions.get(0).contains("\uAE30\uC900 \uD589\uC740 \uC720\uC9C0")
                && t.conditions.get(1).contains("(+) \uAC00 \uC5C6\uC5B4 C \uC9DD\uC774 \uC5C6\uB294 \uD589\uB3C4 \uC5EC\uAE30\uC11C \uBE60\uC9D1\uB2C8\uB2E4"));
        t = trace("select a.item_no, nvl(c.cust_nm,'\uBBF8\uB4F1\uB85D') cust_nm from tb_item a left join tb_cust c on a.cust_no = c.cust_no where c.use_yn = 'Y'",
                "cust_nm", null).traces.get(0);
        check("C41 LEFT JOIN + WHERE \u2192 \uC774\uB108 \uC870\uC778", t.conditions.get(0).contains("LEFT JOIN \uC774\uC9C0\uB9CC WHERE \uC870\uAC74")
                && !t.conditions.get(0).contains("NULL\uC774 \uB429\uB2C8\uB2E4")
                && t.conditions.get(1).contains("WHERE \uC870\uAC74\uC774\uB77C C \uC9DD\uC774 \uC5C6\uB294 \uD589\uB3C4"));
        String[] keep = {"c.use_yn(+) = 'Y'", "(c.use_yn = 'Y' or c.use_yn is null)", "nvl(c.use_yn, 'N') = 'N'"};
        for (String k : keep) {
            t = trace(c41 + k, "cust_nm", null).traces.get(0);
            check("C41 \uC544\uC6B0\uD130 \uC720\uC9C0: " + k, t.conditions.get(0).contains("\uAE30\uC900 \uD589\uC740 \uC720\uC9C0")
                    && !t.conditions.get(1).contains("\uC774\uB108") && !t.conditions.get(1).contains("\uC5EC\uAE30\uC11C \uBE60\uC9D1\uB2C8\uB2E4"));
        }
        {
            // 건수(COUNT): 세는 테이블을 원천으로, 경로 밖 안쪽 인라인 뷰의 WHERE 도 영향 조건으로
            String cq = "SELECT A.X, B.CNT FROM TB_A A JOIN (SELECT K, COUNT(*) CNT FROM (SELECT K FROM TB_U WHERE F = '1') GROUP BY K) B ON A.K = B.K";
            SqlLineage.Trace ct = trace(cq, "CNT", null).traces.get(0);
            String cc = ct.conditions.toString();
            check("COUNT(*) \uc6d0\ucc9c = \ud589 \uac74\uc218", ct.origins.contains("TB_U (\ud589 \uac74\uc218)"));
            check("COUNT(*) \uc548\ucabd \uc870\uac74", cc.contains("WHERE F = '1'") && cc.contains("GROUP BY K"));
            SqlLineage.Trace xt = trace(cq, "X", null).traces.get(0);
            check("COUNT \uc544\ub2cc \ucef4\ub7fc\uc740 \uadf8\ub300\ub85c", !xt.conditions.toString().contains("F = '1'") && xt.origins.contains("TB_A.X"));
            // 아우터 조인 쪽·DUAL 은 건수 원천이 아님, COUNT(컬럼)은 원천이 컬럼
            String oq = "SELECT COUNT(*) N, COUNT(O.ORDER_NO) M FROM TB_ORDER O LEFT JOIN TB_PAY P ON P.ORDER_NO = O.ORDER_NO";
            SqlLineage.Trace ot = trace(oq, "N", null).traces.get(0);
            check("COUNT(*) \uc544\uc6b0\ud130 \uc870\uc778 \ucabd \ube7c\uae30", ot.origins.contains("TB_ORDER (\ud589 \uac74\uc218)") && ot.origins.size() == 1);
            SqlLineage.Trace mt = trace(oq, "M", null).traces.get(0);
            check("COUNT(\ucef4\ub7fc) \uc6d0\ucc9c", mt.origins.contains("TB_ORDER.ORDER_NO") && mt.origins.size() == 1);
        }

        {
            // 서브쿼리 조회 키, EXISTS 원천, 별칭 없는 안쪽 뷰 위치, COUNT 스칼라 서브쿼리는 0
            String kq = "SELECT CASE WHEN M.P IS NOT NULL THEN (SELECT X.NM FROM TB_ORG X WHERE X.CD = M.P) ELSE (SELECT X.NM FROM TB_ORG X WHERE X.CD = M.T) END ORG_NM"
                    + ", CASE WHEN EXISTS (SELECT 1 FROM TB_ORDER O WHERE O.CUST_NO = M.CUST_NO) THEN 'Y' ELSE 'N' END HAS_ORD"
                    + ", (SELECT COUNT(*) FROM TB_SEND S WHERE S.CUST_NO = M.CUST_NO) SEND_CNT"
                    + ", (SELECT SUM(CNT) FROM (SELECT COUNT(1) CNT FROM (SELECT K FROM TB_CALL WHERE F = '1') GROUP BY K)) CALL_TOT"
                    + " FROM (SELECT C.CUST_NO, C.P, C.T FROM TB_CUST C) M";
            SqlLineage.Trace kt = trace(kq, "ORG_NM", null).traces.get(0);
            check("\uc11c\ube0c\ucffc\ub9ac \uc870\ud68c \ud0a4 \uc6d0\ucc9c", kt.origins.contains("TB_CUST.T (\uc870\ud68c \ud0a4)") && kt.origins.contains("TB_CUST.P"));
            SqlLineage.Trace et = trace(kq, "HAS_ORD", null).traces.get(0);
            check("EXISTS \uc6d0\ucc9c", et.origins.contains("TB_ORDER (\ud589 \uc788\uc74c \uc5ec\ubd80)"));
            SqlLineage.Trace st2 = trace(kq, "SEND_CNT", null).traces.get(0);
            check("COUNT \uc2a4\uce7c\ub77c \uc11c\ube0c\ucffc\ub9ac\ub294 0", st2.conditions.toString().contains("\uc774 \uac12\uc740 0\uc774 \ub429\ub2c8\ub2e4"));
            SqlLineage.Trace ct2 = trace(kq, "CALL_TOT", null).traces.get(0);
            String cc2 = ct2.conditions.toString();
            check("\ubcc4\uce6d \uc5c6\ub294 \uc548\ucabd \ubdf0 \uc704\uce58", cc2.contains("/ \uc778\ub77c\uc778 \ubdf0(\ubcc4\uce6d \uc5c6\uc74c) / \uc778\ub77c\uc778 \ubdf0(\ubcc4\uce6d \uc5c6\uc74c)] WHERE F = '1'")
                    && cc2.contains("\uc774 \uac12\uc744 \uacc4\uc0b0\ud560 \ud589\ub9cc"));
            if (!cc2.contains("WHERE F = '1'") || !et.origins.toString().contains("TB_ORDER")) {
                System.out.println("   " + cc2 + "\n   " + et.origins + kt.origins);
            }
        }

        // executable slice: drop more LEFT JOINs only when the result is provably the same
        String sv = "SELECT V.MBR_NM, R.NO_CTAT_YN\n"
                + "FROM (SELECT M.MBR_NO AS MBR_NO, MAX(M.MBR_NM) AS MBR_NM FROM TB_MBR M GROUP BY M.MBR_NO) V\n"
                + "LEFT OUTER JOIN (SELECT K.MBR_NO   -- key\n"
                + "                      , MAX(K.NO_CTAT_YN) AS NO_CTAT_YN\n"
                + "                 FROM TB_RISK K GROUP BY K.MBR_NO) R ON V.MBR_NO = R.MBR_NO\n"
                + "WHERE V.MBR_NO NOT IN (SELECT MBR_NO FROM TB_BLOCK B WHERE B.USE_YN = 'Y')\n";
        r = trace(sv, "MBR_NM", null);
        check("\ucd95\uc57d \uc870\uc778: \uc548 \uc4f0\ub294 \ud55c \uac74\uc9dc\ub9ac \ubdf0\ub294 \uc8fc\uc11d\u00b7\uac19\uc740 \uc774\ub984\uc774 \uc788\uc5b4\ub3c4 \ube80\ub2e4", r.executable != null && !r.executable.contains("TB_RISK") && r.executable.contains("TB_BLOCK"));
        check("\ucd95\uc57d \uc870\uc778: \uace0\ub978 \uceec\ub7fc\uc774 \uadf8 \ubdf0\uc5d0\uc11c \uc624\uba74 \ub0a8\uae34\ub2e4", trace(sv, "NO_CTAT_YN", null).executable.contains("TB_RISK"));
        check("\ucd95\uc57d \uc870\uc778: \ubcc4\uce6d \uc5c6\ub294 \uc774\ub984\uc774 \uadf8 \ubdf0\ub9cc\uc758 \uceec\ub7fc\uc774\uba74 \ub0a8\uae34\ub2e4", trace(sv.replace("WHERE V.MBR_NO NOT IN (SELECT MBR_NO FROM", "WHERE V.MBR_NM NOT IN (SELECT NO_CTAT_YN FROM"), "MBR_NM", null).executable.contains("TB_RISK"));
        String stb = "SELECT V.MBR_NM, V.AMT, V.AREA\n"
                + "FROM (SELECT M.MBR_NO AS MBR_NO, MAX(M.MBR_NM) AS MBR_NM, SUM(C.RENT_AMT) AS AMT, MAX(A.AREA_CD) AS AREA\n"
                + "           , (SELECT COUNT(*) FROM TB_SEND S WHERE S.MBR_NO = M.MBR_NO AND SEND_RSLT <> 1) AS SEND_CNT\n"
                + "      FROM TB_MBR M\n"
                + "      INNER JOIN TB_CNTR C ON C.MBR_NO = M.MBR_NO\n"
                + "      LEFT OUTER JOIN TB_MKTG K ON K.MBR_NO = M.MBR_NO\n"
                + "      LEFT OUTER JOIN TB_ADDR A ON A.MBR_NO = M.MBR_NO\n"
                + "      WHERE C.STTS_CD = '1'\n"
                + "      GROUP BY M.MBR_NO) V\n"
                + "WHERE V.SEND_CNT <= 5\n";
        TableSpec jspec = TableSpec.fromString("TB_SEND,MBR_NO,k\nTB_SEND,SEND_RSLT,r\nTB_MBR,MBR_NO,k\nTB_MKTG,MBR_NO,k\nTB_ADDR,AREA_CD,a\n");
        String jx = trace(stb, "MBR_NM", null).executable;
        check("\ucd95\uc57d \uc870\uc778: \uba85\uc138\uac00 \uc5c6\uc73c\uba74 \ud14c\uc774\ube14 LEFT JOIN \uc740 \ub0a8\uae34\ub2e4", jx.contains("TB_MKTG") && jx.contains("TB_ADDR"));
        r = trace(stb, "MBR_NM", jspec);
        jx = r.executable;
        check("\ucd95\uc57d \uc870\uc778: MAX \ub9cc \ub0a8\uc73c\uba74 \ud14c\uc774\ube14 LEFT JOIN \uc744 \ube80\ub2e4", !jx.contains("TB_MKTG") && !jx.contains("TB_ADDR") && jx.contains("TB_CNTR") && reparseOk(jx));
        check("\ucd95\uc57d \uc870\uc778: \ube80 \uc774\uc720\ub97c \uc124\uba85\uc5d0 \uc801\ub294\ub2e4", r.executableNotes.toString().contains("\ud589\uc774 \ub298\uc5b4\ub3c4 \uac12\uc774 \uac19\uc740 LEFT JOIN"));
        jx = trace(stb, "AMT", jspec).executable;
        check("\ucd95\uc57d \uc870\uc778: SUM \uc774 \uc788\uc73c\uba74 \ub0a8\uae34\ub2e4", jx.contains("TB_MKTG") && jx.contains("TB_ADDR"));
        jx = trace(stb, "AREA", jspec).executable;
        check("\ucd95\uc57d \uc870\uc778: \uace0\ub978 \uceec\ub7fc\uc774 \uc4f0\ub294 \ud14c\uc774\ube14\ub9cc \ub0a8\uae34\ub2e4", jx.contains("TB_ADDR") && !jx.contains("TB_MKTG"));
        check("\ucd95\uc57d \uc870\uc778: \ubaa8\ub974\ub294 \ud568\uc218\uac00 \uc788\uc73c\uba74 \ub0a8\uae34\ub2e4", trace(stb.replace("MAX(M.MBR_NM)", "MY_AGG(M.MBR_NM)"), "MBR_NM", jspec).executable.contains("TB_MKTG"));
        check("\ucd95\uc57d \uc870\uc778: \ubcc4\uce6d \uc5c6\ub294 \uc774\ub984\uc774 \ube84 \ud14c\uc774\ube14 \uac83\uc77c \uc218 \uc788\uc73c\uba74 \ub0a8\uae34\ub2e4", trace(stb.replace("WHERE C.STTS_CD = '1'", "WHERE C.STTS_CD = '1' AND AGR_YN IS NULL"), "MBR_NM", jspec).executable.contains("TB_MKTG"));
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

    static boolean reparseOk(String sql) {
        SqlParser p = new SqlParser(SqlTokenizer.tokenize(sql));
        p.parseStatements();
        return !p.hasErrors();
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
