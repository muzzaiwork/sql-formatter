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
        expectNoError("select a from t where (a, b) in ((1, 2)) and case when a = 1 then 1 else 0 end = 1 and a.x(+) = 1");
        expectNoError("select a from t where a not in (1) and b not like 'x' and c is null and d = - 1 and e = $f$");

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
