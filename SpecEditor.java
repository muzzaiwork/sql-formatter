import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Toolkit;
import java.awt.Window;
import java.awt.datatransfer.DataFlavor;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.awt.event.KeyEvent;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.event.ListSelectionEvent;
import javax.swing.event.ListSelectionListener;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableModel;
import javax.swing.text.JTextComponent;

/**
 * 테이블 명세 편집기 (GUI 용)
 *
 * 구조: 왼쪽에 테이블을 먼저 등록하고, 오른쪽에서 선택한 테이블의 컬럼 명세를 적는다.
 * 노가다를 줄이는 기능
 *   - 여러 줄 붙여넣기(Ctrl+V): 엑셀·명세서·텍스트에서 복사한 여러 줄을 한 번에 넣는다.
 *     탭/쉼표/공백 구분을 알아서 나누고, 어느 열이 컬럼명·설명인지 추측해 미리보기로 보여 준 뒤 적용한다.
 *     (테이블명 열이 함께 있으면 테이블도 자동 등록)
 *   - 쿼리에서 가져오기: 입력 창의 SQL 에서 테이블과 그 테이블에 쓰인 컬럼을 찾아 빈 설명으로 미리 등록한다.
 *   - 같은 컬럼을 다시 넣으면 새로 추가하지 않고 설명만 갱신한다(빈 설명으로 덮어쓰지 않음).
 * 저장 형식은 예전과 같은 TSV(테이블\t컬럼\t설명, 컬럼이 비면 테이블 설명)라 기존 저장 파일을 그대로 읽는다.
 *
 * 컴파일: javac -encoding UTF-8 SqlTokenizer.java SqlParser.java TableSpec.java ... SpecEditor.java
 */
public class SpecEditor {

    /** 테이블 하나: 이름(대문자), 설명, 컬럼 목록 [컬럼명, 설명] */
    static final class Tbl {
        String name;
        String schema = ""; // 스키마(OWNER). 비어 있으면 모름 → 정렬할 때 붙이지 않는다
        String desc = "";
        final List<String[]> cols = new ArrayList<String[]>();

        Tbl(String name) {
            this.name = name;
        }

        /** 저장·명세용 이름: 스키마가 있으면 SCHEMA.TABLE */
        String fullName() {
            return schema.isEmpty() ? name : schema + "." + name;
        }

        String[] findCol(String c) {
            for (String[] r : cols) {
                if (r[0].equalsIgnoreCase(c)) {
                    return r;
                }
            }
            return null;
        }
    }

    final List<Tbl> tables = new ArrayList<Tbl>();
    private Runnable onChange;
    private final Window owner;
    private final JTextComponent sqlSource;

    private JDialog dlg;
    private JTable tblTable;
    private JTable colTable;
    private TblModel tblModel;
    private ColModel colModel;
    private JLabel colTitle;
    private JLabel tblTitle;
    private JLabel summary;
    private JLabel findCount;
    private java.awt.CardLayout cards;
    private JPanel center;
    private JLabel status;
    private javax.swing.JTextField searchField;
    private javax.swing.table.TableRowSorter<TblModel> tblSorter;
    private javax.swing.table.TableRowSorter<ColModel> colSorter;
    /** 지금 검색어(대문자로 나눈 낱말들). 비어 있으면 모두 보인다 */
    private String[] terms = new String[0];

    // ---- 검색: 낱말을 모두 포함하면 일치 (대소문자 무시, 공백으로 나눈 낱말은 AND)

    static String[] searchTerms(String q) {
        String t = q == null ? "" : q.trim().toUpperCase(Locale.ROOT);
        return t.isEmpty() ? new String[0] : t.split("\\s+");
    }

    static boolean containsAll(String text, String[] terms) {
        for (String w : terms) {
            if (text.indexOf(w) < 0) {
                return false;
            }
        }
        return true;
    }

    /** 테이블 자체 글자(스키마.이름, 설명) */
    static String ownText(Tbl t) {
        return (t.fullName() + " " + t.desc).toUpperCase(Locale.ROOT);
    }

    static String colText(String[] c) {
        return (c[0] + " " + c[1]).toUpperCase(Locale.ROOT);
    }

    /** 테이블이 보이는지: 테이블 글자 + 어느 한 컬럼 글자에 낱말이 모두 있으면 */
    static boolean tableMatches(Tbl t, String[] terms) {
        if (terms.length == 0) {
            return true;
        }
        String own = ownText(t);
        if (containsAll(own, terms)) {
            return true;
        }
        for (String[] c : t.cols) {
            if (containsAll(own + " " + colText(c), terms)) {
                return true;
            }
        }
        return false;
    }

    /** 컬럼이 보이는지: 테이블 글자만으로 일치하면 모든 컬럼, 아니면 낱말이 걸린 컬럼만 */
    static boolean colMatches(Tbl t, String[] c, String[] terms) {
        if (terms.length == 0) {
            return true;
        }
        String own = ownText(t);
        return containsAll(own, terms) || containsAll(own + " " + colText(c), terms);
    }

    /** 검색 결과 수: [테이블 수, 일치 컬럼 수] (테이블 이름·설명으로 일치한 테이블의 컬럼은 세지 않는다) */
    static int[] searchCounts(List<Tbl> tables, String[] terms) {
        int nt = 0, nc = 0;
        for (Tbl t : tables) {
            if (!tableMatches(t, terms)) {
                continue;
            }
            nt++;
            if (containsAll(ownText(t), terms)) {
                continue;
            }
            for (String[] c : t.cols) {
                if (colMatches(t, c, terms)) {
                    nc++;
                }
            }
        }
        return new int[]{nt, nc};
    }

    private void applySearch() {
        if (searchField == null) {
            return;
        }
        stopEdits();
        Tbl keep = selectedTable();
        terms = searchTerms(searchField.getText());
        tblModel.fireTableDataChanged();
        int vr = keep == null ? -1 : tblTable.convertRowIndexToView(tables.indexOf(keep));
        if (vr < 0 && tblTable.getRowCount() > 0) {
            vr = 0;
        }
        if (vr >= 0) {
            tblTable.getSelectionModel().setSelectionInterval(vr, vr);
            tblTable.scrollRectToVisible(tblTable.getCellRect(vr, 0, true));
        }
        colModel.fireTableDataChanged();
        refreshColTitle();
        if (terms.length == 0) {
            findCount.setText(" ");
        } else {
            int[] n = searchCounts(tables, terms);
            findCount.setText(n[0] == 0 && n[1] == 0 ? "\uc77c\uce58 \uc5c6\uc74c" : "\ud14c\uc774\ube14 " + n[0] + " \u00b7 \uceec\ub7fc " + n[1] + " \uc77c\uce58");
        }
        refreshSummary();
    }

    /** 검색 중이면 지운다 (새로 추가한 줄이 걸러져 안 보이는 일을 막는다) */
    private void clearSearch() {
        if (searchField != null && !searchField.getText().isEmpty()) {
            searchField.setText("");
            terms = new String[0];
            tblModel.fireTableDataChanged();
            colModel.fireTableDataChanged();
        }
    }

    public SpecEditor(Window owner, JTextComponent sqlSource) {
        this.owner = owner;
        this.sqlSource = sqlSource;
    }

    public void setOnChange(Runnable r) {
        this.onChange = r;
    }

    private void changed() {
        refreshSummary();
        if (onChange != null) {
            onChange.run();
        }
    }

    // =====================================================================
    // 데이터
    // =====================================================================

    /** 이름(대문자) → 테이블 색인. 목록이 바뀌면 다시 만든다(수만 건 붙여넣기 대비) */
    private final Map<String, Tbl> index = new HashMap<String, Tbl>();
    private int indexedSize = -1;

    Tbl findTable(String name) {
        String key = name.toUpperCase(Locale.ROOT);
        if (!key.startsWith("\"") && key.lastIndexOf('.') > 0) {
            key = key.substring(key.lastIndexOf('.') + 1); // SCHEMA.TABLE 로 찾아도 테이블로 찾는다
            name = name.substring(name.lastIndexOf('.') + 1);
        }
        Tbl t = index.get(key);
        if (t != null && indexedSize == tables.size() && t.name.equalsIgnoreCase(name)) {
            return t;
        }
        index.clear();
        for (Tbl x : tables) {
            index.put(x.name.toUpperCase(Locale.ROOT), x);
        }
        indexedSize = tables.size();
        return index.get(key);
    }

    Tbl getOrAddTable(String name) {
        // SCHEMA.TABLE 로 들어오면 스키마를 따로 기억하고 테이블은 이름으로만 찾는다
        String raw = name == null ? "" : name.trim();
        String sch = "";
        int dot = raw.startsWith("\"") ? -1 : raw.lastIndexOf('.');
        if (dot > 0) {
            sch = normName(raw.substring(0, dot));
            raw = raw.substring(dot + 1);
        }
        Tbl t = getOrAddBare(raw);
        if (!sch.isEmpty()) {
            t.schema = sch;
        }
        return t;
    }

    private Tbl getOrAddBare(String name) {
        String n = normName(name);
        Tbl t = findTable(n);
        if (t == null) {
            t = new Tbl(n);
            tables.add(t);
            index.put(n.toUpperCase(Locale.ROOT), t);
            indexedSize = tables.size();
        }
        return t;
    }

    /** 컬럼 추가 또는 설명 갱신. 반환: 1=추가, 2=갱신, 0=변화 없음 */
    static int upsertCol(Tbl t, String col, String desc) {
        String c = normName(col);
        String d = desc == null ? "" : desc.trim();
        if (c.isEmpty()) {
            return 0;
        }
        String[] r = t.findCol(c);
        if (r == null) {
            t.cols.add(new String[]{c, d});
            return 1;
        }
        if (!d.isEmpty() && !d.equals(r[1])) {
            r[1] = d;
            return 2;
        }
        return 0;
    }

    static String normName(String s) {
        String t = s == null ? "" : s.trim();
        if (t.length() >= 2 && t.startsWith("\"") && t.endsWith("\"")) {
            return t.substring(1, t.length() - 1);
        }
        return t.toUpperCase(Locale.ROOT);
    }

    public int tableCount() {
        return tables.size();
    }

    public int columnCount() {
        int n = 0;
        for (Tbl t : tables) {
            n += t.cols.size();
        }
        return n;
    }

    /** 설명이 적힌 항목으로 TableSpec 을 만든다. 하나도 없으면 null(명세 미사용). */
    public TableSpec buildSpec() {
        StringBuilder tsv = new StringBuilder();
        for (Tbl t : tables) {
            String n = t.fullName();
            if (!t.desc.isEmpty() || !t.schema.isEmpty()) {
                tsv.append(n).append("\t\t").append(clean(t.desc)).append('\n'); // 설명이 없어도 스키마는 넘긴다
            }
            for (String[] c : t.cols) {
                if (!c[1].isEmpty()) {
                    tsv.append(n).append('\t').append(c[0]).append('\t').append(clean(c[1])).append('\n');
                }
            }
        }
        return tsv.length() == 0 ? null : TableSpec.fromString(tsv.toString());
    }

    private static String clean(String s) {
        return s.replace('\t', ' ').replace('\r', ' ').replace('\n', ' ');
    }

    /** [테이블, 컬럼, 설명] 행 하나를 반영 (컬럼이 비면 테이블 설명) */
    void addRow(String table, String col, String desc) {
        if (table == null || table.trim().isEmpty()) {
            return;
        }
        Tbl t = getOrAddTable(table);
        col = col == null ? null : nullToEmpty(col);
        if (col == null || col.trim().isEmpty()) {
            if (desc != null && !desc.trim().isEmpty()) {
                t.desc = desc.trim();
            }
        } else {
            upsertCol(t, col, desc);
        }
    }

    // ---- 저장/복원 (프로그램 종료 후에도 유지) ----

    static final String STORE_NAME = ".sqlmate-spec.tsv";
    /** 이름을 SqlMate 로 바꾸기 전의 저장 파일. 새 파일이 아직 없을 때만 읽는다(지우거나 고치지 않음). */
    static final String LEGACY_STORE_NAME = ".sqlformatter-spec.tsv";

    /**
     * 명세 저장 파일: 프로젝트(프로그램) 폴더의 .sqlmate-spec.tsv 하나에 쓴다.
     * (사용자 폴더 등 프로젝트 밖의 명세 파일은 읽지 않는다)
     */
    public static File storeFile() {
        return new File(projectDir(), STORE_NAME);
    }

    /** 시작할 때 읽을 명세 파일: 새 이름이 있으면 그것, 없고 예전 이름(.sqlformatter-spec.tsv)만 있으면 예전 것. */
    public static File loadFile() {
        return loadFile(projectDir());
    }

    static File loadFile(File dir) {
        File cur = new File(dir, STORE_NAME);
        if (!cur.isFile()) {
            File old = new File(dir, LEGACY_STORE_NAME);
            if (old.isFile()) {
                return old;
            }
        }
        return cur;
    }

    /**
     * 프로젝트 폴더: 클래스가 classes·bin 폴더에 있으면 그 위 폴더, JAR 이면 JAR 가 있는 폴더.
     * 알 수 없으면 실행 폴더(user.dir).
     */
    static File projectDir() {
        try {
            java.security.CodeSource cs = SpecEditor.class.getProtectionDomain().getCodeSource();
            if (cs != null && cs.getLocation() != null) {
                File loc = new File(cs.getLocation().toURI());
                File dir = loc.isFile() ? loc.getParentFile() : loc;
                if (dir != null && loc.isDirectory()) {
                    String n = dir.getName().toLowerCase(Locale.ROOT);
                    if ((n.equals("classes") || n.equals("bin")) && dir.getParentFile() != null) {
                        dir = dir.getParentFile();
                    }
                }
                if (dir != null && dir.isDirectory()) {
                    return dir;
                }
            }
        } catch (Exception ignore) {
            // 아래 실행 폴더로
        }
        return new File(System.getProperty("user.dir", "."));
    }

    public void load(File f) throws Exception {
        if (!f.isFile()) {
            return;
        }
        BufferedReader br = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"));
        try {
            String line;
            boolean first = true;
            while ((line = br.readLine()) != null) {
                if (first && line.length() > 0 && line.charAt(0) == 0xFEFF) {
                    line = line.substring(1);
                }
                first = false;
                if (line.trim().isEmpty()) {
                    continue;
                }
                String[] p = line.split("\t", -1);
                String t = p.length > 0 ? p[0] : "";
                String c = p.length > 1 ? p[1] : "";
                String d = p.length > 2 ? p[2] : "";
                if (t.trim().isEmpty()) {
                    continue;
                }
                Tbl tb = getOrAddTable(t);
                if (c.trim().isEmpty()) {
                    if (!d.trim().isEmpty()) {
                        tb.desc = d.trim();
                    }
                } else {
                    upsertCol(tb, c, d);
                }
            }
        } finally {
            br.close();
        }
        changed();
    }

    /** 설명이 비어 있어도 등록한 테이블·컬럼은 모두 저장한다 */
    public void save(File f) throws Exception {
        // 임시 파일에 다 쓴 뒤 바꿔치기한다 (쓰는 도중 강제 종료돼도 기존 파일이 반쯤 잘리지 않게)
        File dir = f.getAbsoluteFile().getParentFile();
        File tmp = new File(dir, f.getName() + ".tmp");
        writeTo(tmp);
        try {
            java.nio.file.Files.move(tmp.toPath(), f.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE);
        } catch (java.io.IOException atomicFail) {
            java.nio.file.Files.move(tmp.toPath(), f.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private void writeTo(File f) throws Exception {
        BufferedWriter bw = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(f), "UTF-8"));
        try {
            for (Tbl t : tables) {
                String n = t.fullName();
                bw.write(n + "\t\t" + clean(t.desc) + "\n");
                for (String[] c : t.cols) {
                    bw.write(n + "\t" + c[0] + "\t" + clean(c[1]) + "\n");
                }
            }
        } finally {
            bw.close();
        }
    }

    // =====================================================================
    // 여러 줄 붙여넣기: 나누기 + 열 추측 (GUI 없이도 쓸 수 있게 static)
    // =====================================================================

    /** 붙여넣은 텍스트를 줄·칸으로 나눈다. 탭 > 쉼표 > 2칸 이상 공백 > 공백 순으로 구분자를 고른다. */
    static List<String[]> splitCells(String text) {
        List<String> lines = new ArrayList<String>();
        for (String l : text.replace("\r\n", "\n").replace('\r', '\n').split("\n")) {
            if (!l.trim().isEmpty()) {
                lines.add(l);
            }
        }
        List<String[]> out = new ArrayList<String[]>();
        boolean tab = false;
        int comma = 0;
        int wide = 0;
        for (String l : lines) {
            if (l.indexOf('\t') >= 0) {
                tab = true;
            }
            if (l.indexOf(',') >= 0) {
                comma++;
            }
            if (l.trim().matches(".*\\S\\s{2,}\\S.*")) {
                wide++;
            }
        }
        for (String l : lines) {
            String[] cells;
            if (tab) {
                cells = l.split("\t", -1);
            } else if (comma * 2 > lines.size()) {
                cells = splitCsv(l);
            } else if (wide * 2 > lines.size()) {
                cells = l.trim().split("\\s{2,}");
            } else {
                // 한 칸 공백: 앞쪽 식별자(최대 3개)는 따로, 나머지는 설명 한 덩어리
                String[] ws = l.trim().split("\\s+");
                List<String> c = new ArrayList<String>();
                int i = 0;
                while (i < ws.length && i < 3 && isIdent(ws[i]) && i < ws.length - 1) {
                    c.add(ws[i]);
                    i++;
                }
                StringBuilder rest = new StringBuilder();
                for (; i < ws.length; i++) {
                    if (rest.length() > 0) {
                        rest.append(' ');
                    }
                    rest.append(ws[i]);
                }
                if (rest.length() > 0) {
                    c.add(rest.toString());
                }
                cells = c.toArray(new String[0]);
            }
            for (int i = 0; i < cells.length; i++) {
                cells[i] = cells[i].trim();
            }
            out.add(cells);
        }
        return out;
    }

    private static String[] splitCsv(String line) {
        List<String> r = new ArrayList<String>();
        StringBuilder sb = new StringBuilder();
        boolean q = false;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (q) {
                if (ch == '"' && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                    sb.append('"');
                    i++;
                } else if (ch == '"') {
                    q = false;
                } else {
                    sb.append(ch);
                }
            } else if (ch == '"') {
                q = true;
            } else if (ch == ',') {
                r.add(sb.toString());
                sb.setLength(0);
            } else {
                sb.append(ch);
            }
        }
        r.add(sb.toString());
        return r.toArray(new String[0]);
    }

    /** 영문 식별자(또는 스키마.이름) 모양인지 */
    static boolean isIdent(String s) {
        return s != null && s.matches("\"[^\"]+\"|[A-Za-z_][A-Za-z0-9_$#]*(\\.[A-Za-z_][A-Za-z0-9_$#]*)?");
    }

    static boolean hasHangul(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if ((c >= 0xAC00 && c <= 0xD7A3) || (c >= 0x3131 && c <= 0x318E)) {
                return true;
            }
        }
        return false;
    }

    private static final Set<String> HEADER_WORDS = new HashSet<String>(Arrays.asList(
            "TABLE", "TABLE_NAME", "TABLE_ID", "TAB_NAME", "COLUMN", "COLUMN_NAME", "COLUMN_ID", "COL", "COL_NAME",
            "COL_ID", "NAME", "ID", "COMMENTS", "COMMENT", "DESCRIPTION", "DESC", "NO", "SEQ", "TYPE", "DATA_TYPE",
            "OWNER", "TABLE_TYPE", "DATA_LENGTH", "DATA_PRECISION", "DATA_SCALE", "NULLABLE", "COLUMN_ID", "DATA_DEFAULT",
            "TABLESPACE_NAME", "NUM_ROWS", "ORIGIN_CON_ID", "SCHEMA", "SCHEMA_NAME"));

    /** 추측 결과 */
    static final class Guess {
        int table = -1; // -1: 선택한 테이블에 넣기
        int col = 0;
        int desc = -1;  // -1: 설명 없음
        boolean header;
    }

    /**
     * 어느 열이 테이블명·컬럼명·설명인지 추측한다.
     * tableMode=true 면 테이블 목록 붙여넣기(col=테이블명 열).
     */
    static Guess guess(List<String[]> rows, boolean tableMode) {
        Guess g = new Guess();
        if (rows.isEmpty()) {
            return g;
        }
        int width = 0;
        for (String[] r : rows) {
            width = Math.max(width, r.length);
        }
        // 제목줄 판단: 첫 줄에 (제목 단어가 아닌) 영문 식별자가 하나도 없으면 제목줄로 본다
        String[] r0 = rows.get(0);
        boolean headerRow = rows.size() > 1;
        for (String v : r0) {
            if (isIdent(v) && !HEADER_WORDS.contains(v.toUpperCase(Locale.ROOT))) {
                headerRow = false;
            }
        }
        g.header = headerRow;
        List<String[]> body = headerRow ? rows.subList(1, rows.size()) : rows;
        int[] nonEmpty = new int[width];
        int[] ident = new int[width];
        int[] hangul = new int[width];
        List<Set<String>> distinct = new ArrayList<Set<String>>();
        for (int j = 0; j < width; j++) {
            distinct.add(new HashSet<String>());
        }
        for (String[] r : body) {
            for (int j = 0; j < r.length; j++) {
                String v = nullToEmpty(r[j]); // (null)/{null} 은 빈 칸으로 (테이블 설명 줄의 컬럼명 자리)
                if (v.isEmpty()) {
                    continue;
                }
                nonEmpty[j]++;
                if (isIdent(v)) {
                    ident[j]++;
                }
                if (hasHangul(v)) {
                    hangul[j]++;
                }
                distinct.get(j).add(v.toUpperCase(Locale.ROOT));
            }
        }
        // 같은 값이 이어지는 묶음 수(테이블명 열은 정렬돼 있어 값이 드물게 바뀐다)
        int[] changes = new int[width];
        for (int j = 0; j < width; j++) {
            String prev = null;
            for (String[] r : body) {
                String v = j < r.length ? r[j].toUpperCase(Locale.ROOT) : "";
                if (prev == null || !prev.equals(v)) {
                    changes[j]++;
                }
                prev = v;
            }
        }
        List<Integer> identCols = new ArrayList<Integer>();
        for (int j = 0; j < width; j++) {
            if (nonEmpty[j] > 0 && ident[j] * 10 >= nonEmpty[j] * 8) {
                identCols.add(j);
            }
        }
        if (identCols.isEmpty()) {
            g.col = 0;
        } else if (!tableMode && identCols.size() >= 2 && body.size() >= 2
                && changes[identCols.get(0)] < changes[identCols.get(1)]
                && changes[identCols.get(0)] < body.size()) {
            // 앞 열 값이 반복되면 테이블명, 그다음 열이 컬럼명
            g.table = identCols.get(0);
            g.col = identCols.get(1);
        } else {
            g.col = identCols.get(0);
        }
        // 설명: 한글이 절반 이상인 첫 열 → 없으면 한글이 가장 많은 열 → 없으면 식별자가 아닌 첫 열
        int best = -1;
        for (int j = 0; j < width; j++) {
            if (j == g.col || j == g.table) {
                continue;
            }
            if (nonEmpty[j] > 0 && hangul[j] * 2 >= nonEmpty[j]) {
                best = j;
                break;
            }
        }
        if (best < 0) {
            int max = 0;
            for (int j = 0; j < width; j++) {
                if (j != g.col && j != g.table && hangul[j] > max) {
                    max = hangul[j];
                    best = j;
                }
            }
        }
        if (best < 0) {
            for (int j = g.col + 1; j < width; j++) {
                if (j != g.table && nonEmpty[j] > 0 && !identCols.contains(j)) {
                    best = j;
                    break;
                }
            }
        }
        g.desc = best;
        // 제목줄이 DB 조회 결과처럼 TABLE_NAME / COLUMN_NAME / COMMENTS 이면 그대로 따른다
        if (g.header) {
            int ht = -1, hc = -1, hd = -1;
            for (int j = 0; j < r0.length; j++) {
                String h = r0[j].trim().toUpperCase(Locale.ROOT).replace(" ", "").replace("\"", "");
                // OWNER||'.'||TABLE_NAME 처럼 식 그대로 제목이 된 경우: 끝 이름으로 본다
                if (h.endsWith("TABLE_NAME")) {
                    h = "TABLE_NAME";
                } else if (h.endsWith("COLUMN_NAME")) {
                    h = "COLUMN_NAME";
                }
                if (ht < 0 && (h.equals("TABLE_NAME") || h.equals("TABLE") || h.equals("TAB_NAME") || h.equals("TABLE_ID")
                        || h.equals("\ud14c\uc774\ube14") || h.equals("\ud14c\uc774\ube14\uba85") || h.equals("\ud14c\uc774\ube14ID") || h.equals("\ud14c\uc774\ube14\uc601\ubb38\uba85"))) {
                    ht = j;
                } else if (hc < 0 && (h.equals("COLUMN_NAME") || h.equals("COLUMN") || h.equals("COL_NAME") || h.equals("COLUMN_ID")
                        || h.equals("\uceec\ub7fcID") || h.equals("\uceec\ub7fc\uc601\ubb38\uba85") || h.equals("\ubb3c\ub9ac\uba85"))) {
                    hc = j;
                } else if (hd < 0 && (h.equals("COMMENTS") || h.equals("COMMENT") || h.equals("DESCRIPTION") || h.equals("\uc124\uba85")
                        || h.equals("\uceec\ub7fc\ud55c\uae00\uba85") || h.equals("\ud55c\uae00\uba85") || h.equals("\ub17c\ub9ac\uba85") || h.equals("\ud14c\uc774\ube14\ud55c\uae00\uba85"))) {
                    hd = j;
                }
            }
            if (tableMode) {
                if (ht >= 0) {
                    g.col = ht;
                }
            } else {
                if (hc >= 0) {
                    g.col = hc;
                    if (ht >= 0) {
                        g.table = ht;
                    } else if (g.table == hc) {
                        g.table = -1;
                    }
                } else if (ht >= 0 && ht != g.col) {
                    g.table = ht;
                }
            }
            if (hd >= 0) {
                g.desc = hd;
            }
        }
        return g;
    }

    /** 명세서의 데이터 타입 열 값(컬럼ID·타입·설명 3칸을 테이블·컬럼·설명으로 오판하지 않게) */
    private static final Set<String> TYPE_WORDS = new HashSet<String>(Arrays.asList(
            "NUMBER", "VARCHAR2", "VARCHAR", "NVARCHAR2", "CHAR", "NCHAR", "DATE", "TIMESTAMP", "CLOB", "NCLOB", "BLOB",
            "LONG", "RAW", "INTEGER", "INT", "FLOAT", "DECIMAL", "NUMERIC", "SMALLINT", "BINARY_FLOAT", "BINARY_DOUBLE", "ROWID"));

    /** 모든 줄이 '이름 · 이름 · 설명(이름 아님)' 3칸 이상인지 (테이블·컬럼·설명). 둘째 칸이 빈 줄(테이블 설명 줄)도 허용 */
    static boolean nameNameDesc(List<String[]> rows) {
        boolean any = false;
        for (String[] r : rows) {
            if (r.length < 3 || !isIdent(r[0])) { // 첫 칸은 테이블 또는 스키마.테이블
                return false;
            }
            String c = nullToEmpty(r[1]);
            if (!c.isEmpty()) {
                if (!isIdent(c) || c.indexOf('.') > 0 || TYPE_WORDS.contains(c.toUpperCase(Locale.ROOT))) {
                    return false;
                }
                any = true;
            }
            String d = nullToEmpty(r[2]);
            if (d.isEmpty() || isIdent(d)) {
                return false;
            }
            for (int j = 3; j < r.length; j++) {
                if (isIdent(nullToEmpty(r[j]))) {
                    return false; // 이름 열이 셋 이상(OWNER·TABLE_NAME·TABLE_TYPE …)이면 판정 안 함
                }
            }
        }
        return any;
    }

    /** 모든 줄이 'TABLE.COLUMN 설명' 이고 점 앞 이름이 이미 등록된 테이블인지 (스키마.테이블 과 구분) */
    boolean dotColumns(List<String[]> rows) {
        if (rows.isEmpty()) {
            return false;
        }
        for (String[] r : rows) {
            String n = r.length > 0 ? r[0] : "";
            int dot = n.indexOf('.');
            if (n.startsWith("\"") || !isIdent(n) || dot <= 0 || findTable(n.substring(0, dot)) == null) {
                return false;
            }
        }
        return true;
    }

    /** 왼쪽(테이블) 붙여넣기 내용이 실은 컬럼 명세인지 */
    boolean columnPaste(List<String[]> rows) {
        return !rows.isEmpty() && (guess(rows, false).table >= 0 || nameNameDesc(rows) || dotColumns(rows));
    }

    /**
     * 붙여넣기 창의 열 추측: guess 에 더해, 제목줄이 없고 테이블명 열을 못 찾았어도
     * '이름·이름·설명' 줄이면 첫 열을 테이블명으로 본다 — 왼쪽에서 넘어왔거나(force) 첫 열 값이 모두 등록된 테이블일 때.
     */
    Guess pasteGuess(List<String[]> rows, boolean tableMode, boolean force) {
        Guess g = guess(rows, tableMode);
        if (tableMode || g.table >= 0 || g.header || !nameNameDesc(rows)) {
            return g;
        }
        boolean ok = force;
        if (!ok) {
            ok = true;
            for (String[] r : rows) {
                if (findTable(r[0]) == null) {
                    ok = false;
                    break;
                }
            }
        }
        if (ok) {
            g.table = 0;
            g.col = 1;
            g.desc = 2;
        }
        return g;
    }

    /** 붙여넣기 완료 문구: 설명 갱신을 테이블·컬럼으로 나눠 보인다 (apply 결과) */
    static String pasteDoneText(int[] c) {
        int tdesc = c.length > 3 ? c[3] : 0;
        return "붙여넣기 완료: 테이블 " + c[0] + "개 추가, 컬럼 " + c[1] + "개 추가, "
                + "설명 갱신 " + c[2] + "개(테이블 " + tdesc + " · 컬럼 " + (c[2] - tdesc) + ").";
    }

    /** DB 도구가 NULL 을 글자로 복사한 경우: (null), {null}, NULL → 빈 값 */
    static String nullToEmpty(String v) {
        String t = v == null ? "" : v.trim();
        String u = t.toUpperCase(Locale.ROOT);
        return u.equals("NULL") || u.equals("(NULL)") || u.equals("{NULL}") || u.equals("<NULL>") || u.equals("[NULL]") ? "" : t;
    }

    /** 붙여넣기 반영 결과: [추가된 테이블, 추가된 컬럼, 갱신된 항목, 그중 테이블 설명 갱신] */
    int[] apply(List<String[]> rows, Guess g, boolean tableMode, Tbl target) {
        int[] cnt = new int[4];
        for (int i = g.header ? 1 : 0; i < rows.size(); i++) {
            String[] r = rows.get(i);
            String name = g.col >= 0 && g.col < r.length ? nullToEmpty(r[g.col]) : "";
            String desc = g.desc >= 0 && g.desc < r.length ? nullToEmpty(r[g.desc]) : "";
            if (name.isEmpty()) {
                // 컬럼명이 빈 줄(테이블 설명 줄: ALL_TAB_COMMENTS 를 UNION ALL 로 함께 조회한 결과)은 테이블 설명으로 넣는다
                String tn0 = !tableMode && g.table >= 0 && g.table < r.length ? nullToEmpty(r[g.table]) : "";
                if (!tn0.isEmpty() && !desc.isEmpty()) {
                    boolean had = findTable(tn0) != null;
                    Tbl t = getOrAddTable(tn0);
                    if (!had) {
                        cnt[0]++;
                    } else if (!desc.equals(t.desc)) {
                        cnt[2]++;
                        cnt[3]++;
                    }
                    t.desc = desc;
                }
                continue;
            }
            if (tableMode) {
                boolean had = findTable(name) != null;
                Tbl t = getOrAddTable(name);
                if (!had) {
                    cnt[0]++;
                }
                if (!desc.isEmpty() && !desc.equals(t.desc)) {
                    if (had) {
                        cnt[2]++;
                        cnt[3]++;
                    }
                    t.desc = desc;
                }
                continue;
            }
            String tn = g.table >= 0 && g.table < r.length ? nullToEmpty(r[g.table]) : "";
            if (tn.isEmpty() && name.indexOf('.') > 0 && !name.startsWith("\"")) {
                // TABLE.COLUMN 형식
                tn = name.substring(0, name.lastIndexOf('.'));
                name = name.substring(name.lastIndexOf('.') + 1);
            }
            Tbl t;
            if (!tn.isEmpty()) {
                boolean had = findTable(tn) != null;
                t = getOrAddTable(tn);
                if (!had) {
                    cnt[0]++;
                }
            } else {
                t = target;
            }
            if (t == null) {
                continue;
            }
            int k = upsertCol(t, name, desc);
            if (k == 1) {
                cnt[1]++;
            } else if (k == 2) {
                cnt[2]++;
            }
        }
        return cnt;
    }

    // =====================================================================
    // 쿼리에서 테이블·컬럼 가져오기
    // =====================================================================

    /** SQL 에서 실제 테이블(WITH 이름·DUAL 제외)과 그 테이블에 쓰인 컬럼을 찾는다. 테이블명 → 컬럼들 */
    static Map<String, Set<String>> harvest(String sql) {
        Map<String, Set<String>> out = new LinkedHashMap<String, Set<String>>();
        String text = sql;
        if (IbatisFormatter.isIbatis(sql)) {
            try {
                IbatisFormatter.Result r = new IbatisFormatter(new SqlFormatter()).format(sql);
                text = r.root == null ? "" : IbatisFormatter.expandAll(r.root);
            } catch (RuntimeException e) {
                return out;
            }
        }
        SqlParser p = new SqlParser(SqlTokenizer.tokenize(text));
        List<SqlParser.Statement> sts;
        try {
            sts = p.parseStatements();
        } catch (RuntimeException e) {
            return out;
        }
        for (SqlParser.Statement st : sts) {
            Set<String> ctes = new HashSet<String>();
            Scope top = null;
            if (st.target != null && !st.target.parts.isEmpty()) {
                // INSERT/UPDATE/DELETE 대상 테이블
                String[] ta = targetName(st.target);
                if (ta != null) {
                    table(out, ta[0]);
                    top = new Scope(null);
                    top.alias.put(ta[1] != null ? ta[1] : lastPart(ta[0]), ta[0]);
                    top.only = ta[0];
                    if (st.insertColumns != null) {
                        for (SqlParser.Expr e : st.insertColumns.args) {
                            List<SqlParser.ColumnRef> refs = new ArrayList<SqlParser.ColumnRef>();
                            SqlParser.findColumnRefs(e, refs);
                            for (SqlParser.ColumnRef rf : refs) {
                                col(out, ta[0], rf.column);
                            }
                        }
                    }
                }
            }
            if (st.block != null && top != null) {
                walkBlockExprs(st.block, top, ctes, out, null);
            }
            if (st.query != null) {
                walkQuery(st.query, st.kind == SqlParser.StmtKind.INSERT ? null : top, ctes, out);
            }
        }
        return out;
    }

    private static final class Scope {
        final Scope parent;
        final Map<String, String> alias = new HashMap<String, String>(); // 별칭/이름 → 테이블
        String only; // FROM 이 테이블 하나뿐이면 그 테이블 (별칭 없는 컬럼용)

        Scope(Scope parent) {
            this.parent = parent;
        }

        String resolve(String q) {
            for (Scope s = this; s != null; s = s.parent) {
                String t = s.alias.get(q);
                if (t != null) {
                    return t;
                }
            }
            return null;
        }
    }

    private static void walkQuery(SqlParser.QueryNode q, Scope parent, Set<String> ctes0, Map<String, Set<String>> out) {
        Set<String> ctes = new HashSet<String>(ctes0);
        if (q.with != null) {
            for (SqlParser.Cte c : q.with.ctes) {
                ctes.add(SqlParser.identName(c.name));
            }
            for (SqlParser.Cte c : q.with.ctes) {
                if (c.body != null && c.body.query != null) {
                    walkQuery(c.body.query, parent, ctes, out);
                }
            }
        }
        for (Object b : q.branches) {
            if (b instanceof SqlParser.SelectBlock) {
                walkBlock((SqlParser.SelectBlock) b, parent, ctes, out);
            } else if (((SqlParser.GroupNode) b).query != null) {
                walkQuery(((SqlParser.GroupNode) b).query, parent, ctes, out);
            }
        }
    }

    private static void walkBlock(SqlParser.SelectBlock b, Scope parent, Set<String> ctes, Map<String, Set<String>> out) {
        Scope s = new Scope(parent);
        SqlParser.Clause f = b.get(SqlParser.ClauseKind.FROM);
        int sources = 0;
        String lastTable = null;
        if (f != null) {
            for (SqlParser.FromItem fi : f.from) {
                sources++;
                if (fi.kind == SqlParser.FromKind.TABLE && fi.tableName != null) {
                    String tn = fi.tableName;
                    if (ctes.contains(lastPart(tn)) || "DUAL".equals(lastPart(tn))) {
                        continue;
                    }
                    table(out, tn);
                    lastTable = tn;
                    String ref = fi.refName();
                    if (ref != null) {
                        s.alias.put(ref, tn);
                    }
                    s.alias.put(tn, tn);
                } else if (fi.subquery != null) {
                    walkQuery(fi.subquery, parent, ctes, out);
                }
            }
        }
        if (sources == 1 && lastTable != null) {
            s.only = lastTable;
        }
        Set<String> outNames = new HashSet<String>();
        for (SqlParser.Item it : b.items) {
            String n = it.outputName();
            if (n != null && it.alias != null) {
                outNames.add(n);
            }
        }
        walkBlockExprs(b, s, ctes, out, outNames);
    }

    private static void walkBlockExprs(SqlParser.SelectBlock b, Scope s, Set<String> ctes, Map<String, Set<String>> out,
            Set<String> outNames) {
        for (SqlParser.Item it : b.items) {
            refs(it.expr, s, ctes, out, null);
        }
        for (SqlParser.Clause c : b.clauses) {
            Set<String> skip = c.kind == SqlParser.ClauseKind.ORDER_BY ? outNames : null;
            for (SqlParser.Item it : c.items) {
                refs(it.expr, s, ctes, out, skip);
            }
            refs(c.cond, s, ctes, out, null);
            for (SqlParser.FromItem fi : c.from) {
                refs(fi.on, s, ctes, out, null);
            }
        }
    }

    private static void refs(SqlParser.Expr e, Scope s, Set<String> ctes, Map<String, Set<String>> out, Set<String> skip) {
        if (e == null) {
            return;
        }
        List<SqlParser.ColumnRef> rs = new ArrayList<SqlParser.ColumnRef>();
        SqlParser.findColumnRefs(e, rs);
        for (SqlParser.ColumnRef r : rs) {
            if (SqlParser.PSEUDO.contains(r.column)) {
                continue;
            }
            String t = null;
            if (r.qualifier != null) {
                t = s.resolve(r.qualifier);
            } else if (s.only != null && (skip == null || !skip.contains(r.column))) {
                t = s.only;
            }
            if (t != null) {
                col(out, t, r.column);
            }
        }
        List<SqlParser.QueryNode> subs = new ArrayList<SqlParser.QueryNode>();
        SqlParser.findSubqueries(e, subs);
        for (SqlParser.QueryNode q : subs) {
            walkQuery(q, s, ctes, out);
        }
    }

    /** 대상 식에서 [테이블명, 별칭] (별칭 없으면 null) */
    private static String[] targetName(SqlParser.Expr e) {
        StringBuilder name = new StringBuilder();
        String alias = null;
        boolean expectName = true;
        for (SqlParser.Node n : e.parts) {
            if (!(n instanceof SqlParser.TokNode)) {
                return name.length() == 0 ? null : new String[]{name.toString(), alias};
            }
            SqlTokenizer.Token t = ((SqlParser.TokNode) n).tok;
            if (t.type == SqlTokenizer.Type.DOT) {
                name.append('.');
                expectName = true;
            } else if (expectName && (t.type == SqlTokenizer.Type.WORD || t.type == SqlTokenizer.Type.QUOTED_IDENT)) {
                name.append(SqlParser.identName(t));
                expectName = false;
            } else if (t.type == SqlTokenizer.Type.WORD || t.type == SqlTokenizer.Type.QUOTED_IDENT) {
                alias = SqlParser.identName(t);
            }
        }
        return name.length() == 0 ? null : new String[]{name.toString(), alias};
    }

    private static String lastPart(String n) {
        int i = n.lastIndexOf('.');
        return i >= 0 ? n.substring(i + 1) : n;
    }

    private static void table(Map<String, Set<String>> out, String t) {
        if (!out.containsKey(t)) {
            out.put(t, new LinkedHashSet<String>());
        }
    }

    private static void col(Map<String, Set<String>> out, String t, String c) {
        table(out, t);
        out.get(t).add(c);
    }

    // =====================================================================
    // 화면
    // =====================================================================

    private Tbl selectedTable() {
        if (tblTable == null) {
            return null;
        }
        int r = tblTable.getSelectedRow();
        if (r < 0 || r >= tblTable.getRowCount()) {
            return null;
        }
        r = tblTable.convertRowIndexToModel(r);
        return r >= 0 && r < tables.size() ? tables.get(r) : null;
    }

    private final class TblModel extends AbstractTableModel {
        private final String[] names = {"\ud14c\uc774\ube14", "\uc2a4\ud0a4\ub9c8", "\ud14c\uc774\ube14 \uc124\uba85", "\uceec\ub7fc \uc218"};

        public int getRowCount() {
            return tables.size();
        }

        public int getColumnCount() {
            return 4;
        }

        public String getColumnName(int c) {
            return names[c];
        }

        public Object getValueAt(int r, int c) {
            Tbl t = tables.get(r);
            return c == 0 ? t.name : c == 1 ? t.schema : c == 2 ? t.desc : String.valueOf(t.cols.size());
        }

        public boolean isCellEditable(int r, int c) {
            return c < 3;
        }

        public void setValueAt(Object v, int r, int c) {
            String s = v == null ? "" : v.toString().trim();
            Tbl t = tables.get(r);
            if (c == 0) {
                String n = normName(s);
                if (n.isEmpty()) {
                    return;
                }
                Tbl other = findTable(n);
                if (other != null && other != t) {
                    status.setText("\uc774\ubbf8 \ub4f1\ub85d\ub41c \ud14c\uc774\ube14\uc785\ub2c8\ub2e4: " + n);
                    return;
                }
                t.name = n;
                indexedSize = -1;
            } else if (c == 1) {
                t.schema = s.isEmpty() ? "" : normName(s);
            } else {
                t.desc = s;
            }
            fireTableRowsUpdated(r, r);
            refreshColTitle();
            changed();
        }
    }

    private final class ColModel extends AbstractTableModel {
        private final String[] names = {"\uceec\ub7fc", "\uc124\uba85"};

        public int getRowCount() {
            Tbl t = selectedTable();
            return t == null ? 0 : t.cols.size();
        }

        public int getColumnCount() {
            return 2;
        }

        public String getColumnName(int c) {
            return names[c];
        }

        public Object getValueAt(int r, int c) {
            return selectedTable().cols.get(r)[c];
        }

        public boolean isCellEditable(int r, int c) {
            return true;
        }

        public void setValueAt(Object v, int r, int c) {
            Tbl t = selectedTable();
            if (t == null) {
                return;
            }
            String s = v == null ? "" : v.toString().trim();
            String[] row = t.cols.get(r);
            if (c == 0) {
                String n = normName(s);
                if (n.isEmpty()) {
                    return;
                }
                String[] other = t.findCol(n);
                if (other != null && other != row) {
                    status.setText("\uc774\ubbf8 \uc788\ub294 \uceec\ub7fc\uc785\ub2c8\ub2e4: " + n);
                    return;
                }
                row[0] = n;
            } else {
                row[1] = s;
            }
            fireTableRowsUpdated(r, r);
            changed();
        }
    }

    private void stopEdits() {
        if (tblTable != null && tblTable.isEditing()) {
            tblTable.getCellEditor().stopCellEditing();
        }
        if (colTable != null && colTable.isEditing()) {
            colTable.getCellEditor().stopCellEditing();
        }
    }

    private void refreshAll(Tbl keepSelected) {
        tblModel.fireTableDataChanged();
        if (keepSelected != null) {
            int i = tables.indexOf(keepSelected);
            if (i >= 0 && tblTable.convertRowIndexToView(i) < 0) {
                clearSearch();
            }
            i = i < 0 ? -1 : tblTable.convertRowIndexToView(i);
            if (i >= 0) {
                tblTable.getSelectionModel().setSelectionInterval(i, i);
            }
        }
        colModel.fireTableDataChanged();
        refreshColTitle();
        changed();
    }

    private void refreshColTitle() {
        Tbl t = selectedTable();
        if (colTitle != null) {
            colTitle.setText("\u2461 " + (t == null ? "\u2190 \uc67c\ucabd\uc5d0\uc11c \ud14c\uc774\ube14\uc744 \uc120\ud0dd\ud558\uc138\uc694"
                    : t.name + (t.desc.isEmpty() ? "" : " (" + t.desc + ")") + " \uc758 \uceec\ub7fc " + t.cols.size() + "\uac1c"
                    + (terms.length > 0 && colTable != null && colTable.getRowCount() < t.cols.size()
                            ? " \uc911 \uac80\uc0c9 \uc77c\uce58 " + colTable.getRowCount() + "\uac1c" : "")));
        }
    }

    public void show(JComponent anchor) {
        if (dlg == null) {
            build();
            SqlMateGui.Look.style(dlg.getRootPane());
            // 검색칸은 왼쪽에 돋보기 자리를 남긴다 (style 이 테두리를 덮어쓰므로 다시)
            searchField.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(SqlMateGui.Look.LINE),
                    BorderFactory.createEmptyBorder(4, 24, 4, 6)));
            dlg.setLocationRelativeTo(anchor);
        }
        tblModel.fireTableDataChanged();
        if (tblTable.getSelectedRow() < 0 && !tables.isEmpty()) {
            tblTable.getSelectionModel().setSelectionInterval(0, 0);
        }
        refreshColTitle();
        refreshSummary();
        dlg.setVisible(true);
        dlg.toFront();
    }

    private void build() {
        dlg = new JDialog(owner, "\uceec\ub7fc \uc124\uba85 \ub4f1\ub85d", java.awt.Dialog.ModalityType.MODELESS);
        dlg.setLayout(new BorderLayout(0, 0));
        dlg.getContentPane().setBackground(SqlMateGui.Look.tone(java.awt.Color.WHITE));

        // ---- 위: 가져오기 도구 막대 + 검색
        JPanel bar = new JPanel(new BorderLayout(8, 0));
        bar.setBackground(SqlMateGui.Look.tone(java.awt.Color.WHITE));
        bar.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(0, 0, 1, 0, SqlMateGui.Look.LINE),
                BorderFactory.createEmptyBorder(6, 8, 6, 8)));
        JPanel tools = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        tools.setOpaque(false);
        JButton dbBtn = new SqlMateGui.Look.FlatButton("DB \uc5d0\uc11c \uac00\uc838\uc624\uae30\u2026", null, false);
        dbBtn.setToolTipText("\uc870\ud68c \ucffc\ub9ac\ub97c \ubcf5\uc0ac\ud574 DB \uc5d0\uc11c \uc2e4\ud589\ud558\uace0, \uacb0\uacfc\ub97c \ubd99\uc5ec\ub123\uc5b4 \ud14c\uc774\ube14\u00b7\uceec\ub7fc \uc124\uba85\uc744 \ud55c \ubc88\uc5d0 \ub4f1\ub85d\ud569\ub2c8\ub2e4.");
        dbBtn.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                openPaste(false, "");
            }
        });
        tools.add(dbBtn);
        bar.add(tools, BorderLayout.WEST);
        JPanel find = new JPanel(new BorderLayout(6, 0));
        find.setOpaque(false);
        searchField = new HintField("\ud14c\uc774\ube14\u00b7\uceec\ub7fc\u00b7\uc124\uba85 \ucc3e\uae30 (Ctrl+F)");
        searchField.setToolTipText("\ud14c\uc774\ube14\uba85\u00b7\uc2a4\ud0a4\ub9c8\u00b7\ud14c\uc774\ube14 \uc124\uba85\u00b7\uceec\ub7fc\uba85\u00b7\uceec\ub7fc \uc124\uba85\uc5d0\uc11c \ucc3e\uc2b5\ub2c8\ub2e4. \ub0b1\ub9d0\uc744 \ub744\uc5b4 \uc4f0\uba74 \ubaa8\ub450 \ud3ec\ud568\ud55c \uac83\ub9cc (\uc608: ORDER \uc8fc\ubb38\ubc88\ud638). Esc \ub85c \uc9c0\uc6c1\ub2c8\ub2e4.");
        searchField.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(SqlMateGui.Look.LINE),
                BorderFactory.createEmptyBorder(4, 24, 4, 6)));
        searchField.setPreferredSize(new Dimension(240, 30));
        find.add(searchField, BorderLayout.CENTER);
        findCount = new JLabel(" ");
        findCount.setForeground(SqlMateGui.Look.MUTED);
        find.add(findCount, BorderLayout.EAST);
        bar.add(find, BorderLayout.EAST);
        dlg.add(bar, BorderLayout.NORTH);
        final javax.swing.Timer searchTimer = new javax.swing.Timer(200, new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                applySearch();
            }
        });
        searchTimer.setRepeats(false);
        searchField.getDocument().addDocumentListener(new DocumentListener() {
            public void insertUpdate(DocumentEvent e) {
                searchTimer.restart();
            }

            public void removeUpdate(DocumentEvent e) {
                searchTimer.restart();
            }

            public void changedUpdate(DocumentEvent e) {
                searchTimer.restart();
            }
        });
        searchField.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "specClearFind");
        searchField.getActionMap().put("specClearFind", new AbstractAction() {
            public void actionPerformed(ActionEvent e) {
                searchField.setText("");
                applySearch();
            }
        });
        searchField.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "specFindNow");
        searchField.getActionMap().put("specFindNow", new AbstractAction() {
            public void actionPerformed(ActionEvent e) {
                searchTimer.stop();
                applySearch();
                if (tblTable.getRowCount() > 0) {
                    tblTable.requestFocusInWindow();
                }
            }
        });
        // JDK 9+ 에서 deprecated 이지만 1.8 에는 대체 API 가 없다
        @SuppressWarnings("deprecation")
        int menuMask = Toolkit.getDefaultToolkit().getMenuShortcutKeyMask();
        dlg.getRootPane().getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(KeyStroke.getKeyStroke(KeyEvent.VK_F,
                menuMask), "specFocusFind");
        dlg.getRootPane().getActionMap().put("specFocusFind", new AbstractAction() {
            public void actionPerformed(ActionEvent e) {
                searchField.requestFocusInWindow();
                searchField.selectAll();
            }
        });

        // ---- 왼쪽: 테이블 목록
        tblModel = new TblModel();
        tblTable = new JTable(tblModel);
        tblSorter = new javax.swing.table.TableRowSorter<TblModel>(tblModel);
        tblSorter.setRowFilter(new javax.swing.RowFilter<TblModel, Integer>() {
            public boolean include(Entry<? extends TblModel, ? extends Integer> e) {
                return tableMatches(tables.get(e.getIdentifier()), terms);
            }
        });
        tblTable.setRowSorter(tblSorter);
        lookTable(tblTable, 2, 3);
        tblTable.getColumnModel().getColumn(0).setPreferredWidth(150);
        tblTable.getColumnModel().getColumn(1).setPreferredWidth(50);
        tblTable.getColumnModel().getColumn(2).setPreferredWidth(140);
        tblTable.getColumnModel().getColumn(3).setPreferredWidth(50);
        tblTable.getSelectionModel().setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
        tblTable.getSelectionModel().addListSelectionListener(new ListSelectionListener() {
            public void valueChanged(ListSelectionEvent e) {
                if (!e.getValueIsAdjusting()) {
                    if (colTable != null && colTable.isEditing()) {
                        colTable.getCellEditor().cancelCellEditing();
                    }
                    colModel.fireTableDataChanged();
                    refreshColTitle();
                }
            }
        });
        tblTitle = band("\u2460 \ud14c\uc774\ube14");
        final JButton addT = smallButton("+ \ucd94\uac00");
        addT.setToolTipText("\uc0c8 \ud14c\uc774\ube14 \ud55c \uc904\uc744 \ub123\uace0 \uc774\ub984\uc744 \ubc14\ub85c \uace0\uce69\ub2c8\ub2e4.");
        addT.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                stopEdits();
                int n = 1;
                while (findTable("NEW_TABLE" + n) != null) {
                    n++;
                }
                clearSearch();
                Tbl t = getOrAddTable("NEW_TABLE" + n);
                refreshAll(t);
                int r = tblTable.convertRowIndexToView(tables.indexOf(t));
                tblTable.editCellAt(r, 0);
                tblTable.requestFocusInWindow();
            }
        });
        JButton pasteT = smallButton("\uc5ec\ub7ec \uc904 \ubd99\uc5ec\ub123\uae30\u2026");
        pasteT.setToolTipText("\uc5d1\uc140\u00b7\uba85\uc138\uc11c\uc5d0\uc11c \ubcf5\uc0ac\ud55c \uc5ec\ub7ec \uc904\uc744 \ud55c \ubc88\uc5d0 \ub123\uc2b5\ub2c8\ub2e4 (\ud45c\uc5d0\uc11c Ctrl+V \uc640 \uac19\uc74c).");
        pasteT.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                openPaste(true, clipboardText());
            }
        });
        JButton delT = smallButton("\uc0ad\uc81c");
        delT.setToolTipText("\uace0\ub978 \ud14c\uc774\ube14\uc744 \uc9c0\uc6c1\ub2c8\ub2e4 (Delete \ud0a4\uc640 \uac19\uc74c).");
        delT.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                deleteSelectedTables();
            }
        });
        JPanel left = tablePane(tblTitle, tblTable, addT, pasteT, delT);

        // ---- 오른쪽: 선택한 테이블의 컬럼
        colModel = new ColModel();
        colTable = new JTable(colModel);
        colSorter = new javax.swing.table.TableRowSorter<ColModel>(colModel);
        colSorter.setRowFilter(new javax.swing.RowFilter<ColModel, Integer>() {
            public boolean include(Entry<? extends ColModel, ? extends Integer> e) {
                Tbl t = selectedTable();
                return t == null || colMatches(t, t.cols.get(e.getIdentifier()), terms);
            }
        });
        colTable.setRowSorter(colSorter);
        lookTable(colTable, 1, -1);
        colTable.getColumnModel().getColumn(0).setPreferredWidth(160);
        colTable.getColumnModel().getColumn(1).setPreferredWidth(240);
        colTitle = band(" ");
        JButton addC = smallButton("+ \ucd94\uac00");
        addC.setToolTipText("\uace0\ub978 \ud14c\uc774\ube14\uc5d0 \uc0c8 \uceec\ub7fc \ud55c \uc904\uc744 \ub123\uc2b5\ub2c8\ub2e4.");
        addC.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                stopEdits();
                Tbl t = selectedTable();
                if (t == null) {
                    status.setText("\uba3c\uc800 \uc67c\ucabd\uc5d0\uc11c \ud14c\uc774\ube14\uc744 \uc120\ud0dd\ud558\uac70\ub098 \ucd94\uac00\ud558\uc138\uc694.");
                    return;
                }
                int n = 1;
                while (t.findCol("NEW_COL" + n) != null) {
                    n++;
                }
                if (terms.length > 0) {
                    clearSearch();
                    refreshAll(t);
                }
                t.cols.add(new String[]{"NEW_COL" + n, ""});
                colModel.fireTableDataChanged();
                tblModel.fireTableRowsUpdated(tables.indexOf(t), tables.indexOf(t));
                refreshColTitle();
                changed();
                int r = colTable.convertRowIndexToView(t.cols.size() - 1);
                colTable.changeSelection(r, 0, false, false);
                colTable.editCellAt(r, 0);
                colTable.requestFocusInWindow();
            }
        });
        JButton pasteC = smallButton("\uc5ec\ub7ec \uc904 \ubd99\uc5ec\ub123\uae30\u2026");
        pasteC.setToolTipText("\uc5d1\uc140\u00b7\uba85\uc138\uc11c\uc5d0\uc11c \ubcf5\uc0ac\ud55c \uceec\ub7fc \uc124\uba85 \uc5ec\ub7ec \uc904\uc744 \ud55c \ubc88\uc5d0 \ub123\uc2b5\ub2c8\ub2e4 (\ud45c\uc5d0\uc11c Ctrl+V \uc640 \uac19\uc74c).");
        pasteC.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                openPaste(false, clipboardText());
            }
        });
        JButton delC = smallButton("\uc0ad\uc81c");
        delC.setToolTipText("\uace0\ub978 \uceec\ub7fc\uc744 \uc9c0\uc6c1\ub2c8\ub2e4 (Delete \ud0a4\uc640 \uac19\uc74c).");
        delC.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                deleteSelectedCols();
            }
        });
        JPanel right = tablePane(colTitle, colTable, addC, pasteC, delC);

        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, left, right);
        split.setResizeWeight(0.45);
        split.setDividerSize(8);
        split.setBorder(BorderFactory.createEmptyBorder(8, 8, 0, 8));
        split.setBackground(SqlMateGui.Look.tone(java.awt.Color.WHITE));
        split.setUI(new javax.swing.plaf.basic.BasicSplitPaneUI() {
            public javax.swing.plaf.basic.BasicSplitPaneDivider createDefaultDivider() {
                javax.swing.plaf.basic.BasicSplitPaneDivider d = new javax.swing.plaf.basic.BasicSplitPaneDivider(this) {
                    public void paint(java.awt.Graphics g) {
                        g.setColor(SqlMateGui.Look.tone(java.awt.Color.WHITE));
                        g.fillRect(0, 0, getWidth(), getHeight());
                    }
                };
                d.setBorder(null);
                return d;
            }
        });

        // ---- 가운데: 비어 있으면 안내 화면, 아니면 두 표
        cards = new java.awt.CardLayout();
        center = new JPanel(cards);
        center.setBackground(SqlMateGui.Look.tone(java.awt.Color.WHITE));
        center.add(emptyPane(addT), "empty");
        center.add(split, "tables");
        dlg.add(center, BorderLayout.CENTER);

        // Ctrl+V = 여러 줄 붙여넣기, Delete = 선택 삭제 (셀 편집 중에는 원래 동작)
        bindKeys(tblTable, true);
        bindKeys(colTable, false);

        // ---- 아래: 모두 비우기 | 알림 | 요약 · 닫기
        JPanel south = new JPanel(new BorderLayout(8, 0));
        south.setBackground(SqlMateGui.Look.tone(java.awt.Color.WHITE));
        south.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        JButton clearBtn = new SqlMateGui.Look.FlatButton("\ubaa8\ub450 \ube44\uc6b0\uae30", null, false);
        clearBtn.setForeground(SqlMateGui.Look.tone(new java.awt.Color(0xC6, 0x28, 0x28)));
        clearBtn.setToolTipText("\ub4f1\ub85d\ud55c \ud14c\uc774\ube14\u00b7\uceec\ub7fc \uc124\uba85\uc744 \ubaa8\ub450 \uc9c0\uc6c1\ub2c8\ub2e4 (\ud655\uc778\uc744 \ud55c \ubc88 \ub354 \ubb3b\uc2b5\ub2c8\ub2e4).");
        clearBtn.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                stopEdits();
                if (javax.swing.JOptionPane.showConfirmDialog(dlg, "\ub4f1\ub85d\ud55c \ud14c\uc774\ube14\u00b7\uceec\ub7fc \uc124\uba85\uc744 \ubaa8\ub450 \uc9c0\uc6b8\uae4c\uc694?", "\ubaa8\ub450 \ube44\uc6b0\uae30",
                        javax.swing.JOptionPane.OK_CANCEL_OPTION) == javax.swing.JOptionPane.OK_OPTION) {
                    tables.clear();
                    refreshAll(null);
                }
            }
        });
        south.add(clearBtn, BorderLayout.WEST);
        status = new JLabel(" ");
        status.setForeground(SqlMateGui.Look.TEXT);
        south.add(status, BorderLayout.CENTER);
        JPanel sb = new JPanel(new FlowLayout(FlowLayout.RIGHT, 10, 0));
        sb.setOpaque(false);
        summary = new JLabel(" ");
        summary.setForeground(SqlMateGui.Look.MUTED);
        summary.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, 6));
        summary.setIcon(SqlMateGui.Look.icon("ok", SqlMateGui.Look.tone(new java.awt.Color(0x16, 0xA3, 0x4A))));
        sb.add(summary);
        JButton closeBtn = new SqlMateGui.Look.FlatButton("\ub2eb\uae30", null, true);
        closeBtn.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                stopEdits();
                dlg.setVisible(false);
            }
        });
        sb.add(closeBtn);
        south.add(sb, BorderLayout.EAST);
        dlg.add(south, BorderLayout.SOUTH);

        dlg.setPreferredSize(new Dimension(960, 540));
        dlg.pack();
    }

    /** 검색칸: 비어 있으면 회색 안내 글을, 왼쪽에는 돋보기를 그린다 */
    private static final class HintField extends javax.swing.JTextField {
        private final String hint;

        HintField(String hint) {
            this.hint = hint;
        }

        protected void paintComponent(java.awt.Graphics g) {
            super.paintComponent(g);
            java.awt.Graphics2D g2 = (java.awt.Graphics2D) g.create();
            g2.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(java.awt.RenderingHints.KEY_TEXT_ANTIALIASING, java.awt.RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g2.setColor(SqlMateGui.Look.MUTED);
            g2.setStroke(new java.awt.BasicStroke(1.5f));
            int cy = getHeight() / 2;
            g2.drawOval(8, cy - 6, 9, 9);
            g2.drawLine(16, cy + 2, 19, cy + 5);
            if (getText().isEmpty()) {
                java.awt.Insets in = getInsets();
                java.awt.FontMetrics fm = g2.getFontMetrics(getFont());
                g2.setFont(getFont());
                g2.setColor(SqlMateGui.Look.tone(new java.awt.Color(0x9C, 0xA3, 0xAF)));
                g2.drawString(hint, in.left, (getHeight() - fm.getHeight()) / 2 + fm.getAscent());
            }
            g2.dispose();
        }
    }

    /** 표 위 머리 띠 (제목 글) */
    private static JLabel band(String text) {
        JLabel l = new JLabel(text);
        l.setFont(SqlMateGui.Look.ui(java.awt.Font.BOLD, 12));
        l.setForeground(SqlMateGui.Look.TEXT);
        l.setBorder(BorderFactory.createEmptyBorder(2, 2, 6, 2));
        return l;
    }

    /** 표 아래 작은 버튼 */
    private static JButton smallButton(String text) {
        JButton b = new SqlMateGui.Look.FlatButton(text, null, false);
        b.setBorder(BorderFactory.createEmptyBorder(3, 9, 3, 9));
        return b;
    }

    /** 제목 띠 + 표 + 아래 작은 버튼 줄 */
    private static JPanel tablePane(JLabel title, JTable t, JButton... buttons) {
        JPanel p = new JPanel(new BorderLayout(0, 0));
        p.setBackground(SqlMateGui.Look.tone(java.awt.Color.WHITE));
        p.add(title, BorderLayout.NORTH);
        JScrollPane sp = new JScrollPane(t);
        sp.setBorder(BorderFactory.createLineBorder(SqlMateGui.Look.LINE));
        sp.getViewport().setBackground(SqlMateGui.Look.tone(java.awt.Color.WHITE));
        p.add(sp, BorderLayout.CENTER);
        JPanel b = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 6));
        b.setOpaque(false);
        for (JButton x : buttons) {
            b.add(x);
        }
        p.add(b, BorderLayout.SOUTH);
        return p;
    }

    static final java.awt.Color ZEBRA = new java.awt.Color(0xF8, 0xFA, 0xFC);
    static final java.awt.Color PICKED = new java.awt.Color(0xDC, 0xE8, 0xFB);
    static final java.awt.Color NO_DESC_BG = new java.awt.Color(0xFF, 0xF4, 0xE5);
    static final java.awt.Color NO_DESC_FG = new java.awt.Color(0xC2, 0x7A, 0x2C);

    /** 흰 바탕·줄무늬·머리 띠. descCol 이 비면 '설명 없음', countCol 은 오른쪽 정렬 */
    private static void lookTable(final JTable t, final int descCol, final int countCol) {
        t.setRowHeight(24);
        t.setShowGrid(false);
        t.setIntercellSpacing(new Dimension(0, 0));
        t.setBackground(SqlMateGui.Look.tone(java.awt.Color.WHITE));
        t.setFillsViewportHeight(true);
        t.putClientProperty("terminateEditOnFocusLost", Boolean.TRUE);
        t.setDefaultRenderer(Object.class, new javax.swing.table.DefaultTableCellRenderer() {
            public java.awt.Component getTableCellRendererComponent(JTable tb, Object v, boolean sel, boolean focus, int r, int c) {
                String s = v == null ? "" : v.toString();
                int mc = tb.convertColumnIndexToModel(c);
                boolean noDesc = mc == descCol && s.trim().isEmpty();
                super.getTableCellRendererComponent(tb, noDesc ? "\uc124\uba85 \uc5c6\uc74c" : s, sel, false, r, c);
                setBorder(BorderFactory.createEmptyBorder(0, 8, 0, 8));
                setHorizontalAlignment(mc == countCol ? javax.swing.SwingConstants.RIGHT : javax.swing.SwingConstants.LEFT);
                setFont(tb.getFont().deriveFont(noDesc ? java.awt.Font.ITALIC : java.awt.Font.PLAIN));
                if (sel) {
                    setBackground(SqlMateGui.Look.tone(PICKED));
                } else if (noDesc) {
                    setBackground(SqlMateGui.Look.tone(NO_DESC_BG));
                } else {
                    setBackground(r % 2 == 1 ? SqlMateGui.Look.tone(ZEBRA) : SqlMateGui.Look.tone(java.awt.Color.WHITE));
                }
                setForeground(noDesc ? SqlMateGui.Look.tone(NO_DESC_FG) : mc == countCol ? SqlMateGui.Look.MUTED : SqlMateGui.Look.TEXT);
                return this;
            }
        });
        final javax.swing.table.JTableHeader h = t.getTableHeader();
        h.setReorderingAllowed(false);
        h.setDefaultRenderer(new javax.swing.table.DefaultTableCellRenderer() {
            public java.awt.Component getTableCellRendererComponent(JTable tb, Object v, boolean sel, boolean focus, int r, int c) {
                super.getTableCellRendererComponent(tb, v, false, false, r, c);
                setFont(SqlMateGui.Look.ui(java.awt.Font.BOLD, 12));
                setBackground(SqlMateGui.Look.HEADER);
                setForeground(SqlMateGui.Look.TEXT);
                setHorizontalAlignment(tb.convertColumnIndexToModel(c) == countCol ? javax.swing.SwingConstants.RIGHT
                        : javax.swing.SwingConstants.LEFT);
                setBorder(BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(0, 0, 1, 0, SqlMateGui.Look.LINE),
                        BorderFactory.createEmptyBorder(5, 8, 5, 8)));
                return this;
            }
        });
    }

    /** 아직 아무것도 없을 때: DB 에서 가져오기·직접 적기 두 가지를 크게 보여 준다 */
    private JPanel emptyPane(final JButton addTable) {
        JPanel p = new JPanel(new java.awt.GridBagLayout());
        p.setBackground(SqlMateGui.Look.tone(java.awt.Color.WHITE));
        JPanel box = new JPanel();
        box.setOpaque(false);
        box.setLayout(new javax.swing.BoxLayout(box, javax.swing.BoxLayout.Y_AXIS));
        JLabel title = new JLabel("\uc544\uc9c1 \ub4f1\ub85d\ud55c \uceec\ub7fc \uc124\uba85\uc774 \uc5c6\uc2b5\ub2c8\ub2e4");
        title.setFont(SqlMateGui.Look.ui(java.awt.Font.BOLD, 16));
        title.setForeground(SqlMateGui.Look.TEXT);
        title.setAlignmentX(0.5f);
        JLabel sub = new JLabel("\ud55c \ubc88\ub9cc \uac00\uc838\uc624\uba74 \uc815\ub82c\ud560 \ub54c \ud14c\uc774\ube14\u00b7\uceec\ub7fc \uc606\uc5d0 \uc124\uba85\uc774 \ubd99\uace0, \ud504\ub85c\uadf8\ub7a8\uc744 \ub2eb\uc544\ub3c4 \ub0a8\uc2b5\ub2c8\ub2e4.");
        sub.setForeground(SqlMateGui.Look.MUTED);
        sub.setAlignmentX(0.5f);
        box.add(title);
        box.add(javax.swing.Box.createVerticalStrut(6));
        box.add(sub);
        box.add(javax.swing.Box.createVerticalStrut(18));
        box.add(bigChoice("DB \uc5d0\uc11c \ud55c \ubc88\uc5d0 \uac00\uc838\uc624\uae30", "\uc870\ud68c \ucffc\ub9ac\ub97c \ubcf5\uc0ac\ud574 \uc2e4\ud589\ud558\uace0, \uacb0\uacfc\ub97c \ubd99\uc5ec\ub123\uc73c\uba74 \ub05d (\ucd94\ucc9c)", true, new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                openPaste(false, "");
            }
        }));
        box.add(javax.swing.Box.createVerticalStrut(8));
        box.add(bigChoice("\ud45c\uc5d0 \uc9c1\uc811 \uc801\uae30", "\ud14c\uc774\ube14\uc744 \ud558\ub098 \ub9cc\ub4e4\uace0 \uceec\ub7fc\uacfc \uc124\uba85\uc744 \uce78\uc5d0 \uc9c1\uc811 \uc801\uc2b5\ub2c8\ub2e4 (\uba87 \uac1c\ub9cc \uace0\uce60 \ub54c)", false, new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                cards.show(center, "tables");
                addTable.doClick();
            }
        }));
        p.add(box);
        return p;
    }

    private static JButton bigChoice(String head, String desc, boolean primary, ActionListener a) {
        JButton b = new SqlMateGui.Look.FlatButton("<html><b style='font-size:12pt'>" + head + "</b><br>"
                + "<span style='color:" + (primary ? "#DCE8FB" : SqlMateGui.Look.hex("#6B7280")) + "'>" + desc + "</span></html>", null, primary);
        b.setHorizontalAlignment(javax.swing.SwingConstants.LEFT);
        b.setBorder(BorderFactory.createEmptyBorder(10, 18, 10, 18));
        Dimension d = new Dimension(440, 58);
        b.setPreferredSize(d);
        b.setMaximumSize(d);
        b.setAlignmentX(0.5f);
        b.addActionListener(a);
        return b;
    }

    /** 비어 있으면 안내 화면, 아니면 표 */
    private void updateCard() {
        if (cards != null) {
            cards.show(center, tables.isEmpty() ? "empty" : "tables");
        }
    }

    /** 맨 아래 오른쪽 요약 (앞에 초록 체크 아이콘): 저장됨 · 테이블 n · 컬럼 m · 설명 없음 k */
    static String summaryText(List<Tbl> tables) {
        int cols = 0;
        int noDesc = 0;
        for (Tbl t : tables) {
            cols += t.cols.size();
            for (String[] c : t.cols) {
                if (c[1] == null || c[1].trim().isEmpty()) {
                    noDesc++;
                }
            }
        }
        return "\uc800\uc7a5\ub428 \u00b7 \ud14c\uc774\ube14 " + tables.size() + " \u00b7 \uceec\ub7fc " + cols + (noDesc > 0 ? " \u00b7 \uc124\uba85 \uc5c6\uc74c " + noDesc : "");
    }

    private void refreshSummary() {
        if (summary != null) {
            summary.setText(summaryText(tables));
            summary.setToolTipText("\uc800\uc7a5 \uc704\uce58: " + storeFile().getAbsolutePath());
        }
        if (tblTitle != null) {
            tblTitle.setText("\u2460 \ud14c\uc774\ube14 " + tables.size() + "\uac1c"
                    + (terms.length > 0 && tblTable != null && tblTable.getRowCount() < tables.size()
                            ? " \uc911 \uac80\uc0c9 \uc77c\uce58 " + tblTable.getRowCount() + "\uac1c" : ""));
        }
        updateCard();
    }

    private void bindKeys(final JTable t, final boolean tableMode) {
        // JDK 9+ 에서 deprecated 이지만 1.8 에는 대체 API 가 없다
        @SuppressWarnings("deprecation")
        int menuMask = Toolkit.getDefaultToolkit().getMenuShortcutKeyMask();
        t.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke(KeyEvent.VK_V,
                menuMask), "specPaste");
        t.getActionMap().put("specPaste", new AbstractAction() {
            public void actionPerformed(ActionEvent e) {
                openPaste(tableMode, clipboardText());
            }
        });
        t.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke(KeyEvent.VK_DELETE, 0), "specDelete");
        t.getActionMap().put("specDelete", new AbstractAction() {
            public void actionPerformed(ActionEvent e) {
                if (tableMode) {
                    deleteSelectedTables();
                } else {
                    deleteSelectedCols();
                }
            }
        });
    }

    /** 보이는 줄 번호 → 모델 줄 번호 (오름차순) */
    private static int[] toModel(JTable t, int[] rows) {
        int[] m = new int[rows.length];
        for (int i = 0; i < rows.length; i++) {
            m[i] = t.convertRowIndexToModel(rows[i]);
        }
        java.util.Arrays.sort(m);
        return m;
    }

    private void deleteSelectedTables() {
        stopEdits();
        int[] rows = toModel(tblTable, tblTable.getSelectedRows());
        if (rows.length == 0) {
            return;
        }
        int cols = 0;
        for (int r : rows) {
            cols += tables.get(r).cols.size();
        }
        if (cols > 0 && javax.swing.JOptionPane.showConfirmDialog(dlg, "\ud14c\uc774\ube14 " + rows.length + "\uac1c\uc640 \uadf8 \uceec\ub7fc \uc124\uba85 " + cols
                + "\uac1c\ub97c \uc9c0\uc6b8\uae4c\uc694?", "\uc120\ud0dd \uc0ad\uc81c", javax.swing.JOptionPane.OK_CANCEL_OPTION) != javax.swing.JOptionPane.OK_OPTION) {
            return;
        }
        for (int i = rows.length - 1; i >= 0; i--) {
            tables.remove(rows[i]);
        }
        tblTable.clearSelection();
        refreshAll(null);
    }

    private void deleteSelectedCols() {
        stopEdits();
        Tbl t = selectedTable();
        if (t == null) {
            return;
        }
        int[] rows = toModel(colTable, colTable.getSelectedRows());
        for (int i = rows.length - 1; i >= 0; i--) {
            t.cols.remove(rows[i]);
        }
        refreshAll(t);
    }

    private static String clipboardText() {
        try {
            Object o = Toolkit.getDefaultToolkit().getSystemClipboard().getData(DataFlavor.stringFlavor);
            return o == null ? "" : o.toString();
        } catch (Exception e) {
            return "";
        }
    }

    /**
     * 파일(DB 툴에서 내보낸 CSV, 탭 구분 TXT, 명세 파일)을 읽어 명세에 합친다.
     * 붙여넣기와 같은 규칙: 열(테이블명·컬럼명·설명)과 제목줄을 추측하고, 컬럼명이 빈 줄은 테이블 설명,
     * 이미 있는 테이블·컬럼은 설명을 새 값으로 덮어쓴다(새 값이 비어 있으면 기존 설명 유지).
     * 반환: [추가된 테이블, 추가된 컬럼, 덮어쓴 설명, 읽은 줄 수, 1=UTF-8/0=MS949]
     */
    /** 마지막으로 불러온 파일의 인코딩 (UTF-8 / UTF-16 / MS949) */
    String lastEncoding = "";

    int[] importFileData(File f) throws java.io.IOException {
        byte[] b = java.nio.file.Files.readAllBytes(f.toPath());
        String[] enc = new String[1];
        String text = decodeAuto(b, enc);
        lastEncoding = enc[0];
        int bad = 0;
        for (int i = 0; i < text.length() && i < 20000; i++) {
            char ch = text.charAt(i);
            if (ch == 0 || ch == '\uFFFD') {
                bad++;
            }
        }
        if (bad > 20) {
            throw new java.io.IOException("\ud30c\uc77c \uc778\ucf54\ub529\uc744 \uc54c \uc218 \uc5c6\uc2b5\ub2c8\ub2e4. CSV \ub97c UTF-8 \ub610\ub294 ANSI(MS949)\ub85c \ub2e4\uc2dc \uc800\uc7a5\ud574 \uc8fc\uc138\uc694.");
        }
        List<String[]> rows = text.indexOf('\t') < 0 && text.indexOf(',') >= 0 ? parseCsv(text) : splitCells(text);
        Guess g = guess(rows, false);
        int[] c;
        if (g.col >= 0 && (g.table >= 0 || rows.isEmpty())) {
            c = apply(rows, g, false, null);
        } else {
            // 열을 못 정하면 명세 파일 형식(TABLE,COLUMN,DESC / TABLE.COLUMN 설명)으로 읽는다
            TableSpec s = TableSpec.fromString(text);
            c = new int[3];
            for (String[] r : s.toRows()) {
                Tbl t = r[0] == null || r[0].trim().isEmpty() ? null : findTable(r[0]);
                boolean had = t != null;
                addRow(r[0], r[1], r[2]);
                if (!had && r[0] != null && !r[0].trim().isEmpty()) {
                    c[0]++;
                }
                c[1]++;
            }
        }
        return new int[]{c[0], c[1], c[2], rows.size(), "UTF-8".equals(enc[0]) ? 1 : 0};
    }

    /** BOM 이 있으면 그대로, 없으면 UTF-8 로 엄격히 읽어 보고 깨지면 MS949(한글 윈도우 기본) */
    static String decodeAuto(byte[] b, String[] encOut) {
        // UTF-16 (Orange·Toad·엑셀의 "유니코드" 내보내기): BOM 또는 0 바이트가 한쪽 자리에 몰려 있으면
        String u16 = utf16Of(b);
        if (u16 != null) {
            encOut[0] = "UTF-16";
            return new String(b, u16.endsWith("+BOM") ? 2 : 0, b.length - (u16.endsWith("+BOM") ? 2 : 0),
                    java.nio.charset.Charset.forName(u16.startsWith("LE") ? "UTF-16LE" : "UTF-16BE"));
        }
        if (b.length >= 3 && (b[0] & 0xFF) == 0xEF && (b[1] & 0xFF) == 0xBB && (b[2] & 0xFF) == 0xBF) {
            encOut[0] = "UTF-8";
            return new String(b, 3, b.length - 3, java.nio.charset.StandardCharsets.UTF_8);
        }
        try {
            String t = java.nio.charset.StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                    .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
                    .decode(java.nio.ByteBuffer.wrap(b)).toString();
            encOut[0] = "UTF-8";
            return t;
        } catch (java.nio.charset.CharacterCodingException e) {
            encOut[0] = "MS949";
            String cs = java.nio.charset.Charset.isSupported("MS949") ? "MS949" : "EUC-KR";
            return new String(b, java.nio.charset.Charset.forName(cs));
        }
    }

    /** UTF-16 이면 "LE"/"BE"(+BOM), 아니면 null */
    static String utf16Of(byte[] b) {
        if (b.length >= 2 && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xFE) {
            return "LE+BOM";
        }
        if (b.length >= 2 && (b[0] & 0xFF) == 0xFE && (b[1] & 0xFF) == 0xFF) {
            return "BE+BOM";
        }
        int n = Math.min(b.length, 4000) & ~1;
        if (n < 4) {
            return null;
        }
        int evenZero = 0, oddZero = 0;
        for (int i = 0; i < n; i += 2) {
            if (b[i] == 0) {
                evenZero++;
            }
            if (b[i + 1] == 0) {
                oddZero++;
            }
        }
        int half = n / 2;
        if (oddZero * 10 > half * 3 && evenZero * 10 < half) {
            return "LE";
        }
        if (evenZero * 10 > half * 3 && oddZero * 10 < half) {
            return "BE";
        }
        return null;
    }

    /** CSV 전체 읽기: 따옴표 안의 쉼표·줄바꿈(여러 줄 코멘트)도 한 칸으로. 칸 안 줄바꿈은 공백으로 바꾼다 */
    static List<String[]> parseCsv(String text) {
        List<String[]> out = new ArrayList<String[]>();
        List<String> row = new ArrayList<String>();
        StringBuilder sb = new StringBuilder();
        boolean q = false;
        int n = text.length();
        for (int i = 0; i < n; i++) {
            char ch = text.charAt(i);
            if (q) {
                if (ch == '"' && i + 1 < n && text.charAt(i + 1) == '"') {
                    sb.append('"');
                    i++;
                } else if (ch == '"') {
                    q = false;
                } else if (ch == '\r' || ch == '\n') {
                    if (ch == '\r' && i + 1 < n && text.charAt(i + 1) == '\n') {
                        i++;
                    }
                    sb.append(' ');
                } else {
                    sb.append(ch);
                }
            } else if (ch == '"') {
                q = true;
            } else if (ch == ',') {
                row.add(sb.toString().trim());
                sb.setLength(0);
            } else if (ch == '\r' || ch == '\n') {
                if (ch == '\r' && i + 1 < n && text.charAt(i + 1) == '\n') {
                    i++;
                }
                row.add(sb.toString().trim());
                sb.setLength(0);
                addCsvRow(out, row);
                row = new ArrayList<String>();
            } else {
                sb.append(ch);
            }
        }
        row.add(sb.toString().trim());
        addCsvRow(out, row);
        return out;
    }

    private static void addCsvRow(List<String[]> out, List<String> row) {
        for (String v : row) {
            if (!v.isEmpty()) {
                out.add(row.toArray(new String[0]));
                return;
            }
        }
    }

    // ---- 붙여넣기 미리보기 창 ----

    /** 명세를 DB 코멘트로 한 번에 가져오는 조회 쿼리 (스키마를 비우면 내 계정 USER_ 뷰) */
    static String dbQuery(boolean tableMode, String schema) {
        String own = schema == null ? "" : schema.trim().toUpperCase(Locale.ROOT).replace("'", "");
        boolean all = !own.isEmpty();
        StringBuilder sb = new StringBuilder();
        // 스키마를 적으면 OWNER.TABLE_NAME 으로 꺼내 명세에 스키마까지 함께 들어가게 한다
        String tn = all ? "OWNER || '.' || TABLE_NAME AS TABLE_NAME" : "TABLE_NAME";
        String where = (all ? " WHERE OWNER = '" + own + "'\n" : " WHERE 1 = 1\n")
                + "-- AND TABLE_NAME LIKE 'TB_%'   -- \ud544\uc694\ud55c \ud14c\uc774\ube14\ub9cc \uac00\uc838\uc624\ub824\uba74 \uc8fc\uc11d\uc744 \ud480\uace0 \uace0\uce58\uc138\uc694\n";
        if (tableMode) {
            sb.append("SELECT ").append(tn).append(", COMMENTS\n  FROM ").append(all ? "ALL_TAB_COMMENTS" : "USER_TAB_COMMENTS").append('\n');
            sb.append(where).append(" ORDER BY 1");
            return sb.toString();
        }
        // 테이블 설명(컬럼명이 빈 줄)과 컬럼 설명을 한 번에: 테이블마다 설명 줄이 먼저 온다
        sb.append("SELECT ").append(tn).append(", NULL AS COLUMN_NAME, COMMENTS\n  FROM ").append(all ? "ALL_TAB_COMMENTS" : "USER_TAB_COMMENTS").append('\n');
        sb.append(where);
        sb.append("UNION ALL\n");
        sb.append("SELECT ").append(tn).append(", COLUMN_NAME, COMMENTS\n  FROM ").append(all ? "ALL_COL_COMMENTS" : "USER_COL_COMMENTS").append('\n');
        sb.append(where);
        sb.append(" ORDER BY 1, 2 NULLS FIRST");
        return sb.toString();
    }

    /** 붙여넣기 창 위쪽 안내: 1) 쿼리 복사·실행 2) 결과 전체 복사 */
    private JPanel dbGuide(final boolean tableMode) {
        JPanel g = new JPanel(new BorderLayout(4, 4));
        g.setBorder(BorderFactory.createTitledBorder("DB \uc5d0\uc11c \ud55c \ubc88\uc5d0 \uac00\uc838\uc624\uae30 (\ucd94\ucc9c)"));
        g.add(new JLabel("<html>1) \uc624\ub978\ucabd <b>[\ucffc\ub9ac \ubcf5\uc0ac]</b> \ubc84\ud2bc\uc73c\ub85c \uc544\ub798 \ucffc\ub9ac\ub97c \ubcf5\uc0ac\ud574 SQL Developer\u00b7Toad\u00b7Orange \uc5d0\uc11c \uc2e4\ud589\ud569\ub2c8\ub2e4. "
                + "\uc2a4\ud0a4\ub9c8\ub97c \uc801\uc73c\uba74 \uadf8 \uc2a4\ud0a4\ub9c8 \ud14c\uc774\ube14\uc744 <b>\uc2a4\ud0a4\ub9c8.\ud14c\uc774\ube14</b> \ub85c \uac00\uc838\uc640, \uc815\ub82c\ud560 \ub54c \ud14c\uc774\ube14\uba85 \uc55e\uc5d0 \uc2a4\ud0a4\ub9c8\ub97c \ubd99\uc77c \uc218 \uc788\uc2b5\ub2c8\ub2e4(\ube44\uc6b0\uba74 \ub0b4 \uacc4\uc815 \ud14c\uc774\ube14, \uc2a4\ud0a4\ub9c8 \uc5c6\uc774).<br>"
                + "2) \uacb0\uacfc \uadf8\ub9ac\ub4dc\ub97c \ud55c \ubc88 \ud074\ub9ad \u2192 <b>Ctrl+A</b>(\uc804\uccb4 \uc120\ud0dd) \u2192 <b>Ctrl+C</b>. \uc81c\ubaa9\uc904\uc740 \uc788\uc5b4\ub3c4 \uc5c6\uc5b4\ub3c4 \ub429\ub2c8\ub2e4. "
                + (tableMode ? "" : "TABLE_NAME \uc5f4\uc774 \uc788\uc73c\uba74 \ud14c\uc774\ube14\ub3c4 \uc790\ub3d9\uc73c\ub85c \ub4f1\ub85d\ub418\uace0, \uceec\ub7fc\uba85\uc774 \ube48 \uc904\uc740 <b>\ud14c\uc774\ube14 \uc124\uba85</b>\uc73c\ub85c \ub4e4\uc5b4\uac11\ub2c8\ub2e4.")
                + "</html>"), BorderLayout.NORTH);
        final JTextArea q = new JTextArea(dbQuery(tableMode, ""), 5, 60);
        q.setEditable(false);
        q.setFont(new java.awt.Font(java.awt.Font.MONOSPACED, java.awt.Font.PLAIN, 12));
        g.add(new JScrollPane(q), BorderLayout.CENTER);
        JPanel side = new JPanel();
        side.setLayout(new javax.swing.BoxLayout(side, javax.swing.BoxLayout.Y_AXIS));
        side.add(new JLabel("\uc2a4\ud0a4\ub9c8(OWNER)"));
        final javax.swing.JTextField schema = new javax.swing.JTextField(10);
        schema.setMaximumSize(new Dimension(160, 26));
        schema.setAlignmentX(0f);
        side.add(schema);
        side.add(javax.swing.Box.createVerticalStrut(6));
        JButton copy = new JButton("\ucffc\ub9ac \ubcf5\uc0ac");
        copy.setAlignmentX(0f);
        side.add(copy);
        g.add(side, BorderLayout.EAST);
        schema.getDocument().addDocumentListener(new DocumentListener() {
            void upd() {
                q.setText(dbQuery(tableMode, schema.getText()));
            }

            public void insertUpdate(DocumentEvent e) {
                upd();
            }

            public void removeUpdate(DocumentEvent e) {
                upd();
            }

            public void changedUpdate(DocumentEvent e) {
            }
        });
        copy.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                try {
                    Toolkit.getDefaultToolkit().getSystemClipboard().setContents(
                            new java.awt.datatransfer.StringSelection(q.getText()), null);
                } catch (RuntimeException ex) {
                    q.selectAll(); // 클립보드를 쓸 수 없으면 선택만 해 둔다
                }
            }
        });
        return g;
    }

    private void openPaste(boolean tableMode0, String initial) {
        stopEdits();
        // 테이블 목록에 TABLE_NAME / COLUMN_NAME / COMMENTS 결과를 붙여넣으면 컬럼 명세 붙여넣기로 바꿔 받는다
        // 한 줄짜리·테이블마다 한 줄인 '테이블·컬럼·설명', 등록된 테이블의 'TABLE.COLUMN 설명' 도 컬럼 명세로 받는다
        boolean tm = tableMode0;
        boolean fromLeft = false;
        if (tm && initial != null && columnPaste(splitCells(initial))) {
            tm = false;
            fromLeft = true;
        }
        final boolean tableMode = tm;
        final boolean forceTableCol = fromLeft;
        final Tbl target = selectedTable();
        final JDialog pd = new JDialog(dlg, tableMode ? "\ud14c\uc774\ube14 \uc5ec\ub7ec \uc904 \ubd99\uc5ec\ub123\uae30" : "\uceec\ub7fc \uc124\uba85 \uc5ec\ub7ec \uc904 \ubd99\uc5ec\ub123\uae30",
                java.awt.Dialog.ModalityType.APPLICATION_MODAL);
        pd.setLayout(new BorderLayout(6, 6));
        final JTextArea ta = new JTextArea(initial == null ? "" : initial, 6, 60);
        ta.setFont(new java.awt.Font(java.awt.Font.MONOSPACED, java.awt.Font.PLAIN, 12));
        final DefaultTableModel pm = new DefaultTableModel();
        final JTable pt = new JTable(pm);
        pt.setEnabled(false);
        final JComboBox<String> tableCb = new JComboBox<String>();
        final JComboBox<String> colCb = new JComboBox<String>();
        final JComboBox<String> descCb = new JComboBox<String>();
        final JCheckBox headerCk = new JCheckBox("\uccab \uc904\uc740 \uc81c\ubaa9\uc904(\uac74\ub108\ub700)");
        final JLabel info = new JLabel(" ");
        final JButton ok = new JButton("\uc801\uc6a9");
        final List<List<String[]>> holder = new ArrayList<List<String[]>>();
        holder.add(new ArrayList<String[]>());
        final boolean[] updating = {false};

        final Runnable preview = new Runnable() {
            public void run() {
                List<String[]> rows = holder.get(0);
                int ti = tableMode ? -1 : tableCb.getSelectedIndex() - 1;
                int ci = colCb.getSelectedIndex();
                int di = descCb.getSelectedIndex() - 1;
                int start = headerCk.isSelected() ? 1 : 0;
                int n = 0;
                int tdesc = 0;
                int dotted = 0; // 테이블명 열 없이 TABLE.COLUMN 으로 적힌 줄
                Set<String> newTables = new HashSet<String>();
                for (int i = start; i < rows.size(); i++) {
                    String[] r = rows.get(i);
                    String tv = ti >= 0 && ti < r.length ? nullToEmpty(r[ti]) : "";
                    if (ci >= 0 && ci < r.length && !nullToEmpty(r[ci]).isEmpty()) {
                        n++;
                        String cv = nullToEmpty(r[ci]);
                        if (!tableMode && tv.isEmpty() && cv.indexOf('.') > 0 && !cv.startsWith("\"")) {
                            dotted++;
                            tv = cv.substring(0, cv.lastIndexOf('.'));
                        }
                    } else if (!tv.isEmpty() && di >= 0 && di < r.length && !nullToEmpty(r[di]).isEmpty()) {
                        tdesc++;  // 컬럼명이 빈 줄 = 테이블 설명
                    } else {
                        continue;
                    }
                    if (!tv.isEmpty() && findTable(tv) == null) {
                        newTables.add(normName(tv));
                    }
                }
                String where;
                if (tableMode) {
                    where = "\ud14c\uc774\ube14 " + n + "\uac1c \ub4f1\ub85d/\uac31\uc2e0";
                } else if (ti >= 0 || (n > 0 && dotted == n)) {
                    where = "\uceec\ub7fc " + n + "\uac1c"
                            + (tdesc > 0 ? " \u00b7 \ud14c\uc774\ube14 \uc124\uba85 " + tdesc + "\uac1c" : "")
                            + " (\uc0c8 \ud14c\uc774\ube14 " + newTables.size() + "\uac1c \uc790\ub3d9 \ub4f1\ub85d)";
                } else if (target != null) {
                    where = target.name + " \uc5d0 \uceec\ub7fc " + n + "\uac1c";
                } else {
                    where = "\uc67c\ucabd\uc5d0\uc11c \ud14c\uc774\ube14\uc744 \uba3c\uc800 \uc120\ud0dd\ud558\uac70\ub098 \u2018\ud14c\uc774\ube14\uba85 \uc5f4\u2019\uc744 \uc9c0\uc815\ud558\uc138\uc694";
                }
                info.setText(where + (di < 0 ? " \u00b7 \uc124\uba85 \uc5c6\uc774" : ""));
                ok.setEnabled((n > 0 || tdesc > 0) && (tableMode || ti >= 0 || target != null || dotted == n));
            }
        };
        final Runnable reparse = new Runnable() {
            public void run() {
                updating[0] = true;
                List<String[]> rows = splitCells(ta.getText());
                holder.set(0, rows);
                int width = 0;
                for (String[] r : rows) {
                    width = Math.max(width, r.length);
                }
                String[] heads = new String[width];
                for (int j = 0; j < width; j++) {
                    heads[j] = (j + 1) + "\uc5f4";
                }
                pm.setColumnIdentifiers(heads);
                pm.setRowCount(0);
                for (int i = 0; i < rows.size() && i < 200; i++) {
                    pm.addRow(rows.get(i));
                }
                tableCb.removeAllItems();
                colCb.removeAllItems();
                descCb.removeAllItems();
                tableCb.addItem(target != null ? "(\uc5c6\uc74c: \uc120\ud0dd\ud55c \ud14c\uc774\ube14 " + target.name + " \uc5d0 \ub123\uae30)" : "(\uc5c6\uc74c)");
                descCb.addItem("(\uc5c6\uc74c)");
                for (int j = 0; j < width; j++) {
                    tableCb.addItem(heads[j]);
                    colCb.addItem(heads[j]);
                    descCb.addItem(heads[j]);
                }
                Guess g = pasteGuess(rows, tableMode, forceTableCol);
                if (width > 0) {
                    tableCb.setSelectedIndex(g.table + 1);
                    colCb.setSelectedIndex(Math.min(g.col, width - 1));
                    descCb.setSelectedIndex(g.desc + 1);
                }
                headerCk.setSelected(g.header);
                updating[0] = false;
                preview.run();
            }
        };
        ta.getDocument().addDocumentListener(new DocumentListener() {
            public void insertUpdate(DocumentEvent e) {
                javax.swing.SwingUtilities.invokeLater(reparse);
            }

            public void removeUpdate(DocumentEvent e) {
                javax.swing.SwingUtilities.invokeLater(reparse);
            }

            public void changedUpdate(DocumentEvent e) {
            }
        });
        ActionListener onCombo = new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                if (!updating[0]) {
                    preview.run();
                }
            }
        };
        tableCb.addActionListener(onCombo);
        colCb.addActionListener(onCombo);
        descCb.addActionListener(onCombo);
        headerCk.addActionListener(onCombo);

        JPanel top = new JPanel(new BorderLayout(4, 4));
        top.setBorder(BorderFactory.createEmptyBorder(6, 8, 0, 8));
        top.add(dbGuide(tableMode), BorderLayout.NORTH);
        JPanel pasteBox = new JPanel(new BorderLayout(2, 2));
        pasteBox.add(new JLabel("3) \uc5ec\uae30\uc5d0 Ctrl+V \ub85c \ubd99\uc5ec\ub123\uc73c\uc138\uc694. \uc5d1\uc140\u00b7\uba85\uc138\uc11c\uc5d0\uc11c \ubcf5\uc0ac\ud55c \uc5ec\ub7ec \uc904\ub3c4 \ub429\ub2c8\ub2e4(\ud0ed\u00b7\uc27c\ud45c\u00b7\uacf5\ubc31 \uad6c\ubd84). "
                + "\uc5f4 \uc9c0\uc815\uc740 \uc790\ub3d9\uc73c\ub85c \ucd94\uce21\ud558\uace0, \ub9e8 \uc544\ub798\uc5d0\uc11c \ubc14\uafc0 \uc218 \uc788\uc2b5\ub2c8\ub2e4."), BorderLayout.NORTH);
        pasteBox.add(new JScrollPane(ta), BorderLayout.CENTER);
        top.add(pasteBox, BorderLayout.CENTER);
        pd.add(top, BorderLayout.NORTH);
        JScrollPane psp = new JScrollPane(pt);
        psp.setPreferredSize(new Dimension(700, 200));
        psp.setBorder(BorderFactory.createTitledBorder("\ubbf8\ub9ac\ubcf4\uae30"));
        pd.add(psp, BorderLayout.CENTER);

        JPanel bottom = new JPanel(new BorderLayout());
        JPanel opts = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 4));
        if (!tableMode) {
            opts.add(new JLabel("\ud14c\uc774\ube14\uba85 \uc5f4:"));
            opts.add(tableCb);
        }
        opts.add(new JLabel(tableMode ? "\ud14c\uc774\ube14\uba85 \uc5f4:" : "\uceec\ub7fc\uba85 \uc5f4:"));
        opts.add(colCb);
        opts.add(new JLabel(tableMode ? "\ud14c\uc774\ube14 \uc124\uba85 \uc5f4:" : "\uc124\uba85 \uc5f4:"));
        opts.add(descCb);
        opts.add(headerCk);
        bottom.add(opts, BorderLayout.NORTH);
        info.setBorder(BorderFactory.createEmptyBorder(0, 8, 0, 8));
        bottom.add(info, BorderLayout.CENTER);
        JPanel bb = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 6));
        JButton cancel = new JButton("\ucde8\uc18c");
        cancel.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                pd.dispose();
            }
        });
        ok.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                Guess g = new Guess();
                g.table = tableMode ? -1 : tableCb.getSelectedIndex() - 1;
                g.col = colCb.getSelectedIndex();
                g.desc = descCb.getSelectedIndex() - 1;
                g.header = headerCk.isSelected();
                int[] c = apply(holder.get(0), g, tableMode, target);
                pd.dispose();
                Tbl sel = target;
                if (tableMode && !tables.isEmpty() && sel == null) {
                    sel = tables.get(0);
                }
                refreshAll(sel);
                status.setText(pasteDoneText(c));
            }
        });
        bb.add(ok);
        bb.add(cancel);
        bottom.add(bb, BorderLayout.EAST);
        pd.add(bottom, BorderLayout.SOUTH);
        pd.getRootPane().setDefaultButton(ok);

        SqlMateGui.Look.style(pd.getRootPane());
        reparse.run();
        pd.pack();
        pd.setLocationRelativeTo(dlg);
        pd.setVisible(true);
    }
}
