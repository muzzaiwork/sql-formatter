-- 부서별 급여 통계
with dept_sal as (select d.dept_id, d.dept_nm, sum(nvl(e.sal,0)) tot_sal, count(*) cnt from dept d, emp e where d.dept_id = e.dept_id(+) and e.use_yn(+) = 'Y' group by d.dept_id, d.dept_nm having count(*) > 0),
top_emp as (select emp_id, emp_nm, dept_id, hire_dt, row_number() over (partition by dept_id order by sal desc) rn from emp where hire_dt between to_date('20200101','YYYYMMDD') and sysdate)
select /*+ leading(s) use_nl(t) */ s.dept_nm as 부서명, s.tot_sal, decode(s.cnt, 0, 'N', 'Y') has_emp, t.emp_nm top_emp_nm,
 (select max(x.sal) from emp x where x.dept_id = s.dept_id) max_sal,
 case s.cnt when 0 then 'EMPTY' when 1 then 'SINGLE' else 'MULTI' end size_cd,
 nvl(substr(to_char(t.hire_dt, 'YYYYMMDD'), 1, 4), lpad(trim(to_char(s.cnt)), 4, '0')) yyyy -- 연도
from dept_sal s inner join top_emp t on s.dept_id = t.dept_id and t.rn = 1
where s.tot_sal >= :min_sal and (s.dept_nm like '%영업%' or s.dept_nm in ('A','B')) and exists (select 1 from dual where 1=1) and s.cnt is not null
union all
select '합계', sum(tot_sal), null, null, null, null, null from dept_sal
order by 2 desc nulls last;
