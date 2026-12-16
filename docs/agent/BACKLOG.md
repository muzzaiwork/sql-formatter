# 백로그

> 🧑‍💻 개발 담당이 갱신. 우선순위: 요구사항 위반 수정 > 요구사항 범위 안의 개선 > 새 기능.
> 형식: `[ID] 제목 — 관련 요구사항 · 보고자 · 난이도 · 상태`

## 진행 중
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
> 사이클 1 재점검 (2026-12-16). `bash build.sh` 테스트 10종 전부 통과(기준선). 현업 위반 4건은 개발 담당이 CLI 로 C6·C7·C8 재현함.
> 이전 후보 C1~C5 는 위반 수정이 우선이라 '보류'로 옮김.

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
