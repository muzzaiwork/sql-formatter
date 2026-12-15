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
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.util.ArrayList;
import java.util.List;
import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.JTextPane;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.table.DefaultTableModel;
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
 * 실행  : java -cp classes SqlFormatterGui
 *
 * 콘솔(비GUI) 변환은 SqlFormatterMain 을 그대로 쓰면 됩니다. 두 방식 모두 같은 처리 로직을 씁니다.
 */
public class SqlFormatterGui extends JFrame {

    // 입력/결과 창은 구문 색상을 입히기 위해 JTextPane 을 쓰고, 긴 줄이 접히지 않도록 가로 줄바꿈을 끈다.
    private final JTextPane input = new JTextPane() {
        public boolean getScrollableTracksViewportWidth() {
            return false;
        }
    };
    private final JTextArea logArea = new JTextArea();   // 로그(입력 유형·오류·경고·검증 상태·추적)
    private final JTextPane output = new JTextPane() {    // 포매팅 결과(정렬된 쿼리)
        public boolean getScrollableTracksViewportWidth() {
            return false;
        }
    };
    private final JTextField traceField = new JTextField();
    private final JLabel status = new JLabel(" ");
    private final UndoManager undo = new UndoManager();
    // 테이블 명세 편집용 표 모델: [테이블, 컬럼, 설명]. 컬럼을 비우면 테이블 설명.
    private final DefaultTableModel specModel = new DefaultTableModel(
            new Object[]{"\ud14c\uc774\ube14", "\uceec\ub7fc", "\uc124\uba85"}, 0);
    private JDialog specDialog;

    public SqlFormatterGui() {
        super("Oracle SQL \uD3EC\uB9E4\uD130");
        setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
        setLayout(new BorderLayout(6, 6));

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

        Font mono = new Font(Font.MONOSPACED, Font.PLAIN, 13);
        input.setFont(mono);
        logArea.setFont(mono);
        output.setFont(mono);
        logArea.setEditable(false);
        output.setEditable(false);
        logArea.setTabSize(4);
        input.setBorder(BorderFactory.createEmptyBorder(4, 6, 4, 6));
        logArea.setBorder(BorderFactory.createEmptyBorder(4, 6, 4, 6));
        output.setBorder(BorderFactory.createEmptyBorder(4, 6, 4, 6));

        add(buildOptions(), BorderLayout.NORTH);

        // \uC704: \uC785\uB825 / \uC544\uB798: (\uB85C\uADF8 + \uACB0\uACFC) \uB85C \uB098\uB208 \uCC3D
        JPanel inPanel = titled("\uC785\uB825 (SQL \uB610\uB294 iBatis XML)", input, true);
        JPanel logPanel = titled("\uB85C\uADF8 (\uC720\uD615\u00B7\uC624\uB958\u00B7\uACBD\uACE0\u00B7\uAC80\uC99D\u00B7\uCD94\uC801)", logArea);
        JPanel resPanel = titled("\uD3EC\uB9E4\uD305 \uACB0\uACFC (\uC815\uB82C\uB41C \uCFFC\uB9AC)", output, true);

        JSplitPane outSplit = new JSplitPane(JSplitPane.VERTICAL_SPLIT, logPanel, resPanel);
        outSplit.setResizeWeight(0.35);
        outSplit.setContinuousLayout(true);

        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, inPanel, outSplit);
        split.setResizeWeight(0.4);
        split.setContinuousLayout(true);
        add(split, BorderLayout.CENTER);

        status.setBorder(BorderFactory.createEmptyBorder(2, 8, 4, 8));
        add(status, BorderLayout.SOUTH);

        // Ctrl+Enter 로도 변환
        KeyStroke ctrlEnter = KeyStroke.getKeyStroke("control ENTER");
        input.getInputMap(JComponent.WHEN_FOCUSED).put(ctrlEnter, "run");
        input.getActionMap().put("run", new javax.swing.AbstractAction() {
            public void actionPerformed(ActionEvent e) {
                run();
            }
        });

        // 입력칸 실행 취소/다시 실행 (Ctrl+Z / Ctrl+Y)
        input.getDocument().addUndoableEditListener(undo);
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
            }

            public void removeUpdate(javax.swing.event.DocumentEvent e) {
                scheduleRecolor();
            }

            public void changedUpdate(javax.swing.event.DocumentEvent e) {
                // 속성(색)만 바뀐 경우이므로 다시 칠하지 않는다(무한 루프 방지).
            }
        });

        input.setText("select a.emp_id,a.emp_nm,b.dept_nm from emp a,dept b "
                + "where a.dept_id=b.dept_id and a.use_yn='Y'");
        SqlSyntax.recolor(input);
        setPreferredSize(new Dimension(900, 720));
        pack();
        setLocationRelativeTo(null);
    }

    private JPanel buildOptions() {
        JPanel p = new JPanel();
        p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS));

        JPanel row1 = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 2));
        JButton runBtn = new JButton("\uBCC0\uD658 (Ctrl+Enter)");
        runBtn.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                run();
            }
        });
        JButton copyBtn = new JButton("\uACB0\uACFC \uBCF5\uC0AC");
        copyBtn.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                getToolkit().getSystemClipboard().setContents(new StringSelection(output.getText()), null);
                status.setText("\uACB0\uACFC\uB97C \uD074\uB9BD\uBCF4\uB4DC\uC5D0 \uBCF5\uC0AC\uD588\uC2B5\uB2C8\uB2E4.");
            }
        });
        JButton pasteBtn = new JButton("\uBD99\uC5EC\uB123\uAE30");
        pasteBtn.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                paste();
            }
        });
        JButton clearBtn = new JButton("\uC9C0\uC6B0\uAE30");
        clearBtn.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                input.setText("");
                logArea.setText("");
                output.setText("");
                input.getHighlighter().removeAllHighlights();
                output.getHighlighter().removeAllHighlights();
                undo.discardAllEdits();
                status.setText(" ");
            }
        });
        row1.add(runBtn);
        row1.add(pasteBtn);
        row1.add(copyBtn);
        row1.add(clearBtn);
        p.add(row1);

        JPanel row2 = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 2));
        row2.add(new JLabel("\uCD94\uC801 \uCEEC\uB7FC(\uC27C\uD45C \uAD6C\uBD84, \uC120\uD0DD):"));
        traceField.setPreferredSize(new Dimension(220, 24));
        row2.add(traceField);
        final JButton specBtn = new JButton(specBtnLabel());
        specBtn.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                openSpecEditor(specBtn);
            }
        });
        // \uBA85\uC138\uAC00 \uBC14\uB00C\uBA74 \uBC84\uD2BC \uB77C\uBCA8\uC758 \uAC74\uC218 \uD45C\uC2DC\uB97C \uAC31\uC2E0\uD55C\uB2E4.
        specModel.addTableModelListener(new javax.swing.event.TableModelListener() {
            public void tableChanged(javax.swing.event.TableModelEvent e) {
                specBtn.setText(specBtnLabel());
            }
        });
        row2.add(specBtn);
        p.add(row2);
        return p;
    }

    private String specBtnLabel() {
        int n = nonEmptySpecRows();
        // "\uD14C\uC774\uBE14 \uBA85\uC138 \uD3B8\uC9D1\u2026" + \uAC74\uC218
        return "\uD14C\uC774\uBE14 \uBA85\uC138 \uD3B8\uC9D1\u2026 (" + n + ")";
    }

    private int nonEmptySpecRows() {
        int n = 0;
        for (int i = 0; i < specModel.getRowCount(); i++) {
            if (!cell(i, 0).isEmpty() || !cell(i, 1).isEmpty() || !cell(i, 2).isEmpty()) {
                n++;
            }
        }
        return n;
    }

    private String cell(int row, int col) {
        Object v = specModel.getValueAt(row, col);
        return v == null ? "" : v.toString().trim();
    }

    /** 테이블 명세를 표로 편집하는 창을 연다. 내용은 specModel 에 그대로 남아 프로그램 전체에서 공유·저장된다. */
    private void openSpecEditor(JButton anchor) {
        if (specDialog != null) {
            specDialog.setVisible(true);
            specDialog.toFront();
            return;
        }
        specDialog = new JDialog(this, "\ud14c\uc774\ube14 \uba85\uc138 \ud3b8\uc9d1", false);
        specDialog.setLayout(new BorderLayout(6, 6));

        final JTable table = new JTable(specModel);
        table.setRowHeight(22);
        table.putClientProperty("terminateEditOnFocusLost", Boolean.TRUE);
        JScrollPane sp = new JScrollPane(table);
        sp.setPreferredSize(new Dimension(560, 320));
        specDialog.add(sp, BorderLayout.CENTER);

        JPanel help = new JPanel(new BorderLayout());
        help.setBorder(BorderFactory.createEmptyBorder(6, 8, 0, 8));
        JLabel tip = new JLabel("<html>\uceec\ub7fc\uc744 \ube44\uc6b0\uba74 \uadf8 \ud589\uc740 <b>\ud14c\uc774\ube14 \uc124\uba85</b>\uc774 \ub429\ub2c8\ub2e4. "
                + "\ub0b4\uc6a9\uc740 \ud504\ub85c\uadf8\ub7a8\uc744 \ub2eb\uc544\ub3c4 \uc720\uc9c0\ub429\ub2c8\ub2e4.</html>");
        help.add(tip, BorderLayout.CENTER);
        specDialog.add(help, BorderLayout.NORTH);

        JPanel btns = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 6));
        JButton addBtn = new JButton("\ud589 \ucd94\uac00");
        addBtn.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                specModel.addRow(new Object[]{"", "", ""});
                int r = specModel.getRowCount() - 1;
                table.changeSelection(r, 0, false, false);
                table.editCellAt(r, 0);
                table.requestFocusInWindow();
            }
        });
        JButton delBtn = new JButton("\uc120\ud0dd \ud589 \uc0ad\uc81c");
        delBtn.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                if (table.isEditing()) {
                    table.getCellEditor().stopCellEditing();
                }
                int[] rows = table.getSelectedRows();
                for (int i = rows.length - 1; i >= 0; i--) {
                    specModel.removeRow(rows[i]);
                }
            }
        });
        JButton importBtn = new JButton("CSV/\uba85\uc138 \ud30c\uc77c \ubd88\ub7ec\uc624\uae30\u2026");
        importBtn.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                importSpecFile();
            }
        });
        JButton clearBtn = new JButton("\ubaa8\ub450 \ube44\uc6b0\uae30");
        clearBtn.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                if (table.isEditing()) {
                    table.getCellEditor().stopCellEditing();
                }
                specModel.setRowCount(0);
            }
        });
        JButton closeBtn = new JButton("\ub2eb\uae30");
        closeBtn.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                if (table.isEditing()) {
                    table.getCellEditor().stopCellEditing();
                }
                specDialog.setVisible(false);
            }
        });
        btns.add(addBtn);
        btns.add(delBtn);
        btns.add(importBtn);
        btns.add(clearBtn);
        btns.add(closeBtn);
        specDialog.add(btns, BorderLayout.SOUTH);

        specDialog.pack();
        specDialog.setLocationRelativeTo(anchor);
        specDialog.setVisible(true);
    }

    /** CSV/TSV/공백 형식 명세 파일을 읽어 표에 행으로 추가한다(기존 TableSpec 로더 재사용). */
    private void importSpecFile() {
        JFileChooser fc = new JFileChooser();
        if (fc.showOpenDialog(specDialog != null ? specDialog : this) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        File f = fc.getSelectedFile();
        try {
            TableSpec s = TableSpec.fromFile(f, "UTF-8");
            int added = 0;
            for (String[] r : s.toRows()) {
                specModel.addRow(new Object[]{r[0], r[1], r[2]});
                added++;
            }
            StringBuilder msg = new StringBuilder(f.getName() + "\uc5d0\uc11c " + added + "\ud589\uc744 \ubd88\ub7ec\uc654\uc2b5\ub2c8\ub2e4.");
            for (String w : s.getWarnings()) {
                msg.append(" / ").append(w);
            }
            status.setText(msg.toString());
        } catch (Exception ex) {
            status.setText("\uba85\uc138 \ubd88\ub7ec\uc624\uae30 \uc2e4\ud328: " + ex.getMessage());
        }
    }

    /** 표에 입력된 명세로 TableSpec 을 만든다. 비어 있으면 null(명세 미사용). */
    private TableSpec buildSpec() {
        StringBuilder tsv = new StringBuilder();
        boolean any = false;
        for (int i = 0; i < specModel.getRowCount(); i++) {
            String t = cell(i, 0);
            String c = cell(i, 1);
            String d = cell(i, 2);
            if (t.isEmpty() && c.isEmpty() && d.isEmpty()) {
                continue;
            }
            // TableSpec 은 탭 구분을 먼저 인식하므로 탭으로 안전하게 넘긴다(설명의 쉼표 영향 없음).
            tsv.append(t).append('\t').append(c).append('\t').append(d).append('\n');
            any = true;
        }
        return any ? TableSpec.fromString(tsv.toString()) : null;
    }

    // ---- 명세 저장/복원 (프로그램 종료 후에도 유지) ----

    private static File specStoreFile() {
        String home = System.getProperty("user.home");
        File dir = (home != null && !home.isEmpty()) ? new File(home) : new File(".");
        return new File(dir, ".sqlformatter-spec.tsv");
    }

    private void loadSpecFromDisk() {
        File f = specStoreFile();
        if (!f.isFile()) {
            return;
        }
        BufferedReader br = null;
        try {
            br = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"));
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
                String[] parts = line.split("\t", -1);
                String t = parts.length > 0 ? parts[0] : "";
                String c = parts.length > 1 ? parts[1] : "";
                String d = parts.length > 2 ? parts[2] : "";
                specModel.addRow(new Object[]{t, c, d});
            }
        } catch (Exception ex) {
            status.setText("\uc800\uc7a5\ub41c \uba85\uc138\ub97c \ubd88\ub7ec\uc624\uc9c0 \ubabb\ud588\uc2b5\ub2c8\ub2e4: " + ex.getMessage());
        } finally {
            if (br != null) {
                try {
                    br.close();
                } catch (Exception ignore) {
                    // 닫기 실패는 무시
                }
            }
        }
    }

    private void saveSpecToDisk() {
        BufferedWriter bw = null;
        try {
            bw = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(specStoreFile()), "UTF-8"));
            for (int i = 0; i < specModel.getRowCount(); i++) {
                String t = cell(i, 0);
                String c = cell(i, 1);
                String d = cell(i, 2);
                if (t.isEmpty() && c.isEmpty() && d.isEmpty()) {
                    continue;
                }
                bw.write(t);
                bw.write('\t');
                bw.write(c);
                bw.write('\t');
                bw.write(d);
                bw.write('\n');
            }
        } catch (Exception ignore) {
            // 저장 실패는 조용히 넘어간다(다음 실행에 이전 내용 유지)
        } finally {
            if (bw != null) {
                try {
                    bw.close();
                } catch (Exception ignore) {
                    // 닫기 실패는 무시
                }
            }
        }
    }

    private JPanel titled(String title, JTextComponent area) {
        return titled(title, area, false);
    }

    private JPanel titled(String title, JTextComponent area, boolean gutter) {
        JPanel panel = new JPanel(new BorderLayout());
        panel.setBorder(BorderFactory.createTitledBorder(title));
        JScrollPane sp = new JScrollPane(area);
        if (gutter) {
            sp.setRowHeaderView(new LineGutter(area));
        }
        sp.setPreferredSize(new Dimension(880, 300));
        panel.add(sp, BorderLayout.CENTER);
        return panel;
    }

    private void scheduleRecolor() {
        SwingUtilities.invokeLater(new Runnable() {
            public void run() {
                SqlSyntax.recolor(input);
            }
        });
    }

    /** 텍스트 영역 왼쪽에 줄 번호를 그리는 거터. JScrollPane 의 행 머리글로 붙여 함께 스크롤된다. */
    static class LineGutter extends JComponent {
        private final JTextComponent area;

        LineGutter(JTextComponent area) {
            this.area = area;
            setFont(area.getFont());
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
            int w = fm.charWidth('0') * digits + 12;
            return new Dimension(w, Math.max(area.getPreferredSize().height, 1));
        }

        protected void paintComponent(Graphics g) {
            Rectangle clip = g.getClipBounds();
            g.setColor(new Color(245, 245, 245));
            g.fillRect(clip.x, clip.y, clip.width, clip.height);
            g.setColor(new Color(170, 170, 170));
            g.drawLine(getWidth() - 1, clip.y, getWidth() - 1, clip.y + clip.height);
            g.setFont(area.getFont());
            FontMetrics fm = g.getFontMetrics();
            g.setColor(new Color(120, 120, 120));
            javax.swing.text.Element root = area.getDocument().getDefaultRootElement();
            int n = root.getElementCount();
            for (int i = 0; i < n; i++) {
                try {
                    int off = root.getElement(i).getStartOffset();
                    Rectangle r = area.modelToView(off);
                    if (r == null) {
                        continue;
                    }
                    if (r.y + r.height < clip.y || r.y > clip.y + clip.height) {
                        continue;
                    }
                    String num = Integer.toString(i + 1);
                    int x = getWidth() - fm.stringWidth(num) - 6;
                    int y = r.y + fm.getAscent();
                    g.drawString(num, x, y);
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
            doc.setCharacterAttributes(0, len, DEF, true);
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
                doc.setCharacterAttributes(tk.start, tk.end - tk.start, a, false);
            }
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
                input.setText((String) t.getTransferData(DataFlavor.stringFlavor));
                status.setText("\uD074\uB9BD\uBCF4\uB4DC \uB0B4\uC6A9\uC744 \uBD99\uC5EC\uB123\uC5C8\uC2B5\uB2C8\uB2E4.");
            }
        } catch (Exception ex) {
            status.setText("\uBD99\uC5EC\uB123\uAE30 \uC2E4\uD328: " + ex.getMessage());
        }
    }

    private void run() {
        String sql = input.getText();
        if (sql.trim().isEmpty()) {
            logArea.setText("");
            output.setText("");
            output.getHighlighter().removeAllHighlights();
            input.getHighlighter().removeAllHighlights();
            status.setText("\uC785\uB825\uC774 \uBE44\uC5B4 \uC788\uC2B5\uB2C8\uB2E4.");
            return;
        }
        try {
            TableSpec spec = buildSpec();
            List<String> traces = new ArrayList<String>();
            for (String c : traceField.getText().split(",")) {
                if (!c.trim().isEmpty()) {
                    traces.add(c.trim());
                }
            }
            SqlFormatterMain.Report rep = SqlFormatterMain.process(sql, spec, traces);
            output.getHighlighter().removeAllHighlights();
            highlightInput(sql, rep);

            // \uB85C\uADF8 \uCC3D: \uC785\uB825 \uC720\uD615\u00B7\uC624\uB958\u00B7\uACBD\uACE0\u00B7\uAC80\uC99D \uC0C1\uD0DC + \uCEEC\uB7FC \uCD94\uC801 \uACB0\uACFC
            StringBuilder logText = new StringBuilder(rep.log == null ? "" : rep.log);
            for (String t : rep.traces) {
                logText.append("\n[\uCEEC\uB7FC \uCD94\uC801 \uACB0\uACFC]\n").append(t);
            }
            logArea.setText(logText.toString());
            logArea.setCaretPosition(0);

            // \uACB0\uACFC \uCC3D: \uC131\uACF5 \uC2DC \uC815\uB82C\uB41C \uCFFC\uB9AC, \uC624\uB958 \uC2DC \uC6D0\uBCF8 \uCFFC\uB9AC\uB97C \uBCF4\uC5EC\uC8FC\uACE0 \uC624\uB958 \uBD80\uBD84\uC744 \uBE68\uAC04\uC0C9\uC73C\uB85C \uCE60\uD55C\uB2E4.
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
                status.setText("\uC624\uB958 " + n + "\uAC74. \uB85C\uADF8\u00B7\uC785\uB825\uCE78\u00B7\uACB0\uACFC\uCC3D\uC758 \uBE68\uAC04\uC0C9 \uBD80\uBD84\uC744 \uACE0\uCE58\uC138\uC694.");
            } else if (!rep.verified) {
                output.setText(rep.formatted);
                SqlSyntax.recolor(output);
                output.setCaretPosition(0);
                status.setText("\uC815\uB82C \uC804\uD6C4 \uD1A0\uD070\uC774 \uB2EC\uB77C \uC6D0\uBCF8\uC744 \uADF8\uB300\uB85C \uB450\uC5C8\uC2B5\uB2C8\uB2E4(\uB85C\uADF8 \uACBD\uACE0 \uCC38\uACE0).");
            } else if (!rep.traceExtracts.isEmpty()) {
                // \uCD94\uC801 \uCEEC\uB7FC\uC774 \uC788\uC73C\uBA74 \uACB0\uACFC \uCC3D\uC5D0\uB294 '\uC601\uD5A5 \uC694\uC18C\uB9CC \uB0A8\uAE34 \uCD95\uC57D \uCFFC\uB9AC'\uB97C \uBCF4\uC5EC\uC900\uB2E4.
                // (\uC804\uCCB4 \uCFFC\uB9AC\uB294 \uCD94\uC801 \uCEEC\uB7FC\uC744 \uBE44\uC6B0\uBA74 \uB2E4\uC2DC \uB098\uC628\uB2E4. \uC804\uCCB4 \uC815\uB82C\u00B7\uAC80\uC99D\uC740 \uB85C\uADF8 \uCC3D\uC5D0 \uADF8\uB300\uB85C \uC788\uB2E4.)
                StringBuilder rb = new StringBuilder(
                        "-- [\uC601\uD5A5 \uC694\uC18C\uB9CC \uB0A8\uAE34 \uCD95\uC57D \uCFFC\uB9AC] \uC804\uCCB4 \uCFFC\uB9AC\uB97C \uBCF4\uB824\uBA74 \uCD94\uC801 \uCEEC\uB7FC\uC744 \uBE44\uC6B0\uACE0 \uB2E4\uC2DC \uBCC0\uD658\uD558\uC138\uC694.\n\n");
                for (String ex : rep.traceExtracts) {
                    rb.append(ex).append('\n');
                }
                output.setText(rb.toString());
                SqlSyntax.recolor(output);
                output.setCaretPosition(0);
                status.setText("\uCD95\uC57D \uCFFC\uB9AC \uD45C\uC2DC \uC911 (\uCD94\uC801 \uCEEC\uB7FC \uC9C0\uC815). \uC804\uCCB4 \uCFFC\uB9AC\uB294 \uCD94\uC801 \uCEEC\uB7FC\uC744 \uBE44\uC6B0\uACE0 \uBCC0\uD658\uD558\uC138\uC694.");
            } else {
                output.setText(rep.formatted);
                SqlSyntax.recolor(output);
                output.setCaretPosition(0);
                status.setText("\uBCC0\uD658 \uC644\uB8CC (\uC720\uD615: " + (rep.ibatis ? "iBatis" : "Oracle SQL") + ", \uB3D9\uC77C\uC131 \uAC80\uC99D \uD1B5\uACFC).");
            }
        } catch (Throwable ex) {
            logArea.setText("\uBCC0\uD658 \uC911 \uC624\uB958\uAC00 \uBC1C\uC0DD\uD588\uC2B5\uB2C8\uB2E4: " + ex);
            output.setText("");
            status.setText("\uC624\uB958: " + ex.getMessage());
        }
    }

    // \uBE68\uAC04\uC0C9: \uC624\uB958, \uC8FC\uD669\uC0C9: \uACBD\uACE0. \uC785\uB825\uCE78\uC5D0\uC11C \uD574\uB2F9 \uC704\uCE58\uB97C \uCE60\uD558\uACE0 \uCCAB \uC624\uB958\uB85C \uCEE4\uC11C\uB97C \uC62E\uAE34\uB2E4.
    private static final javax.swing.text.Highlighter.HighlightPainter ERR_PAINT =
            new javax.swing.text.DefaultHighlighter.DefaultHighlightPainter(new Color(255, 150, 150));
    private static final javax.swing.text.Highlighter.HighlightPainter WARN_PAINT =
            new javax.swing.text.DefaultHighlighter.DefaultHighlightPainter(new Color(255, 220, 140));

    /** \uC785\uB825\uCE78\uC5D0\uC11C \uC624\uB958(\uBE68\uAC15)\u00B7\uACBD\uACE0(\uC8FC\uD669) \uC704\uCE58\uB97C \uCE60\uD558\uACE0 \uCCAB \uC624\uB958\uB85C \uCEE4\uC11C\uB97C \uC62E\uAE34\uB2E4. */
    private void highlightInput(String sql, SqlFormatterMain.Report rep) {
        input.getHighlighter().removeAllHighlights();
        int firstErr = addHighlights(input, sql, 0, rep.issues, false);
        if (firstErr >= 0) {
            input.setCaretPosition(Math.min(firstErr, input.getDocument().getLength()));
            input.requestFocusInWindow();
        }
    }

    /**
     * \uC8FC\uC5B4\uC9C4 \uD14D\uC2A4\uD2B8 \uC601\uC5ED\uC5D0\uC11C, base \uC624\uD504\uC14B \uB4A4\uC5D0 \uB193\uC778 sql \uC548\uC758 \uC624\uB958/\uACBD\uACE0 \uC704\uCE58\uB97C \uCE60\uD55C\uB2E4.
     * errorsOnly \uC774\uBA74 \uC624\uB958\uB9CC \uCE60\uD55C\uB2E4. \uCCAB \uC624\uB958\uC758 (\uC601\uC5ED \uB0B4) \uC624\uD504\uC14B\uC744 \uB3CC\uB824\uC900\uB2E4(\uC5C6\uC73C\uBA74 -1).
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
                // \uBC94\uC704 \uBC16\uC774\uBA74 \uD45C\uC2DC\uB9CC \uC0DD\uB7B5
            }
            if (!i.warning && first < 0) {
                first = s;
            }
        }
        return first;
    }

    /** \uC624\uB958 \uC704\uCE58\uBD80\uD130 \uAC19\uC740 \uD1A0\uD070(\uB610\uB294 \uC904 \uB05D)\uAE4C\uC9C0\uB97C \uCE60\uD560 \uB05D \uC704\uCE58 */
    private static int highlightEnd(String sql, int off) {
        if (off >= sql.length()) {
            return off + 1;
        }
        char c = sql.charAt(off);
        if (Character.isLetterOrDigit(c) || c == '_') {
            int e = off;
            while (e < sql.length() && (Character.isLetterOrDigit(sql.charAt(e)) || sql.charAt(e) == '_')) {
                e++;
            }
            return e;
        }
        return off + 1; // \uAD04\uD638/\uC27C\uD45C/\uC5F0\uC0B0\uC790 \uB4F1\uC740 \uD55C \uAE00\uC790\uB9CC
    }

    /** (line, col) \u2192 \uC785\uB825 \uBB38\uC790\uC5F4\uC758 \uC624\uD504\uC14B. \uC904\uBC14\uAFC8\uC740 \n \uAE30\uC900(\uD14D\uC2A4\uD2B8\uC601\uC5ED\uACFC \uB3D9\uC77C) */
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

    public static void main(String[] args) {
        SwingUtilities.invokeLater(new Runnable() {
            public void run() {
                try {
                    javax.swing.UIManager.setLookAndFeel(javax.swing.UIManager.getSystemLookAndFeelClassName());
                } catch (Exception ignore) {
                    // 기본 Look&Feel 사용
                }
                new SqlFormatterGui().setVisible(true);
            }
        });
    }
}
