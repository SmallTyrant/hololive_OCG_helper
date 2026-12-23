@echo off
setlocal
cd /d "%~dp0"
if exist ".venv\Scripts\python.exe" (
    ".venv\Scripts\python.exe" tools\card_collector_gui.py %*
) else (
    python tools\card_collector_gui.py %*
)
if errorlevel 1 (
    echo.
    echo Collector failed. Install dependencies with: python -m pip install requests beautifulsoup4
    pause
)
