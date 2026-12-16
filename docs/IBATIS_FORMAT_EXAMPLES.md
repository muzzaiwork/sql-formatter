# iBatis 정렬 예시 모음 (복잡한 케이스)

한 줄로 붙어 있거나 소문자로 섞여 있는 iBatis 쿼리를 넣었을 때의 정렬 결과입니다. 결과는 프로그램 출력을 그대로 붙였습니다.

> 이 문서의 결과는 화면 기본 모양(**키워드 왼쪽 정렬 + 주석은 항목 위 줄로**, CLI 는 `-left -hoist`) 기준입니다. 두 체크를 끄면 키워드 오른쪽 정렬·주석 제자리 모양이 됩니다. 세 번째 체크 **긴 식 읽기 쉽게**는 끈 모양으로 적었습니다([정렬 스타일](GUI_GUIDE.md#3-1-정렬-스타일-키워드-왼쪽-정렬-주석은-항목-위-줄로)).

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
<select id="selAcctList" parameterClass="map" resultClass="hashmap">
select a.acct_no, a.cust_no, c.cust_nm, a.bal_amt, a.open_dt from tb_acct a, tb_cust c
<dynamic prepend="where">
<isNotEmpty prepend="and" property="brCd">a.br_cd = #brCd#</isNotEmpty>
<isNotEmpty prepend="and" property="custNm">c.cust_nm like '%' || #custNm# || '%'</isNotEmpty>
<isNotEmpty prepend="and" property="statList">a.acct_stat in <iterate property="statList" open="(" close=")" conjunction=",">#statList[]#</iterate></isNotEmpty>
<isEqual prepend="and" property="onlyLive" compareValue="Y">a.close_dt is null</isEqual>
</dynamic>
and a.cust_no = c.cust_no
order by a.open_dt desc
</select>
```

결과
```xml
<select id="selAcctList" parameterClass="map" resultClass="hashmap">
    SELECT A.ACCT_NO
         , A.CUST_NO
         , C.CUST_NM
         , A.BAL_AMT
         , A.OPEN_DT
    FROM   TB_ACCT A
         , TB_CUST C
    <dynamic prepend="where">
        <isNotEmpty prepend="and" property="brCd">
            A.BR_CD     = #brCd#
        </isNotEmpty>
        <isNotEmpty prepend="and" property="custNm">
            C.CUST_NM   LIKE '%' || #custNm# || '%'
        </isNotEmpty>
        <isNotEmpty prepend="and" property="statList">
            A.ACCT_STAT IN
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
<sql id="acctCols">a.acct_no, a.acct_nm, a.bal_amt, a.open_dt</sql>
<select id="selAcctPage" parameterClass="map" resultClass="hashmap">
select * from (select rownum rnum, pg.* from (
select <include refid="acctCols"/>, b.br_nm from tb_acct a join tb_branch b on b.br_cd = a.br_cd
where a.open_dt <![CDATA[>=]]> #fromDt# and a.open_dt <![CDATA[<]]> #toDt#
<isNotEmpty prepend="and" property="brCd">a.br_cd = #brCd#</isNotEmpty>
order by $sortCol$ $sortDir$) pg where rownum <![CDATA[<=]]> #endRow#) where rnum <![CDATA[>=]]> #startRow#
</select>
```

결과
```xml
<sql id="acctCols">
    A.ACCT_NO, A.ACCT_NM, A.BAL_AMT, A.OPEN_DT
</sql>
<select id="selAcctPage" parameterClass="map" resultClass="hashmap">
    SELECT *
    FROM   (SELECT ROWNUM RNUM
                 , PG.*
            FROM   (SELECT <include refid="acctCols"/>
                         , B.BR_NM
                    FROM   TB_ACCT A
                    JOIN   TB_BRANCH B
                        ON B.BR_CD = A.BR_CD
                    WHERE  A.OPEN_DT <![CDATA[ >= ]]> #fromDt#
                       AND A.OPEN_DT <![CDATA[ < ]]> #toDt#
                       <isNotEmpty prepend="and" property="brCd">
                           A.BR_CD   = #brCd#
                       </isNotEmpty>
                    ORDER BY $sortCol$ $sortDir$) PG
            WHERE  ROWNUM <![CDATA[ <= ]]> #endRow#)
    WHERE  RNUM <![CDATA[ >= ]]> #startRow#
</select>
```

볼 점
- `SELECT <include refid="acctCols"/>` 는 SELECT 줄에 그대로 붙고, 뒤의 `, B.BR_NM` 이 목록 열에 맞춰집니다.
- 3단 페이징 인라인 뷰도 괄호마다 기준 열을 새로 잡아 들여씁니다.
- `<![CDATA[ >= ]]>` 같은 비교식은 다른 조건의 연산자와 같은 열에 둡니다.
- `$sortCol$ $sortDir$` 같은 치환 문자는 손대지 않습니다.

## 3. WITH 안의 동적 조건 + 집계 + CASE

입력
```xml
<select id="selGradeSum" parameterClass="map" resultClass="hashmap">
with bal as (select b.cust_no, sum(b.bal_amt) bal_sum from tb_acct_bal b where b.base_dt = #baseDt# <isNotEmpty prepend="and" property="prodCd">b.prod_cd = #prodCd#</isNotEmpty> group by b.cust_no),
tx as (select t.cust_no, count(*) tx_cnt from tb_tx_hist t where t.tx_dt between #fromDt# and #toDt# group by t.cust_no)
select c.cust_no, c.cust_nm, case when bal.bal_sum &gt;= 100000000 and tx.tx_cnt &gt;= 10 then 'VVIP' when bal.bal_sum &gt;= 10000000 then 'VIP' else 'NORMAL' end grade, nvl(bal.bal_sum,0) bal_sum, nvl(tx.tx_cnt,0) tx_cnt
from tb_cust c left join bal on bal.cust_no = c.cust_no left join tx on tx.cust_no = c.cust_no
where c.use_yn = 'Y'
</select>
```

결과
```xml
<select id="selGradeSum" parameterClass="map" resultClass="hashmap">
    WITH
    BAL AS (
        SELECT B.CUST_NO
             , SUM(B.BAL_AMT) BAL_SUM
        FROM   TB_ACCT_BAL B
        WHERE  B.BASE_DT = #baseDt#
           <isNotEmpty prepend="and" property="prodCd">
               B.PROD_CD = #prodCd#
           </isNotEmpty>
        GROUP BY B.CUST_NO
    ),
    TX AS (
        SELECT T.CUST_NO
             , COUNT(*) TX_CNT
        FROM   TB_TX_HIST T
        WHERE  T.TX_DT BETWEEN #fromDt# AND #toDt#
        GROUP BY T.CUST_NO
    )
    SELECT C.CUST_NO
         , C.CUST_NM
         , CASE WHEN BAL.BAL_SUM &gt;= 100000000 AND TX.TX_CNT &gt;= 10 THEN 'VVIP'
                WHEN BAL.BAL_SUM &gt;= 10000000                         THEN 'VIP'
                ELSE 'NORMAL'
           END GRADE
         , NVL(BAL.BAL_SUM, 0) BAL_SUM
         , NVL(TX.TX_CNT, 0)   TX_CNT
    FROM   TB_CUST C
    LEFT JOIN BAL
        ON BAL.CUST_NO = C.CUST_NO
    LEFT JOIN TX
        ON TX.CUST_NO = C.CUST_NO
    WHERE  C.USE_YN = 'Y'
</select>
```

볼 점
- WITH 안의 `<isNotEmpty>` 도 그 WITH 블록의 WHERE 열에 맞춥니다.
- CASE 는 WHEN/ELSE 를 같은 열, THEN 위치를 맞추고 `&gt;=` 엔티티는 그대로 둡니다.

## 4. UNION ALL 갈래마다 동적 조건 + 스칼라 서브쿼리

입력
```xml
<select id="selTxAll" parameterClass="map" resultClass="hashmap">
select 'DEP' gb, d.acct_no, d.dep_amt amt, (select max(x.memo) from tb_memo x where x.acct_no = d.acct_no) memo from tb_deposit d where d.dep_dt = #baseDt# <isNotEmpty prepend="and" property="acctNo">d.acct_no = #acctNo#</isNotEmpty>
union all
select 'WDR', w.acct_no, -w.wdr_amt, null from tb_withdraw w where w.wdr_dt = #baseDt# <isNotEmpty prepend="and" property="acctNo">w.acct_no = #acctNo#</isNotEmpty>
order by 2, 1
</select>
```

결과
```xml
<select id="selTxAll" parameterClass="map" resultClass="hashmap">
    SELECT 'DEP'     GB
         , D.ACCT_NO
         , D.DEP_AMT AMT
         , (SELECT MAX(X.MEMO)
            FROM   TB_MEMO X
            WHERE  X.ACCT_NO = D.ACCT_NO) MEMO
    FROM   TB_DEPOSIT D
    WHERE  D.DEP_DT  = #baseDt#
       <isNotEmpty prepend="and" property="acctNo">
           D.ACCT_NO = #acctNo#
       </isNotEmpty>
    UNION ALL
    SELECT 'WDR'
         , W.ACCT_NO
         , -W.WDR_AMT
         , NULL
    FROM   TB_WITHDRAW W
    WHERE  W.WDR_DT  = #baseDt#
       <isNotEmpty prepend="and" property="acctNo">
           W.ACCT_NO = #acctNo#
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
<insert id="insAcct" parameterClass="map">
<selectKey keyProperty="acctNo" resultClass="string">select 'A' || lpad(seq_acct.nextval, 9, '0') from dual</selectKey>
insert into tb_acct (acct_no, cust_no, br_cd, acct_stat, open_dt <isNotEmpty prepend="," property="memo">memo</isNotEmpty>)
values (#acctNo#, #custNo#, #brCd#, '01', sysdate <isNotEmpty prepend="," property="memo">#memo#</isNotEmpty>)
</insert>
```

결과
```xml
<insert id="insAcct" parameterClass="map">
    <selectKey keyProperty="acctNo" resultClass="string">
        SELECT 'A' || LPAD(SEQ_ACCT.NEXTVAL, 9, '0')
        FROM   DUAL
    </selectKey>
    INSERT INTO TB_ACCT
         ( ACCT_NO
         , CUST_NO
         , BR_CD
         , ACCT_STAT
         , OPEN_DT
         <isNotEmpty prepend="," property="memo">
             MEMO
         </isNotEmpty>
         )
    VALUES
         ( #acctNo#
         , #custNo#
         , #brCd#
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
<update id="updAcct" parameterClass="map">
update tb_acct set upd_dt = sysdate, upd_id = #userId#
<isNotEmpty prepend="," property="acctNm">acct_nm = #acctNm#</isNotEmpty>
<isNotEmpty prepend="," property="stat">acct_stat = #stat#</isNotEmpty>
where acct_no = #acctNo# and acct_stat &lt;&gt; '99'
</update>
```

결과
```xml
<update id="updAcct" parameterClass="map">
    UPDATE TB_ACCT
    SET    UPD_DT    = SYSDATE
         , UPD_ID    = #userId#
         <isNotEmpty prepend="," property="acctNm">
             ACCT_NM   = #acctNm#
         </isNotEmpty>
         <isNotEmpty prepend="," property="stat">
             ACCT_STAT = #stat#
         </isNotEmpty>
    WHERE  ACCT_NO   = #acctNo#
       AND ACCT_STAT &lt;&gt; '99'
</update>
```

볼 점
- UPDATE SET 목록 안의 동적 항목이 `=` 위치까지 다른 SET 항목과 맞습니다.
- `&lt;&gt;` 엔티티는 그대로 둡니다.

## 7. MERGE + 동적 조건

입력
```xml
<update id="mrgDailySum" parameterClass="map">
merge into tb_daily_sum s using (select a.br_cd, count(*) cnt, sum(a.bal_amt) tot from tb_acct a where a.acct_stat = '01' <isNotEmpty prepend="and" property="brCd">a.br_cd = #brCd#</isNotEmpty> group by a.br_cd) v
on (s.base_dt = #baseDt# and s.br_cd = v.br_cd)
when matched then update set s.cnt = v.cnt, s.tot = v.tot, s.upd_dt = sysdate
when not matched then insert (base_dt, br_cd, cnt, tot, reg_dt) values (#baseDt#, v.br_cd, v.cnt, v.tot, sysdate)
</update>
```

결과
```xml
<update id="mrgDailySum" parameterClass="map">
    MERGE INTO TB_DAILY_SUM S
    USING (SELECT A.BR_CD
                , COUNT(*)       CNT
                , SUM(A.BAL_AMT) TOT
           FROM   TB_ACCT A
           WHERE  A.ACCT_STAT = '01'
              <isNotEmpty prepend="and" property="brCd">
                  A.BR_CD     = #brCd#
              </isNotEmpty>
           GROUP BY A.BR_CD) V
       ON (S.BASE_DT = #baseDt# AND S.BR_CD = V.BR_CD)
     WHEN MATCHED THEN
          UPDATE
          SET    S.CNT    = V.CNT
               , S.TOT    = V.TOT
               , S.UPD_DT = SYSDATE
     WHEN NOT MATCHED THEN
          INSERT (BASE_DT, BR_CD, CNT, TOT, REG_DT)
          VALUES (#baseDt#, V.BR_CD, V.CNT, V.TOT, SYSDATE)
</update>
```

볼 점
- MERGE 의 USING 서브쿼리, ON, WHEN MATCHED/NOT MATCHED 를 절마다 나눠 정렬합니다.
- USING 서브쿼리 안의 동적 조건도 그 서브쿼리의 WHERE 열에 맞춥니다.

## 8. EXISTS 서브쿼리 안의 동적 조건 + 주석 보존

입력
```xml
<select id="selLoanCust" parameterClass="map" resultClass="hashmap">
select c.cust_no, c.cust_nm -- 고객명
  from tb_cust c
 where 1=1
 /* 대출 보유 고객만 */
 <isNotEmpty prepend="and" property="loanStat">exists (select 1 from tb_loan l where l.cust_no = c.cust_no and l.loan_stat = #loanStat# <isNotEmpty prepend="and" property="loanType">l.loan_type = #loanType#</isNotEmpty>)</isNotEmpty>
 order by c.cust_nm
</select>
```

결과
```xml
<select id="selLoanCust" parameterClass="map" resultClass="hashmap">
    SELECT C.CUST_NO
           -- 고객명
         , C.CUST_NM
    FROM   TB_CUST C
    WHERE  1 = 1
       /* 대출 보유 고객만 */
       <isNotEmpty prepend="and" property="loanStat">
           EXISTS (SELECT 1
                   FROM   TB_LOAN L
                   WHERE  L.CUST_NO   = C.CUST_NO
                      AND L.LOAN_STAT = #loanStat#
                      <isNotEmpty prepend="and" property="loanType">
                          L.LOAN_TYPE = #loanType#
                      </isNotEmpty>
                      )
       </isNotEmpty>
    ORDER BY C.CUST_NM
</select>
```

볼 점
- `-- 고객명`, `/* 대출 보유 고객만 */` 주석은 내용과 순서를 그대로 둡니다.
- EXISTS 서브쿼리 안에 다시 들어간 `<isNotEmpty>` 도 서브쿼리의 WHERE 열에 맞춥니다.

입력 원문은 `sample/format_cases.txt` 에 있습니다. 같은 형식(`@@@ 이름 설명` 다음 줄부터 본문)으로 늘려 갈 수 있습니다.
