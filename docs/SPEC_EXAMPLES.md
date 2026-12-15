# 테이블 명세 적용 예시

테이블 명세(테이블·컬럼 설명, 스키마)를 등록하면 정렬 결과가 어떻게 달라지는지, 실제 화면과 결과로 보여 줍니다.
명세를 등록하는 방법은 [GUI 가이드 7장](GUI_GUIDE.md#7-테이블-명세-정렬-결과에-컬럼-설명-달기)에 있습니다.

- [예시에 쓴 명세](#예시에-쓴-명세)
- [예시 1. 명세 전과 후](#예시-1-명세-전과-후)
- [예시 2. 설명을 붙이는 곳과 붙이지 않는 곳](#예시-2-설명을-붙이는-곳과-붙이지-않는-곳)
- [예시 3. iBatis 쿼리](#예시-3-ibatis-쿼리)
- [적용 규칙 정리](#적용-규칙-정리)

## 예시에 쓴 명세

DB 에서 테이블·컬럼 코멘트를 조회해 붙여넣은 결과와 같습니다. 컬럼명이 빈 줄이 테이블 설명입니다.
파일로는 [`sample/spec_bizsb.csv`](../sample/spec_bizsb.csv) 에 있습니다.

| 테이블 | 컬럼 | 설명 |
|---|---|---|
| BIZSB.TB_ACCT | | 계좌 원장 |
| BIZSB.TB_ACCT | ACCT_NO / BR_CD / CUST_NO / OPEN_DT / BAL | 계좌번호 / 지점코드 / 고객번호 / 개설일자 / 잔액 |
| BIZSB.TB_CUST | | 고객 기본 |
| BIZSB.TB_CUST | CUST_NO / CUST_NM | 고객번호 / 고객명 |
| BIZSB.TB_TX_HIST | | 거래 내역 |
| BIZSB.TB_TX_HIST | ACCT_NO / TX_DT / TX_AMT | 계좌번호 / 거래일자 / 거래금액 |

## 예시 1. 명세 전과 후

입력 ([`sample/spec_demo.sql`](../sample/spec_demo.sql))
```sql
select a.acct_no, c.cust_nm, a.bal, sum(t.tx_amt) tx_sum
  from tb_acct a
  join tb_cust c on c.cust_no = a.cust_no
  left join tb_tx_hist t on t.acct_no = a.acct_no and t.tx_dt >= :fromDt
 where a.br_cd = :brCd
 group by a.acct_no, c.cust_nm, a.bal
 order by a.acct_no
```

**명세 없이 정렬**: 정렬만 됩니다.

![명세 없이 정렬](images/09_spec_before.png)

```sql
SELECT A.ACCT_NO
     , C.CUST_NM
     , A.BAL
     , SUM(T.TX_AMT) TX_SUM
  FROM TB_ACCT A
  JOIN TB_CUST C
    ON C.CUST_NO = A.CUST_NO
  LEFT JOIN TB_TX_HIST T
    ON T.ACCT_NO = A.ACCT_NO
   AND T.TX_DT   >= :fromDt
 WHERE A.BR_CD = :brCd
 GROUP BY A.ACCT_NO
     , C.CUST_NM
     , A.BAL
 ORDER BY A.ACCT_NO
```

**명세 등록 후 정렬** (맨 위 **테이블명에 스키마 붙이기(명세 기준)** 켬)

![명세 적용 후](images/10_spec_after.png)

```sql
SELECT A.ACCT_NO                -- 계좌번호
     , C.CUST_NM                -- 고객명
     , A.BAL                    -- 잔액
     , SUM(T.TX_AMT) TX_SUM     -- 거래금액
  FROM BIZSB.TB_ACCT A          -- 계좌 원장
  JOIN BIZSB.TB_CUST C          -- 고객 기본
    ON C.CUST_NO = A.CUST_NO    -- 고객번호
  LEFT JOIN BIZSB.TB_TX_HIST T  -- 거래 내역
    ON T.ACCT_NO = A.ACCT_NO    -- 계좌번호
   AND T.TX_DT   >= :fromDt     -- 거래일자
 WHERE A.BR_CD = :brCd          -- 지점코드
 GROUP BY A.ACCT_NO             -- 계좌번호
     , C.CUST_NM                -- 고객명
     , A.BAL                    -- 잔액
 ORDER BY A.ACCT_NO             -- 계좌번호
```

달라진 점
- FROM·JOIN 의 테이블 옆에 **테이블 설명**(`-- 계좌 원장`)이 붙었습니다.
- SELECT 항목, ON·WHERE 조건, GROUP BY·ORDER BY 항목 옆에 **컬럼 설명**이 붙었습니다. `SUM(T.TX_AMT)` 처럼 함수로 감싼 컬럼도 컬럼이 하나면 붙습니다.
- 명세에 스키마가 있어서 `TB_ACCT` 가 `BIZSB.TB_ACCT` 로 바뀌었습니다. 로그 칸 둘째 줄에 `스키마 붙임(명세 기준): TB_ACCT → BIZSB.TB_ACCT, …` 로 무엇을 바꿨는지 나옵니다. 체크를 끄면 테이블명은 그대로 두고 설명만 붙입니다.
- 설명 주석은 이어진 줄끼리 같은 열로 맞춥니다.

## 예시 2. 설명을 붙이는 곳과 붙이지 않는 곳

명세에 없는 컬럼(`HOLD_AMT`)과 테이블(`TB_ETC`)이 섞인 쿼리입니다.

```sql
select acct_no, a.bal - nvl(a.hold_amt, 0) avail_amt, c.cust_nm || '(' || a.cust_no || ')' cust_info, x.etc_cd
  from tb_acct a, tb_cust c, tb_etc x
 where a.cust_no = c.cust_no
   and a.open_dt between :f and :t
   and x.acct_no = a.acct_no
```

![설명을 붙이는 규칙](images/11_spec_rules.png)

```sql
SELECT ACCT_NO  -- 계좌번호
     , A.BAL - NVL(A.HOLD_AMT, 0)           AVAIL_AMT
     , C.CUST_NM || '(' || A.CUST_NO || ')' CUST_INFO
     , X.ETC_CD
  FROM BIZSB.TB_ACCT A  -- 계좌 원장
     , BIZSB.TB_CUST C  -- 고객 기본
     , TB_ETC X
 WHERE A.CUST_NO = C.CUST_NO        -- 고객번호
   AND A.OPEN_DT BETWEEN :f AND :t  -- 개설일자
   AND X.ACCT_NO = A.ACCT_NO
```

| 줄 | 결과 | 이유 |
|---|---|---|
| `SELECT ACCT_NO` | 계좌번호 | 별칭이 없어도 FROM 의 테이블 중 명세에 `ACCT_NO` 가 있는 테이블이 하나(TB_ACCT)뿐이라 찾았습니다. |
| `A.BAL - NVL(A.HOLD_AMT, 0)` | 없음 | 컬럼이 둘 쓰인 식은 어느 설명을 쓸지 정할 수 없어 붙이지 않습니다. |
| `C.CUST_NM \|\| … A.CUST_NO …` | 없음 | 같은 이유(컬럼 둘). |
| `X.ETC_CD`, `TB_ETC X` | 없음 | 명세에 없는 테이블입니다. 스키마도 붙이지 않습니다. |
| `A.CUST_NO = C.CUST_NO` | 고객번호 | 조건은 **왼쪽 컬럼** 기준입니다. |
| `X.ACCT_NO = A.ACCT_NO` | 없음 | 왼쪽 `X.ACCT_NO` 가 명세에 없는 테이블의 컬럼입니다. |

명세에 없는 테이블·컬럼은 로그 칸에 `[경고]` 로 알려 주고, 입력 칸의 해당 위치를 노랗게 표시합니다. 정렬은 그대로 진행합니다.
스키마를 붙여 정렬했더라도 경고의 `Line, Column` 은 **입력한 원문 기준**입니다.

```text
- [경고] Line 1, Column 31: 명세에 없는 컬럼입니다: TB_ACCT.HOLD_AMT
1 | select acct_no, a.bal - nvl(a.hold_amt, 0) avail_a ...
  |                               ^
- [경고] Line 2, Column 30: 명세에 없는 테이블입니다: TB_ETC
2 |   from tb_acct a, tb_cust c, tb_etc x
  |                              ^
```

## 예시 3. iBatis 쿼리

iBatis 도 같습니다. 동적 태그 안의 조건에도 설명이 붙고, 태그 밖 텍스트·`#바인드#`·CDATA 는 그대로 둡니다.

```xml
<select id="selectAcctList" parameterClass="map" resultClass="hashmap">
select a.acct_no, c.cust_nm, a.bal
  from tb_acct a, tb_cust c
 where a.cust_no = c.cust_no
 <isNotEmpty prepend="AND" property="brCd"> a.br_cd = #brCd# </isNotEmpty>
 <isNotEmpty prepend="AND" property="openDt"> a.open_dt <![CDATA[ >= ]]> #openDt# </isNotEmpty>
</select>
```

![iBatis 에 명세 적용](images/12_spec_ibatis.png)

```xml
<select id="selectAcctList" parameterClass="map" resultClass="hashmap">
    SELECT A.ACCT_NO              -- 계좌번호
         , C.CUST_NM              -- 고객명
         , A.BAL                  -- 잔액
      FROM BIZSB.TB_ACCT A        -- 계좌 원장
         , BIZSB.TB_CUST C        -- 고객 기본
     WHERE A.CUST_NO = C.CUST_NO  -- 고객번호
       <isNotEmpty prepend="AND" property="brCd">
           A.BR_CD   = #brCd#     -- 지점코드
       </isNotEmpty>
       <isNotEmpty prepend="AND" property="openDt">
           A.OPEN_DT <![CDATA[ >= ]]> #openDt#  -- 개설일자
       </isNotEmpty>
</select>
```

## 적용 규칙 정리

| 자리 | 붙는 설명 | 조건 |
|---|---|---|
| FROM · JOIN · INTO · UPDATE · MERGE USING 의 테이블 | 테이블 설명 | 명세에 테이블 설명이 있을 때 |
| SELECT 항목 | 컬럼 설명 | 식에 쓰인 컬럼이 하나일 때 (`NVL(A.BAL, 0)`, `SUM(T.TX_AMT)` 도 해당) |
| WHERE · ON 조건 | 컬럼 설명 | 조건 왼쪽 컬럼 기준 |
| GROUP BY · ORDER BY 항목 | 컬럼 설명 | 컬럼이 하나일 때 |
| INSERT 컬럼 목록 | 컬럼 설명 | 대상 테이블 명세 기준 |

- 별칭(`A.`)이 없는 컬럼은 그 범위의 테이블 중 명세에 그 컬럼이 있는 테이블이 하나뿐일 때만 설명을 붙입니다. 둘 이상이면 추측하지 않습니다.
- 줄에 원래 주석이 있으면 설명을 붙이지 않고 원래 주석을 그대로 둡니다.
- 설명이 빈 컬럼은 주석을 쓰지 않습니다.
- 스키마는 명세에 `스키마.테이블` 로 등록된 테이블에만 붙입니다. WITH 이름, 이미 스키마가 붙은 테이블, `EXTRACT(YEAR FROM dt)` 같은 함수 안 FROM, `TB_ACCT.ACCT_NO` 처럼 컬럼 앞 테이블명은 바꾸지 않습니다.
- 설명·스키마를 붙인 결과도 동일성 검증(주석·공백을 뺀 토큰이 원본과 같은지)을 거칩니다. 스키마를 붙인 쪽이 해석·검증에 실패하면 원본 테이블명 그대로 정렬하고 로그에 경고를 남깁니다.
- 컬럼 추적 설명에도 `거래금액(TX_AMT)` 처럼 명세의 설명이 쓰입니다.
