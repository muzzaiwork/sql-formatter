import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * 전체 처리 순서 (요구사항의 "처리 순서")
 *  1. 입력이 iBatis 인지 일반 Oracle SQL 인지 판별
 *  2. 오류 감지 → 오류가 있으면 위치와 원인만 출력하고 포매팅하지 않음
 *  3. 포매팅
 *  4. 테이블 명세가 있으면 주석 추가 (포매팅과 같은 단계에서 처리)
 *  5. 추적 컬럼이 있으면 컬럼 추적 결과 출력
 *  6. 포매팅 전후 토큰 비교로 동일성 확인 후 최종 결과 출력 (다르면 원본 + 경고)
 *
 * 화면(SqlMateGui)이 이 처리 로직을 부른다. 명령줄(CLI) 실행은 지원하지 않는다.
 *
 * 컴파일(전체):
 *   javac -encoding UTF-8 -d classes *.java
 */
public class SqlMateEngine {

    /** 처리 결과 (테스트에서 내용을 확인할 수 있도록 나눠 둔다) */
    public static class Report {
        public boolean ibatis;
        public boolean hasErrors;
        public boolean verified;
        public String formatted;
        public final List<SqlTokenizer.Issue> issues = new ArrayList<SqlTokenizer.Issue>();
        public final List<String> warnings = new ArrayList<String>();
        public final List<String> traces = new ArrayList<String>();
        /** 고를 수 있는 추적 컬럼 (맨 바깥 SELECT 의 결과 컬럼 이름). 오류가 있거나 SELECT 가 아니면 빈 목록 */
        public final List<String> outputColumns = new ArrayList<String>();
        public final List<String> traceExtracts = new ArrayList<String>(); // 축약 쿼리(영향 요소만 남긴 쿼리)만 — GUI 결과 창용
        public String text;   // 전체(로그 + 포매팅 결과 + 추적) 합본 — 테스트·전체 복사용
        public String log;     // 로그 부분만(입력 유형, 오류/경고, 검증 상태) — GUI 가 결과 쿼리와 분리해 표시
        String issueLog = "";   // 로그 중 오류·경고 목록 부분 (스키마를 붙여 정렬할 때 원문 기준 목록으로 바꿔 넣는다)
        /** 구조·조인 분석 (오류가 없을 때만). iBatis 는 펼친 SQL 을 정렬 결과와 짝지어 행 번호를 채운다 */
        public SqlAnalyzer.Result analysis;
        /**
         * 추적 컬럼과 관련된 부분만 남긴 쿼리 트리 (자식 하나가 추적 컬럼 하나).
         * 축약 쿼리와 같은 범위다. 어느 컬럼도 축약을 만들지 못했으면 null (GUI 는 전체 트리를 보인다)
         */
        public SqlAnalyzer.Node traceSkeleton;
    }

    /** 주석이 아닌 토큰만 */
    static List<SqlTokenizer.Token> codeTokens(List<SqlTokenizer.Token> all) {
        List<SqlTokenizer.Token> r = new ArrayList<SqlTokenizer.Token>();
        for (SqlTokenizer.Token t : all) {
            if (!t.isComment() && t.type != SqlTokenizer.Type.HINT) {
                r.add(t);
            }
        }
        return r;
    }

    /**
     * 정렬 결과에서 테이블 별칭(A.ITEM_NO 의 A)을 그 별칭을 정의한 FROM/JOIN 자리와 잇는다 (GUI 의 클릭 이동용).
     * 괄호마다·UNION 마다·iBatis 문장마다 범위를 나누고, 안쪽 범위에 없으면 바깥 범위에서 찾는다(상관 서브쿼리).
     */
    static final class AliasLinks {
        static final class Link {
            int refStart;
            int refEnd;
            int defStart;
            int defEnd;
            String alias;
            String table;
            /** 0 테이블, 1 인라인 뷰, 2 WITH 이름 */
            int kind;
            /** 인라인 뷰·WITH 본문 괄호 범위 ( ... ) , 없으면 -1 */
            int bodyStart = -1;
            int bodyEnd = -1;
            /** 본문이 읽는 테이블 (중복 없이, 나온 순서) */
            List<String> sources = new ArrayList<String>();

            void copyBody(Link o) {
                kind = o.kind;
                bodyStart = o.bodyStart;
                bodyEnd = o.bodyEnd;
            }
        }

        private static final java.util.Set<String> STOP = new java.util.HashSet<String>(java.util.Arrays.asList(
                "WHERE", "ON", "JOIN", "LEFT", "RIGHT", "INNER", "FULL", "CROSS", "OUTER", "NATURAL", "GROUP", "ORDER",
                "CONNECT", "START", "HAVING", "UNION", "INTERSECT", "MINUS", "EXCEPT", "USING", "SET", "VALUES", "SELECT",
                "FROM", "INTO", "PARTITION", "SAMPLE", "PIVOT", "UNPIVOT", "MODEL", "WINDOW", "FETCH", "OFFSET", "FOR",
                "WHEN", "THEN", "ELSE", "END", "AND", "OR", "NOT", "RETURNING", "LOG", "QUALIFY", "LIMIT", "WITH", "AS",
                "MATCHED", "MERGE", "UPDATE", "DELETE", "INSERT", "APPLY", "LATERAL", "BY", "NOCYCLE", "SIBLINGS"));
        private static final java.util.Set<String> SPLIT = new java.util.HashSet<String>(java.util.Arrays.asList(
                "WHERE", "GROUP", "ORDER", "CONNECT", "START", "HAVING", "UNION", "INTERSECT", "MINUS", "EXCEPT", "SET",
                "VALUES", "SELECT", "RETURNING", "FETCH", "OFFSET", "WINDOW", "MODEL", "QUALIFY"));

        /** 범위(괄호 묶음 + UNION 조각 + 문장) 하나 */
        private static final class Scope {
            final Scope parent;
            final java.util.Map<String, Link> defs = new java.util.HashMap<String, Link>();
            boolean fromList;  // FROM 목록 안 (쉼표 뒤에 다음 테이블)
            int expect;        // 0 없음, 1 테이블 이름 차례, 2 별칭 차례
            Link pending;      // 별칭을 기다리는 정의 (테이블 이름 또는 인라인 뷰)
            int cte;           // WITH 목록: 0 아님, 1 이름 차례, 2 이름 뒤(AS 기다림), 3 AS 뒤(본문 괄호 기다림), 4 본문 뒤(쉼표 기다림)
            Link cteName;      // 지금 읽는 WITH 이름
            final java.util.Map<String, Link> ctes = new java.util.HashMap<String, Link>();

            Scope(Scope parent) {
                this.parent = parent;
            }
        }

        static List<Link> find(String text) {
            List<Link> out = new ArrayList<Link>();
            if (text == null || text.isEmpty()) {
                return out;
            }
            // iBatis 문장(<select> 등) 경계: 문장마다 별칭 범위를 새로 연다
            java.util.TreeSet<Integer> stmtStarts = new java.util.TreeSet<Integer>();
            java.util.regex.Matcher sm = java.util.regex.Pattern.compile(
                    "<(select|insert|update|delete|statement|procedure|sql)\\b", java.util.regex.Pattern.CASE_INSENSITIVE).matcher(text);
            while (sm.find()) {
                stmtStarts.add(sm.start());
            }
            List<SqlTokenizer.Token> toks = codeTokens(SqlTokenizer.tokenize(maskXml(text)));
            Scope top = new Scope(null);
            java.util.ArrayDeque<Scope> stack = new java.util.ArrayDeque<Scope>();
            // 괄호마다: 닫힐 때 인라인 뷰 별칭을 기다릴 바깥 범위의 정의
            java.util.ArrayDeque<Link> viewOf = new java.util.ArrayDeque<Link>();
            stack.push(top);
            List<Object[]> refs = new ArrayList<Object[]>(); // {Link(ref), Scope}
            List<Link> tables = new ArrayList<Link>();        // 실제 테이블 정의 (본문이 읽는 테이블 찾기용)
            Integer nextStmt = stmtStarts.isEmpty() ? null : stmtStarts.first();
            for (int i = 0; i < toks.size(); i++) {
                SqlTokenizer.Token t = toks.get(i);
                if (t.start < 0) {
                    continue;
                }
                while (nextStmt != null && t.start >= nextStmt) {
                    // 새 문장: 범위를 모두 비우고 새로 시작
                    stack.clear();
                    viewOf.clear();
                    top = new Scope(null);
                    stack.push(top);
                    nextStmt = stmtStarts.higher(nextStmt);
                }
                Scope sc = stack.peek();
                String u = t.upper();
                if (t.type == SqlTokenizer.Type.SEMICOLON) {
                    stack.clear();
                    viewOf.clear();
                    top = new Scope(null);
                    stack.push(top);
                    continue;
                }
                if (t.type == SqlTokenizer.Type.LPAREN) {
                    Link view = null;
                    if (sc.cte == 3 && sc.cteName != null) {
                        view = sc.cteName;
                        view.bodyStart = t.start;
                        sc.cte = 0;
                    } else if (sc.expect == 1) {
                        view = new Link();
                        view.defStart = t.start;
                        view.defEnd = t.end;
                        view.kind = 1;
                        view.bodyStart = t.start;
                        view.table = "(\uc778\ub77c\uc778 \ubdf0)";
                        sc.expect = 0;
                    } else if (sc.expect == 2) {
                        sc.expect = 0;
                        sc.pending = null;
                    }
                    viewOf.push(view == null ? new Link() : view);
                    stack.push(new Scope(sc));
                    continue;
                }
                if (t.type == SqlTokenizer.Type.RPAREN) {
                    if (stack.size() > 1) {
                        stack.pop();
                        Link view = viewOf.pop();
                        Scope p = stack.peek();
                        if (view.table != null) {
                            view.bodyEnd = t.end;
                            if (view.kind == 2) {
                                p.cte = 4;
                                p.cteName = null;
                            } else {
                                p.pending = view;
                                p.expect = 2;
                            }
                        }
                    }
                    continue;
                }
                // WITH 이름 AS ( ... ) [, 이름 AS ( ... )] : START WITH, WITH READ ONLY 등은 이름 뒤가 AS/( 가 아니라 걸러진다
                if (t.type == SqlTokenizer.Type.WORD && "WITH".equals(u)
                        && !(i > 0 && "START".equals(toks.get(i - 1).upper()))) {
                    sc.cte = 1;
                    sc.cteName = null;
                    continue;
                }
                if (sc.cte == 1) {
                    boolean named = (t.type == SqlTokenizer.Type.WORD || t.type == SqlTokenizer.Type.QUOTED_IDENT) && i + 1 < toks.size()
                            && ("AS".equals(toks.get(i + 1).upper()) || toks.get(i + 1).type == SqlTokenizer.Type.LPAREN);
                    if (named) {
                        Link c = new Link();
                        c.defStart = t.start;
                        c.defEnd = t.end;
                        c.alias = t.upper();
                        c.table = c.alias;
                        c.kind = 2;
                        sc.ctes.put(c.alias, c);
                        sc.cteName = c;
                        sc.cte = 2;
                        continue;
                    }
                    sc.cte = 0;
                } else if (sc.cte == 2 && t.type == SqlTokenizer.Type.WORD && "AS".equals(u)) {
                    sc.cte = 3;
                    continue;
                } else if (sc.cte == 4 && t.type == SqlTokenizer.Type.COMMA) {
                    sc.cte = 1;
                    continue;
                } else if (sc.cte == 3 || sc.cte == 4) {
                    sc.cte = 0;
                }
                if (t.type == SqlTokenizer.Type.WORD && SPLIT.contains(u)) {
                    if ("UNION".equals(u) || "INTERSECT".equals(u) || "MINUS".equals(u) || "EXCEPT".equals(u)) {
                        // 집합 연산 뒤 블록은 별칭 범위가 따로다
                        Scope fresh = new Scope(sc.parent);
                        stack.pop();
                        stack.push(fresh);
                        if (stack.size() == 1) {
                            top = fresh;
                        }
                        continue;
                    }
                    sc.fromList = false;
                    sc.expect = 0;
                    sc.pending = null;
                    continue;
                }
                if (t.type == SqlTokenizer.Type.WORD && ("FROM".equals(u) || "JOIN".equals(u) || "INTO".equals(u)
                        || "UPDATE".equals(u) || "USING".equals(u))) {
                    if (!("UPDATE".equals(u) && i + 1 < toks.size() && "SET".equals(toks.get(i + 1).upper()))) {
                        sc.fromList = "FROM".equals(u) || "JOIN".equals(u) || sc.fromList;
                        sc.expect = 1;
                        sc.pending = null;
                    }
                    continue;
                }
                if (t.type == SqlTokenizer.Type.WORD && "ON".equals(u)) {
                    sc.expect = 0;
                    sc.pending = null;
                    continue;
                }
                if (t.type == SqlTokenizer.Type.COMMA) {
                    if (sc.fromList) {
                        sc.expect = 1;
                        sc.pending = null;
                    }
                    continue;
                }
                if (sc.expect == 1 && (t.type == SqlTokenizer.Type.WORD || t.type == SqlTokenizer.Type.QUOTED_IDENT)) {
                    // 테이블 이름: 스키마.테이블(@링크) 까지 한 덩어리
                    int j = i;
                    StringBuilder name = new StringBuilder(t.text);
                    SqlTokenizer.Token last = t;
                    while (j + 2 < toks.size() && toks.get(j + 1).type == SqlTokenizer.Type.DOT
                            && (toks.get(j + 2).type == SqlTokenizer.Type.WORD || toks.get(j + 2).type == SqlTokenizer.Type.QUOTED_IDENT)) {
                        j += 2;
                        last = toks.get(j);
                        name.append('.').append(last.text);
                    }
                    Link d = new Link();
                    d.defStart = t.start;
                    d.defEnd = last.end;
                    d.table = name.toString().toUpperCase(Locale.ROOT);
                    // 별칭이 없으면 테이블 이름 자체가 한정자로 쓰인다 (TB_ITEM.ITEM_NO, WITH 이름)
                    d.alias = last.upper();
                    Link c = null;
                    if (j == i) {
                        for (Scope s2 = sc; s2 != null && c == null; s2 = s2.parent) {
                            c = s2.ctes.get(d.alias);
                        }
                    }
                    if (c != null) {
                        // WITH 이름: 정의는 WITH 쪽, FROM 의 이름 자체도 눌러서 갈 수 있게
                        d.defStart = c.defStart;
                        d.defEnd = c.defEnd;
                        d.copyBody(c);
                        if (c.bodyEnd > 0) {
                            Link r = new Link();
                            r.refStart = t.start;
                            r.refEnd = t.end;
                            r.alias = d.alias;
                            r.table = d.table;
                            r.defStart = c.defStart;
                            r.defEnd = c.defEnd;
                            r.copyBody(c);
                            out.add(r);
                        }
                    }
                    d.refStart = t.start; // 본문이 읽는 테이블 찾기용: 이름이 놓인 자리
                    tables.add(d);
                    sc.defs.put(d.alias, d);
                    sc.pending = d;
                    sc.expect = 2;
                    i = j;
                    continue;
                }
                if (sc.expect == 2 && t.type == SqlTokenizer.Type.WORD && "AS".equals(u)) {
                    continue;
                }
                if (sc.expect == 2 && sc.pending != null && (t.type == SqlTokenizer.Type.WORD || t.type == SqlTokenizer.Type.QUOTED_IDENT)
                        && !STOP.contains(u) && !(i + 1 < toks.size() && toks.get(i + 1).type == SqlTokenizer.Type.DOT)) {
                    Link d = new Link();
                    d.defStart = t.start;
                    d.defEnd = t.end;
                    d.table = sc.pending.table;
                    d.copyBody(sc.pending);
                    d.alias = t.upper();
                    sc.defs.put(d.alias, d);
                    sc.expect = 0;
                    sc.pending = null;
                    continue;
                }
                if (sc.expect == 2) {
                    sc.expect = 0;
                    sc.pending = null;
                }
                // 한정자 참조: WORD . 이름  (앞이 점이면 스키마.테이블.컬럼의 가운데이므로 뺀다)
                if ((t.type == SqlTokenizer.Type.WORD || t.type == SqlTokenizer.Type.QUOTED_IDENT) && i + 2 < toks.size()
                        && toks.get(i + 1).type == SqlTokenizer.Type.DOT && toks.get(i + 1).start == t.end
                        && !(i > 0 && toks.get(i - 1).type == SqlTokenizer.Type.DOT)) {
                    Link r = new Link();
                    r.refStart = t.start;
                    r.refEnd = t.end;
                    r.alias = t.upper();
                    refs.add(new Object[] {r, sc});
                }
            }
            for (Object[] o : refs) {
                Link r = (Link) o[0];
                for (Scope s = (Scope) o[1]; s != null; s = s.parent) {
                    Link d = s.defs.get(r.alias);
                    if (d != null) {
                        r.defStart = d.defStart;
                        r.defEnd = d.defEnd;
                        r.table = d.table;
                        r.copyBody(d);
                        out.add(r);
                        break;
                    }
                }
            }
            // 인라인 뷰·WITH 본문이 읽는 테이블
            for (Link r : out) {
                if (r.bodyStart >= 0 && r.bodyEnd > r.bodyStart) {
                    for (Link d : tables) {
                        if (d.refStart > r.bodyStart && d.refStart < r.bodyEnd && !r.sources.contains(d.table)) {
                            r.sources.add(d.table);
                        }
                    }
                }
            }
            java.util.Collections.sort(out, new java.util.Comparator<Link>() {
                public int compare(Link a, Link b) {
                    return a.refStart - b.refStart;
                }
            });
            return out;
        }
    }

    /** XML 태그·XML 주석·CDATA 표시를 공백으로 지운다 (줄바꿈은 남겨 행 번호 유지) */
    static String maskXml(String text) {
        StringBuilder sb = new StringBuilder(text);
        java.util.regex.Matcher m = java.util.regex.Pattern.compile(
                "<!--[\\s\\S]*?-->|<!\\[CDATA\\[|\\]\\]>|<[!?][^<>]*>|</?[A-Za-z_][^<>]*>").matcher(text);
        while (m.find()) {
            for (int i = m.start(); i < m.end(); i++) {
                if (sb.charAt(i) != '\n') {
                    sb.setCharAt(i, ' ');
                }
            }
        }
        return sb.toString();
    }

    /**
     * 펼친 문장 토큰(exp)을 정렬 결과 토큰(out)에서 차례로 찾아 행 번호를 짝짓는다.
     * prepend 처럼 결과 본문에 없는 토큰은 건너뛴다 (다음 토큰까지 같아야 짝으로 본다).
     */
    static java.util.Map<SqlTokenizer.Token, Integer> matchLines(List<SqlTokenizer.Token> exp, List<SqlTokenizer.Token> out, int[] cursor) {
        java.util.Map<SqlTokenizer.Token, Integer> m = new java.util.HashMap<SqlTokenizer.Token, Integer>();
        int j = cursor[0];
        for (int i = 0; i < exp.size(); i++) {
            if (j < out.size() && same(exp, i, out, j, 1)) {
                m.put(exp.get(i), out.get(j++).line);
                continue;
            }
            // 바로 다음 토큰들이 지금 자리와 맞으면 이 토큰은 결과 본문에 없는 것(prepend 등): 건너뛴다
            if (same(exp, i + 1, out, j, 2)) {
                continue;
            }
            // 결과에만 있는 토큰을 건너뛰어 찾는다 (세 토큰이 이어서 같아야 짝)
            int lim = Math.min(out.size(), j + 60);
            for (int q = j + 1; q < lim; q++) {
                if (same(exp, i, out, q, 3)) {
                    m.put(exp.get(i), out.get(q).line);
                    j = q + 1;
                    break;
                }
            }
        }
        cursor[0] = j;
        // 결과 본문에 없는 토큰(prepend, 다른 곳의 <sql> 조각)은 바로 앞 토큰의 행으로 (근처로 이동)
        Integer prev = null;
        for (SqlTokenizer.Token t : exp) {
            Integer l = m.get(t);
            if (l != null) {
                prev = l;
            } else if (prev != null) {
                m.put(t, prev);
            }
        }
        return m;
    }

    /** exp[i..] 와 out[j..] 가 n 개(목록 끝까지면 그만큼) 같은가 */
    private static boolean same(List<SqlTokenizer.Token> exp, int i, List<SqlTokenizer.Token> out, int j, int n) {
        if (i >= exp.size() || j >= out.size()) {
            return false;
        }
        for (int d = 0; d < n && i + d < exp.size(); d++) {
            if (j + d >= out.size() || !exp.get(i + d).compareKey().equals(out.get(j + d).compareKey())) {
                return false;
            }
        }
        return true;
    }

    /** 구조·조인 분석: 일반 SQL 은 정렬 결과 행 번호와 함께, iBatis 는 문장마다 동적 조건을 모두 참으로 펼쳐 분석 */
    static SqlAnalyzer.Result analyze(Report rep, List<SqlParser.Statement> sqlStatements, java.util.Map<SqlTokenizer.Token, Integer> lines,
                                      IbatisFormatter.XNode root, TableSpec spec) {
        try {
            if (!rep.ibatis) {
                return new SqlAnalyzer(spec, lines).analyze(sqlStatements);
            }
            SqlAnalyzer.Result all = null;
            // 정렬 결과의 SQL 토큰(태그·XML 주석은 지움): 펼친 문장 토큰과 차례로 짝지어 행 번호를 얻는다
            List<SqlTokenizer.Token> outToks = rep.formatted == null ? new ArrayList<SqlTokenizer.Token>()
                    : codeTokens(SqlTokenizer.tokenize(SqlLineage.convertEntities(maskXml(rep.formatted))));
            int[] cursor = {0};
            for (String[] e : IbatisFormatter.expandStatements(root)) {
                List<SqlTokenizer.Token> stoks = SqlTokenizer.tokenize(SqlLineage.convertEntities(e[1]));
                java.util.Map<SqlTokenizer.Token, Integer> lineMap = matchLines(codeTokens(stoks), outToks, cursor);
                SqlParser p = new SqlParser(stoks);
                List<SqlParser.Statement> sts = p.parseStatements();
                SqlAnalyzer.Result r;
                if (p.hasErrors() || sts.isEmpty()) {
                    r = new SqlAnalyzer.Result();
                    r.lines.add(new SqlAnalyzer.Line("\u25A0 " + e[0] + "  \u2014 \uB3D9\uC801 \uD0DC\uADF8\uB97C \uD3BC\uCE5C SQL \uC744 \uD574\uC11D\uD560 \uC218 \uC5C6\uC5B4 \uBD84\uC11D\uD558\uC9C0 \uBABB\uD588\uC2B5\uB2C8\uB2E4.", 0, false));
                } else {
                    r = new SqlAnalyzer(spec, lineMap.isEmpty() ? null : lineMap).analyze(sts);
                    if (!e[0].isEmpty()) {
                        // 쿼리 트리도 문장 태그 이름 마디로 감싼다 (행 번호는 문장 첫 토큰의 행)
                        int first = 0;
                        for (SqlTokenizer.Token t : stoks) {
                            Integer l = lineMap.get(t);
                            if (l != null) {
                                first = l;
                                break;
                            }
                        }
                        SqlAnalyzer.Node tag = new SqlAnalyzer.Node(e[0], first);
                        tag.kids.addAll(r.skeleton.kids);
                        r.skeleton.kids.clear();
                        r.skeleton.kids.add(tag);
                        // 요약 줄(첫 줄) 앞에 문장 태그 이름을 붙인다
                        SqlAnalyzer.Line h = r.lines.get(0);
                        r.lines.set(0, new SqlAnalyzer.Line(e[0] + "  " + h.text, 0, false));
                    }
                }
                if (all == null) {
                    all = r;
                } else {
                    all.lines.add(new SqlAnalyzer.Line("", 0, false));
                    all.lines.addAll(r.lines);
                    all.skeleton.kids.addAll(r.skeleton.kids);
                    all.riskCount += r.riskCount;
                    all.blockCount += r.blockCount;
                    all.tableCount += r.tableCount;
                }
            }
            if (all != null && rep.ibatis) {
                all.lines.add(0, new SqlAnalyzer.Line("\u203B iBatis \uB3D9\uC801 \uC870\uAC74\uC740 \uBAA8\uB450 \uCC38(\uD0DC\uADF8 \uB0B4\uC6A9\uC774 \uBAA8\uB450 \uD3EC\uD568)\uC774\uB77C\uACE0 \uAC00\uC815\uD558\uACE0 \uBD84\uC11D\uD588\uC2B5\uB2C8\uB2E4.", 0, false));
            }
            return all;
        } catch (RuntimeException ex) {
            SqlAnalyzer.Result r = new SqlAnalyzer.Result();
            r.lines.add(new SqlAnalyzer.Line("\uAD6C\uC870\u00B7\uC870\uC778 \uBD84\uC11D \uC911 \uB0B4\uBD80 \uC624\uB958\uAC00 \uC788\uC5C8\uC2B5\uB2C8\uB2E4(\uD3EC\uB9E4\uD305 \uACB0\uACFC\uB294 \uC815\uC0C1): " + ex, 0, false));
            return r;
        }
    }

    public static Report process(String input, TableSpec spec, List<String> traceColumns) {
        return process(input, spec, traceColumns, false);
    }

    /**
     * addSchema=true 이고 명세에 SCHEMA.TABLE 로 적힌 테이블이 있으면, 쿼리의 테이블명 앞에 스키마를 붙여 정렬한다.
     * (WITH 이름, 이미 스키마가 붙은 이름, 함수 인자 안의 FROM 은 건드리지 않는다)
     * 원본에 오류가 있거나, 붙인 결과가 해석·검증에 실패하면 원본 그대로 정렬한다.
     */
    /** false 면 원래 쿼리의 주석(줄 주석, 블록 주석, iBatis XML 주석)을 지우고 정렬한다 (힌트는 남긴다). GUI 체크박스가 바꾼다 */
    public static volatile boolean defaultKeepComments = true;

    public static Report process(String input, TableSpec spec, List<String> traceColumns, boolean addSchema) {
        if (defaultKeepComments) {
            return processSchema(input, spec, traceColumns, addSchema);
        }
        // 오류 위치(Line, Column)는 원문 기준이어야 하므로 먼저 원문으로 돌려 오류가 없을 때만 주석을 지운다
        Report base = processSchema(input, spec, traceColumns, addSchema);
        if (base.hasErrors) {
            return base;
        }
        int[] removed = new int[1];
        String stripped = stripComments(input, base.ibatis, removed);
        if (removed[0] == 0) {
            return base;
        }
        Report r = processSchema(stripped, spec, traceColumns, addSchema);
        String note;
        if (r.hasErrors || !r.verified) {
            r = base;
            note = "- [\uACBD\uACE0] \uC8FC\uC11D\uC744 \uC9C0\uC6B0\uBA74 \uD574\uC11D\u00B7\uAC80\uC99D\uC5D0 \uC2E4\uD328\uD574 \uC8FC\uC11D\uC744 \uB0A8\uACA8 \uC815\uB82C\uD588\uC2B5\uB2C8\uB2E4.\n";
        } else {
            // "원래 주석 n개를 지웠습니다(힌트는 남김)."
            note = "\uC6D0\uB798 \uC8FC\uC11D " + removed[0] + "\uAC1C\uB97C \uC9C0\uC6E0\uC2B5\uB2C8\uB2E4(\uD78C\uD2B8\uB294 \uB0A8\uAE40).\n";
            // 경고 위치는 사용자가 넣은 원문 기준 목록으로
            if (!r.issueLog.isEmpty()) {
                r.log = r.log.replace(r.issueLog, base.issueLog);
                r.text = r.text.replace(r.issueLog, base.issueLog);
            }
            r.issues.clear();
            r.issues.addAll(base.issues);
            r.issueLog = base.issueLog;
        }
        r.log = insertAfterFirstLine(r.log, note);
        r.text = insertAfterFirstLine(r.text, note);
        return r;
    }

    /**
     * 원문에서 주석(SQL 줄 주석·블록 주석, iBatis 의 XML 주석 &lt;!-- --&gt;)을 뺀 글을 돌려준다. 힌트·iBatis 자리 표식은 남긴다.
     * iBatis 는 XML 태그·XML 주석·CDATA 표시를 가린 글에서 SQL 주석 위치를 찾는다(태그 속성 안 글자는 건드리지 않는다).
     * XML 주석은 CDATA 밖에 있는 것만 지우고, 그 줄에 주석만 있었으면 줄째 지운다.
     * removed[0] 에 지운 개수.
     */
    static String stripComments(String input, boolean ibatis, int[] removed) {
        String scan = ibatis ? maskXml(input) : input;
        List<int[]> spans = new ArrayList<int[]>(); // {시작, 끝, 0=줄 주석 1=블록 주석 2=XML 주석}
        for (SqlTokenizer.Token t : new SqlTokenizer(scan).run()) {
            if ((t.type == SqlTokenizer.Type.LINE_COMMENT || t.type == SqlTokenizer.Type.BLOCK_COMMENT)
                    && t.end <= input.length() && !t.text.startsWith("/*~")) {
                spans.add(new int[] {t.start, t.end, t.type == SqlTokenizer.Type.BLOCK_COMMENT ? 1 : 0});
            }
        }
        if (ibatis) {
            int i = 0;
            while (i < input.length()) {
                if (input.startsWith("<![CDATA[", i)) {
                    int e = input.indexOf("]]>", i);
                    i = e < 0 ? input.length() : e + 3;
                } else if (input.startsWith("<!--", i)) {
                    int e = input.indexOf("-->", i + 4);
                    if (e < 0) {
                        break;
                    }
                    int st = i;
                    int en = e + 3;
                    int ls = st;
                    while (ls > 0 && (input.charAt(ls - 1) == ' ' || input.charAt(ls - 1) == '\t')) {
                        ls--;
                    }
                    int le = en;
                    while (le < input.length() && (input.charAt(le) == ' ' || input.charAt(le) == '\t' || input.charAt(le) == '\r')) {
                        le++;
                    }
                    // 주석만 있는 줄이면 줄째 (빈 줄을 남기지 않는다)
                    if ((ls == 0 || input.charAt(ls - 1) == '\n') && le < input.length() && input.charAt(le) == '\n') {
                        st = ls;
                        en = le + 1;
                    }
                    spans.add(new int[] {st, en, 2});
                    i = e + 3;
                } else {
                    i++;
                }
            }
            java.util.Collections.sort(spans, new java.util.Comparator<int[]>() {
                public int compare(int[] x, int[] y) {
                    return x[0] - y[0];
                }
            });
        }
        StringBuilder sb = new StringBuilder();
        int at = 0;
        for (int[] sp : spans) {
            if (sp[0] < at) {
                continue;
            }
            sb.append(input, at, sp[0]);
            // 앞뒤 낱말이 붙지 않게 블록·XML 주석 자리는 공백 하나로 (줄 주석 뒤 줄바꿈은 원문에 남아 있다)
            if (sp[2] == 1 || (sp[2] == 2 && input.charAt(sp[1] - 1) != '\n')) {
                sb.append(' ');
            }
            at = sp[1];
            removed[0]++;
        }
        sb.append(input.substring(at));
        return sb.toString();
    }

    private static Report processSchema(String input, TableSpec spec, List<String> traceColumns, boolean addSchema) {
        Report base = processCore(input, spec, traceColumns);
        if (!addSchema || spec == null || !spec.hasSchemas() || base.hasErrors) {
            return base;
        }
        List<String> changes = new ArrayList<String>();
        String withSchema;
        try {
            withSchema = addSchemas(input, base.ibatis, spec, changes);
        } catch (RuntimeException e) {
            return base;
        }
        if (changes.isEmpty() || withSchema.equals(input)) {
            return base;
        }
        Report r = processCore(withSchema, spec, traceColumns);
        String note;
        if (r.hasErrors || !r.verified) {
            r = base;
            note = "- [\uACBD\uACE0] \uC2A4\uD0A4\uB9C8\uB97C \uBD99\uC774\uBA74 \uD574\uC11D\u00B7\uAC80\uC99D\uC5D0 \uC2E4\uD328\uD574 \uC6D0\uBCF8 \uADF8\uB300\uB85C \uC815\uB82C\uD588\uC2B5\uB2C8\uB2E4.\n";
        } else {
            note = "\uc2a4\ud0a4\ub9c8 \ubd99\uc784(\ub4f1\ub85d\ud55c \uc124\uba85 \uae30\uc900): " + summarize(changes) + "\n";
            // 경고 위치(Line, Column)와 입력 칸 표시는 사용자가 넣은 원문 기준이어야 하므로 원문 결과의 목록을 쓴다
            if (!r.issueLog.isEmpty()) {
                r.log = r.log.replace(r.issueLog, base.issueLog);
                r.text = r.text.replace(r.issueLog, base.issueLog);
            }
            r.issues.clear();
            r.issues.addAll(base.issues);
            r.issueLog = base.issueLog;
        }
        r.log = insertAfterFirstLine(r.log, note);
        r.text = insertAfterFirstLine(r.text, note);
        return r;
    }

    private static String insertAfterFirstLine(String s, String line) {
        if (s == null) {
            return line;
        }
        int nl = s.indexOf('\n');
        return nl < 0 ? s + "\n" + line : s.substring(0, nl + 1) + line + s.substring(nl + 1);
    }

    /** "TB_ITEM \u2192 MYAPP.TB_ITEM (2\uacf3), ..." */
    private static String summarize(List<String> changes) {
        java.util.Map<String, Integer> cnt = new java.util.LinkedHashMap<String, Integer>();
        for (String c : changes) {
            cnt.put(c, cnt.containsKey(c) ? cnt.get(c) + 1 : 1);
        }
        StringBuilder sb = new StringBuilder();
        for (java.util.Map.Entry<String, Integer> e : cnt.entrySet()) {
            if (sb.length() > 0) {
                sb.append(", ");
            }
            sb.append(e.getKey());
            if (e.getValue() > 1) {
                sb.append(" (").append(e.getValue()).append("\uACF3)");
            }
        }
        return sb.toString();
    }

    /** 테이블 자리를 정하는 상태 (괄호마다 하나) */
    private static final class SchemaFrame {
        boolean query;   // SELECT 서브쿼리 괄호(또는 맨 바깥)인지. 함수 괄호(EXTRACT(x FROM y) 등)는 false
        boolean inFrom;  // FROM 목록 안(쉼표 다음도 테이블)
    }

    private static final java.util.Set<String> FROM_END = new java.util.HashSet<String>(Arrays.asList(
            "WHERE", "GROUP", "ORDER", "CONNECT", "START", "HAVING", "UNION", "MINUS", "INTERSECT", "EXCEPT", "SELECT",
            "SET", "VALUES", "MODEL", "PIVOT", "UNPIVOT", "WINDOW", "FETCH", "OFFSET", "FOR", "RETURNING", "WHEN"));

    /**
     * 명세의 스키마를 테이블명 앞에 붙인 입력을 만든다. changes 에 "TB \u2192 SCH.TB" 를 담는다.
     * 일반 SQL 은 전체를, iBatis 는 태그 사이 SQL(텍스트·CDATA)만 순서대로 이어 읽어 원문 위치에 끼워 넣는다.
     */
    static String addSchemas(String input, boolean ibatis, TableSpec spec, List<String> changes) {
        List<SqlTokenizer.Token> toks = new ArrayList<SqlTokenizer.Token>();
        List<Integer> base = new ArrayList<Integer>();
        if (ibatis) {
            IbatisFormatter.XNode root = new IbatisFormatter().parse(input, new ArrayList<SqlTokenizer.Issue>());
            collectSqlTokens(root, input, toks, base);
        } else {
            for (SqlTokenizer.Token t : new SqlTokenizer(input).run()) {
                toks.add(t);
                base.add(0);
            }
        }
        // 의미 있는 토큰만 (주석 제외)
        List<SqlTokenizer.Token> sig = new ArrayList<SqlTokenizer.Token>();
        List<Integer> off = new ArrayList<Integer>();
        for (int i = 0; i < toks.size(); i++) {
            SqlTokenizer.Token t = toks.get(i);
            if (t.isComment() || t.type == SqlTokenizer.Type.HINT || t.start < 0) {
                continue;
            }
            sig.add(t);
            off.add(base.get(i) + t.start);
        }
        // WITH 이름(name AS ( ... ) 은 테이블이 아니다
        java.util.Set<String> ctes = new java.util.HashSet<String>();
        for (int i = 0; i + 2 < sig.size(); i++) {
            if (sig.get(i).type == SqlTokenizer.Type.WORD && sig.get(i + 1).is("AS") && sig.get(i + 2).type == SqlTokenizer.Type.LPAREN) {
                ctes.add(sig.get(i).text.toUpperCase(Locale.ROOT));
            }
        }
        List<int[]> ins = new ArrayList<int[]>(); // {offset, sig index}
        List<SchemaFrame> stack = new ArrayList<SchemaFrame>();
        SchemaFrame top = new SchemaFrame();
        top.query = true;
        stack.add(top);
        boolean expect = false;
        for (int i = 0; i < sig.size(); i++) {
            SqlTokenizer.Token t = sig.get(i);
            SqlTokenizer.Token prev = i > 0 ? sig.get(i - 1) : null;
            SqlTokenizer.Token next = i + 1 < sig.size() ? sig.get(i + 1) : null;
            SchemaFrame f = stack.get(stack.size() - 1);
            if (t.type == SqlTokenizer.Type.LPAREN) {
                SchemaFrame nf = new SchemaFrame();
                nf.query = next != null && (next.is("SELECT") || next.is("WITH"));
                stack.add(nf);
                expect = false;
                continue;
            }
            if (t.type == SqlTokenizer.Type.RPAREN) {
                if (stack.size() > 1) {
                    stack.remove(stack.size() - 1);
                }
                expect = false;
                continue;
            }
            if (t.type == SqlTokenizer.Type.SEMICOLON) {
                stack.clear();
                stack.add(top);
                top.inFrom = false;
                expect = false;
                continue;
            }
            if (expect) {
                expect = false;
                if (t.type == SqlTokenizer.Type.WORD && t.text.indexOf('.') < 0
                        && (prev == null || prev.type != SqlTokenizer.Type.DOT)
                        && (next == null || next.type != SqlTokenizer.Type.DOT)) {
                    String name = t.text.toUpperCase(Locale.ROOT);
                    String sch = spec.schemaOf(name);
                    if (sch != null && !ctes.contains(name)) {
                        ins.add(new int[]{off.get(i), i});
                        changes.add(name + " \u2192 " + sch + "." + name);
                    }
                    continue;
                }
            }
            if (t.type == SqlTokenizer.Type.COMMA) {
                expect = f.inFrom;
                continue;
            }
            if (t.type != SqlTokenizer.Type.WORD) {
                continue;
            }
            String w = t.text.toUpperCase(Locale.ROOT);
            if (w.equals("FROM")) {
                if (f.query) {
                    f.inFrom = true;
                    expect = true;
                }
            } else if (w.equals("JOIN") || w.equals("INTO") || w.equals("UPDATE") || w.equals("USING")) {
                expect = f.query;
            } else if (FROM_END.contains(w)) {
                f.inFrom = false;
            }
        }
        StringBuilder sb = new StringBuilder(input);
        for (int k = ins.size() - 1; k >= 0; k--) {
            int[] x = ins.get(k);
            String name = sig.get(x[1]).text;
            String sch = spec.schemaOf(name);
            boolean lower = name.equals(name.toLowerCase(Locale.ROOT));
            sb.insert(x[0], (lower ? sch.toLowerCase(Locale.ROOT) : sch) + ".");
        }
        return sb.toString();
    }

    /** iBatis 문서에서 태그 사이 SQL 토큰을 문서 순서대로 모은다 (base: 토큰 위치를 원문 위치로 옮길 값) */
    private static void collectSqlTokens(IbatisFormatter.XNode n, String src, List<SqlTokenizer.Token> toks, List<Integer> base) {
        if ((n.kind == IbatisFormatter.Kind.TEXT || n.kind == IbatisFormatter.Kind.CDATA) && n.text != null
                && n.start >= 0 && src.startsWith(n.text, n.start)) {
            for (SqlTokenizer.Token t : new SqlTokenizer(n.text).run()) {
                toks.add(t);
                base.add(n.start);
            }
            return;
        }
        for (IbatisFormatter.XNode c : n.children) {
            collectSqlTokens(c, src, toks, base);
        }
    }

    /**
     * 추적 컬럼 하나의 '관련 부분만' 쿼리 트리 마디를 rep.traceSkeleton 에 붙인다.
     * 범위는 축약 쿼리(영향 요소만 남긴 쿼리)와 같다. 축약이 없으면 그 컬럼은 이유 한 줄만 남긴다.
     */
    static void addTraceSkeleton(Report rep, SqlLineage.Result res, TableSpec spec, java.util.Map<SqlTokenizer.Token, Integer> lines) {
        if (rep.traceSkeleton == null) {
            rep.traceSkeleton = new SqlAnalyzer.Node("", 0);
        }
        String col = res.target == null ? "" : res.target;
        SqlAnalyzer.Node n = null;
        if (res.executableQuery != null) {
            try {
                // "메인 쿼리 · 추적 ORDER_AMT"
                n = new SqlAnalyzer(spec, lines == null || lines.isEmpty() ? null : lines)
                        .skeletonOf(res.executableQuery, "메인 쿼리 · 추적 " + col);
            } catch (RuntimeException e) {
                n = null;
            }
        }
        if (n == null) {
            // "추적 X: 관련 부분만 고를 수 없습니다(축약 쿼리를 만들지 못함)"
            n = new SqlAnalyzer.Node("추적 " + col + ": 관련 부분만 고를 수 없습니다(축약 쿼리를 만들지 못함)", 0);
        }
        rep.traceSkeleton.kids.add(n);
    }

    static Report processCore(String input, TableSpec spec, List<String> traceColumns) {
        Report rep = new Report();
        SqlFormatter.Options opt = new SqlFormatter.Options();
        opt.spec = spec;
        SqlFormatter fmt = new SqlFormatter(opt);
        if (spec != null) {
            rep.warnings.addAll(spec.getWarnings());
        }

        // 1. 형식 판별
        rep.ibatis = IbatisFormatter.isIbatis(input);
        SqlParser.Statement traceTarget = null;
        java.util.Map<SqlTokenizer.Token, Integer> traceLines = null; // 추적 대상 토큰 → 정렬 결과 행 번호
        String traceNote = null;
        boolean twinNote = false;

        // 2~4, 6. 오류 감지 → 포매팅(+명세 주석) → 동일성 검증
        if (rep.ibatis) {
            IbatisFormatter ib = new IbatisFormatter(fmt);
            IbatisFormatter.Result r = ib.format(input);
            rep.issues.addAll(r.issues);
            rep.warnings.addAll(r.warnings);
            rep.hasErrors = r.hasErrors;
            rep.verified = r.verified;
            rep.formatted = r.output;
            if (!rep.hasErrors) {
                rep.analysis = analyze(rep, null, null, r.root, spec);
            }
            if (!rep.hasErrors && traceColumns != null && !traceColumns.isEmpty()) {
                String expanded = IbatisFormatter.expandAll(r.root);
                twinNote = IbatisFormatter.hasExclusiveTwins(r.root);
                List<SqlTokenizer.Token> etoks = SqlTokenizer.tokenize(expanded);
                SqlParser p = new SqlParser(etoks);
                List<SqlParser.Statement> sts = p.parseStatements();
                if (!p.hasErrors() && !sts.isEmpty()) {
                    traceTarget = sts.get(0);
                    try {
                        // 쿼리 트리 마디를 클릭하면 정렬 결과로 이동할 수 있게 펼친 토큰과 결과 토큰을 짝짓는다
                        // (추적 대상은 엔티티(&gt; 등)를 바꾸지 않은 펼친 글이므로 결과도 그대로 둔 채 짝짓는다)
                        List<SqlTokenizer.Token> outToks = rep.formatted == null ? new ArrayList<SqlTokenizer.Token>()
                                : codeTokens(SqlTokenizer.tokenize(maskXml(rep.formatted)));
                        traceLines = matchLines(codeTokens(etoks), outToks, new int[1]);
                    } catch (RuntimeException e) {
                        traceLines = null;
                    }
                    traceNote = "\u203B iBatis \uB3D9\uC801 \uC870\uAC74\uC740 \uBAA8\uB450 \uCC38(\uD0DC\uADF8 \uB0B4\uC6A9\uC774 \uBAA8\uB450 \uD3EC\uD568)\uC774\uB77C\uACE0 \uAC00\uC815\uD558\uACE0 \uCD94\uC801\uD588\uC2B5\uB2C8\uB2E4.";
                } else {
                    traceNote = "\u203B \uB3D9\uC801 \uD0DC\uADF8\uB97C \uD3BC\uCE5C SQL \uC744 \uD574\uC11D\uD560 \uC218 \uC5C6\uC5B4 \uCEEC\uB7FC \uCD94\uC801\uC744 \uD558\uC9C0 \uBABB\uD588\uC2B5\uB2C8\uB2E4(\uD655\uC778 \uBD88\uAC00).";
                }
            }
            if (!rep.hasErrors && traceTarget == null) {
                // 추적하지 않을 때도 고르기 목록(결과 컬럼 이름)을 만들 수 있게 펼친 SQL 을 한 번 해석해 둔다
                try {
                    SqlParser p = new SqlParser(SqlTokenizer.tokenize(IbatisFormatter.expandAll(r.root)));
                    List<SqlParser.Statement> sts = p.parseStatements();
                    if (!p.hasErrors() && !sts.isEmpty()) {
                        rep.outputColumns.addAll(SqlLineage.outputNames(sts.get(0)));
                    }
                } catch (RuntimeException ignore) {
                    // 목록을 못 구하면 직접 적는 칸만 쓴다
                }
            }
        } else {
            SqlFormatter.Result r = fmt.format(input);
            rep.issues.addAll(r.issues);
            rep.warnings.addAll(r.warnings);
            rep.hasErrors = r.hasErrors;
            rep.verified = r.verified;
            rep.formatted = r.output;
            if (!rep.hasErrors) {
                rep.analysis = analyze(rep, r.statements, r.outLines, null, spec);
            }
            traceLines = r.outLines;
            for (SqlParser.Statement st : r.statements) {
                if (st.query != null) {
                    traceTarget = st;
                    break;
                }
            }
        }

        if (!rep.hasErrors && traceTarget != null) {
            try {
                rep.outputColumns.addAll(SqlLineage.outputNames(traceTarget));
            } catch (RuntimeException ignore) {
                // 목록을 못 구하면 직접 적는 칸만 쓴다
            }
        }

        // 5. 컬럼 추적
        if (!rep.hasErrors && traceColumns != null) {
            SqlLineage lin = new SqlLineage(spec);
            String extractHead = (rep.ibatis ? "-- iBatis \ub3d9\uc801 \uc870\uac74\uc740 \ubaa8\ub450 \ucc38(\ud0dc\uadf8 \ub0b4\uc6a9\uc774 \ubaa8\ub450 \ud3ec\ud568)\uc774\ub77c\uace0 \uac00\uc815\ud588\uc2b5\ub2c8\ub2e4.\n" : "")
                    + (rep.ibatis && twinNote ? "-- \ub2e8, \ub3d9\uc2dc\uc5d0 \ucc38\uc77c \uc218 \uc5c6\ub294 \ud0dc\uadf8(isEmpty/isNotEmpty, \uac12\uc774 \ub2e4\ub978 isEqual)\ub294 \ud55c\ucabd(\uac12\uc774 \uc788\ub294 \ucabd\u00b7\ucc98\uc74c \uac12)\ub9cc \ub123\uc5c8\uc2b5\ub2c8\ub2e4.\n" : "");
            List<SqlLineage.Result> results = new ArrayList<SqlLineage.Result>();
            for (String col : traceColumns) {
                if (traceTarget == null) {
                    results.add(null);
                    continue;
                }
                SqlLineage.Result res;
                try {
                    res = lin.trace(traceTarget, col);
                } catch (RuntimeException e) {
                    // 추적 내부 오류가 포매팅 결과까지 막지 않도록 이 컬럼만 '확인 불가'로 둔다
                    res = new SqlLineage.Result();
                    res.target = col.toUpperCase();
                    res.message = "\uCEEC\uB7FC \uCD94\uC801 \uC911 \uB0B4\uBD80 \uC624\uB958\uAC00 \uC788\uC5B4 \uCD94\uC801\uD558\uC9C0 \uBABB\uD588\uC2B5\uB2C8\uB2E4(\uD655\uC778 \uBD88\uAC00). \uD3EC\uB9E4\uD305 \uACB0\uACFC\uB294 \uC815\uC0C1\uC785\uB2C8\uB2E4. (" + e + ")";
                }
                results.add(res);
            }
            // 여러 컬럼이면 영향 요소만 남긴 쿼리를 하나로 묶는다 (각 컬럼의 경로·조건 설명은 따로)
            String combined = null;
            List<String> combinedNotes = new ArrayList<String>();
            List<String> combinedCols = new ArrayList<String>();
            if (traceTarget != null && traceColumns.size() > 1) {
                List<SqlLineage.Result> ok = new ArrayList<SqlLineage.Result>();
                for (SqlLineage.Result r : results) {
                    if (r != null && r.message == null && r.itemIndex >= 0 && r.executable != null) {
                        ok.add(r);
                    }
                }
                try {
                    combined = lin.combinedSlice(traceTarget, ok, combinedNotes);
                } catch (RuntimeException e) {
                    combined = null;
                }
                if (combined != null) {
                    java.util.Set<Integer> seen = new java.util.HashSet<Integer>();
                    for (SqlLineage.Result r : ok) {
                        if (seen.add(r.itemIndex)) {
                            r.executableInGroup = true;
                            combinedCols.add(r.target);
                        }
                    }
                }
            }
            for (int k = 0; k < traceColumns.size(); k++) {
                String col = traceColumns.get(k);
                SqlLineage.Result res = results.get(k);
                StringBuilder sb = new StringBuilder();
                if (traceNote != null) {
                    sb.append(traceNote).append('\n');
                }
                if (res == null) {
                    sb.append("\uB300\uC0C1 \uCEEC\uB7FC: ").append(col.toUpperCase()).append('\n')
                            .append("\uCEEC\uB7FC \uCD94\uC801\uC740 SELECT \uBB38\uC5D0\uC11C\uB9CC \uD560 \uC218 \uC788\uC2B5\uB2C8\uB2E4.\n");
                } else {
                    sb.append(res.toText());
                    addTraceSkeleton(rep, res, spec, traceLines);
                    String ex = res.executableInGroup ? null : res.extractsOnly();
                    if (ex != null && !ex.trim().isEmpty()) {
                        rep.traceExtracts.add("-- \uCD94\uC801 \uCEEC\uB7FC: " + col.toUpperCase() + "\n" + extractHead + ex);
                    }
                }
                rep.traces.add(sb.toString());
            }
            if (combined != null) {
                StringBuilder cn = new StringBuilder();
                for (String n : combinedNotes) {
                    cn.append("-- ").append(n).append('\n');
                }
                String names = combinedCols.toString().replace("[", "").replace("]", "");
                // "추적 컬럼 묶음: A, B" + 축약 쿼리 (컬럼 추적 탭 맨 앞)
                rep.traceExtracts.add(0, "-- \uCD94\uC801 \uCEEC\uB7FC \uBB36\uC74C: " + names + "\n" + extractHead + cn + combined + "\n");
                rep.traces.add("\uCD94\uC801 \uCEEC\uB7FC \uBB36\uC74C: " + names + "\n"
                        + "\uC601\uD5A5 \uC694\uC18C\uB9CC \uB0A8\uAE34 \uCFFC\uB9AC(\uCD95\uC57D):\n" + cn + combined + "\n");
            }
            // 어느 컬럼도 관련 부분을 고르지 못했으면 전체 트리를 그대로 보인다
            boolean any = false;
            if (rep.traceSkeleton != null) {
                for (SqlAnalyzer.Node k : rep.traceSkeleton.kids) {
                    any |= !k.kids.isEmpty();
                }
            }
            if (!any) {
                rep.traceSkeleton = null;
            }
        }

        // 출력 조립
        Collections.sort(rep.issues, new Comparator<SqlTokenizer.Issue>() {
            public int compare(SqlTokenizer.Issue a, SqlTokenizer.Issue b) {
                if (a.warning != b.warning) {
                    return a.warning ? 1 : -1;
                }
                return a.line != b.line ? a.line - b.line : a.col - b.col;
            }
        });
        // 로그(입력 유형·오류·경고·검증 상태)와 포매팅 결과를 따로 조립한다.
        // GUI 는 rep.log 를 로그 창에, 결과 쿼리를 결과 창에 나눠 띄운다.
        StringBuilder log = new StringBuilder();
        log.append("\uC785\uB825 \uCFFC\uB9AC \uC720\uD615: ").append(rep.ibatis ? "iBatis" : "Oracle SQL").append('\n');
        int issueStart = log.length();
        log.append("\uC624\uB958 \uAC10\uC9C0 \uACB0\uACFC:\n");
        boolean anyError = false;
        for (SqlTokenizer.Issue i : rep.issues) {
            if (!i.warning) {
                log.append("- Line ").append(i.line).append(", Column ").append(i.col).append(": ").append(i.message).append('\n');
                appendLocation(log, input, i.line, i.col);
                anyError = true;
            }
        }
        if (!anyError) {
            log.append("- \uC624\uB958 \uC5C6\uC74C\n");
        }
        for (SqlTokenizer.Issue i : rep.issues) {
            if (i.warning) {
                log.append("- [\uACBD\uACE0] Line ").append(i.line).append(", Column ").append(i.col).append(": ").append(i.message).append('\n');
                appendLocation(log, input, i.line, i.col);
            }
        }
        rep.issueLog = log.substring(issueStart);
        // 6. 동일성 검증 실패 경고 (성공하면 따로 표시하지 않는다)
        for (String w : rep.warnings) {
            log.append("- [\uACBD\uACE0] ").append(w).append('\n');
        }
        // 여기까지(입력 유형 + 오류/경고 목록)가 통합 출력(rep.text)과 공통인 부분.
        // 검증 상태 요약(아래 → 줄)은 GUI 로그 창에만 넣고, rep.text 에는 넣지 않아
        // 요구사항 문서의 출력 형식을 그대로 유지한다.
        String commonStr = log.toString();
        // 검증 상태 한 줄 요약
        if (rep.hasErrors) {
            log.append("\u2192 \uC624\uB958\uAC00 \uC788\uC5B4 \uD3EC\uB9E4\uD305\uD558\uC9C0 \uC54A\uC558\uC2B5\uB2C8\uB2E4. \uC704 \uC704\uCE58\uB97C \uC218\uC815\uD55C \uB4A4 \uB2E4\uC2DC \uC2E4\uD589\uD558\uC138\uC694.\n");
        } else if (!rep.verified) {
            log.append("\u2192 \uC815\uB82C \uC804\uD6C4 \uD1A0\uD070\uC774 \uB2EC\uB77C \uC6D0\uBCF8\uC744 \uADF8\uB300\uB85C \uB450\uC5C8\uC2B5\uB2C8\uB2E4.\n");
        } else {
            log.append("\u2192 \uB3D9\uC77C\uC131 \uAC80\uC99D \uD1B5\uACFC (\uACF5\uBC31\u00B7\uC904\uBC14\uAFC8\uC744 \uBE80 \uD1A0\uD070\uC774 \uC6D0\uBCF8\uACFC \uAC19\uC2B5\uB2C8\uB2E4).\n");
        }
        rep.log = log.toString();

        // 통합 출력(요구사항 출력 형식, 테스트가 확인): 공통 머리말 + 포매팅 결과 + 컬럼 추적 (검증 상태 요약 줄은 제외)
        StringBuilder out = new StringBuilder(commonStr);
        if (rep.hasErrors) {
            out.append("\uD3EC\uB9E4\uD305 \uACB0\uACFC:\n(\uC624\uB958\uAC00 \uC788\uC5B4 \uD3EC\uB9E4\uD305\uD558\uC9C0 \uC54A\uC558\uC2B5\uB2C8\uB2E4. \uC704 \uC704\uCE58\uB97C \uC218\uC815\uD55C \uB4A4 \uB2E4\uC2DC \uC2E4\uD589\uD558\uC138\uC694.)\n");
            rep.text = out.toString();
            return rep;
        }
        out.append("\uD3EC\uB9E4\uD305 \uACB0\uACFC:\n").append(rep.formatted).append('\n');
        for (String t : rep.traces) {
            out.append("\n[\uCEEC\uB7FC \uCD94\uC801 \uACB0\uACFC]\n").append(t);
        }
        rep.text = out.toString();
        return rep;
    }

    /**
     * 오류 위치를 눈으로 짚을 수 있게, 해당 줄의 일부를 발췌하고 그 아래에 ^ 로 열을 가리킨다.
     * 줄이 길면 오류 지점 앞뒤만 잘라서 보여 준다. (한글 폭은 고려하지 않으므로 ^ 가 1~2칸 어긋날 수 있다)
     */
    static boolean isWide(char c) {
        return (c >= 0x1100 && c <= 0x115F) || (c >= 0x2E80 && c <= 0xA4CF) || (c >= 0xAC00 && c <= 0xD7A3)
                || (c >= 0xF900 && c <= 0xFAFF) || (c >= 0xFE30 && c <= 0xFE4F) || (c >= 0xFF00 && c <= 0xFF60)
                || (c >= 0xFFE0 && c <= 0xFFE6);
    }

    static void appendLocation(StringBuilder out, String src, int line, int col) {
        if (src == null || line < 1 || col < 1) {
            return;
        }
        String[] lines = src.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
        if (line > lines.length) {
            return;
        }
        String text = lines[line - 1];
        int idx = Math.min(col - 1, text.length());
        int before = 50, after = 20;
        int start = Math.max(0, idx - before);
        int end = Math.min(text.length(), idx + after);
        // 낱말·숫자 중간에서 자르지 않도록 앞뒤로 최대 15글자까지 공백 경계를 찾는다
        for (int k = 0; k < 15 && start > 0 && !Character.isWhitespace(text.charAt(start - 1)); k++) {
            start--;
        }
        for (int k = 0; k < 15 && end < text.length() && !Character.isWhitespace(text.charAt(end)); k++) {
            end++;
        }
        String prefix = start > 0 ? "... " : "";
        String suffix = end < text.length() ? " ..." : "";
        // 탭은 폭이 들쭉날쭉하므로 공백으로 바꿔 ^ 위치가 맞게 한다.
        String body = text.substring(start, end).replace('\t', ' ');
        String snippet = prefix + body + suffix;
        // 한글 등 전각 글자는 고정폭 글꼴에서 두 칸을 차지하므로 캐럿 앞 공백도 두 칸씩 센다.
        int caret = prefix.length();
        for (int i = start; i < idx; i++) {
            caret += isWide(text.charAt(i)) ? 2 : 1;
        }
        StringBuilder bar = new StringBuilder();
        for (int i = 0; i < caret; i++) {
            bar.append(' ');
        }
        // 왼쪽에 줄 번호를 붙인다. 캐럿(^) 줄은 번호 자리를 공백으로 채워 폭을 맞춘다.
        String num = Integer.toString(line);
        String gutter = num + " | ";
        StringBuilder blank = new StringBuilder();
        for (int i = 0; i < num.length(); i++) {
            blank.append(' ');
        }
        blank.append(" | ");
        out.append(gutter).append(snippet).append('\n');
        out.append(blank).append(bar).append("^\n");
    }

    // =====================================================================
    // 바인드 값 채우기: #x# / $x$ / :x / #{x} 자리에 값을 넣어 바로 실행할 SQL 을 만든다
    // =====================================================================

    /**
     * 압축 보기: 정렬 결과의 공백을 줄이고 한 줄을 maxChars 글자 이하로 끊는다 (복붙용).
     * 문자열·따옴표 식별자·주석은 그대로 옮기고, '--' 주석 뒤에서는 반드시 줄을 바꾼다.
     * 끊는 자리는 원래 공백이 있던 곳뿐이다. 끝에 토큰 비교(요구사항 5)로 같은지 확인하고,
     * 다르면 받은 글을 그대로 돌려준다.
     */
    static final class Compressor {
        static final int DEFAULT_CHARS = 1000;
        static final int MIN_CHARS = 80;

        static final class Result {
            String text;
            int lines;
            /** 가장 긴 줄의 글자 수 */
            int longest;
            /** maxChars 를 넘는 줄 수 (문자열·주석처럼 끊을 수 없는 덩어리가 길 때) */
            int over;
            /** 토큰 비교 통과. false 면 text 는 받은 글 그대로 */
            boolean verified;
        }

        static Result compress(String text, int maxChars) {
            if (maxChars < MIN_CHARS) {
                maxChars = MIN_CHARS;
            }
            List<String> segs = new ArrayList<String>();   // null = 반드시 줄바꿈
            StringBuilder cur = new StringBuilder();
            int n = text.length();
            int i = 0;
            boolean pendingSpace = false;
            boolean xml = IbatisFormatter.isIbatis(text);
            boolean inCdata = false;
            while (i < n) {
                char c = text.charAt(i);
                if (Character.isWhitespace(c)) {
                    pendingSpace = true;
                    i++;
                    continue;
                }
                // 줄에 '/' 하나만 있으면 문장 구분(SQL*Plus)이므로 그 줄을 그대로 둔다
                if (c == '/' && aloneOnLine(text, i)) {
                    if (cur.length() > 0) {
                        segs.add(cur.toString());
                        cur.setLength(0);
                    }
                    segs.add(null);
                    segs.add("/");
                    segs.add(null);
                    pendingSpace = false;
                    i++;
                    continue;
                }
                int end = verbatimEnd(text, i);
                boolean forceBreak = false;
                if (xml && end < 0) {
                    if (!inCdata && text.startsWith("<![CDATA[", i)) {
                        inCdata = true;
                        end = i + 9;
                    } else if (inCdata && text.startsWith("]]>", i)) {
                        inCdata = false;
                        end = i + 3;
                    } else if (!inCdata) {
                        end = tagEnd(text, i);   // iBatis 태그는 안에서 끊지 않는다
                    }
                }
                if (end < 0) {
                    end = i + 1;
                } else {
                    forceBreak = text.startsWith("--", i) || text.startsWith("<!--", i);
                }
                if (pendingSpace) {
                    char last = cur.length() > 0 ? cur.charAt(cur.length() - 1) : ' ';
                    boolean glue = last == '(' || c == ')' || c == ',';
                    if (!glue && cur.length() > 0) {
                        segs.add(cur.toString());
                        cur.setLength(0);
                    }
                    pendingSpace = false;
                }
                cur.append(text, i, end);
                i = end;
                if (forceBreak) {
                    segs.add(cur.toString());
                    cur.setLength(0);
                    segs.add(null);
                }
            }
            if (cur.length() > 0) {
                segs.add(cur.toString());
            }
            StringBuilder out = new StringBuilder();
            int lineLen = 0;
            for (String s : segs) {
                if (s == null) {
                    if (out.length() > 0 && lineLen > 0) {
                        out.append('\n');
                        lineLen = 0;
                    }
                    continue;
                }
                int nl = s.indexOf('\n');
                int first = chars(nl < 0 ? s : s.substring(0, nl));
                if (lineLen > 0) {
                    if (lineLen + 1 + first > maxChars) {
                        out.append('\n');
                        lineLen = 0;
                    } else {
                        out.append(' ');
                        lineLen++;
                    }
                }
                out.append(s);
                int lastNl = s.lastIndexOf('\n');
                lineLen = lastNl < 0 ? lineLen + first : chars(s.substring(lastNl + 1));
            }
            while (out.length() > 0 && out.charAt(out.length() - 1) == '\n') {
                out.setLength(out.length() - 1);
            }
            Result r = new Result();
            String packed = out.toString();
            r.verified = SqlTokenizer.verifySame(SqlTokenizer.tokenize(text), SqlTokenizer.tokenize(packed)) == null;
            r.text = r.verified ? packed : text;
            for (String ln : r.text.split("\n", -1)) {
                int c = chars(ln);
                r.lines++;
                r.longest = Math.max(r.longest, c);
                if (c > maxChars) {
                    r.over++;
                }
            }
            return r;
        }

        private static int chars(String s) {
            return s.codePointCount(0, s.length());
        }

        /** i 에서 시작하는 문자열·따옴표 식별자·주석의 끝(다음 위치). 해당 없으면 -1 */
        private static int verbatimEnd(String t, int i) {
            int n = t.length();
            char c = t.charAt(i);
            if (t.startsWith("<!--", i)) {
                int e = t.indexOf("-->", i + 4);
                return e < 0 ? n : e + 3;
            }
            if (t.startsWith("--", i)) {
                int e = t.indexOf('\n', i);
                return e < 0 ? n : e;
            }
            if (t.startsWith("/*", i)) {
                int e = t.indexOf("*/", i + 2);
                return e < 0 ? n : e + 2;
            }
            int q = i;
            if ((c == 'n' || c == 'N') && i + 1 < n && (t.charAt(i + 1) == 'q' || t.charAt(i + 1) == 'Q')) {
                q = i + 1;
            }
            if ((t.charAt(q) == 'q' || t.charAt(q) == 'Q') && q + 2 < n && t.charAt(q + 1) == '\''
                    && !wordChar(t, i - 1)) {
                char open = t.charAt(q + 2);
                char close = open == '[' ? ']' : open == '{' ? '}' : open == '(' ? ')' : open == '<' ? '>' : open;
                int e = t.indexOf(close + "'", q + 3);
                return e < 0 ? n : e + 2;
            }
            if (c == '\'') {
                int k = i + 1;
                while (k < n) {
                    if (t.charAt(k) == '\'') {
                        if (k + 1 < n && t.charAt(k + 1) == '\'') {
                            k += 2;
                            continue;
                        }
                        return k + 1;
                    }
                    k++;
                }
                return n;
            }
            if (c == '"') {
                int e = t.indexOf('"', i + 1);
                return e < 0 ? n : e + 1;
            }
            return -1;
        }

        /** i 의 '/' 가 앞뒤 공백만 있는 줄에 홀로 있는지 */
        private static boolean aloneOnLine(String t, int i) {
            for (int k = i - 1; k >= 0 && t.charAt(k) != '\n'; k--) {
                if (!Character.isWhitespace(t.charAt(k))) {
                    return false;
                }
            }
            for (int k = i + 1; k < t.length() && t.charAt(k) != '\n'; k++) {
                if (!Character.isWhitespace(t.charAt(k))) {
                    return false;
                }
            }
            return true;
        }

        /** i 에서 시작하는 XML 태그(<이름 …>, </이름>, <?…?>, <!DOCTYPE …>)의 끝(다음 위치). 태그가 아니면 -1 */
        private static int tagEnd(String t, int i) {
            if (t.charAt(i) != '<' || i + 1 >= t.length()) {
                return -1;
            }
            char d = t.charAt(i + 1);
            if (!(Character.isLetter(d) || d == '/' || d == '?' || d == '!')) {
                return -1;
            }
            char quote = 0;
            for (int k = i + 1; k < t.length(); k++) {
                char c = t.charAt(k);
                if (quote != 0) {
                    if (c == quote) {
                        quote = 0;
                    }
                } else if (c == '"' || c == '\'') {
                    quote = c;
                } else if (c == '>') {
                    return k + 1;
                } else if (c == '<') {
                    return -1;
                }
            }
            return -1;
        }

        private static boolean wordChar(String t, int k) {
            if (k < 0) {
                return false;
            }
            char c = t.charAt(k);
            return Character.isLetterOrDigit(c) || c == '_' || c == '$' || c == '#';
        }
    }

    /**
     * 바인드 값 채우기. 포매팅과는 따로 쓰는 기능(화면의 '바인드 값' 탭)이다.
     * - iBatis 동적 태그는 넣은 값으로 판단한다: 값이 있으면 isNotEmpty/isNotNull 이 참, iterate 는 쉼표로 나눈 값마다 반복.
     * - 값은 숫자면 그대로, 글자는 '…'(작은따옴표는 두 번), 비우면 NULL. $x$ 는 글자 그대로.
     * - 실행하지 않고 SQL 글자만 만든다. 값은 어디에도 저장하지 않는다.
     */
    static final class Binder {

        /** 채운 결과 */
        static final class Result {
            String sql;            // 값을 채워 정렬한 SQL (정렬하지 못하면 채운 글자 그대로)
            final List<String> notes = new ArrayList<String>();
        }

        private static final java.util.regex.Pattern HASH = java.util.regex.Pattern.compile("#\\{\\s*([A-Za-z_][\\w.\\[\\]]*)[^}]*\\}|#([A-Za-z_][\\w.\\[\\]]*)(?:[:,][^#]*)?#");
        private static final java.util.regex.Pattern DOLLAR = java.util.regex.Pattern.compile("\\$\\{\\s*([A-Za-z_][\\w.]*)[^}]*\\}|\\$([A-Za-z_][\\w.]*)\\$");
        /** 함수 호출·날짜 키워드는 식 그대로 넣는다 (예: TO_DATE('20240101','YYYYMMDD'), SYSDATE) */
        private static final java.util.regex.Pattern EXPR = java.util.regex.Pattern.compile(
                "(?is)[A-Za-z_][\\w.]*\\s*\\(.*\\)|SYSDATE|SYSTIMESTAMP|CURRENT_DATE|CURRENT_TIMESTAMP");
        private static final java.util.regex.Pattern NUMBER = java.util.regex.Pattern.compile("-?\\d+(\\.\\d+)?");
        private static final java.util.Set<String> CONDS = new java.util.HashSet<String>(Arrays.asList(
                "isNull", "isNotNull", "isEmpty", "isNotEmpty", "isPropertyAvailable", "isNotPropertyAvailable",
                "isEqual", "isNotEqual", "isGreaterThan", "isGreaterEqual", "isLessThan", "isLessEqual",
                "isParameterPresent", "isNotParameterPresent"));
        private static final java.util.Set<String> STATEMENTS = new java.util.HashSet<String>(Arrays.asList(
                "select", "insert", "update", "delete", "statement", "procedure"));
        private static final java.util.Set<String> TEST_WORDS = new java.util.HashSet<String>(Arrays.asList(
                "and", "or", "not", "null", "true", "false", "empty", "eq", "neq", "lt", "gt", "lte", "gte"));

        /** 쿼리에 나오는 바인드 변수 이름 (나온 순서, 중복 없이) */
        static List<String> names(String input) {
            java.util.LinkedHashSet<String> out = new java.util.LinkedHashSet<String>();
            if (input == null || input.trim().isEmpty()) {
                return new ArrayList<String>();
            }
            if (IbatisFormatter.isIbatis(input)) {
                IbatisFormatter.XNode root = new IbatisFormatter().parse(input, new ArrayList<SqlTokenizer.Issue>());
                IbatisFormatter.XNode st = statement(root);
                collect(st == null ? root : st, root, out, new java.util.HashSet<String>());
            } else {
                textNames(input, out, true);
            }
            return new ArrayList<String>(out);
        }

        /** 값을 채운 SQL. values 에 없는 이름은 빈 값(NULL)으로 본다 */
        static Result fill(String input, java.util.Map<String, String> values) {
            return fill(input, values, null, false);
        }

        /**
         * 값을 채운 뒤 결과 칸과 같은 길(process)로 정렬한다: 원래 주석 지우기·위치, 등록한 설명, 스키마 붙이기, 별칭표,
         * 키워드·긴 식 설정이 모두 같게 적용된다. 정렬하지 못하면 채운 글자 그대로.
         */
        static Result fill(String input, java.util.Map<String, String> values, TableSpec spec, boolean addSchema) {
            Result r = new Result();
            String raw;
            if (IbatisFormatter.isIbatis(input)) {
                List<SqlTokenizer.Issue> issues = new ArrayList<SqlTokenizer.Issue>();
                IbatisFormatter.XNode root = new IbatisFormatter().parse(input, issues);
                IbatisFormatter.XNode st = statement(root);
                if (st != null && countStatements(root) > 1) {
                    r.notes.add("\uBB38\uC7A5\uC774 \uC5EC\uB7EC \uAC1C\uB77C \uCCAB \uBB38\uC7A5(" + st.name + " id=" + attr(st, "id") + ")\uB9CC \uCC44\uC6E0\uC2B5\uB2C8\uB2E4.");
                }
                raw = render(st == null ? root : st, root, values, r, new java.util.HashSet<String>()).toString();
            } else {
                raw = replaceText(input, values, true, r);
            }
            raw = tidy(raw);
            r.sql = raw;
            try {
                Report fr = process(raw, spec, new ArrayList<String>(), addSchema);
                SqlTokenizer.Issue err = null;
                for (SqlTokenizer.Issue i : fr.issues) {
                    if (!i.warning && err == null) {
                        err = i;
                    }
                }
                if (err != null) {
                    r.notes.add("\uCC44\uC6B4 SQL \uC744 \uC815\uB82C\uD558\uC9C0 \uBABB\uD574 \uADF8\uB300\uB85C \uB461\uB2C8\uB2E4: " + err.message);
                } else if (!fr.hasErrors && fr.verified && fr.formatted != null) {
                    r.sql = fr.formatted;
                }
            } catch (RuntimeException e) {
                // 정렬하지 못하면 채운 글자 그대로
            }
            return r;
        }

        // ---- 이름 모으기 ----

        private static void collect(IbatisFormatter.XNode n, IbatisFormatter.XNode root, java.util.Set<String> out, java.util.Set<String> seen) {
            for (IbatisFormatter.XNode c : n.children) {
                switch (c.kind) {
                    case TEXT:
                        textNames(unescape(c.text), out, false);
                        break;
                    case CDATA:
                        textNames(c.text, out, false);
                        break;
                    case ELEMENT:
                        if ("selectKey".equals(c.name)) {
                            break;
                        }
                        if ("include".equals(c.name)) {
                            String id = attr(c, "refid");
                            IbatisFormatter.XNode frag = id == null ? null : findSql(root, id);
                            if (frag != null && seen.add(id)) {
                                collect(frag, root, out, seen);
                            }
                            break;
                        }
                        String prop = attr(c, "property");
                        if (prop == null && ("foreach".equals(c.name))) {
                            prop = attr(c, "collection");
                        }
                        if (prop != null && !prop.trim().isEmpty()) {
                            out.add(prop.trim());
                        }
                        String cmp = attr(c, "compareProperty");
                        if (cmp != null) {
                            out.add(cmp.trim());
                        }
                        String test = attr(c, "test");
                        if (test != null) {
                            java.util.regex.Matcher m = java.util.regex.Pattern.compile("'[^']*'|\"[^\"]*\"|([A-Za-z_][\\w.]*)").matcher(test);
                            while (m.find()) {
                                if (m.group(1) != null && !TEST_WORDS.contains(m.group(1).toLowerCase(Locale.ROOT))) {
                                    out.add(m.group(1));
                                }
                            }
                        }
                        if ("iterate".equals(c.name) || "foreach".equals(c.name)) {
                            // 반복 안의 #list[]# · #{item} 은 반복 대상 이름으로 이미 넣었다
                            java.util.Set<String> inner = new java.util.LinkedHashSet<String>();
                            collect(c, root, inner, seen);
                            String item = attr(c, "item");
                            for (String x : inner) {
                                String base = x.replaceAll("\\[\\].*$", "");
                                if (prop != null && (base.equals(prop.trim()) || x.startsWith("[]"))) {
                                    continue;
                                }
                                if (item != null && (x.equals(item) || x.startsWith(item + "."))) {
                                    continue;
                                }
                                out.add(x);
                            }
                            break;
                        }
                        collect(c, root, out, seen);
                        break;
                    default:
                        break;
                }
            }
        }

        private static void textNames(String t, java.util.Set<String> out, boolean colon) {
            for (java.util.regex.Pattern p : new java.util.regex.Pattern[]{HASH, DOLLAR}) {
                java.util.regex.Matcher m = p.matcher(t);
                while (m.find()) {
                    String n = m.group(1) != null ? m.group(1) : m.group(2);
                    out.add(n.replaceAll("\\[\\]$", ""));
                }
            }
            if (colon) {
                for (int[] c : colons(t)) {
                    out.add(t.substring(c[0] + 1, c[1]));
                }
            }
        }

        /** 일반 SQL 의 :이름 자리 (문자열·주석 안과 ::, := 는 뺀다) */
        private static List<int[]> colons(String t) {
            List<int[]> out = new ArrayList<int[]>();
            int i = 0, n = t.length();
            while (i < n) {
                char ch = t.charAt(i);
                if (ch == '\'') {
                    int j = i + 1;
                    while (j < n && !(t.charAt(j) == '\'' && (j + 1 >= n || t.charAt(j + 1) != '\''))) {
                        j += t.charAt(j) == '\'' ? 2 : 1;
                    }
                    i = j + 1;
                    continue;
                }
                if (ch == '-' && i + 1 < n && t.charAt(i + 1) == '-') {
                    int j = t.indexOf('\n', i);
                    i = j < 0 ? n : j;
                    continue;
                }
                if (ch == '/' && i + 1 < n && t.charAt(i + 1) == '*') {
                    int j = t.indexOf("*/", i + 2);
                    i = j < 0 ? n : j + 2;
                    continue;
                }
                if (ch == ':' && i + 1 < n && (Character.isLetter(t.charAt(i + 1)) || t.charAt(i + 1) == '_')
                        && (i == 0 || t.charAt(i - 1) != ':')) {
                    int j = i + 1;
                    while (j < n && (Character.isLetterOrDigit(t.charAt(j)) || t.charAt(j) == '_')) {
                        j++;
                    }
                    out.add(new int[]{i, j});
                    i = j;
                    continue;
                }
                i++;
            }
            return out;
        }

        // ---- 채우기 ----

        /** 조각 하나: 앞에 붙일 prepend 와 본문 */
        private static final class Part {
            String prepend;
            StringBuilder body = new StringBuilder();
        }

        private static StringBuilder render(IbatisFormatter.XNode n, IbatisFormatter.XNode root, java.util.Map<String, String> v, Result r, java.util.Set<String> seen) {
            StringBuilder sb = new StringBuilder();
            for (Part p : parts(n, root, v, r, seen)) {
                if (p.prepend != null && p.body.toString().trim().length() > 0) {
                    sb.append(' ').append(p.prepend).append(' ');
                }
                sb.append(p.body);
            }
            return sb;
        }

        /** 자식들을 조각으로. 동적 태그는 참일 때만, prepend 는 조각에 따로 둔다 (dynamic 이 첫 prepend 를 바꿔 쓰도록) */
        private static List<Part> parts(IbatisFormatter.XNode n, IbatisFormatter.XNode root, java.util.Map<String, String> v, Result r, java.util.Set<String> seen) {
            List<Part> out = new ArrayList<Part>();
            for (IbatisFormatter.XNode c : n.children) {
                Part p = new Part();
                switch (c.kind) {
                    case TEXT:
                        p.body.append(replaceText(unescape(c.text), v, false, r));
                        break;
                    case CDATA:
                        p.body.append(replaceText(c.text, v, false, r));
                        break;
                    case ELEMENT:
                        element(c, root, v, r, seen, p);
                        break;
                    default:
                        continue;
                }
                out.add(p);
            }
            return out;
        }

        private static void element(IbatisFormatter.XNode c, IbatisFormatter.XNode root, java.util.Map<String, String> v, Result r, java.util.Set<String> seen, Part p) {
            String name = c.name;
            if ("selectKey".equals(name)) {
                return;
            }
            if ("include".equals(name)) {
                String id = attr(c, "refid");
                IbatisFormatter.XNode frag = id == null ? null : findSql(root, id);
                if (frag == null) {
                    r.notes.add("<include refid=\"" + id + "\"/> \uC758 <sql> \uC870\uAC01\uC774 \uBD99\uC5EC\uB123\uC740 \uBC94\uC704\uC5D0 \uC5C6\uC5B4 \uBE44\uC6CC \uB461\uB2C8\uB2E4.");
                    return;
                }
                if (!seen.add(id)) {
                    return;
                }
                p.body.append(' ').append(render(frag, root, v, r, seen)).append(' ');
                seen.remove(id);
                return;
            }
            p.prepend = attr(c, "prepend");
            if ("dynamic".equals(name)) {
                List<Part> kids = parts(c, root, v, r, seen);
                boolean first = true;
                StringBuilder body = new StringBuilder();
                for (Part k : kids) {
                    boolean has = k.body.toString().trim().length() > 0;
                    if (has && k.prepend != null && !first) {
                        body.append(' ').append(k.prepend).append(' ');
                    }
                    body.append(k.body);
                    if (has && k.prepend != null) {
                        first = false;
                    } else if (has && first && !k.body.toString().trim().isEmpty() && k.prepend == null) {
                        first = false;
                    }
                }
                if (body.toString().trim().isEmpty()) {
                    p.prepend = null;
                }
                p.body.append(' ').append(body).append(' ');
                return;
            }
            if (CONDS.contains(name)) {
                if (cond(c, v)) {
                    p.body.append(' ').append(render(c, root, v, r, seen)).append(' ');
                    if ("true".equals(attr(c, "removeFirstPrepend"))) {
                        // removeFirstPrepend: 첫 조각의 prepend 를 빼고 다시
                        p.body.setLength(0);
                        List<Part> kids = parts(c, root, v, r, seen);
                        boolean done = false;
                        for (Part k : kids) {
                            if (!done && k.body.toString().trim().length() > 0) {
                                k.prepend = null;
                                done = true;
                            }
                            if (k.prepend != null && k.body.toString().trim().length() > 0) {
                                p.body.append(' ').append(k.prepend).append(' ');
                            }
                            p.body.append(k.body);
                        }
                    }
                }
                return;
            }
            if ("iterate".equals(name) || "foreach".equals(name)) {
                boolean my = "foreach".equals(name);
                String prop = attr(c, my ? "collection" : "property");
                String list = prop == null ? null : v.get(prop.trim());
                if (list == null || list.trim().isEmpty()) {
                    r.notes.add(prop + " \uAC12\uC774 \uC5C6\uC5B4 \uBC18\uBCF5(" + name + ")\uC744 \uBE44\uC6E0\uC2B5\uB2C8\uB2E4.");
                    p.prepend = null;
                    return;
                }
                String open = nz(attr(c, "open")), close = nz(attr(c, "close"));
                String conj = nz(attr(c, my ? "separator" : "conjunction"));
                String item = my ? nz(attr(c, "item")) : null;
                String[] items = list.split(",");
                p.body.append(' ').append(open);
                for (int i = 0; i < items.length; i++) {
                    java.util.Map<String, String> vi = new java.util.HashMap<String, String>(v);
                    String it = items[i].trim();
                    if (prop != null) {
                        vi.put(prop.trim() + "[]", it);
                    }
                    if (item != null && !item.isEmpty()) {
                        vi.put(item, it);
                    }
                    if (i > 0) {
                        p.body.append(conj);
                    }
                    p.body.append(render(c, root, vi, r, seen).toString().trim());
                }
                p.body.append(close).append(' ');
                return;
            }
            if ("if".equals(name)) {
                if (test(attr(c, "test"), v)) {
                    p.body.append(' ').append(render(c, root, v, r, seen)).append(' ');
                }
                p.prepend = null;
                return;
            }
            if ("choose".equals(name)) {
                for (IbatisFormatter.XNode w : c.children) {
                    if (w.kind != IbatisFormatter.Kind.ELEMENT) {
                        continue;
                    }
                    if ("otherwise".equals(w.name) || ("when".equals(w.name) && test(attr(w, "test"), v))) {
                        p.body.append(' ').append(render(w, root, v, r, seen)).append(' ');
                        break;
                    }
                }
                p.prepend = null;
                return;
            }
            if ("where".equals(name) || "set".equals(name) || "trim".equals(name)) {
                String body = render(c, root, v, r, seen).toString().trim();
                String prefix = "where".equals(name) ? "WHERE" : "set".equals(name) ? "SET" : nz(attr(c, "prefix"));
                String pre = "where".equals(name) ? "AND |OR " : nz(attr(c, "prefixOverrides"));
                String suf = "set".equals(name) ? "," : nz(attr(c, "suffixOverrides"));
                for (String o : pre.split("\\|")) {
                    if (!o.trim().isEmpty() && body.toUpperCase(Locale.ROOT).startsWith(o.trim().toUpperCase(Locale.ROOT))
                            && (body.length() == o.trim().length() || !Character.isLetterOrDigit(body.charAt(o.trim().length())))) {
                        body = body.substring(o.trim().length()).trim();
                        break;
                    }
                }
                for (String o : suf.split("\\|")) {
                    if (!o.trim().isEmpty() && body.toUpperCase(Locale.ROOT).endsWith(o.trim().toUpperCase(Locale.ROOT))) {
                        body = body.substring(0, body.length() - o.trim().length()).trim();
                        break;
                    }
                }
                if (!body.isEmpty()) {
                    p.body.append(' ').append(prefix).append(' ').append(body).append(' ').append(nz(attr(c, "suffix"))).append(' ');
                }
                p.prepend = null;
                return;
            }
            // 그 밖의 태그(문장 태그 등)는 안쪽만
            p.body.append(' ').append(render(c, root, v, r, seen)).append(' ');
        }

        /** iBatis 조건 태그 판단 (빈 칸은 값 없음 = null 로 본다) */
        private static boolean cond(IbatisFormatter.XNode c, java.util.Map<String, String> v) {
            String prop = nz(attr(c, "property")).trim();
            String val = v.get(prop);
            boolean has = val != null && !val.trim().isEmpty();
            String n = c.name;
            if ("isNotEmpty".equals(n) || "isNotNull".equals(n) || "isPropertyAvailable".equals(n)) {
                return has;
            }
            if ("isEmpty".equals(n) || "isNull".equals(n) || "isNotPropertyAvailable".equals(n)) {
                return !has;
            }
            if ("isParameterPresent".equals(n)) {
                return true;
            }
            if ("isNotParameterPresent".equals(n)) {
                return false;
            }
            String other = attr(c, "compareProperty") != null ? v.get(attr(c, "compareProperty").trim()) : attr(c, "compareValue");
            int cmp = compare(val, other);
            if ("isEqual".equals(n)) {
                return has && cmp == 0;
            }
            if ("isNotEqual".equals(n)) {
                return !has || cmp != 0;
            }
            if (!has) {
                return false;
            }
            if ("isGreaterThan".equals(n)) {
                return cmp > 0;
            }
            if ("isGreaterEqual".equals(n)) {
                return cmp >= 0;
            }
            if ("isLessThan".equals(n)) {
                return cmp < 0;
            }
            return cmp <= 0; // isLessEqual
        }

        private static int compare(String a, String b) {
            a = unquote(a == null ? "" : a.trim());
            b = unquote(b == null ? "" : b.trim());
            if (NUMBER.matcher(a).matches() && NUMBER.matcher(b).matches()) {
                return new java.math.BigDecimal(a).compareTo(new java.math.BigDecimal(b));
            }
            return a.compareTo(b);
        }

        /** MyBatis test 식: and/or 로 이은 'x != null', "x != ''", 'x == 값' 정도만 판단한다 */
        static boolean test(String expr, java.util.Map<String, String> v) {
            if (expr == null) {
                return false;
            }
            for (String or : expr.split("(?i)\\s+or\\s+|\\|\\|")) {
                boolean all = true;
                for (String and : or.split("(?i)\\s+and\\s+|&&")) {
                    if (!atom(and.trim(), v)) {
                        all = false;
                        break;
                    }
                }
                if (all) {
                    return true;
                }
            }
            return false;
        }

        private static boolean atom(String a, java.util.Map<String, String> v) {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\(?\\s*([A-Za-z_][\\w.]*)\\s*(!=|==|<>|>=|<=|>|<|\\bneq\\b|\\beq\\b)\\s*(.+?)\\s*\\)?$").matcher(a);
            if (!m.find()) {
                java.util.regex.Matcher one = java.util.regex.Pattern.compile("^\\(?\\s*([A-Za-z_][\\w.]*)\\s*\\)?$").matcher(a);
                if (one.find()) {
                    String x = v.get(one.group(1));
                    return x != null && !x.trim().isEmpty() && !"false".equalsIgnoreCase(x.trim());
                }
                return true; // 모르는 식은 참으로 (조건을 넣은 쿼리 쪽을 보여 준다)
            }
            String val = v.get(m.group(1));
            boolean has = val != null && !val.trim().isEmpty();
            String op = m.group(2), rhs = m.group(3).trim();
            boolean ne = op.equals("!=") || op.equals("<>") || op.equalsIgnoreCase("neq");
            if (rhs.equalsIgnoreCase("null") || rhs.equals("''") || rhs.equals("\"\"")) {
                return ne ? has : !has;
            }
            if (!has) {
                return ne;
            }
            int c = compare(val, rhs);
            if (op.equals("==") || op.equalsIgnoreCase("eq")) {
                return c == 0;
            }
            if (ne) {
                return c != 0;
            }
            if (op.equals(">")) {
                return c > 0;
            }
            if (op.equals(">=")) {
                return c >= 0;
            }
            if (op.equals("<")) {
                return c < 0;
            }
            return c <= 0;
        }

        /** 글자 안의 #x# · $x$ (· 일반 SQL 이면 :x) 를 값으로 */
        private static String replaceText(String t, java.util.Map<String, String> v, boolean colon, Result r) {
            StringBuffer sb = new StringBuffer();
            java.util.regex.Matcher m = HASH.matcher(t);
            while (m.find()) {
                String n = m.group(1) != null ? m.group(1) : m.group(2);
                m.appendReplacement(sb, java.util.regex.Matcher.quoteReplacement(literal(lookup(v, n))));
            }
            m.appendTail(sb);
            t = sb.toString();
            sb = new StringBuffer();
            m = DOLLAR.matcher(t);
            while (m.find()) {
                String n = m.group(1) != null ? m.group(1) : m.group(2);
                String val = lookup(v, n);
                if (val == null || val.trim().isEmpty()) {
                    r.notes.add("$" + n + "$ \uAC12\uC774 \uC5C6\uC5B4 \uBE48\uCE78\uC73C\uB85C \uB461\uB2C8\uB2E4 ($ \uC790\uB9AC\uB294 \uAE00\uC790 \uADF8\uB300\uB85C \uB4E4\uC5B4\uAC11\uB2C8\uB2E4).");
                }
                m.appendReplacement(sb, java.util.regex.Matcher.quoteReplacement(val == null ? "" : val));
            }
            m.appendTail(sb);
            t = sb.toString();
            if (colon) {
                StringBuilder o = new StringBuilder();
                int last = 0;
                for (int[] c : colons(t)) {
                    o.append(t, last, c[0]).append(literal(lookup(v, t.substring(c[0] + 1, c[1]))));
                    last = c[1];
                }
                o.append(t.substring(last));
                t = o.toString();
            }
            return t;
        }

        private static String lookup(java.util.Map<String, String> v, String n) {
            String x = v.get(n);
            if (x == null && n.endsWith("[]")) {
                x = v.get(n);
            }
            if (x == null && n.contains("[]")) {
                x = v.get(n.substring(0, n.indexOf("[]") + 2));
            }
            return x;
        }

        /** 값 하나를 SQL 글자로: 빈 값 NULL, 숫자 그대로, 이미 '…' 면 그대로, 나머지는 '…' */
        static String literal(String val) {
            if (val == null || val.trim().isEmpty()) {
                return "NULL";
            }
            String t = val.trim();
            boolean leadingZero = t.length() > 1 && t.startsWith("0") && t.charAt(1) != '.';
            if (t.equalsIgnoreCase("null") || (NUMBER.matcher(t).matches() && !leadingZero)
                    || (t.length() >= 2 && t.startsWith("'") && t.endsWith("'"))
                    || EXPR.matcher(t).matches()) {
                return t;
            }
            return "'" + t.replace("'", "''") + "'";
        }

        private static String unquote(String s) {
            if (s.length() >= 2 && (s.startsWith("'") && s.endsWith("'") || s.startsWith("\"") && s.endsWith("\""))) {
                return s.substring(1, s.length() - 1);
            }
            return s;
        }

        // ---- 도움 ----

        private static IbatisFormatter.XNode statement(IbatisFormatter.XNode n) {
            for (IbatisFormatter.XNode c : n.children) {
                if (c.kind != IbatisFormatter.Kind.ELEMENT) {
                    continue;
                }
                if (STATEMENTS.contains(c.name)) {
                    return c;
                }
                IbatisFormatter.XNode in = statement(c);
                if (in != null) {
                    return in;
                }
            }
            return null;
        }

        private static int countStatements(IbatisFormatter.XNode n) {
            int k = 0;
            for (IbatisFormatter.XNode c : n.children) {
                if (c.kind == IbatisFormatter.Kind.ELEMENT) {
                    k += STATEMENTS.contains(c.name) ? 1 : countStatements(c);
                }
            }
            return k;
        }

        private static IbatisFormatter.XNode findSql(IbatisFormatter.XNode n, String id) {
            for (IbatisFormatter.XNode c : n.children) {
                if (c.kind != IbatisFormatter.Kind.ELEMENT) {
                    continue;
                }
                if ("sql".equals(c.name) && (id.equals(attr(c, "id")) || id.endsWith("." + attr(c, "id")))) {
                    return c;
                }
                IbatisFormatter.XNode in = findSql(c, id);
                if (in != null) {
                    return in;
                }
            }
            return null;
        }

        static String attr(IbatisFormatter.XNode n, String name) {
            for (IbatisFormatter.Attr a : n.attrs) {
                if (a.name.equals(name)) {
                    return a.value;
                }
            }
            return null;
        }

        private static String nz(String s) {
            return s == null ? "" : s;
        }

        private static String unescape(String t) {
            return t.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&");
        }

        /** 빈 줄·줄 끝 공백 정리 (내용은 그대로) */
        private static String tidy(String s) {
            StringBuilder sb = new StringBuilder();
            for (String ln : s.split("\n", -1)) {
                String t = ln.replaceAll("\\s+$", "");
                if (t.trim().isEmpty()) {
                    continue;
                }
                sb.append(t).append('\n');
            }
            return sb.toString().trim();
        }
    }
}
