import java.util.List;

/**
 * 2단계 Parser + 오류 감지 테스트 (main 실행)
 * 컴파일: javac -encoding UTF-8 SqlTokenizer.java SqlParser.java ParserTest.java
 * 실행  : java ParserTest
 */
public class ParserTest {

    static int pass = 0, fail = 0;

    public static void main(String[] args) {
        // ---------------- 구조 확인 ----------------
        SqlParser.Statement st = parseOne("select a.emp_id, a.emp_nm nm, b.dept_nm as dnm from emp a, dept b where a.dept_id = b.dept_id");
        SqlParser.SelectBlock b = st.query.firstBlock();
        check("SELECT \uD56D\uBAA9 3\uAC1C", b.items.size() == 3);
        check("\uBCC4\uCE6D(\uACF5\uBC31) NM", "NM".equals(b.items.get(1).outputName()));
        check("\uBCC4\uCE6D(AS) DNM", "DNM".equals(b.items.get(2).outputName()));
        check("\uBCC4\uCE6D \uC5C6\uB294 \uCEEC\uB7FC \uC774\uB984 EMP_ID", "EMP_ID".equals(b.items.get(0).outputName()));
        SqlParser.Clause from = b.get(SqlParser.ClauseKind.FROM);
        check("FROM \uD56D\uBAA9 2\uAC1C", from.from.size() == 2);
        check("\uD14C\uC774\uBE14 EMP / \uBCC4\uCE6D A", "EMP".equals(from.from.get(0).tableName) && "A".equals(from.from.get(0).refName()));

        st = parseOne("select x.a from (select a from t) x left outer join u on x.a = u.a and u.b between 1 and 2");
        b = st.query.firstBlock();
        from = b.get(SqlParser.ClauseKind.FROM);
        check("\uC778\uB77C\uC778 \uBDF0 \uC778\uC2DD", from.from.get(0).kind == SqlParser.FromKind.SUBQUERY && "X".equals(from.from.get(0).refName()));
        check("LEFT OUTER JOIN \uC778\uC2DD", "LEFT OUTER JOIN".equals(from.from.get(1).joinText()));
        check("ON \uC870\uAC74 \uC874\uC7AC", from.from.get(1).on != null && !from.from.get(1).on.isEmpty());

        st = parseOne("with t1 as (select 1 a from dual), t2 as (select a from t1) select * from t2 union all select 2 from dual");
        check("WITH \uBE14\uB85D 2\uAC1C", st.query.with != null && st.query.with.ctes.size() == 2);
        check("UNION ALL 2 \uBE14\uB85D", st.query.branches.size() == 2 && st.query.setOps.get(0).size() == 2);

        st = parseOne("select case when a = 1 then 'x' when a = 2 then 'y' else 'z' end c from t");
        SqlParser.Node n = st.query.firstBlock().items.get(0).expr.parts.get(0);
        check("CASE \uAD6C\uC870", n instanceof SqlParser.CaseNode && ((SqlParser.CaseNode) n).whens.size() == 2
                && "C".equals(st.query.firstBlock().items.get(0).outputName()));

        st = parseOne("select level, lpad(' ', level) || ename from emp start with mgr is null connect by prior empno = mgr order siblings by ename");
        b = st.query.firstBlock();
        check("START WITH / CONNECT BY / ORDER SIBLINGS BY", b.get(SqlParser.ClauseKind.START_WITH) != null
                && b.get(SqlParser.ClauseKind.CONNECT_BY) != null && b.get(SqlParser.ClauseKind.ORDER_BY).keywords.size() == 3);

        st = parseOne("select extract(year from sysdate), cast(a as number(10)), listagg(x, ',') within group (order by x) over (partition by y) from t");
        check("EXTRACT/CAST/LISTAGG \uD1B5\uACFC", st.kind == SqlParser.StmtKind.QUERY && st.query.firstBlock().items.size() == 3);

        st = parseOne("update emp a set a.nm = #nm#, a.sal = (select max(sal) from s) where a.id = #id#");
        check("UPDATE \uD30C\uC2F1", st.kind == SqlParser.StmtKind.UPDATE && st.block.get(SqlParser.ClauseKind.SET).items.size() == 2);
        st = parseOne("insert into emp (id, nm) values (#id#, #nm#)");
        check("INSERT \uD30C\uC2F1", st.kind == SqlParser.StmtKind.INSERT && st.values.args.size() == 2);

        // AST 가 토큰을 빠뜨리지 않는지
        String sql = "select /*+ index(a) */ distinct a.x, nvl(b.y, 0) as y, (select max(z) from c where c.k = a.k) mz "
                + "from a, b where a.k = b.k(+) and a.v in (1, 2, 3) group by a.x having count(*) > 1 order by 1 desc";
        List<SqlTokenizer.Token> toks = SqlTokenizer.tokenize(sql);
        SqlParser parser = new SqlParser(toks);
        List<SqlParser.Statement> sts = parser.parseStatements();
        List<SqlTokenizer.Token> back = SqlParser.statementTokens(sts.get(0));
        check("AST \uD1A0\uD070 \uBCF4\uC874", SqlTokenizer.verifySame(toks, back) == null);

        // ---------------- 오류 감지 ----------------
        expectError("select a, b from t where (a = 1", 1, 26, "\uAD04\uD638 \uBD88\uC77C\uCE58");
        expectError("select a, b from t where a = 1)", 1, 31, "\uAD04\uD638 \uBD88\uC77C\uCE58");
        expectError("select a,, b from t", 1, 10, "\uC27C\uD45C \uC911\uBCF5");
        expectError("select a, b, from t", 1, 12, "\uC27C\uD45C \uB4A4\uC5D0 \uD56D\uBAA9\uC774 \uC5C6\uC2B5\uB2C8\uB2E4");
        expectError("select a b c from t", 1, 10, "\uC27C\uD45C \uB204\uB77D");
        expectError("select a.x a.y from t", 1, 12, "\uC27C\uD45C \uB204\uB77D");
        expectError("select a from emp e dept d", 1, 21, "\uC27C\uD45C \uB204\uB77D");
        expectError("select a from t group by a where b = 1", 1, 28, "\uD0A4\uC6CC\uB4DC \uC21C\uC11C \uC624\uB958");
        expectError("select a from t order by a where b = 1", 1, 28, "\uD0A4\uC6CC\uB4DC \uC21C\uC11C \uC624\uB958");
        expectError("select a where b = 1", 1, 1, "FROM \uC808\uC774 \uC5C6\uC2B5\uB2C8\uB2E4");
        expectError("select a from t where a = 1 b = 2", -1, -1, "");  // 아래 별도 검사
        expectError("select a from t where a = 1, b = 2", 1, 28, "\uC27C\uD45C");
        expectError("select a from t where a = and b = 1", 1, 25, "\uB4A4\uC5D0 \uAC12\uC774 \uC5C6\uC2B5\uB2C8\uB2E4");
        expectError("select case when a = 1 then 'x' from t", 1, 8, "END");
        expectError("select a from t left join u where a = 1", 1, 17, "ON \uC870\uAC74");
        // 값 두 개가 연산자 없이 붙음 (iBatis isEmpty/isNotEmpty 를 함께 펼친 결과 등)
        expectError("select a from t where a > :b 0", 1, 30, "\uC5F0\uC0B0\uC790\uB098 AND/OR");
        expectError("select a from t where a = 1 2", 1, 29, "\uC5F0\uC0B0\uC790\uB098 AND/OR");
        check("ESCAPE/DATE/INTERVAL \uB9AC\uD130\uB7F4\uC740 \uC624\uB958 \uC544\uB2D8",
                parseOne("select a from t where a like 'x%' escape '\\' and d > date '2020-01-01' and i < interval '1' day") != null);
        // 함수 인자 안 쉼표 누락: 컬럼·바인드·닫는 괄호 바로 뒤 리터럴 (C6)
        expectError("select a.emp_id, nvl(a.sal 0) sal from emp a", 1, 28, "쉼표 누락");
        expectError("select decode(a.tp '1', 'A', 'B') tp from emp a", 1, 20, "쉼표 누락");
        expectError("select nvl(substr(a.x, 1, 2) 'Z') z from t a", 1, 30, "쉼표 누락");
        expectError("select nvl(#v# 0) z from t", 1, 16, "쉼표 누락");
        expectError("select a from t where a.x in (a.y 'B')", 1, 35, "쉼표 누락");
        // 리터럴 앞에 와도 정상인 문법은 오류가 아님
        expectNoError("select trim(leading '0' from a), trim(trailing 'x' from b), trim(both ' ' from c) from t");
        expectNoError("select j.* from t, json_table(t.doc, '$.items[*]' columns (nm varchar2(10) path '$.nm')) j");
        expectNoError("select listagg(nm, ',' on overflow truncate '...' with count) within group (order by nm) from t");
        expectNoError("select to_number(a.x default 0 on conversion error) from t a");
        expectNoError("select nvl(a.dt, date '2020-01-01'), a.dt + interval '1' day, nvl(a.nm, n'x') from t a");
        expectNoError("select nvl($col$ 'x') from t");

        // [점검 7] 집합 연산 블록끼리 SELECT 항목 수가 다르면 오류 (ORA-01789), * 가 있으면 비교 안 함
        expectError("select a from t union select a, b from u", 1, 17, "항목 수가 다릅니다(1개 / 2개)");
        expectError("select a from t\nunion all\nselect a, b from u", 2, 1, "아래 블록 SELECT (Line 3, Column 1)");
        // 짧은 해석 실패 문구('END')는 뜻이 통하는 경고로
        check("해석 실패 문구: END", SqlParser.readableFail("END").startsWith("이 자리에 END 가 와야"));
        check("해석 실패 문구: 괄호", SqlParser.readableFail("괄호").startsWith("이 자리에 ) 가 와야"));
        check("해석 실패 문구: 문장은 그대로", SqlParser.readableFail("INSERT ALL/FIRST 등은 지원하지 않아 원문 그대로 둡니다.")
                .equals("INSERT ALL/FIRST 등은 지원하지 않아 원문 그대로 둡니다."));
        expectError("select a, b from t union all select 1, 2 from dual minus select x from v", 1, 52, "MINUS");
        expectError("select a from t union (select b from u union select c, d from w)", 1, 40, "UNION");
        expectNoError("select a, b from t union select c, d from u");
        expectNoError("select * from t union select a, b from u");
        expectNoError("select a, b from t union all select x.*, 1 from x");
        expectNoError("select a * b, c from t union select 1, 2 from dual");

        // [C14] 조건 사이 AND/OR 누락, 비교 연산자 누락 감지 (오탐 방지 포함)
        expectError("select a from t where a = 1 b = 2", 1, 29, "AND/OR \uAC00 \uBE60\uC9C4");
        expectError("select a from t a, u b where a.k = b.k(+) and a.use_yn = 'Y' a.del_yn = 'N'", 1, 62, "'A' \uC55E\uC5D0 AND");
        expectError("select a from t1 join t2 on t1.a = t2.a t1.b = t2.b", 1, 41, "AND/OR");
        expectError("select a from t where a is not null b = 1", 1, 37, "AND/OR");
        expectError("select a from t where a = 1 and b 2", 1, 35, "\uBE44\uAD50 \uC5F0\uC0B0\uC790\uAC00 \uC5C6\uC2B5\uB2C8\uB2E4");
        expectError("select a from t group by a having count(*) > 1 sum(x) > 2", 1, 48, "AND/OR");
        expectNoError("select a from t where a is not null and b like 'x\\_%' escape '\\' and c between 1 and 2");
        expectNoError("select a from t where exists (select 1 from u) and regexp_like(a, '^x') and not (a = 1 or b = 2)");
        expectNoError("select a from t where a = date '2020-01-01' and b > sysdate - interval '1' day and c = any (1, 2)");
        expectNoError("select a from t where (a, b) in ((1, 2)) and case when a = 1 then 1 else 0 end = 1 and t.x(+) = 1");
        expectNoError("select a from t where a not in (1) and b not like 'x' and c is null and d = - 1 and e = $f$");

        // 비교 없이 값 하나뿐인 조건, 비교 앞에서 AND/OR 가 빠진 조건
        expectError("select a from t where 1", 1, 23, "비교 연산자가 없습니다: '1'");
        expectError("select a from t where t.a = 1 and t.b", 1, 35, "비교 연산자가 없습니다: 'T.B'");
        expectError("select a from t where t.a and t.b = 1", 1, 23, "비교 연산자가 없습니다: 'T.A'");
        expectError("delete from t where #x#", 1, 21, "비교 연산자가 없습니다: '#x#'");
        expectError("select a from t where 1 t.c = 2", 1, 25, "AND/OR");
        expectNoError("select a from t where $w$ and t.$c$ and exists (select 1 from u) and regexp_like(a, 'x')");
        expectNoError("select a from t start with p is null connect by nocycle prior a = p and level <= 3");
        expectNoError("select a from t where interval '1' day = b and a at time zone 'UTC' = c and - 1 = d");
        expectNoError("select a from t where count(*) over (partition by a) = 1 and max(a) keep (dense_rank last order by b) = 1");
        expectNoError("select case a when 1 then 2 when 3 then 4 end from t where a member of b and c is json");

        // 오류 검출 검증 1: 없는 별칭·인라인 뷰/WITH 에 없는 컬럼
        expectError("select x.emp_xx from (select emp_nm from emp) x", 1, 10, "EMP_XX 컬럼이 없습니다");
        expectError("with c as (select id, nm from cust) select c.tel from c", 1, 46, "TEL 컬럼이 없습니다");
        expectError("select x.nm from (select cust_nm as name from cust) x", 1, 10, "NM 컬럼이 없습니다");
        expectError("select z.id from cust a", 1, 8, "FROM 절에 없는 이름");
        expectError("select a.id from cust a where b.id = 1", 1, 31, "FROM 절에 없는 이름");
        expectError("select cust.id from cust a", 1, 8, "FROM 절에 없는 이름");
        expectNoError("select a.id, (select max(b.amt) from ord b where b.id = a.id) m from cust a");
        expectNoError("select x.* from (select a.*, rownum rn from cust a) x where x.id = 1");
        expectNoError("with r (id, lv) as (select id, 1 from t union all select t.id, r.lv + 1 from t, r where t.up = r.id) select r.id, r.lv from r");
        expectNoError("with r (id, pid) as (select id, pid from t union all select t.id, t.pid from t, r where t.pid = r.id) search depth first by id set ord select r.ord from r");
        expectNoError("select p.m01 from (select dept, mm, amt from sal) pivot (sum(amt) for mm in ('01' as m01)) p");
        expectNoError("select dbms_random.value, s.nextval, hr.emp.id from hr.emp, seq_x s");
        expectNoError("select a.id from cust a where exists (select 1 from ord b where b.id = a.id and exists (select 1 from pay c where c.id = b.id and c.cust = a.id))");
        // 2: 끝이 잘린 식
        expectError("select a.amt + from ord a", 1, 14, "연산자 '+' 뒤에 값이 없습니다");
        expectError("select a.id as from cust a", 1, 13, "AS 뒤에 별칭이 없습니다");
        expectError("select a.id from cust a where a.nm is not", 1, 39, "IS NOT 뒤에 NULL");
        expectError("select a.id from cust a where a.id in ()", 1, 39, "IN 목록이 비어");
        expectError("select a.id from cust a left join on a.id = b.id", 1, 35, "LEFT JOIN 뒤에 테이블이 없습니다");
        expectNoError("select a * b, t.* from t");
        // 3: 원인 메시지
        expectError("select a.id from cust a a.id = 1", 1, 25, "WHERE(조인 조건이면 ON)가 빠진");
        expectError("select a.id, count(*) from cust a group a.id", 1, 35, "GROUP 뒤에 BY 가 없습니다");
        expectError("select a from t where exists select 1 from u", 1, 23, "괄호로 감싸야 합니다");
        expectError("select a from t where a in select b from u", 1, 25, "괄호로 감싸야 합니다");
        expectError("select row_number() over partition by a.id order by a.dt rn from ord a", 1, 21, "OVER 뒤에는 괄호");
        expectError("insert into cust (id, nm) ('1', 'a')", 1, 27, "VALUES 가 빠졌습니다");
        expectNoError("select listagg(a, ',') within group (order by a) from t");
        // 4: 안쪽 괄호가 원인일 때 그 위치를 함께 알림
        expectError("select x.id\n  from (select b.id\n          from ord b\n         where b.amt in (1, 2\n           and b.x = 1) x",
                2, 8, "안쪽 괄호 (Line 4, Column 25)");
        // 8: 오류가 난 문장에는 '원문 그대로 둡니다' 경고를 겹쳐 내지 않는다
        SqlParser dup = new SqlParser(SqlTokenizer.tokenize("update cust a a.nm = 'x' where a.id = 1"));
        dup.parseStatements();
        boolean dupWarn = false;
        for (SqlTokenizer.Issue i : dup.getIssues()) {
            dupWarn |= i.warning;
        }
        check("오류와 같은 내용의 경고 없음", dup.hasErrors() && !dupWarn);
        // 7: 그 밖
        expectError("select a.id, count(*) from cust a", 1, 8, "GROUP BY 없이 집계 함수(COUNT)");
        expectNoError("select count(*), max(a.dt), 1 from cust a");
        expectNoError("select a.id, count(*) over (partition by a.tp) c from cust a");
        expectNoError("select max(a.sal) keep (dense_rank last order by a.dt) from emp a");
        // 스칼라 서브쿼리 안 바깥 별칭(R.SHIP_DT)은 상수라 GROUP BY 없이 집계와 함께 써도 된다
        expectNoError("with tmp as (select cust_no from tb_ord_rqst where rqst_no = '1') "
                + "select (select case when r.ship_dt is null then count(distinct seller_cd) else 0 end "
                + "from tb_item_sale_tot where buyer_no = r.cust_no and seller_nm not in ('A', 'B') "
                + "and sale_dt = to_char(sysdate, 'YYYYMMDD')) as t from tb_ord_rqst r where r.rqst_no = '1' and rownum = 1");
        expectError("select (select x.d || count(*) from tb_item x where x.k = r.k) c from tb_ord r", 1, 16, "GROUP BY 없이 집계 함수(COUNT)");
        expectError("select a.id from cust a, ord a", 1, 30, "별칭 'A' 가 두 번");
        expectError("insert into cust (id, nm) select id from tmp", 1, 27, "INSERT 컬럼 수(2)와 SELECT 항목 수(1)");
        expectError("select distinct distinct a.id from cust a", 1, 17, "하나만 쓰세요");
        expectError("select a.nm | a.id from cust a", 1, 13, "'||' 를 쓰세요");
        expectError("selec a.id from cust a", 1, 1, "SELECT 의 오타");
        expectError("select a.id form cust a", 1, 13, "FROM 의 오타");

        System.out.println("ParserTest: \uC131\uACF5 " + pass + " / \uC2E4\uD328 " + fail);
        if (fail > 0) {
            System.exit(1);
        }
    }

    static SqlParser.Statement parseOne(String sql) {
        SqlParser p = new SqlParser(SqlTokenizer.tokenize(sql));
        List<SqlParser.Statement> sts = p.parseStatements();
        if (p.hasErrors() || sts.isEmpty()) {
            System.out.println("[\uD30C\uC2F1 \uC624\uB958] " + sql + " \u2192 " + p.getIssues());
            fail++;
            throw new IllegalStateException("parse failed");
        }
        return sts.get(0);
    }

    static void expectError(String sql, int line, int col, String msgPart) {
        SqlTokenizer tz = new SqlTokenizer(sql);
        List<SqlTokenizer.Token> toks = tz.run();
        SqlParser p = new SqlParser(toks);
        p.parseStatements();
        if (line < 0) {
            return; // 정보 출력용(판단하지 않음)
        }
        boolean ok = false;
        for (SqlTokenizer.Issue i : p.getIssues()) {
            if (!i.warning && i.line == line && i.col == col && i.message.contains(msgPart)) {
                ok = true;
            }
        }
        check("\uC624\uB958 \uAC10\uC9C0: " + sql, ok);
        if (!ok) {
            System.out.println("   \uC2E4\uC81C: " + p.getIssues());
        }
    }

    static void expectNoError(String sql) {
        SqlParser p = new SqlParser(SqlTokenizer.tokenize(sql));
        p.parseStatements();
        check("오류 아님: " + sql, !p.hasErrors());
        if (p.hasErrors()) {
            System.out.println("   실제: " + p.getIssues());
        }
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
