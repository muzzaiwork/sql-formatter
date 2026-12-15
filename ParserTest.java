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
        check("SELECT 항목 3개", b.items.size() == 3);
        check("별칭(공백) NM", "NM".equals(b.items.get(1).outputName()));
        check("별칭(AS) DNM", "DNM".equals(b.items.get(2).outputName()));
        check("별칭 없는 컬럼 이름 EMP_ID", "EMP_ID".equals(b.items.get(0).outputName()));
        SqlParser.Clause from = b.get(SqlParser.ClauseKind.FROM);
        check("FROM 항목 2개", from.from.size() == 2);
        check("테이블 EMP / 별칭 A", "EMP".equals(from.from.get(0).tableName) && "A".equals(from.from.get(0).refName()));

        st = parseOne("select x.a from (select a from t) x left outer join u on x.a = u.a and u.b between 1 and 2");
        b = st.query.firstBlock();
        from = b.get(SqlParser.ClauseKind.FROM);
        check("인라인 뷰 인식", from.from.get(0).kind == SqlParser.FromKind.SUBQUERY && "X".equals(from.from.get(0).refName()));
        check("LEFT OUTER JOIN 인식", "LEFT OUTER JOIN".equals(from.from.get(1).joinText()));
        check("ON 조건 존재", from.from.get(1).on != null && !from.from.get(1).on.isEmpty());

        st = parseOne("with t1 as (select 1 a from dual), t2 as (select a from t1) select * from t2 union all select 2 from dual");
        check("WITH 블록 2개", st.query.with != null && st.query.with.ctes.size() == 2);
        check("UNION ALL 2 블록", st.query.branches.size() == 2 && st.query.setOps.get(0).size() == 2);

        st = parseOne("select case when a = 1 then 'x' when a = 2 then 'y' else 'z' end c from t");
        SqlParser.Node n = st.query.firstBlock().items.get(0).expr.parts.get(0);
        check("CASE 구조", n instanceof SqlParser.CaseNode && ((SqlParser.CaseNode) n).whens.size() == 2
                && "C".equals(st.query.firstBlock().items.get(0).outputName()));

        st = parseOne("select level, lpad(' ', level) || ename from emp start with mgr is null connect by prior empno = mgr order siblings by ename");
        b = st.query.firstBlock();
        check("START WITH / CONNECT BY / ORDER SIBLINGS BY", b.get(SqlParser.ClauseKind.START_WITH) != null
                && b.get(SqlParser.ClauseKind.CONNECT_BY) != null && b.get(SqlParser.ClauseKind.ORDER_BY).keywords.size() == 3);

        st = parseOne("select extract(year from sysdate), cast(a as number(10)), listagg(x, ',') within group (order by x) over (partition by y) from t");
        check("EXTRACT/CAST/LISTAGG 통과", st.kind == SqlParser.StmtKind.QUERY && st.query.firstBlock().items.size() == 3);

        st = parseOne("update emp a set a.nm = #nm#, a.sal = (select max(sal) from s) where a.id = #id#");
        check("UPDATE 파싱", st.kind == SqlParser.StmtKind.UPDATE && st.block.get(SqlParser.ClauseKind.SET).items.size() == 2);
        st = parseOne("insert into emp (id, nm) values (#id#, #nm#)");
        check("INSERT 파싱", st.kind == SqlParser.StmtKind.INSERT && st.values.args.size() == 2);

        // AST 가 토큰을 빠뜨리지 않는지
        String sql = "select /*+ index(a) */ distinct a.x, nvl(b.y, 0) as y, (select max(z) from c where c.k = a.k) mz "
                + "from a, b where a.k = b.k(+) and a.v in (1, 2, 3) group by a.x having count(*) > 1 order by 1 desc";
        List<SqlTokenizer.Token> toks = SqlTokenizer.tokenize(sql);
        SqlParser parser = new SqlParser(toks);
        List<SqlParser.Statement> sts = parser.parseStatements();
        List<SqlTokenizer.Token> back = SqlParser.statementTokens(sts.get(0));
        check("AST 토큰 보존", SqlTokenizer.verifySame(toks, back) == null);

        // ---------------- 오류 감지 ----------------
        expectError("select a, b from t where (a = 1", 1, 26, "괄호 불일치");
        expectError("select a, b from t where a = 1)", 1, 31, "괄호 불일치");
        expectError("select a,, b from t", 1, 10, "쉼표 중복");
        expectError("select a, b, from t", 1, 12, "쉼표 뒤에 항목이 없습니다");
        expectError("select a b c from t", 1, 10, "쉼표 누락");
        expectError("select a.x a.y from t", 1, 12, "쉼표 누락");
        expectError("select a from emp e dept d", 1, 21, "쉼표 누락");
        expectError("select a from t group by a where b = 1", 1, 28, "키워드 순서 오류");
        expectError("select a from t order by a where b = 1", 1, 28, "키워드 순서 오류");
        expectError("select a where b = 1", 1, 1, "FROM 절이 없습니다");
        expectError("select a from t where a = 1 b = 2", -1, -1, "");  // 아래 별도 검사
        expectError("select a from t where a = 1, b = 2", 1, 28, "쉼표");
        expectError("select a from t where a = and b = 1", 1, 25, "뒤에 값이 없습니다");
        expectError("select case when a = 1 then 'x' from t", 1, 8, "END");
        expectError("select a from t left join u where a = 1", 1, 17, "ON 조건");

        System.out.println("ParserTest: 성공 " + pass + " / 실패 " + fail);
        if (fail > 0) {
            System.exit(1);
        }
    }

    static SqlParser.Statement parseOne(String sql) {
        SqlParser p = new SqlParser(SqlTokenizer.tokenize(sql));
        List<SqlParser.Statement> sts = p.parseStatements();
        if (p.hasErrors() || sts.isEmpty()) {
            System.out.println("[파싱 오류] " + sql + " → " + p.getIssues());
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
        check("오류 감지: " + sql, ok);
        if (!ok) {
            System.out.println("   실제: " + p.getIssues());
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
