SMB RUNTIME: HOW TO REMOVE IT
=============================

SMB Runtime is discontinued. The SMB mods now use ZombieBuddy.
This folder only removes SMB Runtime from your game. Your saves are not affected.

1. Close Project Zomboid.
2. Double-click UNINSTALL.cmd (in this folder).
3. Wait for [OK].
4. Unsubscribe from SMB Runtime on Steam.

UNINSTALL.cmd removes only the lines SMB Runtime added to ProjectZomboid64.json.
Everything else in that file stays.

If another mod you use still requires SMB Runtime, run UNINSTALL.cmd anyway and
keep the subscription until that mod is updated.

Remove-SMBRuntime.ps1 is the program UNINSTALL.cmd runs. You do not need to open it.

After [OK], the folder %LOCALAPPDATA%\SIMBAproduz\SMB_Runtime only keeps backup
copies of your old ProjectZomboid64.json. You can delete it. Do not delete it
BEFORE running UNINSTALL.cmd: while the SMB Runtime lines are still in
ProjectZomboid64.json, the game needs that folder to start.

Windows dedicated server: stop the server and run
  UNINSTALL.cmd -Target Dedicated
(add -GameRoot "<server folder>" if it cannot find the server), then remove
SMB_Runtime from Mods= and 3771291698 from WorkshopItems=.
If it says the SMB Runtime copy is inside the server folder (the Workshop item was
downloaded into the server), copy the whole SMB_Runtime folder (the one that holds
this Tools folder) to a folder outside the server and run
Tools\Windows\UNINSTALL.cmd -Target Dedicated -GameRoot "<server folder>" from that
copy.


SMB RUNTIME: COMO REMOVER
=========================

O SMB Runtime foi descontinuado. Os mods SMB agora usam o ZombieBuddy.
Esta pasta so tira o SMB Runtime do seu jogo. Seus saves nao sao afetados.

1. Feche o Project Zomboid.
2. De dois cliques em UNINSTALL.cmd (nesta pasta).
3. Espere aparecer [OK].
4. Cancele a inscricao no SMB Runtime na Steam.

O UNINSTALL.cmd tira do ProjectZomboid64.json so as linhas que o SMB Runtime pos.
Todo o resto do arquivo fica.

Se outro mod que voce usa ainda exige o SMB Runtime, rode o UNINSTALL.cmd mesmo
assim e mantenha a inscricao ate esse mod ser atualizado.

O Remove-SMBRuntime.ps1 e o programa que o UNINSTALL.cmd usa por dentro. Voce nao
precisa abrir esse arquivo.

Depois do [OK], a pasta %LOCALAPPDATA%\SIMBAproduz\SMB_Runtime so guarda copias de
seguranca do seu ProjectZomboid64.json antigo. Pode apagar. Nao apague ANTES de
rodar o UNINSTALL.cmd: enquanto as linhas do SMB Runtime estiverem no
ProjectZomboid64.json, o jogo precisa dessa pasta para abrir.

Servidor dedicado no Windows: pare o servidor e rode
  UNINSTALL.cmd -Target Dedicated
(acrescente -GameRoot "<pasta do servidor>" se ele nao achar o servidor) e depois
tire SMB_Runtime de Mods= e 3771291698 de WorkshopItems=.
Se ele disser que a copia do SMB Runtime esta dentro da pasta do servidor (o item da
Oficina foi baixado dentro do servidor), copie a pasta SMB_Runtime inteira (a que
contem esta pasta Tools) para uma pasta fora do servidor e rode
Tools\Windows\UNINSTALL.cmd -Target Dedicated -GameRoot "<pasta do servidor>" a
partir dessa copia.
