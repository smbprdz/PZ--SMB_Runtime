# SMB Runtime Setup

Open `INSTALL.html` and choose your environment. The page detects Brazilian
Portuguese automatically; every other language uses English.

- `Windows/` contains the player and Windows dedicated-server setup.
- `Linux/` contains the VPS/dedicated-server setup in Steam-safe `.txt` files.
  Run them with `bash`; do not rename them.

The setup is local, reversible and uses the normal Project Zomboid launcher.
On Windows it also installs a small SMB Runtime bridge next to the Runtime's
startup files: since Project Zomboid 42.22.2 signs its game files, the
Runtime starts through Java's official agent route, and the game's version
text shows agents=1. Close the game or dedicated server before installing,
repairing or removing the Runtime.

Run setup again only when the SMB Runtime notice in the game asks for it, for
example after Steam verifies the game files. SMB Runtime updates from the
Workshop normally load by themselves at the next game start; the update notes
say if one ever needs setup. Updates to SMB Tattoo or another dependent mod
never require setup.

## Community use license

Community use is welcome for players and fully non-monetized servers.
Monetized servers, including donations, VIP, subscriptions, advertising,
sponsorships or any other economic benefit, require prior written authorization
from SIMBAproduz before any use. Read the complete terms in
`../LICENSES/SIMBAproduz-Community-Use-License-1.0.txt`.

---

# Configuracao do SMB Runtime

Abra `INSTALL.html` e escolha o seu ambiente. A pagina detecta Portugues do
Brasil automaticamente; qualquer outro idioma usa Ingles.

- `Windows/` contem a configuracao do jogador e do servidor dedicado Windows.
- `Linux/` contem a configuracao da VPS/servidor dedicado em arquivos `.txt`
  aceitos pela Oficina Steam. Execute-os com `bash`; nao os renomeie.

A configuracao e local, reversivel e usa o inicializador normal do Project
Zomboid. No Windows ela tambem instala uma pequena ponte do SMB Runtime ao
lado dos arquivos de inicializacao do Runtime: como o Project Zomboid 42.22.2
assina os arquivos do jogo, o Runtime entra pelo caminho oficial do Java para
agentes, e o texto da versao do jogo mostra agents=1. Feche o jogo ou o
servidor dedicado antes de instalar, reparar ou remover o Runtime.

Execute a configuracao novamente apenas quando o aviso do SMB Runtime no jogo
pedir, por exemplo depois de a Steam verificar os arquivos do jogo. As
atualizacoes do SMB Runtime pela Oficina normalmente passam a valer sozinhas
na proxima abertura do jogo; as notas da atualizacao avisam se alguma precisar
de configuracao. Atualizacoes do SMB Tattoo ou de outro mod dependente nunca
exigem nova configuracao.

## Licenca de uso comunitario

O uso comunitario e bem-vindo para jogadores e servidores integralmente nao
monetizados. Servidores monetizados, inclusive por doacoes, VIP, assinaturas,
publicidade, patrocinios ou qualquer outro beneficio economico, precisam de
autorizacao previa e escrita da SIMBAproduz antes de qualquer uso. Leia os
termos completos em
`../LICENSES/SIMBAproduz-Community-Use-License-1.0.txt`.
