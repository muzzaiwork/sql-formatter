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
        check("\uD615\uC2DD \uD310\uBCC4", IbatisFormatter.isIbatis(in) && !IbatisFormatter.isIbatis("select a from t where a < b"));
        IbatisFormatter.Result r = new IbatisFormatter().format(in);
        check("iBatis \uC815\uB82C \uACB0\uACFC", r.verified && r.output.equals(expected));
        if (!r.output.equals(expected)) {
            System.out.println("---- \uC2E4\uC81C:\n" + r.output + "\n" + r.issues + r.warnings);
        }
        // 두 번 정렬해도 같아야 함
        IbatisFormatter.Result r2 = new IbatisFormatter().format(r.output);
        check("iBatis \uBA71\uB4F1\uC131", r2.output.equals(r.output));

        // SQL 안의 비교 연산자 < 는 태그로 오인하지 않는다
        r = new IbatisFormatter().format("<select id=\"a\">select a from t where a<b and c <= #d#</select>");
        check("< \uC5F0\uC0B0\uC790 \uCC98\uB9AC", r.verified && r.output.contains("WHERE A < B") && r.output.contains("C <= #d#"));

        // UPDATE 문 + isNotNull prepend=","
        r = new IbatisFormatter().format("<update id=\"u\">update emp set upd_dt = sysdate"
                + "<isNotNull prepend=\",\" property=\"nm\">emp_nm = #nm#</isNotNull> where emp_id = #id#</update>");
        check("UPDATE \uC815\uB82C", r.verified && r.output.contains("UPDATE EMP\n       SET UPD_DT = SYSDATE"));
        if (!r.verified) {
            System.out.println(r.output + r.issues + r.warnings);
        }

        // ---- 오류 감지
        expectError("<select id=\"a\">select 1 from dual<isNotEmpty property=\"x\"> and 1=1 </select>", "\uD0DC\uADF8 \uC9DD \uBD88\uC77C\uCE58");
        expectError("<select id=\"a\">select 1 from dual<isNotEmpty property=\"x\"> and 1=1 ", "\uD0DC\uADF8 \uBBF8\uB2EB\uD798");
        expectError("<select id=\"a\">select 1 from dual<isNotEmpty propertyy=\"x\"> and 1=1 </isNotEmpty></select>", "\uC798\uBABB\uB41C \uC18D\uC131");
        expectError("<select id=\"a\">select 1 from dual<isEqual property=\"x\"> and 1=1 </isEqual></select>", "compareValue");
        expectError("<select>select 1 from dual</select>", "id \uC18D\uC131");
        expectError("<select id=\"a\">select 1 from dual where a = 'x</select>", "\uC791\uC740\uB530\uC634\uD45C");
        expectError("<select id=\"a\">select 1 from dual where a in (1, 2</select>", "\uAD04\uD638 \uBD88\uC77C\uCE58");
        expectError("<select id=\"a\">select a,, b from dual</select>", "\uC27C\uD45C \uC911\uBCF5");
        expectError("<select id=\"a\" resultClass=emp>select 1 from dual</select>", "\uB530\uC634\uD45C");

        // ---- $치환$ 이 이어져 있어도(ORDER BY $col$ $dir$) 쉼표 누락으로 보지 않는다
        IbatisFormatter.Result rs = new IbatisFormatter().format(
                "<select id=\"s\">select a, b from t order by $sortCol$ $sortDir$, a</select>");
        check("$\uce58\ud658$ \uc5f0\uc18d \ud5c8\uc6a9", !rs.hasErrors && rs.verified);
        // ---- MERGE 문은 오류 없이 원문 유지
        rs = new IbatisFormatter().format("<update id=\"m\">merge into t f using (select #a# a from dual) s on (f.a = s.a)"
                + " when matched then update set f.b = 1</update>");
        check("MERGE \uc6d0\ubb38 \uc720\uc9c0", !rs.hasErrors && rs.output.contains("merge into t f using"));

        System.out.println("IbatisTest: \uC131\uACF5 " + pass + " / \uC2E4\uD328 " + fail);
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
        check("\uC624\uB958 \uAC10\uC9C0: " + part, ok && r.hasErrors);
        if (!ok) {
            System.out.println("   \uC2E4\uC81C: " + r.issues);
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
