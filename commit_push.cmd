@echo off
setlocal
chcp 65001 >nul
cd /d "%~dp0"

if exist ".venv\Scripts\python.exe" (
    set "PY_EXE=.venv\Scripts\python.exe"
) else (
    set "PY_EXE=python"
)

if "%~1"=="" (
    "%PY_EXE%" scripts\git_ship.py --quick-commit
    echo.
    pause
) else (
    "%PY_EXE%" scripts\git_ship.py --quick-commit -y -m "%*"
    if errorlevel 1 (
        echo.
        pause
        exit /b 1
    )
)
