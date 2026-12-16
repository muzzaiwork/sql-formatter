import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 2단계: Parser (재귀 하향, Recursive Descent)
 *
 * SqlTokenizer 가 만든 토큰을 받아 SELECT 중심의 AST 를 만든다.
 * - 문장: SELECT(WITH, UNION/MINUS/INTERSECT 포함), INSERT, UPDATE, DELETE
 *   그 밖의 문장(MERGE, DDL, PL/SQL 등)은 RAW 로 두고 경고만 남긴다.
 * - 절: SELECT 목록, INTO, FROM(인라인 뷰, ANSI JOIN, 콤마 조인), WHERE, START WITH, CONNECT BY,
 *       GROUP BY, HAVING, ORDER [SIBLINGS] BY, FOR UPDATE / FETCH / OFFSET / RETURNING(원형 유지)
 * - 식(Expr)은 "관대한" 방식으로 읽는다. 괄호 그룹(함수 인자, 서브쿼리)과 CASE 만 구조화하고
 *   나머지는 토큰 그대로 둔다. 그래서 CAST(x AS t), EXTRACT(YEAR FROM d), KEEP(DENSE_RANK ...),
 *   분석 함수 OVER(...) 같은 Oracle 문법도 깨지지 않고 통과한다.
 *
 * 정적 오류 검사(DB 접속 없음)도 여기서 한다.
 * - 괄호 짝, 쉼표 중복/누락, 키워드(절) 순서, FROM 누락, CASE 의 END 누락, 조건절의 쉼표 등
 *
 * 컴파일: javac -encoding UTF-8 SqlTokenizer.java SqlParser.java
 */
public class SqlParser {

    // =====================================================================
    // AST
    // =====================================================================

    /** 식의 구성 요소: 토큰, 괄호 그룹, CASE */
    public static abstract class Node {
        public abstract SqlTokenizer.Token first();
    }

    public static class TokNode extends Node {
        public final SqlTokenizer.Token tok;

        public TokNode(SqlTokenizer.Token tok) {
            this.tok = tok;
        }

        public SqlTokenizer.Token first() {
            return tok;
        }
    }

    /** ( ... ) : 서브쿼리이면 query, 아니면 쉼표로 나뉜 args */
    public static class GroupNode extends Node {
        public SqlTokenizer.Token open;
        public SqlTokenizer.Token close;
        public QueryNode query;
        public final List<Expr> args = new ArrayList<Expr>();
        public final List<SqlTokenizer.Token> commas = new ArrayList<SqlTokenizer.Token>();
        /** 바로 앞 토큰이 함수 이름인 경우 (NVL( ... ) 등) */
        public boolean functionCall;
        public String functionName;

        public SqlTokenizer.Token first() {
            return open;
        }
    }

    public static class When {
        public SqlTokenizer.Token whenTok;
        public Expr cond;
        public SqlTokenizer.Token thenTok;
        public Expr result;
    }

    public static class CaseNode extends Node {
        public SqlTokenizer.Token caseTok;
        public Expr subject; // 단순 CASE (CASE x WHEN 1 ...) 의 x, 없으면 null
        public final List<When> whens = new ArrayList<When>();
        public SqlTokenizer.Token elseTok;
        public Expr elseExpr;
        public SqlTokenizer.Token endTok;

        public SqlTokenizer.Token first() {
            return caseTok;
        }
    }

    /** 식: 노드 목록 */
    public static class Expr {
        public final List<Node> parts = new ArrayList<Node>();

        public boolean isEmpty() {
            return parts.isEmpty();
        }

        public SqlTokenizer.Token firstToken() {
            return parts.isEmpty() ? null : parts.get(0).first();
        }

        public Expr sub(int from, int to) {
            Expr e = new Expr();
            e.parts.addAll(parts.subList(from, to));
            return e;
        }
    }

    /** SELECT 항목, GROUP BY/ORDER BY 항목, UPDATE SET 항목 */
    public static class Item {
        public SqlTokenizer.Token comma; // 앞 쉼표 (첫 항목은 null)
        public Expr expr;
        public SqlTokenizer.Token asTok;
        public SqlTokenizer.Token alias;

        /** 결과 컬럼 이름: 별칭 → 단순 컬럼이면 컬럼명 → 없으면 null */
        public String outputName() {
            if (alias != null) {
                return identName(alias);
            }
            List<Node> p = expr.parts;
            if (!p.isEmpty()) {
                Node last = p.get(p.size() - 1);
                if (last instanceof TokNode) {
                    SqlTokenizer.Token t = ((TokNode) last).tok;
                    boolean simple = p.size() == 1 || (p.size() >= 3 && p.get(p.size() - 2) instanceof TokNode
                            && ((TokNode) p.get(p.size() - 2)).tok.type == SqlTokenizer.Type.DOT);
                    if (simple && (t.type == SqlTokenizer.Type.WORD || t.type == SqlTokenizer.Type.QUOTED_IDENT)) {
                        return identName(t);
                    }
                }
            }
            return null;
        }
    }

    public enum FromKind { TABLE, SUBQUERY, OTHER }

    /** FROM 절의 항목 하나 (첫 항목, 콤마 조인 항목, ANSI JOIN 항목) */
    public static class FromItem {
        public SqlTokenizer.Token comma;
        public final List<SqlTokenizer.Token> joinWords = new ArrayList<SqlTokenizer.Token>();
        public Expr body;
        public SqlTokenizer.Token asTok;
        public SqlTokenizer.Token alias;
        public FromKind kind = FromKind.OTHER;
        public String tableName;   // TABLE 일 때 (대문자, 스키마 포함 가능)
        public QueryNode subquery; // SUBQUERY 일 때
        public SqlTokenizer.Token onTok;
        public Expr on;
        public SqlTokenizer.Token usingTok;
        public GroupNode using;

        public boolean isJoin() {
            return !joinWords.isEmpty();
        }

        public String joinText() {
            StringBuilder sb = new StringBuilder();
            for (SqlTokenizer.Token t : joinWords) {
                if (sb.length() > 0) {
                    sb.append(' ');
                }
                sb.append(t.display());
            }
            return sb.toString();
        }

        /** 이 항목을 가리키는 이름: 별칭, 없으면 테이블 이름(스키마 제외) */
        public String refName() {
            if (alias != null) {
                return identName(alias);
            }
            if (tableName != null) {
                int i = tableName.lastIndexOf('.');
                return i >= 0 ? tableName.substring(i + 1) : tableName;
            }
            return null;
        }
    }

    public enum ClauseKind { INTO, FROM, WHERE, START_WITH, CONNECT_BY, GROUP_BY, HAVING, ORDER_BY, OTHER, SET, COND_FRAGMENT, LIST_FRAGMENT }

    public static class Clause {
        public ClauseKind kind;
        public final List<SqlTokenizer.Token> keywords = new ArrayList<SqlTokenizer.Token>();
        public final List<Item> items = new ArrayList<Item>();
        public final List<FromItem> from = new ArrayList<FromItem>();
        public Expr cond; // WHERE/HAVING/START WITH/CONNECT BY/COND_FRAGMENT/OTHER 내용

        public String keywordText() {
            StringBuilder sb = new StringBuilder();
            for (SqlTokenizer.Token t : keywords) {
                if (sb.length() > 0) {
                    sb.append(' ');
                }
                sb.append(t.display());
            }
            return sb.toString();
        }
    }

    public static class SelectBlock {
        public SqlTokenizer.Token selectTok; // 조각(fragment)이면 null 일 수 있다
        public SqlTokenizer.Token hint;
        public final List<SqlTokenizer.Token> quantifier = new ArrayList<SqlTokenizer.Token>(); // DISTINCT 등
        public final List<Item> items = new ArrayList<Item>();
        public final List<Clause> clauses = new ArrayList<Clause>();

        public Clause get(ClauseKind k) {
            for (Clause c : clauses) {
                if (c.kind == k) {
                    return c;
                }
            }
            return null;
        }
    }

    public static class Cte {
        public SqlTokenizer.Token comma;
        public SqlTokenizer.Token name;
        public GroupNode columns;
        public SqlTokenizer.Token asTok;
        public GroupNode body;
        /** 재귀 WITH 의 SEARCH ... SET / CYCLE ... SET ... TO ... DEFAULT ... 절 (없으면 null) */
        public Expr tail;
    }

    public static class WithClause {
        public SqlTokenizer.Token withTok;
        public final List<Cte> ctes = new ArrayList<Cte>();
    }

    /** 쿼리: [WITH] 블록 { 집합연산자 블록 } . 블록은 SelectBlock 또는 괄호로 감싼 쿼리(GroupNode) */
    public static class QueryNode {
        public WithClause with;
        public final List<Object> branches = new ArrayList<Object>();
        public final List<List<SqlTokenizer.Token>> setOps = new ArrayList<List<SqlTokenizer.Token>>();

        /** 첫 SelectBlock (괄호 안까지 따라 들어감) */
        public SelectBlock firstBlock() {
            Object b = branches.isEmpty() ? null : branches.get(0);
            if (b instanceof SelectBlock) {
                return (SelectBlock) b;
            }
            if (b instanceof GroupNode && ((GroupNode) b).query != null) {
                return ((GroupNode) b).query.firstBlock();
            }
            return null;
        }
    }

    public enum StmtKind { QUERY, INSERT, UPDATE, DELETE, MERGE, FRAGMENT, RAW }

    /** MERGE 의 WHEN [NOT] MATCHED THEN UPDATE/INSERT 절 하나 */
    public static class MergeWhen {
        public final List<SqlTokenizer.Token> head = new ArrayList<SqlTokenizer.Token>(); // WHEN [NOT] MATCHED THEN
        public SqlTokenizer.Token actionTok;  // UPDATE / INSERT
        public SelectBlock block;             // UPDATE: SET + WHERE, INSERT: WHERE
        public GroupNode insertColumns;
        public SqlTokenizer.Token valuesTok;
        public GroupNode values;
        public SqlTokenizer.Token deleteTok;  // UPDATE ... DELETE WHERE
        public SelectBlock deleteBlock;
    }

    /** INSERT ALL/FIRST 의 [WHEN 조건 THEN | ELSE] INTO 대상 [(컬럼)] [VALUES (값)] 하나 */
    public static class MultiInto {
        public SqlTokenizer.Token whenTok;
        public Expr cond;
        public SqlTokenizer.Token thenTok;
        public SqlTokenizer.Token elseTok;
        public SqlTokenizer.Token intoTok;
        public Expr target;
        public GroupNode columns;
        public SqlTokenizer.Token valuesTok;
        public GroupNode values;
    }

    public static class Statement {
        public StmtKind kind;
        public QueryNode query;          // QUERY, INSERT ... SELECT
        public SelectBlock block;        // UPDATE/DELETE/FRAGMENT 의 절 목록
        // INSERT
        public SqlTokenizer.Token verbTok; // INSERT/UPDATE/DELETE
        public SqlTokenizer.Token hint;
        public final List<SqlTokenizer.Token> targetWords = new ArrayList<SqlTokenizer.Token>(); // INTO / FROM
        public Expr target;              // 대상 테이블(+별칭)
        public GroupNode insertColumns;
        public SqlTokenizer.Token valuesTok;
        public GroupNode values;
        // INSERT ALL / FIRST
        public SqlTokenizer.Token multiTok;
        public final List<MultiInto> multi = new ArrayList<MultiInto>();
        // MERGE
        public SqlTokenizer.Token usingTok;
        public Expr source;              // USING 뒤 원천 (테이블 또는 (서브쿼리) + 별칭)
        public SqlTokenizer.Token onTok;
        public GroupNode onCond;
        public final List<MergeWhen> merges = new ArrayList<MergeWhen>();
        // RAW
        public List<SqlTokenizer.Token> rawTokens;
        public SqlTokenizer.Token semicolon;
        /** 문장 뒤에 남은 주석(다음 토큰이 없는 주석) */
        public final List<SqlTokenizer.Token> tailComments = new ArrayList<SqlTokenizer.Token>();
    }

    // =====================================================================
    // 키워드
    // =====================================================================

    /** 별칭/피연산자로 보지 않는 예약어 (쉼표 누락 오탐을 줄이기 위한 목록) */
    public static final Set<String> KEYWORDS = new HashSet<String>(Arrays.asList(
            "SELECT", "FROM", "WHERE", "AND", "OR", "NOT", "IN", "IS", "LIKE", "LIKEC", "LIKE2", "LIKE4",
            "BETWEEN", "EXISTS", "AS", "ON", "CASE", "WHEN", "THEN", "ELSE", "END", "DISTINCT", "UNIQUE",
            "ALL", "ANY", "SOME", "PRIOR", "OVER", "KEEP", "WITHIN", "PARTITION", "BY", "ORDER", "GROUP",
            "ASC", "DESC", "NULLS", "FIRST", "LAST", "ESCAPE", "UNION", "MINUS", "INTERSECT", "EXCEPT",
            "JOIN", "LEFT", "RIGHT", "FULL", "INNER", "OUTER", "CROSS", "NATURAL", "USING", "CONNECT",
            "START", "WITH", "HAVING", "INTO", "VALUES", "SET", "UPDATE", "DELETE", "INSERT", "MERGE",
            "DATE", "TIMESTAMP", "INTERVAL", "YEAR", "MONTH", "DAY", "HOUR", "MINUTE", "SECOND", "TO",
            "ROWS", "ROW", "RANGE", "UNBOUNDED", "PRECEDING", "FOLLOWING", "CURRENT", "FOR", "OF",
            "NOWAIT", "WAIT", "SKIP", "LOCKED", "FETCH", "NEXT", "ONLY", "OFFSET", "SIBLINGS", "NOCYCLE",
            "CONNECT_BY_ROOT", "MEMBER", "SUBMULTISET", "MULTISET", "SUBPARTITION", "SAMPLE", "PIVOT",
            "UNPIVOT", "VERSIONS", "MODEL", "LATERAL", "APPLY", "TABLE", "RETURNING", "RETURN", "LOG",
            "ERRORS", "REJECT", "LIMIT", "SEED", "BLOCK", "AT", "TIME", "ZONE", "LOCAL", "PERCENT", "TIES"));

    private static final Set<String> JOIN_WORDS = new HashSet<String>(Arrays.asList(
            "JOIN", "INNER", "LEFT", "RIGHT", "FULL", "CROSS", "NATURAL", "OUTER"));

    /** 비교 연산자 (정렬 기준) */
    public static final Set<String> COMPARE_OPS = new HashSet<String>(Arrays.asList(
            "=", "<>", "!=", "^=", "~=", "<", ">", "<=", ">=", "&lt;", "&gt;", "&lt;=", "&gt;=", "&lt;&gt;"));

    // =====================================================================
    // 파서 상태
    // =====================================================================

    private final List<SqlTokenizer.Token> toks = new ArrayList<SqlTokenizer.Token>();
    private final List<SqlTokenizer.Token> tailComments = new ArrayList<SqlTokenizer.Token>();
    private int p;
    private final List<SqlTokenizer.Issue> issues = new ArrayList<SqlTokenizer.Issue>();
    /** iBatis 조각 모드: 문장이 중간에 잘려 있을 수 있으므로 FROM 누락 같은 검사를 하지 않는다. */
    private final boolean fragmentMode;

    /** 파싱을 계속할 수 없을 때 내부적으로만 쓰는 예외 (밖으로 던지지 않는다) */
    private static class ParseFail extends RuntimeException {
        private static final long serialVersionUID = 1L;
        final transient SqlTokenizer.Token at;

        ParseFail(String msg, SqlTokenizer.Token at) {
            super(msg, null, false, false);
            this.at = at;
        }
    }

    public SqlParser(List<SqlTokenizer.Token> allTokens) {
        this(allTokens, false);
    }

    public SqlParser(List<SqlTokenizer.Token> allTokens, boolean fragmentMode) {
        this.fragmentMode = fragmentMode;
        attachComments(allTokens);
    }

    public List<SqlTokenizer.Issue> getIssues() {
        return issues;
    }

    /** 오류(경고 제외)가 있는지 */
    public boolean hasErrors() {
        for (SqlTokenizer.Issue i : issues) {
            if (!i.warning) {
                return true;
            }
        }
        return false;
    }

    // =====================================================================
    // 주석 붙이기: 주석은 AST 에 넣지 않고 가까운 코드 토큰에 매단다.
    // =====================================================================

    private void attachComments(List<SqlTokenizer.Token> all) {
        List<SqlTokenizer.Token> pending = new ArrayList<SqlTokenizer.Token>();
        SqlTokenizer.Token prev = null;
        for (int ti = 0; ti < all.size(); ti++) {
            SqlTokenizer.Token t = all.get(ti);
            t.leadingComments = null;
            t.trailingComments = null;
            t.betweenAnd = false;
            boolean comment = t.isComment();
            if (t.type == SqlTokenizer.Type.HINT) {
                // 힌트는 SELECT/INSERT/UPDATE/DELETE/MERGE 바로 뒤에서만 힌트, 그 밖에는 주석처럼 다룬다.
                boolean afterVerb = prev != null && (prev.is("SELECT") || prev.is("INSERT") || prev.is("UPDATE")
                        || prev.is("DELETE") || prev.is("MERGE")) && pending.isEmpty();
                comment = !afterVerb;
            }
            if (comment) {
                // 쉼표 뒤 블록 주석은 보통 다음 항목 설명이지만, 쉼표가 앞 항목과 같은 줄에 있고(콤마 뒤 스타일)
                // 주석이 그 줄의 끝이면("A, /* 설명 */") 앞 항목 설명이므로 앞 항목에 붙인다.
                boolean blockAfterComma = prev != null && prev.type == SqlTokenizer.Type.COMMA
                        && t.type != SqlTokenizer.Type.LINE_COMMENT
                        && !(prev.leadingComments == null && toks.size() >= 2
                             && prev.line == SqlTokenizer.endLine(toks.get(toks.size() - 2)) && endsLine(all, ti));
                if (prev != null && pending.isEmpty() && t.line == SqlTokenizer.endLine(prev) && !blockAfterComma) {
                    // 같은 줄 뒤 주석: 쉼표에 붙은 주석은 쉼표 앞 토큰으로 옮긴다(콤마 앞 스타일 변환 대비).
                    SqlTokenizer.Token owner = prev;
                    // (쉼표 앞에 주석이 있으면 옮기지 않는다: 옮기면 그 주석보다 앞에 찍혀 순서가 바뀐다)
                    if (prev.type == SqlTokenizer.Type.COMMA && toks.size() >= 2 && prev.leadingComments == null) {
                        owner = toks.get(toks.size() - 2);
                    }
                    if (owner.trailingComments == null) {
                        owner.trailingComments = new ArrayList<SqlTokenizer.Token>();
                    }
                    owner.trailingComments.add(t);
                } else {
                    pending.add(t);
                }
            } else {
                if (!pending.isEmpty()) {
                    t.leadingComments = new ArrayList<SqlTokenizer.Token>(pending);
                    pending.clear();
                }
                toks.add(t);
                prev = t;
            }
        }
        tailComments.addAll(pending);
    }

    /** all[i] 주석 뒤로 같은 줄에 코드 토큰이 더 없는가 (사이의 주석은 건너뛴다) */
    private static boolean endsLine(List<SqlTokenizer.Token> all, int i) {
        int end = SqlTokenizer.endLine(all.get(i));
        for (int j = i + 1; j < all.size(); j++) {
            SqlTokenizer.Token n = all.get(j);
            if (n.line > end) {
                return true;
            }
            if (!n.isComment() && n.type != SqlTokenizer.Type.HINT) {
                return false;
            }
            end = Math.max(end, SqlTokenizer.endLine(n));
        }
        return true;
    }

    // =====================================================================
    // 토큰 커서
    // =====================================================================

    private SqlTokenizer.Token cur() {
        return p < toks.size() ? toks.get(p) : null;
    }

    private SqlTokenizer.Token at(int i) {
        return i >= 0 && i < toks.size() ? toks.get(i) : null;
    }

    private boolean isWord(int i, String w) {
        SqlTokenizer.Token t = at(i);
        return t != null && t.is(w);
    }

    private boolean curIs(String w) {
        return isWord(p, w);
    }

    private boolean curType(SqlTokenizer.Type type) {
        SqlTokenizer.Token t = cur();
        return t != null && t.type == type;
    }

    private SqlTokenizer.Token take() {
        return toks.get(p++);
    }

    private SqlTokenizer.Token lastTok() {
        return toks.isEmpty() ? null : toks.get(toks.size() - 1);
    }

    private void error(SqlTokenizer.Token at, String msg) {
        if (at == null) {
            at = lastTok();
        }
        int line = at == null ? 1 : at.line, col = at == null ? 1 : at.col;
        for (SqlTokenizer.Issue i : issues) {
            if (i.line == line && i.col == col && i.message.equals(msg)) {
                return;
            }
        }
        issues.add(new SqlTokenizer.Issue(line, col, msg, false));
    }

    private void warn(SqlTokenizer.Token at, String msg) {
        if (at == null) {
            at = lastTok();
        }
        issues.add(new SqlTokenizer.Issue(at == null ? 1 : at.line, at == null ? 1 : at.col, msg, true));
    }

    // =====================================================================
    // 사전 검사: 괄호 짝, 쉼표 위치 (토큰만 보고 판단)
    // =====================================================================

    /** 괄호/쉼표 검사. 조각 모드에서는 앞뒤 경계의 쉼표와 괄호 짝(태그 너머로 이어질 수 있음)을 검사하지 않는다. */
    private void precheck() {
        if (!fragmentMode) {
            List<SqlTokenizer.Token> stack = new ArrayList<SqlTokenizer.Token>();
            for (SqlTokenizer.Token t : toks) {
                if (t.type == SqlTokenizer.Type.LPAREN) {
                    stack.add(t);
                } else if (t.type == SqlTokenizer.Type.RPAREN) {
                    if (stack.isEmpty()) {
                        error(t, "\uAD04\uD638 \uBD88\uC77C\uCE58: \uC5EC\uB294 \uAD04\uD638 '(' \uC5C6\uC774 \uB2EB\uB294 \uAD04\uD638 ')'\uAC00 \uB098\uC654\uC2B5\uB2C8\uB2E4.");
                    } else {
                        stack.remove(stack.size() - 1);
                    }
                }
            }
            for (SqlTokenizer.Token t : stack) {
                error(t, "\uAD04\uD638 \uBD88\uC77C\uCE58: \uC5EC\uB294 \uAD04\uD638 '('\uAC00 \uB2EB\uD788\uC9C0 \uC54A\uC558\uC2B5\uB2C8\uB2E4.");
            }
        }
        for (int i = 0; i < toks.size(); i++) {
            SqlTokenizer.Token t = toks.get(i);
            if (t.type != SqlTokenizer.Type.COMMA) {
                continue;
            }
            SqlTokenizer.Token prev = at(i - 1), next = at(i + 1);
            if (next != null && next.type == SqlTokenizer.Type.COMMA) {
                error(next, "\uC27C\uD45C \uC911\uBCF5: \uC27C\uD45C(,)\uAC00 \uC5F0\uC18D\uC73C\uB85C \uB098\uC654\uC2B5\uB2C8\uB2E4.");
            } else if (next == null) {
                if (!fragmentMode) {
                    error(t, "\uC27C\uD45C \uB4A4\uC5D0 \uD56D\uBAA9\uC774 \uC5C6\uC2B5\uB2C8\uB2E4. (\uB9C8\uC9C0\uB9C9 \uC27C\uD45C \uC81C\uAC70 \uD544\uC694)");
                }
            } else if (next.type == SqlTokenizer.Type.RPAREN || next.is("FROM") || next.is("WHERE")
                    || next.is("GROUP") || next.is("ORDER") || next.is("HAVING") || next.is("UNION")
                    || next.is("MINUS") || next.is("INTERSECT") || next.type == SqlTokenizer.Type.SEMICOLON) {
                error(t, "\uC27C\uD45C \uB4A4\uC5D0 \uD56D\uBAA9\uC774 \uC5C6\uC2B5\uB2C8\uB2E4: '" + next.display() + "' \uC55E\uC758 \uC27C\uD45C\uB97C \uD655\uC778\uD558\uC138\uC694.");
            }
            if (prev == null) {
                if (!fragmentMode) {
                    error(t, "\uC27C\uD45C \uC55E\uC5D0 \uD56D\uBAA9\uC774 \uC5C6\uC2B5\uB2C8\uB2E4.");
                }
            } else if (prev.type == SqlTokenizer.Type.LPAREN || prev.is("SELECT") || prev.is("BY")
                    || prev.is("DISTINCT") || prev.is("SET") || prev.is("VALUES")) {
                error(t, "\uC27C\uD45C \uC55E\uC5D0 \uD56D\uBAA9\uC774 \uC5C6\uC2B5\uB2C8\uB2E4: '" + prev.display() + "' \uBC14\uB85C \uB4A4\uC5D0 \uC27C\uD45C\uAC00 \uC788\uC2B5\uB2C8\uB2E4.");
            }
        }
    }

    // =====================================================================
    // 진입점
    // =====================================================================

    /** 일반 SQL(문장 여러 개 가능)을 파싱한다. 오류는 getIssues() 로 확인한다. */
    public List<Statement> parseStatements() {
        precheck();
        List<Statement> list = new ArrayList<Statement>();
        if (hasErrors()) {
            return list; // 괄호/쉼표 오류가 있으면 구조 해석을 하지 않는다.
        }
        // PL/SQL 블록, DDL 은 통째로 원문 유지
        SqlTokenizer.Token f0 = cur();
        if (f0 != null && (f0.is("BEGIN") || f0.is("DECLARE") || f0.is("CREATE") || f0.is("ALTER")
                || f0.is("DROP") || f0.is("GRANT") || f0.is("COMMENT"))) {
            Statement st = new Statement();
            st.kind = StmtKind.RAW;
            st.rawTokens = new ArrayList<SqlTokenizer.Token>(toks);
            st.tailComments.addAll(tailComments);
            warn(f0, "PL/SQL \uBE14\uB85D/DDL \uC740 \uC815\uB82C \uB300\uC0C1\uC774 \uC544\uB2C8\uB77C \uC6D0\uBB38 \uADF8\uB300\uB85C \uB461\uB2C8\uB2E4.");
            list.add(st);
            p = toks.size();
            return list;
        }
        while (p < toks.size()) {
            int start = p;
            Statement st;
            if (curType(SqlTokenizer.Type.SEMICOLON)) {
                // 빈 문장 (';' 뒤의 SQL*Plus '/' 등): 구분자만 그대로 둔다
                st = new Statement();
                st.kind = StmtKind.RAW;
                st.rawTokens = new ArrayList<SqlTokenizer.Token>();
                st.semicolon = take();
                list.add(st);
                continue;
            }
            try {
                st = parseStatement();
            } catch (ParseFail f) {
                st = rawStatement(start, f.getMessage(), f.at);
            }
            if (curType(SqlTokenizer.Type.SEMICOLON)) {
                st.semicolon = take();
            } else if (p < toks.size() && st.kind != StmtKind.RAW) {
                // 해석하지 못한 나머지: 이 문장은 원문 그대로 둔다.
                SqlTokenizer.Token bad = cur();
                st = rawStatement(start, "\uD574\uC11D\uD558\uC9C0 \uBABB\uD55C \uAD6C\uBB38\uC774 \uC788\uC5B4 \uC774 \uBB38\uC7A5\uC740 \uC6D0\uBB38 \uADF8\uB300\uB85C \uB461\uB2C8\uB2E4: '" + bad.display() + "'", bad);
                if (curType(SqlTokenizer.Type.SEMICOLON)) {
                    st.semicolon = take();
                }
            }
            list.add(st);
        }
        if (!list.isEmpty()) {
            list.get(list.size() - 1).tailComments.addAll(tailComments);
        } else if (!tailComments.isEmpty()) {
            Statement st = new Statement();
            st.kind = StmtKind.RAW;
            st.rawTokens = new ArrayList<SqlTokenizer.Token>();
            st.tailComments.addAll(tailComments);
            list.add(st);
        }
        return list;
    }

    /**
     * iBatis 태그 사이의 SQL 조각을 파싱한다. 해석할 수 없으면 null (호출 측에서 원문 유지).
     * 조각이 완전한 문장이면 QUERY/INSERT/UPDATE/DELETE, 절로 시작하면 FRAGMENT(절 목록),
     * 그 밖에는 조건식 또는 목록 조각으로 본다.
     */
    public Statement parseFragment() {
        precheck();
        if (hasErrors() || toks.isEmpty()) {
            return null;
        }
        try {
            Statement st;
            SqlTokenizer.Token f = cur();
            if (f.is("CALL") || f.is("BEGIN") || f.is("DECLARE")) {
                return null; // 지원하지 않는 문장: 호출 측에서 원문 그대로 둔다
            }
            if (f.is("SELECT") || f.is("WITH") || f.is("INSERT") || f.is("UPDATE") || f.is("DELETE") || f.is("MERGE")
                    || (f.type == SqlTokenizer.Type.LPAREN && looksLikeQuery(p))) {
                st = parseStatement();
            } else {
                st = new Statement();
                st.kind = StmtKind.FRAGMENT;
                st.block = new SelectBlock();
                if (isClauseStart(p) || f.is("SET")) {
                    parseClauses(st.block, true);
                } else if (f.type == SqlTokenizer.Type.COMMA) {
                    Clause c = new Clause();
                    c.kind = ClauseKind.LIST_FRAGMENT;
                    parseItemList(c.items, true, true);
                    st.block.clauses.add(c);
                    parseClauses(st.block, true);
                } else {
                    Clause c = new Clause();
                    c.kind = ClauseKind.COND_FRAGMENT;
                    c.cond = parseExpr(STOP_CLAUSE);
                    checkFragmentOperators(c.cond);
                    st.block.clauses.add(c);
                    parseClauses(st.block, true);
                }
            }
            if (curType(SqlTokenizer.Type.SEMICOLON)) {
                st.semicolon = take();
            }
            if (p < toks.size()) {
                return null;
            }
            st.tailComments.addAll(tailComments);
            return st;
        } catch (ParseFail e) {
            return null;
        }
    }

    /**
     * 해석 실패 문구를 경고로 보일 때 다듬는다. 'END'·'THEN'·'WITH AS' 처럼 기대한 낱말만 있는 짧은 문구는
     * "이 자리에 END 가 와야 하는데 …" 로 풀어 쓴다. 이미 문장인 문구는 그대로 둔다.
     */
    static String readableFail(String msg) {
        if (msg == null || msg.endsWith(".") || msg.contains(":")) {
            return msg;
        }
        String want = msg.equals("\uAD04\uD638") ? ")" : msg;
        if (want.matches("[A-Z()]+( [A-Z()]+)*")) {
            return "\uC774 \uC790\uB9AC\uC5D0 " + want + " \uAC00 \uC640\uC57C \uD558\uB294\uB370 \uB2E4\uB978 \uB0B1\uB9D0\uC774 \uC788\uC5B4 \uC774 \uBB38\uC7A5\uC740 \uC6D0\uBB38 \uADF8\uB300\uB85C \uB461\uB2C8\uB2E4. \uBC14\uB85C \uC55E \uAD6C\uBB38\uC744 \uD655\uC778\uD558\uC138\uC694.";
        }
        return msg + " \u2014 \uC774 \uBB38\uC7A5\uC740 \uC6D0\uBB38 \uADF8\uB300\uB85C \uB461\uB2C8\uB2E4.";
    }

    private Statement rawStatement(int start, String msg, SqlTokenizer.Token at) {
        boolean already = false;
        for (SqlTokenizer.Issue i : issues) {
            if (!i.warning && i.message.equals(msg)) {
                already = true; // 같은 내용을 이미 오류로 알렸으면 경고를 겹쳐 내지 않는다
            }
        }
        if (!already) {
            warn(at == null ? at(start) : at, readableFail(msg));
        }
        // 다음 ; 까지(또는 끝까지)를 원문으로 둔다.
        p = start;
        Statement st = new Statement();
        st.kind = StmtKind.RAW;
        st.rawTokens = new ArrayList<SqlTokenizer.Token>();
        int depth = 0;
        while (p < toks.size()) {
            SqlTokenizer.Token t = cur();
            if (t.type == SqlTokenizer.Type.LPAREN) {
                depth++;
            } else if (t.type == SqlTokenizer.Type.RPAREN) {
                depth--;
            } else if (t.type == SqlTokenizer.Type.SEMICOLON && depth <= 0) {
                break;
            }
            st.rawTokens.add(take());
        }
        return st;
    }

    private Statement parseStatement() {
        SqlTokenizer.Token f = cur();
        Statement st = new Statement();
        if (f.is("SELECT") || f.is("WITH") || f.type == SqlTokenizer.Type.LPAREN) {
            st.kind = StmtKind.QUERY;
            st.query = parseQuery();
            return st;
        }
        if (f.is("INSERT")) {
            return parseInsert(st);
        }
        if (f.is("UPDATE")) {
            return parseUpdate(st);
        }
        if (f.is("DELETE")) {
            return parseDelete(st);
        }
        if (f.is("MERGE")) {
            return parseMerge(st);
        }
        throw new ParseFail("\uC9C0\uC6D0\uD558\uC9C0 \uC54A\uB294 \uBB38\uC7A5 \uC720\uD615\uC774\uB77C \uC6D0\uBB38 \uADF8\uB300\uB85C \uB461\uB2C8\uB2E4: " + f.display(), f);
    }

    // =====================================================================
    // INSERT / UPDATE / DELETE
    // =====================================================================

    private Statement parseInsert(Statement st) {
        st.kind = StmtKind.INSERT;
        st.verbTok = take();
        if (curType(SqlTokenizer.Type.HINT)) {
            st.hint = take();
        }
        if ((curIs("ALL") || curIs("FIRST")) && (isWord(p + 1, "INTO") || isWord(p + 1, "WHEN"))) {
            return parseMultiInsert(st);
        }
        if (!curIs("INTO")) {
            throw new ParseFail("INSERT ALL/FIRST \uB4F1\uC740 \uC9C0\uC6D0\uD558\uC9C0 \uC54A\uC544 \uC6D0\uBB38 \uADF8\uB300\uB85C \uB461\uB2C8\uB2E4.", cur());
        }
        st.targetWords.add(take());
        st.target = new Expr();
        while (cur() != null && !curType(SqlTokenizer.Type.LPAREN) && !curIs("VALUES") && !curIs("SELECT")
                && !curIs("WITH") && !curType(SqlTokenizer.Type.SEMICOLON)) {
            st.target.parts.add(new TokNode(take()));
        }
        if (st.target.isEmpty()) {
            error(cur(), "INSERT INTO \uB4A4\uC5D0 \uD14C\uC774\uBE14 \uC774\uB984\uC774 \uC5C6\uC2B5\uB2C8\uB2E4.");
            throw new ParseFail("INSERT \uB300\uC0C1 \uC5C6\uC74C", cur());
        }
        if (curType(SqlTokenizer.Type.LPAREN) && !looksLikeQuery(p)) {
            st.insertColumns = parseGroup();
        }
        if (curIs("VALUES")) {
            st.valuesTok = take();
            if (!curType(SqlTokenizer.Type.LPAREN)) {
                error(cur(), "VALUES \uB4A4\uC5D0 \uAD04\uD638 '('\uAC00 \uD544\uC694\uD569\uB2C8\uB2E4.");
                throw new ParseFail("VALUES \uAD04\uD638 \uC5C6\uC74C", cur());
            }
            st.values = parseGroup();
            if (st.insertColumns != null && st.values.query == null
                    && st.insertColumns.args.size() != st.values.args.size()) {
                error(st.values.open, "INSERT \uCEEC\uB7FC \uC218(" + st.insertColumns.args.size() + ")\uC640 VALUES \uAC12 \uC218("
                        + st.values.args.size() + ")\uAC00 \uB2E4\uB985\uB2C8\uB2E4.");
            }
        } else if (curIs("SELECT") || curIs("WITH") || curType(SqlTokenizer.Type.LPAREN)) {
            st.query = parseQuery();
        } else if (!fragmentMode) {
            error(cur(), "INSERT \uBB38\uC5D0 VALUES \uB610\uB294 SELECT \uAC00 \uC5C6\uC2B5\uB2C8\uB2E4.");
            throw new ParseFail("INSERT \uD615\uC2DD \uC624\uB958", cur());
        }
        if (curIs("RETURNING") || curIs("LOG")) {
            st.block = new SelectBlock();
            parseClauses(st.block, true);
        }
        return st;
    }

    private Statement parseMultiInsert(Statement st) {
        st.multiTok = take();
        while (curIs("WHEN") || curIs("ELSE") || curIs("INTO")) {
            MultiInto m = new MultiInto();
            if (curIs("WHEN")) {
                m.whenTok = take();
                m.cond = parseExpr(STOP_CASE | STOP_CLAUSE);
                if (!curIs("THEN")) {
                    mergeFail("INSERT " + st.multiTok.display() + " \uC758 WHEN \uB4A4\uC5D0 THEN \uC774 \uD544\uC694\uD569\uB2C8\uB2E4.");
                }
                m.thenTok = take();
            } else if (curIs("ELSE")) {
                m.elseTok = take();
            }
            if (!curIs("INTO")) {
                mergeFail("INSERT " + st.multiTok.display() + " \uC5D0\uC11C INTO \uAC00 \uD544\uC694\uD569\uB2C8\uB2E4.");
            }
            m.intoTok = take();
            m.target = new Expr();
            while (cur() != null && !curType(SqlTokenizer.Type.LPAREN) && !curIs("VALUES") && !curIs("INTO")
                    && !curIs("WHEN") && !curIs("ELSE") && !curIs("SELECT") && !curIs("WITH")
                    && !curType(SqlTokenizer.Type.SEMICOLON)) {
                m.target.parts.add(new TokNode(take()));
            }
            if (m.target.isEmpty()) {
                mergeFail("INTO \uB4A4\uC5D0 \uD14C\uC774\uBE14 \uC774\uB984\uC774 \uC5C6\uC2B5\uB2C8\uB2E4.");
            }
            if (curType(SqlTokenizer.Type.LPAREN) && !looksLikeQuery(p)) {
                m.columns = parseGroup();
            }
            if (curIs("VALUES")) {
                m.valuesTok = take();
                if (!curType(SqlTokenizer.Type.LPAREN)) {
                    mergeFail("VALUES \uB4A4\uC5D0 \uAD04\uD638 '('\uAC00 \uD544\uC694\uD569\uB2C8\uB2E4.");
                }
                m.values = parseGroup();
            }
            st.multi.add(m);
        }
        if (st.multi.isEmpty() || !(curIs("SELECT") || curIs("WITH") || curType(SqlTokenizer.Type.LPAREN))) {
            mergeFail("INSERT " + st.multiTok.display() + " \uB4A4\uC5D0 INTO ... \uC640 SELECT \uAC00 \uD544\uC694\uD569\uB2C8\uB2E4.");
        }
        st.query = parseQuery();
        return st;
    }

    private Statement parseUpdate(Statement st) {
        st.kind = StmtKind.UPDATE;
        st.verbTok = take();
        if (curType(SqlTokenizer.Type.HINT)) {
            st.hint = take();
        }
        st.target = parseExpr(STOP_CLAUSE | STOP_SET);
        st.block = new SelectBlock();
        if (!curIs("SET")) {
            if (fragmentMode && cur() == null) {
                return st; // iBatis: SET 이 <dynamic prepend="SET"> 으로 뒤에 붙는 경우
            }
            if (!fragmentMode) {
                error(cur(), "UPDATE \uBB38\uC5D0 SET \uC774 \uC5C6\uC2B5\uB2C8\uB2E4.");
            }
            throw new ParseFail("UPDATE \uD615\uC2DD \uC624\uB958", cur());
        }
        parseClauses(st.block, true);
        return st;
    }

    private Statement parseMerge(Statement st) {
        st.kind = StmtKind.MERGE;
        st.verbTok = take();
        if (curType(SqlTokenizer.Type.HINT)) {
            st.hint = take();
        }
        if (curIs("INTO")) {
            st.targetWords.add(take());
        }
        st.target = parseExpr(STOP_CLAUSE | STOP_JOIN);
        if (st.target.isEmpty() || !curIs("USING")) {
            mergeFail("MERGE INTO \uB300\uC0C1 \uB4A4\uC5D0 USING \uC774 \uD544\uC694\uD569\uB2C8\uB2E4.");
        }
        st.usingTok = take();
        st.source = parseExpr(STOP_CLAUSE | STOP_JOIN);
        if (st.source.isEmpty() || !curIs("ON")) {
            mergeFail("MERGE \uC758 USING \uB4A4\uC5D0 ON (\uC870\uAC74) \uC774 \uD544\uC694\uD569\uB2C8\uB2E4.");
        }
        st.onTok = take();
        if (!curType(SqlTokenizer.Type.LPAREN)) {
            mergeFail("MERGE \uC758 ON \uC870\uAC74\uC740 \uAD04\uD638\uB85C \uAC10\uC2F8\uC57C \uD569\uB2C8\uB2E4.");
        }
        st.onCond = parseGroup();
        Set<String> save = extraStops;
        extraStops = MERGE_STOPS;
        try {
            while (curIs("WHEN")) {
                MergeWhen w = new MergeWhen();
                w.head.add(take());
                if (curIs("NOT")) {
                    w.head.add(take());
                }
                if (!curIs("MATCHED")) {
                    mergeFail("WHEN \uB4A4\uC5D0 MATCHED \uB610\uB294 NOT MATCHED \uAC00 \uD544\uC694\uD569\uB2C8\uB2E4.");
                }
                w.head.add(take());
                if (!curIs("THEN")) {
                    mergeFail("WHEN MATCHED \uB4A4\uC5D0 THEN \uC774 \uD544\uC694\uD569\uB2C8\uB2E4.");
                }
                w.head.add(take());
                if (curIs("UPDATE")) {
                    w.actionTok = take();
                    w.block = new SelectBlock();
                    if (!curIs("SET")) {
                        mergeFail("MERGE \uC758 UPDATE \uB4A4\uC5D0 SET \uC774 \uD544\uC694\uD569\uB2C8\uB2E4.");
                    }
                    parseClauses(w.block, true);
                    if (curIs("DELETE") && isWord(p + 1, "WHERE")) {
                        w.deleteTok = take();
                        w.deleteBlock = new SelectBlock();
                        parseClauses(w.deleteBlock, true);
                    }
                } else if (curIs("INSERT")) {
                    w.actionTok = take();
                    if (curType(SqlTokenizer.Type.LPAREN)) {
                        w.insertColumns = parseGroup();
                    }
                    if (!curIs("VALUES")) {
                        mergeFail("MERGE \uC758 INSERT \uB4A4\uC5D0 VALUES \uAC00 \uD544\uC694\uD569\uB2C8\uB2E4.");
                    }
                    w.valuesTok = take();
                    if (!curType(SqlTokenizer.Type.LPAREN)) {
                        mergeFail("VALUES \uB4A4\uC5D0 \uAD04\uD638\uAC00 \uD544\uC694\uD569\uB2C8\uB2E4.");
                    }
                    w.values = parseGroup();
                    w.block = new SelectBlock();
                    parseClauses(w.block, true);
                } else {
                    mergeFail("WHEN ... THEN \uB4A4\uC5D0 UPDATE \uB610\uB294 INSERT \uAC00 \uD544\uC694\uD569\uB2C8\uB2E4.");
                }
                st.merges.add(w);
            }
        } finally {
            extraStops = save;
        }
        if (st.merges.isEmpty()) {
            mergeFail("MERGE \uC5D0 WHEN MATCHED / WHEN NOT MATCHED \uC808\uC774 \uC5C6\uC2B5\uB2C8\uB2E4.");
        }
        return st;
    }

    /** MERGE 해석 실패: 일반 SQL 이면 오류로 알리고, iBatis 조각이면 조용히 원문으로 둔다 */
    private void mergeFail(String msg) {
        if (!fragmentMode) {
            error(cur(), msg);
        }
        throw new ParseFail(msg, cur());
    }

    private static final Set<String> MERGE_STOPS = new HashSet<String>(Arrays.asList("WHEN", "DELETE"));
    /** 식 파싱을 멈출 추가 키워드 (MERGE 의 WHEN/DELETE 등). 괄호 안에서는 적용하지 않는다 */
    private Set<String> extraStops;

    private Statement parseDelete(Statement st) {
        st.kind = StmtKind.DELETE;
        st.verbTok = take();
        if (curType(SqlTokenizer.Type.HINT)) {
            st.hint = take();
        }
        if (curIs("FROM")) {
            st.targetWords.add(take());
        }
        st.target = parseExpr(STOP_CLAUSE);
        st.block = new SelectBlock();
        parseClauses(st.block, true);
        return st;
    }

    // =====================================================================
    // 쿼리 / SELECT 블록
    // =====================================================================

    private QueryNode parseQuery() {
        QueryNode q = new QueryNode();
        if (curIs("WITH")) {
            q.with = parseWith();
        }
        q.branches.add(parseBranch());
        while (curIs("UNION") || curIs("MINUS") || curIs("INTERSECT") || curIs("EXCEPT")) {
            List<SqlTokenizer.Token> op = new ArrayList<SqlTokenizer.Token>();
            op.add(take());
            if (curIs("ALL") || curIs("DISTINCT")) {
                op.add(take());
            }
            q.setOps.add(op);
            q.branches.add(parseBranch());
        }
        checkSetOpColumns(q);
        return q;
    }

    /**
     * UNION/MINUS/INTERSECT 위·아래 블록의 SELECT 항목 수가 다르면 오류 (Oracle ORA-01789).
     * * 나 X.* 가 있는 블록은 항목 수를 알 수 없어 비교하지 않는다.
     */
    private void checkSetOpColumns(QueryNode q) {
        int first = -1;
        for (int i = 0; i < q.branches.size(); i++) {
            int n = branchColumns(q.branches.get(i));
            if (n < 0) {
                continue;
            }
            if (first < 0) {
                first = n;
                continue;
            }
            if (n != first) {
                SqlTokenizer.Token op = q.setOps.get(i - 1).get(0);
                StringBuilder name = new StringBuilder();
                for (SqlTokenizer.Token t : q.setOps.get(i - 1)) {
                    name.append(name.length() > 0 ? " " : "").append(t.display());
                }
                // 아래 블록의 SELECT 위치 (GUI 가 이 위치도 칠하고, 로그에서 더블클릭해 갈 수 있게)
                SqlTokenizer.Token sel = nextSelectAfter(q.setOps.get(i - 1).get(q.setOps.get(i - 1).size() - 1));
                String where = sel == null ? "" : " " + "\uC544\uB798 \uBE14\uB85D SELECT (Line " + sel.line + ", Column " + sel.col + ")"
                        + "\uC758";
                error(op, name + " \uC704\u00B7\uC544\uB798 \uBE14\uB85D\uC758 SELECT \uD56D\uBAA9 \uC218\uAC00 \uB2E4\uB985\uB2C8\uB2E4("
                        + first + "\uAC1C / " + n + "\uAC1C)." + (where.isEmpty() ? " \uAC01 \uBE14\uB85D\uC758" : where)
                        + " \uCEEC\uB7FC \uC218\uB97C \uB9DE\uCD94\uC138\uC694.");
                return;
            }
        }
    }

    /** 집합 연산자 토큰 뒤에 처음 나오는 SELECT (여는 괄호는 건너뜀). 없으면 null */
    private SqlTokenizer.Token nextSelectAfter(SqlTokenizer.Token op) {
        int i = toks.indexOf(op);
        if (i < 0) {
            return null;
        }
        for (int k = i + 1; k < toks.size() && k <= i + 4; k++) {
            SqlTokenizer.Token t = toks.get(k);
            if (t.is("SELECT")) {
                return t;
            }
            if (t.type != SqlTokenizer.Type.LPAREN) {
                return null;
            }
        }
        return null;
    }

    /** 집합 연산 갈래 하나의 결과 컬럼 수. 알 수 없으면 -1 */
    private static int branchColumns(Object b) {
        if (b instanceof GroupNode) {
            QueryNode in = ((GroupNode) b).query;
            return in == null || in.branches.isEmpty() ? -1 : branchColumns(in.branches.get(0));
        }
        if (!(b instanceof SelectBlock)) {
            return -1;
        }
        SelectBlock blk = (SelectBlock) b;
        if (blk.items.isEmpty()) {
            return -1;
        }
        for (Item it : blk.items) {
            if (it.expr == null) {
                return -1;
            }
            List<Node> ps = it.expr.parts;
            Node last = ps.isEmpty() ? null : ps.get(ps.size() - 1);
            if (last instanceof TokNode && ((TokNode) last).tok.text.equals("*")
                    && (ps.size() == 1 || (ps.size() >= 2 && ps.get(ps.size() - 2) instanceof TokNode
                    && ((TokNode) ps.get(ps.size() - 2)).tok.text.equals(".")))) {
                return -1;
            }
        }
        return blk.items.size();
    }

    private Object parseBranch() {
        if (curIs("SELECT")) {
            return parseSelectBlock();
        }
        if (curType(SqlTokenizer.Type.LPAREN)) {
            GroupNode g = parseGroup();
            if (g.query == null) {
                error(g.open, "SELECT \uAC00 \uC640\uC57C \uD560 \uC790\uB9AC\uC5D0 \uAD04\uD638 \uC2DD\uC774 \uC788\uC2B5\uB2C8\uB2E4.");
            }
            return g;
        }
        SqlTokenizer.Token t = cur();
        error(t, t == null ? "SELECT \uBB38\uC774 \uB05D\uB098\uC9C0 \uC54A\uC558\uC2B5\uB2C8\uB2E4." : "SELECT \uAC00 \uC640\uC57C \uD560 \uC790\uB9AC\uC5D0 '" + t.display() + "'\uAC00 \uC788\uC2B5\uB2C8\uB2E4.");
        throw new ParseFail("SELECT \uAE30\uB300", t);
    }

    private WithClause parseWith() {
        WithClause w = new WithClause();
        w.withTok = take();
        if ((curIs("FUNCTION") || curIs("PROCEDURE")) && at(p + 1) != null && at(p + 1).type == SqlTokenizer.Type.WORD
                && !isWord(p + 1, "AS")) {
            // Oracle 12c WITH 절 안 PL/SQL 함수 선언: 지원하지 않으므로 오류 없이 원문 그대로 둔다
            throw new ParseFail("WITH FUNCTION \uC120\uC5B8\uC740 \uC9C0\uC6D0\uD558\uC9C0 \uC54A\uC544 \uC6D0\uBB38 \uADF8\uB300\uB85C \uB461\uB2C8\uB2E4.", cur());
        }
        do {
            Cte c = new Cte();
            if (curType(SqlTokenizer.Type.COMMA)) {
                c.comma = take();
            }
            if (!(curType(SqlTokenizer.Type.WORD) || curType(SqlTokenizer.Type.QUOTED_IDENT))) {
                error(cur(), "WITH \uC808\uC5D0 \uBE14\uB85D \uC774\uB984\uC774 \uD544\uC694\uD569\uB2C8\uB2E4.");
                throw new ParseFail("WITH \uC774\uB984", cur());
            }
            c.name = take();
            if (curType(SqlTokenizer.Type.LPAREN)) {
                c.columns = parseGroup();
            }
            if (!curIs("AS")) {
                error(cur(), "WITH \uBE14\uB85D '" + c.name.display() + "' \uB4A4\uC5D0 AS \uAC00 \uD544\uC694\uD569\uB2C8\uB2E4.");
                throw new ParseFail("WITH AS", cur());
            }
            c.asTok = take();
            if (!curType(SqlTokenizer.Type.LPAREN)) {
                error(cur(), "WITH \uBE14\uB85D AS \uB4A4\uC5D0 \uAD04\uD638 '('\uAC00 \uD544\uC694\uD569\uB2C8\uB2E4.");
                throw new ParseFail("WITH (", cur());
            }
            c.body = parseGroup();
            if (c.body.query == null) {
                error(c.body.open, "WITH \uBE14\uB85D '" + c.name.display() + "' \uC548\uC5D0 SELECT \uAC00 \uC5C6\uC2B5\uB2C8\uB2E4.");
            }
            if (curIs("SEARCH") || curIs("CYCLE")) {
                c.tail = parseCteTail();
            }
            w.ctes.add(c);
        } while (curType(SqlTokenizer.Type.COMMA));
        if (!curIs("SELECT") && !curType(SqlTokenizer.Type.LPAREN)) {
            error(cur(), "WITH \uC808 \uB4A4\uC5D0 SELECT \uAC00 \uD544\uC694\uD569\uB2C8\uB2E4.");
            throw new ParseFail("WITH \uB4A4 SELECT", cur());
        }
        return w;
    }

    /** SEARCH/CYCLE 절: 다음 WITH 블록(', 이름 [(...)] AS (') 이나 본문 SELECT 앞까지 모은다 */
    private Expr parseCteTail() {
        Expr e = new Expr();
        while (cur() != null && !curIs("SELECT") && !curIs("WITH") && cur().type != SqlTokenizer.Type.RPAREN
                && cur().type != SqlTokenizer.Type.SEMICOLON) {
            if (curType(SqlTokenizer.Type.COMMA) && at(p + 1) != null
                    && (at(p + 1).type == SqlTokenizer.Type.WORD || at(p + 1).type == SqlTokenizer.Type.QUOTED_IDENT)
                    && (isWord(p + 2, "AS") || (at(p + 2) != null && at(p + 2).type == SqlTokenizer.Type.LPAREN))) {
                break;
            }
            if (curType(SqlTokenizer.Type.LPAREN)) {
                if (looksLikeQuery(p + 1)) {
                    break;
                }
                e.parts.add(parseGroup());
            } else {
                e.parts.add(new TokNode(take()));
            }
        }
        return e;
    }

    private SelectBlock parseSelectBlock() {
        SelectBlock b = new SelectBlock();
        b.selectTok = take();
        if (curType(SqlTokenizer.Type.HINT)) {
            b.hint = take();
        }
        while (curIs("DISTINCT") || curIs("UNIQUE") || (curIs("ALL") && !isWord(p + 1, "FROM"))) {
            b.quantifier.add(take());
        }
        if (isClauseStart(p) || cur() == null || curType(SqlTokenizer.Type.RPAREN)) {
            // iBatis 조각 'SELECT <include .../>' 처럼 목록이 태그로 이어지는 경우는 오류가 아니다
            if (!(fragmentMode && cur() == null)) {
                error(cur() == null ? b.selectTok : cur(), "SELECT \uBAA9\uB85D\uC774 \uBE44\uC5B4 \uC788\uC2B5\uB2C8\uB2E4.");
            }
        } else {
            parseItemList(b.items, true, false);
        }
        parseClauses(b, false);
        if (!fragmentMode && b.get(ClauseKind.FROM) == null) {
            error(b.selectTok, "FROM \uC808\uC774 \uC5C6\uC2B5\uB2C8\uB2E4. (Oracle \uC740 SELECT \uC5D0 FROM \uC774 \uD544\uC694\uD569\uB2C8\uB2E4. \uC0C1\uC218 \uC870\uD68C\uB294 FROM DUAL)");
        }
        return b;
    }

    /** 절 순서 등급 (작을수록 앞). GROUP BY/HAVING, START WITH/CONNECT BY 는 서로 순서를 바꿀 수 있다. */
    private static int rank(ClauseKind k) {
        switch (k) {
            case INTO: return 1;
            case SET: return 1;
            case FROM: return 2;
            case WHERE: return 3;
            case START_WITH:
            case CONNECT_BY: return 4;
            case GROUP_BY:
            case HAVING: return 5;
            case ORDER_BY: return 7;
            default: return 8;
        }
    }

    private static String kindName(ClauseKind k) {
        switch (k) {
            case START_WITH: return "START WITH";
            case CONNECT_BY: return "CONNECT BY";
            case GROUP_BY: return "GROUP BY";
            case ORDER_BY: return "ORDER BY";
            default: return k.name();
        }
    }

    /** SELECT 목록 뒤(또는 조각의 처음)부터 절을 차례로 읽는다. */
    private void parseClauses(SelectBlock b, boolean lenientOrder) {
        Clause last = null;
        while (cur() != null) {
            Clause c = new Clause();
            if (curIs("FROM")) {
                c.kind = ClauseKind.FROM;
                c.keywords.add(take());
                parseFrom(c);
            } else if (curIs("WHERE")) {
                c.kind = ClauseKind.WHERE;
                c.keywords.add(take());
                c.cond = parseCondition(STOP_CLAUSE, c.keywords.get(0));
            } else if (curIs("START") && isWord(p + 1, "WITH")) {
                c.kind = ClauseKind.START_WITH;
                c.keywords.add(take());
                c.keywords.add(take());
                c.cond = parseCondition(STOP_CLAUSE, c.keywords.get(0));
            } else if (curIs("CONNECT") && isWord(p + 1, "BY")) {
                c.kind = ClauseKind.CONNECT_BY;
                c.keywords.add(take());
                c.keywords.add(take());
                if (curIs("NOCYCLE")) {
                    c.keywords.add(take());
                }
                c.cond = parseCondition(STOP_CLAUSE, c.keywords.get(0));
            } else if (curIs("GROUP") && isWord(p + 1, "BY")) {
                c.kind = ClauseKind.GROUP_BY;
                c.keywords.add(take());
                c.keywords.add(take());
                parseItemList(c.items, false, false);
            } else if (curIs("HAVING")) {
                c.kind = ClauseKind.HAVING;
                c.keywords.add(take());
                c.cond = parseCondition(STOP_CLAUSE, c.keywords.get(0));
            } else if (curIs("ORDER") && (isWord(p + 1, "BY") || (isWord(p + 1, "SIBLINGS") && isWord(p + 2, "BY")))) {
                c.kind = ClauseKind.ORDER_BY;
                c.keywords.add(take());
                if (curIs("SIBLINGS")) {
                    c.keywords.add(take());
                }
                c.keywords.add(take());
                parseItemList(c.items, false, false);
            } else if (curIs("INTO")) {
                c.kind = ClauseKind.INTO;
                c.keywords.add(take());
                parseItemList(c.items, false, false);
            } else if (curIs("SET") && b.selectTok == null) {
                c.kind = ClauseKind.SET;
                c.keywords.add(take());
                parseItemList(c.items, false, false);
            } else if ((curIs("FOR") && isWord(p + 1, "UPDATE")) || (curIs("FETCH") && (isWord(p + 1, "FIRST")
                    || isWord(p + 1, "NEXT"))) || isOffsetClause(p) || curIs("RETURNING") || curIs("MODEL")
                    || (curIs("LOG") && isWord(p + 1, "ERRORS"))) {
                c.kind = ClauseKind.OTHER;
                c.keywords.add(take());
                if (curIs("UPDATE") || curIs("ERRORS")) {
                    c.keywords.add(take());
                }
                c.cond = parseExpr(STOP_CLAUSE);
            } else {
                break;
            }
            // 절 순서 검사
            if (!lenientOrder || b.selectTok != null) {
                for (Clause prev : b.clauses) {
                    if (prev.kind == c.kind && c.kind != ClauseKind.OTHER) {
                        error(c.keywords.get(0), "\uD0A4\uC6CC\uB4DC \uC21C\uC11C \uC624\uB958: " + kindName(c.kind) + " \uC808\uC774 \uB450 \uBC88 \uB098\uC654\uC2B5\uB2C8\uB2E4.");
                    }
                }
                if (last != null && rank(c.kind) < rank(last.kind)) {
                    error(c.keywords.get(0), "\uD0A4\uC6CC\uB4DC \uC21C\uC11C \uC624\uB958: " + kindName(c.kind) + " \uC808\uC740 " + kindName(last.kind)
                            + " \uC808\uBCF4\uB2E4 \uC55E\uC5D0 \uC640\uC57C \uD569\uB2C8\uB2E4.");
                }
            }
            b.clauses.add(c);
            last = c;
        }
    }

    private boolean isOffsetClause(int i) {
        return isWord(i, "OFFSET") && (isWord(i + 2, "ROW") || isWord(i + 2, "ROWS"));
    }

    /** 쉼표로 나뉜 항목 목록. select=true 이면 별칭을 분리한다. */
    private void parseItemList(List<Item> items, boolean select, boolean leadingCommaAllowed) {
        SqlTokenizer.Token comma = null;
        if (leadingCommaAllowed && curType(SqlTokenizer.Type.COMMA)) {
            comma = take();
        }
        while (true) {
            Item it = new Item();
            it.comma = comma;
            it.expr = parseExpr(STOP_COMMA | STOP_CLAUSE);
            if (it.expr.isEmpty()) {
                SqlTokenizer.Token t = cur();
                if (fragmentMode && t == null && comma != null) {
                    // iBatis 조각 끝의 쉼표 ('SELECT A, <isNotEmpty>B</isNotEmpty>'): 다음 항목은 태그 안에 있다
                    items.add(it);
                    break;
                }
                error(t == null ? lastTok() : t, "\uD56D\uBAA9\uC774 \uBE44\uC5B4 \uC788\uC2B5\uB2C8\uB2E4.");
                if (t == null || !curType(SqlTokenizer.Type.COMMA)) {
                    throw new ParseFail("\uBE48 \uD56D\uBAA9", t);
                }
            }
            if (select) {
                splitAlias(it);
            }
            checkAdjacentOperands(it.expr, select ? "SELECT \uBAA9\uB85D" : "\uBAA9\uB85D");
            items.add(it);
            if (curType(SqlTokenizer.Type.COMMA)) {
                comma = take();
            } else {
                break;
            }
        }
    }

    /** 마지막 단어가 별칭이면 떼어낸다. (AS 별칭 / 공백 별칭) */
    private void splitAlias(Item it) {
        List<Node> ps = it.expr.parts;
        int n = ps.size();
        if (n < 2) {
            return;
        }
        Node last = ps.get(n - 1);
        if (!(last instanceof TokNode)) {
            return;
        }
        SqlTokenizer.Token t = ((TokNode) last).tok;
        if (!isAliasCandidate(t)) {
            return;
        }
        Node prev = ps.get(n - 2);
        if (prev instanceof TokNode) {
            SqlTokenizer.Token pt = ((TokNode) prev).tok;
            if (pt.is("AS")) {
                it.asTok = pt;
                it.alias = t;
                ps.remove(n - 1);
                ps.remove(n - 2);
                return;
            }
            if (!endsOperand(pt)) {
                return;
            }
            // DATE '2020-01-01' 처럼 키워드 + 리터럴은 별칭이 아니다 → 이미 endsOperand 로 판단
        }
        it.alias = t;
        ps.remove(n - 1);
    }

    private static boolean isAliasCandidate(SqlTokenizer.Token t) {
        return (t.type == SqlTokenizer.Type.WORD && !KEYWORDS.contains(t.upper()))
                || t.type == SqlTokenizer.Type.QUOTED_IDENT;
    }

    /** 이 토큰으로 피연산자가 끝날 수 있는지 (뒤에 별칭이 올 수 있는지) */
    private static boolean endsOperand(SqlTokenizer.Token t) {
        switch (t.type) {
            case WORD:
                return !KEYWORDS.contains(t.upper()) || t.is("END") || t.is("NULL");
            case QUOTED_IDENT: case STRING: case NUMBER: case BIND: case OUTER_JOIN:
                return true;
            case OPERATOR:
                return t.text.equals("*");
            default:
                return false;
        }
    }

    /**
     * 쉼표 누락 감지: 연산자 없이 피연산자 두 개가 나란히 있으면 오류.
     * 예) SELECT A.X B.Y FROM ... / SELECT A B C FROM ...
     */
    /**
     * 괄호 안 인자에서 문자열/숫자 리터럴 앞에 연산자 없이 값이 붙어 있으면 쉼표 누락
     * (예: DECODE(X, 'Y', '사용' '미사용'), NVL(A.SAL 0), DECODE(A.TP '1', ...), NVL(SUBSTR(X, 1, 2) 'Z')).
     * 앞 값: 리터럴, 예약어가 아닌 단어(컬럼), 따옴표 이름, 바인드(#x#, :x), 닫는 괄호. $치환$ 은 보지 않는다.
     * 단어끼리 붙은 경우(NVL(A.SAL A.COMM))는 CAST(X AS NUMBER) 등 정상 문법과 구별이 어려워 보지 않는다.
     */
    private void checkAdjacentLiterals(Expr e) {
        SqlTokenizer.Token prev = null;
        boolean prevGroup = false;
        for (Node n : e.parts) {
            SqlTokenizer.Token t = n instanceof TokNode ? ((TokNode) n).tok : null;
            boolean lit = t != null && (t.type == SqlTokenizer.Type.STRING || t.type == SqlTokenizer.Type.NUMBER);
            if (lit && (prevGroup || (prev != null && isValueBeforeLiteral(prev)))) {
                error(t, "\uC27C\uD45C \uB204\uB77D \uC758\uC2EC: \uAD04\uD638 \uC548 \uC778\uC790\uC5D0\uC11C '" + t.display()
                        + "' \uC55E\uC5D0 \uC27C\uD45C(,)\uAC00 \uD544\uC694\uD574 \uBCF4\uC785\uB2C8\uB2E4.");
                return;
            }
            prev = t;
            prevGroup = n instanceof GroupNode;
        }
    }

    /** 리터럴 바로 앞에 와도 문법에 맞는 Oracle 단어(예약어 목록 밖): TRIM(LEADING '0' FROM X), JSON_TABLE 의 PATH '$.a', LISTAGG 의 TRUNCATE '...', TO_NUMBER(X DEFAULT 0 ON CONVERSION ERROR) */
    private static final Set<String> LITERAL_LEAD_WORDS = new HashSet<String>(Arrays.asList(
            "LEADING", "TRAILING", "BOTH", "PATH", "TRUNCATE", "DEFAULT"));

    /** 이 토큰 바로 뒤에 리터럴이 오면 쉼표 누락으로 볼 만한 값인지 (DATE·TIMESTAMP·INTERVAL 은 예약어라 제외됨) */
    private static boolean isValueBeforeLiteral(SqlTokenizer.Token t) {
        switch (t.type) {
            case STRING:
            case NUMBER:
            case QUOTED_IDENT:
                return true;
            case BIND:
                return !isTextSubst(t);
            case WORD:
                return !KEYWORDS.contains(t.upper()) && !LITERAL_LEAD_WORDS.contains(t.upper());
            default:
                return false;
        }
    }

    private static boolean isTextSubst(SqlTokenizer.Token t) {
        return t != null && t.type == SqlTokenizer.Type.BIND && t.text.startsWith("$");
    }

    private void checkAdjacentOperands(Expr e, String where) {
        List<Node> ps = e.parts;
        boolean prevOperand = false;
        SqlTokenizer.Token prevTok = null;
        for (int i = 0; i < ps.size(); i++) {
            Node n = ps.get(i);
            boolean operand;
            boolean continuesPrev = false;
            if (n instanceof TokNode) {
                SqlTokenizer.Token t = ((TokNode) n).tok;
                if (t.type == SqlTokenizer.Type.DOT || t.type == SqlTokenizer.Type.OUTER_JOIN
                        || t.isSym("@") || (prevTok != null && (prevTok.type == SqlTokenizer.Type.DOT || prevTok.isSym("@")))
                        || (t.is("SETS") && prevTok != null && prevTok.is("GROUPING"))) {
                    continuesPrev = true;
                    operand = true;
                } else if (t.type == SqlTokenizer.Type.WORD) {
                    operand = !KEYWORDS.contains(t.upper()) || t.is("NULL");
                } else {
                    operand = t.type == SqlTokenizer.Type.STRING || t.type == SqlTokenizer.Type.NUMBER
                            || t.type == SqlTokenizer.Type.BIND || t.type == SqlTokenizer.Type.QUOTED_IDENT;
                    if (t.type == SqlTokenizer.Type.STRING && prevTok != null && (prevTok.is("DATE")
                            || prevTok.is("TIMESTAMP") || prevTok.is("INTERVAL"))) {
                        continuesPrev = true;
                    }
                }
                // iBatis $치환$ 은 ASC/DESC·연산자 등 무엇으로든 바뀔 수 있으므로 앞뒤 피연산자 검사를 하지 않는다
                if (isTextSubst(t) || isTextSubst(prevTok)) {
                    continuesPrev = true;
                }
                if (operand && prevOperand && !continuesPrev) {
                    error(t, "\uC27C\uD45C \uB204\uB77D \uC758\uC2EC: " + where + "\uC5D0\uC11C '" + t.display() + "' \uC55E\uC5D0 \uC27C\uD45C(,)\uAC00 \uD544\uC694\uD574 \uBCF4\uC785\uB2C8\uB2E4.");
                    return;
                }
                prevOperand = operand;
                prevTok = t;
            } else {
                // 괄호 그룹은 함수 호출이면 앞 단어에 이어지고, CASE 는 독립 피연산자
                if (n instanceof CaseNode && prevOperand) {
                    error(n.first(), "\uC27C\uD45C \uB204\uB77D \uC758\uC2EC: " + where + "\uC5D0\uC11C 'CASE' \uC55E\uC5D0 \uC27C\uD45C(,)\uAC00 \uD544\uC694\uD574 \uBCF4\uC785\uB2C8\uB2E4.");
                    return;
                }
                if (n instanceof GroupNode && prevOperand && prevTok != null
                        && (prevTok.type == SqlTokenizer.Type.STRING || prevTok.type == SqlTokenizer.Type.NUMBER)) {
                    error(n.first(), "\uC27C\uD45C \uB204\uB77D \uC758\uC2EC: " + where + "\uC5D0\uC11C '(' \uC55E\uC5D0 \uC27C\uD45C(,)\uAC00 \uD544\uC694\uD574 \uBCF4\uC785\uB2C8\uB2E4.");
                    return;
                }
                prevOperand = true;
                prevTok = ((n instanceof GroupNode) ? ((GroupNode) n).close : ((CaseNode) n).endTok);
                if (prevTok == null) {
                    prevTok = n.first();
                }
            }
        }
    }

    // =====================================================================
    // FROM
    // =====================================================================

    private void parseFrom(Clause c) {
        SqlTokenizer.Token comma = null;
        boolean first = true;
        while (true) {
            FromItem fi = new FromItem();
            fi.comma = comma;
            if (!first && comma == null) {
                // 조인 키워드 읽기
                while (cur() != null && cur().type == SqlTokenizer.Type.WORD && JOIN_WORDS.contains(cur().upper())
                        && !curIs("JOIN")) {
                    fi.joinWords.add(take());
                }
                if (curIs("JOIN") || curIs("APPLY")) {
                    fi.joinWords.add(take());
                } else {
                    error(cur(), "JOIN \uD0A4\uC6CC\uB4DC\uAC00 \uD544\uC694\uD569\uB2C8\uB2E4.");
                    throw new ParseFail("JOIN \uAE30\uB300", cur());
                }
            }
            if (cur() == null || isClauseStart(p) || curType(SqlTokenizer.Type.RPAREN)) {
                error(cur() == null ? lastTok() : cur(), "FROM/JOIN \uB4A4\uC5D0 \uD14C\uC774\uBE14\uC774 \uC5C6\uC2B5\uB2C8\uB2E4.");
                throw new ParseFail("\uD14C\uC774\uBE14 \uC5C6\uC74C", cur());
            }
            fi.body = parseExpr(STOP_COMMA | STOP_CLAUSE | STOP_JOIN);
            checkFromBody(fi.body);
            analyzeFromItem(fi);
            if (fi.isJoin()) {
                if (curIs("ON")) {
                    fi.onTok = take();
                    fi.on = parseCondition(STOP_COMMA | STOP_CLAUSE | STOP_JOIN, fi.onTok);
                } else if (curIs("USING")) {
                    fi.usingTok = take();
                    if (curType(SqlTokenizer.Type.LPAREN)) {
                        fi.using = parseGroup();
                    } else {
                        error(cur(), "USING \uB4A4\uC5D0 \uAD04\uD638\uAC00 \uD544\uC694\uD569\uB2C8\uB2E4.");
                    }
                } else {
                    boolean noCond = false;
                    for (SqlTokenizer.Token w : fi.joinWords) {
                        if (w.is("CROSS") || w.is("NATURAL") || w.is("APPLY")) {
                            noCond = true;
                        }
                    }
                    if (!noCond && !fragmentMode) {
                        error(fi.joinWords.get(0), "JOIN \uC5D0 ON \uC870\uAC74\uC774 \uC5C6\uC2B5\uB2C8\uB2E4.");
                    }
                }
            }
            c.from.add(fi);
            first = false;
            if (curType(SqlTokenizer.Type.COMMA)) {
                comma = take();
            } else if (cur() != null && cur().type == SqlTokenizer.Type.WORD && JOIN_WORDS.contains(cur().upper())
                    || curIs("APPLY")) {
                comma = null;
            } else {
                break;
            }
        }
    }

    /** FROM 항목 안에 조건(AND/OR/비교 연산자)이 있으면 WHERE/ON 누락으로 본다 (VERSIONS BETWEEN ... AND 는 예외) */
    private void checkFromBody(Expr body) {
        boolean versions = false;
        for (Node n : body.parts) {
            if (!(n instanceof TokNode)) {
                continue;
            }
            SqlTokenizer.Token t = ((TokNode) n).tok;
            if (t.is("VERSIONS") || t.is("PERIOD")) {
                versions = true;
            }
            if (!versions && (t.is("AND") || t.is("OR")
                    || (t.type == SqlTokenizer.Type.OPERATOR && COMPARE_OPS.contains(t.text)))) {
                error(t, "FROM \uD56D\uBAA9 \uC548\uC5D0 \uC870\uAC74 '" + t.display()
                        + "' \uC774 \uC788\uC2B5\uB2C8\uB2E4. WHERE \uB098 ON \uC774 \uBE60\uC84C\uB294\uC9C0 \uD655\uC778\uD558\uC138\uC694.");
                return;
            }
        }
    }

    private static final Set<String> FROM_EXTRA_WORDS = new HashSet<String>(Arrays.asList(
            "PARTITION", "SUBPARTITION", "SAMPLE", "PIVOT", "UNPIVOT", "AS", "VERSIONS", "MODEL"));

    /** FROM 항목 모양 판별: 테이블 / 인라인 뷰 / 그 밖, 별칭 분리, 쉼표 누락 검사 */
    private void analyzeFromItem(FromItem fi) {
        List<Node> ps = fi.body.parts;
        if (ps.isEmpty()) {
            return;
        }
        // 별칭 분리
        int n = ps.size();
        if (n >= 2 && ps.get(n - 1) instanceof TokNode && isAliasCandidate(((TokNode) ps.get(n - 1)).tok)) {
            Node prev = ps.get(n - 2);
            boolean ok = true;
            if (prev instanceof TokNode) {
                SqlTokenizer.Token pt = ((TokNode) prev).tok;
                if (pt.type == SqlTokenizer.Type.DOT || pt.isSym("@")) {
                    ok = false;
                }
            }
            if (ok) {
                fi.alias = ((TokNode) ps.remove(n - 1)).tok;
                if (ps.size() >= 2 && ps.get(ps.size() - 1) instanceof TokNode
                        && ((TokNode) ps.get(ps.size() - 1)).tok.is("AS")) {
                    fi.asTok = ((TokNode) ps.remove(ps.size() - 1)).tok;
                }
            }
        }
        Node f = ps.get(0);
        if (f instanceof GroupNode && ((GroupNode) f).query != null) {
            fi.kind = FromKind.SUBQUERY;
            fi.subquery = ((GroupNode) f).query;
            if (ps.size() > 1) {
                checkFromExtra(ps, 1);
            }
            return;
        }
        // 이름: WORD (. WORD)* (@ WORD (. WORD)*)?
        int i = 0;
        StringBuilder name = new StringBuilder();
        while (i < ps.size() && ps.get(i) instanceof TokNode) {
            SqlTokenizer.Token t = ((TokNode) ps.get(i)).tok;
            boolean nameTok = (i % 2 == 0) ? (t.type == SqlTokenizer.Type.WORD && !KEYWORDS.contains(t.upper())
                    || t.type == SqlTokenizer.Type.QUOTED_IDENT) : t.type == SqlTokenizer.Type.DOT;
            if (!nameTok) {
                break;
            }
            name.append(t.type == SqlTokenizer.Type.QUOTED_IDENT ? t.text : t.display());
            i++;
        }
        if (i > 0 && i % 2 == 1) {
            fi.kind = FromKind.TABLE;
            fi.tableName = name.toString();
            // @DBLINK 는 이름에 포함하지 않고 그대로 둔다
            if (i < ps.size() && ps.get(i) instanceof TokNode && ((TokNode) ps.get(i)).tok.isSym("@")) {
                i++;
                while (i < ps.size() && ps.get(i) instanceof TokNode
                        && (((TokNode) ps.get(i)).tok.type == SqlTokenizer.Type.WORD
                        || ((TokNode) ps.get(i)).tok.type == SqlTokenizer.Type.DOT)) {
                    i++;
                }
            }
            if (i < ps.size()) {
                checkFromExtra(ps, i);
            }
        } else {
            fi.kind = FromKind.OTHER;
        }
    }

    private void checkFromExtra(List<Node> ps, int from) {
        // EMP E DEPT D 처럼 "테이블 별칭 테이블" 이 이어지면 두 번째 테이블 위치를 알려준다.
        if (from + 1 < ps.size() && ps.get(from) instanceof TokNode && ps.get(from + 1) instanceof TokNode
                && isAliasCandidate(((TokNode) ps.get(from)).tok) && isAliasCandidate(((TokNode) ps.get(from + 1)).tok)) {
            from++;
        }
        Node x = ps.get(from);
        if (x instanceof TokNode) {
            SqlTokenizer.Token t = ((TokNode) x).tok;
            if ((t.type == SqlTokenizer.Type.WORD && !KEYWORDS.contains(t.upper()) && !FROM_EXTRA_WORDS.contains(t.upper()))
                    || t.type == SqlTokenizer.Type.QUOTED_IDENT) {
                error(t, "\uC27C\uD45C \uB204\uB77D \uC758\uC2EC: FROM \uC808\uC5D0\uC11C '" + t.display() + "' \uC55E\uC5D0 \uC27C\uD45C(,) \uB610\uB294 JOIN \uC774 \uD544\uC694\uD574 \uBCF4\uC785\uB2C8\uB2E4.");
            }
        }
    }

    // =====================================================================
    // 식(관대한 파싱)
    // =====================================================================

    static final int STOP_COMMA = 1;
    static final int STOP_CLAUSE = 2;
    static final int STOP_JOIN = 4;
    static final int STOP_CASE = 8;   // WHEN THEN ELSE END
    static final int STOP_SET = 16;   // SET

    /** 블록 수준 절의 시작인지 */
    private boolean isClauseStart(int i) {
        SqlTokenizer.Token t = at(i);
        if (t == null || t.type != SqlTokenizer.Type.WORD) {
            return false;
        }
        String u = t.upper();
        if (u.equals("FROM") || u.equals("WHERE") || u.equals("HAVING") || u.equals("UNION") || u.equals("INTERSECT")
                || u.equals("MINUS") || u.equals("EXCEPT") || u.equals("INTO") || u.equals("RETURNING")) {
            return true;
        }
        if ((u.equals("GROUP") || u.equals("CONNECT")) && isWord(i + 1, "BY")) {
            return true;
        }
        if (u.equals("ORDER") && (isWord(i + 1, "BY") || isWord(i + 1, "SIBLINGS"))) {
            return true;
        }
        if (u.equals("START") && isWord(i + 1, "WITH")) {
            return true;
        }
        if (u.equals("FOR") && isWord(i + 1, "UPDATE")) {
            return true;
        }
        if (u.equals("FETCH") && (isWord(i + 1, "FIRST") || isWord(i + 1, "NEXT"))) {
            return true;
        }
        if (u.equals("LOG") && isWord(i + 1, "ERRORS")) {
            return true;
        }
        return isOffsetClause(i);
    }

    private boolean shouldStop(int stop) {
        SqlTokenizer.Token t = cur();
        if (t == null || t.type == SqlTokenizer.Type.RPAREN || t.type == SqlTokenizer.Type.SEMICOLON) {
            return true;
        }
        if ((stop & STOP_COMMA) != 0 && t.type == SqlTokenizer.Type.COMMA) {
            return true;
        }
        if ((stop & STOP_CLAUSE) != 0 && isClauseStart(p)) {
            return true;
        }
        if ((stop & STOP_JOIN) != 0 && t.type == SqlTokenizer.Type.WORD) {
            String u = t.upper();
            if (u.equals("JOIN") || u.equals("ON") || u.equals("USING") || u.equals("APPLY")
                    || (JOIN_WORDS.contains(u) && !u.equals("OUTER"))) {
                // LEFT/RIGHT 는 함수 이름일 수도 있으므로 뒤에 '(' 가 오면 멈추지 않는다.
                SqlTokenizer.Token nx = at(p + 1);
                if (!(nx != null && nx.type == SqlTokenizer.Type.LPAREN && (u.equals("LEFT") || u.equals("RIGHT")))) {
                    return true;
                }
            }
            if (u.equals("OUTER") && isWord(p + 1, "APPLY")) {
                return true;
            }
        }
        if ((stop & STOP_CASE) != 0 && (t.is("WHEN") || t.is("THEN") || t.is("ELSE") || t.is("END"))) {
            return true;
        }
        if ((stop & STOP_SET) != 0 && t.is("SET")) {
            return true;
        }
        if (extraStops != null && t.type == SqlTokenizer.Type.WORD && extraStops.contains(t.upper())) {
            return true;
        }
        return false;
    }

    /** 조건식: 관대한 식 + 조건 전용 검사 (최상위 쉼표, 연산자 뒤 값 없음) */
    private Expr parseCondition(int stop, SqlTokenizer.Token kw) {
        Expr e = parseExpr(stop);
        if (e.isEmpty() && !fragmentMode) {
            error(kw, kw.display() + " \uB4A4\uC5D0 \uC870\uAC74\uC774 \uC5C6\uC2B5\uB2C8\uB2E4.");
        }
        checkCondition(e, kw);
        return e;
    }

    /** iBatis 조건 조각: 비교 연산자 연속('= =')과 AND/OR 연속만 확인한다 (조각은 목록일 수도 있어 쉼표는 보지 않는다) */
    private void checkFragmentOperators(Expr e) {
        List<Node> ps = e.parts;
        for (int i = 0; i + 1 < ps.size(); i++) {
            if (!(ps.get(i) instanceof TokNode) || !(ps.get(i + 1) instanceof TokNode)) {
                continue;
            }
            SqlTokenizer.Token t = ((TokNode) ps.get(i)).tok, n = ((TokNode) ps.get(i + 1)).tok;
            if (checkAdjacentValues(t, n)) {
                return;
            }
            if (t.type == SqlTokenizer.Type.OPERATOR && COMPARE_OPS.contains(t.text)
                    && n.type == SqlTokenizer.Type.OPERATOR && COMPARE_OPS.contains(n.text)) {
                error(t, "\uBE44\uAD50 \uC5F0\uC0B0\uC790 '" + t.text + "' \uB4A4\uC5D0 \uAC12\uC774 \uC5C6\uC2B5\uB2C8\uB2E4.");
                return;
            }
            if ((t.is("AND") || t.is("OR")) && (n.is("AND") || n.is("OR"))) {
                error(n, "AND/OR \uAC00 \uC5F0\uC18D\uC73C\uB85C \uB098\uC654\uC2B5\uB2C8\uB2E4.");
                return;
            }
        }
    }

    /** 값 토큰(숫자, 문자열, 바인드 :x #x#) 인지. $x$ 는 무엇으로든 바뀔 수 있어 제외. */
    private static boolean isValueTok(SqlTokenizer.Token t) {
        return t != null && (t.type == SqlTokenizer.Type.NUMBER || t.type == SqlTokenizer.Type.STRING
                || (t.type == SqlTokenizer.Type.BIND && !t.text.startsWith("$")));
    }

    /** 값 두 개가 연산자 없이 붙어 있으면(예: a &gt; :b 0, a = 1 2) 오류. 오라클에서 항상 문법 오류다. */
    private boolean checkAdjacentValues(SqlTokenizer.Token t, SqlTokenizer.Token n) {
        if (isValueTok(t) && isValueTok(n)) {
            error(n, "\uAC12 '" + t.text + "' \uC640 '" + n.text + "' \uC0AC\uC774\uC5D0 \uC5F0\uC0B0\uC790\uB098 AND/OR \uAC00 \uC5C6\uC2B5\uB2C8\uB2E4.");
            return true;
        }
        return false;
    }

    private void checkCondition(Expr e, SqlTokenizer.Token kw) {
        checkMissingConnector(e);
        checkCondition0(e, kw);
    }

    /** 비교 역할을 하는 낱말 (연산자 기호 외) */
    private static final Set<String> COMPARE_WORDS = new HashSet<String>(Arrays.asList(
            "LIKE", "LIKEC", "LIKE2", "LIKE4", "IN", "IS", "BETWEEN"));
    /** 값의 끝·시작으로 보지 않는 낱말 (IS NOT NULL, LIKE … ESCAPE, = ANY (…) 등) */
    private static final Set<String> NOT_OPERAND_WORDS = new HashSet<String>(Arrays.asList(
            "NOT", "IS", "ESCAPE", "AND", "OR", "PRIOR", "ANY", "ALL", "SOME", "EXISTS", "LIKE", "LIKEC", "LIKE2", "LIKE4",
            "IN", "BETWEEN", "DATE", "TIMESTAMP", "INTERVAL", "DAY", "MONTH", "YEAR", "HOUR", "MINUTE", "SECOND", "TO",
            "MEMBER", "OF", "SUBMULTISET", "SET", "EMPTY", "NAN", "INFINITE", "COLLATE", "AT", "TIME", "ZONE", "LOCAL",
            "REGEXP_LIKE", "CONNECT_BY_ROOT", "DISTINCT"));

    private static boolean operandEnd(Node n) {
        if (n instanceof GroupNode || n instanceof CaseNode) {
            return true;
        }
        if (!(n instanceof TokNode)) {
            return false;
        }
        SqlTokenizer.Token t = ((TokNode) n).tok;
        switch (t.type) {
            case NUMBER: case STRING: case QUOTED_IDENT: case OUTER_JOIN:
                return true;
            case BIND:
                return !t.text.startsWith("$");
            case WORD:
                return !NOT_OPERAND_WORDS.contains(t.upper());
            default:
                return false;
        }
    }

    private static boolean operandStart(Node n) {
        if (n instanceof GroupNode) {
            return !((GroupNode) n).functionCall;
        }
        if (n instanceof CaseNode) {
            return true;
        }
        if (!(n instanceof TokNode)) {
            return false;
        }
        SqlTokenizer.Token t = ((TokNode) n).tok;
        switch (t.type) {
            case NUMBER: case STRING: case QUOTED_IDENT:
                return true;
            case BIND:
                return !t.text.startsWith("$");
            case WORD:
                return !NOT_OPERAND_WORDS.contains(t.upper());
            default:
                return false;
        }
    }

    /**
     * 조건 사이 AND/OR 누락 (C14): 최상위 AND/OR 로 나눈 조각 하나에
     *  - 비교가 두 개 이상이고 그 사이에 값 두 개가 연산자 없이 붙어 있으면 (a = 1 b = 2)
     *  - 비교가 하나도 없는데 값 두 개가 연산자 없이 붙어 있으면 (b 2)
     * 오류로 본다. 괄호·CASE 는 한 덩어리로 보고, 함수 호출 괄호는 앞 이름과 붙은 것으로 본다.
     * $치환$ 은 무엇으로든 바뀔 수 있어 값으로 보지 않는다(오탐 방지).
     */
    private void checkMissingConnector(Expr e) {
        List<Node> ps = e.parts;
        int start = 0;
        for (int i = 0; i <= ps.size(); i++) {
            boolean cut = i == ps.size();
            if (!cut && ps.get(i) instanceof TokNode) {
                SqlTokenizer.Token t = ((TokNode) ps.get(i)).tok;
                cut = (t.is("AND") && !t.betweenAnd) || t.is("OR");
            }
            if (!cut) {
                continue;
            }
            if (checkConjunct(ps, start, i)) {
                return; // 한 조건식에서는 하나만 알린다
            }
            start = i + 1;
        }
    }

    private boolean checkConjunct(List<Node> ps, int from, int to) {
        List<Integer> ops = new ArrayList<Integer>();
        for (int i = from; i < to; i++) {
            Node n = ps.get(i);
            if (n instanceof TokNode) {
                SqlTokenizer.Token t = ((TokNode) n).tok;
                if ((t.type == SqlTokenizer.Type.OPERATOR && COMPARE_OPS.contains(t.text))
                        || (t.type == SqlTokenizer.Type.WORD && COMPARE_WORDS.contains(t.upper()))) {
                    ops.add(i);
                }
            }
        }
        int lo, hi;
        if (ops.size() >= 2) {
            lo = ops.get(0) + 1;
            hi = ops.get(1);
        } else if (ops.isEmpty()) {
            for (int i = from; i < to; i++) {
                if (ps.get(i) instanceof GroupNode || ps.get(i) instanceof CaseNode) {
                    return false; // EXISTS (…), REGEXP_LIKE(…) 등 비교 없는 조건
                }
            }
            lo = from + 1;
            hi = to;
        } else {
            return false;
        }
        for (int j = lo; j < hi; j++) {
            Node a = ps.get(j - 1), b = ps.get(j);
            if (operandEnd(a) && operandStart(b)) {
                SqlTokenizer.Token at = b.first();
                String shown = b instanceof TokNode ? ((TokNode) b).tok.display() : "(";
                if (ops.isEmpty()) {
                    error(at, "\uC870\uAC74\uC5D0 \uBE44\uAD50 \uC5F0\uC0B0\uC790\uAC00 \uC5C6\uC2B5\uB2C8\uB2E4: '" + shown
                            + "' \uC55E\uC5D0 =, > \uAC19\uC740 \uC5F0\uC0B0\uC790\uAC00 \uD544\uC694\uD574 \uBCF4\uC785\uB2C8\uB2E4.");
                } else {
                    error(at, "\uC870\uAC74 \uC0AC\uC774\uC5D0 AND/OR \uAC00 \uBE60\uC9C4 \uAC83 \uAC19\uC2B5\uB2C8\uB2E4: '" + shown
                            + "' \uC55E\uC5D0 AND \uB610\uB294 OR \uAC00 \uD544\uC694\uD574 \uBCF4\uC785\uB2C8\uB2E4.");
                }
                return true;
            }
        }
        return false;
    }

    private void checkCondition0(Expr e, SqlTokenizer.Token kw) {
        List<Node> ps = e.parts;
        for (int i = 0; i < ps.size(); i++) {
            if (!(ps.get(i) instanceof TokNode)) {
                continue;
            }
            SqlTokenizer.Token t = ((TokNode) ps.get(i)).tok;
            SqlTokenizer.Token next = i + 1 < ps.size() && ps.get(i + 1) instanceof TokNode ? ((TokNode) ps.get(i + 1)).tok : null;
            boolean isLast = i == ps.size() - 1;
            if (checkAdjacentValues(t, next)) {
                continue;
            }
            if (t.type == SqlTokenizer.Type.COMMA) {
                error(t, kw.display() + " \uC870\uAC74 \uC548\uC5D0 \uC27C\uD45C(,)\uAC00 \uC788\uC2B5\uB2C8\uB2E4. AND/OR \uAC00 \uBE60\uC84C\uB294\uC9C0 \uD655\uC778\uD558\uC138\uC694.");
            } else if (t.is("AND") || t.is("OR")) {
                if (isLast && !fragmentMode) {
                    error(t, t.display() + " \uB4A4\uC5D0 \uC870\uAC74\uC774 \uC5C6\uC2B5\uB2C8\uB2E4.");
                } else if (next != null && (next.is("AND") || next.is("OR"))) {
                    error(next, "AND/OR \uAC00 \uC5F0\uC18D\uC73C\uB85C \uB098\uC654\uC2B5\uB2C8\uB2E4.");
                } else if (i == 0 && !fragmentMode) {
                    error(t, t.display() + " \uC55E\uC5D0 \uC870\uAC74\uC774 \uC5C6\uC2B5\uB2C8\uB2E4.");
                }
            } else if (t.type == SqlTokenizer.Type.OPERATOR && COMPARE_OPS.contains(t.text)) {
                if (isLast && !fragmentMode) {
                    error(t, "\uBE44\uAD50 \uC5F0\uC0B0\uC790 '" + t.text + "' \uB4A4\uC5D0 \uAC12\uC774 \uC5C6\uC2B5\uB2C8\uB2E4.");
                } else if (next != null && (next.is("AND") || next.is("OR")
                        || (next.type == SqlTokenizer.Type.OPERATOR && COMPARE_OPS.contains(next.text)))) {
                    error(t, "\uBE44\uAD50 \uC5F0\uC0B0\uC790 '" + t.text + "' \uB4A4\uC5D0 \uAC12\uC774 \uC5C6\uC2B5\uB2C8\uB2E4.");
                } else if (i == 0 && !fragmentMode) {
                    error(t, "\uBE44\uAD50 \uC5F0\uC0B0\uC790 '" + t.text + "' \uC55E\uC5D0 \uAC12\uC774 \uC5C6\uC2B5\uB2C8\uB2E4.");
                }
            }
        }
    }

    /**
     * 관대한 식 파싱: stop 조건(최상위 수준)까지 토큰을 모으고, 괄호와 CASE 만 구조화한다.
     * BETWEEN ... AND 의 AND 는 betweenAnd 로 표시해 조건 분리에서 제외되게 한다.
     */
    private Expr parseExpr(int stop) {
        Expr e = new Expr();
        boolean pendingBetween = false;
        while (!shouldStop(stop)) {
            SqlTokenizer.Token t = cur();
            if (t.type == SqlTokenizer.Type.LPAREN) {
                GroupNode g = parseGroup();
                Node prev = e.parts.isEmpty() ? null : e.parts.get(e.parts.size() - 1);
                if (prev instanceof TokNode) {
                    SqlTokenizer.Token pt = ((TokNode) prev).tok;
                    if ((pt.type == SqlTokenizer.Type.WORD && !isSpacedKeyword(pt)) || pt.type == SqlTokenizer.Type.QUOTED_IDENT) {
                        g.functionCall = true;
                        g.functionName = pt.display();
                    }
                }
                e.parts.add(g);
            } else if (t.is("CASE")) {
                e.parts.add(parseCase());
            } else {
                take();
                if (t.is("BETWEEN")) {
                    pendingBetween = true;
                } else if (t.is("AND") && pendingBetween) {
                    t.betweenAnd = true;
                    pendingBetween = false;
                }
                e.parts.add(new TokNode(t));
            }
        }
        return e;
    }

    /** '(' 앞에 띄어 쓰는 키워드 (함수 이름이 아닌 것) */
    public static boolean isSpacedKeyword(SqlTokenizer.Token t) {
        if (t.type != SqlTokenizer.Type.WORD) {
            return false;
        }
        String u = t.upper();
        return KEYWORDS.contains(u) && !u.equals("LEFT") && !u.equals("RIGHT") && !u.equals("TABLE")
                && !u.equals("DATE") && !u.equals("TIMESTAMP") && !u.equals("REPLACE");
    }

    private boolean looksLikeQuery(int i) {
        while (at(i) != null && at(i).type == SqlTokenizer.Type.LPAREN) {
            i++;
        }
        return isWord(i, "SELECT") || isWord(i, "WITH");
    }

    private GroupNode parseGroup() {
        Set<String> save = extraStops;
        extraStops = null;
        try {
            return parseGroupInner();
        } finally {
            extraStops = save;
        }
    }

    private GroupNode parseGroupInner() {
        GroupNode g = new GroupNode();
        g.open = take();
        if (looksLikeQuery(p)) {
            int save = p;
            int saveIssues = issues.size();
            try {
                g.query = parseQuery();
                if (curType(SqlTokenizer.Type.RPAREN)) {
                    g.close = take();
                    return g;
                }
            } catch (ParseFail ignore) {
                // 아래에서 일반 괄호 식으로 다시 시도
            }
            p = save;
            while (issues.size() > saveIssues) {
                issues.remove(issues.size() - 1);
            }
            g.query = null;
        }
        if (curType(SqlTokenizer.Type.RPAREN)) {
            g.close = take();
            return g;
        }
        while (true) {
            Expr a = parseExpr(STOP_COMMA);
            checkAdjacentLiterals(a);
            g.args.add(a);
            if (curType(SqlTokenizer.Type.COMMA)) {
                g.commas.add(take());
                continue;
            }
            break;
        }
        if (curType(SqlTokenizer.Type.RPAREN)) {
            g.close = take();
        } else {
            if (!fragmentMode) {
                error(g.open, "\uAD04\uD638 \uBD88\uC77C\uCE58: \uC5EC\uB294 \uAD04\uD638 '('\uAC00 \uB2EB\uD788\uC9C0 \uC54A\uC558\uC2B5\uB2C8\uB2E4.");
            }
            throw new ParseFail("\uAD04\uD638", cur());
        }
        return g;
    }

    private CaseNode parseCase() {
        CaseNode c = new CaseNode();
        c.caseTok = take();
        if (!curIs("WHEN")) {
            c.subject = parseExpr(STOP_CASE | STOP_CLAUSE | STOP_COMMA);
        }
        while (curIs("WHEN")) {
            When w = new When();
            w.whenTok = take();
            w.cond = parseExpr(STOP_CASE | STOP_CLAUSE | STOP_COMMA);
            if (!curIs("THEN")) {
                error(cur() == null ? w.whenTok : cur(), "CASE \uC758 WHEN \uB4A4\uC5D0 THEN \uC774 \uC5C6\uC2B5\uB2C8\uB2E4.");
                throw new ParseFail("THEN", cur());
            }
            w.thenTok = take();
            w.result = parseExpr(STOP_CASE | STOP_CLAUSE | STOP_COMMA);
            c.whens.add(w);
        }
        if (c.whens.isEmpty()) {
            error(c.caseTok, "CASE \uC5D0 WHEN \uC774 \uC5C6\uC2B5\uB2C8\uB2E4.");
            throw new ParseFail("WHEN", cur());
        }
        if (curIs("ELSE")) {
            c.elseTok = take();
            c.elseExpr = parseExpr(STOP_CASE | STOP_CLAUSE | STOP_COMMA);
        }
        if (!curIs("END")) {
            error(c.caseTok, "CASE \uC5D0 \uC9DD\uC774 \uB9DE\uB294 END \uAC00 \uC5C6\uC2B5\uB2C8\uB2E4.");
            throw new ParseFail("END", cur());
        }
        c.endTok = take();
        return c;
    }

    // =====================================================================
    // 공용 유틸
    // =====================================================================

    /** 식별자 이름 정규화: 따옴표 식별자는 따옴표 제거 후 그대로, 일반 식별자는 대문자 */
    public static String identName(SqlTokenizer.Token t) {
        if (t.type == SqlTokenizer.Type.QUOTED_IDENT && t.text.length() >= 2) {
            return t.text.substring(1, t.text.length() - 1);
        }
        return t.text.toUpperCase(Locale.ROOT);
    }

    /** 식에 포함된 모든 토큰을 순서대로 모은다 (주석 제외) */
    public static void collectTokens(Node n, List<SqlTokenizer.Token> out) {
        if (n instanceof TokNode) {
            out.add(((TokNode) n).tok);
        } else if (n instanceof GroupNode) {
            GroupNode g = (GroupNode) n;
            out.add(g.open);
            if (g.query != null) {
                collectQueryTokens(g.query, out);
            } else {
                for (int i = 0; i < g.args.size(); i++) {
                    if (i > 0) {
                        out.add(g.commas.get(i - 1));
                    }
                    collectTokens(g.args.get(i), out);
                }
            }
            if (g.close != null) {
                out.add(g.close);
            }
        } else if (n instanceof CaseNode) {
            CaseNode c = (CaseNode) n;
            out.add(c.caseTok);
            if (c.subject != null) {
                collectTokens(c.subject, out);
            }
            for (When w : c.whens) {
                out.add(w.whenTok);
                collectTokens(w.cond, out);
                out.add(w.thenTok);
                collectTokens(w.result, out);
            }
            if (c.elseTok != null) {
                out.add(c.elseTok);
                collectTokens(c.elseExpr, out);
            }
            out.add(c.endTok);
        }
    }

    public static void collectTokens(Expr e, List<SqlTokenizer.Token> out) {
        if (e == null) {
            return;
        }
        for (Node n : e.parts) {
            collectTokens(n, out);
        }
    }

    public static void collectQueryTokens(QueryNode q, List<SqlTokenizer.Token> out) {
        if (q.with != null) {
            out.add(q.with.withTok);
            for (Cte c : q.with.ctes) {
                if (c.comma != null) {
                    out.add(c.comma);
                }
                out.add(c.name);
                if (c.columns != null) {
                    collectTokens(c.columns, out);
                }
                out.add(c.asTok);
                collectTokens(c.body, out);
            }
        }
        for (int i = 0; i < q.branches.size(); i++) {
            if (i > 0) {
                out.addAll(q.setOps.get(i - 1));
            }
            Object b = q.branches.get(i);
            if (b instanceof SelectBlock) {
                collectBlockTokens((SelectBlock) b, out);
            } else {
                collectTokens((GroupNode) b, out);
            }
        }
    }

    public static void collectBlockTokens(SelectBlock b, List<SqlTokenizer.Token> out) {
        if (b.selectTok != null) {
            out.add(b.selectTok);
        }
        if (b.hint != null) {
            out.add(b.hint);
        }
        out.addAll(b.quantifier);
        collectItems(b.items, out);
        for (Clause c : b.clauses) {
            out.addAll(c.keywords);
            collectItems(c.items, out);
            for (FromItem f : c.from) {
                if (f.comma != null) {
                    out.add(f.comma);
                }
                out.addAll(f.joinWords);
                collectTokens(f.body, out);
                if (f.asTok != null) {
                    out.add(f.asTok);
                }
                if (f.alias != null) {
                    out.add(f.alias);
                }
                if (f.onTok != null) {
                    out.add(f.onTok);
                    collectTokens(f.on, out);
                }
                if (f.usingTok != null) {
                    out.add(f.usingTok);
                    if (f.using != null) {
                        collectTokens(f.using, out);
                    }
                }
            }
            collectTokens(c.cond, out);
        }
    }

    private static void collectItems(List<Item> items, List<SqlTokenizer.Token> out) {
        for (Item it : items) {
            if (it.comma != null) {
                out.add(it.comma);
            }
            collectTokens(it.expr, out);
            if (it.asTok != null) {
                out.add(it.asTok);
            }
            if (it.alias != null) {
                out.add(it.alias);
            }
        }
    }

    /** 문장의 모든 코드 토큰 (AST 가 토큰을 빠뜨리지 않았는지 확인할 때 사용) */
    public static List<SqlTokenizer.Token> statementTokens(Statement st) {
        List<SqlTokenizer.Token> out = new ArrayList<SqlTokenizer.Token>();
        switch (st.kind) {
            case QUERY:
                collectQueryTokens(st.query, out);
                break;
            case FRAGMENT:
                collectBlockTokens(st.block, out);
                break;
            case RAW:
                out.addAll(st.rawTokens);
                break;
            default:
                out.add(st.verbTok);
                if (st.hint != null) {
                    out.add(st.hint);
                }
                out.addAll(st.targetWords);
                if (st.multiTok != null) {
                    out.add(st.multiTok);
                    for (MultiInto m : st.multi) {
                        for (SqlTokenizer.Token t : new SqlTokenizer.Token[]{m.whenTok, m.elseTok}) {
                            if (t != null) {
                                out.add(t);
                            }
                        }
                        if (m.cond != null) {
                            collectTokens(m.cond, out);
                            out.add(m.thenTok);
                        }
                        out.add(m.intoTok);
                        collectTokens(m.target, out);
                        if (m.columns != null) {
                            collectTokens(m.columns, out);
                        }
                        if (m.valuesTok != null) {
                            out.add(m.valuesTok);
                            collectTokens(m.values, out);
                        }
                    }
                }
                if (st.target != null) {
                    collectTokens(st.target, out);
                }
                if (st.kind == StmtKind.MERGE) {
                    out.add(st.usingTok);
                    collectTokens(st.source, out);
                    out.add(st.onTok);
                    collectTokens(st.onCond, out);
                    for (MergeWhen w : st.merges) {
                        out.addAll(w.head);
                        out.add(w.actionTok);
                        if (w.insertColumns != null) {
                            collectTokens(w.insertColumns, out);
                        }
                        if (w.valuesTok != null) {
                            out.add(w.valuesTok);
                            collectTokens(w.values, out);
                        }
                        collectBlockTokens(w.block, out);
                        if (w.deleteTok != null) {
                            out.add(w.deleteTok);
                            collectBlockTokens(w.deleteBlock, out);
                        }
                    }
                }
                if (st.insertColumns != null) {
                    collectTokens(st.insertColumns, out);
                }
                if (st.valuesTok != null) {
                    out.add(st.valuesTok);
                    collectTokens(st.values, out);
                }
                if (st.query != null) {
                    collectQueryTokens(st.query, out);
                }
                if (st.block != null) {
                    collectBlockTokens(st.block, out);
                }
        }
        if (st.semicolon != null) {
            out.add(st.semicolon);
        }
        return out;
    }

    // =====================================================================
    // 컬럼 참조 찾기 (명세 주석, 존재 확인, 컬럼 추적에서 사용)
    // =====================================================================

    /** 컬럼 참조: [qualifier.]column */
    public static class ColumnRef {
        public final String qualifier; // 대문자, 없으면 null
        public final String column;    // 대문자
        public final SqlTokenizer.Token token;
        public boolean outerJoinMark;  // 뒤에 (+) 가 붙어 있는지

        public ColumnRef(String qualifier, String column, SqlTokenizer.Token token) {
            this.qualifier = qualifier;
            this.column = column;
            this.token = token;
        }

        @Override
        public String toString() {
            return qualifier == null ? column : qualifier + "." + column;
        }
    }

    /** 괄호 없이 쓰는 함수/의사 컬럼 (컬럼으로 보지 않는다) */
    public static final Set<String> PSEUDO = new HashSet<String>(Arrays.asList(
            "SYSDATE", "SYSTIMESTAMP", "ROWNUM", "LEVEL", "ROWID", "USER", "UID", "NULL", "TRUE", "FALSE",
            "CURRENT_DATE", "CURRENT_TIMESTAMP", "LOCALTIMESTAMP", "DBTIMEZONE", "SESSIONTIMEZONE",
            "CONNECT_BY_ISLEAF", "CONNECT_BY_ISCYCLE", "NEXTVAL", "CURRVAL", "ORA_ROWSCN", "DUAL",
            "NUMBER", "VARCHAR2", "VARCHAR", "CHAR", "NCHAR", "NVARCHAR2", "INTEGER", "INT", "FLOAT", "CLOB",
            "BLOB", "RAW", "LONG", "DECIMAL", "NUMERIC", "BINARY_FLOAT", "BINARY_DOUBLE", "SIBLINGS"));

    /** 식 안의 컬럼 참조를 순서대로 모은다. 서브쿼리 안은 들어가지 않는다(별도 범위). */
    public static void findColumnRefs(Expr e, List<ColumnRef> out) {
        if (e == null) {
            return;
        }
        List<Node> ps = e.parts;
        for (int i = 0; i < ps.size(); i++) {
            Node n = ps.get(i);
            if (n instanceof GroupNode) {
                GroupNode g = (GroupNode) n;
                if (g.query == null) {
                    for (Expr a : g.args) {
                        findColumnRefs(a, out);
                    }
                }
                continue;
            }
            if (n instanceof CaseNode) {
                CaseNode c = (CaseNode) n;
                findColumnRefs(c.subject, out);
                for (When w : c.whens) {
                    findColumnRefs(w.cond, out);
                    findColumnRefs(w.result, out);
                }
                findColumnRefs(c.elseExpr, out);
                continue;
            }
            SqlTokenizer.Token t = ((TokNode) n).tok;
            if (!(t.type == SqlTokenizer.Type.WORD || t.type == SqlTokenizer.Type.QUOTED_IDENT)) {
                continue;
            }
            if (i > 0 && ps.get(i - 1) instanceof TokNode) {
                SqlTokenizer.Token pv = ((TokNode) ps.get(i - 1)).tok;
                if (pv.type == SqlTokenizer.Type.DOT || pv.isSym("@") || pv.is("AS")
                        || pv.is("DATE") || pv.is("TIMESTAMP") || pv.is("INTERVAL")) {
                    continue; // 이미 앞에서 처리했거나 데이터 타입
                }
            }
            // 이름 사슬: A . B . C
            List<SqlTokenizer.Token> chain = new ArrayList<SqlTokenizer.Token>();
            chain.add(t);
            int j = i + 1;
            while (j + 1 < ps.size() && ps.get(j) instanceof TokNode && ((TokNode) ps.get(j)).tok.type == SqlTokenizer.Type.DOT
                    && ps.get(j + 1) instanceof TokNode) {
                SqlTokenizer.Token nx = ((TokNode) ps.get(j + 1)).tok;
                if (nx.type != SqlTokenizer.Type.WORD && nx.type != SqlTokenizer.Type.QUOTED_IDENT) {
                    break; // A.* 등
                }
                chain.add(nx);
                j += 2;
            }
            boolean func = j < ps.size() && ps.get(j) instanceof GroupNode && ((GroupNode) ps.get(j)).functionCall;
            if (func) {
                i = j - 1;
                continue;
            }
            SqlTokenizer.Token colTok = chain.get(chain.size() - 1);
            String col = identName(colTok);
            if (t.type == SqlTokenizer.Type.WORD && chain.size() == 1
                    && (KEYWORDS.contains(t.upper()) || PSEUDO.contains(t.upper()))) {
                continue;
            }
            if (PSEUDO.contains(col)) {
                i = j - 1;
                continue;
            }
            String q = chain.size() >= 2 ? identName(chain.get(chain.size() - 2)) : null;
            ColumnRef r = new ColumnRef(q, col, colTok);
            if (j < ps.size() && ps.get(j) instanceof TokNode && ((TokNode) ps.get(j)).tok.type == SqlTokenizer.Type.OUTER_JOIN) {
                r.outerJoinMark = true;
            }
            out.add(r);
            i = j - 1;
        }
    }

    /** 식에 서브쿼리 그룹이 있으면 모은다 (스칼라 서브쿼리, IN/EXISTS 서브쿼리) */
    public static void findSubqueries(Expr e, List<QueryNode> out) {
        if (e == null) {
            return;
        }
        for (Node n : e.parts) {
            if (n instanceof GroupNode) {
                GroupNode g = (GroupNode) n;
                if (g.query != null) {
                    out.add(g.query);
                } else {
                    for (Expr a : g.args) {
                        findSubqueries(a, out);
                    }
                }
            } else if (n instanceof CaseNode) {
                CaseNode c = (CaseNode) n;
                findSubqueries(c.subject, out);
                for (When w : c.whens) {
                    findSubqueries(w.cond, out);
                    findSubqueries(w.result, out);
                }
                findSubqueries(c.elseExpr, out);
            }
        }
    }
}
