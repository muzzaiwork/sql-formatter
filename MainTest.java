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

        System.out.println("MainTest: \uC131\uACF5 " + pass + " / \uC2E4\uD328 " + fail);
        if (fail > 0) {
            System.exit(1);
        }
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
