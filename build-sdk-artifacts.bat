@echo off
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0build-sdk-artifacts.ps1" %*
exit /b %ERRORLEVEL%
