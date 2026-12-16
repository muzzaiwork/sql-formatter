# 백로그

> 🧑‍💻 개발 담당이 갱신. 우선순위: 요구사항 위반 수정 > 요구사항 범위 안의 개선 > 새 기능.
> 형식: `[ID] 제목 — 관련 요구사항 · 보고자 · 난이도 · 상태`

## 진행 중
- [C57] 서브쿼리 안 동적 태그 + `isEqual`/`isNotEqual` 양자택일 ORDER BY 면 정렬하지 않고 경고도 0건 — 요구사항 1-3·설계 방침(경고) 위반 · 현업(높음) · 중간~큼 · **4단계 구현·검증 완료, 5단계 결과 검토 대기** (확인 ①: C57 선택, 확인 ②: 승인 — 추천안 1, ⓐ+ⓑ)
  - 구현: IbatisFormatter.java — ⓑ `renderWhole`·`renderRootWhole` 이 실패하면 양자택일 모드로 한 번 더(Emitter `twins`·`deferTwin`: `hasPositiveTwin` 에 걸리는 뒤 갈래는 내용 없이 자리만, 태그 줄은 표시 글 `<~TWn~>`). `placeTwins` 가 표시 글을 태그로 되돌리고 뒤 갈래를 조각 단위로 그려 앞 갈래(`twinPartner`)와 같은 태그 열·내용 열로 끼움. 기존 다시 읽기 검증 그대로. ⓐ `formatSql` 이 코드 있는 조각을 원문으로 둘 때 `warn(RAW_KEPT)`(조각 시작 위치당 한 번, `rawWarned`), `rawKeptCount`. SqlFormatterGui.java — `doneStatus`: 경고가 있으면 주황 `변환 완료 — 해석하지 못해 원문 그대로 둔 구간 n곳 (로그 경고 참고).`
  - 테스트: IbatisTest +5 (35→40), EngineTest +1 (47→48)
  - 검증: `bash build.sh` 10종 통과 (다른 테스트 기대값 변경 없음, Fuzz·Stress 실패 0). CLI `/tmp/c57/a.xml` 설계 예상과 같음, `c.xml` 태그 줄 4→6·5칸, `e.xml`(짝 아닌 두 ORDER BY) 원문 + 경고 2건, `f.xml`(값 자리 짝) 정렬, `sample/ibatis_sample.xml` 그대로·경고 없음. GUI 도구 `.qa/20261217-070755/01_alt_orderby.png`(정렬·초록), `02_raw_warning.png`(주황 상태 줄·로그 경고·입력 칸 주황 칠)
  - 바뀐 기존 결과: 정렬 기대값 없음. 경고가 새로 붙는 샘플: stress_cases `ib_count_paging_include`·trace_cases `c02_paging_include`(페이징 `<sql>` 머리·꼬리 조각은 괄호가 반쪽이라 원래 원문 그대로 → 경고 2건, 검증은 통과)
  - 한계: 뒤 갈래 안은 조각 단위 정렬(여러 줄 조건이면 `=` 열이 문장과 어긋날 수 있음). 짝이 아닌 태그의 같은 절은 여전히 원문(경고로 알림). 페이징 include 매퍼도 주황 상태 줄이 됨
  - 커밋: 아직 안 함
- [C46] 왼쪽 [여러 줄 붙여넣기…]에 컬럼 명세(1줄·테이블마다 1줄·`TB_ACCT.ACCT_NO 설명`)를 넣으면 테이블 설명·잘못된 스키마로 등록 — 요구사항 3 위반 · 현업(높음) · 작음~중간 · **4단계 구현·검증 완료, 5단계 결과 검토 대기** (확인 ①: C46 선택, 확인 ②: 승인 — 추천안 1)
  - 구현: SpecEditor.java 만 — `TYPE_WORDS`, static `nameNameDesc`(모든 줄 '이름·이름·설명', 둘째 칸 빈 줄 허용, 타입 낱말·이름 열 셋 제외), `dotColumns`(점 앞이 등록된 테이블), `columnPaste`(openPaste 전환 판정), `pasteGuess`(왼쪽에서 넘어왔거나 첫 칸이 모두 등록된 테이블이면 테이블명 열=1열), static `pasteDoneText`. `apply` 결과에 [3]=테이블 설명 갱신 수 추가(앞 3칸 그대로). 미리보기: 테이블명 열 없이 `TABLE.COLUMN` 만이면 '컬럼 n개'·[적용] 켬
  - 테스트: SpecEditorTest +7 (32→39)
  - 검증: `bash build.sh` 10종 통과 (다른 테스트 기대값 변경 없음, Fuzz·Stress 실패 0). GUI 도구 `.qa/20261216-230923/`(1줄 → 창 제목 '컬럼 명세 여러 줄 붙여넣기', 결과 `SELECT A.ACCT_NO  -- 계좌번호`, 문구 `설명 갱신 1개(테이블 0 · 컬럼 1)`), `.qa/20261216-230937/`(점 형식 → 테이블 1 · 컬럼 1, 결과 같음, 경고 없음)
  - 한계(덧붙임): 점 형식 미리보기의 테이블명 열 콤보가 `(없음: 선택한 테이블 TB_ACCT 에 넣기)` 로 보임(실제로는 점 앞 이름에 넣음)
  - 커밋: 아직 안 함
  - 재현(바뀌기 전, GUI 도구): `.qa/20261216-230108/b02_after_run.png` — `FROM   TB_ACCT A  -- 계좌번호`, 완료 문구 `테이블 0개 추가, 컬럼 0개 추가, 1개 설명 갱신.` / `.qa/20261216-230125/b03_dot_editor-dlg1.png` — 테이블 `ACCT_NO`(스키마 TB_ACCT) 생김, 버튼 `테이블 2 · 컬럼 1`. CLI 실행은 권한 거부
  - 설계: SpecEditor.java 만. 판정 함수 하나 추가(`columnSpecGuess`, 등록된 테이블 이름을 받음): ① 왼쪽 — 3칸 이상이고 이름 열이 정확히 2개(앞 두 칸)·그다음이 설명이면 컬럼 명세(줄 수 무관). 둘째 칸이 데이터 타입 낱말(NUMBER·DATE·VARCHAR2 등)이면 제외 ② 왼쪽 — `이름.이름 설명` 에서 앞 이름이 이미 등록된 테이블이면 컬럼 명세(아니면 지금처럼 스키마.테이블) ③ 오른쪽 — guess 가 테이블 열을 못 찾았어도 첫 칸 값이 모두 등록된 테이블이면 테이블명 열로. `openPaste` 1808행·`reparse` 1900행이 이 함수를 씀 ④ 완료 문구 `설명 갱신 n개(테이블 x · 컬럼 y)`
  - 테스트(예정): SpecEditorTest +7 (바뀜 4: 왼쪽 1줄·테이블마다 1줄·점 형식(등록됨)·오른쪽 1줄 / 그대로 3: 점 형식(미등록)=스키마.테이블, `TB_ACCT⇥계좌` 테이블 목록, `ACCT_NO⇥NUMBER⇥계좌번호`)
  - 바뀌는 기존 결과: 정렬 결과·sample·기존 테스트 기대값 없음(guess 기존 11곳 확인). GUI 붙여넣기 판정·완료 문구만
  - 한계: 창을 연 뒤 붙여넣는 경우는 판정 안 바뀜(C47). 등록 안 된 테이블의 점 형식은 스키마.테이블로 남음. 제목 없는 `OWNER⇥TABLE_NAME⇥COMMENTS` 3칸은 컬럼 명세로 오판(지금도 오판). 설명 빈 항목 경고는 C48
- [C41] 조건 때문에 이너 조인이 된 `(+)`·LEFT JOIN 을 "기준 행 유지·'미등록'" 으로 설명 — 요구사항 6 위반 · 현업(높음) · 중간 · **4단계 구현·검증 완료, 5단계 결과 검토 대기** (확인 ①: C41 선택, 확인 ②: 승인 — 추천안 1)
  - 재현(CLI 실행 확인): `/tmp/c41/a.sql`(`(+)` + `c.use_yn = 'Y'`)·`b.sql`(LEFT JOIN + WHERE) → "기준 행은 유지 … '미등록'으로 처리". `c.sql`(`c.use_yn(+) = 'Y'`)·`d.sql`(`OR … IS NULL`)은 아우터 조인 유지가 맞음
  - 설계: SqlLineage.java `collectConditions` 에서 WHERE 최상위 AND 조건을 먼저 훑어, `(+)` 가 하나도 없고 NULL 안전(NVL·CASE·IS NULL·OR 등, SqlAnalyzer `nullSafe` 와 같은 기준)이 아닌 조건이 아우터 쪽 별칭을 쓰면 그 별칭을 '이너 조인이 됨'으로 표시. `whereNote` 의 `(+)` 문구·LEFT JOIN 문구와 해당 WHERE 조건 문구를 바꿈. `SqlAnalyzer.nullSafe` 는 private → 패키지 범위로(같은 기준을 한 곳에서)
  - 테스트(예정): LineageTest +5 (바뀜 2: `(+)`·LEFT JOIN / 그대로 3: `(+)` 붙은 조건·`OR … IS NULL`·NVL 감싼 조건)
  - 바뀌는 기존 결과: 정렬 결과 없음. 테스트 기대값 없음(LineageTest 53행 케이스는 다른 E 조건 없음, AnalyzerTest 는 그대로)
  - **상태 갱신: 4단계 구현·검증 완료, 5단계 결과 검토 대기** (확인 ②: 승인 — 추천안 1)
  - 구현: SqlLineage.java — `innerizedOuter`(WHERE 최상위 AND 에서 `(+)` 별칭·LEFT JOIN 별칭을 모으고, `(+)`·서브쿼리·상수 조건·`SqlAnalyzer.nullSafe` 가 아닌 조건이 그 별칭을 쓰면 이너 조인으로 표시), `isAnsiLeft`, `innerNvlNote`, `nvlCall`(기존 nvlNote 를 함수 이름·기본값 반환으로 나눔, 문구 동일). `collectConditions` LEFT JOIN 문구·WHERE 조건 덧붙임, `whereNote` `(+)` 문구. SqlAnalyzer.java `nullSafe` private → 패키지 범위(동작 같음)
  - 설계와 달라진 점: 문구에서 '아래' 를 뺌(조건이 위에 올 수도 있어서). FULL JOIN 은 WHERE 조건이 있어도 이너가 아닌 한쪽 아우터가 되므로 판정 안 함
  - 테스트: LineageTest +5 (41→46)
  - 검증: `./build.sh` 10종 통과 (다른 테스트 기대값 변경 없음, Fuzz·Stress 실패 0). CLI `/tmp/c41/a~d.sql` 설계 예시와 같음(a·b 바뀜, c·d 그대로). GUI 도구 `.qa/20261216-223929/01_plus_log.png` — 로그 탭 영향 조건 문구 바뀜, '구조·조인 분석' ▲ 경고와 결론 일치
  - 한계: 로그 탭이 줄을 접지 않아(C36) 긴 설명 뒷부분이 화면 오른쪽에서 잘림. OR 갈래·서브쿼리·다른 블록의 조건은 판정 안 함. 거꾸로 단 `(+)`(`a.st_cd(+) = '1'`)는 범위 밖
  - 커밋: 아직 안 함
- [C42] iBatis 2 에서 `property` 없는 조건 태그를 '속성 누락' 오류로 보고 포매팅을 막음 — 요구사항 4 위반 · 현업(높음) · 작음 · **4단계 구현·검증 완료, 5단계 결과 검토 대기** (확인 ①: C42 선택, 확인 ②: 승인 — 추천안 1, removeFirstPrepend="iterate" 는 모든 동적 태그에서 허용)
  - 구현: IbatisFormatter.java 523행 property 필수를 isPropertyAvailable·isNotPropertyAvailable 만으로, 534행 removeFirstPrepend 에 `iterate` 허용(오류 문구 `true/false/iterate 만`)
  - 설계와 달라진 점: `sample/stress_cases.txt` 의 `ib_err_missing_property`(property 없는 isNotEmpty 를 err 로 기대)가 옛 동작을 고정하고 있었음 — 설계 때 *Test.java 만 검색해 놓침. 이 케이스의 태그를 isPropertyAvailable 로 바꿔 '속성 누락' 검사 의도는 유지하고, 원래 입력은 `ib_ok_optional_property ok` 로 추가
  - 테스트: IbatisTest +5 (30→35), StressTest 케이스 +1 (235→236)
  - 검증: `bash build.sh` 10종 통과 (Fuzz·Stress 실패 0). CLI `/tmp/c42/b.xml`·`d.xml` 오류 없음·설계 예상과 같은 출력. GUI 도구 `.qa/20261216-222524/01_isnotempty_no_property.png` 초록 '변환 완료'
  - 바뀐 기존 결과: 정렬 결과 없음. 기대값 1건(stress_cases `ib_err_missing_property` 입력 태그)
  - 커밋: 아직 안 함
  - 재현(CLI 실행 확인): `/tmp/c42/b.xml` → `Line 3, Column 1: 속성 누락: <isNotEmpty> 에 property 속성이 필요합니다.`, 종료 코드 2. `/tmp/c42/d.xml` `<iterate … removeFirstPrepend="iterate">` → `Line 4, Column 74: 잘못된 속성: removeFirstPrepend 는 true/false 만 가능합니다.`
  - 설계: IbatisFormatter.java 523행 property 필수를 `isPropertyAvailable`·`isNotPropertyAvailable` 만으로 좁힘. 526행 isEqual 계열 compareValue/compareProperty 필수는 유지(없으면 iBatis 실행 시 오류). 534행 removeFirstPrepend 에 `iterate` 허용(범위는 확인 ②에서 선택). 1607·1620행 짝 판정은 `same()` 이 null 끼리 같다고 보므로 그대로
  - 테스트 내용: property 없는 isNotEmpty 정렬 / isNull·isEqual(compareValue 有) 정렬 / isPropertyAvailable 은 여전히 오류 / isEqual 비교값 없으면 여전히 오류 / removeFirstPrepend="iterate" 통과
- [C10] 입력 칸 Ctrl+Z/Y 가 색칠만 되돌림(붙여넣기 묶음·예시 기록 비우기 포함) — 요구사항 3 범위 안(문서 기능 불량) · 현업(높음)+UX(높음) · 작음 · **4단계 구현·검증 완료, 5단계 결과 검토 대기** (확인 ①: C10 선택, 확인 ②: 승인 — 추천안 1, GUI_GUIDE 한 줄 포함)
  - 재현(바뀌기 전): `bash build.sh` 10종 통과 뒤 GUI 점검 도구 `.qa/20261216-220650/b02_pastebtn_z1.png` — [붙여넣기]로 바꾼 뒤 Ctrl+Z 해도 바꾼 쿼리 그대로
  - 구현: SqlFormatterGui.java — 중첩 클래스 `InputUndo extends UndoManager`(패키지 범위): 색칠(CHANGE) 버림, 글자 넣기·지우기는 '위치·뺀 글·넣은 글'(`TextEdit`)로 기억해 되돌릴 때 새로 지우고 넣음(앞 내용 `shadow` 로 지운 글 확보, 되풀이 중엔 기록 안 함), `group(Runnable)` 은 `CompoundEdit` 한 묶음. `undo.attach(input.getDocument())`, paste() 를 `undo.group` 으로, 예시 색칠 뒤 `discardAllEdits()`. [지우기]는 그대로. docs/GUI_GUIDE.md 425행 한 줄
  - 설계와 달라진 점: 처음엔 문서 기록(DefaultDocumentEvent)에서 색칠만 거르려 했으나, GUI 도구에서 Ctrl+Y 때 `StateInvariantError: GlyphView: Stale view` 예외(`.qa/20261216-220843`) — 그사이 색칠로 나뉜 글자 구조와 옛 기록이 어긋남. 글 기준 기록으로 바꿔 해결
  - 테스트: EngineTest +5 (색칠만 하면 기록 없음 / 색칠 뒤 한 번에 넣은 글 빠짐 / 재색칠해도 다시 하기 / 통째 교체 한 번에 이전 쿼리 / 오가도 글자 구조 온전)
  - 검증: `bash build.sh` 10종 통과 (EngineTest 28/0 ← +5, 나머지 기대값 변경 없음, Fuzz·Stress 실패 0). GUI 도구 `.qa/20261216-220949/`(붙여넣기→Ctrl+Z 이전 쿼리·색 유지→Ctrl+Y, 예외 없음), `.qa/20261216-221002/`(처음 창 Ctrl+Z 2번 → 예시 쿼리 그대로)
  - 바뀐 기존 결과: 정렬·CLI·테스트 기대값 없음
  - 한계: 타이핑은 한 글자씩 되돌림, 기록 한도 100건, 매 입력마다 전체 글을 한 번 복사(큰 파일에서 체감은 미측정), 한글 IME 조합 중·실 Windows·키보드 Ctrl+V 경로(도구에서 입력 안 됨, 같은 기록 경로) 화면 미확인
  - 커밋: 아직 안 함
- [C23] (사이클 3 후보, 사이클 7 확대·심각도 높음) 주석 처리한 줄 다음 절 키워드 위치가 무너짐 — 요구사항 2-1 위반 · 현업(높음)+개발 · 중간 · **4단계 구현·검증 완료, 5단계 결과 검토 대기** (확인 ①: C23 선택, 확인 ②: 승인 — 추천안 ① 주석은 그 절 키워드 열)
  - 원인: SqlFormatter.java `renderClauses0` 가 `o.nl(kc)` 뒤 `writeTokens(c.keywords)` → `writeToken` 이 키워드 앞 주석을 kc 에 쓰고 `--` 면 `needNl` → 키워드가 `o.cont`(b+7)로, `/* */` 면 같은 줄
  - 구현: SqlFormatter.java 만 — `writeClauseComments(o, c, kc)` 추가: 절 첫 키워드 앞 주석을 kc 열에 한 줄씩 쓰고 떼어 냄(`hoistUndo`), iBatis 표식은 `o.mark` 로 제자리, 힌트가 섞이면 기존 경로. `renderClauses0` 에서 절 줄바꿈 직후 호출, `renderClauses` finally 에서 `restoreHoisted`
  - 테스트: FormatterTest +8 (WHERE `--`·ORDER BY `/* */`, 다시 정렬해도 같은 모양, GROUP BY·HAVING·ORDER BY, FROM 앞 `--`·`/* */`, 서브쿼리 안, `-left` / 그대로 1: 같은 줄 뒤 주석), IbatisTest +1 (태그 뒤 ORDER BY 앞 주석 + 다시 정렬해도 같은 모양)
  - 검증: `bash build.sh` 10종 통과 (FormatterTest 61/0 ← +8, IbatisTest 30/0 ← +1, Fuzz·Stress 실패 0). 기존 테스트 기대값 변경 없음. CLI(`/tmp/c23/` 기본·`-left`·`-hoist`·iBatis) 설계 예시와 같음. GUI 점검 도구 `.qa/20261216-215818/01_where_orderby.png`
  - 바뀐 결과: 절 키워드 앞에 주석 줄이 있는 쿼리만. sample·기대값 변경 없음. `=` 열도 함께 맞음(WHERE 가 7열로 밀려 어긋나던 것)
  - 범위 밖(남음): 문장 끝 주석(마지막 조건 뒤 `-- and …`)은 0열 그대로
  - 커밋: 아직 안 함
- [C22] 입력 변경 뒤 지난 결과·초록 상태 줄 남음 — 요구사항 3 범위 안 · UX(높음)+현업 · 작음 · **4단계 구현·검증 완료, 5단계 결과 검토 대기** (확인 ①: C22 선택, 확인 ②: 승인 — 추천안 ① 입력이 바뀌면 복사하지 않고 주황 안내)
  - 구현: SqlFormatterGui.java — 필드 `lastRunInput`·`runStatusText/Color`·`staleShown`, `checkStale()`(입력 insert/remove 때), static `copyState`·`COPY_OK/EMPTY/STALE`·`STALE_MSG`, [결과 복사] 판정, run()·[지우기]에서 기억 갱신, paste() 는 '입력이 바뀌었습니다' 안내를 덮지 않음. docs/GUI_GUIDE.md 2장 표 2곳
  - 검증: `bash build.sh` 10종 통과 (EngineTest 23/0 ← +5, 나머지 기대값 변경 없음, Fuzz·Stress 실패 0). GUI 점검 도구 `.qa/20261216-214800/`(바뀜 안내·복사 거부 주황·빈 결과), `.qa/20261216-214808/`(다시 변환 뒤 복사 정상)
  - 커밋: 아직 안 함
  - 재현(바뀌기 전): GUI 점검 도구 `.qa/20261216-214533/c22_before_stale.png` — 입력 `'N'`, 결과 `'Y'`, 상태 줄 초록 '검증 통과', [결과 복사] 시 지난 결과 복사
  - 설계: SqlFormatterGui.java 만. 필드 `lastRunInput`(run() 끝에 기록, [지우기] 때 null), 입력 리스너 insert/remove 에서 다르면 상태 줄 기본색 `입력이 바뀌었습니다 — Ctrl+Enter 로 다시 변환하세요. (오른쪽은 지난 입력의 결과)`, 되돌려 같아지면 직전 상태 문구·색 복원. 복사 전 판정: 결과 비면 `복사할 결과가 없습니다.`, 입력이 바뀌었으면 복사 안 하고 주황 안내(관찰자 선택). 판정은 static `copyState(output, lastRun, now)` 로 분리
  - 테스트(예정): EngineTest +5 (빈 결과·입력 바뀜·같음·되돌려 같아짐·변환 전)
  - 바뀌는 기존 결과: 정렬·CLI·테스트 기대값 없음. GUI_GUIDE 상태 줄·[결과 복사] 설명 문구
  - 한계: 공백만 바꿔도 '바뀜'. 옵션 체크박스·추적 컬럼·명세 변경은 감지 안 함(H1). 입력 칸 빨간 칠은 그대로 남음

## 완료 (사이클 5)
- [C31] 오류가 났을 때 GUI 신호가 약함(묶음) — 요구사항 4 범위 안 · UX(중간) · 작음~중간 · **커밋 `a42c3ee`** (확인 ①: C31 선택, 확인 ②: 추천안 1(①②③ 모두) 승인)
  - 후속(사이클 6 현업 검토): iBatis 태그 오류는 `<` 한 칸만 칠해짐 → C35
  - 구현: SqlFormatterGui.java — `highlightEnd`(패키지 범위, 줄 나머지 토큰화), RULES 빨강 규칙 추가, `setStatus(문구[, 색])`·`STATUS_ERROR/WARN/OK` 추가, `status.setText` 14곳을 `setStatus` 로(run() 의 5곳만 색 지정, 나머지 기본색). docs/GUI_GUIDE.md 2장 표·오류 절 문구
  - 검증: `./build.sh` 10종 통과 (EngineTest 18/0 ← +7, 나머지 기대값 변경 없음, Fuzz·Stress 실패 0). SqlFormatterMain 미변경 → CLI 출력 그대로. 구현 뒤 CLI 직접 실행은 권한 거부, 화면 미확인
  - 커밋: 아직 안 함
  - 설계: SqlFormatterGui.java 만. ① `highlightEnd` — 글자·숫자가 아니면 그 줄 나머지를 `SqlTokenizer.tokenize` 해서 첫 토큰 길이만큼 칠함(줄 끝에서 자름) ② `InfoText.RULES` 빨강 규칙에 `^- Line \d+, Column \d+:.*$` 추가 ③ `setStatus(문구, 색)` 추가 — 오류·예외 빨강(COLORS[5]), 검증 실패 주황([4]), 성공 초록([6]), 나머지 상태 문구는 기본색으로 되돌림. 오류 문구 `오류 n건 — 입력 칸의 빨간 부분을 고친 뒤 Ctrl+Enter. 원인은 로그 탭에 있습니다.`
  - 테스트(예정): EngineTest +7 (highlightEnd 5: 닫힌 문자열·닫히지 않은 문자열·`>=`·`(`·식별자 그대로 / 로그 색 2: `- Line` 줄 빨강·`- [경고] Line` 주황 그대로). `highlightEnd`·`InfoText.colors` 를 패키지 범위로
  - 바뀌는 기존 결과: 정렬·CLI 출력·테스트 기대값 없음. GUI_GUIDE 41·183행에 상태 줄 색 설명 추가
  - 한계: 여러 줄 문자열은 첫 줄 끝까지만 칠함, 실화면 미확인, 설계 단계 CLI 실행 권한 거부

## 완료 (사이클 4)
- [C24] 한글(전각) 글자가 든 항목이 있으면 별칭·`=` 열이 고정폭 화면에서 어긋남 — 요구사항 2-8 위반 · 현업(높음) · 중간 · **커밋 `c8935dc`** (확인 ①: C24 선택, 확인 ②: 승인 — 추천안 1(열 맞춤·120자 판정 모두 화면 폭)으로 구현)
  - 원인: SqlFormatter.java `Out.raw` 가 글자마다 `col++`, 명세 주석 열 `visualLen` 도 글자 수 → 한글도 1칸으로 셈
  - 변경: SqlFormatter.java 만 — `Out.charWidth`(한글 음절·자모, 한자, 전각·CJK 기호 2칸 / 서로게이트 앞 2·뒤 0 / 나머지 1)·`Out.width` 추가. `raw`·`visualLen`, VALUES 줄바꿈 판정, 짧은 서브쿼리 한 줄 판정(`inlineSubqueryMax`·`exprWidth`) 2곳을 칸 수로. 공백 수만 바뀌어 토큰 동일성 영향 없음. IbatisFormatter 는 열을 따로 세지 않아 변경 없음
  - 테스트: FormatterTest +5 (한글 리터럴 별칭 열, 다시 정렬해도 같은 모양, `=` 왼쪽 한글, 한글 별칭 줄 명세 주석 열 / 그대로 1: 한글 없는 쿼리)
  - 검증: `./build.sh` 10종 통과 (FormatterTest 53/0, Fuzz·Stress 실패 0). 기존 테스트 기대값 변경 없음. 현업 재현 쿼리 CLI 출력에서 별칭 열이 맞음
  - 바뀐 샘플 결과: `sample/style_demo.sql`(+`-spec style_spec.csv`) — 앞 주석에 한글이 있는 줄 때문에 SELECT 별칭 열 4칸·CASE WHEN 열 이동, 명세 주석 열이 화면 기준으로 맞음. `sample/complex.sql` 은 그대로
  - 한계: GUI Monospaced 글꼴은 한글 폭이 정확히 2칸이 아닐 수 있음(후속 후보). 폭이 환경마다 다른 기호(①·※·○·`·`)는 1칸
  - 후속: REFERENCE.md 73행 "한글은 2칸이라 어긋날 수 있음" 문구가 남음 → C34

## 완료 (사이클 3)
- [C16] 주석 처리한 조건 줄(`-- and …`) 다음 AND 가 4칸 더 들어가고 `=` 열이 어긋남 — 요구사항 2-1·2-8 위반 · 현업(높음) · 작음~중간 · **커밋 `a9d5705`**
  - 원인: SqlFormatter.java `renderCondition` — AND/OR 앞 줄 주석 뒤의 강제 줄바꿈이 `o.cont`(앞 조건 본문 열 7)로 들여 씀. 정렬 위치는 AND 를 3열로 보고 계산해서 그 줄만 `=` 열이 밀림
  - 변경: SqlFormatter.java — AND/OR 쓰기 전 `o.cont = cc`(AND 열). `writeConnComments` 추가: AND/OR 앞 일반 주석(`--`·`/* */`)을 AND 열에 한 줄씩 쓰고 토큰에서 뗌(`hoistUndo` 로 되돌림). iBatis 표식·힌트가 섞이면 기존 `writeToken` 그대로. ON 절도 같은 함수라 함께 고쳐짐. `-hoist` 는 영향 없음
  - 테스트: FormatterTest +6 (WHERE `--` 1줄, 다시 정렬해도 같은 모양, `--` 2줄 연속, ON 절, `/* */` 제 줄로 / 그대로 1: 조건 뒤 주석)
  - 검증: `./build.sh` 10종 통과 (FormatterTest 48/0, IbatisTest 29/0, Fuzz·Stress 실패 0). 기존 테스트 기대값 변경 없음. 현업 재현 쿼리 CLI 출력이 기대대로
  - 남는 것(후속 후보 C23): WHERE 마지막 줄 `-- and …` 가 1열에 나옴

## 완료 (사이클 2)
- [C11] 함수 `)` 바로 뒤에 주석이 오면 짧은 함수도 인자마다 줄바꿈 — 요구사항 2-6 위반 · 현업(높음) · 작음~중간 · **커밋 `0bdc01a`**
  - 원인: SqlFormatter.java `renderGroup` 의 `fits = !inline.multi() && …` — 닫는 `)` 의 줄 주석이 `needNl` 을, 여러 줄 주석이 `\n` 을 만들어 '여러 줄'로 판정
  - 변경: SqlFormatter.java — 한 줄 판정 때 `g.close.trailingComments` 를 잠시 떼고 그린 뒤 되돌리고, 판정 뒤 `writeTrailing` 으로 붙임(폭·3단계 중첩 판정에서도 주석 길이 제외). `writeToken` 의 뒤 주석 출력 부분을 `writeTrailing` 으로 분리(동작 같음). 다시 그리지 않아 중첩 시 비용 증가 없음
  - 테스트: FormatterTest +7 (바뀜 4: SELECT·WHERE `--`, GROUP BY·ORDER BY, 여러 줄 `/* */`, IN 목록 / 그대로 3: 인자 안 주석, 안쪽 함수 `)` 뒤 주석, 3단계 중첩)
  - 검증: `bash build.sh` 10종 통과 (FormatterTest 42/0, Fuzz·Stress 실패 0). 기존 테스트 기대값 변경 없음. 현업 재현 쿼리가 `NVL(A.BAL_AMT, 0) -- 잔액` 한 줄로 나옴
- [C6] 함수 인자 안 쉼표 누락 감지 — 요구사항 4 위반 · 현업(높음) · 중간 · **커밋 `f00add1`**
  - 변경: SqlParser.java(`checkAdjacentLiterals` 확장 + `isValueBeforeLiteral`·`LITERAL_LEAD_WORDS`), ParserTest.java(+11건: 감지 5·오탐 방지 6)
  - 검증: `./build.sh` 10종 통과(ParserTest 45/0, Fuzz·Stress 실패 0, +x 부여 후 재확인). sample/*.sql 4개 모두 "오류 없음" 유지, 기존 테스트 기대값 변경 없음
  - 범위: 괄호 인자 안 '컬럼·바인드·`)` 바로 뒤 문자열/숫자' 만. 예외 단어 LEADING·TRAILING·BOTH·PATH·TRUNCATE·DEFAULT
  - 남는 한계(후속 후보 H9): 컬럼↔컬럼(`NVL(A.SAL A.COMM)`), 리터럴→컬럼(`'1' A.Y`)
- [H10] 빌드 시 javac `Note: ... deprecated API` 2줄 제거 — 요구사항 밖(빌드) · 진행기 '실패' 판정 대응 · 작음 · **커밋 `f00add1` 에 함께 들어감** (관찰자 지시 "1번으로 해봐")
  - 원인: SpecEditor.java `getMenuShortcutKeyMask()` 2곳, SqlFormatterGui.java `modelToView(int)` 2곳 (JDK 9+ deprecated, 1.8 대체 API 없음). `-nowarn`·`-Xlint:-deprecation` 으로는 안 사라짐
  - 변경: 4곳 지역 변수 선언에 `@SuppressWarnings("deprecation")` (SpecEditor 는 지역 변수 `menuMask` 로 분리). 동작 변화 없음
  - 검증: `./build.sh` 10종 통과, Note 출력 없음. `javac --release 8` 컴파일 통과
  - 진행기(단계 지시·빌드 재확인·커밋·LOG 기록 자동화)가 깨끗한 출력도 '실패'로 판정하던 문제 → 관찰자가 진행기 수정. 잔여물 `BACKLOG.md.tmp` 삭제됨

## 후보
> 사이클 13 후보 정리 (2026-12-17). 현업: 위반 2건(높음 1·중간 1) + 제안 2건, build 10종 통과·예시 1·2 정상. UX: 3건(코드·문서 기준, 실화면 미확인). 개발 담당이 코드로 원인 위치 확인(IbatisFormatter 782·832~853행, SqlFormatterGui 570~603행). Bash 실행은 권한 거부라 CLI·GUI 재현은 보고 기준, 설계 때 다시 확인.
> 사이클 13 추천: **C57**. 후보 순서: C57 > C58 > C59 > C60 > H32. 관찰자 판단: H33(2-6 충돌)·H34(빌드).
> 참고: 커밋 전 6건(C46·C41·C42·C10·C23·C22)이 5단계 대기 중. C57 은 IbatisFormatter(C42 와 같은 파일), C58 은 SqlLineage(C41), C59·H32 는 SqlFormatterGui(C10·C22), C60 은 SpecEditor(C46)+SqlFormatterGui 라 모두 겹침 → 커밋 전 6건을 먼저 확인 ③ 받는 편이 안전.

- [C57] 서브쿼리 안 동적 태그 + `isEqual`/`isNotEqual` 양자택일 ORDER BY 가 있으면 SQL 을 전혀 정렬하지 않고 경고도 0건(GUI 초록 '변환 완료') — 요구사항 1-3·설계 방침(경고) 위반 · 현업(높음) · 중간~큼 · **사이클 13 추천**
  - 재현: 현업 보고 쿼리(`from (select … <isNotEmpty …> … group by a.acct_no) t where … <isEqual …> order by … </isEqual> <isNotEqual …> order by … </isNotEqual>`), `.qa/20261217-064247/01_alt_orderby.png`
  - 원인(코드 확인): ① `renderWhole`(1000행)이 태그를 모두 참으로 이어 붙여 ORDER BY 가 두 번 → 해석 실패 → 782행 조각 단위로 ② 조각은 괄호 짝이 안 맞아 `formatSql` 852행 `reindent`(원문 그대로) — 이때 경고를 남기지 않음
  - 방향(확인 ②에서 선택): ⓐ 원문으로 둔 조각마다 `[경고] Line n: 해석하지 못해 원문 그대로 두었습니다` + 상태 줄 주황(작음) ⓑ 문장 정렬 때 같은 property 의 isEqual/isNotEqual(isNull/isNotNull 등) 짝은 한쪽 갈래만 넣어 해석(중간~큼). ⓐ는 꼭, ⓑ는 같이 할지 판단
  - 영향: IbatisFormatter.java, IbatisTest +회귀. ⓐ는 정렬 결과 그대로(경고만 추가 — 다른 iBatis 테스트 경고 건수 기대값 확인 필요). ⓑ는 해당 쿼리 정렬 결과가 바뀜 → 확인 ②
  - **상태: → 진행 중(사이클 13 선택, 4단계 완료). 아래는 설계 때 내용**
  - 재현(CLI 실행 확인): `/tmp/c57/a.xml`(보고 쿼리) → SQL 소문자 원문, 경고 0. `b.xml`(isNotEqual 뺌) → 정상 정렬. `c.xml`(FROM·ORDER BY 양자택일, 서브쿼리 없음) → 조각 단위 정렬, 태그 4칸. `d.xml`(c 에서 isNotEqual 뺌) → 문장 정렬, 태그 6·5칸
  - 설계 ⓑ: `renderWhole`·`renderRootWhole` 이 실패했을 때만 한 번 더 시도. Emitter 가 기존 `hasPositiveTwin`(추적 펼침과 같은 기준: isEmpty↔isNotEmpty, isNull↔isNotNull, isNotEqual↔isEqual, 값이 다른 isEqual 등)에 걸리는 뒤 갈래는 내용 없이 태그 표식만 넣음 → 문장 정렬 → 뒤 갈래 태그 줄은 앞 갈래 태그와 같은 열, 내용은 앞 갈래 내용 첫 줄과 같은 열로 조각 정렬해 끼움 → 기존 다시 읽기 검증(태그·토큰·주석 같음) 통과할 때만 씀
  - 설계 ⓐ: `formatSql` 이 코드가 있는 조각을 `reindent`(원문 그대로)로 둘 때 `warn(조각 시작, "문장 전체를 해석하지 못해 이 구간은 원문 그대로 두었습니다(들여쓰기만 맞춤).")`. GUI 는 검증 통과여도 이 경고가 있으면 상태 줄 주황 `변환 완료 — 원문 그대로 둔 구간 n곳 (로그 경고 참고)`
  - 바뀌는 기존 결과: 지금 문장 정렬에 실패하던 양자택일 쿼리만(a·c 유형). 고정 기대값이 있는 테스트·sample 없음(짝 태그 있는 곳: IbatisTest 185행 isNull 단독, EngineTest 55행·trace_cases 109·182행은 추적 결과, stress_cases 350·476행은 검증·오류 여부만) — 구현 때 build 로 확정
  - 테스트(예정): IbatisTest +5 (a 유형 정렬 / 다시 정렬해도 같음 / c 유형 태그 열 / 값 자리 isNotEmpty·isEmpty 짝 검증 통과 / 짝 아닌 두 ORDER BY → 원문 + 경고 1건), EngineTest +1 (경고가 상태 판정까지 감)
  - 파일: IbatisFormatter.java, SqlFormatterGui.java(상태 줄 색) — C42·C10·C22 와 겹침
- [C58] MINUS·INTERSECT 추적에서 빼는 쪽 블록을 `[UNION 블록 2]` 원천으로 표시, "제외되는 행"을 "대상 행"으로 설명 — 요구사항 6 위반 · 현업(중간) · 중간 · 후보
  - 재현: `-trace cust_nm` / `select c.cust_no, c.cust_nm from tb_cust c where c.use_yn = 'Y' minus select d.cust_no, d.cust_nm from tb_cust_black d where d.reg_dt >= '20260101'`. INTERSECT 는 미실행
  - 방향: 블록 제목을 연산자대로(`[MINUS 블록 2]`), MINUS 2번째 이후 블록은 '원천' 대신 "이 블록과 같은 행은 결과에서 빠집니다" 영향 조건으로, 블록 1 영향 조건에 MINUS 한 줄. INTERSECT 는 "양쪽에 모두 있는 행만"
  - 영향: SqlLineage.java(50행 블록 구조에 연산자 보관), LineageTest·sample/trace_cases.txt 기대값 확인. 축약 쿼리·정렬 결과 그대로, 추적 설명만 바뀜 → 확인 ②
- [C59] 쿼리 트리 마디 더블클릭 때 이동과 함께 마디가 접히거나 펼쳐짐 — 요구사항 3 범위 안 · UX(중간, 추정) · 작음 · 후보
  - 근거: SqlFormatterGui 570~603행 `setToggleClickCount` 없음(JTree 기본 2). 제안 `skeletonTree.setToggleClickCount(0)` 한 줄. GUI 도구로 먼저 재현(`dblclick`)
- [C60] 명세 편집 창에서 Ctrl+Enter 가 안 먹음(추정), GUI_GUIDE 8장은 '창 어디서나' — 요구사항 3 범위 안 · UX(중간) · 작음 · 후보
  - 근거: SpecEditor 1286행 창에 연결 없음, SqlFormatterGui 299행은 본 창만. 제안: 편집 창 루트에 같은 run 동작 연결(붙여넣기 모달 창 제외), 아니면 가이드를 '기본 창 어디서나' 로. C32(본 창 전체 단축키)·C50(명세 변경 신호)과 묶을지 관찰자 판단
- [H32] 컬럼 추적 탭 첫 안내 줄이 오른쪽에서 잘림 → 머리 주석 두 줄로, '결과 창' → '결과 칸' — 요구사항 6 범위 안(문구) · UX(낮음) · 작음 (SqlFormatterGui 527행). 축약 쿼리 본문 그대로. H6(용어 통일)과 같은 방향
- [H33] 120자 넘는 DECODE 를 '비교값, 결과' 짝 단위로 줄바꿈 — **요구사항 2-6(인자 단위)과 충돌** · 현업(제안) · 중간 · 관찰자 판단 필요. H22(IN 목록 채우기)와 같은 성격
- [H34] build.sh 에 1.8 기준 검사(`--release 8`) 넣기 — 요구사항 밖(빌드, 절대 규칙 1 보강) · 현업(제안) · 작음 · 관찰자 판단 필요
  - 주의: `--release` 는 JDK 9+ javac 에만 있어 실제 JDK 1.8 PC 에서는 그 옵션으로 빌드가 실패함 → javac 버전을 보고 9 이상일 때만 붙여야 함. H10 때 수동 `javac --release 8` 통과 확인함
- 확인 못 함: 실제 Windows 화면, INTERSECT 추적, 쿼리 트리 더블클릭·명세 창 Ctrl+Enter 실동작

> 사이클 12 후보 정리 (2026-12-16). 현업: 위반 2건(높음 1·중간 1) + 덧붙임 1건, build 10종 통과·예시 1·2 정상. UX: 3건(코드·문서 기준, 1번은 추정). 개발 담당이 코드로 원인 위치 확인. Bash 실행은 권한 거부라 CLI·GUI 재현은 보고 기준으로 하고, 설계 때 다시 확인.
> 사이클 12 추천: **C52**. 후보 순서: C52 > C53 > C55 > C56 > C54. 그다음 H31.
> 참고: C52 는 SqlTokenizer.java 만 고쳐서, 커밋 전 6건(C46·C41·C42·C10·C23·C22)과 파일이 겹치지 않음. C55·C56·H31 은 SqlFormatterGui(C10·C22 와 같은 파일), C53 은 SqlLineage(C41 과 같은 파일)라 그 커밋 뒤가 안전.

- [C52] 이름에 붙은 `$param$`·`#param#`(`tb_acct_$yyyymm$`, `a.prod_#prodSfx#`)을 대문자로 바꾸고 동일성 검증도 통과시킴 — 요구사항 1-4·5 위반 · 현업(높음) · 작음~중간 · **사이클 12 추천**
  - 원인(코드 확인): SqlTokenizer 488행 `isIdentPart` 에 `$`·`#` 이 들어 있어 `amt_$mmCd$` 가 WORD 토큰 하나가 됨. 그래서 `display()` 75행이 대문자로 바꾸고, `upper()` 69행으로 비교하니 검증도 통과함. 따로 떨어진 `$schemaNm$` 은 184행 `readIbatisBind` 로 가서 원문이 유지됨
  - 방향: WORD 안에 `$…$`·`#…#` 짝이 있으면 바인드 부분은 원문 그대로 출력하고 비교도 대소문자를 가려서 함. `v$session`·`SYS$X` 처럼 `$` 가 하나뿐인 Oracle 이름은 지금처럼 대문자로 바꿈(TokenizerTest 29행). 앞 이름 부분(`TB_ACCT_`)을 대문자로 할지는 확인 ② 에서 정함
  - 영향: SqlTokenizer.java, TokenizerTest·FormatterTest·IbatisTest +회귀. 이런 이름이 들어간 쿼리는 정렬 결과가 바뀜 → 확인 ② 필수. 기대값 확인 필요: LineageTest 177행·sample/trace_cases.txt 162행(`tb_log_$ym$`)
- [C53] 스칼라 서브쿼리의 연결 조건을 "조인 조건: 짝이 맞는 행만 남습니다" 로 설명하고, 메인 바로 아래면 `[서브쿼리 1]` 위치도 안 보임 — 요구사항 6 위반 · 현업(중간) · 중간 · 후보
  - 재현: `-trace cust_nm` / `select a.acct_no, (select c.cust_nm from tb_cust c where c.cust_no = a.cust_no and c.del_yn = 'N') cust_nm from tb_acct a`. 인라인 뷰 안 스칼라 서브쿼리도 같음
  - 원인 위치: SqlLineage 1292~1308행이 스칼라 서브쿼리를 `traceItem` 으로 들어가 일반 WHERE 문구를 그대로 씀. 1307행 `strip(loc)` 가 메인일 때 위치를 비우는지 설계 때 확인
  - 제안 문구: "짝이 없으면 바깥 행은 남고 이 값만 NULL" (안쪽 필터 조건도 같은 뜻). 정렬 결과 그대로, 추적 설명만 바뀜 → 확인 ②
- [C54] BETWEEN 식이 120자를 넘으면 짧은 함수 `TO_CHAR(SYSDATE, 'YYYYMMDD')` 를 인자마다 쪼갬 — 요구사항 2-6 위반 · 현업(중간) · 중간~큼 · 후보. C18(`+`)·C7(`||`)과 같은 갈래(긴 식의 줄바꿈 위치). C11 판단(1단 짧은 함수는 한 줄)과 맞춰 셋을 묶어 설계할지 관찰자 판단. 정렬 결과가 바뀜 → 확인 ②
- [C55] 창을 처음 열면 입력 칸에 포커스가 없어 Ctrl+V·Ctrl+Enter 가 안 먹음(추정) — 요구사항 3 범위 안 · UX(높음) · 작음 · 후보
  - 근거: SqlFormatterGui 333~343행에 포커스 지정 없음, 입력 칸 포커스는 1182행(오류 때)뿐. README 158행 사용 순서와 어긋남
  - 제안: 창이 뜨면 입력 칸에 포커스를 주고 예시 쿼리를 전체 선택 → C27(예시에 섞임)도 해결. C32(창 전체 Ctrl+Enter)와 묶을지 관찰자 판단. GUI 도구로 먼저 재현(`key control V` → `key control ENTER` → `dump`)
- [C56] '컬럼 추적' 탭이 한 번 열리면 추적을 비우고 다시 변환해도 로그 탭으로 돌아오지 않음 — 요구사항 6·처리 순서 범위 안 · UX(중간) · 작음 · 후보
  - 근거: `setTraceExtracts` 485~488행만 탭을 고르고, 469~475행(결과 없음)은 그대로 둠. 검증 통과·경고 문구를 놓침
  - 제안: 추적 결과가 없으면 로그 탭으로 돌림. 있으면 상태 줄 끝에 `설명은 '로그' 탭` 을 덧붙임. 보류 H11(오류 때 로그 탭)과 같은 곳이라 묶음
- [H31] 더블클릭 이동(681행)·결과 복사(370행) 문구가 변환 결과 상태(성공·오류·검증 실패)를 덮고, 입력을 되돌리면(1146행) '이동했습니다' 가 다시 나옴 — 요구사항 3 범위 안 · UX(낮음) · 작음. 제안: ` · 7행으로 이동` 처럼 결과 문구 뒤에 덧붙이고 색은 그대로. C22 의 `runStatusText` 를 같이 씀
- 확인 못 함: GUI 화면(현업·UX 모두 안 봄), 실제 Windows 에서 창을 처음 열 때 포커스 위치

> 사이클 11 후보 정리 (2026-12-16). 관찰자 요청 "명세 등록 ui쪽 이상한 거 없나 봐줘" 에 답함 — 전부 명세 편집 창(SpecEditor) 항목. 현업: 위반 2건(GUI 도구 재현 `.qa/20261216-225233/06_left_single_row-dlg1.png`·`.qa/20261216-225322/12_dot_after-dlg1.png`) + 위반 의심 1건 + 제안 1건. UX: 5건(코드·문서 기준, 1·5번은 추정). 개발 담당이 코드로 원인 위치 확인: SpecEditor `guess` 643행(`body.size() >= 2` 이고 첫 열 값이 반복될 때만 테이블 열로 봄), `openPaste` 1808행, `buildSpec` 332·336행(설명 빈 항목 뺌).
> 사이클 11 추천: **C46**. 후보 순서: C46 > C48 > C47 > C49 > C50. 그다음 C51 > H30.
> 참고: C46~C49 는 SpecEditor.java 만 고쳐서, 커밋 전 5건(C41·C42·C10·C23·C22)과 파일이 겹치지 않음. C50 은 SqlFormatterGui(C10·C22 와 같은 파일)라 그 커밋 뒤가 안전.

- [C46] 왼쪽(테이블) [여러 줄 붙여넣기…]에 컬럼 명세(`TB_ACCT⇥ACCT_NO⇥계좌번호` 1줄, 테이블마다 1줄씩, `TB_ACCT.ACCT_NO 계좌번호`)를 넣으면 테이블 설명·잘못된 스키마로 등록됨 — 요구사항 3 위반 · 현업(높음, 2건 묶음) · 작음~중간 · **사이클 11 추천**
  - 원인: `openPaste` 1808행은 `guess(…, false).table >= 0` 일 때만 컬럼 모드로 바꿈. `guess` 643행은 2줄 이상이고 첫 열이 반복돼야 테이블 열로 봄. 점 형식은 테이블 모드에서 `스키마.테이블` 로 읽힘
  - 제안: 테이블 모드에서도 '식별자·식별자·설명' 3칸 행, `이름.이름 설명` 행이면 컬럼 명세로 판정. 완료 문구를 `테이블 설명 n개 · 컬럼 설명 m개` 로 나눔(현업 제안 묶음)
  - 영향: SpecEditor.java 만, SpecEditorTest +회귀. 정렬 결과 변화 없음. `스키마.테이블 설명` 붙여넣기와 구분 기준(이미 등록된 테이블인지 등)은 확인 ② 에서 선택. 기존 guess 테스트 11곳 기대값 확인 필요
- [C47] 왼쪽 버튼이 열 때 창 종류(테이블 전용/컬럼)가 고정되어, 클립보드가 비었거나 SQL 이면 `USER_TAB_COMMENTS` 만 안내 → 컬럼 설명 0건 — 요구사항 3 범위 안 · UX(높음, 추정) · 중간 · 후보
  - 근거: 1301·1733·1802~1812행 `final boolean tableMode`. 가이드 캡처 `13_step3_query_copy.png`(컬럼용 창)와 다름. GUI 도구로 재현 먼저
  - 제안: 붙여넣는 순간 다시 판정. C46 과 같은 함수라 C46 설계 때 함께 볼지 관찰자 판단
- [C48] 등록돼 있어도 설명이 비면 `명세에 없는 테이블·컬럼` 경고 + 입력 칸 주황 — 요구사항 4 위반 의심 · 현업(중간) · 작음~중간 · 후보
  - 원인: `buildSpec` 332·336행이 설명 빈 항목을 명세에서 뺌. 가이드 흐름(쿼리에서 가져오기 → 설명만 채우기)에서 매번 나옴
  - 영향: SpecEditor.java(+TableSpec 이 빈 설명을 받는지 확인). 정렬·주석 결과 그대로, 경고만 줄어듦. 빈 설명이 주석으로 나오지 않는지 회귀 필요
- [C49] 컬럼 표에서 Delete 가 확인 없이 행을 지우고 되돌릴 수 없음 — 요구사항 3 범위 안 · UX(높음) · 작음 · 후보 (1450·1493~1504행, 테이블 삭제는 1482행에서 확인 창)
  - 제안: 편집 중이 아닐 때 Delete 는 고른 칸만 비움, 행 삭제는 [선택 삭제]+확인. 엑셀 습관과 다른 동작이라 방식은 관찰자 판단
- [C50] 명세를 바꿔도 다시 변환하라는 신호 없음(지난 결과·초록 상태 줄 그대로) — 요구사항 3 범위 안 · UX(중간) · 작음 · 후보. C22(입력 변경)·H1(옵션)과 같은 갈래, SqlFormatterGui 412행. C10·C22 커밋 뒤
- [C51] [테이블 추가]·[컬럼 추가]의 `NEW_TABLE1`·`NEW_COL1` 이 취소해도 남아 건수에 잡힘, 이름 겹침 안내가 약함 — 요구사항 3 범위 안 · UX(중간) · 작음 · 후보 (1290·1356·1060·1114행)
- [H30] 붙여넣기 창 'Enter = 적용' 이 글 칸에 포커스가 있으면 안 됨(추정) — 문구·단축키 · UX(낮음) · 작음 (1991행, GUI_GUIDE 399·427행). Ctrl+Enter 로 하거나 문서 수정
- 확인 못 함(현업): 오른쪽 [여러 줄 붙여넣기…](같은 버튼 이름이라 도구로 못 누름 — 테이블이 한 줄씩 섞이면 테이블명을 컬럼명으로 받을 의심, C46 과 같은 원인), 다시 실행했을 때 명세 복원(C15 와 같은 곳)

> 사이클 10 후보 정리 (2026-12-16). 관찰자 요청 "지금까지 나온 것 중 우선순위 높은 것 몇 개" 에 답함. 현업: 남은 위반 5건 재현(C41·C12·C14·C19·C43) + 덧붙임 C21, C40 일부 남음. UX: C15·C27·C44(높음), C32·C35(중간) + "커밋 전 4건(C10·C22·C23·C42) 검토·확인 ③ 먼저" 제안. 개발 담당 CLI 실행은 권한 거부 → 재현은 보고 기준, 원인 위치는 코드로 확인(SqlLineage 1715행, IbatisFormatter 1354행).
> 사이클 10 추천: **C41**. 후보 순서: C41 > C12 > C14 > C15 > C44. 그다음 C19 > C43 > C27 > C32(+C1) > C35. C21 은 C9 와 묶어 나중에.
> 참고: C41 은 SqlLineage.java 만 고쳐서 커밋 전 4건(SqlFormatter·SqlFormatterGui·IbatisFormatter)과 파일이 겹치지 않음. C12(IbatisFormatter, C42 와 같은 파일)·C15·C44(SqlFormatterGui, C10·C22 와 같은 파일)는 4건 커밋 뒤에 하는 게 안전.

- [C41] (사이클 9 후보, 현업 재확인) `(+)`·LEFT JOIN 이 WHERE 조건 때문에 이너 조인처럼 되어도 "기준 행 유지, NULL이면 '미등록'" 으로 설명 — 요구사항 6 위반 · 현업(높음) · 중간 · **사이클 10 추천**
  - 재현: `-trace cust_nm` / `where a.cust_no = c.cust_no(+) and c.use_yn = 'Y'`
  - 원인: SqlLineage.java 1715행 문구가 같은 테이블의 `(+)` 없는 다른 조건을 보지 않음
  - 영향: SqlLineage.java, LineageTest. 해당 쿼리의 추적 설명 문구가 바뀜 → 확인 ② 필수. 정렬 결과 그대로. 함수·OR·서브쿼리 안 조건은 정확도 한계 설명 필요
- [C12] iBatis 태그가 있으면 WITH 블록 사이·UNION ALL 앞뒤 빈 줄이 사라짐 — 요구사항 2-4·2-7 위반 · 현업(높음) · 중간 · 후보 (사이클 3 내용 아래)
  - 원인(코드 확인): IbatisFormatter.java 1350~1356행 "빈 줄 제거"가 SQL 정렬이 만든 빈 줄까지 지움
  - 영향: 기존 iBatis 정렬 결과가 바뀜 → 확인 ② 필수. C42 커밋 뒤가 안전
- [C14] 조건 사이 AND 누락을 "오류 없음" — 요구사항 4 위반 · 현업(중간→**높음** 상향 의견) · 중간~큼 · 후보 (사이클 3 내용 아래). 오탐 방지(BETWEEN … AND, IS NULL, LIKE … ESCAPE, (+)) 테스트 필요
- [C15] 명세 저장 실패를 알리지 않음 — 요구사항 3 범위 안 · UX(높음) · 작음 · 후보. 근거 위치 갱신: SqlFormatterGui 220~228·451~457행. Eclipse [Terminate] 때 저장 안 됨은 추정(미실험)
- [C44] 스키마 붙이기 신호 없음 — 요구사항 5 와 맞닿음 · UX(높음) · 작음 · 후보 (사이클 9 내용 아래). 근거 위치 갱신: 85·1106행
- [C19]·[C43]·[C27]·[C32]·[C35]·[C21] — 내용은 아래 기존 항목 그대로, 이번 보고에서 재현·재확인. C40 은 `) T` 열만 남음

> 사이클 9 후보 정리 (2026-12-16). 현업: 위반 3건(높음 2·중간 1), 예시 1·2 정상, build 10종 통과. UX: 3건 + 확인 못 함 1 + 참고 1(캡처 → 보류 C5). 개발 담당은 코드로 원인 위치 확인(SqlLineage 1715행, IbatisFormatter 523행, SqlFormatterGui 85·1062행). CLI 실행은 권한 거부 → 재현은 보고 기준, 설계 전에 다시 확인.
> 사이클 9 추천: **C42**. 후보 순서: C42 > C41 > C43 > C44 > C45(+H28). 참고: C10·C22·C23 은 구현 완료·커밋 전(5단계 대기) 그대로.

- [C42] → 진행 중(사이클 9 선택). 아래는 후보 때 내용
- (C42) iBatis 2 에서 `property` 없는 `<isNotEmpty>`·`<isNull>`·`<isEqual>` 등을 '속성 누락' 오류로 보고 포매팅을 막음 — 요구사항 4 위반 · 현업(높음) · 작음
  - 재현: `<isNotEmpty prepend="and"> a.acct_no = #value# </isNotEmpty>` (parameterClass="string") → `Line 4, Column 1: 속성 누락: <isNotEmpty> 에 property 속성이 필요합니다.`
  - 원인: IbatisFormatter.java 523행이 UNARY_TAGS·BINARY_TAGS 모두에 property 필수. sql-map-2.dtd 는 isNull·isNotNull·isEmpty·isNotEmpty·isEqual 계열 property 가 #IMPLIED. `isPropertyAvailable`·`isNotPropertyAvailable` 은 필수로 남김. 534행 `removeFirstPrepend="iterate"`(2.3) 오류 여부는 설계 때 실행 확인
  - 영향: IbatisFormatter.java, IbatisTest(+회귀). 기존 정렬 결과 변화 없음(오류였던 입력이 정렬됨). 기존 테스트에 이 오류 기대값 없음(grep 확인)
- [C41] `(+)`·LEFT JOIN 이 WHERE 조건 때문에 이너 조인처럼 되어도 추적 결과는 "기준 행 유지, NULL이면 '미등록'" — 요구사항 6 위반 · 현업(높음) · 중간 · 후보
  - 재현: `-trace cust_nm` / `where a.cust_no = c.cust_no(+) and c.use_yn = 'Y'` (ANSI `left join … where c.use_yn='Y'` 도 같음). 거꾸로 `t.acct_no = a.acct_no and a.st_cd(+) = '1'` 도 "기준 행 유지"
  - 원인: SqlLineage.java 1715행 문구가 같은 테이블의 다른 조건을 보지 않음. '구조·조인 분석'(SqlAnalyzer 831행)은 ANSI 경우만 안내
  - 영향: SqlLineage.java(+SqlAnalyzer 판정 재사용 검토), LineageTest. 해당 쿼리의 추적 설명 문구가 바뀜 → 확인 ② 필수. 함수·OR·서브쿼리 안 조건은 정확도 한계 설명 필요
- [C43] 여러 줄 CDATA 블록 안 AND 줄 시작 열·비교 연산자 열이 어긋남(첫 AND 가 `<![CDATA[` 뒤로) — 요구사항 2-1·2-8 위반 · 현업(중간) · 중간 · 후보. 토큰은 같음
  - 재현: `where a.use_yn = 'Y'` ↵ `<![CDATA[` ↵ `and a.bal_amt <= 1000` ↵ `and a.lmt_amt > a.bal_amt` ↵ `]]>`. 비교식 하나만 감싼 경우는 정상
  - 영향: IbatisFormatter.java(CDATA 처리)·SqlFormatter.java 가능성, IbatisTest. 해당 쿼리 정렬 결과가 바뀜 → 확인 ② 필수(CDATA 표시 위치 선택지 필요)
- [C44] GUI 스키마 붙이기 기본 켜짐인데 상태 줄은 초록 '동일성 검증 통과'만 — 요구사항 5 와 맞닿음(상태 줄 표시는 범위 안) · UX(높음) · 작음 · 후보
  - 근거: SqlFormatterGui 85행 `schemaCk` 기본 true, 1062행 process 에 전달. 붙였다는 사실은 로그에만(Main 225행). CLI 는 `-schema` 줘야 켜짐
  - 제안: 붙였으면 상태 줄 끝 ` · 테이블명에 스키마 n곳 붙임 (로그 참고)`, 초록 대신 주황. **기본값 끄기는 관찰자 판단**(Q6 과 같은 성격)
  - 영향: SqlFormatterGui.java(+Main Report 에 건수), EngineTest. 정렬 결과 변화 없음
- [C45] [지우기]·빈 입력 변환 뒤에도 쿼리 트리·추적 컬럼이 남음 — 요구사항 3 범위 안 · UX(중간) · 작음 · 후보
  - 근거: SqlFormatterGui 380~393행 `setSkeleton(null)` 없음, 1036행 빈 입력도 같음. GUI_GUIDE 31행 "모두 비웁니다"와 다름. 추적 컬럼을 비울지 / 가이드에 "추적 컬럼·옵션은 그대로" 적을지 관찰자 판단. H12 와 같은 곳
- [H28] 맨 윗줄 버튼 4개 툴팁 + [붙여넣기] 클립보드에 글 없으면 상태 줄 `클립보드에 붙여 넣을 글이 없습니다.` — 요구사항 3 범위 안(문구) · UX(낮음) · 작음. H27 과 묶음 (351~379·1017행)
- [H29] 큰 입력(수천 줄 매퍼)에서 타이핑 지연 측정 — 매 입력마다 전체 재색칠(706행)·C10 되돌리기용 전체 복사·전체 비교(1144행) · UX(확인 못 함) · 측정 먼저. H19(변환 시)와 별개
- 참고: 캡처 `01_basic.png`·`03_error.png` 가 현재 화면과 다름 → 보류 C5 에 포함, GUI 점검 도구로 재촬영 권장

> 사이클 8 후보 정리 (2026-12-16). 관찰자 요청 "ctrl z 안되던거 수정필요해보여" 에 답하는 C10 을 맨 앞에 둠. 현업: C10 GUI 도구로 실화면 재현(`.qa/20261216-220320/07_z1.png`·`08_z10.png`·`09_z30.png`, `.qa/20261216-220334/11_redo_x3.png`·`12_pastebtn_z1.png`) + 인라인 뷰 주석 1건(C40). UX: C10 원인 코드 확인 + 딸린 문제 4건. 개발 담당 CLI 실행은 권한 거부 → C40 재현은 현업 보고 기준, 설계 전에 다시 확인.
> 사이클 8 추천: **C10(묶음)**. 후보 순서: C10 > C40 > H12 > H27. 참고: 우선순위 원칙상 위반 의심 C40 이 앞서지만 관찰자 요청과 심각도(높음)로 C10 추천.
> 참고: C22·C23 은 구현 완료·커밋 전(5단계 대기) 상태 그대로.

- [C10] → 진행 중(사이클 8 선택). 아래는 후보 때 내용
- (C10) (사이클 3 후보, 이번에 확대·실화면 재현) 입력 칸 Ctrl+Z 가 글자 대신 색칠을 되돌리고 Ctrl+Y 도 안 됨 — 문서 기능 불량(README 41행·GUI_GUIDE 425행), 요구사항 3 범위 안 · 현업(높음)+UX(높음) · 작음
  - 원인(코드 확인): SqlFormatterGui.java 181행 `addUndoableEditListener(undo)` 가 거르지 않음 → 210·215행 입력마다 `scheduleRecolor` → `SqlSyntax.recolor` 858·870행 `setCharacterAttributes` 가 전체 1건 + 토큰 수만큼 기록. UndoManager 기본 한도 100건이라 긴 쿼리는 글자 기록이 밀려 사라짐. 되돌린 뒤 재색칠이 새 기록이 되어 redo 기록도 지워짐
  - 묶음: ① 속성 변경(`DefaultDocumentEvent.getType() == CHANGE`)은 기록하지 않음 — 표시 이름 `"style change"` 비교는 언어 설정에 따라 바뀔 수 있어 쓰지 않음 ② [붙여넣기](908행 `setText`)의 지우기+넣기를 한 묶음(`CompoundEdit`)으로 → Ctrl+Z 한 번에 이전 쿼리 ③ 224행 예시 쿼리 넣은 뒤 `undo.discardAllEdits()` (UX-낮음)
  - 영향: SqlFormatterGui.java 만. 정렬·CLI·테스트 기대값 변화 없음. EngineTest 에 판정 함수(속성 변경 거르기)·되돌리기→다시 하기·붙여넣기 한 번 되돌리기 회귀. GUI 점검 도구로 현업 재현 절차 다시 확인
  - 확인 못 함: 실 Windows, 한 글자씩 타이핑(`key X` 입력 안 됨), 한글 IME 조합 중 Ctrl+Z. 추적 컬럼 칸·명세 편집기는 되돌리기 연결 없음(범위 밖)
- [C40] 인라인 뷰 마지막 조건 뒤 `-- …` 주석이 값에 붙고(`'Y'-- and …`) `) T` 가 엉뚱한 열 — 요구사항 2-1·2-3 위반 의심 · 현업(중간) · 중간 · 후보. 토큰은 같음
  - 재현: `select t.acct_no from (select a.acct_no from tb_acct a, tb_cust c where a.cust_no = c.cust_no(+) and a.use_yn='Y' -- and a.brnc_cd = '001'` ↵ `) t, tb_x s where t.acct_no = s.acct_no(+)` → `AND A.USE_YN  = 'Y'-- and …` ↵ `               ) T`
  - C23 "범위 밖(남음)"(메인 쿼리 끝 주석 0열)과 같은 갈래, 인라인 뷰 안 경우는 새 항목. 영향: SqlFormatter.java, FormatterTest. 해당 쿼리 정렬 결과가 바뀜 → 확인 ② 필수. C23 커밋 뒤 하는 게 안전
- [H12] → C10 과 함께 다시 볼지 관찰자 판단(보류 그대로 두고 [지우기]도 되살리기 가능하게 할지). 하면 279행 `discardAllEdits` 대신 지우기를 한 묶음으로 기록 · 작음
- [H27] 입력 칸 툴팁 `Ctrl+Enter 변환 · Ctrl+Z/Y 되돌리기/다시` — 요구사항 3 범위 안(문구) · UX(낮음) · 작음. C10 과 함께 가능

> 사이클 7 후보 정리 (2026-12-16). 관찰자 요청 "c~ h~ 고치지 않은 것들 중 우선순위" 에 답함. 현업: C23 확대(높음으로 상향)·C12·C14·C7 재현 확인. UX: C1+C32·C10+H12 GUI 도구로 재현(`.qa/20261216-215252`, `.qa/20261216-215245`). 개발 담당 CLI 실행은 권한 거부 → 재현은 보고 기준, 3단계 설계 전에 다시 확인.
> 사이클 7 추천: **C23(확대)**. 후보 순서: C23 > C12 > C14 > C7+C18(+C17·C13) > C1+C32(GUI 1순위).
> 전체 우선순위(남은 C·H):
> - 위반·높음: C23 > C12
> - 위반·중간: C14 > C19·C8(추적, 묶음) > C7·C18·C17·C13(120자, 묶음) > C25 > C26
> - 위반·낮음: C20 > C9·C21(묶음) > C30(+C34 문서)
> - 범위 안 GUI: C1+C32(+C39) > C10+H12 > C15 > C35·C36·H11 > C27·C38·H25 > C37·H17 > C28·H4
> - 문구·문서 묶음: H26·H18·H6·C5·H23·C34
> - 나중: H1·H13·H20·H21·H3·H14·C29·H5·H9·H15·H16·H7·C2·C3·C33
> - 관찰자 판단 필요: Q6·H22(2-6 충돌)·H24 / 측정 먼저: H19·H8

- [C23] → 진행 중(사이클 7 선택)
- C1·C32 → UX 1순위로 재보고(`c32_after_click.png`). C10+H12 재현(`c10_undo.png`, 실 Windows 확인 필요)

> 사이클 6 후보 정리 (2026-12-16). 관찰자 요청 "uiux 관점에서 개선점" 에 답하는 후보를 맨 앞에 둠. 현업(GUI 도구로 직접 조작) 4건 + 확인 요청 1건, UX(코드·문서) 4건. 이번 보고에 요구사항 위반은 없음 → 범위 안 개선 중 심각도 높은 것 우선.
> 사이클 6 추천: **C22**(현업 덧붙임 포함). 그다음 C35 > C36 > C37 > C38.

- [C22] (사이클 3 후보, 이번에 확대) 입력이 바뀐 뒤에도 초록 '변환 완료 … 검증 통과' 가 남고 [결과 복사]가 지난 결과를 복사 — 요구사항 3 범위 안 · UX(높음)+현업(덧붙임) · 작음 · **→ 진행 중(사이클 6 선택)**
  - 현업 재현: `… use_yn = 'Y'` 변환 → 입력을 `'N'` 으로 → 결과는 `'Y'`, 상태 줄 초록 그대로 (`06_stale.png`). C31 의 초록색 때문에 착각이 더 쉬워짐
  - 근거: SqlFormatterGui.java 202~214행 입력 변경 리스너가 재색칠만 함, 964행 STATUS_OK
  - 제안: 변환 뒤 입력이 바뀌면 상태 줄 기본색 `입력이 바뀌었습니다 — Ctrl+Enter 로 다시 변환하세요.`, 그 상태에서 복사하면 경고, 빈 결과면 `복사할 결과가 없습니다.` (색칠만 바뀐 changedUpdate 는 무시)
  - 영향: SqlFormatterGui.java 만(+GUI_GUIDE 문구). 정렬·CLI 결과 변화 없음. EngineTest 에 판정 함수 회귀
- [C35] iBatis 태그 오류 위치가 `<` 한 칸만 칠해짐 — 요구사항 4 범위 안(C31 합의 미충족) · 현업(중간) · 작음 · 후보
  - 재현: `<isEqual …>` 를 `</isNotEmpty>` 로 닫음 → 11·12줄 `<` 1칸 (`05_ibatis_err.png`)
  - 원인: SqlFormatterGui.java 1046행 `highlightEnd` 가 줄 나머지를 SQL 토크나이저로 잘라 `<` 를 연산자 1글자로 봄
  - 제안: `<`·`</` 다음이 글자면 그 줄의 `>` 까지(없으면 태그 이름 끝까지). EngineTest +2~3
- [C36] 로그 탭의 오류 원인 문장이 오른쪽에서 잘림(`(현재 열린 태그: <isEqual>)` 이 화면 밖) — 요구사항 4 범위 안 · 현업(중간) · 작음 · 후보
  - 원인: SqlFormatterGui.java 798행 `InfoText.Pane` 이 내용이 넓으면 줄을 접지 않음(가로 스크롤)
  - 제안: 로그 탭만 줄 접기(낱말 단위). 다른 탭(구조·추적·트리)은 코드 모양 유지 위해 그대로. 실 Windows 폭 미확인
- [C37] 조인 위험이 있어도 상태 줄은 초록 '변환 완료'만, 로그에도 없음 — 요구사항 밖(구조·조인 분석 부가 기능의 신호) · UX(중간) · 작음 · 후보. H17(경고 건수)과 같은 자리
  - 제안: 위험 ≥1건이면 상태 줄 주황 + ` ▲ 조인 위험 n건 — '구조·조인 분석' 탭을 보세요.`, 로그에도 한 줄
- [C38] [붙여넣기]·처음 창에서 입력 칸이 한 줄 쿼리의 끝으로 스크롤됨(`select` 가 안 보임) — 요구사항 3 범위 안 · 현업(제안) · 작음 · 후보. C27(처음 예시 쿼리)과 같은 곳(216행)
  - 재현: 300자 한 줄 쿼리 [붙여넣기] (`07_paste.png`), 첫 화면 `emp_nm,…` 부터 보임 (`01_start.png`)
  - 제안: 전체 교체 뒤 `input.setCaretPosition(0)`
- [C39] [결과 복사] 단축키 `Ctrl+Shift+C`, 버튼 이름 `결과 복사 (Ctrl+Shift+C)` — 요구사항 3 범위 안(새 기능에 가까움) · UX(중간) · 작음 · 후보. C32(창 전체 단축키)와 같은 코드라 묶음
- [H25] 첫 화면 안내: 상태 줄 `왼쪽에 쿼리를 붙여넣고 Ctrl+Enter — …`, 빈 탭(로그·구조·트리)에 한 줄 안내·더블클릭 이동 안내 — 요구사항 3 범위 안 · UX(중간) · 작음. C27·C38 과 함께 가능
- [H26] 라벨 `추적 컬럼(쉼표 구분, 선택):` → `추적 컬럼(비워도 됨, 쉼표로 여러 개):` + 툴팁 `최종 SELECT 의 별칭으로 적으세요 (예: cust_grade)` — 요구사항 6 범위 안(문구) · UX(낮음) · 작음 (273행)
- [Q6] GUI 기본이 '키워드 왼쪽 정렬' 켜짐(`FROM   EMP A`)이라 예시 1(`  FROM EMP A`)·CLI 기본과 다름 — 요구사항 예시 1 과의 차이 · 현업(확인 요청) · 작음 · **관찰자 판단 필요** (GUI_GUIDE 에만 있고 LOG 결정 기록 없음, `02_ok.png`)

> 사이클 5 후보 정리 (2026-12-16). 관찰자 요청 "UX 가 세련되고 직관적인지, 기능상 이상한 점은 없는지" 에 답하는 후보를 맨 앞에 둠. 현업 위반 1건(C30), 현업 제안 3건(C33·C34·H24), UX 5건(C31·C32·H23 등).
> 사이클 5 추천: **C30**(유일한 위반). 그다음 C31(오류 신호 묶음) > C32 > C33.

- [C30] 60자 넘는 한 줄 SELECT 항목이 별칭 세로 맞춤에서 빠짐 — 요구사항 2-8 위반 · 현업(중간) · 작음(코드)·확인 ② 필수 · 후보
  - 재현: `select nvl(b.tot_amt,0) tot_amt, decode(g.grd_cd,'A','우수','B','일반','기타') grd_nm, row_number() over (partition by c.brnc_cd order by b.tot_amt desc) rn from …` → RN 만 열이 다름
  - 원인: SqlFormatter.java 1203행 `s.col - itemCol <= 60` (REFERENCE 에 없는 규칙)
  - 영향: SqlFormatter.java(+문서). 60자 넘는 항목이 있는 쿼리의 별칭 열이 바뀜 → 확인 ② 에서 방식 선택(제한 없앰 / 120자 안이면 맞춤 / 규칙 유지하고 문서에 명시)
- [C32] [변환] 버튼을 누른 뒤 Ctrl+Enter 가 안 먹음 → 창 전체 단축키(`WHEN_IN_FOCUSED_WINDOW`) — 요구사항 3 범위 안 · UX(중간) · 작음 · 후보. 보류 C1 도 함께 해결 (165행)
- [C33] CLI 에서 파일 없음·옵션 값 누락 시 Java 예외 스택 대신 한 줄 안내 — 요구사항 밖 · 현업(중간) · 작음 · 후보
  - 재현: `SqlFormatterMain -trace`, `-spec nospec.csv`, `nofile.sql` → `FileNotFoundException` 스택
  - 영향: SqlFormatterMain.java(618~647행), EngineTest. 정렬 결과 변화 없음
- [C34] REFERENCE.md 73행 한글 2칸 한계 문구가 C24 이후 동작과 다름 — 문서 · 현업(낮음) · 작음 · 후보. C30 문서 수정과 함께 하면 자연스러움
- [H23] 탭 이름·탭 안 제목 테두리·본문 첫 줄이 같은 말 반복 → 제목 테두리 없애고 `setToolTipTextAt` 로 — 범위 안(GUI) · UX(낮음) · 작음 (140·141·147·425행)
- [H24] 스칼라 서브쿼리 마지막 줄 명세 주석이 별칭 설명처럼 읽힘(`) MAX_SAL  -- 사원ID`), 서브쿼리 안 주석 열도 안 맞음 — 요구사항 3 위반 아님 · 현업(낮음~중간) · 중간 · 표시 방식 관찰자 판단 필요

> 사이클 4 후보 정리 (2026-12-16). 현업 새 위반 3건(C24~C26), UX 4건(C27·C28·H20·H21), 현업 제안 1건(H22). 개발 담당 Bash 는 권한 거부 → 원인은 코드로 확인, 3단계 설계 전에 CLI 재현.
> 사이클 4 추천: **C24**. 그다음 C26 · C25 (위반·중간, 작음) > C28 · C27 (범위 안).

- [C29] GUI 결과 칸에서 한글이 정확히 2칸 폭으로 보이도록 글꼴 지정(예: 굴림체·돋움체 우선) — 요구사항 3 범위 안 · 개발(C24 후속) · 작음~중간 · 후보. 실제 Windows 화면 확인 필요
- [C25] `INTERVAL '30' MINUTE` 뒤 AS 없는 별칭을 못 알아봄 — 요구사항 6·2-8 위반 · 현업(중간) · 작음 · 후보
  - 원인: SqlParser.java `splitAlias` → `endsOperand` 가 MINUTE·DAY 등 키워드면 false
  - 영향: SqlParser.java(INTERVAL 리터럴 뒤 단위 단어·`TO 단위` 는 피연산자 끝으로 봄). 해당 쿼리의 별칭 열 맞춤 결과가 바뀜 → 확인 ②
- [C26] `KEEP (DENSE_RANK LAST ORDER BY …)` 의 DENSE_RANK·LAST 를 원천 컬럼으로 표시 — 요구사항 6 위반 · 현업(중간) · 작음 · 후보
  - 원인: SqlParser.java `findColumnRefs` 가 KEEP 괄호 안 DENSE_RANK 를 컬럼으로 셈(뒤에 `(` 가 없어 함수로 안 봄)
  - 영향: SqlParser.java, LineageTest. 정렬 결과 그대로, 추적 결과만 바뀜
- [C27] 처음 창의 예시 쿼리에 Ctrl+V 하면 섞임 — 요구사항 3 범위 안(GUI) · UX(높음) · 작음 · 후보
  - 근거: SqlFormatterGui.java 214행 예시 넣기, [붙여넣기]=전체 교체·Ctrl+V=끼워 넣기. 제안: 예시 그대로일 때 Ctrl+V 는 통째 교체 + 상태 줄 안내 (또는 빈 칸으로 시작)
- [C28] 추적 컬럼을 못 찾으면 탭에 첫 안내 문구만 나옴 — 요구사항 6 범위 안 · UX(중간) · 작음 · 후보
  - 근거: SqlFormatterGui.java 338~339·962~964행. 제안: `-- 'X' 는 추적 결과가 없습니다. …` + 상태 줄 `추적 못 함 n건(X) — 로그 탭을 보세요`. H4·H11 과 같은 곳
- [H20] 정렬 옵션 체크박스 상태 기억(`java.util.prefs.Preferences`) — 요구사항 3 범위 안 · UX(낮음) · 작음
- [H21] 더블클릭 이동 실패 시 상태 줄 안내 + GUI_GUIDE 8장 단축키 표에 더블클릭 추가 — 요구사항 4·6 범위 안 · UX(낮음) · 작음 (537~551행)
- [H22] 120자 넘는 IN 목록을 한 줄에 120자까지 채우기 — **요구사항 2-6(인자 단위 줄바꿈)과 충돌** · 현업(제안) · 중간 · 관찰자 판단 필요

> 사이클 3 후보 정리 (2026-12-16). 현업 새 위반 5건 + 덧붙임 1건(C16~C21), UX 3건(C22·H17·H18). 이번에도 개발 담당 CLI 실행은 권한 거부 → 재현은 현업·UX 보고 기준, 3단계 설계 전에 CLI 로 재현 확인.
> 우선순위: C12(위반·높음) > C23 > C18·C7(같은 원인 의심, 묶음 후보) · C17 · C19 · C13 · C14 · C8 (위반·중간) > C20 · C21 · C9 (위반·낮음) > C22 · C15 · C10 (범위 안).

- [C23] → 사이클 7 후보로 옮김(확대)
- [C17] 별칭 때문에 120자를 넘는 SELECT 항목은 줄바꿈 안 함 — 요구사항 2-6 위반 · 현업(중간) · 작음~중간 · 후보
  - 재현: `decode(a.prod_tp_cd, '01', 'ABCD', … 'AB') as prod_type_code_display_name` → 약 144자 한 줄 (함수만은 120자 안)
  - 영향: SqlFormatter.java(한 줄 판정에 별칭 길이 포함). 120자 넘는 별칭 줄 결과가 바뀜 → 확인 ②
- [C18] 긴 `+`·`-` 산술식이 마지막 함수 안에서 끊기고 여전히 120자 초과 — 요구사항 2-6 위반 · 현업(중간) · 중간~큼 · 후보
  - 재현: `where a.sum_amt = nvl(a.bal_amt, 0) + nvl(a.int_amt, 0) + … + nvl(a.adj_amt, 0)` → `NVL(A.ADJ_AMT` ↵ `, 0)` 이 121열
  - C7(`||` 식)과 같은 원인(이항 연산자 단위 끊기 없음) 의심 → 함께 설계 가능. 영향: SqlFormatter.java, 확인 ② 필수
- [C19] 다른 인라인 뷰·WITH 안에서 행을 거르는 WHERE·GROUP BY 가 영향 조건에서 빠짐 — 요구사항 6 위반 · 현업(중간) · 중간 · 후보
  - 재현: `-trace grd_nm` + 현업 보고 쿼리 → `A.DEL_YN = 'N'`, `T.TR_DT >= …`, `GROUP BY T.CUST_NO` 누락 (축약 쿼리에는 남아 있음)
  - 영향: SqlLineage.java, LineageTest. 정렬 결과 그대로, 추적 결과만 바뀜. C8·C9 와 같은 파일
- [C20] CASE 앞에 주석이 있으면 END 가 CASE 열에 안 맞음 — 요구사항 2-5 위반 · 현업(낮음) · 작음 · 후보
  - 재현: `select a.x, /* 상태 */ case a.st_cd when '1' then 'A' else 'C' end st from tb_acct a` → WHEN·ELSE 29열, END 7열
  - 영향: SqlFormatter.java. 확인 ②
- [C21] 추적 결과 제목 문구 `(축약)` → `(축약 · 그대로 실행 가능)` — 출력 형식 위반 · 현업(낮음) · 작음 · 후보. C9(발췌 표시)와 묶는 게 자연스러움
- [C22] → 사이클 6 후보로 옮김(현업 덧붙임 포함)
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
- [C10] → 사이클 8 후보로 옮김(실화면 재현·묶음 확대)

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
- [H17] 경고가 있으면 상태 줄 끝 `경고 n건 — 로그 탭을 보세요` + 탭 이름 `로그 (경고 n)` — 설계 방침(원문 유지·경고) 범위 안 · UX(중간) · 작음 (SqlFormatterGui 945~961행). H11 과 함께 가능
- [H18] 체크박스 '긴 식 읽기 쉽게' → `짧은 서브쿼리·CASE 간추리기` 등 이름 변경 — 범위 안(문구) · UX(낮음) · 작음 (84행). C5·H13 과 함께, 가이드 3-1·README 이름도 수정
- [H19] 큰 iBatis 파일 변환이 화면 스레드(EDT)에서 돌아 멈춤 가능 — UX 미확인 항목 · 시간 측정 필요
- [H16] ROWNUM 상위 N건 인라인 뷰의 ORDER BY·`RN = 1` 의 ROW_NUMBER 정렬 기준을 영향 조건에 표시 — 요구사항 6 범위 안(개선) · 현업(제안) · 중간
