/**
 * 3단계 Formatter 테스트 (main 실행)
 * 컴파일: javac -encoding UTF-8 SqlTokenizer.java SqlParser.java TableSpec.java SqlFormatter.java FormatterTest.java
 * 실행  : java FormatterTest
 */
public class FormatterTest {

    static int pass = 0, fail = 0;

    public static void main(String[] args) {
        // ---- 예시 1: 기본 포매팅 (요구사항 문서의 기대 출력과 글자 단위로 같아야 함)
        expect("\uC608\uC2DC 1",
                "select a.emp_id,a.emp_nm,b.dept_nm from emp a,dept b where a.dept_id=b.dept_id and a.use_yn='Y'",
                "SELECT A.EMP_ID\n"
                        + "     , A.EMP_NM\n"
                        + "     , B.DEPT_NM\n"
                        + "  FROM EMP A\n"
                        + "     , DEPT B\n"
                        + " WHERE A.DEPT_ID = B.DEPT_ID\n"
                        + "   AND A.USE_YN  = 'Y'");

        // ---- 인라인 뷰 + CASE + LEFT JOIN (예시 2 의 입력)
        expect("\uC778\uB77C\uC778 \uBDF0/CASE/JOIN",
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
        expect("\uBCC4\uCE6D(AS) \uC138\uB85C \uC815\uB82C",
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
        expect("WITH \uC808",
                "with a as (select 1 x from dual), b as (select x from a) select x from b",
                "WITH\nA AS (\n    SELECT 1 X\n      FROM DUAL\n),\n\nB AS (\n    SELECT X\n      FROM A\n)\n\nSELECT X\n  FROM B");

        // ---- CASE: WHEN/THEN/ELSE/END
        expect("CASE \uC138\uB85C \uC815\uB82C",
                "select case when a = 1 then 'one' when a >= 10 then 'big' else 'etc' end c from t",
                "SELECT CASE WHEN A = 1   THEN 'one'\n"
                        + "            WHEN A >= 10 THEN 'big'\n"
                        + "            ELSE 'etc'\n"
                        + "       END C\n"
                        + "  FROM T");

        // ---- 함수 3단계 중첩 → 인자 단위 줄바꿈
        expect("\uD568\uC218 3\uB2E8\uACC4 \uC911\uCCA9",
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
        expect("\uBB38\uC790\uC5F4\u00B7\uC8FC\uC11D\u00B7\uBC14\uC778\uB4DC \uBCF4\uC874",
                "select a.x -- \uC18C\uBB38\uC790 \uC8FC\uC11D \uC720\uC9C0\n from t a where a.y = 'abc' and a.z = :pVal",
                "SELECT A.X  -- \uC18C\uBB38\uC790 \uC8FC\uC11D \uC720\uC9C0\n  FROM T A\n WHERE A.Y = 'abc'\n   AND A.Z = :pVal");

        // ---- UPDATE / INSERT / DELETE
        expect("UPDATE",
                "update emp a set a.nm = :nm, a.sal = :sal where a.id = :id",
                "UPDATE EMP A\n   SET A.NM  = :nm\n     , A.SAL = :sal\n WHERE A.ID = :id");
        expect("DELETE", "delete from emp where id = 1", "DELETE FROM EMP\n WHERE ID = 1");

        // ---- 테이블 명세 주석
        TableSpec spec = TableSpec.fromString("EMP,,\uC0AC\uC6D0\nEMP,EMP_ID,\uC0AC\uC6D0ID\nEMP,EMP_NM,\uC0AC\uC6D0\uBA85\n");
        SqlFormatter.Options o = new SqlFormatter.Options();
        o.spec = spec;
        SqlFormatter.Result r = new SqlFormatter(o).format("select a.emp_id, a.emp_nm from emp a");
        check("\uBA85\uC138 \uC8FC\uC11D", r.verified && r.output.equals(
                "SELECT A.EMP_ID  -- \uC0AC\uC6D0ID\n     , A.EMP_NM  -- \uC0AC\uC6D0\uBA85\n  FROM EMP A  -- [\uD14C\uC774\uBE14] \uC0AC\uC6D0"));
        // 단위별 열 맞춤: 떨어진 줄도 같은 SELECT 목록이면 같은 열, 하위 쿼리는 따로
        TableSpec spec2 = TableSpec.fromString("T,,\uD0C0\nT,A,\uAC00\nT,BB,\uB098\nU,,\uC720\nU,A,\uAC00\n");
        SqlFormatter.Options o2 = new SqlFormatter.Options();
        o2.spec = spec2;
        o2.leftKeywords = true;
        o2.hoistComments = true;
        r = new SqlFormatter(o2).format("select t.a, case when t.bb = 1 then 2 else 3 end x, t.bb from t inner /* c */ join u on u.a = t.a");
        check("\uC124\uBA85 \uB2E8\uC704 \uB9DE\uCDA4", r.verified && r.output.equals(
                "SELECT T.A    -- \uAC00\n"
                + "     , CASE WHEN T.BB = 1 THEN 2\n            ELSE 3\n       END X  -- \uB098\n"
                + "     , T.BB   -- \uB098\n"
                + "FROM   T          -- [\uD14C\uC774\uBE14] \uD0C0\n"
                + "/* c */\n"
                + "INNER JOIN U      -- [\uD14C\uC774\uBE14] \uC720\n"
                + "    ON U.A = T.A  -- \uC870\uC778: \uAC00"));
        if (!r.output.contains("SELECT T.A    --")) {
            System.out.println(r.output);
        }
        if (!r.verified || !r.output.contains("-- \uC0AC\uC6D0ID")) {
            System.out.println(r.output + "\n" + r.warnings);
        }
        r = new SqlFormatter(o).format("select a.emp_id, a.salary from emp a");
        boolean warned = false;
        for (SqlTokenizer.Issue i : r.issues) {
            if (i.warning && i.message.contains("EMP.SALARY")) {
                warned = true;
            }
        }
        check("\uBA85\uC138\uC5D0 \uC5C6\uB294 \uCEEC\uB7FC \uACBD\uACE0", warned);

        // ---- 오류가 있으면 포매팅하지 않음
        r = new SqlFormatter().format("select a,, b from t");
        check("\uC624\uB958 \uC2DC \uD3EC\uB9E4\uD305 \uC548 \uD568", r.hasErrors && r.output.equals("select a,, b from t"));

        // ---- MERGE 정렬
        String merge = "merge into t using s on (t.id = s.id) when matched then update set t.v = s.v";
        r = new SqlFormatter().format(merge);
        check("MERGE \uC815\uB82C", r.verified && r.issues.isEmpty() && r.output.equals(
                "MERGE INTO T\nUSING S\n   ON (T.ID = S.ID)\n WHEN MATCHED THEN\n      UPDATE\n         SET T.V = S.V"));
        // ---- 해석 불가 구문(PL/SQL 블록)은 원문 그대로 + 경고
        String plsql = "begin update t set a = 1; end;";
        r = new SqlFormatter().format(plsql);
        check("PL/SQL \uC6D0\uBB38 \uC720\uC9C0", r.output.equals(plsql) && !r.issues.isEmpty() && r.issues.get(0).warning);
        // ---- INSERT ALL
        r = new SqlFormatter().format("insert all into t1 (a) values (x) into t2 (b) values (y) select x, y from s");
        check("INSERT ALL \uC815\uB82C", r.verified && r.output.equals(
                "INSERT ALL\n  INTO T1 (A) VALUES (X)\n  INTO T2 (B) VALUES (Y)\nSELECT X\n     , Y\n  FROM S"));
        // ---- SQL*Plus '/' 구분자
        r = new SqlFormatter().format("select 1 from dual\n/\nselect 2 from dual\n/");
        check("'/' \uAD6C\uBD84\uC790", !r.hasErrors && r.verified && r.output.equals("SELECT 1\n  FROM DUAL\n/\n\nSELECT 2\n  FROM DUAL\n/"));
        // ---- 재귀 WITH 의 SEARCH/CYCLE, GROUPING SETS
        r = new SqlFormatter().format("with r (id, pid) as (select id, pid from t union all select t.id, t.pid from t, r where t.pid = r.id)"
                + " search depth first by id set ord cycle id set c to 'Y' default 'N' select * from r");
        check("SEARCH/CYCLE", !r.hasErrors && r.verified);
        r = new SqlFormatter().format("select a, b, count(*) from t group by grouping sets ((a), (b), ())");
        check("GROUPING SETS", !r.hasErrors && r.verified);

        // ---- 동일성 검증: 토큰이 바뀌면 감지
        check("\uB3D9\uC77C\uC131 \uAC80\uC99D \uAC10\uC9C0", SqlFormatter.verify(SqlTokenizer.tokenize("select a from t where x = 'Y'"),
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
            check("\uAC80\uC99D+\uBA71\uB4F1: " + sql.substring(0, Math.min(40, sql.length())), r1.verified && r2.verified
                    && r1.output.equals(r2.output));
        }

        // 주석을 항목 위 줄로: 쉼표 뒤 블록 주석·항목 끝 줄 주석·AND 앞 주석
        SqlFormatter.Options ho = new SqlFormatter.Options();
        ho.leftKeywords = true;
        ho.hoistComments = true;
        SqlFormatter.Result hr = new SqlFormatter(ho).format("select a.x, /* \uc124\uba85 */ a.y -- \ub05d\n from t a where a.k = 1 and /* c */ a.z = 2");
        check("\uc8fc\uc11d \ud56d\ubaa9 \uc704 \uc904\ub85c", hr.verified && hr.output.equals("SELECT A.X\n       /* \uc124\uba85 */\n       -- \ub05d\n     , A.Y\nFROM   T A\nWHERE  A.K = 1\n       /* c */\n   AND A.Z = 2"));
        if (!hr.verified || !hr.output.startsWith("SELECT A.X\n       /*")) {
            System.out.println(hr.output);
        }

        // 키워드 왼쪽 정렬 옵션: SELECT/FROM/JOIN/WHERE 가 왼쪽 끝, 내용은 같은 열
        SqlFormatter.Options lo = new SqlFormatter.Options();
        lo.leftKeywords = true;
        SqlFormatter.Result lr = new SqlFormatter(lo).format("select a.x, b.y from ta a join tb b on b.k = a.k where a.z = 1 and b.w = 2 order by a.x");
        check("\ud0a4\uc6cc\ub4dc \uc67c\ucabd \uc815\ub82c", lr.verified && lr.output.equals("SELECT A.X\n     , B.Y\nFROM   TA A\nJOIN   TB B\n    ON B.K = A.K\nWHERE  A.Z = 1\n   AND B.W = 2\nORDER BY A.X"));
        if (!lr.verified || !lr.output.startsWith("SELECT A.X\n     , B.Y\nFROM")) {
            System.out.println(lr.output);
        }

        // 콤마 뒤 스타일 "A, /* 설명 */" 의 주석은 앞 항목 설명
        expect("\ucf64\ub9c8 \ub4a4 \uc8fc\uc11d\uc740 \uc55e \ud56d\ubaa9\uc5d0", "select a.x as c1, /* first */\n       a.y as c2, /* second */\n       a.z as c3\n  from t a",
                "SELECT A.X AS C1 /* first */\n     , A.Y AS C2 /* second */\n     , A.Z AS C3\n  FROM T A");
        // 항목 안쪽에 주석이 있으면 끝 주석을 위로 올리지 않는다(올리면 주석 순서가 바뀌어 원문으로 돌아갔다)
        SqlFormatter.Options io = new SqlFormatter.Options();
        io.hoistComments = true;
        io.leftKeywords = true;
        SqlFormatter.Result ir = new SqlFormatter(io).format("select a.x from t a left outer join (select k, max( /* c1 */ v) as v /* val */ from s group by k) b on b.k = a.k");
        check("\uc548\ucabd \uc8fc\uc11d + \uc704\ub85c \uc62c\ub9ac\uae30", ir.verified && ir.output.contains("AS V /* val */"));

        // 원문에 명세 설명과 같은 글자의 주석이 이미 있어도 검증이 통과한다(설명 중복 주석을 원문 것으로 착각하지 않음)
        SqlFormatter.Options dup = new SqlFormatter.Options();
        dup.spec = TableSpec.fromString("TB_A,,\uc0c1\ud488\nTB_B,,\uc0c1\ud488_\uc0c1\uc138\n");
        String dupSql = "select a.x from tb_a a -- \uc0c1\ud488\n left join tb_b b -- \uc0c1\ud488_\uc0c1\uc138\n on a.k = b.k";
        SqlFormatter.Result d1 = new SqlFormatter(dup).format(dupSql);
        dup.hoistComments = true;
        dup.leftKeywords = true;
        SqlFormatter.Result d2 = new SqlFormatter(dup).format(dupSql);
        check("\uc6d0\ubb38 \uc8fc\uc11d = \uba85\uc138 \uc124\uba85", d1.verified && d2.verified && d2.output.indexOf("-- \uc0c1\ud488_\uc0c1\uc138") == d2.output.lastIndexOf("-- \uc0c1\ud488_\uc0c1\uc138"));
        if (!d2.verified || d2.output.indexOf("-- \uc0c1\ud488_\uc0c1\uc138") != d2.output.lastIndexOf("-- \uc0c1\ud488_\uc0c1\uc138")) {
            System.out.println(d1.output + "\n" + d2.output + d2.warnings);
        }

        // 괄호 뒤 주석 다음 SELECT: 쿼리를 다음 줄 괄호 다음 열에서 시작해 SELECT·FROM 열을 맞춘다
        expect("\uad04\ud638 \ub4a4 \uc8fc\uc11d \ud558\uc704 \ucffc\ub9ac", "select v.a from ( /* memo */select a, b from t) v",
                "SELECT V.A\n  FROM ( /* memo */\n        SELECT A\n             , B\n          FROM T) V");

        // 긴 식 읽기 쉽게: 짧은 서브쿼리 한 줄, 길어진 CASE 는 THEN 을 WHEN 아래 줄로
        SqlFormatter.Options co = new SqlFormatter.Options();
        co.compactExpr = true;
        SqlFormatter.Result cr = new SqlFormatter(co).format("select case when (select d from tmp) > '1' then case when (select y from m) = 'Y' "
                + "then to_char(add_months(to_date((select d from tmp), 'YYYYMMDD'), -3), 'YYYYMM') else to_char(add_months(to_date((select d from tmp), 'YYYYMMDD'), -2), 'YYYYMM') end "
                + "else 'X' end as ym, (select x.a from tb_x x where x.k = 1) a from dual");
        check("\uae34 \uc2dd \uc77d\uae30 \uc27d\uac8c", cr.verified && cr.output.equals("SELECT CASE WHEN (SELECT D FROM TMP) > '1'\n"
                + "            THEN CASE WHEN (SELECT Y FROM M) = 'Y'\n"
                + "                      THEN TO_CHAR(ADD_MONTHS(TO_DATE((SELECT D FROM TMP), 'YYYYMMDD'), -3), 'YYYYMM')\n"
                + "                      ELSE TO_CHAR(ADD_MONTHS(TO_DATE((SELECT D FROM TMP), 'YYYYMMDD'), -2), 'YYYYMM')\n"
                + "                 END\n"
                + "            ELSE 'X'\n"
                + "       END AS YM\n"
                + "     , (SELECT X.A FROM TB_X X WHERE X.K = 1) A\n"
                + "  FROM DUAL"));
        if (!cr.verified || !cr.output.startsWith("SELECT CASE WHEN (SELECT D FROM TMP) > '1'\n            THEN CASE")) {
            System.out.println(cr.output);
        }

        // C11: \uB2EB\uB294 \uAD04\uD638 \uBC14\uB85C \uB4A4 \uC8FC\uC11D\uC740 \uD55C \uC904 \uD310\uC815\uC5D0\uC11C \uBE7C\uACE0 \uADF8\uB300\uB85C \uBD99\uC778\uB2E4 (\uC694\uAD6C\uC0AC\uD56D 2-6)
        expect("C11 ) \uB4A4 -- SELECT\u00B7WHERE", "select a.item_no, nvl(a.stk_amt,0) -- c1\nfrom tb_item a where a.nm = nvl(:nm,'X') -- c2",
                "SELECT A.ITEM_NO\n     , NVL(A.STK_AMT, 0)  -- c1\n  FROM TB_ITEM A\n WHERE A.NM = NVL(:nm, 'X')  -- c2");
        expect("C11 ) \uB4A4 -- GROUP BY\u00B7ORDER BY", "select a.k from t a group by substr(a.d,1,4) -- c1\norder by nvl(a.e,0) -- c2",
                "SELECT A.K\n  FROM T A\n GROUP BY SUBSTR(A.D, 1, 4)  -- c1\n ORDER BY NVL(A.E, 0)  -- c2");
        expect("C11 ) \uB4A4 \uC5EC\uB7EC \uC904 /* */", "select decode(a.t,'1',nvl(a.b,0),0) /* c3\n c4 */\nfrom t a",
                "SELECT DECODE(A.T, '1', NVL(A.B, 0), 0) /* c3\n c4 */\n  FROM T A");
        expect("C11 IN \uBAA9\uB85D \uB4A4 --", "select a.x from t a where a.j in (1,2) -- c",
                "SELECT A.X\n  FROM T A\n WHERE A.J IN (1, 2)  -- c");
        // \uBC14\uB00C\uC9C0 \uC54A\uC544\uC57C \uD558\uB294 \uAC83: \uC778\uC790 \uC548 \uC8FC\uC11D, 3\uB2E8\uACC4 \uC911\uCCA9
        expect("C11 \uC778\uC790 \uC548 \uC8FC\uC11D\uC740 \uC904\uBC14\uAFC8", "select nvl(a.b, -- in\n0) v from t a",
                "SELECT NVL(A.B  -- in\n         , 0) V\n  FROM T A");
        expect("C11 \uC548\uCABD \uD568\uC218 ) \uB4A4 \uC8FC\uC11D\uC740 \uBC14\uAE65 \uC904\uBC14\uAFC8", "select nvl(nvl(a.b,0) -- c\n,1) v from t a",
                "SELECT NVL(NVL(A.B, 0)  -- c\n         , 1) V\n  FROM T A");
        expect("C11 3\uB2E8\uACC4 \uC911\uCCA9\uC740 \uADF8\uB300\uB85C", "select nvl(nvl(nvl(a.b,0),0),0) -- c\nfrom t a",
                "SELECT NVL(NVL(NVL(A.B, 0), 0)\n         , 0)  -- c\n  FROM T A");

        // C16: AND/OR 앞 주석 줄(막아 둔 조건) 다음에도 AND 는 키워드 열, 비교 연산자 세로 맞춤 (요구사항 2-1·2-8)
        String c16 = "select a.item_no from tb_item a\nwhere a.brnc_cd = :brnc\n-- and a.del_yn = 'N'\nand a.amt >= 100\nand a.st_cd = '01'";
        String c16Out = "SELECT A.ITEM_NO\n  FROM TB_ITEM A\n WHERE A.BRNC_CD = :brnc\n   -- and a.del_yn = 'N'\n   AND A.AMT     >= 100\n   AND A.ST_CD   = '01'";
        expect("C16 WHERE -- 1줄", c16, c16Out);
        expect("C16 다시 정렬해도 같은 모양", c16Out, c16Out);
        expect("C16 WHERE -- 2줄 연속", "select a.x from t a\nwhere a.k = 1\n-- and a.d = 'N'\n-- and a.e = 2\nand a.amt >= 100",
                "SELECT A.X\n  FROM T A\n WHERE A.K   = 1\n   -- and a.d = 'N'\n   -- and a.e = 2\n   AND A.AMT >= 100");
        expect("C16 ON 절", "select a.x from t a join tb_b b on a.k = b.k\n-- and a.d = 'N'\nand b.amt >= 100",
                "SELECT A.X\n  FROM T A\n  JOIN TB_B B\n    ON A.K   = B.K\n   -- and a.d = 'N'\n   AND B.AMT >= 100");
        expect("C16 /* */ 는 제 줄로", "select a.x from t a\nwhere a.k = 1\n/* and a.d = 'N' */ and a.amt >= 100",
                "SELECT A.X\n  FROM T A\n WHERE A.K   = 1\n   /* and a.d = 'N' */\n   AND A.AMT >= 100");
        // 바뀌지 않아야 하는 것: 조건 뒤 주석
        expect("C16 조건 뒤 주석은 그대로", "select a.x from t a where a.k = 1 -- c\nand a.amt >= 100",
                "SELECT A.X\n  FROM T A\n WHERE A.K   = 1  -- c\n   AND A.AMT >= 100");

        // C24: 한글은 화면 2칸으로 세어 별칭·= ·명세 주석 열을 맞춘다 (요구사항 2-8)
        String c24 = "select decode(a.st_cd, '01', '\uC815\uC0C1', '02', '\uD574\uC9C0', '\uAE30\uD0C0') st_nm, a.item_no item_no, nvl(a.memo, '\uC5C6\uC74C') memo from tb_item a";
        String c24Out = "SELECT DECODE(A.ST_CD, '01', '\uC815\uC0C1', '02', '\uD574\uC9C0', '\uAE30\uD0C0') ST_NM\n"
                + "     , A.ITEM_NO" + pad(43) + "ITEM_NO\n"
                + "     , NVL(A.MEMO, '\uC5C6\uC74C')" + pad(33) + "MEMO\n"
                + "  FROM TB_ITEM A";
        expect("C24 \uD55C\uAE00 \uB9AC\uD130\uB7F4 \uBCC4\uCE6D \uC5F4", c24, c24Out);
        expect("C24 \uB2E4\uC2DC \uC815\uB82C\uD574\uB3C4 \uAC19\uC740 \uBAA8\uC591", c24Out, c24Out);
        expect("C24 = \uC67C\uCABD \uD55C\uAE00", "select a.x from t a where nvl(a.nm, '\uC5C6\uC74C') = :nm and a.brnc_cd = :brnc",
                "SELECT A.X\n  FROM T A\n WHERE NVL(A.NM, '\uC5C6\uC74C') = :nm\n   AND A.BRNC_CD" + pad(9) + "= :brnc");
        r = new SqlFormatter(o).format("select a.emp_id \"\uC0AC\uBC88\", a.emp_nm from emp a");
        String c24Spec = "SELECT A.EMP_ID \"\uC0AC\uBC88\"  -- \uC0AC\uC6D0ID\n     , A.EMP_NM" + pad(7) + "  -- \uC0AC\uC6D0\uBA85\n  FROM EMP A  -- [\uD14C\uC774\uBE14] \uC0AC\uC6D0";
        check("C24 \uD55C\uAE00 \uBCC4\uCE6D \uC904 \uBA85\uC138 \uC8FC\uC11D \uC5F4", r.verified && r.output.equals(c24Spec));
        if (!r.output.equals(c24Spec)) {
            System.out.println("---- \uAE30\uB300:\n" + c24Spec + "\n---- \uC2E4\uC81C:\n" + r.output);
        }
        // 바뀌지 않아야 하는 것: 한글이 없으면 글자 수 = 칸 수
        expect("C24 \uD55C\uAE00 \uC5C6\uC73C\uBA74 \uADF8\uB300\uB85C", "select decode(a.st_cd, '01', 'OK') st_nm, a.item_no item_no from tb_item a",
                "SELECT DECODE(A.ST_CD, '01', 'OK') ST_NM\n     , A.ITEM_NO" + pad(19) + "ITEM_NO\n  FROM TB_ITEM A");

        // C23: \uC808 \uD0A4\uC6CC\uB4DC \uC55E \uC8FC\uC11D \uC904 \uB2E4\uC74C\uC5D0\uB3C4 \uC808 \uD0A4\uC6CC\uB4DC\uB294 \uAE30\uC900\uC120 \uC5F4 (\uC694\uAD6C\uC0AC\uD56D 2-1). \uC8FC\uC11D\uC740 \uD0A4\uC6CC\uB4DC \uC5F4\uC5D0 \uC81C \uC904\uB85C
        String c23 = "select a.x from tb_item a, tb_cust c\n--     , tb_old o\n where a.k = c.k and a.use_yn = 'Y'\n/* and a.del_yn = 'N' */\n order by a.x";
        String c23Out = "SELECT A.X\n  FROM TB_ITEM A\n     , TB_CUST C\n --     , tb_old o\n WHERE A.K      = C.K\n   AND A.USE_YN = 'Y'\n"
                + " /* and a.del_yn = 'N' */\n ORDER BY A.X";
        expect("C23 WHERE -- \u00B7 ORDER BY /* */", c23, c23Out);
        expect("C23 \uB2E4\uC2DC \uC815\uB82C\uD574\uB3C4 \uAC19\uC740 \uBAA8\uC591", c23Out, c23Out);
        String c23b = "select a.k, sum(a.amt) amt from t a\nwhere a.k = 1\n-- and a.z = 2\ngroup by a.k\n/* having sum(a.amt) > 0 */\nhaving count(*) > 1\n-- order by 1\norder by a.k";
        String c23bOut = "SELECT A.K\n     , SUM(A.AMT) AMT\n  FROM T A\n WHERE A.K = 1\n -- and a.z = 2\n GROUP BY A.K\n/* having sum(a.amt) > 0 */\n"
                + "HAVING COUNT(*) > 1\n -- order by 1\n ORDER BY A.K";
        expect("C23 GROUP BY -- \u00B7 HAVING /* */ \u00B7 ORDER BY --", c23b, c23bOut);
        expect("C23 FROM \uC55E --", "select a.x\n-- , a.y\nfrom t a",
                "SELECT A.X\n  -- , a.y\n  FROM T A");
        expect("C23 FROM \uC55E /* */", "select a.x\n/* , a.y */ from t a",
                "SELECT A.X\n  /* , a.y */\n  FROM T A");
        expect("C23 \uC11C\uBE0C\uCFFC\uB9AC \uC548", "select a.x from t a where a.k = (select max(b.k) from tb_b b\n-- where b.z = 1\nwhere b.y = 2)",
                "SELECT A.X\n  FROM T A\n WHERE A.K = (SELECT MAX(B.K)\n                FROM TB_B B\n               -- where b.z = 1\n               WHERE B.Y = 2)");
        SqlFormatter.Options c23o = new SqlFormatter.Options();
        c23o.leftKeywords = true;
        r = new SqlFormatter(c23o).format("select a.x from t a\nwhere a.k = 1\n-- group by a.x\norder by a.x");
        String c23Left = "SELECT A.X\nFROM   T A\nWHERE  A.K = 1\n-- group by a.x\nORDER BY A.X";
        check("C23 -left", r.verified && r.output.equals(c23Left));
        if (!r.output.equals(c23Left)) {
            System.out.println("---- \uAE30\uB300:\n" + c23Left + "\n---- \uC2E4\uC81C:\n" + r.output);
        }
        // \uBC14\uB00C\uC9C0 \uC54A\uC544\uC57C \uD558\uB294 \uAC83: \uAC19\uC740 \uC904 \uC55E \uD1A0\uD070 \uB4A4 \uC8FC\uC11D
        expect("C23 \uAC19\uC740 \uC904 \uB4A4 \uC8FC\uC11D\uC740 \uADF8\uB300\uB85C", "select a.x from t a /* c1 */ where a.k = 1 /* c2 */ order by a.x",
                "SELECT A.X\n  FROM T A /* c1 */\n WHERE A.K = 1 /* c2 */\n ORDER BY A.X");

        // 명세 설명 구분: 테이블은 [테이블], ON 조건은 "조인:", 맨 위에 별칭표 (쇼핑 예시)
        TableSpec shop = TableSpec.fromString("TB_ORDER,,주문\nTB_ORDER,ORDER_NO,주문번호\nTB_ORDER,CUST_NO,고객번호\n"
                + "TB_ORDER,STTS_CD,주문상태코드\nTB_CUST,,고객\nTB_CUST,CUST_NO,고객번호\nTB_CUST,CUST_NM,고객명\n"
                + "TB_ORDER_ITEM,,주문상품\nTB_ORDER_ITEM,ORDER_NO,주문번호\nTB_ORDER_ITEM,QTY,수량\nTB_COUPON,CPN_NO,쿠폰번호\n");
        SqlFormatter.Options so = new SqlFormatter.Options();
        so.spec = shop;
        // SELECT 위 별칭표는 기본 꺼짐
        r = new SqlFormatter(so).format("select o.order_no from tb_order o");
        check("별칭표 기본 꺼짐", r.verified && r.output.equals("SELECT O.ORDER_NO  -- 주문번호\n  FROM TB_ORDER O  -- [테이블] 주문"));
        so.aliasHeader = true;
        String shopOut = "-- 테이블: O=주문, C=고객, I=주문상품\n"
                + "SELECT O.ORDER_NO  -- 주문번호\n"
                + "     , C.CUST_NM   -- 고객명\n"
                + "  FROM TB_ORDER O               -- [테이블] 주문\n"
                + "  JOIN TB_CUST C                -- [테이블] 고객\n"
                + "    ON C.CUST_NO = O.CUST_NO    -- 조인: 고객번호\n"
                + "  LEFT JOIN TB_ORDER_ITEM I     -- [테이블] 주문상품\n"
                + "    ON I.ORDER_NO = O.ORDER_NO  -- 조인: 주문번호\n"
                + "   AND I.QTY      > 0           -- 조인: 수량\n"
                + " WHERE O.STTS_CD = '10'  -- 주문상태코드";
        r = new SqlFormatter(so).format("select o.order_no, c.cust_nm from tb_order o join tb_cust c on c.cust_no = o.cust_no"
                + " left join tb_order_item i on i.order_no = o.order_no and i.qty > 0 where o.stts_cd = '10'");
        check("명세 구분 [테이블]·조인:·별칭표", r.verified && r.output.equals(shopOut));
        if (!r.output.equals(shopOut)) {
            System.out.println("---- 기대:\n" + shopOut + "\n---- 실제:\n" + r.output);
        }
        // ON (A AND B) 처럼 괄호로 묶어 한 줄에 쓴 조건도 안쪽 조건 설명을 모아 "조인:" 으로 단다
        String parenOn = "-- 테이블: O=주문, I=주문상품, C=고객\n"
                + "SELECT O.ORDER_NO  -- 주문번호\n"
                + "  FROM TB_ORDER O                                        -- [테이블] 주문\n"
                + "  INNER JOIN TB_ORDER_ITEM I                             -- [테이블] 주문상품\n"
                + "    ON (I.ORDER_NO = O.ORDER_NO AND I.QTY > 0)           -- 조인: 주문번호, 수량\n"
                + "  LEFT JOIN TB_CUST C                                    -- [테이블] 고객\n"
                + "    ON (C.CUST_NO = O.CUST_NO OR C.CUST_NO = O.CUST_NO)  -- 조인: 고객번호";
        r = new SqlFormatter(so).format("select o.order_no from tb_order o inner join tb_order_item i on (i.order_no = o.order_no and i.qty > 0)"
                + " left join tb_cust c on (c.cust_no = o.cust_no or c.cust_no = o.cust_no)");
        check("괄호로 묶은 ON 조건 조인 설명", r.verified && r.output.equals(parenOn));
        if (!r.output.equals(parenOn)) {
            System.out.println("---- 기대:\n" + parenOn + "\n---- 실제:\n" + r.output);
        }
        // 다시 정렬해도 별칭표를 또 붙이지 않는다
        r = new SqlFormatter(so).format(shopOut);
        check("별칭표 다시 정렬해도 한 번", r.verified && r.output.indexOf("-- 테이블:") == r.output.lastIndexOf("-- 테이블:"));
        // ON 안 서브쿼리의 WHERE 는 조인 조건이 아니다 / 별칭 없는 테이블은 테이블명으로
        r = new SqlFormatter(so).format("select tb_order.order_no from tb_order join tb_cust c on c.cust_no = tb_order.cust_no"
                + " and c.cust_no in (select x.cust_no from tb_order x where x.stts_cd = '10')");
        check("ON 안 서브쿼리 WHERE 는 조인: 없음", r.verified && r.output.contains("WHERE X.STTS_CD = '10')  -- 주문상태코드")
                && r.output.startsWith("-- 테이블: TB_ORDER=주문, C=고객\n")
                && r.output.contains("( -- 테이블: X=주문\n"));
        if (!r.output.contains("WHERE X.STTS_CD = '10')  -- 주문상태코드")) {
            System.out.println(r.output);
        }
        // 테이블 설명이 없으면 별칭표도 없다
        r = new SqlFormatter(so).format("select k.cpn_no from tb_coupon k");
        check("테이블 설명 없으면 별칭표 없음", r.verified && r.output.equals("SELECT K.CPN_NO  -- 쿠폰번호\n  FROM TB_COUPON K"));
        // UPDATE 도 별칭표, 여러 문장은 문장마다
        r = new SqlFormatter(so).format("update tb_order o set o.stts_cd = '20' where o.order_no = :no;\nselect c.cust_nm from tb_cust c");
        check("UPDATE·여러 문장 별칭표", r.verified && r.output.startsWith("-- 테이블: O=주문\nUPDATE TB_ORDER O  -- [테이블] 주문\n")
                && r.output.contains("\n-- 테이블: C=고객\nSELECT C.CUST_NM"));
        // MERGE 대상도 별칭으로
        r = new SqlFormatter(so).format("merge into tb_cust c using (select o.cust_no from tb_order o) s on (c.cust_no = s.cust_no)"
                + " when matched then update set c.cust_nm = 'x'");
        check("MERGE 별칭표 별칭", r.verified && r.output.startsWith("-- 테이블: C=고객\n") && r.output.contains("( -- 테이블: O=주문\n"));
        // 같은 별칭이 서브쿼리에서 다른 테이블이면 서브쿼리 별칭표는 그 SELECT 위(여는 괄호 옆)에
        TableSpec shop2 = TableSpec.fromString("TB_ORDER,,주문\nTB_ORDER,ORDER_NO,주문번호\nTB_ORDER_ITEM,,주문상품\n"
                + "TB_ORDER_ITEM,ORDER_NO,주문번호\nTB_ORDER_ITEM,QTY,수량\nTB_CUST,,고객\nTB_CUST,CUST_NO,고객번호\n");
        SqlFormatter.Options so2 = new SqlFormatter.Options();
        so2.spec = shop2;
        so2.aliasHeader = true;
        String subOut = "-- 테이블: O=주문\n"
                + "SELECT O.ORDER_NO  -- 주문번호\n"
                + "     , ( -- 테이블: O=주문상품\n"
                + "        SELECT MAX(O.QTY)  -- 수량\n"
                + "          FROM TB_ORDER_ITEM O  -- [테이블] 주문상품\n"
                + "         WHERE O.ORDER_NO = :no) MAX_QTY  -- 주문번호\n"
                + "  FROM TB_ORDER O  -- [테이블] 주문";
        r = new SqlFormatter(so2).format("select o.order_no, (select max(o.qty) from tb_order_item o where o.order_no = :no) max_qty from tb_order o");
        check("겹치는 별칭은 서브쿼리 위 별칭표", r.verified && r.output.equals(subOut));
        if (!r.output.equals(subOut)) {
            System.out.println("---- 기대:\n" + subOut + "\n---- 실제:\n" + r.output);
        }
        r = new SqlFormatter(so2).format(subOut);
        check("서브쿼리 별칭표 다시 정렬해도 한 번", r.verified && r.output.indexOf("-- 테이블: O=주문상품") == r.output.lastIndexOf("-- 테이블: O=주문상품")
                && r.output.startsWith("-- 테이블: O=주문\n") && r.output.contains("( -- 테이블: O=주문상품\n        SELECT MAX(O.QTY)"));
        // 블록마다 그 블록 테이블만: 바깥은 맨 위, 인라인 뷰·WITH 는 여는 괄호 옆
        String blockOut = "-- 테이블: O=주문\n"
                + "WITH\n"
                + "S AS ( -- 테이블: I=주문상품\n"
                + "    SELECT I.ORDER_NO  -- 주문번호\n"
                + "      FROM TB_ORDER_ITEM I  -- [테이블] 주문상품\n"
                + ")\n\n"
                + "SELECT O.ORDER_NO  -- 주문번호\n"
                + "  FROM TB_ORDER O  -- [테이블] 주문\n"
                + "  JOIN ( -- 테이블: C=고객\n"
                + "        SELECT C.CUST_NO  -- 고객번호\n"
                + "          FROM TB_CUST C) V  -- [테이블] 고객\n"
                + "    ON V.CUST_NO = O.ORDER_NO";
        r = new SqlFormatter(so2).format("with s as (select i.order_no from tb_order_item i) select o.order_no from tb_order o"
                + " join (select c.cust_no from tb_cust c) v on v.cust_no = o.order_no");
        check("별칭표 블록마다 그 블록 테이블만", r.verified && r.output.equals(blockOut));
        if (!r.output.equals(blockOut)) {
            System.out.println("---- 기대:\n" + blockOut + "\n---- 실제:\n" + r.output);
        }
        r = new SqlFormatter(so2).format(blockOut);
        check("블록별 별칭표 다시 정렬해도 같음", r.verified && r.output.equals(blockOut));
        // 긴 식 읽기 쉽게(한 줄로 둘지 재 보는 스칼라 서브쿼리)에서도 서브쿼리 테이블을 맨 위에 또 적지 않는다
        SqlFormatter.Options so3 = new SqlFormatter.Options();
        so3.spec = shop2;
        so3.aliasHeader = true;
        so3.compactExpr = true;
        r = new SqlFormatter(so3).format("select o.order_no, (select max(i.qty) from tb_order_item i where i.order_no = o.order_no) mq from tb_order o");
        check("재 본 서브쿼리 테이블은 맨 위에 없음", r.verified && r.output.startsWith("-- 테이블: O=주문\n") && r.output.contains("( -- 테이블: I=주문상품\n"));
        // UNION 갈래·WITH 처럼 괄호 안 서브쿼리가 아니면 맨 위 별칭표에 함께 적는다
        r = new SqlFormatter(so2).format("select o.order_no from tb_order o union all select o.cust_no from tb_cust o");
        check("UNION 갈래 겹치는 별칭은 맨 위에", r.verified && r.output.startsWith("-- 테이블: O=주문, O=고객\nSELECT"));
        // 한 줄이 maxWidth 를 넘으면 별칭표를 나눈다
        StringBuilder many = new StringBuilder("select 1 from ");
        for (int k = 0; k < 12; k++) {
            many.append(k == 0 ? "" : ", ").append("tb_order_item alias_no_").append(k);
        }
        r = new SqlFormatter(so).format(many.toString());
        String[] hls = r.output.split("\n");
        check("별칭표 120자 넘으면 나눔", r.verified && hls[0].startsWith("-- 테이블: ") && hls[1].startsWith("-- 테이블: ")
                && hls[0].length() <= 120);

        // WITH 본문 끝 줄의 주석만 있는 줄: 주석은 본문 열, 닫는 괄호는 WITH 열 (다시 정렬해도 같음)
        expect("WITH 닫는 괄호 앞 주석 줄", "with base as (\n select order_no from tb_order where order_dt >= 1\n/*c*/ -- x\n) select order_no from base",
                "WITH\nBASE AS (\n    SELECT ORDER_NO\n      FROM TB_ORDER\n     WHERE ORDER_DT >= 1\n    /*c*/ -- x\n)\n\nSELECT ORDER_NO\n  FROM BASE");
        r = new SqlFormatter().format("WITH\nBASE AS (\n    SELECT ORDER_NO\n      FROM TB_ORDER\n     WHERE ORDER_DT >= 1\n    /*c*/ -- x\n)\n\nSELECT ORDER_NO\n  FROM BASE");
        check("WITH 닫는 괄호 앞 주석 줄 다시 정렬", r.output.equals("WITH\nBASE AS (\n    SELECT ORDER_NO\n      FROM TB_ORDER\n     WHERE ORDER_DT >= 1\n    /*c*/ -- x\n)\n\nSELECT ORDER_NO\n  FROM BASE"));

        System.out.println("FormatterTest: \uC131\uACF5 " + pass + " / \uC2E4\uD328 " + fail);
        if (fail > 0) {
            System.exit(1);
        }
    }

    static void expect(String name, String sql, String expected) {
        SqlFormatter.Result r = new SqlFormatter().format(sql);
        boolean ok = r.verified && r.output.equals(expected);
        check(name, ok);
        if (!ok) {
            System.out.println("---- \uAE30\uB300:\n" + expected + "\n---- \uC2E4\uC81C:\n" + r.output + "\n---- " + r.issues + r.warnings);
        }
    }

    static String pad(int n) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < n; i++) {
            b.append(' ');
        }
        return b.toString();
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
