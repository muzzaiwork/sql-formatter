import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 4단계: 컬럼 추적 (Column Lineage)
 *
 * 최종 SELECT 결과의 컬럼(이름 또는 별칭)이 만들어지는 경로를 AST 로 따라간다.
 *  - 인라인 뷰 / WITH 절 / 스칼라 서브쿼리를 거치며 바뀐 이름
 *  - 원천 테이블.컬럼
 *  - 가공 로직 (NVL, NVL2, DECODE, CASE, 집계/분석 함수, 연산) → 한국어 설명(템플릿 기반)
 *  - 영향 조건 (JOIN ON, WHERE, (+) 아우터 조인, GROUP BY, HAVING, CONNECT BY)
 *  - UNION 이 있으면 블록마다 따로 추적
 * SELECT * 나 소속을 알 수 없는 컬럼은 추측하지 않고 "확인 불가" 로 표시한다.
 * (명세가 주어지면 명세로 소속 테이블을 확인한다.)
 *
 * 컴파일: javac -encoding UTF-8 SqlTokenizer.java SqlParser.java TableSpec.java SqlFormatter.java SqlLineage.java
 */
public class SqlLineage {

    public static class Step {
        public final int depth;
        public final String location;
        public final String expr;

        Step(int depth, String location, String expr) {
            this.depth = depth;
            this.location = location;
            this.expr = expr;
        }
    }

    /** 블록 하나를 지나간 기록 */
    private static class Visit {
        SqlParser.SelectBlock block;
        SqlParser.Item item;
        String location;
        boolean trivial; // 단순 컬럼 전달
        Set<String> usedQualifiers = new LinkedHashSet<String>();
    }

    /** UNION 블록 하나에 대한 추적 결과 */
    public static class Trace {
        public String branchLabel; // UNION 이 있을 때만
        public final List<Step> steps = new ArrayList<Step>();
        public final Set<String> origins = new LinkedHashSet<String>();
        public final List<String> logic = new ArrayList<String>();
        public final List<String> conditions = new ArrayList<String>();
        public final List<String> extracts = new ArrayList<String>();
        final List<Visit> visits = new ArrayList<Visit>();
    }

    public static class Result {
        public String target;
        public String message;            // 찾지 못했거나 애매할 때
        public final List<String> candidates = new ArrayList<String>();
        public final List<Trace> traces = new ArrayList<Trace>();

        public String toText() {
            StringBuilder sb = new StringBuilder();
            sb.append("대상 컬럼: ").append(target).append('\n');
            if (message != null) {
                sb.append(message).append('\n');
                if (!candidates.isEmpty()) {
                    sb.append("후보 목록:\n");
                    for (String c : candidates) {
                        sb.append("- ").append(c).append('\n');
                    }
                }
                return sb.toString();
            }
            for (Trace t : traces) {
                if (t.branchLabel != null) {
                    sb.append('\n').append('[').append(t.branchLabel).append("]\n");
                }
                sb.append("추적 경로 (최종 결과 → 원천):\n");
                for (Step s : t.steps) {
                    sb.append(s.depth).append("단계: ").append(s.location).append(' ').append(s.expr).append('\n');
                }
                sb.append("원천: ");
                if (t.origins.isEmpty()) {
                    sb.append("없음 (상수 또는 컬럼 참조가 없는 식)");
                } else {
                    sb.append(join(new ArrayList<String>(t.origins), ", "));
                }
                sb.append('\n');
                sb.append("가공 로직: ");
                if (t.logic.isEmpty()) {
                    sb.append("가공 없이 원천 값을 그대로 전달합니다.");
                } else if (t.logic.size() == 1) {
                    sb.append(t.logic.get(0));
                } else {
                    for (String l : t.logic) {
                        sb.append("\n- ").append(l);
                    }
                }
                sb.append('\n');
                sb.append("영향 조건:\n");
                if (t.conditions.isEmpty()) {
                    sb.append("- 없음\n");
                } else {
                    for (String c : t.conditions) {
                        sb.append(c).append('\n');
                    }
                }
                sb.append("관련 쿼리 발췌:\n");
                for (String e : t.extracts) {
                    sb.append(e).append('\n');
                }
            }
            return sb.toString();
        }
    }

    /** 이름 해석 범위: WITH 이름, 바깥 블록(상관 서브쿼리용) */
    private static class Ctx {
        final Map<String, SqlParser.Cte> ctes = new LinkedHashMap<String, SqlParser.Cte>();
        final Ctx parent;
        SqlParser.SelectBlock block;

        Ctx(Ctx parent) {
            this.parent = parent;
            if (parent != null) {
                ctes.putAll(parent.ctes);
            }
        }
    }

    private final TableSpec spec;
    private final SqlFormatter exprFmt = new SqlFormatter();
    private final SqlFormatter extractFmt;
    private int guard; // 순환 방지

    public SqlLineage(TableSpec spec) {
        this.spec = spec;
        SqlFormatter.Options o = new SqlFormatter.Options();
        o.abbreviateInlineViews = true;
        o.spec = spec;
        this.extractFmt = new SqlFormatter(o);
    }

    // =====================================================================
    // 진입점
    // =====================================================================

    public Result trace(SqlParser.Statement st, String column) {
        Result r = new Result();
        String want = column.trim();
        String wantQual = null;
        if (want.indexOf('.') > 0) {
            wantQual = want.substring(0, want.lastIndexOf('.')).toUpperCase(Locale.ROOT);
            want = want.substring(want.lastIndexOf('.') + 1);
        }
        want = norm(want);
        r.target = want;
        if (st == null || st.query == null) {
            r.message = "컬럼 추적은 SELECT 문(또는 INSERT ... SELECT)에서만 할 수 있습니다.";
            return r;
        }
        Ctx ctx = new Ctx(null);
        addCtes(ctx, st.query);
        List<SqlParser.SelectBlock> branches = new ArrayList<SqlParser.SelectBlock>();
        flatten(st.query, branches);
        if (branches.isEmpty()) {
            r.message = "SELECT 블록을 찾을 수 없습니다.";
            return r;
        }
        SqlParser.SelectBlock first = branches.get(0);
        List<Integer> matches = new ArrayList<Integer>();
        for (int i = 0; i < first.items.size(); i++) {
            SqlParser.Item it = first.items.get(i);
            if (want.equals(it.outputName())) {
                if (wantQual == null || wantQual.equals(qualifierOf(it.expr))) {
                    matches.add(i);
                }
            }
        }
        boolean star = hasStar(first);
        if (matches.size() > 1) {
            r.message = "같은 이름의 결과 컬럼이 여러 개라 대상을 정할 수 없습니다. 별칭을 다르게 하거나 아래 후보에서 골라 주세요.";
            for (int i : matches) {
                r.candidates.add((i + 1) + "번째 항목: " + exprFmt.renderExprText(first.items.get(i).expr));
            }
            return r;
        }
        if (matches.isEmpty() && !star) {
            r.message = "최종 SELECT 결과에서 '" + want + "' 컬럼을 찾을 수 없습니다.";
            for (int i = 0; i < first.items.size(); i++) {
                SqlParser.Item it = first.items.get(i);
                String n = it.outputName();
                r.candidates.add(n != null ? n : (i + 1) + "번째 항목(별칭 없음, 이름 확인 불가): " + exprFmt.renderExprText(it.expr));
            }
            return r;
        }
        for (int b = 0; b < branches.size(); b++) {
            Trace t = new Trace();
            if (branches.size() > 1) {
                t.branchLabel = "UNION 블록 " + (b + 1);
            }
            SqlParser.SelectBlock blk = branches.get(b);
            Ctx bctx = new Ctx(ctx);
            bctx.block = blk;
            String loc = "[메인 쿼리]";
            guard = 0;
            if (!matches.isEmpty()) {
                int idx = matches.get(0);
                if (idx < blk.items.size()) {
                    traceItem(t, blk, blk.items.get(idx), 1, loc, bctx);
                } else {
                    t.origins.add("확인 불가 (UNION 블록 " + (b + 1) + "의 항목 수가 첫 블록과 다릅니다)");
                }
            } else {
                traceThroughStar(t, blk, want, 1, loc, bctx);
            }
            finish(t);
            r.traces.add(t);
        }
        return r;
    }

    // =====================================================================
    // 추적
    // =====================================================================

    private void traceItem(Trace t, SqlParser.SelectBlock blk, SqlParser.Item it, int depth, String loc, Ctx ctx) {
        if (++guard > 200) {
            return;
        }
        t.steps.add(new Step(depth, loc, exprFmt.renderExprText(it.expr)));
        Visit v = new Visit();
        v.block = blk;
        v.item = it;
        v.location = loc;
        v.trivial = isSimpleColumn(it.expr);
        t.visits.add(v);
        List<SqlParser.ColumnRef> refs = new ArrayList<SqlParser.ColumnRef>();
        SqlParser.findColumnRefs(it.expr, refs);
        Set<String> seen = new LinkedHashSet<String>();
        for (SqlParser.ColumnRef ref : refs) {
            if (!seen.add(ref.toString())) {
                continue;
            }
            resolveRef(t, blk, ref, depth, ctx, v);
        }
        // 스칼라 서브쿼리
        List<SqlParser.QueryNode> subs = new ArrayList<SqlParser.QueryNode>();
        SqlParser.findSubqueries(it.expr, subs);
        int k = 0;
        for (SqlParser.QueryNode q : subs) {
            k++;
            List<SqlParser.SelectBlock> bs = new ArrayList<SqlParser.SelectBlock>();
            flatten(q, bs);
            for (SqlParser.SelectBlock sb : bs) {
                if (sb.items.isEmpty()) {
                    continue;
                }
                Ctx sctx = new Ctx(ctx);
                addCtes(sctx, q);
                sctx.block = sb;
                String sloc = "[" + strip(loc) + " / 서브쿼리 " + k + "]";
                traceItem(t, sb, sb.items.get(0), depth + 1, sloc, sctx);
            }
        }
    }

    /** 컬럼 참조 하나의 출처를 찾아 따라간다 */
    private void resolveRef(Trace t, SqlParser.SelectBlock blk, SqlParser.ColumnRef ref, int depth, Ctx ctx, Visit v) {
        SqlParser.FromItem src = null;
        Ctx owner = ctx;
        if (ref.qualifier != null) {
            for (Ctx c = ctx; c != null && src == null; c = c.parent) {
                if (c.block != null) {
                    src = findSource(c.block, ref.qualifier);
                    owner = c;
                }
            }
            if (src == null) {
                t.origins.add("확인 불가 (" + ref + ": 별칭 " + ref.qualifier + " 을(를) FROM 절에서 찾을 수 없음)");
                return;
            }
        } else {
            List<SqlParser.FromItem> cands = candidates(blk, ref.column, ctx);
            if (cands.size() == 1) {
                src = cands.get(0);
            } else {
                // 같은 블록의 SELECT 별칭을 ORDER BY 등에서 참조하는 경우는 여기서 다루지 않는다.
                t.origins.add("확인 불가 (" + ref.column + ": 별칭 없이 쓰여 소속 테이블을 알 수 없음"
                        + (spec == null ? ", 명세를 주면 확인 가능" : "") + ")");
                return;
            }
        }
        if (owner.block == blk) {
            v.usedQualifiers.add(src.refName());
        }
        followSource(t, src, ref.column, depth, owner);
    }

    private void followSource(Trace t, SqlParser.FromItem src, String column, int depth, Ctx ctx) {
        String name = src.refName();
        if (src.kind == SqlParser.FromKind.SUBQUERY) {
            Ctx sub = new Ctx(ctx.parent);
            sub.ctes.putAll(ctx.ctes);
            traceInto(t, src.subquery, column, depth + 1, "[인라인 뷰 " + name + "]", sub);
        } else if (src.kind == SqlParser.FromKind.TABLE && ctx.ctes.containsKey(src.tableName)) {
            SqlParser.Cte cte = ctx.ctes.get(src.tableName);
            if (cte.body.query == null) {
                t.origins.add("확인 불가 (WITH절 " + src.tableName + " 을(를) 해석할 수 없음)");
                return;
            }
            String col = column;
            // WITH 이름(컬럼 목록) 이 있으면 위치로 연결
            if (cte.columns != null) {
                int pos = -1;
                for (int i = 0; i < cte.columns.args.size(); i++) {
                    if (column.equals(norm(exprFmt.renderExprText(cte.columns.args.get(i))))) {
                        pos = i;
                    }
                }
                SqlParser.SelectBlock fb = cte.body.query.firstBlock();
                if (pos >= 0 && fb != null && pos < fb.items.size() && fb.items.get(pos).outputName() != null) {
                    col = fb.items.get(pos).outputName();
                }
            }
            Ctx sub = new Ctx(null);
            sub.ctes.putAll(ctx.ctes);
            traceInto(t, cte.body.query, col, depth + 1, "[WITH절 " + src.tableName + "]", sub);
        } else if (src.kind == SqlParser.FromKind.TABLE) {
            String table = src.tableName;
            if (spec != null && spec.hasTable(table) && !spec.hasColumn(table, column)) {
                t.origins.add(table + "." + column + " (명세에 없는 컬럼)");
            } else {
                t.origins.add(table + "." + column);
            }
        } else {
            t.origins.add("확인 불가 (" + (name == null ? "FROM 항목" : name) + "." + column + ": FROM 항목을 해석할 수 없음)");
        }
    }

    /** 쿼리 안에서 이름이 column 인 결과 컬럼을 찾아 따라간다 (UNION 이면 블록마다) */
    private void traceInto(Trace t, SqlParser.QueryNode q, String column, int depth, String loc, Ctx parent) {
        Ctx base = new Ctx(parent);
        addCtes(base, q);
        List<SqlParser.SelectBlock> bs = new ArrayList<SqlParser.SelectBlock>();
        flatten(q, bs);
        // UNION 이면 첫 블록에서 위치를 찾고 같은 위치로 따라간다
        int pos = -1;
        if (!bs.isEmpty()) {
            for (int i = 0; i < bs.get(0).items.size(); i++) {
                if (column.equals(bs.get(0).items.get(i).outputName())) {
                    pos = i;
                    break;
                }
            }
        }
        for (int i = 0; i < bs.size(); i++) {
            SqlParser.SelectBlock b = bs.get(i);
            String l = bs.size() > 1 ? "[" + strip(loc) + " / UNION 블록 " + (i + 1) + "]" : loc;
            Ctx c = new Ctx(base);
            c.block = b;
            if (pos >= 0 && pos < b.items.size()) {
                traceItem(t, b, b.items.get(pos), depth, l, c);
            } else if (hasStar(b)) {
                traceThroughStar(t, b, column, depth, l, c);
            } else {
                t.steps.add(new Step(depth, l, "(" + column + " 컬럼 없음)"));
                t.origins.add("확인 불가 (" + strip(l) + " 에서 " + column + " 컬럼을 찾을 수 없음)");
            }
        }
    }

    /** SELECT * / A.* 를 통해 전달되는 컬럼 */
    private void traceThroughStar(Trace t, SqlParser.SelectBlock b, String column, int depth, String loc, Ctx ctx) {
        t.steps.add(new Step(depth, loc, "* (SELECT * 로 전달)"));
        Visit v = new Visit();
        v.block = b;
        v.location = loc;
        v.trivial = true;
        t.visits.add(v);
        List<SqlParser.FromItem> cands = candidates(b, column, ctx);
        if (cands.size() == 1) {
            SqlParser.FromItem src = cands.get(0);
            if (src.kind == SqlParser.FromKind.TABLE && !ctx.ctes.containsKey(src.tableName)
                    && (spec == null || !spec.hasColumn(src.tableName, column))) {
                t.origins.add("확인 불가 (SELECT * 로 전달됨: " + src.tableName + " 에 " + column
                        + " 컬럼이 있는지 " + (spec == null ? "명세 없이 확인할 수 없음" : "명세에서 찾을 수 없음") + ")");
                return;
            }
            v.usedQualifiers.add(src.refName());
            followSource(t, src, column, depth, ctx);
        } else {
            t.origins.add("확인 불가 (SELECT * 로 전달되어 " + column + " 의 출처 테이블을 알 수 없음"
                    + (spec == null ? ", 명세를 주면 확인 가능" : "") + ")");
        }
    }

    /** 별칭 없이 쓴 컬럼의 후보 출처: FROM 항목이 하나면 그것, 아니면 인라인 뷰/WITH 결과 컬럼과 명세로 판단 */
    private List<SqlParser.FromItem> candidates(SqlParser.SelectBlock b, String column, Ctx ctx) {
        List<SqlParser.FromItem> out = new ArrayList<SqlParser.FromItem>();
        SqlParser.Clause f = b.get(SqlParser.ClauseKind.FROM);
        if (f == null) {
            return out;
        }
        if (f.from.size() == 1) {
            out.add(f.from.get(0));
            return out;
        }
        for (SqlParser.FromItem fi : f.from) {
            SqlParser.QueryNode q = null;
            if (fi.kind == SqlParser.FromKind.SUBQUERY) {
                q = fi.subquery;
            } else if (fi.kind == SqlParser.FromKind.TABLE && ctx.ctes.containsKey(fi.tableName)) {
                q = ctx.ctes.get(fi.tableName).body.query;
            }
            if (q != null) {
                SqlParser.SelectBlock fb = q.firstBlock();
                if (fb != null) {
                    for (SqlParser.Item it : fb.items) {
                        if (column.equals(it.outputName())) {
                            out.add(fi);
                            break;
                        }
                    }
                }
            } else if (fi.kind == SqlParser.FromKind.TABLE && spec != null && spec.hasColumn(fi.tableName, column)) {
                out.add(fi);
            }
        }
        return out;
    }

    private static SqlParser.FromItem findSource(SqlParser.SelectBlock b, String qualifier) {
        SqlParser.Clause f = b.get(SqlParser.ClauseKind.FROM);
        if (f == null) {
            return null;
        }
        for (SqlParser.FromItem fi : f.from) {
            if (qualifier.equals(fi.refName())) {
                return fi;
            }
        }
        for (SqlParser.FromItem fi : f.from) {
            if (fi.alias == null && fi.tableName != null && fi.tableName.equals(qualifier)) {
                return fi;
            }
        }
        return null;
    }

    // =====================================================================
    // 마무리: 가공 로직, 영향 조건, 발췌
    // =====================================================================

    private void finish(Trace t) {
        // 가공 로직: 원천에 가까운 것부터
        List<Visit> nonTrivial = new ArrayList<Visit>();
        for (Visit v : t.visits) {
            if (!v.trivial && v.item != null) {
                nonTrivial.add(v);
            }
        }
        for (int i = nonTrivial.size() - 1; i >= 0; i--) {
            Visit v = nonTrivial.get(i);
            String d = describe(v.item.expr, v);
            if (d != null) {
                t.logic.add(nonTrivial.size() > 1 ? v.location + " " + d : d);
            }
        }
        // 영향 조건
        Map<SqlParser.SelectBlock, Visit> blocks = new IdentityHashMap<SqlParser.SelectBlock, Visit>();
        List<Visit> order = new ArrayList<Visit>();
        for (Visit v : t.visits) {
            if (!blocks.containsKey(v.block)) {
                blocks.put(v.block, v);
                order.add(v);
            } else {
                blocks.get(v.block).usedQualifiers.addAll(v.usedQualifiers);
            }
        }
        List<String[]> conds = new ArrayList<String[]>();
        for (Visit v : order) {
            collectConditions(v, conds);
        }
        Set<String> locs = new LinkedHashSet<String>();
        for (String[] c : conds) {
            locs.add(c[0]);
        }
        for (String[] c : conds) {
            String prefix = locs.size() > 1 ? c[0] + " " : "";
            t.conditions.add("- " + prefix + c[1] + c[2]);
        }
        // 발췌: 값이 가공되거나 조건이 있는 블록
        List<String> ex = new ArrayList<String>();
        for (Visit v : order) {
            boolean hasCond = false;
            for (String[] c : conds) {
                if (c[0].equals(v.location)) {
                    hasCond = true;
                }
            }
            if (v.trivial && !hasCond) {
                continue;
            }
            ex.add(v.location + "\n" + extract(v));
        }
        if (ex.isEmpty() && !order.isEmpty()) {
            ex.add(order.get(0).location + "\n" + extract(order.get(0)));
        }
        if (ex.size() == 1) {
            String e = ex.get(0);
            t.extracts.add(e.substring(e.indexOf('\n') + 1));
        } else {
            for (String e : ex) {
                t.extracts.add("-- " + e);
            }
        }
    }

    private String extract(Visit v) {
        SqlParser.SelectBlock b = new SqlParser.SelectBlock();
        b.selectTok = v.block.selectTok;
        b.hint = null;
        b.quantifier.addAll(v.block.quantifier);
        if (v.item != null) {
            SqlParser.Item it = new SqlParser.Item();
            it.expr = v.item.expr;
            it.asTok = v.item.asTok;
            it.alias = v.item.alias;
            b.items.add(it);
        } else {
            for (SqlParser.Item it : v.block.items) {
                b.items.add(it);
            }
        }
        for (SqlParser.Clause c : v.block.clauses) {
            if (c.kind == SqlParser.ClauseKind.ORDER_BY || c.kind == SqlParser.ClauseKind.OTHER
                    || c.kind == SqlParser.ClauseKind.INTO) {
                continue;
            }
            b.clauses.add(c);
        }
        return extractFmt.renderBlockText(b);
    }

    /** [위치, 조건 텍스트, 설명] 목록에 이 블록의 조건을 추가 */
    private void collectConditions(Visit v, List<String[]> out) {
        SqlParser.SelectBlock b = v.block;
        SqlParser.Clause f = b.get(SqlParser.ClauseKind.FROM);
        if (f != null) {
            for (SqlParser.FromItem fi : f.from) {
                if (!fi.isJoin()) {
                    continue;
                }
                String text = fi.joinText() + " " + exprFmt.renderExprText(fi.body)
                        + (fi.alias != null ? " " + fi.alias.display() : "");
                if (fi.on != null) {
                    text += " ON " + exprFmt.renderExprText(fi.on);
                } else if (fi.using != null) {
                    SqlParser.Expr e = new SqlParser.Expr();
                    e.parts.add(fi.using);
                    text += " USING " + exprFmt.renderExprText(e);
                }
                String jt = fi.joinText();
                String name = fi.kind == SqlParser.FromKind.TABLE ? fi.tableName : fi.refName();
                boolean used = v.usedQualifiers.contains(fi.refName());
                String note;
                if (jt.startsWith("LEFT") || jt.startsWith("RIGHT") || jt.startsWith("FULL")) {
                    boolean nullable = jt.startsWith("LEFT") || jt.startsWith("FULL");
                    if (used && nullable) {
                        note = "조인 조건에 맞는 " + name + " 행이 없으면 " + name + " 쪽 값이 NULL이 됩니다."
                                + nvlNote(v, fi.refName());
                    } else {
                        note = "아우터 조인: 조인 조건에 맞는 행이 없어도 기준 쪽 행은 유지됩니다.";
                    }
                } else if (jt.startsWith("CROSS")) {
                    note = "모든 행의 조합(카테시안 곱)이 만들어집니다.";
                } else {
                    note = "조인 조건에 맞는 행만 남습니다.";
                }
                out.add(new String[]{v.location, text, "\n  → " + note});
            }
        }
        for (SqlParser.Clause c : b.clauses) {
            switch (c.kind) {
                case WHERE:
                    for (SqlParser.Expr p : topLevelAnd(c.cond)) {
                        if (isConstantPredicate(p)) {
                            continue; // 1 = 1 같은 항상 참인 조건은 생략
                        }
                        out.add(new String[]{v.location, "WHERE " + exprFmt.renderExprText(p), " → " + whereNote(p, v)});
                    }
                    break;
                case START_WITH:
                case CONNECT_BY:
                    out.add(new String[]{v.location, c.keywordText() + " " + exprFmt.renderExprText(c.cond),
                            " → 계층 구조를 펼치는 조건입니다."});
                    break;
                case GROUP_BY: {
                    StringBuilder sb = new StringBuilder();
                    for (SqlParser.Item it : c.items) {
                        if (sb.length() > 0) {
                            sb.append(", ");
                        }
                        sb.append(exprFmt.renderExprText(it.expr));
                    }
                    out.add(new String[]{v.location, "GROUP BY " + sb, " → 이 기준으로 행을 묶어 집계합니다."});
                    break;
                }
                case HAVING:
                    out.add(new String[]{v.location, "HAVING " + exprFmt.renderExprText(c.cond),
                            " → 집계한 뒤 이 조건을 만족하는 그룹만 남습니다."});
                    break;
                default:
                    break;
            }
        }
    }

    private String whereNote(SqlParser.Expr p, Visit v) {
        List<SqlParser.ColumnRef> refs = new ArrayList<SqlParser.ColumnRef>();
        SqlParser.findColumnRefs(p, refs);
        Set<String> quals = new LinkedHashSet<String>();
        boolean outer = false;
        String outerQual = null;
        for (SqlParser.ColumnRef r : refs) {
            if (r.qualifier != null) {
                quals.add(r.qualifier);
            }
            if (r.outerJoinMark) {
                outer = true;
                outerQual = r.qualifier;
            }
        }
        List<SqlTokenizer.Token> ts = new ArrayList<SqlTokenizer.Token>();
        SqlParser.collectTokens(p, ts);
        boolean rownum = false;
        boolean sub = false;
        for (SqlTokenizer.Token t : ts) {
            if (t.is("ROWNUM")) {
                rownum = true;
            }
            if (t.is("SELECT")) {
                sub = true;
            }
        }
        if (outer) {
            boolean used = outerQual != null && v.usedQualifiers.contains(outerQual);
            return "아우터 조인(+): 짝이 없어도 기준 행은 유지되고, " + (used ? "추적 중인 값이 오는 " : "")
                    + "(+) 쪽(" + (outerQual == null ? "?" : outerQual) + ") 컬럼은 NULL이 됩니다."
                    + (used ? nvlNote(v, outerQual) : "");
        }
        if (rownum) {
            return "ROWNUM 조건으로 결과 행 수가 제한됩니다.";
        }
        if (quals.size() >= 2) {
            return "조인 조건: 짝이 맞는 행만 남습니다.";
        }
        if (sub) {
            return "서브쿼리 조건을 만족하는 행만 대상입니다.";
        }
        return "이 조건을 만족하는 행만 대상입니다.";
    }

    private static boolean isConstantPredicate(SqlParser.Expr p) {
        List<SqlParser.ColumnRef> refs = new ArrayList<SqlParser.ColumnRef>();
        SqlParser.findColumnRefs(p, refs);
        if (!refs.isEmpty()) {
            return false;
        }
        List<SqlTokenizer.Token> ts = new ArrayList<SqlTokenizer.Token>();
        SqlParser.collectTokens(p, ts);
        for (SqlTokenizer.Token t : ts) {
            if (t.type == SqlTokenizer.Type.BIND || t.type == SqlTokenizer.Type.WORD) {
                return false;
            }
        }
        return true;
    }

    /** 추적 식에서 해당 별칭 컬럼을 NVL 류로 감쌌다면 그 설명 */
    private String nvlNote(Visit v, String qualifier) {
        if (v.item == null) {
            return "";
        }
        List<SqlParser.GroupNode> calls = new ArrayList<SqlParser.GroupNode>();
        findCalls(v.item.expr, calls);
        for (SqlParser.GroupNode g : calls) {
            String fn = g.functionName == null ? "" : g.functionName;
            if ((fn.equals("NVL") || fn.equals("COALESCE")) && g.args.size() >= 2) {
                List<SqlParser.ColumnRef> refs = new ArrayList<SqlParser.ColumnRef>();
                SqlParser.findColumnRefs(g.args.get(0), refs);
                for (SqlParser.ColumnRef r : refs) {
                    if (qualifier.equals(r.qualifier)) {
                        String d = exprFmt.renderExprText(g.args.get(1));
                        return " 이때 " + fn + "에 의해 " + d + ro(d) + " 처리됩니다.";
                    }
                }
            }
        }
        return "";
    }

    private static void findCalls(SqlParser.Expr e, List<SqlParser.GroupNode> out) {
        if (e == null) {
            return;
        }
        for (SqlParser.Node n : e.parts) {
            if (n instanceof SqlParser.GroupNode) {
                SqlParser.GroupNode g = (SqlParser.GroupNode) n;
                if (g.functionCall) {
                    out.add(g);
                }
                for (SqlParser.Expr a : g.args) {
                    findCalls(a, out);
                }
            } else if (n instanceof SqlParser.CaseNode) {
                SqlParser.CaseNode c = (SqlParser.CaseNode) n;
                findCalls(c.subject, out);
                for (SqlParser.When w : c.whens) {
                    findCalls(w.cond, out);
                    findCalls(w.result, out);
                }
                findCalls(c.elseExpr, out);
            }
        }
    }

    /** 최상위 AND 로 조건을 나눈다 (OR 가 최상위에 있으면 통째로 하나) */
    private static List<SqlParser.Expr> topLevelAnd(SqlParser.Expr e) {
        List<SqlParser.Expr> out = new ArrayList<SqlParser.Expr>();
        if (e == null) {
            return out;
        }
        for (SqlParser.Node n : e.parts) {
            if (n instanceof SqlParser.TokNode && ((SqlParser.TokNode) n).tok.is("OR") && !((SqlParser.TokNode) n).tok.betweenAnd) {
                out.add(e);
                return out;
            }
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
        return out;
    }

    // =====================================================================
    // 가공 로직 설명 (템플릿 기반)
    // =====================================================================

    private Visit curVisit;

    private String describe(SqlParser.Expr e, Visit v) {
        curVisit = v;
        String s = describeExpr(e);
        return s;
    }

    /** 식 전체를 문장으로. 단순 컬럼이면 null */
    private String describeExpr(SqlParser.Expr e) {
        if (e == null || e.isEmpty() || isSimpleColumn(e)) {
            return null;
        }
        List<SqlParser.Node> ps = e.parts;
        if (ps.size() == 1 && ps.get(0) instanceof SqlParser.CaseNode) {
            return describeCase((SqlParser.CaseNode) ps.get(0));
        }
        // 함수 하나 (+ OVER(...))
        if (ps.size() >= 2 && ps.get(0) instanceof SqlParser.TokNode && ps.get(1) instanceof SqlParser.GroupNode
                && ((SqlParser.GroupNode) ps.get(1)).functionCall) {
            SqlParser.GroupNode g = (SqlParser.GroupNode) ps.get(1);
            SqlParser.GroupNode over = null;
            if (ps.size() == 4 && ps.get(2) instanceof SqlParser.TokNode && ((SqlParser.TokNode) ps.get(2)).tok.is("OVER")
                    && ps.get(3) instanceof SqlParser.GroupNode) {
                over = (SqlParser.GroupNode) ps.get(3);
            }
            if (ps.size() == 2 || over != null) {
                String s = describeCall(g);
                if (over != null) {
                    s = describeOver(over) + s;
                }
                return s;
            }
        }
        if (ps.size() == 1 && ps.get(0) instanceof SqlParser.GroupNode && ((SqlParser.GroupNode) ps.get(0)).query != null) {
            return "스칼라 서브쿼리 결과 값을 사용합니다.";
        }
        if (ps.size() == 1 && ps.get(0) instanceof SqlParser.TokNode) {
            return "상수 " + ((SqlParser.TokNode) ps.get(0)).tok.display() + " 값을 사용합니다.";
        }
        // 연산식: 안쪽 함수 설명 + 연산
        List<String> inner = new ArrayList<String>();
        for (SqlParser.Node n : ps) {
            if (n instanceof SqlParser.GroupNode && ((SqlParser.GroupNode) n).functionCall) {
                String d = describeCall((SqlParser.GroupNode) n);
                if (d != null) {
                    inner.add(d);
                }
            } else if (n instanceof SqlParser.CaseNode) {
                inner.add(describeCase((SqlParser.CaseNode) n));
            }
        }
        String op = "식 「" + exprFmt.renderExprText(e) + "」 으로 계산합니다.";
        boolean concat = false;
        for (SqlParser.Node n : ps) {
            if (n instanceof SqlParser.TokNode && ((SqlParser.TokNode) n).tok.isSym("||")) {
                concat = true;
            }
        }
        if (concat) {
            op = "값을 이어 붙여(||) 「" + exprFmt.renderExprText(e) + "」 문자열을 만듭니다.";
        }
        if (inner.isEmpty()) {
            return op;
        }
        StringBuilder sb = new StringBuilder();
        for (String s : inner) {
            sb.append(connective(s)).append(' ');
        }
        return sb + op;
    }

    /** 함수 호출 설명. 인자가 가공 식이면 먼저 설명하고 "그 결과" 로 이어 붙인다. */
    private String describeCall(SqlParser.GroupNode g) {
        String fn = g.functionName == null ? "" : g.functionName.toUpperCase(Locale.ROOT);
        List<SqlParser.Expr> a = g.args;
        String pre = "";
        String x = a.isEmpty() ? "" : subject(a.get(0));
        if (!a.isEmpty() && !isSimpleColumn(a.get(0)) && !isLiteral(a.get(0))) {
            String d = describeExpr(a.get(0));
            if (d != null && !fn.equals("COUNT")) {
                pre = connective(d) + " ";
                x = "그 결과";
            }
        }
        String s;
        if (fn.equals("NVL") && a.size() == 2) {
            s = x + " 값이 NULL이면 " + val(a.get(1)) + ro(val(a.get(1))) + " 바꿉니다.";
        } else if (fn.equals("NVL2") && a.size() == 3) {
            s = x + " 값이 NULL이 아니면 " + val(a.get(1)) + ", NULL이면 " + val(a.get(2)) + ro(val(a.get(2))) + " 바꿉니다.";
        } else if (fn.equals("COALESCE")) {
            s = "앞에서부터 NULL이 아닌 첫 값을 사용합니다 (" + argList(a) + ").";
        } else if (fn.equals("DECODE") && a.size() >= 3) {
            StringBuilder sb = new StringBuilder(x + " 값이 ");
            int i = 1;
            for (; i + 1 < a.size(); i += 2) {
                if (i > 1) {
                    sb.append(", ");
                }
                sb.append(val(a.get(i))).append(" 이면 ").append(val(a.get(i + 1)));
            }
            String def = i < a.size() ? val(a.get(i)) : "NULL";
            sb.append(", 그 밖에는 ").append(def).append(ro(def)).append(" 바꿉니다.");
            s = sb.toString();
        } else if (fn.equals("SUM")) {
            s = x + "의 합계를 구합니다." + groupNote();
        } else if (fn.equals("AVG")) {
            s = x + "의 평균을 구합니다." + groupNote();
        } else if (fn.equals("COUNT")) {
            s = (a.size() == 1 && exprFmt.renderExprText(a.get(0)).equals("*") ? "행" : x) + " 건수를 셉니다." + groupNote();
        } else if (fn.equals("MAX")) {
            s = x + "의 최댓값을 구합니다." + groupNote();
        } else if (fn.equals("MIN")) {
            s = x + "의 최솟값을 구합니다." + groupNote();
        } else if (fn.equals("LISTAGG") || fn.equals("WM_CONCAT")) {
            s = x + " 값들을 하나의 문자열로 이어 붙입니다." + groupNote();
        } else if (fn.equals("ROW_NUMBER")) {
            s = "순번을 매깁니다.";
        } else if (fn.equals("RANK")) {
            s = "순위를 매깁니다 (같은 값은 같은 순위, 다음 순위는 건너뜀).";
        } else if (fn.equals("DENSE_RANK")) {
            s = "순위를 매깁니다 (같은 값은 같은 순위, 다음 순위는 이어짐).";
        } else if (fn.equals("LAG")) {
            s = "이전 행의 " + x + " 값을 가져옵니다.";
        } else if (fn.equals("LEAD")) {
            s = "다음 행의 " + x + " 값을 가져옵니다.";
        } else if (fn.equals("TO_CHAR")) {
            s = x + " 값을 " + (a.size() > 1 ? val(a.get(1)) + " 형식의 " : "") + "문자로 바꿉니다.";
        } else if (fn.equals("TO_DATE")) {
            s = x + " 값을 " + (a.size() > 1 ? val(a.get(1)) + " 형식으로 읽어 " : "") + "날짜로 바꿉니다.";
        } else if (fn.equals("TO_NUMBER")) {
            s = x + " 값을 숫자로 바꿉니다.";
        } else if ((fn.equals("SUBSTR") || fn.equals("SUBSTRB")) && a.size() >= 2) {
            s = x + " 값의 " + val(a.get(1)) + "번째 글자부터 " + (a.size() > 2 ? val(a.get(2)) + "글자를" : "끝까지") + " 잘라냅니다.";
        } else if (fn.equals("TRIM") || fn.equals("LTRIM") || fn.equals("RTRIM")) {
            s = x + " 값의 " + (fn.equals("TRIM") ? "앞뒤" : fn.equals("LTRIM") ? "왼쪽" : "오른쪽") + " 공백(또는 지정 문자)을 없앱니다.";
        } else if (fn.equals("UPPER") || fn.equals("LOWER")) {
            s = x + " 값을 " + (fn.equals("UPPER") ? "대문자" : "소문자") + "로 바꿉니다.";
        } else if (fn.equals("ROUND") || fn.equals("TRUNC")) {
            s = x + " 값을 " + (a.size() > 1 ? val(a.get(1)) + " 자리에서 " : "") + (fn.equals("ROUND") ? "반올림합니다." : "버림합니다.");
        } else if ((fn.equals("LPAD") || fn.equals("RPAD")) && a.size() >= 2) {
            s = x + " 값의 " + (fn.equals("LPAD") ? "왼쪽" : "오른쪽") + "을 " + (a.size() > 2 ? val(a.get(2)) : "' '")
                    + ro(a.size() > 2 ? val(a.get(2)) : "' '") + " 채워 " + val(a.get(1)) + "자리로 만듭니다.";
        } else if (fn.equals("REPLACE") && a.size() >= 2) {
            String r = a.size() > 2 ? val(a.get(2)) : "''";
            s = x + " 값 안의 " + val(a.get(1)) + " 을(를) " + r + ro(r) + " 바꿉니다.";
        } else if (fn.equals("ABS")) {
            s = x + " 값의 절댓값을 구합니다.";
        } else if (fn.equals("GREATEST") || fn.equals("LEAST")) {
            s = "(" + argList(a) + ") 중 " + (fn.equals("GREATEST") ? "가장 큰" : "가장 작은") + " 값을 사용합니다.";
        } else {
            s = fn + " 함수를 적용합니다 (" + argList(a) + ").";
        }
        return pre + s;
    }

    private String describeOver(SqlParser.GroupNode over) {
        String text = exprFmt.renderExprText(over.args.isEmpty() ? new SqlParser.Expr() : over.args.get(0));
        return "분석 함수: (" + text + ") 범위에서 ";
    }

    private String groupNote() {
        if (curVisit != null && curVisit.block.get(SqlParser.ClauseKind.GROUP_BY) != null) {
            return " (GROUP BY 기준 그룹별)";
        }
        return "";
    }

    private String describeCase(SqlParser.CaseNode c) {
        StringBuilder sb = new StringBuilder();
        String pre = "";
        String subj = null;
        if (c.subject != null) {
            subj = subject(c.subject);
            sb.append(subj).append(" 값이 ");
        } else {
            // 조건 안의 NVL(x, v) 를 먼저 설명: "x 값이 NULL이면 v 로 바꾼 뒤,"
            for (SqlParser.When w : c.whens) {
                List<SqlParser.GroupNode> calls = new ArrayList<SqlParser.GroupNode>();
                findCalls(w.cond, calls);
                for (SqlParser.GroupNode g : calls) {
                    if ("NVL".equals(g.functionName) && g.args.size() == 2 && isSimpleColumn(g.args.get(0))) {
                        String v = val(g.args.get(1));
                        pre = subject(g.args.get(0)) + " 값이 NULL이면 " + v + ro(v) + " 바꾼 뒤, ";
                        break;
                    }
                }
                if (!pre.isEmpty()) {
                    break;
                }
            }
        }
        String lastSubj = null;
        for (int i = 0; i < c.whens.size(); i++) {
            SqlParser.When w = c.whens.get(i);
            if (i > 0) {
                sb.append(", ");
            }
            if (c.subject != null) {
                sb.append(val(w.cond)).append(" 이면 ");
            } else {
                String[] cs = condPhrase(w.cond);
                if (cs[0] != null && !cs[0].equals(lastSubj) && !(pre.length() > 0 && i == 0 && cs[2] != null)) {
                    sb.append(cs[0]).append(" 값이 ");
                }
                lastSubj = cs[0];
                sb.append(cs[1]).append(' ');
            }
            sb.append(val(w.result));
        }
        String def = c.elseExpr != null ? val(c.elseExpr) : "NULL";
        sb.append(", 그 밖에는 ").append(def).append(ro(def)).append(" 바꿉니다.");
        return pre + sb;
    }

    /**
     * 조건을 [주어, 서술, NVL 사용 여부] 로. 예) NVL(B.SAL,0) >= 5000 → [SAL, "5000 이상이면", "NVL"]
     */
    private String[] condPhrase(SqlParser.Expr cond) {
        List<SqlParser.Node> ps = cond.parts;
        int opIdx = -1;
        for (int i = 0; i < ps.size(); i++) {
            if (ps.get(i) instanceof SqlParser.TokNode) {
                SqlTokenizer.Token t = ((SqlParser.TokNode) ps.get(i)).tok;
                if ((t.is("AND") || t.is("OR")) && !t.betweenAnd) {
                    return new String[]{null, "「" + exprFmt.renderExprText(cond) + "」 조건이 참이면", null};
                }
                if (opIdx < 0 && ((t.type == SqlTokenizer.Type.OPERATOR && SqlParser.COMPARE_OPS.contains(t.text))
                        || t.is("IS") || t.is("IN") || t.is("LIKE") || t.is("BETWEEN") || t.is("NOT"))) {
                    opIdx = i;
                }
            }
        }
        if (opIdx <= 0) {
            return new String[]{null, "「" + exprFmt.renderExprText(cond) + "」 조건이 참이면", null};
        }
        SqlParser.Expr left = cond.sub(0, opIdx);
        String nvl = null;
        String subj;
        if (left.parts.size() == 2 && left.parts.get(1) instanceof SqlParser.GroupNode
                && "NVL".equals(((SqlParser.GroupNode) left.parts.get(1)).functionName)
                && isSimpleColumn(((SqlParser.GroupNode) left.parts.get(1)).args.get(0))) {
            subj = subject(((SqlParser.GroupNode) left.parts.get(1)).args.get(0));
            nvl = "NVL";
        } else if (isSimpleColumn(left)) {
            subj = subject(left);
        } else {
            subj = "「" + exprFmt.renderExprText(left) + "」";
        }
        // 연산자 이후
        List<String> opWords = new ArrayList<String>();
        int i = opIdx;
        while (i < ps.size() && ps.get(i) instanceof SqlParser.TokNode) {
            SqlTokenizer.Token t = ((SqlParser.TokNode) ps.get(i)).tok;
            if (t.type == SqlTokenizer.Type.OPERATOR || t.is("IS") || t.is("NOT") || t.is("IN") || t.is("LIKE")
                    || t.is("BETWEEN")) {
                opWords.add(t.upper());
                i++;
            } else {
                break;
            }
        }
        String op = join(opWords, " ");
        SqlParser.Expr right = cond.sub(i, ps.size());
        String r = exprFmt.renderExprText(right);
        String phrase;
        if (op.equals("=")) {
            phrase = r + " 이면";
        } else if (op.equals("<>") || op.equals("!=") || op.equals("^=") || op.equals("&LT;&GT;")) {
            phrase = r + " 이(가) 아니면";
        } else if (op.equals(">=") || op.equals("&GT;=")) {
            phrase = r + " 이상이면";
        } else if (op.equals(">") || op.equals("&GT;")) {
            phrase = r + " 초과이면";
        } else if (op.equals("<=") || op.equals("&LT;=")) {
            phrase = r + " 이하이면";
        } else if (op.equals("<") || op.equals("&LT;")) {
            phrase = r + " 미만이면";
        } else if (op.equals("IS") && r.equalsIgnoreCase("NULL")) {
            phrase = "NULL이면";
        } else if (op.equals("IS NOT") && r.equalsIgnoreCase("NULL")) {
            phrase = "NULL이 아니면";
        } else if (op.equals("IN")) {
            phrase = r + " 중 하나이면";
        } else if (op.equals("NOT IN")) {
            phrase = r + " 에 없으면";
        } else if (op.equals("LIKE")) {
            phrase = r + " 패턴과 일치하면";
        } else if (op.equals("BETWEEN")) {
            phrase = r.replaceFirst("(?i) AND ", " ~ ") + " 사이이면";
        } else {
            phrase = "「" + exprFmt.renderExprText(cond) + "」 조건이 참이면";
            subj = null;
        }
        return new String[]{subj, phrase, nvl};
    }

    /** 문장 연결형: "바꿉니다." → "바꾼 뒤," */
    private static String connective(String s) {
        String[][] rep = {{"바꿉니다.", "바꾼 뒤,"}, {"구합니다.", "구한 뒤,"}, {"셉니다.", "센 뒤,"},
                {"붙입니다.", "붙인 뒤,"}, {"잘라냅니다.", "잘라낸 뒤,"}, {"없앱니다.", "없앤 뒤,"},
                {"사용합니다.", "사용한 뒤,"}, {"반올림합니다.", "반올림한 뒤,"}, {"버림합니다.", "버림한 뒤,"},
                {"만듭니다.", "만든 뒤,"}, {"계산합니다.", "계산한 뒤,"}, {"가져옵니다.", "가져온 뒤,"},
                {"매깁니다.", "매긴 뒤,"}, {"적용합니다.", "적용한 뒤,"}};
        for (String[] r : rep) {
            int i = s.lastIndexOf(r[0]);
            if (i >= 0) {
                return s.substring(0, i) + r[1] + s.substring(i + r[0].length());
            }
        }
        return s + " 그 다음,";
    }

    /** 컬럼 참조를 사람이 읽기 쉬운 이름으로 (명세가 있으면 "설명(컬럼)") */
    private String subject(SqlParser.Expr e) {
        if (isSimpleColumn(e)) {
            List<SqlParser.ColumnRef> refs = new ArrayList<SqlParser.ColumnRef>();
            SqlParser.findColumnRefs(e, refs);
            if (refs.size() == 1) {
                SqlParser.ColumnRef r = refs.get(0);
                String desc = null;
                if (spec != null && curVisit != null) {
                    String table = null;
                    if (r.qualifier != null) {
                        SqlParser.FromItem fi = findSource(curVisit.block, r.qualifier);
                        if (fi != null && fi.kind == SqlParser.FromKind.TABLE) {
                            table = fi.tableName;
                        }
                    }
                    if (table != null) {
                        desc = spec.columnDesc(table, r.column);
                    }
                }
                return desc != null && !desc.isEmpty() ? desc + "(" + r.column + ")" : r.column;
            }
        }
        return "「" + exprFmt.renderExprText(e) + "」";
    }

    private String val(SqlParser.Expr e) {
        if (isSimpleColumn(e)) {
            return subject(e);
        }
        return exprFmt.renderExprText(e);
    }

    private String argList(List<SqlParser.Expr> a) {
        List<String> s = new ArrayList<String>();
        for (SqlParser.Expr e : a) {
            s.add(exprFmt.renderExprText(e));
        }
        return join(s, ", ");
    }

    /** 조사 "로/으로" 선택 (마지막 글자의 받침 기준) */
    static String ro(String word) {
        String w = word;
        while (w.length() > 0 && "')\" ".indexOf(w.charAt(w.length() - 1)) >= 0) {
            w = w.substring(0, w.length() - 1);
        }
        if (w.isEmpty()) {
            return "로";
        }
        char c = w.charAt(w.length() - 1);
        if (c >= 0xAC00 && c <= 0xD7A3) {
            int jong = (c - 0xAC00) % 28;
            return (jong == 0 || jong == 8) ? "로" : "으로";
        }
        if (Character.isDigit(c)) {
            return "036".indexOf(c) >= 0 ? "으로" : "로";
        }
        char u = Character.toUpperCase(c);
        return (u == 'M' || u == 'N') ? "으로" : "로";
    }

    // =====================================================================
    // 보조
    // =====================================================================

    private static boolean isSimpleColumn(SqlParser.Expr e) {
        if (e == null || e.isEmpty()) {
            return false;
        }
        List<SqlParser.Node> ps = e.parts;
        for (int i = 0; i < ps.size(); i++) {
            if (!(ps.get(i) instanceof SqlParser.TokNode)) {
                return false;
            }
            SqlTokenizer.Token t = ((SqlParser.TokNode) ps.get(i)).tok;
            if (i % 2 == 0) {
                if (!(t.type == SqlTokenizer.Type.WORD || t.type == SqlTokenizer.Type.QUOTED_IDENT)
                        || (t.type == SqlTokenizer.Type.WORD && SqlParser.KEYWORDS.contains(t.upper()))) {
                    return false;
                }
            } else if (t.type != SqlTokenizer.Type.DOT) {
                return false;
            }
        }
        if (ps.size() % 2 == 0) {
            return false;
        }
        String last = ((SqlParser.TokNode) ps.get(ps.size() - 1)).tok.upper();
        return !SqlParser.PSEUDO.contains(last);
    }

    private static boolean isLiteral(SqlParser.Expr e) {
        return e.parts.size() == 1 && e.parts.get(0) instanceof SqlParser.TokNode
                && (((SqlParser.TokNode) e.parts.get(0)).tok.type == SqlTokenizer.Type.STRING
                || ((SqlParser.TokNode) e.parts.get(0)).tok.type == SqlTokenizer.Type.NUMBER);
    }

    private static String qualifierOf(SqlParser.Expr e) {
        List<SqlParser.ColumnRef> refs = new ArrayList<SqlParser.ColumnRef>();
        SqlParser.findColumnRefs(e, refs);
        return refs.size() == 1 ? refs.get(0).qualifier : null;
    }

    private static boolean hasStar(SqlParser.SelectBlock b) {
        for (SqlParser.Item it : b.items) {
            List<SqlParser.Node> ps = it.expr.parts;
            if (!ps.isEmpty() && ps.get(ps.size() - 1) instanceof SqlParser.TokNode
                    && ((SqlParser.TokNode) ps.get(ps.size() - 1)).tok.isSym("*")
                    && (ps.size() == 1 || (ps.size() >= 2 && ps.get(ps.size() - 2) instanceof SqlParser.TokNode
                    && ((SqlParser.TokNode) ps.get(ps.size() - 2)).tok.type == SqlTokenizer.Type.DOT))) {
                return true;
            }
        }
        return false;
    }

    private static void flatten(SqlParser.QueryNode q, List<SqlParser.SelectBlock> out) {
        for (Object b : q.branches) {
            if (b instanceof SqlParser.SelectBlock) {
                out.add((SqlParser.SelectBlock) b);
            } else if (((SqlParser.GroupNode) b).query != null) {
                flatten(((SqlParser.GroupNode) b).query, out);
            }
        }
    }

    private static void addCtes(Ctx ctx, SqlParser.QueryNode q) {
        if (q.with != null) {
            for (SqlParser.Cte c : q.with.ctes) {
                ctx.ctes.put(SqlParser.identName(c.name), c);
            }
        }
    }

    private static String norm(String s) {
        String t = s.trim();
        if (t.length() >= 2 && t.startsWith("\"") && t.endsWith("\"")) {
            return t.substring(1, t.length() - 1);
        }
        return t.toUpperCase(Locale.ROOT);
    }

    private static String strip(String loc) {
        return loc.startsWith("[") && loc.endsWith("]") ? loc.substring(1, loc.length() - 1) : loc;
    }

    static String join(List<String> list, String sep) {
        StringBuilder sb = new StringBuilder();
        for (String s : list) {
            if (sb.length() > 0) {
                sb.append(sep);
            }
            sb.append(s);
        }
        return sb.toString();
    }
}
