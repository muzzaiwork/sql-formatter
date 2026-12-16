# SqlMate GUI 사용 설명서

쿼리 하나를 붙여넣고 **변환** 버튼을 누르면 정렬, 오류 검사, 동일성 검증, 컬럼 추적을 한 번에 해 주는 화면입니다.
일반 Oracle SQL과 iBatis 쿼리(`<select>…</select>` 블록 또는 태그 안쪽만 복사한 것) 모두 넣을 수 있습니다.

> 스크린샷은 리눅스 가상 화면에서 찍은 것이라 글꼴과 버튼 모양이 Windows와 조금 다릅니다. 기능과 배치는 같습니다.

---

## 1. 실행

```bat
cd C:\tools\sqlmate
build.bat
java -Dfile.encoding=UTF-8 -cp classes SqlMateGui
```

- 처음 한 번만 `build.bat`로 컴파일합니다. JDK 1.8 이상이면 되고 외부 라이브러리는 필요 없습니다.
- 창은 화면 크기에 맞춰 크게(최대 1600×1000) 열립니다.
- 이클립스에서 버튼 하나로 띄우려면 [README의 이클립스 설정](../README.md#5-이클립스에서-실행)을 참고하세요.

## 2. 화면 구성

![기본 화면](images/01_basic.png)

| 위치 | 이름 | 하는 일 |
|---|---|---|
| 맨 위 첫 줄 | **변환 (Ctrl+Enter)** | 입력 칸의 쿼리를 정렬·검사합니다. |
| | **붙여넣기** | 클립보드 내용을 입력 칸에 통째로 넣습니다(기존 내용은 바뀜). |
| | **결과 복사** | 오른쪽 위 "포매팅 결과" 칸의 내용을 클립보드로 복사합니다. 변환한 뒤 입력을 고쳤으면 지난 결과이므로 복사하지 않고 다시 변환하라고 알려 줍니다(결과가 비어 있으면 `복사할 결과가 없습니다.`). 오류가 있어 결과 칸에 원문이 있을 때도 복사하지 않습니다([4장](#4-오류가-있을-때)). |
| | **지우기** | 입력·로그·결과를 모두 비웁니다. |
| 맨 위 둘째 줄 | **추적 컬럼** | 값의 출처를 따라가 볼 결과 컬럼 이름입니다. 쉼표로 여러 개를 넣을 수 있고, 비워 두면 추적하지 않습니다. 이 칸에서 Enter 를 누르면 바로 변환합니다. |
| | **테이블 명세 편집…** | 테이블·컬럼 설명을 등록합니다. 괄호 안 숫자는 등록된 테이블 수와 컬럼 수입니다. |
| | **테이블명에 스키마 붙이기(명세 기준)** | 명세에 스키마가 적힌 테이블은 정렬할 때 `TB_ACCT` → `BIZSB.TB_ACCT` 처럼 스키마를 붙입니다. 기본으로 켜져 있습니다. ([7-3](#7-3-스키마-지정과-스키마테이블명-정렬)) |
| | **키워드 왼쪽 정렬** | 켜면(기본) `SELECT`·`FROM`·`WHERE`·`JOIN` 을 왼쪽 끝에 두고 내용은 같은 열(`FROM   TB_ACCT A`)에서 시작합니다. 끄면 키워드 끝을 맞추는 오른쪽 정렬(`  FROM TB_ACCT A`)입니다. |
| | **주석은 항목 위 줄로** | 켜면(기본) SELECT 항목·조건·FROM 항목 앞뒤에 붙은 주석을 그 항목 바로 위 줄로 옮깁니다. ([3-1](#3-1-정렬-스타일-키워드-왼쪽-정렬-주석은-항목-위-줄로)) |
| | **긴 식 읽기 쉽게** | 켜면(기본) 짧은 스칼라 서브쿼리는 한 줄로 두고, 길어진 CASE·WHEN 조건은 읽기 쉽게 줄을 바꿉니다. ([3-1](#3-1-정렬-스타일-키워드-왼쪽-정렬-주석은-항목-위-줄로)) |
| 왼쪽 | **입력** | 쿼리를 붙여넣는 곳입니다. 왼쪽에 줄 번호가 있고 키워드에 색이 입혀집니다. |
| 오른쪽 위 | **포매팅 결과** | 정렬된 쿼리가 나옵니다. 컬럼을 추적해도 이 칸에는 전체 쿼리가 그대로 있고, 축약 쿼리는 아래 **컬럼 추적** 탭에 나옵니다. 오류가 있으면 칸 제목이 `원문 (오류가 있어 정렬하지 않음)`, 정렬 전후 검증에 실패하면 `원문 (정렬 전후가 달라 원본 유지)`로 바뀝니다. |
| 오른쪽 아래 | **로그** 탭 | 입력 유형(iBatis / Oracle SQL), 오류 위치, 경고, 동일성 검증 결과, 컬럼 추적 결과가 나옵니다. |
| | **구조·조인 분석** 탭 | 쿼리 구조(WITH·인라인 뷰·서브쿼리), 블록별 조인 요약표, 조인 위험이 나옵니다. 위험이 있으면 탭 이름에 `(▲ 건수)`가 붙습니다. ([6장](#6-구조조인-분석)) |
| | **쿼리 트리** 탭 | SELECT·FROM/JOIN·WHERE·하위 쿼리를 트리로 보여 줍니다. 마디를 더블클릭하면 결과 위치로 이동합니다. ([6-1](#6-1-쿼리-트리)) |
| | **컬럼 추적** 탭 | 추적 컬럼을 넣고 변환하면, 그 컬럼에 영향을 주는 부분만 남긴 축약 쿼리가 나옵니다. 탭 이름에 추적한 컬럼 수가 붙습니다. ([5장](#5-컬럼-추적)) |
| 맨 아래 | 상태 줄 | 방금 무슨 일이 있었는지 한 줄로 알려 줍니다. 오류는 빨강, 검증 실패는 주황, 변환 성공은 초록 글자입니다. 변환한 뒤 입력을 고치면 `입력이 바뀌었습니다 — Ctrl+Enter 로 다시 변환하세요.` 로 바뀝니다(되돌려 같아지면 원래 문구로). |

칸 사이 경계선은 마우스로 끌어 크기를 바꿀 수 있습니다.

## 3. 기본 사용 순서

1. 이클립스나 DB 도구에서 쿼리를 복사(Ctrl+C)합니다.
2. 입력 칸을 클릭하고 Ctrl+V(또는 **붙여넣기** 버튼)를 누릅니다.
3. **Ctrl+Enter**(또는 **변환** 버튼)를 누릅니다.
4. 로그 칸에 `→ 동일성 검증 통과`가 나왔는지 확인합니다.
5. **결과 복사**를 누르고 원래 자리에 붙여넣습니다.

> **동일성 검증**이란 정렬 전후의 토큰(키워드, 이름, 값, 주석, 태그)을 하나씩 비교해 공백과 줄바꿈 말고는 아무것도 바뀌지 않았는지 확인하는 단계입니다. 통과하지 못하면 정렬 결과 대신 원본을 그대로 보여 주고 로그에 경고를 남기므로, 결과 칸의 내용은 언제나 안전하게 붙여 쓸 수 있습니다.

### 예시 1: 일반 SQL

입력:
```sql
select a.emp_id,a.emp_nm,b.dept_nm,nvl(c.sal,0) sal from emp a,dept b,salary c where a.dept_id=b.dept_id and a.emp_id=c.emp_id(+) and a.use_yn='Y' order by a.emp_nm
```

결과(위 화면의 오른쪽 위 칸):
```sql
SELECT A.EMP_ID
     , A.EMP_NM
     , B.DEPT_NM
     , NVL(C.SAL, 0) SAL
FROM   EMP A
     , DEPT B
     , SALARY C
WHERE  A.DEPT_ID = B.DEPT_ID
   AND A.EMP_ID  = C.EMP_ID(+)
   AND A.USE_YN  = 'Y'
ORDER BY A.EMP_NM
```

### 예시 2: iBatis 쿼리

`<select>` 태그째 붙여넣어도 되고, 태그 안쪽 SQL과 동적 태그만 붙여넣어도 됩니다.
동적 태그가 WITH절 안이나 WHERE 중간에 끼어 있어도 문장 전체 문맥에 맞춰 정렬하고, 태그는 그 SQL 깊이에 맞춰 들여 씁니다.
`#param#`과 `$param$`, 태그 속성(prepend, property, open, close 등), `<![CDATA[ ]]>`는 원문 그대로 둡니다.

![iBatis 정렬](images/02_ibatis.png)

```xml
<select id="selectAcctList" parameterClass="map" resultClass="hashmap">
    WITH
    TX AS (
        SELECT T.ACCT_NO
             , SUM(T.TX_AMT) TX_SUM
        FROM   TB_TX_HIST T
        WHERE  T.TX_DT BETWEEN #fromDt# AND #toDt#
           <isNotEmpty prepend="AND" property="txCd">
               T.TX_CD = #txCd#
           </isNotEmpty>
        GROUP BY T.ACCT_NO
    )
    SELECT A.ACCT_NO
    ...
    WHERE  A.BR_CD   = #brCd#
       <isNotEmpty prepend="AND" property="custNm">
           C.CUST_NM LIKE #custNm# || '%'
       </isNotEmpty>
       ...
       AND A.OPEN_DT <![CDATA[ <= ]]> #baseDt#
    ORDER BY A.ACCT_NO
</select>
```

- 붙여넣은 범위에 없는 `<sql>` 조각을 가리키는 `<include refid="…"/>`는 태그만 그 자리에 두고 나머지를 정렬합니다.
- MERGE, INSERT ALL처럼 아직 정렬하지 못하는 문장은 원문을 그대로 둡니다.

### 3-1. 정렬 스타일 (키워드 왼쪽 정렬, 주석은 항목 위 줄로)

맨 위 세 체크박스로 정렬 모양을 고릅니다. 모두 기본으로 켜져 있습니다.

![주석이 많은 쿼리 정렬](images/15_style_comments.png)

| 체크박스 | 켜면 | 끄면 |
|---|---|---|
| **키워드 왼쪽 정렬** | `SELECT`·`FROM`·`WHERE`·`JOIN`·`GROUP BY` 를 왼쪽 끝에 두고, 내용은 같은 열에서 시작(`FROM   TB_A`) | 키워드 끝을 맞추는 오른쪽 정렬(`  FROM TB_A` / ` WHERE`) |
| **주석은 항목 위 줄로** | 항목 앞뒤 주석을 그 항목 바로 위 줄로 옮김 | 주석을 원래 자리(항목 앞·줄 끝)에 둠 |
| **긴 식 읽기 쉽게** | 짧은 스칼라 서브쿼리(80자 이하)는 한 줄, 길어진 CASE 는 `THEN` 을 `WHEN` 아래 줄로, 한 줄로 너무 긴 `WHEN` 조건은 `AND`/`OR` 마다 줄바꿈, 함수 인자는 한 줄에 들어가면 쪼개지 않음 | 서브쿼리는 늘 여러 줄로 펼치고, CASE·함수 인자는 여는 괄호·조건 끝 열에 맞춰 줄바꿈 |

`긴 식 읽기 쉽게` 예(CASE 안에 CASE, 함수 안에 서브쿼리):

```
SELECT CASE WHEN (SELECT INQR_DT FROM TEMP) <= SCH.GET_BIZDAY(SUBSTR((SELECT INQR_DT FROM TEMP), 0, 6) || '10')
            THEN CASE WHEN (SELECT MIL_YN FROM MIL) = 'Y'
                      THEN TO_CHAR(ADD_MONTHS(TO_DATE((SELECT INQR_DT FROM TEMP), 'YYYYMMDD'), -3), 'YYYYMM')
                      ELSE TO_CHAR(ADD_MONTHS(TO_DATE((SELECT INQR_DT FROM TEMP), 'YYYYMMDD'), -2), 'YYYYMM')
                 END
            ELSE 'X'
       END AS BASE_YM
```

끄면 같은 쿼리의 `(SELECT INQR_DT FROM TEMP)` 가 모두 두 줄로 펼쳐지고, 안쪽 CASE 가 바깥 THEN 뒤에 이어 붙어 화면 오른쪽 끝까지 밀립니다. 인라인 뷰(FROM 의 괄호 쿼리)와 주석·iBatis 태그가 든 서브쿼리는 이 옵션과 상관없이 펼칩니다.

주석을 옮기는 규칙
- 대상: SELECT 항목, FROM/JOIN 항목, WHERE·ON·HAVING 의 `AND`/`OR` 조건, GROUP BY·ORDER BY·SET 항목.
- 쉼표 뒤 주석(`, /* 심사방식 */ A.PRD_CD`), 항목 끝 주석(`A.CUST_NO -- 고객`), 막아 둔 옛 코드(`-- decode(...)`)가 모두 그 항목 위 줄로 갑니다. 첫 항목의 주석은 `SELECT` 위로, FROM 첫 테이블의 주석은 `FROM` 위로 갑니다. `INNER /* 주석 */ JOIN`, `JOIN /* 주석 */ 테이블` 처럼 조인 단어 사이 주석도 그 JOIN 위 줄로 갑니다.
- 주석 내용과 순서는 그대로입니다. 위치만 바뀌고, 동일성 검증(주석 순서 포함)을 거칩니다.
- 첫 조건(`WHERE` 바로 뒤)처럼 위로 올릴 자리가 없는 주석, 식 안쪽(함수 괄호 안) 주석, iBatis 태그와 맞붙은 주석은 그대로 둡니다.
- 항목 안쪽(함수 괄호 안 등)에 주석이 있는 항목은 끝 주석(`MAX(/* 최근 */ B.VAL) AS VAL /* 값 */` 의 `/* 값 */`)도 그 자리에 둡니다. 위로 올리면 안쪽 주석보다 앞에 와서 주석 순서가 바뀌기 때문입니다.
- 콤마를 줄 끝에 쓰는 쿼리(`'' AS COL01, /* 심사방식 */`)에서 콤마 뒤 줄 끝 주석은 **앞 항목**의 설명으로 봅니다. 그래서 그 주석은 앞 항목 위 줄(끄면 앞 항목 줄 끝)로 갑니다. 콤마가 줄 앞에 오는 쿼리(`, /* 심사방식 */ A.PRD_CD`)는 지금처럼 뒤 항목 설명입니다.
- iBatis 문장 중간에 막아 둔 XML 주석(`<!-- ,SUBSTR(...) AS NEXT_DT -->`)이 있어도 문장을 나누지 않고 한 문장으로 정렬합니다. 그래서 주석 앞뒤 SELECT 항목의 열이 맞고, 명세 설명도 FROM 의 테이블을 보고 답니다.
- 명세 설명(`-- 상품코드`)은 항목 오른쪽 끝에 붙고, **같은 단위끼리 같은 열**로 맞춥니다. 단위는 SELECT 컬럼 목록, FROM·JOIN 절(테이블과 ON 조건), WHERE 절, GROUP BY·ORDER BY 절이고, 하위 쿼리는 그 안에서 따로 맞춥니다. 사이에 위로 올린 주석 줄이나 설명 없는 줄(CASE 등)이 있어도 같은 단위면 같은 열입니다. 100자보다 긴 줄만 열 맞춤에서 빼고 그 줄 끝에 붙입니다.

예시 ([`sample/style_demo.sql`](../sample/style_demo.sql), 명세 [`sample/style_spec.csv`](../sample/style_spec.csv))
```sql
SELECT ''          AS COL01
       /* 심사방식 */
     , RQ.PRD_CD   AS COL02                                                    -- 상품코드
       /* 상품코드 */
     , RQ.LOAN_DCD AS COL03                                                    -- 대출구분코드
       /* 대출구분코드 */
       -- decode(rq.rqst_path_cd, '03', '1', '2') as col04, /* 채널구분 */
     , DECODE(RQ.RQST_PATH_CD, '03', '1', '23', '1', '24', '3', '2') AS COL04  -- 신청경로코드
       /* 20160106 채널구분 변경: 에이전트 실제 원장 생성시 (114) */
     , CASE WHEN RQ.RQST_PATH_CD = '114' THEN '4'
            WHEN BS.JOB_DCD = '02'       THEN '2'
            ELSE ''
       END AS COL05
       -- 고객
     , RQ.CUST_NO  AS COL06                                                    -- 고객번호
FROM   TB_LOAN_RQST RQ          -- 대출 신청
-- 기본정보
JOIN   TB_CUST_BSIC BS          -- 고객 기본
    ON BS.CUST_NO = RQ.CUST_NO  -- 고객번호
WHERE  RQ.LOAN_RQST_NO = :rqstNo  -- 대출신청번호
       /* 진행중만 */
   AND RQ.STTS_CD      <> '99'    -- 진행상태코드
```

콘솔(CLI)에서는 `-left`, `-hoist` 옵션으로 같은 모양을 씁니다.

## 4. 오류가 있을 때

![오류 표시](images/03_error.png)

- 오류가 있으면 정렬하지 않고 원문을 그대로 둡니다. 결과 칸 제목은 `원문 (오류가 있어 정렬하지 않음)`으로 바뀌고, 아래 탭은 원인이 있는 **로그** 탭으로 자동으로 바뀝니다.
- 이때 **결과 복사**를 누르면 복사하지 않고 `오류가 있어 복사하지 않았습니다`라고 알려 줍니다. 고친 뒤 다시 변환하면 원래대로 돌아옵니다.
- **로그 칸**에 `Line 줄, Column 열: 원인`(빨간 글자)과 그 줄의 내용, 문제 위치를 가리키는 `^`가 나옵니다.
- **입력 칸과 결과 칸**에는 문제 위치의 낱말(문자열이면 따옴표부터 닫는 따옴표까지, `>=` 같은 연산자는 통째로, `A.USE_YN` 처럼 점으로 이은 이름은 통째로, iBatis 태그는 `<isNotEmpty` 처럼 태그 이름까지)이 빨간색으로 칠해집니다. 고친 뒤 다시 Ctrl+Enter를 누르면 됩니다.
- 오류 문구 안에 `(Line 10, Column 1)` 처럼 관련 위치가 함께 적혀 있으면 그 자리도 **주황색**으로 칠합니다. 예: 태그 짝이 어긋나면 닫히지 않은 여는 태그는 빨강, 먼저 나온 닫는 태그는 주황. UNION 블록끼리 컬럼 수가 다르면 `UNION` 은 빨강, 아래 블록의 `SELECT` 는 주황.
- **로그 칸의 오류·경고 줄을 더블클릭**하면 입력 칸의 그 위치로 커서가 이동합니다. 그 아래 원문 발췌 줄(`5 | ...`)이나 `^` 줄을 더블클릭해도 됩니다. 문구 안의 `(Line 10, Column 1)` 부분을 더블클릭하면 그 관련 위치로 갑니다.
- **상태 줄**은 오류면 빨강, 정렬 전후 검증 실패면 주황, 변환 성공이면 초록 글자로 나옵니다.
- 위 예에서는 `DECODE(..., 'USE' 'NOT USE')`처럼 인자 사이 쉼표가 빠진 곳을 짚었습니다.

이런 오류를 잡아냅니다:
- 괄호 짝이 안 맞음
- 따옴표가 닫히지 않음. 원인일 가능성이 높은 줄도 함께 알려 줍니다.
- 쉼표가 빠졌거나 중복됨
- 절 순서가 틀림(예: WHERE 뒤에 FROM)
- FROM 누락, CASE의 END 누락
- iBatis 태그가 닫히지 않음, 태그 짝이 안 맞음, 속성이 틀렸거나 빠짐

## 5. 컬럼 추적

결과 컬럼 하나가 어디서 와서 어떻게 가공됐는지 따라가고, 그 값에 영향을 주는 부분만 남긴 **축약 쿼리**를 만들어 줍니다.

1. **추적 컬럼** 칸에 결과 컬럼 이름(또는 별칭)을 적습니다. 예: `cust_grade`. 여러 개면 `cust_grade, tx_sum`처럼 씁니다.
2. Ctrl+Enter를 누릅니다.

![컬럼 추적](images/04_trace.png)

- **로그 칸**에 추적 결과가 나옵니다.
  - 추적 경로: 최종 결과에서 인라인 뷰·WITH절을 거쳐 원천 테이블까지 단계별로 보여 줍니다.
  - 원천: 원래 값이 있는 테이블과 컬럼(예: `TB_TX_HIST.TX_AMT`)
  - 가공 로직: NVL, CASE, 집계 등 값이 바뀌는 과정을 한국어로 설명합니다.
  - 영향 조건: 그 값과 결과 행에 영향을 주는 JOIN·WHERE·GROUP BY 조건
- 아래 **컬럼 추적** 탭에 축약 쿼리가 나옵니다(탭 이름에 추적한 컬럼 수가 붙고, 변환하면 이 탭이 자동으로 열립니다). 위 결과 칸에는 전체 쿼리가 그대로 있습니다.
  - 추적한 컬럼과 상관없는 SELECT 컬럼, 쓰이지 않는 WITH 항목, 최종 ORDER BY를 뺀 완결된 쿼리입니다.
  - 행(건수)을 정하는 FROM·JOIN·WHERE·GROUP BY는 그대로 두므로, 그 컬럼의 값과 건수는 원본과 같습니다.
  - iBatis 바인드 `#brCd#`, `$sortCol$`와 `&lt;` 같은 표기는 입력 그대로 둡니다.
  - 무엇을 뺐는지는 쿼리 위의 `--` 주석에 적혀 있습니다.
  - iBatis 동적 조건은 모두 참, 즉 태그 안 내용이 모두 들어간 것으로 가정합니다.
- 추적을 끝내려면 추적 컬럼 칸을 비우고 Ctrl+Enter를 누릅니다.

축약 쿼리 예(`cust_grade` 추적):
```sql
-- 결과 컬럼 CUST_GRADE 에 영향이 없는 컬럼은 뺐습니다. 행(건수)을 정하는 FROM/JOIN/WHERE/GROUP BY 는 그대로 두었습니다.
-- 최종 ORDER BY 는 값에 영향이 없어 뺐습니다(행 순서만 다를 수 있습니다).
WITH
TX AS (
    SELECT T.ACCT_NO
         , SUM(T.TX_AMT) TX_SUM
    FROM   TB_TX_HIST T
    WHERE  T.TX_DT BETWEEN #fromDt# AND #toDt#
       AND T.TX_CD = #txCd#
    GROUP BY T.ACCT_NO
)
SELECT CASE WHEN NVL(TX.TX_SUM, 0) >= 1000000 THEN 'VIP'
            ELSE 'NORMAL'
       END CUST_GRADE
FROM   TB_ACCT A
JOIN   TB_CUST C
    ON C.CUST_NO = A.CUST_NO
LEFT JOIN TX
    ON TX.ACCT_NO = A.ACCT_NO
WHERE  A.BR_CD   = #brCd#
   AND C.CUST_NM LIKE #custNm# || '%'
   AND A.ACCT_NO IN (#acctNos#)
   AND A.OPEN_DT <= #baseDt#
```

> DISTINCT, UNION(중복 제거), FETCH FIRST처럼 컬럼을 줄이면 결과가 달라질 수 있는 쿼리는 결과 컬럼을 줄이지 않고, 그 이유를 주석으로 남깁니다.

## 6. 구조·조인 분석

SELECT가 길고 조인이 많아 한눈에 안 들어올 때 씁니다. 변환하면 로그 옆 **구조·조인 분석** 탭이 함께 채워집니다.

![구조·조인 분석](images/08_analysis.png)

로그·구조·조인 분석·쿼리 트리 탭은 글자에 색이 들어갑니다. SQL 키워드는 파랑, 쿼리 종류(메인 쿼리·인라인 뷰·서브쿼리)는 보라, 줄 번호·건수는 회색, 조인 위험·경고는 주황, 오류는 빨강, 오류 없음·검증 통과는 초록, 바인드 변수(`#x#`, `:x`)는 자주, iBatis 태그는 갈색입니다.

**구조 개요**: WITH 블록, 메인 쿼리, UNION 갈래, 인라인 뷰, 스칼라·EXISTS·IN 서브쿼리를 깊이별 트리로 보여 줍니다. 괄호 안 `(7행)`은 포매팅 결과의 줄 번호이고, **줄을 더블클릭하면 결과 창의 그 위치로 이동해 파란색으로 표시**합니다.

```
■ WITH BASE  (3행)  — FROM 2 · WHERE 조건 2
   FROM  C   CUST  기준
         A   ACCT  조인   WHERE C.CUST_ID = A.CUST_ID
■ 메인 쿼리  (19행)  — FROM 4 · WHERE 조건 3
   FROM  B   BASE (WITH)   기준
         F   TB_FEE        LEFT JOIN  ON F.ACCT_NO = B.ACCT_NO
   ...
    └ SELECT 항목 LAST_TX 의 스칼라 서브쿼리  (25행)  — FROM 1 · WHERE 조건 1
    └ WHERE 의 EXISTS 서브쿼리  (40행)  — FROM 1 · WHERE 조건 1
```

**조인 요약표**: 블록마다 FROM 항목의 별칭, 테이블(명세가 있으면 설명도), 조인 종류(기준 / JOIN / LEFT JOIN / (+) 아우터 / WHERE 조인), 조인 조건을 줄 맞춰 보여 줍니다. 콤마 조인은 WHERE 조건 중 그 테이블을 다른 테이블과 잇는 조건을 모아 보여 줍니다.

**조인 위험**(주황색, `▲`): 정적으로 확신할 수 있을 때만 알립니다.

| 위험 | 예 | 의미 |
|---|---|---|
| 카테시안 곱 의심 | `FROM A, B, C WHERE A.ID = B.ID` | C 를 앞 테이블과 잇는 조건이 없어 행 수가 곱해질 수 있습니다. |
| (+) 누락 | `A.ID = B.ID(+) AND B.USE_YN = 'Y'` | B 가 없는 행이 빠져 일반 조인처럼 동작합니다. `B.USE_YN(+) = 'Y'` 가 맞는지 확인하세요. |
| LEFT JOIN 무력화 | `LEFT JOIN B ON ... WHERE B.STATUS = 'A'` | INNER JOIN 처럼 동작합니다. 의도가 아니면 조건을 ON 으로 옮기세요. |
| ON 대상 컬럼 없음 | `JOIN D ON A.DEPT_CD = A.DEPT_CD` | ON 에 D 의 컬럼이 없습니다. 오타일 가능성이 큽니다. |
| (참고) 같은 테이블 반복 | `EMP A, EMP B` | 경고가 아니라 참고로만 적습니다. |

경고하지 않는 경우: DUAL·`(SELECT :p FROM DUAL)`·GROUP BY 없는 집계 인라인 뷰처럼 1행만 나오는 항목과의 곱, `TABLE(t.col)`·`JSON_TABLE(t.doc…)`·`LATERAL`처럼 앞 테이블을 참조하는 항목, `NVL`·`COALESCE`·`DECODE`·`CASE`·`IS NULL`·`OR`가 들어간 조건, 별칭 없는 컬럼끼리의 조건이 있어 어느 테이블인지 알 수 없을 때.

> iBatis 는 문장 태그마다 동적 조건을 모두 참으로 펼쳐 분석하고, 펼친 SQL 을 정렬 결과와 짝지어 행 번호를 붙입니다. 다른 곳에 정의된 `<include>` 조각과 `prepend` 단어는 결과 본문에 없으므로 바로 앞 줄로 이동합니다.

### 6-1. 쿼리 트리

SELECT 가 복잡해서 어디가 어디 안인지 헷갈릴 때 씁니다. 변환하면 **쿼리 트리** 탭에 쿼리 구조가 트리로 나옵니다.

![쿼리 트리](images/17_skeleton.png)

- 마디 순서는 쿼리와 같습니다: `SELECT`(결과 컬럼 이름) → `FROM`(테이블·조인·인라인 뷰) → `WHERE`(조건) → `GROUP BY`·`ORDER BY`.
- 인라인 뷰, 스칼라 서브쿼리(`스칼라 서브쿼리 → 결과 컬럼`), WHERE 안의 `IN`·`EXISTS` 서브쿼리, WITH 절, UNION 갈래가 각각 하위 마디로 들어갑니다.
- 조건은 한 줄에 하나씩 보여 주고, 서브쿼리는 `(SELECT …)` 로 줄여 적은 뒤 그 아래에 펼칩니다. 서브쿼리가 없는 조건 목록은 처음에 접혀 있습니다.
- 마디를 **더블클릭**하면 포매팅 결과의 그 줄로 이동합니다(`메인 쿼리` 처럼 묶음 마디는 첫 하위 마디 줄로). **모두 펼치기** 는 전부 펼치고, **모두 접기** 는 문장 줄(메인 쿼리)만 남기고 접습니다. **조건만 접기** 는 처음 모양(조건 목록만 접힘)으로 돌립니다.
- 명세가 있으면 테이블 옆에 테이블 설명(`-- 계좌 원장`)도 붙습니다.
- iBatis 는 동적 조건이 모두 참이라고 가정하고 문장(`<select id=…>`)마다 트리를 만듭니다. 더블클릭 이동도 됩니다(`<include>` 조각은 그 태그 근처로 이동).
- 콘솔에서는 `-skeleton` 옵션으로 같은 트리를 글자로 출력합니다.

예시 ([`sample/skeleton_demo.sql`](../sample/skeleton_demo.sql), `-skeleton` 출력)
```text
메인 쿼리
├ SELECT DM_BAN_YN, TX_CNT  (2개)
│  └ 스칼라 서브쿼리 → TX_CNT
│     ├ SELECT COUNT(*)
│     ├ FROM
│     │  └ TB_TX_HIST T
│     └ WHERE  조건 1개
│        └ T.ACCT_NO = A.ACCT_NO
├ FROM
│  ├ A  인라인 뷰
│  │  ├ SELECT ACCT_NO, DM_BAN_YN  (2개)
│  │  ├ FROM
│  │  │  ├ TB_CUST_INFO INFO
│  │  │  └ LEFT OUTER JOIN TB_ACCT_BAL BAL  ON INFO.CUST_NO = BAL.CUST_NO
│  │  └ WHERE  조건 1개
│  │     └ BAL.ACCT_NO = :acctNo
│  └ LEFT OUTER JOIN B  인라인 뷰  ON A.ACCT_NO = B.ACCT_NO
│     ├ SELECT ACCT_NO, RCVY_STTS_CD  (2개)
│     ├ FROM
│     │  ├ TB_DEBT_RGLT DR
│     │  └ INNER JOIN TB_CRDT_RCVY RC  ON (RC.CUST_NO = DR.CUST_NO AND RC.RGLT_SEQ = DR.RGLT_SEQ)
│     └ WHERE  조건 3개
│        ├ DR.ACCT_NO = :acctNo
│        ├ DR.RGLT_DCD = '02'
│        └ DR.RGLT_SEQ = (SELECT …)
│           └ 서브쿼리
│              ├ SELECT MAX(X.RGLT_SEQ)
│              ├ FROM
│              │  └ TB_DEBT_RGLT X
│              └ WHERE  조건 2개
│                 ├ X.CUST_NO = DR.CUST_NO
│                 └ X.ACCT_NO = DR.ACCT_NO
└ WHERE  조건 1개
   └ EXISTS (SELECT …)
      └ EXISTS 서브쿼리
         ├ SELECT 1
         ├ FROM
         │  └ TB_ACCT C
         └ WHERE  조건 2개
            ├ C.ACCT_NO = A.ACCT_NO
            └ C.STAT_CD = '01'
```

## 7. 테이블 명세 (정렬 결과에 컬럼 설명 달기)

명세를 등록해 두면 정렬 결과에서 테이블·컬럼 옆에 `-- 설명` 주석이 붙고, 컬럼 추적 설명에도 `거래금액(TX_AMT)`처럼 쓰입니다.

![명세가 적용된 결과](images/07_spec_result.png)

등록 순서를 캡처로 따라 하는 6단계, 명세 전·후 비교 화면, 설명이 붙는 규칙은 **[테이블 명세 등록·적용 예시](SPEC_EXAMPLES.md)** 에 따로 정리했습니다.

### 7-1. 명세 편집 창

**테이블 명세 편집…** 버튼을 누르면 열립니다.

![명세 편집 창](images/06_spec_editor.png)

- **① 왼쪽(테이블)**: 테이블을 등록하고 스키마와 테이블 설명을 적습니다. 스키마는 비워 둬도 됩니다.
- **② 오른쪽(컬럼)**: 왼쪽에서 고른 테이블의 컬럼과 설명을 적습니다.
- 표의 칸을 더블클릭하면 고칠 수 있습니다. **Delete** 키는 선택한 행을 지웁니다.
- **쿼리에서 가져오기**: 입력 칸의 쿼리에 나오는 테이블과 컬럼을 설명이 빈 채로 미리 등록합니다. 그러면 설명만 채우면 됩니다.
- **CSV/명세 파일 불러오기…**: DB 도구에서 내보낸 CSV(테이블명·컬럼명·설명 열), 탭 구분 TXT, `테이블,컬럼,설명` 명세 파일을 읽어 옵니다. 열·제목줄·인코딩(UTF-8/UTF-16/MS949)은 자동으로 맞추고, 이미 있는 테이블·컬럼은 설명을 덮어씁니다. 수만 줄일 때는 붙여넣기보다 이쪽이 편합니다([방법](SPEC_EXAMPLES.md#행이-많을-때-csv-로-내보내-불러오기)).
- **검색(Ctrl+F)**: 창 맨 위 검색칸에 적으면 테이블명·스키마·테이블 설명·컬럼명·컬럼 설명에서 찾아 걸러 보여 줍니다([아래](#7-1-1-명세-검색)).
- 등록한 내용은 고칠 때마다(0.5초 뒤) 바로 저장되므로, 이클립스의 Terminate 로 강제로 꺼도 유지됩니다. 저장하지 못하면 아래 상태 줄에 주황 글자로 `명세를 저장하지 못했습니다`가 나옵니다. 저장 위치는 프로젝트 폴더(`classes`·`bin` 의 위 폴더, JAR 로 실행하면 JAR 가 있는 폴더)의 `.sqlmate-spec.tsv`이고, 명세 편집 창을 처음 열면 아래 상태줄에 실제 경로가 나옵니다. 이름을 바꾸기 전의 `.sqlformatter-spec.tsv` 만 있으면 그 파일을 그대로 읽어 오고, 이후 저장은 `.sqlmate-spec.tsv` 로 합니다(예전 파일은 지우지 않습니다). 명세는 이 프로젝트 폴더의 파일만 읽습니다. 사용자 폴더(`C:\Users\<로그인ID>\`) 등 프로젝트 밖에 있는 명세 파일은 읽지 않으니, 예전 파일을 쓰려면 프로젝트 폴더로 직접 복사하세요.

#### 7-1-1. 명세 검색

![명세 검색](images/16_spec_search.png)

- 검색칸(①)에 적으면 0.2초 뒤 바로 걸러집니다. 대소문자는 가리지 않고, 글자 일부만 적어도 됩니다(`acct` → `TB_ACCT`, `ACCT_NO`).
- 왼쪽 표에는 테이블 자체(이름·스키마·설명)나 컬럼 중 하나라도 걸린 테이블만 남습니다. 오른쪽 표에는 걸린 컬럼만 보입니다. 테이블 이름·설명으로 걸린 테이블은 컬럼을 모두 보여 줍니다.
- 낱말을 띄어 쓰면 **모두 포함**한 것만 찾습니다. `CTMT 계좌번호` 는 이름에 CTMT 가 들어간 테이블의, 설명이 계좌번호인 컬럼을 찾습니다. `BIZSB` 처럼 스키마로도 찾을 수 있습니다.
- 아래 상태줄(②)에 일치한 테이블·컬럼 수가 나오고, 오른쪽 제목에 `컬럼 5개 중 검색 일치 1개` 처럼 나옵니다.
- **Enter** 는 결과 표로 이동, **Esc** 는 검색을 지워 전체를 다시 보여 줍니다. 검색 중에 테이블·컬럼을 추가하면 새 줄이 보이도록 검색을 지웁니다.
- 검색은 보이는 줄만 거릅니다. 정렬에 쓰는 명세는 그대로 전체입니다.

### 7-2. 여러 줄 한 번에 붙여넣기 (DB에서 가져오기 추천)

DB 도구에서 아래를 조회하고, 결과 그리드를 Ctrl+A → Ctrl+C로 복사합니다.

```sql
SELECT TABLE_NAME, NULL AS COLUMN_NAME, COMMENTS     -- 테이블 설명
  FROM ALL_TAB_COMMENTS
 WHERE OWNER = 'BIZSB'            -- 실제 스키마로 바꾸세요
UNION ALL
SELECT TABLE_NAME, COLUMN_NAME, COMMENTS             -- 컬럼 설명
  FROM ALL_COL_COMMENTS
 WHERE OWNER = 'BIZSB'
 ORDER BY 1, 2 NULLS FIRST;
```

테이블 설명과 컬럼 설명이 한 결과로 나옵니다. 컬럼명이 빈 줄이 테이블 설명입니다. 필요한 범위만 가져오려면 두 WHERE 모두에 `AND TABLE_NAME LIKE 'TB_%'` 를 붙이세요.

명세 편집 창의 표를 한 번 클릭하고 **Ctrl+V**를 누르면 붙여넣기 창이 뜹니다.

붙여넣기 창 맨 위 **DB 에서 한 번에 가져오기** 칸에 이 조회 쿼리가 들어 있습니다. 스키마(OWNER)를 적으면 `ALL_TAB_COMMENTS`/`ALL_COL_COMMENTS` 기준으로 바뀌고, **[쿼리 복사]** 버튼으로 복사해 DB 도구에서 실행하면 됩니다. 처음이라면 **여러 줄 붙여넣기…** 버튼으로 이 창을 먼저 열고, 쿼리를 복사해 실행한 결과를 가운데 칸에 붙여넣으면 됩니다.

![붙여넣기 미리보기](images/05_spec_paste.png)

- 어느 열이 테이블명·컬럼명·설명이고 첫 줄이 제목줄인지는 자동으로 맞춰 놓습니다. 제목줄 없이 데이터만 복사해도 됩니다(틀리면 **첫 줄은 제목줄(건너뜀)** 체크로 바꿈). 미리보기로 확인하고 **적용**(Enter)을 누르면 됩니다.
- 열이 잘못 잡혔으면 아래 콤보박스에서 바꿉니다.
- 엑셀 명세서(`No / 컬럼ID / 컬럼명 / 타입` 등), 쉼표 구분, 공백 구분, `TB_ACCT.ACCT_NO 계좌번호` 형식도 됩니다.
- 테이블명 열이 있으면 테이블도 자동으로 등록됩니다. 없으면 왼쪽에서 고른 테이블에 들어갑니다.
- 설명이 빈 값, `(null)`, `{null}`이면 설명 없이 등록됩니다.
- 같은 컬럼을 다시 붙여넣으면 행이 늘지 않고 설명만 바뀝니다.
- 컬럼명이 빈 줄은 테이블 설명으로 들어갑니다(왼쪽 표의 **테이블 설명** 칸). 정렬할 때 `FROM TB_ACCT -- 계좌 원장` 처럼 주석으로 붙습니다.

### 7-3. 스키마 지정과 스키마.테이블명 정렬

명세의 테이블에 스키마(OWNER)를 적어 두면, 정렬할 때 쿼리의 테이블명 앞에 스키마를 붙여 줍니다.

- **스키마를 넣는 방법**
  - 붙여넣기 창의 **스키마(OWNER)** 칸에 `BIZSB` 를 적으면 조회 쿼리가 `OWNER || '.' || TABLE_NAME` 으로 바뀌어, 결과를 붙여넣을 때 스키마까지 함께 들어갑니다.
  - 이미 등록한 테이블은 왼쪽 표의 **스키마** 칸을 더블클릭해 적습니다.
  - 명세 파일에서는 테이블 칸에 `BIZSB.TB_ACCT` 처럼 적습니다.
- **정렬할 때**: 맨 위 **테이블명에 스키마 붙이기(명세 기준)** 가 켜져 있으면 FROM·JOIN·INTO·UPDATE·MERGE USING 자리의 `TB_ACCT` 를 `BIZSB.TB_ACCT` 로 바꿔 정렬합니다. 로그 칸에 `스키마 붙임(명세 기준): TB_ACCT → BIZSB.TB_ACCT` 처럼 무엇을 바꿨는지 나옵니다(위 7장 첫 그림).
- 바꾸지 않는 것: WITH 이름, 이미 스키마가 붙은 테이블, 명세에 스키마가 없는 테이블, `EXTRACT(YEAR FROM dt)` 같은 함수 안의 FROM, `TB_ACCT.ACCT_NO` 처럼 컬럼 앞에 붙은 테이블명.
- 스키마를 붙인 결과가 해석·검증에 실패하면 원본 그대로 정렬하고 경고합니다. 원본 쿼리에 오류가 있으면 스키마를 붙이지 않습니다.
- 끄면 지금까지처럼 테이블명을 그대로 둡니다. 콘솔에서는 `-schema` 옵션을 주면 켜집니다.

## 8. 단축키 정리

| 키 | 위치 | 동작 |
|---|---|---|
| Ctrl+Enter | 창 어디서나 | 변환 |
| 더블클릭 | 로그 칸의 오류·경고 줄 | 입력 칸의 그 위치로 이동 |
| Enter | 추적 컬럼 칸 | 변환 |
| Ctrl+Z / Ctrl+Y | 입력 칸 | 되돌리기 / 다시 하기 (글자 단위. [붙여넣기] 버튼으로 바꾼 것은 한 번에 되돌림) |
| Ctrl+V | 명세 편집 창의 표 | 여러 줄 붙여넣기 창 열기 |
| Enter | 붙여넣기 창 | 적용 |
| Delete | 명세 편집 창의 표 | 선택한 행 삭제 |
| Ctrl+F | 명세 편집 창 | 검색칸으로 이동 |
| Enter / Esc | 명세 검색칸 | 결과 표로 이동 / 검색 지우기 |

## 9. 자주 묻는 것

- **로그에 "정렬 전후 토큰이 달라 원본을 그대로 두었습니다"가 나와요.** 정렬하다 무언가 바뀔 뻔해서 원본을 돌려준 것입니다. 결과는 안전합니다. 그 쿼리를 보내 주시면 원인을 고치겠습니다.
- **한글이 깨져 보여요.** 실행할 때 `-Dfile.encoding=UTF-8`을 붙였는지 확인하세요. 이클립스에서 소스를 열 때 깨지면 [참고 문서의 "인코딩 안내"](REFERENCE.md#인코딩-안내-eclipse--ms949-환경)를 참고하세요.
- **컬럼을 찾을 수 없다고 나와요.** 최종 SELECT의 결과 이름(별칭)으로 적어야 합니다. 같은 이름이 여럿이면 후보 목록이 나오니 `X.SAL_GRADE`처럼 별칭을 붙여 적으세요.
- **`SELECT *`나 별칭 없는 컬럼은 "확인 불가"로 나와요.** 명세 없이는 원천을 알 수 없어서 추측하지 않습니다. 테이블 명세를 등록하면 확인할 수 있는 범위가 늘어납니다.
