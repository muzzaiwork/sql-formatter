import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStreamWriter;
import java.io.PrintStream;
import java.io.Writer;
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
 * 사용법:
 *   java -Dfile.encoding=UTF-8 SqlMateMain [-spec 명세파일] [-trace 컬럼]... [-encoding UTF-8] [-o 출력파일] [SQL파일]
 *   SQL 파일을 주지 않으면 표준 입력에서 읽는다.
 *
 * 컴파일(전체):
 *   javac -encoding UTF-8 -d classes *.java
 */
public class SqlMateMain {

    /** 처리 결과 (테스트에서 내용을 확인할 수 있도록 나눠 둔다) */
    public static class Report {
        public boolean ibatis;
        public boolean hasErrors;
        public boolean verified;
        public String formatted;
        public final List<SqlTokenizer.Issue> issues = new ArrayList<SqlTokenizer.Issue>();
        public final List<String> warnings = new ArrayList<String>();
        public final List<String> traces = new ArrayList<String>();
        public final List<String> traceExtracts = new ArrayList<String>(); // 축약 쿼리(영향 요소만 남긴 쿼리)만 — GUI 결과 창용
        public String text;   // 전체(로그 + 포매팅 결과 + 추적) 합본 — 콘솔/CLI 용
        public String log;     // 로그 부분만(입력 유형, 오류/경고, 검증 상태) — GUI 가 결과 쿼리와 분리해 표시
        String issueLog = "";   // 로그 중 오류·경고 목록 부분 (스키마를 붙여 정렬할 때 원문 기준 목록으로 바꿔 넣는다)
        /** 구조·조인 분석 (오류가 없을 때만). iBatis 는 펼친 SQL 을 정렬 결과와 짝지어 행 번호를 채운다 */
        public SqlAnalyzer.Result analysis;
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
    public static Report process(String input, TableSpec spec, List<String> traceColumns, boolean addSchema) {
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
            note = "\uC2A4\uD0A4\uB9C8 \uBD99\uC784(\uBA85\uC138 \uAE30\uC900): " + summarize(changes) + "\n";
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

    /** "TB_ACCT \u2192 BIZSB.TB_ACCT (2\uacf3), ..." */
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
                SqlParser p = new SqlParser(SqlTokenizer.tokenize(expanded));
                List<SqlParser.Statement> sts = p.parseStatements();
                if (!p.hasErrors() && !sts.isEmpty()) {
                    traceTarget = sts.get(0);
                    traceNote = "\u203B iBatis \uB3D9\uC801 \uC870\uAC74\uC740 \uBAA8\uB450 \uCC38(\uD0DC\uADF8 \uB0B4\uC6A9\uC774 \uBAA8\uB450 \uD3EC\uD568)\uC774\uB77C\uACE0 \uAC00\uC815\uD558\uACE0 \uCD94\uC801\uD588\uC2B5\uB2C8\uB2E4.";
                } else {
                    traceNote = "\u203B \uB3D9\uC801 \uD0DC\uADF8\uB97C \uD3BC\uCE5C SQL \uC744 \uD574\uC11D\uD560 \uC218 \uC5C6\uC5B4 \uCEEC\uB7FC \uCD94\uC801\uC744 \uD558\uC9C0 \uBABB\uD588\uC2B5\uB2C8\uB2E4(\uD655\uC778 \uBD88\uAC00).";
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
            for (SqlParser.Statement st : r.statements) {
                if (st.query != null) {
                    traceTarget = st;
                    break;
                }
            }
        }

        // 5. 컬럼 추적
        if (!rep.hasErrors && traceColumns != null) {
            SqlLineage lin = new SqlLineage(spec);
            for (String col : traceColumns) {
                StringBuilder sb = new StringBuilder();
                if (traceNote != null) {
                    sb.append(traceNote).append('\n');
                }
                if (traceTarget == null) {
                    sb.append("\uB300\uC0C1 \uCEEC\uB7FC: ").append(col.toUpperCase()).append('\n')
                            .append("\uCEEC\uB7FC \uCD94\uC801\uC740 SELECT \uBB38\uC5D0\uC11C\uB9CC \uD560 \uC218 \uC788\uC2B5\uB2C8\uB2E4.\n");
                } else {
                    SqlLineage.Result res;
                    try {
                        res = lin.trace(traceTarget, col);
                    } catch (RuntimeException e) {
                        // 추적 내부 오류가 포매팅 결과까지 막지 않도록 이 컬럼만 '확인 불가'로 둔다
                        res = new SqlLineage.Result();
                        res.target = col.toUpperCase();
                        res.message = "\uCEEC\uB7FC \uCD94\uC801 \uC911 \uB0B4\uBD80 \uC624\uB958\uAC00 \uC788\uC5B4 \uCD94\uC801\uD558\uC9C0 \uBABB\uD588\uC2B5\uB2C8\uB2E4(\uD655\uC778 \uBD88\uAC00). \uD3EC\uB9E4\uD305 \uACB0\uACFC\uB294 \uC815\uC0C1\uC785\uB2C8\uB2E4. (" + e + ")";
                    }
                    sb.append(res.toText());
                    String ex = res.extractsOnly();
                    if (ex != null && !ex.trim().isEmpty()) {
                        rep.traceExtracts.add("-- \uCD94\uC801 \uCEEC\uB7FC: " + col.toUpperCase() + "\n"
                                + (rep.ibatis ? "-- iBatis \ub3d9\uc801 \uc870\uac74\uc740 \ubaa8\ub450 \ucc38(\ud0dc\uadf8 \ub0b4\uc6a9\uc774 \ubaa8\ub450 \ud3ec\ud568)\uc774\ub77c\uace0 \uac00\uc815\ud588\uc2b5\ub2c8\ub2e4.\n" : "")
                                + (rep.ibatis && twinNote ? "-- \ub2e8, \ub3d9\uc2dc\uc5d0 \ucc38\uc77c \uc218 \uc5c6\ub294 \ud0dc\uadf8(isEmpty/isNotEmpty, \uac12\uc774 \ub2e4\ub978 isEqual)\ub294 \ud55c\ucabd(\uac12\uc774 \uc788\ub294 \ucabd\u00b7\ucc98\uc74c \uac12)\ub9cc \ub123\uc5c8\uc2b5\ub2c8\ub2e4.\n" : "") + ex);
                    }
                }
                rep.traces.add(sb.toString());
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
        // 여기까지(입력 유형 + 오류/경고 목록)가 CLI 출력과 공통인 부분.
        // 검증 상태 요약(아래 → 줄)은 GUI 로그 창에만 넣고, CLI(rep.text)에는 넣지 않아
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

        // CLI/콘솔용 통합 출력: 공통 머리말 + 포매팅 결과 + 컬럼 추적 (검증 상태 요약 줄은 제외)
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
    // CLI
    // =====================================================================

    public static void main(String[] args) throws IOException {
        String specFile = null, outFile = null, inFile = null, enc = "UTF-8";
        List<String> traces = new ArrayList<String>();
        boolean analyze = false;
        boolean skeleton = false;
        boolean schema = false;
        for (int i = 0; i < args.length; i++) {
            String a = args[i];
            if (a.equals("-analyze")) {
                analyze = true;
            } else if (a.equals("-skeleton")) {
                skeleton = true;
            } else if (a.equals("-hoist")) {
                SqlFormatter.defaultHoistComments = true;
            } else if (a.equals("-compact")) {
                SqlFormatter.defaultCompactExpr = true;
            } else if (a.equals("-left")) {
                SqlFormatter.defaultLeftKeywords = true;
            } else if (a.equals("-schema")) {
                schema = true;
            } else if (a.equals("-spec") && i + 1 < args.length) {
                specFile = args[++i];
            } else if (a.equals("-trace") && i + 1 < args.length) {
                traces.add(args[++i]);
            } else if (a.equals("-encoding") && i + 1 < args.length) {
                enc = args[++i];
            } else if (a.equals("-o") && i + 1 < args.length) {
                outFile = args[++i];
            } else if (a.equals("-h") || a.equals("-help") || a.equals("--help")) {
                usage();
                return;
            } else {
                inFile = a;
            }
        }
        String input = inFile == null ? readAll(System.in, enc) : readAll(new FileInputStream(inFile), enc);
        TableSpec spec = specFile == null ? null : TableSpec.fromFile(new File(specFile), enc);
        Report rep = process(input, spec, traces, schema);
        if (skeleton && rep.analysis != null) {
            rep.text = rep.text + "\n[\ucffc\ub9ac \ud2b8\ub9ac]\n" + rep.analysis.skeleton.toTree();
        }
        if (analyze && rep.analysis != null) {
            rep.text = rep.text + "\n[\uAD6C\uC870\u00B7\uC870\uC778 \uBD84\uC11D]\n" + rep.analysis.toText();
        }
        if (outFile != null) {
            Writer w = new OutputStreamWriter(new FileOutputStream(outFile), enc);
            try {
                w.write(rep.text);
            } finally {
                w.close();
            }
        } else {
            // 콘솔 출력은 JVM 기본 인코딩을 따른다 (윈도우 콘솔이면 -Dfile.encoding=MS949 또는 chcp 65001 참고)
            PrintStream ps = System.out;
            ps.print(rep.text);
            ps.flush();
        }
        if (rep.hasErrors) {
            System.exit(2);
        }
    }

    private static void usage() {
        System.out.println("\uC0AC\uC6A9\uBC95: java SqlMateMain [-spec \uBA85\uC138.csv] [-trace \uCEEC\uB7FC\uBA85]... [-analyze] [-skeleton] [-schema] [-left] [-hoist] [-compact] [-encoding UTF-8] [-o \uACB0\uACFC\uD30C\uC77C] [SQL\uD30C\uC77C]");
        System.out.println("  -analyze : \uAD6C\uC870 \uAC1C\uC694\u00B7\uC870\uC778 \uC694\uC57D\u00B7\uC870\uC778 \uC704\uD5D8\uC744 \uB4A4\uC5D0 \uBD99\uC785\uB2C8\uB2E4.");
        System.out.println("  -skeleton: \ucffc\ub9ac \ud2b8\ub9ac(SELECT\u00b7FROM/JOIN\u00b7WHERE\u00b7\ud558\uc704 \ucffc\ub9ac)\ub97c \ud2b8\ub9ac\ub85c \ub4a4\uc5d0 \ubd99\uc785\ub2c8\ub2e4.");
        System.out.println("  -hoist   : \ud56d\ubaa9 \uc55e\ub4a4 \uc8fc\uc11d\uc744 \uadf8 \ud56d\ubaa9 \uc704 \uc904\ub85c \uc62e\uae41\ub2c8\ub2e4(\uc8fc\uc11d \ub0b4\uc6a9\uc740 \uadf8\ub300\ub85c).");
        System.out.println("  -compact : \uae34 \uc2dd \uc77d\uae30 \uc27d\uac8c(\uc9e7\uc740 \uc11c\ube0c\ucffc\ub9ac \ud55c \uc904, \uae34 CASE \ub294 THEN \uc744 \ub2e4\uc74c \uc904\ub85c, \uae34 WHEN \uc870\uac74\uc740 AND/OR \ub9c8\ub2e4 \uc904\ubc14\uafc8).");
        System.out.println("  -left    : SELECT/FROM/WHERE/JOIN \ud0a4\uc6cc\ub4dc\ub97c \uc67c\ucabd \ub05d\uc5d0 \ub9de\ucda5\ub2c8\ub2e4(\uae30\ubcf8\uc740 \ud0a4\uc6cc\ub4dc \ub05d\uc744 \ub9de\ucd94\ub294 \uc624\ub978\ucabd \uc815\ub82c).");
        System.out.println("  -schema  : \uBA85\uC138\uC5D0 SCHEMA.TABLE \uB85C \uC801\uD78C \uD14C\uC774\uBE14\uC740 \uCFFC\uB9AC\uC758 \uD14C\uC774\uBE14\uBA85 \uC55E\uC5D0 \uC2A4\uD0A4\uB9C8\uB97C \uBD99\uC785\uB2C8\uB2E4.");
        System.out.println("  SQL \uD30C\uC77C\uC744 \uC8FC\uC9C0 \uC54A\uC73C\uBA74 \uD45C\uC900 \uC785\uB825\uC5D0\uC11C \uC77D\uC2B5\uB2C8\uB2E4.");
        System.out.println("  \uBA85\uC138 \uD615\uC2DD: \uD14C\uC774\uBE14,\uCEEC\uB7FC,\uC124\uBA85 (CSV/TSV/\uACF5\uBC31). \uD14C\uC774\uBE14 \uC124\uBA85\uC740 \uCEEC\uB7FC\uC744 \uBE44\uC6C1\uB2C8\uB2E4: EMP,,\uC0AC\uC6D0");
    }

    static String readAll(InputStream in, String enc) throws IOException {
        try {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                bo.write(buf, 0, n);
            }
            String s = new String(bo.toByteArray(), enc);
            if (s.length() > 0 && s.charAt(0) == 0xFEFF) {
                s = s.substring(1);
            }
            return s;
        } finally {
            if (in != System.in) {
                in.close();
            }
        }
    }
}
