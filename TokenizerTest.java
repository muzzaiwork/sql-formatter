import java.util.List;

/**
 * 1단계 Tokenizer 테스트 (JUnit 없이 main 으로 실행)
 * 컴파일: javac -encoding UTF-8 SqlTokenizer.java TokenizerTest.java
 * 실행  : java TokenizerTest
 */
public class TokenizerTest {

    static int pass = 0, fail = 0;

    public static void main(String[] args) {
        // 1. 기본 토큰 분리
        expect("select a.emp_id,'it''s' from emp where x>=1",
                "WORD[select] WORD[a] DOT[.] WORD[emp_id] COMMA[,] STRING['it''s'] WORD[from] WORD[emp] WORD[where] WORD[x] OPERATOR[>=] NUMBER[1]");
        // 2. 주석과 힌트
        expect("select /*+ index(a) */ a -- \uC8FC\uC11D\n/* \uBE14\uB85D */ from t",
                "WORD[select] HINT[/*+ index(a) */] WORD[a] LINE_COMMENT[-- \uC8FC\uC11D] BLOCK_COMMENT[/* \uBE14\uB85D */] WORD[from] WORD[t]");
        // 3. 바인드 변수 3종
        expect("where a = :v1 and b = #empNm# and c = $col$ and d = #list[]#",
                "WORD[where] WORD[a] OPERATOR[=] BIND[:v1] WORD[and] WORD[b] OPERATOR[=] BIND[#empNm#] WORD[and] WORD[c] OPERATOR[=] BIND[$col$] WORD[and] WORD[d] OPERATOR[=] BIND[#list[]#]");
        // 4. 아우터 조인 (+), 괄호 안 공백 허용
        expect("a.x = b.x( + )", "WORD[a] DOT[.] WORD[x] OPERATOR[=] WORD[b] DOT[.] WORD[x] OUTER_JOIN[(+)]");
        // 5. XML 엔티티 연산자 (iBatis)
        expect("a &lt;= b and c &lt;&gt; d", "WORD[a] OPERATOR[&lt;=] WORD[b] WORD[and] WORD[c] OPERATOR[&lt;&gt;] WORD[d]");
        // 6. q-quote 문자열, 숫자
        expect("q'[it's]' 1.5e3 .5", "STRING[q'[it's]'] NUMBER[1.5e3] NUMBER[.5]");
        // 7. V$ 뷰, # 포함 식별자
        expect("select * from v$session", "WORD[select] OPERATOR[*] WORD[from] WORD[v$session]");

        // 8. 닫히지 않은 따옴표 → 오류 위치
        SqlTokenizer tz = new SqlTokenizer("select a\n  from t where b = 'abc");
        tz.run();
        check("\uB2EB\uD788\uC9C0 \uC54A\uC740 \uB530\uC634\uD45C \uAC10\uC9C0", tz.getIssues().size() == 1
                && tz.getIssues().get(0).line == 2 && tz.getIssues().get(0).col == 20);

        // 9. 닫히지 않은 블록 주석
        tz = new SqlTokenizer("select /* abc from t");
        tz.run();
        check("\uB2EB\uD788\uC9C0 \uC54A\uC740 \uBE14\uB85D \uC8FC\uC11D \uAC10\uC9C0", tz.getIssues().size() == 1 && tz.getIssues().get(0).col == 8);

        // 9-1. 한 줄 안에서 따옴표 하나가 빠지면, SQL 조건처럼 보이는 문자열 시작을 경고로 짚어 준다
        tz = new SqlTokenizer("select a from t where a.dt >= '20260101 and a.dt < '20260201'");
        tz.run();
        boolean hint = false;
        for (SqlTokenizer.Issue i : tz.getIssues()) {
            hint |= i.warning && i.col == 31 && i.message.contains("SQL 조건처럼");
        }
        check("한 줄 따옴표 누락 원인 위치", hint);
        tz = new SqlTokenizer("select 'a and b = c' x from t");
        tz.run();
        check("닫힌 문자열은 경고 없음", tz.getIssues().isEmpty());

        // 10. 공백만 다른 두 SQL 은 비교 결과가 같아야 한다
        String a = "select a.x,b.y from t a ,u b where a.x=b.x";
        String b = "SELECT A.X\n     , B.Y\n  FROM T A\n     , U B\n WHERE A.X = B.X";
        check("\uACF5\uBC31 \uBB34\uC2DC \uBE44\uAD50(\uAC19\uC74C)", SqlTokenizer.verifySame(SqlTokenizer.tokenize(a), SqlTokenizer.tokenize(b)) == null);
        // 11. 문자열 대소문자가 바뀌면 다르다고 판단해야 한다
        check("\uBB38\uC790\uC5F4 \uBCC0\uACBD \uAC10\uC9C0", SqlTokenizer.verifySame(SqlTokenizer.tokenize("x = 'y'"),
                SqlTokenizer.tokenize("X = 'Y'")) != null);
        // 12. 바인드 변수 대소문자 변경 감지
        check("\uBC14\uC778\uB4DC \uBCC0\uC218 \uBCC0\uACBD \uAC10\uC9C0", SqlTokenizer.verifySame(SqlTokenizer.tokenize("x = #empNm#"),
                SqlTokenizer.tokenize("X = #EMPNM#")) != null);

        System.out.println("TokenizerTest: \uC131\uACF5 " + pass + " / \uC2E4\uD328 " + fail);
        if (fail > 0) {
            System.exit(1);
        }
    }

    static void expect(String sql, String expected) {
        List<SqlTokenizer.Token> toks = SqlTokenizer.tokenize(sql);
        StringBuilder sb = new StringBuilder();
        for (SqlTokenizer.Token t : toks) {
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(t.type).append('[').append(t.text).append(']');
        }
        check(sql, sb.toString().equals(expected));
        if (!sb.toString().equals(expected)) {
            System.out.println("   \uAE30\uB300: " + expected);
            System.out.println("   \uC2E4\uC81C: " + sb);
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
