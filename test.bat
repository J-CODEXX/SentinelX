@echo off
setlocal
echo ================================================================================
echo           CYBERSENTINEL SOC PLATFORM -- END-TO-END ACCEPTANCE TEST
echo ================================================================================
echo.

call build.bat
if %errorlevel% neq 0 exit /b 1

echo.
echo [TESTING] Running SOC Workflows Automated Verification...
java -cp "bin;lib\*" com.cybersentinel.test.SystemVerificationTest
set TEST_EXIT=%errorlevel%

echo.
if %TEST_EXIT% neq 0 (
    echo [FAILED] Verification exited with code %TEST_EXIT%.
) else (
    echo [PASSED] Verification exited with code 0.
)

if "%~1" neq "--no-pause" pause
exit /b %TEST_EXIT%
