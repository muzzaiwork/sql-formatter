# 백로그

> 🧑‍💻 개발 담당이 갱신. 우선순위: 요구사항 위반 수정 > 요구사항 범위 안의 개선 > 새 기능.
> 형식: `[ID] 제목 — 관련 요구사항 · 보고자 · 난이도 · 상태`

## 진행 중
- [C11] 함수 `)` 바로 뒤에 주석이 오면 짧은 함수도 인자마다 줄바꿈 — 요구사항 2-6 위반 · 현업(높음) · 작음~중간 · **4단계 구현·검증 완료, 5단계 결과 검토 대기** (확인 ①: C11 선택, 확인 ②: 설계안 1 승인 — `IN (…)` 목록 포함)
  - 원인: SqlFormatter.java `renderGroup` 의 `fits = !inline.multi() && …` — 닫는 `)` 의 줄 주석이 `needNl` 을, 여러 줄 주석이 `\n` 을 만들어 '여러 줄'로 판정
  - 변경: SqlFormatter.java — 한 줄 판정 때 `g.close.trailingComments` 를 잠시 떼고 그린 뒤 되돌리고, 판정 뒤 `writeTrailing` 으로 붙임(폭·3단계 중첩 판정에서도 주석 길이 제외). `writeToken` 의 뒤 주석 출력 부분을 `writeTrailing` 으로 분리(동작 같음). 다시 그리지 않아 중첩 시 비용 증가 없음
  - 테스트: FormatterTest +7 (바뀜 4: SELECT·WHERE `--`, GROUP BY·ORDER BY, 여러 줄 `/* */`, IN 목록 / 그대로 3: 인자 안 주석, 안쪽 함수 `)` 뒤 주석, 3단계 중첩)
  - 검증: `bash build.sh` 10종 통과 (FormatterTest 42/0, Fuzz·Stress 실패 0). 기존 테스트 기대값 변경 없음. 현업 재현 쿼리가 `NVL(A.BAL_AMT, 0) -- 잔액` 한 줄로 나옴
  - 커밋: 아직 안 함
- [C6] 함수 인자 안 쉼표 누락 감지 — 요구사항 4 위반 · 현업(높음) · 중간 · **4단계 구현·검증 완료, 5단계 결과 검토 대기** (확인 ①: 관찰자 선택, 확인 ②: 설계안 1 승인)
  - 변경: SqlParser.java(`checkAdjacentLiterals` 확장 + `isValueBeforeLiteral`·`LITERAL_LEAD_WORDS`), ParserTest.java(+11건: 감지 5·오탐 방지 6)
  - 검증: `./build.sh` 10종 통과(ParserTest 45/0, Fuzz·Stress 실패 0, +x 부여 후 재확인). sample/*.sql 4개 모두 "오류 없음" 유지, 기존 테스트 기대값 변경 없음
  - 커밋: 아직 안 함. (한때 `1cba448` 에 섞여 들어갔으나 관찰자가 분리 → 지금 `800efdf` 는 build.sh 모드 변경만)
  - 범위: 괄호 인자 안 '컬럼·바인드·`)` 바로 뒤 문자열/숫자' 만. 예외 단어 LEADING·TRAILING·BOTH·PATH·TRUNCATE·DEFAULT
  - 남는 한계(후속 후보 H9): 컬럼↔컬럼(`NVL(A.SAL A.COMM)`), 리터럴→컬럼(`'1' A.Y`)
- [H10] 빌드 시 javac `Note: ... deprecated API` 2줄 제거 — 요구사항 밖(빌드) · 진행기 '실패' 판정 대응 · 작음 · **구현 완료, 커밋 전** (관찰자 지시 "1번으로 해봐")
  - 원인: SpecEditor.java `getMenuShortcutKeyMask()` 2곳, SqlFormatterGui.java `modelToView(int)` 2곳 (JDK 9+ deprecated, 1.8 대체 API 없음). `-nowarn`·`-Xlint:-deprecation` 으로는 안 사라짐
  - 변경: 4곳 지역 변수 선언에 `@SuppressWarnings("deprecation")` (SpecEditor 는 지역 변수 `menuMask` 로 분리). 동작 변화 없음
  - 검증: `./build.sh` 10종 통과, Note 출력 없음. `javac --release 8` 컴파일 통과
  - 진행기(단계 지시·빌드 재확인·커밋·LOG 기록 자동화)가 깨끗한 출력도 '실패'로 판정하던 문제 → 관찰자가 진행기 수정. 잔여물 `BACKLOG.md.tmp` 삭제됨

## 후보
> 사이클 2 후보 정리 (2026-12-16). 현업 새 위반 4건(C11~C14) + UX 높음 1건(C15). 개발 담당은 이번에 CLI 재현을 못 함(실행 권한 거부) → 재현은 현업 보고 기준, 원인은 코드 확인으로 추정. 3단계 설계 전에 CLI 로 재현을 확인한다.
> 사이클 1 후보 C7~C10 은 그대로 남김. 우선순위는 C11·C12(위반·높음) > C7·C13·C14·C8(위반·중간) > C9 > C15·C10(범위 안).

  - 재현: `select a.acct_no, nvl(a.bal_amt,0) -- 잔액` / `where a.nm = nvl(:nm,'X') -- 이름` → `NVL(A.BAL_AMT` ↵ `, 0) -- 잔액`. `/* */` 여러 줄도 같음
  - 추정 원인: 함수를 한 줄로 둘 수 있는지 볼 때 닫는 `)` 의 trailingComments 가 줄바꿈 조건(`needNl`·`lineHasComment`)으로 함께 잡힘 (SqlFormatter.java `writeToken` 567행 부근)
  - 영향: SqlFormatter.java, FormatterTest(+회귀). **기존 정렬 결과가 바뀜**(이 모양이 있는 sample·기대값) → 확인 ② 필수. 주석 위치·내용은 그대로
- [C12] iBatis 동적 태그가 있으면 WITH 블록 사이·UNION 앞뒤 빈 줄이 사라짐 — 요구사항 2-4·2-7 위반 · 현업(높음) · 중간 · 후보
  - 재현: `<select>` 안 `with base as (… <isNotEmpty …> … </isNotEmpty>), b2 as (…) select … union all select …` → 빈 줄 없음. 태그를 빼면 정상
  - 추정 원인: IbatisFormatter.java 1349~1355행 "빈 줄 제거"가 SQL 정렬이 만든 빈 줄까지 지움
  - 영향: IbatisFormatter.java, IbatisTest(+회귀). **기존 iBatis 정렬 결과가 바뀜** → 확인 ② 필수
- [C13] 긴 OVER 절 줄바꿈 때 PARTITION BY·ORDER BY 목록이 섞임 — 요구사항 2-2·2-6 위반 · 현업(중간) · 중간 · 후보
  - 재현: `sum(nvl(o.emp_cnt,0)) over (partition by o.upper_org_cd, o.org_type_cd, o.region_cd order by o.sort_seq, o.org_cd rows between …) acc_cnt` → `, O.REGION_CD ORDER BY O.SORT_SEQ` ↵ `, O.ORG_CD ROWS …`
  - 영향: SqlFormatter.java(OVER 안 PARTITION BY / ORDER BY / 윈도 절 단위 끊기), FormatterTest. 120자 넘는 OVER 절 결과가 바뀜 → 확인 ②
- [C14] WHERE 에서 조건 사이 AND 누락을 감지 못 함 — 요구사항 4 위반 · 현업(중간) · 중간~큼 · 후보
  - 재현: `where a.k = b.k(+) and a.use_yn = 'Y' a.del_yn = 'N'` → "오류 없음"
  - 영향: SqlParser.java, ParserTest(감지·오탐 방지). 정렬 결과는 그대로. C6 처럼 오탐 위험(`IS NULL`, `BETWEEN … AND`, `LIKE … ESCAPE`, `(+)` 등) 관리 필요. H9 와는 별개
- [C15] 명세를 창 닫을 때만 저장하고 실패해도 알리지 않음 — 요구사항 3 범위 안(GUI) · UX(높음) · 작음 · 후보
  - 근거: SqlFormatterGui.java 104~113·320~326행 `catch (Exception ignore)` (코드 확인, 실화면 미확인)
  - 제안: 명세 편집 창 닫기·[적용] 때 바로 저장, 실패 시 상태 줄 `명세 저장 실패: (경로) (원인)`
  - 영향: SqlFormatterGui.java(필요하면 SpecEditor.java). 정렬 결과 변화 없음

- [C7] `||` 로 이은 식이 120자를 넘어도 줄바꿈 안 함 — 요구사항 2-6 위반 · 현업(중간) · 중간~큼 · 후보
  - 재현: `select nvl(a.memo_txt_long_column_name_one, a.memo_txt_long_column_name_two) || a.another_quite_long_column_name || a.yet_another_long_column_name_here mm from tb_acct a` → 한 줄 그대로 (재현 확인). WHERE 의 `||` 비교식도 같음
  - 영향: SqlFormatter.java. **기존 정렬 결과가 바뀜**(120자 넘는 `||` 식이 있는 sample·기대값) → 확인 ② 필수
- [C8] UNION 블록 1 에 `T.*` 가 있으면 블록 2 위치 매칭을 짐작함 → 확인 불가로 — 요구사항 6 위반 · 현업(중간) · 중간 · 후보
  - 재현: `-trace nm` 으로 아래 쿼리 → 블록 2 를 `A.CUST_NM` 으로 단정 (재현 확인)
    `select t.*, x.nm from (select * from tb_cust) t, tb_x x where t.k = x.k union all select a.cust_no, a.cust_nm, a.k, 'Z' from tb_cust_old a`
  - 영향: SqlLineage.java, LineageTest. 정렬 결과는 그대로, 추적 결과만 바뀜
- [C9] 블록별 발췌로 대신했을 때 "발췌" 표시 — 요구사항 6·출력 형식 위반 · 현업(낮음) · 작음 · 후보
  - 재현: 위 쿼리에 `-trace cust_nm` → 실행 불가한 `FROM (...) T` 가 "축약" 제목 아래 그대로
  - 영향: SqlLineage.java. C8 과 같은 파일이라 묶을 수도 있음
- [C10] 입력 칸 Ctrl+Z 가 색칠만 되돌림(되돌리기 기록에서 속성 변경 제외) — 범위 안(GUI) · UX(높음) · 작음 · 후보
  - 근거: SqlFormatterGui.java 173행 `addUndoableEditListener(undo)` 가 거르지 않음, 199행 이후 매 입력마다 재색칠 (코드 확인, 실화면 미확인)
  - 영향: SqlFormatterGui.java 만. 정렬 결과 변화 없음

## 완료
- [C4] build.sh 실행 권한(+x) — 관찰자 지시로 사이클 밖에서 처리 (2026-12-16)

## 보류
- [C1] 추적 컬럼 칸에서 Ctrl+Enter·Enter 로 변환 — 요구사항 6 범위 안 · UX(높음) · 작음 · 위반 수정 이후
  - 근거: SqlFormatterGui.java 165행 Ctrl+Enter 가 `input` 에만 WHEN_FOCUSED, `traceField`(73행)엔 리스너 없음
- [C2] 오류 문구의 따옴표 중복(`''NOT USE''`) 제거 — 요구사항 4 범위 안 · UX(중간) · 작음
  - SqlParser 1288·1331행. ParserTest(3)·IbatisTest(1) 기대 문구 확인 필요. C6 과 같은 곳이라 함께 할 수도 있음
- [C3] 오류 시 결과 칸 제목·[결과 복사] 안내 — 처리 순서 2 범위 안 · UX(중간) · 중간
- [C4] build.sh 실행 권한(+x) — 요구사항 밖 · 현업(제안) · 작음 · **완료**(관찰자 직접 처리, 커밋 `800efdf`)
- [C5] GUI_GUIDE 2장 표·3-1 문구 현행화 — 문서 · UX(중간) · 작음 (캡처 재촬영은 도구 준비 후)
- [H1] 옵션 체크박스 변경 시 자동 재변환 또는 안내 — 범위 안 · UX(낮음) · 중간
- [H3] 축약 쿼리 복사 버튼 — 요구사항 6 범위 안 · UX(중간) · 작음
- [H4] 컬럼 추적 탭 머리 주석에 "설명은 로그 탭" 한 줄 — 요구사항 6 범위 안 · UX(중간) · 작음
- [H5] 로그의 `Line n, Column m` 더블클릭 → 입력 칸 위치로 이동 — 요구사항 4 범위 안 · UX(중간) · 중간
- [H6] 상태줄 문구·'입력 칸/결과 칸' 용어 통일 — 범위 안(문구) · UX(낮음) · 작음
- [H7] `<isEqual>` 안 비교식의 `=` 열 맞춤 — 정렬 기준 불명확(위반 아님) · 현업(제안) · 미정
- [H9] 함수 인자 안 컬럼↔컬럼(`NVL(A.SAL A.COMM)`)·리터럴→컬럼(`'1' A.Y`) 쉼표 누락 — 요구사항 4 · C6 후속 · 큼(함수별 문법 필요, 오탐 위험)
- [H8] 파일 입력 시 `-encoding` 확인 — 현업 미확인 항목, `/tmp` 쓰기 권한 필요
- [H11] 오류 시 아래 탭을 로그로 전환 + 추적 탭 문구 `-- 입력에 오류가 있어 추적하지 않았습니다. 로그 탭을 보세요.` — 요구사항 4·처리 순서 2 범위 안 · UX(중간) · 작음 (SqlFormatterGui 933~937행)
- [H12] [지우기] 후 Ctrl+Z 로 되살리기(`discardAllEdits` 제거) — 범위 안(GUI) · UX(중간) · 작음 · C10 과 함께 (260행)
- [H13] 정렬 옵션 체크박스 4개를 셋째 줄로 (좁은 창에서 잘림) — 범위 안(GUI) · UX(중간) · 작음 · 실화면 미확인 (270~295행)
- [H14] 오류·예외 시 '구조·조인 분석'·'쿼리 트리' 탭 안내 문구, 예외 시 탭 비우기(`오류: null` 방지) — 처리 순서 2 범위 안 · UX(낮음) · 작음 (934~935·966~969행)
- [H15] 오류를 종류별로 나눠 보이지 않고 한 번에 모두 보고 — 요구사항 4 범위 안(개선) · 현업(제안) · 큼
- [H16] ROWNUM 상위 N건 인라인 뷰의 ORDER BY·`RN = 1` 의 ROW_NUMBER 정렬 기준을 영향 조건에 표시 — 요구사항 6 범위 안(개선) · 현업(제안) · 중간
