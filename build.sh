#!/bin/sh
# 컴파일 + 전체 테스트 (JDK 1.8 이상, 외부 라이브러리 없음)
set -e
set -o pipefail 2>/dev/null || true
cd "$(dirname "$0")"
mkdir -p classes
javac -encoding UTF-8 -d classes *.java
for t in TokenizerTest ParserTest FormatterTest LineageTest IbatisTest MainTest SpecEditorTest AnalyzerTest FuzzTest StressTest; do
  java -Djava.awt.headless=true -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -cp classes $t | tail -1
done
echo "빌드/테스트 완료. 실행 예: java -Dfile.encoding=UTF-8 -cp classes SqlFormatterMain -trace sal_grade sample/example2.sql"
