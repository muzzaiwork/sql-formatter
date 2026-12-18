import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 구조·조인 분석 (DB 접속 없이 AST 만으로)
 *
 * 1) 구조 개요: WITH 블록, 메인 쿼리, UNION 갈래, 인라인 뷰, 서브쿼리를 깊이별 트리로 보여 준다.
 *    정렬 결과의 몇 번째 줄에서 시작하는지(행 번호)를 함께 적어 GUI 에서 바로 이동할 수 있게 한다.
 * 2) 조인 요약표: 블록마다 FROM 항목(별칭·테이블·명세 설명), 조인 종류, 조인 조건을 표로 보여 준다.
 * 3) 조인 위험 감지 (정적으로 확신할 수 있을 때만 경고, 애매하면 경고하지 않는다)
 *    - 다른 테이블과 이어지는 조인 조건이 없는 FROM 항목 (카테시안 곱 의심)
 *    - (+) 아우터 조인 테이블의 조건 중 (+) 가 빠진 조건 (일반 조인처럼 동작)
 *    - LEFT JOIN 한 테이블을 WHERE 에서 거르는 조건 (INNER JOIN 처럼 동작)
 *    - ON 조건에 조인 대상 테이블의 컬럼이 없음
 *    - 같은 테이블을 여러 번 사용 (참고)
 */
public class SqlAnalyzer {

    /** 분석 결과 한 줄. line 은 정렬 결과에서의 행 번호(1부터, 없으면 0) */
    public static class Line {
        public final String text;
        public final int line;
        public final boolean risk;

        Line(String text, int line, boolean risk) {
            this.text = text;
            this.line = line;
            this.risk = risk;
        }
    }

    /** 쿼리 트리의 마디. line 은 정렬 결과의 행 번호(없으면 0) */
    public static class Node {
        public final String text;
        public final int line;
        /** 처음에 접어 둘 마디 (조건 목록처럼 길기만 한 것) */
        public boolean collapsed;
        public final List<Node> kids = new ArrayList<Node>();

        public Node(String text, int line) {
            this.text = text;
            this.line = line;
        }

        Node add(Node k) {
            kids.add(k);
            return k;
        }

        public String toString() {
            return text;
        }

        /** 글자 트리 (├ └ │) */
        public String toTree() {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < kids.size(); i++) {
                if (i > 0) {
                    sb.append('\n');
                }
                kids.get(i).tree(sb, "", true, true);
            }
            return sb.toString();
        }

        private void tree(StringBuilder sb, String pre, boolean last, boolean top) {
            sb.append(top ? "" : pre + (last ? "\u2514 " : "\u251c ")).append(text).append('\n');
            String np = top ? "" : pre + (last ? "   " : "\u2502  ");
            for (int i = 0; i < kids.size(); i++) {
                kids.get(i).tree(sb, np, i == kids.size() - 1, false);
            }
        }
    }

    public static class Result {
        public final List<Line> lines = new ArrayList<Line>();
        /** 쿼리 트리: 자식 하나가 문장 하나 */
        public final Node skeleton = new Node("", 0);
        public int riskCount;
        public int blockCount;
        public int tableCount;

        public String toText() {
            StringBuilder sb = new StringBuilder();
            for (Line l : lines) {
                sb.append(l.text).append('\n');
            }
            return sb.toString();
        }
    }

    private final TableSpec spec;
    private final Map<SqlTokenizer.Token, Integer> outLines;
    private final SqlFormatter exprFmt = new SqlFormatter();
    private Result res;
    private final Set<String> cteNames = new HashSet<String>();
    private final Map<String, SqlParser.QueryNode> cteBodies = new HashMap<String, SqlParser.QueryNode>();

    /**
     * @param spec     테이블 명세 (없으면 null)
     * @param outLines 원본 토큰 → 정렬 결과 행 번호 (없으면 null: 행 번호 생략)
     */
    public SqlAnalyzer(TableSpec spec, Map<SqlTokenizer.Token, Integer> outLines) {
        this.spec = spec;
        this.outLines = outLines;
    }

    public Result analyze(List<SqlParser.Statement> sts) {
        res = new Result();
        int n = 0;
        for (SqlParser.Statement st : sts) {
            if (st.kind == SqlParser.StmtKind.RAW || st.kind == SqlParser.StmtKind.FRAGMENT) {
                continue;
            }
            n++;
        }
        int idx = 0;
        for (SqlParser.Statement st : sts) {
            if (st.kind == SqlParser.StmtKind.RAW || st.kind == SqlParser.StmtKind.FRAGMENT) {
                continue;
            }
            idx++;
            String prefix = n > 1 ? "[\ubb38\uc7a5 " + idx + "] " : "";
            if (idx > 1) {
                add("", 0, false);
            }
            statement(st, prefix);
            try {
                skStatement(st, prefix, res.skeleton);
            } catch (RuntimeException ex) {
                res.skeleton.add(new Node(prefix + "\ucffc\ub9ac \ud2b8\ub9ac\ub97c \ub9cc\ub4e4\uc9c0 \ubabb\ud588\uc2b5\ub2c8\ub2e4: " + ex, 0));
            }
        }
        if (res.lines.isEmpty()) {
            add("\ubd84\uc11d\ud560 SELECT/INSERT/UPDATE/DELETE/MERGE \ubb38\uc774 \uc5c6\uc2b5\ub2c8\ub2e4.", 0, false);
        }
        List<Line> body = new ArrayList<Line>(res.lines);
        res.lines.clear();
        String head = "\ube14\ub85d " + res.blockCount + "\uac1c \u00b7 FROM \ud56d\ubaa9 " + res.tableCount + "\uac1c \u00b7 "
                + (res.riskCount == 0 ? "\uc870\uc778 \uc704\ud5d8 \uc5c6\uc74c" : "\u25b2 \uc870\uc778 \uc704\ud5d8 " + res.riskCount + "\uac74");
        add(head, 0, false);
        if (outLines != null) {
            add("(\ud589 \ubc88\ud638\ub294 \ud3ec\ub9e4\ud305 \uacb0\uacfc\uc758 \uc904 \ubc88\ud638\uc785\ub2c8\ub2e4. GUI \uc5d0\uc11c\ub294 \uc904\uc744 \ud074\ub9ad\ud558\uba74 \uadf8 \uc704\uce58\ub85c \uc774\ub3d9\ud569\ub2c8\ub2e4.)", 0, false);
        }
        add("", 0, false);
        res.lines.addAll(body);
        return res;
    }

    // =====================================================================
    // 구조 순회
    // =====================================================================

    private void statement(SqlParser.Statement st, String prefix) {
        switch (st.kind) {
            case QUERY:
                query(st.query, prefix + "\uba54\uc778 \ucffc\ub9ac", 0);
                break;
            case INSERT:
                header(prefix + "INSERT " + targetText(st), st.verbTok, 0, null);
                if (st.query != null) {
                    query(st.query, "INSERT \uc758 SELECT", 1);
                } else if (st.values != null) {
                    subqueries(groupExpr(st.values), "VALUES", 1);
                }
                break;
            case UPDATE:
            case DELETE:
                header(prefix + st.verbTok.display().toUpperCase() + " " + targetText(st), st.verbTok, 0, null);
                if (st.block != null) {
                    for (SqlParser.Clause c : st.block.clauses) {
                        clauseSubqueries(c, 1);
                    }
                }
                break;
            case MERGE:
                header(prefix + "MERGE " + targetText(st), st.verbTok, 0, null);
                subqueries(st.source, "USING", 1);
                break;
            default:
                break;
        }
    }

    private void query(SqlParser.QueryNode q, String label, int level) {
        if (q == null) {
            return;
        }
        if (q.with != null) {
            for (SqlParser.Cte c : q.with.ctes) {
                cteNames.add(SqlParser.identName(c.name));
                if (c.body != null && c.body.query != null) {
                    cteBodies.put(SqlParser.identName(c.name), c.body.query);
                }
            }
            for (SqlParser.Cte c : q.with.ctes) {
                if (c.body != null && c.body.query != null) {
                    query(c.body.query, "WITH " + c.name.display().toUpperCase(), level);
                }
            }
        }
        int nb = q.branches.size();
        for (int i = 0; i < nb; i++) {
            Object b = q.branches.get(i);
            String l = nb > 1 ? label + " \u00b7 " + setOpText(q, i) + "\uac08\ub798 " + (i + 1) : label;
            if (b instanceof SqlParser.SelectBlock) {
                block((SqlParser.SelectBlock) b, l, level);
            } else if (((SqlParser.GroupNode) b).query != null) {
                query(((SqlParser.GroupNode) b).query, l, level);
            }
        }
    }

    private static String setOpText(SqlParser.QueryNode q, int i) {
        if (i == 0 || i - 1 >= q.setOps.size()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (SqlTokenizer.Token t : q.setOps.get(i - 1)) {
            sb.append(t.upper()).append(' ');
        }
        return sb.toString();
    }

    private void block(SqlParser.SelectBlock blk, String label, int level) {
        res.blockCount++;
        SqlParser.Clause from = blk.get(SqlParser.ClauseKind.FROM);
        SqlParser.Clause where = blk.get(SqlParser.ClauseKind.WHERE);
        List<String> facts = new ArrayList<String>();
        if (from != null) {
            facts.add("FROM " + from.from.size());
        }
        if (where != null) {
            facts.add("WHERE \uc870\uac74 " + topLevelAnd(where.cond).size());
        }
        if (blk.get(SqlParser.ClauseKind.GROUP_BY) != null) {
            facts.add("GROUP BY");
        }
        if (blk.get(SqlParser.ClauseKind.CONNECT_BY) != null) {
            facts.add("CONNECT BY");
        }
        for (SqlTokenizer.Token t : blk.quantifier) {
            if (t.is("DISTINCT") || t.is("UNIQUE")) {
                facts.add("DISTINCT");
            }
        }
        header(label, blk.selectTok, level, facts);
        if (from != null) {
            joins(blk, from, where, level);
        }
        // 하위: 스칼라 서브쿼리 → FROM 의 인라인 뷰 → 조건 안 서브쿼리 순
        for (int i = 0; i < blk.items.size(); i++) {
            SqlParser.Item it = blk.items.get(i);
            String nm = it.outputName();
            subqueries(it.expr, "SELECT \ud56d\ubaa9 " + (nm != null ? nm : (i + 1) + "\ubc88\uc9f8"), level + 1);
        }
        if (from != null) {
            for (SqlParser.FromItem fi : from.from) {
                if (fi.kind == SqlParser.FromKind.SUBQUERY && fi.subquery != null) {
                    String a = fi.refName();
                    query(fi.subquery, "\uc778\ub77c\uc778 \ubdf0 " + (a != null ? a : "(\ubcc4\uce6d \uc5c6\uc74c)"), level + 1);
                } else {
                    subqueries(fi.body, "FROM", level + 1);
                }
                if (fi.on != null) {
                    subqueries(fi.on, "ON", level + 1);
                }
            }
        }
        for (SqlParser.Clause c : blk.clauses) {
            if (c.kind != SqlParser.ClauseKind.FROM) {
                clauseSubqueries(c, level + 1);
            }
        }
    }

    private void clauseSubqueries(SqlParser.Clause c, int level) {
        String kw = c.keywordText();
        if (c.cond != null) {
            subqueries(c.cond, kw, level);
        }
        for (SqlParser.Item it : c.items) {
            subqueries(it.expr, kw, level);
        }
    }

    /** 식 안의 서브쿼리를 찾아 하위 블록으로 보여 준다 */
    private void subqueries(SqlParser.Expr e, String where, int level) {
        if (e == null) {
            return;
        }
        List<SqlParser.Node> ps = e.parts;
        for (int i = 0; i < ps.size(); i++) {
            SqlParser.Node n = ps.get(i);
            if (n instanceof SqlParser.GroupNode) {
                SqlParser.GroupNode g = (SqlParser.GroupNode) n;
                if (g.query != null) {
                    String kind = "";
                    if (i > 0 && ps.get(i - 1) instanceof SqlParser.TokNode) {
                        SqlTokenizer.Token pt = ((SqlParser.TokNode) ps.get(i - 1)).tok;
                        if (pt.is("EXISTS") || pt.is("IN") || pt.is("ANY") || pt.is("ALL") || pt.is("SOME")) {
                            kind = (i > 1 && ps.get(i - 2) instanceof SqlParser.TokNode
                                    && ((SqlParser.TokNode) ps.get(i - 2)).tok.is("NOT") ? "NOT " : "") + pt.upper() + " ";
                        }
                    }
                    String what = where.startsWith("SELECT") ? "\uc2a4\uce7c\ub77c \uc11c\ube0c\ucffc\ub9ac" : kind + "\uc11c\ube0c\ucffc\ub9ac";
                    query(g.query, where + " \uc758 " + what, level);
                } else {
                    for (SqlParser.Expr a : g.args) {
                        subqueries(a, where, level);
                    }
                }
            } else if (n instanceof SqlParser.CaseNode) {
                SqlParser.CaseNode c = (SqlParser.CaseNode) n;
                subqueries(c.subject, where, level);
                for (SqlParser.When w : c.whens) {
                    subqueries(w.cond, where, level);
                    subqueries(w.result, where, level);
                }
                subqueries(c.elseExpr, where, level);
            }
        }
    }

    // =====================================================================
    // 쿼리 트리: SELECT / FROM·JOIN / WHERE / GROUP BY ... 와 하위 쿼리
    // =====================================================================

    /**
     * 쿼리 하나만으로 쿼리 트리 마디를 만든다 (label 마디로 감쌈).
     * 추적 컬럼의 축약 쿼리 구조를 넘기면 그 컬럼과 관련된 부분만 남은 트리가 된다.
     */
    public Node skeletonOf(SqlParser.QueryNode q, String label) {
        Node root = new Node("", 0);
        skQuery(q, root, label);
        return root.kids.isEmpty() ? new Node(label, 0) : root.kids.get(0);
    }

    private void skStatement(SqlParser.Statement st, String prefix, Node parent) {
        switch (st.kind) {
            case QUERY:
                skQuery(st.query, parent, prefix + "\uba54\uc778 \ucffc\ub9ac");
                break;
            case INSERT: {
                Node n = parent.add(new Node(prefix + "INSERT " + targetText(st), lineOf(st.verbTok)));
                if (st.query != null) {
                    skQuery(st.query, n, null);
                } else if (st.values != null) {
                    skSubs(groupExpr(st.values), n);
                }
                break;
            }
            case UPDATE:
            case DELETE: {
                Node n = parent.add(new Node(prefix + st.verbTok.display().toUpperCase() + " " + targetText(st), lineOf(st.verbTok)));
                if (st.block != null) {
                    skClauses(st.block, n);
                }
                break;
            }
            case MERGE: {
                Node n = parent.add(new Node(prefix + "MERGE " + targetText(st), lineOf(st.verbTok)));
                Node u = n.add(new Node("USING " + cut(flat(st.source), 80), lineOf(st.source)));
                skSubs(st.source, u);
                break;
            }
            default:
                break;
        }
    }

    /** 쿼리(WITH, UNION 갈래 포함)를 parent 아래에 붙인다. label 이 있으면 그 이름의 마디로 한 번 감싼다 */
    private void skQuery(SqlParser.QueryNode q, Node parent, String label) {
        if (q == null) {
            return;
        }
        Node at = label == null ? parent : parent.add(new Node(label, 0));
        if (q.with != null) {
            for (SqlParser.Cte c : q.with.ctes) {
                Node w = at.add(new Node("WITH " + c.name.display().toUpperCase(), lineOf(c.name)));
                if (c.body != null && c.body.query != null) {
                    skQuery(c.body.query, w, null);
                }
            }
        }
        int nb = q.branches.size();
        for (int i = 0; i < nb; i++) {
            Object b = q.branches.get(i);
            Node bp = at;
            if (nb > 1) {
                String op = setOpText(q, i).trim();
                bp = at.add(new Node((op.isEmpty() ? "" : op + " ") + "\uac08\ub798 " + (i + 1), 0));
            }
            if (b instanceof SqlParser.SelectBlock) {
                skBlock((SqlParser.SelectBlock) b, bp);
            } else if (((SqlParser.GroupNode) b).query != null) {
                skQuery(((SqlParser.GroupNode) b).query, bp, null);
            }
        }
    }

    private void skBlock(SqlParser.SelectBlock blk, Node parent) {
        // SELECT: 결과 컬럼 이름들
        StringBuilder cols = new StringBuilder("SELECT ");
        for (SqlTokenizer.Token t : blk.quantifier) {
            cols.append(t.upper()).append(' ');
        }
        int shown = 0;
        for (int i = 0; i < blk.items.size(); i++) {
            SqlParser.Item it = blk.items.get(i);
            String nm = it.outputName();
            if (nm == null) {
                nm = cut(flat(it.expr), 30);
            }
            if (shown < 8) {
                cols.append(shown > 0 ? ", " : "").append(nm);
                shown++;
            }
        }
        if (blk.items.size() > shown) {
            cols.append(" \uc678 ").append(blk.items.size() - shown).append("\uac1c");
        }
        if (blk.items.size() > 1) {
            cols.append("  (").append(blk.items.size()).append("\uac1c)");
        }
        Node sel = parent.add(new Node(cols.toString(), lineOf(blk.selectTok)));
        for (int i = 0; i < blk.items.size(); i++) {
            SqlParser.Item it = blk.items.get(i);
            if (!hasSub(it.expr)) {
                // 서브쿼리 없는 컬럼도 쿼리 순서대로 한 줄씩 (이름  ← 식). 클릭하면 그 줄로 이동.
                // 컬럼이 하나뿐이면 SELECT 줄과 같은 말이라 뺀다
                if (blk.items.size() < 2) {
                    continue;
                }
                String nm = it.outputName();
                String ex = cut(flat(it.expr), 60);
                sel.add(new Node(nm == null || nm.equals(ex) ? ex : nm + "  \u2190 " + ex, lineOf(it.expr)));
                continue;
            }
            {
                String nm = it.outputName();
                subLabel = "\uc2a4\uce7c\ub77c \uc11c\ube0c\ucffc\ub9ac" + (nm != null ? " \u2192 " + nm : "");
                boolean caseItem = !it.expr.parts.isEmpty() && it.expr.parts.get(0) instanceof SqlParser.CaseNode;
                caseName = caseItem && nm != null ? " \u2192 " + nm : "";
                if (caseItem) {
                    subLabel = null;
                }
                try {
                    skSubs(it.expr, sel);
                } finally {
                    subLabel = null;
                    caseName = "";
                }
            }
        }
        skClauses(blk, parent);
    }

    private void skClauses(SqlParser.SelectBlock blk, Node parent) {
        for (SqlParser.Clause c : blk.clauses) {
            int ln = c.keywords.isEmpty() ? 0 : lineOf(c.keywords.get(0));
            String kw = c.keywordText().toUpperCase();
            if (c.kind == SqlParser.ClauseKind.FROM) {
                Node f = parent.add(new Node("FROM", ln));
                for (SqlParser.FromItem fi : c.from) {
                    skFromItem(fi, f);
                }
            } else if (c.cond != null && (c.kind == SqlParser.ClauseKind.WHERE || c.kind == SqlParser.ClauseKind.HAVING
                    || c.kind == SqlParser.ClauseKind.START_WITH || c.kind == SqlParser.ClauseKind.CONNECT_BY)) {
                List<SqlParser.Expr> conds = topLevelAnd(c.cond);
                Node w = parent.add(new Node(kw + "  \uc870\uac74 " + conds.size() + "\uac1c", ln));
                boolean sub = false;
                for (SqlParser.Expr e : conds) {
                    Node k = w.add(new Node(cut(flat(e), 100), lineOf(e)));
                    if (hasSub(e)) {
                        skSubs(e, k);
                        sub = true;
                    }
                }
                w.collapsed = !sub;
            } else if (!c.items.isEmpty()) {
                StringBuilder sb = new StringBuilder(kw).append(' ');
                for (int i = 0; i < c.items.size(); i++) {
                    sb.append(i > 0 ? ", " : "").append(flat(c.items.get(i).expr));
                }
                Node k = parent.add(new Node(cut(sb.toString(), 100), ln));
                for (SqlParser.Item it : c.items) {
                    skSubs(it.expr, k);
                }
            } else if (c.cond != null) {
                Node k = parent.add(new Node(cut(kw + " " + flat(c.cond), 100), ln));
                skSubs(c.cond, k);
            }
        }
    }

    private void skFromItem(SqlParser.FromItem fi, Node parent) {
        StringBuilder sb = new StringBuilder();
        if (fi.isJoin()) {
            sb.append(fi.joinText().toUpperCase()).append(' ');
        }
        String a = fi.refName();
        int ln = lineOf(fi.isJoin() ? fi.joinWords.get(0) : fi.body == null ? null : fi.body.firstToken());
        if (fi.kind == SqlParser.FromKind.SUBQUERY && fi.subquery != null) {
            sb.append(a != null ? a : "(\ubcc4\uce6d \uc5c6\uc74c)").append("  \uc778\ub77c\uc778 \ubdf0");
        } else if (fi.kind == SqlParser.FromKind.TABLE && fi.tableName != null) {
            sb.append(fi.tableName);
            if (fi.alias != null) {
                sb.append(' ').append(SqlParser.identName(fi.alias));
            }
        } else {
            sb.append(cut(flat(fi.body), 60));
        }
        if (fi.on != null) {
            sb.append("  ON ").append(cut(flat(fi.on), 80));
        }
        String d = spec == null || fi.kind != SqlParser.FromKind.TABLE || fi.tableName == null ? null : spec.tableDesc(fi.tableName);
        if (d != null && !d.isEmpty()) {
            sb.append("  -- ").append(d);
        }
        Node n = parent.add(new Node(sb.toString(), ln));
        if (fi.kind == SqlParser.FromKind.SUBQUERY && fi.subquery != null) {
            skQuery(fi.subquery, n, null);
        } else {
            skSubs(fi.body, n);
        }
        skSubs(fi.on, n);
    }

    /** 다음에 만드는 서브쿼리 마디의 이름 (스칼라 서브쿼리 → 결과 컬럼) */
    private String subLabel;

    /** 식 안의 서브쿼리를 parent 아래에 "서브쿼리" 마디로 붙인다 */
    private void skSubs(SqlParser.Expr e, Node parent) {
        if (e == null) {
            return;
        }
        List<SqlParser.Node> ps = e.parts;
        for (int i = 0; i < ps.size(); i++) {
            SqlParser.Node n = ps.get(i);
            if (n instanceof SqlParser.GroupNode) {
                SqlParser.GroupNode g = (SqlParser.GroupNode) n;
                if (g.query != null) {
                    String kind = "";
                    if (i > 0 && ps.get(i - 1) instanceof SqlParser.TokNode) {
                        SqlTokenizer.Token pt = ((SqlParser.TokNode) ps.get(i - 1)).tok;
                        if (pt.is("EXISTS") || pt.is("IN") || pt.is("ANY") || pt.is("ALL") || pt.is("SOME")) {
                            kind = (i > 1 && ps.get(i - 2) instanceof SqlParser.TokNode
                                    && ((SqlParser.TokNode) ps.get(i - 2)).tok.is("NOT") ? "NOT " : "") + pt.upper() + " ";
                        }
                    }
                    String keep = subLabel;
                    String lb = keep != null ? keep : kind + "\uc11c\ube0c\ucffc\ub9ac";
                    // 안쪽 서브쿼리는 이 이름을 물려받지 않고, 같은 식의 다음 서브쿼리(NVL((SELECT…)) + NVL((SELECT…)))는 같은 이름
                    subLabel = null;
                    try {
                        skQuery(g.query, parent, lb);
                    } finally {
                        subLabel = keep;
                    }
                    Node made = parent.kids.get(parent.kids.size() - 1);
                    if (made.line == 0 && lineOf(g.open) > 0) {
                        // 서브쿼리 마디도 결과 줄로 이동할 수 있게 행 번호를 단다
                        Node withLine = new Node(made.text, lineOf(g.open));
                        withLine.kids.addAll(made.kids);
                        parent.kids.set(parent.kids.size() - 1, withLine);
                    }
                } else {
                    for (SqlParser.Expr a : g.args) {
                        skSubs(a, parent);
                    }
                }
            } else if (n instanceof SqlParser.CaseNode) {
                skCase((SqlParser.CaseNode) n, parent);
            }
        }
    }

    /**
     * CASE 안의 서브쿼리: "CASE → 결과 컬럼" 마디 아래 WHEN 조건별·ELSE 마디로 묶는다
     * (WHEN 조건의 서브쿼리를 스칼라 서브쿼리처럼 따로 늘어놓지 않게).
     */
    private void skCase(SqlParser.CaseNode c, Node parent) {
        // 안쪽 서브쿼리를 그리는 동안 caseName 이 비워질 수 있어 먼저 잡아 둔다
        String name = caseName;
        caseName = "";
        Node holder = new Node("", 0);
        if (hasSub(c.subject)) {
            subLabel = null;
            skSubs(c.subject, holder);
        }
        for (SqlParser.When w : c.whens) {
            boolean condSub = hasSub(w.cond);
            boolean resSub = hasSub(w.result);
            if (!condSub && !resSub) {
                continue;
            }
            Node wn = holder.add(new Node(cut("WHEN " + flat(w.cond), 80), lineOf(w.whenTok)));
            if (condSub) {
                subLabel = null;
                skSubs(w.cond, wn);
            }
            if (resSub) {
                subLabel = "THEN \uc11c\ube0c\ucffc\ub9ac";
                skSubs(w.result, wn);
            }
        }
        if (hasSub(c.elseExpr)) {
            Node en = holder.add(new Node("ELSE", lineOf(c.elseTok)));
            subLabel = null;
            skSubs(c.elseExpr, en);
        }
        subLabel = null;
        if (holder.kids.isEmpty()) {
            return;
        }
        Node cn = parent.add(new Node("CASE" + name, lineOf(c.caseTok)));
        cn.kids.addAll(holder.kids);
    }

    /** 다음 CASE 마디 이름 뒤에 붙일 " → 결과 컬럼" (SELECT 항목이 CASE 로 시작할 때) */
    private String caseName = "";

    /** 식 안에 서브쿼리가 있는지 */
    private static boolean hasSub(SqlParser.Expr e) {
        if (e == null) {
            return false;
        }
        for (SqlParser.Node n : e.parts) {
            if (n instanceof SqlParser.GroupNode) {
                SqlParser.GroupNode g = (SqlParser.GroupNode) n;
                if (g.query != null) {
                    return true;
                }
                for (SqlParser.Expr a : g.args) {
                    if (hasSub(a)) {
                        return true;
                    }
                }
            } else if (n instanceof SqlParser.CaseNode) {
                SqlParser.CaseNode c = (SqlParser.CaseNode) n;
                if (hasSub(c.subject) || hasSub(c.elseExpr)) {
                    return true;
                }
                for (SqlParser.When w : c.whens) {
                    if (hasSub(w.cond) || hasSub(w.result)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /** 한 줄 식 글자. 서브쿼리는 (SELECT …) 로 줄인다 */
    private String flat(SqlParser.Expr e) {
        if (e == null) {
            return "";
        }
        SqlParser.Expr c = new SqlParser.Expr();
        for (SqlParser.Node n : e.parts) {
            if (n instanceof SqlParser.GroupNode && ((SqlParser.GroupNode) n).query != null) {
                SqlTokenizer.Token o = ((SqlParser.GroupNode) n).open;
                c.parts.add(new SqlParser.TokNode(new SqlTokenizer.Token(SqlTokenizer.Type.WORD, "(SELECT \u2026)", o.line, o.col)));
            } else {
                c.parts.add(n);
            }
        }
        return text(c).replaceAll("\\s+", " ");
    }

    // =====================================================================
    // 조인 요약 + 위험 감지
    // =====================================================================

    private static final Set<String> NULL_SAFE_FUNCS = new HashSet<String>(Arrays.asList(
            "NVL", "NVL2", "COALESCE", "DECODE", "NULLIF", "LNNVL"));

    private void joins(SqlParser.SelectBlock blk, SqlParser.Clause from, SqlParser.Clause where, int level) {
        List<SqlParser.FromItem> items = from.from;
        res.tableCount += items.size();
        String ind = indent(level) + "   ";
        Map<String, Integer> byName = new LinkedHashMap<String, Integer>();
        for (int i = 0; i < items.size(); i++) {
            String r = items.get(i).refName();
            if (r != null && !byName.containsKey(r)) {
                byName.put(r, i);
            }
        }
        List<SqlParser.Expr> conds = where == null ? new ArrayList<SqlParser.Expr>() : topLevelAnd(where.cond);
        // WHERE 조건별: 이 블록의 어느 항목을 참조하는지, (+) 가 붙은 항목, 별칭 없는 컬럼 여부
        List<Set<Integer>> refsOf = new ArrayList<Set<Integer>>();
        List<Set<Integer>> outerOf = new ArrayList<Set<Integer>>();
        boolean uncertain = false;
        for (SqlParser.Expr c : conds) {
            Set<Integer> rs = new HashSet<Integer>(), os = new HashSet<Integer>();
            List<SqlParser.ColumnRef> refs = new ArrayList<SqlParser.ColumnRef>();
            SqlParser.findColumnRefs(c, refs);
            for (SqlParser.ColumnRef r : refs) {
                if (r.qualifier == null) {
                    if (items.size() > 1 && refs.size() > 1) {
                        uncertain = true; // 별칭 없는 컬럼끼리의 조건: 어느 테이블인지 정적으로 알 수 없음
                    }
                    continue;
                }
                Integer k = byName.get(r.qualifier);
                if (k != null) {
                    rs.add(k);
                    if (r.outerJoinMark) {
                        os.add(k);
                    }
                }
            }
            refsOf.add(rs);
            outerOf.add(os);
        }
        // 연결 관계 (union-find)
        int[] parent = new int[items.size()];
        for (int i = 0; i < parent.length; i++) {
            parent[i] = i;
        }
        boolean[] oracleOuter = new boolean[items.size()];
        List<List<String>> whereJoin = new ArrayList<List<String>>();
        for (int i = 0; i < items.size(); i++) {
            whereJoin.add(new ArrayList<String>());
        }
        for (int c = 0; c < conds.size(); c++) {
            Set<Integer> rs = refsOf.get(c);
            if (rs.size() < 2) {
                continue;
            }
            Integer first = null;
            for (int k : rs) {
                if (first == null) {
                    first = k;
                } else {
                    union(parent, first, k);
                }
                whereJoin.get(k).add(text(conds.get(c)));
            }
            for (int k : outerOf.get(c)) {
                oracleOuter[k] = true;
            }
        }
        // TABLE(t.col)·JSON_TABLE(t.doc ..)·LATERAL 처럼 앞 항목을 참조하는 항목은 그 항목과 이어진 것으로 본다
        for (int i = 1; i < items.size(); i++) {
            SqlParser.FromItem fi = items.get(i);
            boolean hasGroup = false;
            for (SqlParser.Node n : fi.body.parts) {
                hasGroup |= n instanceof SqlParser.GroupNode;
            }
            if (fi.kind == SqlParser.FromKind.SUBQUERY || !hasGroup) {
                continue; // 일반 테이블·인라인 뷰
            }
            boolean lateral = false;
            for (SqlParser.Node n : fi.body.parts) {
                if (n instanceof SqlParser.TokNode && ((SqlParser.TokNode) n).tok.is("LATERAL")) {
                    lateral = true;
                }
            }
            if (lateral) {
                for (int k = 0; k < i; k++) {
                    union(parent, k, i);
                }
                continue;
            }
            List<SqlParser.ColumnRef> refs = new ArrayList<SqlParser.ColumnRef>();
            SqlParser.findColumnRefs(fi.body, refs);
            for (SqlParser.ColumnRef r : refs) {
                Integer k = r.qualifier == null ? null : byName.get(r.qualifier);
                if (k != null && k < i) {
                    union(parent, k, i);
                }
            }
        }
        List<String> risks = new ArrayList<String>();
        boolean[] ansiOuter = new boolean[items.size()];
        Set<Integer> onWarned = new HashSet<Integer>();
        for (int i = 1; i < items.size(); i++) {
            SqlParser.FromItem fi = items.get(i);
            if (!fi.isJoin()) {
                continue;
            }
            String jw = fi.joinText().toUpperCase();
            String me = fi.refName();
            if (jw.contains("CROSS") || jw.contains("NATURAL") || jw.contains("APPLY") || fi.using != null) {
                for (int k = 0; k < i; k++) {
                    union(parent, k, i); // 명시적 곱 / 같은 이름 컬럼으로 잇기
                }
            }
            if (jw.startsWith("LEFT")) {
                ansiOuter[i] = true;
            }
            if (fi.on != null) {
                List<SqlParser.ColumnRef> refs = new ArrayList<SqlParser.ColumnRef>();
                SqlParser.findColumnRefs(fi.on, refs);
                boolean self = false, unq = false;
                List<Integer> others = new ArrayList<Integer>();
                for (SqlParser.ColumnRef r : refs) {
                    if (r.qualifier == null) {
                        unq = true;
                        continue;
                    }
                    Integer k = byName.get(r.qualifier);
                    if (k == null) {
                        continue;
                    }
                    if (k == i) {
                        self = true;
                    } else if (k < i) {
                        others.add(k);
                    }
                }
                if (self || unq) {
                    for (int k : others) {
                        union(parent, k, i);
                    }
                }
                if (!self && !unq && me != null && !refs.isEmpty()) {
                    onWarned.add(i);
                    risks.add(me + ": ON \uc870\uac74\uc5d0 " + me + " \uc758 \uceec\ub7fc\uc774 \uc5c6\uc2b5\ub2c8\ub2e4. \ub2e4\ub978 \ud14c\uc774\ube14 \uc870\uac74\uc744 \uc798\ubabb \uc801\uc5c8\ub294\uc9c0 \ud655\uc778\ud558\uc138\uc694.");
                }
            }
        }
        // 표
        int wName = 2, wTable = 4, wKind = 4;
        String[] tnames = new String[items.size()];
        for (int i = 0; i < items.size(); i++) {
            SqlParser.FromItem fi = items.get(i);
            String r = fi.alias != null ? fi.refName() : "";
            wName = Math.max(wName, width(r));
            tnames[i] = tableText(fi);
            wTable = Math.max(wTable, Math.min(36, width(tnames[i])));
        }
        String[] kinds = new String[items.size()], condTexts = new String[items.size()];
        for (int i = 0; i < items.size(); i++) {
            SqlParser.FromItem fi = items.get(i);
            String kind;
            String cond;
            if (i == 0) {
                kind = "\uae30\uc900";
                cond = "";
            } else if (fi.isJoin()) {
                kind = fi.joinText().toUpperCase();
                cond = fi.on != null ? "ON " + text(fi.on)
                        : fi.using != null ? "USING " + text(groupExpr(fi.using)) : "";
            } else if (oracleOuter[i]) {
                kind = "(+) \uc544\uc6b0\ud130";
                cond = "WHERE " + join(whereJoin.get(i));
            } else if (!whereJoin.get(i).isEmpty()) {
                kind = "\uc870\uc778";
                cond = "WHERE " + join(whereJoin.get(i));
            } else {
                kind = "-";
                cond = "";
            }
            if (i == 0 && oracleOuter[0]) {
                kind = "(+) \uc544\uc6b0\ud130";
            }
            kinds[i] = kind;
            condTexts[i] = cond;
            wKind = Math.max(wKind, width(kind));
        }
        for (int i = 0; i < items.size(); i++) {
            SqlParser.FromItem fi = items.get(i);
            String r = fi.alias != null ? fi.refName() : "";
            String kind = kinds[i], cond = condTexts[i];
            String row = ind + (i == 0 ? "FROM  " : "      ") + pad(r, wName) + "  "
                    + pad(cut(tnames[i], 36), wTable) + "  " + pad(kind, wKind) + (cond.isEmpty() ? "" : "  " + cut(cond, 110));
            add(rtrim(row), lineOf(fi.body), false);
        }
        // 위험 1: 카테시안 곱 의심
        if (items.size() > 1 && !uncertain) {
            int root = find(parent, 0);
            for (int i = 1; i < items.size(); i++) {
                if (find(parent, i) != root && !singleRow(items.get(i)) && !singleRow(items.get(0)) && !onWarned.contains(i)) {
                    String r = items.get(i).refName();
                    risks.add((r == null ? (i + 1) + "\ubc88\uc9f8 \ud56d\ubaa9" : r)
                            + ": \uc55e\uc758 \ud14c\uc774\ube14\uacfc \uc774\uc5b4\uc9c0\ub294 \uc870\uc778 \uc870\uac74\uc774 \uc5c6\uc2b5\ub2c8\ub2e4(\uce74\ud14c\uc2dc\uc548 \uacf1 \uc758\uc2ec). \ud589 \uc218\uac00 \uacf1\ud574\uc9c8 \uc218 \uc788\uc2b5\ub2c8\ub2e4.");
                }
            }
        } else if (items.size() > 1 && uncertain) {
            add(ind + "\u203b \ubcc4\uce6d \uc5c6\ub294 \uceec\ub7fc\ub07c\ub9ac\uc758 \uc870\uac74\uc774 \uc788\uc5b4 \uc870\uc778 \uc5f0\uacb0(\uce74\ud14c\uc2dc\uc548 \uacf1)\uc740 \ud310\ub2e8\ud558\uc9c0 \uc54a\uc558\uc2b5\ub2c8\ub2e4.", 0, false);
        }
        // 위험 2·3: 아우터 조인이 WHERE 조건 때문에 일반 조인이 되는 경우
        for (int c = 0; c < conds.size(); c++) {
            SqlParser.Expr cond = conds.get(c);
            if (nullSafe(cond)) {
                continue;
            }
            for (int k : refsOf.get(c)) {
                String r = items.get(k).refName();
                if (oracleOuter[k] && !outerOf.get(c).contains(k) && outerOf.get(c).isEmpty()) {
                    risks.add(r + ": (+) \uc544\uc6b0\ud130 \uc870\uc778\uc778\ub370 \uc870\uac74 '" + cut(text(cond), 60) + "' \uc5d0 (+) \uac00 \uc5c6\uc5b4 \uc77c\ubc18 \uc870\uc778\ucc98\ub7fc \ub3d9\uc791\ud569\ub2c8\ub2e4("
                            + r + " \uac00 \uc5c6\ub294 \ud589\uc774 \ube60\uc9d1\ub2c8\ub2e4).");
                } else if (ansiOuter[k]) {
                    risks.add(r + ": LEFT JOIN \uc778\ub370 WHERE \uc870\uac74 '" + cut(text(cond), 60) + "' \ub54c\ubb38\uc5d0 INNER JOIN \ucc98\ub7fc \ub3d9\uc791\ud569\ub2c8\ub2e4. \uc758\ub3c4\ud55c \uac83\uc774 \uc544\ub2c8\uba74 \uc774 \uc870\uac74\uc744 ON \uc73c\ub85c \uc62e\uae30\uc138\uc694.");
                }
            }
        }
        for (String r : risks) {
            add(ind + "\u25b2 " + r, lineOf(from.keywords.get(0)), true);
            res.riskCount++;
        }
        // 참고: 같은 테이블 여러 번
        Map<String, List<String>> same = new LinkedHashMap<String, List<String>>();
        for (SqlParser.FromItem fi : items) {
            if (fi.kind == SqlParser.FromKind.TABLE && fi.tableName != null && !fi.tableName.equals("DUAL")) {
                List<String> l = same.get(fi.tableName);
                if (l == null) {
                    l = new ArrayList<String>();
                    same.put(fi.tableName, l);
                }
                l.add(fi.refName());
            }
        }
        for (Map.Entry<String, List<String>> e : same.entrySet()) {
            if (e.getValue().size() > 1) {
                add(ind + "\u203b " + e.getKey() + " \ub97c " + join(e.getValue(), ", ") + " \ub85c " + e.getValue().size()
                        + "\ubc88 \uc37c\uc2b5\ub2c8\ub2e4.", 0, false);
            }
        }
    }

    /** NVL·COALESCE·DECODE·CASE·IS NULL 이 들어간 조건은 NULL 행을 남길 수 있으므로 위험으로 보지 않는다 (SqlLineage 도 같은 기준) */
    static boolean nullSafe(SqlParser.Expr e) {
        if (e == null) {
            return false;
        }
        List<SqlParser.Node> ps = e.parts;
        for (int i = 0; i < ps.size(); i++) {
            SqlParser.Node n = ps.get(i);
            if (n instanceof SqlParser.CaseNode) {
                return true;
            }
            if (n instanceof SqlParser.GroupNode) {
                SqlParser.GroupNode g = (SqlParser.GroupNode) n;
                if (g.functionCall && g.functionName != null && NULL_SAFE_FUNCS.contains(g.functionName.toUpperCase())) {
                    return true;
                }
                for (SqlParser.Expr a : g.args) {
                    if (nullSafe(a)) {
                        return true;
                    }
                }
                continue;
            }
            SqlTokenizer.Token t = ((SqlParser.TokNode) n).tok;
            if (t.is("IS") && i + 1 < ps.size() && ps.get(i + 1) instanceof SqlParser.TokNode
                    && ((SqlParser.TokNode) ps.get(i + 1)).tok.is("NULL")) {
                return true;
            }
            if (t.is("OR")) {
                return true; // OR 조건은 갈래마다 달라 정적으로 확신하지 않는다
            }
        }
        return false;
    }

    /** 1행만 나오는 항목(DUAL, GROUP BY 없는 집계 인라인 뷰)과의 곱은 의도된 경우가 많다 */
    private boolean singleRow(SqlParser.FromItem fi) {
        if (fi.kind == SqlParser.FromKind.TABLE) {
            if (fi.tableName != null && cteBodies.containsKey(fi.tableName)) {
                return singleRowQuery(cteBodies.get(fi.tableName));
            }
            return "DUAL".equals(fi.tableName) || (fi.tableName != null && fi.tableName.endsWith(".DUAL"));
        }
        return fi.kind == SqlParser.FromKind.SUBQUERY && singleRowQuery(fi.subquery);
    }

    private boolean singleRowQuery(SqlParser.QueryNode q) {
        if (q != null && q.branches.size() == 1 && q.branches.get(0) instanceof SqlParser.SelectBlock) {
            SqlParser.SelectBlock b = (SqlParser.SelectBlock) q.branches.get(0);
            SqlParser.Clause f = b.get(SqlParser.ClauseKind.FROM);
            if (f != null && f.from.size() == 1 && singleRow(f.from.get(0)) && b.get(SqlParser.ClauseKind.WHERE) == null) {
                return true;
            }
            if (b.get(SqlParser.ClauseKind.GROUP_BY) != null || b.items.isEmpty()) {
                return false;
            }
            for (SqlParser.Item it : b.items) {
                boolean agg = false;
                for (SqlParser.Node n : it.expr.parts) {
                    if (n instanceof SqlParser.GroupNode && ((SqlParser.GroupNode) n).functionCall
                            && AGG.contains(String.valueOf(((SqlParser.GroupNode) n).functionName).toUpperCase())) {
                        agg = true;
                    }
                }
                if (!agg) {
                    return false;
                }
            }
            return true;
        }
        return false;
    }

    private static final Set<String> AGG = new HashSet<String>(Arrays.asList(
            "COUNT", "SUM", "MAX", "MIN", "AVG", "LISTAGG", "STDDEV", "VARIANCE", "MEDIAN"));

    private String tableText(SqlParser.FromItem fi) {
        if (fi.kind == SqlParser.FromKind.SUBQUERY) {
            return "(\uc778\ub77c\uc778 \ubdf0)";
        }
        if (fi.kind == SqlParser.FromKind.TABLE && fi.tableName != null) {
            if (cteNames.contains(fi.tableName)) {
                return fi.tableName + " (WITH)";
            }
            String d = spec == null ? null : spec.tableDesc(fi.tableName);
            return d == null || d.isEmpty() ? fi.tableName : fi.tableName + " " + d;
        }
        return cut(text(fi.body), 30);
    }

    // =====================================================================
    // 보조
    // =====================================================================

    private void header(String label, SqlTokenizer.Token at, int level, List<String> facts) {
        int ln = at == null || outLines == null ? 0 : (outLines.containsKey(at) ? outLines.get(at) : 0);
        StringBuilder sb = new StringBuilder(indent(level)).append(level == 0 ? "\u25a0 " : "\u2514 ").append(label);
        if (ln > 0) {
            sb.append("  (").append(ln).append("\ud589)");
        }
        if (facts != null && !facts.isEmpty()) {
            sb.append("  \u2014 ").append(join(facts, " \u00b7 "));
        }
        add(sb.toString(), ln, false);
    }

    private int lineOf(SqlParser.Expr e) {
        if (e == null || outLines == null) {
            return 0;
        }
        List<SqlTokenizer.Token> ts = new ArrayList<SqlTokenizer.Token>();
        SqlParser.collectTokens(e, ts);
        return ts.isEmpty() ? 0 : lineOf(ts.get(0));
    }

    private int lineOf(SqlTokenizer.Token t) {
        if (t == null || outLines == null) {
            return 0;
        }
        Integer l = outLines.get(t);
        return l == null ? 0 : l;
    }

    private void add(String text, int line, boolean risk) {
        res.lines.add(new Line(text, line, risk));
    }

    private String targetText(SqlParser.Statement st) {
        if (st.multiTok != null) {
            return st.multiTok.upper();
        }
        return st.target == null ? "" : cut(text(st.target), 40);
    }

    private String text(SqlParser.Expr e) {
        return exprFmt.renderExprText(e).trim();
    }

    private static SqlParser.Expr groupExpr(SqlParser.GroupNode g) {
        SqlParser.Expr e = new SqlParser.Expr();
        e.parts.add(g);
        return e;
    }

    private static List<SqlParser.Expr> topLevelAnd(SqlParser.Expr e) {
        List<SqlParser.Expr> out = new ArrayList<SqlParser.Expr>();
        if (e == null) {
            return out;
        }
        SqlParser.Expr cur = new SqlParser.Expr();
        for (SqlParser.Node n : e.parts) {
            if (n instanceof SqlParser.TokNode && ((SqlParser.TokNode) n).tok.is("AND") && !((SqlParser.TokNode) n).tok.betweenAnd) {
                if (!cur.isEmpty()) {
                    out.add(cur);
                }
                cur = new SqlParser.Expr();
                continue;
            }
            cur.parts.add(n);
        }
        if (!cur.isEmpty()) {
            out.add(cur);
        }
        // 최상위 OR 가 있으면 AND 로 나눈 결과가 의미가 없으므로 통째로 하나
        for (SqlParser.Node n : e.parts) {
            if (n instanceof SqlParser.TokNode && ((SqlParser.TokNode) n).tok.is("OR")) {
                out.clear();
                out.add(e);
                break;
            }
        }
        return out;
    }

    private static int find(int[] p, int i) {
        while (p[i] != i) {
            p[i] = p[p[i]];
            i = p[i];
        }
        return i;
    }

    private static void union(int[] p, int a, int b) {
        p[find(p, a)] = find(p, b);
    }

    private static String indent(int level) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < level; i++) {
            sb.append("    ");
        }
        return sb.toString();
    }

    private static String join(List<String> l) {
        return join(l, " AND ");
    }

    private static String join(List<String> l, String sep) {
        StringBuilder sb = new StringBuilder();
        for (String s : l) {
            if (sb.length() > 0) {
                sb.append(sep);
            }
            sb.append(s);
        }
        return sb.toString();
    }

    private static String cut(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() <= max ? s : s.substring(0, max - 3) + "...";
    }

    private static String rtrim(String s) {
        int e = s.length();
        while (e > 0 && s.charAt(e - 1) == ' ') {
            e--;
        }
        return s.substring(0, e);
    }

    /** 고정폭 글꼴 기준 표시 폭 (한글 등 전각은 2칸) */
    static int width(String s) {
        int w = 0;
        for (int i = 0; i < s.length(); i++) {
            w += SqlMateEngine.isWide(s.charAt(i)) ? 2 : 1;
        }
        return w;
    }

    private static String pad(String s, int w) {
        StringBuilder sb = new StringBuilder(s);
        for (int i = width(s); i < w; i++) {
            sb.append(' ');
        }
        return sb.toString();
    }
}
