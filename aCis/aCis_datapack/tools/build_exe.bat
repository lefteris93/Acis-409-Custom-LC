@echo off
echo ============================================
echo  aCis Datapack Editor -- .exe builder
echo ============================================
echo.

where python >nul 2>&1
if errorlevel 1 (
    echo ERROR: Python is not installed or not on PATH.
    echo Install Python 3.8+ from https://www.python.org/downloads/
    pause
    exit /b 1
)

echo Installing / upgrading PyInstaller...
pip install --quiet --upgrade pyinstaller
if errorlevel 1 (
    echo ERROR: pip install pyinstaller failed.
    pause
    exit /b 1
)

echo.
echo Building standalone .exe (this may take 30-60 seconds)...
pyinstaller ^
    --onefile ^
    --windowed ^
    --name AcisDatapackEditor ^
    --distpath dist ^
    --workpath build_tmp ^
    --specpath build_tmp ^
    datapack_editor_gui.py

if errorlevel 1 (
    echo.
    echo ERROR: PyInstaller build failed. See output above.
    pause
    exit /b 1
)

echo.
echo ============================================
echo  SUCCESS!
echo  Find your .exe at:
echo    dist\AcisDatapackEditor.exe
echo ============================================
echo.
echo You can copy AcisDatapackEditor.exe anywhere on this PC
echo and run it without needing Python installed.
echo.
pause
