import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * iBatis(SqlMap) 태그가 들어 있는 쿼리 정렬 / 검증
 *
 * 표준 XML 파서(DOM/SAX)는 SQL 안의 <, <=, & 나 CDATA 때문에 깨지기 쉬우므로 쓰지 않고,
 * 알려진 iBatis 태그 이름만 태그로 인식하는 직접 만든 태그 파서를 쓴다.
 *  - 태그와 속성(prepend, property, open, close, conjunction ...)은 원문 그대로 둔다.
 *  - 태그 사이의 SQL 조각은 SqlFormatter 로 정렬하고, 해석할 수 없는 조각은 원문을 들여쓰기만 맞춘다.
 *  - #param#, $param$ 은 원문 그대로 유지한다.
 *  - 태그 미닫힘, 짝 불일치, 잘못된/누락된 속성, SQL 조각의 따옴표·괄호·쉼표 오류를 위치와 함께 알린다.
 *  - MyBatis 기본 태그(if, choose, when, otherwise, where, set, trim, foreach, bind)도 태그로 인식한다(속성 검사는 생략).
 *
 * 컴파일: javac -encoding UTF-8 SqlTokenizer.java SqlParser.java TableSpec.java SqlFormatter.java IbatisFormatter.java
 */
public class IbatisFormatter {

    public static final int INDENT = 4;

    // =====================================================================
    // 태그 트리
    // =====================================================================

    public enum Kind { ROOT, ELEMENT, TEXT, CDATA, COMMENT, DECL }

    public static class Attr {
        public String name;
        public String value;
        public int line, col;
    }

    public static class XNode {
        public Kind kind;
        public String name;
        public String openTagText;     // 여는 태그 원문 (<isNotEmpty prepend="AND" property="x">)
        public final List<Attr> attrs = new ArrayList<Attr>();
        public final List<XNode> children = new ArrayList<XNode>();
        public boolean selfClosing;
        public boolean closed;
        public String text;            // TEXT/CDATA 내용, COMMENT/DECL 원문
        public int start;              // 원문 위치 (TEXT/CDATA 는 내용 시작 위치)
        public int line, col;
        public XNode parent;
    }

    public static class Result {
        public String output;
        public boolean hasErrors;
        public boolean verified;
        public final List<SqlTokenizer.Issue> issues = new ArrayList<SqlTokenizer.Issue>();
        public final List<String> warnings = new ArrayList<String>();
        public XNode root;
    }

    // 알려진 태그
    private static final Set<String> STATEMENT_TAGS = new HashSet<String>(Arrays.asList(
            "select", "insert", "update", "delete", "statement", "procedure", "sql", "selectKey"));
    private static final Set<String> UNARY_TAGS = new HashSet<String>(Arrays.asList(
            "isNull", "isNotNull", "isEmpty", "isNotEmpty", "isPropertyAvailable", "isNotPropertyAvailable"));
    private static final Set<String> BINARY_TAGS = new HashSet<String>(Arrays.asList(
            "isEqual", "isNotEqual", "isGreaterThan", "isGreaterEqual", "isLessThan", "isLessEqual"));
    private static final Set<String> PARAM_TAGS = new HashSet<String>(Arrays.asList(
            "isParameterPresent", "isNotParameterPresent"));
    private static final Set<String> OTHER_TAGS = new HashSet<String>(Arrays.asList(
            "sqlMap", "dynamic", "iterate", "include", "resultMap", "result", "parameterMap", "parameter",
            "typeAlias", "cacheModel", "flushInterval", "flushOnExecute", "property", "discriminator", "subMap",
            // MyBatis
            "mapper", "if", "choose", "when", "otherwise", "where", "set", "trim", "foreach", "bind"));
    private static final Set<String> MYBATIS = new HashSet<String>(Arrays.asList(
            "mapper", "if", "choose", "when", "otherwise", "where", "set", "trim", "foreach", "bind"));

    private static final Map<String, Set<String>> ALLOWED = new HashMap<String, Set<String>>();

    static {
        Set<String> stmt = set("id", "parameterClass", "resultClass", "parameterMap", "resultMap", "cacheModel",
                "resultSetType", "fetchSize", "xmlResultName", "remapResults", "timeout");
        for (String t : new String[]{"select", "insert", "update", "delete", "statement", "procedure"}) {
            ALLOWED.put(t, stmt);
        }
        ALLOWED.put("sql", set("id"));
        ALLOWED.put("include", set("refid"));
        ALLOWED.put("selectKey", set("resultClass", "keyProperty", "type"));
        ALLOWED.put("dynamic", set("prepend", "open", "close"));
        Set<String> unary = set("prepend", "property", "removeFirstPrepend", "open", "close");
        for (String t : UNARY_TAGS) {
            ALLOWED.put(t, unary);
        }
        Set<String> binary = set("prepend", "property", "compareProperty", "compareValue", "removeFirstPrepend", "open", "close");
        for (String t : BINARY_TAGS) {
            ALLOWED.put(t, binary);
        }
        Set<String> param = set("prepend", "removeFirstPrepend", "open", "close");
        for (String t : PARAM_TAGS) {
            ALLOWED.put(t, param);
        }
        ALLOWED.put("iterate", set("prepend", "property", "open", "close", "conjunction", "removeFirstPrepend"));
    }

    private static Set<String> set(String... s) {
        return new HashSet<String>(Arrays.asList(s));
    }

    private static boolean isKnownTag(String name) {
        return STATEMENT_TAGS.contains(name) || UNARY_TAGS.contains(name) || BINARY_TAGS.contains(name)
                || PARAM_TAGS.contains(name) || OTHER_TAGS.contains(name);
    }

    /** 철자가 1~2 글자 다른 알려진 태그 (대소문자 무시), 없으면 null */
    static String nearTag(String name) {
        List<String> all = new ArrayList<String>();
        for (Set<String> set : Arrays.asList(STATEMENT_TAGS, UNARY_TAGS, BINARY_TAGS, PARAM_TAGS, OTHER_TAGS)) {
            all.addAll(set);
        }
        String best = null;
        int bestD = 3;
        for (String k : all) {
            if (k.length() < 5) {
                continue; // if/set/bind 같은 짧은 이름은 우연히 가까울 수 있다
            }
            int d = editDistance(name.toLowerCase(), k.toLowerCase());
            if (d < bestD) {
                bestD = d;
                best = k;
            }
        }
        return best;
    }

    private static int editDistance(String a, String b) {
        if (Math.abs(a.length() - b.length()) > 2) {
            return 99;
        }
        int[] prev = new int[b.length() + 1], cur = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) {
            prev[j] = j;
        }
        for (int i = 1; i <= a.length(); i++) {
            cur[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int c = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + c);
            }
            int[] t = prev;
            prev = cur;
            cur = t;
        }
        return prev[b.length()];
    }

    /** iBatis 형식인지 판별: 알려진 태그가 하나라도 있으면 iBatis */
    private static final Pattern DETECT = Pattern.compile(
            "<\\s*/?\\s*(select|insert|update|delete|statement|procedure|sql|sqlMap|selectKey|dynamic|iterate|include"
                    + "|is(Null|NotNull|Empty|NotEmpty|Equal|NotEqual|GreaterThan|GreaterEqual|LessThan|LessEqual"
                    + "|PropertyAvailable|NotPropertyAvailable|ParameterPresent|NotParameterPresent)|mapper|foreach|where|if|trim|choose)\\b"
                    + "|<!\\[CDATA\\[");

    public static boolean isIbatis(String text) {
        return text != null && DETECT.matcher(text).find();
    }

    // =====================================================================
    // 파서
    // =====================================================================

    private String src;
    private int pos;
    private int[] lineStarts;
    private List<SqlTokenizer.Issue> issues;

    private int lineOf(int offset) {
        int lo = 0, hi = lineStarts.length - 1;
        while (lo < hi) {
            int mid = (lo + hi + 1) >>> 1;
            if (lineStarts[mid] <= offset) {
                lo = mid;
            } else {
                hi = mid - 1;
            }
        }
        return lo + 1;
    }

    private int colOf(int offset) {
        return offset - lineStarts[lineOf(offset) - 1] + 1;
    }

    private void err(int offset, String msg) {
        issues.add(new SqlTokenizer.Issue(lineOf(offset), colOf(offset), msg, false));
    }

    private void warn(int offset, String msg) {
        issues.add(new SqlTokenizer.Issue(lineOf(offset), colOf(offset), msg, true));
    }

    /** 문서를 태그 트리로 만든다. 문법 오류는 issues 에 담는다. */
    public XNode parse(String text, List<SqlTokenizer.Issue> issuesOut) {
        this.src = text;
        this.pos = 0;
        this.issues = issuesOut;
        List<Integer> ls = new ArrayList<Integer>();
        ls.add(0);
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == '\n') {
                ls.add(i + 1);
            }
        }
        lineStarts = new int[ls.size()];
        for (int i = 0; i < ls.size(); i++) {
            lineStarts[i] = ls.get(i);
        }
        XNode root = new XNode();
        root.kind = Kind.ROOT;
        root.closed = true;
        List<XNode> stack = new ArrayList<XNode>();
        stack.add(root);
        int textStart = 0;
        boolean inQuote = false;    // 지금 글 조각에서 SQL 문자열 '...' 안인지
        boolean inLine = false;     // 지금 글 조각에서 SQL 줄 주석 -- 안인지
        while (pos < src.length()) {
            char c = src.charAt(pos);
            if (c != '<') {
                if (c == '\n') {
                    inLine = false;
                } else if (!inLine && c == '\'') {
                    inQuote = !inQuote;
                } else if (!inQuote && !inLine && c == '-' && src.startsWith("--", pos)) {
                    inLine = true;
                } else if (!inQuote && !inLine && c == '/' && src.startsWith("/*", pos)) {
                    // SQL 블록 주석이 CDATA·XML 주석을 건너 닫히면(iBatis 가 실제로 보내는 SQL 에서는 닫힌 주석)
                    // 그 구간 전체를 글 조각 하나로 두어 주석 한 덩어리로 다룬다
                    int close = commentCloseAcrossMarkup(pos + 2);
                    if (close > 0) {
                        pos = close;
                        continue;
                    }
                }
                pos++;
                continue;
            }
            inQuote = false;
            inLine = false;
            int markup = markupLength(pos);
            if (markup == 0) {
                pos++;
                continue;
            }
            // 직전 텍스트 정리
            addText(stack.get(stack.size() - 1), textStart, pos);
            XNode top = stack.get(stack.size() - 1);
            int start = pos;
            if (src.startsWith("<!--", pos)) {
                int end = src.indexOf("-->", pos + 4);
                XNode n = leaf(Kind.COMMENT, start);
                if (end < 0) {
                    err(start, "XML \uC8FC\uC11D(<!-- -->)\uC774 \uB2EB\uD788\uC9C0 \uC54A\uC558\uC2B5\uB2C8\uB2E4.");
                    end = src.length() - 3;
                }
                pos = Math.min(src.length(), end + 3);
                n.text = src.substring(start, pos);
                add(top, n);
            } else if (src.startsWith("<![CDATA[", pos)) {
                int end = src.indexOf("]]>", pos + 9);
                XNode n = leaf(Kind.CDATA, start + 9);
                if (end < 0) {
                    err(start, "CDATA \uAD6C\uAC04(<![CDATA[ ... ]]>)\uC774 \uB2EB\uD788\uC9C0 \uC54A\uC558\uC2B5\uB2C8\uB2E4. ']]>' 를 넣으세요.");
                    // 뒤 문서를 모두 삼키면 바깥 태그 미닫힘 오류가 줄줄이 나므로, 다음 닫는 태그 앞에서 끊는다
                    java.util.regex.Matcher cm = Pattern.compile("</[A-Za-z_]").matcher(src);
                    int stop = cm.find(pos + 9) ? cm.start() : src.length();
                    n.text = src.substring(start + 9, stop);
                    pos = stop;
                } else {
                    n.text = src.substring(start + 9, end);
                    pos = end + 3;
                }
                add(top, n);
            } else if (src.startsWith("<?", pos) || src.startsWith("<!", pos)) {
                int end = src.startsWith("<?", pos) ? src.indexOf("?>", pos) : declEnd(pos);
                if (end < 0) {
                    err(start, "\uC120\uC5B8 \uD0DC\uADF8\uAC00 \uB2EB\uD788\uC9C0 \uC54A\uC558\uC2B5\uB2C8\uB2E4.");
                    end = src.length() - 1;
                }
                pos = src.startsWith("<?", start) ? Math.min(src.length(), end + 2) : Math.min(src.length(), end + 1);
                XNode n = leaf(Kind.DECL, start);
                n.text = src.substring(start, pos);
                add(top, n);
            } else if (src.charAt(pos + 1) == '/') {
                // 닫는 태그
                int p = pos + 2;
                while (p < src.length() && Character.isWhitespace(src.charAt(p))) {
                    p++;
                }
                int ns = p;
                while (p < src.length() && isNameChar(src.charAt(p))) {
                    p++;
                }
                String name = src.substring(ns, p);
                while (p < src.length() && Character.isWhitespace(src.charAt(p))) {
                    p++;
                }
                if (p < src.length() && src.charAt(p) == '>') {
                    p++;
                } else {
                    err(start, "\uB2EB\uB294 \uD0DC\uADF8 </" + name + "> \uC758 '>' \uAC00 \uC5C6\uC2B5\uB2C8\uB2E4.");
                }
                pos = p;
                closeTag(stack, name, start);
            } else {
                XNode n = parseOpenTag(start);
                add(top, n);
                if (!n.selfClosing) {
                    stack.add(n);
                }
            }
            textStart = pos;
        }
        addText(stack.get(stack.size() - 1), textStart, src.length());
        for (int i = stack.size() - 1; i >= 1; i--) {
            XNode n = stack.get(i);
            err(n.start, "\uD0DC\uADF8 \uBBF8\uB2EB\uD798: <" + n.name + "> \uC774(\uAC00) \uB2EB\uD788\uC9C0 \uC54A\uC558\uC2B5\uB2C8\uB2E4.");
        }
        return root;
    }

    /** pos 의 '<' 가 마크업(태그/주석/CDATA/선언)이면 1, SQL 의 비교 연산자면 0 */
    private int markupLength(int p) {
        if (src.startsWith("<!--", p) || src.startsWith("<![CDATA[", p) || src.startsWith("<?", p)
                || src.startsWith("<!DOCTYPE", p) || src.startsWith("<!doctype", p)) {
            return 1;
        }
        int q = p + 1;
        boolean close = false;
        if (q < src.length() && src.charAt(q) == '/') {
            close = true;
            q++;
        }
        int ns = q;
        while (q < src.length() && isNameChar(src.charAt(q))) {
            q++;
        }
        if (q == ns || !Character.isLetter(src.charAt(ns))) {
            return 0;
        }
        String name = src.substring(ns, q);
        char next = q < src.length() ? src.charAt(q) : '\0';
        if (isKnownTag(name)) {
            return (Character.isWhitespace(next) || next == '>' || next == '/') ? 1 : 0;
        }
        // 알 수 없는 이름: <name> / </name> / <name attr="..." 형태만 태그로 본다.
        if (next == '>') {
            return 1;
        }
        if (!close && Character.isWhitespace(next)) {
            int r = q;
            while (r < src.length() && Character.isWhitespace(src.charAt(r))) {
                r++;
            }
            int as = r;
            while (r < src.length() && isNameChar(src.charAt(r))) {
                r++;
            }
            while (r < src.length() && Character.isWhitespace(src.charAt(r))) {
                r++;
            }
            if (r > as && r + 1 < src.length() && src.charAt(r) == '=') {
                r++;
                while (r < src.length() && Character.isWhitespace(src.charAt(r))) {
                    r++;
                }
                return r < src.length() && (src.charAt(r) == '"' || src.charAt(r) == '\'') ? 1 : 0;
            }
        }
        return 0;
    }

    private int declEnd(int p) {
        int depth = 0;
        for (int i = p + 2; i < src.length(); i++) {
            char c = src.charAt(i);
            if (c == '[') {
                depth++;
            } else if (c == ']') {
                depth--;
            } else if (c == '>' && depth <= 0) {
                return i;
            }
        }
        return -1;
    }

    private static boolean isNameChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '-' || c == ':' || c == '.';
    }

    /**
     * from 부터 SQL 블록 주석의 닫힘 *&#47; 을 찾는다. 사이의 XML 주석(&lt;!-- --&gt;)·CDATA 표시와, 열고 닫힘이 맞는 태그
     * (&lt;isNotEmpty&gt; … &lt;/isNotEmpty&gt;)는 건너뛴다. iBatis 는 태그를 처리해도 *&#47; 이 태그 밖에 있으면 주석이 늘 닫힌다.
     * *&#47; 이 태그 안(조건에 따라 닫히지 않을 수 있음)이나 CDATA 안에 있거나, 바깥 태그(&lt;/select&gt;)가 먼저 닫히거나,
     * 끝까지 없으면 -1. 사이에 표시·태그가 하나도 없으면(보통 주석) 역시 -1 로 두어 원래대로 읽는다. 찾으면 *&#47; 바로 뒤 위치.
     */
    private int commentCloseAcrossMarkup(int from) {
        int p = from;
        boolean inCdata = false;
        boolean crossed = false;
        int depth = 0;
        while (p < src.length()) {
            if (inCdata) {
                if (src.startsWith("]]>", p)) {
                    inCdata = false;
                    p += 3;
                    continue;
                }
                if (src.startsWith("*/", p)) {
                    return -1;
                }
                p++;
                continue;
            }
            if (src.startsWith("*/", p)) {
                return crossed && depth == 0 ? p + 2 : -1;
            }
            if (src.charAt(p) == '<' && markupLength(p) > 0) {
                crossed = true;
                if (src.startsWith("<!--", p)) {
                    int e = src.indexOf("-->", p + 4);
                    if (e < 0) {
                        return -1;
                    }
                    p = e + 3;
                    continue;
                }
                if (src.startsWith("<![CDATA[", p)) {
                    inCdata = true;
                    p += 9;
                    continue;
                }
                if (src.startsWith("<?", p) || src.startsWith("<!", p)) {
                    return -1;
                }
                int e = tagEnd(p);
                if (e < 0) {
                    return -1;
                }
                if (src.charAt(p + 1) == '/') {
                    if (--depth < 0) {
                        return -1;
                    }
                } else if (src.charAt(e - 2) != '/') {
                    depth++;
                }
                p = e;
                continue;
            }
            p++;
        }
        return -1;
    }

    /** p 의 태그가 끝나는 '>' 바로 뒤 위치 (속성 값 따옴표 안의 '>' 는 건너뜀). 없으면 -1 */
    private int tagEnd(int p) {
        char quote = 0;
        for (int i = p + 1; i < src.length(); i++) {
            char c = src.charAt(i);
            if (quote != 0) {
                if (c == quote) {
                    quote = 0;
                }
            } else if (c == '"' || c == '\'') {
                quote = c;
            } else if (c == '>') {
                return i + 1;
            } else if (c == '<') {
                return -1;
            }
        }
        return -1;
    }

    private XNode leaf(Kind k, int start) {
        XNode n = new XNode();
        n.kind = k;
        n.start = start;
        n.line = lineOf(Math.min(start, Math.max(0, src.length() - 1)));
        n.col = colOf(Math.min(start, Math.max(0, src.length() - 1)));
        n.closed = true;
        return n;
    }

    private void add(XNode parent, XNode child) {
        child.parent = parent;
        parent.children.add(child);
    }

    private void addText(XNode parent, int from, int to) {
        if (to <= from) {
            return;
        }
        String t = src.substring(from, to);
        if (t.trim().isEmpty()) {
            return;
        }
        XNode n = leaf(Kind.TEXT, from);
        n.text = t;
        add(parent, n);
    }

    private XNode parseOpenTag(int start) {
        XNode n = new XNode();
        n.kind = Kind.ELEMENT;
        n.start = start;
        n.line = lineOf(start);
        n.col = colOf(start);
        int p = start + 1;
        int ns = p;
        while (p < src.length() && isNameChar(src.charAt(p))) {
            p++;
        }
        n.name = src.substring(ns, p);
        if (!isKnownTag(n.name)) {
            String near = nearTag(n.name);
            if (near != null) {
                // 알려진 태그와 철자가 거의 같으면 오타로 본다 (iBatis 가 읽을 때 오류가 난다)
                err(start, "\uC54C \uC218 \uC5C6\uB294 \uD0DC\uADF8: <" + n.name + "> (\uD639\uC2DC <" + near + "> \uC758 \uC624\uD0C0\uC778\uAC00\uC694?)");
            } else {
                warn(start, "\uC54C \uC218 \uC5C6\uB294 \uD0DC\uADF8\uC785\uB2C8\uB2E4: <" + n.name + ">");
            }
        }
        Set<String> seen = new HashSet<String>();
        while (true) {
            while (p < src.length() && Character.isWhitespace(src.charAt(p))) {
                p++;
            }
            if (p >= src.length()) {
                err(start, "\uD0DC\uADF8 <" + n.name + "> \uC758 '>' \uAC00 \uC5C6\uC2B5\uB2C8\uB2E4.");
                break;
            }
            char c = src.charAt(p);
            if (c == '>') {
                p++;
                break;
            }
            if (c == '/' && p + 1 < src.length() && src.charAt(p + 1) == '>') {
                n.selfClosing = true;
                p += 2;
                break;
            }
            if (c == '<') {
                err(start, "\uD0DC\uADF8 <" + n.name + "> \uC758 '>' \uAC00 \uC5C6\uC2B5\uB2C8\uB2E4.");
                break;
            }
            // 속성
            int as = p;
            while (p < src.length() && isNameChar(src.charAt(p))) {
                p++;
            }
            if (p == as) {
                err(p, "\uD0DC\uADF8 <" + n.name + "> \uC548\uC5D0 \uC798\uBABB\uB41C \uBB38\uC790 '" + c + "' \uAC00 \uC788\uC2B5\uB2C8\uB2E4.");
                p++;
                continue;
            }
            Attr a = new Attr();
            a.name = src.substring(as, p);
            a.line = lineOf(as);
            a.col = colOf(as);
            while (p < src.length() && Character.isWhitespace(src.charAt(p))) {
                p++;
            }
            if (p >= src.length() || src.charAt(p) != '=') {
                if (missingGt(n, a, as)) {
                    p = as;
                    break;
                }
                err(as, "\uC18D\uC131 '" + a.name + "' \uC5D0 \uAC12(=\"...\")\uC774 \uC5C6\uC2B5\uB2C8\uB2E4.");
                continue;
            }
            p++;
            while (p < src.length() && Character.isWhitespace(src.charAt(p))) {
                p++;
            }
            if (p >= src.length() || (src.charAt(p) != '"' && src.charAt(p) != '\'')) {
                if (missingGt(n, a, as)) {
                    p = as;
                    break;
                }
                err(as, "\uC18D\uC131 '" + a.name + "' \uC758 \uAC12\uC774 \uB530\uC634\uD45C\uB85C \uAC10\uC2F8\uC838 \uC788\uC9C0 \uC54A\uC2B5\uB2C8\uB2E4.");
                int vs = p;
                while (p < src.length() && !Character.isWhitespace(src.charAt(p)) && src.charAt(p) != '>') {
                    p++;
                }
                a.value = src.substring(vs, p);
            } else {
                char q = src.charAt(p);
                int ve = src.indexOf(q, p + 1);
                if (ve < 0) {
                    err(as, "\uC18D\uC131 '" + a.name + "' \uC758 \uB530\uC634\uD45C\uAC00 \uB2EB\uD788\uC9C0 \uC54A\uC558\uC2B5\uB2C8\uB2E4.");
                    ve = Math.max(p + 1, src.length() - 1);   // \uB530\uC634\uD45C\uAC00 \uB9E8 \uB05D \uAE00\uC790\uC5EC\uB3C4
                }
                a.value = src.substring(p + 1, ve);
                java.util.regex.Matcher um = UNCLOSED_VALUE.matcher(a.value);
                if (um.matches()) {
                    // property="nm prepend="and" : 값의 닫는 따옴표가 빠져 다음 속성까지 삼킴 → 다음 속성부터 다시 읽는다
                    err(as, "\uC18D\uC131 '" + a.name + "' \uAC12\uC758 \uB2EB\uB294 \uB530\uC634\uD45C(" + q + ")\uAC00 \uBE60\uC84C\uC2B5\uB2C8\uB2E4: "
                            + a.name + "=" + q + um.group(1) + q + " \uCC98\uB7FC \uB2EB\uC73C\uC138\uC694.");
                    a.value = um.group(1);
                    p = p + 1 + um.start(2);
                } else {
                    p = ve + 1;
                }
            }
            if (!seen.add(a.name)) {
                err(as, "\uC18D\uC131 '" + a.name + "' \uC774(\uAC00) \uC911\uBCF5\uB418\uC5C8\uC2B5\uB2C8\uB2E4.");
            }
            n.attrs.add(a);
        }
        pos = Math.min(p, src.length());
        n.openTagText = src.substring(start, pos);
        validateAttrs(n);
        return n;
    }

    /** 값 끝이 ' 이름=' 이면 닫는 따옴표가 빠져 다음 속성의 여는 따옴표까지 읽은 것 */
    private static final Pattern UNCLOSED_VALUE = Pattern.compile("(\\S*)\\s+([A-Za-z_][A-Za-z0-9_]*)\\s*=\\s*");

    /**
     * 앞 속성은 제대로 읽었는데 이 태그에 없는 이름(a.nm 등)이 '=' 나 따옴표 없이 나오면, 태그를 닫는 '>' 가 빠져
     * SQL 이 속성처럼 읽힌 것으로 보고 한 번만 알린다.
     */
    private boolean missingGt(XNode n, Attr a, int as) {
        Set<String> allowed = ALLOWED.get(n.name);
        if (n.attrs.isEmpty() || allowed == null || allowed.contains(a.name)) {
            return false;
        }
        err(as, "\uD0DC\uADF8 <" + n.name + "> \uB97C \uB2EB\uB294 '>' \uAC00 \uBE60\uC9C4 \uAC83 \uAC19\uC2B5\uB2C8\uB2E4: '" + a.name
                + "' \uC55E\uC5D0 '>' \uB97C \uB123\uC73C\uC138\uC694.");
        return true;
    }

    private void validateAttrs(XNode n) {
        Set<String> allowed = ALLOWED.get(n.name);
        if (allowed == null) {
            return;
        }
        for (Attr a : n.attrs) {
            if (!allowed.contains(a.name)) {
                issues.add(new SqlTokenizer.Issue(a.line, a.col, "\uC798\uBABB\uB41C \uC18D\uC131: <" + n.name + "> \uC5D0\uB294 '" + a.name
                        + "' \uC18D\uC131\uC744 \uC4F8 \uC218 \uC5C6\uC2B5\uB2C8\uB2E4. (\uC0AC\uC6A9 \uAC00\uB2A5: " + new java.util.TreeSet<String>(allowed) + ")", false));
            }
        }
        if ((STATEMENT_TAGS.contains(n.name) && !n.name.equals("selectKey")) && attr(n, "id") == null) {
            err(n.start, "\uC18D\uC131 \uB204\uB77D: <" + n.name + "> \uC5D0 id \uC18D\uC131\uC774 \uD544\uC694\uD569\uB2C8\uB2E4.");
        }
        if (n.name.equals("include") && attr(n, "refid") == null) {
            err(n.start, "\uC18D\uC131 \uB204\uB77D: <include> \uC5D0 refid \uC18D\uC131\uC774 \uD544\uC694\uD569\uB2C8\uB2E4.");
        }
        // iBatis 2: isNull·isEmpty·isEqual 등은 property 를 생략하면 파라미터 객체 자체를 검사한다 (C42)
        if ((n.name.equals("isPropertyAvailable") || n.name.equals("isNotPropertyAvailable")) && attr(n, "property") == null) {
            err(n.start, "\uC18D\uC131 \uB204\uB77D: <" + n.name + "> \uC5D0 property \uC18D\uC131\uC774 \uD544\uC694\uD569\uB2C8\uB2E4.");
        }
        if (BINARY_TAGS.contains(n.name) && attr(n, "compareValue") == null && attr(n, "compareProperty") == null) {
            err(n.start, "\uC18D\uC131 \uB204\uB77D: <" + n.name + "> \uC5D0 compareValue \uB610\uB294 compareProperty \uC18D\uC131\uC774 \uD544\uC694\uD569\uB2C8\uB2E4.");
        }
        for (Attr a : n.attrs) {
            if (a.name.equals("property") && a.value.trim().isEmpty()) {
                issues.add(new SqlTokenizer.Issue(a.line, a.col, "\uC798\uBABB\uB41C \uC18D\uC131: property \uAC12\uC774 \uBE44\uC5B4 \uC788\uC2B5\uB2C8\uB2E4.", false));
            }
            if (a.name.equals("prepend") && a.value.trim().matches("[A-Za-z]{3,}")) {
                String v = a.value.trim().toUpperCase(java.util.Locale.ROOT);
                for (String k : new String[]{"WHERE", "AND", "SET", "VALUES", "UNION"}) {
                    if (!v.equals(k) && !v.equals("OR") && SqlParser.editDistance(v, k) == 1) {
                        issues.add(new SqlTokenizer.Issue(a.line, a.col, "\uC798\uBABB\uB41C \uC18D\uC131: prepend \uAC12 '" + a.value
                                + "' \uB294 " + k + " \uC758 \uC624\uD0C0 \uAC19\uC2B5\uB2C8\uB2E4.", false));
                        break;
                    }
                }
            }
            if (a.name.equals("removeFirstPrepend") && !a.value.equals("true") && !a.value.equals("false") && !a.value.equals("iterate")) {
                issues.add(new SqlTokenizer.Issue(a.line, a.col, "\uC798\uBABB\uB41C \uC18D\uC131: removeFirstPrepend \uB294 true/false/iterate \uB9CC \uAC00\uB2A5\uD569\uB2C8\uB2E4.", false));
            }
        }
    }

    static String attr(XNode n, String name) {
        for (Attr a : n.attrs) {
            if (a.name.equals(name)) {
                return a.value;
            }
        }
        return null;
    }

    private static boolean isDynamicTag(String name) {
        return UNARY_TAGS.contains(name) || BINARY_TAGS.contains(name) || PARAM_TAGS.contains(name)
                || name.equals("dynamic") || name.equals("iterate");
    }

    /** at 의 닫는 태그 다음에 나오는 닫는 태그 이름 (없으면 null) */
    private String nextCloseName(int at) {
        java.util.regex.Matcher m = Pattern.compile("</\\s*([A-Za-z_][A-Za-z0-9_:.-]*)").matcher(src);
        return m.find(at + 2) ? m.group(1) : null;
    }

    private void closeTag(List<XNode> stack, String name, int at) {
        XNode top = stack.get(stack.size() - 1);
        if (top.kind == Kind.ELEMENT && top.name.equals(name)) {
            top.closed = true;
            stack.remove(stack.size() - 1);
            return;
        }
        int found = -1;
        for (int i = stack.size() - 1; i >= 1; i--) {
            if (stack.get(i).name.equals(name)) {
                found = i;
                break;
            }
        }
        if (found < 0 && top.kind == Kind.ELEMENT && isDynamicTag(top.name) && isDynamicTag(name)
                && !top.name.equals(nextCloseName(at))) {
            // 닫는 태그 이름만 틀린 경우(<isNotEmpty> … </isNotNull>): 이 닫는 태그가 top 을 닫는 것으로 보고 한 번만 알린다
            err(at, "\uD0DC\uADF8 \uC9DD \uBD88\uC77C\uCE58: </" + name + "> \uC740 <" + top.name + "> (Line " + lineOf(top.start)
                    + ", Column " + colOf(top.start) + ")\uC640 \uC9DD\uC774 \uB9DE\uC9C0 \uC54A\uC2B5\uB2C8\uB2E4. </" + top.name + "> \uB85C \uACE0\uCE58\uC138\uC694.");
            top.closed = true;
            stack.remove(stack.size() - 1);
            return;
        }
        if (found < 0) {
            err(at, "\uD0DC\uADF8 \uC9DD \uBD88\uC77C\uCE58: \uC5EC\uB294 \uD0DC\uADF8 \uC5C6\uC774 </" + name + "> \uAC00 \uB098\uC654\uC2B5\uB2C8\uB2E4."
                    + (top.kind == Kind.ELEMENT ? " (\uD604\uC7AC \uC5F4\uB9B0 \uD0DC\uADF8: <" + top.name + ">)" : ""));
            return;
        }
        for (int i = stack.size() - 1; i > found; i--) {
            XNode n = stack.get(i);
            // 원인은 닫히지 않은 여는 태그이므로 그 자리를 대표 위치로 하고, 어긋난 닫는 태그 위치는 괄호에 적는다
            err(n.start, "\uD0DC\uADF8 \uC9DD \uBD88\uC77C\uCE58: <" + n.name + "> \uAC00 \uB2EB\uD788\uC9C0 \uC54A\uC740 \uCC44 </"
                    + name + "> (Line " + lineOf(at) + ", Column " + colOf(at) + ") \uAC00 \uB098\uC654\uC2B5\uB2C8\uB2E4. </" + n.name + "> \uB97C \uB123\uC73C\uC138\uC694.");
            stack.remove(i);
        }
        stack.get(found).closed = true;
        stack.remove(found);
    }

    // =====================================================================
    // 검증 + 포매팅
    // =====================================================================

    private final SqlFormatter formatter;

    public IbatisFormatter() {
        this(new SqlFormatter());
    }

    public IbatisFormatter(SqlFormatter formatter) {
        this.formatter = formatter;
    }

    public Result format(String text) {
        Boolean save = SqlTokenizer.NO_SLASH_SEPARATOR.get();
        Boolean saveEsc = SqlFormatter.XML_ESCAPE_ANNO.get();
        SqlTokenizer.NO_SLASH_SEPARATOR.set(Boolean.TRUE);
        SqlFormatter.XML_ESCAPE_ANNO.set(Boolean.TRUE);
        try {
            return formatInner(text);
        } finally {
            SqlFormatter.XML_ESCAPE_ANNO.set(saveEsc);
            SqlTokenizer.NO_SLASH_SEPARATOR.set(save);
        }
    }

    private Result formatInner(String text) {
        Result r = new Result();
        XNode root = parse(text, r.issues);
        r.root = root;
        sqlDefs = new HashMap<String, XNode>();
        collectSql(root, sqlDefs);
        checkIdsAndIncludes(root, new HashMap<String, XNode>());
        rawWarned.clear();
        // SQL 조각 검사
        checkSql(root, r.issues);
        for (SqlTokenizer.Issue i : r.issues) {
            if (!i.warning) {
                r.hasErrors = true;
            }
        }
        if (r.hasErrors) {
            r.output = text;
            return r;
        }
        StringBuilder sb = new StringBuilder();
        List<String> annos = new ArrayList<String>();
        String rootWhole;
        try {
            rootWhole = renderRootWhole(root, annos);
        } catch (RuntimeException e) {
            rootWhole = null;
            annos.clear();
        }
        if (rootWhole != null) {
            sb.append(rootWhole);
        } else {
            for (XNode c : root.children) {
                render(sb, c, 0, annos);
            }
        }
        String out = trimEnd(sb.toString());
        String diff = verify(text, out, annos);
        if (diff != null) {
            r.warnings.add("\uD3EC\uB9E4\uD305 \uC804\uD6C4 \uD1A0\uD070\uC774 \uB2EC\uB77C \uC6D0\uBCF8\uC744 \uADF8\uB300\uB85C \uB3CC\uB824\uC90D\uB2C8\uB2E4. (" + diff + ")");
            r.output = text;
        } else {
            r.output = out;
            r.verified = true;
        }
        return r;
    }

    /** 모든 SQL 조각: 토큰 오류, 조각 파싱 오류, 문서 전체 괄호 짝 */
    private void checkSql(XNode root, List<SqlTokenizer.Issue> out) {
        List<XNode> texts = new ArrayList<XNode>();
        List<Object[]> parens = new ArrayList<Object[]>(); // [offset 기반 line, col, '(' or ')']
        Map<XNode, List<SqlTokenizer.Issue>> pending = new LinkedHashMap<XNode, List<SqlTokenizer.Issue>>();
        walk(root, texts, parens, out, null, pending);
        // 조각 단위 문법 오류는, 태그를 걷어낸 문장 전체(동적 조건 모두 참)가 정상으로 해석되면 오탐으로 보고 버린다.
        // (예: CASE ... <isEqual>WHEN ...</isEqual> ... END 처럼 SQL 이 태그 사이에서 잘린 경우)
        for (Map.Entry<XNode, List<SqlTokenizer.Issue>> e : pending.entrySet()) {
            if (!wholeParses(e.getKey() == null ? root : e.getKey())) {
                out.addAll(e.getValue());
            }
        }
        // 괄호 짝 (태그 경계를 넘어 이어질 수 있으므로 문서 전체 기준)
        List<Object[]> stack = new ArrayList<Object[]>();
        for (Object[] p : parens) {
            if (p[2].equals("(")) {
                stack.add(p);
            } else if (stack.isEmpty()) {
                out.add(new SqlTokenizer.Issue((Integer) p[0], (Integer) p[1],
                        "\uAD04\uD638 \uBD88\uC77C\uCE58: \uC5EC\uB294 \uAD04\uD638 '(' \uC5C6\uC774 \uB2EB\uB294 \uAD04\uD638 ')'\uAC00 \uB098\uC654\uC2B5\uB2C8\uB2E4.", false));
            } else {
                stack.remove(stack.size() - 1);
            }
        }
        for (Object[] p : stack) {
            out.add(new SqlTokenizer.Issue((Integer) p[0], (Integer) p[1], "\uAD04\uD638 \uBD88\uC77C\uCE58: \uC5EC\uB294 \uAD04\uD638 '('\uAC00 \uB2EB\uD788\uC9C0 \uC54A\uC558\uC2B5\uB2C8\uB2E4.", false));
        }
        for (SqlTokenizer.Issue i : out) {
            if (!i.warning) {
                return; // 앞 오류를 먼저 고치게 한다 (문장 전체 검사는 그 뒤에)
            }
        }
        checkWhole(root, out);
    }

    // =====================================================================
    // 문장 전체 검사: 태그를 걷어 낸 문장이 깨지는지 (조각 하나하나는 멀쩡해도)
    // =====================================================================

    /** 문장 태그(select/insert/update/delete/statement)마다 한 번 */
    private void checkWhole(XNode n, List<SqlTokenizer.Issue> out) {
        for (XNode c : n.children) {
            if (c.kind != Kind.ELEMENT) {
                continue;
            }
            if (WHOLE_TAGS.contains(c.name)) {
                SqlTokenizer.Issue i = checkStatement(c);
                if (i != null) {
                    out.add(i);
                }
            } else {
                checkWhole(c, out);
            }
        }
    }

    /**
     * 태그를 모두 넣은 문장(양자택일은 앞 갈래만)이 깨질 때만 본다. 모두 넣어 멀쩡하면 태그끼리 함께 써야 맞는 경우일 수 있다.
     *  - 동적 태그를 모두 뺀 문장(기본)이 멀쩡하고, 태그 하나(와 그 바깥·안쪽 태그)만 넣어도 깨지면 그 태그 때문에 생기는 오류.
     *    예) WHERE 없이 &lt;isNotEmpty prepend="and"&gt; → FROM CUST A AND … .
     *    하나씩 넣어 보므로, 동시에 참이 아닐 태그끼리 겹쳐 생기는 가짜 오류(ORDER BY 두 번 등)는 내지 않는다.
     *  - 기본 문장도 같은 자리에서 같은 오류면 태그와 상관없는 오류(인라인 뷰에 없는 컬럼 등).
     */
    private SqlTokenizer.Issue checkStatement(XNode stmt) {
        List<XNode> dyn = new ArrayList<XNode>();
        collectDynamic(stmt, dyn);
        if (dyn.size() > 80) {
            return null;
        }
        Probe base = probe(stmt, new HashSet<XNode>());
        Probe full = probe(stmt, null);
        if (base == null || full == null || full.issue == null) {
            return null; // 태그를 모두 넣은 문장이 멀쩡하면 알리지 않는다 (태그끼리 함께 써야 맞는 경우)
        }
        if (base.clean) {
            for (XNode t : dyn) {
                // 이 태그와 그 바깥 태그, 그리고 이 태그 안의 태그(안쪽 iterate 등, 양자택일은 앞 갈래만)
                Set<XNode> only = new HashSet<XNode>();
                for (XNode x = t.parent; x != null && x != stmt; x = x.parent) {
                    only.add(x);
                }
                addSubtree(t, only);
                Probe pr = probe(stmt, only);
                if (pr != null && pr.issue != null) {
                    boolean atTag = pr.issue.line == t.line && pr.issue.col == t.col;
                    return new SqlTokenizer.Issue(pr.issue.line, pr.issue.col, pr.issue.message + " (<" + t.name
                            + "> \uB0B4\uC6A9\uC774 \uB4E4\uC5B4\uAC08 \uB54C\uC758 \uC624\uB958"
                            + (atTag ? "" : ", \uD0DC\uADF8 \uC704\uCE58 Line " + t.line + ", Column " + t.col) + ")", false);
                }
            }
            return null;
        }
        if (base.issue != null && full.issue.line == base.issue.line && full.issue.col == base.issue.col
                && full.issue.message.equals(base.issue.message)) {
            return full.issue;
        }
        return null;
    }

    private static void addSubtree(XNode t, Set<XNode> out) {
        out.add(t);
        for (XNode c : t.children) {
            if (c.kind == Kind.ELEMENT && !hasPositiveTwin(t, c)) {
                addSubtree(c, out);
            }
        }
    }

    private static void collectDynamic(XNode n, List<XNode> out) {
        for (XNode c : n.children) {
            if (c.kind == Kind.ELEMENT && !c.name.equals("include") && !c.name.equals("selectKey")) {
                out.add(c);
            }
            collectDynamic(c, out);
        }
    }

    /** 검사용으로 이은 문장 하나 */
    private final class Probe {
        final StringBuilder sb = new StringBuilder();
        final List<int[]> spans = new ArrayList<int[]>(); // {sb 시작, sb 끝, 원문 위치, 고정(1)/비례(0)}
        Set<XNode> only;   // 넣을 동적 태그 (null: 모두, 양자택일은 앞 갈래만)
        boolean fail;
        SqlTokenizer.Issue issue; // 원문 위치로 옮긴 첫 오류 (없으면 null)
        boolean clean;            // 오류 없이 문장 하나로 해석됨

        /** dynamic 안에서 아직 prepend 를 뺄 태그를 못 만남. iBatis 처럼 prepend 없는 태그(isParameterPresent 등) 안쪽까지 본다 */
        boolean skipNext;

        void children(XNode parent) {
            String prepend = attr(parent, "prepend");
            boolean dyn = "dynamic".equals(parent.name) && prepend != null;
            boolean saved = skipNext;
            if (dyn) {
                skipNext = true;
            }
            for (XNode c : parent.children) {
                if (c.kind == Kind.ELEMENT && !c.name.equals("include") && !c.name.equals("selectKey")
                        && (only != null ? !only.contains(c) : hasPositiveTwin(parent, c))) {
                    continue;
                }
                emit(c);
            }
            if (dyn) {
                skipNext = saved;
            }
        }

        void put(String text, int src, boolean fixed) {
            int s0 = sb.length();
            sb.append(text);
            spans.add(new int[]{s0, sb.length(), src, fixed ? 1 : 0});
            sb.append('\n');
        }

        void emit(XNode c) {
            if (fail) {
                return;
            }
            switch (c.kind) {
                case TEXT:
                case CDATA:
                    put(c.text, c.start, false);
                    return;
                case COMMENT:
                    sb.append(' ');
                    return;
                case ELEMENT:
                    break;
                default:
                    fail = true;
                    return;
            }
            if (c.name.equals("selectKey")) {
                return;
            }
            if (STATEMENT_TAGS.contains(c.name)) {
                fail = true;
                return;
            }
            if (c.name.equals("include")) {
                XNode def = findSqlDef(attr(c, "refid"));
                if (def == null) {
                    fail = true; // 붙여넣은 범위에 정의가 없으면 문장 전체를 알 수 없다
                    return;
                }
                children(def);
                return;
            }
            int mark = sb.length(), markSpans = spans.size();
            String prepend = attr(c, "prepend");
            boolean skipped = false;
            if (prepend != null && skipNext) {
                skipped = true;
                skipNext = false;
            } else if (prepend != null && !prepend.trim().isEmpty()) {
                put(prepend, c.start, true);
            }
            String open = attr(c, "open");
            if (open != null && !open.trim().isEmpty()) {
                put(open, c.start, true);
            }
            int body = sb.length();
            children(c);
            if (sb.substring(body).trim().isEmpty()) {
                // 내용이 없으면 iBatis 는 prepend·open·close 도 붙이지 않는다
                sb.setLength(mark);
                while (spans.size() > markSpans) {
                    spans.remove(spans.size() - 1);
                }
                if (skipped) {
                    skipNext = true; // 빈 태그는 첫 태그가 아니다
                }
                return;
            }
            String close = attr(c, "close");
            if (close != null && !close.trim().isEmpty()) {
                put(close, c.start, true);
            }
        }

        /** 이은 문장의 (줄, 열) → 원문 위치 */
        int source(int line, int col) {
            int off = 0;
            for (int l = 1; l < line; l++) {
                int nl = sb.indexOf("\n", off);
                if (nl < 0) {
                    break;
                }
                off = nl + 1;
            }
            off += col - 1;
            int best = -1;
            for (int[] sp : spans) {
                if (off >= sp[0] && off < sp[1]) {
                    return sp[3] == 1 ? sp[2] : sp[2] + (off - sp[0]);
                }
                if (sp[1] <= off) {
                    best = sp[3] == 1 ? sp[2] : sp[2] + (sp[1] - sp[0]) - 1;
                }
            }
            return best < 0 ? 0 : best;
        }
    }

    /** 문장을 이어 해석해 본다. 이을 수 없거나 토큰 오류(조각 검사에서 이미 알림)면 null */
    private Probe probe(XNode stmt, Set<XNode> only) {
        Probe pr = new Probe();
        pr.only = only;
        pr.children(stmt);
        if (pr.fail) {
            return null;
        }
        SqlTokenizer tz = new SqlTokenizer(pr.sb.toString());
        List<SqlTokenizer.Token> toks = tz.run();
        if (!tz.getIssues().isEmpty()) {
            return null;
        }
        try {
            SqlParser p = new SqlParser(toks);
            List<SqlParser.Statement> sts = p.parseStatements();
            pr.clean = !p.hasErrors() && sts.size() == 1 && sts.get(0).kind != SqlParser.StmtKind.RAW;
            for (SqlTokenizer.Issue i : p.getIssues()) {
                if (!i.warning) {
                    int at = pr.source(i.line, i.col);
                    pr.issue = new SqlTokenizer.Issue(lineOf(at), colOf(at), i.message, false);
                    break;
                }
            }
        } catch (RuntimeException e) {
            return null;
        }
        return pr;
    }

    /** 문장 태그 내용을 (태그를 걷어내고 동적 조건을 모두 참으로 보아) 하나의 SQL 로 이었을 때 오류 없이 해석되는지 */
    private boolean wholeParses(XNode stmt) {
        Emitter em = new Emitter();
        for (XNode c : stmt.children) {
            if (isSelectKey(c)) {
                continue;
            }
            em.emit(c, false);
        }
        if (em.fail) {
            return false;
        }
        SqlTokenizer tz = new SqlTokenizer(em.sb.toString());
        List<SqlTokenizer.Token> toks = tz.run();
        if (!tz.getIssues().isEmpty()) {
            return false;
        }
        try {
            SqlParser p = new SqlParser(toks);
            List<SqlParser.Statement> sts = p.parseStatements();
            if (!p.hasErrors() && sts.size() == 1 && sts.get(0).kind != SqlParser.StmtKind.RAW) {
                return true;
            }
            if (!"sql".equals(stmt.name)) {
                return false;
            }
            SqlParser f = new SqlParser(tz.run(), true);
            return f.parseFragment() != null && !f.hasErrors();
        } catch (RuntimeException e) {
            return false;
        }
    }

    private void walk(XNode n, List<XNode> texts, List<Object[]> parens, List<SqlTokenizer.Issue> out,
                      XNode stmt, Map<XNode, List<SqlTokenizer.Issue>> pending) {
        if (n.kind == Kind.TEXT || n.kind == Kind.CDATA) {
            texts.add(n);
            int line = lineOf(n.start), col = colOf(n.start);
            SqlTokenizer tz = new SqlTokenizer(n.text, line, col);
            List<SqlTokenizer.Token> toks = tz.run();
            out.addAll(tz.getIssues());
            for (SqlTokenizer.Token t : toks) {
                if (t.type == SqlTokenizer.Type.LPAREN || t.type == SqlTokenizer.Type.RPAREN) {
                    parens.add(new Object[]{t.line, t.col, t.text});
                }
            }
            if (tz.getIssues().isEmpty()) {
                SqlParser p = new SqlParser(toks, true);
                p.parseFragment();
                List<SqlTokenizer.Issue> dst = pending.get(stmt);
                if (dst == null) {
                    dst = new ArrayList<SqlTokenizer.Issue>();
                    pending.put(stmt, dst);
                }
                for (SqlTokenizer.Issue i : p.getIssues()) {
                    if (!i.warning) {
                        dst.add(i);
                    }
                }
            }
            return;
        }
        if (n.kind == Kind.ELEMENT) {
            addAttrParens(n, "open", parens);
        }
        XNode inner = stmt;
        if (n.kind == Kind.ELEMENT && n.name != null && STATEMENT_TAGS.contains(n.name) && !n.name.equals("selectKey")
                && !n.name.equals("procedure")) {
            inner = n;
        }
        for (XNode c : n.children) {
            walk(c, texts, parens, out, inner, pending);
        }
        if (n.kind == Kind.ELEMENT) {
            addAttrParens(n, "close", parens);
        }
    }

    private void addAttrParens(XNode n, String attrName, List<Object[]> parens) {
        for (Attr a : n.attrs) {
            if (a.name.equals(attrName) || (a.name.equals("prepend") && attrName.equals("open"))) {
                for (char c : a.value.toCharArray()) {
                    if (c == '(' || c == ')') {
                        parens.add(new Object[]{a.line, a.col, String.valueOf(c)});
                    }
                }
            }
        }
    }

    private void render(StringBuilder sb, XNode n, int depth, List<String> annos) {
        String ind = spaces(depth * INDENT);
        switch (n.kind) {
            case COMMENT:
            case DECL:
                sb.append(ind).append(n.text.trim()).append('\n');
                break;
            case ELEMENT: {
                String whole;
                try {
                    whole = renderWhole(n, depth, annos);
                } catch (RuntimeException e) {
                    whole = null; // 문장 단위 정렬 실패 시 조각 단위 정렬로
                }
                if (whole != null) {
                    sb.append(whole);
                    break;
                }
                sb.append(ind).append(n.openTagText);
                if (n.selfClosing) {
                    sb.append('\n');
                    break;
                }
                if (n.children.isEmpty()) {
                    if (n.closed) {
                        sb.append("</").append(n.name).append('>');
                    }
                    sb.append('\n');
                    break;
                }
                sb.append('\n');
                // 문장 태그 안이 SQL 하나뿐일 때만 그 SQL 위에 별칭표를 붙인다 (태그 사이 조각에는 붙이지 않는다)
                for (XNode c : n.children) {
                    soleBody = WHOLE_TAGS.contains(n.name) && n.children.size() == 1;
                    render(sb, c, depth + 1, annos);
                }
                soleBody = false;
                if (n.closed) {
                    sb.append(ind).append("</").append(n.name).append(">\n");
                }
                break;
            }
            case TEXT:
                header = soleBody;
                soleBody = false;
                sb.append(formatSql(n.text, depth * INDENT, annos, n.start)).append('\n');
                header = false;
                break;
            case CDATA: {
                soleBody = false;
                String body = formatSql(n.text, (depth + 1) * INDENT, annos, n.start);
                String trimmed = body.trim();
                if (trimmed.isEmpty()) {
                    sb.append(ind).append("<![CDATA[").append(n.text).append("]]>\n");
                } else if (trimmed.indexOf('\n') < 0 && !trimmed.contains("--") && trimmed.length() < 80) {
                    sb.append(ind).append("<![CDATA[ ").append(trimmed).append(" ]]>\n");
                } else {
                    sb.append(ind).append("<![CDATA[\n").append(body).append('\n').append(ind).append("]]>\n");
                }
                break;
            }
            default:
                for (XNode c : n.children) {
                    render(sb, c, depth, annos);
                }
        }
    }

    /** 해석하지 못해 원문 그대로 둔 조각의 경고 문구 (GUI 상태 줄이 이 문구로 건수를 센다) */
    public static final String RAW_KEPT = "문장 전체를 해석하지 못해 이 구간은 원문 그대로 두었습니다(들여쓰기만 맞춤).";

    /** 원문 그대로 둔 조각 경고 수 */
    public static int rawKeptCount(List<SqlTokenizer.Issue> issues) {
        int n = 0;
        for (SqlTokenizer.Issue i : issues) {
            if (i.warning && RAW_KEPT.equals(i.message)) {
                n++;
            }
        }
        return n;
    }

    /** 원문 그대로 둔 조각 시작 위치 (문장 정렬을 여러 번 시도해도 경고는 한 번만) */
    private final Set<Integer> rawWarned = new HashSet<Integer>();

    /** SQL 조각 하나 정렬. 해석할 수 없으면 원문을 들여쓰기만 맞추고 경고를 남긴다. 결과의 첫 줄에도 들여쓰기 포함 */
    /** 지금 그리는 자식이 문장 태그 안의 유일한 SQL 인가 (render 가 정한다) */
    private boolean soleBody;
    /** formatSql 이 별칭표를 붙여도 되는가 (문장 태그 안의 유일한 SQL) */
    private boolean header;

    private String formatSql(String text, int base, List<String> annos, int start) {
        List<SqlTokenizer.Token> toks = new SqlTokenizer(text).run();
        boolean hasCode = false;
        for (SqlTokenizer.Token t : toks) {
            if (!t.isComment()) {
                hasCode = true;
            }
        }
        if (hasCode) {
            SqlParser p = new SqlParser(toks, true);
            SqlParser.Statement st = p.parseFragment();
            if (st != null) {
                List<String> local = new ArrayList<String>();
                // 조각이 아닌 완결된 문장이면 별칭표(-- 테이블: ...)도 붙인다
                String out = formatter.renderStatementText(st, base, text, local, header && st.kind != SqlParser.StmtKind.FRAGMENT);
                if (SqlFormatter.verify(toks, out, local) == null) {
                    annos.addAll(local);
                    return spaces(base) + out;
                }
            }
            if (issues != null && lineStarts != null && start >= 0 && rawWarned.add(start)) {
                int at = start;
                while (at < start + text.length() && Character.isWhitespace(text.charAt(at - start))) {
                    at++;
                }
                warn(at, RAW_KEPT);
            }
        }
        return reindent(text, base, toks);
    }

    /** 원문 유지 + 들여쓰기만 조정 (여러 줄 문자열/주석이 있으면 들여쓰기도 건드리지 않음) */
    static String reindent(String text, int base, List<SqlTokenizer.Token> toks) {
        for (SqlTokenizer.Token t : toks) {
            if ((t.type == SqlTokenizer.Type.STRING || t.type == SqlTokenizer.Type.BLOCK_COMMENT
                    || t.type == SqlTokenizer.Type.QUOTED_IDENT) && t.text.indexOf('\n') >= 0) {
                return text.replaceAll("^\\s*\\n", "").replaceAll("\\s+$", "");
            }
        }
        String[] lines = text.replace("\r\n", "\n").split("\n");
        int min = Integer.MAX_VALUE;
        for (String l : lines) {
            if (l.trim().isEmpty()) {
                continue;
            }
            int w = 0;
            while (w < l.length() && (l.charAt(w) == ' ' || l.charAt(w) == '\t')) {
                w++;
            }
            min = Math.min(min, w);
        }
        StringBuilder sb = new StringBuilder();
        for (String l : lines) {
            if (l.trim().isEmpty()) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append('\n');
            }
            String body = l.substring(Math.min(min, l.length()));
            sb.append(spaces(base)).append(trimEnd(body));
        }
        return sb.toString();
    }

    // =====================================================================
    // 문장 단위 정렬: 태그를 자리 표식으로 바꿔 문장 전체를 한 번에 정렬한 뒤 태그로 되돌린다.
    //  - 동적 태그 사이에서 잘린 SQL(WITH 안, WHERE 중간, 서브쿼리 안)도 문장 전체 문맥으로 정렬된다.
    //  - prepend/open/close 와 include 내용은 해석용으로만 넣었다가 결과에서 지운다.
    //  - 결과를 다시 읽어 태그·속성·SQL 토큰·주석이 원본과 같을 때만 쓰고, 아니면 조각별 정렬로 돌아간다.
    // =====================================================================

    private static final Set<String> WHOLE_TAGS = new HashSet<String>(Arrays.asList(
            "select", "insert", "update", "delete", "statement"));

    private Map<String, XNode> sqlDefs = new HashMap<String, XNode>();

    /** 표식을 넣은 SQL 만들기 */
    private final class Emitter {
        final StringBuilder sb = new StringBuilder();
        final Map<Integer, XNode> tags = new HashMap<Integer, XNode>();
        int next = 1;
        boolean fail;
        int guard;
        // 양자택일 모드(C57): 동시에 참일 수 없는 짝(isEqual/isNotEqual 등)의 뒤 갈래는 내용 없이 자리만 두고,
        // 태그 줄은 표시 글(<~TWn~>)로 남겨 placeTwins 가 앞 갈래 옆에 따로 정렬해 끼운다.
        boolean twins;
        final Map<Integer, XNode> orig = new HashMap<Integer, XNode>();       // 표시 글 id → 원래 태그
        final Map<Integer, XNode> deferred = new HashMap<Integer, XNode>();   // 뒤 갈래 id → 앞 갈래 태그
        final Map<XNode, Integer> idOf = new java.util.IdentityHashMap<XNode, Integer>();

        /** 양자택일 모드에서 뒤 갈래면 자리만 두고 true */
        boolean deferTwin(XNode parent, XNode c) {
            if (!twins || c.kind != Kind.ELEMENT || c.selfClosing || c.children.isEmpty() || !hasPositiveTwin(parent, c)) {
                return false;
            }
            XNode partner = twinPartner(parent, c);
            if (partner == null || c.openTagText.indexOf('\n') >= 0) {
                fail = true;
                return true;
            }
            int id = next++;
            tags.put(id, twinMark(c, id));
            orig.put(id, c);
            deferred.put(id, partner);
            sb.append("\n/*~T").append(id).append("<*/ \n/*~T").append(id).append(">*/ ");
            return true;
        }

        /** dynamic 안에서 아직 prepend 를 뺄 태그를 못 만남. iBatis 처럼 prepend 없는 태그(isParameterPresent 등) 안쪽까지 본다 */
        boolean skipNext;

        void children(XNode parent) {
            String prepend = attr(parent, "prepend");
            boolean dyn = parent.name != null && parent.name.equals("dynamic") && prepend != null;
            boolean saved = skipNext;
            if (dyn) {
                skipNext = true;
            }
            for (XNode c : parent.children) {
                if (deferTwin(parent, c)) {
                    continue;
                }
                boolean skip = skipNext && c.kind == Kind.ELEMENT && attr(c, "prepend") != null;
                if (skip) {
                    skipNext = false;
                }
                emit(c, skip);
            }
            if (dyn) {
                skipNext = saved;
            }
        }

        void del(String text) {
            int id = next++;
            sb.append("\n/*~D").append(id).append("{*/ ").append(text).append("\n/*~D").append(id).append("}*/ ");
        }

        void emit(XNode c, boolean skipPrepend) {
            if (fail || ++guard > 5000) {
                fail = true;
                return;
            }
            switch (c.kind) {
                case TEXT:
                    sb.append(c.text).append('\n');
                    return;
                case CDATA: {
                    int id = next++;
                    sb.append("\n/*~C").append(id).append("[*/ ").append(c.text).append("\n/*~C").append(id).append("]*/ ");
                    return;
                }
                case COMMENT: {
                    int id = next++;
                    tags.put(id, c);
                    sb.append("\n/*~T").append(id).append("<*/ \n/*~T").append(id).append(">*/ ");
                    return;
                }
                case ELEMENT:
                    break;
                default:
                    fail = true;
                    return;
            }
            if (c.name.equals("selectKey") || STATEMENT_TAGS.contains(c.name)) {
                fail = true;
                return;
            }
            int id = next++;
            if (twins && !c.name.equals("include") && c.openTagText.indexOf('\n') < 0) {
                tags.put(id, twinMark(c, id));
                orig.put(id, c);
                idOf.put(c, id);
            } else {
                tags.put(id, c);
            }
            sb.append("\n/*~T").append(id).append("<*/ ");
            if (c.name.equals("include")) {
                XNode def = findSqlDef(attr(c, "refid"));
                // 붙여넣은 범위에 <sql> 정의가 없으면 내용 없이 태그 자리만 둔다(조건 조각이면 문장은 그대로 성립)
                if (def != null) {
                    int d = next++;
                    sb.append("\n/*~D").append(d).append("{*/ ");
                    children(def);
                    sb.append("\n/*~D").append(d).append("}*/ ");
                }
            } else {
                String prepend = attr(c, "prepend");
                if (prepend != null && !skipPrepend && !prepend.trim().isEmpty()) {
                    del(prepend);
                }
                String open = attr(c, "open");
                if (open != null && !open.trim().isEmpty()) {
                    del(open);
                }
                children(c);
                String close = attr(c, "close");
                if (close != null && !close.trim().isEmpty()) {
                    del(close);
                }
            }
            sb.append("\n/*~T").append(id).append(">*/ ");
        }
    }

    private static final Pattern TWIN_MARK = Pattern.compile("^( *)<~TW(\\d+)~>$");

    /** 태그 줄 자리에 남길 표시 글 (restoreTags 가 여는 태그 대신 쓴다) */
    private static XNode twinMark(XNode c, int id) {
        XNode m = new XNode();
        m.kind = Kind.ELEMENT;
        m.name = c.name;
        m.openTagText = "<~TW" + id + "~>";
        m.selfClosing = c.selfClosing;
        m.closed = c.closed;
        return m;
    }

    private static final Set<String> TWIN_TAGS = new HashSet<String>(Arrays.asList(
            "isEqual", "isNotEqual", "isEmpty", "isNotEmpty", "isNull", "isNotNull",
            "isPropertyAvailable", "isNotPropertyAvailable", "isParameterPresent", "isNotParameterPresent"));

    /** 뒤 갈래 c 를 맞춰 놓을 앞 갈래: 같은 부모 안, 같은 property 의 조건 태그 중 뒤 갈래가 아닌 첫 태그 */
    private static XNode twinPartner(XNode parent, XNode c) {
        for (XNode o : parent.children) {
            if (o != c && o.kind == Kind.ELEMENT && TWIN_TAGS.contains(o.name) && !o.selfClosing
                    && same(attr(o, "property"), attr(c, "property")) && !hasPositiveTwin(parent, o)) {
                return o;
            }
        }
        return null;
    }

    /**
     * 양자택일 모드 결과의 표시 글을 태그로 되돌리고, 뒤 갈래를 앞 갈래 바로 그 자리 모양으로 끼운다.
     * 뒤 갈래 태그 줄은 앞 갈래 태그와 같은 열, 내용 첫 줄은 앞 갈래 내용 첫 줄과 같은 열(내용은 조각 단위 정렬).
     * 맞출 수 없으면 null.
     */
    private String placeTwins(String restored, Emitter em, List<String> local) {
        List<String> lines = new ArrayList<String>(Arrays.asList(restored.split("\n", -1)));
        Map<Integer, Integer> lineOfId = new HashMap<Integer, Integer>();
        for (int i = 0; i < lines.size(); i++) {
            java.util.regex.Matcher mm = TWIN_MARK.matcher(lines.get(i));
            if (mm.matches()) {
                lineOfId.put(Integer.parseInt(mm.group(2)), i);
            }
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < lines.size(); i++) {
            String ln = lines.get(i);
            java.util.regex.Matcher mm = TWIN_MARK.matcher(ln);
            if (!mm.matches()) {
                if (ln.indexOf("<~TW") >= 0) {
                    return null;
                }
                appendLine(sb, ln);
                continue;
            }
            int id = Integer.parseInt(mm.group(2));
            XNode o = em.orig.get(id);
            if (o == null) {
                return null;
            }
            XNode partner = em.deferred.get(id);
            if (partner == null) {
                appendLine(sb, mm.group(1) + o.openTagText);
                continue;
            }
            Integer pid = em.idOf.get(partner);
            Integer pl = pid == null ? null : lineOfId.get(pid);
            String close = "</" + o.name + ">";
            if (pl == null || i + 1 >= lines.size() || !lines.get(i + 1).trim().equals(close)) {
                return null;
            }
            int tagCol = lead(lines.get(pl));
            String pNext = pl + 1 < lines.size() ? lines.get(pl + 1) : "";
            int bodyCol = pNext.trim().isEmpty() || pNext.trim().equals("</" + partner.name + ">")
                    ? tagCol + INDENT : lead(pNext);
            // 뒤 갈래는 조각 단위로 그리고(맨 위 기준), 열만 옮긴다
            StringBuilder f = new StringBuilder();
            render(f, o, 0, local);
            String[] fl = trimEnd(f.toString()).split("\n", -1);
            if (fl.length < 2 || !fl[0].equals(o.openTagText) || !fl[fl.length - 1].equals(close)) {
                return null;
            }
            int shift = Integer.MIN_VALUE;
            for (int k = 1; k < fl.length - 1; k++) {
                if (!fl[k].trim().isEmpty()) {
                    shift = bodyCol - lead(fl[k]);
                    break;
                }
            }
            appendLine(sb, spaces(tagCol) + o.openTagText);
            for (int k = 1; k < fl.length - 1; k++) {
                if (fl[k].trim().isEmpty()) {
                    appendLine(sb, "");
                } else {
                    appendLine(sb, spaces(Math.max(0, lead(fl[k]) + shift)) + fl[k].trim());
                }
            }
            appendLine(sb, spaces(tagCol) + close);
            i++; // 닫는 태그 줄은 위에서 썼다
        }
        return sb.toString();
    }

    private static void appendLine(StringBuilder sb, String ln) {
        if (sb.length() > 0) {
            sb.append('\n');
        }
        sb.append(ln);
    }

    private static int lead(String s) {
        int n = 0;
        while (n < s.length() && s.charAt(n) == ' ') {
            n++;
        }
        return n;
    }

    private XNode findSqlDef(String refid) {
        if (refid == null) {
            return null;
        }
        XNode d = sqlDefs.get(refid);
        if (d == null && refid.indexOf('.') >= 0) {
            d = sqlDefs.get(refid.substring(refid.lastIndexOf('.') + 1));
        }
        return d;
    }

    /**
     * 문장 태그 하나를 통째로 정렬. 할 수 없으면 null (조각별 정렬로 대체).
     * 태그를 모두 참으로 이어 붙여 실패하면, 동시에 참일 수 없는 짝은 앞 갈래만 넣어 한 번 더 해 본다 (C57).
     */
    private String renderWhole(XNode n, int depth, List<String> annos) {
        String r;
        try {
            r = renderWhole(n, depth, annos, false);
        } catch (RuntimeException e) {
            r = null;
        }
        return r != null ? r : renderWhole(n, depth, annos, true);
    }

    private String renderWhole(XNode n, int depth, List<String> annos, boolean twins) {
        if (n.selfClosing || !n.closed || !WHOLE_TAGS.contains(n.name)) {
            return null;
        }
        // 태그·CDATA 가 섞여 있을 때만 (순수 텍스트는 조각별 정렬과 같다)
        List<XNode> kids = new ArrayList<XNode>(n.children);
        XNode keyFirst = null, keyLast = null;
        int a = firstSignificant(kids, true), b = firstSignificant(kids, false);
        if (a >= 0 && isSelectKey(kids.get(a))) {
            keyFirst = kids.remove(a);
        } else if (b >= 0 && isSelectKey(kids.get(b))) {
            keyLast = kids.remove(b);
        }
        boolean mixed = false;
        for (XNode c : kids) {
            // XML 주석(<!-- -->)이 문장 중간에 있어도 통째로 정렬한다
            // (조각으로 나누면 앞뒤 정렬이 따로 놀고, FROM 이 없는 조각은 명세 설명도 못 단다)
            if (c.kind == Kind.ELEMENT || c.kind == Kind.CDATA || c.kind == Kind.COMMENT) {
                mixed = true;
            }
        }
        if (!mixed) {
            return null;
        }
        int base = (depth + 1) * INDENT;
        List<String> local = new ArrayList<String>();
        String body = wholeBody(n, kids, base, local, twins);
        if (body == null) {
            return null;
        }
        String ind = spaces(depth * INDENT);
        StringBuilder sb = new StringBuilder();
        sb.append(ind).append(n.openTagText).append('\n');
        if (keyFirst != null) {
            render(sb, keyFirst, depth + 1, local);
        }
        sb.append(body).append('\n');
        if (keyLast != null) {
            render(sb, keyLast, depth + 1, local);
        }
        sb.append(ind).append("</").append(n.name).append(">\n");
        String result = sb.toString();
        // 문장 단위 확인: 다시 읽어 원본과 태그·속성·토큰·주석이 같아야 한다
        List<String> ca = new ArrayList<String>(), cma = new ArrayList<String>();
        List<String> cb = new ArrayList<String>(), cmb = new ArrayList<String>();
        flattenNode(n, ca, cma, null);
        XNode again = new IbatisFormatter(formatter).parse(result, new ArrayList<SqlTokenizer.Issue>());
        XNode el = null;
        for (XNode c : again.children) {
            if (c.kind == Kind.ELEMENT) {
                el = c;
                break;
            }
        }
        if (el == null) {
            return null;
        }
        flattenNode(el, cb, cmb, null);
        cmb = dropAdded(cma, cmb, local);
        if (!ca.equals(cb) || !cma.equals(cmb)) {
            return null;
        }
        annos.addAll(local);
        return result;
    }

    /** 자식 노드들을 문장 하나로 보고 통째로 정렬한 본문. 할 수 없으면 null */
    private String wholeBody(XNode parent, List<XNode> kids, int base, List<String> local, boolean twins) {
        Emitter em = new Emitter();
        em.twins = twins;
        for (XNode c : kids) {
            if (!em.deferTwin(parent, c)) {
                em.emit(c, false);
            }
        }
        if (em.fail || (twins && em.deferred.isEmpty())) {
            return null;
        }
        String marked = em.sb.toString();
        SqlTokenizer tz = new SqlTokenizer(marked);
        List<SqlTokenizer.Token> toks = tz.run();
        if (!tz.getIssues().isEmpty()) {
            return null;
        }
        SqlParser p = new SqlParser(toks);
        List<SqlParser.Statement> sts;
        try {
            sts = p.parseStatements();
        } catch (RuntimeException e) {
            return null;
        }
        if (p.hasErrors() || sts.size() != 1 || sts.get(0).kind == SqlParser.StmtKind.RAW) {
            return null;
        }
        for (SqlTokenizer.Issue i : p.getIssues()) {
            if (!i.warning || i.message.indexOf("\uc6d0\ubb38 \uadf8\ub300\ub85c") >= 0) {
                return null;
            }
        }
        String out;
        try {
            out = spaces(base) + formatter.renderStatementText(sts.get(0), base, marked, local, !twins);
        } catch (RuntimeException e) {
            return null;
        }
        String restored = restoreTags(cdataCloseBeforeAnno(cdataCloseThenComment(out, local), local), em.tags, base);
        return restored == null || !twins ? restored : placeTwins(restored, em, local);
    }

    private static final Pattern TRAIL_TAG_MARKS = Pattern.compile("(/\\*~[TDC]\\d+[<>{}\\[\\]]\\*/)+$");
    private static final Pattern CDATA_CLOSE_MARK = Pattern.compile("\\s*/\\*~C\\d+\\]\\*/");
    private static final Pattern LEAD_CDATA_CLOSE = Pattern.compile("^(\\s*)(/\\*~C\\d+\\]\\*/)");

    /**
     * 명세 설명 주석(-- 설명)이 CDATA 닫는 표식 앞에 붙은 줄은 닫는 표식을 주석 앞으로 옮긴다.
     * 그대로 두면 설명이 CDATA 안에 들어가 문서 검증에 걸리고, 문장 전체 정렬을 포기하게 된다.
     * 예: A.REG_DT &lt;= #dt#  -- 등록일 [CDATA 닫음]  →  A.REG_DT &lt;= #dt# [CDATA 닫음]  -- 등록일
     */
    static String cdataCloseBeforeAnno(String out, List<String> added) {
        if (added.isEmpty() || out.indexOf("/*~C") < 0) {
            return out;
        }
        String[] lines = out.split("\n", -1);
        // 줄 맨 앞의 닫는 표식: 앞 줄이 설명 주석으로 끝나면 주석 앞으로 옮긴다
        // (restoreTags 는 줄 맨 앞 닫는 표식을 앞 줄 끝에 붙이므로, 그대로 두면 설명 뒤에 붙는다)
        for (int i = 1; i < lines.length; i++) {
            if (lines[i] == null) {
                continue;
            }
            java.util.regex.Matcher m = LEAD_CDATA_CLOSE.matcher(lines[i]);
            if (!m.find()) {
                continue;
            }
            int j = i - 1;
            while (j > 0 && (lines[j] == null || lines[j].trim().isEmpty())) {
                j--;
            }
            String prev = trimEnd(lines[j]);
            for (String a : added) {
                if (prev.endsWith("  " + a)) {
                    String head = trimEnd(prev.substring(0, prev.length() - a.length()));
                    lines[j] = head + " " + m.group(2) + "  " + a;
                    lines[i] = m.group(1) + lines[i].substring(m.end());
                    // 다시 정렬한 경우: CDATA 뒤에 원래 있던 같은 설명이 남은 줄이면 그 줄을 뺀다
                    // (같은 글자의 주석이 한 번만 남아 원문 주석 수와 같다. 빼지 않으면 정렬할 때마다 한 줄씩 는다)
                    // 뒤에 태그 표식(/*~T4>*/ 등)이 붙어 있으면 표식은 설명 뒤로 옮긴다
                    String rest = lines[i].trim();
                    java.util.regex.Matcher tm = TRAIL_TAG_MARKS.matcher(rest);
                    String nm = tm.find() ? tm.group() : "";
                    if (rest.substring(0, rest.length() - nm.length()).trim().equals(a)) {
                        lines[j] = lines[j] + nm;
                        lines[i] = null;
                    }
                    break;
                }
            }
        }
        for (int i = 0; i < lines.length; i++) {
            String ln = lines[i];
            if (ln == null) {
                continue;
            }
            for (String a : added) {
                int at = ln.lastIndexOf("  " + a);
                if (at < 0) {
                    continue;
                }
                String tail = ln.substring(at + 2 + a.length());
                java.util.regex.Matcher m = CDATA_CLOSE_MARK.matcher(tail);
                StringBuilder marks = new StringBuilder();
                int p = 0;
                while (m.find() && m.start() == p) {
                    marks.append(m.group().trim());
                    p = m.end();
                }
                if (marks.length() == 0) {
                    continue;
                }
                lines[i] = trimEnd(ln.substring(0, at)) + " " + marks + "  " + a + tail.substring(p);
                // 다시 정렬한 경우: CDATA 뒤에 원래 있던 같은 설명이 다음 줄로 밀려 있으면 그 줄을 뺀다
                // (같은 글자의 주석이 한 번만 남아 원문 주석 수와 같다. 빼지 않으면 정렬할 때마다 한 줄씩 는다)
                if (i + 1 < lines.length && lines[i + 1] != null) {
                    // 뒤에 태그 표식(/*~T4>*/ 등)이 붙어 있을 수 있다: 표식은 처음 정렬 때처럼 설명 뒤로 옮긴다
                    String next = lines[i + 1].trim();
                    java.util.regex.Matcher tm = TRAIL_TAG_MARKS.matcher(next);
                    String nm = tm.find() ? tm.group() : "";
                    if (next.substring(0, next.length() - nm.length()).trim().equals(a)) {
                        lines[i] = lines[i] + nm.trim();
                        lines[i + 1] = null;
                    }
                }
                break;
            }
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < lines.length; i++) {
            if (lines[i] == null) {
                continue;
            }
            if (sb.length() > 0 || i > 0) {
                sb.append('\n');
            }
            sb.append(lines[i]);
        }
        return sb.toString();
    }

    private static final Pattern CLOSE_THEN_COMMENT = Pattern.compile("^\\s*((?:/\\*~C\\d+\\]\\*/)+)\\s*(--.*)$");

    /**
     * CDATA 닫는 표식 뒤에 줄 주석만 있는 줄(원문 "]]&gt; -- 메모")은 표식과 주석을 앞 줄 끝으로 올린다.
     * 그대로 두면 "]]&gt;" 만 앞 줄로 가고 주석은 혼자 다음 줄에 남아, 다시 정렬할 때마다 자리가 바뀐다.
     * 앞 줄 끝이 명세 설명이면 설명 대신 원래 주석을 둔다 (주석이 이미 있는 줄에 설명을 달지 않는 것과 같다).
     * 앞 줄에 다른 줄 주석이 있으면 옮기지 않는다 (주석 안으로 들어가므로).
     */
    static String cdataCloseThenComment(String out, List<String> added) {
        if (out.indexOf("/*~C") < 0) {
            return out;
        }
        String[] lines = out.split("\n", -1);
        boolean changed = false;
        for (int i = 1; i < lines.length; i++) {
            java.util.regex.Matcher m = CLOSE_THEN_COMMENT.matcher(lines[i]);
            if (!m.find()) {
                continue;
            }
            int j = i - 1;
            while (j > 0 && lines[j] != null && lines[j].trim().isEmpty()) {
                j--;
            }
            if (lines[j] == null || lines[j].trim().isEmpty()) {
                continue;
            }
            String prev = trimEnd(lines[j]);
            int drop = -1;
            for (int k = 0; k < added.size(); k++) {
                String a = added.get(k);
                if (prev.endsWith("  " + a)) {
                    prev = trimEnd(prev.substring(0, prev.length() - a.length()));
                    drop = k;
                    break;
                }
            }
            if (prev.indexOf("--") >= 0) {
                continue;
            }
            if (drop >= 0) {
                added.remove(drop);
            }
            lines[j] = prev + " " + m.group(1) + "  " + m.group(2);
            lines[i] = null;
            changed = true;
        }
        if (!changed) {
            return out;
        }
        StringBuilder sb = new StringBuilder();
        boolean first = true;
        for (String ln : lines) {
            if (ln == null) {
                continue;
            }
            if (!first) {
                sb.append('\n');
            }
            sb.append(ln);
            first = false;
        }
        return sb.toString();
    }

    /** 문장 태그 없이 붙여넣은 쿼리(안쪽 SQL + 동적 태그)를 통째로 정렬. 할 수 없으면 null */
    private String renderRootWhole(XNode root, List<String> annos) {
        String r;
        try {
            r = renderRootWhole(root, annos, false);
        } catch (RuntimeException e) {
            r = null;
        }
        return r != null ? r : renderRootWhole(root, annos, true);
    }

    private String renderRootWhole(XNode root, List<String> annos, boolean twins) {
        boolean tag = false;
        for (XNode c : root.children) {
            if (c.kind == Kind.ELEMENT && (STATEMENT_TAGS.contains(c.name) || "sqlMap".equals(c.name) || "mapper".equals(c.name))) {
                return null;
            }
            if (c.kind == Kind.DECL) {
                return null;
            }
            if (c.kind == Kind.ELEMENT || c.kind == Kind.CDATA) {
                tag = true;
            }
        }
        if (!tag) {
            return null;
        }
        List<String> local = new ArrayList<String>();
        String body = wholeBody(root, new ArrayList<XNode>(root.children), 0, local, twins);
        if (body == null) {
            return null;
        }
        List<String> ca = new ArrayList<String>(), cma = new ArrayList<String>();
        List<String> cb = new ArrayList<String>(), cmb = new ArrayList<String>();
        flattenNode(root, ca, cma, null);
        XNode again = new IbatisFormatter(formatter).parse(body, new ArrayList<SqlTokenizer.Issue>());
        flattenNode(again, cb, cmb, null);
        cmb = dropAdded(cma, cmb, local);
        if (!ca.equals(cb) || !cma.equals(cmb)) {
            return null;
        }
        annos.addAll(local);
        return body + "\n";
    }

    private static boolean isSelectKey(XNode c) {
        return c.kind == Kind.ELEMENT && "selectKey".equals(c.name);
    }

    /** 공백 텍스트를 건너뛴 첫(또는 마지막) 자식 위치 */
    private static int firstSignificant(List<XNode> kids, boolean fromStart) {
        for (int k = 0; k < kids.size(); k++) {
            int i = fromStart ? k : kids.size() - 1 - k;
            XNode c = kids.get(i);
            if (c.kind == Kind.TEXT && c.text.trim().isEmpty()) {
                continue;
            }
            return i;
        }
        return -1;
    }

    private static final Pattern ANY_MARK = Pattern.compile("/\\*~([TDC])(\\d+)([<>{}\\[\\]])\\*/");

    /** 정렬 결과의 표식을 태그 줄로 되돌린다. 짝이 안 맞으면 null */
    /** restoreTags 안에서 '남길 빈 줄' 표시 (같은 객체인지로 비교) */
    private static final String KEEP_BLANK = new String("");

    private static String restoreTags(String out, Map<Integer, XNode> tags, int base) {
        // 1) 지울 구간(prepend/open/close/include 내용): 표식은 빼고 글자는 공백으로 (줄바꿈 유지 → 열 보존)
        StringBuilder s1 = new StringBuilder();
        java.util.regex.Matcher m = ANY_MARK.matcher(out);
        int pos = 0;
        int delDepth = 0;
        while (true) {
            boolean found = m.find(pos);
            int end = found ? m.start() : out.length();
            for (int i = pos; i < end; i++) {
                char ch = out.charAt(i);
                s1.append(delDepth > 0 && ch != '\n' ? ' ' : ch);
            }
            if (!found) {
                break;
            }
            String k = m.group(1), op = m.group(3);
            if (k.equals("D")) {
                delDepth += op.equals("{") ? 1 : -1;
                if (delDepth < 0) {
                    return null;
                }
            } else if (delDepth == 0) {
                s1.append(m.group());
            }
            pos = m.end();
        }
        if (delDepth != 0) {
            return null;
        }
        // 2) CDATA 표식 → 실제 CDATA 구분자
        //    줄 맨 앞에 온 닫는 표식은 앞 줄 끝으로 옮겨 다음 줄의 열이 밀리지 않게 한다
        List<String> l1 = new ArrayList<String>(Arrays.asList(s1.toString().split("\n", -1)));
        for (int i = 0; i < l1.size(); i++) {
            String ln = l1.get(i);
            java.util.regex.Matcher cm = Pattern.compile("^(\\s*)(/\\*~C\\d+\\]\\*/)").matcher(ln);
            if (cm.find()) {
                int j = i - 1;
                while (j >= 0 && l1.get(j).trim().isEmpty()) {
                    j--;
                }
                if (j >= 0) {
                    l1.set(j, trimEnd(l1.get(j)) + " ]]>");
                    l1.set(i, cm.group(1) + ln.substring(cm.end()));
                }
            }
        }
        StringBuilder j1 = new StringBuilder();
        for (int i = 0; i < l1.size(); i++) {
            if (i > 0) {
                j1.append('\n');
            }
            j1.append(l1.get(i));
        }
        // 앞 글자에 바로 붙은 여는 표식은 한 칸 띄우고(ROWNUM<![CDATA[ 방지), 표식 둘레 공백은 한 칸으로
        String s2 = j1.toString().replaceAll("(?<=[^\\s/])/\\*~C(\\d+)\\[", " /*~C$1[")
                .replaceAll("/\\*~C\\d+\\[\\*/ *", "<![CDATA[ ").replaceAll(" *(?<!^)/\\*~C\\d+\\]\\*/", " ]]>")
                .replaceAll("^/\\*~C\\d+\\]\\*/", "]]>");
        // 3) 태그 표식 → 태그 줄
        List<String> lines = new ArrayList<String>();
        List<int[]> frames = new ArrayList<int[]>(); // {id, tagCol, delta, fixed, childCol}
        int delta = 0;
        String[] s2lines = s2.split("\n", -1);
        // 정렬 결과(표식 포함 원본)에서 처음부터 빈 줄이던 곳. 1·2단계는 줄 수를 바꾸지 않으므로 같은 줄 번호다
        String[] outLines = out.split("\n", -1);
        boolean[] outBlank = new boolean[outLines.length == s2lines.length ? outLines.length : 0];
        for (int k = 0; k < outBlank.length; k++) {
            outBlank[k] = outLines[k].trim().isEmpty() && k > 0 && k < outLines.length - 1;
        }
        // 표식을 뺀 SQL 글자가 있는 마지막 줄 (문장 끝 include 판정용)
        int lastTextLine = -1;
        for (int k = 0; k < s2lines.length; k++) {
            if (!ANY_MARK.matcher(s2lines[k]).replaceAll("").trim().isEmpty()) {
                lastTextLine = k;
            }
        }
        int lineNo = -1;
        for (String line : s2lines) {
            lineNo++;
            if (lineNo < outBlank.length && outBlank[lineNo]) {
                // SQL 정렬이 일부러 넣은 빈 줄(WITH 블록 사이, UNION 앞뒤)은 남긴다 (C12)
                lines.add(KEEP_BLANK);
                continue;
            }
            m = ANY_MARK.matcher(line);
            int lp = 0;
            int vis = 0;            // 표식 폭을 뺀 열
            int lineStart = -1;     // 이 줄 첫 글자 열 (원래 좌표)
            boolean textBefore = false;
            boolean commentOnly = false; // 이 줄의 앞 내용이 SQL 주석뿐 (/* 설명 */ 다음 태그)
            boolean afterOpen = false;
            boolean afterClose = false;
            int closedCol = 0;
            boolean closedInclude = false;
            while (true) {
                boolean found = m.find(lp);
                int end = found ? m.start() : line.length();
                String seg = line.substring(lp, end);
                if (!seg.trim().isEmpty()) {
                    int lead = 0;
                    while (lead < seg.length() && seg.charAt(lead) == ' ') {
                        lead++;
                    }
                    int orig = vis + lead;
                    if (lineStart < 0) {
                        lineStart = orig;
                    }
                    int[] top = frames.isEmpty() ? null : frames.get(frames.size() - 1);
                    int col;
                    if (afterOpen && top != null) {
                        col = top[1] + INDENT;
                        if (top[3] == 0) {
                            top[2] = col - orig;
                            top[3] = 1;
                        }
                    } else if (afterClose && (textBefore || closedInclude)) {
                        col = closedCol;
                        if (closedInclude) {
                            // include 뒤 내용: 이후 줄도 같은 만큼 옮긴다 (페이징 머리말 등)
                            int d = col - orig;
                            if (top != null) {
                                top[2] = d;
                            } else {
                                delta = d;
                            }
                        }
                    } else if (top != null && top[4] >= 0 && !textBefore && seg.trim().startsWith(",")) {
                        // 콤마 앞 목록(SET 등)의 고정 항목: 형제 태그와 같은 열
                        col = top[4];
                    } else {
                        col = orig + (top != null ? top[2] : delta);
                        if (top != null) {
                            top[3] = 1;
                        }
                    }
                    lines.add(spaces(Math.max(col, base)) + trimEnd(seg.substring(lead)));
                    String st = seg.trim();
                    commentOnly = (!textBefore || commentOnly) && st.startsWith("/*") && st.endsWith("*/")
                            && st.indexOf("*/") == st.length() - 2;
                    textBefore = true;
                    afterOpen = false;
                    afterClose = false;
                }
                vis += seg.length();
                if (!found) {
                    break;
                }
                String k = m.group(1), op = m.group(3);
                int id = Integer.parseInt(m.group(2));
                if (!k.equals("T")) {
                    lp = m.end();
                    continue;
                }
                XNode node = tags.get(id);
                if (node == null) {
                    return null;
                }
                int[] top = frames.isEmpty() ? null : frames.get(frames.size() - 1);
                int curDelta = top != null ? top[2] : delta;
                if (op.equals("<") && textBefore && node.kind == Kind.ELEMENT && "include".equals(node.name)
                        && node.selfClosing && !lines.isEmpty()
                        && (lineNo < lastTextLine || !ANY_MARK.matcher(line.substring(m.end())).replaceAll("").trim().isEmpty())) {
                    // 문장 끝 include(페이징 꼬리 등)는 붙이지 않고 따로 줄에 둔다
                    // SELECT <include refid="cols"/> 처럼 줄 중간의 include 는 그 줄 끝에 그대로 붙인다.
                    // include 내용이 차지하던 줄은 비워지고, 뒤따르는 ", B.BR_NM" 등은 정렬된 열에 남는다.
                    lines.set(lines.size() - 1, trimEnd(lines.get(lines.size() - 1)) + " " + node.openTagText);
                    frames.add(new int[]{id, -1, curDelta, 1, -1});
                    afterOpen = false;
                    afterClose = false;
                } else if (op.equals("<")) {
                    int tagCol;
                    if (!textBefore && top != null && top[4] >= 0) {
                        tagCol = top[4]; // 같은 부모 아래 형제 태그는 같은 열
                    } else if (!textBefore && afterOpen && top != null) {
                        tagCol = top[1] + INDENT;
                    } else if (!textBefore) {
                        tagCol = vis + curDelta;
                    } else if (commentOnly) {
                        tagCol = lineStart + curDelta; // 주석 줄 아래, 주석과 같은 열
                    } else {
                        tagCol = lineStart + curDelta + (node.name != null && node.name.equals("include") ? 0 : INDENT);
                    }
                    tagCol = Math.max(tagCol, base);
                    lines.add(spaces(tagCol) + (node.kind == Kind.COMMENT ? node.text.trim() : node.openTagText));
                    if (!textBefore && top != null && top[4] < 0) {
                        top[4] = tagCol;
                    }
                    frames.add(new int[]{id, tagCol, curDelta + INDENT, 0, -1});
                    afterOpen = true;
                    afterClose = false;
                } else {
                    if (top == null || top[0] != id) {
                        return null;
                    }
                    frames.remove(frames.size() - 1);
                    if (top[1] < 0) {
                        afterOpen = false;
                        afterClose = false;
                        closedInclude = false;
                        lp = m.end();
                        continue; // 줄 중간에 붙인 include: 닫을 때 할 일이 없다
                    }
                    if (node.kind == Kind.ELEMENT && !node.selfClosing && node.closed) {
                        lines.add(spaces(top[1]) + "</" + node.name + ">");
                    }
                    afterOpen = false;
                    afterClose = true;
                    closedCol = top[1];
                    closedInclude = node.kind == Kind.ELEMENT && "include".equals(node.name);
                }
                lp = m.end();
            }
        }
        if (!frames.isEmpty()) {
            return null;
        }
        // 4) "]]>" 로 시작하는 줄은 앞 줄 끝으로, 빈 줄 제거
        List<String> res = new ArrayList<String>();
        for (String l : lines) {
            if (l == KEEP_BLANK) {
                if (!res.isEmpty() && !res.get(res.size() - 1).isEmpty()) {
                    res.add("");
                }
                continue;
            }
            String t = l.trim();
            if (t.isEmpty()) {
                continue;
            }
            if (t.startsWith("]]>") && !res.isEmpty()) {
                res.set(res.size() - 1, res.get(res.size() - 1) + " ]]>");
                t = t.substring(3).trim();
                if (t.isEmpty()) {
                    continue;
                }
                int at = l.indexOf(" ]]>");
                l = at >= 0 ? l.substring(0, at) + l.substring(at + 4) : l.replaceFirst("\\]\\]>", "");
            }
            if (t.startsWith("</") && !res.isEmpty() && res.get(res.size() - 1).isEmpty()) {
                // 빈 줄 다음에 닫는 태그가 오면 닫는 태그를 빈 줄 위로 (태그 안 마지막 줄에 빈 줄이 붙지 않게)
                res.set(res.size() - 1, trimEnd(l));
                res.add("");
                continue;
            }
            res.add(trimEnd(l));
        }
        while (!res.isEmpty() && res.get(res.size() - 1).isEmpty()) {
            res.remove(res.size() - 1);
        }
        StringBuilder sb = new StringBuilder();
        for (String l : res) {
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append(l);
        }
        return sb.toString();
    }

    // =====================================================================
    // 전후 비교: 태그 + 속성 + SQL 토큰
    // =====================================================================

    private String verify(String original, String formatted, List<String> annos) {
        List<String> a = new ArrayList<String>(), ac = new ArrayList<String>();
        List<String> b = new ArrayList<String>(), bc = new ArrayList<String>();
        flattenDoc(original, a, ac, null);
        List<String> remain = new ArrayList<String>(annos);
        flattenDoc(formatted, b, bc, null);
        bc = dropAdded(ac, bc, remain);
        int n = Math.min(a.size(), b.size());
        for (int i = 0; i < n; i++) {
            if (!a.get(i).equals(b.get(i))) {
                return "\uD56D\uBAA9 #" + (i + 1) + " \uBD88\uC77C\uCE58: \uC6D0\uBCF8 " + a.get(i) + " / \uACB0\uACFC " + b.get(i);
            }
        }
        if (a.size() != b.size()) {
            return "\uD56D\uBAA9 \uAC1C\uC218 \uBD88\uC77C\uCE58: \uC6D0\uBCF8 " + a.size() + " / \uACB0\uACFC " + b.size();
        }
        if (!ac.equals(bc)) {
            return "\uC8FC\uC11D\uC774 \uB2EC\uB77C\uC84C\uC2B5\uB2C8\uB2E4.";
        }
        return null;
    }

    /**
     * 결과 주석에서 덧붙인 명세 설명(-- 설명)을 뺀다. 설명이 원문 주석과 글자가 같을 수 있으므로
     * 원문 주석 순서와 차례로 맞춰 보며, 원문 다음 주석과 같으면 원문 것으로 남긴다.
     */
    static List<String> dropAdded(List<String> orig, List<String> after, List<String> added) {
        List<String> remain = new ArrayList<String>(added);
        List<String> out = new ArrayList<String>();
        int oi = 0;
        for (String c : after) {
            if (oi < orig.size() && orig.get(oi).equals(c)) {
                oi++;
            } else if (c.startsWith("--") && remain.remove(c)) {
                continue;
            }
            out.add(c);
        }
        return out;
    }

    private void flattenDoc(String text, List<String> code, List<String> comments, List<String> removeComments) {
        IbatisFormatter p = new IbatisFormatter(formatter);
        XNode root = p.parse(text, new ArrayList<SqlTokenizer.Issue>());
        flattenNode(root, code, comments, removeComments);
    }

    private static void flattenNode(XNode n, List<String> code, List<String> comments, List<String> remove) {
        switch (n.kind) {
            case ELEMENT: {
                StringBuilder sb = new StringBuilder("<" + n.name);
                for (Attr a : n.attrs) {
                    sb.append(' ').append(a.name).append("=\"").append(a.value).append('"');
                }
                code.add(sb.append(n.selfClosing ? "/>" : ">").toString());
                for (XNode c : n.children) {
                    flattenNode(c, code, comments, remove);
                }
                if (n.closed && !n.selfClosing) {
                    code.add("</" + n.name + ">");
                }
                break;
            }
            case TEXT:
            case CDATA:
                if (n.kind == Kind.CDATA) {
                    code.add("<![CDATA[");
                }
                for (SqlTokenizer.Token t : new SqlTokenizer(n.text).run()) {
                    if (t.isComment()) {
                        comments.add(t.text);
                    } else {
                        code.add(t.compareKey());
                    }
                }
                if (n.kind == Kind.CDATA) {
                    code.add("]]>");
                }
                break;
            case COMMENT:
            case DECL:
                comments.add(n.text.trim());
                break;
            default:
                for (XNode c : n.children) {
                    flattenNode(c, code, comments, remove);
                }
        }
    }

    // =====================================================================
    // 보조
    // =====================================================================

    static String spaces(int n) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n; i++) {
            sb.append(' ');
        }
        return sb.toString();
    }

    static String trimEnd(String s) {
        int e = s.length();
        while (e > 0 && Character.isWhitespace(s.charAt(e - 1))) {
            e--;
        }
        return s.substring(0, e);
    }

    /** 문서 안의 모든 SQL 조각을 순서대로 (컬럼 추적용으로 태그를 걷어낸 SQL 이 필요할 때) */
    public static void collectText(XNode n, StringBuilder sb) {
        if (n.kind == Kind.TEXT || n.kind == Kind.CDATA) {
            sb.append(n.text).append('\n');
        }
        for (XNode c : n.children) {
            collectText(c, sb);
        }
    }

    /**
     * 컬럼 추적용: 모든 동적 조건이 참이라고 가정하고 태그를 걷어낸 SQL 을 만든다.
     * - prepend / open / close 속성을 실제 SQL 처럼 붙인다. (dynamic 안 첫 조건의 prepend 는 생략)
     * - iterate 내용은 한 번만 넣는다.
     * - include 는 같은 문서의 <sql id> 내용으로 바꾼다.
     * 처음 나오는 SQL 문장 태그(select 등) 하나만 대상으로 한다.
     */
    public static String expandAll(XNode root) {
        XNode stmt = findStatement(root);
        Map<String, XNode> sqls = new HashMap<String, XNode>();
        collectSql(root, sqls);
        StringBuilder sb = new StringBuilder();
        expand(stmt == null ? root : stmt, sb, sqls, false, 0);
        return sb.toString();
    }

    /**
     * 문서 안의 문장 태그마다 동적 조건을 모두 참으로 펼친 SQL. [라벨(예: &lt;select id="x"&gt;), SQL] 목록.
     * 문장 태그가 없으면(본문만 붙여넣음) 전체를 하나로 펼친다.
     */
    public static List<String[]> expandStatements(XNode root) {
        Map<String, XNode> sqls = new HashMap<String, XNode>();
        collectSql(root, sqls);
        List<XNode> stmts = new ArrayList<XNode>();
        collectStatements(root, stmts);
        List<String[]> out = new ArrayList<String[]>();
        if (stmts.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            expand(root, sb, sqls, false, 0);
            out.add(new String[]{"", sb.toString()});
            return out;
        }
        for (XNode n : stmts) {
            StringBuilder sb = new StringBuilder();
            expand(n, sb, sqls, false, 0);
            String id = attr(n, "id");
            out.add(new String[]{"<" + n.name + (id != null ? " id=\"" + id + "\"" : "") + ">", sb.toString()});
        }
        return out;
    }

    private static void collectStatements(XNode n, List<XNode> out) {
        if (n.kind == Kind.ELEMENT && STATEMENT_TAGS.contains(n.name) && !n.name.equals("sql") && !n.name.equals("selectKey")
                && !n.name.equals("procedure")) {
            out.add(n);
            return;
        }
        for (XNode c : n.children) {
            collectStatements(c, out);
        }
    }

    private static XNode findStatement(XNode n) {
        if (n.kind == Kind.ELEMENT && STATEMENT_TAGS.contains(n.name) && !n.name.equals("sql") && !n.name.equals("selectKey")) {
            return n;
        }
        for (XNode c : n.children) {
            XNode r = findStatement(c);
            if (r != null) {
                return r;
            }
        }
        return null;
    }

    /**
     * 같은 문서 안 statement/sql id 중복은 iBatis 가 읽을 때 실패하므로 오류,
     * 이 입력 안에 없는 &lt;include refid&gt; 는 다른 파일에 있을 수 있어 경고.
     */
    private void checkIdsAndIncludes(XNode n, Map<String, XNode> seen) {
        for (XNode c : n.children) {
            if (c.kind != Kind.ELEMENT) {
                continue;
            }
            String id = attr(c, "id");
            if (id != null && STATEMENT_TAGS.contains(c.name) && !c.name.equals("selectKey")) {
                XNode first = seen.get(id);
                if (first != null) {
                    err(c.start, "id '" + id + "' 가 두 번 있습니다 (먼저 쓴 곳: <" + first.name + "> Line " + lineOf(first.start)
                            + ", Column " + colOf(first.start) + "). iBatis 가 읽을 때 오류가 납니다. id 를 서로 다르게 쓰세요.");
                } else {
                    seen.put(id, c);
                }
            }
            if (c.name.equals("include") && attr(c, "refid") != null && findSqlDef(attr(c, "refid")) == null) {
                warn(c.start, "<include refid=\"" + attr(c, "refid") + "\"/> 가 가리키는 <sql id=\"" + attr(c, "refid")
                        + "\"> 가 이 입력 안에 없습니다. 다른 파일에 정의돼 있으면 무시하세요.");
            }
            checkIdsAndIncludes(c, seen);
        }
    }

    private static void collectSql(XNode n, Map<String, XNode> out) {
        if (n.kind == Kind.ELEMENT && n.name.equals("sql") && attr(n, "id") != null) {
            out.put(attr(n, "id"), n);
        }
        for (XNode c : n.children) {
            collectSql(c, out);
        }
    }

    /** 펼칠 때 서로 배타적인 태그(isEmpty/isNotEmpty 등) 때문에 한쪽을 뺀 곳이 있으면 true. */
    public static boolean hasExclusiveTwins(XNode n) {
        for (XNode c : n.children) {
            if (hasPositiveTwin(n, c) || hasExclusiveTwins(c)) {
                return true;
            }
        }
        return false;
    }

    private static final Map<String, String> NEGATIVE_TWIN = new HashMap<String, String>();
    static {
        NEGATIVE_TWIN.put("isEmpty", "isNotEmpty");
        NEGATIVE_TWIN.put("isNull", "isNotNull");
        NEGATIVE_TWIN.put("isNotEqual", "isEqual");
        NEGATIVE_TWIN.put("isNotPropertyAvailable", "isPropertyAvailable");
        NEGATIVE_TWIN.put("isNotParameterPresent", "isParameterPresent");
    }

    /**
     * 부정 조건 태그(isEmpty 등) c 와 짝이 되는 긍정 태그(isNotEmpty 등)가 같은 부모 안에
     * 같은 property(isEqual 은 compareValue/compareProperty 까지)로 있으면 true.
     * 둘은 동시에 참일 수 없으므로 "모두 참" 펼침에서는 긍정 쪽만 넣는다.
     */
    private static boolean hasPositiveTwin(XNode parent, XNode c) {
        if (c.kind == Kind.ELEMENT && c.name.equals("isEqual") && attr(c, "compareValue") != null) {
            // 같은 property 를 서로 다른 값과 비교하는 isEqual 이 앞에 있으면 둘 중 첫 번째만 넣는다
            for (XNode o : parent.children) {
                if (o == c) {
                    break;
                }
                if (o.kind == Kind.ELEMENT && o.name.equals("isEqual") && attr(o, "compareValue") != null
                        && same(attr(o, "property"), attr(c, "property"))
                        && !attr(o, "compareValue").equals(attr(c, "compareValue"))) {
                    return true;
                }
            }
            return false;
        }
        if (c.kind != Kind.ELEMENT || !NEGATIVE_TWIN.containsKey(c.name)) {
            return false;
        }
        String pos = NEGATIVE_TWIN.get(c.name);
        for (XNode o : parent.children) {
            if (o != c && o.kind == Kind.ELEMENT && pos.equals(o.name)
                    && same(attr(o, "property"), attr(c, "property"))
                    && same(attr(o, "compareValue"), attr(c, "compareValue"))
                    && same(attr(o, "compareProperty"), attr(c, "compareProperty"))) {
                return true;
            }
        }
        return false;
    }

    private static boolean same(String a, String b) {
        return a == null ? b == null : a.equals(b);
    }

    private static void expand(XNode n, StringBuilder sb, Map<String, XNode> sqls, boolean skipPrepend, int guard) {
        expand(n, sb, sqls, new boolean[]{skipPrepend}, guard);
    }

    /** skipNext[0]: dynamic 안에서 아직 prepend 를 뺄 태그를 못 만남 (iBatis 처럼 prepend 없는 태그 안쪽까지 본다) */
    private static void expand(XNode n, StringBuilder sb, Map<String, XNode> sqls, boolean[] skipNext, int guard) {
        if (guard > 50) {
            return;
        }
        switch (n.kind) {
            case TEXT:
            case CDATA:
                sb.append(' ').append(n.text).append(' ');
                return;
            case ELEMENT:
                if (n.name.equals("selectKey")) {
                    return;
                }
                if (n.name.equals("include")) {
                    XNode s = sqls.get(attr(n, "refid"));
                    if (s != null) {
                        expand(s, sb, sqls, skipNext, guard + 1);
                    }
                    return;
                }
                String prepend = attr(n, "prepend");
                if (prepend != null && !STATEMENT_TAGS.contains(n.name)) {
                    if (skipNext[0]) {
                        skipNext[0] = false;
                    } else {
                        sb.append(' ').append(prepend).append(' ');
                    }
                }
                String open = attr(n, "open");
                if (open != null && !STATEMENT_TAGS.contains(n.name)) {
                    sb.append(' ').append(open).append(' ');
                }
                boolean dyn = n.name.equals("dynamic") && prepend != null; // dynamic 의 prepend 가 첫 조건의 prepend 를 대신함
                boolean saved = skipNext[0];
                if (dyn) {
                    skipNext[0] = true;
                }
                for (XNode c : n.children) {
                    if (hasPositiveTwin(n, c)) {
                        continue; // isEmpty 와 isNotEmpty 가 나란히 있으면 값이 있는 쪽만 넣는다 (둘 다 넣으면 SQL 이 깨짐)
                    }
                    expand(c, sb, sqls, skipNext, guard + 1);
                }
                if (dyn) {
                    skipNext[0] = saved;
                }
                String close = attr(n, "close");
                if (close != null && !STATEMENT_TAGS.contains(n.name)) {
                    sb.append(' ').append(close).append(' ');
                }
                return;
            case ROOT:
                for (XNode c : n.children) {
                    expand(c, sb, sqls, new boolean[1], guard + 1);
                }
                return;
            default:
        }
    }
}
