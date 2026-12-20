import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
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
        boolean inScalar; // 스칼라 서브쿼리 안(바깥 행 수를 바꾸지 않음)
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
        /** 건수(COUNT)를 정하는 안쪽 인라인 뷰·WITH절 블록 (경로 밖이지만 조건이 건수에 영향) */
        final List<Visit> rowVisits = new ArrayList<Visit>();
    }

    public static class Result {
        public String target;
        public String message;            // 찾지 못했거나 애매할 때
        public final List<String> candidates = new ArrayList<String>();
        public final List<Trace> traces = new ArrayList<Trace>();
        /** 그대로 실행할 수 있는 축약 쿼리(문장 전체 구조 유지). 만들 수 없으면 null */
        public String executable;
        /** 축약 쿼리 앞에 붙일 설명(주석) 줄 */
        public final List<String> executableNotes = new ArrayList<String>();
        /** 축약 쿼리의 구조(원본 토큰을 그대로 씀). 쿼리 트리를 추적 컬럼 관련 부분만으로 좁힐 때 쓴다. 축약이 없으면 null */
        public SqlParser.QueryNode executableQuery;
        /** 최종 SELECT 에서 이 컬럼이 몇 번째 항목인지(0부터). 찾지 못했거나 SELECT * 로 찾았으면 -1. 여러 컬럼 묶음 축약에 쓴다 */
        public int itemIndex = -1;
        /** 여러 컬럼 묶음 축약에 들어가 이 컬럼 혼자의 축약 쿼리는 싣지 않음 */
        public boolean executableInGroup;
        /** INSERT ... SELECT 에서 대상 컬럼을 SELECT 항목 위치로 찾았을 때의 설명 */
        public String insertNote;

        public String toText() {
            StringBuilder sb = new StringBuilder();
            sb.append("\uB300\uC0C1 \uCEEC\uB7FC: ").append(target).append('\n');
            if (insertNote != null) {
                sb.append(insertNote).append('\n');
            }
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
                if (executable == null) {
                    sb.append("\uC601\uD5A5 \uC694\uC18C\uB9CC \uB0A8\uAE34 \uCFFC\uB9AC(\uCD95\uC57D):\n");
                    for (String e : t.extracts) {
                        sb.append(e).append('\n');
                    }
                }
            }
            if (executable != null && executableInGroup) {
                // "영향 요소만 남긴 쿼리(축약): 아래 '추적 컬럼 묶음' 에 다른 추적 컬럼과 함께 있습니다."
                sb.append('\n').append("\uc601\ud5a5 \uc694\uc18c\ub9cc \ub0a8\uae34 \ucffc\ub9ac(\ucd95\uc57d): \uc544\ub798 '\ucd94\uc801 \uceec\ub7fc \ubb36\uc74c' \uc5d0 \ub2e4\ub978 \ucd94\uc801 \uceec\ub7fc\uacfc \ud568\uaed8 \uc788\uc2b5\ub2c8\ub2e4.\n");
            } else if (executable != null) {
                // 실행 가능한 축약 쿼리는 문장 전체에 대해 하나만 만든다(UNION 갈래가 여러 개여도 한 번).
                sb.append('\n').append("\uc601\ud5a5 \uc694\uc18c\ub9cc \ub0a8\uae34 \ucffc\ub9ac(\ucd95\uc57d):\n");
                sb.append(executableText());
            }
            return sb.toString();
        }

        /** 설명 주석 + 실행 가능한 축약 쿼리 */
        public String executableText() {
            if (executable == null) {
                return "";
            }
            StringBuilder sb = new StringBuilder();
            for (String n : executableNotes) {
                sb.append("-- ").append(n).append('\n');
            }
            sb.append(executable).append('\n');
            return sb.toString();
        }

        /**
         * 축약 쿼리(영향 요소만 남긴 쿼리)만 모아서 돌려준다. GUI 결과 창에 SQL 만 깔끔히 보여줄 때 쓴다.
         * 추적 실패/애매(message 가 있을 때)면 빈 문자열.
         */
        public String extractsOnly() {
            if (message != null) {
                return "";
            }
            if (executable != null) {
                return executableText();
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
    private final SqlFormatter execFmt;
    private int guard; // 순환 방지
    /** 지금 따라가는 항목의 위치 (별칭 없는 인라인 뷰 이름을 바깥 위치로 구분) */
    private String curLoc = "[\uBA54\uC778 \uCFFC\uB9AC]";
    /** 서브쿼리 조회 키(바깥 컬럼)를 따라가는 중이면 0보다 큼: 원천에 "(조회 키)" */
    private int keyDepth;
    /** 스칼라 서브쿼리 안을 따라가는 중이면 0보다 큼 */
    private int scalarDepth;

    public SqlLineage(TableSpec spec) {
        this.spec = spec;
        SqlFormatter.Options o = new SqlFormatter.Options();
        o.abbreviateInlineViews = true;
        o.spec = spec;
        this.extractFmt = new SqlFormatter(o);
        SqlFormatter.Options eo = new SqlFormatter.Options();
        eo.spec = spec;
        this.execFmt = new SqlFormatter(eo);
    }

    // =====================================================================
    // 진입점
    // =====================================================================

    /** 추적할 수 있는 결과 컬럼 이름 (맨 바깥 첫 SELECT 의 항목 이름, 별칭 없는 식은 뺀다). GUI 의 고르기 목록용 */
    public static List<String> outputNames(SqlParser.Statement st) {
        List<String> out = new ArrayList<String>();
        if (st == null || st.query == null) {
            return out;
        }
        List<SqlParser.SelectBlock> branches = new ArrayList<SqlParser.SelectBlock>();
        flatten(st.query, branches);
        if (branches.isEmpty()) {
            return out;
        }
        Set<String> seen = new LinkedHashSet<String>();
        for (SqlParser.Item it : branches.get(0).items) {
            String n = it.outputName();
            if (n != null && !n.isEmpty() && !"*".equals(n)) {
                seen.add(n);
            }
        }
        out.addAll(seen);
        return out;
    }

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
        if (matches.isEmpty() && st.kind == SqlParser.StmtKind.INSERT && st.insertColumns != null) {
            // INSERT INTO t (a, b, c) SELECT ... : 대상 컬럼 이름은 INSERT 컬럼 목록에 있고 SELECT 항목과는 위치로 짝지어진다
            List<SqlParser.Expr> cols = st.insertColumns.args;
            for (int i = 0; i < cols.size(); i++) {
                String n = exprFmt.renderExprText(cols.get(i)).trim();
                n = norm(n.substring(n.lastIndexOf('.') + 1));
                if (want.equals(n) && i < first.items.size() && cols.size() == first.items.size()) {
                    matches.add(i);
                    r.insertNote = "INSERT \uB300\uC0C1 \uCEEC\uB7FC " + want + " \uC740(\uB294) SELECT \uC758 " + (i + 1)
                            + "\uBC88\uC9F8 \uD56D\uBAA9 " + exprFmt.renderExprText(first.items.get(i).expr) + " \uC5D0\uC11C \uB4E4\uC5B4\uAC11\uB2C8\uB2E4(\uC704\uCE58\uB85C \uC9DD\uC9C0\uC74C).";
                    break;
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
        if (!matches.isEmpty()) {
            r.itemIndex = matches.get(0);
            r.executable = executableSlice(st, matches.get(0), want, r.executableNotes);
        } else if (branches.size() == 1 && r.traces.size() == 1 && first.items.size() == 1
                && (isBareStar(first.items.get(0)) || starQualifier(first.items.get(0)) != null)
                && want.matches("[A-Z_][A-Z0-9_$#]*") && !unresolved(r.traces.get(0))) {
            // 최종 SELECT * / SELECT X.* (페이징 바깥 쿼리 등): * 대신 추적 컬럼 이름만 꺼내 실행 가능한 축약을 만든다
            starQual = starQualifier(first.items.get(0));
            try {
                r.executable = executableSlice(st, -1, want, r.executableNotes);
            } finally {
                starQual = null;
            }
        }
        r.executableQuery = r.executable == null ? null : sliceQuery;
        if (r.executable == null) {
            r.executableNotes.clear();
            if (!r.traces.isEmpty()) {
                // 컬럼을 줄일 수 없을 때(SELECT X.* 로 전달 등)는 '(...)' 발췌 대신 문장 전체를 실행 가능한 모양으로 둔다
                r.executable = executableWhole(st, want, r.executableNotes);
                if (r.executable == null) {
                    r.executableNotes.clear();
                }
            }
        }
        if (r.executable != null && r.insertNote != null) {
            r.executableNotes.add(0, r.insertNote);
        }
        return r;
    }

    // =====================================================================
    // 실행 가능한 축약 쿼리 (문장 구조를 그대로 유지하고 안 쓰이는 컬럼만 제거)
    // =====================================================================

    private static final Set<String> AGG = new HashSet<String>(Arrays.asList(
            "COUNT", "SUM", "MAX", "MIN", "AVG", "LISTAGG", "STDDEV", "VARIANCE", "MEDIAN", "WM_CONCAT",
            "XMLAGG", "COLLECT", "CORR", "COVAR_POP", "COVAR_SAMP", "STDDEV_POP", "STDDEV_SAMP",
            "VAR_POP", "VAR_SAMP", "PERCENTILE_CONT", "PERCENTILE_DISC"));

    /** 축약 대상 관계: WITH 의 CTE 또는 FROM 의 인라인 뷰 */
    private static class Rel {
        SqlParser.QueryNode ownerQuery; // CTE 가 속한 쿼리
        SqlParser.Cte cte;
        SqlParser.FromItem fi;
        SqlParser.QueryNode q;
    }

    /** 원본 AST 를 건드리지 않도록 복사본에서 작업한다 (식 Expr/Item 은 공유) */
    private final Set<SqlParser.QueryNode> owned =
            Collections.newSetFromMap(new IdentityHashMap<SqlParser.QueryNode, Boolean>());

    /**
     * 추적 대상 결과 컬럼(첫 블록의 idx 번째 항목)만 남긴, 그대로 실행 가능한 쿼리.
     * 행(건수)을 결정하는 FROM/JOIN/WHERE/GROUP BY/HAVING/CONNECT BY 는 그대로 두고,
     * 결과 값에 영향이 없는 SELECT 컬럼과 쓰이지 않는 WITH 만 뺀다. 최종 ORDER BY 는 행 순서가 같도록 남긴다.
     * 만들 수 없거나 재검증에 실패하면 null.
     */
    /** 마지막으로 만든 축약 쿼리의 구조 (executableSlice 가 성공했을 때만 의미 있음) */
    private SqlParser.QueryNode sliceQuery;

    private String executableSlice(SqlParser.Statement st, int idx, String col, List<String> notes) {
        sliceQuery = null;
        try {
            return executableSliceInner(st, idx, col, notes);
        } catch (RuntimeException e) {
            return null; // 축약을 만들지 못하면 블록별 발췌로 대신한다 (내부 오류가 추적 전체를 막지 않게)
        }
    }

    private String executableSliceInner(SqlParser.Statement st, int idx, String col, List<String> notes) {
        if (st == null || st.query == null) {
            return null;
        }
        owned.clear();
        SqlParser.QueryNode q = copyQuery(st.query);
        notes.add("\uacb0\uacfc \uceec\ub7fc " + col + " \uc5d0 \uc601\ud5a5\uc774 \uc5c6\ub294 \uceec\ub7fc\uc740 \ube90\uc2b5\ub2c8\ub2e4. \ud589(\uac74\uc218)\uc744 \uc815\ud558\ub294 FROM/JOIN/WHERE/GROUP BY \ub294 \uadf8\ub300\ub85c \ub450\uc5c8\uc2b5\ub2c8\ub2e4.");
        if (st.kind != SqlParser.StmtKind.QUERY) {
            notes.add("INSERT \ubb38\uc740 SELECT \ubd80\ubd84\ub9cc \ub0a8\uacbc\uc2b5\ub2c8\ub2e4(\uc2e4\ud589\ud574\ub3c4 \ub370\uc774\ud130\uac00 \ubc14\ub00c\uc9c0 \uc54a\uc2b5\ub2c8\ub2e4).");
        }
        if (idx < 0) {
            SqlParser.SelectBlock top = q.firstBlock();
            if (top == null || q.branches.size() != 1 || top.items.size() != 1) {
                return null;
            }
            SqlParser.Item it = new SqlParser.Item();
            it.expr = new SqlParser.Expr();
            if (starQual != null) {
                // SELECT X.* → SELECT X.컬럼
                it.expr.parts.add(new SqlParser.TokNode(new SqlTokenizer.Token(SqlTokenizer.Type.WORD, starQual, 0, 0)));
                it.expr.parts.add(new SqlParser.TokNode(new SqlTokenizer.Token(SqlTokenizer.Type.DOT, ".", 0, 0)));
            }
            it.expr.parts.add(new SqlParser.TokNode(new SqlTokenizer.Token(SqlTokenizer.Type.WORD, col, 0, 0)));
            top.items.clear();
            top.items.add(it);
            idx = 0;
            notes.add("\ucd5c\uc885 SELECT * \ub294 \ucd94\uc801 \uceec\ub7fc " + col + " \ub9cc \uaebc\ub0b4\ub3c4\ub85d \ubc14\uafe8\uc2b5\ub2c8\ub2e4.");
        }
        pruneTop(q, idx, notes);
        dollarBlocked = false;
        starBlocked = false;
        droppedDupFree.clear();
        List<String> droppedJoins = new ArrayList<String>();
        for (int round = 0; round < 100; round++) {
            List<Rel> rels = new ArrayList<Rel>();
            collectRels(q, rels);
            boolean changed = false;
            for (Rel r : rels) {
                if (pruneRel(q, r)) {
                    changed = true;
                    break;
                }
            }
            if (!changed && dropUnusedLeftJoin(q, q, droppedJoins)) {
                changed = true;
            }
            if (!changed) {
                break;
            }
        }
        if (!droppedJoins.isEmpty()) {
            notes.set(0, notes.get(0).replace("\uadf8\ub300\ub85c \ub450\uc5c8\uc2b5\ub2c8\ub2e4.", "\uadf8\ub300\ub85c \ub450\uc5c8\uc2b5\ub2c8\ub2e4(\uc544\ub798 LEFT JOIN \uc740 \uc608\uc678)."));
            notes.add("\uacb0\uacfc\uc5d0 \uc4f0\uc774\uc9c0 \uc54a\uace0 \ud589 \uc218\ub3c4 \ubc14\uafb8\uc9c0 \uc54a\ub294 LEFT JOIN \uc740 \ube90\uc2b5\ub2c8\ub2e4: "
                    + join(droppedJoins, ", ")
                    + " (\uc870\uc778 \ud0a4\ub85c \ud55c \uac74\ub9cc \ub098\uc624\ub294 \uc778\ub77c\uc778 \ubdf0\u00b7WITH: GROUP BY \ud0a4 \ub610\ub294 DISTINCT \uac00 ON \uc870\uac74\uacfc \uac19\uac70\ub098, \uc9d1\uacc4\ub85c \ud55c \uac74).");
        }
        if (!droppedDupFree.isEmpty()) {
            notes.set(0, notes.get(0).replace("\uadf8\ub300\ub85c \ub450\uc5c8\uc2b5\ub2c8\ub2e4.", "\uadf8\ub300\ub85c \ub450\uc5c8\uc2b5\ub2c8\ub2e4(\uc544\ub798 LEFT JOIN \uc740 \uc608\uc678)."));
            notes.add("\uacb0\uacfc\uc5d0 \uc4f0\uc774\uc9c0 \uc54a\uace0 \ud589\uc774 \ub298\uc5b4\ub3c4 \uac12\uc774 \uac19\uc740 LEFT JOIN \uc740 \ube90\uc2b5\ub2c8\ub2e4: "
                    + join(droppedDupFree, ", ")
                    + " (GROUP BY\u00b7DISTINCT \uc5d0 MAX/MIN \ub9cc \uc788\uc5b4, \uba87 \uac74\uc774 \ubd99\ub4e0 \uacb0\uacfc\uac00 \uac19\uc74c).");
        }
        if (starBlocked && !dollarBlocked) {
            notes.add("SELECT * \ub85c \ub118\uae30\ub294 \uc778\ub77c\uc778 \ubdf0(\ud398\uc774\uc9d5 \uaecd\ub370\uae30 \ub4f1)\ub294 \uceec\ub7fc\uc744 \uc904\uc774\uc9c0 \uc54a\uc558\uc2b5\ub2c8\ub2e4.");
        }
        if (dollarBlocked) {
            notes.add("$\uce58\ud658$ \uc774 \uc788\uc5b4 \uc778\ub77c\uc778 \ubdf0\u00b7WITH \uc758 \uceec\ub7fc\uc740 \uc904\uc774\uc9c0 \uc54a\uc558\uc2b5\ub2c8\ub2e4($\uce58\ud658$ \uc774 \uc5b4\ub290 \uceec\ub7fc\uc744 \uac00\ub9ac\ud0ac\uc9c0 \uc54c \uc218 \uc5c6\uc74c).");
        }
        SqlParser.Statement s2 = new SqlParser.Statement();
        s2.kind = SqlParser.StmtKind.QUERY;
        s2.query = q;
        String text;
        try {
            text = execFmt.renderStatementText(s2, 0, null, null);
        } catch (RuntimeException e) {
            return null;
        }
        // 재검증: 다시 해석해 오류가 없어야 한다
        SqlParser p = new SqlParser(SqlTokenizer.tokenize(text));
        List<SqlParser.Statement> sts = p.parseStatements();
        if (p.hasErrors() || sts.size() != 1 || sts.get(0).query == null) {
            return null;
        }
        sliceQuery = q;
        return text; // iBatis 바인드(#이름#)·엔티티(&amp;lt;)는 입력 그대로 둔다
    }

    /**
     * 컬럼을 하나도 빼지 않은 실행 가능한 문장. 축약을 만들 수 없을 때 쓴다(요구사항 6: 영향 여부를 판단할 수 없으면 축약하지 않고 이유를 한 줄로).
     * 값에 영향이 없는 실행 걸림돌만 정리한다: INSERT 대상 부분, SELECT ... INTO, FOR UPDATE.
     */
    private String executableWhole(SqlParser.Statement st, String col, List<String> notes) {
        try {
            if (st == null || st.query == null) {
                return null;
            }
            owned.clear();
            SqlParser.QueryNode q = copyQuery(st.query);
            notes.add("SELECT * \ub85c \uceec\ub7fc\uc774 \uc804\ub2ec\ub418\ub294 \ub4f1 \uc5b4\ub5a4 \uceec\ub7fc\uc744 \ube7c\ub3c4 \ub418\ub294\uc9c0 \ud655\uc2e0\ud560 \uc218 \uc5c6\uc5b4 \ucd95\uc57d\ud558\uc9c0 \uc54a\uace0 \ubb38\uc7a5 \uc804\uccb4\ub97c \uadf8\ub300\ub85c \ub450\uc5c8\uc2b5\ub2c8\ub2e4(\uacb0\uacfc \uceec\ub7fc " + col + " \uc758 \uac12\u00b7\ud589\uc740 \uc6d0\ubcf8\uacfc \uac19\uc2b5\ub2c8\ub2e4).");
            if (st.kind != SqlParser.StmtKind.QUERY) {
                notes.add("INSERT \ubb38\uc740 SELECT \ubd80\ubd84\ub9cc \ub0a8\uacbc\uc2b5\ub2c8\ub2e4(\uc2e4\ud589\ud574\ub3c4 \ub370\uc774\ud130\uac00 \ubc14\ub00c\uc9c0 \uc54a\uc2b5\ub2c8\ub2e4).");
            }
            boolean droppedInto = false;
            boolean droppedLock = false;
            for (Object b : q.branches) {
                if (!(b instanceof SqlParser.SelectBlock)) {
                    continue;
                }
                SqlParser.SelectBlock blk = (SqlParser.SelectBlock) b;
                for (int i = blk.clauses.size() - 1; i >= 0; i--) {
                    SqlParser.Clause c = blk.clauses.get(i);
                    if (c.kind == SqlParser.ClauseKind.INTO) {
                        blk.clauses.remove(i);
                        droppedInto = true;
                    } else if (c.kind == SqlParser.ClauseKind.OTHER && !c.keywords.isEmpty() && c.keywords.get(0).is("FOR")) {
                        blk.clauses.remove(i);
                        droppedLock = true;
                    }
                }
            }
            if (droppedInto) {
                notes.add("INTO \uc808\uc740 \ub2e8\ub3c5 \uc2e4\ud589\uc744 \uc704\ud574 \ube90\uc2b5\ub2c8\ub2e4.");
            }
            if (droppedLock) {
                notes.add("FOR UPDATE \ub294 \uc2e4\ud589 \uc2dc \uc7a0\uae08\uc774 \uac78\ub9ac\uc9c0 \uc54a\ub3c4\ub85d \ube90\uc2b5\ub2c8\ub2e4.");
            }
            SqlParser.Statement s2 = new SqlParser.Statement();
            s2.kind = SqlParser.StmtKind.QUERY;
            s2.query = q;
            String text = execFmt.renderStatementText(s2, 0, null, null);
            SqlParser p = new SqlParser(SqlTokenizer.tokenize(text));
            List<SqlParser.Statement> sts = p.parseStatements();
            if (p.hasErrors() || sts.size() != 1 || sts.get(0).query == null) {
                return null;
            }
            return text;
        } catch (RuntimeException e) {
            return null;
        }
    }

    // --- 안 쓰이는 LEFT JOIN 빼기 ---

    /**
     * 복사본(owned) 블록에서, 다른 곳에서 전혀 쓰이지 않고 조인 키로 많아야 한 건만 붙는 LEFT JOIN 하나를 뺀다.
     * 한 건 이하가 보장되는 경우만 뺀다(행 수가 바뀌지 않음): 오른쪽이 인라인 뷰·WITH 이고
     *  - GROUP BY 키(결과 컬럼)가 모두 ON 의 "별칭.키 = (별칭을 안 쓰는 식)" 으로 묶이거나
     *  - DISTINCT 의 모든 결과 컬럼이 그렇게 묶이거나
     *  - GROUP BY 없이 집계만 하는 한 건짜리일 때.
     * 테이블은 키를 알 수 없어 빼지 않는다.
     */
    private boolean dropUnusedLeftJoin(SqlParser.QueryNode root, SqlParser.QueryNode q, List<String> dropped) {
        if (q == null || !owned.contains(q)) {
            return false;
        }
        if (q.with != null) {
            for (SqlParser.Cte c : q.with.ctes) {
                if (c.body != null && dropUnusedLeftJoin(root, c.body.query, dropped)) {
                    return true;
                }
            }
        }
        for (Object b : q.branches) {
            if (b instanceof SqlParser.GroupNode) {
                if (dropUnusedLeftJoin(root, ((SqlParser.GroupNode) b).query, dropped)) {
                    return true;
                }
                continue;
            }
            SqlParser.SelectBlock blk = (SqlParser.SelectBlock) b;
            SqlParser.Clause from = blk.get(SqlParser.ClauseKind.FROM);
            if (from == null) {
                continue;
            }
            for (SqlParser.FromItem fi : from.from) {
                if (fi.kind == SqlParser.FromKind.SUBQUERY && dropUnusedLeftJoin(root, fi.subquery, dropped)) {
                    return true;
                }
            }
            for (int i = from.from.size() - 1; i >= 1; i--) {
                SqlParser.FromItem fi = from.from.get(i);
                if (fi.comma != null || fi.joinWords.isEmpty() || !fi.joinWords.get(0).is("LEFT") || fi.on == null || fi.usingTok != null) {
                    continue;
                }
                String alias = fi.refName();
                SqlParser.QueryNode view = fi.kind == SqlParser.FromKind.SUBQUERY ? fi.subquery
                        : fi.kind == SqlParser.FromKind.TABLE ? cteBody(root, fi.tableName) : null;
                if (alias == null) {
                    continue;
                }
                List<String> outs = new ArrayList<String>();
                boolean dupFree = false;
                if (view == null) {
                    // 테이블: 몇 건이 붙는지 알 수 없다. 행이 늘어도 결과가 같은 블록(GROUP BY·DISTINCT 에 MAX/MIN 만)이고
                    // 별칭 없이 이 테이블을 가리킬 수 있는 컬럼이 하나도 없을 때만 뺀다
                    if (fi.kind != SqlParser.FromKind.TABLE || fi.alias == null
                            || !dupInsensitive(blk) || !noBareRefTo(root, blk, fi)) {
                        continue;
                    }
                    dupFree = true;
                } else if (!atMostOneRow(view, fi.on, alias, outs)) {
                    continue;
                }
                // 빼 보고, 남은 문장 어디에도 별칭·뷰 컬럼 이름이 없을 때만 확정한다
                from.from.remove(i);
                // WITH 항목이면 그 정의는 빼고 센다 (다른 곳에서 안 쓰이면 나중에 WITH 정리에서 빠진다)
                SqlParser.Cte def = null;
                if (fi.kind == SqlParser.FromKind.TABLE && view != null) {
                    for (SqlParser.Cte c : root.with.ctes) {
                        if (c.body != null && c.body.query == view) {
                            def = c;
                        }
                    }
                }
                int defAt = def == null ? -1 : root.with.ctes.indexOf(def);
                SqlParser.WithClause savedWith = root.with;
                if (def != null) {
                    root.with.ctes.remove(defAt);
                    if (root.with.ctes.isEmpty()) {
                        root.with = null;
                    }
                }
                Set<String> words;
                try {
                    words = statementWords(root);
                } finally {
                    if (def != null) {
                        root.with = savedWith;
                        root.with.ctes.add(defAt, def);
                    }
                }
                boolean used = words.contains(alias) || words.contains("$");
                for (String o : outs) {
                    // 같은 FROM 의 앞쪽 항목도 같은 이름의 컬럼을 내놓으면, 별칭 없는 그 이름은 이 뷰를 가리킬 수 없다
                    // (가리킨다면 원문이 '열의 정의가 애매합니다' 오류). 다른 범위에 나온 같은 이름 때문에 못 빼는 일을 막는다
                    used |= words.contains(o) && !exposedBefore(root, from, i, o);
                }
                if (used) {
                    from.from.add(i, fi);
                    continue;
                }
                (dupFree ? droppedDupFree : dropped).add(fi.joinText().toUpperCase(Locale.ROOT) + " " + alias);
                return true;
            }
        }
        return false;
    }

    // --- 더 줄이기: 이름이 겹쳐 못 빼던 뷰, 행이 늘어도 결과가 같은 테이블 LEFT JOIN ---

    /** 행이 늘어도 결과가 같아 뺀 테이블 LEFT JOIN (executableSliceInner 가 비우고 설명에 쓴다) */
    private final List<String> droppedDupFree = new ArrayList<String>();

    /** 집계·분석이 아닌 것이 분명한 함수 (여기에 없는 함수가 SELECT 에 있으면 판단하지 않는다) */
    private static final Set<String> SCALAR_FN = new HashSet<String>(Arrays.asList(
            "NVL", "NVL2", "DECODE", "COALESCE", "NULLIF", "GREATEST", "LEAST", "LNNVL", "NANVL",
            "SUBSTR", "SUBSTRB", "INSTR", "INSTRB", "LENGTH", "LENGTHB", "LPAD", "RPAD", "TRIM", "LTRIM", "RTRIM",
            "UPPER", "LOWER", "INITCAP", "REPLACE", "TRANSLATE", "CONCAT", "CHR", "ASCII",
            "REGEXP_REPLACE", "REGEXP_SUBSTR", "REGEXP_INSTR", "REGEXP_COUNT",
            "TO_CHAR", "TO_NUMBER", "TO_DATE", "TO_TIMESTAMP", "CAST", "EXTRACT",
            "ROUND", "TRUNC", "CEIL", "FLOOR", "ABS", "MOD", "SIGN", "POWER", "SQRT",
            "ADD_MONTHS", "MONTHS_BETWEEN", "LAST_DAY", "NEXT_DAY"));

    /** 같은 FROM 에서 i 번째보다 앞에 있는 항목이 col 을 확실히 내놓는지 (USING·NATURAL 조인이 있으면 판단하지 않음) */
    private boolean exposedBefore(SqlParser.QueryNode root, SqlParser.Clause from, int i, String col) {
        for (SqlParser.FromItem f : from.from) {
            if (f.usingTok != null || natural(f)) {
                return false;
            }
        }
        for (int k = 0; k < i && k < from.from.size(); k++) {
            if (surelyHas(root, from.from.get(k), col, 0)) {
                return true;
            }
        }
        return false;
    }

    private static boolean natural(SqlParser.FromItem f) {
        for (SqlTokenizer.Token t : f.joinWords) {
            if (t.is("NATURAL")) {
                return true;
            }
        }
        return false;
    }

    /**
     * fi 가 col 이라는 컬럼을 내놓는 것이 확실한지: 명세에 그 컬럼이 있는 테이블, 결과 이름이 col 인 인라인 뷰·WITH.
     * 뷰가 * 로 넘기면 그 원천을 따라간다. 모르면 false.
     */
    private boolean surelyHas(SqlParser.QueryNode root, SqlParser.FromItem fi, String col, int depth) {
        if (fi == null || col == null || depth > 20) {
            return false;
        }
        SqlParser.QueryNode view = null;
        if (fi.kind == SqlParser.FromKind.SUBQUERY) {
            view = fi.subquery;
        } else if (fi.kind == SqlParser.FromKind.TABLE) {
            view = cteBody(root, fi.tableName);
            if (view == null) {
                // 안쪽 WITH 의 이름일 수도 있으면(맨 위 WITH 가 아닌 곳에 같은 이름) 판단하지 않는다
                return spec != null && !innerCteNames(root).contains(fi.tableName) && spec.hasColumn(fi.tableName, col);
            }
        }
        if (view == null) {
            return false;
        }
        SqlParser.SelectBlock fb = view.firstBlock();
        if (fb == null) {
            return false;
        }
        SqlParser.Clause f = fb.get(SqlParser.ClauseKind.FROM);
        for (SqlParser.Item it : fb.items) {
            if (col.equals(it.outputName())) {
                return true;
            }
            if (f == null) {
                continue;
            }
            if (isBareStar(it)) {
                for (SqlParser.FromItem s : f.from) {
                    if (surelyHas(root, s, col, depth + 1)) {
                        return true;
                    }
                }
            } else if (starQualifier(it) != null
                    && surelyHas(root, findSource(fb, starQualifier(it).toUpperCase(Locale.ROOT)), col, depth + 1)) {
                return true;
            }
        }
        return false;
    }

    /** 맨 위가 아닌 곳의 WITH 에 정의된 이름들 */
    private Set<String> innerCteNames(SqlParser.QueryNode root) {
        if (cteNamesOf != root) {
            cteNames = new HashSet<String>();
            collectCteNames(root, true, cteNames, 0);
            cteNamesOf = root;
        }
        return cteNames;
    }

    private SqlParser.QueryNode cteNamesOf;
    private Set<String> cteNames;

    private void collectCteNames(SqlParser.QueryNode q, boolean top, Set<String> out, int depth) {
        if (q == null || depth > 60) {
            return;
        }
        if (q.with != null) {
            for (SqlParser.Cte c : q.with.ctes) {
                if (!top) {
                    out.add(SqlParser.identName(c.name));
                }
                if (c.body != null) {
                    collectCteNames(c.body.query, false, out, depth + 1);
                }
            }
        }
        for (Object b : q.branches) {
            if (b instanceof SqlParser.GroupNode) {
                collectCteNames(((SqlParser.GroupNode) b).query, false, out, depth + 1);
                continue;
            }
            SqlParser.SelectBlock blk = (SqlParser.SelectBlock) b;
            List<SqlParser.QueryNode> subs = new ArrayList<SqlParser.QueryNode>();
            for (Object[] e : ownExprs(blk)) {
                SqlParser.findSubqueries((SqlParser.Expr) e[0], subs);
            }
            SqlParser.Clause f = blk.get(SqlParser.ClauseKind.FROM);
            if (f != null) {
                for (SqlParser.FromItem fi : f.from) {
                    if (fi.subquery != null) {
                        subs.add(fi.subquery);
                    }
                }
            }
            for (SqlParser.QueryNode s : subs) {
                collectCteNames(s, false, out, depth + 1);
            }
        }
    }

    /** 블록 자신의 식들: {식, 그 식에서 보이는 FROM 항목 수(ON 은 자기까지, 나머지는 전부)}. FROM 의 인라인 뷰 본문은 넣지 않는다 */
    private static List<Object[]> ownExprs(SqlParser.SelectBlock b) {
        List<Object[]> out = new ArrayList<Object[]>();
        SqlParser.Clause f = b.get(SqlParser.ClauseKind.FROM);
        int all = f == null ? 0 : f.from.size();
        for (SqlParser.Item it : b.items) {
            out.add(new Object[] { it.expr, all });
        }
        for (SqlParser.Clause c : b.clauses) {
            if (c.kind == SqlParser.ClauseKind.FROM) {
                for (int k = 0; k < c.from.size(); k++) {
                    if (c.from.get(k).on != null) {
                        out.add(new Object[] { c.from.get(k).on, k + 1 });
                    }
                }
                continue;
            }
            if (c.cond != null) {
                out.add(new Object[] { c.cond, all });
            }
            for (SqlParser.Item it : c.items) {
                out.add(new Object[] { it.expr, all });
            }
        }
        return out;
    }

    /**
     * 행이 몇 배로 늘어도 결과가 같은 블록인지: GROUP BY·DISTINCT·집계만 있는 한 건이고,
     * SELECT·HAVING·ORDER BY 의 집계가 MAX/MIN 뿐이며 분석 함수·ROWNUM·모르는 함수가 없다.
     */
    private boolean dupInsensitive(SqlParser.SelectBlock b) {
        SqlParser.Clause gb = null;
        for (SqlParser.Clause c : b.clauses) {
            switch (c.kind) {
                case FROM: case WHERE: case HAVING: case ORDER_BY:
                    break;
                case GROUP_BY:
                    gb = c;
                    break;
                default:
                    return false; // CONNECT BY·MODEL·FETCH 등은 판단하지 않는다
            }
        }
        if (gb != null) {
            if (gb.items.isEmpty()) {
                return false;
            }
            for (SqlParser.Item g : gb.items) {
                if (exprFmt.renderExprText(g.expr).matches("(?is).*\\b(ROLLUP|CUBE|GROUPING)\\b.*")) {
                    return false;
                }
            }
        } else if (!hasDistinct(b) && !anyAgg(b.items)) {
            return false;
        }
        for (SqlParser.Item it : b.items) {
            if (it.expr == null || isBareStar(it) || starQualifier(it) != null || !calm(it.expr, false, true)) {
                return false;
            }
        }
        for (SqlParser.Clause c : b.clauses) {
            boolean agg = c.kind == SqlParser.ClauseKind.HAVING || c.kind == SqlParser.ClauseKind.ORDER_BY;
            if (c.kind == SqlParser.ClauseKind.FROM) {
                for (SqlParser.FromItem fi : c.from) {
                    if (fi.kind == SqlParser.FromKind.OTHER || fi.usingTok != null || natural(fi)
                            || (fi.on != null && !calm(fi.on, false, false))) {
                        return false;
                    }
                }
                continue;
            }
            if (c.cond != null && !calm(c.cond, false, agg)) {
                return false;
            }
            for (SqlParser.Item it : c.items) {
                if (!calm(it.expr, false, agg)) {
                    return false;
                }
            }
        }
        return true;
    }

    /**
     * 식(서브쿼리 안 제외)에 행 수에 따라 값이 달라질 것이 없는지.
     * strict 면 함수는 MAX/MIN 과 SCALAR_FN 만 허용한다(집계가 올 수 있는 자리). 아니면 ROWNUM 같은 것만 막는다.
     */
    private static boolean calm(SqlParser.Expr e, boolean insideAgg, boolean strict) {
        if (e == null) {
            return true;
        }
        List<SqlParser.Node> ps = e.parts;
        for (int i = 0; i < ps.size(); i++) {
            SqlParser.Node n = ps.get(i);
            if (n instanceof SqlParser.TokNode) {
                SqlTokenizer.Token t = ((SqlParser.TokNode) n).tok;
                if (t.type == SqlTokenizer.Type.WORD && (t.is("OVER") || t.is("KEEP") || t.is("WITHIN") || t.is("ROWNUM")
                        || t.is("LEVEL") || t.is("PRIOR") || t.is("NEXTVAL") || t.is("CURRVAL"))) {
                    return false;
                }
            } else if (n instanceof SqlParser.GroupNode) {
                SqlParser.GroupNode g = (SqlParser.GroupNode) n;
                if (g.query != null) {
                    continue; // 서브쿼리는 제 범위
                }
                boolean in = insideAgg;
                if (g.functionCall && strict) {
                    String fn = g.functionName == null ? "" : g.functionName.toUpperCase(Locale.ROOT);
                    boolean qualified = i >= 2 && ps.get(i - 2) instanceof SqlParser.TokNode
                            && ((SqlParser.TokNode) ps.get(i - 2)).tok.type == SqlTokenizer.Type.DOT;
                    if (qualified) {
                        return false; // 패키지.함수: 무엇인지 모른다
                    }
                    if (fn.equals("MAX") || fn.equals("MIN")) {
                        if (insideAgg) {
                            return false; // 집계 안의 집계
                        }
                        in = true;
                    } else if (!SCALAR_FN.contains(fn)) {
                        return false; // SUM·COUNT 등, 또는 모르는 함수
                    }
                }
                for (SqlParser.Expr a : g.args) {
                    if (!calm(a, in, strict)) {
                        return false;
                    }
                }
            } else if (n instanceof SqlParser.CaseNode) {
                SqlParser.CaseNode c = (SqlParser.CaseNode) n;
                if (!calm(c.subject, insideAgg, strict) || !calm(c.elseExpr, insideAgg, strict)) {
                    return false;
                }
                for (SqlParser.When w : c.whens) {
                    if (!calm(w.cond, insideAgg, strict) || !calm(w.result, insideAgg, strict)) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    /**
     * 블록 b 와 그 안의 서브쿼리 어디에도, 별칭 없이 테이블 d 의 컬럼을 가리킬 수 있는 이름이 없는지.
     * 별칭 없는 이름마다 "d 가 아닌 다른 곳의 컬럼" 임이 확실해야 한다:
     *  - 더 안쪽 범위의 FROM 항목이 그 컬럼을 확실히 갖고 있거나(안쪽이 먼저 잡힌다)
     *  - b 의 다른 FROM 항목이 확실히 갖고 있다(d 도 갖고 있다면 원문이 애매함 오류).
     * 하나라도 확실하지 않으면 false (명세가 없으면 대개 여기서 멈춘다).
     */
    private boolean noBareRefTo(SqlParser.QueryNode root, SqlParser.SelectBlock b, SqlParser.FromItem d) {
        return scanBare(root, b, d, b, new ArrayList<Object[]>(), 0);
    }

    /** scopes: n 바깥의 범위들 {블록, 보이는 FROM 항목 수}, 안쪽부터. b 자신은 넣지 않고 bLimit 으로 넘긴다 */
    private boolean scanBare(SqlParser.QueryNode root, SqlParser.SelectBlock b, SqlParser.FromItem d,
            SqlParser.SelectBlock n, List<Object[]> scopes, int depth) {
        return scanBare(root, b, d, n, scopes, -1, depth);
    }

    private boolean scanBare(SqlParser.QueryNode root, SqlParser.SelectBlock b, SqlParser.FromItem d,
            SqlParser.SelectBlock n, List<Object[]> scopes, int bLimit, int depth) {
        if (depth > 60) {
            return false;
        }
        SqlParser.Clause nf = n.get(SqlParser.ClauseKind.FROM);
        if (nf != null) {
            for (SqlParser.FromItem fi : nf.from) {
                if (fi.kind == SqlParser.FromKind.OTHER || fi.usingTok != null || natural(fi)) {
                    return false; // TABLE(...)·LATERAL·USING 은 판단하지 않는다
                }
            }
        }
        for (Object[] oe : ownExprs(n)) {
            SqlParser.Expr e = (SqlParser.Expr) oe[0];
            int limit = (Integer) oe[1];
            int bl = n == b ? limit : bLimit;
            List<SqlParser.ColumnRef> refs = new ArrayList<SqlParser.ColumnRef>();
            SqlParser.findColumnRefs(e, refs);
            for (SqlParser.ColumnRef r : refs) {
                if (r.qualifier != null) {
                    continue; // 별칭이 붙은 것은 별칭 검사로 본다
                }
                boolean sure = false;
                if (n != b) {
                    sure = hasIn(root, n, limit, r.column, null);
                    for (int k = 0; !sure && k < scopes.size(); k++) {
                        sure = hasIn(root, (SqlParser.SelectBlock) scopes.get(k)[0], (Integer) scopes.get(k)[1], r.column, null);
                    }
                }
                if (!sure && !hasIn(root, b, bl, r.column, d)) {
                    return false;
                }
            }
            List<SqlParser.QueryNode> subs = new ArrayList<SqlParser.QueryNode>();
            SqlParser.findSubqueries(e, subs);
            List<Object[]> inner = new ArrayList<Object[]>();
            if (n != b) {
                inner.add(new Object[] { n, limit });
                inner.addAll(scopes);
            }
            for (SqlParser.QueryNode s : subs) {
                if (!scanBareQuery(root, b, d, s, inner, bl, depth + 1)) {
                    return false;
                }
            }
        }
        // n 의 FROM 인라인 뷰: b 자신의 것은 d 를 볼 수 없다. 서브쿼리 안의 것은 바깥을 볼 수 있어(12c~) n 을 뺀 범위로 본다
        if (n != b && nf != null) {
            for (SqlParser.FromItem fi : nf.from) {
                if (fi.kind == SqlParser.FromKind.SUBQUERY && fi.subquery != null
                        && !scanBareQuery(root, b, d, fi.subquery, scopes, bLimit, depth + 1)) {
                    return false;
                }
            }
        }
        return true;
    }

    private boolean scanBareQuery(SqlParser.QueryNode root, SqlParser.SelectBlock b, SqlParser.FromItem d,
            SqlParser.QueryNode q, List<Object[]> scopes, int bLimit, int depth) {
        if (q == null || depth > 60) {
            return q == null;
        }
        if (q.with != null) {
            for (SqlParser.Cte c : q.with.ctes) {
                if (c.body != null && !scanBareQuery(root, b, d, c.body.query, scopes, bLimit, depth + 1)) {
                    return false;
                }
            }
        }
        for (Object br : q.branches) {
            if (br instanceof SqlParser.GroupNode) {
                if (!scanBareQuery(root, b, d, ((SqlParser.GroupNode) br).query, scopes, bLimit, depth + 1)) {
                    return false;
                }
            } else if (!scanBare(root, b, d, (SqlParser.SelectBlock) br, scopes, bLimit, depth + 1)) {
                return false;
            }
        }
        return true;
    }

    /** blk 의 FROM 앞쪽 limit 개 항목(except 제외) 중 col 을 확실히 가진 것이 있는지 */
    private boolean hasIn(SqlParser.QueryNode root, SqlParser.SelectBlock blk, int limit, String col, SqlParser.FromItem except) {
        SqlParser.Clause f = blk.get(SqlParser.ClauseKind.FROM);
        if (f == null) {
            return false;
        }
        for (int k = 0; k < f.from.size() && k < limit; k++) {
            if (f.from.get(k) != except && surelyHas(root, f.from.get(k), col, 0)) {
                return true;
            }
        }
        return false;
    }

    /** 맨 위 WITH 에서 이름이 같은 항목의 본문 */
    private static SqlParser.QueryNode cteBody(SqlParser.QueryNode root, String name) {
        if (root.with == null || name == null || name.indexOf('.') >= 0) {
            return null;
        }
        for (SqlParser.Cte c : root.with.ctes) {
            if (SqlParser.identName(c.name).equals(name) && c.columns == null && c.body != null) {
                return c.body.query;
            }
        }
        return null;
    }

    /** 문장 전체를 그려 낱말(식별자)을 모은다 (대문자, 따옴표 식별자는 원문). 점 뒤의 컬럼 이름은 빼고 별칭(점 앞)은 넣는다 */
    private Set<String> statementWords(SqlParser.QueryNode root) {
        SqlParser.Statement s2 = new SqlParser.Statement();
        s2.kind = SqlParser.StmtKind.QUERY;
        s2.query = root;
        Set<String> out = new HashSet<String>();
        SqlTokenizer.Token prev = null;
        for (SqlTokenizer.Token t : SqlTokenizer.tokenize(execFmt.renderStatementText(s2, 0, null, null))) {
            boolean qualified = prev != null && prev.type == SqlTokenizer.Type.DOT;
            prev = t;
            if (qualified && t.text.indexOf('$') < 0) {
                continue; // X.COL 의 COL 은 별칭 X 로 가리키므로 별칭 검사로 충분하다
            }
            if (t.type == SqlTokenizer.Type.WORD) {
                out.add(t.upper());
            } else if (t.type == SqlTokenizer.Type.QUOTED_IDENT || t.text.indexOf('$') >= 0) {
                out.add(t.text.indexOf('$') >= 0 ? "$" : SqlParser.identName(t));
            }
        }
        return out;
    }

    /** view 가 on 조건으로 바깥 한 행에 많아야 한 건만 붙는지. outs 에 view 의 결과 컬럼 이름을 담는다 */
    private boolean atMostOneRow(SqlParser.QueryNode view, SqlParser.Expr on, String alias, List<String> outs) {
        if (view.with != null || view.branches.size() != 1 || !(view.branches.get(0) instanceof SqlParser.SelectBlock)) {
            return false;
        }
        SqlParser.SelectBlock vb = (SqlParser.SelectBlock) view.branches.get(0);
        if (hasStar(vb)) {
            return false;
        }
        Map<String, String> exprToName = new java.util.HashMap<String, String>();
        for (SqlParser.Item it : vb.items) {
            String n = it.outputName();
            if (n == null) {
                return false;
            }
            outs.add(n);
            exprToName.put(bare(exprFmt.renderExprText(it.expr)), n);
        }
        // ON 의 "별칭.컬럼 = 별칭을 안 쓰는 식" 으로 묶인 뷰 컬럼들
        Set<String> bound = new HashSet<String>();
        java.util.regex.Pattern self = java.util.regex.Pattern.compile("(^|[^A-Z0-9_$#\"])" + java.util.regex.Pattern.quote(alias) + "\\s*\\.");
        for (SqlParser.Expr c : topLevelAnd(stripParens(on))) {
            String t = bare(exprFmt.renderExprText(c));
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("^" + java.util.regex.Pattern.quote(alias)
                    + "\\.([A-Z0-9_$#]+) = (.+)$").matcher(t);
            java.util.regex.Matcher m2 = java.util.regex.Pattern.compile("^(.+) = " + java.util.regex.Pattern.quote(alias)
                    + "\\.([A-Z0-9_$#]+)$").matcher(t);
            if (m.matches() && !self.matcher(m.group(2)).find()) {
                bound.add(m.group(1));
            } else if (m2.matches() && !self.matcher(m2.group(1)).find()) {
                bound.add(m2.group(2));
            }
        }
        for (SqlParser.Clause c : vb.clauses) {
            if (c.kind == SqlParser.ClauseKind.OTHER || c.kind == SqlParser.ClauseKind.CONNECT_BY) {
                return false; // MODEL·PIVOT 등은 판단하지 않는다
            }
        }
        SqlParser.Clause gb = vb.get(SqlParser.ClauseKind.GROUP_BY);
        if (gb != null) {
            for (SqlParser.Item g : gb.items) {
                String gt = bare(exprFmt.renderExprText(g.expr));
                if (gt.matches("(?i).*\\b(ROLLUP|CUBE|GROUPING)\\b.*")) {
                    return false;
                }
                String n = exprToName.get(gt);
                if (n == null || !bound.contains(n)) {
                    return false;
                }
            }
            return !gb.items.isEmpty();
        }
        if (hasDistinct(vb)) {
            return bound.containsAll(outs);
        }
        // GROUP BY 없이 집계만: 언제나 한 건 (분석 함수·집계 아닌 컬럼이 섞이면 판단하지 않음)
        if (!anyAgg(vb.items)) {
            return false;
        }
        for (SqlParser.Item it : vb.items) {
            if (!containsAgg(it.expr)) {
                return false;
            }
        }
        return true;
    }

    /** 식을 글로 그린 것에서 주석을 떼고 공백을 하나로 (줄 끝 주석이 붙은 컬럼도 같은 식으로 알아보게) */
    private static String bare(String text) {
        return text.replaceAll("(?s)/\\*.*?\\*/", " ").replaceAll("--[^\n]*", " ").replaceAll("\\s+", " ").trim();
    }

    /** 식 전체를 감싼 괄호 하나를 벗긴다: (A = B AND C = D) */
    private static SqlParser.Expr stripParens(SqlParser.Expr e) {
        if (e != null && e.parts.size() == 1 && e.parts.get(0) instanceof SqlParser.GroupNode) {
            SqlParser.GroupNode g = (SqlParser.GroupNode) e.parts.get(0);
            if (g.query == null && !g.functionCall && g.args.size() == 1) {
                return stripParens(g.args.get(0));
            }
        }
        return e;
    }

    /** iBatis XML 에서 온 &lt; &gt; &amp; 연산자를 실행할 수 있게 < > & 로 바꾼다 (문자열·주석 안은 그대로) */
    static String convertEntities(String text) {
        if (text.indexOf('&') < 0) {
            return text;
        }
        List<SqlTokenizer.Token> toks = new SqlTokenizer(text).run();
        StringBuilder sb = new StringBuilder(text);
        for (int i = toks.size() - 1; i >= 0; i--) {
            SqlTokenizer.Token t = toks.get(i);
            if (t.type != SqlTokenizer.Type.OPERATOR || !t.text.startsWith("&") || t.start < 0 || t.end > sb.length()
                    || !sb.substring(t.start, t.end).equals(t.text)) {
                continue;
            }
            sb.replace(t.start, t.end, t.text.replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&"));
        }
        return sb.toString();
    }


    /** SELECT X.* 의 축약 때 X (executableSlice 호출 동안만) */
    private String starQual;

    /** X.* 형태 항목이면 X, 아니면 null */
    private static String starQualifier(SqlParser.Item it) {
        if (it.alias != null || it.expr.parts.size() != 3) {
            return null;
        }
        for (Object o : it.expr.parts) {
            if (!(o instanceof SqlParser.TokNode)) {
                return null;
            }
        }
        SqlTokenizer.Token a = ((SqlParser.TokNode) it.expr.parts.get(0)).tok;
        SqlTokenizer.Token d = ((SqlParser.TokNode) it.expr.parts.get(1)).tok;
        SqlTokenizer.Token c = ((SqlParser.TokNode) it.expr.parts.get(2)).tok;
        return a.type == SqlTokenizer.Type.WORD && d.text.equals(".") && c.text.equals("*") ? a.text : null;
    }

    private static boolean isBareStar(SqlParser.Item it) {
        return it.alias == null && it.expr.parts.size() == 1 && it.expr.parts.get(0) instanceof SqlParser.TokNode
                && ((SqlParser.TokNode) it.expr.parts.get(0)).tok.text.equals("*");
    }

    private static boolean unresolved(Trace t) {
        for (String o : t.origins) {
            if (o.startsWith("\uD655\uC778 \uBD88\uAC00")) {
                return true;
            }
        }
        return t.origins.isEmpty();
    }

    /** 집합 연산의 각 갈래가 모두 괄호 없는 SELECT 블록인지 (괄호로 묶인 갈래가 있으면 축약하지 않는다) */
    private static boolean plainBlocks(SqlParser.QueryNode q) {
        for (Object b : q.branches) {
            if (!(b instanceof SqlParser.SelectBlock)) {
                return false;
            }
        }
        return true;
    }

    private void pruneTop(SqlParser.QueryNode q, int idx, List<String> notes) {
        // 여러 컬럼 묶음이면 그 항목들(원래 순서), 아니면 idx 하나
        List<Integer> keepIdx = multiIdx != null ? multiIdx : Collections.singletonList(idx);
        if (q.branches.size() > 1) {
            // 집합 연산(UNION ALL)의 ORDER BY 는 결과 컬럼(번호·이름)만 가리킬 수 있다: 가리키는 컬럼은 "정렬용"으로 함께 남겨 행 순서를 지킨다
            List<Integer> withOrder = withOrderColumns(q, keepIdx);
            if (withOrder.size() > keepIdx.size()) {
                List<String> extra = new ArrayList<String>();
                SqlParser.SelectBlock first = q.firstBlock();
                for (int k : withOrder) {
                    if (!keepIdx.contains(k)) {
                        String nm = first == null || k >= first.items.size() ? null : first.items.get(k).outputName();
                        extra.add(nm != null ? nm : String.valueOf(k + 1) + "\ubc88\uc9f8 \uceec\ub7fc");
                    }
                }
                keepIdx = withOrder;
                notes.add("\uc815\ub82c\uc6a9\uc73c\ub85c \ub0a8\uae40: " + join(extra, ", ")
                        + " (UNION \uc758 ORDER BY \uac00 \uac00\ub9ac\ucf1c \ud589 \uc21c\uc11c\ub97c \uc9c0\ud0a4\ub824\uace0 \ud568\uaed8 \ub0a8\uacbc\uc2b5\ub2c8\ub2e4.)");
            }
        }
        int maxIdx = Collections.max(keepIdx);
        String why = null;
        if (!plainBlocks(q)) {
            why = "\ucd5c\uc885 SELECT \uac00 \uad04\ud638\ub85c \ubb36\uc778 \uc9d1\ud569 \uc5f0\uc0b0\uc774\ub77c \uacb0\uacfc \uceec\ub7fc\uc740 \uadf8\ub300\ub85c \ub450\uc5c8\uc2b5\ub2c8\ub2e4.";
        } else if (!allUnionAll(q)) {
            why = "\ucd5c\uc885 SELECT \uac00 UNION/MINUS/INTERSECT(\uc911\ubcf5 \uc81c\uac70)\ub77c \uceec\ub7fc\uc744 \uc904\uc774\uba74 \uacb0\uacfc\uac00 \ubc14\ub014 \uc218 \uc788\uc5b4 \uacb0\uacfc \uceec\ub7fc\uc740 \uadf8\ub300\ub85c \ub450\uc5c8\uc2b5\ub2c8\ub2e4.";
        }
        for (Object b : q.branches) {
            if (why != null) {
                break;
            }
            SqlParser.SelectBlock blk = (SqlParser.SelectBlock) b;
            if (hasDistinct(blk)) {
                why = "\ucd5c\uc885 SELECT \uac00 DISTINCT \ub77c \uceec\ub7fc\uc744 \uc904\uc774\uba74 \uc911\ubcf5 \uc81c\uac70 \uacb0\uacfc(\uac74\uc218)\uac00 \ubc14\ub014 \uc218 \uc788\uc5b4 \uacb0\uacfc \uceec\ub7fc\uc740 \uadf8\ub300\ub85c \ub450\uc5c8\uc2b5\ub2c8\ub2e4.";
            } else if (maxIdx >= blk.items.size()) {
                why = "UNION \ube14\ub85d\uc758 \uceec\ub7fc \uc218\uac00 \uc11c\ub85c \ub2ec\ub77c \uacb0\uacfc \uceec\ub7fc\uc740 \uadf8\ub300\ub85c \ub450\uc5c8\uc2b5\ub2c8\ub2e4.";
            } else if (blk.get(SqlParser.ClauseKind.GROUP_BY) == null && anyAgg(blk.items)
                    && !someAgg(blk.items, keepIdx)) {
                why = q.branches.size() > 1
                        ? "UNION \uc758 \ub2e4\ub978 \ucabd SELECT(GROUP BY \uc5c6\ub294 \uc9d1\uacc4, \ud569\uacc4 \uc904 \ub4f1)\uc5d0\uc11c \uace0\ub978 \uc790\ub9ac\uac00 \ubaa8\ub450 \uc0c1\uc218\ub77c \uc904\uc774\uba74 \uac74\uc218\uac00 \ubc14\ub014 \uc218 \uc788\uc5b4 \uacb0\uacfc \uceec\ub7fc\uc740 \uadf8\ub300\ub85c \ub450\uc5c8\uc2b5\ub2c8\ub2e4."
                        : "\uc9d1\uacc4 \ud568\uc218\uac00 \uc788\ub294 SELECT \ub77c \uceec\ub7fc\uc744 \uc904\uc774\uba74 \uac74\uc218\uac00 \ubc14\ub014 \uc218 \uc788\uc5b4 \uacb0\uacfc \uceec\ub7fc\uc740 \uadf8\ub300\ub85c \ub450\uc5c8\uc2b5\ub2c8\ub2e4.";
            } else {
                for (SqlParser.Clause c : blk.clauses) {
                    if (c.kind == SqlParser.ClauseKind.OTHER && !c.keywords.isEmpty() && !c.keywords.get(0).is("FOR")) {
                        why = "\ucd5c\uc885 SELECT \uc5d0 " + c.keywordText() + " \uc808\uc774 \uc788\uc5b4 \uacb0\uacfc \uceec\ub7fc\uc740 \uadf8\ub300\ub85c \ub450\uc5c8\uc2b5\ub2c8\ub2e4.";
                    }
                }
            }
        }
        String orderWhy = null;
        boolean orderRewritten = false;
        List<SqlParser.Item> firstItems = null;
        int orderCount = 0;
        for (Object b : q.branches) {
            if (b instanceof SqlParser.SelectBlock) {
                SqlParser.SelectBlock blk = (SqlParser.SelectBlock) b;
                if (firstItems == null) {
                    firstItems = new ArrayList<SqlParser.Item>(blk.items);
                }
                for (SqlParser.Clause c : blk.clauses) {
                    if (c.kind == SqlParser.ClauseKind.ORDER_BY) {
                        orderCount++;
                    }
                }
            }
        }
        boolean droppedInto = false;
        boolean droppedLock = false;
        for (Object b : q.branches) {
            if (!(b instanceof SqlParser.SelectBlock)) {
                continue;
            }
            SqlParser.SelectBlock blk = (SqlParser.SelectBlock) b;
            if (why == null) {
                List<SqlParser.Item> keep = new ArrayList<SqlParser.Item>();
                for (int k : keepIdx) {
                    keep.add(blk.items.get(k));
                }
                blk.items.clear();
                blk.items.addAll(keep);
            }
            for (int i = blk.clauses.size() - 1; i >= 0; i--) {
                SqlParser.Clause c = blk.clauses.get(i);
                if (c.kind == SqlParser.ClauseKind.INTO) {
                    blk.clauses.remove(i);
                    droppedInto = true;
                } else if (c.kind == SqlParser.ClauseKind.OTHER && !c.keywords.isEmpty() && c.keywords.get(0).is("FOR")) {
                    blk.clauses.remove(i);
                    droppedLock = true;
                } else if (why == null && c.kind == SqlParser.ClauseKind.ORDER_BY) {
                    // 최종 ORDER BY 는 남겨 원본과 같은 행 순서가 나오게 한다(데이터 검증 때 비교하기 쉽게).
                    // 뺀 컬럼의 별칭·위치 번호를 가리키면 그 원래 식으로 바꾸고, 그럴 수 없으면 뺀다.
                    String[] r = new String[1];
                    SqlParser.Clause nc = orderCount == 1 ? keepOrder(c, firstItems, keepIdx, q.branches.size() > 1, r) : null;
                    if (nc != null) {
                        blk.clauses.set(i, nc);
                        orderRewritten |= nc != c;
                    } else {
                        blk.clauses.remove(i);
                        orderWhy = orderCount != 1
                                ? "ORDER BY \uac00 \uc5ec\ub7ec \uac1c(iBatis \uc870\uac74 \ud0dc\uadf8)\ub77c"
                                : r[0];
                    }
                }
            }
        }
        if (why != null) {
            notes.add(why);
        }
        if (orderWhy != null) {
            notes.add("\ucd5c\uc885 ORDER BY \ub294 " + orderWhy
                    + " \ube90\uc2b5\ub2c8\ub2e4(\ud589 \uc21c\uc11c\ub9cc \ub2e4\ub97c \uc218 \uc788\uc2b5\ub2c8\ub2e4).");
        } else if (orderRewritten) {
            notes.add("\ucd5c\uc885 ORDER BY \ub294 \uc6d0\ubcf8\uacfc \uac19\uc740 \ud589 \uc21c\uc11c\uac00 \ub098\uc624\ub3c4\ub85d \ub0a8\uae30\uace0, \uc904\uc778 SELECT \uc5d0 \ub9de\uac8c \ubcc4\uce6d\u00b7\ubc88\ud638\ub97c \uc6d0\ub798 \uc2dd\u00b7\uc0c8 \ubc88\ud638\ub85c \uace0\ucce4\uc2b5\ub2c8\ub2e4.");
        }
        if (droppedInto) {
            notes.add("INTO \uc808\uc740 \ub2e8\ub3c5 \uc2e4\ud589\uc744 \uc704\ud574 \ube90\uc2b5\ub2c8\ub2e4.");
        }
        if (droppedLock) {
            notes.add("FOR UPDATE \ub294 \uc2e4\ud589 \uc2dc \uc7a0\uae08\uc774 \uac78\ub9ac\uc9c0 \uc54a\ub3c4\ub85d \ube90\uc2b5\ub2c8\ub2e4.");
        }
    }

    /**
     * 컬럼을 줄인 최종 SELECT 에 맞춘 ORDER BY. 바꿀 게 없으면 c 그대로, 실행할 수 있게 만들 수 없으면 null(why[0] 에 이유).
     * - 위치 번호: 남은 항목이면 새 번호로, 뺀 항목이면 그 원래 식으로
     * - 뺀 항목의 별칭(이름 하나만 있는 정렬 키): 그 원래 식으로 (ORDER BY NM → ORDER BY B.CUST_NM)
     * - 집합 연산(UNION ALL)은 결과 컬럼 이름·번호로만 정렬할 수 있어 뺀 항목을 가리키면 null
     * - 정렬 식 안에서 뺀 항목의 별칭을 쓰거나 $치환$ 이 있으면 null
     */
    private static SqlParser.Clause keepOrder(SqlParser.Clause c, List<SqlParser.Item> orig, List<Integer> keepIdx,
            boolean compound, String[] why) {
        Set<String> kept = new HashSet<String>();
        Set<String> dropped = new HashSet<String>();
        for (int i = 0; i < orig.size(); i++) {
            String name = orig.get(i).outputName();
            if (name != null) {
                (keepIdx.contains(i) ? kept : dropped).add(name);
            }
        }
        dropped.removeAll(kept);
        SqlParser.Clause nc = new SqlParser.Clause();
        nc.kind = c.kind;
        nc.keywords.addAll(c.keywords);
        nc.cond = c.cond;
        boolean changed = false;
        String gone = "\ube80 \uceec\ub7fc\uc744 \uac00\ub9ac\ucf1c";
        for (SqlParser.Item it : c.items) {
            Set<String> w = new HashSet<String>();
            collectWords(it.expr, w, null);
            if (w.contains("$")) {
                why[0] = "$\uce58\ud658$ \uc73c\ub85c \uc815\ub82c\ud574 \uc5b4\ub5a4 \uceec\ub7fc\uc744 \uac00\ub9ac\ud0ac\uc9c0 \uc54c \uc218 \uc5c6\uc5b4";
                return null;
            }
            List<SqlParser.Node> parts = it.expr.parts;
            int k = 0;
            while (k < parts.size() && !(parts.get(k) instanceof SqlParser.TokNode
                    && (((SqlParser.TokNode) parts.get(k)).tok.is("ASC") || ((SqlParser.TokNode) parts.get(k)).tok.is("DESC")
                    || ((SqlParser.TokNode) parts.get(k)).tok.is("NULLS")))) {
                k++;
            }
            SqlParser.Expr key = null; // 바꿀 정렬 키
            if (k == 1 && parts.get(0) instanceof SqlParser.TokNode) {
                SqlTokenizer.Token t = ((SqlParser.TokNode) parts.get(0)).tok;
                if (t.type == SqlTokenizer.Type.NUMBER) {
                    int pos;
                    try {
                        pos = Integer.parseInt(t.text) - 1;
                    } catch (NumberFormatException e) {
                        pos = -1;
                    }
                    if (pos < 0 || pos >= orig.size()) {
                        why[0] = "\uc815\ub82c \ubc88\ud638\ub97c \ud574\uc11d\ud560 \uc218 \uc5c6\uc5b4";
                        return null;
                    }
                    int np = keepIdx.indexOf(pos);
                    if (np >= 0) {
                        if (np != pos) {
                            key = new SqlParser.Expr();
                            key.parts.add(new SqlParser.TokNode(new SqlTokenizer.Token(SqlTokenizer.Type.NUMBER,
                                    String.valueOf(np + 1), t.line, t.col)));
                        }
                    } else if (compound || isBareStar(orig.get(pos)) || starQualifier(orig.get(pos)) != null) {
                        why[0] = gone;
                        return null;
                    } else {
                        key = orig.get(pos).expr;
                    }
                } else if ((t.type == SqlTokenizer.Type.WORD || t.type == SqlTokenizer.Type.QUOTED_IDENT)
                        && dropped.contains(SqlParser.identName(t))) {
                    if (compound) {
                        why[0] = gone;
                        return null;
                    }
                    for (SqlParser.Item o : orig) {
                        if (SqlParser.identName(t).equals(o.outputName())) {
                            key = o.expr;
                            break;
                        }
                    }
                }
            } else {
                Set<String> bare = new HashSet<String>();
                bareWords(it.expr, bare);
                bare.retainAll(dropped);
                if (!bare.isEmpty()) {
                    why[0] = "\uc815\ub82c \uc2dd\uc774 \ube80 \uceec\ub7fc\uc758 \ubcc4\uce6d\uc744 \uc368\uc11c";
                    return null;
                }
            }
            if (key == null) {
                nc.items.add(it);
                continue;
            }
            SqlParser.Item ni = new SqlParser.Item();
            ni.comma = it.comma;
            ni.expr = new SqlParser.Expr();
            ni.expr.parts.addAll(key.parts);
            ni.expr.parts.addAll(parts.subList(k, parts.size()));
            nc.items.add(ni);
            changed = true;
        }
        return changed ? nc : c;
    }

    /** 점(.)으로 이어지지 않고 함수 이름도 아닌 낱말 (별칭일 수 있는 이름) */
    private static void bareWords(SqlParser.Expr e, Set<String> words) {
        if (e == null) {
            return;
        }
        List<SqlParser.Node> p = e.parts;
        for (int i = 0; i < p.size(); i++) {
            SqlParser.Node n = p.get(i);
            if (n instanceof SqlParser.TokNode) {
                SqlTokenizer.Token t = ((SqlParser.TokNode) n).tok;
                if (t.type != SqlTokenizer.Type.WORD && t.type != SqlTokenizer.Type.QUOTED_IDENT) {
                    continue;
                }
                boolean dotBefore = i > 0 && p.get(i - 1) instanceof SqlParser.TokNode
                        && ((SqlParser.TokNode) p.get(i - 1)).tok.type == SqlTokenizer.Type.DOT;
                boolean dotAfter = i + 1 < p.size() && p.get(i + 1) instanceof SqlParser.TokNode
                        && ((SqlParser.TokNode) p.get(i + 1)).tok.type == SqlTokenizer.Type.DOT;
                boolean call = i + 1 < p.size() && p.get(i + 1) instanceof SqlParser.GroupNode
                        && ((SqlParser.GroupNode) p.get(i + 1)).functionCall;
                if (!dotBefore && !dotAfter && !call) {
                    words.add(SqlParser.identName(t));
                }
            } else if (n instanceof SqlParser.GroupNode && ((SqlParser.GroupNode) n).query == null) {
                for (SqlParser.Expr a : ((SqlParser.GroupNode) n).args) {
                    bareWords(a, words);
                }
            } else if (n instanceof SqlParser.CaseNode) {
                SqlParser.CaseNode c = (SqlParser.CaseNode) n;
                bareWords(c.subject, words);
                for (SqlParser.When w : c.whens) {
                    bareWords(w.cond, words);
                    bareWords(w.result, words);
                }
                bareWords(c.elseExpr, words);
            }
        }
    }

    /**
     * GROUP BY 없이 집계하는 SELECT 는 집계 항목이 하나라도 남으면 늘 한 줄이다.
     * (이런 SELECT 의 집계 아닌 항목은 상수·바인드뿐이라 남겨도 건수가 그대로다. 합계 줄의 2, '합계', NULL 등)
     */
    private boolean someAgg(List<SqlParser.Item> items, List<Integer> idxs) {
        for (int k : idxs) {
            if (containsAgg(items.get(k).expr)) {
                return true;
            }
        }
        return false;
    }

    /** keepIdx 에 최종 ORDER BY 가 번호·이름으로 가리키는 결과 컬럼을 더한 목록 (원래 순서). 알 수 없는 정렬 키는 무시 */
    private static List<Integer> withOrderColumns(SqlParser.QueryNode q, List<Integer> keepIdx) {
        java.util.TreeSet<Integer> out = new java.util.TreeSet<Integer>(keepIdx);
        SqlParser.SelectBlock first = q.firstBlock();
        if (first == null) {
            return new ArrayList<Integer>(out);
        }
        for (Object b : q.branches) {
            if (!(b instanceof SqlParser.SelectBlock)) {
                continue;
            }
            for (SqlParser.Clause c : ((SqlParser.SelectBlock) b).clauses) {
                if (c.kind != SqlParser.ClauseKind.ORDER_BY) {
                    continue;
                }
                for (SqlParser.Item it : c.items) {
                    List<SqlParser.Node> ps = it.expr.parts;
                    if (ps.isEmpty() || !(ps.get(0) instanceof SqlParser.TokNode)) {
                        continue;
                    }
                    if (ps.size() > 1 && ps.get(1) instanceof SqlParser.TokNode) {
                        SqlTokenizer.Token nx = ((SqlParser.TokNode) ps.get(1)).tok;
                        if (!(nx.is("ASC") || nx.is("DESC") || nx.is("NULLS"))) {
                            continue;
                        }
                    } else if (ps.size() > 1) {
                        continue;
                    }
                    SqlTokenizer.Token t = ((SqlParser.TokNode) ps.get(0)).tok;
                    if (t.type == SqlTokenizer.Type.NUMBER) {
                        try {
                            int pos = Integer.parseInt(t.text) - 1;
                            if (pos >= 0 && pos < first.items.size()) {
                                out.add(pos);
                            }
                        } catch (NumberFormatException e) {
                            // 무시
                        }
                    } else if (t.type == SqlTokenizer.Type.WORD || t.type == SqlTokenizer.Type.QUOTED_IDENT) {
                        String nm = SqlParser.identName(t);
                        for (int i = 0; i < first.items.size(); i++) {
                            if (nm.equals(first.items.get(i).outputName())) {
                                out.add(i);
                                break;
                            }
                        }
                    }
                }
            }
        }
        return new ArrayList<Integer>(out);
    }

    private boolean allAgg(List<SqlParser.Item> items, List<Integer> idxs) {
        for (int k : idxs) {
            if (!containsAgg(items.get(k).expr)) {
                return false;
            }
        }
        return true;
    }

    /** pruneTop 이 남길 항목들 (combinedSlice 동안만, 원래 순서) */
    private List<Integer> multiIdx;

    /**
     * 여러 추적 컬럼을 한 쿼리로 묶은 축약: 각 컬럼의 trace 결과(itemIndex)를 모아 그 항목들만 남긴다.
     * 행(건수)을 정하는 부분은 하나씩 할 때와 같고, 인라인 뷰·WITH 는 남긴 항목들이 쓰는 컬럼을 모두 둔다.
     * 두 개 이상 모이지 않거나 만들 수 없으면 null. notes 에 설명 줄.
     */
    public String combinedSlice(SqlParser.Statement st, List<Result> results, List<String> notes) {
        java.util.TreeSet<Integer> idx = new java.util.TreeSet<Integer>();
        List<String> names = new ArrayList<String>();
        for (Result r : results) {
            if (r.message == null && r.itemIndex >= 0 && idx.add(r.itemIndex)) {
                names.add(r.target);
            }
        }
        if (idx.size() < 2) {
            return null;
        }
        multiIdx = new ArrayList<Integer>(idx);
        try {
            return executableSlice(st, multiIdx.get(0), join(names, ", "), notes);
        } finally {
            multiIdx = null;
        }
    }

    /** 집합 연산이 모두 UNION ALL 이고 모든 갈래가 괄호 없는 SELECT 블록인지 */
    private static boolean allUnionAll(SqlParser.QueryNode q) {
        for (List<SqlTokenizer.Token> op : q.setOps) {
            if (op.size() != 2 || !op.get(0).is("UNION") || !op.get(1).is("ALL")) {
                return false;
            }
        }
        for (Object b : q.branches) {
            if (!(b instanceof SqlParser.SelectBlock)) {
                return false;
            }
        }
        return true;
    }

    private static boolean anyAgg(List<SqlParser.Item> items) {
        for (SqlParser.Item it : items) {
            if (containsAgg(it.expr)) {
                return true;
            }
        }
        return false;
    }

    /** 분석 함수(OVER)가 아닌 집계 함수 호출이 있는지 (서브쿼리 안은 보지 않음) */
    private static boolean containsAgg(SqlParser.Expr e) {
        if (e == null) {
            return false;
        }
        List<SqlParser.Node> ps = e.parts;
        for (int i = 0; i < ps.size(); i++) {
            SqlParser.Node n = ps.get(i);
            if (n instanceof SqlParser.GroupNode) {
                SqlParser.GroupNode g = (SqlParser.GroupNode) n;
                if (g.functionCall && g.functionName != null && AGG.contains(g.functionName)) {
                    boolean analytic = false;
                    for (int j = i + 1; j < ps.size() && j <= i + 3; j++) {
                        if (ps.get(j) instanceof SqlParser.TokNode && ((SqlParser.TokNode) ps.get(j)).tok.is("OVER")) {
                            analytic = true;
                        }
                    }
                    if (!analytic) {
                        return true;
                    }
                }
                if (g.query == null) {
                    for (SqlParser.Expr a : g.args) {
                        if (containsAgg(a)) {
                            return true;
                        }
                    }
                }
            } else if (n instanceof SqlParser.CaseNode) {
                SqlParser.CaseNode c = (SqlParser.CaseNode) n;
                if (containsAgg(c.subject) || containsAgg(c.elseExpr)) {
                    return true;
                }
                for (SqlParser.When w : c.whens) {
                    if (containsAgg(w.cond) || containsAgg(w.result)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    // --- 복사 ---

    private SqlParser.QueryNode copyQuery(SqlParser.QueryNode q) {
        SqlParser.QueryNode c = new SqlParser.QueryNode();
        owned.add(c);
        if (q.with != null) {
            SqlParser.WithClause w = new SqlParser.WithClause();
            w.withTok = q.with.withTok;
            for (SqlParser.Cte e : q.with.ctes) {
                SqlParser.Cte n = new SqlParser.Cte();
                n.comma = e.comma;
                n.name = e.name;
                n.columns = e.columns;
                n.asTok = e.asTok;
                n.tail = e.tail;
                n.body = e.body == null ? null : copyGroup(e.body);
                w.ctes.add(n);
            }
            c.with = w;
        }
        for (Object b : q.branches) {
            c.branches.add(b instanceof SqlParser.SelectBlock ? copyBlock((SqlParser.SelectBlock) b)
                    : copyGroup((SqlParser.GroupNode) b));
        }
        c.setOps.addAll(q.setOps);
        return c;
    }

    private SqlParser.GroupNode copyGroup(SqlParser.GroupNode g) {
        SqlParser.GroupNode c = new SqlParser.GroupNode();
        c.open = g.open;
        c.close = g.close;
        c.query = g.query == null ? null : copyQuery(g.query);
        c.args.addAll(g.args);
        c.commas.addAll(g.commas);
        c.functionCall = g.functionCall;
        c.functionName = g.functionName;
        return c;
    }

    private SqlParser.SelectBlock copyBlock(SqlParser.SelectBlock b) {
        SqlParser.SelectBlock c = new SqlParser.SelectBlock();
        c.selectTok = b.selectTok;
        c.hint = b.hint;
        c.quantifier.addAll(b.quantifier);
        c.items.addAll(b.items);
        for (SqlParser.Clause cl : b.clauses) {
            if (cl.kind != SqlParser.ClauseKind.FROM) {
                c.clauses.add(cl);
                continue;
            }
            SqlParser.Clause n = new SqlParser.Clause();
            n.kind = cl.kind;
            n.keywords.addAll(cl.keywords);
            n.items.addAll(cl.items);
            n.cond = cl.cond;
            for (SqlParser.FromItem fi : cl.from) {
                n.from.add(copyFromItem(fi));
            }
            c.clauses.add(n);
        }
        return c;
    }

    private SqlParser.FromItem copyFromItem(SqlParser.FromItem fi) {
        SqlParser.FromItem c = new SqlParser.FromItem();
        c.comma = fi.comma;
        c.joinWords.addAll(fi.joinWords);
        c.asTok = fi.asTok;
        c.alias = fi.alias;
        c.kind = fi.kind;
        c.tableName = fi.tableName;
        c.onTok = fi.onTok;
        c.on = fi.on;
        c.usingTok = fi.usingTok;
        c.using = fi.using;
        c.body = fi.body;
        c.subquery = fi.subquery;
        if (fi.kind == SqlParser.FromKind.SUBQUERY && fi.subquery != null && fi.body != null) {
            SqlParser.Expr body = new SqlParser.Expr();
            for (SqlParser.Node n : fi.body.parts) {
                if (n instanceof SqlParser.GroupNode && ((SqlParser.GroupNode) n).query == fi.subquery) {
                    SqlParser.GroupNode g = copyGroup((SqlParser.GroupNode) n);
                    c.subquery = g.query;
                    body.parts.add(g);
                } else {
                    body.parts.add(n);
                }
            }
            c.body = body;
        }
        return c;
    }

    // --- 내부 관계(CTE·인라인 뷰) 컬럼 정리 ---

    private void collectRels(SqlParser.QueryNode q, List<Rel> out) {
        if (q.with != null) {
            for (SqlParser.Cte c : q.with.ctes) {
                if (c.body != null && c.body.query != null) {
                    Rel r = new Rel();
                    r.ownerQuery = q;
                    r.cte = c;
                    r.q = c.body.query;
                    out.add(r);
                    collectRels(c.body.query, out);
                }
            }
        }
        for (Object b : q.branches) {
            if (b instanceof SqlParser.GroupNode) {
                if (((SqlParser.GroupNode) b).query != null) {
                    collectRels(((SqlParser.GroupNode) b).query, out);
                }
                continue;
            }
            SqlParser.Clause f = ((SqlParser.SelectBlock) b).get(SqlParser.ClauseKind.FROM);
            if (f == null) {
                continue;
            }
            for (SqlParser.FromItem fi : f.from) {
                if (fi.kind == SqlParser.FromKind.SUBQUERY && fi.subquery != null && owned.contains(fi.subquery)
                        && fi.body != null && fi.body.parts.size() == 1) {
                    Rel r = new Rel();
                    r.fi = fi;
                    r.q = fi.subquery;
                    out.add(r);
                    collectRels(fi.subquery, out);
                }
            }
        }
    }

    /** $치환$ 때문에 인라인 뷰·WITH 컬럼을 줄이지 못했으면 true (설명 주석용) */
    private boolean dollarBlocked;
    /** SELECT * 로 넘기는 인라인 뷰라 컬럼을 줄이지 않은 곳이 있음 (페이징 껍데기 등) */
    private boolean starBlocked;

    /** 관계 하나를 정리했으면 true */
    private boolean pruneRel(SqlParser.QueryNode root, Rel r) {
        Set<String> words = new HashSet<String>();
        Set<String> starNames = new HashSet<String>();
        Set<SqlParser.QueryNode> starRels =
                Collections.newSetFromMap(new IdentityHashMap<SqlParser.QueryNode, Boolean>());
        relQueries.clear();
        softStar.clear();
        List<Rel> allRels = new ArrayList<Rel>();
        collectRels(root, allRels);
        for (Rel x : allRels) {
            relQueries.add(x.q);
        }
        scanQuery(root, r.q, words, starNames, starRels);
        // X.* 를 꺼내는 인라인 뷰가 다시 위치로 쓰이면(IN 서브쿼리 등) X 도 줄일 수 없다 (전이)
        boolean grew = true;
        while (grew) {
            grew = false;
            for (Map.Entry<SqlParser.QueryNode, List<SqlParser.QueryNode>> e : softStar.entrySet()) {
                if (starRels.contains(e.getKey())) {
                    continue;
                }
                for (SqlParser.QueryNode consumer : e.getValue()) {
                    if (starRels.contains(consumer)) {
                        starRels.add(e.getKey());
                        grew = true;
                        break;
                    }
                }
            }
        }
        if (r.cte != null) {
            String name = SqlParser.identName(r.cte.name);
            if (!words.contains(name)) {
                // 어디에서도 쓰이지 않는 WITH 항목은 뺀다
                SqlParser.WithClause w = r.ownerQuery.with;
                int at = w.ctes.indexOf(r.cte);
                w.ctes.remove(at);
                if (at == 0 && !w.ctes.isEmpty()) {
                    w.ctes.get(0).comma = null;
                }
                if (w.ctes.isEmpty()) {
                    r.ownerQuery.with = null;
                }
                return true;
            }
            if (r.cte.columns != null || starNames.contains(name)) {
                return false;
            }
        } else if (starRels.contains(r.q)) {
            if (words.contains("$")) {
                dollarBlocked = true;
            } else {
                starBlocked = true;
            }
            return false;
        }
        if (words.contains("$")) {
            dollarBlocked = true;
            return false; // $치환$ 은 어떤 컬럼 이름이든 될 수 있어 컬럼을 줄이지 않는다
        }
        SqlParser.QueryNode q = r.q;
        if (q.branches.isEmpty() || !plainBlocks(q) || !allUnionAll(q)) {
            return false;
        }
        int n = -1;
        for (Object b : q.branches) {
            SqlParser.SelectBlock blk = (SqlParser.SelectBlock) b;
            if (hasDistinct(blk) || (hasStar(blk) && q.branches.size() != 1)) {
                return false; // X.* 는 그대로 두고 나머지 안 쓰이는 컬럼만 뺀다(갈래가 하나일 때)
            }
            if (blk.get(SqlParser.ClauseKind.GROUP_BY) == null && anyAgg(blk.items)) {
                return false;
            }
            if (n >= 0 && blk.items.size() != n) {
                return false;
            }
            n = blk.items.size();
            SqlParser.Clause ob = blk.get(SqlParser.ClauseKind.ORDER_BY);
            if (ob != null) {
                for (SqlParser.Item it : ob.items) {
                    if (!it.expr.parts.isEmpty() && it.expr.parts.get(0) instanceof SqlParser.TokNode
                            && ((SqlParser.TokNode) it.expr.parts.get(0)).tok.type == SqlTokenizer.Type.NUMBER) {
                        return false; // ORDER BY 1, 2 처럼 위치로 정렬
                    }
                    collectWords(it.expr, words, null);
                }
            }
            // GROUP BY/HAVING 은 결과 별칭이 아니라 FROM 의 컬럼을 가리키므로(오라클 19c 까지) 남길 이유가 되지 않는다.
            // 단 $치환$ 이 있으면 무엇이든 될 수 있어 표시만 해 둔다.
            for (SqlParser.Clause c : blk.clauses) {
                if (c.kind == SqlParser.ClauseKind.GROUP_BY || c.kind == SqlParser.ClauseKind.HAVING) {
                    Set<String> tmp = new HashSet<String>();
                    for (SqlParser.Item it : c.items) {
                        collectWords(it.expr, tmp, null);
                    }
                    collectWords(c.cond, tmp, null);
                    if (tmp.contains("$")) {
                        words.add("$");
                    }
                }
            }
        }
        if (words.contains("$")) {
            dollarBlocked = true;
            return false; // 뷰 안 ORDER BY $sortCol$ 등도 같은 이유
        }
        SqlParser.SelectBlock first = (SqlParser.SelectBlock) q.branches.get(0);
        List<Integer> keep = new ArrayList<Integer>();
        for (int i = 0; i < n; i++) {
            String name = first.items.get(i).outputName();
            if (name == null || words.contains(name)) {
                keep.add(i);
            }
        }
        if (keep.isEmpty()) {
            keep.add(0);
        }
        if (keep.size() == n) {
            return false;
        }
        for (Object b : q.branches) {
            SqlParser.SelectBlock blk = (SqlParser.SelectBlock) b;
            List<SqlParser.Item> kept = new ArrayList<SqlParser.Item>();
            for (int i : keep) {
                kept.add(blk.items.get(i));
            }
            blk.items.clear();
            blk.items.addAll(kept);
        }
        return true;
    }

    /** skip 의 본문을 제외한 문장 전체에서 식별자 단어와 * 사용처를 모은다 */
    private void scanQuery(SqlParser.QueryNode q, SqlParser.QueryNode skip, Set<String> words,
            Set<String> starNames, Set<SqlParser.QueryNode> starRels) {
        if (q == null || q == skip) {
            return;
        }
        if (q.with != null) {
            for (SqlParser.Cte c : q.with.ctes) {
                if (c.body != null) {
                    scanQuery(c.body.query, skip, words, starNames, starRels);
                }
            }
        }
        for (Object b : q.branches) {
            if (b instanceof SqlParser.GroupNode) {
                scanQuery(((SqlParser.GroupNode) b).query, skip, words, starNames, starRels);
            } else {
                scanBlock((SqlParser.SelectBlock) b, skip, words, starNames, starRels, q);
            }
        }
    }

    /** 컬럼을 줄일 수 있는 관계(CTE·인라인 뷰) 본문들 (pruneRel 이 매번 다시 채움) */
    private final Set<SqlParser.QueryNode> relQueries =
            Collections.newSetFromMap(new IdentityHashMap<SqlParser.QueryNode, Boolean>());
    /** X.* 로 꺼내졌지만 이름으로만 쓰여 줄일 수 있는 관계 → 그것을 꺼내는 쿼리들 */
    private final Map<SqlParser.QueryNode, List<SqlParser.QueryNode>> softStar =
            new IdentityHashMap<SqlParser.QueryNode, List<SqlParser.QueryNode>>();

    private void scanBlock(SqlParser.SelectBlock b, SqlParser.QueryNode skip, Set<String> words,
            Set<String> starNames, Set<SqlParser.QueryNode> starRels, SqlParser.QueryNode owner) {
        Scan s = new Scan(skip, words, starNames, starRels);
        // 이 블록이 단순 인라인 뷰/CTE 본문(갈래 하나, DISTINCT·GROUP BY 없음)이면 X.* 의 컬럼은 바깥에서 이름으로만 쓰인다
        boolean softOk = owner != null && relQueries.contains(owner) && owner.branches.size() == 1
                && !hasDistinct(b) && b.get(SqlParser.ClauseKind.GROUP_BY) == null;
        for (SqlParser.Item it : b.items) {
            s.expr(it.expr);
            // * 또는 X.* 가 가리키는 관계는 컬럼을 줄일 수 없다
            List<SqlParser.Node> ps = it.expr.parts;
            if (!ps.isEmpty() && ps.get(ps.size() - 1) instanceof SqlParser.TokNode
                    && ((SqlParser.TokNode) ps.get(ps.size() - 1)).tok.isSym("*")) {
                String qual = ps.size() >= 3 && ps.get(ps.size() - 3) instanceof SqlParser.TokNode
                        ? SqlParser.identName(((SqlParser.TokNode) ps.get(ps.size() - 3)).tok) : null;
                if (ps.size() == 1 || qual != null) {
                    SqlParser.Clause f = b.get(SqlParser.ClauseKind.FROM);
                    if (f != null) {
                        for (SqlParser.FromItem fi : f.from) {
                            if (qual != null && !qual.equals(fi.refName())) {
                                continue;
                            }
                            if (fi.subquery != null) {
                                if (softOk) {
                                    List<SqlParser.QueryNode> cs = softStar.get(fi.subquery);
                                    if (cs == null) {
                                        cs = new ArrayList<SqlParser.QueryNode>();
                                        softStar.put(fi.subquery, cs);
                                    }
                                    cs.add(owner);
                                } else {
                                    starRels.add(fi.subquery);
                                }
                            }
                            if (fi.tableName != null) {
                                int d = fi.tableName.lastIndexOf('.');
                                starNames.add(d >= 0 ? fi.tableName.substring(d + 1) : fi.tableName);
                            }
                        }
                    }
                }
            }
        }
        SqlParser.Clause fc = b.get(SqlParser.ClauseKind.FROM);
        if (fc != null) {
            boolean natural = false;
            for (SqlParser.FromItem fi : fc.from) {
                for (SqlTokenizer.Token t : fi.joinWords) {
                    if (t.is("NATURAL")) {
                        natural = true;
                    }
                }
            }
            // NATURAL JOIN 은 같은 이름의 컬럼끼리 묶으므로 컬럼을 줄이면 결과가 바뀔 수 있다
            for (SqlParser.FromItem fi : fc.from) {
                if (natural || (fi.body != null && fi.kind == SqlParser.FromKind.SUBQUERY && fi.body.parts.size() != 1)) {
                    if (fi.subquery != null) {
                        starRels.add(fi.subquery);
                    }
                    if (fi.tableName != null) {
                        int d = fi.tableName.lastIndexOf('.');
                        starNames.add(d >= 0 ? fi.tableName.substring(d + 1) : fi.tableName);
                    }
                }
            }
        }
        for (SqlParser.Clause c : b.clauses) {
            for (SqlParser.Item it : c.items) {
                s.expr(it.expr);
            }
            s.expr(c.cond);
            for (SqlParser.FromItem fi : c.from) {
                boolean hadDollar = words.contains("$");
                s.expr(fi.body);
                if (!hadDollar && fi.kind == SqlParser.FromKind.TABLE) {
                    words.remove("$"); // FROM tb_log_$yyyymm$ 처럼 테이블 이름 자리의 $치환$ 은 컬럼과 무관
                }
                s.expr(fi.on);
                if (fi.using != null) {
                    s.node(fi.using);
                }
            }
        }
    }

    /** 식 안의 식별자 단어 수집 (서브쿼리 안까지) */
    private class Scan {
        final SqlParser.QueryNode skip;
        final Set<String> words;
        final Set<String> starNames;
        final Set<SqlParser.QueryNode> starRels;

        Scan(SqlParser.QueryNode skip, Set<String> words, Set<String> starNames, Set<SqlParser.QueryNode> starRels) {
            this.skip = skip;
            this.words = words;
            this.starNames = starNames;
            this.starRels = starRels;
        }

        void expr(SqlParser.Expr e) {
            if (e == null) {
                return;
            }
            for (SqlParser.Node n : e.parts) {
                node(n);
            }
        }

        void node(SqlParser.Node n) {
            if (n instanceof SqlParser.TokNode) {
                SqlTokenizer.Token t = ((SqlParser.TokNode) n).tok;
                if (t.type == SqlTokenizer.Type.BIND && t.text.startsWith("$") || t.text.indexOf('$') >= 0 && t.type == SqlTokenizer.Type.WORD && t.text.indexOf('$') != t.text.lastIndexOf('$')) {
                    words.add("$");
                }
                if (t.type == SqlTokenizer.Type.WORD || t.type == SqlTokenizer.Type.QUOTED_IDENT) {
                    words.add(SqlParser.identName(t));
                    // 스키마.테이블 처럼 점이 들어간 단어 대비
                    String w = SqlParser.identName(t);
                    int d = w.lastIndexOf('.');
                    if (d >= 0) {
                        words.add(w.substring(d + 1));
                    }
                }
            } else if (n instanceof SqlParser.GroupNode) {
                SqlParser.GroupNode g = (SqlParser.GroupNode) n;
                if (g.query != null) {
                    scanQuery(g.query, skip, words, starNames, starRels);
                }
                for (SqlParser.Expr a : g.args) {
                    expr(a);
                }
            } else if (n instanceof SqlParser.CaseNode) {
                SqlParser.CaseNode c = (SqlParser.CaseNode) n;
                expr(c.subject);
                for (SqlParser.When w : c.whens) {
                    expr(w.cond);
                    expr(w.result);
                }
                expr(c.elseExpr);
            }
        }
    }

    private static void collectWords(SqlParser.Expr e, Set<String> words, Object unused) {
        if (e == null) {
            return;
        }
        for (SqlParser.Node n : e.parts) {
            if (n instanceof SqlParser.TokNode) {
                SqlTokenizer.Token t = ((SqlParser.TokNode) n).tok;
                if (t.type == SqlTokenizer.Type.WORD || t.type == SqlTokenizer.Type.QUOTED_IDENT) {
                    words.add(SqlParser.identName(t));
                }
                if (t.type == SqlTokenizer.Type.BIND && t.text.startsWith("$")) {
                    words.add("$");
                }
            } else if (n instanceof SqlParser.GroupNode && ((SqlParser.GroupNode) n).query == null) {
                for (SqlParser.Expr a : ((SqlParser.GroupNode) n).args) {
                    collectWords(a, words, null);
                }
            } else if (n instanceof SqlParser.CaseNode) {
                SqlParser.CaseNode c = (SqlParser.CaseNode) n;
                collectWords(c.subject, words, null);
                for (SqlParser.When w : c.whens) {
                    collectWords(w.cond, words, null);
                    collectWords(w.result, words, null);
                }
                collectWords(c.elseExpr, words, null);
            }
        }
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
        v.inScalar = scalarDepth > 0;
        t.visits.add(v);
        List<SqlParser.ColumnRef> refs = new ArrayList<SqlParser.ColumnRef>();
        SqlParser.findColumnRefs(it.expr, refs);
        Set<String> seen = new LinkedHashSet<String>();
        for (SqlParser.ColumnRef ref : refs) {
            if (!seen.add(ref.toString())) {
                continue;
            }
            String saved = curLoc;
            curLoc = loc;
            try {
                resolveRef(t, blk, ref, depth, ctx, v);
            } finally {
                curLoc = saved;
            }
        }
        // 건수(COUNT): 세는 행을 정하는 FROM 원천과 안쪽 인라인 뷰 조건
        int cnt = countKind(it.expr);
        if (cnt != 0) {
            rowSources(t, blk, ctx, cnt == 2 ? ROWS_COUNT : null, loc, new java.util.IdentityHashMap<SqlParser.SelectBlock, Boolean>(), 0);
        }
        // EXISTS (서브쿼리): 행이 있는지만 보므로 그 서브쿼리의 테이블이 원천
        java.util.Set<SqlParser.QueryNode> exq = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<SqlParser.QueryNode, Boolean>());
        existsQueries(it.expr, exq);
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
                scalarDepth++;
                try {
                    traceItem(t, sb, sb.items.get(0), depth + 1, sloc, sctx);
                    if (exq.contains(q)) {
                        rowSources(t, sb, sctx, ROWS_EXIST, sloc, new java.util.IdentityHashMap<SqlParser.SelectBlock, Boolean>(), 0);
                    }
                } finally {
                    scalarDepth--;
                }
                // 서브쿼리가 바깥 값을 키로 쓰는 경우(WHERE X.ORG_CD = M.TEAM_CD): 그 바깥 컬럼도 따라간다
                List<SqlParser.ColumnRef> outer = correlatedRefs(sb);
                for (SqlParser.ColumnRef ref : outer) {
                    if (!seen.add(ref.toString())) {
                        continue;
                    }
                    String saved = curLoc;
                    curLoc = loc;
                    keyDepth++;
                    try {
                        resolveRef(t, blk, ref, depth, ctx, v);
                    } finally {
                        curLoc = saved;
                        keyDepth--;
                    }
                }
            }
        }
    }

    static final String ROWS_COUNT = " (\uD589 \uAC74\uC218)";
    static final String ROWS_EXIST = " (\uD589 \uC788\uC74C \uC5EC\uBD80)";

    /** 식(CASE 안 포함, 서브쿼리 안 제외)에서 EXISTS 바로 뒤의 서브쿼리 */
    private static void existsQueries(SqlParser.Expr e, Set<SqlParser.QueryNode> out) {
        if (e == null) {
            return;
        }
        List<SqlParser.Node> ps = e.parts;
        for (int i = 0; i < ps.size(); i++) {
            SqlParser.Node n = ps.get(i);
            if (n instanceof SqlParser.GroupNode) {
                SqlParser.GroupNode g = (SqlParser.GroupNode) n;
                if (g.query != null) {
                    if (i > 0 && ps.get(i - 1) instanceof SqlParser.TokNode && ((SqlParser.TokNode) ps.get(i - 1)).tok.is("EXISTS")) {
                        out.add(g.query);
                    }
                } else {
                    for (SqlParser.Expr a : g.args) {
                        existsQueries(a, out);
                    }
                }
            } else if (n instanceof SqlParser.CaseNode) {
                SqlParser.CaseNode c = (SqlParser.CaseNode) n;
                existsQueries(c.subject, out);
                for (SqlParser.When w : c.whens) {
                    existsQueries(w.cond, out);
                    existsQueries(w.result, out);
                }
                existsQueries(c.elseExpr, out);
            }
        }
    }

    /**
     * 서브쿼리 블록의 WHERE·조인 ON 에서 바깥 블록을 가리키는 컬럼(별칭이 이 블록 FROM 에 없는 것).
     * 안쪽 서브쿼리 속은 보지 않는다.
     */
    private static List<SqlParser.ColumnRef> correlatedRefs(SqlParser.SelectBlock sb) {
        List<SqlParser.ColumnRef> all = new ArrayList<SqlParser.ColumnRef>();
        SqlParser.Clause w = sb.get(SqlParser.ClauseKind.WHERE);
        if (w != null) {
            SqlParser.findColumnRefs(w.cond, all);
        }
        SqlParser.Clause f = sb.get(SqlParser.ClauseKind.FROM);
        if (f != null) {
            for (SqlParser.FromItem fi : f.from) {
                if (fi.on != null) {
                    SqlParser.findColumnRefs(fi.on, all);
                }
            }
        }
        List<SqlParser.ColumnRef> res = new ArrayList<SqlParser.ColumnRef>();
        for (SqlParser.ColumnRef r : all) {
            if (r.qualifier != null && findSource(sb, r.qualifier) == null) {
                res.add(r);
            }
        }
        return res;
    }

    /**
     * 식(서브쿼리 안은 빼고)의 COUNT 호출 종류: 0 없음, 1 COUNT(컬럼), 2 COUNT(*)·COUNT(1) 처럼 컬럼 없이 행만 세는 것
     */
    private static int countKind(SqlParser.Expr e) {
        int k = 0;
        if (e == null) {
            return 0;
        }
        for (SqlParser.Node n : e.parts) {
            if (n instanceof SqlParser.GroupNode) {
                SqlParser.GroupNode g = (SqlParser.GroupNode) n;
                if (g.query != null) {
                    continue;
                }
                if (g.functionCall && "COUNT".equalsIgnoreCase(g.functionName)) {
                    List<SqlParser.ColumnRef> refs = new ArrayList<SqlParser.ColumnRef>();
                    for (SqlParser.Expr a : g.args) {
                        SqlParser.findColumnRefs(a, refs);
                    }
                    k = Math.max(k, refs.isEmpty() ? 2 : 1);
                }
                for (SqlParser.Expr a : g.args) {
                    k = Math.max(k, countKind(a));
                }
            } else if (n instanceof SqlParser.CaseNode) {
                SqlParser.CaseNode c = (SqlParser.CaseNode) n;
                k = Math.max(k, countKind(c.subject));
                for (SqlParser.When w : c.whens) {
                    k = Math.max(k, Math.max(countKind(w.cond), countKind(w.result)));
                }
                k = Math.max(k, countKind(c.elseExpr));
            }
        }
        return k;
    }

    /**
     * 건수를 정하는 행의 출처: 아우터 조인으로 붙은 쪽을 뺀 FROM 항목. 인라인 뷰·WITH절이면 그 안으로 들어가
     * 조건(WHERE·조인·GROUP BY)을 영향 조건에 넣고, 테이블이면 (행만 셀 때) "테이블 (행 건수)" 를 원천으로 넣는다.
     */
    private void rowSources(Trace t, SqlParser.SelectBlock blk, Ctx ctx, String origin, String parentLoc,
                            Map<SqlParser.SelectBlock, Boolean> seen, int level) {
        if (level > 20 || seen.put(blk, Boolean.TRUE) != null) {
            return;
        }
        SqlParser.Clause f = blk.get(SqlParser.ClauseKind.FROM);
        if (f == null) {
            return;
        }
        for (SqlParser.FromItem fi : f.from) {
            String jt = fi.isJoin() ? fi.joinText() : "";
            if (jt.startsWith("LEFT") || jt.startsWith("RIGHT") || jt.startsWith("FULL")) {
                continue; // 아우터 조인으로 붙은 쪽은 기준 행을 줄이지 않는다
            }
            SqlParser.QueryNode q = null;
            String loc = null;
            if (fi.kind == SqlParser.FromKind.SUBQUERY && fi.subquery != null) {
                q = fi.subquery;
                String name = fi.refName();
                loc = name == null ? unnamedLoc(parentLoc) : "[\uC778\uB77C\uC778 \uBDF0 " + name + "]";
            } else if (fi.kind == SqlParser.FromKind.TABLE && ctx != null && ctx.ctes.containsKey(fi.tableName)) {
                q = ctx.ctes.get(fi.tableName).body.query;
                loc = "[WITH\uC808 " + fi.tableName + "]";
            } else if (fi.kind == SqlParser.FromKind.TABLE && fi.tableName != null) {
                if (origin != null && !"DUAL".equalsIgnoreCase(fi.tableName) && !fi.tableName.toUpperCase(Locale.ROOT).endsWith(".DUAL")) {
                    t.origins.add(fi.tableName + origin);
                }
                continue;
            }
            if (q == null) {
                continue;
            }
            Ctx sub = new Ctx(ctx);
            addCtes(sub, q);
            List<SqlParser.SelectBlock> bs = new ArrayList<SqlParser.SelectBlock>();
            flatten(q, bs);
            for (int i = 0; i < bs.size(); i++) {
                SqlParser.SelectBlock b = bs.get(i);
                if (!onPath(t, b)) {
                    Visit v = new Visit();
                    v.block = b;
                    v.location = bs.size() > 1 ? "[" + strip(loc) + " / UNION \uBE14\uB85D " + (i + 1) + "]" : loc;
                    v.trivial = true;
                    v.inScalar = scalarDepth > 0;
                    t.rowVisits.add(v);
                }
                Ctx c = new Ctx(sub);
                c.block = b;
                rowSources(t, b, c, origin, bs.size() > 1 ? "[" + strip(loc) + " / UNION \uBE14\uB85D " + (i + 1) + "]" : loc, seen, level + 1);
            }
        }
    }

    /** 별칭 없는 인라인 뷰 위치: 맨 바깥이면 그대로, 안쪽이면 바깥 위치를 앞에 붙여 구분 */
    private static String unnamedLoc(String parentLoc) {
        String base = "\uC778\uB77C\uC778 \uBDF0(\uBCC4\uCE6D \uC5C6\uC74C)";
        if (parentLoc == null || parentLoc.equals("[\uBA54\uC778 \uCFFC\uB9AC]")) {
            return "[" + base + "]";
        }
        return "[" + strip(parentLoc) + " / " + base + "]";
    }

    private static boolean onPath(Trace t, SqlParser.SelectBlock b) {
        for (Visit v : t.visits) {
            if (v.block == b) {
                return true;
            }
        }
        for (Visit v : t.rowVisits) {
            if (v.block == b) {
                return true;
            }
        }
        return false;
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
                        + (spec == null ? ", \uceec\ub7fc \uc124\uba85\uc744 \ub4f1\ub85d\ud558\uba74 \ud655\uc778 \uac00\ub2a5" : "") + ")");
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
            traceInto(t, src.subquery, column, depth + 1, name == null ? unnamedLoc(curLoc)
                    : "[\uC778\uB77C\uC778 \uBDF0 " + name + "]", sub);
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
                t.origins.add(table + "." + column + " (\uc124\uba85\uc774 \ub4f1\ub85d\ub418\uc9c0 \uc54a\uc740 \uceec\ub7fc)");
            } else {
                t.origins.add(table + "." + column + (keyDepth > 0 ? " (\uC870\uD68C \uD0A4)" : ""));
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
        v.inScalar = scalarDepth > 0;
        t.visits.add(v);
        List<SqlParser.FromItem> cands = candidates(b, column, ctx);
        if (cands.size() == 1) {
            SqlParser.FromItem src = cands.get(0);
            if (src.kind == SqlParser.FromKind.TABLE && !ctx.ctes.containsKey(src.tableName)
                    && (spec == null || !spec.hasColumn(src.tableName, column))) {
                t.origins.add("\uD655\uC778 \uBD88\uAC00 (SELECT * \uB85C \uC804\uB2EC\uB428: " + src.tableName + " \uC5D0 " + column
                        + " \uCEEC\uB7FC\uC774 \uC788\uB294\uC9C0 " + (spec == null ? "\ub4f1\ub85d\ub41c \uc124\uba85\uc774 \uc5c6\uc5b4 \ud655\uc778\ud560 \uc218 \uc5c6\uc74c" : "\ub4f1\ub85d\ub41c \uc124\uba85\uc5d0\uc11c \ucc3e\uc744 \uc218 \uc5c6\uc74c") + ")");
                return;
            }
            v.usedQualifiers.add(src.refName());
            String saved = curLoc;
            curLoc = loc;
            try {
                followSource(t, src, column, depth, ctx);
            } finally {
                curLoc = saved;
            }
        } else {
            t.origins.add("\uD655\uC778 \uBD88\uAC00 (SELECT * \uB85C \uC804\uB2EC\uB418\uC5B4 " + column + " \uC758 \uCD9C\uCC98 \uD14C\uC774\uBE14\uC744 \uC54C \uC218 \uC5C6\uC74C"
                    + (spec == null ? ", \uceec\ub7fc \uc124\uba85\uc744 \ub4f1\ub85d\ud558\uba74 \ud655\uc778 \uac00\ub2a5" : "") + ")");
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
        for (Visit v : t.rowVisits) {
            if (!blocks.containsKey(v.block)) {
                blocks.put(v.block, v);
                collectConditions(v, conds);
            }
        }
        Set<String> locs = new LinkedHashSet<String>();
        for (String[] c : conds) {
            locs.add(c[0]);
        }
        for (String[] c : conds) {
            // 위치가 한 곳뿐이면 붙이지 않는다(요구사항 예시 2). 단 스칼라 서브쿼리 안 조건은 바깥 조건으로 오해하지 않게 붙인다
            String prefix = locs.size() > 1 || c[0].indexOf(" / \uC11C\uBE0C\uCFFC\uB9AC ") >= 0 ? c[0] + " " : "";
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
        int from = out.size();
        collectConditions0(v, out);
        if (v.inScalar || v.location != null && v.location.indexOf(" / \uC11C\uBE0C\uCFFC\uB9AC ") >= 0) {
            // 스칼라 서브쿼리 안의 조인·WHERE 조건은 바깥 행을 거르지 않는다. 맞는 행이 없으면 값이 NULL 이 될 뿐이다.
            // 스칼라 서브쿼리 블록 자체인지(위치가 "… / 서브쿼리 N]" 로 끝남), 그 속 인라인 뷰인지
            // COUNT 만 하고 GROUP BY 가 없으면 맞는 행이 없어도 NULL 이 아니라 0
            boolean zero = v.item != null && countKind(v.item.expr) != 0 && v.item.expr.parts.size() == 2
                    && v.block.get(SqlParser.ClauseKind.GROUP_BY) == null;
            boolean direct = v.location != null && v.location.matches(".* / \uC11C\uBE0C\uCFFC\uB9AC \\d+\\]");
            for (int i = from; i < out.size(); i++) {
                String[] c = out.get(i);
                boolean join = c[2].startsWith("\n");
                boolean where = c[1].startsWith("WHERE ");
                if (where && c[1].toUpperCase(Locale.ROOT).indexOf("ROWNUM") >= 0) {
                    c[2] = " \u2192 \uC870\uAC74\uC5D0 \uB9DE\uB294 \uD589 \uC911 \uD55C \uAC74\uB9CC \uAC12\uC73C\uB85C \uC501\uB2C8\uB2E4(\uBC14\uAE65 \uCFFC\uB9AC\uC758 \uD589 \uC218\uB294 \uADF8\uB300\uB85C).";
                } else if ((join || where) && !direct) {
                    // 스칼라 서브쿼리 속 인라인 뷰: 값을 계산할 행만 거른다
                    c[2] = (join ? "\n  \u2192 " : " \u2192 ")
                            + "\uC2A4\uCE7C\uB77C \uC11C\uBE0C\uCFFC\uB9AC \uC548 \uC870\uAC74\uC774\uB77C \uBC14\uAE65 \uCFFC\uB9AC\uC758 \uD589 \uC218\uB294 \uBC14\uB00C\uC9C0 \uC54A\uACE0, \uC774 \uAC12\uC744 \uACC4\uC0B0\uD560 \uD589\uB9CC \uAC70\uB985\uB2C8\uB2E4.";
                } else if (join || where) {
                    c[2] = (join ? "\n  \u2192 " : " \u2192 ")
                            + "\uC2A4\uCE7C\uB77C \uC11C\uBE0C\uCFFC\uB9AC \uC548 \uC870\uAC74\uC774\uB77C \uBC14\uAE65 \uCFFC\uB9AC\uC758 \uD589 \uC218\uB294 \uBC14\uB00C\uC9C0 \uC54A\uC2B5\uB2C8\uB2E4. "
                            + "\uB9DE\uB294 \uD589\uC774 \uC5C6\uC73C\uBA74 \uC774 \uAC12\uC740 " + (zero ? "0\uC774" : "NULL \uC774") + " \uB429\uB2C8\uB2E4.";
                }
            }
        }
    }

    private void collectConditions0(Visit v, List<String[]> out) {
        SqlParser.SelectBlock b = v.block;
        SqlParser.Clause f = b.get(SqlParser.ClauseKind.FROM);
        Map<String, String> innerBy = new LinkedHashMap<String, String>();
        Map<String, String> inner = innerizedOuter(b, innerBy);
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
                if (jt.startsWith("LEFT") && inner.containsKey(fi.refName())) {
                    // WHERE 조건 때문에 실제로는 이너 조인 (C41)
                    note = "LEFT JOIN 이지만 WHERE 조건 '" + inner.get(fi.refName())
                            + "' 때문에 실제로는 이너 조인입니다. 짝이 없는 행은 빠집니다."
                            + (used ? innerNvlNote(v, fi.refName()) : "");
                } else if (jt.startsWith("LEFT") || jt.startsWith("RIGHT") || jt.startsWith("FULL")) {
                    boolean nullable = jt.startsWith("LEFT") || jt.startsWith("FULL");
                    if (used && nullable) {
                        note = "\uC870\uC778 \uC870\uAC74\uC5D0 \uB9DE\uB294 " + name + " \uD589\uC774 \uC5C6\uC73C\uBA74 " + name + " \uCABD \uAC12\uC774 NULL\uC774 \uB429\uB2C8\uB2E4."
                                + nvlNote(v, fi.refName());
                    } else if (!used && jt.startsWith("LEFT")) {
                        // \uAC12\uC5D0 \uC4F0\uC774\uC9C0 \uC54A\uB294 LEFT JOIN: \uD589\uC744 \uBE7C\uC9C0 \uC54A\uB294\uB2E4. \uC9DD\uC774 \uC5EC\uB7EC \uAC74\uC774\uBA74 \uD589\uC774 \uB298 \uBFD0\uC774\uB2E4
                        note = "\uC774 \uAC12\uC5D0\uB294 \uC4F0\uC774\uC9C0 \uC54A\uB294 \uC544\uC6B0\uD130 \uC870\uC778\uC785\uB2C8\uB2E4. \uD589\uC744 \uBE7C\uC9C0\uB294 \uC54A\uC9C0\uB9CC, \uC9DD\uC774 \uC5EC\uB7EC \uAC74\uC774\uBA74 \uD589\uC774 \uB298\uC5B4 \uD569\uACC4\u00B7\uAC74\uC218\uAC00 \uB2EC\uB77C\uC9C8 \uC218 \uC788\uC2B5\uB2C8\uB2E4.";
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
                        String note = whereNote(p, v, inner);
                        String q = innerBy.get(exprFmt.renderExprText(p));
                        if (q != null) {
                            note += isAnsiLeft(b, q)
                                    ? " WHERE \uc870\uac74\uc774\ub77c " + q + " \uc9dd\uc774 \uc5c6\ub294 \ud589\ub3c4 \uc5ec\uae30\uc11c \ube60\uc9d1\ub2c8\ub2e4."
                                    : " (+) \uac00 \uc5c6\uc5b4 " + q + " \uc9dd\uc774 \uc5c6\ub294 \ud589\ub3c4 \uc5ec\uae30\uc11c \ube60\uc9d1\ub2c8\ub2e4.";
                        }
                        out.add(new String[]{v.location, "WHERE " + exprFmt.renderExprText(p), " \u2192 " + note});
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

    /**
     * (+)·LEFT JOIN 으로 NULL 이 될 수 있는 별칭 중, (+) 없는 WHERE 최상위 AND 조건 때문에
     * 짝 없는 행이 빠져 실제로는 이너 조인이 된 것 (SqlAnalyzer '(+) 누락' 위험과 같은 기준).
     * 결과: 별칭 → 그 조건 글. byCond 에는 조건 글 → 별칭.
     */
    private Map<String, String> innerizedOuter(SqlParser.SelectBlock b, Map<String, String> byCond) {
        Map<String, String> res = new LinkedHashMap<String, String>();
        SqlParser.Clause w = b.get(SqlParser.ClauseKind.WHERE);
        if (w == null) {
            return res;
        }
        List<SqlParser.Expr> preds = topLevelAnd(w.cond);
        Set<String> outerQ = new LinkedHashSet<String>();
        for (SqlParser.Expr p : preds) {
            List<SqlParser.ColumnRef> refs = new ArrayList<SqlParser.ColumnRef>();
            SqlParser.findColumnRefs(p, refs);
            for (SqlParser.ColumnRef r : refs) {
                if (r.outerJoinMark && r.qualifier != null) {
                    outerQ.add(r.qualifier);
                }
            }
        }
        SqlParser.Clause f = b.get(SqlParser.ClauseKind.FROM);
        if (f != null) {
            for (SqlParser.FromItem fi : f.from) {
                if (fi.isJoin() && fi.joinText().startsWith("LEFT") && fi.refName() != null) {
                    outerQ.add(fi.refName());
                }
            }
        }
        if (outerQ.isEmpty()) {
            return res;
        }
        for (SqlParser.Expr p : preds) {
            if (isConstantPredicate(p) || SqlAnalyzer.nullSafe(p)) {
                continue;
            }
            List<SqlTokenizer.Token> ts = new ArrayList<SqlTokenizer.Token>();
            SqlParser.collectTokens(p, ts);
            boolean skip = false;
            for (SqlTokenizer.Token t : ts) {
                if (t.is("SELECT") || t.type == SqlTokenizer.Type.OUTER_JOIN) {
                    skip = true; // 서브쿼리 조건·(+) 가 붙은 조건은 판정하지 않음
                }
            }
            List<SqlParser.ColumnRef> refs = new ArrayList<SqlParser.ColumnRef>();
            SqlParser.findColumnRefs(p, refs);
            for (SqlParser.ColumnRef r : refs) {
                skip |= r.outerJoinMark;
            }
            if (skip) {
                continue;
            }
            for (SqlParser.ColumnRef r : refs) {
                if (r.qualifier != null && outerQ.contains(r.qualifier)) {
                    String text = exprFmt.renderExprText(p);
                    if (!res.containsKey(r.qualifier)) {
                        res.put(r.qualifier, text);
                    }
                    if (!byCond.containsKey(text)) {
                        byCond.put(text, r.qualifier);
                    }
                }
            }
        }
        return res;
    }

    private static boolean isAnsiLeft(SqlParser.SelectBlock b, String q) {
        SqlParser.Clause f = b.get(SqlParser.ClauseKind.FROM);
        if (f != null) {
            for (SqlParser.FromItem fi : f.from) {
                if (fi.isJoin() && fi.joinText().startsWith("LEFT") && q.equals(fi.refName())) {
                    return true;
                }
            }
        }
        return false;
    }

    /** 이너 조인이 된 쪽 값을 NVL 로 감쌌을 때: 짝이 없어 기본값이 되는 경우는 없다 */
    private String innerNvlNote(Visit v, String qualifier) {
        String d = nvlDefault(v, qualifier);
        return d == null ? "" : " 짝이 없어서 " + d + "이 되는 경우는 생기지 않습니다.";
    }

    private String whereNote(SqlParser.Expr p, Visit v, Map<String, String> inner) {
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
            if (outerQual != null && inner.containsKey(outerQual)) {
                // (+) 없는 다른 조건 때문에 실제로는 이너 조인 (C41)
                return "아우터 조인(+)으로 적었지만 조건 '" + inner.get(outerQual)
                        + "' 에 (+) 가 없어 실제로는 일반(이너) 조인입니다. "
                        + outerQual + " 짝이 없는 행은 빠집니다."
                        + (used ? innerNvlNote(v, outerQual) : "");
            }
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
            // NOT IN \u00B7 NOT EXISTS \uB294 \uBC18\uB300\uB2E4: \uC11C\uBE0C\uCFFC\uB9AC\uC5D0 \uB098\uC624\uB294 \uD589\uC774 \uBE60\uC9C4\uB2E4
            int at = 0;
            while (at < ts.size() && !ts.get(at).is("SELECT")) {
                at++;
            }
            int k = at - 1;
            while (k >= 0 && "(".equals(ts.get(k).text)) {
                k--;
            }
            boolean not = k >= 1 && ts.get(k - 1).is("NOT");
            if (k >= 0 && ts.get(k).is("IN")) {
                return not ? "\uC11C\uBE0C\uCFFC\uB9AC \uACB0\uACFC\uC5D0 \uC5C6\uB294 \uD589\uB9CC \uB0A8\uC2B5\uB2C8\uB2E4." : "\uC11C\uBE0C\uCFFC\uB9AC \uACB0\uACFC\uC5D0 \uC788\uB294 \uD589\uB9CC \uB0A8\uC2B5\uB2C8\uB2E4.";
            }
            if (k >= 0 && ts.get(k).is("EXISTS")) {
                return not ? "\uC11C\uBE0C\uCFFC\uB9AC\uC5D0 \uB9DE\uB294 \uD589\uC774 \uC5C6\uC744 \uB54C\uB9CC \uB0A8\uC2B5\uB2C8\uB2E4." : "\uC11C\uBE0C\uCFFC\uB9AC\uC5D0 \uB9DE\uB294 \uD589\uC774 \uC788\uC744 \uB54C\uB9CC \uB0A8\uC2B5\uB2C8\uB2E4.";
            }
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
        String[] fd = nvlCall(v, qualifier);
        if (fd == null) {
            return "";
        }
        return " 이때 " + fd[0] + "에 의해 " + fd[1] + ro(fd[1]) + " 처리됩니다.";
    }

    private String nvlDefault(Visit v, String qualifier) {
        String[] fd = nvlCall(v, qualifier);
        return fd == null ? null : fd[1];
    }

    /** 추적 식에서 해당 별칭 컬럼을 NVL·COALESCE 로 감쌌다면 {함수 이름, 기본값 글} */
    private String[] nvlCall(Visit v, String qualifier) {
        if (v.item == null) {
            return null;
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
                        return new String[]{fn, exprFmt.renderExprText(g.args.get(1))};
                    }
                }
            }
        }
        return null;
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
                        || (t.type == SqlTokenizer.Type.WORD && SqlParser.KEYWORDS.contains(t.upper()) && i == ps.size() - 1)) {
                    // 별칭 자리(TIME.COL 의 TIME)는 키워드 낱말이어도 된다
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
