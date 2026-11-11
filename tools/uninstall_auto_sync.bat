@echo off
rem Tat tu dong dong bo GitHub.
del "%APPDATA%\Microsoft\Windows\Start Menu\Programs\Startup\KiKiAutoSync.vbs" 2>nul
powershell.exe -NoProfile -Command "Get-CimInstance Win32_Process -Filter \"Name='powershell.exe'\" | Where-Object { $_.CommandLine -like '*auto_sync.ps1*' } | ForEach-Object { Stop-Process -Id $_.ProcessId -Force }"
echo Da tat tu dong dong bo.
timeout /t 5
