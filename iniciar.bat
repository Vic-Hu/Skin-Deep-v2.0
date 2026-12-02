@echo off
title Iniciar Minecraft (Mod)
cd /d "%~dp0"
echo Iniciando o jogo... aguarde, a primeira vez pode demorar.
call gradlew.bat runClient
if errorlevel 1 (
    echo.
    echo Ocorreu um erro ao iniciar o jogo.
)
pause
