SMB RUNTIME: HOW TO REMOVE IT FROM A LINUX SERVER
=================================================

SMB Runtime is discontinued. The SMB mods now use ZombieBuddy.
This folder only removes SMB Runtime from the server. Saves are not affected.

1. Stop the server.
2. Run, from this folder:
     bash UNINSTALL.sh.txt --game-root /path/to/server
3. Wait for SMB_RUNTIME_LINUX_UNINSTALL_OK.
4. Remove SMB_Runtime from Mods= and 3771291698 from WorkshopItems= in the
   server settings.

UNINSTALL.sh.txt puts back the ProjectZomboid64.json backup kept by the setup.
If that file changed after the setup (for example, a game update), it refuses
and changes nothing. Then stop the server and delete by hand only these three
lines from "vmArgs" in ProjectZomboid64.json:
  -javaagent:.../SMB Runtime/bootstrap/SMB_Runtime-bootstrap.jar
  -Dsmb.runtime.mode=server
  -Dsmb.runtime.gameJar=...

Remove-SMBRuntime.sh.txt is the program UNINSTALL.sh.txt runs. You do not need
to open it. The files end in .txt because the Steam Workshop only accepts that
extension; run them with bash and do not rename them.


SMB RUNTIME: COMO REMOVER DE UM SERVIDOR LINUX
==============================================

O SMB Runtime foi descontinuado. Os mods SMB agora usam o ZombieBuddy.
Esta pasta so tira o SMB Runtime do servidor. Os saves nao sao afetados.

1. Pare o servidor.
2. Rode, de dentro desta pasta:
     bash UNINSTALL.sh.txt --game-root /caminho/do/servidor
3. Espere aparecer SMB_RUNTIME_LINUX_UNINSTALL_OK.
4. Tire SMB_Runtime de Mods= e 3771291698 de WorkshopItems= na configuracao do
   servidor.

O UNINSTALL.sh.txt devolve a copia de seguranca do ProjectZomboid64.json que a
instalacao guardou. Se esse arquivo mudou depois da instalacao (por exemplo, numa
atualizacao do jogo), ele recusa e nao muda nada. Nesse caso, pare o servidor e
apague na mao so estas tres linhas de "vmArgs" no ProjectZomboid64.json:
  -javaagent:.../SMB Runtime/bootstrap/SMB_Runtime-bootstrap.jar
  -Dsmb.runtime.mode=server
  -Dsmb.runtime.gameJar=...

O Remove-SMBRuntime.sh.txt e o programa que o UNINSTALL.sh.txt usa por dentro. Voce
nao precisa abrir esse arquivo. Os arquivos terminam em .txt porque a Oficina da
Steam so aceita essa extensao; rode com bash e nao renomeie.
