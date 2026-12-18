# 참고 문서 (개발·세부 규칙)

README 는 사용법 위주로 두고, 빌드·구조·세부 규칙은 여기에 모았습니다.

- [빌드와 테스트](#빌드와-테스트)
- [파일 구성](#파일-구성-단계별로-따로-컴파일테스트-가능)
- [인코딩 안내](#인코딩-안내-eclipse--ms949-환경)
- [한계와 대안](#먼저-알아-둘-한계와-대안)
- [정렬 규칙 요약](#정렬-규칙-요약)
- [컬럼 추적 축약 규칙](#컬럼-추적-축약-규칙)
- [테이블 명세 형식](#테이블-명세-형식)
- [처리 순서](#처리-순서)
- [자바 코드에서 쓰기](#자바-코드에서-쓰기)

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

## 파일 구성 (단계별로 따로 컴파일·테스트 가능)

| 단계 | 파일 | 역할 | 함께 컴파일할 파일 |
|---|---|---|---|
| 1 | `SqlTokenizer.java` | 토큰 분리, 따옴표·주석 미닫힘 감지, 전후 토큰 비교 | (단독) |
| 2 | `SqlParser.java` | 재귀 하향 파서(AST), 괄호·쉼표·절 순서·FROM 누락 등 오류 감지 | 1 |
| 3 | `TableSpec.java`, `SqlFormatter.java` | 정렬, 명세 주석, 동일성 검증 | 1, 2 |
| 4 | `SqlLineage.java` | 컬럼 추적 | 1, 2, 3 |
| 5 | `SqlAnalyzer.java` | 구조 개요(블록 트리)·조인 요약표·조인 위험 감지 | 1, 2, 3 |
| - | `IbatisFormatter.java` | iBatis 태그 파서, 태그 검증, 태그 안 SQL 정렬 | 1, 2, 3 |
| - | `SqlMateGui.java`, `SpecEditor.java` | 화면(입력·로그·결과 창), 컬럼 설명 등록 창(DB 조회 결과 붙여넣기·직접 적기) | 전부 |
| - | `SqlMateEngine.java` | 처리 순서 전체(판별 → 오류 → 정렬 → 주석 → 추적 → 검증). 화면이 부르는 공용 로직(명령줄 실행 없음) | 전부 |
| 테스트 | `TokenizerTest`, `ParserTest`, `FormatterTest`, `LineageTest`, `IbatisTest`, `EngineTest`, `SpecEditorTest`, `AnalyzerTest`, `FuzzTest`, `StressTest` | JUnit 없이 main 으로 기대값 비교. `StressTest` 는 `sample/stress_cases.txt` 의 여러 유형 쿼리(235건)와 태그를 무작위로 끼운 iBatis 입력을 돌려 오탐·검증 실패·재정렬 불일치를 확인 | 위 표 참고 |

모든 클래스는 기본 패키지(default package)라서 원하는 패키지로 옮길 때 `package` 선언만 추가하면 됩니다.

## 인코딩 안내 (Eclipse / MS949 환경)

- 소스 파일은 **UTF-8** 로 저장돼 있습니다.
- **한글 문자열은 모두 `\uXXXX` 유니코드 이스케이프로 넣어** 두었습니다. 그래서 어떤 인코딩으로 컴파일하든 프로그램이 출력하는 한글(오류 메시지, '성공'/'실패' 등)은 깨지지 않습니다.
- `s.charAt(0) == 0xFEFF` 처럼 **비ASCII 문자 리터럴을 쓰지 않습니다.** 예전에 BOM 문자가 char 리터럴 안에 들어 있어 MS949 로 열면 "Invalid character constant" 오류가 났는데, 이를 없앴습니다.
- 남은 비ASCII는 **주석의 한글**뿐입니다. 주석은 컴파일에는 영향을 주지 않지만, 편집기에서 읽으려면 인코딩을 UTF-8 로 맞춰야 합니다.
  - Eclipse: `Window > Preferences > General > Workspace > Text file encoding` 을 **UTF-8** 로, 또는 프로젝트 `Properties > Resource > Text file encoding` 을 UTF-8 로 설정하세요.
  - 명령행 컴파일은 `build.sh`/`build.bat`(또는 `javac -encoding UTF-8`)을 쓰면 됩니다. 인코딩 옵션 없이 `javac` 만 쓰고 OS 기본값이 MS949 이면 주석의 한글에서 오류가 날 수 있으니, 꼭 `-encoding UTF-8` 을 넣어 주세요.

## 먼저 알아 둘 한계와 대안

표준 API만으로 직접 만든 파서라서 아래 부분은 정확도에 한계가 있습니다. 숨기지 않고 먼저 적어 둡니다.

| 구분 | 한계 | 대안 / 현재 동작 |
|---|---|---|
| 파서 범위 | SELECT(WITH, UNION/MINUS 포함), INSERT(INSERT ALL/FIRST 포함), UPDATE, DELETE, MERGE 의 구조를 해석합니다. PL/SQL 블록, DDL(CREATE/ALTER 등), WITH 절 안의 PL/SQL 함수 선언은 해석하지 않습니다. | 해당 문장은 **원문 그대로** 두고 `[경고]` 를 출력합니다. |
| 특수 절 | PIVOT, MODEL, MATCH_RECOGNIZE 등은 구조를 해석하지 않습니다. | 토큰은 그대로 두고 한 줄로 이어 씁니다. 토큰 비교 검증은 통과합니다. |
| 오류 감지 | Oracle 문법 전체를 검증하는 것이 아니라 규칙 기반 정적 검사입니다. 예를 들어 `SELECT A B FROM T` 의 B 는 별칭으로 보므로 오류가 아닙니다. 쉼표 누락은 "값 두 개가 연산자 없이 나란히 있는 경우"만 잡습니다. 쿼리 안에서 확정되는 것(FROM 에 없는 별칭, 인라인 뷰·WITH 에 없는 컬럼, GROUP BY 없이 집계와 일반 컬럼을 함께 씀)은 명세 없이도 잡고, 실제 테이블의 컬럼은 명세가 있을 때만 확인합니다. iBatis 는 태그를 걷어 낸 문장도 검사하되, 태그를 모두 넣은 문장이 멀쩡하면 알리지 않습니다. | 최종 확인은 개발 DB 에서 `EXPLAIN PLAN` 등으로 하는 것을 권장합니다. |
| 120자 규칙 | 함수 인자와 괄호 목록(IN 목록 등)에만 적용합니다. 아주 긴 `\|\|` 연결식이나 산술식 하나는 줄바꿈하지 않습니다. | 필요하면 `SqlFormatter.Options.maxWidth` 로 기준을 바꿀 수 있습니다. |
| 정렬 폭 | 열 위치를 글자 수로 계산합니다. 한글 같은 전각 문자는 화면에서 2칸이라 정렬이 살짝 어긋나 보일 수 있습니다. | 식별자·별칭은 영문을 쓰면 정확합니다. |
| 가공 로직 설명 | NVL, NVL2, DECODE, CASE, 집계·분석 함수, 주요 문자/날짜 함수에 대한 **템플릿 문장**입니다. "2026년 급여가 없는 사원은…" 같은 업무 의미는 만들 수 없습니다. | 테이블 명세를 주면 `급여(SAL)` 처럼 컬럼 설명을 넣어 줍니다. 명세가 없으면 `SAL` 로만 표시합니다. |
| 컬럼 추적 | SELECT `*`, 별칭 없이 쓴 컬럼(테이블이 여럿일 때), ORDER BY 의 별칭 참조, LATERAL, PIVOT/MODEL 결과 컬럼은 추측하지 않습니다. | `확인 불가` 로 표시합니다. 명세를 주면 SELECT `*` 와 소속 불명 컬럼을 명세로 확인합니다. |
| iBatis 동적 SQL | 추적은 "모든 동적 조건이 참(태그 내용이 모두 포함)"이라고 가정합니다. iterate 내용은 한 번만 넣습니다. | 추적 결과 맨 위에 이 가정을 표시합니다. |
| iBatis 태그 인식 | 표준 XML 파서를 쓰지 않고, 알려진 iBatis/MyBatis 태그 이름만 태그로 인식합니다. SQL 안에 `a <select` 처럼 태그 이름이 바로 붙은 비교식이 있으면 오인할 수 있습니다. | 비교식은 `&lt;` 나 CDATA 로 쓰는 것을 권장합니다. |
| iBatis 정렬 | `<select>/<insert>/<update>/<delete>` 문장은 태그를 자리 표식으로 바꿔 **문장 전체를 한 번에** 정렬한 뒤 태그를 되돌립니다(WITH 안·WHERE 중간·서브쿼리 안의 동적 태그도 문맥대로 들여씀). 문장 전체를 해석할 수 없으면(문장 중간에서 끝나는 `<sql>` 조각 등) 태그 사이 조각별로 정렬하고, 그래도 안 되면 원문을 두고 들여쓰기만 맞춥니다. | 문장마다, 그리고 문서 전체를 다시 읽어 태그·속성·토큰·주석이 원본과 같은지 검증하고, 다르면 이전 방식으로 돌아갑니다. |
| 동일성 검증 | 코드 토큰은 순서까지 같아야 하지만, 주석은 내용과 순서만 비교합니다. 콤마 뒤 주석(`A, -- 설명`)을 콤마 앞 스타일로 바꾸면 주석이 쉼표 앞으로 옮겨지기 때문입니다. | 주석 내용이 바뀌거나 빠지면 원본을 돌려주고 경고합니다. |
| 기타 | 바인드 변수 `:var` 는 대소문자를 그대로 둡니다. SQL*Plus 의 `/` 구분자는 줄에 `/` 하나만 있을 때 문장 끝으로 봅니다(iBatis 안에서는 나눗셈). FROM 이 없는 SELECT 는 오류로 봅니다(Oracle 23ai 이전 기준). | |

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

## 컬럼 추적 축약 규칙

- 추적 결과 끝의 **영향 요소만 남긴 쿼리(축약)** 는 추적 컬럼 값과 행(건수)에 영향을 주는 FROM/JOIN/WHERE/GROUP BY 와 WITH·인라인 뷰 구조를 유지한 채, 쓰이지 않는 컬럼·WITH 항목만 뺀 완결된 쿼리입니다. 최종 ORDER BY 는 원본과 같은 행 순서가 나오도록 남기고, 뺀 컬럼의 별칭·번호를 가리키면 원래 식·새 번호로 고칩니다(`$치환$` 정렬처럼 고칠 수 없으면 빼고 주석으로 알림). iBatis 바인드(`#이름#`, `$이름$`)와 `&lt;` 같은 표기는 입력 그대로 둡니다. DISTINCT·UNION(중복 제거)·FETCH 처럼 컬럼을 줄이면 결과가 바뀔 수 있는 경우에는 결과 컬럼을 그대로 두고 쿼리 위 주석으로 이유를 밝힙니다. GUI 에서는 추적 컬럼을 넣으면 결과 창에 이 쿼리가 나옵니다.
  - iBatis 는 동적 태그를 모두 참으로 펼쳐 추적하되, 동시에 참일 수 없는 태그(`isEmpty`/`isNotEmpty`, `isNull`/`isNotNull`, 같은 property 를 다른 값과 비교하는 `isEqual` 여러 개)는 한쪽만 넣어 축약 쿼리가 깨지지 않게 합니다.
  - `INSERT INTO t (a, b, c) SELECT ...` 는 INSERT 컬럼 이름(예: `c`)으로 추적할 수 있습니다. SELECT 의 같은 위치 항목과 짝지어 SELECT 부분만 남깁니다.
  - 인라인 뷰가 `X.*` 로 안쪽 컬럼을 꺼내도 바깥에서 이름으로만 쓰이면 안 쓰이는 컬럼을 뺍니다. 위치로 쓰이는 경우(`IN (SELECT * ...)`, UNION 갈래, DISTINCT)는 그대로 둡니다.
  - 컬럼 자리에 `$치환$` 이 있으면(예: `ORDER BY $sortCol$`) 어느 컬럼을 가리킬지 몰라 인라인 뷰·WITH 컬럼을 줄이지 않고 주석으로 알립니다. `FROM tb_log_$ym$` 처럼 테이블 이름 자리의 `$치환$` 은 상관없습니다.

## 테이블 명세 형식

한 줄에 하나씩 쓰고, 빈 줄과 `#` 으로 시작하는 줄은 무시합니다. 첫 줄이 `TABLE,COLUMN,...` 같은 헤더면 건너뜁니다.

```
TABLE,COLUMN,DESC
EMP,,사원            ← 컬럼을 비우면 테이블 설명
EMP,EMP_ID,사원ID
EMP.EMP_NM 사원명    ← 점 표기 + 공백 구분도 가능
SALARY	SAL	급여     ← 탭 구분도 가능
MYAPP.TB_ITEM,ITEM_NO,상품번호  ← 스키마.테이블 로 적으면 스키마도 기억(-schema / GUI 설정의 테이블 스키마로 정렬 시 붙임)
```

명세가 있으면 다음을 합니다.
- FROM/JOIN 테이블(테이블 설명), SELECT·GROUP BY·ORDER BY 항목(컬럼이 하나일 때), WHERE/ON 조건 왼쪽 컬럼, INSERT 컬럼 옆에 `-- 설명` 을 붙이고 세로로 맞춥니다. 테이블 설명은 `-- [테이블] 설명`, ON 조건은 `-- 조인: 설명` 으로 쓰고, 설정에서 테이블 별칭표를 SELECT마다 달기로 고르면(기본 안 달기) 블록마다 그 블록 테이블의 별칭표(`-- 테이블: A=상품 기본, …`)를 바깥 쿼리는 맨 위에, 서브쿼리는 여는 괄호 옆에 붙입니다. 예시와 규칙표: [SPEC_EXAMPLES.md](SPEC_EXAMPLES.md)
- 설명이 등록되지 않은 테이블/컬럼을 `[경고]` 로 알려 줍니다(포매팅은 계속).
- 컬럼 추적에서 `급여(SAL)` 처럼 설명을 쓰고, SELECT `*` 의 원천을 확인합니다.

## 처리 순서

1. iBatis 태그가 있으면 iBatis, 없으면 Oracle SQL 로 판별합니다.
2. 오류를 먼저 찾습니다. 오류가 있으면 `Line, Column: 원인` 만 출력하고 포매팅하지 않습니다.
3. 포매팅하고, 명세가 있으면 주석을 넣습니다.
4. 추적 컬럼이 있으면 추적 결과를 출력합니다.
5. 포매팅 전후 토큰(공백·줄바꿈 제외)을 비교해 다르면 원본을 돌려주고 경고합니다.

## 자바 코드에서 쓰기

```java
SqlMateEngine.Report rep = SqlMateEngine.process(sql, spec /* 없으면 null */, Arrays.asList("sal_grade"));
System.out.println(rep.text);      // 요구사항 형식의 전체 출력
String formatted = rep.formatted;  // 정렬된 쿼리만
```
