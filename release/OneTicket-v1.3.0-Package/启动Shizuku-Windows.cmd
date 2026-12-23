@echo off
chcp 65001 >nul
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0启动Shizuku-Windows.ps1" %*
echo.
pause
