select case when nvl(b.proc_stts_cd, 'N') = '07' then 'N' else a.dm_ban_yn end as dm_ban_yn
     , (select count(*) from tb_od_hist t where t.item_no = a.item_no) od_cnt
from (select stk.item_no as item_no, info.dm_ban_yn as dm_ban_yn
      from tb_cust_info info
      left outer join tb_item_stk stk on info.cust_no = stk.cust_no
      where stk.item_no = :itemNo) a
left outer join (select dr.item_no as item_no, nvl(rc.proc_stts_cd, 'N') as proc_stts_cd
      from tb_item_rtrn dr
      inner join tb_rtrn_proc rc on (rc.cust_no = dr.cust_no and rc.rtrn_seq = dr.rtrn_seq)
      where dr.item_no = :itemNo
        and dr.rtrn_dcd = '02'
        and dr.rtrn_seq = (select max(x.rtrn_seq) from tb_item_rtrn x where x.cust_no = dr.cust_no and x.item_no = dr.item_no)) b
  on a.item_no = b.item_no
where exists (select 1 from tb_item c where c.item_no = a.item_no and c.stat_cd = '01')
