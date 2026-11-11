@echo off
rem Bat tu dong dong bo GitHub: chay ngay va tu chay moi khi dang nhap Windows.
set "SCRIPT=%~dp0auto_sync.ps1"
set "STARTUP=%APPDATA%\Microsoft\Windows\Start Menu\Programs\Startup"
> "%STARTUP%\KiKiAutoSync.vbs" echo CreateObject("WScript.Shell").Run "powershell.exe -NoProfile -WindowStyle Hidden -ExecutionPolicy Bypass -File ""%SCRIPT%""", 0, False
wscript.exe "%STARTUP%\KiKiAutoSync.vbs"
echo Da bat tu dong dong bo len GitHub. Nhat ky: %~dp0auto_sync.log
timeout /t 5
