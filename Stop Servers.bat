@echo off
rem Stops any Idle Scape game server (normal or test) that is still running in the background.
powershell -NoProfile -Command "Get-CimInstance Win32_Process | Where-Object { ($_.Name -match 'java') -and ($_.CommandLine -match 'server\.jar|server-1\.0\.0') } | ForEach-Object { Stop-Process -Id $_.ProcessId -Force; 'stopped ' + $_.ProcessId }"
pause
