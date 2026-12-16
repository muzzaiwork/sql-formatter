import java.util.ArrayList;
import java.util.Arrays;

/**
 * 전체 파이프라인 테스트 (요구사항 문서의 출력 형식 그대로인지 확인)
 * 컴파일: javac -encoding UTF-8 -d classes *.java
 * 실행  : java -cp classes MainTest
 */
public class MainTest {

    static int pass = 0, fail = 0;

    public static void main(String[] args) {
        // 예시 1 전체 출력
        String out = SqlFormatterMain.process(
                "select a.emp_id,a.emp_nm,b.dept_nm from emp a,dept b where a.dept_id=b.dept_id and a.use_yn='Y'",
                null, new ArrayList<String>()).text;
        String expected = "\uC785\uB825 \uCFFC\uB9AC \uC720\uD615: Oracle SQL\n"
                + "\uC624\uB958 \uAC10\uC9C0 \uACB0\uACFC:\n"
                + "- \uC624\uB958 \uC5C6\uC74C\n"
                + "\uD3EC\uB9E4\uD305 \uACB0\uACFC:\n"
                + "SELECT A.EMP_ID\n"
                + "     , A.EMP_NM\n"
                + "     , B.DEPT_NM\n"
                + "  FROM EMP A\n"
                + "     , DEPT B\n"
                + " WHERE A.DEPT_ID = B.DEPT_ID\n"
                + "   AND A.USE_YN  = 'Y'\n";
        check("\uC608\uC2DC 1 \uC804\uCCB4 \uCD9C\uB825", out.equals(expected));
        if (!out.equals(expected)) {
            System.out.println(out);
        }

        // 예시 2: 컬럼 추적 포함
        out = SqlFormatterMain.process("select x.emp_nm, x.sal_grade from (select a.emp_nm, case when nvl(b.sal,0) >= 5000 then 'H' "
                + "else 'L' end as sal_grade from emp a left join salary b on a.emp_id=b.emp_id and b.year='2026' "
                + "where a.use_yn='Y') x", null, Arrays.asList("sal_grade")).text;
        check("\uC608\uC2DC 2 \uCD94\uC801 \uACBD\uB85C", out.contains("\uB300\uC0C1 \uCEEC\uB7FC: SAL_GRADE\n\uCD94\uC801 \uACBD\uB85C (\uCD5C\uC885 \uACB0\uACFC \u2192 \uC6D0\uCC9C):\n1\uB2E8\uACC4: [\uBA54\uC778 \uCFFC\uB9AC] X.SAL_GRADE\n"
                + "2\uB2E8\uACC4: [\uC778\uB77C\uC778 \uBDF0 X] CASE WHEN NVL(B.SAL, 0) >= 5000 THEN 'H' ELSE 'L' END\n\uC6D0\uCC9C: SALARY.SAL\n"));
        System.out.println(out);

        // 오류: 위치와 원인만 출력하고 포매팅하지 않음
        SqlFormatterMain.Report rep = SqlFormatterMain.process("select a, b from emp where (a = 1", null, null);
        check("\uC624\uB958 \uCD9C\uB825", rep.hasErrors && rep.text.contains("- Line 1, Column 28: \uAD04\uD638 \uBD88\uC77C\uCE58"));
        System.out.println(rep.text);

        // iBatis
        rep = SqlFormatterMain.process("<select id=\"x\">select a.x from t a where 1=1"
                + "<isNotEmpty prepend=\"AND\" property=\"y\">a.y = #y#</isNotEmpty></select>", null, Arrays.asList("x"));
        check("iBatis \uD310\uBCC4/\uCD94\uC801", rep.ibatis && rep.verified && rep.text.contains("\uC6D0\uCC9C: T.X"));
        System.out.println(rep.text);

        // iBatis: isEmpty/isNotEmpty 가 나란히 있으면 축약 쿼리에는 값이 있는 쪽만 들어간다 (둘 다 넣으면 "#minBal# 0")
        rep = SqlFormatterMain.process("<select id=\"y\">select v.amt, v.nm from tb_v v where v.amt &gt; "
                + "<isNotEmpty property=\"m\">#m#</isNotEmpty><isEmpty property=\"m\">0</isEmpty></select>",
                null, java.util.Arrays.asList("amt"));
        String ex = rep.traceExtracts.isEmpty() ? "" : rep.traceExtracts.get(0);
        check("iBatis \uBC30\uD0C0 \uD0DC\uADF8 \uD55C\uCABD\uB9CC", ex.contains("WHERE V.AMT &gt; #m#\n") && !ex.contains("#m# 0")
                && !ex.contains("V.NM"));
        // iBatis: 정렬 선택 isEqual 여러 개도 하나만 (ORDER BY 가 겹쳐 깨지지 않게)
        rep = SqlFormatterMain.process("<select id=\"z\">select a.amt from tb_a a <isEqual property=\"s\" compareValue=\"1\">"
                + "order by a.amt</isEqual><isEqual property=\"s\" compareValue=\"2\">order by a.dt</isEqual></select>",
                null, java.util.Arrays.asList("amt"));
        check("iBatis isEqual \uC815\uB82C \uC120\uD0DD", !rep.traceExtracts.isEmpty());

        // 명세의 스키마를 테이블명 앞에 붙여 정렬 (WITH 이름·이미 붙은 스키마·함수 안 FROM 은 그대로)
        TableSpec sspec = TableSpec.fromString("BIZSB.TB_ACCT\t\t\uacc4\uc88c\nBIZSB.TB_CUST\t\t\n");
        rep = SqlFormatterMain.process("with tb_cust as (select * from tb_acct) select extract(year from d) y from tb_cust c join bizsb.tb_acct a on 1 = 1",
                sspec, null, true);
        check("\uc2a4\ud0a4\ub9c8 \ubd99\uc774\uae30", rep.verified && rep.formatted.contains("FROM BIZSB.TB_ACCT  -- ")
                && rep.formatted.contains("FROM TB_CUST C") && rep.formatted.contains("JOIN BIZSB.TB_ACCT A") && !rep.formatted.contains("BIZSB.BIZSB")
                && rep.log.contains("TB_ACCT \u2192 BIZSB.TB_ACCT"));
        rep = SqlFormatterMain.process("<select id=\"q\">select a.x from tb_acct a <isNotEmpty prepend=\"where\" property=\"p\">a.k in (select k from tb_cust)</isNotEmpty></select>",
                sspec, null, true);
        check("iBatis \uc2a4\ud0a4\ub9c8 \ubd99\uc774\uae30", rep.verified && rep.formatted.contains("FROM BIZSB.TB_ACCT A") && rep.formatted.contains("FROM BIZSB.TB_CUST)"));
        rep = SqlFormatterMain.process("select a.x from tb_acct a", sspec, null, false);
        check("\uc2a4\ud0a4\ub9c8 \ub044\uba74 \uadf8\ub300\ub85c", rep.formatted.contains("FROM TB_ACCT A"));

        // 스키마를 붙여도 경고 위치는 사용자가 넣은 원문 기준
        rep = SqlFormatterMain.process("select a.x\nfrom tb_acct a, tb_etc e", sspec, null, true);
        check("\uc2a4\ud0a4\ub9c8 \ubd99\uc778 \ub4a4 \uacbd\uace0 \uc704\uce58\ub294 \uc6d0\ubb38 \uae30\uc900", rep.verified && rep.formatted.contains("BIZSB.TB_ACCT")
                && rep.log.contains("Line 2, Column 17") && !rep.log.contains("bizsb.tb_acct"));

        // iBatis 쿼리 트리도 정렬 결과 행 번호를 가진다 (prepend 로 붙는 AND 는 건너뛰고 짝짓기)
        rep = SqlFormatterMain.process("<select id=\"q\">\nselect a.x from ta a where a.k = 1\n"
                + "<isNotEmpty prepend=\"AND\" property=\"p\"> a.p = #p# </isNotEmpty>\nand a.r = 1\n</select>", null, null, false);
        String[] ol = rep.formatted.split("\n", -1);
        SqlAnalyzer.Node tagNode = rep.analysis.skeleton.kids.get(0);
        SqlAnalyzer.Node whereNode = null;
        for (SqlAnalyzer.Node k : tagNode.kids.get(0).kids) {
            if (k.text.startsWith("WHERE")) {
                whereNode = k;
            }
        }
        boolean linesOk = tagNode.line > 0 && whereNode != null && whereNode.kids.size() == 3;
        if (linesOk) {
            linesOk = ol[whereNode.kids.get(1).line - 1].contains("A.P = #p#") && ol[whereNode.kids.get(2).line - 1].contains("A.R = 1");
        }
        check("iBatis \ucffc\ub9ac \ud2b8\ub9ac \ud589 \ubc88\ud638", linesOk);

        // GUI \uc624\ub958 \uc704\uce58 \uce60\ud558\uae30: \ud55c \uae00\uc790\uac00 \uc544\ub2c8\ub77c \ud1a0\ud070 \uc804\uccb4 (\uc5ec\ub7ec \uc904\ub85c \uc774\uc5b4\uc9c0\ub294 \ud1a0\ud070\uc740 \uc904 \ub05d\uae4c\uc9c0)
        String hs = "where a.st = 'NOT USE' and a.amt >= 100 and (a.emp_id = 1";
        int q = hs.indexOf('\'');
        check("\uc624\ub958 \uce60\ud558\uae30: \ub2eb\ud78c \ubb38\uc790\uc5f4 \uc804\uccb4", SqlFormatterGui.highlightEnd(hs, q) == q + "'NOT USE'".length());
        int ge = hs.indexOf(">=");
        check("\uc624\ub958 \uce60\ud558\uae30: >= \ub450 \uae00\uc790", SqlFormatterGui.highlightEnd(hs, ge) == ge + 2);
        int lp = hs.indexOf('(');
        check("\uc624\ub958 \uce60\ud558\uae30: \uad04\ud638\ub294 \ud55c \uae00\uc790", SqlFormatterGui.highlightEnd(hs, lp) == lp + 1);
        int id = hs.indexOf("emp_id");
        check("\uc624\ub958 \uce60\ud558\uae30: \uc2dd\ubcc4\uc790 \uadf8\ub300\ub85c", SqlFormatterGui.highlightEnd(hs, id) == id + "emp_id".length());
        String us = "where a.nm = 'ABC and a.x = 1\n  and a.y = 2";
        int uq = us.indexOf('\'');
        check("\uc624\ub958 \uce60\ud558\uae30: \uc548 \ub2eb\ud78c \ubb38\uc790\uc5f4\uc740 \uc904 \ub05d\uae4c\uc9c0", SqlFormatterGui.highlightEnd(us, uq) == us.indexOf('\n'));

        // \ub85c\uadf8 \ud0ed: \uc624\ub958 \uc904(- Line n, Column m:)\uc740 \ube68\uac15, \uacbd\uace0 \uc904\uc740 \uc8fc\ud669 \uadf8\ub300\ub85c
        rep = SqlFormatterMain.process("select a.x\n  from tb_a a\n where a.st = 'NOT USE\n", null, null);
        String errLine = null;
        for (String l : rep.log.split("\n")) {
            if (l.startsWith("- Line ") && errLine == null) {
                errLine = l;
            }
        }
        boolean allRed = errLine != null;
        if (allRed) {
            for (int c : SqlFormatterGui.InfoText.colors(errLine)) {
                allRed &= c == 5;
            }
        }
        check("\ub85c\uadf8 \uc624\ub958 \uc904 \ube68\uac15", rep.hasErrors && allRed);
        int[] wc = SqlFormatterGui.InfoText.colors("- [\uacbd\uace0] Line 2, Column 5: \uc870\uc778 \uc870\uac74\uc774 \uc5c6\uc2b5\ub2c8\ub2e4.");
        check("\ub85c\uadf8 \uacbd\uace0 \uc904 \uc8fc\ud669 \uadf8\ub300\ub85c", wc[0] != 5 && wc[2] == 4 && wc[wc.length - 1] == 4);

        // C22 [\uacb0\uacfc \ubcf5\uc0ac] \ud310\uc815: \uacb0\uacfc\uac00 \ube44\uc5c8\uac70\ub098 \uc785\ub825\uc774 \ubcc0\ud658 \ub4a4 \ubc14\ub00c\uc5c8\uc73c\uba74 \ubcf5\uc0ac\ud558\uc9c0 \uc54a\uc74c
        String runY = "select a.x from tb_a a where a.use_yn = 'Y'";
        String runN = "select a.x from tb_a a where a.use_yn = 'N'";
        String outY = "SELECT A.X\n  FROM TB_A A\n WHERE A.USE_YN = 'Y'";
        check("\ubcf5\uc0ac \ud310\uc815: \ube48 \uacb0\uacfc", SqlFormatterGui.copyState("  \n", runY, runY) == SqlFormatterGui.COPY_EMPTY);
        check("\ubcf5\uc0ac \ud310\uc815: \uc785\ub825 \ubc14\ub01c", SqlFormatterGui.copyState(outY, runY, runN) == SqlFormatterGui.COPY_STALE);
        check("\ubcf5\uc0ac \ud310\uc815: \uc785\ub825 \uac19\uc74c", SqlFormatterGui.copyState(outY, runY, runY) == SqlFormatterGui.COPY_OK);
        check("\ubcf5\uc0ac \ud310\uc815: \ub418\ub3cc\ub824 \uac19\uc544\uc9d0", SqlFormatterGui.copyState(outY, runY, new String(runY.toCharArray())) == SqlFormatterGui.COPY_OK);
        check("\ubcf5\uc0ac \ud310\uc815: \ubcc0\ud658 \uc804", SqlFormatterGui.copyState("", null, runY) == SqlFormatterGui.COPY_EMPTY
                && SqlFormatterGui.copyState(outY, null, runY) == SqlFormatterGui.COPY_OK);
        // UX: 오류가 있어 결과 칸이 원문이면 복사하지 않고, 칸 제목도 '원문' 으로
        check("\uBCF5\uC0AC \uD310\uC815: \uC624\uB958 \uC788\uC74C", SqlFormatterGui.copyState(runY, runY, runY, true) == SqlFormatterGui.COPY_ERROR);
        check("\uBCF5\uC0AC \uD310\uC815: \uC624\uB958\uC5EC\uB3C4 \uC785\uB825 \uBC14\uB00C\uBA74 \uBE48 \uACB0\uACFC \uC6B0\uC120", SqlFormatterGui.copyState("", runY, runY, true) == SqlFormatterGui.COPY_EMPTY);
        check("\uBCF5\uC0AC \uD310\uC815: \uAC80\uC99D \uC2E4\uD328(\uC6D0\uBCF8 \uC720\uC9C0)\uB294 \uBCF5\uC0AC", SqlFormatterGui.copyState(outY, runY, runY, false) == SqlFormatterGui.COPY_OK);
        check("\uACB0\uACFC \uCE78 \uC81C\uBAA9: \uC815\uC0C1", SqlFormatterGui.resultTitle(false, true).equals(SqlFormatterGui.RES_TITLE));
        check("\uACB0\uACFC \uCE78 \uC81C\uBAA9: \uC624\uB958", SqlFormatterGui.resultTitle(true, false).equals(SqlFormatterGui.RES_TITLE_ERROR)
                && SqlFormatterGui.resultTitle(true, true).equals(SqlFormatterGui.RES_TITLE_ERROR));
        check("\uACB0\uACFC \uCE78 \uC81C\uBAA9: \uAC80\uC99D \uC2E4\uD328", SqlFormatterGui.resultTitle(false, false).equals(SqlFormatterGui.RES_TITLE_ORIGINAL));

        // C10 \uC785\uB825 \uCE78 \uB418\uB3CC\uB9AC\uAE30: \uC0C9\uCE60\uC740 \uAE30\uB85D\uD558\uC9C0 \uC54A\uACE0 \uAE00\uC790\uB9CC, [\uBD99\uC5EC\uB123\uAE30] \uC804\uCCB4 \uAD50\uCCB4\uB294 \uD55C \uBB36\uC74C
        try {
            final javax.swing.JTextPane up = new javax.swing.JTextPane();
            final SqlFormatterGui.InputUndo ud = new SqlFormatterGui.InputUndo();
            String base = "select a.emp_id from emp a where a.use_yn = 'Y'";
            up.setText(base);
            SqlFormatterGui.SqlSyntax.recolor(up);
            ud.attach(up.getDocument());
            SqlFormatterGui.SqlSyntax.recolor(up);
            check("\uB418\uB3CC\uB9AC\uAE30: \uC0C9\uCE60\uB9CC \uD558\uBA74 \uAE30\uB85D \uC5C6\uC74C", !ud.canUndo());
            up.getDocument().insertString(base.length(), " and a.del_yn = 'N'", null);
            SqlFormatterGui.SqlSyntax.recolor(up);
            ud.undo();
            SqlFormatterGui.SqlSyntax.recolor(up);
            check("\uB418\uB3CC\uB9AC\uAE30: \uC0C9\uCE60 \uB4A4 \uD55C \uBC88\uC5D0 \uB123\uC740 \uAE00 \uBE60\uC9D0", base.equals(up.getText()) && !ud.canUndo());
            boolean redoOk = ud.canRedo();
            if (redoOk) {
                ud.redo();
                SqlFormatterGui.SqlSyntax.recolor(up);
            }
            check("\uB418\uB3CC\uB9AC\uAE30: \uB2E4\uC2DC \uC0C9\uCE60\uD574\uB3C4 \uB2E4\uC2DC \uD558\uAE30\uB85C \uAE00 \uB3CC\uC544\uC634",
                    redoOk && (base + " and a.del_yn = 'N'").equals(up.getText()));
            final String before = up.getText();
            ud.group(new Runnable() {
                public void run() {
                    up.setText("select b.dept_cd from dept b");
                }
            });
            SqlFormatterGui.SqlSyntax.recolor(up);
            ud.undo();
            check("\uB418\uB3CC\uB9AC\uAE30: \uD1B5\uC9F8 \uAD50\uCCB4\uB294 \uD55C \uBC88\uC5D0 \uC774\uC804 \uCFFC\uB9AC", before.equals(up.getText()));
            // \uB418\uB3CC\uB9AC\uAE30\u00B7\uB2E4\uC2DC \uD558\uAE30\uB97C \uC624\uAC00\uB3C4 \uAE00\uC790 \uAD6C\uC870(\uC0C9 \uAD6C\uAC04)\uAC00 \uBB38\uC11C\uC640 \uB9DE\uC544\uC57C \uD654\uBA74 \uC608\uC678\uAC00 \uC548 \uB0A8
            SqlFormatterGui.SqlSyntax.recolor(up);
            ud.redo();
            SqlFormatterGui.SqlSyntax.recolor(up);
            ud.undo();
            SqlFormatterGui.SqlSyntax.recolor(up);
            check("\uB418\uB3CC\uB9AC\uAE30: \uC624\uAC00\uB3C4 \uAE00\uC790 \uAD6C\uC870 \uC628\uC804", before.equals(up.getText()) && leavesOk(up.getDocument()));
        } catch (Exception ue) {
            check("\uB418\uB3CC\uB9AC\uAE30 \uC608\uC678: " + ue, false);
        }

        // [점검 1] 식별자에 붙은 $param$ 은 대소문자 원문 유지, 뒤에 붙은 글자와 사이에 공백이 끼지 않음
        rep = SqlFormatterMain.process("<select id=\"d1\">select a.amt_$mm$ amt from tb_$yyyy$_hist a, $t2$_hist b where a.k = b.k and v = $v$</select>",
                null, null, false);
        check("$param$ 원문 유지", rep.verified && rep.formatted.contains("A.AMT_$mm$ AMT") && rep.formatted.contains("TB_$yyyy$_HIST A")
                && rep.formatted.contains("$t2$_HIST B") && rep.formatted.contains("V   = $v$"));
        check("V$SESSION 은 그대로 대문자", SqlFormatterMain.process("select sid from v$session", null, null, false).formatted.contains("FROM V$SESSION"));

        // [점검 2] MyBatis 형 #{x}·${x} 는 바인드 변수로 원문 유지, 닫는 } 가 없으면 오류
        rep = SqlFormatterMain.process("select a from tb_${yy}_hist where x = #{userId} and y = #{b, jdbcType=VARCHAR} and z = ${col}", null, null, false);
        check("#{x} 원문 유지", rep.verified && rep.formatted.contains("FROM TB_${yy}_HIST") && rep.formatted.contains("WHERE X = #{userId}")
                && rep.formatted.contains("#{b, jdbcType=VARCHAR}") && rep.formatted.contains("Z = ${col}"));
        rep = SqlFormatterMain.process("select a from t where x = #{userId", null, null, false);
        check("#{ 닫힘 없음 오류", rep.formatted == null || rep.log.contains("#{...") );

        // [점검 3] SELECT X.* 로 전달되는 추적은 (...) 대신 실행 가능한 문장 전체
        java.util.List<String> tc = new ArrayList<String>();
        tc.add("nm");
        rep = SqlFormatterMain.process("select x.* from (select id, nm from cust) x for update", null, tc, false);
        String exq2 = rep.traceExtracts.isEmpty() ? "" : rep.traceExtracts.get(0);
        check("X.* 추적 축약: X.NM 만 꺼냄", exq2.contains("SELECT X.NM\n  FROM (SELECT NM\n          FROM CUST) X\n")
                && !exq2.contains("(...)") && exq2.contains("-- FOR UPDATE") && !exq2.contains("FOR UPDATE\n"));
        rep = SqlFormatterMain.process("select x.*, y.amt from (select id, nm from cust) x, ord y where x.id = y.id", null, tc, false);
        exq2 = rep.traceExtracts.isEmpty() ? "" : rep.traceExtracts.get(0);
        check("X.* 와 다른 항목: 문장 전체 그대로", exq2.contains("SELECT X.*\n     , Y.AMT\n  FROM (SELECT ID\n             , NM\n          FROM CUST) X\n")
                && !exq2.contains("(...)") && exq2.contains("-- SELECT * "));

        // [점검 4] iBatis CDATA + 명세: 문장 전체 정렬 유지, 설명은 CDATA 밖 줄 끝
        TableSpec cspec = TableSpec.fromString("CUST,,고객\nCUST,ID,아이디\nCUST,NM,이름\nCUST,REG_DT,등록일\n");
        rep = SqlFormatterMain.process("<select id=\"q6\">\n  select a.id\n  <isNotNull property=\"w\" prepend=\",\">a.nm</isNotNull>\n  from cust a\n  where 1=1\n"
                + "  <isNotNull property=\"dt\" prepend=\"and\"><![CDATA[ a.reg_dt <= #dt# ]]></isNotNull>\n</select>", cspec, null, false);
        check("CDATA+명세 문맥 정렬", rep.verified && rep.formatted.contains("    SELECT A.ID  -- 아이디\n         <isNotNull property=\"w\" prepend=\",\">\n             A.NM  -- 이름\n")
                && rep.formatted.contains("           <![CDATA[ A.REG_DT <= #dt# ]]>  -- 등록일\n"));
        rep = SqlFormatterMain.process("<select id=\"o1\">\n  select a.id from cust a where a.st = 'Y' and <![CDATA[ a.reg_dt <= #dt# ]]> and a.nm = #nm#\n</select>", cspec, null, false);
        check("한 줄 CDATA+명세 문맥 정렬", rep.verified && rep.formatted.contains("       AND <![CDATA[ A.REG_DT <= #dt# ]]>  -- 등록일\n       AND A.NM     = #nm#   -- 이름\n"));

        // [우선순위 1] 문장 끝 include 는 따로 줄, 줄 중간 include 는 그대로
        rep = SqlFormatterMain.process("<select id=\"p\">\nselect acct_no from tb_acct where st = 'Y'\norder by acct_no\n<include refid=\"pagingTail\"/>\n</select>", null, null, false);
        check("문장 끝 include 따로 줄", rep.verified && rep.formatted.contains("     ORDER BY ACCT_NO\n     <include refid=\"pagingTail\"/>\n"));

        // [우선순위 2] 스칼라 서브쿼리 안 조건은 행을 거르지 않는다고 설명
        java.util.List<String> tm = new ArrayList<String>();
        tm.add("max_amt");
        rep = SqlFormatterMain.process("select a.id, (select max(b.amt) from ord b where b.id = a.id) max_amt from cust a", null, tm, false);
        String tr = rep.traces.isEmpty() ? "" : rep.traces.get(0);
        check("스칼라 서브쿼리 조건 설명", tr.contains("- [메인 쿼리 / 서브쿼리 1] WHERE B.ID = A.ID → 스칼라 서브쿼리 안 조건이라 바깥 쿼리의 행 수는 바뀌지 않습니다.")
                && !tr.contains("짝이 맞는 행만"));

        // [우선순위 3] iBatis 에서 명세 설명의 & < > 는 엔티티로, 일반 SQL 은 그대로
        TableSpec aspec = TableSpec.fromString("CUST,,고객<VIP>\nCUST,NM,R&D 이름\n");
        rep = SqlFormatterMain.process("<select id=\"o\">select a.nm from cust a where a.st = 'Y'</select>", aspec, null, false);
        check("iBatis 명세 & < 엔티티", rep.verified && rep.formatted.contains("A.NM  -- R&amp;D 이름") && rep.formatted.contains("-- 고객&lt;VIP&gt;"));
        rep = SqlFormatterMain.process("select a.nm from cust a", aspec, null, false);
        check("일반 SQL 명세 & 그대로", rep.verified && rep.formatted.contains("A.NM  -- R&D 이름") && rep.formatted.contains("-- 고객<VIP>"));

        // [우선순위 4, C12] iBatis 태그가 있어도 WITH 블록 사이·UNION 앞뒤 빈 줄 유지, 닫는 태그는 빈 줄 위
        rep = SqlFormatterMain.process("<select id=\"u\">\nwith t as (select id from cust where 1=1 <isNotEmpty property=\"x\" prepend=\"and\">x = #x#</isNotEmpty>), u as (select id from ord)\n"
                + "select t.id from t, u where t.id = u.id <isNotEmpty property=\"y\" prepend=\"and\">t.y = #y#</isNotEmpty>\nunion all\nselect id from z\n</select>", null, null, false);
        check("C12 WITH·UNION 빈 줄", rep.verified && rep.formatted.contains("    ),\n\n    U AS (") && rep.formatted.contains("    )\n\n    SELECT T.ID")
                && rep.formatted.contains("       </isNotEmpty>\n\n    UNION ALL\n\n    SELECT ID\n"));

        // C57: 해석하지 못해 원문 그대로 둔 구간이 있으면 로그 경고 + 상태 줄이 그 건수를 알린다 (초록 '검증 통과'만 내지 않음)
        rep = SqlFormatterMain.process("<select id=\"w\">\nselect t.id from (select a.id from tb_a a where 1=1\n"
                + "<isNotEmpty prepend=\"and\" property=\"x\"> a.x = #x# </isNotEmpty>\n) t\n"
                + "<isNotEmpty property=\"s1\"> order by t.id </isNotEmpty>\n<isNotEmpty property=\"s2\"> order by t.id desc </isNotEmpty>\n</select>",
                null, null, false);
        int raw = IbatisFormatter.rawKeptCount(rep.issues);
        check("C57 원문 구간 경고·상태 줄", rep.verified && raw > 0 && rep.text.contains("[경고] Line 2")
                && SqlFormatterGui.doneStatus(true, raw).contains("원문 그대로 둔 구간 " + raw + "곳")
                && SqlFormatterGui.doneStatus(true, 0).contains("동일성 검증 통과"));

        System.out.println("MainTest:\uC131\uACF5 " + pass + " / \uC2E4\uD328 " + fail);
        if (fail > 0) {
            System.exit(1);
        }
    }

    /** 문서의 글자 조각(leaf)이 빈틈·겹침 없이 0 부터 끝까지 이어지는지 */
    static boolean leavesOk(javax.swing.text.Document d) {
        int pos = 0;
        for (int i = 0; i <= d.getLength(); ) {
            javax.swing.text.Element e = ((javax.swing.text.StyledDocument) d).getCharacterElement(i);
            if (e.getStartOffset() != pos || e.getEndOffset() <= pos) {
                return false;
            }
            pos = e.getEndOffset();
            i = pos;
        }
        return pos == d.getLength() + 1;
    }

    static void check(String name, boolean ok) {
        if (ok) {
            pass++;
        } else {
            fail++;
            System.out.println("[\uC2E4\uD328] " + name);
        }
    }
}
