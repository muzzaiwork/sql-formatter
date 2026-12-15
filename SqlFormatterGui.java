import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.datatransfer.Transferable;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;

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

    private final JTextArea input = new JTextArea();
    private final JTextArea output = new JTextArea();
    private final JTextField specField = new JTextField();
    private final JTextField traceField = new JTextField();
    private final JLabel status = new JLabel(" ");

    public SqlFormatterGui() {
        super("Oracle SQL 포매터");
        setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
        setLayout(new BorderLayout(6, 6));

        Font mono = new Font(Font.MONOSPACED, Font.PLAIN, 13);
        input.setFont(mono);
        output.setFont(mono);
        output.setEditable(false);
        input.setTabSize(4);
        output.setTabSize(4);
        input.setBorder(BorderFactory.createEmptyBorder(4, 6, 4, 6));
        output.setBorder(BorderFactory.createEmptyBorder(4, 6, 4, 6));

        add(buildOptions(), BorderLayout.NORTH);

        JPanel inPanel = titled("입력 (SQL 또는 iBatis XML)", input);
        JPanel outPanel = titled("결과", output);
        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, inPanel, outPanel);
        split.setResizeWeight(0.5);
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

        input.setText("select a.emp_id,a.emp_nm,b.dept_nm from emp a,dept b "
                + "where a.dept_id=b.dept_id and a.use_yn='Y'");
        setPreferredSize(new Dimension(900, 720));
        pack();
        setLocationRelativeTo(null);
    }

    private JPanel buildOptions() {
        JPanel p = new JPanel();
        p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS));

        JPanel row1 = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 2));
        JButton runBtn = new JButton("변환 (Ctrl+Enter)");
        runBtn.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                run();
            }
        });
        JButton copyBtn = new JButton("결과 복사");
        copyBtn.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                getToolkit().getSystemClipboard().setContents(new StringSelection(output.getText()), null);
                status.setText("결과를 클립보드에 복사했습니다.");
            }
        });
        JButton pasteBtn = new JButton("붙여넣기");
        pasteBtn.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                paste();
            }
        });
        JButton clearBtn = new JButton("지우기");
        clearBtn.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                input.setText("");
                output.setText("");
                status.setText(" ");
            }
        });
        row1.add(runBtn);
        row1.add(pasteBtn);
        row1.add(copyBtn);
        row1.add(clearBtn);
        p.add(row1);

        JPanel row2 = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 2));
        row2.add(new JLabel("추적 컬럼(쉼표 구분, 선택):"));
        traceField.setPreferredSize(new Dimension(220, 24));
        row2.add(traceField);
        row2.add(new JLabel("명세 파일(선택):"));
        specField.setPreferredSize(new Dimension(240, 24));
        row2.add(specField);
        JButton specBtn = new JButton("찾기…");
        specBtn.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                JFileChooser fc = new JFileChooser();
                if (fc.showOpenDialog(SqlFormatterGui.this) == JFileChooser.APPROVE_OPTION) {
                    specField.setText(fc.getSelectedFile().getAbsolutePath());
                }
            }
        });
        row2.add(specBtn);
        p.add(row2);
        return p;
    }

    private JPanel titled(String title, JTextArea area) {
        JPanel panel = new JPanel(new BorderLayout());
        panel.setBorder(BorderFactory.createTitledBorder(title));
        JScrollPane sp = new JScrollPane(area);
        sp.setPreferredSize(new Dimension(880, 300));
        panel.add(sp, BorderLayout.CENTER);
        return panel;
    }

    private void paste() {
        try {
            Transferable t = getToolkit().getSystemClipboard().getContents(null);
            if (t != null && t.isDataFlavorSupported(DataFlavor.stringFlavor)) {
                input.setText((String) t.getTransferData(DataFlavor.stringFlavor));
                status.setText("클립보드 내용을 붙여넣었습니다.");
            }
        } catch (Exception ex) {
            status.setText("붙여넣기 실패: " + ex.getMessage());
        }
    }

    private void run() {
        String sql = input.getText();
        if (sql.trim().isEmpty()) {
            output.setText("");
            status.setText("입력이 비어 있습니다.");
            return;
        }
        try {
            TableSpec spec = null;
            String specPath = specField.getText().trim();
            if (!specPath.isEmpty()) {
                File f = new File(specPath);
                if (!f.isFile()) {
                    status.setText("명세 파일을 찾을 수 없습니다: " + specPath);
                    return;
                }
                spec = TableSpec.fromFile(f, "UTF-8");
            }
            List<String> traces = new ArrayList<String>();
            for (String c : traceField.getText().split(",")) {
                if (!c.trim().isEmpty()) {
                    traces.add(c.trim());
                }
            }
            SqlFormatterMain.Report rep = SqlFormatterMain.process(sql, spec, traces);
            output.setText(rep.text);
            output.setCaretPosition(0);
            if (rep.hasErrors) {
                status.setText("오류가 있어 정렬하지 않았습니다. 결과창의 위치를 확인하세요.");
            } else if (!rep.verified) {
                status.setText("정렬 전후 토큰이 달라 원본을 그대로 두었습니다(결과창 경고 참고).");
            } else {
                status.setText("변환 완료 (유형: " + (rep.ibatis ? "iBatis" : "Oracle SQL") + ", 동일성 검증 통과).");
            }
        } catch (Throwable ex) {
            output.setText("변환 중 오류가 발생했습니다: " + ex);
            status.setText("오류: " + ex.getMessage());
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
                new SqlFormatterGui().setVisible(true);
            }
        });
    }
}
