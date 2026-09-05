@echo off
echo ===================================================
echo building StemSplit Standalone Windows Executable
echo ===================================================
echo.

:: Clean previous builds
if exist build rmdir /s /q build
if exist dist rmdir /s /q dist

:: Run PyInstaller to compile gui.py into a single EXE
python -m PyInstaller --noconsole --onefile --name="StemSplit" --icon="icon.ico" --clean --collect-all customtkinter --collect-all demucs_onnx --collect-all sounddevice --collect-all soundfile --add-data "models;models" --add-data "mixer_ui;mixer_ui" --add-data "icon.png;." --exclude-module torch --exclude-module tensorflow --exclude-module tensorboard --exclude-module ipython --exclude-module pytest --exclude-module matplotlib --hidden-import="pkg_resources.extern" --hidden-import="glass_mixer" gui.py

echo.
echo ===================================================
echo Build completed! Output executable in dist\StemSplit.exe
echo ===================================================
pause
