/**
 * iBatis 태그 쿼리 정렬/검증 테스트 (main 실행)
 * 컴파일: javac -encoding UTF-8 SqlTokenizer.java SqlParser.java TableSpec.java SqlFormatter.java IbatisFormatter.java IbatisTest.java
 * 실행  : java IbatisTest
 */
public class IbatisTest {

    static int pass = 0, fail = 0;

    public static void main(String[] args) {
        String in = "<select id=\"getEmpList\" parameterClass=\"map\" resultClass=\"emp\">\n"
                + "  select a.emp_id, a.emp_nm from emp a where a.use_yn = 'Y'\n"
                + "  <dynamic>\n"
                + "  <isNotEmpty prepend=\"AND\" property=\"empNm\"> a.emp_nm like '%' || #empNm# || '%' </isNotEmpty>\n"
                + "  <isNotEmpty prepend=\"AND\" property=\"deptIds\">\n"
                + "    a.dept_id in <iterate property=\"deptIds\" open=\"(\" close=\")\" conjunction=\",\">#deptIds[]#</iterate>\n"
                + "  </isNotEmpty>\n"
                + "  </dynamic>\n"
                + "  <![CDATA[ and a.hire_dt < sysdate ]]>\n"
                + "  order by a.emp_id\n"
                + "</select>";
        String expected = "<select id=\"getEmpList\" parameterClass=\"map\" resultClass=\"emp\">\n"
                + "    SELECT A.EMP_ID\n"
                + "         , A.EMP_NM\n"
                + "      FROM EMP A\n"
                + "     WHERE A.USE_YN = 'Y'\n"
                + "    <dynamic>\n"
                + "        <isNotEmpty prepend=\"AND\" property=\"empNm\">\n"
                + "            A.EMP_NM LIKE '%' || #empNm# || '%'\n"
                + "        </isNotEmpty>\n"
                + "        <isNotEmpty prepend=\"AND\" property=\"deptIds\">\n"
                + "            A.DEPT_ID IN\n"
                + "            <iterate property=\"deptIds\" open=\"(\" close=\")\" conjunction=\",\">\n"
                + "                #deptIds[]#\n"
                + "            </iterate>\n"
                + "        </isNotEmpty>\n"
                + "    </dynamic>\n"
                + "    <![CDATA[ AND A.HIRE_DT < SYSDATE ]]>\n"
                + "     ORDER BY A.EMP_ID\n"
                + "</select>";
        check("형식 판별", IbatisFormatter.isIbatis(in) && !IbatisFormatter.isIbatis("select a from t where a < b"));
        IbatisFormatter.Result r = new IbatisFormatter().format(in);
        check("iBatis 정렬 결과", r.verified && r.output.equals(expected));
        if (!r.output.equals(expected)) {
            System.out.println("---- 실제:\n" + r.output + "\n" + r.issues + r.warnings);
        }
        // 두 번 정렬해도 같아야 함
        IbatisFormatter.Result r2 = new IbatisFormatter().format(r.output);
        check("iBatis 멱등성", r2.output.equals(r.output));

        // SQL 안의 비교 연산자 < 는 태그로 오인하지 않는다
        r = new IbatisFormatter().format("<select id=\"a\">select a from t where a<b and c <= #d#</select>");
        check("< 연산자 처리", r.verified && r.output.contains("WHERE A < B") && r.output.contains("C <= #d#"));

        // UPDATE 문 + isNotNull prepend=","
        r = new IbatisFormatter().format("<update id=\"u\">update emp set upd_dt = sysdate"
                + "<isNotNull prepend=\",\" property=\"nm\">emp_nm = #nm#</isNotNull> where emp_id = #id#</update>");
        check("UPDATE 정렬", r.verified && r.output.contains("UPDATE EMP\n       SET UPD_DT = SYSDATE"));
        if (!r.verified) {
            System.out.println(r.output + r.issues + r.warnings);
        }

        // ---- 오류 감지
        expectError("<select id=\"a\">select 1 from dual<isNotEmpty property=\"x\"> and 1=1 </select>", "태그 짝 불일치");
        expectError("<select id=\"a\">select 1 from dual<isNotEmpty property=\"x\"> and 1=1 ", "태그 미닫힘");
        expectError("<select id=\"a\">select 1 from dual<isNotEmpty propertyy=\"x\"> and 1=1 </isNotEmpty></select>", "잘못된 속성");
        expectError("<select id=\"a\">select 1 from dual<isEqual property=\"x\"> and 1=1 </isEqual></select>", "compareValue");
        expectError("<select>select 1 from dual</select>", "id 속성");
        expectError("<select id=\"a\">select 1 from dual where a = 'x</select>", "작은따옴표");
        expectError("<select id=\"a\">select 1 from dual where a in (1, 2</select>", "괄호 불일치");
        expectError("<select id=\"a\">select a,, b from dual</select>", "쉼표 중복");
        expectError("<select id=\"a\" resultClass=emp>select 1 from dual</select>", "따옴표");

        System.out.println("IbatisTest: 성공 " + pass + " / 실패 " + fail);
        if (fail > 0) {
            System.exit(1);
        }
    }

    static void expectError(String xml, String part) {
        IbatisFormatter.Result r = new IbatisFormatter().format(xml);
        boolean ok = false;
        for (SqlTokenizer.Issue i : r.issues) {
            if (!i.warning && i.message.contains(part)) {
                ok = true;
            }
        }
        check("오류 감지: " + part, ok && r.hasErrors);
        if (!ok) {
            System.out.println("   실제: " + r.issues);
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
