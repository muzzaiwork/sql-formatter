# 컬럼 추적 예시 모음 (복잡한 iBatis 케이스)

> 이 문서의 결과는 화면 기본 모양(**키워드 왼쪽 정렬 + 주석은 항목 위 줄로**) 기준입니다. 설정창에서 두 옵션을 바꾸면 키워드 오른쪽 정렬·주석 제자리 모양이 됩니다. 세 번째 체크 **긴 식 읽기 쉽게**는 끈 모양으로 적었습니다([정렬 스타일](GUI_GUIDE.md#3-1-정렬-스타일-키워드-왼쪽-정렬-주석은-항목-위-줄로)).

추적 컬럼을 넣으면 **그 컬럼 값과 행(건수)에 영향을 주는 부분만 남긴 축약 쿼리**가 나옵니다. 아래는 실무에서 자주 보는 복잡한 형태 13가지를 실제로 돌린 입력과 결과입니다. 결과는 프로그램 출력을 그대로 붙였습니다.

공통 규칙
- 남기는 것: 추적 컬럼을 만드는 식, 그 식이 거쳐 가는 WITH·인라인 뷰의 컬럼, 행을 정하는 FROM/JOIN/WHERE/GROUP BY/HAVING/CONNECT BY, 페이징용 ORDER BY, 최종 ORDER BY
- 빼는 것: 추적 컬럼과 상관없는 SELECT 컬럼, 어디에서도 안 쓰이는 WITH 항목, **행 수를 바꾸지 않는 게 확실한 LEFT JOIN**
- 최종 ORDER BY 는 원본과 같은 행 순서가 나오도록 남깁니다. 뺀 컬럼의 별칭·번호를 가리키면 원래 식·새 번호로 고칩니다. `$치환$` 정렬, 조건 태그로 ORDER BY 가 여러 개, UNION ALL 이 뺀 컬럼으로 정렬, 정렬 식 안에서 뺀 별칭을 쓰는 경우만 빼고 주석으로 알립니다.
  - LEFT JOIN 은 그 별칭이 다른 곳에 전혀 안 쓰이고, 오른쪽이 조인 키로 많아야 한 건만 붙는 인라인 뷰·WITH 일 때만 뺍니다. 예: `LEFT JOIN (SELECT K, SUM(X) S FROM T GROUP BY K) V ON V.K = A.K`(GROUP BY 키가 모두 ON 에 `V.키 = 바깥 식` 으로 묶임), DISTINCT 의 모든 컬럼이 ON 에 묶인 경우, GROUP BY 없이 집계만 하는 한 건짜리.
  - 일반 테이블 LEFT JOIN, INNER JOIN, 콤마 조인은 행을 늘리거나 거를 수 있어 남깁니다.
- iBatis 동적 태그는 모두 참으로 펼칩니다. 단 동시에 참일 수 없는 태그(`isEmpty`/`isNotEmpty`, 같은 property 의 다른 값 `isEqual`)는 한쪽만 넣습니다.
- 바인드(`#이름#`, `$이름$`)와 `&gt;` 같은 표기는 입력 그대로 둡니다.
- 컬럼을 줄이면 결과가 바뀔 수 있는 곳(DISTINCT, UNION 중복 제거, `IN (SELECT * ...)` 처럼 위치로 쓰이는 `*`, `$치환$` 이 컬럼 자리에 있을 때)은 줄이지 않고 주석으로 알립니다.

| # | 케이스 | 추적 컬럼 |
|---|---|---|
| 1 | WITH 집계 + 동적 조건 + 여러 LEFT JOIN | `tot_fee` |
| 2 | ROWNUM 페이징 + `SELECT *` + `ORDER BY $sortCol$` | `cust_nm` |
| 3 | UNION ALL 세 갈래 + 갈래마다 동적 조건 | `amt` |
| 4 | 추적 컬럼이 스칼라 서브쿼리 | `last_login` |
| 5 | CASE 가 WITH 두 개의 값을 섞어 쓰는 경우 + CASE 중간의 동적 조건 | `grade` |
| 6 | 3단 중첩 인라인 뷰 + 단계마다 이름이 바뀌는 계산 | `final_amt` |
| 7 | `T.*` 를 꺼내는 인라인 뷰 + `isNotEmpty`/`isEmpty` 짝 | `stk_amt` |
| 8 | GROUP BY + 동적 HAVING | `cnt` |
| 9 | 최종 SELECT 가 DISTINCT | `br_nm` |
| 10 | INSERT ... SELECT 에서 INSERT 컬럼 이름으로 추적 | `tot` |
| 11 | 동적 EXISTS 서브쿼리 | `cust_nm` |
| 12 | 다른 컬럼 때문에만 조인된 인라인 뷰 | `cust_nm` |
| 13 | 정렬 방식을 고르는 `isEqual` 여러 개 | `amt` |

## 1. WITH 집계 + 동적 조건 + 여러 LEFT JOIN

추적 컬럼: `tot_fee`

입력
```xml
<select id="selFeeSummary" parameterClass="map" resultClass="hashmap">
with fee as (
  select f.item_no, sum(f.fee_amt) tot_fee, max(f.fee_dt) last_fee_dt, count(*) fee_cnt
    from tb_fee f
   where f.fee_dt between #fromDt# and #toDt#
   <isNotEmpty prepend="and" property="feeCd">f.fee_cd = #feeCd#</isNotEmpty>
   group by f.item_no
), od as (
  select t.item_no, sum(t.od_amt) od_amt from tb_od_hist t where t.od_dt = #baseDt# group by t.item_no
), cust as (
  select c.cust_no, c.cust_nm, c.tel_no, c.email from tb_cust c where c.use_yn = 'Y'
)
select a.item_no, cu.cust_nm, cu.tel_no, cu.email, nvl(fee.tot_fee, 0) tot_fee, fee.last_fee_dt, fee.fee_cnt, nvl(od.od_amt, 0) od_amt
  from tb_item a
  join cust cu on cu.cust_no = a.cust_no
  left join fee on fee.item_no = a.item_no
  left join od on od.item_no = a.item_no
 where a.sh_cd = #shCd#
 <isNotEmpty prepend="and" property="custNm">cu.cust_nm like #custNm# || '%'</isNotEmpty>
 <isEqual prepend="and" property="onlyFee" compareValue="Y">fee.tot_fee &gt; 0</isEqual>
 order by a.item_no
</select>
```

결과(축약 쿼리)
```sql
-- 추적 컬럼: TOT_FEE
-- iBatis 동적 조건은 모두 참(태그 내용이 모두 포함)이라고 가정했습니다.
-- 결과 컬럼 TOT_FEE 에 영향이 없는 컬럼은 뺐습니다. 행(건수)을 정하는 FROM/JOIN/WHERE/GROUP BY 는 그대로 두었습니다(아래 LEFT JOIN 은 예외).
-- 결과에 쓰이지 않고 행 수도 바꾸지 않는 LEFT JOIN 은 뺐습니다: LEFT JOIN OD (조인 키로 한 건만 나오는 인라인 뷰·WITH: GROUP BY 키 또는 DISTINCT 가 ON 조건과 같거나, 집계로 한 건).
WITH
FEE AS (
    SELECT F.ITEM_NO
         , SUM(F.FEE_AMT) TOT_FEE
      FROM TB_FEE F
     WHERE F.FEE_DT BETWEEN #fromDt# AND #toDt#
       AND F.FEE_CD = #feeCd#
     GROUP BY F.ITEM_NO
),

CUST AS (
    SELECT C.CUST_NO
         , C.CUST_NM
      FROM TB_CUST C
     WHERE C.USE_YN = 'Y'
)

SELECT NVL(FEE.TOT_FEE, 0) TOT_FEE
  FROM TB_ITEM A
  JOIN CUST CU
    ON CU.CUST_NO = A.CUST_NO
  LEFT JOIN FEE
    ON FEE.ITEM_NO = A.ITEM_NO
 WHERE A.SH_CD     = #shCd#
   AND CU.CUST_NM  LIKE #custNm# || '%'
   AND FEE.TOT_FEE &gt; 0
 ORDER BY A.ITEM_NO
```

볼 점
- `FEE` 는 `TOT_FEE` 를 만드는 `SUM(F.FEE_AMT)` 와 조인 키 `ITEM_NO` 만 남습니다. 쓰지 않는 `LAST_FEE_DT`·`FEE_CNT` 는 빠집니다.
- `OD` 는 `ITEM_NO` 로 GROUP BY 한 WITH 라 상품마다 많아야 한 건만 붙고 `TOT_FEE` 에도 안 쓰여서, LEFT JOIN 과 WITH 항목째 빠집니다.
- `CUST` 는 INNER JOIN 이라 행을 거를 수 있어 남고, WHERE 에 쓰인 `CUST_NM` 도 남습니다.
- `<isNotEmpty>`·`<isEqual>` 안의 조건은 모두 들어간 것으로 펼칩니다. 최종 ORDER BY 는 행 순서가 원본과 같도록 남습니다.

## 2. ROWNUM 페이징 + `SELECT *` + `ORDER BY $sortCol$`

추적 컬럼: `cust_nm`

입력
```xml
<sqlMap namespace="Cust">
<sql id="pagingHead">select * from (select rownum rnum, pg.* from (</sql>
<sql id="pagingTail">) pg where rownum &lt;= #endRow#) where rnum &gt;= #startRow#</sql>
<select id="selCustList" parameterClass="map" resultClass="hashmap">
<include refid="pagingHead"/>
select c.cust_no, c.cust_nm, c.birth_dt, g.cd_nm grade_nm, b.br_nm
  from tb_cust c, tb_code g, tb_branch b
 where c.grade_cd = g.cd(+)
   and g.grp_cd(+) = 'GRADE'
   and c.sh_cd = b.sh_cd
 <dynamic>
   <isNotEmpty prepend="and" property="custNm">c.cust_nm like '%' || #custNm# || '%'</isNotEmpty>
   <isNotEmpty prepend="and" property="brCds">c.sh_cd in <iterate property="brCds" open="(" close=")" conjunction=",">#brCds[]#</iterate></isNotEmpty>
 </dynamic>
 order by $sortCol$ $sortDir$
<include refid="pagingTail"/>
</select>
</sqlMap>
```

결과(축약 쿼리)
```sql
-- 추적 컬럼: CUST_NM
-- iBatis 동적 조건은 모두 참(태그 내용이 모두 포함)이라고 가정했습니다.
-- 결과 컬럼 CUST_NM 에 영향이 없는 컬럼은 뺐습니다. 행(건수)을 정하는 FROM/JOIN/WHERE/GROUP BY 는 그대로 두었습니다.
-- 최종 SELECT * 는 추적 컬럼 CUST_NM 만 꺼내도록 바꿨습니다.
-- $치환$ 이 있어 인라인 뷰·WITH 의 컬럼은 줄이지 않았습니다($치환$ 이 어느 컬럼을 가리킬지 알 수 없음).
SELECT CUST_NM
  FROM (SELECT ROWNUM RNUM
             , PG.*
          FROM (SELECT C.CUST_NO
                     , C.CUST_NM
                     , C.BIRTH_DT
                     , G.CD_NM GRADE_NM
                     , B.BR_NM
                  FROM TB_CUST C
                     , TB_CODE G
                     , TB_BRANCH B
                 WHERE C.GRADE_CD  = G.CD(+)
                   AND G.GRP_CD(+) = 'GRADE'
                   AND C.SH_CD     = B.SH_CD
                   AND C.CUST_NM   LIKE '%' || #custNm# || '%'
                   AND C.SH_CD     IN (#brCds[]#)
                 ORDER BY $sortCol$ $sortDir$) PG
         WHERE ROWNUM &lt;= #endRow#)
 WHERE RNUM &gt;= #startRow#
```

볼 점
- 최종 `SELECT *` 는 추적 컬럼 `CUST_NM` 만 꺼내도록 바뀝니다.
- 안쪽 인라인 뷰 컬럼은 줄이지 않습니다. `$sortCol$` 이 어느 컬럼을 가리킬지 모르기 때문이며, 이유가 주석으로 붙습니다.
- 페이징용 ORDER BY 는 어떤 행이 잘리는지를 정하므로 그대로 남습니다.

## 3. UNION ALL 세 갈래 + 갈래마다 동적 조건

추적 컬럼: `amt`

입력
```xml
<select id="selOdUnion" parameterClass="map" resultClass="hashmap">
select 'RCV' gb, d.item_no, d.rcv_amt amt, d.rcv_dt dt, d.memo from tb_receipt d
 where d.rcv_dt = #baseDt#
 <isNotEmpty prepend="and" property="itemNo">d.item_no = #itemNo#</isNotEmpty>
union all
select 'SHP', w.item_no, -w.shp_amt, w.shp_dt, w.memo from tb_shipment w
 where w.shp_dt = #baseDt#
 <isNotEmpty prepend="and" property="itemNo">w.item_no = #itemNo#</isNotEmpty>
union all
select 'FEE', f.item_no, -f.fee_amt, f.fee_dt, null from tb_fee f
 where f.fee_dt = #baseDt# and f.fee_cd in ('01', '02')
</select>
```

결과(축약 쿼리)
```sql
-- 추적 컬럼: AMT
-- iBatis 동적 조건은 모두 참(태그 내용이 모두 포함)이라고 가정했습니다.
-- 결과 컬럼 AMT 에 영향이 없는 컬럼은 뺐습니다. 행(건수)을 정하는 FROM/JOIN/WHERE/GROUP BY 는 그대로 두었습니다.
SELECT D.RCV_AMT AMT
  FROM TB_RECEIPT D
 WHERE D.RCV_DT  = #baseDt#
   AND D.ITEM_NO = #itemNo#

UNION ALL

SELECT -W.SHP_AMT
  FROM TB_SHIPMENT W
 WHERE W.SHP_DT  = #baseDt#
   AND W.ITEM_NO = #itemNo#

UNION ALL

SELECT -F.FEE_AMT
  FROM TB_FEE F
 WHERE F.FEE_DT = #baseDt#
   AND F.FEE_CD IN ('01', '02')
```

볼 점
- 세 갈래 모두에서 `AMT` 자리 항목만 남습니다(`-W.SHP_AMT`, `-F.FEE_AMT` 처럼 별칭이 없어도 위치로 짝지음).
- 갈래마다 WHERE 는 그대로 남아 각 갈래의 건수가 원본과 같습니다.

## 4. 추적 컬럼이 스칼라 서브쿼리

추적 컬럼: `last_login`

입력
```xml
<select id="selCustDetail" parameterClass="map" resultClass="hashmap">
select c.cust_no, c.cust_nm,
       (select max(l.login_dt) from tb_login_hist l where l.cust_no = c.cust_no
        <isNotEmpty prepend="and" property="chnl">l.chnl_cd = #chnl#</isNotEmpty>) last_login,
       (select count(*) from tb_item a where a.cust_no = c.cust_no) item_cnt,
       d.addr1 || ' ' || d.addr2 addr
  from tb_cust c
  left join tb_cust_addr d on d.cust_no = c.cust_no and d.addr_gb = 'HOME'
 where c.cust_no = #custNo#
</select>
```

결과(축약 쿼리)
```sql
-- 추적 컬럼: LAST_LOGIN
-- iBatis 동적 조건은 모두 참(태그 내용이 모두 포함)이라고 가정했습니다.
-- 결과 컬럼 LAST_LOGIN 에 영향이 없는 컬럼은 뺐습니다. 행(건수)을 정하는 FROM/JOIN/WHERE/GROUP BY 는 그대로 두었습니다.
SELECT (SELECT MAX(L.LOGIN_DT)
          FROM TB_LOGIN_HIST L
         WHERE L.CUST_NO = C.CUST_NO
           AND L.CHNL_CD = #chnl#) LAST_LOGIN
  FROM TB_CUST C
  LEFT JOIN TB_CUST_ADDR D
    ON D.CUST_NO = C.CUST_NO
   AND D.ADDR_GB = 'HOME'
 WHERE C.CUST_NO = #custNo#
```

볼 점
- `LAST_LOGIN` 스칼라 서브쿼리와 그 안의 동적 조건만 남고, 다른 스칼라 서브쿼리(`ITEM_CNT`)와 `ADDR` 은 빠집니다.
- `LEFT JOIN TB_CUST_ADDR` 는 주소가 여러 건이면 행이 늘어날 수 있어 남깁니다.

## 5. CASE 가 WITH 두 개의 값을 섞어 쓰는 경우 + CASE 중간의 동적 조건

추적 컬럼: `grade`

입력
```xml
<select id="selGrade" parameterClass="map" resultClass="hashmap">
with stk as (
  select b.cust_no, sum(b.stk_amt) stk_sum, avg(b.stk_amt) stk_avg from tb_item_stk b where b.base_dt = #baseDt# group by b.cust_no
), od as (
  select t.cust_no, count(*) od_cnt, sum(t.od_amt) od_sum from tb_od_hist t
   where t.od_dt between #fromDt# and #toDt#
   group by t.cust_no
)
select c.cust_no, c.cust_nm, stk.stk_avg, od.od_sum,
       case when stk.stk_sum &gt;= 100000000 and od.od_cnt &gt;= 10 then 'VVIP'
            when stk.stk_sum &gt;= 10000000 <isEqual property="useOd" compareValue="Y">or od.od_cnt &gt;= 30</isEqual> then 'VIP'
            else 'NORMAL' end grade
  from tb_cust c, stk, od
 where c.cust_no = stk.cust_no(+)
   and c.cust_no = od.cust_no(+)
   and c.use_yn = 'Y'
</select>
```

결과(축약 쿼리)
```sql
-- 추적 컬럼: GRADE
-- iBatis 동적 조건은 모두 참(태그 내용이 모두 포함)이라고 가정했습니다.
-- 결과 컬럼 GRADE 에 영향이 없는 컬럼은 뺐습니다. 행(건수)을 정하는 FROM/JOIN/WHERE/GROUP BY 는 그대로 두었습니다.
WITH
STK AS (
    SELECT B.CUST_NO
         , SUM(B.STK_AMT) STK_SUM
      FROM TB_ITEM_STK B
     WHERE B.BASE_DT = #baseDt#
     GROUP BY B.CUST_NO
),

OD AS (
    SELECT T.CUST_NO
         , COUNT(*) OD_CNT
      FROM TB_OD_HIST T
     WHERE T.OD_DT BETWEEN #fromDt# AND #toDt#
     GROUP BY T.CUST_NO
)

SELECT CASE WHEN STK.STK_SUM &gt;= 100000000 AND OD.OD_CNT &gt;= 10 THEN 'VVIP'
            WHEN STK.STK_SUM &gt;= 10000000 OR OD.OD_CNT &gt;= 30   THEN 'VIP'
            ELSE 'NORMAL'
       END GRADE
  FROM TB_CUST C
     , STK
     , OD
 WHERE C.CUST_NO = STK.CUST_NO(+)
   AND C.CUST_NO = OD.CUST_NO(+)
   AND C.USE_YN  = 'Y'
```

볼 점
- `STK` 에서는 `STK_SUM` 만, `OD` 에서는 `OD_CNT` 만 남습니다(`STK_AVG`, `OD_SUM` 은 GRADE 계산에 안 쓰여 빠짐).
- `WHEN` 중간에 끼어 있던 `<isEqual>` 의 `OR OD.OD_CNT &gt;= 30` 도 펼쳐서 들어갑니다.

## 6. 3단 중첩 인라인 뷰 + 단계마다 이름이 바뀌는 계산

추적 컬럼: `final_amt`

입력
```xml
<select id="selNested" parameterClass="map" resultClass="hashmap">
select z.item_no, z.final_amt, z.cust_nm, z.rk
  from (select y.item_no, y.cust_nm, y.net_amt * (1 - y.tax_rate) final_amt, y.rk
          from (select x.item_no, x.cust_nm, x.gross_amt - x.fee_amt net_amt, nvl(r.tax_rate, 0.154) tax_rate,
                       rank() over (order by x.gross_amt desc) rk
                  from (select a.item_no, c.cust_nm, sum(i.buy_amt) gross_amt, sum(i.fee_amt) fee_amt
                          from tb_item a, tb_cust c, tb_purchase i
                         where a.cust_no = c.cust_no
                           and a.item_no = i.item_no
                           and i.pay_dt like #ym# || '%'
                           <isNotEmpty prepend="and" property="prodCd">a.prod_cd = #prodCd#</isNotEmpty>
                         group by a.item_no, c.cust_nm) x
                  left join tb_tax_rate r on r.cust_gb = 'P'
               ) y
         where y.rk &lt;= 100) z
 order by z.rk
</select>
```

결과(축약 쿼리)
```sql
-- 추적 컬럼: FINAL_AMT
-- iBatis 동적 조건은 모두 참(태그 내용이 모두 포함)이라고 가정했습니다.
-- 결과 컬럼 FINAL_AMT 에 영향이 없는 컬럼은 뺐습니다. 행(건수)을 정하는 FROM/JOIN/WHERE/GROUP BY 는 그대로 두었습니다.
SELECT Z.FINAL_AMT
  FROM (SELECT Y.NET_AMT * (1 - Y.TAX_RATE) FINAL_AMT
             , Y.RK
          FROM (SELECT X.GROSS_AMT - X.FEE_AMT                 NET_AMT
                     , NVL(R.TAX_RATE, 0.154)                  TAX_RATE
                     , RANK() OVER (ORDER BY X.GROSS_AMT DESC) RK
                  FROM (SELECT SUM(I.BUY_AMT) GROSS_AMT
                             , SUM(I.FEE_AMT) FEE_AMT
                          FROM TB_ITEM A
                             , TB_CUST C
                             , TB_PURCHASE I
                         WHERE A.CUST_NO = C.CUST_NO
                           AND A.ITEM_NO = I.ITEM_NO
                           AND I.PAY_DT  LIKE #ym# || '%'
                           AND A.PROD_CD = #prodCd#
                         GROUP BY A.ITEM_NO
                             , C.CUST_NM) X
                  LEFT JOIN TB_TAX_RATE R
                    ON R.CUST_GB = 'P') Y
         WHERE Y.RK &lt;= 100) Z
 ORDER BY Z.RK
```

볼 점
- `FINAL_AMT ← NET_AMT·TAX_RATE ← GROSS_AMT·FEE_AMT` 로 거슬러 올라가며 단계마다 필요한 컬럼만 남습니다.
- `RK` 는 값 계산에는 안 쓰이지만 바깥 `WHERE Y.RK &lt;= 100` 이 행을 거르므로 남습니다. 최종 `ORDER BY Z.RK` 가 남으므로 `Z` 안에도 `Y.RK` 가 남습니다.
- 가장 안쪽의 GROUP BY 키(`ITEM_NO`, `CUST_NM`)는 SELECT 에서 빠져도 그룹(행)이 같으므로 SELECT 에서만 뺍니다.

## 7. `T.*` 를 꺼내는 인라인 뷰 + `isNotEmpty`/`isEmpty` 짝

추적 컬럼: `stk_amt`

입력
```xml
<select id="selStar" parameterClass="map" resultClass="hashmap">
select v.cust_no, v.stk_amt, v.item_cnt, e.emp_nm
  from (select t.*, (select count(*) from tb_item x where x.cust_no = t.cust_no) item_cnt
          from (select b.cust_no, sum(b.stk_amt) stk_amt, max(b.base_dt) max_dt from tb_item_stk b group by b.cust_no) t) v
  left join tb_emp e on e.emp_id = #empId#
 where v.stk_amt &gt; <isNotEmpty property="minStk">#minStk#</isNotEmpty><isEmpty property="minStk">0</isEmpty>
</select>
```

결과(축약 쿼리)
```sql
-- 추적 컬럼: STK_AMT
-- iBatis 동적 조건은 모두 참(태그 내용이 모두 포함)이라고 가정했습니다.
-- 단, 동시에 참일 수 없는 태그(isEmpty/isNotEmpty, 값이 다른 isEqual)는 한쪽(값이 있는 쪽·처음 값)만 넣었습니다.
-- 결과 컬럼 STK_AMT 에 영향이 없는 컬럼은 뺐습니다. 행(건수)을 정하는 FROM/JOIN/WHERE/GROUP BY 는 그대로 두었습니다.
SELECT V.STK_AMT
  FROM (SELECT T.*
          FROM (SELECT SUM(B.STK_AMT) STK_AMT
                  FROM TB_ITEM_STK B
                 GROUP BY B.CUST_NO) T) V
  LEFT JOIN TB_EMP E
    ON E.EMP_ID = #empId#
 WHERE V.STK_AMT &gt; #minStk#
```

볼 점
- `T.*` 가 있어도 바깥에서 이름으로만 쓰이면 안 쓰이는 컬럼(`ITEM_CNT` 스칼라, `MAX_DT`, `CUST_NO`)을 뺍니다.
- `<isNotEmpty>#minStk#</isNotEmpty><isEmpty>0</isEmpty>` 는 동시에 참일 수 없으므로 값이 있는 쪽 하나만 넣습니다. 둘 다 넣으면 `#minStk# 0` 처럼 깨집니다.

## 8. GROUP BY + 동적 HAVING

추적 컬럼: `cnt`

입력
```xml
<select id="selGroup" parameterClass="map" resultClass="hashmap">
select a.sh_cd, b.br_nm, count(*) cnt, sum(a.stk) stk_sum, max(a.open_dt) last_open
  from tb_item a join tb_branch b on b.sh_cd = a.sh_cd
 where a.item_stat = '01'
 group by a.sh_cd, b.br_nm
 <isNotEmpty prepend="having" property="minCnt">count(*) &gt;= #minCnt#</isNotEmpty>
 order by cnt desc
</select>
```

결과(축약 쿼리)
```sql
-- 추적 컬럼: CNT
-- iBatis 동적 조건은 모두 참(태그 내용이 모두 포함)이라고 가정했습니다.
-- 결과 컬럼 CNT 에 영향이 없는 컬럼은 뺐습니다. 행(건수)을 정하는 FROM/JOIN/WHERE/GROUP BY 는 그대로 두었습니다.
SELECT COUNT(*) CNT
  FROM TB_ITEM A
  JOIN TB_BRANCH B
    ON B.SH_CD = A.SH_CD
 WHERE A.ITEM_STAT = '01'
 GROUP BY A.SH_CD
     , B.BR_NM
HAVING COUNT(*) &gt;= #minCnt#
 ORDER BY CNT DESC
```

볼 점
- `CNT` 만 남고 `STK_SUM`·`LAST_OPEN`·`SH_CD`·`BR_NM` 출력은 빠집니다.
- GROUP BY 와 `<isNotEmpty prepend="having">` 으로 붙는 HAVING 은 행을 정하므로 그대로 남습니다.

## 9. 최종 SELECT 가 DISTINCT

추적 컬럼: `br_nm`

입력
```xml
<select id="selDistinct" parameterClass="map" resultClass="hashmap">
select distinct b.sh_cd, b.br_nm, r.region_nm
  from tb_item a, tb_branch b, tb_region r
 where a.sh_cd = b.sh_cd and b.region_cd = r.region_cd
 <isNotEmpty prepend="and" property="regionCd">r.region_cd = #regionCd#</isNotEmpty>
</select>
```

결과(축약 쿼리)
```sql
-- 추적 컬럼: BR_NM
-- iBatis 동적 조건은 모두 참(태그 내용이 모두 포함)이라고 가정했습니다.
-- 결과 컬럼 BR_NM 에 영향이 없는 컬럼은 뺐습니다. 행(건수)을 정하는 FROM/JOIN/WHERE/GROUP BY 는 그대로 두었습니다.
-- 최종 SELECT 가 DISTINCT 라 컬럼을 줄이면 중복 제거 결과(건수)가 바뀔 수 있어 결과 컬럼은 그대로 두었습니다.
SELECT DISTINCT B.SH_CD
     , B.BR_NM
     , R.REGION_NM
  FROM TB_ITEM A
     , TB_BRANCH B
     , TB_REGION R
 WHERE A.SH_CD     = B.SH_CD
   AND B.REGION_CD = R.REGION_CD
   AND R.REGION_CD = #regionCd#
```

볼 점
- 컬럼을 줄이면 중복 제거 결과(건수)가 바뀌므로 결과 컬럼을 줄이지 않고, 이유를 주석으로 남깁니다.

## 10. INSERT ... SELECT 에서 INSERT 컬럼 이름으로 추적

추적 컬럼: `tot`

입력
```xml
<insert id="insSummary" parameterClass="map">
insert into tb_daily_sum (base_dt, sh_cd, cnt, tot)
select #baseDt#, a.sh_cd, count(*), sum(a.stk)
  from tb_item a
 where a.item_stat = '01'
 <isNotEmpty prepend="and" property="shCd">a.sh_cd = #shCd#</isNotEmpty>
 group by a.sh_cd
</insert>
```

결과(축약 쿼리)
```sql
-- 추적 컬럼: TOT
-- iBatis 동적 조건은 모두 참(태그 내용이 모두 포함)이라고 가정했습니다.
-- INSERT 대상 컬럼 TOT 은(는) SELECT 의 4번째 항목 SUM(A.STK) 에서 들어갑니다(위치로 짝지음).
-- 결과 컬럼 TOT 에 영향이 없는 컬럼은 뺐습니다. 행(건수)을 정하는 FROM/JOIN/WHERE/GROUP BY 는 그대로 두었습니다.
-- INSERT 문은 SELECT 부분만 남겼습니다(실행해도 데이터가 바뀌지 않습니다).
SELECT SUM(A.STK)
  FROM TB_ITEM A
 WHERE A.ITEM_STAT = '01'
   AND A.SH_CD     = #shCd#
 GROUP BY A.SH_CD
```

볼 점
- `tot` 는 SELECT 에 없는 이름이지만 INSERT 컬럼 목록의 4번째이므로 SELECT 의 4번째 항목 `SUM(A.STK)` 과 짝짓습니다.
- INSERT 는 빼고 SELECT 부분만 남깁니다.

## 11. 동적 EXISTS 서브쿼리

추적 컬럼: `cust_nm`

입력
```xml
<select id="selExists" parameterClass="map" resultClass="hashmap">
select c.cust_no, c.cust_nm, c.reg_dt
  from tb_cust c
 where 1 = 1
 <isEqual prepend="and" property="hasResv" compareValue="Y">
   exists (select 1 from tb_resv l where l.cust_no = c.cust_no
           <isNotEmpty prepend="and" property="resvStat">l.resv_stat = #resvStat#</isNotEmpty>)
 </isEqual>
 <isNotEmpty prepend="and" property="regFrom"><![CDATA[ c.reg_dt >= #regFrom# ]]></isNotEmpty>
 order by c.reg_dt desc
</select>
```

결과(축약 쿼리)
```sql
-- 추적 컬럼: CUST_NM
-- iBatis 동적 조건은 모두 참(태그 내용이 모두 포함)이라고 가정했습니다.
-- 결과 컬럼 CUST_NM 에 영향이 없는 컬럼은 뺐습니다. 행(건수)을 정하는 FROM/JOIN/WHERE/GROUP BY 는 그대로 두었습니다.
SELECT C.CUST_NM
  FROM TB_CUST C
 WHERE 1        = 1
   AND EXISTS (SELECT 1
                 FROM TB_RESV L
                WHERE L.CUST_NO   = C.CUST_NO
                  AND L.RESV_STAT = #resvStat#)
   AND C.REG_DT >= #regFrom#
 ORDER BY C.REG_DT DESC
```

볼 점
- `<isNotEmpty>` 안의 `EXISTS (...)` 는 행을 거르므로 그대로 남습니다.

## 12. 다른 컬럼 때문에만 조인된 인라인 뷰

추적 컬럼: `cust_nm`

입력
```xml
<select id="selJoinOther" parameterClass="map" resultClass="hashmap">
select c.cust_no, c.cust_nm, s.sum_amt, s.last_dt
  from tb_cust c,
       (select item.cust_no, sum(item.stk) sum_amt, max(item.upd_dt) last_dt from tb_item item group by item.cust_no) s
 where c.cust_no = s.cust_no
   and c.use_yn = 'Y'
</select>
```

결과(축약 쿼리)
```sql
-- 추적 컬럼: CUST_NM
-- iBatis 동적 조건은 모두 참(태그 내용이 모두 포함)이라고 가정했습니다.
-- 결과 컬럼 CUST_NM 에 영향이 없는 컬럼은 뺐습니다. 행(건수)을 정하는 FROM/JOIN/WHERE/GROUP BY 는 그대로 두었습니다.
SELECT C.CUST_NM
  FROM TB_CUST C
     , (SELECT ITEM.CUST_NO
          FROM TB_ITEM ITEM
         GROUP BY ITEM.CUST_NO) S
 WHERE C.CUST_NO = S.CUST_NO
   AND C.USE_YN  = 'Y'
```

볼 점
- `S` 의 `SUM_AMT`·`LAST_DT` 는 빠지지만, 조인 자체는 행을 거르거나 늘릴 수 있어 `S` 와 조인 조건은 남습니다.

## 13. 정렬 방식을 고르는 `isEqual` 여러 개

추적 컬럼: `amt`

입력
```xml
<select id="d6">
select a.item_no, a.amt, a.reg_dt from tb_a a where a.st = '1'
<isEqual property="sort" compareValue="AMT">order by a.amt desc</isEqual>
<isEqual property="sort" compareValue="DT">order by a.reg_dt desc</isEqual>
<isNotEqual property="sort" compareValue="AMT"><isNotEqual property="sort" compareValue="DT">order by a.item_no</isNotEqual></isNotEqual>
</select>
```

결과(축약 쿼리)
```sql
-- 추적 컬럼: AMT
-- iBatis 동적 조건은 모두 참(태그 내용이 모두 포함)이라고 가정했습니다.
-- 단, 동시에 참일 수 없는 태그(isEmpty/isNotEmpty, 값이 다른 isEqual)는 한쪽(값이 있는 쪽·처음 값)만 넣었습니다.
-- 결과 컬럼 AMT 에 영향이 없는 컬럼은 뺐습니다. 행(건수)을 정하는 FROM/JOIN/WHERE/GROUP BY 는 그대로 두었습니다.
SELECT A.AMT
  FROM TB_A A
 WHERE A.ST = '1'
 ORDER BY A.AMT DESC
```

볼 점
- 같은 property 를 서로 다른 값과 비교하는 `isEqual` 은 동시에 참일 수 없어 하나만 펼치고, 짝이 되는 `isNotEqual` 쪽은 넣지 않습니다.
- 펼친 한쪽의 ORDER BY 만 남아, 깨진 `ORDER BY ... ORDER BY ...` 가 나오지 않습니다.

## 실제 실행으로 확인한 결과

축약 쿼리가 원래 쿼리와 **같은 값·같은 건수**를 내는지 실제 DB 엔진으로 돌려 비교했습니다(개발 PC 에서만 쓴 검증 도구라 프로그램에는 들어 있지 않습니다).

- 방법: H2 데이터베이스(오라클 호환 모드)에 NULL·중복이 섞인 무작위 데이터 4개 테이블을 만들고, 원래 쿼리의 추적 컬럼 값과 축약 쿼리의 값을 정렬해 건수까지 그대로 비교했습니다.
- 대상: 무작위로 만든 쿼리 약 1만 건(WITH, 인라인 뷰 2단, INNER/LEFT/콤마 조인, 한 건짜리 LEFT JOIN, 스칼라 서브쿼리, EXISTS·IN, GROUP BY·HAVING, DISTINCT, UNION ALL, ROW_NUMBER·SUM OVER, DECODE·NVL·CASE)과, 틀리기 쉬운 경우를 골라 쓴 42건(DISTINCT·UNION·MINUS 인라인 뷰, NATURAL JOIN·USING, ROWNUM·FETCH FIRST, 인라인 뷰 ORDER BY 별칭, 행 비교 `(a, b) IN`, `v.*` 를 거치는 뷰, 같은 WITH 를 두 번 조인 등).
- 결과: 값이나 건수가 다른 경우 **0건**. LEFT JOIN 을 뺀 축약 약 1,900건도 모두 같았습니다.
- 확인하지 못한 것: 오라클 전용 `(+)` 조인과 계층 쿼리(CONNECT BY)는 H2 가 지원하지 않아 실행 비교는 못 했고, 규칙 테스트로만 확인했습니다.

## 그 밖에 확인한 경계 케이스

| 상황 | 결과 |
|---|---|
| 인라인 뷰 안 `ORDER BY $sortCol$` | 뷰 컬럼을 줄이지 않음(어느 컬럼일지 모름) |
| `FROM tb_log_$yyyymm$` 처럼 테이블 이름 자리의 `$치환$` | 컬럼과 무관하므로 정상적으로 줄임 |
| `WHERE (v.a, v.b) IN (SELECT * FROM (...))` | `*` 가 위치로 쓰이므로 그 안쪽 컬럼은 줄이지 않음 |
| `SELECT DISTINCT w.*` 를 꺼내는 뷰 | 안쪽 컬럼을 줄이지 않음 |
| UNION ALL 갈래 안의 `w.*` | 갈래 사이 컬럼 수가 맞아야 하므로 줄이지 않음 |
| `w.*` 를 거쳐 바깥 WHERE 에서 `v.b` 사용 | `B` 는 남기고 나머지만 뺌 |

입력 원문 전체는 `sample/trace_cases.txt` 에 있습니다. 같은 형식(`@@@ 이름 추적컬럼` 다음 줄부터 본문)으로 케이스를 늘려 갈 수 있습니다.
