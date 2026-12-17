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

        // ---- DB 조회 결과 붙여넣기 (SQL Developer/Toad: 탭 구분, 제목줄, NULL 표기)
        StringBuilder db = new StringBuilder("TABLE_NAME\tCOLUMN_NAME\tCOMMENTS\n");
        for (int t = 0; t < 300; t++) {
            for (int k = 0; k < 20; k++) {
                db.append("TB_X").append(t).append('\t').append("C").append(k).append('\t').append(k == 0 ? "{null}" : "\uc124\uba85" + k).append('\n');
            }
        }
        rows = SpecEditor.splitCells(db.toString());
        g = SpecEditor.guess(rows, false);
        SpecEditor ed3 = new SpecEditor(null, null);
        c = ed3.apply(rows, g, false, null);
        check("DB \uacb0\uacfc: \uc5f4\u00b7\uc81c\ubaa9\uc904 \uc778\uc2dd", g.table == 0 && g.col == 1 && g.desc == 2 && g.header);
        check("DB \uacb0\uacfc: \ud14c\uc774\ube14 300 \u00b7 \uceec\ub7fc 6000", c[0] == 300 && c[1] == 6000);
        check("DB \uacb0\uacfc: {null} \uc740 \ube48 \uc124\uba85", ed3.findTable("TB_X5").findCol("C0")[1].isEmpty()
                && "\uc124\uba853".equals(ed3.findTable("TB_X5").findCol("C3")[1]));
        rows = SpecEditor.splitCells("TB_A\tC1\t\uc124\uba851\nTB_A\tC2\t\uc124\uba852\nTB_B\tC1\t\uc124\uba853\n");
        g = SpecEditor.guess(rows, false);
        check("DB \uacb0\uacfc: \uc81c\ubaa9\uc904 \uc5c6\uc774 3\uc5f4", g.table == 0 && g.col == 1 && g.desc == 2 && !g.header);
        rows = SpecEditor.splitCells("TABLE_NAME\tTABLE_TYPE\tCOMMENTS\nTB_A\tTABLE\t\uc0c1\ud488 \uae30\ubcf8\n");
        g = SpecEditor.guess(rows, true);
        check("DB \uacb0\uacfc: \ud14c\uc774\ube14 \uc124\uba85(all_tab_comments)", g.col == 0 && g.desc == 2 && g.header);

        // ---- 저장 → 다시 읽기 (설명 없는 등록도 유지), buildSpec 은 설명 있는 것만
        ed.getOrAddTable("EMPTY_TBL");
        File f = File.createTempFile("spec", ".tsv");
        ed.save(f);
        SpecEditor ed2 = new SpecEditor(null, null);
        ed2.load(f);
        f.delete();
        check("\uc800\uc7a5/\ubcf5\uc6d0: \uac74\uc218", ed2.tableCount() == ed.tableCount() && ed2.columnCount() == ed.columnCount()
                && ed2.findTable("EMPTY_TBL") != null);
        // 덮어쓰기 저장: 기존 파일을 바꿔치기하고 임시 파일은 남기지 않음
        File dirF = File.createTempFile("specdir", "");
        dirF.delete();
        dirF.mkdirs();
        File f2 = new File(dirF, "spec.tsv");
        SpecEditor eo = new SpecEditor(null, null);
        eo.getOrAddTable("FIRST_TBL");
        eo.save(f2);
        eo.getOrAddTable("SECOND_TBL");
        eo.save(f2);
        SpecEditor eoRead = new SpecEditor(null, null);
        eoRead.load(f2);
        String[] left = dirF.list();
        check("\uB36E\uC5B4\uC4F0\uAE30 \uC800\uC7A5: \uC0C8 \uB0B4\uC6A9\u00B7\uC784\uC2DC \uD30C\uC77C \uC5C6\uC74C", eoRead.findTable("SECOND_TBL") != null && left != null && left.length == 1);
        f2.delete();
        dirF.delete();
        TableSpec spec = ed2.buildSpec();
        check("buildSpec: \uc124\uba85", spec != null && spec.getWarnings().isEmpty());

        // 붙여넣기 창의 DB 조회 쿼리: 스키마를 비우면 USER_, 적으면 ALL_ + OWNER
        check("DB \uc870\ud68c \ucffc\ub9ac", SpecEditor.dbQuery(false, "").contains("FROM USER_COL_COMMENTS")
                && SpecEditor.dbQuery(false, "myapp").contains("FROM ALL_COL_COMMENTS\n WHERE OWNER = 'MYAPP'")
                && SpecEditor.dbQuery(true, "").startsWith("SELECT TABLE_NAME, COMMENTS\n  FROM USER_TAB_COMMENTS"));
        check("DB \uc870\ud68c \ucffc\ub9ac: \uc2a4\ud0a4\ub9c8 \ubd99\uc5ec \uaebc\ub0c4", SpecEditor.dbQuery(false, "myapp").startsWith("SELECT OWNER || '.' || TABLE_NAME AS TABLE_NAME, NULL AS COLUMN_NAME, COMMENTS\n  FROM ALL_TAB_COMMENTS")
                && SpecEditor.dbQuery(false, "myapp").contains("UNION ALL\nSELECT OWNER || '.' || TABLE_NAME AS TABLE_NAME, COLUMN_NAME, COMMENTS\n  FROM ALL_COL_COMMENTS"));
        // 컬럼명이 빈 줄은 테이블 설명으로 (한 번 붙여넣기로 테이블 설명 + 컬럼 설명)
        SpecEditor et = new SpecEditor(null, null);
        List<String[]> trows = SpecEditor.splitCells("TABLE_NAME\tCOLUMN_NAME\tCOMMENTS\nMYAPP.TB_ITEM\t\t\uc0c1\ud488 \uae30\ubcf8\nMYAPP.TB_ITEM\tITEM_NO\t\uc0c1\ud488\ubc88\ud638\n"
                + "MYAPP.TB_CUST\t(null)\t\uace0\uac1d \uae30\ubcf8\nMYAPP.TB_CUST\tCUST_NM\t\uace0\uac1d\uba85\n");
        int[] tc = et.apply(trows, SpecEditor.guess(trows, false), false, null);
        check("\ud14c\uc774\ube14 \uc124\uba85 \uc904 \ud568\uaed8 \ubd99\uc5ec\ub123\uae30", tc[0] == 2 && tc[1] == 2
                && "\uc0c1\ud488 \uae30\ubcf8".equals(et.findTable("TB_ITEM").desc) && "\uace0\uac1d \uae30\ubcf8".equals(et.findTable("TB_CUST").desc)
                && et.findTable("TB_CUST").findCol("(NULL)") == null);
        // 제목줄(TABLE_NAME COLUMN_NAME COMMENTS) 없이 복사해도, 컬럼명 자리가 (null) 이어도 같은 결과
        SpecEditor en = new SpecEditor(null, null);
        List<String[]> nrows = SpecEditor.splitCells("MYAPP.TB_ITEM\t(null)\t\uc0c1\ud488 \uae30\ubcf8\nMYAPP.TB_ITEM\tITEM_NO\t\uc0c1\ud488\ubc88\ud638\n");
        SpecEditor.Guess ng = SpecEditor.guess(nrows, false);
        int[] nc = en.apply(nrows, ng, false, null);
        check("\uc81c\ubaa9\uc904 \uc5c6\uc774 \ubd99\uc5ec\ub123\uae30", !ng.header && ng.table == 0 && ng.col == 1 && nc[0] == 1 && nc[1] == 1
                && "\uc0c1\ud488 \uae30\ubcf8".equals(en.findTable("TB_ITEM").desc) && "MYAPP".equals(en.findTable("TB_ITEM").schema));
        // ---- C46: 왼쪽(테이블) 붙여넣기에 들어온 컬럼 명세
        SpecEditor el = new SpecEditor(null, null);
        el.getOrAddTable("TB_ITEM").cols.add(new String[]{"ITEM_NO", ""});
        el.getOrAddTable("TB_CUST");
        List<String[]> lr = SpecEditor.splitCells("TB_ITEM\tITEM_NO\t상품번호\n");
        int[] lc = el.apply(lr, el.pasteGuess(lr, false, true), false, null);
        check("C46 왼쪽 1줄 → 컬럼 설명", el.columnPaste(lr) && "상품번호".equals(el.findTable("TB_ITEM").findCol("ITEM_NO")[1])
                && el.findTable("TB_ITEM").desc.isEmpty() && lc[2] == 1 && lc[3] == 0
                && SpecEditor.pasteDoneText(lc).endsWith("설명 갱신 1개(테이블 0 · 컬럼 1)."));
        lr = SpecEditor.splitCells("TB_A\tC1\t설명1\nTB_B\tC2\t설명2\n");
        lc = el.apply(lr, el.pasteGuess(lr, false, true), false, null);
        check("C46 왼쪽 테이블마다 1줄", el.columnPaste(lr) && lc[0] == 2 && lc[1] == 2
                && "설명2".equals(el.findTable("TB_B").findCol("C2")[1]) && el.findTable("TB_B").desc.isEmpty());
        lr = SpecEditor.splitCells("TB_ITEM.STK 재고\n");
        int before = el.tableCount();
        lc = el.apply(lr, el.pasteGuess(lr, false, true), false, null);
        check("C46 점 형식(등록된 테이블) → 컬럼", el.columnPaste(lr) && el.tableCount() == before && el.findTable("STK") == null
                && "재고".equals(el.findTable("TB_ITEM").findCol("STK")[1]) && el.findTable("TB_ITEM").schema.isEmpty());
        lr = SpecEditor.splitCells("TB_CUST\tCUST_NM\t고객명\n");
        SpecEditor.Guess rg = el.pasteGuess(lr, false, false);
        check("C46 오른쪽 1줄(등록된 테이블) → 테이블명 열", rg.table == 0 && rg.col == 1 && rg.desc == 2);
        // 그대로: 등록 안 된 점 형식은 스키마.테이블, 테이블 목록, 타입 열, 이름 열 셋, 오른쪽 미등록 1줄
        lr = SpecEditor.splitCells("MYAPP.TB_X 업무 기본\n");
        el.apply(lr, SpecEditor.guess(lr, true), true, null);
        check("C46 그대로: 미등록 점 형식 = 스키마.테이블", !el.columnPaste(lr) && "MYAPP".equals(el.findTable("TB_X").schema)
                && "업무 기본".equals(el.findTable("TB_X").desc));
        check("C46 그대로: 테이블 목록·타입 열·이름 열 셋", !el.columnPaste(SpecEditor.splitCells("TB_ITEM\t상품 기본\nTB_CUST\t고객\n"))
                && !el.columnPaste(SpecEditor.splitCells("ITEM_NO\tNUMBER\t상품번호\n"))
                && !el.columnPaste(SpecEditor.splitCells("MYAPP\tTB_Q\tTABLE\t큐\n")));
        lr = SpecEditor.splitCells("EMP_ID\tEMPNO\t사원ID\n");
        check("C46 그대로: 오른쪽 미등록 1줄은 선택한 테이블에", el.pasteGuess(lr, false, false).table == -1);
        // CSV 파일 불러오기: MS949, 따옴표 안 쉼표·줄바꿈, 컬럼명 빈 줄=테이블 설명, 겹치면 덮어쓰기(빈 값은 유지)
        File cf = File.createTempFile("spec", ".csv");
        java.io.OutputStream co = new java.io.FileOutputStream(cf);
        co.write(("\"TABLE_NAME\",\"COLUMN_NAME\",\"COMMENTS\"\r\n\"MYAPP.TB_ITEM\",,\"\uc0c1\ud488 \uae30\ubcf8\"\r\n"
                + "\"MYAPP.TB_ITEM\",\"ITEM_NO\",\"\uc0c1\ud488\ubc88\ud638, \uc2e0\uaddc\"\r\n\"MYAPP.TB_ITEM\",\"STK\",\"\uc7ac\uace0\n(\uc6d0)\"\r\n\"MYAPP.TB_ITEM\",\"SH_CD\",\r\n")
                .getBytes(java.nio.charset.Charset.forName("MS949")));
        co.close();
        SpecEditor ef = new SpecEditor(null, null);
        ef.addRow("TB_ITEM", "", "\uc61b \uc124\uba85");
        ef.addRow("TB_ITEM", "ITEM_NO", "\uc61b \uc0c1\ud488");
        ef.addRow("TB_ITEM", "SH_CD", "\uc9c0\uc810");
        int[] fc = ef.importFileData(cf);
        cf.delete();
        SpecEditor.Tbl ft = ef.findTable("TB_ITEM");
        check("CSV \ud30c\uc77c \ubd88\ub7ec\uc624\uae30(MS949, \ub36e\uc5b4\uc4f0\uae30)", fc[4] == 0 && "\uc0c1\ud488 \uae30\ubcf8".equals(ft.desc) && "MYAPP".equals(ft.schema)
                && "\uc0c1\ud488\ubc88\ud638, \uc2e0\uaddc".equals(ft.findCol("ITEM_NO")[1]) && "\uc7ac\uace0 (\uc6d0)".equals(ft.findCol("STK")[1])
                && "\uc9c0\uc810".equals(ft.findCol("SH_CD")[1]) && ef.tableCount() == 1);
        // UTF-16 으로 내보낸 CSV(BOM 있음, 쉼표) / UTF-16 탭 구분(BOM 없음): 제목줄이 OWNER||'.'||TABLE_NAME 이어도
        String u16 = "\"OWNER||'.'||TABLE_NAME\",\"COLUMN_NAME\",\"COMMENTS\"\r\n\"BIZCI.CIHS_CUSTOMER_CI\",\"\",\"\uace0\uac1d\uc815\ubcf4CI\uc774\ub825\"\r\n"
                + "\"BIZCI.CIHS_CUSTOMER_CI\",\"CI_VAL\",\"CI\uac12\"\r\n\"BIZCI.CIHS_CUSTOMER_CI\",\"CUST_NO\",\"\uace0\uac1d\ubc88\ud638\"\r\n";
        for (int k = 0; k < 2; k++) {
            File uf = File.createTempFile("spec16", ".csv");
            java.io.OutputStream uo = new java.io.FileOutputStream(uf);
            String body = k == 0 ? u16 : u16.replace("\",\"", "\t").replace("\"", "");
            if (k == 0) {
                uo.write(new byte[]{(byte) 0xFF, (byte) 0xFE});
            }
            uo.write(body.getBytes("UTF-16LE"));
            uo.close();
            SpecEditor eu = new SpecEditor(null, null);
            int[] uc = eu.importFileData(uf);
            uf.delete();
            SpecEditor.Tbl ut = eu.findTable("CIHS_CUSTOMER_CI");
            check("UTF-16 CSV \ubd88\ub7ec\uc624\uae30 " + k, ut != null && "UTF-16".equals(eu.lastEncoding) && "BIZCI".equals(ut.schema)
                    && "\uace0\uac1d\uc815\ubcf4CI\uc774\ub825".equals(ut.desc) && "\uace0\uac1d\ubc88\ud638".equals(ut.findCol("CUST_NO")[1]) && eu.tableCount() == 1 && uc[1] == 2);
        }
        // 스키마: OWNER.TABLE_NAME 결과를 붙여넣으면 스키마를 기억하고, 저장·복원·명세에 이어진다
        SpecEditor es = new SpecEditor(null, null);
        List<String[]> srows = SpecEditor.splitCells("TABLE_NAME\tCOLUMN_NAME\tCOMMENTS\nMYAPP.TB_ITEM\tITEM_NO\t\uc0c1\ud488\nMYAPP.TB_ITEM\tSTK\t\uc7ac\uace0\nTB_X\tC\t\uc124\uba85\n");
        SpecEditor.Guess sg = SpecEditor.guess(srows, false);
        int[] sc = es.apply(srows, sg, false, null);
        check("\uc2a4\ud0a4\ub9c8 \ubd99\uc5ec\ub123\uae30", sc[0] == 2 && "MYAPP".equals(es.findTable("TB_ITEM").schema)
                && es.findTable("MYAPP.TB_ITEM") == es.findTable("TB_ITEM") && es.findTable("TB_X").schema.isEmpty());
        File sf = File.createTempFile("spec", ".tsv");
        es.save(sf);
        SpecEditor es2 = new SpecEditor(null, null);
        es2.load(sf);
        sf.delete();
        TableSpec ss = es2.buildSpec();
        check("\uc2a4\ud0a4\ub9c8 \uc800\uc7a5/\ubcf5\uc6d0/\uba85\uc138", "MYAPP".equals(es2.findTable("TB_ITEM").schema) && ss != null
                && "MYAPP".equals(ss.schemaOf("TB_ITEM")) && ss.schemaOf("TB_X") == null && "\uc7ac\uace0".equals(ss.columnDesc("TB_ITEM", "STK")));
        // ---- 검색: 테이블·컬럼·설명, 띄어 쓴 낱말은 AND
        SpecEditor srch = new SpecEditor(null, null);
        SpecEditor.Tbl srchA = srch.getOrAddTable("TB_ITEM");
        srchA.schema = "MYAPP";
        srchA.desc = "\uc0c1\ud488 \uae30\ubcf8";
        srchA.cols.add(new String[]{"ITEM_NO", "\uc0c1\ud488\ubc88\ud638"});
        srchA.cols.add(new String[]{"STK", "\uc7ac\uace0"});
        SpecEditor.Tbl srchC = srch.getOrAddTable("TB_CUST");
        srchC.desc = "\uace0\uac1d \uae30\ubcf8";
        srchC.cols.add(new String[]{"CUST_NO", "\uace0\uac1d\ubc88\ud638"});
        srchC.cols.add(new String[]{"ITEM_NO", "\ub300\ud45c\uc0c1\ud488\ubc88\ud638"});
        int[] n1 = SpecEditor.searchCounts(srch.tables, SpecEditor.searchTerms("\uc0c1\ud488\ubc88\ud638"));
        int[] n2 = SpecEditor.searchCounts(srch.tables, SpecEditor.searchTerms("cust \uc0c1\ud488"));
        int[] n3 = SpecEditor.searchCounts(srch.tables, SpecEditor.searchTerms("myapp"));
        check("\uba85\uc138 \uac80\uc0c9", n1[0] == 2 && n1[1] == 2 && n2[0] == 1 && n2[1] == 1 && n3[0] == 1 && n3[1] == 0
                && SpecEditor.colMatches(srchA, srchA.cols.get(1), SpecEditor.searchTerms("\uae30\ubcf8"))
                && !SpecEditor.colMatches(srchC, srchC.cols.get(0), SpecEditor.searchTerms("\uc0c1\ud488"))
                && SpecEditor.searchTerms("  ").length == 0);
        // 상태 줄 요약: 설명 없는 컬럼만 센다, 0 이면 빼고
        srchC.cols.add(new String[]{"MEMO", ""});
        check("\uc0c1\ud0dc \uc694\uc57d", ("\uc800\uc7a5\ub428 \u00b7 \ud14c\uc774\ube14 2 \u00b7 \uceec\ub7fc 5 \u00b7 \uc124\uba85 \uc5c6\uc74c 1").equals(SpecEditor.summaryText(srch.tables))
                && ("\uc800\uc7a5\ub428 \u00b7 \ud14c\uc774\ube14 0 \u00b7 \uceec\ub7fc 0").equals(SpecEditor.summaryText(new java.util.ArrayList<SpecEditor.Tbl>())));
        // 이름 변경(SqlMate) 호환: 새 저장 파일이 없으면 예전 .sqlformatter-spec.tsv 를 읽고, 저장은 새 이름으로
        java.io.File sd = java.nio.file.Files.createTempDirectory("specstore").toFile();
        java.io.File oldF = new java.io.File(sd, ".sqlformatter-spec.tsv");
        java.io.File newF = new java.io.File(sd, ".sqlmate-spec.tsv");
        check("저장 파일: 아무것도 없으면 새 이름", SpecEditor.loadFile(sd).equals(newF));
        java.io.Writer ow = new java.io.OutputStreamWriter(new java.io.FileOutputStream(oldF), "UTF-8");
        ow.write("TB_OLD\tC1\t예전 설명\n");
        ow.close();
        check("저장 파일: 예전 이름만 있으면 예전 파일", SpecEditor.loadFile(sd).equals(oldF));
        SpecEditor edOld = new SpecEditor(null, null);
        edOld.load(SpecEditor.loadFile(sd));
        check("저장 파일: 예전 파일 내용 복원", edOld.findTable("TB_OLD") != null && "예전 설명".equals(edOld.findTable("TB_OLD").findCol("C1")[1]));
        edOld.save(newF);
        check("저장 파일: 둘 다 있으면 새 이름, 예전 파일은 그대로", SpecEditor.loadFile(sd).equals(newF) && oldF.isFile());
        SpecEditor edNew = new SpecEditor(null, null);
        edNew.load(SpecEditor.loadFile(sd));
        check("저장 파일: 새 파일로 옮겨진 내용", edNew.findTable("TB_OLD") != null && "예전 설명".equals(edNew.findTable("TB_OLD").findCol("C1")[1]));
        newF.delete();
        oldF.delete();
        sd.delete();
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
