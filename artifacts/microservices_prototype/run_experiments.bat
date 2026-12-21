@echo off
chcp 65001 >nul
cd /d "%~dp0"

echo ============================================================
echo   4-Service HTTP Microservices Prototype
echo   Experiments 2 (Conformance), 3 (Mutation M1-M5), 4 (Bench)
echo ============================================================
if not exist "out" mkdir out
javac -encoding UTF-8 -d out src\sagaproto\*.java
if errorlevel 1 (
    echo [LOI] Bien dich that bai!
    pause
    exit /b 1
)

java -cp out sagaproto.ExperimentRunner .
echo.
pause
