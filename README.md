# Oracle SQL 포매터 (JDK 1.8 / 표준 API 전용)

외부 라이브러리 없이 `javac` 로 바로 컴파일되는 Oracle SQL / iBatis 쿼리 포매터입니다.
정렬, 오류 감지, 테이블 명세 주석, 컬럼 추적(Lineage), 포매팅 전후 동일성 검증을 지원합니다.

## 먼저 알아 둘 한계와 대안

표준 API만으로 직접 만든 파서라서 아래 부분은 정확도에 한계가 있습니다. 숨기지 않고 먼저 적어 둡니다.

| 구분 | 한계 | 대안 / 현재 동작 |
|---|---|---|
| 파서 범위 | SELECT(WITH, UNION/MINUS 포함), INSERT(INSERT ALL/FIRST 포함), UPDATE, DELETE, MERGE 의 구조를 해석합니다. PL/SQL 블록, DDL(CREATE/ALTER 등), WITH 절 안의 PL/SQL 함수 선언은 해석하지 않습니다. | 해당 문장은 **원문 그대로** 두고 `[경고]` 를 출력합니다. |
| 특수 절 | PIVOT, MODEL, MATCH_RECOGNIZE 등은 구조를 해석하지 않습니다. | 토큰은 그대로 두고 한 줄로 이어 씁니다. 토큰 비교 검증은 통과합니다. |
| 오류 감지 | Oracle 문법 전체를 검증하는 것이 아니라 규칙 기반 정적 검사입니다. 예를 들어 `SELECT A B FROM T` 의 B 는 별칭으로 보므로 오류가 아닙니다. 쉼표 누락은 "값 두 개가 연산자 없이 나란히 있는 경우"만 잡습니다. | 최종 확인은 개발 DB 에서 `EXPLAIN PLAN` 등으로 하는 것을 권장합니다. |
| 120자 규칙 | 함수 인자와 괄호 목록(IN 목록 등)에만 적용합니다. 아주 긴 `\|\|` 연결식이나 산술식 하나는 줄바꿈하지 않습니다. | 필요하면 `SqlFormatter.Options.maxWidth` 로 기준을 바꿀 수 있습니다. |
| 정렬 폭 | 열 위치를 글자 수로 계산합니다. 한글 같은 전각 문자는 화면에서 2칸이라 정렬이 살짝 어긋나 보일 수 있습니다. | 식별자·별칭은 영문을 쓰면 정확합니다. |
| 가공 로직 설명 | NVL, NVL2, DECODE, CASE, 집계·분석 함수, 주요 문자/날짜 함수에 대한 **템플릿 문장**입니다. "2026년 급여가 없는 사원은…" 같은 업무 의미는 만들 수 없습니다. | 테이블 명세를 주면 `급여(SAL)` 처럼 컬럼 설명을 넣어 줍니다. 명세가 없으면 `SAL` 로만 표시합니다. |
| 컬럼 추적 | SELECT `*`, 별칭 없이 쓴 컬럼(테이블이 여럿일 때), ORDER BY 의 별칭 참조, LATERAL, PIVOT/MODEL 결과 컬럼은 추측하지 않습니다. | `확인 불가` 로 표시합니다. 명세를 주면 SELECT `*` 와 소속 불명 컬럼을 명세로 확인합니다. |
| iBatis 동적 SQL | 추적은 "모든 동적 조건이 참(태그 내용이 모두 포함)"이라고 가정합니다. iterate 내용은 한 번만 넣습니다. | 추적 결과 맨 위에 이 가정을 표시합니다. |
| iBatis 태그 인식 | 표준 XML 파서를 쓰지 않고, 알려진 iBatis/MyBatis 태그 이름만 태그로 인식합니다. SQL 안에 `a <select` 처럼 태그 이름이 바로 붙은 비교식이 있으면 오인할 수 있습니다. | 비교식은 `&lt;` 나 CDATA 로 쓰는 것을 권장합니다. |
| iBatis 정렬 | `<select>/<insert>/<update>/<delete>` 문장은 태그를 자리 표식으로 바꿔 **문장 전체를 한 번에** 정렬한 뒤 태그를 되돌립니다(WITH 안·WHERE 중간·서브쿼리 안의 동적 태그도 문맥대로 들여씀). 문장 전체를 해석할 수 없으면(문장 중간에서 끝나는 `<sql>` 조각 등) 태그 사이 조각별로 정렬하고, 그래도 안 되면 원문을 두고 들여쓰기만 맞춥니다. | 문장마다, 그리고 문서 전체를 다시 읽어 태그·속성·토큰·주석이 원본과 같은지 검증하고, 다르면 이전 방식으로 돌아갑니다. |
| 동일성 검증 | 코드 토큰은 순서까지 같아야 하지만, 주석은 내용과 순서만 비교합니다. 콤마 뒤 주석(`A, -- 설명`)을 콤마 앞 스타일로 바꾸면 주석이 쉼표 앞으로 옮겨지기 때문입니다. | 주석 내용이 바뀌거나 빠지면 원본을 돌려주고 경고합니다. |
| 기타 | 바인드 변수 `:var` 는 대소문자를 그대로 둡니다. SQL*Plus 의 `/` 구분자는 줄에 `/` 하나만 있을 때 문장 끝으로 봅니다(iBatis 안에서는 나눗셈). FROM 이 없는 SELECT 는 오류로 봅니다(Oracle 23ai 이전 기준). | |

## 파일 구성 (단계별로 따로 컴파일·테스트 가능)

| 단계 | 파일 | 역할 | 함께 컴파일할 파일 |
|---|---|---|---|
| 1 | `SqlTokenizer.java` | 토큰 분리, 따옴표·주석 미닫힘 감지, 전후 토큰 비교 | (단독) |
| 2 | `SqlParser.java` | 재귀 하향 파서(AST), 괄호·쉼표·절 순서·FROM 누락 등 오류 감지 | 1 |
| 3 | `TableSpec.java`, `SqlFormatter.java` | 정렬, 명세 주석, 동일성 검증 | 1, 2 |
| 4 | `SqlLineage.java` | 컬럼 추적 | 1, 2, 3 |
| 5 | `SqlAnalyzer.java` | 구조 개요(블록 트리)·조인 요약표·조인 위험 감지 | 1, 2, 3 |
| - | `IbatisFormatter.java` | iBatis 태그 파서, 태그 검증, 태그 안 SQL 정렬 | 1, 2, 3 |
| - | `SqlFormatterGui.java`, `SpecEditor.java` | 화면(입력·로그·결과 창), 테이블 명세 편집기(테이블 선등록·여러 줄 붙여넣기·쿼리에서 가져오기) | 전부 |
| - | `SqlFormatterMain.java` | 처리 순서 전체(판별 → 오류 → 정렬 → 주석 → 추적 → 검증) + 명령행 | 전부 |
| 테스트 | `TokenizerTest`, `ParserTest`, `FormatterTest`, `LineageTest`, `IbatisTest`, `MainTest`, `SpecEditorTest`, `AnalyzerTest`, `FuzzTest`, `StressTest` | JUnit 없이 main 으로 기대값 비교. `StressTest` 는 `sample/stress_cases.txt` 의 여러 유형 쿼리(235건)와 태그를 무작위로 끼운 iBatis 입력을 돌려 오탐·검증 실패·재정렬 불일치를 확인 | 위 표 참고 |

모든 클래스는 기본 패키지(default package)라서 원하는 패키지로 옮길 때 `package` 선언만 추가하면 됩니다.

## 빌드와 테스트

```sh
# 리눅스/맥
./build.sh

# 윈도우 (콘솔 한글이 깨지면 먼저 chcp 65001)
build.bat

# 직접 하려면
mkdir classes
javac -encoding UTF-8 -d classes *.java
java -Dfile.encoding=UTF-8 -cp classes FormatterTest

# 단계별 예: 1단계만
javac -encoding UTF-8 -d classes SqlTokenizer.java TokenizerTest.java
java -cp classes TokenizerTest
```

실무에서 문제가 된 쿼리는 `sample/stress_cases.txt` 끝에 `@@@ 이름 ok`(또는 `err`) 줄과 함께 붙여 두면, 이후 `StressTest` 가 같은 문제가 다시 생기지 않는지 확인해 줍니다.

소스에 한글 주석이 있으므로 `-encoding UTF-8` 은 꼭 넣어 주세요. (제공한 `build.sh`/`build.bat` 에는 이미 들어 있습니다.)

## 인코딩 안내 (Eclipse / MS949 환경)

- 소스 파일은 **UTF-8** 로 저장돼 있습니다.
- **한글 문자열은 모두 `\uXXXX` 유니코드 이스케이프로 넣어** 두었습니다. 그래서 어떤 인코딩으로 컴파일하든 프로그램이 출력하는 한글(오류 메시지, '성공'/'실패' 등)은 깨지지 않습니다.
- `s.charAt(0) == 0xFEFF` 처럼 **비ASCII 문자 리터럴을 쓰지 않습니다.** 예전에 BOM 문자가 char 리터럴 안에 들어 있어 MS949 로 열면 "Invalid character constant" 오류가 났는데, 이를 없앴습니다.
- 남은 비ASCII는 **주석의 한글**뿐입니다. 주석은 컴파일에는 영향을 주지 않지만, 편집기에서 읽으려면 인코딩을 UTF-8 로 맞춰야 합니다.
  - Eclipse: `Window > Preferences > General > Workspace > Text file encoding` 을 **UTF-8** 로, 또는 프로젝트 `Properties > Resource > Text file encoding` 을 UTF-8 로 설정하세요.
  - 명령행 컴파일은 `build.sh`/`build.bat`(또는 `javac -encoding UTF-8`)을 쓰면 됩니다. 인코딩 옵션 없이 `javac` 만 쓰고 OS 기본값이 MS949 이면 주석의 한글에서 오류가 날 수 있으니, 꼭 `-encoding UTF-8` 을 넣어 주세요.

## 실행 방식 두 가지

### 1) 텍스트 붙여넣기 창 (GUI, 추천)

> 화면별 사용법과 예시(스크린샷 포함): [docs/GUI_GUIDE.md](docs/GUI_GUIDE.md)

쿼리를 붙여넣고 버튼을 누르면 바로 결과를 보여 줍니다. JDK 1.8 Swing(표준 API)만 쓰고 폐쇄망에서 동작합니다.

```sh
java -Dfile.encoding=UTF-8 -cp classes SqlFormatterGui
```

위쪽 칸에 SQL 또는 iBatis XML 을 붙여넣고 **변환**(또는 Ctrl+Enter)을 누르면 아래 칸에 결과가 나옵니다.
추적 컬럼(쉼표로 여러 개)과 명세 파일을 함께 지정할 수 있고, **결과 복사** 버튼으로 결과를 클립보드에 담습니다.

**테이블 명세 편집** 버튼을 누르면 명세 편집 창이 열립니다.
- 왼쪽에 테이블을 먼저 등록하고, 오른쪽에서 선택한 테이블의 컬럼 명세(컬럼·설명)를 적습니다.
- 엑셀·명세서·텍스트에서 **여러 줄을 복사해 Ctrl+V** 하면 붙여넣기 창이 열립니다. 탭·쉼표·공백 구분을 알아서 나누고, 컬럼명 열과 설명 열(예: `No / 컬럼ID / 컬럼명 / 타입` 이면 2열·3열)과 제목줄을 추측해 미리보기로 보여 줍니다. 추측이 틀리면 열을 바꾸고 **적용**(Enter)을 누르면 됩니다.
- 붙여넣은 내용에 테이블명 열이 있거나 `EMP.EMP_ID 사원ID` 처럼 적혀 있으면 테이블도 자동으로 등록합니다.
- **쿼리에서 가져오기** 는 입력 칸의 SQL 에서 테이블과 그 테이블에 쓰인 컬럼을 찾아 설명이 빈 채로 미리 등록합니다. 설명 칸만 채우면 됩니다.
- 이미 있는 컬럼을 다시 넣으면 새로 만들지 않고 설명만 바꿉니다. 빈 설명으로 기존 설명을 지우지 않습니다.
- 내용은 `~/.sqlformatter-spec.tsv` 에 저장돼 프로그램을 닫아도 유지됩니다. 설명이 빈 항목은 주석에 쓰지 않습니다.

### 2) 콘솔 (CLI)

```sh
java -Dfile.encoding=UTF-8 -cp classes SqlFormatterMain [-spec 명세.csv] [-trace 컬럼]... [-analyze] [-encoding UTF-8] [-o 결과파일] [SQL파일]
```

파일 없이 실행하면 표준 입력에서 읽으므로, 터미널에 쿼리를 붙여넣고 Ctrl+D(윈도우는 Ctrl+Z 후 Enter)로 변환할 수 있습니다.

- SQL 파일을 주지 않으면 표준 입력에서 읽습니다.
- `-trace` 는 여러 번 줄 수 있습니다. `X.SAL_GRADE` 처럼 별칭을 붙여도 됩니다.
- 추적 결과 끝의 **영향 요소만 남긴 쿼리(축약)** 는 추적 컬럼 값과 행(건수)에 영향을 주는 FROM/JOIN/WHERE/GROUP BY 와 WITH·인라인 뷰 구조를 유지한 채, 쓰이지 않는 컬럼·WITH 항목과 최종 ORDER BY 만 뺀 완결된 쿼리입니다. iBatis 바인드(`#이름#`, `$이름$`)와 `&lt;` 같은 표기는 입력 그대로 둡니다. DISTINCT·UNION(중복 제거)·FETCH 처럼 컬럼을 줄이면 결과가 바뀔 수 있는 경우에는 결과 컬럼을 그대로 두고 쿼리 위 주석으로 이유를 밝힙니다. GUI 에서는 추적 컬럼을 넣으면 결과 창에 이 쿼리가 나옵니다.
  - iBatis 는 동적 태그를 모두 참으로 펼쳐 추적하되, 동시에 참일 수 없는 태그(`isEmpty`/`isNotEmpty`, `isNull`/`isNotNull`, 같은 property 를 다른 값과 비교하는 `isEqual` 여러 개)는 한쪽만 넣어 축약 쿼리가 깨지지 않게 합니다.
  - `INSERT INTO t (a, b, c) SELECT ...` 는 INSERT 컬럼 이름(예: `c`)으로 추적할 수 있습니다. SELECT 의 같은 위치 항목과 짝지어 SELECT 부분만 남깁니다.
  - 인라인 뷰가 `X.*` 로 안쪽 컬럼을 꺼내도 바깥에서 이름으로만 쓰이면 안 쓰이는 컬럼을 뺍니다. 위치로 쓰이는 경우(`IN (SELECT * ...)`, UNION 갈래, DISTINCT)는 그대로 둡니다.
  - 컬럼 자리에 `$치환$` 이 있으면(예: `ORDER BY $sortCol$`) 어느 컬럼을 가리킬지 몰라 인라인 뷰·WITH 컬럼을 줄이지 않고 주석으로 알립니다. `FROM tb_log_$ym$` 처럼 테이블 이름 자리의 `$치환$` 은 상관없습니다.
- `-analyze` 를 주면 끝에 **[구조·조인 분석]** 을 붙입니다: 블록 트리(포매팅 결과의 행 번호 포함), 블록별 조인 요약표, 조인 위험(카테시안 곱 의심, (+) 누락, LEFT JOIN 을 WHERE 에서 걸러 INNER 가 되는 경우, ON 에 조인 대상 컬럼 없음). 자세한 규칙은 [GUI 설명서 6장](docs/GUI_GUIDE.md#6-구조조인-분석).
- 오류가 있으면 종료 코드 2 로 끝납니다.

```sh
java -Dfile.encoding=UTF-8 -cp classes SqlFormatterMain sample/example1.sql
java -Dfile.encoding=UTF-8 -cp classes SqlFormatterMain -trace sal_grade sample/example2.sql
java -Dfile.encoding=UTF-8 -cp classes SqlFormatterMain -spec sample/spec.csv sample/example1.sql
java -Dfile.encoding=UTF-8 -cp classes SqlFormatterMain -trace sal sample/ibatis_sample.xml
```

자바 코드에서 쓰려면:

```java
SqlFormatterMain.Report rep = SqlFormatterMain.process(sql, spec /* 없으면 null */, Arrays.asList("sal_grade"));
System.out.println(rep.text);      // 요구사항 형식의 전체 출력
String formatted = rep.formatted;  // 정렬된 쿼리만
```

## 컬럼 추적 예시 (복잡한 iBatis 케이스)

복잡한 iBatis 쿼리 13가지를 실제로 돌린 입력과 축약 결과를 **[docs/TRACE_EXAMPLES.md](docs/TRACE_EXAMPLES.md)** 에 모아 두었습니다. 다루는 형태는 아래와 같습니다.

| 형태 | 추적 결과에서 볼 점 |
|---|---|
| WITH 집계 + 여러 LEFT JOIN | 값 컬럼은 빠지고 조인·WHERE 는 남음 |
| ROWNUM 페이징 + `SELECT *` + `$sortCol$` | `*` 를 추적 컬럼으로 바꾸고, `$치환$` 때문에 뷰 컬럼은 유지 |
| UNION ALL 세 갈래 | 갈래마다 같은 위치 항목만 남음 |
| 스칼라 서브쿼리 | 그 서브쿼리만 남고 다른 스칼라는 빠짐 |
| CASE 가 WITH 두 개를 섞어 씀 | WITH 마다 쓰인 컬럼만 남음 |
| 3단 중첩 인라인 뷰 | 단계마다 이름이 바뀌어도 따라가며 정리 |
| `T.*` 인라인 뷰 + `isEmpty`/`isNotEmpty` | 안 쓰는 컬럼 제거, 배타 태그는 한쪽만 |
| GROUP BY + 동적 HAVING | GROUP BY·HAVING 유지 |
| DISTINCT | 결과 컬럼을 줄이지 않고 주석으로 이유 |
| INSERT ... SELECT | INSERT 컬럼 이름으로 추적, SELECT 만 남김 |
| 동적 EXISTS, 다른 컬럼 때문에만 붙은 조인 | 행을 거르는 부분은 유지 |
| 정렬 선택 `isEqual` 여러 개 | 하나만 펼쳐 깨진 ORDER BY 방지 |

입력 원문은 [sample/trace_cases.txt](sample/trace_cases.txt) 에 있습니다.

## 테이블 명세를 DB 에서 한 번에 가져오기

명세를 손으로 적을 필요 없이, DB 의 코멘트를 조회해 붙여넣으면 됩니다.

1. SQL Developer·Toad·Orange 등에서 아래 쿼리를 실행합니다. (`BIZSB` 는 실제 스키마로 바꾸세요)

```sql
-- 컬럼 설명: 명세 편집기 오른쪽(컬럼) 또는 왼쪽(테이블) 아무 곳에나 붙여넣어도 됩니다
SELECT TABLE_NAME, COLUMN_NAME, COMMENTS
  FROM ALL_COL_COMMENTS
 WHERE OWNER = 'BIZSB'
 ORDER BY TABLE_NAME, COLUMN_NAME;

-- 테이블 설명: 명세 편집기 왼쪽(테이블)에 붙여넣습니다
SELECT TABLE_NAME, COMMENTS
  FROM ALL_TAB_COMMENTS
 WHERE OWNER = 'BIZSB'
 ORDER BY TABLE_NAME;
```

   - 내 계정 소유 테이블이면 `USER_COL_COMMENTS`, `USER_TAB_COMMENTS` 를 쓰고 `WHERE OWNER` 줄을 빼도 됩니다.
   - 필요한 테이블만 가져오려면 `AND TABLE_NAME IN ('TB_ACCT', 'TB_CUST')` 또는 `AND TABLE_NAME LIKE 'TB_ACCT%'` 를 붙이세요.
2. 결과 그리드에서 전체 선택(Ctrl+A) 후 복사합니다. 제목줄(TABLE_NAME 등)은 함께 복사돼도, 빠져도 됩니다.
3. 포매터의 **테이블 명세 편집** → 표를 한 번 클릭 → **Ctrl+V** → 미리보기에서 열 지정(테이블명 1열 · 컬럼명 2열 · 설명 3열)을 확인하고 **적용**(Enter).

알아 둘 점
- 탭 구분으로 복사되는 것이 보통이며, 쉼표(CSV)로 내보낸 파일도 같은 방식으로 붙여넣거나 **CSV/명세 파일 불러오기** 로 읽을 수 있습니다.
- 코멘트가 없는 컬럼(빈 칸, `(null)`, `{null}`, `NULL`)은 설명 없이 등록되고, 정렬 결과에는 설명 주석을 달지 않습니다.
- 같은 컬럼을 다시 붙여넣으면 행이 늘지 않고 설명만 바뀝니다. 빈 설명으로 기존 설명을 지우지는 않습니다.
- 테이블 2,000개 · 컬럼 50,000개 정도도 1초 안팎에 들어갑니다. 내용은 `~/.sqlformatter-spec.tsv` 에 저장되어 다음 실행에도 유지됩니다.

## 이클립스에서 바로 실행하기 (External Tools)

이클립스 메뉴 **Run → External Tools → External Tools Configurations…** 에서 **Program** 을 선택하고 **New** 로 아래 두 가지를 만들어 두면 툴바의 External Tools 버튼으로 바로 실행할 수 있습니다.
`C:\tools\sql-formatter` 는 포매터를 빌드한 폴더(그 안에 `classes` 폴더가 있는 곳)로 바꾸세요.

**① 포매터 창 띄우기 (쿼리 하나씩 쓸 때 추천)**

| 항목 | 값 |
|---|---|
| Name | SQL Formatter (GUI) |
| Location | `${system_property:java.home}\bin\javaw.exe` |
| Working Directory | `C:\tools\sql-formatter` |
| Arguments | `-Dfile.encoding=UTF-8 -cp classes SqlFormatterGui` |

이클립스 편집기에서 쿼리(또는 `<select>…</select>` 블록, 태그 안쪽만이어도 됨)를 선택해 Ctrl+C → 포매터 입력 칸에 Ctrl+V → Ctrl+Enter.
`${system_property:java.home}` 은 이클립스를 실행 중인 JDK 입니다. 다른 JDK 를 쓰려면 `C:\Program Files\Java\jdk1.8.0_xxx\bin\javaw.exe` 처럼 직접 적어도 됩니다.

**② 열려 있는 XML/SQL 파일 점검 (콘솔 출력)**

| 항목 | 값 |
|---|---|
| Name | SQL Formatter (현재 파일) |
| Location | `${system_property:java.home}\bin\java.exe` |
| Working Directory | `C:\tools\sql-formatter` |
| Arguments | `-Dfile.encoding=UTF-8 -cp classes SqlFormatterMain -encoding UTF-8 "${resource_loc}"` |

- 편집기나 Package Explorer 에서 파일을 선택한 상태로 실행하면 콘솔에 오류 위치와 정렬 결과가 나옵니다.
- 프로젝트 파일이 MS949(EUC-KR)라면 `-encoding MS949` 로 바꾸세요.
- 콘솔 한글이 깨지면 같은 설정 창의 **Common** 탭 → **Encoding** 을 `UTF-8` 로 맞춥니다.
- 컬럼 추적까지 보려면 Arguments 끝에 `-trace ${string_prompt:추적 컬럼}` 을 붙이면 실행할 때마다 컬럼명을 묻습니다.
- 결과를 파일로 받으려면 `-o "${resource_loc}.formatted.txt"` 를 붙입니다(원본은 바꾸지 않습니다).
- 포매터 창에서 입력해 둔 테이블 명세를 콘솔에서도 쓰려면 `-spec "${system_property:user.home}\.sqlformatter-spec.tsv"` 를 붙입니다.

## 테이블 명세 형식

한 줄에 하나씩 쓰고, 빈 줄과 `#` 으로 시작하는 줄은 무시합니다. 첫 줄이 `TABLE,COLUMN,...` 같은 헤더면 건너뜁니다.

```
TABLE,COLUMN,DESC
EMP,,사원            ← 컬럼을 비우면 테이블 설명
EMP,EMP_ID,사원ID
EMP.EMP_NM 사원명    ← 점 표기 + 공백 구분도 가능
SALARY	SAL	급여     ← 탭 구분도 가능
```

명세가 있으면 다음을 합니다.
- SELECT 항목, FROM 테이블, WHERE/ON 조건 왼쪽 컬럼, INSERT 컬럼 옆에 `-- 설명` 을 붙이고 세로로 맞춥니다.
- 명세에 없는 테이블/컬럼을 `[경고]` 로 알려 줍니다(포매팅은 계속).
- 컬럼 추적에서 `급여(SAL)` 처럼 설명을 쓰고, SELECT `*` 의 원천을 확인합니다.

## 정렬 규칙 요약

- 절 키워드는 SELECT 기준 6번째 열에서 끝나게 오른쪽 정렬합니다 (`SELECT`, `  FROM`, ` WHERE`, `   AND`, `    ON`).
- 목록은 콤마 앞 스타일(`     , `)을 씁니다.
- 같은 조건 블록(WHERE, ON, HAVING, UPDATE SET) 안에서 비교 연산자(`=`, `>=`, `LIKE`, `IN`, `IS` ...) 위치를 맞춥니다.
- SELECT 목록의 별칭을 세로로 맞춥니다.
- 서브쿼리와 인라인 뷰는 여는 괄호 다음 열을 새 기준으로 삼아 한 단계씩 들여씁니다.
- WITH 블록은 이름을 기준 열에 두고 블록 사이에 빈 줄을 넣습니다.
- UNION / UNION ALL / MINUS / INTERSECT 앞뒤에 빈 줄을 넣습니다.
- CASE 는 WHEN/ELSE 를 같은 열에, END 를 CASE 열에 두고 THEN 위치를 맞춥니다.
- 함수가 3단계 이상 중첩되거나 120자를 넘으면 인자 단위로 줄바꿈합니다.
- 키워드와 식별자는 대문자로 바꾸고, 문자열·주석·힌트·따옴표 식별자·바인드 변수는 그대로 둡니다.

## 처리 순서

1. iBatis 태그가 있으면 iBatis, 없으면 Oracle SQL 로 판별합니다.
2. 오류를 먼저 찾습니다. 오류가 있으면 `Line, Column: 원인` 만 출력하고 포매팅하지 않습니다.
3. 포매팅하고, 명세가 있으면 주석을 넣습니다.
4. 추적 컬럼이 있으면 추적 결과를 출력합니다.
5. 포매팅 전후 토큰(공백·줄바꿈 제외)을 비교해 다르면 원본을 돌려주고 경고합니다.
