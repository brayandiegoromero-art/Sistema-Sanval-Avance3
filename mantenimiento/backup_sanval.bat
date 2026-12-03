@echo off
setlocal
REM Ejecuta el script PowerShell de respaldo de SanvalDB propagando argumentos y código de salida.
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0backup_sanval.ps1" %*
exit /b %ERRORLEVEL%
