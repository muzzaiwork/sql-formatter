import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 1단계: Tokenizer(Lexer)
 *
 * Oracle SQL(및 iBatis 태그 안의 SQL 조각)을 토큰으로 나눈다.
 * - 키워드/식별자(WORD), 따옴표 식별자("..."), 문자열 리터럴('...', '' 이스케이프, q'[...]', N'...'),
 *   숫자, 연산자, 괄호, 쉼표, 주석(--, 블록 주석), 힌트(블록 주석 + 기호),
 *   바인드 변수(:var, #var#, $var$), Oracle 아우터 조인 기호 (+)
 * - XML 엔티티(&lt; &gt; &amp;)는 비교 연산자 토큰으로 인식하되 원문 그대로 둔다.
 * - 공백/줄바꿈은 토큰으로 만들지 않는다(포매팅 전후 비교 기준이 "공백 제외 토큰 목록"이므로).
 * - 닫히지 않은 따옴표/주석은 예외 대신 Issue 로 기록하고 끝까지 토큰을 만든다.
 *
 * 이 파일 하나만으로 컴파일된다. (javac -encoding UTF-8 SqlTokenizer.java)
 */
public class SqlTokenizer {

    /** 토큰 종류 */
    public enum Type {
        WORD,          // 키워드, 식별자 (대문자로 바꿔도 의미가 같다)
        QUOTED_IDENT,  // "Mixed Case" 식별자 (원문 유지)
        STRING,        // 문자열 리터럴 (원문 유지)
        NUMBER,        // 숫자
        BIND,          // :var, #var#, $var$ (원문 유지)
        OPERATOR,      // = <> != >= <= < > + - * / || 등
        LPAREN,        // (
        RPAREN,        // )
        COMMA,         // ,
        DOT,           // .
        SEMICOLON,     // ;
        OUTER_JOIN,    // (+)
        LINE_COMMENT,  // -- ...
        BLOCK_COMMENT, // 블록 주석
        HINT,          // 힌트 주석
        OTHER          // 그 밖의 문자
    }

    /** 토큰 하나. line/col 은 1부터 시작한다. */
    public static class Token {
        public final Type type;
        public final String text;   // 원문 텍스트
        public final int line;
        public final int col;
        /** 토큰화한 원문 문자열 안의 시작/끝 위치 (원문 구간을 그대로 보존할 때 사용) */
        public int start = -1;
        public int end = -1;
        /** 앞에 붙은 주석(파서가 채운다) */
        public List<Token> leadingComments;
        /** 같은 줄 뒤에 붙은 주석(파서가 채운다) */
        public List<Token> trailingComments;
        /** BETWEEN ... AND 의 AND 처럼 조건 분리 기준이 아닌 AND 표시(파서가 채운다) */
        public boolean betweenAnd;

        public Token(Type type, String text, int line, int col) {
            this.type = type;
            this.text = text;
            this.line = line;
            this.col = col;
        }

        public boolean isComment() {
            return type == Type.LINE_COMMENT || type == Type.BLOCK_COMMENT;
        }

        /** 대소문자 무시 비교용 대문자 텍스트 (WORD 만 대문자화) */
        public String upper() {
            return type == Type.WORD ? text.toUpperCase(Locale.ROOT) : text;
        }

        /** 출력용 텍스트: WORD/NUMBER 는 대문자, 나머지는 원문 그대로 */
        public String display() {
            if (type == Type.WORD) {
                return upperKeepBinds(text);
            }
            if (type == Type.NUMBER) {
                return text.toUpperCase(Locale.ROOT);
            }
            return text;
        }

        /** 같은 WORD 인지 (대소문자 무시) */
        public boolean is(String word) {
            return type == Type.WORD && text.equalsIgnoreCase(word);
        }

        /** 연산자/기호 텍스트 비교 */
        public boolean isSym(String sym) {
            return type != Type.WORD && type != Type.STRING && type != Type.QUOTED_IDENT
                    && !isComment() && text.equals(sym);
        }

        /**
         * 포매팅 전후 비교용 키. 공백은 이미 빠져 있고,
         * 대소문자를 바꿔도 되는 WORD/NUMBER 만 대문자로 맞춘다.
         * (문자열, 주석, 따옴표 식별자, 바인드 변수는 원문 그대로 비교)
         */
        public String compareKey() {
            return type.name() + ":" + display();
        }

        @Override
        public String toString() {
            return type + "[" + text + "]@" + line + ":" + col;
        }
    }

    /**
     * 식별자를 대문자로 바꾸되, 식별자에 붙은 iBatis 바인드 구간($param$, #param#)은 원문 그대로 둔다.
     * 예: amt_$mm$ → AMT_$mm$, tb_$yyyy$_hist → TB_$yyyy$_HIST (iBatis 프로퍼티 이름은 대소문자를 구분)
     * V$SESSION 처럼 짝이 없는 $ 는 일반 글자로 보고 대문자화한다.
     */
    static String upperKeepBinds(String text) {
        if (text.indexOf('$') < 0 && text.indexOf('#') < 0) {
            return text.toUpperCase(Locale.ROOT);
        }
        StringBuilder sb = new StringBuilder(text.length());
        int i = 0;
        while (i < text.length()) {
            char ch = text.charAt(i);
            if (ch == '$' || ch == '#') {
                boolean brace = i + 1 < text.length() && text.charAt(i + 1) == '{';
                int close = brace ? text.indexOf('}', i + 2) : text.indexOf(ch, i + 1);
                if (close > i + 1) {
                    sb.append(text, i, close + 1); // 바인드 구간은 원문 그대로
                    i = close + 1;
                    continue;
                }
            }
            sb.append(Character.toUpperCase(ch));
            i++;
        }
        return sb.toString();
    }

    /** 오류/경고 정보 (위치 + 원인) */
    public static class Issue {
        public final int line;
        public final int col;
        public final String message;
        public final boolean warning; // true: 경고(포매팅은 계속), false: 오류(포매팅 중단)

        public Issue(int line, int col, String message, boolean warning) {
            this.line = line;
            this.col = col;
            this.message = message;
            this.warning = warning;
        }

        @Override
        public String toString() {
            return (warning ? "[\uACBD\uACE0] " : "") + "Line " + line + ", Column " + col + ": " + message;
        }
    }

    // ------------------------------------------------------------------

    private final String src;
    private int pos;
    private int line;
    private int col;
    private final List<Token> tokens = new ArrayList<Token>();
    private final List<Issue> issues = new ArrayList<Issue>();
    // 닫히지 않은 따옴표가 하나라도 있으면, 여러 줄에 걸친(= 따옴표 누락으로 길게 삼킨) 문자열을 원인 의심으로 표시한다.
    private boolean sawUnterminatedString;
    private final List<int[]> multiLineStrings = new ArrayList<int[]>(); // {시작줄, 시작열, 끝줄}
    private final List<int[]> sqlLikeStrings = new ArrayList<int[]>();   // {시작줄, 시작열}
    /** 문자열 안에 'AND 이름 =' 처럼 조건 모양이 있으면 닫는 따옴표 누락 의심 */
    private static final java.util.regex.Pattern SQL_INSIDE = java.util.regex.Pattern.compile(
            "(?i)\\s(and|or)\\s+[a-z_][a-z0-9_$#]*(\\.[a-z_][a-z0-9_$#]*)?\\s*(=|<|>|!=|like\\b|in\\b|is\\b|between\\b)");

    public SqlTokenizer(String src) {
        this(src, 1, 1);
    }

    /** iBatis 처럼 문서 중간의 SQL 조각을 토큰화할 때, 원문 기준 시작 위치를 넘겨 오류 위치를 맞춘다. */
    public SqlTokenizer(String src, int startLine, int startCol) {
        this.src = src == null ? "" : src;
        this.line = startLine;
        this.col = startCol;
    }

    /** 편의 메서드: 토큰 목록만 필요할 때 */
    public static List<Token> tokenize(String sql) {
        return new SqlTokenizer(sql).run();
    }

    public List<Issue> getIssues() {
        return issues;
    }

    public List<Token> run() {
        while (pos < src.length()) {
            char c = src.charAt(pos);
            if (Character.isWhitespace(c)) {
                advance(1);
                continue;
            }
            int sl = line, sc = col, start = pos;
            if (c == '-' && peek(1) == '-') {
                readLineComment(sl, sc, start);
            } else if (c == '/' && peek(1) == '*') {
                readBlockComment(sl, sc, start);
            } else if (c == '\'') {
                readString(sl, sc, start, 0);
            } else if ((c == 'n' || c == 'N') && peek(1) == '\'') {
                readString(sl, sc, start, 1);
            } else if ((c == 'q' || c == 'Q') && peek(1) == '\'') {
                readQQuote(sl, sc, start, 1);
            } else if ((c == 'n' || c == 'N') && (peek(1) == 'q' || peek(1) == 'Q') && peek(2) == '\'') {
                readQQuote(sl, sc, start, 2);
            } else if (c == '"') {
                readQuotedIdent(sl, sc, start);
            } else if (Character.isDigit(c) || (c == '.' && Character.isDigit(peek(1)))) {
                readNumber(sl, sc, start);
            } else if (isIdentStart(c)) {
                readWord(sl, sc, start);
            } else if ((c == '#' || c == '$') && peek(1) == '{') {
                readBraceBind(sl, sc, start, c);
            } else if (c == '#' || c == '$') {
                readIbatisBind(sl, sc, start, c);
            } else if (c == ':' && (Character.isLetterOrDigit(peek(1)) || peek(1) == '_')) {
                advance(1);
                while (pos < src.length() && isIdentPart(src.charAt(pos))) {
                    advance(1);
                }
                add(Type.BIND, start, sl, sc);
            } else if (c == '(' && isOuterJoinMark()) {
                readOuterJoin(sl, sc, start);
            } else if (c == '&' && readEntityOperator(sl, sc, start)) {
                // XML 엔티티 연산자 처리 완료
            } else {
                readSymbol(sl, sc, start, c);
            }
        }
        // 닫히지 않은 따옴표가 있을 때만, 여러 줄에 걸친 문자열을 '원인 의심' 경고로 짚어 준다.
        // (정상적으로 여러 줄 문자열을 쓴 경우에는 알림을 내지 않는다)
        if (sawUnterminatedString) {
            for (int[] m : multiLineStrings) {
                issues.add(new Issue(m[0], m[1],
                        "\uc774 \uc704\uce58\uc5d0\uc11c \uc2dc\uc791\ud55c \ubb38\uc790\uc5f4\uc774 " + m[0] + "~" + m[2]
                        + "\uc904\uc5d0 \uac78\uccd0 \uc788\uc2b5\ub2c8\ub2e4. \ub2eb\ub294 \ub530\uc634\ud45c(')\uac00 \ube60\uc84c\ub294\uc9c0 \ud655\uc778\ud558\uc138\uc694. (\ub2eb\ud788\uc9c0 \uc54a\uc740 \ub530\uc634\ud45c\uc758 \uc2e4\uc81c \uc6d0\uc778\uc77c \uc218 \uc788\uc2b5\ub2c8\ub2e4)",
                        true));
            }
            for (int[] m : sqlLikeStrings) {
                issues.add(new Issue(m[0], m[1],
                        "이 위치에서 시작한 문자열 안에 SQL 조건처럼 보이는 내용(AND/OR … 비교)이 들어 있습니다. 이 문자열의 닫는 따옴표(')가 빠졌는지 확인하세요. (닫히지 않은 따옴표의 실제 원인일 수 있습니다)",
                        true));
            }
        }
        return tokens;
    }

    // ------------------------------------------------------------------ 개별 토큰 읽기

    private void readLineComment(int sl, int sc, int start) {
        while (pos < src.length() && src.charAt(pos) != '\n' && src.charAt(pos) != '\r') {
            advance(1);
        }
        add(Type.LINE_COMMENT, start, sl, sc);
    }

    private void readBlockComment(int sl, int sc, int start) {
        boolean hint = peek(2) == '+';
        advance(2);
        boolean closed = false;
        while (pos < src.length()) {
            if (src.charAt(pos) == '*' && peek(1) == '/') {
                advance(2);
                closed = true;
                break;
            }
            advance(1);
        }
        if (!closed) {
            issues.add(new Issue(sl, sc, "\uBE14\uB85D \uC8FC\uC11D(/* */)\uC774 \uB2EB\uD788\uC9C0 \uC54A\uC558\uC2B5\uB2C8\uB2E4.", false));
        }
        add(hint ? Type.HINT : Type.BLOCK_COMMENT, start, sl, sc);
    }

    /** '...' 문자열. '' 는 이스케이프된 작은따옴표. prefixLen 은 N' 같은 접두어 길이 */
    private void readString(int sl, int sc, int start, int prefixLen) {
        advance(prefixLen + 1);
        boolean closed = false;
        while (pos < src.length()) {
            char ch = src.charAt(pos);
            if (ch == '\'') {
                if (peek(1) == '\'') {
                    advance(2);
                    continue;
                }
                advance(1);
                closed = true;
                break;
            }
            advance(1);
        }
        if (!closed) {
            issues.add(new Issue(sl, sc, "\uBB38\uC790\uC5F4 \uB9AC\uD130\uB7F4\uC758 \uC791\uC740\uB530\uC634\uD45C(')\uAC00 \uB2EB\uD788\uC9C0 \uC54A\uC558\uC2B5\uB2C8\uB2E4.", false));
            sawUnterminatedString = true;
        } else if (line > sl) {
            // 닫혔지만 여러 줄에 걸친 문자열 — 앞쪽 따옴표 누락으로 다음 따옴표까지 삼켔을 가능성이 있어 기록해 둔다.
            multiLineStrings.add(new int[]{sl, sc, line});
        } else if (SQL_INSIDE.matcher(src.substring(start, pos)).find()) {
            // 한 줄 안이지만 내용이 SQL 조건처럼 보이는 문자열 ('20260101 and a.dt < ') — 앞 따옴표가 빠졌을 수 있다
            sqlLikeStrings.add(new int[]{sl, sc});
        }
        add(Type.STRING, start, sl, sc);
    }

    /** q'[...]' 형식의 Oracle 대체 따옴표 문자열 */
    private void readQQuote(int sl, int sc, int start, int prefixLen) {
        advance(prefixLen + 1); // q'
        if (pos >= src.length()) {
            issues.add(new Issue(sl, sc, "q'...' \uBB38\uC790\uC5F4\uC774 \uB2EB\uD788\uC9C0 \uC54A\uC558\uC2B5\uB2C8\uB2E4.", false));
            add(Type.STRING, start, sl, sc);
            return;
        }
        char open = src.charAt(pos);
        char close;
        switch (open) {
            case '[': close = ']'; break;
            case '{': close = '}'; break;
            case '(': close = ')'; break;
            case '<': close = '>'; break;
            default: close = open;
        }
        advance(1);
        boolean closed = false;
        while (pos < src.length()) {
            if (src.charAt(pos) == close && peek(1) == '\'') {
                advance(2);
                closed = true;
                break;
            }
            advance(1);
        }
        if (!closed) {
            issues.add(new Issue(sl, sc, "q'...' \uBB38\uC790\uC5F4\uC774 \uB2EB\uD788\uC9C0 \uC54A\uC558\uC2B5\uB2C8\uB2E4.", false));
        }
        add(Type.STRING, start, sl, sc);
    }

    private void readQuotedIdent(int sl, int sc, int start) {
        advance(1);
        boolean closed = false;
        while (pos < src.length()) {
            if (src.charAt(pos) == '"') {
                advance(1);
                closed = true;
                break;
            }
            advance(1);
        }
        if (!closed) {
            issues.add(new Issue(sl, sc, "\uD070\uB530\uC634\uD45C(\") \uC2DD\uBCC4\uC790\uAC00 \uB2EB\uD788\uC9C0 \uC54A\uC558\uC2B5\uB2C8\uB2E4.", false));
        }
        add(Type.QUOTED_IDENT, start, sl, sc);
    }

    private void readNumber(int sl, int sc, int start) {
        while (pos < src.length() && Character.isDigit(src.charAt(pos))) {
            advance(1);
        }
        if (pos < src.length() && src.charAt(pos) == '.' && peek(1) != '.') {
            advance(1);
            while (pos < src.length() && Character.isDigit(src.charAt(pos))) {
                advance(1);
            }
        }
        if (pos < src.length() && (src.charAt(pos) == 'e' || src.charAt(pos) == 'E')) {
            char n1 = peek(1);
            if (Character.isDigit(n1) || ((n1 == '+' || n1 == '-') && Character.isDigit(peek(2)))) {
                advance(2);
                while (pos < src.length() && Character.isDigit(src.charAt(pos))) {
                    advance(1);
                }
            }
        }
        add(Type.NUMBER, start, sl, sc);
    }

    private void readWord(int sl, int sc, int start) {
        advance(1);
        readWordTail();
        add(Type.WORD, start, sl, sc);
    }

    /** 식별자 나머지 글자를 읽는다. 식별자에 붙은 ${...}·#{...} 구간도 포함한다. */
    private void readWordTail() {
        while (pos < src.length() && isIdentPart(src.charAt(pos))) {
            char ch = src.charAt(pos);
            if ((ch == '$' || ch == '#') && peek(1) == '{') {
                // tb_${yyyy}_hist 처럼 식별자에 붙은 MyBatis 치환 구간은 } 까지 식별자에 포함한다.
                int close = braceClose(pos + 2);
                if (close < 0) {
                    break;
                }
                advance(close + 1 - pos);
                continue;
            }
            advance(1);
        }
    }

    /**
     * $tbl$_hist, ${tbl}_hist 처럼 $ 치환 바로 뒤에 식별자 글자가 붙어 있으면 전체를 식별자 하나로 읽는다.
     * (따로 나누면 정렬할 때 사이에 공백이 들어가 이름이 달라진다)
     */
    private void addBindOrWord(char mark, int start, int sl, int sc) {
        if (mark == '$' && pos < src.length() && isIdentPart(src.charAt(pos))) {
            readWordTail();
            add(Type.WORD, start, sl, sc);
        } else {
            add(Type.BIND, start, sl, sc);
        }
    }

    /**
     * #{param}, ${param}, #{param, jdbcType=VARCHAR} (MyBatis 형식). 닫는 } 까지 하나의 바인드 변수로 원문 그대로 둔다.
     * 닫는 } 가 없으면(같은 줄 안) 오류로 알리고 { 앞 기호만 토큰으로 만든다.
     */
    private void readBraceBind(int sl, int sc, int start, char mark) {
        int p = braceClose(pos + 2);
        if (p > 0) {
            advance(p + 1 - pos);
            addBindOrWord(mark, start, sl, sc);
        } else {
            issues.add(new Issue(sl, sc, "\uBC14\uC778\uB4DC \uBCC0\uC218 '" + mark + "{...' \uC758 \uB2EB\uB294 } \uAC00 \uC5C6\uC2B5\uB2C8\uB2E4. (\uC608: " + mark + "{name})", false));
            advance(1);
            add(Type.OTHER, start, sl, sc);
        }
    }

    /** from 위치부터 같은 줄 안의 닫는 } 위치. 없거나 내용이 비면 -1 */
    private int braceClose(int from) {
        int p = from;
        while (p < src.length() && src.charAt(p) != '}' && src.charAt(p) != '\n' && src.charAt(p) != '\r') {
            p++;
        }
        return p < src.length() && src.charAt(p) == '}' && p > from ? p : -1;
    }

    /** #param#, #param:VARCHAR#, #list[]#, $param$ (iBatis). 짝이 없으면 일반 기호로 처리 */
    private void readIbatisBind(int sl, int sc, int start, char mark) {
        int p = pos + 1;
        while (p < src.length()) {
            char ch = src.charAt(p);
            if (ch == mark) {
                break;
            }
            if (ch == ',' && p > pos + 1) {
                // iBatis 인라인 파라미터 #b,jdbcType=NUMERIC# : 쉼표 뒤 공백도 허용
                p++;
                while (p < src.length() && (src.charAt(p) == ' ' || src.charAt(p) == '\t')) {
                    p++;
                }
                continue;
            }
            if (Character.isWhitespace(ch) || ch == '\'' || ch == '(' || ch == ')' || ch == ',') {
                p = -1;
                break;
            }
            p++;
        }
        if (p > pos + 1 && p < src.length() && src.charAt(p) == mark) {
            advance(p + 1 - pos);
            addBindOrWord(mark, start, sl, sc);
        } else {
            char nx = pos + 1 < src.length() ? src.charAt(pos + 1) : ' ';
            if (Character.isLetter(nx) || nx == '_') {
                issues.add(new Issue(sl, sc, "\uBC14\uC778\uB4DC \uBCC0\uC218 '" + mark + "...' \uC758 \uB2EB\uB294 " + mark
                        + " \uAC00 \uC5C6\uC2B5\uB2C8\uB2E4. (\uC608: " + mark + "name" + mark + ")", false));
            }
            advance(1);
            add(Type.OTHER, start, sl, sc);
        }
    }

    /** ( + ) 형태(괄호 안 공백 허용)인지 확인 */
    private boolean isOuterJoinMark() {
        int p = pos + 1;
        while (p < src.length() && (src.charAt(p) == ' ' || src.charAt(p) == '\t')) {
            p++;
        }
        if (p >= src.length() || src.charAt(p) != '+') {
            return false;
        }
        p++;
        while (p < src.length() && (src.charAt(p) == ' ' || src.charAt(p) == '\t')) {
            p++;
        }
        return p < src.length() && src.charAt(p) == ')';
    }

    private void readOuterJoin(int sl, int sc, int start) {
        while (src.charAt(pos) != ')') {
            advance(1);
        }
        advance(1);
        // 괄호 안 공백은 의미가 없으므로 "(+)" 로 정규화해 둔다.
        Token t = new Token(Type.OUTER_JOIN, "(+)", sl, sc);
        t.start = start;
        t.end = pos;
        tokens.add(t);
    }

    /** &lt; &gt; &lt;= &gt;= &lt;&gt; 같은 XML 엔티티 연산자 */
    private boolean readEntityOperator(int sl, int sc, int start) {
        String rest = src.substring(pos, Math.min(src.length(), pos + 10));
        String[] ents = {"&lt;&gt;", "&lt;=", "&gt;=", "&lt;", "&gt;", "&amp;"};
        for (String e : ents) {
            if (rest.startsWith(e)) {
                advance(e.length());
                add(Type.OPERATOR, start, sl, sc);
                return true;
            }
        }
        return false;
    }

    private void readSymbol(int sl, int sc, int start, char c) {
        String two = pos + 1 < src.length() ? src.substring(pos, pos + 2) : "";
        String[] twoOps = {"<>", "!=", "^=", "~=", ">=", "<=", "||", "=>", ":=", "**"};
        for (String op : twoOps) {
            if (two.equals(op)) {
                advance(2);
                add(Type.OPERATOR, start, sl, sc);
                return;
            }
        }
        if (c == '/' && !NO_SLASH_SEPARATOR.get() && aloneOnLine(pos)) {
            // SQL*Plus 문장 구분자: 줄에 '/' 하나만 있으면 ';' 와 같은 문장 끝으로 본다
            advance(1);
            add(Type.SEMICOLON, start, sl, sc);
            return;
        }
        advance(1);
        Type t;
        switch (c) {
            case '(': t = Type.LPAREN; break;
            case ')': t = Type.RPAREN; break;
            case ',': t = Type.COMMA; break;
            case '.': t = Type.DOT; break;
            case ';': t = Type.SEMICOLON; break;
            case '=': case '<': case '>': case '+': case '-': case '*': case '/':
            case '@': case '%': case '|':
                t = Type.OPERATOR; break;
            default:
                t = Type.OTHER;
        }
        add(t, start, sl, sc);
    }

    // ------------------------------------------------------------------ 보조

    /** iBatis 처리 중에는 줄에 홀로 있는 '/' 도 나눗셈으로 본다 (태그 사이 조각이 '/' 하나일 수 있으므로) */
    static final ThreadLocal<Boolean> NO_SLASH_SEPARATOR = new ThreadLocal<Boolean>() {
        @Override
        protected Boolean initialValue() {
            return Boolean.FALSE;
        }
    };

    /** i 위치의 글자가 (앞뒤 공백을 빼면) 그 줄의 유일한 글자인지 */
    private boolean aloneOnLine(int i) {
        for (int k = i - 1; k >= 0 && src.charAt(k) != '\n' && src.charAt(k) != '\r'; k--) {
            if (!Character.isWhitespace(src.charAt(k))) {
                return false;
            }
        }
        for (int k = i + 1; k < src.length() && src.charAt(k) != '\n' && src.charAt(k) != '\r'; k++) {
            if (!Character.isWhitespace(src.charAt(k))) {
                return false;
            }
        }
        return true;
    }

    private static boolean isIdentStart(char c) {
        return Character.isLetter(c) || c == '_';
    }

    private static boolean isIdentPart(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '$' || c == '#';
    }

    private char peek(int n) {
        int p = pos + n;
        return p < src.length() ? src.charAt(p) : '\0';
    }

    /** 위치를 n 글자 앞으로 옮기며 line/col 을 갱신한다. (\r\n 은 한 줄로 센다) */
    private void advance(int n) {
        for (int i = 0; i < n && pos < src.length(); i++) {
            char ch = src.charAt(pos++);
            if (ch == '\n') {
                line++;
                col = 1;
            } else if (ch == '\r') {
                if (pos < src.length() && src.charAt(pos) == '\n') {
                    continue; // \r\n 의 \r 은 무시하고 \n 에서 줄을 바꾼다.
                }
                line++;
                col = 1;
            } else {
                col++;
            }
        }
    }

    private void add(Type t, int start, int sl, int sc) {
        Token tok = new Token(t, src.substring(start, pos), sl, sc);
        tok.start = start;
        tok.end = pos;
        tokens.add(tok);
    }

    /** 토큰이 끝나는 줄 번호 (여러 줄 문자열/주석 고려) */
    public static int endLine(Token t) {
        int n = t.line;
        String s = t.text;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == '\n' || (ch == '\r' && (i + 1 >= s.length() || s.charAt(i + 1) != '\n'))) {
                n++;
            }
        }
        return n;
    }

    // ------------------------------------------------------------------ 비교 유틸

    /**
     * 포매팅 전후 동일성 검사.
     * - 공백/줄바꿈은 토큰이 아니므로 자동으로 제외된다.
     * - 코드 토큰(주석 제외)은 순서까지 완전히 같아야 한다. (WORD/NUMBER 만 대소문자 무시)
     * - 주석은 내용과 순서가 같아야 한다. 단, 쉼표 앞/뒤처럼 코드 토큰 사이에서 위치가 옮겨지는 것은 허용한다.
     *   (콤마 앞 스타일 "A, -- 설명" 을 콤마 뒤 스타일로 바꾸면 주석이 쉼표 앞으로 이동하기 때문)
     * @return 같으면 null, 다르면 첫 번째 차이 설명
     */
    public static String verifySame(List<Token> original, List<Token> formatted) {
        List<Token> codeA = new ArrayList<Token>(), codeB = new ArrayList<Token>();
        List<Token> comA = new ArrayList<Token>(), comB = new ArrayList<Token>();
        split(original, codeA, comA);
        split(formatted, codeB, comB);
        String d = firstDifference(codeA, codeB, "\uD1A0\uD070");
        if (d != null) {
            return d;
        }
        return firstDifference(comA, comB, "\uC8FC\uC11D");
    }

    private static void split(List<Token> all, List<Token> code, List<Token> comments) {
        for (Token t : all) {
            if (t.isComment()) {
                comments.add(t);
            } else {
                code.add(t);
            }
        }
    }

    private static String firstDifference(List<Token> a, List<Token> b, String what) {
        int n = Math.min(a.size(), b.size());
        for (int i = 0; i < n; i++) {
            if (!a.get(i).compareKey().equals(b.get(i).compareKey())) {
                return what + " #" + (i + 1) + " \uBD88\uC77C\uCE58: \uC6D0\uBCF8 '" + a.get(i).text + "' (Line " + a.get(i).line
                        + ") / \uACB0\uACFC '" + b.get(i).text + "' (Line " + b.get(i).line + ")";
            }
        }
        if (a.size() != b.size()) {
            return what + " \uAC1C\uC218 \uBD88\uC77C\uCE58: \uC6D0\uBCF8 " + a.size() + "\uAC1C / \uACB0\uACFC " + b.size() + "\uAC1C";
        }
        return null;
    }
}
