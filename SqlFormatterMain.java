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
        public String text;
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
                    traceNote = "※ iBatis 동적 조건은 모두 참(태그 내용이 모두 포함)이라고 가정하고 추적했습니다.";
                } else {
                    traceNote = "※ 동적 태그를 펼친 SQL 을 해석할 수 없어 컬럼 추적을 하지 못했습니다(확인 불가).";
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
                    sb.append("대상 컬럼: ").append(col.toUpperCase()).append('\n')
                            .append("컬럼 추적은 SELECT 문에서만 할 수 있습니다.\n");
                } else {
                    sb.append(lin.trace(traceTarget, col).toText());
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
        StringBuilder out = new StringBuilder();
        out.append("입력 쿼리 유형: ").append(rep.ibatis ? "iBatis" : "Oracle SQL").append('\n');
        out.append("오류 감지 결과:\n");
        boolean anyError = false;
        for (SqlTokenizer.Issue i : rep.issues) {
            if (!i.warning) {
                out.append("- Line ").append(i.line).append(", Column ").append(i.col).append(": ").append(i.message).append('\n');
                anyError = true;
            }
        }
        if (!anyError) {
            out.append("- 오류 없음\n");
        }
        for (SqlTokenizer.Issue i : rep.issues) {
            if (i.warning) {
                out.append("- [경고] Line ").append(i.line).append(", Column ").append(i.col).append(": ").append(i.message).append('\n');
            }
        }
        // 6. 동일성 검증 실패 경고 (성공하면 따로 표시하지 않는다)
        for (String w : rep.warnings) {
            out.append("- [경고] ").append(w).append('\n');
        }
        if (rep.hasErrors) {
            out.append("포매팅 결과:\n(오류가 있어 포매팅하지 않았습니다. 위 위치를 수정한 뒤 다시 실행하세요.)\n");
            rep.text = out.toString();
            return rep;
        }
        out.append("포매팅 결과:\n").append(rep.formatted).append('\n');
        for (String t : rep.traces) {
            out.append("\n[컬럼 추적 결과]\n").append(t);
        }
        rep.text = out.toString();
        return rep;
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
        System.out.println("사용법: java SqlFormatterMain [-spec 명세.csv] [-trace 컬럼명]... [-encoding UTF-8] [-o 결과파일] [SQL파일]");
        System.out.println("  SQL 파일을 주지 않으면 표준 입력에서 읽습니다.");
        System.out.println("  명세 형식: 테이블,컬럼,설명 (CSV/TSV/공백). 테이블 설명은 컬럼을 비웁니다: EMP,,사원");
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
            if (s.length() > 0 && s.charAt(0) == '﻿') {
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
