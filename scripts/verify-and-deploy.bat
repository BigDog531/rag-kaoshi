@echo off
rem ============================================================================
rem  Verify + deploy helper (run by double-click or: scripts\verify-and-deploy.bat)
rem  Steps: git status -> docker db -> backend tests -> frontend ci/build/test
rem         -> only when all passed: docker compose up -d --build
rem  Everything is appended to docs\proof\verify-deploy-last.log
rem  If JDK 17 is not auto-detected, edit the JDK17 line below.
rem ============================================================================
setlocal EnableExtensions
chcp 65001 >nul
for %%I in ("%~dp0..") do set "ROOT=%%~fI"
set "LOG=%ROOT%\docs\proof\verify-deploy-last.log"
set "FAILED=0"
if not exist "%ROOT%\docs\proof" mkdir "%ROOT%\docs\proof"
cd /d "%ROOT%"
> "%LOG%" echo ==== verify-and-deploy started %DATE% %TIME% ====

rem ---- locate JDK 17 (edit here if auto-detect misses) ----
rem Note: tests read src/backend/src/test/resources/application.properties (local dev DB unless POSTGRES_* env is set).
set "JDK17="
if defined JAVA_HOME if exist "%JAVA_HOME%\bin\javac.exe" if exist "%JAVA_HOME%\release" (
  findstr /c:"JAVA_VERSION=.17" "%JAVA_HOME%\release" >nul 2>&1
  if not errorlevel 1 set "JDK17=%JAVA_HOME%"
)
for %%R in ("C:\Program Files\Java" "C:\Program Files\Eclipse Adoptium" "C:\Program Files\Microsoft" "C:\Program Files\Zulu" "C:\Program Files\Amazon Corretto" "C:\Program Files\BellSoft" "%USERPROFILE%\.jdks" "C:\Java" "D:\Java" "D:\IT\04_Dev_Programs\Dev_Middleware\Java_JDK" "D:\IT\env" "D:\env" "D:\tools" "D:\Program Files\Java") do (
  if not defined JDK17 if exist "%%~R" (
    for /d %%D in ("%%~R\*") do (
      if not defined JDK17 if exist "%%~D\release" (
        findstr /c:"JAVA_VERSION=.17" "%%~D\release" >nul 2>&1
        if not errorlevel 1 if exist "%%~D\bin\javac.exe" set "JDK17=%%~D"
      )
      if not defined JDK17 for /d %%E in ("%%~D\*") do (
        if not defined JDK17 if exist "%%~E\release" (
          findstr /c:"JAVA_VERSION=.17" "%%~E\release" >nul 2>&1
          if not errorlevel 1 if exist "%%~E\bin\javac.exe" set "JDK17=%%~E"
        )
      )
    )
  )
)
rem the .jdks folder itself can be a JDK home (C:\Users\Lin\.jdks\bin\javac.exe), not only a parent of one
if not defined JDK17 if exist "%USERPROFILE%\.jdks\bin\javac.exe" (
  findstr /c:"JAVA_VERSION=.17" "%USERPROFILE%\.jdks\release" >nul 2>&1
  if not errorlevel 1 set "JDK17=%USERPROFILE%\.jdks"
)
if not defined JDK17 if defined JAVA_HOME if exist "%JAVA_HOME%\bin\javac.exe" (
  findstr /c:"JAVA_VERSION=.17" "%JAVA_HOME%\release" >nul 2>&1
  if not errorlevel 1 set "JDK17=%JAVA_HOME%"
)
>>"%LOG%" echo JDK17=%JDK17%
if not defined JDK17 (
  >>"%LOG%" echo [FAIL] JDK 17 not found. Edit the JDK17 line in this bat and run again.
  echo JDK 17 not found - see %LOG%
  pause
  exit /b 1
)
set "JAVA_HOME=%JDK17%"
set "PATH=%JAVA_HOME%\bin;%PATH%"
>>"%LOG%" 2>&1 "%JAVA_HOME%\bin\java" -version

call :step "git status --short" git status --short
call :step "git log -1 --oneline" git log -1 --oneline
call :step "git diff --stat" git diff --stat

call :step "docker compose up -d db" docker compose up -d db
if errorlevel 1 set "FAILED=1"

pushd "%ROOT%\src\backend"
call :step "backend tests: mvnw -B -ntp test -DexcludedGroups=real-model" cmd /c ".\mvnw.cmd -B -ntp test -DexcludedGroups=real-model"
if errorlevel 1 set "FAILED=1"
popd

pushd "%ROOT%\src\frontend"
call :step "npm ci" cmd /c "npm ci"
if errorlevel 1 set "FAILED=1"
call :step "npm run build" cmd /c "npm run build"
if errorlevel 1 set "FAILED=1"
call :step "npm test -- --run" cmd /c "npm test -- --run"
if errorlevel 1 set "FAILED=1"
popd

if "%FAILED%"=="1" goto :failed

call :step "docker compose up -d --build" docker compose up -d --build
if errorlevel 1 set "FAILED=1"
call :step "docker compose ps" docker compose ps
if errorlevel 1 set "FAILED=1"
call :step "git status --short (after)" git status --short

if "%FAILED%"=="1" goto :failed

>>"%LOG%" echo.
>>"%LOG%" echo ==== RESULT: ALL PASSED %DATE% %TIME% ====
echo.
echo ALL PASSED - log saved to %LOG%
pause
exit /b 0

:failed
>>"%LOG%" echo.
>>"%LOG%" echo ==== RESULT: FAILED %DATE% %TIME% ====
echo.
echo FAILED - log saved to %LOG%
pause
exit /b 1

rem ---- helper: append one step's output to the log, return its exit code ----
:step
set "STEP_LABEL=%~1"
>>"%LOG%" echo.
>>"%LOG%" echo ---- STEP: %STEP_LABEL% ----
>>"%LOG%" echo ^> %2 %3 %4 %5 %6 %7 %8 %9
%2 %3 %4 %5 %6 %7 %8 %9 >>"%LOG%" 2>&1
set "RC=%ERRORLEVEL%"
>>"%LOG%" echo ---- exit=%RC% ----
exit /b %RC%