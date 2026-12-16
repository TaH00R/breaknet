@echo off
where java >nul 2>nul
if errorlevel 1 (
    echo breaknet requires java 21 or newer 1>&2
    exit /b 127
)
java -jar "%~dp0breaknet.jar" %*
exit /b %ERRORLEVEL%
