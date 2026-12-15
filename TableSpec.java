import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 테이블 명세 (테이블명, 컬럼명, 설명)
 *
 * 지원 형식 (한 줄에 하나, 빈 줄과 # 으로 시작하는 줄은 무시):
 *   CSV   : EMP,EMP_ID,사원ID          (설명에 쉼표가 있으면 "..." 로 감싼다)
 *   TSV   : EMP\tEMP_ID\t사원ID
 *   텍스트 : EMP EMP_ID 사원ID          (공백 구분, 설명은 나머지 전부)
 *   점 표기: EMP.EMP_ID 사원ID
 *   테이블 설명은 컬럼명을 비워 둔다 : EMP,,사원 마스터   /  EMP 사원 마스터 는 지원하지 않음(모호)
 * 첫 줄이 "TABLE,COLUMN,..." 또는 "테이블,..." 같은 헤더면 건너뛴다.
 *
 * 컴파일: 단독 컴파일 가능 (javac -encoding UTF-8 TableSpec.java)
 */
public class TableSpec {

    /** 테이블명(대문자) → 테이블 설명 */
    private final Map<String, String> tableDesc = new LinkedHashMap<String, String>();
    /** 테이블명(대문자) → (컬럼명(대문자) → 설명) */
    private final Map<String, Map<String, String>> columns = new LinkedHashMap<String, Map<String, String>>();
    /** 테이블명(대문자) → 스키마(대문자). 명세에 SCHEMA.TABLE 로 적힌 테이블만 */
    private final Map<String, String> schemas = new LinkedHashMap<String, String>();
    private final List<String> warnings = new ArrayList<String>();

    public static TableSpec fromString(String text) {
        TableSpec s = new TableSpec();
        try {
            s.load(new StringReader(text));
        } catch (IOException e) {
            s.warnings.add("\uBA85\uC138 \uC77D\uAE30 \uC2E4\uD328: " + e.getMessage());
        }
        return s;
    }

    public static TableSpec fromFile(File f, String charset) throws IOException {
        TableSpec s = new TableSpec();
        Reader r = new InputStreamReader(new FileInputStream(f), charset);
        try {
            s.load(r);
        } finally {
            r.close();
        }
        return s;
    }

    public void load(Reader reader) throws IOException {
        BufferedReader br = new BufferedReader(reader);
        String line;
        int no = 0;
        while ((line = br.readLine()) != null) {
            no++;
            if (no == 1 && line.length() > 0 && line.charAt(0) == 0xFEFF) {
                line = line.substring(1); // UTF-8 BOM 제거
            }
            String t = line.trim();
            if (t.isEmpty() || t.startsWith("#")) {
                continue;
            }
            String[] f = splitLine(t);
            if (line.indexOf('\t') >= 0) {
                // 탭 구분은 줄 끝의 빈 칸까지 그대로 나눈다(trim 하면 "SCH.TB\t\t" 가 공백 구분으로 잘못 읽힘)
                String[] tp = line.split("\t", -1);
                f = tp.length == 2 || (tp.length >= 3 && !tp[2].trim().isEmpty()) ? splitLine(stripEnds(line)) : null;
            }
            if (f == null && line.indexOf('\t') >= 0) {
                // 설명이 빈 탭 구분 줄(명세 편집기에 등록만 해 둔 항목): 주석으로 쓸 내용은 없지만 스키마는 기억한다
                String tf = line.split("\t", -1)[0].trim().toUpperCase(Locale.ROOT);
                if (tf.lastIndexOf('.') > 0 && !tf.startsWith("\"")) {
                    rememberSchema(tf);
                }
                continue;
            }
            if (f == null) {
                warnings.add("\uBA85\uC138 " + no + "\uBC88\uC9F8 \uC904\uC744 \uD574\uC11D\uD560 \uC218 \uC5C6\uC2B5\uB2C8\uB2E4: " + t);
                continue;
            }
            String table = f[0].trim().toUpperCase(Locale.ROOT);
            String col = f[1].trim().toUpperCase(Locale.ROOT);
            String desc = f[2].trim();
            if (no == 1 && (table.equals("TABLE") || table.equals("TABLE_NAME") || table.startsWith("\uD14C\uC774\uBE14"))) {
                continue; // 헤더
            }
            if (table.lastIndexOf('.') > 0 && !table.startsWith("\"")) {
                table = rememberSchema(table); // SCHEMA.TABLE → 스키마 기억, 테이블명만 남김
            }
            if (table.isEmpty()) {
                warnings.add("\uBA85\uC138 " + no + "\uBC88\uC9F8 \uC904\uC5D0 \uD14C\uC774\uBE14\uBA85\uC774 \uC5C6\uC2B5\uB2C8\uB2E4.");
                continue;
            }
            if (!columns.containsKey(table)) {
                columns.put(table, new LinkedHashMap<String, String>());
            }
            if (col.isEmpty()) {
                tableDesc.put(table, desc);
            } else {
                columns.get(table).put(col, desc);
            }
        }
    }

    /** 줄 앞뒤의 공백(탭 제외)만 지운다 */
    private static String stripEnds(String line) {
        return line.replaceAll("^ +| +$", "");
    }

    /** "SCHEMA.TABLE" 의 스키마를 기억하고 테이블명을 돌려준다 */
    private String rememberSchema(String full) {
        int d = full.lastIndexOf('.');
        String table = full.substring(d + 1);
        String sch = full.substring(0, d).trim();
        if (!table.isEmpty() && !sch.isEmpty()) {
            schemas.put(table, sch);
            if (!columns.containsKey(table)) {
                columns.put(table, new LinkedHashMap<String, String>());
            }
        }
        return table;
    }

    /** 한 줄을 [테이블, 컬럼, 설명] 으로 나눈다. */
    private static String[] splitLine(String t) {
        List<String> parts;
        if (t.indexOf('\t') >= 0) {
            parts = new ArrayList<String>();
            for (String s : t.split("\t", -1)) {
                parts.add(s);
            }
        } else if (t.indexOf(',') >= 0) {
            parts = splitCsv(t);
        } else {
            // 공백 구분: "EMP EMP_ID 설명..." 또는 "EMP.EMP_ID 설명..."
            String[] ws = t.split("\\s+", 3);
            parts = new ArrayList<String>();
            if (ws[0].indexOf('.') > 0) {
                int i = ws[0].lastIndexOf('.'); // SCHEMA.TABLE.COLUMN 도 마지막 점에서 나눈다
                parts.add(ws[0].substring(0, i));
                parts.add(ws[0].substring(i + 1));
                parts.add(ws.length > 1 ? t.substring(ws[0].length()).trim() : "");
            } else {
                for (String s : ws) {
                    parts.add(s);
                }
            }
        }
        if (parts.size() == 2 && parts.get(0).indexOf('.') > 0) {
            String a = parts.get(0);
            int i = a.lastIndexOf('.');
            List<String> np = new ArrayList<String>();
            np.add(a.substring(0, i));
            np.add(a.substring(i + 1));
            np.add(parts.get(1));
            parts = np;
        }
        if (parts.size() < 3) {
            return null;
        }
        StringBuilder desc = new StringBuilder(parts.get(2));
        for (int i = 3; i < parts.size(); i++) {
            desc.append(',').append(parts.get(i)); // 따옴표 없이 쉼표가 들어간 설명은 이어 붙인다
        }
        return new String[]{parts.get(0), parts.get(1), desc.toString()};
    }

    /** 간단한 CSV 분리 ("..." 와 "" 이스케이프 지원) */
    private static List<String> splitCsv(String line) {
        List<String> out = new ArrayList<String>();
        StringBuilder sb = new StringBuilder();
        boolean q = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (q) {
                if (c == '"') {
                    if (i + 1 < line.length() && line.charAt(i + 1) == '"') {
                        sb.append('"');
                        i++;
                    } else {
                        q = false;
                    }
                } else {
                    sb.append(c);
                }
            } else if (c == '"') {
                q = true;
            } else if (c == ',') {
                out.add(sb.toString());
                sb.setLength(0);
            } else {
                sb.append(c);
            }
        }
        out.add(sb.toString());
        return out;
    }

    // ------------------------------------------------------------------ 조회

    private static String key(String name) {
        if (name == null) {
            return "";
        }
        String n = name.toUpperCase(Locale.ROOT);
        int i = n.lastIndexOf('.'); // 스키마.테이블 → 테이블
        return i >= 0 ? n.substring(i + 1) : n;
    }

    public boolean isEmpty() {
        return columns.isEmpty();
    }

    /** 명세에 적힌 테이블의 스키마. 없으면 null */
    public String schemaOf(String table) {
        return schemas.get(key(table));
    }

    public boolean hasSchemas() {
        return !schemas.isEmpty();
    }

    public boolean hasTable(String table) {
        return columns.containsKey(key(table));
    }

    public String tableDesc(String table) {
        return tableDesc.get(key(table));
    }

    public boolean hasColumn(String table, String column) {
        Map<String, String> m = columns.get(key(table));
        return m != null && column != null && m.containsKey(column.toUpperCase(Locale.ROOT));
    }

    public String columnDesc(String table, String column) {
        Map<String, String> m = columns.get(key(table));
        if (m == null || column == null) {
            return null;
        }
        return m.get(column.toUpperCase(Locale.ROOT));
    }

    /** 주어진 테이블 후보 중 이 컬럼을 가진 테이블 목록 */
    public List<String> tablesHaving(List<String> candidates, String column) {
        List<String> out = new ArrayList<String>();
        for (String t : candidates) {
            if (hasColumn(t, column)) {
                out.add(t);
            }
        }
        return out;
    }

    public List<String> getWarnings() {
        return warnings;
    }

    /**
     * 편집 UI/저장용으로 명세 전체를 [테이블, 컬럼, 설명] 행 목록으로 돌려준다.
     * 테이블 설명은 컬럼을 빈 문자열로 둔 행으로 나온다. (로딩 순서를 유지)
     */
    public List<String[]> toRows() {
        List<String[]> rows = new ArrayList<String[]>();
        for (Map.Entry<String, Map<String, String>> te : columns.entrySet()) {
            String table = te.getKey();
            String full = schemas.containsKey(table) ? schemas.get(table) + "." + table : table; // 스키마도 함께 넘긴다
            if (tableDesc.containsKey(table) || (schemas.containsKey(table) && te.getValue().isEmpty())) {
                rows.add(new String[]{full, "", tableDesc.containsKey(table) ? tableDesc.get(table) : ""});
            }
            for (Map.Entry<String, String> ce : te.getValue().entrySet()) {
                rows.add(new String[]{full, ce.getKey(), ce.getValue()});
            }
        }
        // columns 에 없이 tableDesc 에만 있는 경우(이론상 드묾)도 포함
        for (Map.Entry<String, String> de : tableDesc.entrySet()) {
            if (!columns.containsKey(de.getKey())) {
                rows.add(new String[]{de.getKey(), "", de.getValue()});
            }
        }
        return rows;
    }
}
