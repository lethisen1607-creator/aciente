@echo off
title Build HugoDebrisMiner 1.21.11 JAR (Anti-Xray Netherrack Strip)
echo ==================================================
echo Dang build file mod .JAR cho Minecraft 1.21.11...
echo Yeu cau may da cai JDK 21 va Gradle.
echo ==================================================
gradle build
if %errorlevel% neq 0 (
    echo [LOI] Build that bai! Kiem tra lai JDK 21 hoac Gradle.
    pause
    exit /b %errorlevel%
)
echo.
echo [THANH CONG] File .jar nam tai: build\libs\hugo-debris-miner-1.1.0.jar
pause
