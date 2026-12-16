select '' as col01
     , /* 처리방식 */ rq.prd_cd as col02
     , /* 상품코드 */ rq.resv_dcd as col03
     , /* 예약구분코드 */ -- decode(rq.rqst_path_cd, '03', '1', '2') as col04, /* 채널구분 */
       decode(rq.rqst_path_cd, '03', '1', '23', '1', '24', '3', '2') as col04
     , /* 20160106 채널구분 변경: 에이전트 실제 주문 생성시 (114) */ case when rq.rqst_path_cd = '114' then '4' when bs.job_dcd = '02' then '2' else '' end as col05
     , rq.cust_no as col06 -- 고객
  from tb_resv_rqst rq
  -- 기본정보
  join tb_cust_bsic bs on bs.cust_no = rq.cust_no
 where rq.resv_rqst_no = :rqstNo
   /* 진행중만 */ and rq.stts_cd <> '99'
