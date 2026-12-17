# iBatis 정렬 예시 모음 (복잡한 케이스)

한 줄로 붙어 있거나 소문자로 섞여 있는 iBatis 쿼리를 넣었을 때의 정렬 결과입니다. 결과는 프로그램 출력을 그대로 붙였습니다.

> 이 문서의 결과는 화면 기본 모양(**키워드 왼쪽 정렬 + 주석은 항목 위 줄로**) 기준입니다. 설정창에서 두 옵션을 바꾸면 키워드 오른쪽 정렬·주석 제자리 모양이 됩니다. 세 번째 체크 **긴 식 읽기 쉽게**는 끈 모양으로 적었습니다([정렬 스타일](GUI_GUIDE.md#3-1-정렬-스타일-키워드-왼쪽-정렬-주석은-항목-위-줄로)).

공통 동작
- 동적 태그(`dynamic`, `isNotEmpty`, `iterate`, `include` 등)는 지우거나 옮기지 않습니다. 태그가 문장 중간에 있어도 **문장 전체를 하나로 보고** 정렬한 뒤 태그를 제자리에 되돌립니다.
- 태그 안 SQL 은 태그보다 한 단계(4칸) 더 들여쓰고, 비교 연산자 열은 태그 바깥 조건과 함께 맞춥니다.
- 바인드(`#이름#`, `$이름$`), 문자열, 주석, `&lt;`·`&gt;` 엔티티, CDATA 안의 내용은 바꾸지 않습니다(공백만 정리).
- 정렬 후 태그·속성·SQL 토큰·주석이 원본과 같은지 다시 확인하고, 다르면 원본을 돌려주고 경고합니다.

| # | 케이스 |
|---|---|
| 1 | 동적 WHERE(dynamic) + isNotEmpty 여러 개 + iterate IN |
| 2 | sql 조각 + include + ROWNUM 페이징 + CDATA 비교식 |
| 3 | WITH 안의 동적 조건 + 집계 + CASE |
| 4 | UNION ALL 갈래마다 동적 조건 + 스칼라 서브쿼리 |
| 5 | INSERT + selectKey + 동적 컬럼 |
| 6 | UPDATE + dynamic SET |
| 7 | MERGE + 동적 조건 |
| 8 | EXISTS 서브쿼리 안의 동적 조건 + 주석 보존 |

## 1. 동적 WHERE(dynamic) + isNotEmpty 여러 개 + iterate IN

입력
```xml
<select id="selItemList" parameterClass="map" resultClass="hashmap">
select a.item_no, a.cust_no, c.cust_nm, a.stk_amt, a.open_dt from tb_item a, tb_cust c
<dynamic prepend="where">
<isNotEmpty prepend="and" property="shCd">a.sh_cd = #shCd#</isNotEmpty>
<isNotEmpty prepend="and" property="custNm">c.cust_nm like '%' || #custNm# || '%'</isNotEmpty>
<isNotEmpty prepend="and" property="statList">a.item_stat in <iterate property="statList" open="(" close=")" conjunction=",">#statList[]#</iterate></isNotEmpty>
<isEqual prepend="and" property="onlyLive" compareValue="Y">a.close_dt is null</isEqual>
</dynamic>
and a.cust_no = c.cust_no
order by a.open_dt desc
</select>
```

결과
```xml
<select id="selItemList" parameterClass="map" resultClass="hashmap">
    SELECT A.ITEM_NO
         , A.CUST_NO
         , C.CUST_NM
         , A.STK_AMT
         , A.OPEN_DT
    FROM   TB_ITEM A
         , TB_CUST C
    <dynamic prepend="where">
        <isNotEmpty prepend="and" property="shCd">
            A.SH_CD     = #shCd#
        </isNotEmpty>
        <isNotEmpty prepend="and" property="custNm">
            C.CUST_NM   LIKE '%' || #custNm# || '%'
        </isNotEmpty>
        <isNotEmpty prepend="and" property="statList">
            A.ITEM_STAT IN
                <iterate property="statList" open="(" close=")" conjunction=",">
                    #statList[]#
                </iterate>
        </isNotEmpty>
        <isEqual prepend="and" property="onlyLive" compareValue="Y">
            A.CLOSE_DT  IS NULL
        </isEqual>
    </dynamic>
       AND A.CUST_NO   = C.CUST_NO
    ORDER BY A.OPEN_DT DESC
</select>
```

볼 점
- `<dynamic prepend="where">` 안의 조건들이 WHERE 조건 열에 맞춰 들여써지고, 태그 안 비교 연산자(`=`, `LIKE`, `IN`, `IS`)도 바깥 `AND A.CUST_NO = C.CUST_NO` 와 같은 열로 맞습니다.
- `<iterate>` 는 `IN` 다음 줄에 한 단계 더 들여씁니다.

## 2. sql 조각 + include + ROWNUM 페이징 + CDATA 비교식

입력
```xml
<sql id="itemCols">a.item_no, a.item_nm, a.stk_amt, a.open_dt</sql>
<select id="selItemPage" parameterClass="map" resultClass="hashmap">
select * from (select rownum rnum, pg.* from (
select <include refid="itemCols"/>, b.br_nm from tb_item a join tb_branch b on b.sh_cd = a.sh_cd
where a.open_dt <![CDATA[>=]]> #fromDt# and a.open_dt <![CDATA[<]]> #toDt#
<isNotEmpty prepend="and" property="shCd">a.sh_cd = #shCd#</isNotEmpty>
order by $sortCol$ $sortDir$) pg where rownum <![CDATA[<=]]> #endRow#) where rnum <![CDATA[>=]]> #startRow#
</select>
```

결과
```xml
<sql id="itemCols">
    A.ITEM_NO, A.ITEM_NM, A.STK_AMT, A.OPEN_DT
</sql>
<select id="selItemPage" parameterClass="map" resultClass="hashmap">
    SELECT *
    FROM   (SELECT ROWNUM RNUM
                 , PG.*
            FROM   (SELECT <include refid="itemCols"/>
                         , B.BR_NM
                    FROM   TB_ITEM A
                    JOIN   TB_BRANCH B
                        ON B.SH_CD = A.SH_CD
                    WHERE  A.OPEN_DT <![CDATA[ >= ]]> #fromDt#
                       AND A.OPEN_DT <![CDATA[ < ]]> #toDt#
                       <isNotEmpty prepend="and" property="shCd">
                           A.SH_CD   = #shCd#
                       </isNotEmpty>
                    ORDER BY $sortCol$ $sortDir$) PG
            WHERE  ROWNUM <![CDATA[ <= ]]> #endRow#)
    WHERE  RNUM <![CDATA[ >= ]]> #startRow#
</select>
```

볼 점
- `SELECT <include refid="itemCols"/>` 는 SELECT 줄에 그대로 붙고, 뒤의 `, B.BR_NM` 이 목록 열에 맞춰집니다.
- 3단 페이징 인라인 뷰도 괄호마다 기준 열을 새로 잡아 들여씁니다.
- `<![CDATA[ >= ]]>` 같은 비교식은 다른 조건의 연산자와 같은 열에 둡니다.
- `$sortCol$ $sortDir$` 같은 치환 문자는 손대지 않습니다.

## 3. WITH 안의 동적 조건 + 집계 + CASE

입력
```xml
<select id="selGradeSum" parameterClass="map" resultClass="hashmap">
with stk as (select b.cust_no, sum(b.stk_amt) stk_sum from tb_item_stk b where b.base_dt = #baseDt# <isNotEmpty prepend="and" property="prodCd">b.prod_cd = #prodCd#</isNotEmpty> group by b.cust_no),
od as (select t.cust_no, count(*) od_cnt from tb_od_hist t where t.od_dt between #fromDt# and #toDt# group by t.cust_no)
select c.cust_no, c.cust_nm, case when stk.stk_sum &gt;= 100000000 and od.od_cnt &gt;= 10 then 'VVIP' when stk.stk_sum &gt;= 10000000 then 'VIP' else 'NORMAL' end grade, nvl(stk.stk_sum,0) stk_sum, nvl(od.od_cnt,0) od_cnt
from tb_cust c left join stk on stk.cust_no = c.cust_no left join od on od.cust_no = c.cust_no
where c.use_yn = 'Y'
</select>
```

결과
```xml
<select id="selGradeSum" parameterClass="map" resultClass="hashmap">
    WITH
    STK AS (
        SELECT B.CUST_NO
             , SUM(B.STK_AMT) STK_SUM
        FROM   TB_ITEM_STK B
        WHERE  B.BASE_DT = #baseDt#
           <isNotEmpty prepend="and" property="prodCd">
               B.PROD_CD = #prodCd#
           </isNotEmpty>
        GROUP BY B.CUST_NO
    ),
    OD AS (
        SELECT T.CUST_NO
             , COUNT(*) OD_CNT
        FROM   TB_OD_HIST T
        WHERE  T.OD_DT BETWEEN #fromDt# AND #toDt#
        GROUP BY T.CUST_NO
    )
    SELECT C.CUST_NO
         , C.CUST_NM
         , CASE WHEN STK.STK_SUM &gt;= 100000000 AND OD.OD_CNT &gt;= 10 THEN 'VVIP'
                WHEN STK.STK_SUM &gt;= 10000000                         THEN 'VIP'
                ELSE 'NORMAL'
           END GRADE
         , NVL(STK.STK_SUM, 0) STK_SUM
         , NVL(OD.OD_CNT, 0)   OD_CNT
    FROM   TB_CUST C
    LEFT JOIN STK
        ON STK.CUST_NO = C.CUST_NO
    LEFT JOIN OD
        ON OD.CUST_NO = C.CUST_NO
    WHERE  C.USE_YN = 'Y'
</select>
```

볼 점
- WITH 안의 `<isNotEmpty>` 도 그 WITH 블록의 WHERE 열에 맞춥니다.
- CASE 는 WHEN/ELSE 를 같은 열, THEN 위치를 맞추고 `&gt;=` 엔티티는 그대로 둡니다.

## 4. UNION ALL 갈래마다 동적 조건 + 스칼라 서브쿼리

입력
```xml
<select id="selOdAll" parameterClass="map" resultClass="hashmap">
select 'RCV' gb, d.item_no, d.rcv_amt amt, (select max(x.memo) from tb_memo x where x.item_no = d.item_no) memo from tb_receipt d where d.rcv_dt = #baseDt# <isNotEmpty prepend="and" property="itemNo">d.item_no = #itemNo#</isNotEmpty>
union all
select 'SHP', w.item_no, -w.shp_amt, null from tb_shipment w where w.shp_dt = #baseDt# <isNotEmpty prepend="and" property="itemNo">w.item_no = #itemNo#</isNotEmpty>
order by 2, 1
</select>
```

결과
```xml
<select id="selOdAll" parameterClass="map" resultClass="hashmap">
    SELECT 'RCV'     GB
         , D.ITEM_NO
         , D.RCV_AMT AMT
         , (SELECT MAX(X.MEMO)
            FROM   TB_MEMO X
            WHERE  X.ITEM_NO = D.ITEM_NO) MEMO
    FROM   TB_RECEIPT D
    WHERE  D.RCV_DT  = #baseDt#
       <isNotEmpty prepend="and" property="itemNo">
           D.ITEM_NO = #itemNo#
       </isNotEmpty>
    UNION ALL
    SELECT 'SHP'
         , W.ITEM_NO
         , -W.SHP_AMT
         , NULL
    FROM   TB_SHIPMENT W
    WHERE  W.SHP_DT  = #baseDt#
       <isNotEmpty prepend="and" property="itemNo">
           W.ITEM_NO = #itemNo#
       </isNotEmpty>
    ORDER BY 2
         , 1
</select>
```

볼 점
- UNION ALL 갈래마다 동적 조건이 각자의 WHERE 열에 맞춰집니다.
- 스칼라 서브쿼리는 괄호 다음 열을 기준으로 들여씁니다.

## 5. INSERT + selectKey + 동적 컬럼

입력
```xml
<insert id="insItem" parameterClass="map">
<selectKey keyProperty="itemNo" resultClass="string">select 'A' || lpad(seq_item.nextval, 9, '0') from dual</selectKey>
insert into tb_item (item_no, cust_no, sh_cd, item_stat, open_dt <isNotEmpty prepend="," property="memo">memo</isNotEmpty>)
values (#itemNo#, #custNo#, #shCd#, '01', sysdate <isNotEmpty prepend="," property="memo">#memo#</isNotEmpty>)
</insert>
```

결과
```xml
<insert id="insItem" parameterClass="map">
    <selectKey keyProperty="itemNo" resultClass="string">
        SELECT 'A' || LPAD(SEQ_ITEM.NEXTVAL, 9, '0')
        FROM   DUAL
    </selectKey>
    INSERT INTO TB_ITEM
         ( ITEM_NO
         , CUST_NO
         , SH_CD
         , ITEM_STAT
         , OPEN_DT
         <isNotEmpty prepend="," property="memo">
             MEMO
         </isNotEmpty>
         )
    VALUES
         ( #itemNo#
         , #custNo#
         , #shCd#
         , '01'
         , SYSDATE
         <isNotEmpty prepend="," property="memo">
             #memo#
         </isNotEmpty>
         )
</insert>
```

볼 점
- `<selectKey>` 는 따로 정렬하고, INSERT 컬럼 목록·VALUES 목록 안의 `<isNotEmpty prepend=",">` 도 목록 열에 맞춥니다.

## 6. UPDATE + dynamic SET

입력
```xml
<update id="updItem" parameterClass="map">
update tb_item set upd_dt = sysdate, upd_id = #userId#
<isNotEmpty prepend="," property="itemNm">item_nm = #itemNm#</isNotEmpty>
<isNotEmpty prepend="," property="stat">item_stat = #stat#</isNotEmpty>
where item_no = #itemNo# and item_stat &lt;&gt; '99'
</update>
```

결과
```xml
<update id="updItem" parameterClass="map">
    UPDATE TB_ITEM
    SET    UPD_DT    = SYSDATE
         , UPD_ID    = #userId#
         <isNotEmpty prepend="," property="itemNm">
             ITEM_NM   = #itemNm#
         </isNotEmpty>
         <isNotEmpty prepend="," property="stat">
             ITEM_STAT = #stat#
         </isNotEmpty>
    WHERE  ITEM_NO   = #itemNo#
       AND ITEM_STAT &lt;&gt; '99'
</update>
```

볼 점
- UPDATE SET 목록 안의 동적 항목이 `=` 위치까지 다른 SET 항목과 맞습니다.
- `&lt;&gt;` 엔티티는 그대로 둡니다.

## 7. MERGE + 동적 조건

입력
```xml
<update id="mrgDailySum" parameterClass="map">
merge into tb_daily_sum s using (select a.sh_cd, count(*) cnt, sum(a.stk_amt) tot from tb_item a where a.item_stat = '01' <isNotEmpty prepend="and" property="shCd">a.sh_cd = #shCd#</isNotEmpty> group by a.sh_cd) v
on (s.base_dt = #baseDt# and s.sh_cd = v.sh_cd)
when matched then update set s.cnt = v.cnt, s.tot = v.tot, s.upd_dt = sysdate
when not matched then insert (base_dt, sh_cd, cnt, tot, reg_dt) values (#baseDt#, v.sh_cd, v.cnt, v.tot, sysdate)
</update>
```

결과
```xml
<update id="mrgDailySum" parameterClass="map">
    MERGE INTO TB_DAILY_SUM S
    USING (SELECT A.SH_CD
                , COUNT(*)       CNT
                , SUM(A.STK_AMT) TOT
           FROM   TB_ITEM A
           WHERE  A.ITEM_STAT = '01'
              <isNotEmpty prepend="and" property="shCd">
                  A.SH_CD     = #shCd#
              </isNotEmpty>
           GROUP BY A.SH_CD) V
       ON (S.BASE_DT = #baseDt# AND S.SH_CD = V.SH_CD)
     WHEN MATCHED THEN
          UPDATE
          SET    S.CNT    = V.CNT
               , S.TOT    = V.TOT
               , S.UPD_DT = SYSDATE
     WHEN NOT MATCHED THEN
          INSERT (BASE_DT, SH_CD, CNT, TOT, REG_DT)
          VALUES (#baseDt#, V.SH_CD, V.CNT, V.TOT, SYSDATE)
</update>
```

볼 점
- MERGE 의 USING 서브쿼리, ON, WHEN MATCHED/NOT MATCHED 를 절마다 나눠 정렬합니다.
- USING 서브쿼리 안의 동적 조건도 그 서브쿼리의 WHERE 열에 맞춥니다.

## 8. EXISTS 서브쿼리 안의 동적 조건 + 주석 보존

입력
```xml
<select id="selResvCust" parameterClass="map" resultClass="hashmap">
select c.cust_no, c.cust_nm -- 고객명
  from tb_cust c
 where 1=1
 /* 예약 보유 고객만 */
 <isNotEmpty prepend="and" property="resvStat">exists (select 1 from tb_resv l where l.cust_no = c.cust_no and l.resv_stat = #resvStat# <isNotEmpty prepend="and" property="resvType">l.resv_type = #resvType#</isNotEmpty>)</isNotEmpty>
 order by c.cust_nm
</select>
```

결과
```xml
<select id="selResvCust" parameterClass="map" resultClass="hashmap">
    SELECT C.CUST_NO
           -- 고객명
         , C.CUST_NM
    FROM   TB_CUST C
    WHERE  1 = 1
       /* 예약 보유 고객만 */
       <isNotEmpty prepend="and" property="resvStat">
           EXISTS (SELECT 1
                   FROM   TB_RESV L
                   WHERE  L.CUST_NO   = C.CUST_NO
                      AND L.RESV_STAT = #resvStat#
                      <isNotEmpty prepend="and" property="resvType">
                          L.RESV_TYPE = #resvType#
                      </isNotEmpty>
                      )
       </isNotEmpty>
    ORDER BY C.CUST_NM
</select>
```

볼 점
- `-- 고객명`, `/* 예약 보유 고객만 */` 주석은 내용과 순서를 그대로 둡니다.
- EXISTS 서브쿼리 안에 다시 들어간 `<isNotEmpty>` 도 서브쿼리의 WHERE 열에 맞춥니다.

입력 원문은 `sample/format_cases.txt` 에 있습니다. 같은 형식(`@@@ 이름 설명` 다음 줄부터 본문)으로 늘려 갈 수 있습니다.
