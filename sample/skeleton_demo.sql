select case when nvl(b.rcvy_stts_cd, 'N') = '07' then 'N' else a.dm_ban_yn end as dm_ban_yn
     , (select count(*) from tb_tx_hist t where t.acct_no = a.acct_no) tx_cnt
from (select bal.acct_no as acct_no, info.dm_ban_yn as dm_ban_yn
      from tb_cust_info info
      left outer join tb_acct_bal bal on info.cust_no = bal.cust_no
      where bal.acct_no = :acctNo) a
left outer join (select dr.acct_no as acct_no, nvl(rc.rcvy_stts_cd, 'N') as rcvy_stts_cd
      from tb_debt_rglt dr
      inner join tb_crdt_rcvy rc on (rc.cust_no = dr.cust_no and rc.rglt_seq = dr.rglt_seq)
      where dr.acct_no = :acctNo
        and dr.rglt_dcd = '02'
        and dr.rglt_seq = (select max(x.rglt_seq) from tb_debt_rglt x where x.cust_no = dr.cust_no and x.acct_no = dr.acct_no)) b
  on a.acct_no = b.acct_no
where exists (select 1 from tb_acct c where c.acct_no = a.acct_no and c.stat_cd = '01')
