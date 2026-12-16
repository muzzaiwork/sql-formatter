@echo off
rem 컴파일 + 전체 테스트 (JDK 1.8 이상, 외부 라이브러리 없음)
rem 콘솔 한글이 깨지면 먼저 chcp 65001 을 실행하세요.
cd /d %~dp0
if not exist classes mkdir classes
javac -encoding UTF-8 -d classes *.java || exit /b 1
for %%t in (TokenizerTest ParserTest FormatterTest LineageTest IbatisTest EngineTest SpecEditorTest AnalyzerTest FuzzTest StressTest) do (
  java -Djava.awt.headless=true -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -cp classes %%t || exit /b 1
)
echo 빌드/테스트 완료. 실행: java -Dfile.encoding=UTF-8 -cp classes SqlMateGui
