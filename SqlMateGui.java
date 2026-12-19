import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Rectangle;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.datatransfer.Transferable;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.ArrayList;
import java.util.List;
import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JTable;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTabbedPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.JTextPane;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.text.AttributeSet;
import javax.swing.text.JTextComponent;
import javax.swing.text.SimpleAttributeSet;
import javax.swing.text.StyleConstants;
import javax.swing.text.StyledDocument;
import javax.swing.undo.CannotRedoException;
import javax.swing.undo.CannotUndoException;
import javax.swing.undo.UndoManager;

/**
 * 텍스트 붙여넣기 → 변환 → 결과 보기 방식의 데스크톱 창 (JDK 1.8 Swing, 표준 API 전용)
 *
 * - 위쪽 입력칸에 SQL(또는 iBatis XML)을 붙여넣고 [변환] 버튼(또는 Ctrl+Enter)을 누르면
 *   아래쪽 결과칸에 정렬 결과와 오류/추적 결과가 나옵니다.
 * - 명세 파일(선택), 추적 컬럼(쉼표로 여러 개) 입력을 켤 수 있습니다.
 * - 외부 라이브러리 없이 javac 로 컴파일되고, 폐쇄망에서 동작합니다.
 *
 * 컴파일: javac -encoding UTF-8 -d classes *.java
 * 실행  : java -cp classes SqlMateGui
 *
 * 처리 로직은 SqlMateEngine.process 에 있습니다 (명령줄 실행은 지원하지 않습니다).
 */
public class SqlMateGui extends JFrame {

    // 입력/결과 창은 구문 색상을 입히기 위해 JTextPane 을 쓰고, 긴 줄이 접히지 않도록 가로 줄바꿈을 끈다.
    private final JTextPane input = new JTextPane() {
        public boolean getScrollableTracksViewportWidth() {
            // 내용이 창보다 좁으면 창 너비에 맞춰 흰 바탕을 끝까지 채우고, 넓으면 가로 스크롤
            java.awt.Container p = getParent();
            return p instanceof javax.swing.JViewport && getUI().getPreferredSize(this).width < p.getWidth();
        }
    };
    private final JTextPane logArea = new InfoText.Pane();   // 로그(입력 유형·오류·경고·검증 상태·추적)
    private final JTextPane output = new JTextPane() {    // 포매팅 결과(정렬된 쿼리)
        protected javax.swing.text.EditorKit createDefaultEditorKit() {
            return new Fold.Kit(); // 서브쿼리·CASE·동적 태그 접기
        }

        public boolean getScrollableTracksViewportWidth() {
            // 내용이 창보다 좁으면 창 너비에 맞춰 흰 바탕을 끝까지 채우고, 넓으면 가로 스크롤
            java.awt.Container p = getParent();
            return p instanceof javax.swing.JViewport && getUI().getPreferredSize(this).width < p.getWidth();
        }
    };
    private final JTextField traceField = new JTextField();
    // 구조·조인 분석 (로그 옆 탭). 줄을 클릭하면 결과 창의 해당 행으로 이동한다.
    private final JTextPane analysisArea = new InfoText.Pane();
    /** 컬럼 추적 탭: 추적한 컬럼에 영향을 주는 부분만 남긴 축약 쿼리 */
    private final JTextPane traceArea = new InfoText.Pane();
    private final JTabbedPane logTabs = new JTabbedPane();
    /** 정렬·주석 설정 (정렬·주석 설정창에서 바꾼다) */
    private FormatSettings settings = new FormatSettings();
    private final JLabel settingsSummary = new JLabel();
    private final javax.swing.JTree skeletonTree = new javax.swing.JTree(new javax.swing.tree.DefaultMutableTreeNode(""));
    /** 쿼리 트리를 추적 컬럼 관련 부분(축약 쿼리와 같은 범위)만 보일지. 추적 컬럼이 있을 때만 켤 수 있다 */
    private SqlAnalyzer.Result skeletonAll;
    private SqlAnalyzer.Node skeletonTrace;
    private Look.Segmented skeletonSeg;   // [ 전체 구조 | 경로 강조 | 추적 경로만 ]
    private final JLabel skeletonNote = new JLabel();
    private final JLabel skeletonHead = new JLabel();
    private static String skeletonHeadHint() {
        return "<html><b>\ucffc\ub9ac \ud2b8\ub9ac</b>&nbsp;&nbsp;<span style='color:" + Look.hex("#6B7280") + "'>\u25b6 \ud3bc\uce58\uae30/\uc811\uae30 \u00b7 \ub9c8\ub514 \ud074\ub9ad \u2192 \uacb0\uacfc \uc704\uce58</span></html>";
    }
    /** 0 전체 구조, 1 경로 강조, 2 추적 경로만 */
    private int skeletonMode;
    private int skeletonModeWant = 2; // 사용자가 마지막에 고른 칸 (추적 컬럼이 비면 전체 구조로 두었다가 다시 돌린다)
    private java.util.Set<String> skeletonKeep = new java.util.HashSet<String>();   // 경로 강조: 경로에 드는 마디 (위치 열쇠)
    private java.util.Map<String, java.util.Set<String>> skeletonKeepCols = new java.util.HashMap<String, java.util.Set<String>>(); // 그 SELECT 의 경로 컬럼
    private List<SqlAnalyzer.Line> analysisLines = new ArrayList<SqlAnalyzer.Line>();
    /** 결과 창이 전체 정렬 결과를 보여 주는 중인지 (축약 쿼리·원문일 때는 행 이동을 하지 않는다) */
    private boolean outputIsFormatted;
    /** 결과 칸이 오류 때문에 원문을 보여 주는 중인지 ([결과 복사]를 막는다) */
    private boolean outputHasErrors;
    /** 결과 칸 테두리 (제목을 상황에 따라 바꾼다) */
    private JLabel resHead;
    /** 마지막 정렬 결과 (검증 통과일 때만). 압축 보기는 이 글을 줄여 보여 준다 */
    private String formattedText;
    /** 결과 칸 보기: false 정렬, true 압축 (공백 줄이고 줄당 compressChars 글자 이하) */
    private boolean compressView;
    private int compressChars = SqlMateEngine.Compressor.DEFAULT_CHARS;
    private Look.Segmented viewSeg;            // [ 정렬 | 압축 ]
    private final JTextField charsField = new JTextField(String.valueOf(SqlMateEngine.Compressor.DEFAULT_CHARS), 4);
    private final JLabel charsHead = new JLabel("\uc904\ub2f9");
    private final JLabel charsTail = new JLabel("\uae00\uc790");
    private JPanel resPanel;
    private JPanel inPanel;
    private JSplitPane outSplit;
    private JSplitPane mainSplit;
    /** 아래 탭이 접혀 탭 이름 줄만 보이는지 */
    private boolean bottomFolded;
    private boolean justSelected;
    private int bottomOpenLoc = -1;
    private boolean inputFolded;
    private int inputOpenLoc = -1;
    private JButton inputFoldBtn;
    private JPanel inputStrip;
    /** 고를 수 있는 추적 컬럼 (마지막 변환의 결과 컬럼) */
    private final List<String> outputColumns = new ArrayList<String>();
    private JButton pickBtn;
    /** 결과 칸의 테이블 별칭 → 정의 위치 (클릭 이동) */
    private List<SqlMateEngine.AliasLinks.Link> aliasLinks = new ArrayList<SqlMateEngine.AliasLinks.Link>();
    private SqlMateEngine.AliasLinks.Link hoverLink;
    private Object hoverTag;
    private final List<Object> hoverMarks = new ArrayList<Object>(); // 같은 별칭 정의·쓰임 칠하기
    private Object flashTag;
    private final java.util.ArrayDeque<int[]> jumpBack = new java.util.ArrayDeque<int[]>();
    private JDialog pickDialog;
    private JLabel traceHint;
    private boolean syncingPicks;
    static final String RES_TITLE = "\uD3EC\uB9E4\uD305 \uACB0\uACFC (\uC815\uB82C\uB41C \uCFFC\uB9AC)";
    static final String RES_TITLE_ERROR = "\uC6D0\uBB38 (\uC624\uB958\uAC00 \uC788\uC5B4 \uC815\uB82C\uD558\uC9C0 \uC54A\uC74C)";
    static final String RES_TITLE_ORIGINAL = "\uC6D0\uBB38 (\uC815\uB82C \uC804\uD6C4\uAC00 \uB2EC\uB77C \uC6D0\uBCF8 \uC720\uC9C0)";
    /** 명세 자동 저장 (바뀐 뒤 0.5초, 연달아 고치면 한 번만) */
    private javax.swing.Timer specSaveTimer;
    /** 시작할 때 명세를 불러오지 못했으면 자동 저장으로 파일을 덮어쓰지 않는다 */
    private boolean specLoadFailed;
    private final JLabel status = new JLabel(" ");
    /** 상태 줄 오른쪽: 결과 줄 수 · 걸린 시간 */
    private final JLabel statusInfo = new JLabel();
    /** 상태 줄 기본 글자색 (처음 setStatus 때 기억) */
    private Color statusFg;
    /** 마지막으로 변환한 입력 (변환 전·[지우기] 뒤에는 null). 입력이 이것과 다르면 결과 칸은 지난 결과다. */
    private String lastRunInput;
    /** 입력이 바뀌기 직전의 상태 줄 문구·색 (입력을 되돌려 같아지면 복원) */
    private String runStatusText;
    private Color runStatusColor;
    private boolean staleShown;
    private final InputUndo undo = new InputUndo();

    /**
     * 입력 칸 되돌리기 기록. 구문 색칠(속성 변경)은 기록하지 않고 글자 넣기·지우기만 남긴다.
     * 문서가 남긴 기록(DefaultDocumentEvent)을 그대로 되풀이하면 그사이 색칠로 나뉜 글자 구조와 어긋나
     * 화면 예외가 나므로, '어느 위치에서 어떤 글을 빼고 넣었나'만 기억했다가 새로 지우고 넣는다.
     * group() 안에서 생긴 기록은 한 묶음으로 남겨 Ctrl+Z 한 번에 되돌린다([붙여넣기] 전체 교체).
     */
    static final class InputUndo extends UndoManager {
        private javax.swing.undo.CompoundEdit grp;
        /** 바로 앞 문서 내용 (지운 글을 알아내는 데 씀) */
        private String shadow = "";
        /** 되돌리기·다시 하기로 문서를 고치는 중이면 기록하지 않음 */
        private boolean replaying;

        void attach(javax.swing.text.Document d) {
            shadow = textOf(d);
            d.addUndoableEditListener(this);
        }

        public void undoableEditHappened(javax.swing.event.UndoableEditEvent e) {
            if (!(e.getEdit() instanceof javax.swing.event.DocumentEvent)) {
                return;
            }
            javax.swing.event.DocumentEvent de = (javax.swing.event.DocumentEvent) e.getEdit();
            javax.swing.event.DocumentEvent.EventType t = de.getType();
            if (t == javax.swing.event.DocumentEvent.EventType.CHANGE) {
                return; // 색칠
            }
            String before = shadow;
            String now = textOf(de.getDocument());
            shadow = now;
            if (replaying) {
                return;
            }
            int off = de.getOffset();
            int len = de.getLength();
            TextEdit te = t == javax.swing.event.DocumentEvent.EventType.INSERT
                    ? new TextEdit(de.getDocument(), off, "", now.substring(off, off + len))
                    : new TextEdit(de.getDocument(), off, before.substring(off, off + len), "");
            if (grp != null) {
                grp.addEdit(te);
            } else {
                addEdit(te);
            }
        }

        private static String textOf(javax.swing.text.Document d) {
            try {
                return d.getText(0, d.getLength());
            } catch (javax.swing.text.BadLocationException x) {
                return "";
            }
        }

        /** off 위치에서 removed 를 지우고 inserted 를 넣은 기록 */
        private final class TextEdit extends javax.swing.undo.AbstractUndoableEdit {
            private final javax.swing.text.Document doc;
            private final int off;
            private final String removed;
            private final String inserted;

            TextEdit(javax.swing.text.Document doc, int off, String removed, String inserted) {
                this.doc = doc;
                this.off = off;
                this.removed = removed;
                this.inserted = inserted;
            }

            public void undo() {
                super.undo();
                replay(inserted, removed);
            }

            public void redo() {
                super.redo();
                replay(removed, inserted);
            }

            private void replay(String out, String in) {
                replaying = true;
                try {
                    if (out.length() > 0) {
                        doc.remove(off, out.length());
                    }
                    if (in.length() > 0) {
                        doc.insertString(off, in, null);
                    }
                } catch (javax.swing.text.BadLocationException x) {
                    throw new CannotUndoException();
                } finally {
                    replaying = false;
                }
            }
        }

        void group(Runnable r) {
            javax.swing.undo.CompoundEdit g = new javax.swing.undo.CompoundEdit();
            grp = g;
            try {
                r.run();
            } finally {
                grp = null;
                g.end();
                if (g.canUndo()) {
                    addEdit(g);
                }
            }
        }
    }
    // 테이블 명세 편집기: 테이블을 먼저 등록하고 그 테이블의 컬럼 명세를 적는 2단 구조
    private final SpecEditor specEditor;

    public SqlMateGui() {
        super("SqlMate - Oracle SQL \uD3EC\uB9E4\uD130");
        setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
        setLayout(new BorderLayout(0, 0));
        getContentPane().setBackground(Look.BG);

        // 저장해 둔 설정(정렬·주석·화면 모드)을 읽는다. 없으면 기본값
        settings = FormatSettings.load(FormatSettings.file());
        specEditor = new SpecEditor(this, input);
        // 저장해 둔 테이블 명세를 먼저 복원한다(버튼 라벨의 건수가 바로 맞도록).
        loadSpecFromDisk();
        // 창을 닫을 때, 그리고 JVM 종료 시 명세를 저장한다.
        addWindowListener(new WindowAdapter() {
            public void windowClosing(WindowEvent e) {
                saveSpecToDisk();
            }
        });
        Runtime.getRuntime().addShutdownHook(new Thread(new Runnable() {
            public void run() {
                saveSpecToDisk();
            }
        }));

        Font mono = Look.mono(13);
        input.setFont(mono);
        logArea.setFont(mono);
        analysisArea.setFont(mono);
        analysisArea.setEditable(false);
        analysisArea.setBorder(BorderFactory.createEmptyBorder(4, 6, 4, 6));
        analysisArea.setToolTipText("\uC904\uC744 \uD074\uB9AD\uD558\uBA74 \uD3EC\uB9E4\uD305 \uACB0\uACFC\uC758 \uD574\uB2F9 \uC704\uCE58\uB85C \uC774\uB3D9\uD569\uB2C8\uB2E4.");
        installAnalysisJump();
        output.setFont(mono);
        logArea.setEditable(false);
        logArea.setToolTipText("\uc624\ub958\u00b7\uacbd\uace0 \uc904\uc744 \ud074\ub9ad\ud558\uba74 \uc785\ub825 \uce78\uc758 \uadf8 \uc704\uce58\ub85c \uc774\ub3d9\ud569\ub2c8\ub2e4.");
        installLogJump();
        output.setEditable(false);
        Fold.install(output);
        Fold.install(bindResult);
        input.setBorder(BorderFactory.createEmptyBorder(4, 6, 4, 6));
        logArea.setBorder(BorderFactory.createEmptyBorder(4, 6, 4, 6));
        output.setBorder(BorderFactory.createEmptyBorder(4, 6, 4, 6));

        add(buildOptions(), BorderLayout.NORTH);

        // 왼쪽: 입력 / 오른쪽: 위 결과 + 아래 로그·분석 탭
        JPanel inPanel = titled("\uC785\uB825 (SQL \uB610\uB294 iBatis XML)", input, true);
        JPanel logPanel = titled("\uB85C\uADF8 (\uC720\uD615\u00B7\uC624\uB958\u00B7\uACBD\uACE0\u00B7\uAC80\uC99D\u00B7\uCD94\uC801)", logArea);
        JPanel anaPanel = titled("\uAD6C\uC870 \uAC1C\uC694 \u00B7 \uC870\uC778 \uC694\uC57D \u00B7 \uC870\uC778 \uC704\uD5D8 (\uC904 \uD074\uB9AD \u2192 \uACB0\uACFC \uC704\uCE58\uB85C \uC774\uB3D9)", analysisArea);
        logTabs.addTab("\uB85C\uADF8", logPanel);
        logTabs.addTab(ANALYSIS_TAB, anaPanel);
        logTabs.addTab("\ucffc\ub9ac \ud2b8\ub9ac", buildSkeletonPanel(mono));
        traceArea.setFont(mono);
        traceArea.setBorder(BorderFactory.createEmptyBorder(4, 6, 4, 6));
        JPanel tracePanel = new JPanel(new BorderLayout(0, 0));
        JPanel traceBar = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 4));
        traceBar.setBackground(Look.tone(Color.WHITE));
        JLabel traceLabel = new JLabel("\ucd94\uc801 \uceec\ub7fc");
        traceLabel.setForeground(Look.TEXT);
        traceBar.add(traceLabel);
        traceField.setPreferredSize(new Dimension(220, 28));
        traceField.setToolTipText("\uac12\uc774 \uc5b4\ub514\uc11c \uc624\ub294\uc9c0 \ub530\ub77c\uac08 \uceec\ub7fc (\uc5ec\ub7ec \uac1c\uba74 \uc27c\ud45c). Enter \ub85c \ubcc0\ud658");
        traceField.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(Look.LINE),
                BorderFactory.createEmptyBorder(2, 6, 2, 6)));
        traceBar.add(traceField);
        JButton traceRun = new Look.FlatButton("\ucd94\uc801", Look.icon("run", Look.ACCENT), false);
        traceRun.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                run();
            }
        });
        pickBtn = new Look.FlatButton("\ubaa9\ub85d\uc5d0\uc11c \uace0\ub974\uae30\u2026", Look.icon("spec", Look.TEXT), false);
        pickBtn.setToolTipText("\ubcc0\ud658\ud55c \ucffc\ub9ac\uc758 \uacb0\uacfc \uceec\ub7fc \ubaa9\ub85d\uc5d0\uc11c \ucc3e\uc544 \uccb4\ud06c\ud574 \uace0\ub985\ub2c8\ub2e4.");
        pickBtn.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                openPicker();
            }
        });
        traceBar.add(pickBtn);
        traceBar.add(traceRun);
        traceHint = new JLabel(" ");
        traceHint.setForeground(Look.MUTED);
        traceBar.add(traceHint);
        setOutputColumns(new ArrayList<String>());
        tracePanel.add(traceBar, BorderLayout.NORTH);
        tracePanel.add(titled("\uceec\ub7fc \ucd94\uc801 \ucd95\uc57d \ucffc\ub9ac (\ucd94\uc801 \uceec\ub7fc\uc5d0 \uc601\ud5a5\uc744 \uc8fc\ub294 \ubd80\ubd84\ub9cc \ub0a8\uae34 \ucffc\ub9ac)", traceArea, true), BorderLayout.CENTER);
        logTabs.addTab(TRACE_TAB, tracePanel);
        logTabs.addTab(BIND_TAB, buildBindPanel(mono));
        setTraceExtracts(null);
        resPanel = titled(RES_TITLE, output, true);
        resHead = (JLabel) resPanel.getClientProperty("head");
        addViewBar(resPanel);
        resPanel.add(buildFindBar(), BorderLayout.SOUTH);

        outSplit = new JSplitPane(JSplitPane.VERTICAL_SPLIT, resPanel, logTabs);
        outSplit.setResizeWeight(0.72);
        logTabs.setUI(new Look.FlatTabsUI());
        logTabs.setBackground(Look.tone(Color.WHITE));
        logTabs.setMinimumSize(new Dimension(100, 0));
        resPanel.setMinimumSize(new Dimension(100, 80));
        installBottomFold();
        installTracePopup();
        installAliasJump();
        outSplit.setContinuousLayout(true);

        this.inPanel = inPanel;
        addFoldButton(inPanel);
        mainSplit = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, inPanel, outSplit);
        JSplitPane split = mainSplit;
        split.setResizeWeight(0.45);
        split.setContinuousLayout(true);
        split.setBorder(BorderFactory.createEmptyBorder(8, 8, 4, 8));
        split.setBackground(Look.BG);
        outSplit.setBorder(BorderFactory.createEmptyBorder());
        split.setDividerSize(8);
        outSplit.setDividerSize(8);
        add(split, BorderLayout.CENTER);

        // 상태 줄: 왼쪽 ✓/✕/! 표시와 안내, 오른쪽 결과 줄 수·걸린 시간과 지금 설정
        status.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, 12));
        status.setIconTextGap(6);
        statusInfo.setForeground(Look.MUTED);
        settingsSummary.setForeground(Look.MUTED);
        settingsSummary.setFont(Look.ui(Font.PLAIN, 11));
        statusInfo.setFont(Look.ui(Font.PLAIN, 11));
        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 10, 0));
        right.setOpaque(false);
        right.add(statusInfo);
        right.add(settingsSummary);
        JPanel bar = new JPanel(new BorderLayout());
        bar.setBackground(Look.tone(Color.WHITE));
        bar.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(1, 0, 0, 0, Look.LINE),
                BorderFactory.createEmptyBorder(5, 10, 5, 8)));
        bar.add(status, BorderLayout.CENTER);
        bar.add(right, BorderLayout.EAST);
        add(bar, BorderLayout.SOUTH);

        // Ctrl+Enter 로 변환 (창 어디에 커서가 있어도). 추적 컬럼 칸에서는 Enter 만 눌러도 변환
        javax.swing.AbstractAction runAction = new javax.swing.AbstractAction() {
            public void actionPerformed(ActionEvent e) {
                run();
            }
        };
        KeyStroke ctrlEnter = KeyStroke.getKeyStroke("control ENTER");
        getRootPane().getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(ctrlEnter, "run");
        getRootPane().getActionMap().put("run", runAction);
        input.getInputMap(JComponent.WHEN_FOCUSED).put(ctrlEnter, "run");
        input.getActionMap().put("run", runAction);
        traceField.addActionListener(runAction);

        // 입력칸 실행 취소/다시 실행 (Ctrl+Z / Ctrl+Y)
        undo.attach(input.getDocument());
        input.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke("control Z"), "undo");
        input.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke("control Y"), "redo");
        input.getActionMap().put("undo", new javax.swing.AbstractAction() {
            public void actionPerformed(ActionEvent e) {
                try {
                    if (undo.canUndo()) {
                        undo.undo();
                    }
                } catch (CannotUndoException ignore) {
                    // 되돌릴 것이 없으면 무시
                }
            }
        });
        input.getActionMap().put("redo", new javax.swing.AbstractAction() {
            public void actionPerformed(ActionEvent e) {
                try {
                    if (undo.canRedo()) {
                        undo.redo();
                    }
                } catch (CannotRedoException ignore) {
                    // 다시 실행할 것이 없으면 무시
                }
            }
        });

        // 입력 창: 타이핑할 때마다 구문 색상을 다시 입힌다(변경 알림 안에서 바로 바꾸면 예외가 나므로 invokeLater 로 미룸).
        input.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            public void insertUpdate(javax.swing.event.DocumentEvent e) {
                scheduleRecolor();
                checkStale();
            }

            public void removeUpdate(javax.swing.event.DocumentEvent e) {
                scheduleRecolor();
                checkStale();
            }

            public void changedUpdate(javax.swing.event.DocumentEvent e) {
                // 속성(색)만 바뀐 경우이므로 다시 칠하지 않는다(무한 루프 방지).
            }
        });

        input.setText("select a.emp_id,a.emp_nm,b.dept_nm from emp a,dept b "
                + "where a.dept_id=b.dept_id and a.use_yn='Y'");
        SqlSyntax.recolor(input);
        undo.discardAllEdits(); // 처음 창에서 Ctrl+Z 로 예시 쿼리가 지워지지 않게
        // 화면이 허락하는 만큼 크게(기본 1600x1000, 작업 표시줄을 뺀 화면의 92% 이내)
        java.awt.Rectangle scr = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        int w = Math.min(1600, (int) (scr.width * 0.92));
        int h = Math.min(1000, (int) (scr.height * 0.92));
        setPreferredSize(new Dimension(Math.max(w, 900), Math.max(h, 600)));
        pack();
        setLocationRelativeTo(null);

        // 글자 크기: 코드 칸에서 Ctrl+휠, 어디서나 Ctrl+= / Ctrl+- / Ctrl+0(기본 크기)
        installZoom(input);
        installZoom(output);
        installZoom(logArea);
        installZoom(analysisArea);
        installZoom(traceArea);
        installZoom(skeletonTree);
        installZoom(bindResult);
        bindKey("control F", "find", new Runnable() {
            public void run() {
                openFind();
            }
        });
        Runnable bigger = new Runnable() {
            public void run() {
                setCodeFontSize(codeFontSize + 1, true);
            }
        };
        Runnable smaller = new Runnable() {
            public void run() {
                setCodeFontSize(codeFontSize - 1, true);
            }
        };
        Runnable reset = new Runnable() {
            public void run() {
                setCodeFontSize(CODE_FONT_DEFAULT, true);
            }
        };
        bindKey("control EQUALS", "zoomIn", bigger);
        bindKey("control shift EQUALS", "zoomIn2", bigger);
        bindKey("control ADD", "zoomIn3", bigger);
        bindKey("control MINUS", "zoomOut", smaller);
        bindKey("control SUBTRACT", "zoomOut2", smaller);
        bindKey("control 0", "zoomReset", reset);
        bindKey("control NUMPAD0", "zoomReset2", reset);
        // 결과가 바뀌면 찾기 표시도 새로
        output.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            public void insertUpdate(javax.swing.event.DocumentEvent e) {
                later();
            }

            public void removeUpdate(javax.swing.event.DocumentEvent e) {
                later();
            }

            public void changedUpdate(javax.swing.event.DocumentEvent e) {
            }

            private void later() {
                if (findBar.isVisible()) {
                    SwingUtilities.invokeLater(new Runnable() {
                        public void run() {
                            refreshFind(false);
                        }
                    });
                }
            }
        });
        // 저장해 둔 화면 모드가 다크면 다 만든 뒤 한 번에 바꾼다
        if (settings.dark) {
            Look.setDark(true);
        }
    }

    private void bindKey(String key, String name, final Runnable r) {
        getRootPane().getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(KeyStroke.getKeyStroke(key), name);
        getRootPane().getActionMap().put(name, new javax.swing.AbstractAction() {
            public void actionPerformed(ActionEvent e) {
                r.run();
            }
        });
    }

    // ---- 글자 크기 (Ctrl+휠, Ctrl+=/-, Ctrl+0) ----

    static final int CODE_FONT_DEFAULT = 13, CODE_FONT_MIN = 9, CODE_FONT_MAX = 32;
    private int codeFontSize = CODE_FONT_DEFAULT;
    private final List<JComponent> codePanes = new ArrayList<JComponent>();
    private javax.swing.Timer zoomTipTimer;

    /** 코드 칸(입력·결과·로그·분석·추적·트리)의 글자 크기를 함께 바꾼다 */
    private void setCodeFontSize(int size, boolean tell) {
        size = Math.max(CODE_FONT_MIN, Math.min(CODE_FONT_MAX, size));
        codeFontSize = size;
        Font f = Look.mono(size);
        for (JComponent c : codePanes) {
            c.setFont(f);
            c.revalidate();
            c.repaint();
            java.awt.Container sp = SwingUtilities.getAncestorOfClass(JScrollPane.class, c);
            if (sp != null) {
                JScrollPane s = (JScrollPane) sp;
                if (s.getRowHeader() != null && s.getRowHeader().getView() != null) {
                    s.getRowHeader().getView().revalidate();
                    s.getRowHeader().getView().repaint();
                }
                s.getVerticalScrollBar().setUnitIncrement(Math.max(16, size + 4));
            }
        }
        if (tell) {
            if (zoomTipTimer == null) {
                zoomTipTimer = new javax.swing.Timer(1500, new ActionListener() {
                    public void actionPerformed(ActionEvent e) {
                        statusInfo.setText(lastStatusInfo);
                    }
                });
                zoomTipTimer.setRepeats(false);
            }
            if (!zoomTipTimer.isRunning()) {
                lastStatusInfo = statusInfo.getText();
            }
            statusInfo.setText("\uAE00\uC790 \uD06C\uAE30 " + size + (size == CODE_FONT_DEFAULT ? " (\uAE30\uBCF8)" : ""));
            zoomTipTimer.restart();
        }
    }

    private String lastStatusInfo = "";

    /** Ctrl+휠이면 글자 크기를 바꾸고, 아니면 원래대로 스크롤 (휠 이벤트를 스크롤 창에 넘긴다) */
    private void installZoom(final JComponent c) {
        codePanes.add(c);
        c.addMouseWheelListener(new java.awt.event.MouseWheelListener() {
            public void mouseWheelMoved(java.awt.event.MouseWheelEvent e) {
                if (e.isControlDown()) {
                    if (e.getWheelRotation() != 0) {
                        setCodeFontSize(codeFontSize - Integer.signum(e.getWheelRotation()), true);
                    }
                    e.consume();
                    return;
                }
                java.awt.Container p = c.getParent();
                if (p != null) {
                    p.dispatchEvent(SwingUtilities.convertMouseEvent(c, e, p));
                }
            }
        });
    }

    // ---- 결과 칸 찾기 (Ctrl+F) ----

    private final JPanel findBar = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 4));
    private final JTextField findField = new JTextField(22);
    private final JLabel findCount = new JLabel();
    private final List<Object> findTags = new ArrayList<Object>();
    private final List<int[]> findHits = new ArrayList<int[]>();
    private int findCur = -1;
    private static final javax.swing.text.Highlighter.HighlightPainter FIND_ALL =
            new Look.TonePainter(Look.tone(new Color(255, 236, 130)));
    private static final javax.swing.text.Highlighter.HighlightPainter FIND_CUR =
            new Look.TonePainter(Look.tone(new Color(255, 170, 60)));

    private JPanel buildFindBar() {
        findBar.setBackground(Look.HEADER);
        findBar.setBorder(BorderFactory.createMatteBorder(1, 0, 0, 0, Look.LINE));
        JLabel l = new JLabel("\uCC3E\uAE30");
        l.setForeground(Look.MUTED);
        findField.setToolTipText("Enter: \uB2E4\uC74C, Shift+Enter: \uC774\uC804, Esc: \uB2EB\uAE30 (\uB300\uC18C\uBB38\uC790 \uAD6C\uBD84 \uC5C6\uC74C)");
        Look.FlatButton prev = new Look.FlatButton("\u25B2 \uC774\uC804", null, false);
        Look.FlatButton next = new Look.FlatButton("\u25BC \uB2E4\uC74C", null, false);
        Look.FlatButton close = new Look.FlatButton("\u2715", null, false);
        close.setToolTipText("\uCC3E\uAE30 \uB2EB\uAE30 (Esc)");
        findCount.setForeground(Look.MUTED);
        findBar.add(l);
        findBar.add(findField);
        findBar.add(prev);
        findBar.add(next);
        findBar.add(findCount);
        findBar.add(close);
        findBar.setVisible(false);
        findField.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            public void insertUpdate(javax.swing.event.DocumentEvent e) {
                refreshFind(true);
            }

            public void removeUpdate(javax.swing.event.DocumentEvent e) {
                refreshFind(true);
            }

            public void changedUpdate(javax.swing.event.DocumentEvent e) {
            }
        });
        findField.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                stepFind((e.getModifiers() & ActionEvent.SHIFT_MASK) != 0 ? -1 : 1);
            }
        });
        prev.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                stepFind(-1);
            }
        });
        next.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                stepFind(1);
            }
        });
        close.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                closeFind();
            }
        });
        findField.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke("shift ENTER"), "findPrev");
        findField.getActionMap().put("findPrev", new javax.swing.AbstractAction() {
            public void actionPerformed(ActionEvent e) {
                stepFind(-1);
            }
        });
        findField.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke("ESCAPE"), "findClose");
        findField.getActionMap().put("findClose", new javax.swing.AbstractAction() {
            public void actionPerformed(ActionEvent e) {
                closeFind();
            }
        });
        return findBar;
    }

    /** Ctrl+F: 찾기 줄을 열고, 결과 칸에서 골라 둔 글자가 있으면 그것으로 찾는다 */
    private void openFind() {
        String sel = output.getSelectedText();
        findBar.setVisible(true);
        resPanel.revalidate();
        if (sel != null && !sel.isEmpty() && sel.indexOf('\n') < 0) {
            findField.setText(sel);
        }
        findField.selectAll();
        findField.requestFocusInWindow();
        refreshFind(true);
    }

    private void closeFind() {
        clearFindMarks();
        findBar.setVisible(false);
        findCount.setText("");
        resPanel.revalidate();
        output.requestFocusInWindow();
    }

    private void clearFindMarks() {
        for (Object t : findTags) {
            output.getHighlighter().removeHighlight(t);
        }
        findTags.clear();
    }

    /** 결과 칸에서 찾는 글자를 모두 노란색으로. jump 이면 커서 뒤 첫 결과로 옮긴다 */
    private void refreshFind(boolean jump) {
        clearFindMarks();
        findHits.clear();
        findCur = -1;
        if (!findBar.isVisible()) {
            return;
        }
        String q = findField.getText();
        if (q.isEmpty()) {
            findCount.setText("");
            return;
        }
        String text;
        try {
            text = output.getDocument().getText(0, output.getDocument().getLength());
        } catch (javax.swing.text.BadLocationException e) {
            return;
        }
        String lt = text.toLowerCase(java.util.Locale.ROOT), lq = q.toLowerCase(java.util.Locale.ROOT);
        for (int i = lt.indexOf(lq); i >= 0 && findHits.size() < 5000; i = lt.indexOf(lq, i + Math.max(1, lq.length()))) {
            findHits.add(new int[]{i, i + q.length()});
        }
        if (findHits.isEmpty()) {
            findCount.setText("\uC5C6\uC74C");
            findCount.setForeground(Look.tone(STATUS_ERROR));
            findBar.revalidate();
            return;
        }
        findCount.setForeground(Look.MUTED);
        int caret = output.getSelectionStart();
        int pick = 0;
        for (int k = 0; k < findHits.size(); k++) {
            if (findHits.get(k)[0] >= caret) {
                pick = k;
                break;
            }
        }
        findCur = pick;
        paintFind(jump);
    }

    private void stepFind(int dir) {
        if (findHits.isEmpty()) {
            refreshFind(true);
            return;
        }
        findCur = (findCur + dir + findHits.size()) % findHits.size();
        paintFind(true);
    }

    private void paintFind(boolean jump) {
        clearFindMarks();
        try {
            for (int k = 0; k < findHits.size(); k++) {
                int[] h = findHits.get(k);
                findTags.add(output.getHighlighter().addHighlight(h[0], h[1], k == findCur ? FIND_CUR : FIND_ALL));
            }
            if (jump && findCur >= 0) {
                int[] h = findHits.get(findCur);
                output.setCaretPosition(h[0]);
                output.moveCaretPosition(h[0]);
                @SuppressWarnings("deprecation") // 1.8 에는 modelToView2D 가 없다
                Rectangle r = output.modelToView(h[0]);
                if (r != null) {
                    r.grow(0, r.height * 3);
                    output.scrollRectToVisible(r);
                }
            }
        } catch (javax.swing.text.BadLocationException ignore) {
            // 결과가 바뀌는 중이면 다음에
        }
        findCount.setText((findCur + 1) + " / " + findHits.size());
        findBar.revalidate();
    }

    // ---- 바인드 값 탭: 쿼리의 #x# · $x$ · :x 자리에 값을 넣어 바로 실행할 SQL 을 만든다 (포매팅 결과와는 따로) ----

    static final String BIND_TAB = "\uBC14\uC778\uB4DC \uAC12";
    /** 이름별로 적어 둔 값 (다시 변환해도 같은 이름이면 유지. 파일에 저장하지 않는다) */
    private final java.util.Map<String, String> bindValues = new java.util.HashMap<String, String>();
    private final List<String> bindNames = new ArrayList<String>();
    private javax.swing.JTable bindTable;
    private final JTextPane bindResult = new JTextPane() {
        protected javax.swing.text.EditorKit createDefaultEditorKit() {
            return new Fold.Kit();
        }

        public boolean getScrollableTracksViewportWidth() {
            return getParent() == null || getUI().getPreferredSize(this).width <= getParent().getSize().width;
        }
    };
    private final JLabel bindInfo = new JLabel();
    private String bindSource = "";

    private final javax.swing.table.AbstractTableModel bindModel = new javax.swing.table.AbstractTableModel() {
        public int getRowCount() {
            return bindNames.size();
        }

        public int getColumnCount() {
            return 2;
        }

        public String getColumnName(int c) {
            return c == 0 ? "\uC774\uB984" : "\uAC12";
        }

        public Object getValueAt(int r, int c) {
            String n = bindNames.get(r);
            if (c == 0) {
                return n;
            }
            String v = bindValues.get(n);
            return v == null ? "" : v;
        }

        public boolean isCellEditable(int r, int c) {
            return c == 1;
        }

        public void setValueAt(Object v, int r, int c) {
            bindValues.put(bindNames.get(r), v == null ? "" : v.toString());
        }
    };

    private javax.swing.table.TableRowSorter<javax.swing.table.AbstractTableModel> bindSorter;
    private SpecEditor.HintField bindFind;
    private javax.swing.JCheckBox bindEmptyOnly;
    private final JLabel bindCount = new JLabel(" ");

    /** 찾기 칸·빈 값만 으로 표를 거른다. 이름이나 값에 낱말(띄어 쓴 것)이 모두 들어 있으면 보인다 */
    private void applyBindFilter() {
        if (bindSorter == null) {
            return;
        }
        if (bindTable.isEditing()) {
            bindTable.getCellEditor().stopCellEditing();
        }
        String q = bindFind.getText().trim().toUpperCase(java.util.Locale.ROOT);
        final String[] words = q.isEmpty() ? new String[0] : q.split("\\s+");
        final boolean emptyOnly = bindEmptyOnly.isSelected();
        bindSorter.setRowFilter(words.length == 0 && !emptyOnly ? null
                : new javax.swing.RowFilter<javax.swing.table.AbstractTableModel, Integer>() {
                    public boolean include(Entry<? extends javax.swing.table.AbstractTableModel, ? extends Integer> en) {
                        String n = bindNames.get(en.getIdentifier());
                        String v = bindValues.get(n);
                        v = v == null ? "" : v;
                        if (emptyOnly && !v.isEmpty()) {
                            return false;
                        }
                        String hay = (n + "\n" + v).toUpperCase(java.util.Locale.ROOT);
                        for (String w : words) {
                            if (!hay.contains(w)) {
                                return false;
                            }
                        }
                        return true;
                    }
                });
        int all = bindNames.size();
        int shown = bindTable.getRowCount();
        bindCount.setText(all == 0 ? " " : shown == all ? all + "\uAC1C" : shown + " / " + all + "\uAC1C");
        bindCount.setForeground(all > 0 && shown == 0 ? STATUS_ERROR : Look.MUTED);
    }

    /** 보이는 줄 vr 의 값 칸을 바로 고치게 한다 (찾기 칸에서 Enter) */
    private void editBindRow(int vr) {
        if (vr < 0 || vr >= bindTable.getRowCount()) {
            return;
        }
        bindTable.changeSelection(vr, 1, false, false);
        bindTable.requestFocusInWindow();
        if (bindTable.editCellAt(vr, 1) && bindTable.getEditorComponent() != null) {
            bindTable.getEditorComponent().requestFocusInWindow();
        }
    }

    private JPanel buildBindPanel(Font mono) {
        bindTable = new javax.swing.JTable(bindModel);
        bindTable.setRowHeight(24);
        bindTable.putClientProperty("terminateEditOnFocusLost", Boolean.TRUE);
        bindTable.setSurrendersFocusOnKeystroke(true);
        bindTable.getColumnModel().getColumn(0).setPreferredWidth(110);
        bindTable.getColumnModel().getColumn(1).setPreferredWidth(170);
        bindSorter = new javax.swing.table.TableRowSorter<javax.swing.table.AbstractTableModel>(bindModel);
        bindSorter.setSortsOnUpdates(false);
        bindTable.setRowSorter(bindSorter);
        bindTable.getTableHeader().setReorderingAllowed(false);
        bindTable.setFillsViewportHeight(true);
        JScrollPane tsp = new JScrollPane(bindTable);
        tsp.setBorder(BorderFactory.createEmptyBorder());

        // ---- 표 위 찾기: 이름·값 일부로 거르기 (대소문자 무시, 띄어 쓴 낱말은 모두 포함) + 빈 값만
        bindFind = new SpecEditor.HintField("\uC774\uB984\u00B7\uAC12 \uCC3E\uAE30");
        bindFind.setToolTipText("\uC774\uB984\uC774\uB098 \uAC12\uC758 \uC77C\uBD80\uB97C \uC801\uC73C\uBA74 \uAC78\uB7EC \uBCF4\uC5EC \uC90D\uB2C8\uB2E4. \uB0B1\uB9D0\uC744 \uB744\uC5B4 \uC4F0\uBA74 \uBAA8\uB450 \uD3EC\uD568\uD55C \uAC83\uB9CC. Enter \uB294 \uCCAB \uC904 \uAC12 \uC785\uB825, \u2193 \uB294 \uD45C\uB85C, Esc \uB294 \uC9C0\uC6B0\uAE30.");
        bindFind.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(Look.LINE),
                BorderFactory.createEmptyBorder(3, 24, 3, 6)));
        bindFind.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            public void insertUpdate(javax.swing.event.DocumentEvent e) {
                applyBindFilter();
            }

            public void removeUpdate(javax.swing.event.DocumentEvent e) {
                applyBindFilter();
            }

            public void changedUpdate(javax.swing.event.DocumentEvent e) {
                applyBindFilter();
            }
        });
        bindFind.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                editBindRow(0);
            }
        });
        bindFind.getInputMap().put(javax.swing.KeyStroke.getKeyStroke("ESCAPE"), "bindFindClear");
        bindFind.getActionMap().put("bindFindClear", new javax.swing.AbstractAction() {
            public void actionPerformed(ActionEvent e) {
                bindFind.setText("");
            }
        });
        bindFind.getInputMap().put(javax.swing.KeyStroke.getKeyStroke("DOWN"), "bindFindDown");
        bindFind.getActionMap().put("bindFindDown", new javax.swing.AbstractAction() {
            public void actionPerformed(ActionEvent e) {
                if (bindTable.getRowCount() > 0) {
                    bindTable.changeSelection(0, 1, false, false);
                    bindTable.requestFocusInWindow();
                }
            }
        });
        bindEmptyOnly = new javax.swing.JCheckBox("\uBE48 \uAC12\uB9CC");
        bindEmptyOnly.setOpaque(false);
        bindEmptyOnly.setForeground(Look.TEXT);
        bindEmptyOnly.setToolTipText("\uC544\uC9C1 \uAC12\uC744 \uC801\uC9C0 \uC54A\uC740 \uC774\uB984\uB9CC \uBCF4\uC785\uB2C8\uB2E4. \uAC12\uC744 \uC801\uC740 \uC904\uC740 \uBC14\uB85C \uC0AC\uB77C\uC9C0\uC9C0 \uC54A\uACE0, \uB2E4\uC2DC \uAC70\uB97C \uB54C \uBE60\uC9D1\uB2C8\uB2E4.");
        bindEmptyOnly.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                applyBindFilter();
            }
        });
        bindCount.setForeground(Look.MUTED);
        JPanel findRow = new JPanel(new BorderLayout(6, 0));
        findRow.setBackground(Look.tone(Color.WHITE));
        findRow.setBorder(BorderFactory.createEmptyBorder(5, 6, 5, 10));
        findRow.add(bindFind, BorderLayout.CENTER);
        JPanel findRight = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
        findRight.setOpaque(false);
        findRight.add(bindEmptyOnly);
        findRight.add(bindCount);
        findRow.add(findRight, BorderLayout.EAST);
        JPanel left = new JPanel(new BorderLayout());
        left.setBorder(BorderFactory.createMatteBorder(0, 0, 0, 1, Look.LINE));
        left.add(findRow, BorderLayout.NORTH);
        left.add(tsp, BorderLayout.CENTER);
        left.setPreferredSize(new Dimension(360, 120));

        bindResult.setFont(mono);
        bindResult.setEditable(false);
        bindResult.setBorder(BorderFactory.createEmptyBorder(4, 6, 4, 6));
        JScrollPane rsp = new JScrollPane(bindResult);
        rsp.setBorder(BorderFactory.createEmptyBorder());
        rsp.setRowHeaderView(new LineGutter(bindResult)); // 줄 번호 + 접기 표시

        JSplitPane sp = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, left, rsp);
        sp.setBorder(BorderFactory.createEmptyBorder());
        sp.setDividerSize(6);
        sp.setResizeWeight(0.0);

        Look.FlatButton make = new Look.FlatButton("\uAC12 \uCC44\uC6B4 SQL \uB9CC\uB4E4\uAE30", Look.icon("run", Color.WHITE), true);
        Look.FlatButton copy = new Look.FlatButton("\uBCF5\uC0AC", Look.icon("copy", Look.TEXT), false);
        Look.FlatButton clear = new Look.FlatButton("\uAC12 \uC9C0\uC6B0\uAE30", Look.icon("clear", Look.TEXT), false);
        make.setToolTipText("\uD45C\uC758 \uAC12\uC73C\uB85C \uBC14\uC778\uB4DC \uBCC0\uC218\uB97C \uCC44\uC6B0\uACE0, \uAC12\uC774 \uC788\uB294 \uB3D9\uC801 \uD0DC\uADF8\uB9CC \uB0A8\uAE34 SQL \uC744 \uB9CC\uB4ED\uB2C8\uB2E4. \uC704\uC758 \uD3EC\uB9E4\uD305 \uACB0\uACFC\uB294 \uADF8\uB300\uB85C\uC785\uB2C8\uB2E4.");
        make.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                makeBound();
            }
        });
        copy.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                if (bindResult.getText().trim().isEmpty()) {
                    setStatus("\uBCF5\uC0AC\uD560 \uAC12 \uCC44\uC6B4 SQL \uC774 \uC5C6\uC2B5\uB2C8\uB2E4. [\uAC12 \uCC44\uC6B4 SQL \uB9CC\uB4E4\uAE30] \uB97C \uBA3C\uC800 \uB204\uB974\uC138\uC694.", STATUS_WARN);
                    return;
                }
                getToolkit().getSystemClipboard().setContents(new StringSelection(bindResult.getText()), null);
                setStatus("\uAC12 \uCC44\uC6B4 SQL \uC744 \uBCF5\uC0AC\uD588\uC2B5\uB2C8\uB2E4.", STATUS_OK);
            }
        });
        clear.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                if (bindTable.isEditing()) {
                    bindTable.getCellEditor().cancelCellEditing();
                }
                bindValues.clear();
                bindModel.fireTableDataChanged();
                bindResult.setText("");
                applyBindFilter();
            }
        });
        bindInfo.setForeground(Look.MUTED);
        JPanel bar = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 5));
        bar.setBackground(Look.tone(Color.WHITE));
        bar.setBorder(BorderFactory.createMatteBorder(0, 0, 1, 0, Look.LINE));
        bar.add(make);
        bar.add(copy);
        bar.add(clear);
        bar.add(bindInfo);

        JPanel panel = new JPanel(new BorderLayout());
        panel.setBorder(BorderFactory.createLineBorder(Look.LINE));
        panel.add(bar, BorderLayout.NORTH);
        panel.add(sp, BorderLayout.CENTER);
        setBindNames(new ArrayList<String>(), "");
        return panel;
    }

    /** 변환할 때마다 그 쿼리의 바인드 변수로 표를 다시 만든다 (같은 이름의 값은 유지) */
    private void setBindNames(List<String> names, String source) {
        if (bindTable != null && bindTable.isEditing()) {
            bindTable.getCellEditor().stopCellEditing();
        }
        bindSource = source;
        bindNames.clear();
        bindNames.addAll(names);
        bindModel.fireTableDataChanged();
        applyBindFilter();
        bindResult.setText("");
        int idx = -1;
        for (int i = 0; i < logTabs.getTabCount(); i++) {
            if (logTabs.getTitleAt(i).startsWith(BIND_TAB)) {
                idx = i;
            }
        }
        if (idx >= 0) {
            logTabs.setTitleAt(idx, names.isEmpty() ? BIND_TAB : BIND_TAB + " (" + names.size() + ")");
        }
        bindInfo.setText(names.isEmpty()
                ? (source.trim().isEmpty() ? "\uBCC0\uD658\uD558\uBA74 \uCFFC\uB9AC\uC758 #\uC774\uB984# \u00B7 $\uC774\uB984$ \u00B7 :\uC774\uB984 \uC774 \uC67C\uCABD \uD45C\uC5D0 \uB098\uC635\uB2C8\uB2E4." : "\uBC14\uC778\uB4DC \uBCC0\uC218 \uC5C6\uC74C")
                : "\uC22B\uC790\uB294 \uADF8\uB300\uB85C, \uAE00\uC790\uB294 '\u2026' \uB85C, \uBE44\uC6B0\uBA74 NULL. \uBAA9\uB85D(iterate)\uC740 1,2,3 \uCC98\uB7FC \uC27C\uD45C\uB85C.");
    }

    private void makeBound() {
        if (bindTable.isEditing()) {
            bindTable.getCellEditor().stopCellEditing();
        }
        if (bindSource.trim().isEmpty()) {
            setStatus("\uBA3C\uC800 \uCFFC\uB9AC\uB97C \uBCC0\uD658\uD558\uC138\uC694 (Ctrl+Enter).", STATUS_WARN);
            return;
        }
        try {
            // 결과 칸과 같은 설정(주석·등록한 설명·스키마·별칭표)으로 만든다
            settings.applyDefaults();
            SqlMateEngine.Binder.Result r = SqlMateEngine.Binder.fill(bindSource, bindValues, buildSpec(), settings.addSchema);
            StringBuilder sb = new StringBuilder();
            for (String n : r.notes) {
                sb.append("-- ").append(n).append('\n');
            }
            sb.append(r.sql);
            bindResult.setText(sb.toString());
            SqlSyntax.recolor(bindResult);
            bindResult.setCaretPosition(0);
            setStatus("\uAC12 \uCC44\uC6B4 SQL \uC744 \uB9CC\uB4E4\uC5C8\uC2B5\uB2C8\uB2E4. \uC704\uC758 \uD3EC\uB9E4\uD305 \uACB0\uACFC\uB294 \uADF8\uB300\uB85C\uC785\uB2C8\uB2E4.", STATUS_OK);
        } catch (RuntimeException ex) {
            bindResult.setText("");
            setStatus("\uAC12 \uCC44\uC6B4 SQL \uC744 \uB9CC\uB4E4\uC9C0 \uBABB\uD588\uC2B5\uB2C8\uB2E4: " + ex.getMessage(), STATUS_ERROR);
        }
    }

    private JPanel buildOptions() {
        // 한 줄 도구 막대: [▶ 변환] 붙여넣기 결과 복사 지우기 | 컬럼 설명 등록… 설정…
        JPanel p = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 8));
        p.setBackground(Look.tone(Color.WHITE));
        p.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(0, 0, 1, 0, Look.LINE),
                BorderFactory.createEmptyBorder(0, 4, 0, 4)));
        JButton runBtn = new Look.FlatButton("\uBCC0\uD658  Ctrl+Enter", Look.icon("run", Color.WHITE), true);
        runBtn.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                run();
            }
        });
        JButton copyBtn = new Look.FlatButton("\uACB0\uACFC \uBCF5\uC0AC", Look.icon("copy", Look.TEXT), false);
        copyBtn.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                int st = copyState(output.getText(), lastRunInput, input.getText(), outputHasErrors);
                if (st == COPY_ERROR) {
                    setStatus("\uC624\uB958\uAC00 \uC788\uC5B4 \uBCF5\uC0AC\uD558\uC9C0 \uC54A\uC558\uC2B5\uB2C8\uB2E4 \u2014 \uC785\uB825 \uCE78\uC758 \uBE68\uAC04 \uBD80\uBD84\uC744 \uACE0\uCE5C \uB4A4 Ctrl+Enter \uB85C \uB2E4\uC2DC \uBCC0\uD658\uD558\uC138\uC694.", STATUS_ERROR);
                    return;
                }
                if (st == COPY_EMPTY) {
                    setStatus("\uBCF5\uC0AC\uD560 \uACB0\uACFC\uAC00 \uC5C6\uC2B5\uB2C8\uB2E4.");
                    return;
                }
                if (st == COPY_STALE) {
                    setStatus("\uC785\uB825\uC774 \uBC14\uB00C\uC5B4 \uBCF5\uC0AC\uD558\uC9C0 \uC54A\uC558\uC2B5\uB2C8\uB2E4 \u2014 Ctrl+Enter \uB85C \uB2E4\uC2DC \uBCC0\uD658\uD55C \uB4A4 \uBCF5\uC0AC\uD558\uC138\uC694.", STATUS_WARN);
                    return;
                }
                getToolkit().getSystemClipboard().setContents(new StringSelection(output.getText()), null);
                setStatus(compressView && formattedText != null
                        ? "\uc555\ucd95\ud55c \uacb0\uacfc\ub97c \ud074\ub9bd\ubcf4\ub4dc\uc5d0 \ubcf5\uc0ac\ud588\uc2b5\ub2c8\ub2e4 (" + lineCount(output.getText()) + "\uc904)."
                        : "\uACB0\uACFC\uB97C \uD074\uB9BD\uBCF4\uB4DC\uC5D0 \uBCF5\uC0AC\uD588\uC2B5\uB2C8\uB2E4.");
            }
        });
        JButton pasteBtn = new Look.FlatButton("\uBD99\uC5EC\uB123\uAE30", Look.icon("paste", Look.TEXT), false);
        pasteBtn.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                paste();
            }
        });
        JButton clearBtn = new Look.FlatButton("\uC9C0\uC6B0\uAE30", Look.icon("clear", Look.TEXT), false);
        clearBtn.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                input.setText("");
                logArea.setText("");
                setAnalysis(null);
                setTraceExtracts(null);
                setBindNames(new ArrayList<String>(), "");
                output.setText("");
                formattedText = null;
                updateViewBar();
                input.getHighlighter().removeAllHighlights();
                output.getHighlighter().removeAllHighlights();
                undo.discardAllEdits();
                lastRunInput = null;
                staleShown = false;
                outputHasErrors = false;
                setResultTitle(RES_TITLE);
                statusInfo.setText("");
                setStatus(" ");
            }
        });
        p.add(runBtn);
        p.add(pasteBtn);
        p.add(copyBtn);
        p.add(clearBtn);
        p.add(Look.separator());
        final JButton specBtn = new Look.FlatButton(specBtnLabel(), Look.icon("spec", Look.TEXT), false);
        specBtn.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                specEditor.show(specBtn);
            }
        });
        // 명세가 바뀌면 버튼 라벨의 건수 표시를 갱신한다.
        specEditor.setOnChange(new Runnable() {
            public void run() {
                specBtn.setText(specBtnLabel());
                specSaveTimer.restart();
            }
        });
        p.add(specBtn);
        final JButton settingsBtn = new Look.FlatButton("\uC124\uC815\u2026", Look.icon("settings", Look.TEXT), false);
        settingsBtn.setToolTipText("\uD654\uBA74 \uBAA8\uB4DC(\uB77C\uC774\uD2B8/\uB2E4\uD06C), \ud0a4\uc6cc\ub4dc \uc815\ub82c\u00b7\uae34 \uc2dd\u00b7\uc2a4\ud0a4\ub9c8 \ubd99\uc774\uae30\uc640 \uc8fc\uc11d(\uc6d0\ub798 \uc8fc\uc11d, \ub4f1\ub85d\ud55c \uc124\uba85, \ubcc4\uce6d\ud45c)\uc744 \uace0\ub985\ub2c8\ub2e4. \uace0\ub974\uba74\uc11c \uc608\uc2dc \ucffc\ub9ac \uacb0\uacfc\ub97c \ubc14\ub85c \ubd05\ub2c8\ub2e4.");
        settingsBtn.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                openSettings();
            }
        });
        p.add(settingsBtn);
        settingsSummary.setText(settings.summary());
        return p;
    }

    /** 정렬·주석 설정 (설정창에서 바꾼다). 기본값은 필드 초기값 */
    static final class FormatSettings {
        boolean leftKeywords = true;
        boolean compactExpr = true;
        boolean addSchema = true;
        boolean keepComments = true;
        boolean hoistComments = true;
        boolean specComments = true;
        boolean aliasHeader = false;
        /** 화면 모드: 다크면 true */
        boolean dark = false;

        /** 설정 저장 파일 이름 (컬럼 설명 파일과 같은 프로그램 폴더) */
        static final String FILE_NAME = ".sqlmate-settings.properties";
        private static final String[] KEYS = {"leftKeywords", "compactExpr", "addSchema", "keepComments", "hoistComments",
            "specComments", "aliasHeader", "dark"};

        static java.io.File file() {
            return new java.io.File(SpecEditor.projectDir(), FILE_NAME);
        }

        private boolean get(int i) {
            switch (i) {
                case 0: return leftKeywords;
                case 1: return compactExpr;
                case 2: return addSchema;
                case 3: return keepComments;
                case 4: return hoistComments;
                case 5: return specComments;
                case 6: return aliasHeader;
                default: return dark;
            }
        }

        private void set(int i, boolean v) {
            switch (i) {
                case 0: leftKeywords = v; break;
                case 1: compactExpr = v; break;
                case 2: addSchema = v; break;
                case 3: keepComments = v; break;
                case 4: hoistComments = v; break;
                case 5: specComments = v; break;
                case 6: aliasHeader = v; break;
                default: dark = v; break;
            }
        }

        /** 파일에 쓴다 (true/false 만, 업무 내용은 없음) */
        void save(java.io.File f) throws java.io.IOException {
            java.util.Properties pr = new java.util.Properties();
            for (int i = 0; i < KEYS.length; i++) {
                pr.setProperty(KEYS[i], String.valueOf(get(i)));
            }
            java.io.File tmp = new java.io.File(f.getPath() + ".tmp");
            java.io.OutputStream out = new java.io.FileOutputStream(tmp);
            try {
                pr.store(out, "SqlMate settings");
            } finally {
                out.close();
            }
            if (f.exists() && !f.delete()) {
                tmp.delete();
                throw new java.io.IOException("cannot replace " + f.getName());
            }
            if (!tmp.renameTo(f)) {
                tmp.delete();
                throw new java.io.IOException("cannot write " + f.getName());
            }
        }

        /** 파일에서 읽는다. 파일이 없거나 값이 이상하면 그 항목은 기본값 */
        static FormatSettings load(java.io.File f) {
            FormatSettings s = new FormatSettings();
            if (f == null || !f.isFile()) {
                return s;
            }
            java.util.Properties pr = new java.util.Properties();
            try {
                java.io.InputStream in = new java.io.FileInputStream(f);
                try {
                    pr.load(in);
                } finally {
                    in.close();
                }
            } catch (Exception e) {
                return s;
            }
            for (int i = 0; i < KEYS.length; i++) {
                String v = pr.getProperty(KEYS[i]);
                if ("true".equals(v) || "false".equals(v)) {
                    s.set(i, "true".equals(v));
                }
            }
            return s;
        }

        FormatSettings copy() {
            FormatSettings s = new FormatSettings();
            s.dark = dark;
            s.leftKeywords = leftKeywords;
            s.compactExpr = compactExpr;
            s.addSchema = addSchema;
            s.keepComments = keepComments;
            s.hoistComments = hoistComments;
            s.specComments = specComments;
            s.aliasHeader = aliasHeader;
            return s;
        }

        /** 셋째 줄 버튼 옆 요약 */
        String summary() {
            StringBuilder sb = new StringBuilder();
            sb.append(leftKeywords ? "\uD0A4\uC6CC\uB4DC \uC67C\uCABD" : "\uD0A4\uC6CC\uB4DC \uC624\uB978\uCABD");
            sb.append(compactExpr ? " \u00B7 \uAE34 \uC2DD \uC77D\uAE30 \uC27D\uAC8C" : " \u00B7 \uAE34 \uC2DD \uC608\uC804 \uC904\uBC14\uAFC8");
            sb.append(addSchema ? " \u00B7 \uC2A4\uD0A4\uB9C8 \uBD99\uC774\uAE30" : " \u00B7 \uC2A4\uD0A4\uB9C8 \uC548 \uBD99\uC774\uAE30");
            sb.append("  |  ").append(keepComments ? "\uC6D0\uB798 \uC8FC\uC11D \uADF8\uB300\uB85C" : "\uC6D0\uB798 \uC8FC\uC11D \uC9C0\uC6B0\uAE30");
            if (keepComments) {
                sb.append(hoistComments ? " \u00B7 \uD56D\uBAA9 \uC704 \uC904\uB85C" : " \u00B7 \uC81C\uC790\uB9AC");
            }
            sb.append(specComments ? " \u00b7 \ub4f1\ub85d\ud55c \uc124\uba85 \ub2ec\uae30" : " \u00b7 \ub4f1\ub85d\ud55c \uc124\uba85 \uc548 \ub2ec\uae30");
            if (specComments) {
                sb.append(aliasHeader ? " \u00B7 \uBCC4\uCE6D\uD45C SELECT\uB9C8\uB2E4" : " \u00B7 \uBCC4\uCE6D\uD45C \uC548 \uB2EC\uAE30");
            }
            return sb.toString();
        }

        /** 이 설정으로 정렬기 기본값을 맞춘다 (변환 직전에) */
        void applyDefaults() {
            SqlFormatter.defaultLeftKeywords = leftKeywords;
            SqlFormatter.defaultCompactExpr = compactExpr;
            SqlFormatter.defaultHoistComments = hoistComments;
            SqlFormatter.defaultSpecComments = specComments;
            SqlFormatter.defaultAliasHeader = aliasHeader;
            SqlMateEngine.defaultKeepComments = keepComments;
        }

        /** 설정창 미리보기: 예시 쿼리를 이 설정으로 정렬한 글 (전역 기본값은 건드리지 않는다) */
        String preview() {
            TableSpec spec = TableSpec.fromString(SETTINGS_SAMPLE_SPEC);
            SqlFormatter.Options o = new SqlFormatter.Options();
            o.spec = spec;
            o.leftKeywords = leftKeywords;
            o.compactExpr = compactExpr;
            o.hoistComments = keepComments && hoistComments;
            o.specComments = specComments;
            o.aliasHeader = specComments && aliasHeader;
            String sql = keepComments ? SETTINGS_SAMPLE : SqlMateEngine.stripComments(SETTINGS_SAMPLE, false, new int[1]);
            if (addSchema) {
                try {
                    sql = SqlMateEngine.addSchemas(sql, false, spec, new ArrayList<String>());
                } catch (RuntimeException e) {
                    // 붙이지 못하면 그대로
                }
            }
            return new SqlFormatter(o).format(sql).output;
        }
    }

    /** 미리보기 예시 쿼리 (가상의 쇼핑 테이블, 원래 주석·스칼라 서브쿼리·CASE 포함) */
    static final String SETTINGS_SAMPLE = "-- \uC8FC\uBB38 \uBAA9\uB85D\n"
            + "select o.order_no, /* \uC774\uB984 */ c.cust_nm\n"
            + "     , (select max(i.qty) from tb_order_item i where i.order_no = o.order_no) max_qty -- \uCD5C\uB300 \uC218\uB7C9\n"
            + "     , case when o.stts_cd = '10' then '\uC811\uC218' when o.stts_cd = '20' then '\uBC30\uC1A1\uC911' else '\uC644\uB8CC' end stts_nm\n"
            + "  from tb_order o\n"
            + "  join tb_cust c on c.cust_no = o.cust_no\n"
            + " where o.stts_cd in ('10', '20')";
    static final String SETTINGS_SAMPLE_SPEC = "SHOP.TB_ORDER,,\uC8FC\uBB38\nTB_ORDER,ORDER_NO,\uC8FC\uBB38\uBC88\uD638\nTB_ORDER,CUST_NO,\uACE0\uAC1D\uBC88\uD638\nTB_ORDER,STTS_CD,\uC8FC\uBB38\uC0C1\uD0DC\uCF54\uB4DC\n"
            + "SHOP.TB_CUST,,\uACE0\uAC1D\nTB_CUST,CUST_NO,\uACE0\uAC1D\uBC88\uD638\nTB_CUST,CUST_NM,\uACE0\uAC1D\uBA85\n"
            + "SHOP.TB_ORDER_ITEM,,\uC8FC\uBB38\uC0C1\uD488\nTB_ORDER_ITEM,ORDER_NO,\uC8FC\uBB38\uBC88\uD638\nTB_ORDER_ITEM,QTY,\uC218\uB7C9\n";

    /** 정렬·주석 설정창: 왼쪽 옵션(정렬 셋, 주석 넷), 오른쪽 색 입힌 예시 결과, 아래 기본값·확인·취소 */
    private void openSettings() {
        final javax.swing.JDialog d = new javax.swing.JDialog(this, "\uC124\uC815", true);
        final javax.swing.JComboBox<String> leftBox = new javax.swing.JComboBox<String>(new String[] {"\uC67C\uCABD \uB9DE\uCDA4", "\uC624\uB978\uCABD \uB9DE\uCDA4"});
        final javax.swing.JComboBox<String> compactBox = new javax.swing.JComboBox<String>(new String[] {"\uC77D\uAE30 \uC27D\uAC8C", "\uC608\uC804 \uC904\uBC14\uAFC8"});
        final javax.swing.JComboBox<String> schemaBox = new javax.swing.JComboBox<String>(new String[] {"\ub4f1\ub85d\ud55c \uc124\uba85 \uae30\uc900\uc73c\ub85c \ubd99\uc774\uae30", "\uBD99\uC774\uC9C0 \uC54A\uAE30"});
        final javax.swing.JComboBox<String> keepBox = new javax.swing.JComboBox<String>(new String[] {"\uADF8\uB300\uB85C \uB450\uAE30", "\uBAA8\uB450 \uC9C0\uC6B0\uAE30"});
        final javax.swing.JComboBox<String> hoistBox = new javax.swing.JComboBox<String>(new String[] {"\uC81C\uC790\uB9AC", "\uD56D\uBAA9 \uC704 \uC904\uB85C"});
        final javax.swing.JComboBox<String> specBox = new javax.swing.JComboBox<String>(new String[] {"\uB2EC\uAE30", "\uC548 \uB2EC\uAE30"});
        final javax.swing.JComboBox<String> aliasBox = new javax.swing.JComboBox<String>(new String[] {"\uC548 \uB2EC\uAE30", "SELECT\uB9C8\uB2E4 \uB2EC\uAE30"});
        final javax.swing.JComboBox<String> modeBox = new javax.swing.JComboBox<String>(new String[] {"\uB77C\uC774\uD2B8", "\uB2E4\uD06C"});
        final JTextPane preview = new InfoText.Pane();
        preview.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 13));
        final Runnable[] load = new Runnable[1];
        final Runnable sync = new Runnable() {
            public void run() {
                FormatSettings s = read(leftBox, compactBox, schemaBox, keepBox, hoistBox, specBox, aliasBox, modeBox);
                hoistBox.setEnabled(s.keepComments);   // 지우면 옮길 주석이 없다
                aliasBox.setEnabled(s.specComments);   // 설명을 안 달면 별칭표도 없다
                preview.setText(s.preview());
                SqlSyntax.recolor(preview);
                preview.setCaretPosition(0);
            }
        };
        load[0] = new Runnable() {
            public void run() {
                // 이 값들로 상자를 맞춘다 (settingsLoad 에 넣어 둔 설정)
                FormatSettings s = settingsLoad;
                leftBox.setSelectedIndex(s.leftKeywords ? 0 : 1);
                compactBox.setSelectedIndex(s.compactExpr ? 0 : 1);
                schemaBox.setSelectedIndex(s.addSchema ? 0 : 1);
                keepBox.setSelectedIndex(s.keepComments ? 0 : 1);
                hoistBox.setSelectedIndex(s.hoistComments ? 1 : 0);
                specBox.setSelectedIndex(s.specComments ? 0 : 1);
                aliasBox.setSelectedIndex(s.aliasHeader ? 1 : 0);
                modeBox.setSelectedIndex(s.dark ? 1 : 0);
            }
        };
        settingsLoad = settings;
        load[0].run();
        ActionListener onChange = new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                sync.run();
            }
        };
        javax.swing.JComboBox<?>[] boxes = {leftBox, compactBox, schemaBox, keepBox, hoistBox, specBox, aliasBox, modeBox};
        for (javax.swing.JComboBox<?> b : boxes) {
            b.addActionListener(onChange);
        }

        JPanel left = new JPanel(new java.awt.GridBagLayout());
        java.awt.GridBagConstraints g = new java.awt.GridBagConstraints();
        g.anchor = java.awt.GridBagConstraints.WEST;
        Object[][] rows = {
            {"[\uD654\uBA74]"},
            {"\uD654\uBA74 \uBAA8\uB4DC", modeBox, "\uB2E4\uD06C: \uC5B4\uB450\uC6B4 \uBC14\uD0D5. [\uD655\uC778] \uC744 \uB204\uB974\uBA74 \uC5F4\uB9B0 \uCC3D \uBAA8\uB450\uC5D0 \uBC14\uB85C \uC801\uC6A9\uB429\uB2C8\uB2E4."},
            {"[\uC815\uB82C]"},
            {"\uD0A4\uC6CC\uB4DC", leftBox, "\uC67C\uCABD \uB9DE\uCDA4: SELECT/FROM/WHERE/JOIN \uC744 \uC67C\uCABD \uB05D\uC5D0. \uC624\uB978\uCABD \uB9DE\uCDA4: \uD0A4\uC6CC\uB4DC \uB05D\uC744 \uB9DE\uCDA4(  FROM /  WHERE)."},
            {"\uAE34 \uC2DD", compactBox, "\uC77D\uAE30 \uC27D\uAC8C: \uC9E7\uC740 \uC2A4\uCE7C\uB77C \uC11C\uBE0C\uCFFC\uB9AC\uB294 \uD55C \uC904\uB85C, \uAE38\uC5B4\uC9C4 CASE \uB294 THEN \uC744 WHEN \uC544\uB798 \uC904\uB85C."},
            {"\uD14C\uC774\uBE14 \uC2A4\uD0A4\uB9C8", schemaBox, "\uceec\ub7fc \uc124\uba85 \ub4f1\ub85d\uc5d0 SCHEMA.TABLE \ub85c \uc801\uc740 \ud14c\uc774\ube14\uc740 FROM/JOIN \ub4f1\uc5d0\uc11c \uc2a4\ud0a4\ub9c8\ub97c \ubd99\uc785\ub2c8\ub2e4."},
            {"[\uC8FC\uC11D]"},
            {"\uC6D0\uB798 \uC8FC\uC11D", keepBox, "\uBAA8\uB450 \uC9C0\uC6B0\uAE30: --, /* */, iBatis <!-- --> \uC8FC\uC11D\uC744 \uC9C0\uC6C1\uB2C8\uB2E4. \uD78C\uD2B8 /*+ */ \uB294 \uB0A8\uAE41\uB2C8\uB2E4."},
            {"\uC6D0\uB798 \uC8FC\uC11D \uC704\uCE58", hoistBox, "\uD56D\uBAA9 \uC704 \uC904\uB85C: \uD56D\uBAA9 \uC55E\uB4A4\uC5D0 \uBD99\uC740 \uC8FC\uC11D\uC744 \uADF8 \uD56D\uBAA9 \uBC14\uB85C \uC717\uC904\uB85C \uC62E\uAE41\uB2C8\uB2E4."},
            {"\ub4f1\ub85d\ud55c \uc124\uba85", specBox, "\uCEEC\uB7FC -- \uC124\uBA85, \uD14C\uC774\uBE14 -- [\uD14C\uC774\uBE14] \uC124\uBA85, ON \uC870\uAC74 -- \uC870\uC778: \uC124\uBA85"},
            {"\uD14C\uC774\uBE14 \uBCC4\uCE6D\uD45C", aliasBox, "SELECT\uB9C8\uB2E4 \uB2EC\uAE30: \uBC14\uAE65 \uCFFC\uB9AC\uB294 \uB9E8 \uC704, \uC11C\uBE0C\uCFFC\uB9AC\uB294 \uC5EC\uB294 \uAD04\uD638 \uC606\uC5D0 \uADF8 \uC548\uC758 \uD14C\uC774\uBE14\uB9CC."},
        };
        int y = 0;
        for (Object[] r : rows) {
            g.gridy = y++;
            g.gridx = 0;
            if (r.length == 1) {
                g.gridwidth = 2;
                g.insets = new java.awt.Insets(y == 1 ? 0 : 10, 2, 2, 4);
                JLabel h = new JLabel(((String) r[0]).replace("[", "").replace("]", ""));
                h.setFont(h.getFont().deriveFont(Font.BOLD));
                left.add(h, g);
                g.gridwidth = 1;
                continue;
            }
            g.insets = new java.awt.Insets(4, 8, 0, 4);
            left.add(new JLabel((String) r[0]), g);
            g.gridx = 1;
            left.add((JComponent) r[1], g);
            g.gridy = y++;
            g.gridx = 0;
            g.gridwidth = 2;
            g.insets = new java.awt.Insets(0, 12, 4, 4);
            JLabel help = new JLabel("<html><div style='width:250px'>" + ((String) r[2]).replace("<", "&lt;") + "</div></html>");
            help.setForeground(Look.tone(new Color(0x66, 0x66, 0x66)));
            left.add(help, g);
            g.gridwidth = 1;
        }
        g.gridy = y;
        g.weighty = 1;
        left.add(new JLabel(" "), g);

        JPanel right = new JPanel(new BorderLayout());
        right.setBorder(BorderFactory.createTitledBorder("\uC608\uC2DC \uACB0\uACFC (\uAC00\uC0C1\uC758 \uC1FC\uD551 \uD14C\uC774\uBE14)"));
        JScrollPane sp = new JScrollPane(preview);
        sp.setPreferredSize(new Dimension(640, 420));
        right.add(sp, BorderLayout.CENTER);

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 4));
        JButton reset = new JButton("\uAE30\uBCF8\uAC12");
        reset.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                settingsLoad = new FormatSettings();
                load[0].run();
            }
        });
        JButton ok = new JButton("\uD655\uC778");
        ok.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                settings = read(leftBox, compactBox, schemaBox, keepBox, hoistBox, specBox, aliasBox, modeBox);
                settingsSummary.setText(settings.summary());
                d.dispose();
                Look.setDark(settings.dark);
                saveSettings();
            }
        });
        JButton cancel = new JButton("\uCDE8\uC18C");
        cancel.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                d.dispose();
            }
        });
        buttons.add(reset);
        buttons.add(ok);
        buttons.add(cancel);
        JLabel where = new JLabel("[\uD655\uC778] \uC744 \uB204\uB974\uBA74 \uD504\uB85C\uADF8\uB7A8 \uD3F4\uB354\uC758 " + FormatSettings.FILE_NAME + " \uC5D0 \uC800\uC7A5\uB418\uACE0, \uB2E4\uC74C\uC5D0 \uCF24 \uB54C \uADF8\uB300\uB85C \uC5F4\uB9BD\uB2C8\uB2E4.");
        where.setForeground(Look.MUTED);
        JPanel south = new JPanel(new BorderLayout());
        south.add(where, BorderLayout.WEST);
        south.add(buttons, BorderLayout.EAST);

        JPanel root = new JPanel(new BorderLayout(8, 8));
        root.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        root.add(left, BorderLayout.WEST);
        root.add(right, BorderLayout.CENTER);
        root.add(south, BorderLayout.SOUTH);
        d.setContentPane(root);
        d.getRootPane().setDefaultButton(ok);
        d.getRootPane().registerKeyboardAction(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                d.dispose();
            }
        }, KeyStroke.getKeyStroke("ESCAPE"), JComponent.WHEN_IN_FOCUSED_WINDOW);
        Look.style(d.getRootPane());
        sync.run();
        d.pack();
        d.setLocationRelativeTo(this);
        settingsDialog = d;
        d.setVisible(true);
    }

    private static FormatSettings read(javax.swing.JComboBox<?> left, javax.swing.JComboBox<?> compact, javax.swing.JComboBox<?> schema,
            javax.swing.JComboBox<?> keep, javax.swing.JComboBox<?> hoist, javax.swing.JComboBox<?> spec, javax.swing.JComboBox<?> alias,
            javax.swing.JComboBox<?> mode) {
        FormatSettings s = new FormatSettings();
        s.leftKeywords = left.getSelectedIndex() == 0;
        s.compactExpr = compact.getSelectedIndex() == 0;
        s.addSchema = schema.getSelectedIndex() == 0;
        s.keepComments = keep.getSelectedIndex() == 0;
        s.hoistComments = hoist.getSelectedIndex() == 1;
        s.specComments = spec.getSelectedIndex() == 0;
        s.aliasHeader = alias.getSelectedIndex() == 1;
        s.dark = mode.getSelectedIndex() == 1;
        return s;
    }

    /** 설정을 프로그램 폴더 파일에 쓴다. 실패하면 상태 줄에 알린다(이번 실행에는 그대로 적용) */
    private void saveSettings() {
        try {
            settings.save(FormatSettings.file());
        } catch (Exception ex) {
            setStatus("\uC124\uC815\uC744 \uC800\uC7A5\uD558\uC9C0 \uBABB\uD588\uC2B5\uB2C8\uB2E4: " + ex.getMessage() + " (\uC774\uBC88 \uC2E4\uD589\uC5D0\uB294 \uC801\uC6A9\uB429\uB2C8\uB2E4)", STATUS_WARN);
        }
    }

    /** 설정창 [기본값]·처음 열 때 상자에 넣을 설정 */
    private FormatSettings settingsLoad;
    /** 열려 있는 설정창 (화면 캡처용) */
    javax.swing.JDialog settingsDialog;

    private String specBtnLabel() {
        // "컬럼 설명 등록…" (테이블 n · 컬럼 m)
        return "\uCEEC\uB7FC \uC124\uBA85 \uB4F1\uB85D\u2026 (\uD14C\uC774\uBE14 " + specEditor.tableCount()
                + " \u00B7 \uCEEC\uB7FC " + specEditor.columnCount() + ")";
    }

    private TableSpec buildSpec() {
        return specEditor.buildSpec();
    }

    // ---- 명세 저장/복원 (프로그램 종료 후에도 유지) ----

    private void loadSpecFromDisk() {
        specSaveTimer = new javax.swing.Timer(500, new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                autoSaveSpec();
            }
        });
        specSaveTimer.setRepeats(false);
        try {
            // 프로젝트 폴더의 명세 파일만 읽는다
            specEditor.load(SpecEditor.loadFile());
        } catch (Exception ex) {
            specLoadFailed = true;
            setStatus("\uc800\uc7a5\ub41c \uceec\ub7fc \uc124\uba85\uc744 \ubd88\ub7ec\uc624\uc9c0 \ubabb\ud588\uc2b5\ub2c8\ub2e4: " + ex.getMessage()
                    + " (\uD30C\uC77C\uC744 \uB36E\uC5B4\uC4F0\uC9C0 \uC54A\uB3C4\uB85D \uC790\uB3D9 \uC800\uC7A5\uC744 \uB055\uB2C8\uB2E4)", STATUS_WARN);
        }
    }

    /** 명세가 바뀌면 바로 저장한다. 실패하면 상태 줄에 알린다. */
    private void autoSaveSpec() {
        if (specLoadFailed) {
            return;
        }
        try {
            synchronized (this) {
                specEditor.save(SpecEditor.storeFile());
            }
        } catch (Exception ex) {
            setStatus("\uceec\ub7fc \uc124\uba85\uc744 \uc800\uc7a5\ud558\uc9c0 \ubabb\ud588\uc2b5\ub2c8\ub2e4: " + ex.getMessage(), STATUS_WARN);
        }
    }

    private synchronized void saveSpecToDisk() {
        if (specLoadFailed) {
            return;
        }
        try {
            specEditor.save(SpecEditor.storeFile());
        } catch (Exception ignore) {
            // 저장 실패는 조용히 넘어간다(다음 실행에 이전 내용 유지)
        }
    }

    private static final String TRACE_TAB = "\uceec\ub7fc \ucd94\uc801";

    /** 컬럼 추적 탭 채우기. 축약 쿼리가 있으면 그 탭을 앞으로 */
    private void setTraceExtracts(List<String> extracts) {
        int idx = logTabs.indexOfTab(TRACE_TAB);
        for (int i = 0; i < logTabs.getTabCount(); i++) {
            if (logTabs.getTitleAt(i).startsWith(TRACE_TAB)) {
                idx = i;
            }
        }
        if (extracts == null || extracts.isEmpty()) {
            traceArea.setText("-- \ubc14\ub85c \uc704 '\ucd94\uc801 \uceec\ub7fc' \uce78\uc5d0 \uceec\ub7fc\uba85(\uc5ec\ub7ec \uac1c\uba74 \uc27c\ud45c)\uc744 \ub123\uace0 \ubcc0\ud658\ud558\uba74, \uadf8 \uceec\ub7fc\uc5d0 \uc601\ud5a5\uc744 \uc8fc\ub294 \ubd80\ubd84\ub9cc \ub0a8\uae34 \ucd95\uc57d \ucffc\ub9ac\uac00 \uc5ec\uae30\uc5d0 \ub098\uc635\ub2c8\ub2e4.\n-- \ucd94\uc801 \uacbd\ub85c\u00b7\uc6d0\ucc9c\u00b7\uac00\uacf5 \ub85c\uc9c1 \uc124\uba85\uc740 '\ub85c\uadf8' \ud0ed\uc5d0 \ub098\uc635\ub2c8\ub2e4.\n");
            SqlSyntax.recolor(traceArea);
            if (idx >= 0) {
                logTabs.setTitleAt(idx, TRACE_TAB);
            }
            return;
        }
        StringBuilder rb = new StringBuilder(
                "-- [\uc601\ud5a5 \uc694\uc18c\ub9cc \ub0a8\uae34 \ucd95\uc57d \ucffc\ub9ac] \ucd94\uc801 \uceec\ub7fc\uc5d0 \uc601\ud5a5\uc744 \uc8fc\ub294 \ubd80\ubd84\ub9cc \ub0a8\uae34 \ucffc\ub9ac\uc785\ub2c8\ub2e4. \uc5ec\ub7ec \uceec\ub7fc\uc774\uba74 \ud55c \ucffc\ub9ac\ub85c \ubb36\uc2b5\ub2c8\ub2e4. \uc804\uccb4 \ucffc\ub9ac\ub294 \uc704 \uacb0\uacfc \ucc3d\uc5d0 \uadf8\ub300\ub85c \uc788\uc2b5\ub2c8\ub2e4.\n\n");
        for (String ex : extracts) {
            rb.append(ex).append('\n');
        }
        traceArea.setText(rb.toString());
        SqlSyntax.recolor(traceArea);
        traceArea.setCaretPosition(0);
        if (idx >= 0) {
            int cols = 0;
            for (String ex : extracts) {
                // 묶음은 "-- \ucd94\uc801 \uceec\ub7fc \ubb36\uc74c: A, B" 의 이름 수만큼 센다
                String head = "-- \ucd94\uc801 \uceec\ub7fc \ubb36\uc74c: ";
                cols += ex.startsWith(head) ? ex.substring(head.length(), Math.max(head.length(), ex.indexOf('\n'))).split(",").length : 1;
            }
            logTabs.setTitleAt(idx, TRACE_TAB + " (" + cols + ")");
            logTabs.setSelectedIndex(idx);
        }
    }

    private static final String ANALYSIS_TAB = "\uAD6C\uC870\u00B7\uC870\uC778 \uBD84\uC11D";

    private void setAnalysis(SqlAnalyzer.Result a) {
        analysisLines = a == null ? new ArrayList<SqlAnalyzer.Line>() : a.lines;
        InfoText.show(analysisArea, a == null ? "" : a.toText());
        analysisArea.getHighlighter().removeAllHighlights();
        if (a != null) {
            // 위험 줄은 주황색으로 칠한다
            int off = 0;
            for (SqlAnalyzer.Line l : a.lines) {
                if (l.risk) {
                    try {
                        analysisArea.getHighlighter().addHighlight(off, off + l.text.length(), WARN_PAINT);
                    } catch (javax.swing.text.BadLocationException ignore) {
                        // 표시용
                    }
                }
                off += l.text.length() + 1;
            }
        }
        analysisArea.setCaretPosition(0);
        int idx = logTabs.indexOfComponent(analysisArea.getParent().getParent().getParent());
        if (idx >= 0) {
            logTabs.setTitleAt(idx, a != null && a.riskCount > 0 ? ANALYSIS_TAB + " (\u25B2 " + a.riskCount + ")" : ANALYSIS_TAB);
        }
    }

    // ---- 쿼리 트리 탭: SELECT / FROM·JOIN / WHERE / 하위 쿼리를 트리로

    private JPanel buildSkeletonPanel(Font mono) {
        skeletonTree.setRootVisible(false);
        skeletonTree.setShowsRootHandles(true);
        skeletonTree.setFont(mono);
        skeletonTree.setRowHeight(0);
        skeletonTree.setToolTipText("\ub9c8\ub514\ub97c \ud074\ub9ad\ud558\uba74 \ud3ec\ub9e4\ud305 \uacb0\uacfc\uc758 \ud574\ub2f9 \uc704\uce58\ub85c \uc774\ub3d9\ud569\ub2c8\ub2e4. \uc870\uac74 \ubaa9\ub85d\uc740 \uc811\ud600 \uc788\uc2b5\ub2c8\ub2e4.");
        javax.swing.tree.DefaultTreeCellRenderer r = new javax.swing.tree.DefaultTreeCellRenderer() {
            public java.awt.Component getTreeCellRendererComponent(javax.swing.JTree tree, Object value, boolean sel,
                    boolean expanded, boolean leaf, int row, boolean hasFocus) {
                super.getTreeCellRendererComponent(tree, value, sel, expanded, leaf, row, hasFocus);
                Object u = value instanceof javax.swing.tree.DefaultMutableTreeNode
                        ? ((javax.swing.tree.DefaultMutableTreeNode) value).getUserObject() : null;
                if (u instanceof SqlAnalyzer.Node && ((SqlAnalyzer.Node) u).text.startsWith(TRACE_ROOT)) {
                    // 추적 경로 트리의 맨 위 마디: "ITEM_CNT  \ucd94\uc801 \uacbd\ub85c" (컬럼 이름을 앞에)
                    String col = ((SqlAnalyzer.Node) u).text.substring(TRACE_ROOT.length());
                    setText(sel ? col + "  \ucd94\uc801 \uacbd\ub85c" : "<html><b><font color='" + Look.hex("#2F6FDB") + "'>" + col
                            + "</font></b>&nbsp;&nbsp;<font color='" + Look.hex("#6B7280") + "'>\ucd94\uc801 \uacbd\ub85c</font></html>");
                } else if (u instanceof SqlAnalyzer.Node && !sel && skeletonMode == 1
                        && keepPath((javax.swing.tree.DefaultMutableTreeNode) value) != null) {
                    // 경로 강조: 경로 밖 마디는 흐리게, 경로 SELECT 는 경로 컬럼만 진하게
                    String text = ((SqlAnalyzer.Node) u).text;
                    String key = keepPath((javax.swing.tree.DefaultMutableTreeNode) value);
                    int cut = key.lastIndexOf('/');
                    java.util.Set<String> parentCols = cut > 0 ? skeletonKeepCols.get(key.substring(0, cut)) : null;
                    if (parentCols != null && parentCols.contains(skeletonKey(text))) {
                        // SELECT 아래 컬럼 줄: 경로 컬럼이면 진하게
                        setText("<html><b>" + esc(text) + "</b></html>");
                    } else if (!skeletonKeep.contains(key)) {
                        setText("<html><font color='" + dim() + "'>" + esc(text) + "</font></html>");
                    } else if (text.trim().startsWith("SELECT") && skeletonKeepCols.containsKey(key)) {
                        java.util.Set<String> keepCols = skeletonKeepCols.get(key);
                        StringBuilder h = new StringBuilder("<html><b><font color='" + Look.hex("#0000C0") + "'>SELECT</font></b>&nbsp;");
                        List<String> cs = selectCols(text);
                        for (int i = 0; i < cs.size(); i++) {
                            boolean on = keepCols.contains(cs.get(i));
                            h.append(i == 0 ? "" : "<font color='" + dim() + "'>,&nbsp;</font>")
                                    .append(on ? "<b>" + esc(cs.get(i)) + "</b>" : "<font color='" + dim() + "'>" + esc(cs.get(i)) + "</font>");
                        }
                        setText(h.append("</html>").toString());
                    } else {
                        setText(InfoText.html(text));
                    }
                } else if (u instanceof SqlAnalyzer.Node && !sel) {
                    setText(InfoText.html(((SqlAnalyzer.Node) u).text));
                }
                // 마우스를 올린 마디는 로그·분석 칸과 같은 연한 파랑
                setBackgroundNonSelectionColor(row == treeHoverRow ? Look.tone(new Color(0xE3, 0xEE, 0xFD)) : tree.getBackground());
                return this;
            }
        };
        r.setLeafIcon(null);
        r.setOpenIcon(null);
        r.setClosedIcon(null);
        skeletonTree.setCellRenderer(r);
        // 마디 클릭 → 결과 칸 그 줄 (펼치기·접기는 ▶ 표시로만), 마우스를 올리면 손가락 + 연한 파랑
        skeletonTree.setToggleClickCount(0);
        java.awt.event.MouseAdapter treeMouse = new java.awt.event.MouseAdapter() {
            public void mouseClicked(java.awt.event.MouseEvent e) {
                if (e.getButton() != java.awt.event.MouseEvent.BUTTON1 || e.getClickCount() != 1) {
                    return;
                }
                javax.swing.tree.TreePath p = skeletonTree.getPathForLocation(e.getX(), e.getY());
                if (p != null) {
                    Object u = ((javax.swing.tree.DefaultMutableTreeNode) p.getLastPathComponent()).getUserObject();
                    if (u instanceof SqlAnalyzer.Node) {
                        jumpToLine(firstLine((SqlAnalyzer.Node) u));
                    }
                }
            }

            public void mouseMoved(java.awt.event.MouseEvent e) {
                setTreeHover(skeletonTree.getRowForLocation(e.getX(), e.getY()));
            }

            public void mouseExited(java.awt.event.MouseEvent e) {
                setTreeHover(-1);
            }
        };
        skeletonTree.addMouseListener(treeMouse);
        skeletonTree.addMouseMotionListener(treeMouse);
        JPanel panel = new JPanel(new BorderLayout());
        panel.setBorder(BorderFactory.createLineBorder(Look.LINE));
        // 머리 줄: 왼쪽 제목·안내, 오른쪽 '추적 중: …' + [ 전체 구조 | 추적 경로만 ]
        JLabel head = skeletonHead;
        head.setText(skeletonHeadHint());
        head.setFont(Look.ui(Font.PLAIN, 12));
        head.setBorder(BorderFactory.createEmptyBorder(5, 8, 5, 8));
        skeletonSeg = new Look.Segmented(new String[] {"\uc804\uccb4 \uad6c\uc870", "\uacbd\ub85c \uac15\uc870", "\ucd94\uc801 \uacbd\ub85c\ub9cc"},
                new String[] {"\ucffc\ub9ac \uc804\uccb4 \ubf08\ub300\ub97c \ubd05\ub2c8\ub2e4.", "\uc804\uccb4 \ubf08\ub300\ub97c \uadf8\ub300\ub85c \ub450\uace0, \ucd94\uc801 \uceec\ub7fc \uac12\uc774 \ud758\ub7ec\uc624\ub294 \uae38\ub9cc \uc9c4\ud558\uac8c, \ub098\uba38\uc9c0\ub294 \ud750\ub9ac\uac8c \ubd05\ub2c8\ub2e4.", "\ucd94\uc801 \uceec\ub7fc \uac12\uc774 \ud758\ub7ec\uc624\ub294 \uae38(\uac12\uc744 \ub9cc\ub4dc\ub294 \ube14\ub85d\uacfc \ud589 \uc218\ub97c \ubc14\uafb8\ub294 \uc870\uc778\u00b7\uc870\uac74)\ub9cc \ubd05\ub2c8\ub2e4. \ucd94\uc801 \uceec\ub7fc\uc744 \ub123\uace0 \ubcc0\ud658\ud558\uba74 \uc4f8 \uc218 \uc788\uc2b5\ub2c8\ub2e4."});
        skeletonSeg.setEnabled(false);
        skeletonSeg.addActionListener(new java.awt.event.ActionListener() {
            public void actionPerformed(java.awt.event.ActionEvent e) {
                skeletonMode = skeletonSeg.getSelected();
                skeletonModeWant = skeletonMode;
                showSkeleton();
            }
        });
        skeletonNote.setFont(Look.ui(Font.PLAIN, 12));
        skeletonNote.setForeground(Look.MUTED);
        skeletonNote.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, 6));
        skeletonNote.setCursor(java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.HAND_CURSOR));
        skeletonNote.addMouseListener(new java.awt.event.MouseAdapter() {
            public void mouseClicked(java.awt.event.MouseEvent e) {
                if (pickBtn != null && pickBtn.isEnabled()) {
                    openPicker();
                }
            }

            public void mouseEntered(java.awt.event.MouseEvent e) {
                skeletonNote.setForeground(Look.ACCENT);
            }

            public void mouseExited(java.awt.event.MouseEvent e) {
                skeletonNote.setForeground(Look.MUTED);
            }
        });
        JPanel headRight = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.RIGHT, 10, 3));
        headRight.setOpaque(false);
        headRight.add(skeletonNote);
        headRight.add(skeletonSeg);
        JPanel headBar = new JPanel(new BorderLayout());
        headBar.setBackground(Look.HEADER);
        headBar.setBorder(BorderFactory.createMatteBorder(0, 0, 1, 0, Look.LINE));
        headBar.add(head, BorderLayout.CENTER);
        headBar.add(headRight, BorderLayout.EAST);
        panel.add(headBar, BorderLayout.NORTH);
        JScrollPane treeSp = new JScrollPane(skeletonTree);
        treeSp.setBorder(BorderFactory.createEmptyBorder());
        panel.add(treeSp, BorderLayout.CENTER);
        JPanel bar = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 6, 6));
        bar.setBackground(Look.tone(Color.WHITE));
        bar.setBorder(BorderFactory.createMatteBorder(1, 0, 0, 0, Look.LINE));
        JButton ex = new Look.FlatButton("\ubaa8\ub450 \ud3bc\uce58\uae30", null, false);
        ex.addActionListener(new java.awt.event.ActionListener() {
            public void actionPerformed(java.awt.event.ActionEvent e) {
                for (int i = 0; i < skeletonTree.getRowCount(); i++) {
                    skeletonTree.expandRow(i);
                }
            }
        });
        JButton col = new Look.FlatButton("\ubaa8\ub450 \uc811\uae30", null, false);
        col.setToolTipText("\ubb38\uc7a5(\uba54\uc778 \ucffc\ub9ac) \uc904\ub9cc \ub0a8\uae30\uace0 \ubaa8\ub450 \uc811\uc2b5\ub2c8\ub2e4.");
        col.addActionListener(new java.awt.event.ActionListener() {
            public void actionPerformed(java.awt.event.ActionEvent e) {
                for (int i = skeletonTree.getRowCount() - 1; i >= 0; i--) {
                    skeletonTree.collapseRow(i);
                }
            }
        });
        JButton fold = new Look.FlatButton("\uc870\uac74\ub9cc \uc811\uae30", null, false);
        fold.setToolTipText("\uc870\uac74 \ubaa9\ub85d\uc740 \uc811\uace0 SELECT\u00b7FROM\u00b7\ud558\uc704 \ucffc\ub9ac \uad6c\uc870\ub9cc \ud3bc\uce69\ub2c8\ub2e4.");
        fold.addActionListener(new java.awt.event.ActionListener() {
            public void actionPerformed(java.awt.event.ActionEvent e) {
                expandSkeleton();
            }
        });
        bar.add(ex);
        bar.add(col);
        bar.add(fold);
        panel.add(bar, BorderLayout.SOUTH);
        return panel;
    }

    /** 마디의 행 번호. 묶음 마디(메인 쿼리, UNION 갈래 등)는 행이 없으니 첫 하위 마디의 행 */
    static int firstLine(SqlAnalyzer.Node n) {
        if (n.line > 0) {
            return n.line;
        }
        for (SqlAnalyzer.Node k : n.kids) {
            int l = firstLine(k);
            if (l > 0) {
                return l;
            }
        }
        return 0;
    }

    private void setSkeleton(SqlAnalyzer.Result a, SqlAnalyzer.Node trace) {
        skeletonAll = a;
        skeletonTrace = a == null ? null : trace;
        skeletonMode = skeletonTrace == null ? 0 : skeletonModeWant;
        skeletonSeg.setEnabled(skeletonTrace != null);
        skeletonSeg.setSelected(skeletonMode);
        List<String> cols = new ArrayList<String>();
        if (skeletonTrace != null) {
            for (SqlAnalyzer.Node k : skeletonTrace.kids) {
                String t = k.text;
                int i = t.indexOf("\ucd94\uc801 ");
                if (i >= 0) {
                    t = t.substring(i + 3);
                    int e = t.indexOf(':');
                    cols.add((e > 0 ? t.substring(0, e) : t).trim());
                }
            }
        }
        skeletonNote.setText(traceNote(cols));
        skeletonNote.setVisible(!cols.isEmpty());
        // 추적 중 표시가 있으면 자리가 모자라니 안내 글은 빼고 제목만
        skeletonHead.setText(cols.isEmpty() ? skeletonHeadHint() : "<html><b>\ucffc\ub9ac \ud2b8\ub9ac</b></html>");
        StringBuilder tip = new StringBuilder("<html>\ucd94\uc801 \uceec\ub7fc ").append(cols.size()).append("\uac1c");
        for (int k = 0; k < cols.size(); k++) {
            tip.append(k % 4 == 0 ? "<br>" : ", ").append(cols.get(k));
        }
        skeletonNote.setToolTipText(tip.append("<br><span style='color:" + Look.hex("#6B7280") + "'>\ub204\ub974\uba74 \ucd94\uc801\ud560 \uceec\ub7fc\uc744 \ub2e4\uc2dc \uace0\ub985\ub2c8\ub2e4.</span></html>").toString());
        showSkeleton();
    }

    /** "\ucd94\uc801 \uc911: A, B \uc678 n\uac1c \u25be" (이름은 24자 안쪽까지, 적어도 하나) */
    static String traceNote(List<String> cols) {
        if (cols.isEmpty()) {
            return "";
        }
        StringBuilder b = new StringBuilder();
        int shown = 0;
        for (String c : cols) {
            if (shown > 0 && b.length() + 2 + c.length() > 24) {
                break;
            }
            b.append(shown == 0 ? "" : ", ").append(c);
            shown++;
        }
        return "\ucd94\uc801 \uc911: " + b + (shown < cols.size() ? " \uc678 " + (cols.size() - shown) + "\uac1c" : "") + " \u25be";
    }

    /** 엔진이 붙이는 추적 경로 트리 맨 위 마디 이름의 앞부분 */
    private static final String TRACE_ROOT = "\uba54\uc778 \ucffc\ub9ac \u00b7 \ucd94\uc801 ";

    /** 전환 버튼에 따라 전체 트리 또는 추적 경로 트리를 보인다 */
    private void showSkeleton() {
        javax.swing.tree.DefaultMutableTreeNode root = new javax.swing.tree.DefaultMutableTreeNode("");
        SqlAnalyzer.Node src = skeletonTrace != null && skeletonMode == 2 ? skeletonTrace
                : skeletonAll == null ? null : skeletonAll.skeleton;
        skeletonKeep = new java.util.HashSet<String>();
        skeletonKeepCols = new java.util.HashMap<String, java.util.Set<String>>();
        if (skeletonTrace != null && skeletonMode == 1) {
            // 컬럼마다의 경로 트리를 위치 열쇠로 모아 둔다 (전체 트리 마디와 같은 열쇠면 경로)
            for (SqlAnalyzer.Node top : skeletonTrace.kids) {
                collectKeep(top, "");
            }
        }
        if (src != null) {
            for (SqlAnalyzer.Node k : src.kids) {
                root.add(treeOf(k));
            }
        }
        skeletonTree.setModel(new javax.swing.tree.DefaultTreeModel(root));
        expandSkeleton();
        // 추적 컬럼이 여럿이면 컬럼마다 나오는 경로 트리를 첫 번째만 펼치고 나머지는 접어 목록처럼 보인다
        if (src != null && src == skeletonTrace && root.getChildCount() >= 2) {
            for (int i = 1; i < root.getChildCount(); i++) {
                skeletonTree.collapsePath(new javax.swing.tree.TreePath(
                        ((javax.swing.tree.DefaultMutableTreeNode) root.getChildAt(i)).getPath()));
            }
        }
    }

    /** 마디 위치 열쇠의 한 칸: SELECT 는 컬럼 목록과 상관없이 "SELECT", 나머지는 두 칸 공백 앞까지 */
    static String skeletonKey(String text) {
        String t = text.trim();
        if (t.startsWith("SELECT")) {
            return "SELECT";
        }
        int i = t.indexOf("  ");
        return i > 0 ? t.substring(0, i) : t;
    }

    /** SELECT 마디의 컬럼 이름들 ("SELECT A, B  (2\uac1c)" → A, B) */
    static List<String> selectCols(String text) {
        String t = text.trim();
        t = t.startsWith("SELECT") ? t.substring(6).trim() : t;
        int i = t.indexOf("  (");
        if (i >= 0) {
            t = t.substring(0, i);
        }
        List<String> out = new ArrayList<String>();
        for (String c : t.split(", ")) {
            out.add(c.trim());
        }
        return out;
    }

    private void collectKeep(SqlAnalyzer.Node n, String path) {
        for (SqlAnalyzer.Node k : n.kids) {
            String q = path + "/" + skeletonKey(k.text);
            skeletonKeep.add(q);
            if (k.text.trim().startsWith("SELECT")) {
                java.util.Set<String> cs = skeletonKeepCols.get(q);
                if (cs == null) {
                    cs = new java.util.HashSet<String>();
                    skeletonKeepCols.put(q, cs);
                }
                cs.addAll(selectCols(k.text));
            }
            collectKeep(k, q);
        }
    }

    /** 전체 트리 마디의 위치 열쇠 ("\uba54\uc778 \ucffc\ub9ac" 아래부터). 메인 쿼리 밖(문장 이름 등)이면 null */
    private static String keepPath(javax.swing.tree.DefaultMutableTreeNode v) {
        Object[] ps = v.getUserObjectPath();
        StringBuilder b = null;
        for (Object o : ps) {
            if (!(o instanceof SqlAnalyzer.Node)) {
                continue;
            }
            String t = ((SqlAnalyzer.Node) o).text;
            if (b == null) {
                if (t.startsWith("\uba54\uc778 \ucffc\ub9ac")) {
                    b = new StringBuilder();
                }
                continue;
            }
            b.append('/').append(skeletonKey(t));
        }
        return b == null || b.length() == 0 ? null : b.toString();
    }

    private static String dim() {
        return Look.hex("#B8BEC8");
    }

    private static javax.swing.tree.DefaultMutableTreeNode treeOf(SqlAnalyzer.Node n) {
        javax.swing.tree.DefaultMutableTreeNode t = new javax.swing.tree.DefaultMutableTreeNode(n);
        for (SqlAnalyzer.Node k : n.kids) {
            t.add(treeOf(k));
        }
        return t;
    }

    /** 접어 둘 마디(조건 목록)만 빼고 모두 펼친다 */
    private void expandSkeleton() {
        javax.swing.tree.DefaultMutableTreeNode root = (javax.swing.tree.DefaultMutableTreeNode) skeletonTree.getModel().getRoot();
        java.util.Enumeration<?> en = root.depthFirstEnumeration();
        List<javax.swing.tree.DefaultMutableTreeNode> all = new ArrayList<javax.swing.tree.DefaultMutableTreeNode>();
        while (en.hasMoreElements()) {
            all.add((javax.swing.tree.DefaultMutableTreeNode) en.nextElement());
        }
        // 깊은 마디부터 처리되므로, 부모를 펼칠 때 자식 상태가 유지된다
        for (int i = all.size() - 1; i >= 0; i--) {
            javax.swing.tree.DefaultMutableTreeNode t = all.get(i);
            if (t.isLeaf()) {
                continue;
            }
            javax.swing.tree.TreePath p = new javax.swing.tree.TreePath(t.getPath());
            Object u = t.getUserObject();
            if (u instanceof SqlAnalyzer.Node && ((SqlAnalyzer.Node) u).collapsed) {
                skeletonTree.collapsePath(p);
            } else {
                skeletonTree.expandPath(p);
            }
        }
    }

    private int treeHoverRow = -1;

    private void setTreeHover(int row) {
        if (row == treeHoverRow) {
            return;
        }
        treeHoverRow = row;
        skeletonTree.setCursor(java.awt.Cursor.getPredefinedCursor(row < 0 ? java.awt.Cursor.DEFAULT_CURSOR : java.awt.Cursor.HAND_CURSOR));
        skeletonTree.repaint();
    }

    /** 결과 창의 target 행으로 커서를 옮기고 그 줄을 칠한다 */
    private void jumpToLine(int target) {
        try {
            if (target <= 0) {
                setStatus("\uc774 \uc904\uc740 \uc815\ub82c \uacb0\uacfc\uc5d0\uc11c \uc704\uce58\ub97c \ucc3e\uc9c0 \ubabb\ud574 \uc774\ub3d9\ud558\uc9c0 \uc54a\uc558\uc2b5\ub2c8\ub2e4.");
                return;
            }
            if (compressView && formattedText != null) {
                // 줄 번호는 정렬 결과 기준이므로 정렬 보기로 돌아가서 옮긴다
                setCompressView(false);
            }
            if (!outputIsFormatted) {
                setStatus("\uacb0\uacfc \ucc3d\uc774 \uc815\ub82c \uacb0\uacfc\uac00 \uc544\ub2c8\ub77c \uc6d0\ubb38\uc744 \ubcf4\uc5ec \uc8fc\ub294 \uc911\uc774\ub77c \uc774\ub3d9\ud558\uc9c0 \uc54a\uc558\uc2b5\ub2c8\ub2e4(\ub85c\uadf8 \uacbd\uace0 \ucc38\uace0).");
                return;
            }
            javax.swing.text.Element root = output.getDocument().getDefaultRootElement();
            if (target > root.getElementCount()) {
                return;
            }
            javax.swing.text.Element ln = root.getElement(target - 1);
            // 줄은 연하게, 줄 첫 낱말(SELECT·FROM·JOIN …)은 진하게
            String txt = output.getDocument().getText(ln.getStartOffset(), Math.max(0, ln.getEndOffset() - 1 - ln.getStartOffset()));
            int lead = 0;
            while (lead < txt.length() && Character.isWhitespace(txt.charAt(lead))) {
                lead++;
            }
            rememberSpot();
            output.requestFocusInWindow();
            int word = lead;
            while (word < txt.length() && !Character.isWhitespace(txt.charAt(word))) {
                word++;
            }
            showIn(output, ln.getStartOffset() + lead, ln.getStartOffset() + word);
            setStatus(target + "\ud589\uc73c\ub85c \uc774\ub3d9\ud588\uc2b5\ub2c8\ub2e4. Alt+\u2190 \ub85c \ub3cc\uc544\uac11\ub2c8\ub2e4.");
        } catch (javax.swing.text.BadLocationException ignore) {
            // 이동 실패는 무시
        }
    }

    /** 결과 칸 머리 띠 오른쪽에 [정렬 | 압축] 과 줄당 글자 수 칸을 단다 */
    private void addViewBar(JPanel panel) {
        JLabel head = (JLabel) panel.getClientProperty("head");
        panel.remove(head);
        JPanel bar = new JPanel(new BorderLayout());
        bar.setBackground(Look.HEADER);
        bar.setBorder(head.getBorder());
        head.setBorder(BorderFactory.createEmptyBorder());
        bar.add(head, BorderLayout.CENTER);
        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
        right.setOpaque(false);
        viewSeg = new Look.Segmented(new String[] {"\uc815\ub82c", "\uc555\ucd95"},
                new String[] {"\uc904\ubc14\uafc8\u00b7\ub4e4\uc5ec\uc4f0\uae30\ub85c \uc815\ub82c\ud55c \uacb0\uacfc\ub97c \ubd05\ub2c8\ub2e4.",
                    "\uacf5\ubc31\uc744 \uc904\uc774\uace0 \ud55c \uc904\uc744 \uc815\ud55c \uae00\uc790 \uc218 \uc774\ud558\ub85c \ub04a\uc5b4 \ubd05\ub2c8\ub2e4. [\uacb0\uacfc \ubcf5\uc0ac]\ub294 \ubcf4\uc774\ub294 \ub300\ub85c \ubcf5\uc0ac\ud569\ub2c8\ub2e4. \ubb38\uc790\uc5f4\u00b7\uc8fc\uc11d\uc740 \uadf8\ub300\ub85c\uc774\uace0, -- \uc8fc\uc11d \ub4a4\uc5d0\uc11c\ub294 \uc904\uc744 \ubc14\uafc9\ub2c8\ub2e4."});
        viewSeg.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                setCompressView(viewSeg.getSelected() == 1);
            }
        });
        Font small = Look.ui(Font.PLAIN, 11);
        charsHead.setFont(small);
        charsTail.setFont(small);
        charsHead.setForeground(Look.MUTED);
        charsTail.setForeground(Look.MUTED);
        charsField.setFont(small);
        charsField.setHorizontalAlignment(JTextField.RIGHT);
        charsField.setToolTipText("\uc555\ucd95\ud560 \ub54c \ud55c \uc904\uc758 \ucd5c\ub300 \uae00\uc790 \uc218 (" + SqlMateEngine.Compressor.MIN_CHARS
                + " \uc774\uc0c1). Enter \ub85c \uc801\uc6a9\ud569\ub2c8\ub2e4.");
        charsField.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                applyChars();
            }
        });
        charsField.addFocusListener(new java.awt.event.FocusAdapter() {
            public void focusLost(java.awt.event.FocusEvent e) {
                applyChars();
            }
        });
        addFoldButtons(right);
        right.add(viewSeg);
        right.add(javax.swing.Box.createHorizontalStrut(6));
        right.add(charsHead);
        right.add(charsField);
        right.add(charsTail);
        bar.add(right, BorderLayout.EAST);
        panel.add(bar, BorderLayout.NORTH);
        updateViewBar();
    }

    /** 결과 칸 머리 띠: [모두 접기] [모두 펴기] [골라 접기 ▾]. 접을 구간이 없으면 흐리게 */
    private void addFoldButtons(JPanel right) {
        final Fold fold = Fold.of(output);
        if (fold == null) {
            return;
        }
        final JButton foldAll = smallHeadButton("\ubaa8\ub450 \uc811\uae30", "\uc11c\ube0c\ucffc\ub9ac\u00b7\uc808\u00b7CASE\u00b7\ud0dc\uadf8\ub97c \ubaa8\ub450 \uc811\uc5b4 \ubc14\uae65 \uad6c\uc870\ub9cc \ubd05\ub2c8\ub2e4.");
        final JButton unfoldAll = smallHeadButton("\ubaa8\ub450 \ud3b4\uae30", "\uc811\uc740 \uacf3\uc744 \ubaa8\ub450 \ud3c5\ub2c8\ub2e4.");
        final JButton pick = smallHeadButton("\uace8\ub77c \uc811\uae30", "SELECT \ubaa9\ub85d\ub9cc, \uc11c\ube0c\ucffc\ub9ac\ub9cc\ucc98\ub7fc \ud55c \uc885\ub958\ub9cc \uc811\uc2b5\ub2c8\ub2e4.");
        foldAll.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                fold.setAll(true);
            }
        });
        unfoldAll.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                fold.setAll(false);
            }
        });
        pick.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                fold.menu().show(pick, 0, pick.getHeight());
            }
        });
        Runnable sync = new Runnable() {
            public void run() {
                foldAll.setEnabled(fold.hasRegions());
                pick.setEnabled(fold.hasRegions());
                unfoldAll.setEnabled(fold.hasFolded());
            }
        };
        fold.listen(sync);
        sync.run();
        right.add(foldAll);
        right.add(unfoldAll);
        right.add(pick);
        right.add(javax.swing.Box.createHorizontalStrut(8));
    }

    /** 결과가 정렬 결과일 때만 [정렬 | 압축] 을 쓸 수 있다. 글자 수 칸은 압축 보기일 때만 */
    private void updateViewBar() {
        if (viewSeg == null) {
            return;
        }
        boolean can = formattedText != null;
        viewSeg.setEnabled(can);
        viewSeg.setSelected(compressView ? 1 : 0);
        boolean on = can && compressView;
        charsHead.setEnabled(on);
        charsField.setEnabled(on);
        charsTail.setEnabled(on);
    }

    private void setCompressView(boolean on) {
        compressView = on;
        updateViewBar();
        if (formattedText == null) {
            return;
        }
        String note = showResultView();
        setStatus(note != null ? note : "\uc815\ub82c \ubcf4\uae30\ub85c \ubc14\uafe8\uc2b5\ub2c8\ub2e4.", STATUS_OK);
    }

    private void applyChars() {
        int v;
        try {
            v = Integer.parseInt(charsField.getText().trim());
        } catch (NumberFormatException ex) {
            v = -1;
        }
        if (v < SqlMateEngine.Compressor.MIN_CHARS) {
            charsField.setText(String.valueOf(compressChars));
            setStatus("\uc904\ub2f9 \uae00\uc790 \uc218\ub294 " + SqlMateEngine.Compressor.MIN_CHARS + " \uc774\uc0c1 \uc22b\uc790\ub85c \uc785\ub825\ud558\uc138\uc694.", STATUS_WARN);
            return;
        }
        if (v == compressChars) {
            return;
        }
        compressChars = v;
        if (compressView && formattedText != null) {
            setStatus(showResultView(), STATUS_OK);
        }
    }

    /**
     * 결과 칸에 지금 보기(정렬/압축)대로 마지막 정렬 결과를 넣는다.
     * @return 압축 보기면 상태 줄에 붙일 안내, 정렬 보기면 null
     */
    private String showResultView() {
        if (formattedText == null) {
            return null;
        }
        String text = formattedText;
        String note = null;
        if (compressView) {
            SqlMateEngine.Compressor.Result r = SqlMateEngine.Compressor.compress(formattedText, compressChars);
            text = r.text;
            if (!r.verified) {
                note = "\uc555\ucd95 \uc804\ud6c4 \ud1a0\ud070\uc774 \ub2ec\ub77c \uc815\ub82c \uacb0\uacfc\ub97c \uadf8\ub300\ub85c \ubcf4\uc5ec \uc90d\ub2c8\ub2e4.";
            } else {
                note = "\uc555\ucd95: " + r.lines + "\uc904, \uac00\uc7a5 \uae34 \uc904 " + r.longest + "\uae00\uc790"
                        + (r.over > 0 ? " (\ubb38\uc790\uc5f4\u00b7\uc8fc\uc11d\uc774 \uae38\uc5b4 " + compressChars + "\uae00\uc790\ub97c \ub118\ub294 \uc904 " + r.over + "\uac1c)" : "") + ".";
            }
            setResultTitle("\uc555\ucd95 \uacb0\uacfc (\uacf5\ubc31 \uc904\uc784 \u00b7 \uc904\ub2f9 " + compressChars + "\uae00\uc790 \uc774\ud558 \u00b7 " + r.lines + "\uc904)");
        } else {
            setResultTitle(RES_TITLE);
        }
        output.getHighlighter().removeAllHighlights();
        output.setText(text);
        SqlSyntax.recolor(output);
        output.setCaretPosition(0);
        aliasLinks = SqlMateEngine.AliasLinks.find(text);
        jumpBack.clear();
        return note;
    }

    private JPanel titled(String title, JTextComponent area) {
        return titled(title, area, false);
    }

    private JPanel titled(String title, JTextComponent area, boolean gutter) {
        // 머리 띠(굵은 제목) + 얇은 테두리
        JPanel panel = new JPanel(new BorderLayout());
        panel.setBorder(BorderFactory.createLineBorder(Look.LINE));
        JLabel head = new JLabel(title);
        head.setFont(Look.ui(Font.BOLD, 12));
        head.setForeground(Look.TEXT);
        head.setOpaque(true);
        head.setBackground(Look.HEADER);
        head.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(0, 0, 1, 0, Look.LINE),
                BorderFactory.createEmptyBorder(5, 8, 5, 8)));
        panel.add(head, BorderLayout.NORTH);
        panel.putClientProperty("head", head);
        JScrollPane sp = new JScrollPane(area);
        sp.setBorder(BorderFactory.createEmptyBorder());
        if (gutter) {
            sp.setRowHeaderView(new LineGutter(area));
        }
        sp.setPreferredSize(new Dimension(500, 200));
        panel.add(sp, BorderLayout.CENTER);
        return panel;
    }

    private static boolean hasWarnings(List<SqlTokenizer.Issue> issues) {
        for (SqlTokenizer.Issue i : issues) {
            if (i.warning) {
                return true;
            }
        }
        return false;
    }

    /** 마지막 변환의 결과 컬럼 (고르기 목록) */
    private void setOutputColumns(List<String> cols) {
        outputColumns.clear();
        outputColumns.addAll(cols);
        if (pickBtn == null) {
            return;
        }
        pickBtn.setEnabled(!cols.isEmpty());
        pickBtn.setText(cols.isEmpty() ? "\ubaa9\ub85d\uc5d0\uc11c \uace0\ub974\uae30\u2026" : "\ubaa9\ub85d\uc5d0\uc11c \uace0\ub974\uae30 (" + cols.size() + ")\u2026");
        traceHint.setText(cols.isEmpty() ? "\ubcc0\ud658\ud558\uba74 \uacb0\uacfc \uceec\ub7fc \ubaa9\ub85d\uc5d0\uc11c \uace0\ub97c \uc218 \uc788\uc2b5\ub2c8\ub2e4. \uc9c1\uc811 \uc801\uc5b4\ub3c4 \ub429\ub2c8\ub2e4 (\uc5ec\ub7ec \uac1c\uba74 \uc27c\ud45c)."
                : "\uc9c1\uc811 \uc801\uac70\ub098 \ubaa9\ub85d\uc5d0\uc11c \uace0\ub974\uace0 Enter. \uacb0\uacfc \uce78\uc5d0\uc11c \uceec\ub7fc\uc744 \uc624\ub978\ucabd \ud074\ub9ad\ud574\ub3c4 \ub429\ub2c8\ub2e4.");
    }

    /** 결과 컬럼이 많을 때(SELECT 100개 등)를 위한 고르기 창: 찾기 + 체크 목록 */
    private void openPicker() {
        if (outputColumns.isEmpty()) {
            return;
        }
        final JDialog d = new JDialog(this, "\ucd94\uc801\ud560 \uceec\ub7fc \uace0\ub974\uae30", true);
        d.setLayout(new BorderLayout(0, 0));
        final List<String> cols = new ArrayList<String>(outputColumns);
        final boolean[] on = new boolean[cols.size()];
        java.util.Set<String> now = traceSet();
        for (int i = 0; i < cols.size(); i++) {
            on[i] = now.contains(cols.get(i).toUpperCase(java.util.Locale.ROOT));
        }
        final JLabel count = new JLabel(" ");
        count.setForeground(Look.MUTED);
        count.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, 10));
        final javax.swing.table.AbstractTableModel m = new javax.swing.table.AbstractTableModel() {
            public int getRowCount() {
                return cols.size();
            }

            public int getColumnCount() {
                return 3;
            }

            public String getColumnName(int c) {
                return c == 0 ? "" : c == 1 ? "\uc21c\uc11c" : "\uacb0\uacfc \uceec\ub7fc";
            }

            public Class<?> getColumnClass(int c) {
                return c == 0 ? Boolean.class : c == 1 ? Integer.class : String.class;
            }

            public Object getValueAt(int r, int c) {
                return c == 0 ? (Object) Boolean.valueOf(on[r]) : c == 1 ? (Object) Integer.valueOf(r + 1) : cols.get(r);
            }

            public boolean isCellEditable(int r, int c) {
                return c == 0;
            }

            public void setValueAt(Object v, int r, int c) {
                on[r] = Boolean.TRUE.equals(v);
                fireTableCellUpdated(r, c);
            }
        };
        final Runnable recount = new Runnable() {
            public void run() {
                int n = 0;
                for (boolean b : on) {
                    n += b ? 1 : 0;
                }
                count.setText(n + "\uac1c \uace0\ub984 \u00b7 \uc804\uccb4 " + cols.size() + "\uac1c");
            }
        };
        m.addTableModelListener(new javax.swing.event.TableModelListener() {
            public void tableChanged(javax.swing.event.TableModelEvent e) {
                recount.run();
            }
        });
        final JTable t = new JTable(m);
        final javax.swing.table.TableRowSorter<javax.swing.table.AbstractTableModel> sorter =
                new javax.swing.table.TableRowSorter<javax.swing.table.AbstractTableModel>(m);
        t.setRowSorter(sorter);
        t.setRowHeight(24);
        t.setShowGrid(false);
        t.setIntercellSpacing(new Dimension(0, 0));
        t.setFillsViewportHeight(true);
        t.getTableHeader().setReorderingAllowed(false);
        t.getColumnModel().getColumn(0).setMaxWidth(36);
        t.getColumnModel().getColumn(1).setMaxWidth(56);
        t.setFont(Look.mono(13));
        javax.swing.table.DefaultTableCellRenderer padR = new javax.swing.table.DefaultTableCellRenderer() {
            public java.awt.Component getTableCellRendererComponent(JTable tb, Object v, boolean sel, boolean f, int r, int c) {
                super.getTableCellRendererComponent(tb, v, sel, false, r, c);
                setBorder(BorderFactory.createEmptyBorder(0, 4, 0, 10));
                setHorizontalAlignment(javax.swing.SwingConstants.RIGHT);
                setForeground(sel ? tb.getSelectionForeground() : Look.MUTED);
                return this;
            }
        };
        t.getColumnModel().getColumn(1).setCellRenderer(padR);
        t.getColumnModel().getColumn(2).setCellRenderer(new javax.swing.table.DefaultTableCellRenderer() {
            public java.awt.Component getTableCellRendererComponent(JTable tb, Object v, boolean sel, boolean f, int r, int c) {
                super.getTableCellRendererComponent(tb, v, sel, false, r, c);
                setBorder(BorderFactory.createEmptyBorder(0, 10, 0, 6));
                return this;
            }
        });
        // 한 번 클릭으로 체크가 바뀌게 (줄 어디를 눌러도)
        t.addMouseListener(new java.awt.event.MouseAdapter() {
            public void mouseClicked(java.awt.event.MouseEvent e) {
                int vr = t.rowAtPoint(e.getPoint());
                if (vr < 0 || t.columnAtPoint(e.getPoint()) == 0) {
                    return;
                }
                int r = t.convertRowIndexToModel(vr);
                m.setValueAt(Boolean.valueOf(!on[r]), r, 0);
            }
        });
        final JTextField find = new JTextField();
        find.setToolTipText("\uceec\ub7fc \uc774\ub984 \uc77c\ubd80\ub97c \uc801\uc73c\uba74 \uac78\ub7ec \ubcf4\uc5ec \uc90d\ub2c8\ub2e4. Enter \ub294 \ubcf4\uc774\ub294 \uc904\uc774 \ud558\ub098\uc77c \ub54c \uadf8 \uc904\uc744 \uccb4\ud06c\ud569\ub2c8\ub2e4.");
        find.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            private void apply() {
                final String q = find.getText().trim().toUpperCase(java.util.Locale.ROOT);
                sorter.setRowFilter(q.isEmpty() ? null : new javax.swing.RowFilter<javax.swing.table.AbstractTableModel, Integer>() {
                    public boolean include(Entry<? extends javax.swing.table.AbstractTableModel, ? extends Integer> en) {
                        return cols.get(en.getIdentifier()).toUpperCase(java.util.Locale.ROOT).contains(q);
                    }
                });
            }

            public void insertUpdate(javax.swing.event.DocumentEvent e) {
                apply();
            }

            public void removeUpdate(javax.swing.event.DocumentEvent e) {
                apply();
            }

            public void changedUpdate(javax.swing.event.DocumentEvent e) {
                apply();
            }
        });
        find.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                if (t.getRowCount() == 1) {
                    int r = t.convertRowIndexToModel(0);
                    m.setValueAt(Boolean.TRUE, r, 0);
                    find.selectAll();
                }
            }
        });
        JPanel top = new JPanel(new BorderLayout(6, 0));
        top.setBackground(Look.tone(Color.WHITE));
        top.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        JLabel fl = new JLabel("\ucc3e\uae30");
        top.add(fl, BorderLayout.WEST);
        top.add(find, BorderLayout.CENTER);
        d.add(top, BorderLayout.NORTH);
        JScrollPane sp = new JScrollPane(t);
        sp.setBorder(BorderFactory.createMatteBorder(1, 0, 1, 0, Look.LINE));
        sp.getViewport().setBackground(Look.tone(Color.WHITE));
        d.add(sp, BorderLayout.CENTER);
        JPanel bottom = new JPanel(new BorderLayout());
        bottom.setBackground(Look.tone(Color.WHITE));
        bottom.setBorder(BorderFactory.createEmptyBorder(8, 10, 8, 8));
        bottom.add(count, BorderLayout.WEST);
        JPanel bb = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        bb.setOpaque(false);
        JButton all = new Look.FlatButton("\uc804\uccb4 \uc120\ud0dd", null, false);
        all.setToolTipText("\uc9c0\uae08 \ubcf4\uc774\ub294 \uceec\ub7fc\uc744 \ubaa8\ub450 \uccb4\ud06c\ud569\ub2c8\ub2e4 (\ucc3e\uae30\ub85c \uac78\ub800\uc73c\uba74 \uac78\ub9b0 \uac83\ub9cc).");
        all.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                for (int v = 0; v < t.getRowCount(); v++) {
                    on[t.convertRowIndexToModel(v)] = true;
                }
                m.fireTableDataChanged();
            }
        });
        JButton none = new Look.FlatButton("\uc804\uccb4 \ud574\uc81c", null, false);
        none.setToolTipText("\uc9c0\uae08 \ubcf4\uc774\ub294 \uceec\ub7fc\uc758 \uccb4\ud06c\ub97c \ubaa8\ub450 \ud489\ub2c8\ub2e4 (\ucc3e\uae30\ub85c \uac78\ub800\uc73c\uba74 \uac78\ub9b0 \uac83\ub9cc).");
        none.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                for (int v = 0; v < t.getRowCount(); v++) {
                    on[t.convertRowIndexToModel(v)] = false;
                }
                m.fireTableDataChanged();
            }
        });
        JButton cancel = new Look.FlatButton("\ucde8\uc18c", null, false);
        cancel.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                d.dispose();
            }
        });
        JButton go = new Look.FlatButton("\ucd94\uc801", Look.icon("run", Color.WHITE), true);
        go.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < cols.size(); i++) {
                    if (on[i]) {
                        sb.append(sb.length() > 0 ? ", " : "").append(cols.get(i));
                    }
                }
                d.dispose();
                traceField.setText(sb.toString());
                run();
                selectTraceTab();
            }
        });
        bb.add(all);
        bb.add(none);
        bb.add(cancel);
        bb.add(go);
        bottom.add(bb, BorderLayout.EAST);
        d.add(bottom, BorderLayout.SOUTH);
        d.getRootPane().setDefaultButton(go);
        d.getRootPane().registerKeyboardAction(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                d.dispose();
            }
        }, KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);
        recount.run();
        Look.style(d.getRootPane());
        d.setSize(480, 520);
        d.setLocationRelativeTo(pickBtn);
        pickDialog = d;
        d.setVisible(true);
        pickDialog = null;
    }

    /** 추적 컬럼 칸에 적힌 이름들 (대문자) */
    private java.util.Set<String> traceSet() {
        java.util.Set<String> out = new java.util.LinkedHashSet<String>();
        for (String c : traceField.getText().split(",")) {
            if (!c.trim().isEmpty()) {
                out.add(c.trim().toUpperCase(java.util.Locale.ROOT));
            }
        }
        return out;
    }

    /** 정렬 결과에서 오른쪽 클릭한 낱말이 결과 컬럼이면 "\uc774 \uceec\ub7fc \ucd94\uc801" */
    private void installTracePopup() {
        output.addMouseListener(new java.awt.event.MouseAdapter() {
            public void mousePressed(java.awt.event.MouseEvent e) {
                maybePopup(e);
            }

            public void mouseReleased(java.awt.event.MouseEvent e) {
                maybePopup(e);
            }

            private void maybePopup(java.awt.event.MouseEvent e) {
                if (!e.isPopupTrigger()) {
                    return;
                }
                final String col = columnAt(e.getPoint());
                javax.swing.JPopupMenu m = new javax.swing.JPopupMenu();
                if (col != null) {
                    javax.swing.JMenuItem it = new javax.swing.JMenuItem("'" + col + "' \uceec\ub7fc \ucd94\uc801");
                    it.addActionListener(new ActionListener() {
                        public void actionPerformed(ActionEvent ev) {
                            traceField.setText(col);
                            run();
                            selectTraceTab();
                        }
                    });
                    m.add(it);
                } else {
                    javax.swing.JMenuItem it = new javax.swing.JMenuItem(outputColumns.isEmpty()
                            ? "\ucd94\uc801\ud560 \uceec\ub7fc\uc774 \uc5c6\uc2b5\ub2c8\ub2e4 (SELECT \ub97c \ubcc0\ud658\ud55c \ub4a4 \uc4f8 \uc218 \uc788\uc2b5\ub2c8\ub2e4)"
                            : "\uacb0\uacfc \uceec\ub7fc \uc774\ub984(SELECT \ubaa9\ub85d\uc758 \uceec\ub7fc\u00b7\ubcc4\uce6d) \uc704\uc5d0\uc11c \uc624\ub978\ucabd \ud074\ub9ad\ud558\uc138\uc694");
                    it.setEnabled(false);
                    m.add(it);
                }
                m.show(output, e.getX(), e.getY());
            }
        });
    }

    private void selectTraceTab() {
        for (int i = 0; i < logTabs.getTabCount(); i++) {
            if (logTabs.getTitleAt(i).startsWith(TRACE_TAB)) {
                logTabs.setSelectedIndex(i);
                setBottomFolded(false);
            }
        }
    }

    /** 결과 칸 좌표의 낱말 (점 뒤 이름) 이 결과 컬럼이면 그 이름, 아니면 null */
    String columnAt(java.awt.Point pt) {
        if (outputColumns.isEmpty()) {
            return null;
        }
        @SuppressWarnings("deprecation")
        int pos = output.viewToModel(pt);
        String text = output.getText();
        if (pos < 0 || pos > text.length()) {
            return null;
        }
        int a = pos;
        int b = pos;
        while (a > 0 && identChar(text.charAt(a - 1))) {
            a--;
        }
        while (b < text.length() && identChar(text.charAt(b))) {
            b++;
        }
        if (a >= b) {
            return null;
        }
        String w = text.substring(a, b);
        for (String c : outputColumns) {
            if (c.equalsIgnoreCase(w)) {
                return c;
            }
        }
        return null;
    }

    private static boolean identChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '$' || c == '#';
    }

    /** 결과 칸: 테이블 별칭에 마우스를 올리면 손가락·밑줄·설명, 짧게 클릭하면 정의(FROM/JOIN) 줄로 이동. Alt+← 로 돌아온다 */
    private void installAliasJump() {
        // 인라인 뷰·WITH 설명창은 내용이 길어 읽을 시간을 넉넉히 준다
        javax.swing.ToolTipManager.sharedInstance().setDismissDelay(20000);
        output.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            public void insertUpdate(javax.swing.event.DocumentEvent e) {
                aliasLinks = new ArrayList<SqlMateEngine.AliasLinks.Link>();
            }

            public void removeUpdate(javax.swing.event.DocumentEvent e) {
                aliasLinks = new ArrayList<SqlMateEngine.AliasLinks.Link>();
            }

            public void changedUpdate(javax.swing.event.DocumentEvent e) {
            }
        });
        output.addMouseMotionListener(new java.awt.event.MouseMotionAdapter() {
            public void mouseMoved(java.awt.event.MouseEvent e) {
                setHover(linkAt(e.getPoint()));
            }
        });
        output.addMouseListener(new java.awt.event.MouseAdapter() {
            public void mouseExited(java.awt.event.MouseEvent e) {
                setHover(null);
            }

            public void mouseClicked(java.awt.event.MouseEvent e) {
                if (e.getButton() != java.awt.event.MouseEvent.BUTTON1 || e.getClickCount() != 1 || e.isShiftDown()
                        || output.getSelectionStart() != output.getSelectionEnd()) {
                    return;
                }
                SqlMateEngine.AliasLinks.Link l = linkAt(e.getPoint());
                if (l != null) {
                    jumpTo(l);
                }
            }
        });
        output.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_LEFT,
                java.awt.event.InputEvent.ALT_DOWN_MASK), "aliasBack");
        output.getActionMap().put("aliasBack", new javax.swing.AbstractAction() {
            public void actionPerformed(ActionEvent e) {
                jumpBackNow();
            }
        });
    }

    /** 마우스 자리의 별칭 링크 (글자 위에 정말 있을 때만) */
    SqlMateEngine.AliasLinks.Link linkAt(java.awt.Point pt) {
        if (aliasLinks.isEmpty()) {
            return null;
        }
        @SuppressWarnings("deprecation")
        int pos = output.viewToModel(pt);
        if (pos < 0) {
            return null;
        }
        for (SqlMateEngine.AliasLinks.Link l : aliasLinks) {
            if (pos >= l.refStart && pos <= l.refEnd) {
                try {
                    @SuppressWarnings("deprecation")
                    java.awt.Rectangle a = output.modelToView(l.refStart);
                    @SuppressWarnings("deprecation")
                    java.awt.Rectangle b = output.modelToView(l.refEnd);
                    if (a != null && b != null && pt.x >= a.x && pt.x <= b.x && pt.y >= a.y && pt.y <= a.y + a.height) {
                        return l;
                    }
                } catch (javax.swing.text.BadLocationException ignore) {
                    return null;
                }
            }
        }
        return null;
    }

    private void setHover(SqlMateEngine.AliasLinks.Link l) {
        if (l == hoverLink) {
            return;
        }
        hoverLink = l;
        if (hoverTag != null) {
            output.getHighlighter().removeHighlight(hoverTag);
            hoverTag = null;
        }
        for (Object o : hoverMarks) {
            output.getHighlighter().removeHighlight(o);
        }
        hoverMarks.clear();
        if (l == null) {
            output.setCursor(java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.TEXT_CURSOR));
            output.setToolTipText(null);
            return;
        }
        output.setCursor(java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.HAND_CURSOR));
        try {
            hoverTag = output.getHighlighter().addHighlight(l.refStart, l.refEnd, new UnderlinePainter(Look.ACCENT));
            // 같은 정의를 가리키는 별칭은 모두 연한 파랑, 정의 자리는 조금 진하게
            for (SqlMateEngine.AliasLinks.Link o : aliasLinks) {
                if (o.defStart == l.defStart && o.defEnd == l.defEnd) {
                    hoverMarks.add(output.getHighlighter().addHighlight(o.refStart, o.refEnd, ALIAS_USE));
                }
            }
            hoverMarks.add(output.getHighlighter().addHighlight(l.defStart, l.defEnd, ALIAS_DEF));
        } catch (javax.swing.text.BadLocationException ignore) {
            hoverTag = null;
        }
        String desc = null;
        try {
            TableSpec spec = buildSpec();
            String tn = l.table == null ? "" : l.table.substring(l.table.lastIndexOf('.') + 1);
            desc = spec == null ? null : spec.tableDesc(tn);
        } catch (RuntimeException ignore) {
            desc = null;
        }
        StringBuilder tip = new StringBuilder("<html><b>").append(esc(l.alias)).append("</b> = ");
        if (l.kind == 1) {
            tip.append("\uc778\ub77c\uc778 \ubdf0 (\uad04\ud638 \uc548 SELECT)");
        } else if (l.kind == 2) {
            tip.append("WITH \ub85c \ub9cc\ub4e0 \uc774\ub984").append(l.alias.equals(l.table) ? "" : " " + esc(l.table));
        } else {
            tip.append(esc(l.table)).append(desc != null && !desc.isEmpty() ? " (" + esc(desc) + ")" : "");
        }
        tip.append(" \u00b7 ").append(lineOf(l.defStart)).append("\ud589");
        if (l.bodyStart >= 0 && l.bodyEnd > l.bodyStart) {
            if (!l.sources.isEmpty()) {
                // \ub9ce\uc73c\uba74 \ud55c \uc904\uc5d0 4\uac1c\uc529, 12\uac1c\uae4c\uc9c0 \ubcf4\uc774\uace0 \ub098\uba38\uc9c0\ub294 \uac1c\uc218\ub9cc (\uc124\uba85\ucc3d\uc774 \ud654\uba74\ubcf4\ub2e4 \ub113\uc5b4\uc9c0\uc9c0 \uc54a\uac8c)
                int n = l.sources.size();
                tip.append("<br>\uc77d\ub294 \ud14c\uc774\ube14 ").append(n).append("\uac1c:<b>");
                int show = n > 12 ? 11 : n;
                for (int k = 0; k < show; k++) {
                    tip.append(k % 4 == 0 ? "<br>&nbsp;&nbsp;" : ", ").append(esc(l.sources.get(k)));
                }
                if (show < n) {
                    tip.append("</b><span style='color:" + Look.hex("#6B7280") + "'> \uc678 ").append(n - show).append("\uac1c</span><b>");
                }
                tip.append("</b>");
            }
            tip.append(bodyPreview(l.bodyStart, l.bodyEnd));
        }
        tip.append("<br><span style='color:" + Look.hex("#6B7280") + "'>\ud074\ub9ad\ud558\uba74 \uadf8 \uc904\ub85c \uc774\ub3d9, Alt+\u2190 \ub85c \ub3cc\uc544\uc624\uae30</span></html>");
        output.setToolTipText(tip.toString());
    }

    /** \uad04\ud638 \ubcf8\ubb38 \uc55e \uba87 \uc904\uc744 \uc124\uba85\ucc3d\uc6a9 HTML \ub85c (\ub4e4\uc5ec\uc4f0\uae30\ub294 \ub9de\ucdb0\uc11c \uc904\uc778\ub2e4) */
    private String bodyPreview(int start, int end) {
        final int maxLines = 10;
        final int maxCols = 90;
        String text;
        try {
            int len = output.getDocument().getLength();
            text = output.getDocument().getText(Math.min(start + 1, len), Math.max(0, Math.min(end - 1, len) - Math.min(start + 1, len)));
        } catch (javax.swing.text.BadLocationException e) {
            return "";
        }
        // 첫 줄이 "(" 바로 뒤에서 시작하면 그 칸만큼 앞을 채워 다른 줄과 들여쓰기를 맞춘다
        if (!text.startsWith("\n")) {
            try {
                javax.swing.text.Element root = output.getDocument().getDefaultRootElement();
                int col = start + 1 - root.getElement(root.getElementIndex(start)).getStartOffset();
                StringBuilder pad = new StringBuilder();
                for (int k = 0; k < col; k++) {
                    pad.append(' ');
                }
                text = pad + text;
            } catch (RuntimeException ignore) {
                // 그대로 둔다
            }
        }
        List<String> lines = new ArrayList<String>();
        for (String ln : text.split("\n", -1)) {
            if (lines.isEmpty() && ln.trim().isEmpty()) {
                continue;
            }
            lines.add(ln.replace("\t", "    "));
        }
        while (!lines.isEmpty() && lines.get(lines.size() - 1).trim().isEmpty()) {
            lines.remove(lines.size() - 1);
        }
        if (lines.isEmpty()) {
            return "";
        }
        int indent = Integer.MAX_VALUE;
        for (int k = 0; k < lines.size(); k++) {
            String ln = lines.get(k);
            if (!ln.trim().isEmpty()) {
                int n = 0;
                while (n < ln.length() && ln.charAt(n) == ' ') {
                    n++;
                }
                indent = Math.min(indent, n);
            }
        }
        if (indent == Integer.MAX_VALUE) {
            indent = 0;
        }
        StringBuilder b = new StringBuilder("<div style='margin:4px 0 2px 0;padding:4px 6px;background:" + Look.hex("#F8FAFC") + ";font-family:monospaced;font-size:10px'>");
        int shown = Math.min(maxLines, lines.size());
        for (int k = 0; k < shown; k++) {
            String ln = lines.get(k);
            ln = ln.length() >= indent ? ln.substring(indent) : ln.trim();
            if (ln.length() > maxCols) {
                ln = ln.substring(0, maxCols) + " \u2026";
            }
            b.append(k == 0 ? "" : "<br>").append(esc(ln).replace(" ", "&nbsp;"));
        }
        if (lines.size() > shown) {
            b.append("<br><span style='color:" + Look.hex("#6B7280") + "'>\u2026 (").append(lines.size() - shown).append("\uc904 \ub354)</span>");
        }
        return b.append("</div>").toString();
    }

    private static String esc(String s) {
        return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private int lineOf(int offset) {
        javax.swing.text.Element root = output.getDocument().getDefaultRootElement();
        return root.getElementIndex(offset) + 1;
    }

    private void jumpTo(SqlMateEngine.AliasLinks.Link l) {
        rememberSpot();
        showOffset(l.defStart, l.defEnd);
        String what = l.kind == 1 ? "\uc778\ub77c\uc778 \ubdf0" : l.kind == 2 ? "WITH \uc774\ub984 " + l.table : l.table;
        setStatus("'" + l.alias + "' \uc740(\ub294) " + lineOf(l.defStart) + "\ud589\uc758 " + what + " \uc785\ub2c8\ub2e4. Alt+\u2190 \ub85c \ub3cc\uc544\uac11\ub2c8\ub2e4.");
    }

    private void jumpBackNow() {
        int[] b = jumpBack.poll();
        if (b == null) {
            return;
        }
        output.setCaretPosition(Math.min(b[0], output.getDocument().getLength()));
        output.scrollRectToVisible(new java.awt.Rectangle(b[1], b[2], output.getVisibleRect().width, output.getVisibleRect().height));
        setStatus("\uc6d0\ub798 \uc790\ub9ac\ub85c \ub3cc\uc544\uc654\uc2b5\ub2c8\ub2e4.");
    }

    /** 결과 칸: 그 자리를 위에서 1/3쯤 보이게 하고 잠깐 노랗게 칠한다 (모든 이동이 같은 모양) */
    private void showOffset(int start, int end) {
        output.requestFocusInWindow();
        showIn(output, start, end);
    }

    /** c 의 start 로 커서를 옮겨 위에서 1/3쯤 보이게 하고, 줄은 연한 노랑·[start,end) 는 진한 노랑으로 잠깐 칠한다 */
    private static void showIn(JTextComponent c, int start, int end) {
        try {
            start = Math.max(0, Math.min(start, c.getDocument().getLength()));
            c.setCaretPosition(start);
            @SuppressWarnings("deprecation") // JDK 9+ deprecated, 1.8 에는 modelToView2D 가 없다
            java.awt.Rectangle r = c.modelToView(start);
            if (r != null) {
                java.awt.Rectangle vr = c.getVisibleRect();
                int y = Math.max(0, r.y - vr.height / 3);
                c.scrollRectToVisible(new java.awt.Rectangle(vr.x, y, 1, vr.height));
            }
            flash(c, start, end);
        } catch (javax.swing.text.BadLocationException ignore) {
            // 위치가 바뀌었으면 이동하지 않는다
        }
    }

    /** 결과 칸 이동 전에 지금 자리를 기억한다 (Alt+← 로 돌아오기) */
    private void rememberSpot() {
        java.awt.Rectangle vr = output.getVisibleRect();
        jumpBack.push(new int[] {output.getCaretPosition(), vr.x, vr.y});
        if (jumpBack.size() > 50) {
            jumpBack.removeLast();
        }
    }

    /** 글자 아래 밑줄 */
    static final class UnderlinePainter implements javax.swing.text.Highlighter.HighlightPainter {
        private final Color c;

        UnderlinePainter(Color c) {
            this.c = c;
        }

        public void paint(Graphics g, int p0, int p1, java.awt.Shape bounds, javax.swing.text.JTextComponent t) {
            try {
                @SuppressWarnings("deprecation")
                java.awt.Rectangle a = t.modelToView(p0);
                @SuppressWarnings("deprecation")
                java.awt.Rectangle b = t.modelToView(p1);
                g.setColor(c);
                int y = a.y + a.height - 2;
                g.fillRect(a.x, y, Math.max(1, b.x - a.x), 2);
            } catch (javax.swing.text.BadLocationException ignore) {
                // 그리지 않는다
            }
        }
    }

    /** 탭 이름 줄 높이 (접었을 때 남길 높이) */
    private int tabStripHeight() {
        int h = 26;
        if (logTabs.getTabCount() > 0) {
            java.awt.Rectangle r = logTabs.getBoundsAt(0);
            if (r != null && r.height > 0) {
                h = r.y + r.height + 2;
            }
        }
        return h;
    }

    /** 아래 탭 접기/펼치기: 탭을 누르면 펼치고, 펼친 채 고른 탭을 다시 누르면 접는다 */
    private void installBottomFold() {
        logTabs.addMouseListener(new java.awt.event.MouseAdapter() {
            public void mousePressed(java.awt.event.MouseEvent e) {
                int i = logTabs.indexAtLocation(e.getX(), e.getY());
                if (i < 0) {
                    return;
                }
                if (bottomFolded) {
                    setBottomFolded(false);
                } else if (!justSelected && i == logTabs.getSelectedIndex()) {
                    final int sel = i;
                    SwingUtilities.invokeLater(new Runnable() {
                        public void run() {
                            if (logTabs.getSelectedIndex() == sel) {
                                setBottomFolded(true);
                            }
                        }
                    });
                }
            }
        });
        logTabs.addChangeListener(new javax.swing.event.ChangeListener() {
            public void stateChanged(javax.swing.event.ChangeEvent e) {
                justSelected = true;
                SwingUtilities.invokeLater(new Runnable() {
                    public void run() {
                        justSelected = false;
                    }
                });
                if (bottomFolded && logTabs.getSelectedIndex() > 0) {
                    setBottomFolded(false);
                }
            }
        });
        for (int t = 0; t < logTabs.getTabCount(); t++) {
            logTabs.setToolTipTextAt(t, "\ud0ed\uc744 \ub204\ub974\uba74 \ud3bc\uce58\uace0, \uace0\ub978 \ud0ed\uc744 \ud55c \ubc88 \ub354 \ub204\ub974\uba74 \uc811\uc2b5\ub2c8\ub2e4.");
        }
        outSplit.addComponentListener(new java.awt.event.ComponentAdapter() {
            private boolean first = true;

            public void componentResized(java.awt.event.ComponentEvent e) {
                if (first && outSplit.getHeight() > 0) {
                    first = false;
                    if (!bottomFolded) {
                        outSplit.setDividerLocation(0.72);
                    }
                }
                if (bottomFolded) {
                    outSplit.setDividerLocation(Math.max(0, outSplit.getHeight() - outSplit.getDividerSize() - tabStripHeight()));
                }
            }
        });
    }

    void setBottomFolded(boolean fold) {
        if (outSplit == null || fold == bottomFolded) {
            return;
        }
        int full = outSplit.getHeight() - outSplit.getDividerSize();
        if (fold) {
            int loc = outSplit.getDividerLocation();
            if (loc > 0 && loc < full - tabStripHeight() - 20) {
                bottomOpenLoc = loc;
            }
            bottomFolded = true;
            outSplit.setDividerLocation(Math.max(0, full - tabStripHeight()));
            SwingUtilities.invokeLater(new Runnable() {
                public void run() {
                    if (bottomFolded) {
                        outSplit.setDividerLocation(Math.max(0, outSplit.getHeight() - outSplit.getDividerSize() - tabStripHeight()));
                    }
                }
            });
        } else {
            bottomFolded = false;
            final int to = bottomOpenLoc > 0 ? bottomOpenLoc : (int) (full * 0.72);
            outSplit.setDividerLocation(to);
            // 같은 순간에 결과 칸 내용이 바뀌면 배치가 옛 위치로 돌아가므로 한 번 더
            SwingUtilities.invokeLater(new Runnable() {
                public void run() {
                    if (!bottomFolded) {
                        outSplit.setDividerLocation(to);
                    }
                }
            });
        }
    }

    /** 입력 칸 머리 띠 오른쪽에 접기 버튼을 단다 */
    private void addFoldButton(JPanel panel) {
        JLabel head = (JLabel) panel.getClientProperty("head");
        panel.remove(head);
        JPanel bar = new JPanel(new BorderLayout());
        bar.setBackground(Look.HEADER);
        bar.setBorder(head.getBorder());
        head.setBorder(BorderFactory.createEmptyBorder());
        bar.add(head, BorderLayout.CENTER);
        inputFoldBtn = smallHeadButton("\u25c0 \uc811\uae30", "\uc785\ub825 \uce78\uc744 \uc811\uc5b4 \uacb0\uacfc\ub97c \ub113\uac8c \ubd05\ub2c8\ub2e4. \uc67c\ucabd \u25b6 \ub97c \ub204\ub974\uba74 \ub2e4\uc2dc \ud3bc\uce69\ub2c8\ub2e4.");
        inputFoldBtn.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                setInputFolded(true);
            }
        });
        bar.add(inputFoldBtn, BorderLayout.EAST);
        panel.add(bar, BorderLayout.NORTH);
        inputStrip = new JPanel(new BorderLayout());
        inputStrip.setBackground(Look.HEADER);
        inputStrip.setBorder(BorderFactory.createLineBorder(Look.LINE));
        JButton open = smallHeadButton("\u25b6", "\uc785\ub825 \uce78 \ud3bc\uce58\uae30");
        open.setBorder(BorderFactory.createEmptyBorder(4, 0, 4, 0));
        open.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                setInputFolded(false);
            }
        });
        inputStrip.add(open, BorderLayout.NORTH);
        JLabel v = new JLabel("<html><div style='text-align:center'>\uc785<br>\ub825</div></html>", javax.swing.SwingConstants.CENTER);
        v.setForeground(Look.MUTED);
        v.setVerticalAlignment(javax.swing.SwingConstants.TOP);
        v.setBorder(BorderFactory.createEmptyBorder(8, 0, 0, 0));
        inputStrip.add(v, BorderLayout.CENTER);
        inputStrip.setPreferredSize(new Dimension(30, 100));
        inputStrip.setMinimumSize(new Dimension(30, 0));
        inputStrip.addMouseListener(new java.awt.event.MouseAdapter() {
            public void mouseClicked(java.awt.event.MouseEvent e) {
                setInputFolded(false);
            }
        });
    }

    private static JButton smallHeadButton(String text, String tip) {
        JButton b = new Look.FlatButton(text, null, false);
        b.setBorder(BorderFactory.createEmptyBorder(1, 8, 1, 8));
        b.setFont(Look.ui(Font.PLAIN, 11));
        b.setToolTipText(tip);
        return b;
    }

    void setInputFolded(boolean fold) {
        if (mainSplit == null || fold == inputFolded) {
            return;
        }
        inputFolded = fold;
        if (fold) {
            inputOpenLoc = mainSplit.getDividerLocation();
            mainSplit.setLeftComponent(inputStrip);
            mainSplit.setDividerLocation(30);
        } else {
            mainSplit.setLeftComponent(inPanel);
            mainSplit.setDividerLocation(inputOpenLoc > 0 ? inputOpenLoc : (int) (mainSplit.getWidth() * 0.45));
            input.requestFocusInWindow();
        }
        mainSplit.revalidate();
        mainSplit.repaint();
    }

    private void scheduleRecolor() {
        SwingUtilities.invokeLater(new Runnable() {
            public void run() {
                SqlSyntax.recolor(input);
            }
        });
    }

    /** 텍스트 영역 왼쪽에 줄 번호를 그리는 거터. JScrollPane 의 행 머리글로 붙여 함께 스크롤된다. */
    static final String L_FOLD_TIP = "\u25be/\u25b8 \ub97c \ub204\ub974\uba74 SELECT \ubaa9\ub85d\u00b7\uc808\u00b7\uc11c\ube0c\ucffc\ub9ac\u00b7CASE\u00b7\ub3d9\uc801 \ud0dc\uadf8\ub97c \uc811\uac70\ub098 \ud3c5\ub2c8\ub2e4. \uc624\ub978\ucabd \ud074\ub9ad: \ubaa8\ub450 \uc811\uae30/\ud3b4\uae30, \uace8\ub77c \uc811\uae30";

    /**
     * 결과 칸 접기: 여러 줄에 걸친 서브쿼리·CASE…END·iBatis 동적 태그를 줄 단위로 접는다.
     * 문서 글은 그대로 두고(복사·저장·이동·강조는 원문 기준) 숨은 줄의 높이만 0 으로 그린다.
     * 숨은 줄로 커서가 가면(로그·트리에서 이동 등) 그 구간을 자동으로 편다.
     */
    static final class Fold {
        static final String KEY = "sqlmate.fold";

        /** 구간 종류 (골라 접기 메뉴 단위) */
        static final int K_SUB = 0;     // 서브쿼리·인라인 뷰
        static final int K_WITH = 1;    // WITH 블록 하나 (이름 AS ( … ))
        static final int K_CASE = 2;    // CASE … END
        static final int K_TAG = 3;     // iBatis 동적 태그
        static final int K_SELECT = 4;  // SELECT 목록
        static final int K_CLAUSE = 5;  // FROM·JOIN·WHERE·GROUP BY·HAVING·ORDER BY 등 절
        static final int K_WITHALL = 6; // WITH 절 전체 (모두 접기·줄 번호 칸 클릭으로만)

        /** 골라 접기 메뉴 이름 (K_SUB … K_CLAUSE 순) */
        static final String[] KIND_LABEL = {"\uc11c\ube0c\ucffc\ub9ac\u00b7\uc778\ub77c\uc778 \ubdf0", "WITH \ube14\ub85d", "CASE", "iBatis \ud0dc\uadf8", "SELECT \ubaa9\ub85d", "FROM\u00b7JOIN\u00b7WHERE \ub4f1 \uc808"};

        /** 접을 수 있는 구간: 머리 줄 start ~ 끝 줄 end (0부터). tail 은 끝 줄의 닫는 부분 글(") M", "END X"), 절이면 "" */
        static final class Region {
            final int start;
            final int end;
            final String tail;
            final int kind;

            Region(int start, int end, String tail, int kind) {
                this.start = start;
                this.end = end;
                this.tail = tail;
                this.kind = kind;
            }
        }

        private final JTextPane pane;
        private final java.util.List<Region> all = new ArrayList<Region>();
        private final java.util.Map<Integer, List<Region>> byStart = new java.util.HashMap<Integer, List<Region>>();
        private final java.util.Set<Region> folded = new java.util.HashSet<Region>();
        private boolean[] hidden = new boolean[0];
        private final List<Runnable> listeners = new ArrayList<Runnable>();

        private Fold(JTextPane pane) {
            this.pane = pane;
        }

        static Fold of(JTextComponent c) {
            Object o = c.getClientProperty(KEY);
            return o instanceof Fold ? (Fold) o : null;
        }

        static void install(final JTextPane pane) {
            final Fold f = new Fold(pane);
            pane.putClientProperty(KEY, f);
            pane.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
                public void insertUpdate(javax.swing.event.DocumentEvent e) {
                    f.textChanged();
                }

                public void removeUpdate(javax.swing.event.DocumentEvent e) {
                    f.textChanged();
                }

                public void changedUpdate(javax.swing.event.DocumentEvent e) {
                    // 색만 바뀜
                }
            });
            pane.addCaretListener(new javax.swing.event.CaretListener() {
                public void caretUpdate(javax.swing.event.CaretEvent e) {
                    final int line = pane.getDocument().getDefaultRootElement().getElementIndex(e.getDot());
                    if (f.isHidden(line)) {
                        SwingUtilities.invokeLater(new Runnable() {
                            public void run() {
                                f.unfoldAround(line);
                            }
                        });
                    }
                }
            });
        }

        /** 구간·접힘 상태가 바뀌면 부른다 (줄 번호 칸, 접기 버튼) */
        void listen(Runnable r) {
            listeners.add(r);
        }

        private void fire() {
            for (Runnable r : listeners) {
                r.run();
            }
        }

        boolean isHidden(int line) {
            return line >= 0 && line < hidden.length && hidden[line];
        }

        boolean isStart(int line) {
            return byStart.containsKey(line);
        }

        /** 이 줄에서 시작하는 구간 중 접힌 것이 있나 */
        boolean isFolded(int line) {
            return regionAt(line) != null;
        }

        /** 이 줄에서 시작해 접힌 구간 중 가장 긴 것 (머리 줄 표시용), 없으면 null */
        Region regionAt(int line) {
            List<Region> rs = byStart.get(line);
            if (rs != null) {
                for (Region r : rs) {
                    if (folded.contains(r)) {
                        return r;
                    }
                }
            }
            return null;
        }

        boolean hasRegions() {
            return !all.isEmpty();
        }

        boolean hasFolded() {
            return !folded.isEmpty();
        }

        int count(int kind) {
            int k = 0;
            for (Region r : all) {
                if (r.kind == kind) {
                    k++;
                }
            }
            return k;
        }

        private void textChanged() {
            String text;
            try {
                text = pane.getDocument().getText(0, pane.getDocument().getLength());
            } catch (javax.swing.text.BadLocationException e) {
                text = "";
            }
            all.clear();
            byStart.clear();
            all.addAll(scan(text));
            for (Region r : all) {
                List<Region> rs = byStart.get(r.start);
                if (rs == null) {
                    rs = new ArrayList<Region>();
                    byStart.put(r.start, rs);
                }
                rs.add(r); // scan 이 긴 것부터 준다
            }
            folded.clear();
            hidden = new boolean[pane.getDocument().getDefaultRootElement().getElementCount()];
            fire();
        }

        /** 줄 번호 칸 클릭: 이 줄의 구간이 접혀 있으면 모두 펴고, 아니면 가장 긴 구간을 접는다 */
        void toggle(int line) {
            List<Region> rs = byStart.get(line);
            if (rs == null) {
                return;
            }
            if (isFolded(line)) {
                folded.removeAll(rs);
            } else {
                folded.add(rs.get(0));
            }
            update();
        }

        void setAll(boolean fold) {
            folded.clear();
            if (fold) {
                folded.addAll(all);
            }
            update();
        }

        /** 이 종류만 접고 나머지는 편다 (K_CLAUSE 는 JOIN 포함) */
        void foldOnly(int kind) {
            folded.clear();
            for (Region r : all) {
                if (r.kind == kind) {
                    folded.add(r);
                }
            }
            update();
        }

        private void unfoldAround(int line) {
            boolean changed = false;
            for (java.util.Iterator<Region> it = folded.iterator(); it.hasNext();) {
                Region r = it.next();
                if (line > r.start && line <= r.end) {
                    it.remove();
                    changed = true;
                }
            }
            if (changed) {
                update();
            }
        }

        private void update() {
            javax.swing.text.Element root = pane.getDocument().getDefaultRootElement();
            int n = root.getElementCount();
            boolean[] h = new boolean[n];
            for (Region r : folded) {
                for (int i = r.start + 1; i <= r.end && i < n; i++) {
                    h[i] = true;
                }
            }
            hidden = h;
            // 커서가 숨은 줄에 있으면 위쪽 보이는 줄로 옮긴다 (그대로 두면 곧바로 다시 펴진다)
            int cl = root.getElementIndex(pane.getCaretPosition());
            if (isHidden(cl)) {
                while (cl > 0 && isHidden(cl)) {
                    cl--;
                }
                pane.setCaretPosition(root.getElement(cl).getStartOffset());
            }
            javax.swing.text.View rv = pane.getUI().getRootView(pane);
            if (rv.getViewCount() > 0) {
                javax.swing.text.View sec = rv.getView(0);
                for (int i = 0; i < sec.getViewCount(); i++) {
                    sec.getView(i).preferenceChanged(null, true, true);
                }
            }
            pane.revalidate();
            pane.repaint();
            fire();
        }

        /** 모두 접기 · 모두 펴기 · 골라 접기(종류별) 메뉴 */
        javax.swing.JPopupMenu menu() {
            javax.swing.JPopupMenu m = new javax.swing.JPopupMenu();
            javax.swing.JMenuItem allItem = new javax.swing.JMenuItem("\ubaa8\ub450 \uc811\uae30");
            allItem.addActionListener(new ActionListener() {
                public void actionPerformed(ActionEvent e) {
                    setAll(true);
                }
            });
            javax.swing.JMenuItem none = new javax.swing.JMenuItem("\ubaa8\ub450 \ud3b4\uae30");
            none.addActionListener(new ActionListener() {
                public void actionPerformed(ActionEvent e) {
                    setAll(false);
                }
            });
            allItem.setEnabled(!all.isEmpty());
            none.setEnabled(!folded.isEmpty());
            m.add(allItem);
            m.add(none);
            m.addSeparator();
            int[] order = {K_SELECT, K_CLAUSE, K_SUB, K_WITH, K_CASE, K_TAG};
            for (final int k : order) {
                int c = count(k);
                javax.swing.JMenuItem it = new javax.swing.JMenuItem(KIND_LABEL[k] + "\ub9cc \uc811\uae30 (" + c + ")");
                it.setEnabled(c > 0);
                it.addActionListener(new ActionListener() {
                    public void actionPerformed(ActionEvent e) {
                        foldOnly(k);
                    }
                });
                m.add(it);
            }
            return m;
        }

        // scan 의 스택 칸 종류
        private static final int S_PAREN = 0;
        private static final int S_SUB = 1;
        private static final int S_CASE = 2;
        private static final int S_TAG = 3;
        private static final int S_CLAUSE = 4;
        private static final int S_JOIN = 5;

        private static final java.util.Set<String> CLAUSE_WORDS = new java.util.HashSet<String>(java.util.Arrays.asList(
                "SELECT", "FROM", "WHERE", "GROUP", "HAVING", "ORDER", "CONNECT", "START", "WITH", "SET", "VALUES"));
        private static final java.util.Set<String> JOIN_WORDS = new java.util.HashSet<String>(java.util.Arrays.asList(
                "JOIN", "INNER", "LEFT", "RIGHT", "FULL", "CROSS", "NATURAL"));
        private static final java.util.Set<String> SET_OPS = new java.util.HashSet<String>(java.util.Arrays.asList(
                "UNION", "MINUS", "INTERSECT"));

        /**
         * 접을 수 있는 구간 찾기. 문자열·주석 안은 건너뛴다. 여러 줄에 걸친 것만.
         * (SELECT|WITH …) 서브쿼리·WITH 블록, CASE … END, XML 이면 &lt;태그&gt; … &lt;/태그&gt;,
         * 그리고 줄 맨 앞(또는 여는 괄호 바로 뒤)에서 시작하는 절: SELECT 목록, FROM·JOIN·WHERE·GROUP BY·HAVING·ORDER BY 등, WITH 절 전체.
         * 절은 같은 깊이의 다음 절·UNION·닫는 괄호·닫는 태그·; 앞에서 끝난다.
         * 한 줄에서 여러 구간이 시작할 수 있다. 시작 줄 순, 같은 줄이면 긴 것부터.
         */
        static List<Region> scan(String text) {
            String[] lines = text.split("\n", -1);
            boolean xml = text.trim().startsWith("<");
            List<Object[]> stack = new ArrayList<Object[]>(); // {stackKind, line, name, regionKind}
            List<Region> out = new ArrayList<Region>();
            int line = 0;
            int lineStart = 0;
            boolean lineHasToken = false;
            char prevSig = 0;
            int n = text.length();
            int i = 0;
            while (i < n) {
                char c = text.charAt(i);
                if (c == '\n') {
                    line++;
                    lineStart = i + 1;
                    lineHasToken = false;
                    i++;
                } else if (Character.isWhitespace(c)) {
                    i++;
                } else if (c == '\'') {
                    int j = text.indexOf('\'', i + 1);
                    while (j >= 0 && j + 1 < n && text.charAt(j + 1) == '\'') {
                        j = text.indexOf('\'', j + 2);
                    }
                    int end = j < 0 ? n : j + 1;
                    line += count(text, i, end);
                    lineStart = lastLineStart(text, end, lineStart);
                    lineHasToken = true;
                    prevSig = '\'';
                    i = end;
                } else if (c == '-' && i + 1 < n && text.charAt(i + 1) == '-') {
                    int j = text.indexOf('\n', i);
                    i = j < 0 ? n : j;
                } else if (c == '/' && i + 1 < n && text.charAt(i + 1) == '*') {
                    int j = text.indexOf("*/", i + 2);
                    int end = j < 0 ? n : j + 2;
                    line += count(text, i, end);
                    lineStart = lastLineStart(text, end, lineStart);
                    i = end;
                } else if (xml && text.startsWith("<!--", i)) {
                    int j = text.indexOf("-->", i + 4);
                    int end = j < 0 ? n : j + 3;
                    line += count(text, i, end);
                    lineStart = lastLineStart(text, end, lineStart);
                    i = end;
                } else if (xml && c == '<' && i + 1 < n && (Character.isLetter(text.charAt(i + 1)) || text.charAt(i + 1) == '/')) {
                    int gt = text.indexOf('>', i);
                    if (gt < 0) {
                        i++;
                        continue;
                    }
                    boolean close = text.charAt(i + 1) == '/';
                    int k = i + (close ? 2 : 1);
                    int ns = k;
                    while (k < gt && !Character.isWhitespace(text.charAt(k)) && text.charAt(k) != '/') {
                        k++;
                    }
                    String name = text.substring(ns, k);
                    int tagLine = line;
                    int col = i - lineStart;
                    boolean first = !lineHasToken;
                    line += count(text, i, gt + 1);
                    lineStart = lastLineStart(text, gt + 1, lineStart);
                    if (close) {
                        for (int s = stack.size() - 1; s >= 0; s--) {
                            Object[] e = stack.get(s);
                            if ((Integer) e[0] == S_TAG && name.equals(e[2])) {
                                while (stack.size() > s + 1) {
                                    Object[] top = stack.remove(stack.size() - 1);
                                    if (isClause(top)) {
                                        addClause(out, lines, top, first ? tagLine - 1 : tagLine);
                                    }
                                }
                                stack.remove(s);
                                add(out, (Integer) e[1], tagLine, lines[tagLine].substring(col).trim(), K_TAG);
                                break;
                            }
                        }
                    } else if (text.charAt(gt - 1) != '/') {
                        stack.add(new Object[]{S_TAG, tagLine, name, K_TAG});
                    }
                    lineHasToken = true;
                    prevSig = '>';
                    i = gt + 1;
                } else if (c == '(') {
                    int j = i + 1;
                    while (j < n && Character.isWhitespace(text.charAt(j))) {
                        j++;
                    }
                    int w = j;
                    while (w < n && Character.isLetter(text.charAt(w))) {
                        w++;
                    }
                    String word = text.substring(j, w).toUpperCase(java.util.Locale.ROOT);
                    boolean sub = word.equals("SELECT") || word.equals("WITH");
                    String before = text.substring(lineStart, i).trim().toUpperCase(java.util.Locale.ROOT);
                    boolean withBlock = sub && (before.endsWith(" AS") || before.equals("AS"));
                    stack.add(new Object[]{sub ? S_SUB : S_PAREN, line, null, withBlock ? K_WITH : K_SUB});
                    lineHasToken = true;
                    prevSig = '(';
                    i++;
                } else if (c == ')') {
                    boolean first = !lineHasToken;
                    for (int s = stack.size() - 1; s >= 0; s--) {
                        Object[] e = stack.get(s);
                        int kind = (Integer) e[0];
                        if (kind == S_PAREN || kind == S_SUB) {
                            stack.remove(s);
                            if (kind == S_SUB) {
                                add(out, (Integer) e[1], line, lines[line].substring(i - lineStart).trim(), (Integer) e[3]);
                            }
                            break;
                        }
                        if (kind == S_TAG) {
                            break; // 태그를 넘어 닫지 않는다
                        }
                        stack.remove(s); // 닫히지 않은 CASE, 괄호 안 절
                        if (isClause(e)) {
                            addClause(out, lines, e, first ? line - 1 : line);
                        }
                    }
                    lineHasToken = true;
                    prevSig = ')';
                    i++;
                } else if (Character.isLetter(c) || c == '_') {
                    int w = i;
                    while (w < n && (Character.isLetterOrDigit(text.charAt(w)) || text.charAt(w) == '_'
                            || text.charAt(w) == '$' || text.charAt(w) == '#' || text.charAt(w) == '.')) {
                        w++;
                    }
                    String word = text.substring(i, w).toUpperCase(java.util.Locale.ROOT);
                    boolean head = !lineHasToken || prevSig == '(';
                    if (word.equals("CASE")) {
                        stack.add(new Object[]{S_CASE, line, null, K_CASE});
                    } else if (word.equals("END") && !stack.isEmpty() && (Integer) stack.get(stack.size() - 1)[0] == S_CASE) {
                        Object[] e = stack.remove(stack.size() - 1);
                        add(out, (Integer) e[1], line, lines[line].substring(i - lineStart).trim(), K_CASE);
                    } else if (head && (CLAUSE_WORDS.contains(word) || SET_OPS.contains(word))) {
                        closeClauses(out, lines, stack, false, line - 1);
                        if (CLAUSE_WORDS.contains(word)) {
                            int rk = word.equals("SELECT") ? K_SELECT : word.equals("WITH") ? K_WITHALL : K_CLAUSE;
                            stack.add(new Object[]{S_CLAUSE, line, word, rk});
                        }
                    } else if (head && JOIN_WORDS.contains(word)) {
                        closeClauses(out, lines, stack, true, line - 1);
                        stack.add(new Object[]{S_JOIN, line, word, K_CLAUSE});
                    }
                    lineHasToken = true;
                    prevSig = 'a';
                    i = w;
                } else {
                    if (c == ';') {
                        closeClauses(out, lines, stack, false, line);
                    }
                    lineHasToken = true;
                    prevSig = c;
                    i++;
                }
            }
            closeClauses(out, lines, stack, false, lines.length - 1);
            java.util.Collections.sort(out, new java.util.Comparator<Region>() {
                public int compare(Region a, Region b) {
                    return a.start != b.start ? a.start - b.start : b.end - a.end;
                }
            });
            return out;
        }

        private static boolean isClause(Object[] e) {
            int k = (Integer) e[0];
            return k == S_CLAUSE || k == S_JOIN;
        }

        /**
         * 스택 위쪽의 열린 절을 end 줄에서 닫는다. joinOnly 면 JOIN 만 닫고 바깥 FROM 등은 둔다.
         * 절 뒤에 열린 동적 태그는 건너뛰고(태그 안 WHERE 가 바깥 FROM 을 닫음), 그 절은 태그 앞 줄에서 끝낸다.
         */
        private static void closeClauses(List<Region> out, String[] lines, List<Object[]> stack, boolean joinOnly, int end) {
            int limit = end;
            for (int s = stack.size() - 1; s >= 0; s--) {
                Object[] e = stack.get(s);
                int k = (Integer) e[0];
                if (k == S_TAG) {
                    limit = Math.min(limit, (Integer) e[1] - 1);
                } else if (k == S_JOIN || (!joinOnly && k == S_CLAUSE)) {
                    stack.remove(s);
                    addClause(out, lines, e, limit);
                } else {
                    break;
                }
            }
        }

        private static void addClause(List<Region> out, String[] lines, Object[] e, int end) {
            int start = (Integer) e[1];
            while (end > start && end < lines.length && lines[end].trim().isEmpty()) {
                end--; // 끝의 빈 줄은 빼고
            }
            add(out, start, end, "", (Integer) e[3]);
        }

        private static void add(List<Region> out, int start, int end, String tail, int kind) {
            if (end <= start) {
                return;
            }
            int cm = tail.indexOf("--");
            if (cm > 0 && tail.indexOf('\'') < 0) {
                tail = tail.substring(0, cm).trim(); // 끝 줄 주석은 표시에서 뺀다
            }
            for (Region r : out) {
                if (r.start == start && r.end == end && r.kind == kind) {
                    return;
                }
            }
            out.add(new Region(start, end, tail, kind));
        }

        private static int count(String t, int from, int to) {
            int k = 0;
            for (int i = from; i < to && i < t.length(); i++) {
                if (t.charAt(i) == '\n') {
                    k++;
                }
            }
            return k;
        }

        private static int lastLineStart(String t, int end, int cur) {
            int j = t.lastIndexOf('\n', end - 1);
            return j >= 0 && j + 1 > cur ? j + 1 : cur;
        }

        /** 접은 줄은 높이 0, 접힌 머리 줄 끝에는 "⋯ N줄 ) M" 표시 */
        static final class Kit extends javax.swing.text.StyledEditorKit {
            public javax.swing.text.ViewFactory getViewFactory() {
                final javax.swing.text.ViewFactory base = super.getViewFactory();
                return new javax.swing.text.ViewFactory() {
                    public javax.swing.text.View create(javax.swing.text.Element e) {
                        if (javax.swing.text.AbstractDocument.ParagraphElementName.equals(e.getName())) {
                            return new Para(e);
                        }
                        return base.create(e);
                    }
                };
            }
        }

        static final class Para extends javax.swing.text.ParagraphView {
            Para(javax.swing.text.Element e) {
                super(e);
            }

            private Fold fold() {
                java.awt.Container c = getContainer();
                return c instanceof JTextComponent ? of((JTextComponent) c) : null;
            }

            private int line() {
                javax.swing.text.Element p = getElement().getParentElement();
                return p == null ? -1 : p.getElementIndex(getStartOffset());
            }

            private boolean hid() {
                Fold f = fold();
                return f != null && f.isHidden(line());
            }

            public float getPreferredSpan(int axis) {
                return hid() ? 0 : super.getPreferredSpan(axis);
            }

            public float getMinimumSpan(int axis) {
                return hid() ? 0 : super.getMinimumSpan(axis);
            }

            public float getMaximumSpan(int axis) {
                return hid() ? 0 : super.getMaximumSpan(axis);
            }

            public void paint(Graphics g, java.awt.Shape a) {
                if (hid()) {
                    return;
                }
                super.paint(g, a);
                Fold f = fold();
                int ln = line();
                if (f == null || !f.isFolded(ln)) {
                    return;
                }
                Region r = f.regionAt(ln);
                try {
                    java.awt.Shape s = modelToView(Math.max(getStartOffset(), getEndOffset() - 1), a, javax.swing.text.Position.Bias.Forward);
                    Rectangle at = s.getBounds();
                    String label = " \u22ef " + (r.end - r.start) + "\uc904 " + (r.tail.isEmpty() ? "" : r.tail + " ");
                    java.awt.Graphics2D g2 = (java.awt.Graphics2D) g.create();
                    g2.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
                    FontMetrics fm = g2.getFontMetrics();
                    int x = at.x + fm.charWidth(' ');
                    int w = fm.stringWidth(label);
                    int h = fm.getHeight();
                    int y = at.y + Math.max(0, (at.height - h) / 2);
                    g2.setColor(Look.tone(new Color(232, 240, 252)));
                    g2.fillRoundRect(x, y, w, h, 8, 8);
                    g2.setColor(Look.tone(new Color(150, 180, 220)));
                    g2.drawRoundRect(x, y, w - 1, h - 1, 8, 8);
                    g2.setColor(Look.tone(new Color(60, 90, 140)));
                    g2.drawString(label, x, y + fm.getAscent());
                    g2.dispose();
                } catch (javax.swing.text.BadLocationException ignore) {
                    // 그리기 생략
                }
            }
        }
    }

    static class LineGutter extends JComponent {
        private final JTextComponent area;

        LineGutter(JTextComponent area) {
            this.area = area;
            setFont(area.getFont());
            final Fold fold = Fold.of(area);
            if (fold != null) {
                fold.listen(new Runnable() {
                    public void run() {
                        refresh();
                    }
                });
                setToolTipText(L_FOLD_TIP);
                addMouseListener(new java.awt.event.MouseAdapter() {
                    public void mousePressed(java.awt.event.MouseEvent e) {
                        if (e.isPopupTrigger()) {
                            fold.menu().show(LineGutter.this, e.getX(), e.getY());
                            return;
                        }
                        if (SwingUtilities.isLeftMouseButton(e)) {
                            fold.toggle(lineAt(e.getY()));
                        }
                    }

                    public void mouseReleased(java.awt.event.MouseEvent e) {
                        if (e.isPopupTrigger()) {
                            fold.menu().show(LineGutter.this, e.getX(), e.getY());
                        }
                    }
                });
            }
            // 본문이 바뀌면 줄 수/높이가 달라지므로 거터를 다시 그린다.
            area.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
                public void insertUpdate(javax.swing.event.DocumentEvent e) {
                    refresh();
                }

                public void removeUpdate(javax.swing.event.DocumentEvent e) {
                    refresh();
                }

                public void changedUpdate(javax.swing.event.DocumentEvent e) {
                    refresh();
                }
            });
        }

        private void refresh() {
            revalidate();
            repaint();
        }

        public Dimension getPreferredSize() {
            int lines = Math.max(1, area.getDocument().getDefaultRootElement().getElementCount());
            int digits = Math.max(3, Integer.toString(lines).length());
            FontMetrics fm = getFontMetrics(area.getFont());
            int w = fm.charWidth('0') * digits + 12 + (Fold.of(area) != null ? FOLD_W : 0);
            return new Dimension(w, Math.max(area.getPreferredSize().height, 1));
        }

        /** 접기 표시(▾/▸) 칸 너비 */
        static final int FOLD_W = 14;

        /** 화면 y 위치의 줄 번호(0부터) */
        @SuppressWarnings("deprecation") // 1.8 에는 viewToModel2D 가 없다
        private int lineAt(int y) {
            int off = area.viewToModel(new java.awt.Point(0, y));
            return off < 0 ? -1 : area.getDocument().getDefaultRootElement().getElementIndex(off);
        }

        /** 접기 표시: 펼침 ▾ / 접힘 ▸ (글꼴과 상관없이 직접 그림) */
        private static void paintMarker(Graphics g, int x, int cy, boolean folded) {
            java.awt.Graphics2D g2 = (java.awt.Graphics2D) g.create();
            g2.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setColor(folded ? Look.tone(new Color(0, 102, 204)) : Look.tone(new Color(140, 140, 140)));
            java.awt.Polygon tri = new java.awt.Polygon();
            if (folded) {
                tri.addPoint(x + 3, cy - 5);
                tri.addPoint(x + 9, cy);
                tri.addPoint(x + 3, cy + 5);
            } else {
                tri.addPoint(x + 1, cy - 3);
                tri.addPoint(x + 11, cy - 3);
                tri.addPoint(x + 6, cy + 3);
            }
            g2.fillPolygon(tri);
            g2.dispose();
        }

        protected void paintComponent(Graphics g) {
            Rectangle clip = g.getClipBounds();
            g.setColor(Look.tone(new Color(245, 245, 245)));
            g.fillRect(clip.x, clip.y, clip.width, clip.height);
            g.setColor(Look.tone(new Color(170, 170, 170)));
            g.drawLine(getWidth() - 1, clip.y, getWidth() - 1, clip.y + clip.height);
            g.setFont(area.getFont());
            FontMetrics fm = g.getFontMetrics();
            g.setColor(Look.tone(new Color(120, 120, 120)));
            javax.swing.text.Element root = area.getDocument().getDefaultRootElement();
            int n = root.getElementCount();
            Fold fold = Fold.of(area);
            for (int i = 0; i < n; i++) {
                if (fold != null && fold.isHidden(i)) {
                    continue; // 접혀 숨은 줄
                }
                try {
                    int off = root.getElement(i).getStartOffset();
                    @SuppressWarnings("deprecation") // JDK 9+ deprecated, 1.8 에는 modelToView2D 가 없다
                    Rectangle r = area.modelToView(off);
                    if (r == null) {
                        continue;
                    }
                    if (r.y + r.height < clip.y || r.y > clip.y + clip.height) {
                        continue;
                    }
                    String num = Integer.toString(i + 1);
                    int x = getWidth() - fm.stringWidth(num) - 6 - (fold != null ? FOLD_W : 0);
                    int y = r.y + fm.getAscent();
                    g.drawString(num, x, y);
                    if (fold != null && fold.isStart(i)) {
                        paintMarker(g, getWidth() - FOLD_W + 1, r.y + r.height / 2, fold.isFolded(i));
                        g.setColor(Look.tone(new Color(120, 120, 120)));
                    }
                } catch (Exception ignore) {
                    // 레이아웃 전이면 생략
                }
            }
        }
    }

    /**
     * SQL 토큰 종류에 맞춰 글자 색을 입힌다(키워드·문자열·숫자·주석·바인드 변수·식별자 등).
     * 토크나이저는 닫히지 않은 따옴표 등 깨진 입력에서도 예외 없이 토큰을 돌려주므로 타이핑 중에도 안전하다.
     */
    /**
     * 로그·구조·조인 분석·쿼리 트리 글자 색.
     * 줄마다 규칙(머리줄, SQL 키워드, 쿼리 종류, 건수·행 번호, 위험·오류, 문자열·설명)을 차례로 칠한다(뒤 규칙이 앞 규칙을 덮음).
     */
    static final class InfoText {
        static final Color[] COLORS = {
            new Color(20, 40, 120),   // 0 머리줄
            new Color(0, 0, 200),     // 1 SQL 키워드
            new Color(120, 30, 150),  // 2 쿼리 종류(메인 쿼리, 인라인 뷰, 서브쿼리)
            new Color(125, 125, 125), // 3 보조 정보(건수, 행 번호, 선)
            new Color(200, 90, 0),    // 4 위험·경고
            new Color(200, 0, 0),     // 5 오류
            new Color(0, 130, 0),     // 6 정상·통과
            new Color(0, 130, 0),     // 7 문자열
            new Color(40, 120, 90),   // 8 설명 주석
            new Color(150, 90, 0),    // 9 iBatis 태그
            new Color(160, 0, 160),   // 10 바인드 변수
            new Color(0, 0, 0),       // 11 테이블명(굵게)
        };
        static final boolean[] BOLD = {true, true, true, false, true, true, true, false, false, true, false, true};
        static final boolean[] ITALIC = {false, false, false, false, false, false, false, false, true, false, false, false};

        private static final String[][] RULES = {
            // {정규식, 색 번호, 그룹} 순서대로 칠하고 뒤 규칙이 덮는다
            {"[\u2502\u251c\u2514\u2500\u2014\u00b7\u2192]", "3", "0"},
            {"\\b(SELECT|FROM|WHERE|GROUP BY|ORDER BY|HAVING|CONNECT BY|START WITH|UNION ALL|UNION|MINUS|INTERSECT|"
                    + "LEFT OUTER JOIN|RIGHT OUTER JOIN|FULL OUTER JOIN|LEFT JOIN|RIGHT JOIN|FULL JOIN|INNER JOIN|CROSS JOIN|JOIN|ON|"
                    + "INSERT|UPDATE|DELETE|MERGE|USING|SET|WITH|AND|OR|IN|EXISTS|NOT EXISTS|NOT IN)\\b", "1", "0"},
            {"(\uba54\uc778 \ucffc\ub9ac|\uc778\ub77c\uc778 \ubdf0|\uc2a4\uce7c\ub77c \uc11c\ube0c\ucffc\ub9ac|[A-Z]* ?\uc11c\ube0c\ucffc\ub9ac|"
                    + "\uac08\ub798 \\d+|\uae30\uc900)", "2", "0"},
            {"\\(\\d+\ud589\\)|\\(\\d+\uac1c\\)|\uc678 \\d+\uac1c|\uc870\uac74 \\d+(\uac1c)?|FROM \\d+|\\(\ud589 \ubc88\ud638[^)]*\\)", "3", "0"},
            {"'[^']*'", "7", "0"},
            {"#[A-Za-z0-9_.\\[\\]]+#|\\$[A-Za-z0-9_.]+\\$|:[A-Za-z_][A-Za-z0-9_]*", "10", "0"},
            {"--.*$|/\\*.*?\\*/", "8", "0"},
            {"<[/!?]?[A-Za-z_][^<>]*>", "9", "0"},
            {"\\[[^\\]]*(\ucffc\ub9ac|\ubdf0)[^\\]]*\\]", "2", "0"},
            {"^[^\\s\\-\\[\u25b2\u25a0(\u2192\u203b][^:]{0,30}:|^\\[[^\\]]+\\]$|^\u25a0 [^(\u2014]*", "0", "0"},
            {"\uc624\ub958 \uc5c6\uc74c|\ud1b5\uacfc", "6", "0"},
            {"\u25b2.*$|\\[\uacbd\uace0\\].*$", "4", "0"},
            {"\\[\uc624\ub958\\].*$|\uc624\ub958 \\d+\uac74|^- Line \\d+, Column \\d+:.*$", "5", "0"},
        };
        private static final java.util.regex.Pattern[] PATS = new java.util.regex.Pattern[RULES.length];

        static {
            for (int i = 0; i < RULES.length; i++) {
                PATS[i] = java.util.regex.Pattern.compile(RULES[i][0]);
            }
        }

        private InfoText() {
        }

        /** 줄 글자마다 색 번호(-1 = 기본) */
        static int[] colors(String line) {
            int[] c = new int[line.length()];
            java.util.Arrays.fill(c, -1);
            for (int i = 0; i < PATS.length; i++) {
                int color = Integer.parseInt(RULES[i][1]);
                java.util.regex.Matcher m = PATS[i].matcher(line);
                while (m.find()) {
                    for (int k = m.start(); k < m.end(); k++) {
                        c[k] = color;
                    }
                }
            }
            return c;
        }

        /** 쿼리 트리 마디용 HTML */
        static String html(String text) {
            int[] c = colors(text);
            StringBuilder sb = new StringBuilder("<html><nobr>");
            int i = 0;
            while (i < text.length()) {
                int j = i;
                while (j < text.length() && c[j] == c[i]) {
                    j++;
                }
                String part = text.substring(i, j).replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace(" ", "&nbsp;");
                if (c[i] < 0) {
                    sb.append(part);
                } else {
                    Color col = Look.tone(COLORS[c[i]]);
                    sb.append("<font color='#").append(String.format("%02x%02x%02x", col.getRed(), col.getGreen(), col.getBlue())).append("'>");
                    if (BOLD[c[i]]) {
                        sb.append("<b>");
                    }
                    if (ITALIC[c[i]]) {
                        sb.append("<i>");
                    }
                    sb.append(part);
                    if (ITALIC[c[i]]) {
                        sb.append("</i>");
                    }
                    if (BOLD[c[i]]) {
                        sb.append("</b>");
                    }
                    sb.append("</font>");
                }
                i = j;
            }
            return sb.append("</nobr></html>").toString();
        }

        /** 글을 넣고 줄마다 색을 칠한다 */
        static void show(JTextPane pane, String text) {
            pane.setText(text);
            StyledDocument doc = pane.getStyledDocument();
            SimpleAttributeSet[] at = new SimpleAttributeSet[COLORS.length];
            for (int i = 0; i < COLORS.length; i++) {
                at[i] = new SimpleAttributeSet();
                StyleConstants.setForeground(at[i], Look.tone(COLORS[i]));
                StyleConstants.setBold(at[i], BOLD[i]);
                StyleConstants.setItalic(at[i], ITALIC[i]);
            }
            int off = 0;
            for (String line : text.split("\n", -1)) {
                int[] c = colors(line);
                int i = 0;
                while (i < line.length()) {
                    int j = i;
                    while (j < line.length() && c[j] == c[i]) {
                        j++;
                    }
                    if (c[i] >= 0) {
                        doc.setCharacterAttributes(off + i, j - i, at[c[i]], false);
                    }
                    i = j;
                }
                off += line.length() + 1;
            }
            pane.setCaretPosition(0);
        }

        /** 줄을 접지 않는(가로 스크롤) 읽기 전용 글 창 */
        static final class Pane extends JTextPane {
            Pane() {
                setEditable(false);
            }

            public boolean getScrollableTracksViewportWidth() {
                return getParent() == null || getUI().getPreferredSize(this).width <= getParent().getSize().width;
            }
        }
    }

    static final class SqlSyntax {
        private static final SimpleAttributeSet DEF = attr(new Color(30, 30, 30), false, false);
        private static final SimpleAttributeSet KEYWORD = attr(new Color(0, 0, 200), true, false);
        private static final SimpleAttributeSet STR = attr(new Color(0, 130, 0), false, false);
        private static final SimpleAttributeSet NUM = attr(new Color(0, 110, 150), false, false);
        private static final SimpleAttributeSet COMMENT = attr(new Color(130, 130, 130), false, true);
        private static final SimpleAttributeSet BINDV = attr(new Color(160, 0, 160), false, false);
        private static final SimpleAttributeSet QUOTED = attr(new Color(150, 100, 0), false, false);
        private static final SimpleAttributeSet PUNCT = attr(new Color(110, 110, 110), false, false);

        private SqlSyntax() {
        }

        private static SimpleAttributeSet attr(Color c, boolean bold, boolean italic) {
            SimpleAttributeSet a = new SimpleAttributeSet();
            StyleConstants.setForeground(a, c);
            if (bold) {
                StyleConstants.setBold(a, true);
            }
            if (italic) {
                StyleConstants.setItalic(a, true);
            }
            return a;
        }

        static void recolor(JTextPane pane) {
            StyledDocument doc = pane.getStyledDocument();
            int len = doc.getLength();
            String text;
            try {
                text = doc.getText(0, len);
            } catch (Exception e) {
                return;
            }
            // 먼저 전체를 기본색으로 되돌린 뒤 토큰별로 덮어쓴다.
            doc.setCharacterAttributes(0, len, toned(DEF), true);
            List<SqlTokenizer.Token> toks;
            try {
                toks = SqlTokenizer.tokenize(text);
            } catch (Throwable t) {
                return;
            }
            for (SqlTokenizer.Token tk : toks) {
                AttributeSet a = attrFor(tk);
                if (a == null || tk.start < 0 || tk.end <= tk.start || tk.end > len) {
                    continue;
                }
                doc.setCharacterAttributes(tk.start, tk.end - tk.start, toned(a), false);
            }
        }

        /** 다크 모드면 글자색만 어두운 바탕용으로 바꾼 사본을 돌려준다. */
        private static AttributeSet toned(AttributeSet a) {
            if (!Look.dark) {
                return a;
            }
            SimpleAttributeSet t = new SimpleAttributeSet(a);
            StyleConstants.setForeground(t, Look.tone(StyleConstants.getForeground(a)));
            return t;
        }

        private static AttributeSet attrFor(SqlTokenizer.Token tk) {
            switch (tk.type) {
                case LINE_COMMENT:
                case BLOCK_COMMENT:
                case HINT:
                    return COMMENT;
                case STRING:
                    return STR;
                case NUMBER:
                    return NUM;
                case BIND:
                    return BINDV;
                case QUOTED_IDENT:
                    return QUOTED;
                case WORD:
                    return SqlParser.KEYWORDS.contains(tk.upper()) ? KEYWORD : DEF;
                case OPERATOR:
                case LPAREN:
                case RPAREN:
                case COMMA:
                case DOT:
                case SEMICOLON:
                case OUTER_JOIN:
                    return PUNCT;
                default:
                    return DEF;
            }
        }
    }

    private void paste() {
        try {
            Transferable t = getToolkit().getSystemClipboard().getContents(null);
            if (t != null && t.isDataFlavorSupported(DataFlavor.stringFlavor)) {
                final String s = (String) t.getTransferData(DataFlavor.stringFlavor);
                undo.group(new Runnable() {
                    public void run() {
                        input.setText(s); // 지우기+넣기를 한 묶음으로 (Ctrl+Z 한 번에 이전 쿼리)
                    }
                });
                if (!staleShown) {
                    // \uC9C0\uB09C \uACB0\uACFC\uAC00 \uB0A8\uC544 \uC788\uC73C\uBA74 '\uC785\uB825\uC774 \uBC14\uB00C\uC5C8\uC2B5\uB2C8\uB2E4' \uC548\uB0B4\uB97C \uADF8\uB300\uB85C \uB454\uB2E4
                    setStatus("\uD074\uB9BD\uBCF4\uB4DC \uB0B4\uC6A9\uC744 \uBD99\uC5EC\uB123\uC5C8\uC2B5\uB2C8\uB2E4.");
                }
            }
        } catch (Exception ex) {
            setStatus("\uBD99\uC5EC\uB123\uAE30 \uC2E4\uD328: " + ex.getMessage());
        }
    }

    private void run() {
        String sql = input.getText();
        if (sql.trim().isEmpty()) {
            logArea.setText("");
            setAnalysis(null);
            setTraceExtracts(null);
            setBindNames(new ArrayList<String>(), "");
            output.setText("");
            formattedText = null;
            updateViewBar();
            output.getHighlighter().removeAllHighlights();
            input.getHighlighter().removeAllHighlights();
            lastRunInput = null;
            staleShown = false;
            outputHasErrors = false;
            setResultTitle(RES_TITLE);
            setStatus("\uC785\uB825\uC774 \uBE44\uC5B4 \uC788\uC2B5\uB2C8\uB2E4.");
            return;
        }
        // \uC774\uBC88 \uC785\uB825\uC744 \uAE30\uC5B5\uD574 \uB454\uB2E4 (\uC774\uD6C4 \uC785\uB825\uC774 \uBC14\uB00C\uBA74 checkStale \uC774 \uC0C1\uD0DC \uC904\uC744 \uBC14\uAFBC\uB2E4)
        lastRunInput = sql;
        staleShown = false;
        long started = System.nanoTime();
        if (zoomTipTimer != null) {
            zoomTipTimer.stop();
        }
        statusInfo.setText("");
        try {
            TableSpec spec = buildSpec();
            List<String> traces = new ArrayList<String>();
            for (String c : traceField.getText().split(",")) {
                if (!c.trim().isEmpty()) {
                    traces.add(c.trim());
                }
            }
            settings.applyDefaults();
            SqlMateEngine.Report rep = SqlMateEngine.process(sql, spec, traces, settings.addSchema);
            try {
                setBindNames(rep.hasErrors ? new ArrayList<String>() : SqlMateEngine.Binder.names(sql), rep.hasErrors ? "" : sql);
            } catch (RuntimeException ignore) {
                setBindNames(new ArrayList<String>(), "");
            }
            output.getHighlighter().removeAllHighlights();
            highlightInput(sql, rep);

            // 로그 창: 입력 유형·오류·경고·검증 상태 + 컬럼 추적 결과
            StringBuilder logText = new StringBuilder(rep.log == null ? "" : rep.log);
            for (String t : rep.traces) {
                // 축약 쿼리 본문은 '컬럼 추적' 탭에 따로 보여 주므로 로그에서는 뺀다
                int cut = t.indexOf("\uc601\ud5a5 \uc694\uc18c\ub9cc \ub0a8\uae34 \ucffc\ub9ac(\ucd95\uc57d):");
                if (cut >= 0 && !rep.traceExtracts.isEmpty()) {
                    t = t.substring(0, cut) + "\uc601\ud5a5 \uc694\uc18c\ub9cc \ub0a8\uae34 \ucffc\ub9ac(\ucd95\uc57d): \uc544\ub798 '\uceec\ub7fc \ucd94\uc801' \ud0ed\uc5d0 \uc788\uc2b5\ub2c8\ub2e4.\n";
                }
                logText.append("\n[\uCEEC\uB7FC \uCD94\uC801 \uACB0\uACFC]\n").append(t);
            }
            InfoText.show(logArea, logText.toString());
            logArea.setCaretPosition(0);
            setAnalysis(rep.hasErrors ? null : rep.analysis);
            setSkeleton(rep.hasErrors ? null : rep.analysis, rep.traceSkeleton);
            outputIsFormatted = !rep.hasErrors && rep.verified;
            outputHasErrors = rep.hasErrors;
            formattedText = outputIsFormatted ? rep.formatted : null;
            updateViewBar();
            setResultTitle(resultTitle(rep.hasErrors, rep.verified));
            if (rep.hasErrors) {
                // 오류 원인은 로그 탭에 있으므로 그 탭을 보여 준다
                logTabs.setSelectedIndex(0);
            }
            setTraceExtracts(rep.hasErrors ? null : rep.traceExtracts);
            setOutputColumns(rep.hasErrors ? new ArrayList<String>() : rep.outputColumns);

            // 결과 창: 성공 시 정렬된 쿼리, 오류 시 원본 쿼리를 보여주고 오류 부분을 빨간색으로 칠한다.
            if (rep.hasErrors) {
                output.setText(sql);
                SqlSyntax.recolor(output);
                int first = addHighlights(output, sql, 0, rep.issues, true);
                output.setCaretPosition(first >= 0 ? first : 0);
                int n = 0;
                for (SqlTokenizer.Issue i : rep.issues) {
                    if (!i.warning) {
                        n++;
                    }
                }
                setStatus("\uC624\uB958 " + n + "\uAC74 \u2014 \uC785\uB825 \uCE78\uC758 \uBE68\uAC04 \uBD80\uBD84\uC744 \uACE0\uCE5C \uB4A4 Ctrl+Enter. "
                        + "\uC6D0\uC778\uC740 \uB85C\uADF8 \uD0ED\uC5D0 \uC788\uC2B5\uB2C8\uB2E4.", STATUS_ERROR);
            } else if (!rep.verified) {
                output.setText(rep.formatted);
                SqlSyntax.recolor(output);
                output.setCaretPosition(0);
                setStatus("\uC815\uB82C \uC804\uD6C4 \uD1A0\uD070\uC774 \uB2EC\uB77C \uC6D0\uBCF8\uC744 \uADF8\uB300\uB85C \uB450\uC5C8\uC2B5\uB2C8\uB2E4(\uB85C\uADF8 \uACBD\uACE0 \uCC38\uACE0).", STATUS_WARN);
            } else {
                String compressNote = showResultView();
                int raw = IbatisFormatter.rawKeptCount(rep.issues);
                Color done = raw > 0 ? STATUS_WARN : STATUS_OK;
                setStatus(doneStatus(rep.ibatis, raw) + (compressNote == null ? "" : " " + compressNote), done);
                statusInfo.setText(lineCount(rep.formatted) + "\uC904 \u00B7 " + String.format(java.util.Locale.ROOT, "%.2f", (System.nanoTime() - started) / 1e9) + "\uCD08");
                if (!rep.traceExtracts.isEmpty()) {
                    setStatus(status.getText() + " \ucd95\uc57d \ucffc\ub9ac\ub294 \uc544\ub798 '\uceec\ub7fc \ucd94\uc801' \ud0ed\uc5d0 \uc788\uc2b5\ub2c8\ub2e4.", done);
                }
            }
            aliasLinks = rep.hasErrors ? new ArrayList<SqlMateEngine.AliasLinks.Link>() : SqlMateEngine.AliasLinks.find(output.getText());
            jumpBack.clear();
            // 오류·경고가 없고 로그 탭을 보고 있으면 아래 칸을 접어 결과를 넓게, 있으면 펼친다
            boolean quiet = !rep.hasErrors && rep.verified && IbatisFormatter.rawKeptCount(rep.issues) == 0 && !hasWarnings(rep.issues);
            if (!quiet) {
                setBottomFolded(false);
                if (rep.hasErrors) {
                    setInputFolded(false);
                }
            } else if (logTabs.getSelectedIndex() == 0) {
                setBottomFolded(true);
            }
        } catch (Throwable ex) {
            logArea.setText("\uBCC0\uD658 \uC911 \uC624\uB958\uAC00 \uBC1C\uC0DD\uD588\uC2B5\uB2C8\uB2E4: " + ex);
            output.setText("");
            outputHasErrors = false;
            outputIsFormatted = false;
            formattedText = null;
            updateViewBar();
            setResultTitle(RES_TITLE);
            logTabs.setSelectedIndex(0);
            setBottomFolded(false);
            setStatus("\uC624\uB958: " + ex.getMessage(), STATUS_ERROR);
        }
    }

    static int lineCount(String s) {
        if (s == null || s.isEmpty()) {
            return 0;
        }
        int n = 1;
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) == '\n') {
                n++;
            }
        }
        return n;
    }

    /** \uBCC0\uD658 \uC131\uACF5 \uC0C1\uD0DC \uC904. \uD574\uC11D\uD558\uC9C0 \uBABB\uD574 \uC6D0\uBB38 \uADF8\uB300\uB85C \uB454 \uAD6C\uAC04\uC774 \uC788\uC73C\uBA74 \uADF8 \uAC74\uC218\uB97C \uC54C\uB9B0\uB2E4 (C57) */
    static String doneStatus(boolean ibatis, int rawKept) {
        if (rawKept > 0) {
            return "\uBCC0\uD658 \uC644\uB8CC \u2014 \uD574\uC11D\uD558\uC9C0 \uBABB\uD574 \uC6D0\uBB38 \uADF8\uB300\uB85C \uB454 \uAD6C\uAC04 " + rawKept
                    + "\uACF3 (\uB85C\uADF8 \uACBD\uACE0 \uCC38\uACE0).";
        }
        return "\uBCC0\uD658 \uC644\uB8CC (\uC720\uD615: " + (ibatis ? "iBatis" : "Oracle SQL") + ", \uB3D9\uC77C\uC131 \uAC80\uC99D \uD1B5\uACFC).";
    }

    // \uC0C1\uD0DC \uC904 \uAE00\uC790\uC0C9: \uC624\uB958 \uBE68\uAC15, \uAC80\uC99D \uC2E4\uD328 \uC8FC\uD669, \uC131\uACF5 \uCD08\uB85D (\uB85C\uADF8 \uD0ED \uC0C9\uACFC \uAC19\uC74C). \uADF8 \uBC16\uC758 \uC548\uB0B4\uB294 \uAE30\uBCF8\uC0C9.
    static final Color STATUS_ERROR = InfoText.COLORS[5];
    static final Color STATUS_WARN = InfoText.COLORS[4];
    static final Color STATUS_OK = InfoText.COLORS[6];

    static final int COPY_OK = 0;
    static final int COPY_EMPTY = 1;
    static final int COPY_STALE = 2;
    static final int COPY_ERROR = 3;

    /** 결과 칸 제목: 오류면 원문(정렬 안 함), 검증 실패면 원문(원본 유지), 그 밖에는 포매팅 결과 */
    static String resultTitle(boolean hasErrors, boolean verified) {
        if (hasErrors) {
            return RES_TITLE_ERROR;
        }
        return verified ? RES_TITLE : RES_TITLE_ORIGINAL;
    }

    private void setResultTitle(String t) {
        if (resHead != null && !t.equals(resHead.getText())) {
            resHead.setText(t);
        }
    }
    static final String STALE_MSG = "\uC785\uB825\uC774 \uBC14\uB00C\uC5C8\uC2B5\uB2C8\uB2E4 \u2014 Ctrl+Enter \uB85C \uB2E4\uC2DC \uBCC0\uD658\uD558\uC138\uC694. (\uC624\uB978\uCABD\uC740 \uC9C0\uB09C \uC785\uB825\uC758 \uACB0\uACFC)";

    /** [\uACB0\uACFC \uBCF5\uC0AC] \uD310\uC815: \uACB0\uACFC\uAC00 \uBE44\uC5C8\uC73C\uBA74 EMPTY, \uBCC0\uD658\uD55C \uC785\uB825\uACFC \uC9C0\uAE08 \uC785\uB825\uC774 \uB2E4\uB974\uBA74 STALE, \uC544\uB2C8\uBA74 OK */
    static int copyState(String output, String lastRun, String now) {
        return copyState(output, lastRun, now, false);
    }

    /** hasErrors: 결과 칸이 오류 때문에 원문을 보여 주는 중 (복사하지 않는다) */
    static int copyState(String output, String lastRun, String now, boolean hasErrors) {
        if (output == null || output.trim().isEmpty()) {
            return COPY_EMPTY;
        }
        if (hasErrors) {
            return COPY_ERROR;
        }
        if (lastRun != null && !lastRun.equals(now)) {
            return COPY_STALE;
        }
        return COPY_OK;
    }

    /** \uC785\uB825\uC774 \uBC14\uB00C\uBA74 \uC0C1\uD0DC \uC904\uC744 '\uC785\uB825\uC774 \uBC14\uB00C\uC5C8\uC2B5\uB2C8\uB2E4' \uB85C, \uB418\uB3CC\uB824 \uBCC0\uD658 \uB54C\uC640 \uAC19\uC544\uC9C0\uBA74 \uC6D0\uB798 \uBB38\uAD6C\u00B7\uC0C9\uC73C\uB85C */
    private void checkStale() {
        if (lastRunInput == null) {
            return;
        }
        boolean stale = copyState("x", lastRunInput, input.getText()) == COPY_STALE;
        if (stale && !staleShown) {
            runStatusText = status.getText();
            runStatusColor = status.getForeground();
            staleShown = true;
            setStatus(STALE_MSG);
        } else if (!stale && staleShown) {
            staleShown = false;
            setStatus(runStatusText, runStatusColor);
        }
    }

    /** \uC0C1\uD0DC \uC904 \uBB38\uAD6C\uB97C \uAE30\uBCF8\uC0C9\uC73C\uB85C \uC4F4\uB2E4. */
    private void setStatus(String text) {
        setStatus(text, null);
    }

    /** \uC0C1\uD0DC \uC904 \uBB38\uAD6C\uC640 \uAE00\uC790\uC0C9(null \uC774\uBA74 \uAE30\uBCF8\uC0C9)\uC744 \uD568\uAED8 \uBC14\uAFBC\uB2E4. */
    private void setStatus(String text, Color color) {
        if (statusFg == null) {
            statusFg = status.getForeground();
        }
        status.setForeground(color == null ? statusFg : Look.tone(color));
        status.setText(text);
        status.setToolTipText(text == null || text.trim().isEmpty() ? null : text);
        status.setIcon(color == STATUS_ERROR ? Look.icon("error", STATUS_ERROR) : color == STATUS_WARN ? Look.icon("warn", STATUS_WARN)
                : color == STATUS_OK ? Look.icon("ok", STATUS_OK) : null);
    }

    // 빨간색: 오류, 주황색: 경고. 입력칸에서 해당 위치를 칠하고 첫 오류로 커서를 옮긴다.
    private static final javax.swing.text.Highlighter.HighlightPainter ERR_PAINT =
            new Look.TonePainter(Look.tone(new Color(255, 150, 150)));
    private static final javax.swing.text.Highlighter.HighlightPainter WARN_PAINT =
            new Look.TonePainter(Look.tone(new Color(255, 220, 140)));

    /** 입력칸에서 오류(빨강)·경고(주황) 위치를 칠하고 첫 오류로 커서를 옮긴다. */
    private void highlightInput(String sql, SqlMateEngine.Report rep) {
        input.getHighlighter().removeAllHighlights();
        int firstErr = addHighlights(input, sql, 0, rep.issues, false);
        if (firstErr >= 0) {
            input.setCaretPosition(Math.min(firstErr, input.getDocument().getLength()));
            input.requestFocusInWindow();
        }
    }

    /**
     * 주어진 텍스트 영역에서, base 오프셋 뒤에 놓인 sql 안의 오류/경고 위치를 칠한다.
     * errorsOnly 이면 오류만 칠한다. 첫 오류의 (영역 내) 오프셋을 돌려준다(없으면 -1).
     */
    private int addHighlights(JTextComponent area, String sql, int base, List<SqlTokenizer.Issue> issues, boolean errorsOnly) {
        javax.swing.text.Highlighter h = area.getHighlighter();
        int first = -1;
        int docLen = area.getDocument().getLength();
        for (SqlTokenizer.Issue i : issues) {
            if (errorsOnly && i.warning) {
                continue;
            }
            int off = offsetOf(sql, i.line, i.col);
            if (off < 0 || base < 0) {
                continue;
            }
            int s = base + off;
            int e = base + Math.max(off + 1, Math.min(sql.length(), highlightEnd(sql, off)));
            if (s >= docLen) {
                continue;
            }
            e = Math.min(e, docLen);
            try {
                h.addHighlight(s, e, i.warning ? WARN_PAINT : ERR_PAINT);
            } catch (Exception ignore) {
                // 범위 밖이면 표시만 생략
            }
            if (!i.warning && first < 0) {
                first = s;
            }
            // 문구 안의 관련 위치 "(… Line n, Column m)" 도 주황으로 칠한다 (예: 짝이 어긋난 닫는 태그, 컬럼 수가 다른 아래 블록)
            if (!errorsOnly || !i.warning) {
                for (int[] lc : refPositions(i.message)) {
                    int ro = offsetOf(sql, lc[0], lc[1]);
                    if (ro < 0 || base + ro >= docLen) {
                        continue;
                    }
                    try {
                        h.addHighlight(base + ro, Math.min(docLen, base + Math.max(ro + 1, highlightEnd(sql, ro))), WARN_PAINT);
                    } catch (Exception ignore) {
                        // 표시만 생략
                    }
                }
            }
        }
        return first;
    }

    private static final java.util.regex.Pattern LINE_COL =
            java.util.regex.Pattern.compile("Line (\\d+), Column (\\d+)");

    /** 오류 문구 안에 괄호로 적힌 관련 위치들 [line, col] (문구 앞의 대표 위치는 빼고) */
    static List<int[]> refPositions(String msg) {
        List<int[]> r = new ArrayList<int[]>();
        if (msg == null) {
            return r;
        }
        java.util.regex.Matcher m = LINE_COL.matcher(msg);
        while (m.find()) {
            r.add(new int[]{Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2))});
        }
        return r;
    }

    /**
     * 로그 칸 클릭 위치에서 이동할 (line, col). 괄호 안 관련 위치를 눌렀으면 그 위치,
     * 오류 줄이면 그 줄의 위치, 그 아래 원문 발췌·^ 줄이면 바로 위 오류 줄의 위치. 없으면 null.
     */
    static int[] logTarget(String log, int off) {
        if (log == null || off < 0 || off > log.length()) {
            return null;
        }
        int ls = off == 0 ? 0 : log.lastIndexOf('\n', off - 1) + 1;
        for (int up = 0; up <= 3; up++) {
            int le = log.indexOf('\n', ls);
            String line = log.substring(ls, le < 0 ? log.length() : le);
            java.util.regex.Matcher m = LINE_COL.matcher(line);
            int[] firstHit = null;
            while (m.find()) {
                int[] lc = {Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2))};
                if (firstHit == null) {
                    firstHit = lc;
                }
                if (up == 0 && off >= ls + m.start() && off <= ls + m.end()) {
                    return lc;
                }
            }
            if (firstHit != null) {
                return firstHit;
            }
            // 오류 줄 아래의 원문 발췌("12 | ...")·캐럿("   | ^") 줄이면 위로 올라가 오류 줄을 찾는다
            if (!EXCERPT.matcher(line).matches() || ls == 0) {
                return null;
            }
            ls = log.lastIndexOf('\n', ls - 2) + 1;
        }
        return null;
    }

    private static final java.util.regex.Pattern EXCERPT = java.util.regex.Pattern.compile("\\s*\\d*\\s*\\|.*");

    @SuppressWarnings("deprecation") // JDK 9+ deprecated, 1.8 에는 viewToModel2D 가 없다
    private static int offsetAt(JTextComponent c, java.awt.Point p) {
        return c.viewToModel(p);
    }

    /**
     * 클릭으로 이동하는 줄 (로그·구조 분석 칸 공통): 이동할 수 있는 줄에 마우스를 올리면 손가락 + 연한 파랑 줄,
     * 짧게 클릭하면 이동. 끌어서 고르면 이동하지 않는다(복사 그대로).
     */
    abstract static class LineLinks extends java.awt.event.MouseAdapter {
        final JTextComponent area;
        private Object tag;
        private int line = -1;

        LineLinks(JTextComponent area) {
            this.area = area;
            area.addMouseListener(this);
            area.addMouseMotionListener(this);
            area.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
                public void insertUpdate(javax.swing.event.DocumentEvent e) {
                    line = -1;
                }

                public void removeUpdate(javax.swing.event.DocumentEvent e) {
                    line = -1;
                }

                public void changedUpdate(javax.swing.event.DocumentEvent e) {
                    // 글자 모양만 바뀜
                }
            });
        }

        abstract boolean can(int off);

        abstract void go(int off);

        public void mouseMoved(java.awt.event.MouseEvent e) {
            hover(e.getPoint());
        }

        public void mouseExited(java.awt.event.MouseEvent e) {
            hover(null);
        }

        public void mouseClicked(java.awt.event.MouseEvent e) {
            if (e.getButton() != java.awt.event.MouseEvent.BUTTON1 || e.getClickCount() != 1 || e.isShiftDown()
                    || area.getSelectionStart() != area.getSelectionEnd()) {
                return;
            }
            int off = offsetAt(area, e.getPoint());
            if (off >= 0 && can(off)) {
                go(off);
            }
        }

        private void hover(java.awt.Point pt) {
            int ln = -1;
            if (pt != null) {
                int off = offsetAt(area, pt);
                if (off >= 0 && can(off)) {
                    ln = area.getDocument().getDefaultRootElement().getElementIndex(off);
                }
            }
            if (ln == line && (ln < 0 || tag != null)) {
                return;
            }
            line = ln;
            if (tag != null) {
                area.getHighlighter().removeHighlight(tag);
                tag = null;
            }
            if (ln < 0) {
                area.setCursor(java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.TEXT_CURSOR));
                return;
            }
            area.setCursor(java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.HAND_CURSOR));
            javax.swing.text.Element el = area.getDocument().getDefaultRootElement().getElement(ln);
            try {
                tag = area.getHighlighter().addHighlight(el.getStartOffset(), Math.max(el.getStartOffset(), el.getEndOffset() - 1), HOVER_LINE);
            } catch (javax.swing.text.BadLocationException ignore) {
                tag = null;
            }
        }
    }

    /** 로그 칸: 오류·경고 줄 클릭 → 입력 칸 그 위치 */
    private void installLogJump() {
        new LineLinks(logArea) {
            boolean can(int off) {
                return logTarget(logArea.getText(), off) != null;
            }

            void go(int off) {
                jumpFromLog(off);
            }
        };
    }

    /** 구조·조인 분석 칸: 행 번호가 있는 줄 클릭 → 결과 칸 그 줄 */
    private void installAnalysisJump() {
        new LineLinks(analysisArea) {
            boolean can(int off) {
                int row = analysisArea.getDocument().getDefaultRootElement().getElementIndex(off);
                return row >= 0 && row < analysisLines.size() && analysisLines.get(row).line > 0;
            }

            void go(int off) {
                jumpToLine(analysisLines.get(analysisArea.getDocument().getDefaultRootElement().getElementIndex(off)).line);
            }
        };
    }

    /** 마우스를 올린 로그 줄 / 같은 별칭 쓰임 (연한 파랑) / 별칭 정의 (조금 진한 파랑) */
    private static final javax.swing.text.Highlighter.HighlightPainter HOVER_LINE =
            new Look.TonePainter(Look.tone(new Color(0xE3, 0xEE, 0xFD)));
    private static final javax.swing.text.Highlighter.HighlightPainter ALIAS_USE =
            new Look.TonePainter(Look.tone(new Color(0xD6, 0xE6, 0xFC)));
    private static final javax.swing.text.Highlighter.HighlightPainter ALIAS_DEF =
            new Look.TonePainter(Look.tone(new Color(0xB4, 0xD0, 0xF8)));

    /** 잠깐(1.6초) 노랗게 칠했다가 지운다: 줄 전체는 연하게, 그 안의 [start,end) 는 진하게 */
    private static void flash(final JTextComponent c, int start, int end) {
        try {
            javax.swing.text.Element root = c.getDocument().getDefaultRootElement();
            javax.swing.text.Element line = root.getElement(root.getElementIndex(start));
            final Object a = c.getHighlighter().addHighlight(line.getStartOffset(), Math.max(line.getStartOffset(), line.getEndOffset() - 1),
                    new Look.TonePainter(Look.tone(new Color(0xFF, 0xF0, 0xB0))));
            final Object b = end > start ? c.getHighlighter().addHighlight(start, Math.min(end, c.getDocument().getLength()),
                    new Look.TonePainter(Look.tone(new Color(0xFF, 0xD8, 0x4D)))) : null;
            javax.swing.Timer tm = new javax.swing.Timer(1600, new ActionListener() {
                public void actionPerformed(ActionEvent e) {
                    c.getHighlighter().removeHighlight(a);
                    if (b != null) {
                        c.getHighlighter().removeHighlight(b);
                    }
                }
            });
            tm.setRepeats(false);
            tm.start();
        } catch (javax.swing.text.BadLocationException ignore) {
            // 칠하기 실패는 무시
        }
    }

    /** 로그 칸에서 클릭한 오류 위치로 입력 칸 커서를 옮긴다 */
    private void jumpFromLog(int off) {
        int[] lc = logTarget(logArea.getText(), off);
        if (lc == null) {
            return;
        }
        String sql = input.getText();
        int o = offsetOf(sql, lc[0], lc[1]);
        if (o < 0) {
            setStatus("\uC785\uB825 \uCE78\uC5D0 " + lc[0] + "\uD589\uC774 \uC5C6\uC5B4 \uC774\uB3D9\uD558\uC9C0 \uC54A\uC558\uC2B5\uB2C8\uB2E4(\uC785\uB825\uC774 \uBC14\uB00C\uC5C8\uC73C\uBA74 \uB2E4\uC2DC \uBCC0\uD658\uD558\uC138\uC694).");
            return;
        }
        input.requestFocusInWindow();
        showIn(input, o, highlightEnd(sql, o));
        setStatus("\uC785\uB825 \uCE78 " + lc[0] + "\uD589 " + lc[1] + "\uC5F4\uB85C \uC774\uB3D9\uD588\uC2B5\uB2C8\uB2E4.");
    }

    /** 오류 위치부터 같은 토큰(또는 줄 끝)까지를 칠할 끝 위치 */
    static int highlightEnd(String sql, int off) {
        if (off >= sql.length()) {
            return off + 1;
        }
        char c = sql.charAt(off);
        if (Character.isLetterOrDigit(c) || c == '_') {
            int e = off;
            while (e < sql.length() && (Character.isLetterOrDigit(sql.charAt(e)) || sql.charAt(e) == '_')) {
                e++;
            }
            // A.USE_YN, SCHEMA.TB.COL 처럼 점으로 이어진 이름은 통째로
            while (e + 1 < sql.length() && sql.charAt(e) == '.'
                    && (Character.isLetterOrDigit(sql.charAt(e + 1)) || sql.charAt(e + 1) == '_')) {
                e++;
                while (e < sql.length() && (Character.isLetterOrDigit(sql.charAt(e)) || sql.charAt(e) == '_')) {
                    e++;
                }
            }
            return e;
        }
        // 닫히지 않은 바인드 변수(#userId, $col, #{id)는 이름까지
        if ((c == '#' || c == '$') && off + 1 < sql.length()) {
            int e = off + 1;
            if (sql.charAt(e) == '{') {
                e++;
            }
            int ns = e;
            while (e < sql.length() && (Character.isLetterOrDigit(sql.charAt(e)) || sql.charAt(e) == '_' || sql.charAt(e) == '.')) {
                e++;
            }
            if (e > ns) {
                return e;
            }
        }
        // CDATA·XML 주석 시작 표시는 통째로
        if (sql.startsWith("<![CDATA[", off)) {
            return off + 9;
        }
        if (sql.startsWith("<!--", off)) {
            return off + 4;
        }
        // iBatis 태그(<isNotEmpty, </select)는 태그 이름까지
        if (c == '<' && off + 1 < sql.length()) {
            int e = off + 1;
            if (sql.charAt(e) == '/') {
                e++;
            }
            int nameStart = e;
            while (e < sql.length() && (Character.isLetterOrDigit(sql.charAt(e)) || sql.charAt(e) == '_'
                    || sql.charAt(e) == ':' || sql.charAt(e) == '-')) {
                e++;
            }
            if (e > nameStart && Character.isLetter(sql.charAt(nameStart))) {
                return e;
            }
        }
        // \uBB38\uC790\uC5F4\u00B7\uC5F0\uC0B0\uC790\u00B7\uBC14\uC778\uB4DC \uBCC0\uC218 \uB4F1\uC740 \uADF8 \uC904 \uB098\uBA38\uC9C0\uB97C \uD1A0\uD070\uD654\uD55C \uCCAB \uD1A0\uD070 \uAE38\uC774\uB9CC\uD07C (\uC904 \uB05D\uC5D0\uC11C \uC790\uB984)
        int lineEnd = off;
        while (lineEnd < sql.length() && sql.charAt(lineEnd) != '\n' && sql.charAt(lineEnd) != '\r') {
            lineEnd++;
        }
        if (Character.isWhitespace(c) || lineEnd == off) {
            return off + 1;
        }
        try {
            List<SqlTokenizer.Token> toks = SqlTokenizer.tokenize(sql.substring(off, lineEnd));
            if (!toks.isEmpty()) {
                SqlTokenizer.Token t = toks.get(0);
                int len = (t.start == 0 && t.end > 0) ? t.end : t.text.length();
                if (len > 0) {
                    return Math.min(lineEnd, off + len);
                }
            }
        } catch (RuntimeException ignore) {
            // \uD1A0\uD070\uD654\uC5D0 \uC2E4\uD328\uD558\uBA74 \uD55C \uAE00\uC790\uB9CC \uCE60\uD55C\uB2E4
        }
        return off + 1;
    }

    /** (line, col) → 입력 문자열의 오프셋. 줄바꿈은 \n 기준(텍스트영역과 동일) */
    private static int offsetOf(String sql, int line, int col) {
        if (line < 1 || col < 1) {
            return -1;
        }
        String s = sql.replace("\r\n", "\n").replace('\r', '\n');
        int pos = 0, ln = 1;
        while (ln < line) {
            int nl = s.indexOf('\n', pos);
            if (nl < 0) {
                return -1;
            }
            pos = nl + 1;
            ln++;
        }
        int off = pos + (col - 1);
        return off <= s.length() ? off : s.length();
    }

    // =====================================================================
    // 모양: 색·글꼴·납작한 버튼·아이콘 (표준 Swing 만, 그림 파일 없음)
    // =====================================================================
    static final class Look {
        // 화면 색. 다크 모드로 바꾸면 이 값들이 어두운 짝으로 바뀐다 (setDark)
        static final Color L_ACCENT = new Color(0x2F, 0x6F, 0xDE);
        static final Color L_ACCENT_HOVER = new Color(0x3B, 0x7C, 0xEB);
        static final Color L_ACCENT_DOWN = new Color(0x25, 0x59, 0xB8);
        static final Color L_BG = new Color(0xF4, 0xF6, 0xF9);
        static final Color L_HEADER = new Color(0xEE, 0xF1, 0xF5);
        static final Color L_LINE = new Color(0xD5, 0xDA, 0xE1);
        static final Color L_TEXT = new Color(0x1F, 0x29, 0x37);
        static final Color L_MUTED = new Color(0x6B, 0x72, 0x80);
        static Color ACCENT = L_ACCENT;
        static Color ACCENT_HOVER = L_ACCENT_HOVER;
        static Color ACCENT_DOWN = L_ACCENT_DOWN;
        static Color BG = L_BG;
        static Color HEADER = L_HEADER;
        static Color LINE = L_LINE;
        static Color TEXT = L_TEXT;
        static Color MUTED = L_MUTED;

        /** 다크 모드 여부 (저장하지 않는다: 다시 열면 라이트) */
        static boolean dark;
        /** 라이트 색 → 다크 색, 다크 색 → 라이트 색 (RGB 값으로) */
        private static final java.util.Map<Integer, Color> DARK_OF = new java.util.HashMap<Integer, Color>();
        private static final java.util.Map<Integer, Color> LIGHT_OF = new java.util.HashMap<Integer, Color>();
        private static final java.util.Map<Object, Object> UI_LIGHT = new java.util.HashMap<Object, Object>();

        static {
            // 눈에 많이 띄는 색은 손으로 고른 짝, 나머지는 밝기를 뒤집어 만든다
            pair(0xFFFFFF, 0x1B1E24); // 흰 바탕(글 칸·표)
            pair(L_BG.getRGB(), 0x15171C);
            pair(L_HEADER.getRGB(), 0x23272F);
            pair(L_LINE.getRGB(), 0x3A404B);
            pair(L_TEXT.getRGB(), 0xE6E8EC);
            pair(L_MUTED.getRGB(), 0x9AA3B2);
            pair(L_ACCENT.getRGB(), 0x4C8DFF);
            pair(L_ACCENT_HOVER.getRGB(), 0x6A9FFF);
            pair(L_ACCENT_DOWN.getRGB(), 0x3B74D6);
            pair(0x000000, 0xE6E8EC);
            pair(0x1E1E1E, 0xE0E2E6);
            pair(0x0000C8, 0x7AA7FF); // SQL 키워드
            pair(0x0000C0, 0x7AA7FE);
            pair(0xF8FAFC, 0x20242B); // 표 줄무늬
        }

        private static void pair(int light, int darkRgb) {
            Color l = new Color(light & 0xFFFFFF);
            Color d = new Color(darkRgb & 0xFFFFFF);
            DARK_OF.put(l.getRGB(), d);
            LIGHT_OF.put(d.getRGB(), l);
        }

        /** 라이트 색을 다크 짝으로: 밝기(HSL L)를 뒤집고 어두운 쪽을 살짝 띄운다 */
        private static Color invert(Color c) {
            Color d = DARK_OF.get(c.getRGB() | 0xFF000000);
            if (d != null) {
                return d;
            }
            float r = c.getRed() / 255f;
            float g = c.getGreen() / 255f;
            float b = c.getBlue() / 255f;
            float max = Math.max(r, Math.max(g, b));
            float min = Math.min(r, Math.min(g, b));
            float l = (max + min) / 2f;
            float s = max == min ? 0f : l > 0.5f ? (max - min) / (2f - max - min) : (max - min) / (max + min);
            float h;
            if (max == min) {
                h = 0f;
            } else if (max == r) {
                h = ((g - b) / (max - min) + (g < b ? 6f : 0f)) / 6f;
            } else if (max == g) {
                h = ((b - r) / (max - min) + 2f) / 6f;
            } else {
                h = ((r - g) / (max - min) + 4f) / 6f;
            }
            float nl = 0.09f + 0.84f * (1f - l);
            // 진한 색 글자(링크·경고 등)는 어두운 바탕에서 읽히도록 조금 더 밝게
            if (s > 0.35f && l < 0.6f) {
                nl = Math.max(nl, 0.66f);
            }
            float q = nl < 0.5f ? nl * (1f + s) : nl + s - nl * s;
            float p = 2f * nl - q;
            Color out = new Color(hue(p, q, h + 1f / 3f), hue(p, q, h), hue(p, q, h - 1f / 3f));
            // 짝이 겹치지 않게(되돌릴 때 엉뚱한 색이 되지 않게) 이미 쓰인 다크 색이면 한 칸 비킨다
            while (LIGHT_OF.containsKey(out.getRGB()) && !LIGHT_OF.get(out.getRGB()).equals(c)) {
                out = new Color(out.getRed(), out.getGreen(), Math.min(255, out.getBlue() + 1) == out.getBlue() ? out.getBlue() - 1 : out.getBlue() + 1);
            }
            Color key = new Color(c.getRGB() & 0xFFFFFF);
            DARK_OF.put(key.getRGB(), out);
            LIGHT_OF.put(out.getRGB(), key);
            return out;
        }

        private static int hue(float p, float q, float t) {
            if (t < 0f) {
                t += 1f;
            }
            if (t > 1f) {
                t -= 1f;
            }
            float v = t < 1f / 6f ? p + (q - p) * 6f * t : t < 0.5f ? q : t < 2f / 3f ? p + (q - p) * (2f / 3f - t) * 6f : p;
            return Math.max(0, Math.min(255, Math.round(v * 255f)));
        }

        /**
         * 지금 모드에 맞는 색. 라이트 색을 넣으면 다크 모드에서는 어두운 짝을, 이미 짝(다크 색)이면 그대로 돌려준다.
         * 라이트 모드에서는 다크 짝을 넣어도 라이트 색으로 돌려준다. 여러 번 불러도 같은 값.
         */
        static Color tone(Color c) {
            if (c == null) {
                return null;
            }
            boolean ui = c instanceof javax.swing.plaf.UIResource;
            Color out;
            if (dark) {
                out = LIGHT_OF.containsKey(c.getRGB() | 0xFF000000) ? c : invert(c);
            } else {
                Color l = LIGHT_OF.get(c.getRGB() | 0xFF000000);
                out = l != null ? l : c;
            }
            if (c.getAlpha() != 255) {
                out = new Color(out.getRed(), out.getGreen(), out.getBlue(), c.getAlpha());
            }
            return ui && !(out instanceof javax.swing.plaf.UIResource) ? new javax.swing.plaf.ColorUIResource(out) : out;
        }

        /** HTML 글 안의 색 "#RRGGBB" 를 지금 모드에 맞게 */
        static String hex(String rgb) {
            Color c = tone(Color.decode(rgb));
            return String.format("#%02X%02X%02X", c.getRed(), c.getGreen(), c.getBlue());
        }

        /** 칠하기(하이라이트)도 그릴 때마다 지금 모드 색으로 */
        static final class TonePainter extends javax.swing.text.DefaultHighlighter.DefaultHighlightPainter {
            TonePainter(Color c) {
                super(c);
            }

            public Color getColor() {
                return tone(super.getColor());
            }
        }

        /** 라이트/다크 바꾸기: 색 상수, 새로 만들 부품의 기본색, 열려 있는 모든 창의 색과 글자 색을 바꾼다 */
        static void setDark(boolean on) {
            if (on == dark) {
                return;
            }
            dark = on;
            ACCENT = tone(L_ACCENT);
            ACCENT_HOVER = tone(L_ACCENT_HOVER);
            ACCENT_DOWN = tone(L_ACCENT_DOWN);
            BG = tone(L_BG);
            HEADER = tone(L_HEADER);
            LINE = tone(L_LINE);
            TEXT = tone(L_TEXT);
            MUTED = tone(L_MUTED);
            javax.swing.UIDefaults def = javax.swing.UIManager.getDefaults();
            if (UI_LIGHT.isEmpty()) {
                for (Object k : java.util.Collections.list(def.keys())) {
                    Object v = def.get(k);
                    if (v instanceof Color) {
                        UI_LIGHT.put(k, v);
                    }
                }
            }
            for (java.util.Map.Entry<Object, Object> e : UI_LIGHT.entrySet()) {
                def.put(e.getKey(), on ? new javax.swing.plaf.ColorUIResource(tone((Color) e.getValue())) : e.getValue());
            }
            for (java.awt.Window w : java.awt.Window.getWindows()) {
                retheme(w);
                w.repaint();
            }
        }

        private static boolean watching;

        /** 다크 모드일 때 새로 열리는 창(설정·고르기·알림 창)도 바로 바꾼다 */
        static void watchWindows() {
            if (watching) {
                return;
            }
            watching = true;
            java.awt.Toolkit.getDefaultToolkit().addAWTEventListener(new java.awt.event.AWTEventListener() {
                public void eventDispatched(java.awt.AWTEvent e) {
                    if (e.getID() == java.awt.event.WindowEvent.WINDOW_OPENED && dark) {
                        retheme(((java.awt.event.WindowEvent) e).getWindow());
                    }
                }
            }, java.awt.AWTEvent.WINDOW_EVENT_MASK);
        }

        /** 다크 모드 스크롤 막대: 화살표 없이 둥근 손잡이만 */
        static final class DarkBarUI extends javax.swing.plaf.basic.BasicScrollBarUI {
            protected void configureScrollBarColors() {
                thumbColor = tone(new Color(0xC4, 0xCA, 0xD4));
                trackColor = tone(BG);
            }

            protected JButton createDecreaseButton(int o) {
                return zero();
            }

            protected JButton createIncreaseButton(int o) {
                return zero();
            }

            private static JButton zero() {
                JButton b = new JButton();
                b.setPreferredSize(new Dimension(0, 0));
                b.setMinimumSize(new Dimension(0, 0));
                b.setMaximumSize(new Dimension(0, 0));
                return b;
            }

            protected void paintTrack(Graphics g, JComponent c, java.awt.Rectangle r) {
                g.setColor(trackColor);
                g.fillRect(r.x, r.y, r.width, r.height);
            }

            protected void paintThumb(Graphics g, JComponent c, java.awt.Rectangle r) {
                if (r.isEmpty()) {
                    return;
                }
                java.awt.Graphics2D g2 = (java.awt.Graphics2D) g.create();
                g2.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(isThumbRollover() ? tone(new Color(0xA0, 0xA8, 0xB4)) : thumbColor);
                g2.fillRoundRect(r.x + 3, r.y + 3, r.width - 6, r.height - 6, 8, 8);
                g2.dispose();
            }
        }

        /** 다크 모드 나눔 막대: 바탕색으로만 칠한다 */
        static final class DarkSplitUI extends javax.swing.plaf.basic.BasicSplitPaneUI {
            public javax.swing.plaf.basic.BasicSplitPaneDivider createDefaultDivider() {
                javax.swing.plaf.basic.BasicSplitPaneDivider d = new javax.swing.plaf.basic.BasicSplitPaneDivider(this) {
                    public void paint(Graphics g) {
                        g.setColor(BG);
                        g.fillRect(0, 0, getWidth(), getHeight());
                    }
                };
                d.setBorder(null);
                return d;
            }
        }

        /** 다크 모드 고르기 상자: 테두리 한 줄 + 작은 ▾ */
        static final class DarkComboUI extends javax.swing.plaf.basic.BasicComboBoxUI {
            protected JButton createArrowButton() {
                JButton b = new JButton() {
                    public void paint(Graphics g) {
                        g.setColor(tone(Color.WHITE));
                        g.fillRect(0, 0, getWidth(), getHeight());
                        g.setColor(MUTED);
                        int cx = getWidth() / 2;
                        int cy = getHeight() / 2;
                        g.fillPolygon(new int[] {cx - 4, cx + 4, cx}, new int[] {cy - 2, cy - 2, cy + 3}, 3);
                    }
                };
                b.setBorder(BorderFactory.createEmptyBorder());
                b.setFocusable(false);
                return b;
            }

            public void installUI(JComponent c) {
                super.installUI(c);
                if (c.getBorder() == null || c.getBorder() instanceof javax.swing.plaf.UIResource) {
                    c.setBorder(new javax.swing.plaf.BorderUIResource.LineBorderUIResource(LINE));
                }
            }
        }

        /** 부품과 그 안의 모든 부품의 바탕·글자·테두리·글 칸 색을 지금 모드로 */
        static void retheme(java.awt.Component c) {
            if (c == null) {
                return;
            }
            c.setBackground(tone(c.getBackground()));
            Color fg = c.getForeground();
            if (fg != null && !Color.WHITE.equals(fg)) {
                c.setForeground(tone(fg));
            }
            if (c instanceof JComponent) {
                JComponent j = (JComponent) c;
                j.setBorder(toneBorder(j.getBorder()));
            }
            // 운영체제 모양 그대로인 스크롤 막대·고르기 상자는 다크일 때만 납작한 모양으로 바꾸고, 라이트로 돌아오면 원래대로
            if (c instanceof javax.swing.JScrollBar) {
                javax.swing.JScrollBar sb = (javax.swing.JScrollBar) c;
                if (dark && !(sb.getUI() instanceof DarkBarUI)) {
                    sb.setUI(new DarkBarUI());
                } else if (!dark && sb.getUI() instanceof DarkBarUI) {
                    sb.updateUI();
                }
            }
            if (c instanceof javax.swing.JSplitPane) {
                javax.swing.JSplitPane sp = (javax.swing.JSplitPane) c;
                boolean lafUi = sp.getUI().getClass().getName().equals(javax.swing.UIManager.getString("SplitPaneUI"));
                if (dark && lafUi) {
                    int loc = sp.getDividerLocation();
                    sp.setUI(new DarkSplitUI());
                    sp.setDividerLocation(loc);
                } else if (!dark && sp.getUI() instanceof DarkSplitUI) {
                    int loc = sp.getDividerLocation();
                    sp.updateUI();
                    sp.setDividerLocation(loc);
                }
            }
            if (c instanceof javax.swing.JComboBox) {
                javax.swing.JComboBox<?> cb = (javax.swing.JComboBox<?>) c;
                if (dark && !(cb.getUI() instanceof DarkComboUI)) {
                    cb.setUI(new DarkComboUI());
                } else if (!dark && cb.getUI() instanceof DarkComboUI) {
                    cb.updateUI();
                }
            }
            if (c instanceof javax.swing.text.JTextComponent) {
                javax.swing.text.JTextComponent t = (javax.swing.text.JTextComponent) c;
                t.setCaretColor(tone(t.getCaretColor()));
                t.setSelectionColor(tone(t.getSelectionColor()));
                t.setSelectedTextColor(tone(t.getSelectedTextColor()));
                t.setDisabledTextColor(tone(t.getDisabledTextColor()));
                if (t.getDocument() instanceof javax.swing.text.StyledDocument) {
                    toneDoc((javax.swing.text.StyledDocument) t.getDocument());
                }
            }
            if (c instanceof javax.swing.JTable) {
                javax.swing.JTable t = (javax.swing.JTable) c;
                t.setGridColor(tone(t.getGridColor()));
                t.setSelectionBackground(tone(t.getSelectionBackground()));
                t.setSelectionForeground(tone(t.getSelectionForeground()));
                if (t.getTableHeader() != null) {
                    retheme(t.getTableHeader());
                }
            }
            if (c instanceof javax.swing.JTree && ((javax.swing.JTree) c).getCellRenderer() instanceof javax.swing.tree.DefaultTreeCellRenderer) {
                javax.swing.tree.DefaultTreeCellRenderer r = (javax.swing.tree.DefaultTreeCellRenderer) ((javax.swing.JTree) c).getCellRenderer();
                r.setTextNonSelectionColor(tone(r.getTextNonSelectionColor()));
                r.setTextSelectionColor(tone(r.getTextSelectionColor()));
                r.setBackgroundSelectionColor(tone(r.getBackgroundSelectionColor()));
                r.setBorderSelectionColor(tone(r.getBorderSelectionColor()));
            }
            if (c instanceof javax.swing.JScrollPane) {
                javax.swing.JScrollPane sp = (javax.swing.JScrollPane) c;
                retheme(sp.getVerticalScrollBar());
                retheme(sp.getHorizontalScrollBar());
                retheme(sp.getRowHeader());
                retheme(sp.getColumnHeader());
            }
            if (c instanceof javax.swing.JMenu) {
                retheme(((javax.swing.JMenu) c).getPopupMenu());
            }
            if (c instanceof JComponent && ((JComponent) c).getComponentPopupMenu() != null) {
                retheme(((JComponent) c).getComponentPopupMenu());
            }
            if (c instanceof java.awt.Container) {
                for (java.awt.Component k : ((java.awt.Container) c).getComponents()) {
                    retheme(k);
                }
            }
            if (c instanceof javax.swing.JTabbedPane) {
                javax.swing.JTabbedPane tp = (javax.swing.JTabbedPane) c;
                for (int i = 0; i < tp.getTabCount(); i++) {
                    retheme(tp.getComponentAt(i));
                }
            }
        }

        private static javax.swing.border.Border toneBorder(javax.swing.border.Border b) {
            if (b instanceof javax.swing.border.CompoundBorder) {
                javax.swing.border.CompoundBorder cb = (javax.swing.border.CompoundBorder) b;
                javax.swing.border.Border o = toneBorder(cb.getOutsideBorder());
                javax.swing.border.Border i = toneBorder(cb.getInsideBorder());
                return o == cb.getOutsideBorder() && i == cb.getInsideBorder() ? b : BorderFactory.createCompoundBorder(o, i);
            }
            if (b instanceof javax.swing.border.MatteBorder && ((javax.swing.border.MatteBorder) b).getMatteColor() != null) {
                javax.swing.border.MatteBorder m = (javax.swing.border.MatteBorder) b;
                Color c = tone(m.getMatteColor());
                if (c.equals(m.getMatteColor())) {
                    return b;
                }
                java.awt.Insets in = m.getBorderInsets();
                return BorderFactory.createMatteBorder(in.top, in.left, in.bottom, in.right, c);
            }
            if (b instanceof javax.swing.border.LineBorder && !(b instanceof javax.swing.plaf.UIResource)) {
                javax.swing.border.LineBorder l = (javax.swing.border.LineBorder) b;
                Color c = tone(l.getLineColor());
                return c.equals(l.getLineColor()) ? b : new javax.swing.border.LineBorder(c, l.getThickness(), l.getRoundedCorners());
            }
            if (b instanceof javax.swing.border.TitledBorder) {
                javax.swing.border.TitledBorder t = (javax.swing.border.TitledBorder) b;
                t.setTitleColor(tone(t.getTitleColor() != null ? t.getTitleColor() : javax.swing.UIManager.getColor("TitledBorder.titleColor")));
                t.setBorder(toneBorder(t.getBorder()));
                return t;
            }
            return b;
        }

        /** 글 칸의 글자 색·바탕 색 속성을 지금 모드로 */
        private static void toneDoc(javax.swing.text.StyledDocument doc) {
            int len = doc.getLength();
            int i = 0;
            while (i < len) {
                javax.swing.text.Element e = doc.getCharacterElement(i);
                int end = Math.min(len, e.getEndOffset());
                javax.swing.text.AttributeSet a = e.getAttributes();
                SimpleAttributeSet n = new SimpleAttributeSet();
                if (a.isDefined(StyleConstants.Foreground)) {
                    StyleConstants.setForeground(n, tone(StyleConstants.getForeground(a)));
                }
                if (a.isDefined(StyleConstants.Background)) {
                    StyleConstants.setBackground(n, tone(StyleConstants.getBackground(a)));
                }
                if (n.getAttributeCount() > 0) {
                    doc.setCharacterAttributes(i, end - i, n, false);
                }
                i = Math.max(end, i + 1);
            }
        }


        private Look() {
        }

        /** 설치된 글꼴 중 첫 번째 (없으면 null) */
        static String firstFont(String... names) {
            try {
                java.util.Set<String> have = new java.util.HashSet<String>(java.util.Arrays.asList(
                        java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames()));
                for (String n : names) {
                    if (have.contains(n)) {
                        return n;
                    }
                }
            } catch (Throwable ignore) {
                // 글꼴 목록을 못 읽으면 기본 글꼴
            }
            return null;
        }

        /** 화면 글꼴: 맑은 고딕 등 한글 글꼴이 있으면 그것, 없으면 자바 기본 */
        static Font ui(int style, int size) {
            String n = firstFont("Malgun Gothic", "\uB9D1\uC740 \uACE0\uB515", "Apple SD Gothic Neo", "NanumGothic", "Noto Sans KR", "Noto Sans CJK KR");
            return new Font(n != null ? n : Font.DIALOG, style, size);
        }

        /** 코드 글꼴: D2Coding(한글 고정폭)이 있으면 그것, 없으면 자바 기본 고정폭(한글 대체 글꼴 포함) */
        static Font mono(int size) {
            String n = firstFont("D2Coding", "D2Coding ligature");
            return new Font(n != null ? n : Font.MONOSPACED, Font.PLAIN, size);
        }

        /** 화면 전체 글꼴을 맞춘다 (창을 만들기 전에 부른다) */
        static void install() {
            Font f = ui(Font.PLAIN, 12);
            String[] keys = {"Button.font", "Label.font", "CheckBox.font", "ComboBox.font", "TabbedPane.font", "TextField.font",
                "ToolTip.font", "TitledBorder.font", "Tree.font", "Table.font", "TableHeader.font", "List.font", "Menu.font",
                "MenuItem.font", "PopupMenu.font", "OptionPane.messageFont", "OptionPane.buttonFont", "RadioButton.font"};
            for (String k : keys) {
                javax.swing.UIManager.put(k, new javax.swing.plaf.FontUIResource(f));
            }
        }

        /** 둥근 모서리 납작한 버튼. primary 면 파란 바탕 흰 글자 */
        static final class FlatButton extends JButton {
            FlatButton(String text, Icon icon, boolean primary) {
                super(text, icon);
                flat(this, primary);
            }
        }

        /** 어떤 JButton 이든 납작한 모양으로 (다른 창의 버튼에도 쓴다) */
        static void flat(JButton b, boolean primary) {
            b.setUI(new FlatUI(primary));
            b.setFocusPainted(false);
            b.setContentAreaFilled(false);
            b.setBorderPainted(false);
            b.setOpaque(false);
            b.setRolloverEnabled(true);
            b.setIconTextGap(6);
            b.setBorder(BorderFactory.createEmptyBorder(6, 12, 6, 12));
            b.setForeground(primary ? Color.WHITE : TEXT);
            b.setFont(ui(primary ? Font.BOLD : Font.PLAIN, 12));
            b.setCursor(java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.HAND_CURSOR));
        }

        /** 창 안의 버튼을 모두 납작하게(기본 버튼은 파랗게), 글 칸은 얇은 테두리로 */
        static void style(java.awt.Container root) {
            JButton def = root instanceof javax.swing.JRootPane ? ((javax.swing.JRootPane) root).getDefaultButton() : null;
            styleAll(root, def);
        }

        private static void styleAll(java.awt.Container c, JButton def) {
            for (java.awt.Component k : c.getComponents()) {
                if (k instanceof JButton && !(((JButton) k).getUI() instanceof FlatUI)
                        && !(k.getParent() instanceof javax.swing.JComboBox) && !(k instanceof javax.swing.plaf.basic.BasicArrowButton)) {
                    flat((JButton) k, k == def);
                } else if (k instanceof JTextField && !(k.getParent() instanceof javax.swing.JComboBox)
                        && !(k.getParent() instanceof javax.swing.JTable)) {
                    ((JTextField) k).setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(LINE),
                            BorderFactory.createEmptyBorder(3, 6, 3, 6)));
                }
                if (k instanceof java.awt.Container && !(k instanceof javax.swing.JComboBox)) {
                    styleAll((java.awt.Container) k, def);
                }
            }
        }

        static final class FlatUI extends javax.swing.plaf.basic.BasicButtonUI {
            private final boolean primary;

            FlatUI(boolean primary) {
                this.primary = primary;
            }

            public void paint(Graphics g, JComponent c) {
                java.awt.Graphics2D g2 = (java.awt.Graphics2D) g.create();
                g2.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
                javax.swing.ButtonModel m = ((javax.swing.AbstractButton) c).getModel();
                Color bg;
                boolean line = !primary;
                if (!m.isEnabled()) {
                    bg = Look.tone(new Color(0xF1, 0xF3, 0xF6));
                    line = true;
                } else if (primary) {
                    bg = m.isPressed() ? ACCENT_DOWN : m.isRollover() ? ACCENT_HOVER : ACCENT;
                } else {
                    bg = m.isPressed() ? Look.tone(new Color(0xE3, 0xE8, 0xEF)) : m.isRollover() ? Look.tone(new Color(0xEE, 0xF2, 0xF8)) : Look.tone(Color.WHITE);
                }
                g2.setColor(bg);
                g2.fillRoundRect(0, 0, c.getWidth() - 1, c.getHeight() - 1, 8, 8);
                if (line) {
                    g2.setColor(m.isRollover() && m.isEnabled() ? Look.tone(new Color(0xB8, 0xC2, 0xD0)) : LINE);
                    g2.drawRoundRect(0, 0, c.getWidth() - 1, c.getHeight() - 1, 8, 8);
                }
                g2.dispose();
                super.paint(g, c);
            }

            protected void paintText(Graphics g, javax.swing.AbstractButton b, java.awt.Rectangle r, String text) {
                java.awt.Graphics2D g2 = (java.awt.Graphics2D) g;
                g2.setRenderingHint(java.awt.RenderingHints.KEY_TEXT_ANTIALIASING, java.awt.RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                FontMetrics fm = g.getFontMetrics();
                g.setColor(b.getModel().isEnabled() ? b.getForeground() : MUTED);
                javax.swing.plaf.basic.BasicGraphicsUtils.drawStringUnderlineCharAt(g, text, b.getDisplayedMnemonicIndex(), r.x, r.y + fm.getAscent());
            }
        }

        /** 16px 선 아이콘 (그림 파일 없이 그린다) */
        static Icon icon(final String kind, final Color c) {
            return new Icon() {
                public int getIconWidth() {
                    return 16;
                }

                public int getIconHeight() {
                    return 16;
                }

                public void paintIcon(java.awt.Component comp, Graphics g, int x, int y) {
                    java.awt.Graphics2D g2 = (java.awt.Graphics2D) g.create();
                    g2.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
                    g2.translate(x, y);
                    g2.setColor(Color.WHITE.equals(c) ? c : Look.tone(c));
                    g2.setStroke(new java.awt.BasicStroke(1.6f, java.awt.BasicStroke.CAP_ROUND, java.awt.BasicStroke.JOIN_ROUND));
                    if ("run".equals(kind)) {
                        g2.fillPolygon(new int[] {4, 4, 13}, new int[] {2, 14, 8}, 3);
                    } else if ("paste".equals(kind)) {
                        g2.drawRoundRect(3, 3, 10, 12, 3, 3);
                        g2.fillRoundRect(5, 1, 6, 4, 2, 2);
                        g2.drawLine(6, 9, 10, 9);
                        g2.drawLine(6, 12, 10, 12);
                    } else if ("copy".equals(kind)) {
                        g2.drawRoundRect(5, 5, 9, 9, 3, 3);
                        g2.drawLine(2, 10, 2, 4);
                        g2.drawLine(2, 2, 2, 2);
                        g2.drawArc(2, 2, 4, 4, 90, 90);
                        g2.drawLine(4, 2, 10, 2);
                    } else if ("clear".equals(kind)) {
                        g2.drawLine(4, 4, 12, 12);
                        g2.drawLine(12, 4, 4, 12);
                    } else if ("spec".equals(kind)) {
                        for (int i = 0; i < 3; i++) {
                            g2.fillOval(2, 3 + i * 4, 3, 3);
                            g2.drawLine(7, 4 + i * 4, 14, 4 + i * 4);
                        }
                    } else if ("settings".equals(kind)) {
                        int[] knob = {10, 5, 8};
                        for (int i = 0; i < 3; i++) {
                            int yy = 3 + i * 5;
                            g2.drawLine(2, yy, 14, yy);
                            g2.fillOval(knob[i] - 2, yy - 2, 5, 5);
                        }
                    } else if ("ok".equals(kind) || "error".equals(kind) || "warn".equals(kind)) {
                        g2.fillOval(1, 1, 14, 14);
                        g2.setColor(Color.WHITE);
                        g2.setStroke(new java.awt.BasicStroke(1.8f, java.awt.BasicStroke.CAP_ROUND, java.awt.BasicStroke.JOIN_ROUND));
                        if ("ok".equals(kind)) {
                            g2.drawPolyline(new int[] {5, 7, 11}, new int[] {8, 10, 6}, 3);
                        } else if ("error".equals(kind)) {
                            g2.drawLine(5, 5, 11, 11);
                            g2.drawLine(11, 5, 5, 11);
                        } else {
                            g2.drawLine(8, 4, 8, 9);
                            g2.fillOval(7, 11, 2, 2);
                        }
                    }
                    g2.dispose();
                }
            };
        }

        /** 붙은 전환 버튼 [ 가 | 나 ]: 고른 칸은 흰 바탕·파란 굵은 글자. 막혀 있으면 회색 */
        static final class Segmented extends javax.swing.JComponent {
            private final String[] items;
            private final String[] tips;
            private int sel;
            private int hover = -1;
            private final List<ActionListener> listeners = new ArrayList<ActionListener>();

            Segmented(String[] items, String[] tips) {
                this.items = items;
                this.tips = tips;
                setFont(ui(Font.PLAIN, 12));
                setToolTipText("");
                java.awt.event.MouseAdapter m = new java.awt.event.MouseAdapter() {
                    public void mouseClicked(java.awt.event.MouseEvent e) {
                        int i = itemAt(e.getX());
                        if (isEnabled() && i >= 0 && i != sel) {
                            setSelected(i);
                            for (ActionListener l : listeners) {
                                l.actionPerformed(new ActionEvent(Segmented.this, ActionEvent.ACTION_PERFORMED, items[i]));
                            }
                        }
                    }

                    public void mouseMoved(java.awt.event.MouseEvent e) {
                        int i = isEnabled() ? itemAt(e.getX()) : -1;
                        if (i != hover) {
                            hover = i;
                            setCursor(java.awt.Cursor.getPredefinedCursor(i >= 0 && i != sel ? java.awt.Cursor.HAND_CURSOR : java.awt.Cursor.DEFAULT_CURSOR));
                            repaint();
                        }
                    }

                    public void mouseExited(java.awt.event.MouseEvent e) {
                        hover = -1;
                        repaint();
                    }
                };
                addMouseListener(m);
                addMouseMotionListener(m);
            }

            void addActionListener(ActionListener l) {
                listeners.add(l);
            }

            int getSelected() {
                return sel;
            }

            void setSelected(int i) {
                sel = i;
                repaint();
            }

            private int width(int i) {
                return getFontMetrics(getFont().deriveFont(Font.BOLD)).stringWidth(items[i]) + 26;
            }

            private int itemAt(int x) {
                int left = 2;
                for (int i = 0; i < items.length; i++) {
                    if (x >= left && x < left + width(i)) {
                        return i;
                    }
                    left += width(i);
                }
                return -1;
            }

            public String getToolTipText(java.awt.event.MouseEvent e) {
                int i = itemAt(e.getX());
                return i < 0 ? null : tips[i];
            }

            public Dimension getPreferredSize() {
                int w = 4;
                for (int i = 0; i < items.length; i++) {
                    w += width(i);
                }
                return new Dimension(w, 26);
            }

            public Dimension getMaximumSize() {
                return getPreferredSize();
            }

            protected void paintComponent(Graphics g0) {
                java.awt.Graphics2D g = (java.awt.Graphics2D) g0.create();
                g.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
                g.setRenderingHint(java.awt.RenderingHints.KEY_TEXT_ANTIALIASING, java.awt.RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                int w = getWidth() - 1;
                int h = getHeight() - 1;
                g.setColor(Look.tone(new Color(0xF1, 0xF4, 0xF9)));
                g.fillRoundRect(0, 0, w, h, 10, 10);
                g.setColor(LINE);
                g.drawRoundRect(0, 0, w, h, 10, 10);
                int x = 2;
                for (int i = 0; i < items.length; i++) {
                    int iw = width(i);
                    boolean on = i == sel;
                    if (on && isEnabled()) {
                        g.setColor(Look.tone(Color.WHITE));
                        g.fillRoundRect(x, 2, iw - 1, h - 4, 8, 8);
                        g.setColor(Look.tone(new Color(0xC9, 0xD6, 0xEA)));
                        g.drawRoundRect(x, 2, iw - 1, h - 4, 8, 8);
                    } else if (i == hover) {
                        g.setColor(Look.tone(new Color(0xE3, 0xEE, 0xFD)));
                        g.fillRoundRect(x, 2, iw - 1, h - 4, 8, 8);
                    }
                    g.setFont(on && isEnabled() ? getFont().deriveFont(Font.BOLD) : getFont());
                    g.setColor(!isEnabled() ? Look.tone(new Color(0xB8, 0xBE, 0xC8)) : on ? ACCENT : Look.tone(new Color(0x4B, 0x55, 0x63)));
                    java.awt.FontMetrics fm = g.getFontMetrics();
                    g.drawString(items[i], x + (iw - fm.stringWidth(items[i])) / 2, (h + fm.getAscent() - fm.getDescent()) / 2 + 1);
                    x += iw;
                }
                g.dispose();
            }
        }

        /** 납작한 탭: 테두리 없이, 고른 탭은 파란 글자 + 밑줄 */
        static final class FlatTabsUI extends javax.swing.plaf.basic.BasicTabbedPaneUI {
            protected void installDefaults() {
                super.installDefaults();
                tabInsets = new java.awt.Insets(6, 12, 6, 12);
                selectedTabPadInsets = new java.awt.Insets(0, 0, 0, 0);
                tabAreaInsets = new java.awt.Insets(0, 4, 0, 4);
                contentBorderInsets = new java.awt.Insets(1, 0, 0, 0);
            }

            protected void paintTabArea(Graphics g, int placement, int sel) {
                g.setColor(Look.tone(Color.WHITE));
                java.awt.Rectangle r = rects.length > 0 ? rects[0] : new java.awt.Rectangle(0, 0, 0, 24);
                g.fillRect(0, 0, tabPane.getWidth(), r.y + r.height);
                super.paintTabArea(g, placement, sel);
            }

            protected void paintTabBackground(Graphics g, int placement, int i, int x, int y, int w, int h, boolean isSel) {
                if (!isSel && getRolloverTab() == i) {
                    g.setColor(Look.tone(new Color(0xF1, 0xF5, 0xFB)));
                    g.fillRect(x, y, w, h);
                }
            }

            protected void paintTabBorder(Graphics g, int placement, int i, int x, int y, int w, int h, boolean isSel) {
                if (isSel) {
                    g.setColor(ACCENT);
                    g.fillRect(x + 4, y + h - 3, w - 8, 3);
                }
            }

            protected void paintFocusIndicator(Graphics g, int placement, java.awt.Rectangle[] rs, int i, java.awt.Rectangle ir,
                    java.awt.Rectangle tr, boolean isSel) {
            }

            protected void paintContentBorder(Graphics g, int placement, int sel) {
                java.awt.Rectangle r = rects.length > 0 ? rects[0] : new java.awt.Rectangle(0, 0, 0, 24);
                g.setColor(LINE);
                g.fillRect(0, r.y + r.height, tabPane.getWidth(), 1);
            }

            protected void paintText(Graphics g, int placement, Font font, FontMetrics fm, int i, String title,
                    java.awt.Rectangle tr, boolean isSel) {
                ((java.awt.Graphics2D) g).setRenderingHint(java.awt.RenderingHints.KEY_TEXT_ANTIALIASING,
                        java.awt.RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                Font f = isSel ? font.deriveFont(Font.BOLD) : font;
                g.setFont(f);
                g.setColor(isSel ? ACCENT : MUTED);
                FontMetrics m = g.getFontMetrics(f);
                g.drawString(title, tr.x + (tr.width - m.stringWidth(title)) / 2, tr.y + m.getAscent());
            }

            protected int calculateTabWidth(int placement, int i, FontMetrics fm) {
                return super.calculateTabWidth(placement, i, fm) + 8;
            }
        }

        /** 도구 막대 사이 세로 구분선 */
        static JComponent separator() {
            JPanel s = new JPanel();
            s.setBackground(LINE);
            s.setPreferredSize(new Dimension(1, 22));
            return s;
        }
    }

    public static void main(String[] args) {
        SwingUtilities.invokeLater(new Runnable() {
            public void run() {
                try {
                    javax.swing.UIManager.setLookAndFeel(javax.swing.UIManager.getSystemLookAndFeelClassName());
                } catch (Exception ignore) {
                    // 기본 Look&Feel 사용
                }
                Look.install();
                Look.watchWindows();
                new SqlMateGui().setVisible(true);
            }
        });
    }
}
