@echo off
setlocal EnableExtensions DisableDelayedExpansion
set "SMB_RUNTIME_EXIT=2"
set "SMB_RUNTIME_VERSION="
set "SMB_RUNTIME_MODINFO=%~dp0..\..\42\mod.info"
if not exist "%SMB_RUNTIME_MODINFO%" (
    set "SMB_RUNTIME_MODINFO=%~dp0..\Contents\mods\SMB_Runtime\42\mod.info"
)
if exist "%SMB_RUNTIME_MODINFO%" (
    for /f "usebackq tokens=1,* delims==" %%A in ("%SMB_RUNTIME_MODINFO%") do (
        if /i "%%A"=="version" set "SMB_RUNTIME_VERSION=%%B"
    )
)
if not defined SMB_RUNTIME_VERSION (
    title SMB Runtime Setup - Version Error
    echo.
    echo [ERROR] Package version could not be verified. Do not install this copy.
    echo [ERRO] A versao do pacote nao pode ser verificada. Nao instale esta copia.
    echo What to do: run INSTALL.cmd from the Tools\Windows folder inside the SMB Runtime mod that Steam downloaded, not from a copy. The Open setup folder button on the game main menu opens it. If it still fails, unsubscribe and subscribe again to SMB Runtime.
    echo O que fazer: rode o INSTALL.cmd da pasta Tools\Windows dentro do mod SMB Runtime que a Steam baixou, nao de uma copia. O botao Abrir a pasta do instalador, no menu principal do jogo, abre essa pasta. Se continuar, cancele a inscricao e inscreva-se de novo no SMB Runtime.
    goto :finish
)
title SMB Runtime %SMB_RUNTIME_VERSION% Setup

set "SMB_RUNTIME_SCRIPT=%~dp0Install-SMBRuntime.ps1"
if not exist "%SMB_RUNTIME_SCRIPT%" (
    echo.
    echo [ERROR] Install-SMBRuntime.ps1 was not found beside this file.
    echo [ERRO] Install-SMBRuntime.ps1 nao foi encontrado nesta pasta.
    echo What to do: run INSTALL.cmd from the Tools\Windows folder inside the SMB Runtime mod that Steam downloaded, not from a copy. If the file is missing there too, unsubscribe and subscribe again to SMB Runtime.
    echo O que fazer: rode o INSTALL.cmd da pasta Tools\Windows dentro do mod SMB Runtime que a Steam baixou, nao de uma copia. Se o arquivo faltar la tambem, cancele a inscricao e inscreva-se de novo no SMB Runtime.
    set "SMB_RUNTIME_EXIT=2"
    goto :finish
)

echo.
echo ============================================================
echo   SMB Runtime %SMB_RUNTIME_VERSION%
echo   Install or Repair / Instalar ou Reparar
echo ============================================================
echo   Package version / Versao do pacote: %SMB_RUNTIME_VERSION%
echo   Close Project Zomboid before continuing.
echo   Feche o Project Zomboid antes de continuar.
echo.
echo Every installation includes the small SMB Runtime bridge, needed since Project Zomboid 42.22.2 signs the game files.
echo Toda instalacao inclui a pequena ponte do SMB Runtime, necessaria desde que o Project Zomboid 42.22.2 assina os arquivos do jogo.
echo.

set "SMB_RUNTIME_LOG=%TEMP%\SMB_Runtime-install-last.log"
echo Checking the game and signed Runtime...
echo Verificando o jogo e o Runtime assinado...
echo Updating the official startup configuration...
echo Atualizando a configuracao oficial de inicializacao...
echo.

powershell.exe -NoLogo -NoProfile -ExecutionPolicy Bypass -File "%SMB_RUNTIME_SCRIPT%" -Action Repair %* > "%SMB_RUNTIME_LOG%" 2>&1
set "SMB_RUNTIME_EXIT=%ERRORLEVEL%"

echo.
if "%SMB_RUNTIME_EXIT%"=="0" (
    echo [OK] SMB Runtime %SMB_RUNTIME_VERSION% is ready.
    echo [OK] SMB Runtime %SMB_RUNTIME_VERSION% esta pronto.
    call :zombiebuddy
    echo Open Project Zomboid normally through Steam.
    echo Abra o Project Zomboid normalmente pela Steam.
) else (
    echo [ERROR] SMB Runtime %SMB_RUNTIME_VERSION% could not be enabled.
    echo [ERRO] Nao foi possivel ativar o SMB Runtime %SMB_RUNTIME_VERSION%.
    echo.
    call :explain
    echo.
    echo Technical details / Detalhes tecnicos:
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

:zombiebuddy
findstr /R /C:"zombieBuddyPresent.: *true" "%SMB_RUNTIME_LOG%" >nul 2>&1 && (
    echo [OK] ZombieBuddy was found and stays as it is. SMB Runtime and ZombieBuddy work together, nothing else to do.
    echo [OK] O ZombieBuddy foi encontrado e fica como esta. O SMB Runtime e o ZombieBuddy funcionam juntos, nao precisa fazer mais nada.
)
exit /b 0

:explain
findstr /C:"Close Project Zomboid before" "%SMB_RUNTIME_LOG%" >nul 2>&1 && (
    echo What to do: close Project Zomboid and every server window, then run INSTALL.cmd again.
    echo O que fazer: feche o Project Zomboid e qualquer janela de servidor e rode o INSTALL.cmd de novo.
    exit /b 0
)
findstr /C:"ZombieBuddy is installed in this game" /C:"ZombieBuddy is in the server start line" "%SMB_RUNTIME_LOG%" >nul 2>&1 && (
    echo What to do: keep ZombieBuddy and run INSTALL.cmd -Mods3D Off, or for a dedicated server INSTALL.cmd -Target Dedicated -InstrumentBridge Off. The 3D mods option is only for the private SIMBAproduz 3D mods pack, and players who use Viewpoint with ZombieBuddy do not need it. Nothing was changed.
    echo O que fazer: mantenha o ZombieBuddy e rode INSTALL.cmd -Mods3D Off, ou num servidor dedicado INSTALL.cmd -Target Dedicated -InstrumentBridge Off. A opcao dos mods 3D e so do pacote privado de mods 3D da SIMBAproduz, e quem usa o Viewpoint com o ZombieBuddy nao precisa dela. Nada foi alterado.
    exit /b 0
)
findstr /C:"SMB Runtime bridge files in the Workshop package failed verification" "%SMB_RUNTIME_LOG%" >nul 2>&1 && (
    findstr /C:"instrument_dll_missing" /C:"instrument_jar_missing" "%SMB_RUNTIME_LOG%" >nul 2>&1 && (
        echo A required SMB Runtime file is missing. Check Protection History in Windows Security or your antivirus quarantine. If there is a matching detection, report its name, file name and path.
        echo Falta um arquivo obrigatorio do SMB Runtime. Confira o Historico de Protecao da Seguranca do Windows ou a quarentena do antivirus. Se houver uma deteccao correspondente, informe o nome da deteccao, o arquivo e o caminho.
        exit /b 0
    )
    echo A bridge file could not be verified. If your antivirus recorded a detection, report it. Otherwise, resubscribe to SMB Runtime on Steam to download a clean copy, then run INSTALL.cmd again.
    echo Nao foi possivel verificar um arquivo da ponte. Se o antivirus registrou uma deteccao, informe o nome dela. Caso contrario, inscreva-se novamente no SMB Runtime pela Steam para baixar uma copia limpa e rode o INSTALL.cmd.
    exit /b 0
)
findstr /C:"does not support this game JAR" "%SMB_RUNTIME_LOG%" >nul 2>&1 && (
    echo What to do: nothing for now. This Project Zomboid version is not supported by this SMB Runtime yet. Wait for the SMB Runtime update; reinstalling will not help.
    echo O que fazer: por enquanto, nada. Esta versao do Project Zomboid ainda nao e suportada por este SMB Runtime. Aguarde a atualizacao do SMB Runtime; reinstalar nao resolve.
    exit /b 0
)
findstr /C:"Selected game root has no StartServer64.bat" "%SMB_RUNTIME_LOG%" >nul 2>&1 && (
    echo What to do: the folder after -GameRoot is not a Project Zomboid server folder. For the Steam dedicated server, use the folder that has StartServer64.bat, for example INSTALL.cmd -Target Dedicated -GameRoot "D:\SteamLibrary\steamapps\common\Project Zomboid Dedicated Server". Nothing was changed.
    echo O que fazer: a pasta depois de -GameRoot nao e uma pasta de servidor do Project Zomboid. No servidor dedicado da Steam, use a pasta que tem o StartServer64.bat, por exemplo INSTALL.cmd -Target Dedicated -GameRoot "D:\SteamLibrary\steamapps\common\Project Zomboid Dedicated Server". Nada foi alterado.
    exit /b 0
)
findstr /C:"dedicated server root; found=0" "%SMB_RUNTIME_LOG%" >nul 2>&1 && (
    echo What to do: no Project Zomboid server was found. Run INSTALL.cmd -Target Dedicated -GameRoot "D:\SteamLibrary\steamapps\common\Project Zomboid Dedicated Server" with your own server folder, the one that has StartServer64.bat.
    echo O que fazer: nenhum servidor do Project Zomboid foi encontrado. Rode INSTALL.cmd -Target Dedicated -GameRoot "D:\SteamLibrary\steamapps\common\Project Zomboid Dedicated Server" com a pasta do seu servidor, a que tem o StartServer64.bat.
    exit /b 0
)
findstr /C:"requires exactly one Project Zomboid dedicated server root" "%SMB_RUNTIME_LOG%" >nul 2>&1 && (
    echo What to do: more than one Project Zomboid server folder was found. Run INSTALL.cmd -Target Dedicated -GameRoot followed by the server folder you start.
    echo O que fazer: foi encontrada mais de uma pasta de servidor do Project Zomboid. Rode INSTALL.cmd -Target Dedicated -GameRoot seguido da pasta do servidor que voce inicia.
    exit /b 0
)
findstr /C:"Project Zomboid root; found=0" "%SMB_RUNTIME_LOG%" >nul 2>&1 && (
    echo What to do: Project Zomboid was not found. Run INSTALL.cmd -GameRoot "D:\SteamLibrary\steamapps\common\ProjectZomboid" with your own game folder.
    echo O que fazer: o Project Zomboid nao foi encontrado. Rode INSTALL.cmd -GameRoot "D:\SteamLibrary\steamapps\common\ProjectZomboid" com a pasta do seu jogo.
    exit /b 0
)
findstr /C:"requires exactly one Project Zomboid root" "%SMB_RUNTIME_LOG%" >nul 2>&1 && (
    echo What to do: more than one Project Zomboid installation was found. Run INSTALL.cmd -GameRoot followed by the game folder you play with.
    echo O que fazer: foi encontrada mais de uma instalacao do Project Zomboid. Rode INSTALL.cmd -GameRoot seguido da pasta do jogo que voce usa.
    exit /b 0
)
findstr /C:"inside the game or server folder it would change" "%SMB_RUNTIME_LOG%" >nul 2>&1 && (
    echo What to do: this INSTALL.cmd is the copy inside the server or game folder. In the technical details below, copy the line after Command to run: and run it in a Command Prompt. It uses the SMB Runtime copy that Steam downloaded for the game. If that line is missing, subscribe to SMB Runtime in Steam on this computer first. Nothing was changed.
    echo O que fazer: este INSTALL.cmd e a copia que fica dentro da pasta do servidor ou do jogo. Nos detalhes tecnicos abaixo, copie o que vem depois de Command to run: e rode num Prompt de Comando. Ele usa a copia do SMB Runtime que a Steam baixou para o jogo. Se essa linha nao aparecer, inscreva-se antes no SMB Runtime pela Steam neste computador. Nada foi alterado.
    exit /b 0
)
findstr /C:"SMB Runtime is already installed for another Project Zomboid folder" "%SMB_RUNTIME_LOG%" >nul 2>&1 && (
    echo What to do: SMB Runtime is still installed in another Project Zomboid folder that still has its start file. In the technical details below, copy the line after Command to run first: and run it in a Command Prompt, then run INSTALL.cmd again. Nothing was changed.
    echo O que fazer: o SMB Runtime ainda esta instalado em outra pasta do Project Zomboid que ainda tem o arquivo de inicio. Nos detalhes tecnicos abaixo, copie o que vem depois de Command to run first: e rode num Prompt de Comando, depois rode o INSTALL.cmd de novo. Nada foi alterado.
    exit /b 0
)
findstr /C:"StateRoot must remain outside" "%SMB_RUNTIME_LOG%" >nul 2>&1 && (
    echo What to do: run INSTALL.cmd again without -StateRoot. The technical details below name the two folders that overlap. Nothing was changed.
    echo O que fazer: rode o INSTALL.cmd de novo sem o -StateRoot. Os detalhes tecnicos abaixo mostram as duas pastas que se sobrepoem. Nada foi alterado.
    exit /b 0
)
findstr /C:"Signed Runtime bundle preflight failed" "%SMB_RUNTIME_LOG%" >nul 2>&1 && (
    echo What to do: the SMB Runtime files are incomplete or mixed. In Steam, unsubscribe and subscribe to SMB Runtime again, then run INSTALL.cmd.
    echo O que fazer: os arquivos do SMB Runtime estao incompletos ou misturados. Na Steam, cancele a inscricao e inscreva-se de novo no SMB Runtime, depois rode o INSTALL.cmd.
    exit /b 0
)
findstr /C:"failed the authoritative Ed25519" "%SMB_RUNTIME_LOG%" >nul 2>&1 && (
    echo What to do: the SMB Runtime files did not pass verification. In Steam, unsubscribe and subscribe to SMB Runtime again, then run INSTALL.cmd.
    echo O que fazer: os arquivos do SMB Runtime nao passaram na verificacao. Na Steam, cancele a inscricao e inscreva-se de novo no SMB Runtime, depois rode o INSTALL.cmd.
    exit /b 0
)
findstr /C:"Another SMB Runtime setup transaction is active" "%SMB_RUNTIME_LOG%" >nul 2>&1 && (
    echo What to do: another SMB Runtime setup is still running. Wait for it to finish and try again.
    echo O que fazer: outra configuracao do SMB Runtime ainda esta rodando. Espere terminar e tente de novo.
    exit /b 0
)
findstr /C:"Project Zomboid launcher cannot read" "%SMB_RUNTIME_LOG%" >nul 2>&1 && (
    findstr /C:"move the Steam library" "%SMB_RUNTIME_LOG%" >nul 2>&1 && (
        echo What to do: the Project Zomboid folder has a letter with an accent or from another alphabet, and the game cannot start SMB Runtime from there. In Steam, Settings, Storage, move Project Zomboid to a library folder without those letters, then run INSTALL.cmd again. Nothing was changed.
        echo O que fazer: a pasta do Project Zomboid tem letra com acento ou de outro alfabeto, e o jogo nao consegue iniciar o SMB Runtime dali. Na Steam, em Configuracoes, Armazenamento, mova o Project Zomboid para uma biblioteca numa pasta sem essas letras e rode o INSTALL.cmd de novo. Nada foi alterado.
        exit /b 0
    )
    echo What to do: send the diagnostic log below to SIMBAproduz on the SMB Runtime Workshop page. Nothing was changed.
    echo O que fazer: envie o log de diagnostico abaixo para a SIMBAproduz na pagina do SMB Runtime na Oficina. Nada foi alterado.
    exit /b 0
)
findstr /C:"belongs to another Windows account" "%SMB_RUNTIME_LOG%" >nul 2>&1 && (
    echo What to do: another Windows account created the SMB Runtime startup folder named in the technical details below. Delete that folder in C:\ProgramData as an administrator, then run INSTALL.cmd again. Nothing was changed.
    echo O que fazer: outra conta do Windows criou a pasta de inicio do SMB Runtime citada nos detalhes tecnicos abaixo. Apague essa pasta em C:\ProgramData como administrador e rode o INSTALL.cmd de novo. Nada foi alterado.
    exit /b 0
)
echo What to do: send the diagnostic log below to SIMBAproduz on the SMB Runtime Workshop page.
echo O que fazer: envie o log de diagnostico abaixo para a SIMBAproduz na pagina do SMB Runtime na Oficina.
exit /b 0
