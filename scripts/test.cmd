@echo off
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0test-in-ascii.ps1" %*
exit /b %ERRORLEVEL%
