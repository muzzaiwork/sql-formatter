import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 3단계: Formatter
 *
 * Parser 가 만든 AST 를 따라 줄바꿈/들여쓰기를 한다. 토큰 자체는 하나도 만들거나 버리지 않고,
 * 원래 토큰을 순서대로 다시 쓰기만 한다. (WORD/NUMBER 만 대문자로 표시)
 *
 * 정렬 규칙 (기준 열 b = SELECT 가 시작하는 열)
 *  - 절 키워드는 b+6 열에서 끝나도록 오른쪽 정렬: "SELECT", "  FROM", " WHERE", "   AND", "    ON"
 *  - 목록은 콤마 앞(leading comma) 스타일: "     , "
 *  - JOIN 은 FROM 과 같은 열, ON/AND 는 키워드 오른쪽 정렬
 *  - 같은 조건 블록 안에서 비교 연산자(=, >=, LIKE, IN ...) 위치를 세로로 맞춤
 *  - SELECT 목록의 별칭(AS)을 세로로 맞춤
 *  - 서브쿼리/인라인 뷰는 여는 괄호 다음 열을 새 기준 열로 삼아 한 단계씩 들어감
 *  - WITH 블록은 이름을 0열(기준 열)에 두고 블록 사이에 빈 줄
 *  - UNION/UNION ALL/MINUS/INTERSECT 앞뒤로 빈 줄
 *  - CASE: WHEN/ELSE 는 같은 열, END 는 CASE 와 같은 열, THEN 세로 정렬
 *  - 함수가 3단계 이상 중첩되거나 120자를 넘으면 인자 단위 줄바꿈
 *
 * 포매팅 후 공백을 뺀 토큰 목록을 원본과 비교해서 다르면 원본을 그대로 돌려주고 경고한다.
 *
 * 컴파일: javac -encoding UTF-8 SqlTokenizer.java SqlParser.java TableSpec.java SqlFormatter.java
 */
public class SqlFormatter {

    // =====================================================================
    // 옵션 / 결과
    // =====================================================================

    public static class Options {
        public int maxWidth = 120;
        public int funcNestBreak = 3;
        public TableSpec spec;                 // 있으면 테이블/컬럼 옆에 -- 설명 주석
        public boolean abbreviateInlineViews;  // 컬럼 추적 발췌용: FROM 의 인라인 뷰를 (...) 로 줄임
        /** 절 키워드 왼쪽 정렬: SELECT/FROM/WHERE/JOIN 을 왼쪽 끝에 두고 내용은 같은 열(b+7)에서 시작 */
        public boolean leftKeywords = defaultLeftKeywords;
        /** 명세 설명 주석(-- 설명, -- [테이블] 설명, -- 조인: 설명, 별칭표)을 단다. 끄면 명세는 스키마·경고·추적에만 쓴다 */
        public boolean specComments = defaultSpecComments;
        /** SELECT 위 별칭표(-- 테이블: O=주문, ...)를 단다. 블록(바깥 쿼리·서브쿼리)마다 그 블록의 테이블만 */
        public boolean aliasHeader = defaultAliasHeader;
        /** 항목 앞뒤 주석(쉼표 뒤 블록 주석, 항목 끝 줄 주석 등)을 그 항목 위 줄로 올린다 */
        public boolean hoistComments = defaultHoistComments;
        /** 긴 식 읽기 쉽게: 짧은 스칼라 서브쿼리는 한 줄로, 길어진 CASE 는 THEN 을 WHEN 아래 줄로 */
        public boolean compactExpr = defaultCompactExpr;
        /** 한 줄로 둘 서브쿼리의 최대 길이 */
        public int inlineSubqueryMax = 80;
    }

    /** 새 Options 의 compactExpr 기본값 (GUI 체크박스가 바꾼다) */
    public static volatile boolean defaultCompactExpr = false;

    /** 새 Options 의 specComments 기본값 (GUI 체크박스가 바꾼다) */
    public static volatile boolean defaultSpecComments = true;
    /** 새 Options 의 aliasHeader 기본값 (GUI 선택상자가 바꾼다) */
    public static volatile boolean defaultAliasHeader = false;
    /** 새 Options 의 hoistComments 기본값 (GUI 체크박스가 바꾼다) */
    public static volatile boolean defaultHoistComments = false;

    /** 새 Options 의 leftKeywords 기본값 (GUI 체크박스가 바꾼다) */
    public static volatile boolean defaultLeftKeywords = false;

    public static class Result {
        public String output;                  // 최종 출력 (검증 실패 시 원본)
        public boolean hasErrors;              // 오류가 있어 포매팅하지 않음
        public boolean verified;               // 토큰 비교 통과
        public final List<SqlTokenizer.Issue> issues = new ArrayList<SqlTokenizer.Issue>();
        public final List<String> warnings = new ArrayList<String>();
        public List<SqlParser.Statement> statements = new ArrayList<SqlParser.Statement>();
        /** 원본 토큰 → 정렬 결과에서의 행 번호 (검증 통과 시에만, 구조·조인 분석의 줄 이동용) */
        public Map<SqlTokenizer.Token, Integer> outLines;
    }

    private final Options opt;
    /** RAW 문장을 원문 그대로 출력하기 위한 원본 문자열 */
    private String src = "";
    /** FROM 별칭 → 테이블명 범위 (명세 주석용) */
    private final Deque<Map<String, String>> scopes = new ArrayDeque<Map<String, String>>();

    public SqlFormatter() {
        this(new Options());
    }

    public SqlFormatter(Options opt) {
        this.opt = opt;
    }

    public Options getOptions() {
        return opt;
    }

    // =====================================================================
    // 진입점: 일반 Oracle SQL
    // =====================================================================

    public Result format(String sql) {
        Result r = new Result();
        SqlTokenizer tz = new SqlTokenizer(sql);
        List<SqlTokenizer.Token> toks = tz.run();
        r.issues.addAll(tz.getIssues());
        if (hasError(r.issues)) {
            r.hasErrors = true;
            r.output = sql;
            return r;
        }
        SqlParser parser = new SqlParser(toks);
        List<SqlParser.Statement> sts = parser.parseStatements();
        r.issues.addAll(parser.getIssues());
        r.statements = sts;
        if (parser.hasErrors()) {
            r.hasErrors = true;
            r.output = sql;
            return r;
        }
        if (opt.spec != null) {
            checkSpec(sts, r.issues);
        }
        src = sql;
        commentStarts = commentStarts(toks);
        Out o = new Out(0);
        for (int i = 0; i < sts.size(); i++) {
            SqlParser.Statement cur = sts.get(i);
            boolean bareSep = cur.kind == SqlParser.StmtKind.RAW && (cur.rawTokens == null || cur.rawTokens.isEmpty())
                    && cur.semicolon != null;
            if (i > 0 && !bareSep) {
                o.blank(0);
            }
            int pos = o.sb.length();
            startHeaders(true);
            renderStatement(o, cur, 0);
            applyHeaders(o, pos, 0);
        }
        String text = o.finish();
        String diff = verify(toks, text, o.annos);
        if (diff != null) {
            r.warnings.add("\uD3EC\uB9E4\uD305 \uC804\uD6C4 \uD1A0\uD070\uC774 \uB2EC\uB77C \uC6D0\uBCF8\uC744 \uADF8\uB300\uB85C \uB3CC\uB824\uC90D\uB2C8\uB2E4. (" + diff + ")");
            r.output = sql;
            r.verified = false;
        } else {
            r.output = text;
            r.verified = true;
            r.outLines = lineMap(toks, text, o.annos);
        }
        return r;
    }

    /** 검증을 통과한 결과에서 원본 토큰과 결과 토큰을 차례로 짝지어 행 번호를 얻는다 */
    private static Map<SqlTokenizer.Token, Integer> lineMap(List<SqlTokenizer.Token> original, String formatted, List<String> added) {
        List<SqlTokenizer.Token> after = new SqlTokenizer(formatted).run();
        List<String> remain = added == null ? new ArrayList<String>() : new ArrayList<String>(added);
        Map<SqlTokenizer.Token, Integer> m = new java.util.IdentityHashMap<SqlTokenizer.Token, Integer>();
        int j = 0;
        for (SqlTokenizer.Token t : after) {
            // 원문 주석과 글자가 같은 명세 설명이 있어도, 원문 차례와 맞으면 원문 것으로 본다(verify 와 같은 규칙)
            boolean origNext = j < original.size() && original.get(j).compareKey().equals(t.compareKey());
            if (!origNext && t.type == SqlTokenizer.Type.LINE_COMMENT && remain.remove(t.text)) {
                continue;
            }
            if (j >= original.size()) {
                return null;
            }
            m.put(original.get(j++), t.line);
        }
        return j == original.size() ? m : null;
    }

    /** 원본 토큰과 결과 텍스트의 토큰을 비교. 명세 주석으로 추가한 주석은 빼고 비교한다. */
    public static String verify(List<SqlTokenizer.Token> original, String formatted, List<String> addedComments) {
        List<SqlTokenizer.Token> after = new SqlTokenizer(formatted).run();
        if (addedComments != null && !addedComments.isEmpty()) {
            // 명세 설명(-- 설명)은 원문 주석과 글자가 같을 수 있다(원문에 이미 같은 설명을 적어 둔 경우).
            // 그래서 글자로 아무거나 지우지 않고, 원문 주석 순서와 차례로 맞춰 보며
            // 원문 다음 주석과 같으면 원문 것으로, 아니면 덧붙인 설명으로 본다.
            List<String> orig = new ArrayList<String>();
            for (SqlTokenizer.Token t : original) {
                if (t.isComment()) {
                    orig.add(t.compareKey());
                }
            }
            List<String> remain = new ArrayList<String>(addedComments);
            List<SqlTokenizer.Token> filtered = new ArrayList<SqlTokenizer.Token>();
            int oi = 0;
            for (SqlTokenizer.Token t : after) {
                if (t.isComment()) {
                    if (oi < orig.size() && orig.get(oi).equals(t.compareKey())) {
                        oi++;
                    } else if (t.type == SqlTokenizer.Type.LINE_COMMENT && remain.remove(t.text)) {
                        continue;
                    }
                }
                filtered.add(t);
            }
            after = filtered;
        }
        return SqlTokenizer.verifySame(original, after);
    }

    private static boolean hasError(List<SqlTokenizer.Issue> issues) {
        for (SqlTokenizer.Issue i : issues) {
            if (!i.warning) {
                return true;
            }
        }
        return false;
    }

    /** iBatis 등에서 조각/문장 하나를 기준 열 base 에 맞춰 렌더링 (src 는 RAW 출력용 원문) */
    public String renderStatementText(SqlParser.Statement st, int base, String source, List<String> annosOut) {
        return renderStatementText(st, base, source, annosOut, false);
    }

    /**
     * header 가 true 면 명세 테이블 설명을 모은 별칭표("-- 테이블: O=주문, ...")를 문장 위 줄에 붙인다.
     * (iBatis 문장 전체 정렬용. 태그 사이 조각 정렬에는 붙이지 않는다)
     */
    public String renderStatementText(SqlParser.Statement st, int base, String source, List<String> annosOut, boolean header) {
        String saveSrc = src;
        int[] saveStarts = commentStarts;
        src = source;
        // 주석 자리표: 항목 안쪽에 주석이 있는지(hoistItem 의 keepTail) 판단에 쓴다.
        // 없으면 인라인 뷰를 닫는 줄 끝 주석(") V -- 설명")까지 위로 올려 주석 순서가 바뀌고 검증에서 떨어진다
        commentStarts = source == null ? new int[0] : commentStarts(new SqlTokenizer(source).run());
        Out o = new Out(base);
        startHeaders(header);
        renderStatement(o, st, base);
        applyHeaders(o, 0, base);
        src = saveSrc;
        commentStarts = saveStarts;
        String text = o.finish();
        if (annosOut != null) {
            annosOut.addAll(o.annos);
        }
        return text;
    }

    private static String spaces(int n) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < n; i++) {
            b.append(' ');
        }
        return b.toString();
    }

    /** 컬럼 추적 발췌용: SELECT 블록 하나를 렌더링 */
    public String renderBlockText(SqlParser.SelectBlock b) {
        Out o = new Out(0);
        renderBlock(o, b, 0);
        return o.finish();
    }

    /** 식 하나를 한 줄로 렌더링 (컬럼 추적의 경로 표시용) */
    public String renderExprText(SqlParser.Expr e) {
        Options save = new Options();
        save.maxWidth = Integer.MAX_VALUE / 4;
        save.funcNestBreak = Integer.MAX_VALUE;
        SqlFormatter f = new SqlFormatter(save);
        f.singleLine = true;
        Out o = new Out(0);
        f.renderParts(o, e.parts, false);
        return o.finish().replaceAll("\\s*\\n\\s*", " ");
    }

    /** CASE 를 한 줄로 그리기 위한 내부 플래그 (경로 표시용) */
    private boolean singleLine;

    // =====================================================================
    // 출력 버퍼
    // =====================================================================

    static final char ANNO_MARK = '\u0001';
    /** 명세 설명 열 맞춤에 넣는 줄의 최대 폭. 이보다 긴 줄은 제 줄 끝에 붙여 다른 줄의 설명 열을 밀지 않는다 */
    static final int ANNO_ALIGN_MAX = 100;
    /** 설명 표식 안에서 맞춤 단위 번호와 설명을 가르는 글자 */
    static final char ANNO_SEP = '\u0002';
    /** 설명 표식 안에서 '원문 줄 끝 주석'(설명이 아니라 그대로 쓸 주석 글자)을 알리는 글자 */
    static final char ORIG_MARK = '\u0003';
    /** 줄 끝의 iBatis 태그 표식들 (IbatisFormatter 가 넣는 주석 모양 표식) */
    static final java.util.regex.Pattern TRAIL_MARKS = java.util.regex.Pattern.compile("(\\s*/\\*~[TDC]\\d+[<>{}\\[\\]]\\*/)+\\s*$");

    /** 열 위치를 추적하며 문자열을 쌓는 버퍼. 공백 정리는 직접 넣은 패딩에만 적용된다. */
    static final class Out {
        final StringBuilder sb = new StringBuilder();
        int col;
        int protect;          // 이 길이 앞(토큰 텍스트)은 공백 정리 대상이 아니다
        boolean needNl;       // 줄 주석(--) 뒤라 다음 출력 전에 줄을 바꿔야 함
        int cont;             // 강제 줄바꿈 시 들여쓰기
        boolean lineHasComment;
        String pendingAnno;   // 이 줄 끝에 붙일 명세 설명
        int pendingUnit;      // 그 설명의 열 맞춤 단위 (SELECT 목록, FROM 절, WHERE 절 ...)
        final List<String> annos = new ArrayList<String>();
        /** SELECT 블록 번호 → 그 SELECT 가 이 버퍼에 쓰인 자리 {sb 위치, 열} (서브쿼리 별칭표 자리) */
        final Map<Integer, int[]> selAt = new HashMap<Integer, int[]>();

        final int startCol;   // 첫 줄이 시작하는 열 (첫 줄 앞 공백은 호출한 쪽이 붙인다)

        Out(int startCol) {
            this.startCol = startCol;
            col = startCol;
            cont = startCol;
        }

        void raw(String s) {
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                if (c == '\n') {
                    col = 0;
                } else if (c != '\r') {
                    col += charWidth(c);
                }
            }
            sb.append(s);
        }

        /**
         * 고정폭 화면(터미널·메일·편집기)에서 한 글자가 차지하는 칸 수.
         * 한글·한자·전각 기호는 2칸, 나머지는 1칸. 서로게이트 쌍(이모지 등)은 앞 글자에서 2칸, 뒤 글자는 0칸.
         * JDK 1.8 에는 동아시아 문자 폭 API 가 없어 주요 범위만 직접 센다. 폭이 환경마다 다른 기호(①·※·○)는 1칸.
         */
        static int charWidth(char c) {
            if (c < 0x1100) {
                return 1;
            }
            if (Character.isLowSurrogate(c)) {
                return 0;
            }
            if (Character.isHighSurrogate(c)
                    || c <= 0x115F                       // 한글 자모(초성)
                    || (c >= 0x2E80 && c <= 0x303E)      // CJK 부수·문장부호
                    || (c >= 0x3041 && c <= 0x33FF)      // 가나·호환 자모·CJK 호환
                    || (c >= 0x3400 && c <= 0x4DBF)      // 한자 확장 A
                    || (c >= 0x4E00 && c <= 0x9FFF)      // 한자
                    || (c >= 0xA960 && c <= 0xA97F)      // 한글 자모 확장 A
                    || (c >= 0xAC00 && c <= 0xD7A3)      // 한글 음절
                    || (c >= 0xF900 && c <= 0xFAFF)      // 한자 호환
                    || (c >= 0xFE30 && c <= 0xFE4F)      // CJK 호환 형태
                    || (c >= 0xFF00 && c <= 0xFF60)      // 전각 영숫자·기호
                    || (c >= 0xFFE0 && c <= 0xFFE6)) {   // 전각 기호
                return 2;
            }
            return 1;
        }

        /** 문자열의 화면 칸 수 (줄바꿈 없는 문자열 기준) */
        static int width(String s) {
            int n = 0;
            for (int i = 0; i < s.length(); i++) {
                n += charWidth(s.charAt(i));
            }
            return n;
        }

        void ensure() {
            if (needNl) {
                nl(cont);
            }
        }

        int markEnd = -1;     // 마지막 표식이 끝난 위치
        char beforeMark;      // 연속 표식 바로 앞 글자

        /**
         * iBatis 태그 자리 표식(폭 0): 글자는 넣지만 열 위치는 움직이지 않는다.
         * 정렬 결과의 배치가 표식이 없을 때와 같아지도록 해서, 나중에 표식을 태그 줄로 바꿔도 열이 맞는다.
         */
        void mark(String s) {
            ensure();
            if (sb.length() != markEnd) {
                beforeMark = sb.length() == 0 ? '\n' : sb.charAt(sb.length() - 1);
            }
            sb.append(s);
            markEnd = sb.length();
            protect = sb.length();
        }

        /** 표식을 건너뛴 마지막 글자 */
        char lastChar() {
            return sb.length() == markEnd ? beforeMark : sb.charAt(sb.length() - 1);
        }

        /** 토큰 텍스트 출력 (보호 영역으로 표시) */
        void tok(String s) {
            ensure();
            raw(s);
            protect = sb.length();
        }

        /** 공백 하나 (이미 공백/줄 시작이면 생략) */
        void sp() {
            if (needNl || sb.length() == 0) {
                return;
            }
            char c = lastChar();
            if (c != ' ' && c != '\n') {
                raw(" ");
            }
        }

        void padTo(int c) {
            if (needNl) {
                nl(c);
                return;
            }
            while (col < c) {
                raw(" ");
            }
        }

        /** 정렬 위치까지 채운 뒤 공백 하나 */
        void alignTo(int c) {
            padTo(c);
            raw(" ");
        }

        /** pos 자리에 글자를 끼워 넣는다 (그 뒤 위치 기록도 함께 민다) */
        void insertAt(int pos, String str) {
            sb.insert(pos, str);
            if (protect >= pos) {
                protect += str.length();
            }
            for (int[] v : selAt.values()) {
                if (v[0] >= pos) {
                    v[0] += str.length();
                }
            }
            if (markEnd >= pos) {
                markEnd += str.length();
            }
        }

        void trim() {
            int len = sb.length();
            while (len > protect && len > 0 && sb.charAt(len - 1) == ' ') {
                len--;
            }
            sb.setLength(len);
        }

        void flushAnno() {
            if (pendingAnno != null && !lineHasComment) {
                trim();
                raw(String.valueOf(ANNO_MARK) + pendingUnit + ANNO_SEP + pendingAnno);
                annos.add("-- " + pendingAnno);
                protect = sb.length();
            }
            pendingAnno = null;
        }

        void nl(int indent) {
            flushAnno();
            trim();
            raw("\n");
            spaces(indent);
            needNl = false;
            lineHasComment = false;
        }

        void blank(int indent) {
            flushAnno();
            trim();
            raw("\n\n");
            spaces(indent);
            needNl = false;
            lineHasComment = false;
        }

        void spaces(int n) {
            for (int i = 0; i < n; i++) {
                sb.append(' ');
            }
            col = n;
        }

        void annotate(String desc, int unit) {
            if (desc != null && !desc.isEmpty() && pendingAnno == null) {
                pendingAnno = desc.replace('\n', ' ').replace('\r', ' ');
                pendingUnit = unit;
            }
        }

        /** 지금 줄에 공백 말고 아무것도 없는지 */
        boolean atLineStart() {
            for (int i = sb.length() - 1; i >= 0; i--) {
                char ch = sb.charAt(i);
                if (ch == '\n') {
                    return true;
                }
                if (ch != ' ') {
                    return false;
                }
            }
            return true;
        }

        boolean multi() {
            return needNl || sb.indexOf("\n") >= 0;
        }

        /** 같은 시작 열에서 그린 하위 버퍼를 붙인다 */
        void append(Out s) {
            if (s.sb.length() == 0) {
                needNl = needNl || s.needNl;
                return;
            }
            int base = sb.length();
            sb.append(s.sb);
            col = s.col;
            if (s.protect > 0) {
                protect = base + s.protect;
            }
            needNl = s.needNl;
            lineHasComment = s.sb.indexOf("\n") >= 0 ? s.lineHasComment : (lineHasComment || s.lineHasComment);
            if (s.sb.indexOf("\n") >= 0) {
                // 하위 버퍼가 줄을 바꿨다면 내 대기 주석은 이미 앞 줄에 붙었어야 하지만, 단순화를 위해 하위 것을 따른다.
                pendingAnno = s.pendingAnno;
                pendingUnit = s.pendingUnit;
            } else if (pendingAnno == null) {
                pendingAnno = s.pendingAnno;
                pendingUnit = s.pendingUnit;
            }
            annos.addAll(s.annos);
            for (Map.Entry<Integer, int[]> e : s.selAt.entrySet()) {
                selAt.put(e.getKey(), new int[]{base + e.getValue()[0], e.getValue()[1]});
            }
        }

        /** 자리 표식(폭 0)을 뺀 화면 칸 수 */
        static int visualLen(String s) {
            if (s.indexOf("/*~") < 0) {
                return width(s);
            }
            java.util.regex.Matcher m = MARKER.matcher(s);
            int n = width(s);
            while (m.find()) {
                n -= m.end() - m.start(); // 표식은 ASCII 라 글자 수 = 칸 수
            }
            return n;
        }

        /** 설명 표식의 맞춤 단위 번호 */
        /** 줄에 닫는 괄호가 여는 괄호보다 많은가 (작은따옴표 문자열 안은 세지 않는다) */
        static boolean closesParen(String code) {
            int depth = 0;
            boolean q = false;
            for (int i = 0; i < code.length(); i++) {
                char ch = code.charAt(i);
                if (ch == '\'') {
                    q = !q;
                } else if (!q && ch == '(') {
                    depth++;
                } else if (!q && ch == ')') {
                    depth--;
                }
            }
            return depth < 0;
        }

        static String unitOf(String line, int m) {
            int sep = line.indexOf(ANNO_SEP, m);
            return sep < 0 ? "" : line.substring(m + 1, sep);
        }

        /** 마지막 정리: 대기 주석 출력, 끝 공백 제거, 명세 주석 열 맞춤 */
        String finish() {
            flushAnno();
            trim();
            String text = sb.toString();
            if (text.indexOf(ANNO_MARK) < 0) {
                return text;
            }
            String[] lines = text.split("\n", -1);
            // 1) 맞춤 단위(같은 SELECT 목록, 같은 FROM 절, 같은 WHERE 절 ...)마다 설명을 붙일 열을 정한다.
            //    줄이 떨어져 있어도(사이에 하위 쿼리·주석 줄이 있어도) 같은 단위면 같은 열로 맞춘다.
            java.util.Map<String, Integer> unitMax = new java.util.HashMap<String, Integer>();
            for (int k = 0; k < lines.length; k++) {
                int m = lines[k].indexOf(ANNO_MARK);
                if (m < 0) {
                    continue;
                }
                int w = visualLen(TRAIL_MARKS.matcher(lines[k].substring(0, m)).replaceFirst(""))
                        + (k == 0 ? startCol : 0);
                // 여러 줄 괄호(서브쿼리)를 닫는 줄은 열 기준을 정하지 않는다 (그 줄 때문에 위 짧은 줄들이 멀리 밀리지 않게)
                // 문장 끝 ; 줄도 마찬가지 (; 뒤 설명은 문장 단위로 묶이므로)
                String code = lines[k].substring(0, m).trim();
                if (w <= ANNO_ALIGN_MAX && !closesParen(code) && !code.endsWith(";")) {
                    String u = unitOf(lines[k], m);
                    Integer cur = unitMax.get(u);
                    unitMax.put(u, cur == null ? w : Math.max(cur, w));
                }
            }
            // 2) 설명을 붙인다.
            for (int k = 0; k < lines.length; k++) {
                int m = lines[k].indexOf(ANNO_MARK);
                if (m < 0) {
                    continue;
                }
                int sep = lines[k].indexOf(ANNO_SEP, m);
                String desc = sep < 0 ? lines[k].substring(m + 1) : lines[k].substring(sep + 1);
                boolean orig = desc.length() > 0 && desc.charAt(0) == ORIG_MARK;
                if (orig) {
                    // 원문 줄 끝 주석: 글자는 그대로, 앞 공백만 같은 단위 열에 맞춘다
                    String head = lines[k].substring(0, m);
                    String ctext = desc.substring(1);
                    java.util.regex.Matcher om = TRAIL_MARKS.matcher(head);
                    if (om.find() && om.start() > 0) {
                        lines[k] = head + " " + ctext; // iBatis 표식이 앞에 있으면 순서를 바꾸지 않고 한 칸만
                        continue;
                    }
                    StringBuilder b = new StringBuilder(head);
                    int vm = visualLen(head) + (k == 0 ? startCol : 0);
                    if (head.trim().isEmpty()) {
                        lines[k] = head + ctext;
                        continue;
                    }
                    Integer um = unitMax.get(unitOf(lines[k], m));
                    int target = vm <= ANNO_ALIGN_MAX && um != null ? um : vm;
                    for (int pad = vm; pad < target; pad++) {
                        b.append(' ');
                    }
                    b.append("  ").append(ctext);
                    lines[k] = b.toString();
                    continue;
                }
                // 바로 윗줄이 같은 설명 주석(원문에 적어 둔 것을 위로 올린 줄)이면 또 붙이지 않는다
                if (k > 0 && lines[k - 1].trim().equals("-- " + desc)) {
                    lines[k] = lines[k].substring(0, m);
                    while (lines[k].endsWith(" ")) {
                        lines[k] = lines[k].substring(0, lines[k].length() - 1);
                    }
                    continue;
                }
                // iBatis 표식(/*~T3>*/ 등)이 줄 끝에 붙어 있으면 설명 주석을 그 앞에 둔다.
                // 그래야 </isNotEmpty> 를 다음 줄로 되돌릴 때 설명이 태그 밖 빈 줄로 밀려나지 않는다.
                String head = lines[k].substring(0, m);
                String tail = "";
                java.util.regex.Matcher tm = TRAIL_MARKS.matcher(head);
                if (tm.find() && tm.start() > 0 && !head.substring(0, tm.start()).trim().isEmpty()) {
                    tail = " " + head.substring(tm.start()).trim();
                    head = head.substring(0, tm.start());
                    while (head.endsWith(" ")) {
                        head = head.substring(0, head.length() - 1);
                    }
                }
                StringBuilder b = new StringBuilder(head);
                int vm = visualLen(b.toString()) + (k == 0 ? startCol : 0);
                Integer um = unitMax.get(unitOf(lines[k], m));
                int target = vm <= ANNO_ALIGN_MAX && um != null ? um : vm;
                for (int pad = vm; pad < target; pad++) {
                    b.append(' ');
                }
                b.append("  -- ").append(desc).append(tail);
                lines[k] = b.toString();
            }
            StringBuilder out = new StringBuilder();
            for (int k = 0; k < lines.length; k++) {
                if (k > 0) {
                    out.append('\n');
                }
                out.append(lines[k]);
            }
            return out.toString();
        }
    }

    // =====================================================================
    // 토큰 출력
    // =====================================================================

    /** iBatis 문장 정렬용 자리 표식 주석 (예: 슬래시-별표-물결 T12< 별표-슬래시) */
    static boolean isMarker(String text) {
        return text != null && text.startsWith("/*~") && MARKER.matcher(text).matches();
    }

    static final java.util.regex.Pattern MARKER = java.util.regex.Pattern.compile("/\\*~[TDC]\\d+[<>{}\\[\\]]\\*/");

    private void writeToken(Out o, SqlTokenizer.Token t, boolean space) {
        if (t == null) {
            return;
        }
        if (t.leadingComments != null) {
            for (SqlTokenizer.Token c : t.leadingComments) {
                if (isMarker(c.text)) {
                    o.mark(c.text);
                    continue;
                }
                if (space) {
                    o.sp();
                }
                o.tok(c.text);
                if (c.type == SqlTokenizer.Type.LINE_COMMENT) {
                    o.needNl = true;
                    o.lineHasComment = true;
                }
                space = true;
            }
        }
        if (space) {
            o.sp();
        }
        o.tok(t.display());
        if (o.pendingAnno != null && !o.needNl) {
            // 설명은 줄 끝(이 줄 마지막 토큰 뒤)에 붙으므로 마지막 토큰을 쓸 때의 단위로 맞춘다.
            // 다시 정렬하면 그 설명은 마지막 토큰 뒤 주석이 되어 그때 단위로 맞춰지므로, 처음부터 같게 한다.
            // (예: 서브쿼리 마지막 조건의 설명이 닫는 괄호 뒤 바깥 줄에 붙는 경우, 문장 끝 ; 뒤)
            o.pendingUnit = annoUnit;
        }
        writeTrailing(o, t.trailingComments, t.type != SqlTokenizer.Type.LPAREN);
    }

    /** 토큰 뒤에 붙은 주석 (줄 주석이면 다음 출력은 새 줄에서) */
    private void writeTrailing(Out o, List<SqlTokenizer.Token> cs) {
        writeTrailing(o, cs, true);
    }

    /** align 이 false 면(여는 괄호 바로 뒤 주석) 줄 끝 주석도 열을 맞추지 않고 바로 옆에 둔다 */
    private void writeTrailing(Out o, List<SqlTokenizer.Token> cs, boolean align) {
        if (cs == null) {
            return;
        }
        for (SqlTokenizer.Token c : cs) {
            if (isMarker(c.text)) {
                o.mark(c.text);
                continue;
            }
            if (c.type == SqlTokenizer.Type.LINE_COMMENT && !singleLine && align) {
                // 줄 끝 -- 주석은 명세 설명과 같은 규칙으로 열을 맞춘다 (다시 정렬해도 같은 모양이 되게)
                o.trim();
                o.raw(String.valueOf(ANNO_MARK) + annoUnit + ANNO_SEP + ORIG_MARK + c.text);
                o.protect = o.sb.length();
                o.lineHasComment = true;
                o.needNl = true;
                continue;
            }
            o.sp();
            o.tok(c.text);
            o.lineHasComment = true;
            if (c.type == SqlTokenizer.Type.LINE_COMMENT) {
                o.needNl = true;
            }
        }
    }

    private void writeTokens(Out o, List<SqlTokenizer.Token> ts, boolean firstSpace) {
        for (int i = 0; i < ts.size(); i++) {
            writeToken(o, ts.get(i), i > 0 || firstSpace);
        }
    }

    // =====================================================================
    // 문장
    // =====================================================================

    private void renderStatement(Out o, SqlParser.Statement st, int b) {
        o.cont = b;
        annoUnit = ++annoUnitSeq;
        switch (st.kind) {
            case QUERY:
                renderQuery(o, st.query, b);
                break;
            case FRAGMENT:
                renderBlock(o, st.block, b);
                break;
            case INSERT:
                renderInsert(o, st, b);
                break;
            case UPDATE:
            case DELETE:
                renderUpdateDelete(o, st, b);
                break;
            case MERGE:
                renderMerge(o, st, b);
                break;
            default:
                renderRaw(o, st);
        }
        if (st.semicolon != null) {
            if (st.semicolon.text.equals("/")) {
                o.nl(b);
            }
            writeToken(o, st.semicolon, false);
        }
        for (SqlTokenizer.Token c : st.tailComments) {
            if (isMarker(c.text)) {
                o.mark(c.text);
                continue;
            }
            if (o.sb.length() > 0) {
                o.nl(b);
            }
            o.tok(c.text);
            o.lineHasComment = true;
        }
    }

    /** 해석하지 못한 문장: 원문 구간을 그대로 출력 */
    private void renderRaw(Out o, SqlParser.Statement st) {
        if (st.rawTokens == null || st.rawTokens.isEmpty()) {
            return;
        }
        SqlTokenizer.Token first = st.rawTokens.get(0), last = st.rawTokens.get(st.rawTokens.size() - 1);
        if (first.leadingComments != null) {
            for (SqlTokenizer.Token c : first.leadingComments) {
                o.tok(c.text);
                if (c.type == SqlTokenizer.Type.LINE_COMMENT) {
                    o.needNl = true;
                } else {
                    o.sp();
                }
            }
        }
        if (first.start >= 0 && last.end <= src.length() && last.end > first.start) {
            o.tok(src.substring(first.start, last.end));
        } else {
            writeTokens(o, st.rawTokens, false);
            return;
        }
        if (last.trailingComments != null) {
            for (SqlTokenizer.Token c : last.trailingComments) {
                o.sp();
                o.tok(c.text);
                if (c.type == SqlTokenizer.Type.LINE_COMMENT) {
                    o.needNl = true;
                }
            }
        }
    }

    private void renderInsert(Out o, SqlParser.Statement st, int b) {
        writeToken(o, st.verbTok, false);
        writeToken(o, st.hint, true);
        if (st.multiTok != null) {
            renderMultiInsert(o, st, b);
            return;
        }
        writeTokens(o, st.targetWords, true);
        renderParts(o, st.target.parts, true);
        String table = tableOf(st.target);
        if (opt.spec != null && table != null) {
            tableAnn(o, table, targetLabel(st.target));
        }
        if (st.insertColumns != null) {
            o.nl(b + 5);
            renderParenList(o, st.insertColumns, b, table);
        }
        if (st.valuesTok != null) {
            o.nl(b);
            writeToken(o, st.valuesTok, false);
            if (st.values.query != null) {
                renderGroup(o, st.values, true);
            } else {
                o.nl(b + 5);
                renderParenList(o, st.values, b, null);
            }
        }
        if (st.query != null) {
            o.nl(b);
            renderQuery(o, st.query, b);
        }
        if (st.block != null) {
            renderClauses(o, st.block, b, true);
        }
    }

    /**
     * INSERT ALL
     *   INTO T1 (A) VALUES (X)
     * SELECT ...
     * 조건부(INSERT FIRST/ALL WHEN)는
     *   WHEN X > 10 THEN
     *        INTO T1 VALUES (X)
     */
    private void renderMultiInsert(Out o, SqlParser.Statement st, int b) {
        writeToken(o, st.multiTok, true);
        boolean conditional = false;
        for (SqlParser.MultiInto m : st.multi) {
            if (m.whenTok != null || m.elseTok != null) {
                conditional = true;
            }
        }
        for (SqlParser.MultiInto m : st.multi) {
            if (m.whenTok != null) {
                o.nl(b + 2);
                writeToken(o, m.whenTok, false);
                o.cont = b + 7;
                renderParts(o, m.cond.parts, true);
                writeToken(o, m.thenTok, true);
            } else if (m.elseTok != null) {
                o.nl(b + 2);
                writeToken(o, m.elseTok, false);
            }
            int ic = conditional ? b + 7 : b + 2;
            o.nl(ic);
            writeToken(o, m.intoTok, false);
            renderParts(o, m.target.parts, true);
            String table = tableOf(m.target);
            if (opt.spec != null && table != null) {
                tableAnn(o, table, targetLabel(m.target));
            }
            if (m.columns != null) {
                renderGroup(o, m.columns, true);
            }
            if (m.valuesTok != null) {
                // 한 줄에 다 들어가지 않으면 VALUES 를 다음 줄(INTO 대상 열)로 내린다
                int need = 8 + Out.width(renderExprText(groupExpr(m.values)));
                if (o.col + need > opt.maxWidth) {
                    o.nl(ic + 5);
                    writeToken(o, m.valuesTok, false);
                } else {
                    writeToken(o, m.valuesTok, true);
                }
                renderGroup(o, m.values, true);
            }
        }
        o.nl(b);
        renderQuery(o, st.query, b);
    }

    private static SqlParser.Expr groupExpr(SqlParser.GroupNode g) {
        SqlParser.Expr e = new SqlParser.Expr();
        e.parts.add(g);
        return e;
    }

    /** ( A\n , B\n ) 형태의 세로 목록 (INSERT 컬럼/값) */
    private void renderParenList(Out o, SqlParser.GroupNode g, int b, String table) {
        writeToken(o, g.open, false);
        for (int i = 0; i < g.args.size(); i++) {
            if (i > 0) {
                o.nl(b + 5);
                writeToken(o, g.commas.get(i - 1), false);
            }
            o.cont = b + 7;
            renderParts(o, g.args.get(i).parts, true);
            if (table != null && opt.spec != null) {
                List<SqlParser.ColumnRef> refs = new ArrayList<SqlParser.ColumnRef>();
                SqlParser.findColumnRefs(g.args.get(i), refs);
                if (refs.size() == 1) {
                    ann(o, opt.spec.columnDesc(table, refs.get(0).column));
                }
            }
        }
        o.nl(b + 5);
        writeToken(o, g.close, false);
    }

    private static String tableOf(SqlParser.Expr target) {
        if (target == null || target.isEmpty() || !(target.parts.get(0) instanceof SqlParser.TokNode)) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        for (SqlParser.Node n : target.parts) {
            if (!(n instanceof SqlParser.TokNode)) {
                break;
            }
            SqlTokenizer.Token t = ((SqlParser.TokNode) n).tok;
            if (t.type == SqlTokenizer.Type.WORD || t.type == SqlTokenizer.Type.DOT) {
                if (t.type == SqlTokenizer.Type.WORD && sb.length() > 0 && sb.charAt(sb.length() - 1) != '.') {
                    break; // 별칭
                }
                sb.append(t.display());
            } else {
                break;
            }
        }
        return sb.length() == 0 ? null : sb.toString();
    }

    /**
     * MERGE INTO T A
     * USING (...) B
     *    ON (A.ID = B.ID)
     *  WHEN MATCHED THEN
     *       UPDATE
     *          SET A.V = B.V
     *  WHEN NOT MATCHED THEN
     *       INSERT (ID, V)
     *       VALUES (B.ID, B.V)
     */
    private void renderMerge(Out o, SqlParser.Statement st, int b) {
        writeToken(o, st.verbTok, false);
        writeToken(o, st.hint, true);
        writeTokens(o, st.targetWords, true);
        renderParts(o, st.target.parts, true);
        String table = tableOf(st.target);
        if (opt.spec != null && table != null) {
            tableAnn(o, table, targetLabel(st.target));
        }
        o.nl(b);
        writeToken(o, st.usingTok, false);
        o.cont = b + 6;
        renderParts(o, st.source.parts, true);
        o.nl(b + 3);
        writeToken(o, st.onTok, false);
        o.cont = b + 6;
        renderGroup(o, st.onCond, true);
        int a = b + 6;
        for (SqlParser.MergeWhen w : st.merges) {
            o.nl(b + 1);
            writeTokens(o, w.head, false);
            o.nl(a);
            writeToken(o, w.actionTok, false);
            if (w.actionTok.is("INSERT")) {
                if (w.insertColumns != null) {
                    o.cont = a + 7;
                    renderGroup(o, w.insertColumns, true);
                }
                o.nl(a);
                writeToken(o, w.valuesTok, false);
                o.cont = a + 7;
                renderGroup(o, w.values, true);
                renderClauses(o, w.block, a, true);
            } else {
                renderClauses(o, w.block, a, true);
                if (w.deleteTok != null) {
                    o.nl(a);
                    writeToken(o, w.deleteTok, false);
                    renderClauses(o, w.deleteBlock, a, true);
                }
            }
        }
    }

    private void renderUpdateDelete(Out o, SqlParser.Statement st, int b) {
        writeToken(o, st.verbTok, false);
        writeToken(o, st.hint, true);
        writeTokens(o, st.targetWords, true);
        renderParts(o, st.target.parts, true);
        String table = tableOf(st.target);
        Map<String, String> scope = new HashMap<String, String>();
        if (table != null) {
            scope.put(table, table);
            List<SqlTokenizer.Token> ts = new ArrayList<SqlTokenizer.Token>();
            SqlParser.collectTokens(st.target, ts);
            SqlTokenizer.Token lastT = ts.get(ts.size() - 1);
            if (lastT.type == SqlTokenizer.Type.WORD) {
                scope.put(SqlParser.identName(lastT), table);
            }
            if (opt.spec != null) {
                tableAnn(o, table, lastT.type == SqlTokenizer.Type.WORD ? SqlParser.identName(lastT) : null);
            }
        }
        scopes.push(scope);
        renderClauses(o, st.block, b, true);
        scopes.pop();
    }

    // =====================================================================
    // 쿼리 / WITH / 집합 연산
    // =====================================================================

    /**
     * 하위 쿼리 여는 괄호를 쓴다. 괄호 뒤(SELECT 앞)에 주석이 있으면(여는 괄호와 SELECT 사이 블록 주석)
     * 주석은 괄호 옆에 두고 쿼리는 다음 줄 괄호 다음 열에서 시작한다.
     * (주석 뒤에 SELECT 를 이어 쓰면 그 안의 SELECT 목록·FROM·WHERE 열이 주석 길이만큼 밀려 어긋난다)
     */
    private void openSubquery(Out o, SqlParser.GroupNode g) {
        int pc = o.col;
        writeToken(o, g.open, false);
        boolean afterOpen = plainComments(g.open.trailingComments);
        SqlTokenizer.Token ft = firstToken(g.query);
        boolean beforeFirst = ft != null && plainComments(ft.leadingComments);
        if (beforeFirst) {
            List<SqlTokenizer.Token> l = ft.leadingComments;
            for (SqlTokenizer.Token c : l) {
                o.sp();
                o.tok(c.text);
            }
            o.lineHasComment = true;
            hoistUndo.add(new Object[]{ft, "L", l});
            ft.leadingComments = null;
        }
        if (afterOpen || beforeFirst) {
            o.needNl = false;
            o.nl(pc + 1);
        }
        o.ensure();
    }

    /** 식을 한 줄에 둘 최대 열. 긴 식 읽기 쉽게 옵션이면 조금 더 넓게 봐서 함수 인자를 덜 쪼갠다 */
    private int exprWidth() {
        return opt.compactExpr ? opt.maxWidth + 40 : opt.maxWidth;
    }

    /** FROM 항목(인라인 뷰)을 그리는 중: 인라인 뷰는 한 줄로 줄이지 않는다 */
    private boolean inFromItem;

    /**
     * 짧은 스칼라 서브쿼리를 한 줄 글자로. 긴 식 읽기 쉽게 옵션이 켜져 있고, WITH·UNION 이 없고,
     * 주석·명세 설명이 없고, 한 줄로 opt.inlineSubqueryMax 자 이하일 때만. 아니면 null.
     */
    private String inlineQuery(SqlParser.GroupNode g) {
        if (!opt.compactExpr || g.query == null || g.query.with != null || g.query.branches.size() != 1
                || !(g.query.branches.get(0) instanceof SqlParser.SelectBlock)
                || g.open.trailingComments != null || g.close.leadingComments != null) {
            return null;
        }
        Out tmp = new Out(0);
        int m = hoistUndo.size();
        renderQuery(tmp, g.query, 0);
        restoreHoisted(m);
        if (!tmp.annos.isEmpty()) {
            return null;
        }
        String text = tmp.finish();
        StringBuilder sb = new StringBuilder();
        char q = 0;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (q != 0) {
                sb.append(ch);
                if (ch == q) {
                    q = 0;
                }
                continue;
            }
            if (ch == '\'' || ch == '"') {
                q = ch;
                sb.append(ch);
                continue;
            }
            if (ch == '-' && i + 1 < text.length() && text.charAt(i + 1) == '-'
                    || ch == '/' && i + 1 < text.length() && text.charAt(i + 1) == '*'
                    || ch == ANNO_MARK) {
                return null; // 주석이 있으면 줄이지 않는다
            }
            if (Character.isWhitespace(ch)) {
                if (sb.length() > 0 && sb.charAt(sb.length() - 1) != ' ') {
                    sb.append(' ');
                }
                continue;
            }
            if (ch == ',' && sb.length() > 0 && sb.charAt(sb.length() - 1) == ' ') {
                sb.setLength(sb.length() - 1);
            }
            sb.append(ch);
        }
        String one = sb.toString().trim();
        return Out.width(one) <= opt.inlineSubqueryMax ? one : null;
    }

    private static boolean plainComments(List<SqlTokenizer.Token> l) {
        if (l == null || l.isEmpty()) {
            return false;
        }
        for (SqlTokenizer.Token c : l) {
            if (isMarker(c.text) || c.type == SqlTokenizer.Type.HINT) {
                return false;
            }
        }
        return true;
    }

    /** 쿼리의 첫 토큰 (WITH 또는 SELECT 또는 괄호) */
    private static SqlTokenizer.Token firstToken(SqlParser.QueryNode q) {
        if (q == null) {
            return null;
        }
        if (q.with != null) {
            return q.with.withTok;
        }
        Object b = q.branches.isEmpty() ? null : q.branches.get(0);
        if (b instanceof SqlParser.SelectBlock) {
            return ((SqlParser.SelectBlock) b).selectTok;
        }
        return b instanceof SqlParser.GroupNode ? ((SqlParser.GroupNode) b).open : null;
    }

    private void renderQuery(Out o, SqlParser.QueryNode q, int b) {
        if (q.with != null) {
            renderWith(o, q.with, b);
        }
        for (int i = 0; i < q.branches.size(); i++) {
            if (i > 0) {
                o.blank(b);
                writeTokens(o, q.setOps.get(i - 1), false);
                o.blank(b);
            }
            Object br = q.branches.get(i);
            if (br instanceof SqlParser.SelectBlock) {
                renderBlock(o, (SqlParser.SelectBlock) br, b);
            } else {
                SqlParser.GroupNode g = (SqlParser.GroupNode) br;
                int m = hoistUndo.size();
                openSubquery(o, g);
                renderQuery(o, g.query, o.col);
                restoreHoisted(m);
                writeToken(o, g.close, false);
            }
        }
    }

    private void renderWith(Out o, SqlParser.WithClause w, int b) {
        writeToken(o, w.withTok, false);
        for (int i = 0; i < w.ctes.size(); i++) {
            SqlParser.Cte c = w.ctes.get(i);
            if (c.comma != null) {
                writeToken(o, c.comma, false);
                o.blank(b);
            } else {
                o.nl(b);
            }
            writeToken(o, c.name, false);
            if (c.columns != null) {
                renderGroup(o, c.columns, true);
            }
            writeToken(o, c.asTok, true);
            if (c.body.query != null) {
                writeToken(o, c.body.open, true);
                o.nl(b + 4);
                renderQuery(o, c.body.query, b + 4);
                closeWithBody(o, c.body.close, b);
            } else {
                renderGroup(o, c.body, true);
            }
            if (c.tail != null && !c.tail.isEmpty()) {
                o.nl(b + 2);
                renderParts(o, c.tail.parts, false);
            }
        }
        o.blank(b);
    }

    /**
     * WITH 항목의 닫는 괄호. 괄호 앞 줄에 주석만 있으면(마지막 조건 다음 줄의 주석, iBatis CDATA 뒤 주석)
     * 주석은 본문 열에 두고 괄호는 다음 줄 WITH 열에 둔다.
     * (그대로 쓰면 주석이 줄 맨 앞에 붙고, 줄 주석 뒤 괄호가 앞 식의 열로 밀려 다시 정렬할 때마다 모양이 바뀐다)
     */
    private void closeWithBody(Out o, SqlTokenizer.Token close, int b) {
        List<SqlTokenizer.Token> l = close.leadingComments;
        boolean real = false;
        if (l != null) {
            for (SqlTokenizer.Token c : l) {
                real |= !isMarker(c.text);
            }
        }
        if (!real) {
            o.nl(b);
            writeToken(o, close, false);
            return;
        }
        o.nl(b + 4);
        boolean space = false;
        for (SqlTokenizer.Token c : l) {
            if (isMarker(c.text)) {
                o.mark(c.text);
                continue;
            }
            if (space) {
                o.sp();
            }
            o.tok(c.text);
            o.lineHasComment = true;
            space = true;
        }
        o.needNl = false;
        o.nl(b);
        close.leadingComments = null;
        try {
            writeToken(o, close, false);
        } finally {
            close.leadingComments = l;
        }
    }

    // =====================================================================
    // SELECT 블록
    // =====================================================================

    private void renderBlock(Out o, SqlParser.SelectBlock blk, int b) {
        scopes.push(scopeOf(blk));
        blockIds.push(++blockSeq);
        int saveUnit = annoUnit; // 하위 쿼리를 그린 뒤 바깥 절의 설명 맞춤 단위로 되돌린다
        String saveTag = condTag;
        condTag = null; // ON 안 서브쿼리의 WHERE 는 조인 조건이 아니다
        if (blk.selectTok != null) {
            renderSelectList(o, blk, b);
        }
        renderClauses(o, blk, b, blk.selectTok != null);
        condTag = saveTag;
        annoUnit = saveUnit;

        blockIds.pop();
        scopes.pop();
    }

    private Map<String, String> scopeOf(SqlParser.SelectBlock blk) {
        Map<String, String> m = new HashMap<String, String>();
        SqlParser.Clause f = blk.get(SqlParser.ClauseKind.FROM);
        if (f != null) {
            for (SqlParser.FromItem fi : f.from) {
                if (fi.kind == SqlParser.FromKind.TABLE && fi.refName() != null) {
                    m.put(fi.refName(), fi.tableName);
                }
            }
        }
        return m;
    }

    private void renderSelectList(Out o, SqlParser.SelectBlock blk, int b) {
        int saved = annoUnit;
        annoUnit = ++annoUnitSeq;
        try {
            renderSelectItems(o, blk, b);
        } finally {
            annoUnit = saved;
        }
    }

    private void renderSelectItems(Out o, SqlParser.SelectBlock blk, int b) {
        // 주석을 항목 위 줄로: 첫 항목의 주석은 SELECT 위로 (SELECT 가 줄 첫머리일 때만)
        int undoMark = hoistUndo.size();
        // SELECT 앞 주석도 SELECT 와 같은 줄에 두지 않고 위 줄로 (다시 정렬해도 같은 모양)
        List<SqlTokenizer.Token> before = new ArrayList<SqlTokenizer.Token>();
        if (opt.hoistComments && o.atLineStart() && blk.selectTok.leadingComments != null) {
            before = hoistItem((SqlTokenizer.Token) null, blk.selectTok, null);
        }
        List<List<SqlTokenizer.Token>> hoisted = new ArrayList<List<SqlTokenizer.Token>>();
        for (int i = 0; i < blk.items.size(); i++) {
            SqlParser.Item it = blk.items.get(i);
            int m = hoistUndo.size();
            List<SqlTokenizer.Token> h = hoistItem(i > 0 ? it.comma : null, firstOf(it.expr.parts),
                    it.alias != null ? it.alias : lastOf(it.expr.parts));
            if (i == 0 && !h.isEmpty() && (!o.atLineStart() || blk.selectTok.leadingComments != null
                    || blk.selectTok.trailingComments != null || blk.hint != null || !blk.quantifier.isEmpty())) {
                restoreHoisted(m);
                h = new ArrayList<SqlTokenizer.Token>();
            }
            hoisted.add(h);
        }
        if (!hoisted.isEmpty()) {
            before.addAll(hoisted.get(0));
        }
        if (!before.isEmpty()) {
            int sc = o.col;
            for (SqlTokenizer.Token c : before) {
                o.tok(c.text);
                o.lineHasComment = true;
                o.nl(sc);
            }
        }
        // 괄호 바로 뒤 SELECT(서브쿼리·인라인 뷰)만 별칭표를 따로 달 수 있는 자리로 적어 둔다
        if (headerEnts != null && !blockIds.isEmpty() && blk.selectTok.leadingComments == null && !o.needNl
                && afterOpenParen(o.sb)) {
            o.selAt.put(blockIds.peek(), new int[]{o.sb.length(), o.col});
        }
        writeToken(o, blk.selectTok, false);
        writeToken(o, blk.hint, true);
        writeTokens(o, blk.quantifier, true);
        kwGap(o, b);
        o.ensure();
        int itemCol = b + 7;
        List<SqlParser.Item> items = blk.items;
        // 1) 각 항목을 실제 시작 열에서 미리 그려 폭을 잰다.
        List<Out> subs = new ArrayList<Out>();
        int firstCol = o.col;
        for (int i = 0; i < items.size(); i++) {
            int sc = i == 0 ? firstCol : itemCol;
            Out s = new Out(sc);
            s.cont = sc;
            renderParts(s, items.get(i).expr.parts, false);
            subs.add(s);
        }
        // 2) 별칭 정렬 위치
        int target = -1;
        int count = 0;
        for (int i = 0; i < items.size(); i++) {
            SqlParser.Item it = items.get(i);
            Out s = subs.get(i);
            // 힌트/DISTINCT 때문에 첫 항목 시작 열이 다르면 첫 항목은 정렬에서 뺀다.
            if (i == 0 && firstCol != itemCol) {
                continue;
            }
            if (it.alias != null && !s.multi() && s.col - itemCol <= 60) {
                target = Math.max(target, s.col);
                count++;
            }
        }
        if (count < 2) {
            target = -1;
        }
        // 3) 출력
        for (int i = 0; i < items.size(); i++) {
            SqlParser.Item it = items.get(i);
            if (i > 0) {
                writeHoisted(o, hoisted.get(i), itemCol);
                o.cont = b + 5;
                o.nl(b + 5);
                writeToken(o, it.comma, false);
                o.sp();
            }
            o.ensure();
            o.cont = o.col;
            o.append(subs.get(i));
            if (it.alias != null) {
                Out s = subs.get(i);
                if (target >= 0 && !s.multi() && s.col <= target && !(i == 0 && firstCol != itemCol)) {
                    o.alignTo(target);
                    if (it.asTok != null) {
                        writeToken(o, it.asTok, false);
                        writeToken(o, it.alias, true);
                    } else {
                        writeToken(o, it.alias, false);
                    }
                } else {
                    writeToken(o, it.asTok, true);
                    writeToken(o, it.alias, true);
                }
            }
            annotateExpr(o, it.expr);
        }
        restoreHoisted(undoMark);
    }

    /** 절 키워드를 b+6 에서 끝나게 배치할 시작 열 */
    private int kwCol(int b, SqlParser.Clause c) {
        if (c.keywords.isEmpty() || opt.leftKeywords) {
            return b;
        }
        int len = c.keywords.get(0).text.length();
        return Math.max(b, b + 6 - len);
    }

    // ---- 주석을 항목 위 줄로 올리기 ----

    /** 떼어 낸 주석 원위치: {토큰, "L"(앞)/"T"(뒤), 주석 목록} */
    /** 명세 설명 열 맞춤 단위: 지금 그리는 SELECT 목록·절의 번호 */
    private int annoUnit;
    private int annoUnitSeq;

    private void ann(Out o, String desc) {
        if (!opt.specComments) {
            return;
        }
        if (desc != null && Boolean.TRUE.equals(XML_ESCAPE_ANNO.get())) {
            // iBatis XML 안에 넣는 설명: & < > 를 엔티티로 (그대로 두면 XML 이 깨져 정렬 전체가 취소된다)
            desc = desc.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
        }
        o.annotate(desc, annoUnit);
    }

    /** iBatis 정렬 중(IbatisFormatter.format)에는 명세 설명의 XML 특수 문자를 엔티티로 바꾼다 */
    public static final ThreadLocal<Boolean> XML_ESCAPE_ANNO = new ThreadLocal<Boolean>();

    private final List<Object[]> hoistUndo = new ArrayList<Object[]>();

    /** 원문 주석들의 시작 위치(오름차순). 항목 안쪽에 주석이 있는지 볼 때 쓴다 */
    private int[] commentStarts = new int[0];

    private static int[] commentStarts(List<SqlTokenizer.Token> toks) {
        int n = 0;
        int[] a = new int[toks.size()];
        for (SqlTokenizer.Token t : toks) {
            if (t.isComment() && t.start >= 0) {
                a[n++] = t.start;
            }
        }
        int[] r = java.util.Arrays.copyOf(a, n);
        java.util.Arrays.sort(r);
        return r;
    }

    /** from 보다 뒤, to 보다 앞에서 시작하는 주석이 있는가 */
    private boolean commentBetween(int from, int to) {
        if (from < 0 || to < 0 || from >= to) {
            return false;
        }
        int i = java.util.Arrays.binarySearch(commentStarts, from + 1);
        if (i < 0) {
            i = -i - 1;
        }
        return i < commentStarts.length && commentStarts[i] < to;
    }

    /**
     * 항목에 붙은 주석(쉼표 앞뒤, 첫 토큰 앞, 끝 토큰 뒤)을 떼어 원문 순서대로 돌려준다.
     * iBatis 표식이 섞여 있으면 태그 위치가 바뀌므로 건드리지 않는다(빈 목록).
     */
    private List<SqlTokenizer.Token> hoistItem(SqlTokenizer.Token comma, SqlTokenizer.Token first, SqlTokenizer.Token last) {
        List<SqlTokenizer.Token> seps = new ArrayList<SqlTokenizer.Token>();
        seps.add(comma);
        return hoistItem(seps, first, last);
    }

    /** seps: 항목 앞 구분 토큰들(쉼표, 또는 LEFT OUTER JOIN 처럼 여러 단어) */
    private List<SqlTokenizer.Token> hoistItem(List<SqlTokenizer.Token> seps, SqlTokenizer.Token first, SqlTokenizer.Token last) {
        List<SqlTokenizer.Token> out = new ArrayList<SqlTokenizer.Token>();
        if (!opt.hoistComments) {
            return out;
        }
        SqlTokenizer.Token[] owners = new SqlTokenizer.Token[seps.size() * 2 + 2];
        boolean[] lead = new boolean[owners.length];
        for (int k = 0; k < seps.size(); k++) {
            owners[k * 2] = seps.get(k);
            lead[k * 2] = true;
            owners[k * 2 + 1] = seps.get(k);
        }
        owners[owners.length - 2] = first;
        lead[owners.length - 2] = true;
        owners[owners.length - 1] = last;
        for (int k = 0; k < owners.length; k++) {
            List<SqlTokenizer.Token> l = owners[k] == null ? null : lead[k] ? owners[k].leadingComments : owners[k].trailingComments;
            if (l != null) {
                for (SqlTokenizer.Token c : l) {
                    if (isMarker(c.text) || c.type == SqlTokenizer.Type.HINT) {
                        return out;
                    }
                }
            }
        }
        // 항목 안쪽에 주석이 있으면 끝 토큰 뒤 주석은 그 자리에 둔다
        // (위로 올리면 안쪽 주석보다 앞에 와서 주석 순서가 바뀐다)
        boolean keepTail = first != null && last != null && last != first && commentBetween(first.start, last.start);
        // 끝 토큰 뒤 줄 주석이 명세 설명과 글자가 같으면(앞서 정렬하며 붙인 설명) 위로 올리지 않고 줄 끝에 둔다.
        // 올리면 다시 정렬할 때마다 설명이 위로 올라가고 새 설명이 또 붙어 늘어난다.
        if (last != null && isSpecComments(last.trailingComments)) {
            keepTail = true;
        }
        java.util.Set<Object> seen = new java.util.HashSet<Object>();
        for (int k = 0; k < owners.length; k++) {
            SqlTokenizer.Token t = owners[k];
            if (t == null || (keepTail && k == owners.length - 1)) {
                continue;
            }
            List<SqlTokenizer.Token> l = lead[k] ? t.leadingComments : t.trailingComments;
            if (l == null || l.isEmpty() || !seen.add(l)) {
                continue;
            }
            out.addAll(l);
            hoistUndo.add(new Object[]{t, lead[k] ? "L" : "T", l});
            if (lead[k]) {
                t.leadingComments = null;
            } else {
                t.trailingComments = null;
            }
        }
        return out;
    }

    /** 명세 설명으로 붙는 주석 글자들 ("-- 설명", "-- [테이블] 설명", "-- 조인: 설명"), 처음 쓸 때 만든다 */
    private Set<String> specTexts;

    private boolean isSpecComments(List<SqlTokenizer.Token> l) {
        if (opt.spec == null || l == null || l.isEmpty()) {
            return false;
        }
        if (specTexts == null) {
            specTexts = new HashSet<String>();
            for (String[] row : opt.spec.toRows()) {
                String d = row[2] == null ? "" : row[2].replace('\n', ' ').replace('\r', ' ');
                if (d.isEmpty()) {
                    continue;
                }
                String x = d.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
                for (String v : new String[]{d, x}) {
                    specTexts.add("-- " + v);
                    specTexts.add("-- " + TABLE_TAG + v);
                    specTexts.add("-- " + JOIN_TAG + v);
                }
            }
        }
        for (SqlTokenizer.Token c : l) {
            if (c.type != SqlTokenizer.Type.LINE_COMMENT || !specTexts.contains(c.text.trim())) {
                return false;
            }
        }
        return true;
    }

    /** hoistItem 으로 뗀 주석을 토큰에 되돌린다 (같은 AST 를 다시 그릴 수 있게) */
    @SuppressWarnings("unchecked")
    private void restoreHoisted(int mark) {
        while (hoistUndo.size() > mark) {
            Object[] u = hoistUndo.remove(hoistUndo.size() - 1);
            SqlTokenizer.Token t = (SqlTokenizer.Token) u[0];
            if ("L".equals(u[1])) {
                t.leadingComments = (List<SqlTokenizer.Token>) u[2];
            } else {
                t.trailingComments = (List<SqlTokenizer.Token>) u[2];
            }
        }
    }

    /** 올린 주석을 col 열에 한 줄씩 쓴다 (다음 출력은 새 줄에서) */
    private void writeHoisted(Out o, List<SqlTokenizer.Token> cs, int col) {
        for (SqlTokenizer.Token c : cs) {
            o.nl(col);
            o.tok(c.text);
            o.lineHasComment = true;
        }
    }

    private static boolean noComments(List<SqlTokenizer.Token> ts) {
        for (SqlTokenizer.Token t : ts) {
            if ((t.leadingComments != null && !t.leadingComments.isEmpty())
                    || (t.trailingComments != null && !t.trailingComments.isEmpty())) {
                return false;
            }
        }
        return true;
    }

    /** 식(항목)의 첫 토큰과 끝 토큰 */
    private static SqlTokenizer.Token firstOf(List<SqlParser.Node> parts) {
        return parts.isEmpty() ? null : parts.get(0).first();
    }

    private static SqlTokenizer.Token lastOf(List<SqlParser.Node> parts) {
        return parts.isEmpty() ? null : lastTokenOf(parts.get(parts.size() - 1));
    }

    /** 키워드 뒤 한 칸. 왼쪽 정렬이면 내용이 b+7 에서 시작하도록 채운다 (FROM   TB_A) */
    private void kwGap(Out o, int b) {
        if (opt.leftKeywords && o.col < b + 7 && !o.needNl) {
            o.padTo(b + 7);
        } else {
            o.sp();
        }
    }

    private void renderClauses(Out o, SqlParser.SelectBlock blk, int b, boolean afterSomething) {
        int saved = annoUnit;
        int undoMark = hoistUndo.size();
        try {
            renderClauses0(o, blk, b, afterSomething);
        } finally {
            annoUnit = saved;
            restoreHoisted(undoMark);
        }
    }

    /**
     * 절 키워드 앞 주석(줄 주석·블록 주석)을 키워드 열(kc)에 한 줄씩 쓰고 토큰에서 뗀다 (restoreHoisted 로 되돌림).
     * 키워드는 다음 줄 kc 에서 시작한다. iBatis 표식은 제자리에 두고, 힌트가 섞이면 writeToken 에 맡긴다.
     */
    private void writeClauseComments(Out o, SqlParser.Clause c, int kc) {
        if (c.keywords.isEmpty()) {
            return;
        }
        SqlTokenizer.Token kw = c.keywords.get(0);
        List<SqlTokenizer.Token> l = kw.leadingComments;
        if (l == null || l.isEmpty()) {
            return;
        }
        boolean plain = false;
        for (SqlTokenizer.Token t : l) {
            if (t.type == SqlTokenizer.Type.HINT) {
                return;
            }
            if (!isMarker(t.text)) {
                plain = true;
            }
        }
        if (!plain) {
            return;
        }
        for (SqlTokenizer.Token t : l) {
            if (isMarker(t.text)) {
                o.mark(t.text);
                continue;
            }
            o.padTo(kc);
            o.tok(t.text);
            o.lineHasComment = true;
            o.nl(kc);
        }
        hoistUndo.add(new Object[]{kw, "L", l});
        kw.leadingComments = null;
    }

    private void renderClauses0(Out o, SqlParser.SelectBlock blk, int b, boolean afterSomething) {
        boolean first = !afterSomething;
        for (SqlParser.Clause c : blk.clauses) {
            annoUnit = ++annoUnitSeq;
            int kc = kwCol(b, c);
            if (c.kind == SqlParser.ClauseKind.COND_FRAGMENT || c.kind == SqlParser.ClauseKind.LIST_FRAGMENT) {
                kc = b;
            }
            if (first) {
                o.padTo(kc);
            } else {
                o.nl(kc);
            }
            writeClauseComments(o, c, kc);
            first = false;
            o.cont = b + 7;
            switch (c.kind) {
                case FROM:
                    renderFrom(o, c, b);
                    break;
                case WHERE:
                case HAVING:
                case START_WITH:
                case CONNECT_BY:
                    writeTokens(o, c.keywords, false);
                    kwGap(o, b);
                    renderCondition(o, c.cond, b + 6, -1);
                    break;
                case COND_FRAGMENT:
                    // iBatis 조각: 첫 조건과 AND 줄의 시작 열이 달라 연산자 정렬은 하지 않는다.
                    renderCondition(o, c.cond, b + 3, -1, false);
                    break;
                case LIST_FRAGMENT:
                    renderList(o, c.items, b, b, false);
                    break;
                case SET:
                    writeTokens(o, c.keywords, false);
                    kwGap(o, b);
                    renderList(o, c.items, b + 5, b, true);
                    break;
                case GROUP_BY:
                case ORDER_BY:
                case INTO:
                    writeTokens(o, c.keywords, false);
                    kwGap(o, b);
                    renderList(o, c.items, b + 5, b, false);
                    break;
                default:
                    writeTokens(o, c.keywords, false);
                    renderParts(o, c.cond.parts, true);
            }
        }
    }

    /** 쉼표 목록 (GROUP BY / ORDER BY / SET / 조각). alignEq 이면 = 위치 정렬 */
    private void renderList(Out o, List<SqlParser.Item> items, int commaCol, int b, boolean alignEq) {
        int undoMark = hoistUndo.size();
        List<List<SqlTokenizer.Token>> hoisted = new ArrayList<List<SqlTokenizer.Token>>();
        for (int i = 0; i < items.size(); i++) {
            SqlParser.Item it = items.get(i);
            hoisted.add(i == 0 ? new ArrayList<SqlTokenizer.Token>()
                    : hoistItem(it.comma, firstOf(it.expr.parts), it.alias != null ? it.alias : lastOf(it.expr.parts)));
        }
        o.ensure();
        int firstCol = o.col;
        int target = -1;
        List<int[]> ops = new ArrayList<int[]>();
        if (alignEq) {
            List<List<SqlParser.Node>> preds = new ArrayList<List<SqlParser.Node>>();
            List<Integer> cols = new ArrayList<Integer>();
            for (int i = 0; i < items.size(); i++) {
                preds.add(items.get(i).expr.parts);
                cols.add(i == 0 ? firstCol : commaCol + 2);
            }
            target = alignTarget(preds, cols, ops);
        }
        for (int i = 0; i < items.size(); i++) {
            SqlParser.Item it = items.get(i);
            if (i > 0 || it.comma != null) {
                if (i > 0) {
                    writeHoisted(o, hoisted.get(i), commaCol + 2);
                    o.nl(commaCol);
                }
                writeToken(o, it.comma, false);
                o.sp();
            }
            o.ensure();
            o.cont = o.col;
            if (target >= 0 && ops.get(i) != null) {
                renderPredicateAligned(o, it.expr.parts, ops.get(i), target);
            } else {
                renderParts(o, it.expr.parts, false);
            }
            writeToken(o, it.asTok, true);
            writeToken(o, it.alias, true);
            annotateExpr(o, it.expr);
        }
        restoreHoisted(undoMark);
    }

    // =====================================================================
    // FROM
    // =====================================================================

    private void renderFrom(Out o, SqlParser.Clause c, int b) {
        int undoMark = hoistUndo.size();
        // 주석을 항목 위 줄로: 첫 항목의 주석은 FROM 위로 (FROM 이 줄 첫머리이고 FROM 에 주석이 없을 때만)
        //   FROM 앞 주석도 FROM 과 같은 줄에 두지 않고 위 줄로 (다시 정렬해도 같은 모양)
        if (opt.hoistComments && !c.from.isEmpty() && o.atLineStart() && !o.needNl
                && c.keywords.get(0).trailingComments == null && noComments(c.keywords.subList(1, c.keywords.size()))) {
            SqlParser.FromItem f0 = c.from.get(0);
            boolean kwLead = c.keywords.get(0).leadingComments != null && !c.keywords.get(0).leadingComments.isEmpty();
            List<SqlTokenizer.Token> h = hoistItem((SqlTokenizer.Token) null, c.keywords.get(0), null);
            // FROM 앞에 iBatis 태그 표식이 있으면(옮길 수 없음) 첫 항목 주석도 그대로 둔다
            if (!kwLead || !h.isEmpty()) h.addAll(hoistItem((SqlTokenizer.Token) null, firstOf(f0.body.parts),
                    f0.alias != null ? f0.alias : lastOf(f0.body.parts)));
            int sc = o.col;
            for (SqlTokenizer.Token t : h) {
                o.tok(t.text);
                o.lineHasComment = true;
                o.nl(sc);
            }
        }
        writeTokens(o, c.keywords, false);
        kwGap(o, b);
        for (int i = 0; i < c.from.size(); i++) {
            SqlParser.FromItem fi = c.from.get(i);
            if (i > 0) {
                List<SqlTokenizer.Token> seps = new ArrayList<SqlTokenizer.Token>();
                if (fi.comma != null) {
                    seps.add(fi.comma);
                } else {
                    seps.addAll(fi.joinWords);
                }
                SqlTokenizer.Token last = fi.alias != null ? fi.alias : lastOf(fi.body.parts);
                writeHoisted(o, hoistItem(seps, firstOf(fi.body.parts), last),
                        fi.comma != null ? b + 7 : opt.leftKeywords ? b : b + 2);
                if (fi.comma != null) {
                    o.nl(b + 5);
                    writeToken(o, fi.comma, false);
                    o.sp();
                } else {
                    o.nl(opt.leftKeywords ? b : b + 2);
                    writeTokens(o, fi.joinWords, false);
                    kwGap(o, b);
                }
            }
            o.ensure();
            o.cont = o.col;
            if (opt.abbreviateInlineViews && fi.kind == SqlParser.FromKind.SUBQUERY) {
                o.tok("(...)");
            } else {
                inFromItem = fi.kind == SqlParser.FromKind.SUBQUERY;
                renderParts(o, fi.body.parts, false);
                inFromItem = false;
            }
            writeToken(o, fi.asTok, true);
            writeToken(o, fi.alias, true);
            if (fi.kind == SqlParser.FromKind.TABLE && opt.spec != null) {
                tableAnn(o, fi.tableName, fi.alias != null ? SqlParser.identName(fi.alias) : null);
            }
            if (fi.onTok != null) {
                o.nl(b + 4);
                writeToken(o, fi.onTok, false);
                o.sp();
                String saveTag = condTag;
                condTag = JOIN_TAG;
                renderCondition(o, fi.on, b + 6, -1);
                condTag = saveTag;
            }
            if (fi.usingTok != null) {
                o.nl(b + 1);
                writeToken(o, fi.usingTok, false);
                if (fi.using != null) {
                    renderGroup(o, fi.using, true);
                }
            }
        }
        restoreHoisted(undoMark);
    }

    // =====================================================================
    // 조건식 (WHERE / ON / HAVING / CONNECT BY ...)
    // =====================================================================

    private static class Pred {
        SqlTokenizer.Token conn; // AND / OR (첫 조건은 보통 null)
        final List<SqlParser.Node> parts = new ArrayList<SqlParser.Node>();
    }

    private static List<Pred> splitPredicates(SqlParser.Expr e) {
        List<Pred> preds = new ArrayList<Pred>();
        Pred cur = new Pred();
        for (SqlParser.Node n : e.parts) {
            if (n instanceof SqlParser.TokNode) {
                SqlTokenizer.Token t = ((SqlParser.TokNode) n).tok;
                if ((t.is("AND") || t.is("OR")) && !t.betweenAnd) {
                    if (!cur.parts.isEmpty() || cur.conn != null) {
                        preds.add(cur);
                    }
                    cur = new Pred();
                    cur.conn = t;
                    continue;
                }
            }
            cur.parts.add(n);
        }
        if (!cur.parts.isEmpty() || cur.conn != null) {
            preds.add(cur);
        }
        return preds;
    }

    private static boolean hasTopLevelAndOr(SqlParser.Expr e) {
        for (SqlParser.Node n : e.parts) {
            if (n instanceof SqlParser.TokNode) {
                SqlTokenizer.Token t = ((SqlParser.TokNode) n).tok;
                if ((t.is("AND") || t.is("OR")) && !t.betweenAnd) {
                    return true;
                }
            }
        }
        return false;
    }

    /** 조건 안의 비교 연산자 위치 [시작, 끝] (없으면 null). 왼쪽이 비어 있으면 null */
    private static int[] findCompareOp(List<SqlParser.Node> parts) {
        for (int i = 0; i < parts.size(); i++) {
            SqlParser.Node n = parts.get(i);
            if (!(n instanceof SqlParser.TokNode)) {
                continue;
            }
            SqlTokenizer.Token t = ((SqlParser.TokNode) n).tok;
            boolean op = (t.type == SqlTokenizer.Type.OPERATOR && SqlParser.COMPARE_OPS.contains(t.text))
                    || t.is("LIKE") || t.is("LIKEC") || t.is("LIKE2") || t.is("LIKE4") || t.is("IN")
                    || t.is("IS") || t.is("BETWEEN");
            if (op) {
                int start = i;
                if (i > 0 && parts.get(i - 1) instanceof SqlParser.TokNode
                        && ((SqlParser.TokNode) parts.get(i - 1)).tok.is("NOT")) {
                    start = i - 1;
                }
                if (start == 0) {
                    return null;
                }
                return new int[]{start, i};
            }
        }
        return null;
    }

    /**
     * 비교 연산자 정렬 위치 계산. preds[i] 를 cols[i] 열에서 시작할 때 왼쪽 피연산자가 끝나는 열의 최댓값.
     * 정렬 대상이 2개 미만이면 -1. ops 에는 각 조건의 연산자 위치(정렬 대상이 아니면 null)를 담는다.
     */
    private int alignTarget(List<List<SqlParser.Node>> preds, List<Integer> cols, List<int[]> ops) {
        int target = -1, count = 0;
        for (int i = 0; i < preds.size(); i++) {
            List<SqlParser.Node> ps = preds.get(i);
            int[] op = findCompareOp(ps);
            if (op != null) {
                Out s = new Out(cols.get(i));
                renderParts(s, ps.subList(0, op[0]), false);
                if (s.multi() || s.col - cols.get(i) > 50) {
                    op = null;
                } else {
                    target = Math.max(target, s.col);
                    count++;
                }
            }
            ops.add(op);
        }
        return count >= 2 ? target : -1;
    }

    private void renderPredicateAligned(Out o, List<SqlParser.Node> parts, int[] op, int target) {
        renderParts(o, parts.subList(0, op[0]), false);
        o.alignTo(target);
        for (int k = op[0]; k <= op[1]; k++) {
            writeToken(o, ((SqlParser.TokNode) parts.get(k)).tok, k > op[0]);
        }
        renderParts(o, parts.subList(op[1] + 1, parts.size()), true, parts.get(op[1]));
    }

    /**
     * 조건을 AND/OR 단위로 줄바꿈해 출력한다.
     * connEnd >= 0 : 두 번째 조건부터 AND/OR 를 connEnd 열에서 끝나게 오른쪽 정렬
     * connLeft >= 0: AND/OR 를 connLeft 열에서 시작 (괄호 안 조건)
     */
    private void renderCondition(Out o, SqlParser.Expr e, int connEnd, int connLeft) {
        renderCondition(o, e, connEnd, connLeft, true);
    }

    private void renderCondition(Out o, SqlParser.Expr e, int connEnd, int connLeft, boolean align) {
        if (e == null || e.isEmpty()) {
            return;
        }
        o.ensure();
        int firstCol = o.col;
        List<Pred> preds = splitPredicates(e);
        int undoMark = hoistUndo.size();
        List<List<SqlTokenizer.Token>> hoisted = new ArrayList<List<SqlTokenizer.Token>>();
        for (int i = 0; i < preds.size(); i++) {
            Pred p = preds.get(i);
            hoisted.add(i == 0 ? new ArrayList<SqlTokenizer.Token>() : hoistItem(p.conn, firstOf(p.parts), lastOf(p.parts)));
        }
        // 내용 시작 열 계산
        List<Integer> cols = new ArrayList<Integer>();
        List<List<SqlParser.Node>> partsList = new ArrayList<List<SqlParser.Node>>();
        for (int i = 0; i < preds.size(); i++) {
            Pred p = preds.get(i);
            int c;
            if (i == 0) {
                c = firstCol + (p.conn != null ? p.conn.text.length() + 1 : 0);
            } else if (connLeft >= 0) {
                c = connLeft + p.conn.text.length() + 1;
            } else {
                c = Math.max(0, connEnd - p.conn.text.length()) + p.conn.text.length() + 1;
            }
            cols.add(c);
            partsList.add(p.parts);
        }
        List<int[]> ops = new ArrayList<int[]>();
        int target = preds.size() >= 2 && align ? alignTarget(partsList, cols, ops) : -1;
        for (int i = 0; i < preds.size(); i++) {
            Pred p = preds.get(i);
            if (i > 0) {
                int cc = connLeft >= 0 ? connLeft : Math.max(0, connEnd - p.conn.text.length());
                writeHoisted(o, hoisted.get(i), cols.get(i));
                o.nl(cc);
                // AND/OR 앞 주석(막아 둔 조건 줄)은 AND/OR 열에 한 줄씩, AND/OR 도 그 열에서 (C16)
                o.cont = cc;
                writeConnComments(o, p.conn);
                writeToken(o, p.conn, false);
                o.sp();
            } else if (p.conn != null) {
                writeToken(o, p.conn, false);
                o.sp();
            }
            o.ensure();
            o.cont = o.col;
            int predAt = o.sb.length();
            if (target >= 0 && ops.get(i) != null) {
                renderPredicateAligned(o, p.parts, ops.get(i), target);
            } else {
                renderParts(o, p.parts, false);
            }
            // 명세 주석: 왼쪽이 단일 컬럼이면 그 컬럼 설명
            if (opt.spec != null) {
                int[] op = findCompareOp(p.parts);
                if (op != null) {
                    SqlParser.Expr left = new SqlParser.Expr();
                    left.parts.addAll(p.parts.subList(0, op[0]));
                    annotateExpr(o, left, condTag);
                } else if (o.sb.indexOf("\n", predAt) < 0) {
                    // ON (A.X = B.X AND A.Y = B.Y) 처럼 괄호로 묶은 조건이 한 줄에 그려졌으면
                    // 안쪽 조건들의 왼쪽 컬럼 설명을 모아 한 번에 (여러 줄로 풀렸으면 안쪽에서 이미 달았다)
                    List<String> ds = new ArrayList<String>();
                    groupDescs(p.parts, ds);
                    if (!ds.isEmpty()) {
                        StringBuilder d = new StringBuilder();
                        for (String x : ds) {
                            d.append(d.length() == 0 ? "" : ", ").append(x);
                        }
                        ann(o, condTag != null ? condTag + d : d.toString());
                    }
                }
            }
        }
        restoreHoisted(undoMark);
    }

    // =====================================================================
    // 식
    // =====================================================================

    /**
     * AND/OR 앞 주석을 지금 열(o.cont)에 한 줄씩 쓰고 토큰에서 뗀다 (restoreHoisted 로 되돌림).
     * iBatis 표식·힌트가 섞이면 손대지 않고 writeToken 에 맡긴다.
     */
    private void writeConnComments(Out o, SqlTokenizer.Token conn) {
        List<SqlTokenizer.Token> l = conn.leadingComments;
        if (!plainComments(l)) {
            return;
        }
        for (SqlTokenizer.Token c : l) {
            o.tok(c.text);
            o.lineHasComment = true;
            o.needNl = true;
        }
        hoistUndo.add(new Object[]{conn, "L", l});
        conn.leadingComments = null;
    }

    private void renderParts(Out o, List<SqlParser.Node> parts, boolean leadingSpace) {
        renderParts(o, parts, leadingSpace, null);
    }

    /**
     * 노드 목록을 간격 규칙에 맞춰 출력한다.
     * before: 이 목록 바로 앞에 있던 노드 (단항 연산자 판단용, 없으면 null)
     */
    private void renderParts(Out o, List<SqlParser.Node> parts, boolean leadingSpace, SqlParser.Node before) {
        SqlParser.Node prev = null;
        boolean prevUnary = false;
        SqlParser.Node prevPrev = before;
        for (int i = 0; i < parts.size(); i++) {
            SqlParser.Node n = parts.get(i);
            boolean space = prev == null ? leadingSpace : (!prevUnary && needSpace(prev, n));
            if (!space && prev != null && lastTokenOf(prev) != null && lastTokenOf(prev).isSym("-")
                    && n.first() != null && n.first().text.startsWith("-")) {
                space = true; // "- -" 를 붙이면 "--"(주석)이 되므로 반드시 띄운다
            }
            if (n instanceof SqlParser.TokNode) {
                SqlTokenizer.Token t = ((SqlParser.TokNode) n).tok;
                writeToken(o, t, space);
                boolean unary = (t.isSym("-") || t.isSym("+")) && isOperandStart(prev == null ? prevPrev : prev);
                prevUnary = unary;
            } else if (n instanceof SqlParser.GroupNode) {
                if (space) {
                    o.sp();
                }
                renderGroup(o, (SqlParser.GroupNode) n, false);
                prevUnary = false;
            } else {
                if (space) {
                    o.sp();
                }
                renderCase(o, (SqlParser.CaseNode) n);
                prevUnary = false;
            }
            prev = n;
        }
    }

    /** 이 노드 다음 토큰은 피연산자 시작인지 (즉, 뒤의 - / + 는 단항) */
    private static boolean isOperandStart(SqlParser.Node prev) {
        if (prev == null) {
            return true;
        }
        if (!(prev instanceof SqlParser.TokNode)) {
            return false;
        }
        SqlTokenizer.Token t = ((SqlParser.TokNode) prev).tok;
        switch (t.type) {
            case OPERATOR: case COMMA: case LPAREN:
                return true;
            case WORD:
                return SqlParser.KEYWORDS.contains(t.upper()) && !t.is("END") && !t.is("NULL");
            default:
                return false;
        }
    }

    private static SqlTokenizer.Token lastTokenOf(SqlParser.Node n) {
        if (n instanceof SqlParser.TokNode) {
            return ((SqlParser.TokNode) n).tok;
        }
        if (n instanceof SqlParser.GroupNode) {
            return ((SqlParser.GroupNode) n).close;
        }
        return ((SqlParser.CaseNode) n).endTok;
    }

    private static boolean needSpace(SqlParser.Node prev, SqlParser.Node n) {
        SqlTokenizer.Token a = lastTokenOf(prev);
        if (n instanceof SqlParser.GroupNode) {
            if (((SqlParser.GroupNode) n).functionCall) {
                return false;
            }
            return !(a != null && (a.type == SqlTokenizer.Type.DOT || a.isSym("@")));
        }
        SqlTokenizer.Token b = n.first();
        if (a == null || b == null) {
            return true;
        }
        if (b.type == SqlTokenizer.Type.COMMA || b.type == SqlTokenizer.Type.DOT || a.type == SqlTokenizer.Type.DOT
                || b.type == SqlTokenizer.Type.OUTER_JOIN || b.type == SqlTokenizer.Type.SEMICOLON) {
            return false;
        }
        if (a.isSym("@") || b.isSym("@") || a.isSym("%") || b.isSym("%")) {
            return false;
        }
        return true;
    }

    /** 괄호 그룹: 서브쿼리 / 인자 목록 (필요하면 인자 단위 줄바꿈) */
    private void renderGroup(Out o, SqlParser.GroupNode g, boolean space) {
        boolean fromItem = inFromItem;
        inFromItem = false;
        if (space) {
            o.sp();
        }
        o.ensure();
        if (g.query != null) {
            if (singleLine) {
                writeToken(o, g.open, false);
                o.ensure();
                o.tok("SELECT ...");
            } else {
                String one = fromItem ? null : inlineQuery(g);
                if (one != null && o.col + Out.width(one) + 2 <= exprWidth()) {
                    writeToken(o, g.open, false);
                    o.tok(one);
                    writeToken(o, g.close, false);
                    return;
                }
                int m = hoistUndo.size();
                openSubquery(o, g);
                renderQuery(o, g.query, o.col);
                restoreHoisted(m);
            }
            writeToken(o, g.close, false);
            return;
        }
        int c0 = o.col;
        Out inline = new Out(c0);
        inline.cont = c0 + 1;
        // 닫는 괄호 바로 뒤 주석은 한 줄 판정·폭 계산에서 빼고, 판정 뒤에 붙인다 (요구사항 2-6)
        List<SqlTokenizer.Token> tail = g.close == null ? null : g.close.trailingComments;
        if (tail != null) {
            g.close.trailingComments = null;
        }
        try {
            renderGroupInline(inline, g);
        } finally {
            if (tail != null) {
                g.close.trailingComments = tail;
            }
        }
        boolean fits = !inline.multi() && inline.col <= exprWidth();
        int inlineCol = inline.col;
        writeTrailing(inline, tail);
        boolean deep = g.functionCall && functionDepth(g) >= opt.funcNestBreak && g.args.size() > 1
                && (!opt.compactExpr || inlineCol > opt.maxWidth);
        if (singleLine || (fits && !deep)) {
            o.append(inline);
            return;
        }
        if (g.args.size() == 1 && hasTopLevelAndOr(g.args.get(0))) {
            // 괄호로 묶인 조건: AND/OR 를 괄호 다음 열에 맞춰 줄바꿈
            writeToken(o, g.open, false);
            o.ensure();
            renderCondition(o, g.args.get(0), -1, o.col);
            writeToken(o, g.close, false);
            return;
        }
        if (g.args.size() <= 1) {
            o.append(inline);
            return;
        }
        // 인자 단위 줄바꿈: 첫 인자는 괄호 바로 뒤, 다음 인자부터는 ", " 를 앞에 두고 첫 인자 열에 맞춤
        writeToken(o, g.open, false);
        int argCol = c0 + 1;
        for (int i = 0; i < g.args.size(); i++) {
            if (i > 0) {
                o.nl(Math.max(0, argCol - 2));
                writeToken(o, g.commas.get(i - 1), false);
                o.sp();
            }
            o.ensure();
            o.cont = o.col;
            renderParts(o, g.args.get(i).parts, false);
        }
        writeToken(o, g.close, false);
    }

    private void renderGroupInline(Out o, SqlParser.GroupNode g) {
        writeToken(o, g.open, false);
        for (int i = 0; i < g.args.size(); i++) {
            if (i > 0) {
                writeToken(o, g.commas.get(i - 1), false);
            }
            renderParts(o, g.args.get(i).parts, i > 0);
        }
        writeToken(o, g.close, false);
    }

    /** 함수 중첩 깊이 (NVL(SUBSTR(TO_CHAR(x))) = 3) */
    static int functionDepth(SqlParser.Node n) {
        int d = 0;
        if (n instanceof SqlParser.GroupNode) {
            SqlParser.GroupNode g = (SqlParser.GroupNode) n;
            for (SqlParser.Expr a : g.args) {
                for (SqlParser.Node c : a.parts) {
                    d = Math.max(d, functionDepth(c));
                }
            }
            return g.functionCall ? d + 1 : d;
        }
        if (n instanceof SqlParser.CaseNode) {
            SqlParser.CaseNode c = (SqlParser.CaseNode) n;
            List<SqlParser.Expr> es = new ArrayList<SqlParser.Expr>();
            es.add(c.subject);
            for (SqlParser.When w : c.whens) {
                es.add(w.cond);
                es.add(w.result);
            }
            es.add(c.elseExpr);
            for (SqlParser.Expr e : es) {
                if (e != null) {
                    for (SqlParser.Node x : e.parts) {
                        d = Math.max(d, functionDepth(x));
                    }
                }
            }
        }
        return d;
    }

    /** CASE: WHEN/ELSE 는 같은 열, END 는 CASE 열, THEN 세로 정렬 */
    private void renderCase(Out o, SqlParser.CaseNode c) {
        o.ensure();
        int c0 = o.col;
        writeToken(o, c.caseTok, false);
        if (c.subject != null) {
            renderParts(o, c.subject.parts, true);
        }
        if (singleLine) {
            for (SqlParser.When w : c.whens) {
                writeToken(o, w.whenTok, true);
                renderParts(o, w.cond.parts, true);
                writeToken(o, w.thenTok, true);
                renderParts(o, w.result.parts, true);
            }
            if (c.elseTok != null) {
                writeToken(o, c.elseTok, true);
                renderParts(o, c.elseExpr.parts, true);
            }
            writeToken(o, c.endTok, true);
            return;
        }
        o.sp();
        o.ensure();
        int whenCol = o.col;
        // THEN 정렬 위치
        List<Out> conds = new ArrayList<Out>();
        int target = -1;
        boolean allSingle = true;
        for (SqlParser.When w : c.whens) {
            Out s = new Out(whenCol + w.whenTok.text.length() + 1);
            s.cont = s.col;
            renderParts(s, w.cond.parts, false);
            if (opt.compactExpr && !s.multi() && s.col > opt.maxWidth && hasTopLevelAndOr(w.cond)) {
                // 긴 식 읽기 쉽게: 한 줄로 너무 긴 WHEN 조건은 AND/OR 마다 줄을 바꾼다
                s = new Out(whenCol + w.whenTok.text.length() + 1);
                s.cont = s.col;
                renderCondition(s, w.cond, -1, s.col);
            }
            conds.add(s);
            if (s.multi()) {
                allSingle = false;
            } else {
                target = Math.max(target, s.col);
            }
        }
        if (!allSingle) {
            target = -1;
        }
        // 긴 식 읽기 쉽게: 조건이나 결과가 여러 줄이거나 한 줄이 너무 길면 THEN 을 WHEN 아래 줄로
        boolean thenBelow = false;
        if (opt.compactExpr) {
            for (int i = 0; i < c.whens.size() && !thenBelow; i++) {
                Out r = new Out(whenCol + 5);
                r.cont = r.col;
                int m = hoistUndo.size();
                renderParts(r, c.whens.get(i).result.parts, false);
                restoreHoisted(m);
                int lineEnd = (target >= 0 ? target : conds.get(i).col) + 6 + (r.col - (whenCol + 5));
                thenBelow = !allSingle || r.multi() || lineEnd > opt.maxWidth;
            }
        }
        for (int i = 0; i < c.whens.size(); i++) {
            SqlParser.When w = c.whens.get(i);
            if (i > 0) {
                o.nl(whenCol);
            }
            writeToken(o, w.whenTok, false);
            o.sp();
            o.ensure();
            o.append(conds.get(i));
            if (thenBelow) {
                o.nl(whenCol);
                writeToken(o, w.thenTok, false);
            } else if (target >= 0) {
                o.alignTo(target);
                writeToken(o, w.thenTok, false);
            } else {
                writeToken(o, w.thenTok, true);
            }
            o.sp();
            o.ensure();
            o.cont = o.col;
            renderParts(o, w.result.parts, false);
        }
        if (c.elseTok != null) {
            o.nl(whenCol);
            writeToken(o, c.elseTok, false);
            o.sp();
            o.ensure();
            o.cont = o.col;
            renderParts(o, c.elseExpr.parts, false);
        }
        o.nl(c0);
        writeToken(o, c.endTok, false);
    }

    // =====================================================================
    // 테이블 명세: 주석 / 존재 확인
    // =====================================================================

    /** 식이 가리키는 컬럼이 하나뿐이면 그 컬럼 설명을 줄 끝 주석으로 예약 */
    private void annotateExpr(Out o, SqlParser.Expr e) {
        annotateExpr(o, e, null);
    }

    /**
     * 조건 조각이 괄호 하나((...), 서브쿼리·함수 아님)뿐이면 그 안의 AND/OR 조건마다
     * 왼쪽이 단일 컬럼일 때의 설명을 겹치지 않게 모은다 (괄호가 겹쳐 있으면 안쪽까지).
     */
    private void groupDescs(List<SqlParser.Node> parts, List<String> out) {
        if (parts.size() != 1 || !(parts.get(0) instanceof SqlParser.GroupNode)) {
            return;
        }
        SqlParser.GroupNode g = (SqlParser.GroupNode) parts.get(0);
        if (g.query != null || g.functionCall || g.args.size() != 1) {
            return;
        }
        for (Pred q : splitPredicates(g.args.get(0))) {
            int[] op = findCompareOp(q.parts);
            if (op == null) {
                groupDescs(q.parts, out);
                continue;
            }
            SqlParser.Expr left = new SqlParser.Expr();
            left.parts.addAll(q.parts.subList(0, op[0]));
            String d = columnDescOf(left);
            if (d != null && !d.isEmpty() && !out.contains(d)) {
                out.add(d);
            }
        }
    }

    /** 식이 가리키는 컬럼이 하나뿐이면 그 컬럼의 명세 설명 (없으면 null) */
    private String columnDescOf(SqlParser.Expr e) {
        List<SqlParser.ColumnRef> refs = new ArrayList<SqlParser.ColumnRef>();
        SqlParser.findColumnRefs(e, refs);
        Set<String> distinct = new HashSet<String>();
        for (SqlParser.ColumnRef r : refs) {
            distinct.add(r.toString());
        }
        if (distinct.size() != 1) {
            return null;
        }
        SqlParser.ColumnRef r = refs.get(0);
        String table = resolveTable(r);
        return table == null ? null : opt.spec.columnDesc(table, r.column);
    }

    /** tag 가 있으면 설명 앞에 붙인다 (ON 조건의 "조인: ") */
    private void annotateExpr(Out o, SqlParser.Expr e, String tag) {
        if (opt.spec == null || e == null) {
            return;
        }
        List<SqlParser.ColumnRef> refs = new ArrayList<SqlParser.ColumnRef>();
        SqlParser.findColumnRefs(e, refs);
        Set<String> distinct = new HashSet<String>();
        for (SqlParser.ColumnRef r : refs) {
            distinct.add(r.toString());
        }
        if (distinct.size() != 1) {
            return;
        }
        SqlParser.ColumnRef r = refs.get(0);
        String table = resolveTable(r);
        if (table != null) {
            String d = opt.spec.columnDesc(table, r.column);
            ann(o, tag != null && d != null && !d.isEmpty() ? tag + d : d);
        }
    }

    /** 테이블 설명 앞 표기: SELECT 컬럼 설명과 갈라 보이게 */
    static final String TABLE_TAG = "[\uD14C\uC774\uBE14] ";
    /** ON 조건 컬럼 설명 앞 표기 */
    static final String JOIN_TAG = "\uC870\uC778: ";
    /** 문장 맨 위 별칭표 머리말 ("-- 테이블: O=주문, C=고객") */
    static final String HEADER_HEAD = "-- \uD14C\uC774\uBE14: ";
    /** 지금 그리는 조건의 설명 표기 (ON 조건이면 JOIN_TAG) */
    private String condTag;
    /** 지금 그리는 문장의 별칭표 항목 {별칭, 설명, 블록 번호, 깊이}, 나온 차례. null 이면 별칭표를 만들지 않는다 */
    private List<String[]> headerEnts;
    /** 지금 그리는 SELECT 블록 번호 (안쪽이 위) */
    private final Deque<Integer> blockIds = new ArrayDeque<Integer>();
    private int blockSeq;

    private void startHeaders(boolean on) {
        headerEnts = on && opt.aliasHeader ? new ArrayList<String[]>() : null;
    }

    /**
     * 모은 별칭표 항목을 끼워 넣는다. 블록마다 그 블록의 테이블만 적는다: 바깥 쿼리는 문장 맨 위(stmtPos),
     * 괄호 안 서브쿼리는 그 여는 괄호 옆(SELECT 바로 윗줄 끝).
     * stmtPos 는 문장이 시작하는 자리(그 줄의 base 열), base 는 문장 기준 열.
     */
    private void applyHeaders(Out o, int stmtPos, int base) {
        List<String[]> ents = headerEnts;
        headerEnts = null;
        if (ents == null || ents.isEmpty()) {
            o.selAt.clear();
            return;
        }
        // 블록마다 그 블록의 테이블만: 괄호 안 서브쿼리(인라인 뷰·WITH·스칼라 서브쿼리 등)는 그 여는 괄호 옆에,
        // 따로 달 자리가 없는 블록(바깥 쿼리, UNION 갈래 등)은 문장 맨 위에
        List<String> top = new ArrayList<String>();
        final Map<Integer, List<String>> local = new HashMap<Integer, List<String>>();
        for (String[] e : ents) {
            String entry = e[0] + "=" + e[1];
            Integer blk = Integer.valueOf(e[2]);
            if (o.selAt.containsKey(blk)) {
                List<String> l = local.get(blk);
                if (l == null) {
                    l = new ArrayList<String>();
                    local.put(blk, l);
                }
                addOnce(l, entry);
            }
        }
        Set<String> placed = new HashSet<String>();
        for (List<String> l : local.values()) {
            placed.addAll(l);
        }
        for (String[] e : ents) {
            String entry = e[0] + "=" + e[1];
            if (o.selAt.containsKey(Integer.valueOf(e[2]))) {
                continue;
            }
            // 안쪽 블록인데 자리가 없는 것은 길이를 재려고 미리 그려 본 서브쿼리일 수 있다: 그 서브쿼리 자리에 이미 적었으면 맨 위에 또 적지 않는다
            if (Integer.parseInt(e[3]) > 1 && placed.contains(entry)) {
                continue;
            }
            addOnce(top, entry);
        }
        // 뒤쪽 자리부터 끼워 넣어야 앞쪽 위치가 밀리지 않는다
        List<int[]> spots = new ArrayList<int[]>();
        for (Map.Entry<Integer, List<String>> le : local.entrySet()) {
            int[] p = o.selAt.get(le.getKey());
            spots.add(new int[]{p[0], p[1], le.getKey()});
        }
        o.selAt.clear();
        java.util.Collections.sort(spots, new java.util.Comparator<int[]>() {
            public int compare(int[] a, int[] b) {
                return b[0] - a[0];
            }
        });
        for (int[] sp : spots) {
            List<String> lines = headerLines(local.get(sp[2]));
            if (lines.isEmpty() || precededBy(o.sb, sp[0], lines.get(lines.size() - 1))) {
                continue; // 다시 정렬한 경우: 이미 같은 별칭표가 SELECT 바로 위에 있다
            }
            int pe = parenLineEnd(o.sb, sp[0]);
            if (pe >= 0) {
                // 괄호가 윗줄 끝에 있으면(WITH X AS () 그 괄호 옆에, SELECT 줄은 그대로
                StringBuilder h = new StringBuilder();
                for (String l : lines) {
                    h.append(h.length() == 0 ? " " : "\n" + spaces(sp[1])).append(l);
                    o.annos.add(l);
                }
                o.insertAt(pe, h.toString());
                continue;
            }
            // 여는 괄호 옆에 주석, SELECT 는 다음 줄 같은 열 (openSubquery 가 괄호 뒤 주석을 그리는 모양과 같게)
            StringBuilder h = new StringBuilder();
            for (String l : lines) {
                h.append(h.length() == 0 && sp[0] > 0 && o.sb.charAt(sp[0] - 1) == '(' ? " " : "").append(l).append('\n').append(spaces(sp[1]));
                o.annos.add(l);
            }
            o.insertAt(sp[0], h.toString());
        }
        List<String> hl = headerLines(top);
        if (!hl.isEmpty() && !startsWithHeader(o.sb.substring(stmtPos), hl)) {
            StringBuilder h = new StringBuilder();
            for (String l : hl) {
                h.append(l).append('\n').append(spaces(base));
                o.annos.add(l);
            }
            o.insertAt(stmtPos, h.toString());
        }
    }

    /** 버퍼 끝이 여는 괄호 바로 뒤이거나, 여는 괄호 옆에 주석을 단 다음 줄 첫머리인가 */
    private static boolean afterOpenParen(StringBuilder sb) {
        int n = sb.length();
        if (n > 0 && sb.charAt(n - 1) == '(') {
            return true;
        }
        int i = n - 1;
        while (i >= 0 && sb.charAt(i) == ' ') {
            i--;
        }
        if (i < 0 || sb.charAt(i) != '\n') {
            return false;
        }
        int ls = sb.lastIndexOf("\n", i - 1) + 1;
        return PAREN_COMMENT.matcher(sb.substring(ls, i)).find() || parenLineEnd(sb, n) >= 0;
    }

    /** pos 가 줄 첫머리(공백만 앞에)이고 윗줄이 여는 괄호로 끝나면(WITH X AS ( 다음 줄 SELECT) 그 괄호 다음 자리, 아니면 -1 */
    private static int parenLineEnd(CharSequence sb, int pos) {
        int i = pos - 1;
        while (i >= 0 && sb.charAt(i) == ' ') {
            i--;
        }
        if (i < 0 || sb.charAt(i) != '\n') {
            return -1;
        }
        i--;
        while (i >= 0 && sb.charAt(i) == ' ') {
            i--;
        }
        return i >= 0 && sb.charAt(i) == '(' ? i + 1 : -1;
    }

    private static final java.util.regex.Pattern PAREN_COMMENT = java.util.regex.Pattern.compile("\\(\\s*--[^\\n]*$");

    private static void addOnce(List<String> l, String s) {
        if (!l.contains(s)) {
            l.add(s);
        }
    }

    /** pos 앞이 (같은 줄 공백만 지나) 바로 윗줄 끝의 line 주석이면 true */
    private static boolean precededBy(CharSequence sb, int pos, String line) {
        int i = pos - 1;
        while (i >= 0 && sb.charAt(i) == ' ') {
            i--;
        }
        if (i < 0 || sb.charAt(i) != '\n') {
            return false;
        }
        String before = sb.subSequence(0, i).toString();
        while (before.endsWith(" ")) {
            before = before.substring(0, before.length() - 1);
        }
        return before.endsWith(line);
    }

    /** 테이블 설명을 줄 끝에 예약하고 별칭표 항목에 더한다. label 은 별칭(없으면 테이블명) */
    private void tableAnn(Out o, String table, String label) {
        if (opt.spec == null || table == null) {
            return;
        }
        String d = opt.spec.tableDesc(table);
        if (d == null || d.isEmpty() || !opt.specComments) {
            return;
        }
        ann(o, TABLE_TAG + d);
        if (headerEnts != null) {
            if (label == null) {
                int dot = table.lastIndexOf('.');
                label = dot >= 0 ? table.substring(dot + 1) : table;
            }
            d = d.replace('\n', ' ').replace('\r', ' ');
            if (Boolean.TRUE.equals(XML_ESCAPE_ANNO.get())) {
                d = d.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
            }
            headerEnts.add(new String[]{label, d, String.valueOf(blockIds.isEmpty() ? 0 : blockIds.peek().intValue()),
                String.valueOf(blockIds.size())});
        }
    }

    /** INSERT·MERGE 대상 식의 마지막 낱말(별칭, 없으면 테이블명). 스키마는 뺀다 */
    private static String targetLabel(SqlParser.Expr target) {
        List<SqlTokenizer.Token> ts = new ArrayList<SqlTokenizer.Token>();
        SqlParser.collectTokens(target, ts);
        if (ts.isEmpty()) {
            return null;
        }
        SqlTokenizer.Token t = ts.get(ts.size() - 1);
        return t.type == SqlTokenizer.Type.WORD || t.type == SqlTokenizer.Type.QUOTED_IDENT ? SqlParser.identName(t) : null;
    }

    /** 모은 별칭표 항목을 "-- 테이블: ..." 줄들로. 한 줄이 120자를 넘으면 다음 줄로 나눈다. 없으면 빈 목록 */
    private List<String> headerLines(List<String> headerTabs) {
        List<String> lines = new ArrayList<String>();
        if (headerTabs == null || headerTabs.isEmpty()) {
            return lines;
        }
        StringBuilder cur = new StringBuilder(HEADER_HEAD);
        boolean first = true;
        for (String e : headerTabs) {
            if (!first && cur.length() + 2 + e.length() > opt.maxWidth) {
                lines.add(cur.toString());
                cur = new StringBuilder(HEADER_HEAD);
                first = true;
            }
            if (!first) {
                cur.append(", ");
            }
            cur.append(e);
            first = false;
        }
        lines.add(cur.toString());
        return lines;
    }

    /** text 가 이미 같은 별칭표로 시작하면(다시 정렬한 경우) true */
    private static boolean startsWithHeader(String text, List<String> header) {
        String[] ls = text.split("\n", -1);
        if (ls.length < header.size()) {
            return false;
        }
        for (int i = 0; i < header.size(); i++) {
            if (!ls[i].trim().equals(header.get(i))) {
                return false;
            }
        }
        return true;
    }

    /** 현재 범위에서 컬럼 참조의 테이블 찾기 */
    private String resolveTable(SqlParser.ColumnRef r) {
        if (r.qualifier != null) {
            for (Map<String, String> s : scopes) {
                if (s.containsKey(r.qualifier)) {
                    return s.get(r.qualifier);
                }
            }
            return null;
        }
        Map<String, String> s = scopes.peek();
        if (s == null) {
            return null;
        }
        List<String> tables = opt.spec.tablesHaving(new ArrayList<String>(new HashSet<String>(s.values())), r.column);
        return tables.size() == 1 ? tables.get(0) : null;
    }

    /** 명세가 있을 때: 명세에 없는 테이블/컬럼을 경고로 알린다. */
    private void checkSpec(List<SqlParser.Statement> sts, List<SqlTokenizer.Issue> issues) {
        Set<String> cteNames = new HashSet<String>();
        List<SqlParser.SelectBlock> blocks = new ArrayList<SqlParser.SelectBlock>();
        for (SqlParser.Statement st : sts) {
            if (st.query != null) {
                collectBlocks(st.query, blocks, cteNames);
            }
        }
        for (SqlParser.SelectBlock b : blocks) {
            Map<String, String> scope = new HashMap<String, String>();
            SqlParser.Clause f = b.get(SqlParser.ClauseKind.FROM);
            if (f == null) {
                continue;
            }
            for (SqlParser.FromItem fi : f.from) {
                if (fi.kind != SqlParser.FromKind.TABLE || cteNames.contains(fi.tableName)) {
                    continue;
                }
                if (!opt.spec.hasTable(fi.tableName)) {
                    SqlTokenizer.Token t = fi.body.firstToken();
                    issues.add(new SqlTokenizer.Issue(t.line, t.col, "\uc124\uba85\uc774 \ub4f1\ub85d\ub418\uc9c0 \uc54a\uc740 \ud14c\uc774\ube14\uc785\ub2c8\ub2e4: " + fi.tableName, true));
                } else {
                    scope.put(fi.refName(), fi.tableName);
                }
            }
            List<SqlParser.Expr> exprs = new ArrayList<SqlParser.Expr>();
            for (SqlParser.Item it : b.items) {
                exprs.add(it.expr);
            }
            for (SqlParser.Clause c : b.clauses) {
                for (SqlParser.Item it : c.items) {
                    exprs.add(it.expr);
                }
                for (SqlParser.FromItem fi : c.from) {
                    exprs.add(fi.on);
                }
                exprs.add(c.cond);
            }
            for (SqlParser.Expr e : exprs) {
                List<SqlParser.ColumnRef> refs = new ArrayList<SqlParser.ColumnRef>();
                SqlParser.findColumnRefs(e, refs);
                for (SqlParser.ColumnRef r : refs) {
                    if (r.qualifier != null && scope.containsKey(r.qualifier)
                            && !opt.spec.hasColumn(scope.get(r.qualifier), r.column)) {
                        issues.add(new SqlTokenizer.Issue(r.token.line, r.token.col, "\uc124\uba85\uc774 \ub4f1\ub85d\ub418\uc9c0 \uc54a\uc740 \uceec\ub7fc\uc785\ub2c8\ub2e4: "
                                + scope.get(r.qualifier) + "." + r.column, true));
                    }
                }
            }
        }
    }

    /** 쿼리 안의 모든 SELECT 블록 (서브쿼리 포함) 과 WITH 이름 */
    static void collectBlocks(SqlParser.QueryNode q, List<SqlParser.SelectBlock> out, Set<String> cteNames) {
        if (q.with != null) {
            for (SqlParser.Cte c : q.with.ctes) {
                cteNames.add(SqlParser.identName(c.name));
                if (c.body.query != null) {
                    collectBlocks(c.body.query, out, cteNames);
                }
            }
        }
        for (Object br : q.branches) {
            if (br instanceof SqlParser.SelectBlock) {
                SqlParser.SelectBlock b = (SqlParser.SelectBlock) br;
                out.add(b);
                List<SqlParser.QueryNode> subs = new ArrayList<SqlParser.QueryNode>();
                for (SqlParser.Item it : b.items) {
                    SqlParser.findSubqueries(it.expr, subs);
                }
                for (SqlParser.Clause c : b.clauses) {
                    for (SqlParser.FromItem fi : c.from) {
                        if (fi.subquery != null) {
                            subs.add(fi.subquery);
                        }
                        SqlParser.findSubqueries(fi.on, subs);
                    }
                    SqlParser.findSubqueries(c.cond, subs);
                    for (SqlParser.Item it : c.items) {
                        SqlParser.findSubqueries(it.expr, subs);
                    }
                }
                for (SqlParser.QueryNode s : subs) {
                    collectBlocks(s, out, cteNames);
                }
            } else if (((SqlParser.GroupNode) br).query != null) {
                collectBlocks(((SqlParser.GroupNode) br).query, out, cteNames);
            }
        }
    }
}
