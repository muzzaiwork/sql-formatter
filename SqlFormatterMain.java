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
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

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
 *   java -Dfile.encoding=UTF-8 SqlFormatterMain [-spec 명세파일] [-trace 컬럼]... [-encoding UTF-8] [-o 출력파일] [SQL파일]
 *   SQL 파일을 주지 않으면 표준 입력에서 읽는다.
 *
 * 컴파일(전체):
 *   javac -encoding UTF-8 -d classes *.java
 */
public class SqlFormatterMain {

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
    }

    public static Report process(String input, TableSpec spec, List<String> traceColumns) {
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

        // 2~4, 6. 오류 감지 → 포매팅(+명세 주석) → 동일성 검증
        if (rep.ibatis) {
            IbatisFormatter ib = new IbatisFormatter(fmt);
            IbatisFormatter.Result r = ib.format(input);
            rep.issues.addAll(r.issues);
            rep.warnings.addAll(r.warnings);
            rep.hasErrors = r.hasErrors;
            rep.verified = r.verified;
            rep.formatted = r.output;
            if (!rep.hasErrors && traceColumns != null && !traceColumns.isEmpty()) {
                String expanded = IbatisFormatter.expandAll(r.root);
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
                    SqlLineage.Result res = lin.trace(traceTarget, col);
                    sb.append(res.toText());
                    String ex = res.extractsOnly();
                    if (ex != null && !ex.trim().isEmpty()) {
                        rep.traceExtracts.add("-- \uCD94\uC801 \uCEEC\uB7FC: " + col.toUpperCase() + "\n" + ex);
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
        // \uB85C\uADF8(\uC785\uB825 \uC720\uD615\u00B7\uC624\uB958\u00B7\uACBD\uACE0\u00B7\uAC80\uC99D \uC0C1\uD0DC)\uC640 \uD3EC\uB9E4\uD305 \uACB0\uACFC\uB97C \uB530\uB85C \uC870\uB9BD\uD55C\uB2E4.
        // GUI \uB294 rep.log \uB97C \uB85C\uADF8 \uCC3D\uC5D0, \uACB0\uACFC \uCFFC\uB9AC\uB97C \uACB0\uACFC \uCC3D\uC5D0 \uB098\uB220 \uB744\uC6B4\uB2E4.
        StringBuilder log = new StringBuilder();
        log.append("\uC785\uB825 \uCFFC\uB9AC \uC720\uD615: ").append(rep.ibatis ? "iBatis" : "Oracle SQL").append('\n');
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
        // 6. 동일성 검증 실패 경고 (성공하면 따로 표시하지 않는다)
        for (String w : rep.warnings) {
            log.append("- [\uACBD\uACE0] ").append(w).append('\n');
        }
        // \uC5EC\uAE30\uAE4C\uC9C0(\uC785\uB825 \uC720\uD615 + \uC624\uB958/\uACBD\uACE0 \uBAA9\uB85D)\uAC00 CLI \uCD9C\uB825\uACFC \uACF5\uD1B5\uC778 \uBD80\uBD84.
        // \uAC80\uC99D \uC0C1\uD0DC \uC694\uC57D(\uC544\uB798 \u2192 \uC904)\uC740 GUI \uB85C\uADF8 \uCC3D\uC5D0\uB9CC \uB123\uACE0, CLI(rep.text)\uC5D0\uB294 \uB123\uC9C0 \uC54A\uC544
        // \uC694\uAD6C\uC0AC\uD56D \uBB38\uC11C\uC758 \uCD9C\uB825 \uD615\uC2DD\uC744 \uADF8\uB300\uB85C \uC720\uC9C0\uD55C\uB2E4.
        String commonStr = log.toString();
        // \uAC80\uC99D \uC0C1\uD0DC \uD55C \uC904 \uC694\uC57D
        if (rep.hasErrors) {
            log.append("\u2192 \uC624\uB958\uAC00 \uC788\uC5B4 \uD3EC\uB9E4\uD305\uD558\uC9C0 \uC54A\uC558\uC2B5\uB2C8\uB2E4. \uC704 \uC704\uCE58\uB97C \uC218\uC815\uD55C \uB4A4 \uB2E4\uC2DC \uC2E4\uD589\uD558\uC138\uC694.\n");
        } else if (!rep.verified) {
            log.append("\u2192 \uC815\uB82C \uC804\uD6C4 \uD1A0\uD070\uC774 \uB2EC\uB77C \uC6D0\uBCF8\uC744 \uADF8\uB300\uB85C \uB450\uC5C8\uC2B5\uB2C8\uB2E4.\n");
        } else {
            log.append("\u2192 \uB3D9\uC77C\uC131 \uAC80\uC99D \uD1B5\uACFC (\uACF5\uBC31\u00B7\uC904\uBC14\uAEC8\uC744 \uBE80 \uD1A0\uD070\uC774 \uC6D0\uBCF8\uACFC \uAC19\uC2B5\uB2C8\uB2E4).\n");
        }
        rep.log = log.toString();

        // CLI/\uCF58\uC194\uC6A9 \uD1B5\uD569 \uCD9C\uB825: \uACF5\uD1B5 \uBA38\uB9AC\uB9D0 + \uD3EC\uB9E4\uD305 \uACB0\uACFC + \uCEEC\uB7FC \uCD94\uC801 (\uAC80\uC99D \uC0C1\uD0DC \uC694\uC57D \uC904\uC740 \uC81C\uC678)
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
        String prefix = start > 0 ? "... " : "";
        String suffix = end < text.length() ? " ..." : "";
        // 탭은 폭이 들쭉날쭉하므로 공백으로 바꿔 ^ 위치가 맞게 한다.
        String body = text.substring(start, end).replace('\t', ' ');
        String snippet = prefix + body + suffix;
        int caret = prefix.length() + (idx - start);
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
        for (int i = 0; i < args.length; i++) {
            String a = args[i];
            if (a.equals("-spec") && i + 1 < args.length) {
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
        Report rep = process(input, spec, traces);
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
        System.out.println("\uC0AC\uC6A9\uBC95: java SqlFormatterMain [-spec \uBA85\uC138.csv] [-trace \uCEEC\uB7FC\uBA85]... [-encoding UTF-8] [-o \uACB0\uACFC\uD30C\uC77C] [SQL\uD30C\uC77C]");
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
