# SqlMate — Oracle SQL / iBatis 포매터

쿼리를 붙여넣고 **Ctrl+Enter** 를 누르면 정렬된 쿼리가 나옵니다. JDK 1.8 표준 API 만 쓰므로 폐쇄망에서도 `javac` 로 바로 빌드해 쓸 수 있습니다.

> 인쇄·메일 공유용 PDF: [README.pdf](README.pdf) (이 문서와 같은 내용)
>
> 처음 쓰는 사람용 짧은 사용법(그림 포함): [SqlMate_사용법.pdf](docs/manual/SqlMate_사용법.pdf) · [워드](docs/manual/SqlMate_사용법.docx)

- **정렬**: Oracle SQL 과 iBatis XML(동적 태그 포함)을 사내 컨벤션 모양(콤마 앞, 절 키워드 오른쪽 정렬, 연산자·별칭 열 맞춤)으로 정리합니다.
- **오류 위치**: 괄호·쉼표·절 순서·태그 짝 오류 등을 `Line, Column: 원인` 으로 알려 주고, 입력 칸에 빨간 표시를 합니다.
- **컬럼 추적**: 컬럼 하나를 지정하면 그 값이 어디서 와서 어떻게 가공되는지, 그리고 **그 컬럼에 영향을 주는 부분만 남긴 축약 쿼리**를 보여 줍니다. 안 쓰는 컬럼·WITH 와, 행 수를 바꾸지 않는 게 확실한 LEFT JOIN 을 빼고(최종 ORDER BY 는 행 순서가 같도록 남김), 원래 쿼리와 같은 값·건수가 나오는지 실제 DB 엔진으로 약 1만 건을 돌려 확인했습니다([검증 결과](docs/TRACE_EXAMPLES.md#실제-실행으로-확인한-결과)).
- **구조·조인 분석**: 블록 트리, 조인 요약표, 카테시안 곱·(+) 누락 같은 조인 위험을 보여 줍니다.
- **쿼리 트리**: 복잡한 SELECT 를 SELECT·FROM/JOIN·WHERE·인라인 뷰·서브쿼리 트리로 펼쳐 보여 줍니다. 마디를 클릭하면 결과 위치로 이동합니다.
- **테이블 명세 주석**: 명세를 등록해 두면 컬럼 옆에 `-- 설명` 을 달아 줍니다. 스키마까지 등록하면 `TB_ITEM` 를 `MYAPP.TB_ITEM` 로 붙여 정렬합니다.

## 1. 빠른 시작

### 받아서 바로 쓰기 (JRE 1.8 이상)

1. [최신판 SqlMate.jar](https://github.com/muzzaiwork/sql-formatter/releases/download/latest/SqlMate.jar) 를 받습니다. main 에 반영될 때마다 JDK 1.8 로 자동 빌드·테스트해서 새로 올라갑니다([Release 'latest'](https://github.com/muzzaiwork/sql-formatter/releases/tag/latest)).
2. **고정 폴더**(예: `C:\tools\sqlmate`)에 두고 **더블클릭**합니다. 테이블 명세는 같은 폴더의 `.sqlmate-spec.tsv` 에 저장되므로, 다운로드 폴더나 압축 프로그램 안에서 바로 열지 마세요.
3. 업데이트는 새 JAR 로 덮어쓰기만 하면 됩니다(명세 파일은 그대로 유지).

- 더블클릭해도 안 열리거나 압축 프로그램이 열리면: 명령 프롬프트에서 `ftype jarfile` 로 연결을 확인하고, 바탕화면 바로가기를 만들어 대상을 `"<JDK 또는 JRE 폴더>\bin\javaw.exe" -jar C:\tools\sqlmate\SqlMate.jar` 로 지정하세요.
- 인터넷에서 받은 파일이라 경고가 뜨면 파일 **속성 → 차단 해제** 를 체크합니다.

### 소스에서 빌드하기

1. 빌드합니다.
   ```sh
   build.bat          # 윈도우 (콘솔 한글이 깨지면 먼저 chcp 65001)
   ./build.sh         # 리눅스/맥
   ```
2. 화면을 띄웁니다.
   ```sh
   java -Dfile.encoding=UTF-8 -cp classes SqlMateGui
   ```
3. 왼쪽 입력 칸에 SQL 이나 iBatis 쿼리(`<select>…</select>` 통째로, 또는 태그 안쪽만)를 붙여넣고 **Ctrl+Enter**.
4. 오른쪽 위 결과 칸에 정렬된 쿼리가 나옵니다. 맨 위 **결과 복사** 버튼으로 가져갑니다.

이클립스에서 버튼 하나로 띄우려면 [5. 이클립스에서 실행](#5-이클립스에서-실행) 을 보세요.

## 2. 화면 사용법

| 하고 싶은 것 | 방법 |
|---|---|
| 정렬 | 입력 칸에 붙여넣고 Ctrl+Enter |
| 오류 위치 보기 | 오류가 있으면 정렬하지 않고 로그 칸에 `Line, Column: 원인` 이 나오며, 입력 칸의 문제 위치가 빨갛게 칠해집니다 |
| 컬럼 하나만 추적 | 변환한 뒤 아래 **컬럼 추적** 탭에서 **목록에서 고르기** 로 결과 컬럼을 찾아 체크(전체 선택·해제 가능)하거나, 결과 칸의 컬럼 이름을 오른쪽 클릭 → **이 컬럼 추적**, 또는 **추적 컬럼** 칸에 직접 적고 Enter. 아래 **컬럼 추적** 탭에 축약 쿼리, **로그** 탭에 추적 경로·원천·가공 로직이 나옵니다. 위 결과 칸은 전체 쿼리 그대로입니다 |
| 조인 구조·위험 확인 | 오른쪽 아래 **구조·조인 분석** 탭. 줄을 클릭하면 결과 칸의 해당 위치로 이동 |
| 복잡한 쿼리 구조 보기 | 오른쪽 아래 **쿼리 트리** 탭. 트리를 펼치고 접으며(모두 펼치기/모두 접기) 보고, 마디를 클릭하면 결과 위치로 이동([쿼리 트리](docs/GUI_GUIDE.md#6-1-쿼리-트리)) |
| iBatis 바인드에 값 넣어 실행 | 정렬하면 오른쪽 아래 **바인드 값** 탭에 쿼리의 `#이름#`·`$이름$`·`:이름` 이 표로 나옵니다. 값을 적고 **값 채운 SQL 만들기** 를 누르면 `<dynamic>`·`<isNotEmpty>` 같은 조건 태그까지 값대로 풀린, DB 도구에 바로 붙여 실행할 SQL 이 나옵니다. 정렬 결과는 그대로이고, 값은 저장하지 않습니다([바인드 값 채우기](docs/GUI_GUIDE.md#3-3-바인드-값-채우기-실행용-sql)) |
| 별칭이 어느 테이블인지 보기 | 결과 칸에서 `A.ITEM_NO` 의 `A` 에 마우스를 올리면 테이블 이름·설명·행이 나오고, 클릭하면 그 FROM/JOIN 줄로 이동. **Alt+←** 로 돌아오기([별칭 이동](docs/GUI_GUIDE.md#3-4-테이블-별칭-클릭으로-정의-위치-이동)) |
| 결과를 넓게 보기 | 오류가 없으면 아래 탭 칸이 저절로 접힘(탭을 누르면 펼침). 입력 칸 제목의 **◀ 접기** 로 입력 칸도 접을 수 있음 |
| 컬럼 설명 주석 달기 | **컬럼 설명 등록…** 에서 테이블·컬럼 설명 등록([4. 테이블 명세 등록](#4-테이블-명세-등록)) |
| 정렬 모양 바꾸기 | 맨 위 **설정…** 에서 키워드 왼쪽 맞춤(`FROM   TB_A`), 긴 식 읽기 쉽게(짧은 서브쿼리 한 줄, 긴 CASE 의 THEN 을 다음 줄로), 테이블 스키마 붙이기, 원래 주석 두기·지우기, 항목 위 줄로, 등록한 설명, 테이블 별칭표를 색 입힌 예시 결과를 보며 고름. 기본은 키워드 왼쪽 정렬·긴 식 읽기 쉽게·주석 항목 위 줄로이고, 끄면 키워드 오른쪽 정렬·예전 줄바꿈·주석 제자리입니다([정렬 스타일](docs/GUI_GUIDE.md#3-1-정렬-스타일-키워드-왼쪽-정렬-주석은-항목-위-줄로)). 아래 텍스트 예시들은 앞의 두 체크를 켠 모양으로 적었습니다 |
| 어두운 화면 | 맨 위 **설정…** 의 **화면 모드** 를 다크로. [확인] 하면 열린 창이 모두 바뀌고, 설정과 함께 프로그램 폴더의 `.sqlmate-settings.properties` 에 저장되어 다음에도 그대로 열림 |
| 되돌리기 | Ctrl+Z / Ctrl+Y |

![화면 구성](docs/images/02_ibatis.png)

왼쪽에 입력, 오른쪽 위에 정렬 결과, 오른쪽 아래에 로그·구조 분석이 나옵니다. 칸 사이 경계선은 끌어서 크기를 바꿀 수 있습니다.

화면별 자세한 설명과 스크린샷: **[docs/GUI_GUIDE.md](docs/GUI_GUIDE.md)**

## 3. 예시 모음

복잡한 실무형 케이스를 실제로 돌린 입력과 결과를 문서로 정리해 두었습니다.

| 문서 | 내용 |
|---|---|
| **[iBatis 정렬 예시](docs/IBATIS_FORMAT_EXAMPLES.md)** | dynamic/iterate, include + 페이징 + CDATA, WITH 안 동적 조건, UNION ALL, INSERT + selectKey, UPDATE 동적 SET, MERGE, 주석이 섞인 EXISTS (8가지) |
| **[컬럼 추적 예시](docs/TRACE_EXAMPLES.md)** | WITH 집계, ROWNUM 페이징 + `SELECT *`, UNION ALL, 스칼라 서브쿼리, 중첩 인라인 뷰, `T.*`, GROUP BY + HAVING, DISTINCT, INSERT … SELECT 등 (13가지 + 경계 케이스) |
| **[테이블 명세 등록·적용 예시](docs/SPEC_EXAMPLES.md)** | 등록 순서 6단계 캡처, 명세 전·후 비교 화면, 설명을 붙이는 곳과 안 붙이는 곳, iBatis 태그 안 조건, 스키마 붙이기 (3가지 + 규칙표) |
| [구조·조인 분석](docs/GUI_GUIDE.md#6-구조조인-분석) | 블록 트리·조인 요약표·조인 위험 감지 규칙과 화면 |
| [쿼리 트리](docs/GUI_GUIDE.md#6-1-쿼리-트리) | 복잡한 SELECT 를 트리로 보는 쿼리 트리 탭 |

짧은 맛보기

입력
```xml
<select id="selItem" parameterClass="map">
select a.item_no, c.cust_nm, a.stk_amt from tb_item a, tb_cust c where a.cust_no = c.cust_no
<isNotEmpty prepend="and" property="shCd">a.sh_cd = #shCd#</isNotEmpty>
</select>
```

정렬 결과
```xml
<select id="selItem" parameterClass="map">
    SELECT A.ITEM_NO
         , C.CUST_NM
         , A.STK_AMT
    FROM   TB_ITEM A
         , TB_CUST C
    WHERE  A.CUST_NO = C.CUST_NO
       <isNotEmpty prepend="and" property="shCd">
           A.SH_CD   = #shCd#
       </isNotEmpty>
</select>
```

`stk_amt` 추적 결과(축약 쿼리)
```sql
-- 추적 컬럼: STK_AMT
-- iBatis 동적 조건은 모두 참(태그 내용이 모두 포함)이라고 가정했습니다.
-- 결과 컬럼 STK_AMT 에 영향이 없는 컬럼은 뺐습니다. 행(건수)을 정하는 FROM/JOIN/WHERE/GROUP BY 는 그대로 두었습니다.
SELECT A.STK_AMT
FROM   TB_ITEM A
     , TB_CUST C
WHERE  A.CUST_NO = C.CUST_NO
   AND A.SH_CD   = #shCd#
```

## 4. 테이블 명세 등록

명세를 손으로 적을 필요 없이, DB 의 코멘트를 조회해 붙여넣으면 됩니다.

화면 캡처로 한 단계씩 따라 하려면 **[명세 등록·적용 따라 하기](docs/SPEC_EXAMPLES.md#따라-하기-명세-등록부터-적용까지)** 를 보세요.

1. SQL Developer·Toad·Orange 등에서 아래 쿼리를 실행합니다. (`MYAPP` 는 실제 스키마로 바꾸세요) 테이블 설명과 컬럼 설명을 한 번에 가져옵니다.
   ```sql
   SELECT OWNER || '.' || TABLE_NAME AS TABLE_NAME, NULL AS COLUMN_NAME, COMMENTS   -- 테이블 설명
     FROM ALL_TAB_COMMENTS
    WHERE OWNER = 'MYAPP'
   UNION ALL
   SELECT OWNER || '.' || TABLE_NAME AS TABLE_NAME, COLUMN_NAME, COMMENTS          -- 컬럼 설명
     FROM ALL_COL_COMMENTS
    WHERE OWNER = 'MYAPP'
    ORDER BY 1, 2 NULLS FIRST;
   ```
   - 컬럼명이 빈 줄은 **테이블 설명**으로 들어갑니다(정렬 결과의 `FROM TB_ITEM -- [테이블] 상품 기본` 주석).
   - 일부 테이블만 가져오려면 두 WHERE 모두에 `AND TABLE_NAME LIKE 'TB_ITEM%'` 를 붙이세요.
   - 내 계정 소유 테이블이면 `ALL_` 대신 `USER_TAB_COMMENTS` / `USER_COL_COMMENTS` 를 쓰고 `OWNER ||` 와 WHERE 를 빼면 됩니다(이때는 스키마 없이 들어갑니다).
   - 이 쿼리는 붙여넣기 창의 **[쿼리 복사]** 버튼으로도 복사할 수 있습니다.
2. 결과 그리드에서 전체 선택(Ctrl+A) 후 복사합니다. 제목줄(`TABLE_NAME COLUMN_NAME COMMENTS`)은 같이 복사돼도, 빠져도 됩니다. 도구마다 NULL 이 빈 칸·`(null)`·`{null}` 로 복사되는데 모두 같게 처리합니다.
3. SqlMate 의 **컬럼 설명 등록…** → 표를 한 번 클릭 → **Ctrl+V** → 미리보기에서 열(테이블명 1열 · 컬럼명 2열 · 설명 3열)을 확인하고 **적용**(Enter).

적용 결과 (명세 등록 + 스키마 붙이기, 기본 설정). 전체 예시와 화면은 **[명세 등록·적용 예시](docs/SPEC_EXAMPLES.md)** 에 있습니다.
```sql
-- 명세 없이                     -- 명세 적용 후
                                 -- 테이블: A=상품 기본, C=고객 기본
SELECT A.ITEM_NO                 SELECT A.ITEM_NO  -- 상품번호
     , C.CUST_NM                      , C.CUST_NM  -- 고객명
FROM   TB_ITEM A                 FROM   MYAPP.TB_ITEM A        -- [테이블] 상품 기본
JOIN   TB_CUST C                 JOIN   MYAPP.TB_CUST C        -- [테이블] 고객 기본
    ON C.CUST_NO = A.CUST_NO         ON C.CUST_NO = A.CUST_NO  -- 조인: 고객번호
WHERE  A.SH_CD = :shCd           WHERE  A.SH_CD = :shCd  -- 매장코드
```

![명세 적용 후 화면](docs/images/10_spec_after.png)

알아 둘 점
- 테이블 설명은 `-- [테이블] 상품 기본`, ON 조건은 `-- 조인: 고객번호`, 나머지 컬럼은 `-- 상품번호` 로 모양이 다르고, 설정에서 테이블 별칭표를 SELECT마다 달기로 고르면 SELECT 마다 그 블록 테이블의 별칭표(`-- 테이블: A=…`)도 붙습니다(기본 안 달기).
- 설명은 컬럼이 하나인 항목·조건 왼쪽 컬럼에만 붙입니다. `A.STK - A.HOLD_AMT` 처럼 컬럼이 둘인 식과 설명이 등록되지 않은 테이블·컬럼에는 붙이지 않고, 없는 것은 로그에 `[경고]` 로 알려 줍니다.
- 엑셀·명세서에서 여러 줄을 복사해 붙여넣어도 됩니다. 탭·쉼표·공백 구분과 제목줄을 알아서 추측하고, 틀리면 미리보기에서 열만 바꾸면 됩니다.
- 같은 컬럼을 다시 넣으면 설명만 바뀌고, 빈 설명으로 기존 설명을 지우지는 않습니다. 설명이 빈 항목은 주석에 쓰지 않습니다.
- 내용은 프로젝트 폴더(`classes`·`bin` 의 위 폴더, JAR 로 실행하면 JAR 가 있는 폴더)의 `.sqlmate-spec.tsv` 에 저장되어 다음 실행에도 유지됩니다. 폴더째 복사하면 명세도 같이 옮겨지고, 은행 테이블 설명이 git 에 올라가지 않도록 `.gitignore` 에 넣어 두었습니다. 화면은 이 파일만 읽고, 사용자 폴더 등 프로젝트 밖의 명세 파일은 읽지 않습니다. 이름을 바꾸기 전의 `.sqlformatter-spec.tsv` 만 있으면 그 파일을 그대로 읽어 오고, 이후 저장은 `.sqlmate-spec.tsv` 로 합니다(예전 파일은 지우지 않습니다). 테이블 2,000개 · 컬럼 50,000개 정도도 1초 안팎에 들어갑니다.
- **스키마**: 붙여넣기 창의 스키마(OWNER) 칸에 `MYAPP` 를 적고 쿼리를 복사하면 `MYAPP.TB_ITEM` 처럼 스키마까지 들어갑니다. 이미 등록한 테이블은 표의 스키마 칸에 적으면 됩니다. 맨 위 **테이블명에 스키마 붙이기** 가 켜져 있으면 정렬 결과의 테이블명 앞에 스키마가 붙습니다([자세히](docs/GUI_GUIDE.md#7-3-스키마-지정과-스키마테이블명-정렬)).
- 등록한 명세는 편집 창 맨 위 **검색칸(Ctrl+F)** 으로 테이블명·컬럼명·설명 어디서든 찾을 수 있습니다. 띄어 쓴 낱말은 모두 포함한 것만 찾습니다([명세 검색](docs/GUI_GUIDE.md#7-1-1-명세-검색)).

## 5. 이클립스에서 실행

이클립스 메뉴 **Run → External Tools → External Tools Configurations…** 에서 **Program** → **New** 로 만들어 두면 툴바 버튼으로 바로 실행됩니다. `C:\tools\sqlmate` 는 포매터를 빌드한 폴더(그 안에 `classes` 가 있는 곳)로 바꾸세요.

**SqlMate 창 띄우기**

| 항목 | 값 |
|---|---|
| Name | SqlMate (GUI) |
| Location | `${system_property:java.home}\bin\javaw.exe` |
| Working Directory | `C:\tools\sqlmate` |
| Arguments | `-Dfile.encoding=UTF-8 -cp classes SqlMateGui` |

편집기에서 쿼리(또는 `<select>…</select>` 블록, 태그 안쪽만이어도 됨)를 선택해 Ctrl+C → SqlMate 입력 칸에 Ctrl+V → Ctrl+Enter.

## 6. 알아 둘 점

- **오류 검사는 규칙 기반**입니다. Oracle 문법 전체를 검증하지는 않으니 최종 확인은 개발 DB 에서 하세요.
- **PL/SQL 블록·DDL** 과 PIVOT/MODEL 같은 특수 절은 구조를 해석하지 않고 원문을 그대로 둡니다(`[경고]` 표시).
- **iBatis 컬럼 추적**은 동적 조건이 모두 참이라고 가정합니다. 동시에 참일 수 없는 태그(`isEmpty`/`isNotEmpty` 등)는 한쪽만 넣습니다.
- **정렬 결과는 항상 원본과 대조**합니다. 키워드 대소문자·공백 말고 무엇이든 달라지면 원본을 돌려주고 경고합니다.
- 한글 식별자는 화면에서 2칸이라 정렬 열이 살짝 어긋나 보일 수 있습니다.

전체 한계 표, 정렬 규칙, 빌드·테스트 방법, 파일 구성, 인코딩(Eclipse MS949) 안내는 **[docs/REFERENCE.md](docs/REFERENCE.md)** 에 있습니다.

이 프로그램의 개발 환경·설계 방침·기능 요구사항·출력 형식 원본은 **[docs/REQUIREMENTS.md](docs/REQUIREMENTS.md)** 에 있습니다.
