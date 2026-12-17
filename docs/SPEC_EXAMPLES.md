# 테이블 명세 등록·적용 예시

테이블 명세(테이블·컬럼 설명, 스키마)를 등록하는 순서를 화면으로 따라 하고, 등록하면 정렬 결과가 어떻게 달라지는지 예시로 보여 줍니다.
빨간 테두리와 번호가 누를 곳·볼 곳입니다.

> 이 문서의 텍스트 결과와 캡처는 화면 기본 모양(**키워드 왼쪽 정렬 + 주석은 항목 위 줄로**) 기준입니다. 설정창에서 두 옵션을 바꾸면 키워드 오른쪽 정렬·주석 제자리 모양이 됩니다. **긴 식 읽기 쉽게**는 이 예시들에서 켜든 끄든 모양이 같습니다([정렬 스타일](GUI_GUIDE.md#3-1-정렬-스타일-키워드-왼쪽-정렬-주석은-항목-위-줄로)).

- [따라 하기: 명세 등록부터 적용까지](#따라-하기-명세-등록부터-적용까지)
- [행이 많을 때: CSV 로 내보내 불러오기](#행이-많을-때-csv-로-내보내-불러오기)
- [다른 등록 방법](#다른-등록-방법)
- [예시에 쓴 명세](#예시에-쓴-명세)
- [예시 1. 명세 전과 후](#예시-1-명세-전과-후)
- [예시 2. 설명을 붙이는 곳과 붙이지 않는 곳](#예시-2-설명을-붙이는-곳과-붙이지-않는-곳)
- [예시 3. iBatis 쿼리](#예시-3-ibatis-쿼리)
- [적용 규칙 정리](#적용-규칙-정리)

## 따라 하기: 명세 등록부터 적용까지

처음 한 번만 하면 됩니다. 등록한 명세는 프로그램을 닫아도 남아 있습니다(프로젝트 폴더의 `.sqlmate-spec.tsv`).

### 1단계. 컬럼 설명 등록 창 열기

정렬할 쿼리를 왼쪽 입력 칸에 넣고, 위쪽 **컬럼 설명 등록…** 버튼(①)을 누릅니다. 버튼의 괄호 안에 지금 등록된 테이블·컬럼 수가 나옵니다(처음엔 0).

![1단계: 컬럼 설명 등록 창 열기](images/13_step1_open_editor.png)

### 2단계. 여러 줄 붙여넣기 창 열기

컬럼 설명 등록 창이 열리면 오른쪽(컬럼 쪽) 아래 **여러 줄 붙여넣기…**(②)를 누릅니다.

![2단계: 여러 줄 붙여넣기](images/13_step2_editor_empty.png)

### 3단계. 조회 쿼리 복사해서 DB 도구에서 실행

붙여넣기 창 맨 위에 DB 에서 테이블·컬럼 설명을 한 번에 가져오는 조회 쿼리가 들어 있습니다.

1. 오른쪽 **스키마(OWNER)** 칸에 `MYAPP` 처럼 실제 스키마를 적습니다(③). 쿼리가 `ALL_TAB_COMMENTS`/`ALL_COL_COMMENTS` 와 `OWNER || '.' || TABLE_NAME` 으로 바뀝니다. 비워 두면 내 계정 테이블(`USER_…`)을 스키마 없이 가져옵니다.
2. **쿼리 복사**(④)를 눌러 SQL Developer·Toad·Orange 에 붙여넣고 실행합니다. 일부 테이블만 필요하면 쿼리 안의 `-- AND TABLE_NAME LIKE 'TB_%'` 두 줄의 주석을 풀어 고칩니다.
3. 결과 그리드를 한 번 클릭하고 **Ctrl+A → Ctrl+C** 로 전체를 복사합니다. 제목줄(`TABLE_NAME COLUMN_NAME COMMENTS`)은 같이 복사돼도, 빠져도 됩니다. 첫 줄이 제목인지는 자동으로 판단하고, 미리보기 아래 **첫 줄은 제목줄(건너뜀)** 체크로 바꿀 수 있습니다. NULL 이 빈 칸·`(null)`·`{null}` 로 복사돼도 같게 처리합니다.

![3단계: 스키마 입력과 쿼리 복사](images/13_step3_query_copy.png)

### 4단계. 결과 붙여넣고 적용

1. 가운데 칸을 클릭하고 **Ctrl+V**(⑤) 합니다.
2. 아래 **미리보기**(⑥)에서 1열=테이블명, 2열=컬럼명, 3열=설명으로 잡혔는지 봅니다. 컬럼명이 빈 줄은 테이블 설명입니다. 맨 아래에 `컬럼 10개 · 테이블 설명 3개 (새 테이블 3개 자동 등록)` 처럼 무엇이 들어갈지 나옵니다. 열이 잘못 잡혔으면 아래 콤보박스에서 바꿉니다.
3. **적용**(⑦) 또는 Enter 를 누릅니다.

![4단계: 붙여넣기와 적용](images/13_step4_paste_apply.png)

### 5단계. 등록 결과 확인하고 닫기

왼쪽 표에 테이블·스키마·테이블 설명이, 테이블을 고르면 오른쪽에 컬럼 설명이 보입니다. 칸을 더블클릭하면 고칠 수 있습니다. 확인했으면 **닫기**(⑧)를 누릅니다. 행이 많으면 창 맨 위 **검색칸(Ctrl+F)** 에 테이블명·컬럼명·설명 일부를 적어 찾을 수 있습니다([명세 검색](GUI_GUIDE.md#7-1-1-명세-검색)).

![5단계: 등록된 명세](images/13_step5_editor_filled.png)

### 6단계. 변환

**변환**(⑨, Ctrl+Enter)을 누르면 오른쪽 결과에 설명 주석과 `스키마.테이블` 이 붙어 나옵니다.
정렬·주석 설정의 **테이블 스키마** 는 기본이 "명세 기준으로 붙이기"이고, "붙이지 않기"면 테이블명은 그대로 두고 설명만 붙입니다. 로그 칸 둘째 줄에 바꾼 테이블명이 나옵니다.

![6단계: 변환 결과](images/13_step6_result.png)

## 행이 많을 때: CSV 로 내보내 불러오기

스키마 전체처럼 결과가 수만 줄이면 그리드 복사·붙여넣기보다 CSV 파일로 내보내 불러오는 쪽이 편합니다. 8만 줄 기준 1초 안팎이면 들어갑니다.

1. 붙여넣기 창에서 **쿼리 복사**한 조회 쿼리(3단계와 같은 쿼리)를 DB 도구에서 **UNION ALL 아래까지 전체** 실행합니다.
2. 결과를 CSV 로 내보냅니다. 도구마다 메뉴 이름이 조금 다릅니다.
   - Orange·Toad: 결과 그리드에서 오른쪽 클릭 → 내보내기(Export / Save As) → CSV
   - SQL Developer: 결과 그리드에서 오른쪽 클릭 → 익스포트(Export) → 형식 `csv`
   - 열은 쿼리 그대로 `TABLE_NAME, COLUMN_NAME, COMMENTS` 3개면 됩니다. 제목줄은 있어도 없어도 되고, 행 번호 같은 열이 더 붙어도 열을 알아서 찾습니다.
3. SqlMate 의 컬럼 설명 등록 창 오른쪽 아래 **CSV/명세 파일 불러오기…**(①)에서 그 파일을 고릅니다.
4. 아래 상태줄(②)에 `테이블 +N, 컬럼 +N, 덮어쓴 설명 N (줄 수, 인코딩)` 이 나오면 끝입니다.

![CSV 불러오기 결과](images/14_csv_import.png)

불러올 때 규칙
- **겹치면 덮어씁니다.** 이미 등록된 테이블·컬럼은 설명을 파일의 값으로 바꾸고, 스키마도 파일 값으로 바꿉니다. 파일의 설명이 비어 있으면 기존 설명을 지우지 않고 그대로 둡니다.
- 처음부터 파일 내용만 남기려면 먼저 **모두 비우기** 를 누른 뒤 불러옵니다.
- 컬럼명이 빈 줄(또는 `(null)`)은 테이블 설명입니다.
- 인코딩은 자동입니다. UTF-8(BOM 있어도 됨), UTF-16(Orange·Toad 의 "유니코드" 내보내기), MS949(ANSI, 한글 윈도우 기본) 중에서 알아서 고릅니다. 상태줄 괄호 안에 어떤 인코딩으로 읽었는지 나옵니다.
- 제목줄이 `OWNER||'.'||TABLE_NAME` 처럼 식 그대로여도 테이블명 열로 알아봅니다.
- 잘못 불러와 이상한 테이블이 잔뜩 생겼으면 **모두 비우기** 를 누르고 다시 불러오면 됩니다.
- 설명 안의 쉼표, 따옴표, 줄바꿈(여러 줄 코멘트)도 됩니다. 줄바꿈은 공백 한 칸으로 바뀝니다.
- 탭으로 구분된 TXT, 예전 명세 파일 형식(`TABLE,COLUMN,DESC`, `TABLE.COLUMN 설명`)도 같은 버튼으로 불러옵니다.

## 다른 등록 방법

| 방법 | 언제 | 하는 법 |
|---|---|---|
| DB 조회 결과 붙여넣기 | 가장 빠름 (위 따라 하기) | 여러 줄 붙여넣기 → 조회 쿼리 실행 결과 Ctrl+V |
| 엑셀·명세서 복사 | DB 를 조회할 수 없을 때 | 명세서의 `테이블 / 컬럼 / 설명` 열을 복사해 같은 창에 Ctrl+V. 열 순서·제목줄은 자동으로 맞추고, 틀리면 콤보박스로 바꿉니다. |
| 쿼리에서 가져오기 | 지금 쿼리에 쓰인 것만 빨리 | 컬럼 설명 등록 창 **쿼리에서 가져오기** → 입력 칸 쿼리의 테이블·컬럼이 설명 빈 채로 등록됨 → 설명 칸만 더블클릭해 채움 |
| CSV 파일 불러오기 | 행이 수만 줄일 때, 팀에서 명세 파일을 나눠 쓸 때 | DB 도구에서 결과를 CSV 로 내보내기 → **CSV/명세 파일 불러오기…** ([위 절](#행이-많을-때-csv-로-내보내-불러오기), 예: [`sample/spec_myapp.csv`](../sample/spec_myapp.csv)) |
| 직접 입력 | 한두 개 고칠 때 | **테이블 추가** / **컬럼 추가** 후 칸 더블클릭 |

## 예시에 쓴 명세

DB 에서 테이블·컬럼 코멘트를 조회해 붙여넣은 결과와 같습니다. 컬럼명이 빈 줄이 테이블 설명입니다.
파일로는 [`sample/spec_myapp.csv`](../sample/spec_myapp.csv) 에 있습니다.

| 테이블 | 컬럼 | 설명 |
|---|---|---|
| MYAPP.TB_ITEM | | 상품 기본 |
| MYAPP.TB_ITEM | ITEM_NO / SH_CD / CUST_NO / OPEN_DT / STK | 상품번호 / 매장코드 / 고객번호 / 등록일자 / 재고 |
| MYAPP.TB_CUST | | 고객 기본 |
| MYAPP.TB_CUST | CUST_NO / CUST_NM | 고객번호 / 고객명 |
| MYAPP.TB_OD_HIST | | 주문 내역 |
| MYAPP.TB_OD_HIST | ITEM_NO / OD_DT / OD_AMT | 상품번호 / 주문일자 / 주문금액 |

## 예시 1. 명세 전과 후

입력 ([`sample/spec_demo.sql`](../sample/spec_demo.sql))
```sql
select a.item_no, c.cust_nm, a.stk, sum(t.od_amt) od_sum
  from tb_item a
  join tb_cust c on c.cust_no = a.cust_no
  left join tb_od_hist t on t.item_no = a.item_no and t.od_dt >= :fromDt
 where a.sh_cd = :shCd
 group by a.item_no, c.cust_nm, a.stk
 order by a.item_no
```

**명세 없이 정렬**: 정렬만 됩니다.

![명세 없이 정렬](images/09_spec_before.png)

```sql
SELECT A.ITEM_NO
     , C.CUST_NM
     , A.STK
     , SUM(T.OD_AMT) OD_SUM
FROM   TB_ITEM A
JOIN   TB_CUST C
    ON C.CUST_NO = A.CUST_NO
LEFT JOIN TB_OD_HIST T
    ON T.ITEM_NO = A.ITEM_NO
   AND T.OD_DT   >= :fromDt
WHERE  A.SH_CD = :shCd
GROUP BY A.ITEM_NO
     , C.CUST_NM
     , A.STK
ORDER BY A.ITEM_NO
```

**명세 등록 후 정렬** (정렬·주석 설정의 **테이블 스키마** 붙이기, 기본)

![명세 적용 후](images/10_spec_after.png)

```sql
-- 테이블: A=상품 기본, C=고객 기본, T=주문 내역
SELECT A.ITEM_NO             -- 상품번호
     , C.CUST_NM             -- 고객명
     , A.STK                 -- 재고
     , SUM(T.OD_AMT) OD_SUM  -- 주문금액
FROM   MYAPP.TB_ITEM A        -- [테이블] 상품 기본
JOIN   MYAPP.TB_CUST C        -- [테이블] 고객 기본
    ON C.CUST_NO = A.CUST_NO  -- 조인: 고객번호
LEFT JOIN MYAPP.TB_OD_HIST T  -- [테이블] 주문 내역
    ON T.ITEM_NO = A.ITEM_NO  -- 조인: 상품번호
   AND T.OD_DT   >= :fromDt   -- 조인: 주문일자
WHERE  A.SH_CD = :shCd  -- 매장코드
GROUP BY A.ITEM_NO  -- 상품번호
     , C.CUST_NM    -- 고객명
     , A.STK        -- 재고
ORDER BY A.ITEM_NO  -- 상품번호
```

달라진 점
- 쿼리 맨 위의 **별칭표**(`-- 테이블: A=상품 기본, C=고객 기본, …`)는 정렬·주석 설정에서 **테이블 별칭표** 를 **SELECT마다 달기** 로 골랐을 때만 붙습니다(기본은 끔). SELECT 의 `A.`·`C.` 가 어느 테이블인지 여기서 바로 봅니다. 별칭이 없으면 테이블명(`TB_ITEM=상품 기본`)으로 적고, 120자를 넘으면 `-- 테이블:` 줄을 하나 더 씁니다. 다시 정렬해도 같은 별칭표를 또 붙이지 않습니다.
  **블록마다 그 블록의 테이블만** 적습니다. 바깥 쿼리 테이블은 맨 위에, 괄호 안 서브쿼리·인라인 뷰·WITH 항목의 테이블은 그 여는 괄호 옆에 따로 적습니다.
  ```sql
  -- 테이블: O=주문
  SELECT O.ORDER_NO  -- 주문번호
       , ( -- 테이블: I=주문상품
          SELECT MAX(I.QTY)  -- 수량
            FROM TB_ORDER_ITEM I  -- [테이블] 주문상품
           WHERE I.ORDER_NO = O.ORDER_NO) MAX_QTY  -- 주문번호
    FROM TB_ORDER O  -- [테이블] 주문
  ```
  UNION 갈래처럼 괄호 안이 아닌 블록은 맨 위 별칭표에 함께 적습니다(`O=주문, O=고객`).
- FROM·JOIN 의 테이블 옆에 **테이블 설명**이 `-- [테이블] 상품 기본` 처럼 붙었습니다. 컬럼 설명과 헷갈리지 않게 `[테이블]` 을 앞에 씁니다.
- ON 조건 옆 컬럼 설명은 `-- 조인: 고객번호` 처럼 `조인:` 을 앞에 씁니다. ON 안 서브쿼리의 WHERE 는 조인 조건이 아니므로 `조인:` 없이 보통 컬럼 설명으로 붙습니다.
- SELECT 항목, WHERE 조건, GROUP BY·ORDER BY 항목 옆에는 **컬럼 설명**이 그대로(`-- 상품번호`) 붙었습니다. `SUM(T.OD_AMT)` 처럼 함수로 감싼 컬럼도 컬럼이 하나면 붙습니다.
- 표기는 ASCII `[ ]`·`:` 만 써서 MS949 파일과 iBatis XML 에서도 깨지지 않습니다.
- 명세에 스키마가 있어서 `TB_ITEM` 가 `MYAPP.TB_ITEM` 로 바뀌었습니다. 로그 칸 둘째 줄에 `스키마 붙임(명세 기준): TB_ITEM → MYAPP.TB_ITEM, …` 로 무엇을 바꿨는지 나옵니다. 정렬·주석 설정에서 테이블 스키마를 "붙이지 않기"로 고르면 테이블명은 그대로 두고 설명만 붙입니다.
- 설명 주석은 **같은 단위끼리 같은 열**로 맞춥니다. SELECT 컬럼 목록, FROM·JOIN 절(테이블과 ON 조건), WHERE 절, GROUP BY·ORDER BY 절이 각각 한 단위이고, 하위 쿼리는 그 안에서 따로 맞춥니다. 100자보다 긴 줄만 그 줄 끝에 바로 붙입니다.
- 테이블 뒤에 이미 주석이 있는 줄(`FROM TB_ITEM A /* 상품 */`)에는 설명을 덧붙이지 않습니다. 정렬·주석 설정에서 원래 주석 위치를 **항목 위 줄로** 로 두면 그 주석이 위 줄로 옮겨지고 테이블 옆에 설명이 붙습니다.

## 예시 2. 설명을 붙이는 곳과 붙이지 않는 곳

명세에 없는 컬럼(`HOLD_AMT`)과 테이블(`TB_ETC`)이 섞인 쿼리입니다.

```sql
select item_no, a.stk - nvl(a.hold_amt, 0) avail_amt, c.cust_nm || '(' || a.cust_no || ')' cust_info, x.etc_cd
  from tb_item a, tb_cust c, tb_etc x
 where a.cust_no = c.cust_no
   and a.open_dt between :f and :t
   and x.item_no = a.item_no
```

![설명을 붙이는 규칙](images/11_spec_rules.png)

```sql
-- 테이블: A=상품 기본, C=고객 기본
SELECT ITEM_NO  -- 상품번호
     , A.STK - NVL(A.HOLD_AMT, 0)           AVAIL_AMT
     , C.CUST_NM || '(' || A.CUST_NO || ')' CUST_INFO
     , X.ETC_CD
FROM   MYAPP.TB_ITEM A  -- [테이블] 상품 기본
     , MYAPP.TB_CUST C  -- [테이블] 고객 기본
     , TB_ETC X
WHERE  A.CUST_NO = C.CUST_NO        -- 고객번호
   AND A.OPEN_DT BETWEEN :f AND :t  -- 등록일자
   AND X.ITEM_NO = A.ITEM_NO
```

| 줄 | 결과 | 이유 |
|---|---|---|
| `SELECT ITEM_NO` | 상품번호 | 별칭이 없어도 FROM 의 테이블 중 명세에 `ITEM_NO` 가 있는 테이블이 하나(TB_ITEM)뿐이라 찾았습니다. |
| `A.STK - NVL(A.HOLD_AMT, 0)` | 없음 | 컬럼이 둘 쓰인 식은 어느 설명을 쓸지 정할 수 없어 붙이지 않습니다. |
| `C.CUST_NM \|\| … A.CUST_NO …` | 없음 | 같은 이유(컬럼 둘). |
| `X.ETC_CD`, `TB_ETC X` | 없음 | 명세에 없는 테이블입니다. 스키마도 붙이지 않습니다. |
| `A.CUST_NO = C.CUST_NO` | 고객번호 | 조건은 **왼쪽 컬럼** 기준입니다. |
| `X.ITEM_NO = A.ITEM_NO` | 없음 | 왼쪽 `X.ITEM_NO` 가 명세에 없는 테이블의 컬럼입니다. |

명세에 없는 테이블·컬럼은 로그 칸에 `[경고]` 로 알려 주고, 입력 칸의 해당 위치를 노랗게 표시합니다. 정렬은 그대로 진행합니다.
스키마를 붙여 정렬했더라도 경고의 `Line, Column` 은 **입력한 원문 기준**입니다.

```text
- [경고] Line 1, Column 31: 명세에 없는 컬럼입니다: TB_ITEM.HOLD_AMT
1 | select item_no, a.stk - nvl(a.hold_amt, 0) avail_a ...
  |                               ^
- [경고] Line 2, Column 30: 명세에 없는 테이블입니다: TB_ETC
2 |   from tb_item a, tb_cust c, tb_etc x
  |                              ^
```

## 예시 3. iBatis 쿼리

iBatis 도 같습니다. 동적 태그 안의 조건에도 설명이 붙고, 태그 밖 텍스트·`#바인드#`·CDATA 는 그대로 둡니다.

```xml
<select id="selectItemList" parameterClass="map" resultClass="hashmap">
select a.item_no, c.cust_nm, a.stk
  from tb_item a, tb_cust c
 where a.cust_no = c.cust_no
 <isNotEmpty prepend="AND" property="shCd"> a.sh_cd = #shCd# </isNotEmpty>
 <isNotEmpty prepend="AND" property="openDt"> a.open_dt <![CDATA[ >= ]]> #openDt# </isNotEmpty>
</select>
```

![iBatis 에 명세 적용](images/12_spec_ibatis.png)

```xml
<select id="selectItemList" parameterClass="map" resultClass="hashmap">
    -- 테이블: A=상품 기본, C=고객 기본
    SELECT A.ITEM_NO  -- 상품번호
         , C.CUST_NM  -- 고객명
         , A.STK      -- 재고
    FROM   MYAPP.TB_ITEM A  -- [테이블] 상품 기본
         , MYAPP.TB_CUST C  -- [테이블] 고객 기본
    WHERE  A.CUST_NO = C.CUST_NO  -- 고객번호
       <isNotEmpty prepend="AND" property="shCd">
           A.SH_CD   = #shCd#     -- 매장코드
       </isNotEmpty>
       <isNotEmpty prepend="AND" property="openDt">
           A.OPEN_DT <![CDATA[ >= ]]> #openDt#  -- 등록일자
       </isNotEmpty>
</select>
```

## 적용 규칙 정리

| 자리 | 붙는 설명 | 모양 | 조건 |
|---|---|---|---|
| 문장 맨 위 (서브쿼리는 여는 괄호 옆) | 별칭표 | `-- 테이블: A=상품 기본, C=고객 기본` | 정렬·주석 설정에서 테이블 별칭표를 SELECT마다 달기로 고르고, 그 블록에 테이블 설명이 하나라도 있을 때. 블록마다 그 블록 테이블만. iBatis 는 `<select>`·`<insert>`·`<update>`·`<delete>`·`<statement>` 문장 단위만 해당하고, `<sql>` 조각이나 `<isNotEmpty>` 처럼 분기마다 다른 SELECT 를 쓰는 경우에는 붙이지 않음 |
| FROM · JOIN · INTO · UPDATE · MERGE USING 의 테이블 | 테이블 설명 | `-- [테이블] 상품 기본` | 명세에 테이블 설명이 있을 때 |
| SELECT 항목 | 컬럼 설명 | `-- 상품번호` | 식에 쓰인 컬럼이 하나일 때 (`NVL(A.STK, 0)`, `SUM(T.OD_AMT)` 도 해당) |
| ON 조건 | 컬럼 설명 | `-- 조인: 고객번호` | 조건 왼쪽 컬럼 기준 |
| WHERE 조건 | 컬럼 설명 | `-- 매장코드` | 조건 왼쪽 컬럼 기준 |
| GROUP BY · ORDER BY 항목 | 컬럼 설명 | `-- 상품번호` | 컬럼이 하나일 때 |
| INSERT 컬럼 목록 | 컬럼 설명 | `-- 상품번호` | 대상 테이블 명세 기준 |

- 별칭(`A.`)이 없는 컬럼은 그 범위의 테이블 중 명세에 그 컬럼이 있는 테이블이 하나뿐일 때만 설명을 붙입니다. 둘 이상이면 추측하지 않습니다.
- 줄에 원래 주석이 있으면 설명을 붙이지 않고 원래 주석을 그대로 둡니다. 원래 줄 끝 `--` 주석도 설명과 같은 열로 맞추므로, 정렬한 결과를 다시 정렬해도 모양이 같습니다.
- 설명이 빈 컬럼은 주석을 쓰지 않습니다.
- 스키마는 명세에 `스키마.테이블` 로 등록된 테이블에만 붙입니다. WITH 이름, 이미 스키마가 붙은 테이블, `EXTRACT(YEAR FROM dt)` 같은 함수 안 FROM, `TB_ITEM.ITEM_NO` 처럼 컬럼 앞 테이블명은 바꾸지 않습니다.
- 설명·스키마를 붙인 결과도 동일성 검증(주석·공백을 뺀 토큰이 원본과 같은지)을 거칩니다. 스키마를 붙인 쪽이 해석·검증에 실패하면 원본 테이블명 그대로 정렬하고 로그에 경고를 남깁니다.
- 컬럼 추적 설명에도 `주문금액(OD_AMT)` 처럼 명세의 설명이 쓰입니다.
