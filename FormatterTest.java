/**
 * 3단계 Formatter 테스트 (main 실행)
 * 컴파일: javac -encoding UTF-8 SqlTokenizer.java SqlParser.java TableSpec.java SqlFormatter.java FormatterTest.java
 * 실행  : java FormatterTest
 */
public class FormatterTest {

    static int pass = 0, fail = 0;

    public static void main(String[] args) {
        // ---- 예시 1: 기본 포매팅 (요구사항 문서의 기대 출력과 글자 단위로 같아야 함)
        expect("예시 1",
                "select a.emp_id,a.emp_nm,b.dept_nm from emp a,dept b where a.dept_id=b.dept_id and a.use_yn='Y'",
                "SELECT A.EMP_ID\n"
                        + "     , A.EMP_NM\n"
                        + "     , B.DEPT_NM\n"
                        + "  FROM EMP A\n"
                        + "     , DEPT B\n"
                        + " WHERE A.DEPT_ID = B.DEPT_ID\n"
                        + "   AND A.USE_YN  = 'Y'");

        // ---- 인라인 뷰 + CASE + LEFT JOIN (예시 2 의 입력)
        expect("인라인 뷰/CASE/JOIN",
                "select x.emp_nm, x.sal_grade from (select a.emp_nm, case when nvl(b.sal,0) >= 5000 then 'H' else 'L' end as sal_grade "
                        + "from emp a left join salary b on a.emp_id=b.emp_id and b.year='2026' where a.use_yn='Y') x",
                "SELECT X.EMP_NM\n"
                        + "     , X.SAL_GRADE\n"
                        + "  FROM (SELECT A.EMP_NM\n"
                        + "             , CASE WHEN NVL(B.SAL, 0) >= 5000 THEN 'H'\n"
                        + "                    ELSE 'L'\n"
                        + "               END AS SAL_GRADE\n"
                        + "          FROM EMP A\n"
                        + "          LEFT JOIN SALARY B\n"
                        + "            ON A.EMP_ID = B.EMP_ID\n"
                        + "           AND B.YEAR   = '2026'\n"
                        + "         WHERE A.USE_YN = 'Y') X");

        // ---- 별칭 정렬
        expect("별칭(AS) 세로 정렬",
                "select a.id as id, nvl(a.name,'-') as nm, a.x xx from t a",
                "SELECT A.ID             AS ID\n"
                        + "     , NVL(A.NAME, '-') AS NM\n"
                        + "     , A.X              XX\n"
                        + "  FROM T A");

        // ---- UNION ALL 앞뒤 빈 줄
        expect("UNION ALL",
                "select a from t union all select b from u",
                "SELECT A\n  FROM T\n\nUNION ALL\n\nSELECT B\n  FROM U");

        // ---- WITH 절
        expect("WITH 절",
                "with a as (select 1 x from dual), b as (select x from a) select x from b",
                "WITH\nA AS (\n    SELECT 1 X\n      FROM DUAL\n),\n\nB AS (\n    SELECT X\n      FROM A\n)\n\nSELECT X\n  FROM B");

        // ---- CASE: WHEN/THEN/ELSE/END
        expect("CASE 세로 정렬",
                "select case when a = 1 then 'one' when a >= 10 then 'big' else 'etc' end c from t",
                "SELECT CASE WHEN A = 1   THEN 'one'\n"
                        + "            WHEN A >= 10 THEN 'big'\n"
                        + "            ELSE 'etc'\n"
                        + "       END C\n"
                        + "  FROM T");

        // ---- 함수 3단계 중첩 → 인자 단위 줄바꿈
        expect("함수 3단계 중첩",
                "select nvl(substr(to_char(a.dt,'YYYYMMDD'),1,4),'0000') y from t a",
                "SELECT NVL(SUBSTR(TO_CHAR(A.DT, 'YYYYMMDD'), 1, 4)\n"
                        + "         , '0000') Y\n"
                        + "  FROM T A");

        // ---- Oracle 전용 문법: (+), CONNECT BY, ROWNUM
        expect("(+) / CONNECT BY",
                "select e.ename from emp e, dept d where e.deptno = d.deptno(+) and rownum <= 10 start with e.mgr is null connect by prior e.empno = e.mgr",
                "SELECT E.ENAME\n"
                        + "  FROM EMP E\n"
                        + "     , DEPT D\n"
                        + " WHERE E.DEPTNO = D.DEPTNO(+)\n"
                        + "   AND ROWNUM   <= 10\n"
                        + " START WITH E.MGR IS NULL\n"
                        + "CONNECT BY PRIOR E.EMPNO = E.MGR");

        // ---- 문자열/주석/바인드 변수는 그대로
        expect("문자열·주석·바인드 보존",
                "select a.x -- 소문자 주석 유지\n from t a where a.y = 'abc' and a.z = :pVal",
                "SELECT A.X -- 소문자 주석 유지\n  FROM T A\n WHERE A.Y = 'abc'\n   AND A.Z = :pVal");

        // ---- UPDATE / INSERT / DELETE
        expect("UPDATE",
                "update emp a set a.nm = :nm, a.sal = :sal where a.id = :id",
                "UPDATE EMP A\n   SET A.NM  = :nm\n     , A.SAL = :sal\n WHERE A.ID = :id");
        expect("DELETE", "delete from emp where id = 1", "DELETE FROM EMP\n WHERE ID = 1");

        // ---- 테이블 명세 주석
        TableSpec spec = TableSpec.fromString("EMP,,사원\nEMP,EMP_ID,사원ID\nEMP,EMP_NM,사원명\n");
        SqlFormatter.Options o = new SqlFormatter.Options();
        o.spec = spec;
        SqlFormatter.Result r = new SqlFormatter(o).format("select a.emp_id, a.emp_nm from emp a");
        check("명세 주석", r.verified && r.output.equals(
                "SELECT A.EMP_ID  -- 사원ID\n     , A.EMP_NM  -- 사원명\n  FROM EMP A     -- 사원"));
        if (!r.verified || !r.output.contains("-- 사원ID")) {
            System.out.println(r.output + "\n" + r.warnings);
        }
        r = new SqlFormatter(o).format("select a.emp_id, a.salary from emp a");
        boolean warned = false;
        for (SqlTokenizer.Issue i : r.issues) {
            if (i.warning && i.message.contains("EMP.SALARY")) {
                warned = true;
            }
        }
        check("명세에 없는 컬럼 경고", warned);

        // ---- 오류가 있으면 포매팅하지 않음
        r = new SqlFormatter().format("select a,, b from t");
        check("오류 시 포매팅 안 함", r.hasErrors && r.output.equals("select a,, b from t"));

        // ---- 해석 불가 구문(MERGE)은 원문 그대로 + 경고
        String merge = "merge into t using s on (t.id = s.id) when matched then update set t.v = s.v";
        r = new SqlFormatter().format(merge);
        check("MERGE 원문 유지", r.output.equals(merge) && !r.issues.isEmpty() && r.issues.get(0).warning);

        // ---- 동일성 검증: 토큰이 바뀌면 감지
        check("동일성 검증 감지", SqlFormatter.verify(SqlTokenizer.tokenize("select a from t where x = 'Y'"),
                "SELECT A FROM T WHERE X = 'y'", null) != null);

        // ---- 멱등성: 두 번 포매팅해도 같아야 한다
        String[] corpus = {
                "select a.x, -- c1\n b.y from t1 a, t2 b where a.k = b.k(+) and a.v in (1,2,3) group by a.x, b.y having count(*) > 1 order by 1 desc nulls last",
                "select * from (select rownum rn, t.* from (select a.* from emp a order by a.sal desc) t where rownum <= :e) where rn >= :s",
                "select sum(sal) over (partition by deptno order by sal rows between unbounded preceding and current row) s from emp",
                "select a.id from a where exists (select 1 from b where b.id = a.id) and a.dt > sysdate - interval '1' day for update nowait",
                "select e.empno from emp e join dept d using (deptno) left outer join s on e.sal between s.lo and s.hi cross join dual x",
                "select cast(a.x as varchar2(10)) c1, extract(year from a.dt) y, trim(leading '0' from a.c) c3 from t a; select 1 from dual;"};
        for (String sql : corpus) {
            SqlFormatter.Result r1 = new SqlFormatter().format(sql);
            SqlFormatter.Result r2 = new SqlFormatter().format(r1.output);
            check("검증+멱등: " + sql.substring(0, Math.min(40, sql.length())), r1.verified && r2.verified
                    && r1.output.equals(r2.output));
        }

        System.out.println("FormatterTest: 성공 " + pass + " / 실패 " + fail);
        if (fail > 0) {
            System.exit(1);
        }
    }

    static void expect(String name, String sql, String expected) {
        SqlFormatter.Result r = new SqlFormatter().format(sql);
        boolean ok = r.verified && r.output.equals(expected);
        check(name, ok);
        if (!ok) {
            System.out.println("---- 기대:\n" + expected + "\n---- 실제:\n" + r.output + "\n---- " + r.issues + r.warnings);
        }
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
