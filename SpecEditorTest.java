import java.io.File;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 테이블 명세 편집기(붙여넣기 해석·열 추측·쿼리에서 가져오기·저장) 테스트 (화면 없이 실행)
 * 실행: java SpecEditorTest
 */
public class SpecEditorTest {

    static int pass = 0, fail = 0;

    public static void main(String[] args) throws Exception {
        // ---- 엑셀에서 복사(탭 구분): No / 컬럼ID / 컬럼명 / 타입, 제목줄 포함
        String excel = "No\t\uceec\ub7fcID\t\uceec\ub7fc\uba85\t\ud0c0\uc785\n1\tEMP_ID\t\uc0ac\uc6d0ID\tVARCHAR2(10)\n2\tEMP_NM\t\uc0ac\uc6d0\uba85\tVARCHAR2(50)\n3\tSAL\t\uae09\uc5ec\tNUMBER\n";
        List<String[]> rows = SpecEditor.splitCells(excel);
        SpecEditor.Guess g = SpecEditor.guess(rows, false);
        check("\uc5d1\uc140: \uceec\ub7fc=2\uc5f4", g.col == 1);
        check("\uc5d1\uc140: \uc124\uba85=3\uc5f4", g.desc == 2);
        check("\uc5d1\uc140: \ud14c\uc774\ube14 \uc5f4 \uc5c6\uc74c", g.table == -1);
        check("\uc5d1\uc140: \uc81c\ubaa9\uc904", g.header);
        SpecEditor ed = new SpecEditor(null, null);
        SpecEditor.Tbl emp = ed.getOrAddTable("emp");
        int[] c = ed.apply(rows, g, false, emp);
        check("\uc5d1\uc140: 3\uac1c \ucd94\uac00", c[1] == 3 && emp.cols.size() == 3 && emp.findCol("SAL")[1].equals("\uae09\uc5ec"));

        // ---- 다시 붙여넣으면 중복 없이 설명만 갱신
        c = ed.apply(SpecEditor.splitCells("SAL \uae30\ubcf8\uae09\nEMP_ID\n"), SpecEditor.guess(SpecEditor.splitCells("SAL \uae30\ubcf8\uae09\nEMP_ID\n"), false), false, emp);
        check("\uc7ac\ubd99\uc5ec\ub123\uae30: \uac31\uc2e0 1, \ucd94\uac00 0", c[1] == 0 && c[2] == 1 && emp.cols.size() == 3
                && emp.findCol("SAL")[1].equals("\uae30\ubcf8\uae09") && emp.findCol("EMP_ID")[1].equals("\uc0ac\uc6d0ID"));

        // ---- 테이블명 열이 함께 있는 명세(쉼표) → 테이블 자동 등록
        String multi = "TABLE_NAME,COLUMN_NAME,COMMENTS\nDEPT,DEPT_ID,\ubd80\uc11cID\nDEPT,DEPT_NM,\ubd80\uc11c\uba85\nSALARY,SAL,\uae09\uc5ec\nSALARY,YEAR,\uc5f0\ub3c4\n";
        rows = SpecEditor.splitCells(multi);
        g = SpecEditor.guess(rows, false);
        check("\ub2e4\uc911 \ud14c\uc774\ube14: \ud14c\uc774\ube14=1\uc5f4, \uceec\ub7fc=2\uc5f4, \uc124\uba85=3\uc5f4", g.table == 0 && g.col == 1 && g.desc == 2 && g.header);
        c = ed.apply(rows, g, false, emp);
        check("\ub2e4\uc911 \ud14c\uc774\ube14: \ud14c\uc774\ube14 2\uac1c\u00b7\uceec\ub7fc 4\uac1c", c[0] == 2 && c[1] == 4 && ed.findTable("SALARY").cols.size() == 2);

        // ---- TABLE.COLUMN 공백 형식
        rows = SpecEditor.splitCells("BONUS.AMT \ubcf4\ub108\uc2a4 \uae08\uc561\nBONUS.EMP_ID \uc0ac\uc6d0ID");
        g = SpecEditor.guess(rows, false);
        ed.apply(rows, g, false, null);
        check("\uc810 \ud45c\uae30: BONUS.AMT", ed.findTable("BONUS") != null && "\ubcf4\ub108\uc2a4 \uae08\uc561".equals(ed.findTable("BONUS").findCol("AMT")[1]));

        // ---- 테이블 목록 붙여넣기
        rows = SpecEditor.splitCells("PAY\t\uae09\uc5ec \uc9c0\uae09 \ub0b4\uc5ed\nCONTRACTS\t\uacc4\uc57d");
        g = SpecEditor.guess(rows, true);
        c = ed.apply(rows, g, true, null);
        check("\ud14c\uc774\ube14 \ubaa9\ub85d: 2\uac1c \ub4f1\ub85d + \uc124\uba85", c[0] == 2 && "\uacc4\uc57d".equals(ed.findTable("CONTRACTS").desc) && !g.header);

        // ---- 쿼리에서 가져오기 (WITH 이름·DUAL 제외, 별칭 해석)
        Map<String, Set<String>> h = SpecEditor.harvest(
                "with rp as (select p.emp_id, max(p.pay_dt) d from pay p group by p.emp_id) "
                + "select e.emp_id, e.emp_nm, d.dept_nm, rp.d, (select count(*) from bonus b where b.emp_id = e.emp_id) cnt "
                + "from emp e join dept d on d.dept_id = e.dept_id left join rp on rp.emp_id = e.emp_id "
                + "where e.use_yn = 'Y' and exists (select 1 from dual) order by cnt");
        check("\uac00\uc838\uc624\uae30: \ud14c\uc774\ube14", h.keySet().toString().equals("[PAY, EMP, DEPT, BONUS]"));
        check("\uac00\uc838\uc624\uae30: EMP \uceec\ub7fc", h.get("EMP").toString().equals("[EMP_ID, EMP_NM, DEPT_ID, USE_YN]"));
        check("\uac00\uc838\uc624\uae30: PAY \uceec\ub7fc", h.get("PAY").toString().equals("[EMP_ID, PAY_DT]"));
        check("\uac00\uc838\uc624\uae30: DEPT \uceec\ub7fc", h.get("DEPT").toString().equals("[DEPT_NM, DEPT_ID]"));
        h = SpecEditor.harvest("update emp set sal = 1 where emp_id = 'A'");
        check("\uac00\uc838\uc624\uae30: UPDATE", h.get("EMP") != null && h.get("EMP").contains("SAL") && h.get("EMP").contains("EMP_ID"));

        // ---- 저장 → 다시 읽기 (설명 없는 등록도 유지), buildSpec 은 설명 있는 것만
        ed.getOrAddTable("EMPTY_TBL");
        File f = File.createTempFile("spec", ".tsv");
        ed.save(f);
        SpecEditor ed2 = new SpecEditor(null, null);
        ed2.load(f);
        f.delete();
        check("\uc800\uc7a5/\ubcf5\uc6d0: \uac74\uc218", ed2.tableCount() == ed.tableCount() && ed2.columnCount() == ed.columnCount()
                && ed2.findTable("EMPTY_TBL") != null);
        TableSpec spec = ed2.buildSpec();
        check("buildSpec: \uc124\uba85", spec != null && spec.getWarnings().isEmpty());

        System.out.println("SpecEditorTest: \uc131\uacf5 " + pass + " / \uc2e4\ud328 " + fail);
        if (fail > 0) {
            System.exit(1);
        }
    }

    static void check(String name, boolean ok) {
        if (ok) {
            pass++;
        } else {
            fail++;
            System.out.println("[\uc2e4\ud328] " + name);
        }
    }
}
