@echo off
setlocal EnableExtensions DisableDelayedExpansion
title SMB Runtime Removal

set "SMB_RUNTIME_SCRIPT=%~dp0Remove-SMBRuntime.ps1"
if not exist "%SMB_RUNTIME_SCRIPT%" (
    echo.
    echo [ERROR] Remove-SMBRuntime.ps1 was not found beside this file.
    echo [ERRO] Remove-SMBRuntime.ps1 nao foi encontrado nesta pasta.
    echo What to do: run UNINSTALL.cmd from the Tools\Windows folder of the whole SMB Runtime mod folder, with Remove-SMBRuntime.ps1 beside it.
    echo O que fazer: rode o UNINSTALL.cmd da pasta Tools\Windows da pasta inteira do mod SMB Runtime, com o Remove-SMBRuntime.ps1 ao lado.
    set "SMB_RUNTIME_EXIT=2"
    goto :finish
)

echo.
echo ============================================================
echo   SMB Runtime - Remove / Remover
echo ============================================================
echo   Close Project Zomboid before continuing.
echo   Feche o Project Zomboid antes de continuar.
echo.

set "SMB_RUNTIME_LOG=%TEMP%\SMB_Runtime-uninstall-last.log"
echo Checking the current installation...
echo Verificando a instalacao atual...
echo Restoring the verified previous configuration...
echo Restaurando a configuracao anterior verificada...
echo.

powershell.exe -NoLogo -NoProfile -ExecutionPolicy Bypass -File "%SMB_RUNTIME_SCRIPT%" -Action Uninstall %* > "%SMB_RUNTIME_LOG%" 2>&1
set "SMB_RUNTIME_EXIT=%ERRORLEVEL%"

echo.
if "%SMB_RUNTIME_EXIT%"=="0" (
    echo [OK] SMB Runtime was removed from the official launcher configuration.
    echo [OK] SMB Runtime foi removido da configuracao do inicializador oficial.
) else (
    echo [ERROR] SMB Runtime could not be removed. Technical details follow.
    echo [ERRO] Nao foi possivel remover o SMB Runtime. Os detalhes tecnicos aparecem abaixo.
    echo.
    type "%SMB_RUNTIME_LOG%"
    echo.
    echo Diagnostic log / Log de diagnostico:
    echo %SMB_RUNTIME_LOG%
)

:finish
if not "%SMB_RUNTIME_NONINTERACTIVE%"=="1" (
    echo.
    pause
)
exit /b %SMB_RUNTIME_EXIT%
