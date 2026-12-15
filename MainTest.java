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
        String expected = "입력 쿼리 유형: Oracle SQL\n"
                + "오류 감지 결과:\n"
                + "- 오류 없음\n"
                + "포매팅 결과:\n"
                + "SELECT A.EMP_ID\n"
                + "     , A.EMP_NM\n"
                + "     , B.DEPT_NM\n"
                + "  FROM EMP A\n"
                + "     , DEPT B\n"
                + " WHERE A.DEPT_ID = B.DEPT_ID\n"
                + "   AND A.USE_YN  = 'Y'\n";
        check("예시 1 전체 출력", out.equals(expected));
        if (!out.equals(expected)) {
            System.out.println(out);
        }

        // 예시 2: 컬럼 추적 포함
        out = SqlFormatterMain.process("select x.emp_nm, x.sal_grade from (select a.emp_nm, case when nvl(b.sal,0) >= 5000 then 'H' "
                + "else 'L' end as sal_grade from emp a left join salary b on a.emp_id=b.emp_id and b.year='2026' "
                + "where a.use_yn='Y') x", null, Arrays.asList("sal_grade")).text;
        check("예시 2 추적 경로", out.contains("대상 컬럼: SAL_GRADE\n추적 경로 (최종 결과 → 원천):\n1단계: [메인 쿼리] X.SAL_GRADE\n"
                + "2단계: [인라인 뷰 X] CASE WHEN NVL(B.SAL, 0) >= 5000 THEN 'H' ELSE 'L' END\n원천: SALARY.SAL\n"));
        System.out.println(out);

        // 오류: 위치와 원인만 출력하고 포매팅하지 않음
        SqlFormatterMain.Report rep = SqlFormatterMain.process("select a, b from emp where (a = 1", null, null);
        check("오류 출력", rep.hasErrors && rep.text.contains("- Line 1, Column 28: 괄호 불일치"));
        System.out.println(rep.text);

        // iBatis
        rep = SqlFormatterMain.process("<select id=\"x\">select a.x from t a where 1=1"
                + "<isNotEmpty prepend=\"AND\" property=\"y\">a.y = #y#</isNotEmpty></select>", null, Arrays.asList("x"));
        check("iBatis 판별/추적", rep.ibatis && rep.verified && rep.text.contains("원천: T.X"));
        System.out.println(rep.text);

        System.out.println("MainTest: 성공 " + pass + " / 실패 " + fail);
        if (fail > 0) {
            System.exit(1);
        }
    }

    static void check(String name, boolean ok) {
        if (ok) {
            pass++;
        } else {
            fail++;
            System.out.println("[실패] " + name);
        }
    }
}
