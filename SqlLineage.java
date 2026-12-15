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
            sb.append("\uB300\uC0C1 \uCEEC\uB7FC: ").append(target).append('\n');
            if (message != null) {
                sb.append(message).append('\n');
                if (!candidates.isEmpty()) {
                    sb.append("\uD6C4\uBCF4 \uBAA9\uB85D:\n");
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
                sb.append("\uCD94\uC801 \uACBD\uB85C (\uCD5C\uC885 \uACB0\uACFC \u2192 \uC6D0\uCC9C):\n");
                for (Step s : t.steps) {
                    sb.append(s.depth).append("\uB2E8\uACC4: ").append(s.location).append(' ').append(s.expr).append('\n');
                }
                sb.append("\uC6D0\uCC9C: ");
                if (t.origins.isEmpty()) {
                    sb.append("\uC5C6\uC74C (\uC0C1\uC218 \uB610\uB294 \uCEEC\uB7FC \uCC38\uC870\uAC00 \uC5C6\uB294 \uC2DD)");
                } else {
                    sb.append(join(new ArrayList<String>(t.origins), ", "));
                }
                sb.append('\n');
                sb.append("\uAC00\uACF5 \uB85C\uC9C1: ");
                if (t.logic.isEmpty()) {
                    sb.append("\uAC00\uACF5 \uC5C6\uC774 \uC6D0\uCC9C \uAC12\uC744 \uADF8\uB300\uB85C \uC804\uB2EC\uD569\uB2C8\uB2E4.");
                } else if (t.logic.size() == 1) {
                    sb.append(t.logic.get(0));
                } else {
                    for (String l : t.logic) {
                        sb.append("\n- ").append(l);
                    }
                }
                sb.append('\n');
                sb.append("\uC601\uD5A5 \uC870\uAC74:\n");
                if (t.conditions.isEmpty()) {
                    sb.append("- \uC5C6\uC74C\n");
                } else {
                    for (String c : t.conditions) {
                        sb.append(c).append('\n');
                    }
                }
                sb.append("\uC601\uD5A5 \uC694\uC18C\uB9CC \uB0A8\uAE34 \uCFFC\uB9AC(\uCD95\uC57D):\n");
                for (String e : t.extracts) {
                    sb.append(e).append('\n');
                }
            }
            return sb.toString();
        }

        /**
         * \uCD95\uC57D \uCFFC\uB9AC(\uC601\uD5A5 \uC694\uC18C\uB9CC \uB0A8\uAE34 \uCFFC\uB9AC)\uB9CC \uBAA8\uC544\uC11C \uB3CC\uB824\uC900\uB2E4. GUI \uACB0\uACFC \uCC3D\uC5D0 SQL \uB9CC \uAE54\uB054\uD788 \uBCF4\uC5EC\uC904 \uB54C \uC4F4\uB2E4.
         * \uCD94\uC801 \uC2E4\uD328/\uC560\uB9E4(message \uAC00 \uC788\uC744 \uB54C)\uBA74 \uBE48 \uBB38\uC790\uC5F4.
         */
        public String extractsOnly() {
            if (message != null) {
                return "";
            }
            StringBuilder sb = new StringBuilder();
            for (Trace t : traces) {
                if (t.branchLabel != null) {
                    sb.append('[').append(t.branchLabel).append("]\n");
                }
                for (String e : t.extracts) {
                    sb.append(e).append('\n');
                }
                sb.append('\n');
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
            r.message = "\uCEEC\uB7FC \uCD94\uC801\uC740 SELECT \uBB38(\uB610\uB294 INSERT ... SELECT)\uC5D0\uC11C\uB9CC \uD560 \uC218 \uC788\uC2B5\uB2C8\uB2E4.";
            return r;
        }
        Ctx ctx = new Ctx(null);
        addCtes(ctx, st.query);
        List<SqlParser.SelectBlock> branches = new ArrayList<SqlParser.SelectBlock>();
        flatten(st.query, branches);
        if (branches.isEmpty()) {
            r.message = "SELECT \uBE14\uB85D\uC744 \uCC3E\uC744 \uC218 \uC5C6\uC2B5\uB2C8\uB2E4.";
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
            r.message = "\uAC19\uC740 \uC774\uB984\uC758 \uACB0\uACFC \uCEEC\uB7FC\uC774 \uC5EC\uB7EC \uAC1C\uB77C \uB300\uC0C1\uC744 \uC815\uD560 \uC218 \uC5C6\uC2B5\uB2C8\uB2E4. \uBCC4\uCE6D\uC744 \uB2E4\uB974\uAC8C \uD558\uAC70\uB098 \uC544\uB798 \uD6C4\uBCF4\uC5D0\uC11C \uACE8\uB77C \uC8FC\uC138\uC694.";
            for (int i : matches) {
                r.candidates.add((i + 1) + "\uBC88\uC9F8 \uD56D\uBAA9: " + exprFmt.renderExprText(first.items.get(i).expr));
            }
            return r;
        }
        if (matches.isEmpty() && !star) {
            r.message = "\uCD5C\uC885 SELECT \uACB0\uACFC\uC5D0\uC11C '" + want + "' \uCEEC\uB7FC\uC744 \uCC3E\uC744 \uC218 \uC5C6\uC2B5\uB2C8\uB2E4.";
            for (int i = 0; i < first.items.size(); i++) {
                SqlParser.Item it = first.items.get(i);
                String n = it.outputName();
                r.candidates.add(n != null ? n : (i + 1) + "\uBC88\uC9F8 \uD56D\uBAA9(\uBCC4\uCE6D \uC5C6\uC74C, \uC774\uB984 \uD655\uC778 \uBD88\uAC00): " + exprFmt.renderExprText(it.expr));
            }
            return r;
        }
        for (int b = 0; b < branches.size(); b++) {
            Trace t = new Trace();
            if (branches.size() > 1) {
                t.branchLabel = "UNION \uBE14\uB85D " + (b + 1);
            }
            SqlParser.SelectBlock blk = branches.get(b);
            Ctx bctx = new Ctx(ctx);
            bctx.block = blk;
            String loc = "[\uBA54\uC778 \uCFFC\uB9AC]";
            guard = 0;
            if (!matches.isEmpty()) {
                int idx = matches.get(0);
                if (idx < blk.items.size()) {
                    traceItem(t, blk, blk.items.get(idx), 1, loc, bctx);
                } else {
                    t.origins.add("\uD655\uC778 \uBD88\uAC00 (UNION \uBE14\uB85D " + (b + 1) + "\uC758 \uD56D\uBAA9 \uC218\uAC00 \uCCAB \uBE14\uB85D\uACFC \uB2E4\uB985\uB2C8\uB2E4)");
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
                String sloc = "[" + strip(loc) + " / \uC11C\uBE0C\uCFFC\uB9AC " + k + "]";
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
                t.origins.add("\uD655\uC778 \uBD88\uAC00 (" + ref + ": \uBCC4\uCE6D " + ref.qualifier + " \uC744(\uB97C) FROM \uC808\uC5D0\uC11C \uCC3E\uC744 \uC218 \uC5C6\uC74C)");
                return;
            }
        } else {
            List<SqlParser.FromItem> cands = candidates(blk, ref.column, ctx);
            if (cands.size() == 1) {
                src = cands.get(0);
            } else {
                // 같은 블록의 SELECT 별칭을 ORDER BY 등에서 참조하는 경우는 여기서 다루지 않는다.
                t.origins.add("\uD655\uC778 \uBD88\uAC00 (" + ref.column + ": \uBCC4\uCE6D \uC5C6\uC774 \uC4F0\uC5EC \uC18C\uC18D \uD14C\uC774\uBE14\uC744 \uC54C \uC218 \uC5C6\uC74C"
                        + (spec == null ? ", \uBA85\uC138\uB97C \uC8FC\uBA74 \uD655\uC778 \uAC00\uB2A5" : "") + ")");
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
            traceInto(t, src.subquery, column, depth + 1, "[\uC778\uB77C\uC778 \uBDF0 " + name + "]", sub);
        } else if (src.kind == SqlParser.FromKind.TABLE && ctx.ctes.containsKey(src.tableName)) {
            SqlParser.Cte cte = ctx.ctes.get(src.tableName);
            if (cte.body.query == null) {
                t.origins.add("\uD655\uC778 \uBD88\uAC00 (WITH\uC808 " + src.tableName + " \uC744(\uB97C) \uD574\uC11D\uD560 \uC218 \uC5C6\uC74C)");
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
            traceInto(t, cte.body.query, col, depth + 1, "[WITH\uC808 " + src.tableName + "]", sub);
        } else if (src.kind == SqlParser.FromKind.TABLE) {
            String table = src.tableName;
            if (spec != null && spec.hasTable(table) && !spec.hasColumn(table, column)) {
                t.origins.add(table + "." + column + " (\uBA85\uC138\uC5D0 \uC5C6\uB294 \uCEEC\uB7FC)");
            } else {
                t.origins.add(table + "." + column);
            }
        } else {
            t.origins.add("\uD655\uC778 \uBD88\uAC00 (" + (name == null ? "FROM \uD56D\uBAA9" : name) + "." + column + ": FROM \uD56D\uBAA9\uC744 \uD574\uC11D\uD560 \uC218 \uC5C6\uC74C)");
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
            String l = bs.size() > 1 ? "[" + strip(loc) + " / UNION \uBE14\uB85D " + (i + 1) + "]" : loc;
            Ctx c = new Ctx(base);
            c.block = b;
            if (pos >= 0 && pos < b.items.size()) {
                traceItem(t, b, b.items.get(pos), depth, l, c);
            } else if (hasStar(b)) {
                traceThroughStar(t, b, column, depth, l, c);
            } else {
                t.steps.add(new Step(depth, l, "(" + column + " \uCEEC\uB7FC \uC5C6\uC74C)"));
                t.origins.add("\uD655\uC778 \uBD88\uAC00 (" + strip(l) + " \uC5D0\uC11C " + column + " \uCEEC\uB7FC\uC744 \uCC3E\uC744 \uC218 \uC5C6\uC74C)");
            }
        }
    }

    /** SELECT * / A.* 를 통해 전달되는 컬럼 */
    private void traceThroughStar(Trace t, SqlParser.SelectBlock b, String column, int depth, String loc, Ctx ctx) {
        t.steps.add(new Step(depth, loc, "* (SELECT * \uB85C \uC804\uB2EC)"));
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
                t.origins.add("\uD655\uC778 \uBD88\uAC00 (SELECT * \uB85C \uC804\uB2EC\uB428: " + src.tableName + " \uC5D0 " + column
                        + " \uCEEC\uB7FC\uC774 \uC788\uB294\uC9C0 " + (spec == null ? "\uBA85\uC138 \uC5C6\uC774 \uD655\uC778\uD560 \uC218 \uC5C6\uC74C" : "\uBA85\uC138\uC5D0\uC11C \uCC3E\uC744 \uC218 \uC5C6\uC74C") + ")");
                return;
            }
            v.usedQualifiers.add(src.refName());
            followSource(t, src, column, depth, ctx);
        } else {
            t.origins.add("\uD655\uC778 \uBD88\uAC00 (SELECT * \uB85C \uC804\uB2EC\uB418\uC5B4 " + column + " \uC758 \uCD9C\uCC98 \uD14C\uC774\uBE14\uC744 \uC54C \uC218 \uC5C6\uC74C"
                    + (spec == null ? ", \uBA85\uC138\uB97C \uC8FC\uBA74 \uD655\uC778 \uAC00\uB2A5" : "") + ")");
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
        // 출력 보존: DISTINCT/UNIQUE 가 있으면 SELECT 목록을 줄이면 중복 제거 결과가 달라진다.
        // 이 경우 추적 컬럼만 남기지 않고 전체 컬럼을 그대로 둬 출력이 바뀌지 않게 한다.
        boolean distinct = hasDistinct(v.block);
        String note = null;
        if (v.item != null && !distinct) {
            // 안전하게 축약: 추적 항목만 남긴다 (나머지 SELECT 출력 항목 제거)
            SqlParser.Item it = new SqlParser.Item();
            it.expr = v.item.expr;
            it.asTok = v.item.asTok;
            it.alias = v.item.alias;
            b.items.add(it);
        } else {
            // 블록 전체(또는 DISTINCT라 축약 불가): 모든 컬럼 유지
            for (SqlParser.Item it : v.block.items) {
                b.items.add(it);
            }
            if (v.item != null && distinct && v.block.items.size() > 1) {
                note = "-- DISTINCT \uac00 \uc788\uc5b4 \ucd9c\ub825(\uc911\ubcf5 \uc81c\uac70 \uacb0\uacfc)\uc774 \ub2ec\ub77c\uc9c0\uc9c0 \uc54a\ub3c4\ub85d \uceec\ub7fc\uc744 \uadf8\ub300\ub85c \ub461\ub2c8\ub2e4.";
            }
        }
        for (SqlParser.Clause c : v.block.clauses) {
            if (c.kind == SqlParser.ClauseKind.ORDER_BY || c.kind == SqlParser.ClauseKind.OTHER
                    || c.kind == SqlParser.ClauseKind.INTO) {
                continue;
            }
            b.clauses.add(c);
        }
        String text = extractFmt.renderBlockText(b);
        return note == null ? text : note + "\n" + text;
    }

    /** SELECT DISTINCT / UNIQUE 여부 (ALL 은 중복을 제거하지 않으므로 제외) */
    private static boolean hasDistinct(SqlParser.SelectBlock b) {
        for (SqlTokenizer.Token t : b.quantifier) {
            if (t.is("DISTINCT") || t.is("UNIQUE")) {
                return true;
            }
        }
        return false;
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
                        note = "\uC870\uC778 \uC870\uAC74\uC5D0 \uB9DE\uB294 " + name + " \uD589\uC774 \uC5C6\uC73C\uBA74 " + name + " \uCABD \uAC12\uC774 NULL\uC774 \uB429\uB2C8\uB2E4."
                                + nvlNote(v, fi.refName());
                    } else {
                        note = "\uC544\uC6B0\uD130 \uC870\uC778: \uC870\uC778 \uC870\uAC74\uC5D0 \uB9DE\uB294 \uD589\uC774 \uC5C6\uC5B4\uB3C4 \uAE30\uC900 \uCABD \uD589\uC740 \uC720\uC9C0\uB429\uB2C8\uB2E4.";
                    }
                } else if (jt.startsWith("CROSS")) {
                    note = "\uBAA8\uB4E0 \uD589\uC758 \uC870\uD569(\uCE74\uD14C\uC2DC\uC548 \uACF1)\uC774 \uB9CC\uB4E4\uC5B4\uC9D1\uB2C8\uB2E4.";
                } else {
                    note = "\uC870\uC778 \uC870\uAC74\uC5D0 \uB9DE\uB294 \uD589\uB9CC \uB0A8\uC2B5\uB2C8\uB2E4.";
                }
                out.add(new String[]{v.location, text, "\n  \u2192 " + note});
            }
        }
        for (SqlParser.Clause c : b.clauses) {
            switch (c.kind) {
                case WHERE:
                    for (SqlParser.Expr p : topLevelAnd(c.cond)) {
                        if (isConstantPredicate(p)) {
                            continue; // 1 = 1 같은 항상 참인 조건은 생략
                        }
                        out.add(new String[]{v.location, "WHERE " + exprFmt.renderExprText(p), " \u2192 " + whereNote(p, v)});
                    }
                    break;
                case START_WITH:
                case CONNECT_BY:
                    out.add(new String[]{v.location, c.keywordText() + " " + exprFmt.renderExprText(c.cond),
                            " \u2192 \uACC4\uCE35 \uAD6C\uC870\uB97C \uD3BC\uCE58\uB294 \uC870\uAC74\uC785\uB2C8\uB2E4."});
                    break;
                case GROUP_BY: {
                    StringBuilder sb = new StringBuilder();
                    for (SqlParser.Item it : c.items) {
                        if (sb.length() > 0) {
                            sb.append(", ");
                        }
                        sb.append(exprFmt.renderExprText(it.expr));
                    }
                    out.add(new String[]{v.location, "GROUP BY " + sb, " \u2192 \uC774 \uAE30\uC900\uC73C\uB85C \uD589\uC744 \uBB36\uC5B4 \uC9D1\uACC4\uD569\uB2C8\uB2E4."});
                    break;
                }
                case HAVING:
                    out.add(new String[]{v.location, "HAVING " + exprFmt.renderExprText(c.cond),
                            " \u2192 \uC9D1\uACC4\uD55C \uB4A4 \uC774 \uC870\uAC74\uC744 \uB9CC\uC871\uD558\uB294 \uADF8\uB8F9\uB9CC \uB0A8\uC2B5\uB2C8\uB2E4."});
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
            return "\uC544\uC6B0\uD130 \uC870\uC778(+): \uC9DD\uC774 \uC5C6\uC5B4\uB3C4 \uAE30\uC900 \uD589\uC740 \uC720\uC9C0\uB418\uACE0, " + (used ? "\uCD94\uC801 \uC911\uC778 \uAC12\uC774 \uC624\uB294 " : "")
                    + "(+) \uCABD(" + (outerQual == null ? "?" : outerQual) + ") \uCEEC\uB7FC\uC740 NULL\uC774 \uB429\uB2C8\uB2E4."
                    + (used ? nvlNote(v, outerQual) : "");
        }
        if (rownum) {
            return "ROWNUM \uC870\uAC74\uC73C\uB85C \uACB0\uACFC \uD589 \uC218\uAC00 \uC81C\uD55C\uB429\uB2C8\uB2E4.";
        }
        if (quals.size() >= 2) {
            return "\uC870\uC778 \uC870\uAC74: \uC9DD\uC774 \uB9DE\uB294 \uD589\uB9CC \uB0A8\uC2B5\uB2C8\uB2E4.";
        }
        if (sub) {
            return "\uC11C\uBE0C\uCFFC\uB9AC \uC870\uAC74\uC744 \uB9CC\uC871\uD558\uB294 \uD589\uB9CC \uB300\uC0C1\uC785\uB2C8\uB2E4.";
        }
        return "\uC774 \uC870\uAC74\uC744 \uB9CC\uC871\uD558\uB294 \uD589\uB9CC \uB300\uC0C1\uC785\uB2C8\uB2E4.";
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
                        return " \uC774\uB54C " + fn + "\uC5D0 \uC758\uD574 " + d + ro(d) + " \uCC98\uB9AC\uB429\uB2C8\uB2E4.";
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
            return "\uC2A4\uCE7C\uB77C \uC11C\uBE0C\uCFFC\uB9AC \uACB0\uACFC \uAC12\uC744 \uC0AC\uC6A9\uD569\uB2C8\uB2E4.";
        }
        if (ps.size() == 1 && ps.get(0) instanceof SqlParser.TokNode) {
            return "\uC0C1\uC218 " + ((SqlParser.TokNode) ps.get(0)).tok.display() + " \uAC12\uC744 \uC0AC\uC6A9\uD569\uB2C8\uB2E4.";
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
        String op = "\uC2DD \u300C" + exprFmt.renderExprText(e) + "\u300D \uC73C\uB85C \uACC4\uC0B0\uD569\uB2C8\uB2E4.";
        boolean concat = false;
        for (SqlParser.Node n : ps) {
            if (n instanceof SqlParser.TokNode && ((SqlParser.TokNode) n).tok.isSym("||")) {
                concat = true;
            }
        }
        if (concat) {
            op = "\uAC12\uC744 \uC774\uC5B4 \uBD99\uC5EC(||) \u300C" + exprFmt.renderExprText(e) + "\u300D \uBB38\uC790\uC5F4\uC744 \uB9CC\uB4ED\uB2C8\uB2E4.";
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
                x = "\uADF8 \uACB0\uACFC";
            }
        }
        String s;
        if (fn.equals("NVL") && a.size() == 2) {
            s = x + " \uAC12\uC774 NULL\uC774\uBA74 " + val(a.get(1)) + ro(val(a.get(1))) + " \uBC14\uAFC9\uB2C8\uB2E4.";
        } else if (fn.equals("NVL2") && a.size() == 3) {
            s = x + " \uAC12\uC774 NULL\uC774 \uC544\uB2C8\uBA74 " + val(a.get(1)) + ", NULL\uC774\uBA74 " + val(a.get(2)) + ro(val(a.get(2))) + " \uBC14\uAFC9\uB2C8\uB2E4.";
        } else if (fn.equals("COALESCE")) {
            s = "\uC55E\uC5D0\uC11C\uBD80\uD130 NULL\uC774 \uC544\uB2CC \uCCAB \uAC12\uC744 \uC0AC\uC6A9\uD569\uB2C8\uB2E4 (" + argList(a) + ").";
        } else if (fn.equals("DECODE") && a.size() >= 3) {
            StringBuilder sb = new StringBuilder(x + " \uAC12\uC774 ");
            int i = 1;
            for (; i + 1 < a.size(); i += 2) {
                if (i > 1) {
                    sb.append(", ");
                }
                sb.append(val(a.get(i))).append(" \uC774\uBA74 ").append(val(a.get(i + 1)));
            }
            String def = i < a.size() ? val(a.get(i)) : "NULL";
            sb.append(", \uADF8 \uBC16\uC5D0\uB294 ").append(def).append(ro(def)).append(" \uBC14\uAFC9\uB2C8\uB2E4.");
            s = sb.toString();
        } else if (fn.equals("SUM")) {
            s = x + "\uC758 \uD569\uACC4\uB97C \uAD6C\uD569\uB2C8\uB2E4." + groupNote();
        } else if (fn.equals("AVG")) {
            s = x + "\uC758 \uD3C9\uADE0\uC744 \uAD6C\uD569\uB2C8\uB2E4." + groupNote();
        } else if (fn.equals("COUNT")) {
            s = (a.size() == 1 && exprFmt.renderExprText(a.get(0)).equals("*") ? "\uD589" : x) + " \uAC74\uC218\uB97C \uC149\uB2C8\uB2E4." + groupNote();
        } else if (fn.equals("MAX")) {
            s = x + "\uC758 \uCD5C\uB313\uAC12\uC744 \uAD6C\uD569\uB2C8\uB2E4." + groupNote();
        } else if (fn.equals("MIN")) {
            s = x + "\uC758 \uCD5C\uC19F\uAC12\uC744 \uAD6C\uD569\uB2C8\uB2E4." + groupNote();
        } else if (fn.equals("LISTAGG") || fn.equals("WM_CONCAT")) {
            s = x + " \uAC12\uB4E4\uC744 \uD558\uB098\uC758 \uBB38\uC790\uC5F4\uB85C \uC774\uC5B4 \uBD99\uC785\uB2C8\uB2E4." + groupNote();
        } else if (fn.equals("ROW_NUMBER")) {
            s = "\uC21C\uBC88\uC744 \uB9E4\uAE41\uB2C8\uB2E4.";
        } else if (fn.equals("RANK")) {
            s = "\uC21C\uC704\uB97C \uB9E4\uAE41\uB2C8\uB2E4 (\uAC19\uC740 \uAC12\uC740 \uAC19\uC740 \uC21C\uC704, \uB2E4\uC74C \uC21C\uC704\uB294 \uAC74\uB108\uB700).";
        } else if (fn.equals("DENSE_RANK")) {
            s = "\uC21C\uC704\uB97C \uB9E4\uAE41\uB2C8\uB2E4 (\uAC19\uC740 \uAC12\uC740 \uAC19\uC740 \uC21C\uC704, \uB2E4\uC74C \uC21C\uC704\uB294 \uC774\uC5B4\uC9D0).";
        } else if (fn.equals("LAG")) {
            s = "\uC774\uC804 \uD589\uC758 " + x + " \uAC12\uC744 \uAC00\uC838\uC635\uB2C8\uB2E4.";
        } else if (fn.equals("LEAD")) {
            s = "\uB2E4\uC74C \uD589\uC758 " + x + " \uAC12\uC744 \uAC00\uC838\uC635\uB2C8\uB2E4.";
        } else if (fn.equals("TO_CHAR")) {
            s = x + " \uAC12\uC744 " + (a.size() > 1 ? val(a.get(1)) + " \uD615\uC2DD\uC758 " : "") + "\uBB38\uC790\uB85C \uBC14\uAFC9\uB2C8\uB2E4.";
        } else if (fn.equals("TO_DATE")) {
            s = x + " \uAC12\uC744 " + (a.size() > 1 ? val(a.get(1)) + " \uD615\uC2DD\uC73C\uB85C \uC77D\uC5B4 " : "") + "\uB0A0\uC9DC\uB85C \uBC14\uAFC9\uB2C8\uB2E4.";
        } else if (fn.equals("TO_NUMBER")) {
            s = x + " \uAC12\uC744 \uC22B\uC790\uB85C \uBC14\uAFC9\uB2C8\uB2E4.";
        } else if ((fn.equals("SUBSTR") || fn.equals("SUBSTRB")) && a.size() >= 2) {
            s = x + " \uAC12\uC758 " + val(a.get(1)) + "\uBC88\uC9F8 \uAE00\uC790\uBD80\uD130 " + (a.size() > 2 ? val(a.get(2)) + "\uAE00\uC790\uB97C" : "\uB05D\uAE4C\uC9C0") + " \uC798\uB77C\uB0C5\uB2C8\uB2E4.";
        } else if (fn.equals("TRIM") || fn.equals("LTRIM") || fn.equals("RTRIM")) {
            s = x + " \uAC12\uC758 " + (fn.equals("TRIM") ? "\uC55E\uB4A4" : fn.equals("LTRIM") ? "\uC67C\uCABD" : "\uC624\uB978\uCABD") + " \uACF5\uBC31(\uB610\uB294 \uC9C0\uC815 \uBB38\uC790)\uC744 \uC5C6\uC571\uB2C8\uB2E4.";
        } else if (fn.equals("UPPER") || fn.equals("LOWER")) {
            s = x + " \uAC12\uC744 " + (fn.equals("UPPER") ? "\uB300\uBB38\uC790" : "\uC18C\uBB38\uC790") + "\uB85C \uBC14\uAFC9\uB2C8\uB2E4.";
        } else if (fn.equals("ROUND") || fn.equals("TRUNC")) {
            s = x + " \uAC12\uC744 " + (a.size() > 1 ? val(a.get(1)) + " \uC790\uB9AC\uC5D0\uC11C " : "") + (fn.equals("ROUND") ? "\uBC18\uC62C\uB9BC\uD569\uB2C8\uB2E4." : "\uBC84\uB9BC\uD569\uB2C8\uB2E4.");
        } else if ((fn.equals("LPAD") || fn.equals("RPAD")) && a.size() >= 2) {
            s = x + " \uAC12\uC758 " + (fn.equals("LPAD") ? "\uC67C\uCABD" : "\uC624\uB978\uCABD") + "\uC744 " + (a.size() > 2 ? val(a.get(2)) : "' '")
                    + ro(a.size() > 2 ? val(a.get(2)) : "' '") + " \uCC44\uC6CC " + val(a.get(1)) + "\uC790\uB9AC\uB85C \uB9CC\uB4ED\uB2C8\uB2E4.";
        } else if (fn.equals("REPLACE") && a.size() >= 2) {
            String r = a.size() > 2 ? val(a.get(2)) : "''";
            s = x + " \uAC12 \uC548\uC758 " + val(a.get(1)) + " \uC744(\uB97C) " + r + ro(r) + " \uBC14\uAFC9\uB2C8\uB2E4.";
        } else if (fn.equals("ABS")) {
            s = x + " \uAC12\uC758 \uC808\uB313\uAC12\uC744 \uAD6C\uD569\uB2C8\uB2E4.";
        } else if (fn.equals("GREATEST") || fn.equals("LEAST")) {
            s = "(" + argList(a) + ") \uC911 " + (fn.equals("GREATEST") ? "\uAC00\uC7A5 \uD070" : "\uAC00\uC7A5 \uC791\uC740") + " \uAC12\uC744 \uC0AC\uC6A9\uD569\uB2C8\uB2E4.";
        } else {
            s = fn + " \uD568\uC218\uB97C \uC801\uC6A9\uD569\uB2C8\uB2E4 (" + argList(a) + ").";
        }
        return pre + s;
    }

    private String describeOver(SqlParser.GroupNode over) {
        String text = exprFmt.renderExprText(over.args.isEmpty() ? new SqlParser.Expr() : over.args.get(0));
        return "\uBD84\uC11D \uD568\uC218: (" + text + ") \uBC94\uC704\uC5D0\uC11C ";
    }

    private String groupNote() {
        if (curVisit != null && curVisit.block.get(SqlParser.ClauseKind.GROUP_BY) != null) {
            return " (GROUP BY \uAE30\uC900 \uADF8\uB8F9\uBCC4)";
        }
        return "";
    }

    private String describeCase(SqlParser.CaseNode c) {
        StringBuilder sb = new StringBuilder();
        String pre = "";
        String subj = null;
        if (c.subject != null) {
            subj = subject(c.subject);
            sb.append(subj).append(" \uAC12\uC774 ");
        } else {
            // 조건 안의 NVL(x, v) 를 먼저 설명: "x 값이 NULL이면 v 로 바꾼 뒤,"
            for (SqlParser.When w : c.whens) {
                List<SqlParser.GroupNode> calls = new ArrayList<SqlParser.GroupNode>();
                findCalls(w.cond, calls);
                for (SqlParser.GroupNode g : calls) {
                    if ("NVL".equals(g.functionName) && g.args.size() == 2 && isSimpleColumn(g.args.get(0))) {
                        String v = val(g.args.get(1));
                        pre = subject(g.args.get(0)) + " \uAC12\uC774 NULL\uC774\uBA74 " + v + ro(v) + " \uBC14\uAFBC \uB4A4, ";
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
                sb.append(val(w.cond)).append(" \uC774\uBA74 ");
            } else {
                String[] cs = condPhrase(w.cond);
                if (cs[0] != null && !cs[0].equals(lastSubj) && !(pre.length() > 0 && i == 0 && cs[2] != null)) {
                    sb.append(cs[0]).append(" \uAC12\uC774 ");
                }
                lastSubj = cs[0];
                sb.append(cs[1]).append(' ');
            }
            sb.append(val(w.result));
        }
        String def = c.elseExpr != null ? val(c.elseExpr) : "NULL";
        sb.append(", \uADF8 \uBC16\uC5D0\uB294 ").append(def).append(ro(def)).append(" \uBC14\uAFC9\uB2C8\uB2E4.");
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
                    return new String[]{null, "\u300C" + exprFmt.renderExprText(cond) + "\u300D \uC870\uAC74\uC774 \uCC38\uC774\uBA74", null};
                }
                if (opIdx < 0 && ((t.type == SqlTokenizer.Type.OPERATOR && SqlParser.COMPARE_OPS.contains(t.text))
                        || t.is("IS") || t.is("IN") || t.is("LIKE") || t.is("BETWEEN") || t.is("NOT"))) {
                    opIdx = i;
                }
            }
        }
        if (opIdx <= 0) {
            return new String[]{null, "\u300C" + exprFmt.renderExprText(cond) + "\u300D \uC870\uAC74\uC774 \uCC38\uC774\uBA74", null};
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
            subj = "\u300C" + exprFmt.renderExprText(left) + "\u300D";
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
            phrase = r + " \uC774\uBA74";
        } else if (op.equals("<>") || op.equals("!=") || op.equals("^=") || op.equals("&LT;&GT;")) {
            phrase = r + " \uC774(\uAC00) \uC544\uB2C8\uBA74";
        } else if (op.equals(">=") || op.equals("&GT;=")) {
            phrase = r + " \uC774\uC0C1\uC774\uBA74";
        } else if (op.equals(">") || op.equals("&GT;")) {
            phrase = r + " \uCD08\uACFC\uC774\uBA74";
        } else if (op.equals("<=") || op.equals("&LT;=")) {
            phrase = r + " \uC774\uD558\uC774\uBA74";
        } else if (op.equals("<") || op.equals("&LT;")) {
            phrase = r + " \uBBF8\uB9CC\uC774\uBA74";
        } else if (op.equals("IS") && r.equalsIgnoreCase("NULL")) {
            phrase = "NULL\uC774\uBA74";
        } else if (op.equals("IS NOT") && r.equalsIgnoreCase("NULL")) {
            phrase = "NULL\uC774 \uC544\uB2C8\uBA74";
        } else if (op.equals("IN")) {
            phrase = r + " \uC911 \uD558\uB098\uC774\uBA74";
        } else if (op.equals("NOT IN")) {
            phrase = r + " \uC5D0 \uC5C6\uC73C\uBA74";
        } else if (op.equals("LIKE")) {
            phrase = r + " \uD328\uD134\uACFC \uC77C\uCE58\uD558\uBA74";
        } else if (op.equals("BETWEEN")) {
            phrase = r.replaceFirst("(?i) AND ", " ~ ") + " \uC0AC\uC774\uC774\uBA74";
        } else {
            phrase = "\u300C" + exprFmt.renderExprText(cond) + "\u300D \uC870\uAC74\uC774 \uCC38\uC774\uBA74";
            subj = null;
        }
        return new String[]{subj, phrase, nvl};
    }

    /** 문장 연결형: "바꿉니다." → "바꾼 뒤," */
    private static String connective(String s) {
        String[][] rep = {{"\uBC14\uAFC9\uB2C8\uB2E4.", "\uBC14\uAFBC \uB4A4,"}, {"\uAD6C\uD569\uB2C8\uB2E4.", "\uAD6C\uD55C \uB4A4,"}, {"\uC149\uB2C8\uB2E4.", "\uC13C \uB4A4,"},
                {"\uBD99\uC785\uB2C8\uB2E4.", "\uBD99\uC778 \uB4A4,"}, {"\uC798\uB77C\uB0C5\uB2C8\uB2E4.", "\uC798\uB77C\uB0B8 \uB4A4,"}, {"\uC5C6\uC571\uB2C8\uB2E4.", "\uC5C6\uC564 \uB4A4,"},
                {"\uC0AC\uC6A9\uD569\uB2C8\uB2E4.", "\uC0AC\uC6A9\uD55C \uB4A4,"}, {"\uBC18\uC62C\uB9BC\uD569\uB2C8\uB2E4.", "\uBC18\uC62C\uB9BC\uD55C \uB4A4,"}, {"\uBC84\uB9BC\uD569\uB2C8\uB2E4.", "\uBC84\uB9BC\uD55C \uB4A4,"},
                {"\uB9CC\uB4ED\uB2C8\uB2E4.", "\uB9CC\uB4E0 \uB4A4,"}, {"\uACC4\uC0B0\uD569\uB2C8\uB2E4.", "\uACC4\uC0B0\uD55C \uB4A4,"}, {"\uAC00\uC838\uC635\uB2C8\uB2E4.", "\uAC00\uC838\uC628 \uB4A4,"},
                {"\uB9E4\uAE41\uB2C8\uB2E4.", "\uB9E4\uAE34 \uB4A4,"}, {"\uC801\uC6A9\uD569\uB2C8\uB2E4.", "\uC801\uC6A9\uD55C \uB4A4,"}};
        for (String[] r : rep) {
            int i = s.lastIndexOf(r[0]);
            if (i >= 0) {
                return s.substring(0, i) + r[1] + s.substring(i + r[0].length());
            }
        }
        return s + " \uADF8 \uB2E4\uC74C,";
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
        return "\u300C" + exprFmt.renderExprText(e) + "\u300D";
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
            return "\uB85C";
        }
        char c = w.charAt(w.length() - 1);
        if (c >= 0xAC00 && c <= 0xD7A3) {
            int jong = (c - 0xAC00) % 28;
            return (jong == 0 || jong == 8) ? "\uB85C" : "\uC73C\uB85C";
        }
        if (Character.isDigit(c)) {
            return "036".indexOf(c) >= 0 ? "\uC73C\uB85C" : "\uB85C";
        }
        char u = Character.toUpperCase(c);
        return (u == 'M' || u == 'N') ? "\uC73C\uB85C" : "\uB85C";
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
