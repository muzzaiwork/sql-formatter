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
        // 문장 단위 정렬: 태그로 나뉜 조건도 문장 전체 문맥(WHERE 조건 열)에 맞춰 들여쓴다
        String expected = "<select id=\"getEmpList\" parameterClass=\"map\" resultClass=\"emp\">\n"
                + "    SELECT A.EMP_ID\n"
                + "         , A.EMP_NM\n"
                + "      FROM EMP A\n"
                + "     WHERE A.USE_YN  = 'Y'\n"
                + "       <dynamic>\n"
                + "           <isNotEmpty prepend=\"AND\" property=\"empNm\">\n"
                + "               A.EMP_NM  LIKE '%' || #empNm# || '%'\n"
                + "           </isNotEmpty>\n"
                + "           <isNotEmpty prepend=\"AND\" property=\"deptIds\">\n"
                + "               A.DEPT_ID IN\n"
                + "                   <iterate property=\"deptIds\" open=\"(\" close=\")\" conjunction=\",\">\n"
                + "                       #deptIds[]#\n"
                + "                   </iterate>\n"
                + "           </isNotEmpty>\n"
                + "       </dynamic>\n"
                + "       <![CDATA[ AND A.HIRE_DT < SYSDATE ]]>\n"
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

        // C23: 태그 뒤 절 키워드 앞 주석 줄 — 주석은 제 줄, WHERE·ORDER BY 는 기준선 열 (요구사항 2-1)
        r = new IbatisFormatter().format("<select id=\"q1\">\nselect a.x\n  from tb_item a\n-- , tb_old o\n where a.k = #k#\n"
                + "<isNotEmpty property=\"st\">\n   and a.st_cd = #st#\n</isNotEmpty>\n/* group by a.y */\n order by a.x\n</select>");
        String c23 = "<select id=\"q1\">\n    SELECT A.X\n      FROM TB_ITEM A\n     -- , tb_old o\n     WHERE A.K     = #k#\n"
                + "       <isNotEmpty property=\"st\">\n           AND A.ST_CD = #st#\n       </isNotEmpty>\n     /* group by a.y */\n     ORDER BY A.X\n</select>";
        check("C23 iBatis \uC808 \uC55E \uC8FC\uC11D", r.verified && r.output.equals(c23)
                && new IbatisFormatter().format(r.output).output.equals(c23));
        if (!r.output.equals(c23)) {
            System.out.println("---- \uC2E4\uC81C:\n" + r.output);
        }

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
        tagMismatchAtOpenTag();
        expectError("<select id=\"a\">select 1 from dual<isNotEmpty propertyy=\"x\"> and 1=1 </isNotEmpty></select>", "\uC798\uBABB\uB41C \uC18D\uC131");
        expectError("<select id=\"a\">select 1 from dual<isEqual property=\"x\"> and 1=1 </isEqual></select>", "compareValue");
        // 오류 검출 검증 5: iBatis 문구 (원인 하나를 한 번에)
        expectOnly("<select id=\"a\">select a.id from cust a\n<dynamic prepend=\"where\">\n<isNotEmpty property=\"nm\" prepend=\"and\">a.nm = #nm#</isNotNull>\n</dynamic>\n</select>",
                "</isNotNull> 은 <isNotEmpty> (Line 3, Column 1)와 짝이 맞지 않습니다");
        expectOnly("<select id=\"a\">select a.id from cust a where 1=1 <isNotEmpty property=\"nm prepend=\"and\">a.nm = #nm#</isNotEmpty></select>",
                "닫는 따옴표(\")가 빠졌습니다");
        expectOnly("<select id=\"a\">select a.id from cust a where 1=1 <isNotEmpty property=\"nm\" prepend=\"and\" a.nm = #nm#</isNotEmpty></select>",
                "'>' 가 빠진 것 같습니다");
        expectOnly("<select id=\"a\">select a.id from cust a where 1=1\n<isNotEmpty property=\"dt\" prepend=\"and\"><![CDATA[ a.reg_dt <= #dt# </isNotEmpty>\n</select>",
                "CDATA");
        expectError("<select id=\"a\">select a.id from cust a <dynamic prepend=\"wher\"><isNotEmpty property=\"x\" prepend=\"and\">a.x = 1</isNotEmpty></dynamic></select>",
                "WHERE 의 오타");
        // 8: 같은 id 두 번은 오류, 이 입력에 없는 include 는 경고
        expectError("<sqlMap namespace=\"c\">\n<select id=\"dup\">select a from t</select>\n<select id=\"dup\">select b from t</select>\n</sqlMap>",
                "id 'dup' 가 두 번 있습니다 (먼저 쓴 곳: <select> Line 2, Column 1)");
        IbatisFormatter.Result incl = new IbatisFormatter().format("<select id=\"a\">select a.id from cust a <include refid=\"nowhere\"/></select>");
        boolean inclWarn = false;
        for (SqlTokenizer.Issue i : incl.issues) {
            inclWarn |= i.warning && i.message.contains("<sql id=\"nowhere\"> 가 이 입력 안에 없습니다");
        }
        check("없는 include 는 경고", inclWarn && !incl.hasErrors);
        // dynamic 의 첫 prepend 빼기는 prepend 없는 태그(isParameterPresent) 안쪽까지, ORDER BY 첫 항목이 태그 안이어도 오류가 아니다
        IbatisFormatter.Result nest = new IbatisFormatter().format("<select id=\"a\">select p.no from pay p\n<dynamic prepend=\"WHERE\"><isParameterPresent>\n"
                + "<isNotEmpty prepend=\"AND\" property=\"a\">p.a = #a#</isNotEmpty>\n<isNotEmpty prepend=\"AND\" property=\"b\">p.b = #b#</isNotEmpty>\n"
                + "</isParameterPresent></dynamic>\norder by\n<isNotEmpty property=\"s\">$s$ $d$,</isNotEmpty>\np.no\n</select>");
        check("중첩 태그의 첫 AND · 태그 안 정렬 첫 항목", !nest.hasErrors && nest.verified);
        // 6: 태그를 걷어내면 깨지는 문장
        expectError("<select id=\"a\">select a.id from cust a <isNotEmpty property=\"nm\" prepend=\"and\">a.nm = #nm#</isNotEmpty></select>",
                "<isNotEmpty> 내용이 들어갈 때의 오류");
        expectError("<select id=\"a\">select x.tel from (select id, nm from cust) x</select>", "TEL 컬럼이 없습니다");
        expectNoErr("<select id=\"a\">select a.id from cust a where 1=1\n<isNotEmpty property=\"s1\">order by a.nm</isNotEmpty>\n<isNotEmpty property=\"s2\">order by a.id</isNotEmpty></select>");
        expectNoErr("<select id=\"a\">select a.id from cust a <dynamic prepend=\"where\"><isNotEmpty property=\"ids\" prepend=\"and\">a.id in <iterate property=\"ids\" open=\"(\" close=\")\" conjunction=\",\">#ids[]#</iterate></isNotEmpty></dynamic></select>");
        expectNoErr("<update id=\"u\">update cust <dynamic prepend=\"set\"><isNotNull property=\"nm\" prepend=\",\">nm = #nm#</isNotNull><isNotNull property=\"tel\" prepend=\",\">tel = #tel#</isNotNull></dynamic> where id = #id#</update>");
        expectError("<select>select 1 from dual</select>", "id \uC18D\uC131");
        expectError("<select id=\"a\">select 1 from dual where a = 'x</select>", "\uC791\uC740\uB530\uC634\uD45C");
        expectError("<select id=\"a\">select 1 from dual where a in (1, 2</select>", "\uAD04\uD638 \uBD88\uC77C\uCE58");
        expectError("<select id=\"a\">select a,, b from dual</select>", "\uC27C\uD45C \uC911\uBCF5");
        expectError("<select id=\"a\" resultClass=emp>select 1 from dual</select>", "\uB530\uC634\uD45C");
        // 속성을 쓰다 만 글: 여는 따옴표가 맨 끝 글자여도 오류로 알리고 멈추지 않는다
        expectError("<select id=\"a\">select 1 from dual <isNotEmpty property=\"", "닫히지 않았습니다");

        // ---- $치환$ 이 이어져 있어도(ORDER BY $col$ $dir$) 쉼표 누락으로 보지 않는다
        IbatisFormatter.Result rs = new IbatisFormatter().format(
                "<select id=\"s\">select a, b from t order by $sortCol$ $sortDir$, a</select>");
        check("$\uce58\ud658$ \uc5f0\uc18d \ud5c8\uc6a9", !rs.hasErrors && rs.verified);
        // ---- MERGE 문 정렬 (동적 태그 포함)
        rs = new IbatisFormatter().format("<update id=\"m\">merge into t f using (select #a# a from dual) s on (f.a = s.a)"
                + " when matched then update set f.b = 1 <isNotEmpty property=\"c\" prepend=\",\">f.c = #c#</isNotEmpty></update>");
        check("MERGE \uc815\ub82c", !rs.hasErrors && rs.verified && rs.output.contains("    MERGE INTO T F\n    USING (SELECT #a# A")
                && rs.output.contains("     WHEN MATCHED THEN\n          UPDATE\n             SET F.B = 1"));
        // ---- CASE 중간에 태그가 끼어도 오류로 보지 않음 (문장 전체로 판단)
        rs = new IbatisFormatter().format("<select id=\"c\">select case when a = 1 then 'A' <isEqual property=\"t\" compareValue=\"2\">"
                + "when a = 2 then 'B'</isEqual> else 'C' end v from t</select>");
        check("CASE \uc911\uac04 \ud0dc\uadf8", !rs.hasErrors && rs.verified);
        // ---- SELECT 목록 끝 쉼표 뒤 태그, #b,jdbcType=NUMERIC#
        rs = new IbatisFormatter().format("<select id=\"d\">select a, <isNotEmpty property=\"b\">b,</isNotEmpty> c from t"
                + " where x = #x,jdbcType=NUMERIC#</select>");
        check("\ub05d \uc27c\ud45c\u00b7\uc778\ub77c\uc778 \ud30c\ub77c\ubbf8\ud130", !rs.hasErrors && rs.verified);
        // ---- 닫히지 않은 #바인드
        rs = new IbatisFormatter().format("<select id=\"e\">select a from t where x = #x</select>");
        check("\ub2eb\ud788\uc9c0 \uc54a\uc740 #\ubc14\uc778\ub4dc", rs.hasErrors);

        // ---- 문장 단위 정렬: WITH 안·UNION 갈래 중간의 동적 태그, include(페이징), SET 의 prepend
        String big = "<sqlMap><sql id=\"head\">select * from (</sql><sql id=\"tail\">) where rownum &lt;= 10</sql>"
                + "<select id=\"q\">\n<include refid=\"head\"/>\nwith b as (select x.a, x.b from od x where x.d = #d#"
                + " <isNotEmpty prepend=\"AND\" property=\"c\">x.c = #c#</isNotEmpty>) select b.a from b where b.b > 0"
                + " <isNotEmpty prepend=\"AND\" property=\"e\">b.a = #e#</isNotEmpty> union all select 1 from dual"
                + "\n<include refid=\"tail\"/>\n</select>"
                + "<update id=\"u\">update t <dynamic prepend=\"set\"><isNotNull prepend=\",\" property=\"a\">a = #a#</isNotNull>"
                + "<isNotNull prepend=\",\" property=\"b\">b = #b#</isNotNull></dynamic> where id = #id#</update></sqlMap>";
        rs = new IbatisFormatter().format(big);
        check("\ubb38\uc7a5 \ub2e8\uc704: \uac80\uc99d \ud1b5\uacfc", !rs.hasErrors && rs.verified);
        check("\ubb38\uc7a5 \ub2e8\uc704: WITH \uc548 \uc815\ub82c", rs.output.contains("             WHERE X.D = #d#\n"
                + "               <isNotEmpty prepend=\"AND\" property=\"c\">\n"
                + "                   X.C = #c#\n"));
        check("\ubb38\uc7a5 \ub2e8\uc704: SET \ud0dc\uadf8 \uc5f4 \ub9de\ucda4", rs.output.contains("        UPDATE T\n"
                + "           <dynamic prepend=\"set\">\n"
                + "               <isNotNull prepend=\",\" property=\"a\">\n"
                + "                   A = #a#\n"
                + "               </isNotNull>\n"
                + "               <isNotNull prepend=\",\" property=\"b\">\n"));
        if (!rs.output.contains("X.C = #c#")) {
            System.out.println(rs.output + rs.warnings);
        }

        // ---- 쿼리 하나만 붙여넣기: <sql> 정의가 없는 include 와 <select> 태그 없는 본문도 문장 전체 정렬
        rs = new IbatisFormatter().format("<select id=\"a\">select x from t where y = 1 <include refid=\"cond\"/>"
                + " <isNotEmpty prepend=\"AND\" property=\"z\">z = #z#</isNotEmpty> order by x</select>");
        check("\uc815\uc758 \uc5c6\ub294 include", rs.verified && rs.output.contains("     WHERE Y = 1\n       <include refid=\"cond\"/>\n")
                && rs.output.contains("     ORDER BY X\n"));
        rs = new IbatisFormatter().format("select x from t where y = 1\n<isNotEmpty prepend=\"AND\" property=\"z\">z = #z#</isNotEmpty>\ngroup by x");
        check("select \ud0dc\uadf8 \uc5c6\ub294 \ubcf8\ubb38", rs.verified && rs.output.equals("SELECT X\n  FROM T\n WHERE Y = 1\n"
                + "   <isNotEmpty prepend=\"AND\" property=\"z\">\n       Z = #z#\n   </isNotEmpty>\n GROUP BY X"));
        if (!rs.verified || !rs.output.startsWith("SELECT X")) {
            System.out.println(rs.output + rs.warnings);
        }

        // SELECT <include/> 는 SELECT 줄 끝에 붙고 뒤 목록·절 정렬이 유지된다
        r = new IbatisFormatter().format("<sql id=\"c\">a.x, a.y</sql><select id=\"s\">select <include refid=\"c\"/>, b.z"
                + " from t a join u b on b.k = a.k where a.q = 1</select>");
        check("include \uC904 \uC911\uAC04", r.verified && r.output.contains("    SELECT <include refid=\"c\"/>\n         , B.Z\n      FROM T A\n"));
        // CDATA 비교식이 앞 단어에 붙지 않는다
        r = new IbatisFormatter().format("<select id=\"s\">select * from (select a.x from t a) where rownum <![CDATA[<=]]> #n#</select>");
        check("CDATA \uB744\uC5B4\uC4F0\uAE30", r.verified && r.output.contains("     WHERE ROWNUM <![CDATA[ <= ]]> #n#\n"));
        // /* 주석 */ 다음 줄의 태그는 주석과 같은 열
        r = new IbatisFormatter().format("<select id=\"s\">select a.x from t a where 1=1\n /* memo */\n"
                + " <isNotEmpty prepend=\"and\" property=\"p\">a.y = #p#</isNotEmpty></select>");
        check("\uC8FC\uC11D \uB2E4\uC74C \uD0DC\uADF8 \uC5F4", r.verified && r.output.contains("       /* memo */\n       <isNotEmpty"));

        // 명세 설명 주석: 태그 안 마지막 조건의 설명이 닫는 태그 밖 빈 줄로 밀려나지 않는다
        SqlFormatter.Options so = new SqlFormatter.Options();
        so.spec = TableSpec.fromString("TB_ITEM,SH_CD,\ub9e4\uc7a5\ucf54\ub4dc\nTB_ITEM,CUST_NO,\uace0\uac1d\ubc88\ud638\n");
        r = new IbatisFormatter(new SqlFormatter(so)).format("<select id=\"s\">select a.item_no from tb_item a where a.cust_no = #c#"
                + " <isNotEmpty prepend=\"AND\" property=\"shCd\"> a.sh_cd = #shCd# </isNotEmpty></select>");
        check("\uba85\uc138 \uc124\uba85\uc740 \ud0dc\uadf8 \uc548 \uc870\uac74 \uc904 \ub05d\uc5d0", r.verified && r.output.contains("#shCd#  -- \ub9e4\uc7a5\ucf54\ub4dc\n       </isNotEmpty>"));
        if (!r.output.contains("#shCd#  -- \ub9e4\uc7a5\ucf54\ub4dc\n")) {
            System.out.println(r.output);
        }

        // SELECT 목록 중간의 XML 주석(<!-- -->)에서 문장이 나뉘지 않는다: 한 문장으로 정렬하고 명세 설명도 단다
        r = new IbatisFormatter(new SqlFormatter(so)).format("<select id=\"s\">select a.cust_no\n"
                + "<!-- , a.old_col -->\n , a.sh_cd from tb_item a where a.item_no = #n#</select>");
        check("XML \uc8fc\uc11d \ub080 SELECT \ud1b5\uc9f8 \uc815\ub82c", r.verified && r.output.contains("SELECT A.CUST_NO  -- \uace0\uac1d\ubc88\ud638\n")
                && r.output.contains("     , A.SH_CD    -- \ub9e4\uc7a5\ucf54\ub4dc\n") && r.output.contains("  FROM TB_ITEM A"));
        if (!r.verified || !r.output.contains("     , A.SH_CD    -- ")) {
            System.out.println(r.output);
        }

        // C42: iBatis 2 \uB294 isNull\u00B7isEmpty\u00B7isEqual \uB4F1\uC758 property \uB97C \uC0DD\uB7B5\uD560 \uC218 \uC788\uB2E4 (\uD30C\uB77C\uBBF8\uD130 \uAC1D\uCCB4 \uC790\uCCB4 \uAC80\uC0AC, \uC694\uAD6C\uC0AC\uD56D 4)
        r = new IbatisFormatter().format("<select id=\"selByNo\" parameterClass=\"string\" resultClass=\"hashmap\">\n"
                + "select a.item_no from tb_item a where a.use_yn = 'Y'\n"
                + "<isNotEmpty prepend=\"and\"> a.item_no = #value# </isNotEmpty>\n</select>");
        String c42 = "<select id=\"selByNo\" parameterClass=\"string\" resultClass=\"hashmap\">\n"
                + "    SELECT A.ITEM_NO\n      FROM TB_ITEM A\n     WHERE A.USE_YN  = 'Y'\n"
                + "       <isNotEmpty prepend=\"and\">\n           A.ITEM_NO = #value#\n       </isNotEmpty>\n</select>";
        check("C42 property \uC5C6\uB294 isNotEmpty \uC815\uB82C", !r.hasErrors && r.verified && c42.equals(r.output));
        if (!c42.equals(r.output)) {
            System.out.println("---- \uC2E4\uC81C:\n" + r.output + "\n" + r.issues);
        }
        r = new IbatisFormatter().format("<select id=\"s\" parameterClass=\"string\">select a.x from t a where 1=1"
                + " <isNull prepend=\"and\"> a.y is null </isNull>"
                + " <isEqual prepend=\"and\" compareValue=\"A\"> a.y = #value# </isEqual></select>");
        check("C42 property \uC5C6\uB294 isNull\u00B7isEqual \uC815\uB82C", !r.hasErrors && r.verified && r.output.contains("<isEqual prepend=\"and\" compareValue=\"A\">"));
        if (r.hasErrors) {
            System.out.println("   \uC2E4\uC81C: " + r.issues);
        }
        expectError("<select id=\"s\">select a.x from t a where 1=1 <isPropertyAvailable prepend=\"and\"> a.y = 1 </isPropertyAvailable></select>",
                "<isPropertyAvailable> \uC5D0 property \uC18D\uC131\uC774 \uD544\uC694");
        expectError("<select id=\"s\">select a.x from t a where 1=1 <isEqual prepend=\"and\"> a.y = 1 </isEqual></select>",
                "compareValue \uB610\uB294 compareProperty");
        r = new IbatisFormatter().format("<select id=\"s\" parameterClass=\"map\">select a.item_no from tb_item a\n<dynamic prepend=\"where\">\n"
                + "<iterate property=\"list\" open=\"a.item_no in (\" close=\")\" conjunction=\",\" removeFirstPrepend=\"iterate\">#list[]#</iterate>\n"
                + "</dynamic>\n</select>");
        check("C42 removeFirstPrepend=\"iterate\" \uD5C8\uC6A9", !r.hasErrors && r.verified && r.output.contains("removeFirstPrepend=\"iterate\""));
        if (r.hasErrors) {
            System.out.println("   \uC2E4\uC81C: " + r.issues);
        }

        // C57: \uB3D9\uC2DC\uC5D0 \uCC38\uC77C \uC218 \uC5C6\uB294 \uC9DD(isEqual/isNotEqual \uB4F1)\uC5D0 \uAC19\uC740 \uC808\uC774 \uB450 \uBC88 \uC788\uC73C\uBA74 \uC55E \uAC08\uB798\uB9CC \uB123\uC5B4 \uBB38\uC7A5 \uC804\uCCB4\uB97C \uC815\uB82C\uD558\uACE0,
        // \uB4A4 \uAC08\uB798\uB294 \uC55E \uAC08\uB798\uC640 \uAC19\uC740 \uC5F4\uC5D0 \uB454\uB2E4. \uADF8\uB798\uB3C4 \uD574\uC11D\uD558\uC9C0 \uBABB\uD55C \uAD6C\uAC04\uC740 \uC6D0\uBB38 \uADF8\uB300\uB85C + \uACBD\uACE0 (\uC694\uAD6C\uC0AC\uD56D 1-3\u00B7\uC124\uACC4 \uBC29\uCE68)
        String c57in = "<select id=\"selItemSum\" parameterClass=\"map\" resultClass=\"map\">\n"
                + "select t.item_no, t.tot_amt from (select a.item_no, sum(b.tr_amt) tot_amt\n"
                + "  from tb_item a, tb_tr b where a.item_no = b.item_no\n"
                + "<isNotEmpty prepend=\"and\" property=\"frDt\"> b.tr_dt &gt;= #frDt# </isNotEmpty>\n"
                + "group by a.item_no) t where t.tot_amt > 0\n";
        String c57 = "<select id=\"selItemSum\" parameterClass=\"map\" resultClass=\"map\">\n"
                + "    SELECT T.ITEM_NO\n"
                + "         , T.TOT_AMT\n"
                + "      FROM (SELECT A.ITEM_NO\n"
                + "                 , SUM(B.TR_AMT) TOT_AMT\n"
                + "              FROM TB_ITEM A\n"
                + "                 , TB_TR B\n"
                + "             WHERE A.ITEM_NO = B.ITEM_NO\n"
                + "               <isNotEmpty prepend=\"and\" property=\"frDt\">\n"
                + "                   B.TR_DT   &gt;= #frDt#\n"
                + "               </isNotEmpty>\n"
                + "             GROUP BY A.ITEM_NO) T\n"
                + "     WHERE T.TOT_AMT > 0\n"
                + "     <isEqual property=\"sortTp\" compareValue=\"1\">\n"
                + "         ORDER BY T.TOT_AMT DESC\n"
                + "     </isEqual>\n"
                + "     <isNotEqual property=\"sortTp\" compareValue=\"1\">\n"
                + "         ORDER BY T.ITEM_NO\n"
                + "     </isNotEqual>\n"
                + "</select>";
        r = new IbatisFormatter().format(c57in
                + "<isEqual property=\"sortTp\" compareValue=\"1\"> order by t.tot_amt desc </isEqual>\n"
                + "<isNotEqual property=\"sortTp\" compareValue=\"1\"> order by t.item_no </isNotEqual>\n</select>");
        check("C57 \uC11C\uBE0C\uCFFC\uB9AC + \uC591\uC790\uD0DD\uC77C ORDER BY \uC815\uB82C", r.verified && c57.equals(r.output)
                && IbatisFormatter.rawKeptCount(r.issues) == 0);
        if (!c57.equals(r.output)) {
            System.out.println("---- \uC2E4\uC81C:\n" + r.output + "\n" + r.issues);
        }
        check("C57 \uB2E4\uC2DC \uC815\uB82C\uD574\uB3C4 \uAC19\uC74C", c57.equals(new IbatisFormatter().format(c57).output));
        // \uC11C\uBE0C\uCFFC\uB9AC \uC5C6\uB294 FROM\u00B7ORDER BY \uC591\uC790\uD0DD\uC77C: \uB0B4\uC6A9 \uC5F4\uC740 \uADF8\uB300\uB85C, \uD0DC\uADF8 \uC904\uC774 \uBB38\uC7A5 \uC815\uB82C \uC5F4\uB85C
        String c57b = "<select id=\"selItem\" parameterClass=\"map\" resultClass=\"map\">\n"
                + "    SELECT A.ITEM_NO\n"
                + "         , A.STK_AMT\n"
                + "      <isEqual property=\"histYn\" compareValue=\"Y\">\n"
                + "          FROM TB_ITEM_HIST A\n"
                + "      </isEqual>\n"
                + "      <isNotEqual property=\"histYn\" compareValue=\"Y\">\n"
                + "          FROM TB_ITEM A\n"
                + "      </isNotEqual>\n"
                + "     WHERE A.USE_YN = 'Y'\n"
                + "     <isEqual property=\"sortTp\" compareValue=\"1\">\n"
                + "         ORDER BY A.STK_AMT DESC\n"
                + "     </isEqual>\n"
                + "     <isNotEqual property=\"sortTp\" compareValue=\"1\">\n"
                + "         ORDER BY A.ITEM_NO\n"
                + "     </isNotEqual>\n"
                + "</select>";
        r = new IbatisFormatter().format("<select id=\"selItem\" parameterClass=\"map\" resultClass=\"map\">\nselect a.item_no, a.stk_amt\n"
                + "<isEqual property=\"histYn\" compareValue=\"Y\"> from tb_item_hist a </isEqual>\n"
                + "<isNotEqual property=\"histYn\" compareValue=\"Y\"> from tb_item a </isNotEqual>\nwhere a.use_yn = 'Y'\n"
                + "<isEqual property=\"sortTp\" compareValue=\"1\"> order by a.stk_amt desc </isEqual>\n"
                + "<isNotEqual property=\"sortTp\" compareValue=\"1\"> order by a.item_no </isNotEqual>\n</select>");
        check("C57 FROM\u00B7ORDER BY \uC591\uC790\uD0DD\uC77C \uD0DC\uADF8 \uC5F4", r.verified && c57b.equals(r.output));
        if (!c57b.equals(r.output)) {
            System.out.println("---- \uC2E4\uC81C:\n" + r.output);
        }
        // \uAC12 \uC790\uB9AC isNotEmpty/isEmpty \uC9DD: \uB458 \uB2E4 \uB123\uC73C\uBA74 '#m# 0' \uC774 \uB418\uC5B4 \uC2E4\uD328\uD558\uB358 \uAC83 \u2192 \uBB38\uC7A5 \uC815\uB82C + \uAC80\uC99D \uD1B5\uACFC
        r = new IbatisFormatter().format("<select id=\"y\">select t.amt from (select v.amt from tb_v v where v.use_yn = 'Y') t"
                + " where t.amt &gt; <isNotEmpty property=\"m\">#m#</isNotEmpty><isEmpty property=\"m\">0</isEmpty></select>");
        check("C57 \uAC12 \uC790\uB9AC isNotEmpty\u00B7isEmpty \uC9DD", r.verified && r.output.contains("     WHERE T.AMT &gt;\n")
                && r.output.contains("         <isEmpty property=\"m\">\n             0\n         </isEmpty>"));
        // \uC9DD\uC774 \uC544\uB2CC \uB450 \uD0DC\uADF8\uC5D0 ORDER BY \uAC00 \uD558\uB098\uC529: \uC5EC\uC804\uD788 \uC6D0\uBB38 \uADF8\uB300\uB85C\uC9C0\uB9CC \uACBD\uACE0\uB85C \uC54C\uB9B0\uB2E4
        r = new IbatisFormatter().format(c57in
                + "<isNotEmpty property=\"sortAmt\"> order by t.tot_amt desc </isNotEmpty>\n"
                + "<isNotEmpty property=\"sortNo\"> order by t.item_no </isNotEmpty>\n</select>");
        check("C57 \uC6D0\uBB38 \uADF8\uB300\uB85C \uB454 \uAD6C\uAC04 \uACBD\uACE0", !r.hasErrors && r.verified
                && r.output.contains("    select t.item_no, t.tot_amt from (") && IbatisFormatter.rawKeptCount(r.issues) == 2
                && r.issues.get(0).line == 2);
        if (IbatisFormatter.rawKeptCount(r.issues) != 2) {
            System.out.println("   \uC2E4\uC81C: " + r.issues);
        }

        // 명세 설명 구분: iBatis 도 <select> 안 SQL 첫 줄 위에 별칭표, ON 조건은 "조인:"
        SqlFormatter.Options sso = new SqlFormatter.Options();
        sso.aliasHeader = true;
        sso.spec = TableSpec.fromString("TB_ORDER,,주문\nTB_ORDER,ORDER_NO,주문번호\nTB_CUST,,고객\nTB_CUST,CUST_NO,고객번호\nTB_CUST,GRADE_CD,등급코드\n");
        r = new IbatisFormatter(new SqlFormatter(sso)).format("<select id=\"q\">select o.order_no from tb_order o join tb_cust c on c.cust_no = o.cust_no"
                + " <isNotEmpty prepend=\"and\" property=\"g\">c.grade_cd = #g#</isNotEmpty></select>");
        check("iBatis 별칭표·조인:", r.verified && r.output.contains("<select id=\"q\">\n    -- 테이블: O=주문, C=고객\n    SELECT O.ORDER_NO")
                && r.output.contains("-- 조인: 고객번호") && r.output.contains("FROM TB_ORDER O") && r.output.contains("-- [테이블] 고객"));
        if (!r.output.contains("    -- 테이블: O=주문, C=고객\n")) {
            System.out.println(r.output);
        }

        // 분기마다 다른 SELECT 를 쓰는 경우·<sql> 조각에는 별칭표를 붙이지 않는다
        sso.spec = TableSpec.fromString("TB_ORDER,,주문\nTB_ORDER,ORDER_NO,주문번호\nTB_CUST,,고객\nTB_CUST,CUST_NO,고객번호\n");
        r = new IbatisFormatter(new SqlFormatter(sso)).format("<select id=\"c\"><isNotEmpty property=\"x\">select o.order_no from tb_order o</isNotEmpty>\n"
                + "<isEmpty property=\"x\">select c.cust_no from tb_cust c</isEmpty></select>\n<sql id=\"s\">select a.order_no from tb_order a</sql>");
        check("분기 SELECT·sql 조각에는 별칭표 없음", r.verified && !r.output.contains("-- 테이블:") && r.output.contains("-- [테이블] 고객"));
        if (r.output.contains("-- 테이블:")) {
            System.out.println(r.output);
        }

        // WITH 안 동적 태그의 CDATA 뒤 주석·명세 설명: 두 번 정렬해도 같고, 닫는 괄호는 WITH 열에
        SqlFormatter.Options wo = new SqlFormatter.Options();
        wo.spec = TableSpec.fromString("TB_ORDER,,주문\nTB_ORDER,ORDER_NO,주문번호\nTB_ORDER,ORDER_DT,주문일자\n");
        String[] withCdata = {
            "<select id=\"w\">with base as (\n select order_no from tb_order\n <dynamic prepend=\"where\">\n"
                + "  <isNotEmpty property=\"f\" prepend=\"and\"><![CDATA[ order_dt >= #f# ]]></isNotEmpty>\n"
                + "  <isNotEmpty property=\"t\" prepend=\"and\"><![CDATA[ order_dt < #t# ]]></isNotEmpty>\n </dynamic>\n)\nselect order_no from base\n</select>",
            "<select id=\"w\">with base as (\n select order_no from tb_order\n <dynamic prepend=\"where\">\n"
                + "  <isNotEmpty property=\"f\" prepend=\"and\"><![CDATA[ order_dt >= #f# ]]> -- 메모\n  </isNotEmpty>\n </dynamic>\n)\nselect order_no from base\n</select>"};
        for (int k = 0; k < withCdata.length; k++) {
            for (int sp = 0; sp < 2; sp++) {
                SqlFormatter wf = new SqlFormatter(sp == 0 ? new SqlFormatter.Options() : wo);
                IbatisFormatter.Result w1 = new IbatisFormatter(wf).format(withCdata[k]);
                IbatisFormatter.Result w2 = new IbatisFormatter(wf).format(w1.output);
                boolean ok = w1.verified && w1.output.equals(w2.output) && w1.output.contains("\n    )\n")
                        && (k == 0 || w1.output.contains("]]>  -- 메모\n"));
                check("WITH 안 CDATA 다시 정렬 같음 #" + k + (sp == 0 ? "" : " (명세)"), ok);
                if (!ok) {
                    System.out.println(w1.output + "\n-----\n" + w2.output);
                }
            }
        }

        // SQL 블록 주석이 CDATA·XML 주석을 건너 닫히는 경우: iBatis 가 보내는 SQL 에서는 닫힌 주석이므로 오류가 아니다
        String spanned = "<select id=\"q\">SELECT O.ORDER_NO FROM TB_ORDER O WHERE O.ORDER_DT >= #fromDt#\n"
                + "/*  AND (SELECT COUNT(H.CUST_NO) FROM TB_SEND_HIS H\n"
                + "      WHERE H.SEND_RSLT <![CDATA[ <> ]]> 1\n"
                + "      <!-- AND H.SEND_TIME = SYSDATE -->\n"
                + "      ) <![CDATA[ < ]]> 6\n*/\n"
                + "<isNotEmpty property=\"cnt\"> AND O.SEND_CNT <![CDATA[ >= ]]> #cnt# </isNotEmpty></select>";
        IbatisFormatter.Result sp = new IbatisFormatter().format(spanned);
        String spBody = spanned.substring(spanned.indexOf("/*"), spanned.indexOf("*/") + 2);
        check("주석이 CDATA·XML 주석을 건너 닫힘: 오류 아님, 주석 원문 그대로", !sp.hasErrors && sp.verified && sp.output.contains(spBody));
        if (sp.hasErrors || !sp.output.contains(spBody)) {
            System.out.println("   실제: " + sp.issues + "\n" + sp.output);
        }
        // 주석 사이에 열고 닫힘이 맞는 태그가 껴도 */ 가 태그 밖이면 늘 닫힌 주석: 오류 아님, 태그까지 원문 그대로
        String tagged = "<select id=\"q\">SELECT A FROM T /* x <isNotEmpty property=\"a\"> AND B = #a# </isNotEmpty>\n<isEqual property=\"b\" compareValue=\"Y\"/> */</select>";
        IbatisFormatter.Result tg = new IbatisFormatter().format(tagged);
        check("주석 안의 태그: 오류 아님, 원문 그대로", !tg.hasErrors && tg.verified
                && tg.output.contains(tagged.substring(tagged.indexOf("/*"), tagged.indexOf("*/") + 2)));
        // */ 가 태그 안에 있으면 조건에 따라 주석이 안 닫히므로 오류
        expectError("<select id=\"q\">SELECT A FROM T /* x <isNotEmpty property=\"a\"> AND B = 1 */ </isNotEmpty></select>", "블록 주석");
        // 문장 태그가 먼저 닫히면 오류
        expectError("<select id=\"q\">SELECT A FROM T /* x </select><select id=\"r\">SELECT 1 FROM DUAL */</select>", "블록 주석");
        // 문자열 안의 /*, 줄 주석 안의 /* 는 주석 시작이 아니다
        expectNoErr("<select id=\"q\">SELECT A FROM T WHERE B = '/*' AND C <![CDATA[ < ]]> 1 AND D = '*/'</select>");
        expectNoErr("<select id=\"q\">SELECT A FROM T -- 메모 /*\nWHERE C <![CDATA[ < ]]> 1 -- */\n</select>");

        // 주석을 위 줄로(hoistComments): 인라인 뷰를 닫는 줄 끝 주석(") V -- 뒤")은 안쪽 주석보다 앞으로 올리지 않는다.
        // 문장 전체 정렬(renderStatementText)에 주석 자리표가 없어 위로 올리고, 주석 순서 검증에 떨어져 원문 그대로 두던 문제
        {
            boolean hoist0 = SqlFormatter.defaultHoistComments;
            try {
                SqlFormatter.defaultHoistComments = true;
                String iv = "<select id=\"iv\">\nSELECT V.X\nFROM  (SELECT A.X AS X    -- 하나\n             , A.NM AS Y          -- 둘\n"
                        + "       FROM   TA A\n       GROUP BY A.X, A.NM) V      -- 뒤\n</select>";
                IbatisFormatter.Result rv = new IbatisFormatter().format(iv);
                boolean raw = IbatisFormatter.rawKeptCount(rv.issues) > 0;
                check("주석 위로: 인라인 뷰 닫는 줄 끝 주석은 그 자리 (원문 그대로 두지 않음)", !rv.hasErrors && !raw
                        && rv.output.contains(") V  -- 뒤") && rv.output.indexOf("-- 하나") < rv.output.indexOf("-- 뒤"));
                if (raw || !rv.output.contains(") V  -- 뒤")) {
                    System.out.println("   실제:\n" + rv.output + "\n   " + rv.issues);
                }
            } finally {
                SqlFormatter.defaultHoistComments = hoist0;
            }
        }
        System.out.println("IbatisTest: \uC131\uACF5 " + pass + " / \uC2E4\uD328 " + fail);
        if (fail > 0) {
            System.exit(1);
        }
    }

    /** 태그 짝 불일치는 닫히지 않은 여는 태그 자리를 대표 위치로, 어긋난 닫는 태그 위치는 문구 안에 */
    static void tagMismatchAtOpenTag() {
        String xml = "<select id=\"a\">\n select 1 from dual\n <isNotEmpty property=\"x\">\n and 1=1\n</select>";
        IbatisFormatter.Result r = new IbatisFormatter().format(xml);
        boolean ok = false;
        for (SqlTokenizer.Issue i : r.issues) {
            if (!i.warning && i.message.contains("태그 짝 불일치") && i.line == 3 && i.col == 2
                    && i.message.contains("(Line 5, Column 1)")) {
                ok = true;
            }
        }
        check("태그 짝 불일치: 여는 태그 위치·닫는 태그 위치", ok);
        if (!ok) {
            System.out.println("   실제: " + r.issues);
        }
    }

    /** 오류가 정확히 하나이고 그 문구에 part 가 들어 있는지 */
    static void expectOnly(String xml, String part) {
        IbatisFormatter.Result r = new IbatisFormatter().format(xml);
        int n = 0;
        boolean ok = false;
        for (SqlTokenizer.Issue i : r.issues) {
            if (!i.warning) {
                n++;
                ok |= i.message.contains(part);
            }
        }
        check("오류 하나만: " + part, ok && n == 1);
        if (!(ok && n == 1)) {
            System.out.println("   실제: " + r.issues);
        }
    }

    static void expectNoErr(String xml) {
        IbatisFormatter.Result r = new IbatisFormatter().format(xml);
        check("오류 아님: " + xml, !r.hasErrors);
        if (r.hasErrors) {
            System.out.println("   실제: " + r.issues);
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
