import java.util.ArrayList;
import java.util.Arrays;

/**
 * 전체 파이프라인 테스트 (요구사항 문서의 출력 형식 그대로인지 확인)
 * 컴파일: javac -encoding UTF-8 -d classes *.java
 * 실행  : java -cp classes EngineTest
 */
public class EngineTest {

    static int pass = 0, fail = 0;

    public static void main(String[] args) {
        // 예시 1 전체 출력
        String out = SqlMateEngine.process(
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
        out = SqlMateEngine.process("select x.emp_nm, x.sal_grade from (select a.emp_nm, case when nvl(b.sal,0) >= 5000 then 'H' "
                + "else 'L' end as sal_grade from emp a left join salary b on a.emp_id=b.emp_id and b.year='2026' "
                + "where a.use_yn='Y') x", null, Arrays.asList("sal_grade")).text;
        check("\uC608\uC2DC 2 \uCD94\uC801 \uACBD\uB85C", out.contains("\uB300\uC0C1 \uCEEC\uB7FC: SAL_GRADE\n\uCD94\uC801 \uACBD\uB85C (\uCD5C\uC885 \uACB0\uACFC \u2192 \uC6D0\uCC9C):\n1\uB2E8\uACC4: [\uBA54\uC778 \uCFFC\uB9AC] X.SAL_GRADE\n"
                + "2\uB2E8\uACC4: [\uC778\uB77C\uC778 \uBDF0 X] CASE WHEN NVL(B.SAL, 0) >= 5000 THEN 'H' ELSE 'L' END\n\uC6D0\uCC9C: SALARY.SAL\n"));
        System.out.println(out);

        // 오류: 위치와 원인만 출력하고 포매팅하지 않음
        SqlMateEngine.Report rep = SqlMateEngine.process("select a, b from emp where (a = 1", null, null);
        check("\uC624\uB958 \uCD9C\uB825", rep.hasErrors && rep.text.contains("- Line 1, Column 28: \uAD04\uD638 \uBD88\uC77C\uCE58"));
        System.out.println(rep.text);

        // iBatis
        rep = SqlMateEngine.process("<select id=\"x\">select a.x from t a where 1=1"
                + "<isNotEmpty prepend=\"AND\" property=\"y\">a.y = #y#</isNotEmpty></select>", null, Arrays.asList("x"));
        check("iBatis \uD310\uBCC4/\uCD94\uC801", rep.ibatis && rep.verified && rep.text.contains("\uC6D0\uCC9C: T.X"));
        System.out.println(rep.text);

        // 고를 수 있는 추적 컬럼: 맨 바깥 SELECT 의 결과 이름 (별칭 우선, 별칭 없는 식은 뺌, iBatis 는 추적하지 않아도)
        SqlMateEngine.Report oc1 = SqlMateEngine.process("select a.item_no, nvl(a.amt, 0) amt, a.amt + 1, b.cust_nm nm from tb_item a, tb_cust b", null, null);
        SqlMateEngine.Report oc2 = SqlMateEngine.process("<select id=\"z\">select x.order_no, sum(x.qty) qty from tb_order x"
                + "<isNotEmpty prepend=\"WHERE\" property=\"d\">x.order_dt = #d#</isNotEmpty> group by x.order_no</select>", null, null);
        SqlMateEngine.Report oc3 = SqlMateEngine.process("select a, b from emp where (a = 1", null, null);
        check("\uACE0\uB97C \uC218 \uC788\uB294 \uCD94\uC801 \uCEEC\uB7FC", oc1.outputColumns.equals(Arrays.asList("ITEM_NO", "AMT", "NM"))
                && oc2.outputColumns.equals(Arrays.asList("ORDER_NO", "QTY")) && oc3.outputColumns.isEmpty());
        // 테이블 별칭 클릭 이동: 블록마다 따로, 상관 서브쿼리는 바깥, UNION 뒤는 새 범위, 인라인 뷰·스키마.테이블
        String al = "SELECT A.ORDER_NO, (SELECT MAX(A.QTY) FROM TB_ORDER_ITEM A WHERE A.ORDER_NO = X.ORDER_NO) MQ, V.CNT\n"
                + "FROM TB_ORDER X JOIN (SELECT A.CUST_NO, COUNT(*) CNT FROM TB_ORDER A GROUP BY A.CUST_NO) V ON V.CUST_NO = X.CUST_NO\n"
                + ", MYAPP.TB_CUST A\nUNION ALL\nSELECT A.ORDER_NO FROM TB_ORDER_HIST A";
        StringBuilder alr = new StringBuilder();
        for (SqlMateEngine.AliasLinks.Link l : SqlMateEngine.AliasLinks.find(al)) {
            alr.append(al.substring(l.refStart, l.refEnd)).append('>').append(l.table).append(' ');
        }
        check("\uBCC4\uCE6D \uC774\uB3D9 \uC5F0\uACB0", alr.toString().equals("A>MYAPP.TB_CUST A>TB_ORDER_ITEM A>TB_ORDER_ITEM X>TB_ORDER "
                + "V>(\uc778\ub77c\uc778 \ubdf0) A>TB_ORDER A>TB_ORDER V>(\uc778\ub77c\uc778 \ubdf0) X>TB_ORDER A>TB_ORDER_HIST "));
        // 인라인 뷰·WITH: 본문 범위와 읽는 테이블, WITH 이름은 WITH 정의로 (START WITH 는 WITH 목록이 아니다)
        String wq = "WITH VIP (CID) AS (SELECT CUST_ID FROM TB_CUST), AD AS (SELECT * FROM TB_ADDR A JOIN VIP ON VIP.CID = A.CUST_ID)\n"
                + "SELECT VIP.CID, X.CNT FROM TB_ORDER O JOIN VIP ON VIP.CID = O.CUST_ID JOIN AD Z ON Z.CUST_ID = O.CUST_ID\n"
                + "JOIN (SELECT I.ORDER_NO, COUNT(*) CNT FROM TB_ORDER_ITEM I JOIN TB_ITEM T ON T.ID = I.ITEM_ID GROUP BY I.ORDER_NO) X ON X.ORDER_NO = O.ORDER_NO\n"
                + "START WITH O.ID = 1 CONNECT BY PRIOR O.ID = O.PID";
        StringBuilder wr = new StringBuilder();
        for (SqlMateEngine.AliasLinks.Link l : SqlMateEngine.AliasLinks.find(wq)) {
            wr.append(wq.substring(l.refStart, l.refEnd)).append('>').append(l.kind).append('@').append(l.defStart);
            if (l.bodyStart >= 0) {
                wr.append(wq.charAt(l.bodyStart)).append(wq.charAt(l.bodyEnd - 1)).append(l.sources);
            }
            wr.append(' ');
        }
        int vipAt = wq.indexOf("VIP");
        int zAt = wq.indexOf(" Z ") + 1;
        int xAt = wq.indexOf(") X ") + 2;
        check("\uc778\ub77c\uc778 \ubdf0\u00b7WITH \ubcf8\ubb38", wr.toString().startsWith("VIP>2@" + vipAt + "()[TB_CUST] ")
                && wr.toString().contains("Z>2@" + zAt + "()[TB_ADDR, VIP] ") && wr.toString().contains("X>1@" + xAt + "()[TB_ORDER_ITEM, TB_ITEM] ")
                && !wr.toString().contains("O>2") && wr.toString().contains("O>0@"));
        // iBatis: isEmpty/isNotEmpty 가 나란히 있으면 축약 쿼리에는 값이 있는 쪽만 들어간다 (둘 다 넣으면 "#minStk# 0")
        rep = SqlMateEngine.process("<select id=\"y\">select v.amt, v.nm from tb_v v where v.amt &gt; "
                + "<isNotEmpty property=\"m\">#m#</isNotEmpty><isEmpty property=\"m\">0</isEmpty></select>",
                null, java.util.Arrays.asList("amt"));
        String ex = rep.traceExtracts.isEmpty() ? "" : rep.traceExtracts.get(0);
        check("iBatis \uBC30\uD0C0 \uD0DC\uADF8 \uD55C\uCABD\uB9CC", ex.contains("WHERE V.AMT &gt; #m#\n") && !ex.contains("#m# 0")
                && !ex.contains("V.NM"));
        // iBatis: 정렬 선택 isEqual 여러 개도 하나만 (ORDER BY 가 겹쳐 깨지지 않게)
        rep = SqlMateEngine.process("<select id=\"z\">select a.amt from tb_a a <isEqual property=\"s\" compareValue=\"1\">"
                + "order by a.amt</isEqual><isEqual property=\"s\" compareValue=\"2\">order by a.dt</isEqual></select>",
                null, java.util.Arrays.asList("amt"));
        check("iBatis isEqual \uC815\uB82C \uC120\uD0DD", !rep.traceExtracts.isEmpty());

        // 명세의 스키마를 테이블명 앞에 붙여 정렬 (WITH 이름·이미 붙은 스키마·함수 안 FROM 은 그대로)
        TableSpec sspec = TableSpec.fromString("MYAPP.TB_ITEM\t\t\uc0c1\ud488\nMYAPP.TB_CUST\t\t\n");
        rep = SqlMateEngine.process("with tb_cust as (select * from tb_item) select extract(year from d) y from tb_cust c join myapp.tb_item a on 1 = 1",
                sspec, null, true);
        check("\uc2a4\ud0a4\ub9c8 \ubd99\uc774\uae30", rep.verified && rep.formatted.contains("FROM MYAPP.TB_ITEM  -- ")
                && rep.formatted.contains("FROM TB_CUST C") && rep.formatted.contains("JOIN MYAPP.TB_ITEM A") && !rep.formatted.contains("MYAPP.MYAPP")
                && rep.log.contains("TB_ITEM \u2192 MYAPP.TB_ITEM"));
        rep = SqlMateEngine.process("<select id=\"q\">select a.x from tb_item a <isNotEmpty prepend=\"where\" property=\"p\">a.k in (select k from tb_cust)</isNotEmpty></select>",
                sspec, null, true);
        check("iBatis \uc2a4\ud0a4\ub9c8 \ubd99\uc774\uae30", rep.verified && rep.formatted.contains("FROM MYAPP.TB_ITEM A") && rep.formatted.contains("FROM MYAPP.TB_CUST)"));
        rep = SqlMateEngine.process("select a.x from tb_item a", sspec, null, false);
        check("\uc2a4\ud0a4\ub9c8 \ub044\uba74 \uadf8\ub300\ub85c", rep.formatted.contains("FROM TB_ITEM A"));

        // 스키마를 붙여도 경고 위치는 사용자가 넣은 원문 기준
        rep = SqlMateEngine.process("select a.x\nfrom tb_item a, tb_etc e", sspec, null, true);
        check("\uc2a4\ud0a4\ub9c8 \ubd99\uc778 \ub4a4 \uacbd\uace0 \uc704\uce58\ub294 \uc6d0\ubb38 \uae30\uc900", rep.verified && rep.formatted.contains("MYAPP.TB_ITEM")
                && rep.log.contains("Line 2, Column 17") && !rep.log.contains("myapp.tb_item"));

        // iBatis 쿼리 트리도 정렬 결과 행 번호를 가진다 (prepend 로 붙는 AND 는 건너뛰고 짝짓기)
        rep = SqlMateEngine.process("<select id=\"q\">\nselect a.x from ta a where a.k = 1\n"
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
        check("\uc624\ub958 \uce60\ud558\uae30: \ub2eb\ud78c \ubb38\uc790\uc5f4 \uc804\uccb4", SqlMateGui.highlightEnd(hs, q) == q + "'NOT USE'".length());
        int ge = hs.indexOf(">=");
        check("\uc624\ub958 \uce60\ud558\uae30: >= \ub450 \uae00\uc790", SqlMateGui.highlightEnd(hs, ge) == ge + 2);
        int lp = hs.indexOf('(');
        check("\uc624\ub958 \uce60\ud558\uae30: \uad04\ud638\ub294 \ud55c \uae00\uc790", SqlMateGui.highlightEnd(hs, lp) == lp + 1);
        String bs = "select a from t where x = #userId and y = 1";
        check("오류 칠하기: 닫히지 않은 바인드 변수는 이름까지", SqlMateGui.highlightEnd(bs, bs.indexOf('#')) == bs.indexOf('#') + "#userId".length());
        String cs = "<![CDATA[ a < 1";
        check("오류 칠하기: CDATA 시작 표시 통째로", SqlMateGui.highlightEnd(cs, 0) == 9);
        int id = hs.indexOf("emp_id");
        check("\uc624\ub958 \uce60\ud558\uae30: \uc2dd\ubcc4\uc790 \uadf8\ub300\ub85c", SqlMateGui.highlightEnd(hs, id) == id + "emp_id".length());
        // 점으로 이은 이름은 통째로, iBatis 태그는 태그 이름까지
        String dn = "where a.dept_id = b.dept_id\n       a.use_yn = 'Y'";
        int an = dn.indexOf("a.use_yn");
        check("오류 칠하기: 점으로 이은 이름 전체", SqlMateGui.highlightEnd(dn, an) == an + "a.use_yn".length());
        String tg = "  <isNotEmpty prepend=\"AND\" property=\"x\">\n</select>";
        int tagOpen = tg.indexOf('<');
        int tagClose = tg.indexOf("</");
        check("오류 칠하기: 여는 태그 이름까지", SqlMateGui.highlightEnd(tg, tagOpen) == tagOpen + "<isNotEmpty".length());
        check("오류 칠하기: 닫는 태그 이름까지", SqlMateGui.highlightEnd(tg, tagClose) == tagClose + "</select".length());
        check("오류 칠하기: 비교 연산자 < 는 한 글자", SqlMateGui.highlightEnd("a.x < 1", 4) == 5);
        // 문구 안의 관련 위치
        java.util.List<int[]> refs = SqlMateGui.refPositions("태그 짝 불일치: <a> 가 닫히지 않은 채 </b> (Line 10, Column 1) 가 나왔습니다.");
        check("관련 위치 읽기", refs.size() == 1 && refs.get(0)[0] == 10 && refs.get(0)[1] == 1);
        // 로그 클릭 위치: 오류 줄, 원문 발췌 줄, 캐럿 줄, 괄호 안 관련 위치, 관계없는 줄
        String lg = "오류 감지 결과:\n- Line 5, Column 3: 태그 짝 불일치: <a> 가 닫히지 않은 채 </b> (Line 10, Column 1) 가 나왔습니다.\n"
                + "5 |   <a>\n  |   ^\n→ 오류가 있어 포매팅하지 않았습니다.";
        int[] t1 = SqlMateGui.logTarget(lg, lg.indexOf("- Line 5") + 2);
        check("로그 클릭: 오류 줄", t1 != null && t1[0] == 5 && t1[1] == 3);
        int[] t2 = SqlMateGui.logTarget(lg, lg.indexOf("(Line 10") + 3);
        check("로그 클릭: 괄호 안 관련 위치", t2 != null && t2[0] == 10 && t2[1] == 1);
        int[] t3 = SqlMateGui.logTarget(lg, lg.indexOf("5 |   <a>") + 6);
        int[] t4 = SqlMateGui.logTarget(lg, lg.indexOf("  |   ^") + 6);
        check("로그 클릭: 발췌·캐럿 줄은 위 오류 줄로", t3 != null && t3[0] == 5 && t4 != null && t4[0] == 5);
        check("로그 클릭: 관계없는 줄", SqlMateGui.logTarget(lg, lg.indexOf("→") + 1) == null
                && SqlMateGui.logTarget(lg, 1) == null);
        String us = "where a.nm = 'ABC and a.x = 1\n  and a.y = 2";
        int uq = us.indexOf('\'');
        check("\uc624\ub958 \uce60\ud558\uae30: \uc548 \ub2eb\ud78c \ubb38\uc790\uc5f4\uc740 \uc904 \ub05d\uae4c\uc9c0", SqlMateGui.highlightEnd(us, uq) == us.indexOf('\n'));

        // \ub85c\uadf8 \ud0ed: \uc624\ub958 \uc904(- Line n, Column m:)\uc740 \ube68\uac15, \uacbd\uace0 \uc904\uc740 \uc8fc\ud669 \uadf8\ub300\ub85c
        rep = SqlMateEngine.process("select a.x\n  from tb_a a\n where a.st = 'NOT USE\n", null, null);
        String errLine = null;
        for (String l : rep.log.split("\n")) {
            if (l.startsWith("- Line ") && errLine == null) {
                errLine = l;
            }
        }
        boolean allRed = errLine != null;
        if (allRed) {
            for (int c : SqlMateGui.InfoText.colors(errLine)) {
                allRed &= c == 5;
            }
        }
        check("\ub85c\uadf8 \uc624\ub958 \uc904 \ube68\uac15", rep.hasErrors && allRed);
        int[] wc = SqlMateGui.InfoText.colors("- [\uacbd\uace0] Line 2, Column 5: \uc870\uc778 \uc870\uac74\uc774 \uc5c6\uc2b5\ub2c8\ub2e4.");
        check("\ub85c\uadf8 \uacbd\uace0 \uc904 \uc8fc\ud669 \uadf8\ub300\ub85c", wc[0] != 5 && wc[2] == 4 && wc[wc.length - 1] == 4);

        // C22 [\uacb0\uacfc \ubcf5\uc0ac] \ud310\uc815: \uacb0\uacfc\uac00 \ube44\uc5c8\uac70\ub098 \uc785\ub825\uc774 \ubcc0\ud658 \ub4a4 \ubc14\ub00c\uc5c8\uc73c\uba74 \ubcf5\uc0ac\ud558\uc9c0 \uc54a\uc74c
        String runY = "select a.x from tb_a a where a.use_yn = 'Y'";
        String runN = "select a.x from tb_a a where a.use_yn = 'N'";
        String outY = "SELECT A.X\n  FROM TB_A A\n WHERE A.USE_YN = 'Y'";
        check("\ubcf5\uc0ac \ud310\uc815: \ube48 \uacb0\uacfc", SqlMateGui.copyState("  \n", runY, runY) == SqlMateGui.COPY_EMPTY);
        check("\ubcf5\uc0ac \ud310\uc815: \uc785\ub825 \ubc14\ub01c", SqlMateGui.copyState(outY, runY, runN) == SqlMateGui.COPY_STALE);
        check("\ubcf5\uc0ac \ud310\uc815: \uc785\ub825 \uac19\uc74c", SqlMateGui.copyState(outY, runY, runY) == SqlMateGui.COPY_OK);
        check("\ubcf5\uc0ac \ud310\uc815: \ub418\ub3cc\ub824 \uac19\uc544\uc9d0", SqlMateGui.copyState(outY, runY, new String(runY.toCharArray())) == SqlMateGui.COPY_OK);
        check("\ubcf5\uc0ac \ud310\uc815: \ubcc0\ud658 \uc804", SqlMateGui.copyState("", null, runY) == SqlMateGui.COPY_EMPTY
                && SqlMateGui.copyState(outY, null, runY) == SqlMateGui.COPY_OK);
        // UX: 오류가 있어 결과 칸이 원문이면 복사하지 않고, 칸 제목도 '원문' 으로
        check("\uBCF5\uC0AC \uD310\uC815: \uC624\uB958 \uC788\uC74C", SqlMateGui.copyState(runY, runY, runY, true) == SqlMateGui.COPY_ERROR);
        check("\uBCF5\uC0AC \uD310\uC815: \uC624\uB958\uC5EC\uB3C4 \uC785\uB825 \uBC14\uB00C\uBA74 \uBE48 \uACB0\uACFC \uC6B0\uC120", SqlMateGui.copyState("", runY, runY, true) == SqlMateGui.COPY_EMPTY);
        check("\uBCF5\uC0AC \uD310\uC815: \uAC80\uC99D \uC2E4\uD328(\uC6D0\uBCF8 \uC720\uC9C0)\uB294 \uBCF5\uC0AC", SqlMateGui.copyState(outY, runY, runY, false) == SqlMateGui.COPY_OK);
        check("\uACB0\uACFC \uCE78 \uC81C\uBAA9: \uC815\uC0C1", SqlMateGui.resultTitle(false, true).equals(SqlMateGui.RES_TITLE));
        check("\uACB0\uACFC \uCE78 \uC81C\uBAA9: \uC624\uB958", SqlMateGui.resultTitle(true, false).equals(SqlMateGui.RES_TITLE_ERROR)
                && SqlMateGui.resultTitle(true, true).equals(SqlMateGui.RES_TITLE_ERROR));
        check("\uACB0\uACFC \uCE78 \uC81C\uBAA9: \uAC80\uC99D \uC2E4\uD328", SqlMateGui.resultTitle(false, false).equals(SqlMateGui.RES_TITLE_ORIGINAL));

        // C10 \uC785\uB825 \uCE78 \uB418\uB3CC\uB9AC\uAE30: \uC0C9\uCE60\uC740 \uAE30\uB85D\uD558\uC9C0 \uC54A\uACE0 \uAE00\uC790\uB9CC, [\uBD99\uC5EC\uB123\uAE30] \uC804\uCCB4 \uAD50\uCCB4\uB294 \uD55C \uBB36\uC74C
        try {
            final javax.swing.JTextPane up = new javax.swing.JTextPane();
            final SqlMateGui.InputUndo ud = new SqlMateGui.InputUndo();
            String base = "select a.emp_id from emp a where a.use_yn = 'Y'";
            up.setText(base);
            SqlMateGui.SqlSyntax.recolor(up);
            ud.attach(up.getDocument());
            SqlMateGui.SqlSyntax.recolor(up);
            check("\uB418\uB3CC\uB9AC\uAE30: \uC0C9\uCE60\uB9CC \uD558\uBA74 \uAE30\uB85D \uC5C6\uC74C", !ud.canUndo());
            up.getDocument().insertString(base.length(), " and a.del_yn = 'N'", null);
            SqlMateGui.SqlSyntax.recolor(up);
            ud.undo();
            SqlMateGui.SqlSyntax.recolor(up);
            check("\uB418\uB3CC\uB9AC\uAE30: \uC0C9\uCE60 \uB4A4 \uD55C \uBC88\uC5D0 \uB123\uC740 \uAE00 \uBE60\uC9D0", base.equals(up.getText()) && !ud.canUndo());
            boolean redoOk = ud.canRedo();
            if (redoOk) {
                ud.redo();
                SqlMateGui.SqlSyntax.recolor(up);
            }
            check("\uB418\uB3CC\uB9AC\uAE30: \uB2E4\uC2DC \uC0C9\uCE60\uD574\uB3C4 \uB2E4\uC2DC \uD558\uAE30\uB85C \uAE00 \uB3CC\uC544\uC634",
                    redoOk && (base + " and a.del_yn = 'N'").equals(up.getText()));
            final String before = up.getText();
            ud.group(new Runnable() {
                public void run() {
                    up.setText("select b.dept_cd from dept b");
                }
            });
            SqlMateGui.SqlSyntax.recolor(up);
            ud.undo();
            check("\uB418\uB3CC\uB9AC\uAE30: \uD1B5\uC9F8 \uAD50\uCCB4\uB294 \uD55C \uBC88\uC5D0 \uC774\uC804 \uCFFC\uB9AC", before.equals(up.getText()));
            // \uB418\uB3CC\uB9AC\uAE30\u00B7\uB2E4\uC2DC \uD558\uAE30\uB97C \uC624\uAC00\uB3C4 \uAE00\uC790 \uAD6C\uC870(\uC0C9 \uAD6C\uAC04)\uAC00 \uBB38\uC11C\uC640 \uB9DE\uC544\uC57C \uD654\uBA74 \uC608\uC678\uAC00 \uC548 \uB0A8
            SqlMateGui.SqlSyntax.recolor(up);
            ud.redo();
            SqlMateGui.SqlSyntax.recolor(up);
            ud.undo();
            SqlMateGui.SqlSyntax.recolor(up);
            check("\uB418\uB3CC\uB9AC\uAE30: \uC624\uAC00\uB3C4 \uAE00\uC790 \uAD6C\uC870 \uC628\uC804", before.equals(up.getText()) && leavesOk(up.getDocument()));
        } catch (Exception ue) {
            check("\uB418\uB3CC\uB9AC\uAE30 \uC608\uC678: " + ue, false);
        }

        // [점검 1] 식별자에 붙은 $param$ 은 대소문자 원문 유지, 뒤에 붙은 글자와 사이에 공백이 끼지 않음
        rep = SqlMateEngine.process("<select id=\"d1\">select a.amt_$mm$ amt from tb_$yyyy$_hist a, $t2$_hist b where a.k = b.k and v = $v$</select>",
                null, null, false);
        check("$param$ 원문 유지", rep.verified && rep.formatted.contains("A.AMT_$mm$ AMT") && rep.formatted.contains("TB_$yyyy$_HIST A")
                && rep.formatted.contains("$t2$_HIST B") && rep.formatted.contains("V   = $v$"));
        check("V$SESSION 은 그대로 대문자", SqlMateEngine.process("select sid from v$session", null, null, false).formatted.contains("FROM V$SESSION"));

        // [점검 2] MyBatis 형 #{x}·${x} 는 바인드 변수로 원문 유지, 닫는 } 가 없으면 오류
        rep = SqlMateEngine.process("select a from tb_${yy}_hist where x = #{userId} and y = #{b, jdbcType=VARCHAR} and z = ${col}", null, null, false);
        check("#{x} 원문 유지", rep.verified && rep.formatted.contains("FROM TB_${yy}_HIST") && rep.formatted.contains("WHERE X = #{userId}")
                && rep.formatted.contains("#{b, jdbcType=VARCHAR}") && rep.formatted.contains("Z = ${col}"));
        rep = SqlMateEngine.process("select a from t where x = #{userId", null, null, false);
        check("#{ 닫힘 없음 오류", rep.formatted == null || rep.log.contains("#{...") );

        // [점검 3] SELECT X.* 로 전달되는 추적은 (...) 대신 실행 가능한 문장 전체
        java.util.List<String> tc = new ArrayList<String>();
        tc.add("nm");
        rep = SqlMateEngine.process("select x.* from (select id, nm from cust) x for update", null, tc, false);
        String exq2 = rep.traceExtracts.isEmpty() ? "" : rep.traceExtracts.get(0);
        check("X.* 추적 축약: X.NM 만 꺼냄", exq2.contains("SELECT X.NM\n  FROM (SELECT NM\n          FROM CUST) X\n")
                && !exq2.contains("(...)") && exq2.contains("-- FOR UPDATE") && !exq2.contains("FOR UPDATE\n"));
        rep = SqlMateEngine.process("select x.*, y.amt from (select id, nm from cust) x, ord y where x.id = y.id", null, tc, false);
        exq2 = rep.traceExtracts.isEmpty() ? "" : rep.traceExtracts.get(0);
        check("X.* 와 다른 항목: 문장 전체 그대로", exq2.contains("SELECT X.*\n     , Y.AMT\n  FROM (SELECT ID\n             , NM\n          FROM CUST) X\n")
                && !exq2.contains("(...)") && exq2.contains("-- SELECT * "));

        // [점검 4] iBatis CDATA + 명세: 문장 전체 정렬 유지, 설명은 CDATA 밖 줄 끝
        TableSpec cspec = TableSpec.fromString("CUST,,고객\nCUST,ID,아이디\nCUST,NM,이름\nCUST,REG_DT,등록일\n");
        rep = SqlMateEngine.process("<select id=\"q6\">\n  select a.id\n  <isNotNull property=\"w\" prepend=\",\">a.nm</isNotNull>\n  from cust a\n  where 1=1\n"
                + "  <isNotNull property=\"dt\" prepend=\"and\"><![CDATA[ a.reg_dt <= #dt# ]]></isNotNull>\n</select>", cspec, null, false);
        check("CDATA+명세 문맥 정렬", rep.verified && rep.formatted.contains("    SELECT A.ID  -- 아이디\n         <isNotNull property=\"w\" prepend=\",\">\n             A.NM  -- 이름\n")
                && rep.formatted.contains("           <![CDATA[ A.REG_DT <= #dt# ]]>  -- 등록일\n"));
        rep = SqlMateEngine.process("<select id=\"o1\">\n  select a.id from cust a where a.st = 'Y' and <![CDATA[ a.reg_dt <= #dt# ]]> and a.nm = #nm#\n</select>", cspec, null, false);
        check("한 줄 CDATA+명세 문맥 정렬", rep.verified && rep.formatted.contains("       AND <![CDATA[ A.REG_DT <= #dt# ]]>  -- 등록일\n       AND A.NM     = #nm#   -- 이름\n"));

        // [우선순위 1] 문장 끝 include 는 따로 줄, 줄 중간 include 는 그대로
        rep = SqlMateEngine.process("<select id=\"p\">\nselect item_no from tb_item where st = 'Y'\norder by item_no\n<include refid=\"pagingTail\"/>\n</select>", null, null, false);
        check("문장 끝 include 따로 줄", rep.verified && rep.formatted.contains("     ORDER BY ITEM_NO\n     <include refid=\"pagingTail\"/>\n"));

        // [우선순위 2] 스칼라 서브쿼리 안 조건은 행을 거르지 않는다고 설명
        java.util.List<String> tm = new ArrayList<String>();
        tm.add("max_amt");
        rep = SqlMateEngine.process("select a.id, (select max(b.amt) from ord b where b.id = a.id) max_amt from cust a", null, tm, false);
        String tr = rep.traces.isEmpty() ? "" : rep.traces.get(0);
        check("스칼라 서브쿼리 조건 설명", tr.contains("- [메인 쿼리 / 서브쿼리 1] WHERE B.ID = A.ID → 스칼라 서브쿼리 안 조건이라 바깥 쿼리의 행 수는 바뀌지 않습니다.")
                && !tr.contains("짝이 맞는 행만"));

        // [우선순위 3] iBatis 에서 명세 설명의 & < > 는 엔티티로, 일반 SQL 은 그대로
        TableSpec aspec = TableSpec.fromString("CUST,,고객<VIP>\nCUST,NM,R&D 이름\n");
        SqlFormatter.defaultAliasHeader = true; // 별칭표(기본 꺼짐)까지 켜서 본다
        rep = SqlMateEngine.process("<select id=\"o\">select a.nm from cust a where a.st = 'Y'</select>", aspec, null, false);
        check("iBatis 명세 & < 엔티티", rep.verified && rep.formatted.contains("A.NM  -- R&amp;D 이름") && rep.formatted.contains("-- [테이블] 고객&lt;VIP&gt;") && rep.formatted.contains("-- 테이블: A=고객&lt;VIP&gt;"));
        rep = SqlMateEngine.process("select a.nm from cust a", aspec, null, false);
        check("일반 SQL 명세 & 그대로", rep.verified && rep.formatted.contains("A.NM  -- R&D 이름") && rep.formatted.contains("-- [테이블] 고객<VIP>") && rep.formatted.contains("-- 테이블: A=고객<VIP>"));
        SqlFormatter.defaultAliasHeader = false;

        // [우선순위 4, C12] iBatis 태그가 있어도 WITH 블록 사이·UNION 앞뒤 빈 줄 유지, 닫는 태그는 빈 줄 위
        rep = SqlMateEngine.process("<select id=\"u\">\nwith t as (select id, y from cust where 1=1 <isNotEmpty property=\"x\" prepend=\"and\">x = #x#</isNotEmpty>), u as (select id from ord)\n"
                + "select t.id from t, u where t.id = u.id <isNotEmpty property=\"y\" prepend=\"and\">t.y = #y#</isNotEmpty>\nunion all\nselect id from z\n</select>", null, null, false);
        check("C12 WITH·UNION 빈 줄", rep.verified && rep.formatted.contains("    ),\n\n    U AS (") && rep.formatted.contains("    )\n\n    SELECT T.ID")
                && rep.formatted.contains("       </isNotEmpty>\n\n    UNION ALL\n\n    SELECT ID\n"));

        // C57: 해석하지 못해 원문 그대로 둔 구간이 있으면 로그 경고 + 상태 줄이 그 건수를 알린다 (초록 '검증 통과'만 내지 않음)
        rep = SqlMateEngine.process("<select id=\"w\">\nselect t.id from (select a.id from tb_a a where 1=1\n"
                + "<isNotEmpty prepend=\"and\" property=\"x\"> a.x = #x# </isNotEmpty>\n) t\n"
                + "<isNotEmpty property=\"s1\"> order by t.id </isNotEmpty>\n<isNotEmpty property=\"s2\"> order by t.id desc </isNotEmpty>\n</select>",
                null, null, false);
        int raw = IbatisFormatter.rawKeptCount(rep.issues);
        check("C57 원문 구간 경고·상태 줄", rep.verified && raw > 0 && rep.text.contains("[경고] Line 2")
                && SqlMateGui.doneStatus(true, raw).contains("원문 그대로 둔 구간 " + raw + "곳")
                && SqlMateGui.doneStatus(true, 0).contains("동일성 검증 통과"));

        // 주석 옵션: 기존 주석 "모두 지움" → 원래 주석을 지우고(힌트·문자열·XML 주석은 남김) 지금 명세로 설명을 새로 단다
        TableSpec optSpec = TableSpec.fromString("TB_ORDER,,주문(새)\nTB_ORDER,ORDER_NO,주문번호\nTB_CUST,,고객\nTB_CUST,CUST_NM,고객명\nTB_CUST,CUST_NO,고객번호\n");
        String cq = "-- 테이블: O=주문(옛)\nSELECT /*+ INDEX(O IX_1) */ O.ORDER_NO -- 옛 설명\n     , C.CUST_NM /* 이름 */\n"
                + "  FROM TB_ORDER O -- [테이블] 주문(옛)\n  JOIN TB_CUST C ON C.CUST_NO = O.CUST_NO\n WHERE O.MEMO = 'a -- b /* c */'";
        try {
            SqlFormatter.defaultAliasHeader = true;
            SqlMateEngine.defaultKeepComments = false;
            rep = SqlMateEngine.process(cq, optSpec, null, false);
            check("기존 주석 지우고 명세 설명 새로", rep.verified && !rep.formatted.contains("옛") && rep.formatted.contains("/*+ INDEX(O IX_1) */")
                    && rep.formatted.contains("'a -- b /* c */'") && rep.formatted.startsWith("-- 테이블: O=주문(새), C=고객\n")
                    && rep.formatted.contains("-- [테이블] 주문(새)") && rep.log.contains("원래 주석 4개를 지웠습니다"));
            rep = SqlMateEngine.process("<select id=\"q\"><!-- 옛 쿼리 --> select o.order_no -- 번호\n from tb_order o</select>", optSpec, null, false);
            check("iBatis 기존 주석 지움·XML 주석도 지움", rep.verified && !rep.formatted.contains("옛 쿼리") && !rep.formatted.contains("-- 번호")
                    && rep.formatted.contains("-- 주문번호") && rep.log.contains("원래 주석 2개를 지웠습니다(힌트는 남김)"));
            // XML 주석만 있는 줄은 줄째 지우고, CDATA 안의 '<!--' 글자는 그대로
            rep = SqlMateEngine.process("<select id=\"q\">\n  <!-- 옛 쿼리\n       여러 줄 -->\n  select o.order_no\n  from tb_order o\n"
                    + "  <![CDATA[ where o.memo <> '<!-- x -->' ]]>\n  <!-- 끝 -->\n</select>", optSpec, null, false);
            check("iBatis XML 주석 줄째 지움·CDATA 안 글자 유지", rep.verified && !rep.formatted.contains("옛 쿼리") && !rep.formatted.contains("끝")
                    && rep.formatted.contains("'<!-- x -->'") && !rep.formatted.contains("\n\n") && rep.log.contains("원래 주석 2개를"));
            // 오류가 있으면 원문 그대로 원문 위치로 알린다 (지운 글 기준 위치가 아니라)
            rep = SqlMateEngine.process("select a.x -- c\n from (select 1 x from dual a", null, null, false);
            check("주석 지움 + 오류는 원문 위치", rep.hasErrors && rep.formatted.contains("-- c") && rep.issues.get(0).line == 2);
            // 명세 설명 달기 끔 → 설명·별칭표 없음, 기존 주석은 유지
            SqlMateEngine.defaultKeepComments = true;
            SqlFormatter.defaultSpecComments = false;
            rep = SqlMateEngine.process(cq, optSpec, null, false);
            check("명세 설명 달기 끔", rep.verified && !rep.formatted.contains("-- 주문번호") && !rep.formatted.contains("-- [테이블] 고객")
                    && !rep.formatted.contains("조인:") && rep.formatted.contains("-- 옛 설명") && !rep.formatted.contains("주문(새)"));
        } finally {
            SqlMateEngine.defaultKeepComments = true;
            SqlFormatter.defaultSpecComments = true;
            SqlFormatter.defaultAliasHeader = false;
        }

        // 쿼리 트리: 추적 컬럼이 있으면 관련 부분(축약 쿼리와 같은 범위)만 담은 트리를 따로 만든다
        String shop = "with ord as (select o.order_id, o.cust_id, sum(i.qty * i.unit_price) as order_amt from orders o join order_item i on o.order_id = i.order_id group by o.order_id, o.cust_id),\n"
                + "pt as (select cust_id, sum(point) as tot_point from point_hist group by cust_id)\n"
                + "select c.cust_nm, nvl(p.tot_point, 0) as point, x.order_amt,\n"
                + " (select count(*) from review r where r.cust_id = c.cust_id) as review_cnt\n"
                + "from customer c left join pt p on c.cust_id = p.cust_id join ord x on x.cust_id = c.cust_id\n"
                + "where c.use_yn = 'Y' order by c.cust_nm";
        rep = SqlMateEngine.process(shop, null, java.util.Arrays.asList("order_amt"));
        String tt = rep.traceSkeleton == null ? "" : rep.traceSkeleton.toTree();
        String full = rep.analysis.skeleton.toTree();
        check("추적 쿼리 트리: 관련 없는 WITH·스칼라 서브쿼리·LEFT JOIN 제외, ORDER BY 는 유지",
                tt.startsWith("메인 쿼리 · 추적 ORDER_AMT\n") && tt.contains("WITH ORD") && !tt.contains("WITH PT")
                        && !tt.contains("스칼라") && !tt.contains("LEFT JOIN") && tt.contains("ORDER BY")
                        && tt.contains("SELECT ORDER_AMT\n") && tt.contains("JOIN ORD X") && tt.contains("C.USE_YN = 'Y'"));
        check("추적 쿼리 트리: 전체 트리는 그대로", full.contains("WITH PT") && full.contains("LEFT JOIN PT P") && full.contains("ORDER BY"));
        boolean jumpOk = rep.traceSkeleton != null && SqlMateGui.firstLine(rep.traceSkeleton.kids.get(0).kids.get(0)) > 0;
        check("추적 쿼리 트리: 결과 행 번호", jumpOk);
        rep = SqlMateEngine.process(shop, null, java.util.Arrays.asList("order_amt", "point"));
        check("추적 쿼리 트리: 컬럼마다 따로", rep.traceSkeleton != null && rep.traceSkeleton.kids.size() == 2
                && rep.traceSkeleton.kids.get(1).toString().equals("메인 쿼리 · 추적 POINT") && rep.traceSkeleton.toTree().contains("WITH PT"));
        rep = SqlMateEngine.process(shop, null, null);
        check("추적 컬럼 없으면 관련 트리 없음", rep.traceSkeleton == null);
        rep = SqlMateEngine.process(shop, null, java.util.Arrays.asList("no_such_col"));
        check("추적 컬럼을 못 찾으면 관련 트리 없음(전체 트리)", rep.traceSkeleton == null);
        rep = SqlMateEngine.process("<select id=\"s\">select c.cust_nm, x.order_amt from customer c join (select o.cust_id, sum(o.amt) as order_amt from orders o"
                + " <dynamic prepend=\"where\"><isNotEmpty prepend=\"and\" property=\"d\">o.order_dt &gt;= #d#</isNotEmpty></dynamic>"
                + " group by o.cust_id) x on x.cust_id = c.cust_id order by c.cust_nm</select>", null, java.util.Arrays.asList("order_amt"));
        tt = rep.traceSkeleton == null ? "" : rep.traceSkeleton.toTree();
        check("iBatis 추적 쿼리 트리", rep.ibatis && tt.contains("SELECT ORDER_AMT\n") && tt.contains("ORDER BY") && tt.contains("#d#")
                && SqlMateGui.firstLine(rep.traceSkeleton.kids.get(0)) > 0);

        // 정렬·주석 설정창 미리보기·요약 (전역 기본값은 건드리지 않는다)
        SqlMateGui.FormatSettings fs = new SqlMateGui.FormatSettings();
        String pv = fs.preview();
        check("설정 미리보기 기본", pv.contains("-- 주문 목록") && pv.contains("-- [테이블] 주문") && !pv.contains("-- 테이블:")
                && pv.contains("FROM   SHOP.TB_ORDER O") && SqlFormatter.defaultAliasHeader == false);
        fs.keepComments = false;
        fs.aliasHeader = true;
        fs.addSchema = false;
        fs.leftKeywords = false;
        pv = fs.preview();
        check("설정 미리보기 지우기·별칭표·스키마 끔·오른쪽", !pv.contains("주문 목록") && !pv.contains("최대 수량") && pv.startsWith("-- 테이블: O=주문, C=고객\n")
                && pv.contains("( -- 테이블: I=주문상품") && !pv.contains("SHOP.") && pv.contains("\n  FROM TB_ORDER O"));
        fs = new SqlMateGui.FormatSettings();
        fs.specComments = false;
        fs.aliasHeader = true;
        pv = fs.preview();
        check("설정 미리보기 설명 안 달기", pv.contains("-- 최대 수량") && !pv.contains("[테이블]") && !pv.contains("-- 테이블:"));
        check("설정 요약", new SqlMateGui.FormatSettings().summary().equals(
                "키워드 왼쪽 · 긴 식 읽기 쉽게 · 스키마 붙이기  |  원래 주석 그대로 · 항목 위 줄로 · 등록한 설명 달기 · 별칭표 안 달기"));

        // 설정 저장·불러오기: 바꾼 값이 그대로 돌아오고, 파일이 없거나 값이 이상하면 기본값
        try {
            java.io.File sd = java.nio.file.Files.createTempDirectory("sqlmate-set").toFile();
            java.io.File sf = new java.io.File(sd, SqlMateGui.FormatSettings.FILE_NAME);
            SqlMateGui.FormatSettings ws = new SqlMateGui.FormatSettings();
            ws.leftKeywords = false;
            ws.aliasHeader = true;
            ws.keepComments = false;
            ws.dark = true;
            ws.save(sf);
            SqlMateGui.FormatSettings rs = SqlMateGui.FormatSettings.load(sf);
            check("설정 저장 후 불러오기", rs.dark && !rs.leftKeywords && rs.aliasHeader && !rs.keepComments && rs.compactExpr
                    && rs.summary().equals(ws.summary()) && !new java.io.File(sd, SqlMateGui.FormatSettings.FILE_NAME + ".tmp").exists());
            ws.dark = false;
            ws.save(sf);
            check("설정 다시 저장(덮어쓰기)", !SqlMateGui.FormatSettings.load(sf).dark);
            java.nio.file.Files.write(sf.toPath(), "dark=yes\nleftKeywords=false\n#x\n".getBytes("ISO-8859-1"));
            rs = SqlMateGui.FormatSettings.load(sf);
            check("설정 파일 값 이상하면 기본값", !rs.dark && !rs.leftKeywords && rs.addSchema);
            sf.delete();
            rs = SqlMateGui.FormatSettings.load(sf);
            check("설정 파일 없으면 기본값", !rs.dark && rs.summary().equals(new SqlMateGui.FormatSettings().summary()));
            sd.delete();
        } catch (Exception e) {
            check("설정 저장·불러오기 예외 없음: " + e, false);
        }

        // 바인드 값 채우기: 이름 모으기, 값 있는 동적 태그만, 글자·숫자·NULL·목록·$ 자리
        String bq = "<select id=\"q\">select o.order_no from tb_order o <dynamic prepend=\"where\">"
                + "<isNotEmpty prepend=\"AND\" property=\"custNo\"> o.cust_no = #custNo# </isNotEmpty>"
                + "<isNotEmpty prepend=\"AND\" property=\"custNm\"> o.cust_nm like #custNm# || '%' </isNotEmpty>"
                + "<isNotEmpty prepend=\"AND\" property=\"cds\"> o.stts_cd in <iterate property=\"cds\" open=\"(\" close=\")\" conjunction=\",\">#cds[]#</iterate></isNotEmpty>"
                + "<isEqual prepend=\"AND\" property=\"today\" compareValue=\"Y\"> o.order_dt <![CDATA[ >= ]]> trunc(sysdate) </isEqual>"
                + "</dynamic> order by $sortCol$</select>";
        check("바인드 이름 모으기", SqlMateEngine.Binder.names(bq).equals(Arrays.asList("custNo", "custNm", "cds", "today", "sortCol")));
        java.util.Map<String, String> bv = new java.util.HashMap<String, String>();
        bv.put("custNm", "O'Neil");
        bv.put("cds", "10, 20");
        bv.put("sortCol", "o.order_no");
        String bnd = SqlMateEngine.Binder.fill(bq, bv).sql.replaceAll("\\s+", " ");
        check("바인드: 첫 조건은 dynamic 의 WHERE, 값 없는 조건은 빠짐", bnd.contains("WHERE O.CUST_NM LIKE 'O''Neil' || '%' AND O.STTS_CD IN (10, 20) ORDER BY O.ORDER_NO")
                && !bnd.contains("CUST_NO") && !bnd.contains("TRUNC"));
        if (!bnd.contains("WHERE O.CUST_NM")) {
            System.out.println("   실제: " + bnd);
        }
        bv.clear();
        bv.put("custNo", "0012");
        bv.put("today", "Y");
        bv.put("sortCol", "1");
        bnd = SqlMateEngine.Binder.fill(bq, bv).sql.replaceAll("\\s+", " ");
        check("바인드: 앞자리 0 은 글자, isEqual·CDATA", bnd.contains("WHERE O.CUST_NO = '0012' AND O.ORDER_DT >= TRUNC(SYSDATE)"));
        bv.clear();
        bv.put("f", "TO_DATE('20240101','YYYYMMDD')");
        bnd = SqlMateEngine.Binder.fill("select * from tb_order where order_dt >= :f and memo = ':f' and cust_no = :c", bv).sql.replaceAll("\\s+", " ");
        check("바인드: 일반 SQL :이름, 함수 식 그대로, 문자열 안은 그대로, 빈 값 NULL", bnd.contains(">= TO_DATE('20240101', 'YYYYMMDD')")
                && bnd.contains("MEMO = ':f'") && bnd.contains("CUST_NO = NULL"));
        bv.clear();
        bv.put("ids", "7,8");
        bv.put("custNo", "5");
        bnd = SqlMateEngine.Binder.fill("<mapper><sql id=\"c\">o.order_no</sql><select id=\"q\">select <include refid=\"c\"/> from tb_order o <where>"
                + "<if test=\"custNo != null\"> and o.cust_no = #{custNo} </if><if test=\"sttsCd != null\"> and o.stts_cd = #{sttsCd} </if>"
                + "<if test=\"ids != null\"> and o.order_no in <foreach collection=\"ids\" item=\"id\" open=\"(\" close=\")\" separator=\",\">#{id}</foreach></if>"
                + "</where></select></mapper>", bv).sql.replaceAll("\\s+", " ");
        check("바인드: MyBatis include·where·if·foreach", bnd.contains("SELECT O.ORDER_NO FROM TB_ORDER O WHERE O.CUST_NO = 5 AND O.ORDER_NO IN (7, 8)") || bnd.contains("SELECT O.ORDER_NO FROM TB_ORDER O WHERE O.CUST_NO = 5 AND O.ORDER_NO IN (7, 8)".replace("FROM", "  FROM")));
        if (!bnd.contains("O.CUST_NO = 5")) {
            System.out.println("   실제: " + bnd);
        }

        // 추적 컬럼 여러 개: 축약 쿼리는 한 쿼리로 묶는다 (경로 설명은 컬럼마다)
        {
            String mq = "WITH V AS (SELECT CUST_ID FROM TB_CUST WHERE GRADE = 'VIP')"
                    + " SELECT O.ORDER_NO, (SELECT C.CUST_NM FROM TB_CUST C WHERE C.CUST_ID = O.CUST_ID) CUST_NM, X.ITEM_CNT, X.TOT_AMT"
                    + " FROM TB_ORDER O JOIN V ON V.CUST_ID = O.CUST_ID"
                    + " JOIN (SELECT I.ORDER_NO, COUNT(*) ITEM_CNT, SUM(I.QTY) TOT_AMT FROM TB_ORDER_ITEM I GROUP BY I.ORDER_NO) X ON X.ORDER_NO = O.ORDER_NO"
                    + " ORDER BY O.ORDER_NO";
            SqlMateEngine.Report mr = SqlMateEngine.process(mq, null, Arrays.asList("ITEM_CNT", "CUST_NM", "NO_SUCH"), false);
            String mx = mr.traceExtracts.isEmpty() ? "" : mr.traceExtracts.get(0);
            check("추적 여러 개: 축약 한 쿼리로 묶음", mr.traceExtracts.size() == 1 && mx.startsWith("-- 추적 컬럼 묶음: ITEM_CNT, CUST_NM\n")
                    && mx.contains(") CUST_NM\n     , X.ITEM_CNT\n") && !mx.contains("TOT_AMT") && mx.contains("\n ORDER BY O.ORDER_NO")
                    && mr.traces.size() == 4 && mr.traces.get(0).contains("'추적 컬럼 묶음' 에 다른 추적 컬럼과 함께")
                    && mr.traces.get(2).contains("찾을 수 없습니다") && mr.traces.get(3).startsWith("추적 컬럼 묶음: ITEM_CNT, CUST_NM"));
            if (mr.traceExtracts.size() != 1) {
                System.out.println("   실제: " + mr.traceExtracts);
            }
            mr = SqlMateEngine.process(mq, null, Arrays.asList("ITEM_CNT"), false);
            check("추적 하나는 예전 그대로", mr.traceExtracts.size() == 1 && mr.traceExtracts.get(0).startsWith("-- 추적 컬럼: ITEM_CNT\n")
                    && mr.traces.size() == 1);
        }

        // 예약어가 아닌 TIME·DAY 등은 테이블 별칭으로 쓸 수 있다 (FROM 에 없는 이름 오류 아님, 추적도 가공 없음)
        {
            String tmq = "SELECT TIME.CALL_CNT, O.ORDER_NO FROM TB_ORDER O JOIN TB_CALL_TIME_CTRL TIME ON TIME.CUST_NO = O.CUST_NO"
                    + " WHERE O.CUST_NO NOT IN (SELECT CUST_NO FROM TB_CALL_CTRL DAY WHERE DAY.CUST_NO = O.CUST_NO)"
                    + " AND O.ORDER_DT > SYSTIMESTAMP AT TIME ZONE 'UTC' - INTERVAL '1' DAY";
            SqlMateEngine.Report tmr = SqlMateEngine.process(tmq, null, Arrays.asList("CALL_CNT"), false);
            check("TIME·DAY 테이블 별칭", !tmr.hasErrors && tmr.verified && tmr.formatted.contains("JOIN TB_CALL_TIME_CTRL TIME")
                    && tmr.formatted.contains("FROM TB_CALL_CTRL DAY") && tmr.text.contains("가공 없이"));
            if (tmr.hasErrors || !tmr.text.contains("가공 없이")) {
                System.out.println("   실제: " + tmr.text);
            }
        }

        // 값 채운 SQL 도 결과 칸과 같은 설정: 주석 지우기·위치, 등록한 설명, 스키마 붙이기, 별칭표
        {
            String fq = "<select id=\"q\">select o.order_no /* 원래 주석 */, o.cust_no from tb_order o join tb_cust c on c.cust_no = o.cust_no"
                    + " <dynamic prepend=\"where\"><isNotEmpty prepend=\"AND\" property=\"custNo\"> o.cust_no = #custNo# -- 조건 주석\n</isNotEmpty></dynamic></select>";
            TableSpec fspec = TableSpec.fromString("SHOP.TB_ORDER,,주문\nSHOP.TB_ORDER,ORDER_NO,주문번호\nTB_CUST,,고객\n");
            java.util.Map<String, String> cv = new java.util.HashMap<String, String>();
            cv.put("custNo", "'C001'");
            boolean keep0 = SqlMateEngine.defaultKeepComments;
            boolean hoist0 = SqlFormatter.defaultHoistComments;
            boolean alias0 = SqlFormatter.defaultAliasHeader;
            boolean spec0 = SqlFormatter.defaultSpecComments;
            try {
                SqlMateEngine.defaultKeepComments = true;
                SqlFormatter.defaultHoistComments = true;
                SqlFormatter.defaultSpecComments = true;
                SqlFormatter.defaultAliasHeader = false;
                String b1 = SqlMateEngine.Binder.fill(fq, cv, fspec, true).sql;
                check("바인드: 등록한 설명·스키마·주석 항목 위 줄로", b1.contains("SHOP.TB_ORDER O") && b1.contains("-- [테이블] 주문")
                        && b1.contains("-- 주문번호") && b1.contains("/* 원래 주석 */\n") && b1.contains("'C001'"));
                SqlMateEngine.defaultKeepComments = false;
                SqlFormatter.defaultSpecComments = false;
                SqlFormatter.defaultAliasHeader = true;
                String b2 = SqlMateEngine.Binder.fill(fq, cv, fspec, false).sql;
                check("바인드: 주석 지우기·설명 안 달기·스키마 안 붙임", !b2.contains("원래 주석") && !b2.contains("조건 주석") && !b2.contains("[테이블]")
                        && !b2.contains("SHOP.") && b2.contains("O.CUST_NO = 'C001'"));
                SqlFormatter.defaultSpecComments = true;
                String b3 = SqlMateEngine.Binder.fill(fq, cv, fspec, false).sql;
                check("바인드: 별칭표", b3.startsWith("-- 테이블: O=주문, C=고객\n"));
                if (!b1.contains("SHOP.TB_ORDER O") || !b3.startsWith("-- 테이블:")) {
                    System.out.println("   실제1:\n" + b1 + "\n   실제3:\n" + b3);
                }
            } finally {
                SqlMateEngine.defaultKeepComments = keep0;
                SqlFormatter.defaultHoistComments = hoist0;
                SqlFormatter.defaultAliasHeader = alias0;
                SqlFormatter.defaultSpecComments = spec0;
            }
        }

        {
            // 결과 칸 접기 구간: 여러 줄 서브쿼리·CASE·동적 태그만, 문자열·주석 안 괄호는 무시
            String ft = "SELECT A.X\n"
                    + "     , CASE WHEN A.Y = '(' THEN 1\n"
                    + "            ELSE 2\n"
                    + "       END Z -- 끝 (\n"
                    + "  FROM (SELECT X, Y\n"
                    + "          FROM TB_A) A  -- 주석\n"
                    + " WHERE A.K IN (SELECT K FROM TB_B)";
            java.util.List<SqlMateGui.Fold.Region> rs = foldKinds(SqlMateGui.Fold.scan(ft), SqlMateGui.Fold.K_CASE, SqlMateGui.Fold.K_SUB);
            check("접기 구간 2개(CASE, 인라인 뷰)", rs.size() == 2 && rs.get(0).start == 1 && rs.get(0).end == 3
                    && rs.get(1).start == 4 && rs.get(1).end == 5);
            check("접기 끝 표시(주석 뺌)", rs.size() == 2 && rs.get(0).tail.equals("END Z") && rs.get(1).tail.equals(") A"));
            String fx = "<select id=\"a\">\n  SELECT X\n    FROM T\n  <isNotEmpty property=\"k\">\n    WHERE K = #k#\n  </isNotEmpty>\n</select>";
            java.util.List<SqlMateGui.Fold.Region> xs = foldKinds(SqlMateGui.Fold.scan(fx), SqlMateGui.Fold.K_TAG);
            check("접기 iBatis 태그", xs.size() == 2 && xs.get(0).start == 0 && xs.get(0).end == 6 && xs.get(1).start == 3
                    && xs.get(1).end == 5 && xs.get(1).tail.equals("</isNotEmpty>"));
            String fy = "<select id=\"a\">\n  SELECT X\n    FROM T\n       , U\n  <isNotEmpty property=\"k\">\n    WHERE K = #k#\n      AND J = 1\n  </isNotEmpty>\n</select>";
            java.util.List<SqlMateGui.Fold.Region> ys = SqlMateGui.Fold.scan(fy);
            check("접기 절은 태그 앞·닫는 태그 앞에서 끝", foldHas(ys, SqlMateGui.Fold.K_CLAUSE, 2, 3) && foldHas(ys, SqlMateGui.Fold.K_CLAUSE, 5, 6)
                    && foldKinds(ys, SqlMateGui.Fold.K_CLAUSE).size() == 2);

            // 절 단위 접기: SELECT 목록, FROM(JOIN 포함)·JOIN·WHERE, WITH 블록·WITH 전체, UNION 경계, 끝 빈 줄 제외
            String fc = "WITH\n"                                  // 0
                    + "A_SUM AS (\n"                               // 1
                    + "    SELECT K\n"                             // 2
                    + "         , SUM(V) V\n"                      // 3
                    + "      FROM TB_A\n"                          // 4
                    + "     GROUP BY K\n"                          // 5
                    + ")\n"                                        // 6
                    + "\n"                                         // 7
                    + "SELECT S.K\n"                               // 8
                    + "     , S.V\n"                               // 9
                    + "  FROM A_SUM S\n"                           // 10
                    + "  LEFT JOIN TB_B B\n"                       // 11
                    + "    ON B.K = S.K\n"                         // 12
                    + "  LEFT JOIN TB_C C\n"                       // 13
                    + "    ON C.K = S.K\n"                         // 14
                    + " WHERE S.V > 0\n"                           // 15
                    + "   AND B.X IN ('(', 'FROM')\n"              // 16
                    + "\n"                                         // 17
                    + "UNION ALL\n"                                // 18
                    + "\n"                                         // 19
                    + "SELECT 'T'\n"                               // 20
                    + "     , 0\n"                                 // 21
                    + "  FROM DUAL;";                              // 22
            java.util.List<SqlMateGui.Fold.Region> fcs = SqlMateGui.Fold.scan(fc);
            check("접기 WITH 전체·WITH 블록", foldHas(fcs, SqlMateGui.Fold.K_WITHALL, 0, 6) && foldHas(fcs, SqlMateGui.Fold.K_WITH, 1, 6));
            check("접기 SELECT 목록", foldHas(fcs, SqlMateGui.Fold.K_SELECT, 2, 3) && foldHas(fcs, SqlMateGui.Fold.K_SELECT, 8, 9)
                    && foldHas(fcs, SqlMateGui.Fold.K_SELECT, 20, 21));
            check("접기 FROM 은 JOIN 까지, JOIN 은 ON 까지", foldHas(fcs, SqlMateGui.Fold.K_CLAUSE, 10, 14)
                    && foldHas(fcs, SqlMateGui.Fold.K_CLAUSE, 11, 12) && foldHas(fcs, SqlMateGui.Fold.K_CLAUSE, 13, 14));
            check("접기 WHERE 는 UNION 앞(빈 줄 빼고)·문자열 안 괄호 무시", foldHas(fcs, SqlMateGui.Fold.K_CLAUSE, 15, 16)
                    && foldKinds(fcs, SqlMateGui.Fold.K_SUB).isEmpty());
            check("접기 같은 줄에서 여러 구간: 긴 것부터", fcs.get(0).start == 0 && fcs.get(0).kind == SqlMateGui.Fold.K_WITHALL);
            String fi = "SELECT A.X\n  FROM (SELECT X\n             , Y\n          FROM T1\n         WHERE Q = 1) A\n WHERE A.X = 1";
            java.util.List<SqlMateGui.Fold.Region> is = SqlMateGui.Fold.scan(fi);
            check("접기 인라인 뷰 안 SELECT 목록(여는 괄호 뒤)", foldHas(is, SqlMateGui.Fold.K_SELECT, 1, 2) && foldHas(is, SqlMateGui.Fold.K_SUB, 1, 4)
                    && foldHas(is, SqlMateGui.Fold.K_CLAUSE, 1, 4));
        }

        // 압축 보기: 공백 줄이고 줄당 글자 수 이하로 끊기 (문자열·주석 그대로, 토큰 동일)
        {
            String f1 = SqlMateEngine.process("select a.emp_id,a.emp_nm,b.dept_nm from emp a,dept b where a.dept_id=b.dept_id and a.use_yn='Y'",
                    null, new ArrayList<String>()).formatted;
            SqlMateEngine.Compressor.Result c1 = SqlMateEngine.Compressor.compress(f1, 1000);
            check("압축 한 줄", c1.verified && c1.lines == 1 && c1.text.equals(
                    "SELECT A.EMP_ID, A.EMP_NM, B.DEPT_NM FROM EMP A, DEPT B WHERE A.DEPT_ID = B.DEPT_ID AND A.USE_YN = 'Y'"));
            String f2 = "SELECT A.X  -- 설명  두 칸\n     , 'a   b' AS S\n     , q'[ c   d ]' AS Q\n     , /* 블록   주석 */ ( 1 + 2 ) AS N\n  FROM T A";
            SqlMateEngine.Compressor.Result c2 = SqlMateEngine.Compressor.compress(f2, 1000);
            check("압축 주석 뒤 줄바꿈·문자열 그대로", c2.verified && c2.text.equals(
                    "SELECT A.X -- 설명  두 칸\n, 'a   b' AS S, q'[ c   d ]' AS Q, /* 블록   주석 */ (1 + 2) AS N FROM T A"));
            StringBuilder big = new StringBuilder("select ");
            for (int i = 0; i < 60; i++) {
                big.append(i == 0 ? "" : ", ").append("nvl(t.col_").append(i).append(", 0) c").append(i);
            }
            big.append(" from tb_long t where t.k = :k");
            String f3 = SqlMateEngine.process(big.toString(), null, new ArrayList<String>()).formatted;
            SqlMateEngine.Compressor.Result c3 = SqlMateEngine.Compressor.compress(f3, 100);
            boolean fit = true;
            for (String ln : c3.text.split("\n")) {
                fit &= ln.length() <= 100 && !ln.startsWith(" ") && !ln.endsWith(" ");
            }
            check("압축 줄당 100글자", c3.verified && c3.lines > 10 && c3.over == 0 && c3.longest <= 100 && fit);
            check("압축 최소 글자 수", SqlMateEngine.Compressor.compress(f3, 10).longest <= 80);
            StringBuilder lit = new StringBuilder("SELECT '");
            for (int i = 0; i < 120; i++) {
                lit.append('가');
            }
            SqlMateEngine.Compressor.Result c4 = SqlMateEngine.Compressor.compress(lit.append("' A\n  FROM DUAL").toString(), 100);
            check("압축 긴 문자열은 안 끊음", c4.verified && c4.over == 1 && c4.lines == 3 && c4.text.startsWith("SELECT\n'"));
            String x = "<select id=\"a\">\n  <!-- 목록   조회 -->\n  SELECT X\n    FROM T\n  <isNotEmpty prepend=\"AND\" property=\"k\">\n    WHERE K = #k#\n  </isNotEmpty>\n</select>";
            SqlMateEngine.Compressor.Result c5 = SqlMateEngine.Compressor.compress(x, 1000);
            SqlMateEngine.Compressor.Result c6 = SqlMateEngine.Compressor.compress("SELECT 1\n  FROM DUAL\n/\n\nSELECT 2\n  FROM DUAL\n/", 1000);
            check("압축 / 구분 줄 유지", c6.verified && c6.text.equals("SELECT 1 FROM DUAL\n/\nSELECT 2 FROM DUAL\n/"));
            String x2 = "<select id=\"a\">\n  SELECT X\n    FROM T\n  <isNotEmpty prepend=\"AND\" property=\"keyword_value\">\n    WHERE K = #k#\n  </isNotEmpty>\n</select>";
            SqlMateEngine.Compressor.Result c7 = SqlMateEngine.Compressor.compress(x2, 80);
            check("압축 iBatis 태그 안에서 안 끊음", c7.verified && c7.text.contains("<isNotEmpty prepend=\"AND\" property=\"keyword_value\">"));
            check("압축 iBatis", c5.verified && c5.text.equals(
                    "<select id=\"a\"> <!-- 목록   조회 -->\nSELECT X FROM T <isNotEmpty prepend=\"AND\" property=\"k\"> WHERE K = #k# </isNotEmpty> </select>"));
        }

        System.out.println("EngineTest:\uC131\uACF5 " + pass + " / \uC2E4\uD328 " + fail);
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

    static java.util.List<SqlMateGui.Fold.Region> foldKinds(java.util.List<SqlMateGui.Fold.Region> rs, int... kinds) {
        java.util.List<SqlMateGui.Fold.Region> out = new ArrayList<SqlMateGui.Fold.Region>();
        for (SqlMateGui.Fold.Region r : rs) {
            for (int k : kinds) {
                if (r.kind == k) {
                    out.add(r);
                }
            }
        }
        return out;
    }

    static boolean foldHas(java.util.List<SqlMateGui.Fold.Region> rs, int kind, int start, int end) {
        for (SqlMateGui.Fold.Region r : rs) {
            if (r.kind == kind && r.start == start && r.end == end) {
                return true;
            }
        }
        return false;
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
