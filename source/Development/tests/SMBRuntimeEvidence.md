# Evidência SMB Runtime 0.2.14: B42.19

## Intenção SMB

O SMB Runtime é a ponte Java first-party e reversível para integrações profundas
dos mods SMB na Project Zomboid B42.19. Ele hospeda somente módulos fechados,
compilados e homologados pelo projeto, incluindo o compositor corporal e o
Studio do SMB Tattoo. Não é um loader geral e não descobre nem executa JARs de
addons da comunidade.

## Comportamento observado

No cliente, o Runtime mantém o compositor, o preview de criação e a cena 3D já
homologados. No servidor dedicado, ele valida o JAR B42.19 e instrumenta somente
`LuaManager$Exposer`: renderer, Studio e módulos visuais permanecem ausentes. A
ponte dedicada expõe apenas a resolução de entidades tatuáveis e a identidade
do cadáver que define sua encarnação. Cadáveres são encontrados no registro
`ObjectIDType.DeadBody`; zumbis reanimados, em `ServerMap.zombieMap`.

## Fonte Vanilla

O alvo homologado é `projectzomboid.jar` B42.19.0 SHA-256
`901A12E3E2E4F3DE841C17D9A30D0E2FE97115D390E8AF577FDCDCB98C5D7D76`.
Classes e métodos instrumentados são fechados por hash; jogo ou classe
desconhecida falha fechado e mantém o comportamento Vanilla. A auditoria inclui
o compositor corporal, `HumanVisual`, a cópia privada do `UI3DModel`, cena do
Studio e o caminho dedicado sem UI.

## Decisão autoral

O agente 0.2.10 contém registro first-party fechado, ASM relocada e allowlists de
classes/globals. O Studio module 0.2.0 está embutido por hash, contém 128 classes
e expõe exatamente 24 operações Lua para capacidades, importação, identidade,
cena/perfil, surface pick, transferência de âncora, bake, preview, exportação,
inspeção e cleanup. Caminhos de arquivo não atravessam a fronteira Lua: Java
possui o picker, cache content-addressed, tokens, quotas e publicação
transacional.

Instalação é explícita pelo `Install-SMBRuntime.ps1`: `Audit` e `Status` não
mutam, `Install` registra os argumentos controlados e `Uninstall` restaura o
launcher. Os alvos `Client` e `Dedicated` são independentes; o primeiro opera
`ProjectZomboid64.json`, e o segundo opera `ProjectZomboidServer.bat` com modo
dedicado forçado. A ferramenta recusa jogo em execução, hash desconhecido,
sidecar divergente, superfície de classes indevida e outro javaagent sem
aceite explícito.

## Configuração e microcopy

O Runtime não cria Sandbox, ModOptions ou UI própria. Sua configuração é a
ativação local reversível do agente antes de abrir o jogo. A interface do Studio
e toda microcopy EN/PTBR pertencem ao SMB Tattoo; addons da comunidade usam Lua
declarativo/data-only e nunca recebem uma API Java arbitrária.

## Matriz de runtime

| Ambiente | Resultado | Evidência |
| --- | --- | --- |
| Cliente solo | módulos homologados carregam com hash exato | static gate, agent smoke e probes |
| Criação de personagem | binding é copiado somente ao visual privado | character-creation hook pinado |
| Host/cliente MP | estado de tatuagem continua autoritativo no SMB Tattoo | network harness T05 |
| Servidor dedicado | três funções de identidade; Studio/UI/renderer ausentes | Exposer-only agent smoke, registry probe e installer dedicated fixture |
| Dois clientes locais | cache do Studio falha fechado quando ocupado | cache-session contract |
| Desinstalação cliente/dedicado | launcher correspondente retorna aos bytes anteriores | quatro installer rollback fixtures |

## Prova

`Build-SMBRuntime.ps1` valida metadata, build reproduzível, manifesto,
allowlists, hashes, bytecode, instalação seca, rollback, compositor, preview de
criação, módulos TreeScale/Tattoo, Studio e a ponte dedicada isolada. O JAR
distribuído, candidato e reprodução são byte-idênticos, SHA-256
`5BD27F1B41096033FFD7D79F21ED9C99BF4086C01CD74586F9066FF3CE655260`.
O Studio module pinado tem SHA-256
`05D1C63F19C3DE7CDD1CE600229187FE0C726EC3F40467755B5B24677B95016F`.
O core oficial usa o manifesto assinado de sequência 15, SHA-256
`88BF3CBED6907E885A342D6C794894859B30239DA658E8F02EA1C8DA2268C233`;
o arquivo `core-manifest.sig` tem SHA-256
`02454E333A80FA1B06386114CD03C0B4BD69066B5182699A0A868DA93A1DD7A0`,
e o material Ed25519 decodificado tem SHA-256
`7661CC4F0EA47463ACE8770C7C98F3511A22DE96B13BB11C5E162910EC31A1C5`.
O bootstrap com a
chave pública oficial embutida tem SHA-256
`CCC0EB2861900795E9A8C9CCA3471884D4076CB9BF663AFB538D1ACA1029B7F4`.

O probe comportamental cria entidades reais nos registros Vanilla e confirma
resolução exata para os IDs negativos `-32768` e `-2`. Também confirma que
`-1`, frações, valores fora do short, zumbis comuns e encarnações pendentes
retornam `nil`. A superfície dedicada contém somente
`smbRuntimeResolveTattooEntity`,
`smbRuntimeGetTattooEntityIncarnation` e
`smbRuntimeRestoreTattooEntityIncarnation`. A superfície completa também expõe
a restauração para listen host, mas falha fechada enquanto o servidor Vanilla
não estiver ativo.

Os probes do Studio aprovam importação PNG limitada, normalização RGBA,
projeção nos quatro perfis, atlas mestre e runtime 1024, preview, descarte,
rollback e exportação transacional. O addon fresco exportado passou pelo
Kahlua real B42.19 e pelo catálogo do SMB Tattoo.

A correção 0.2.10 separa o ciclo de vida da imagem-fonte do ciclo dos bakes
concluídos. Liberar a imagem importada para iniciar outra tatuagem não apaga
mais os tokens já assados; somente `releaseBake()` ou o fechamento terminal
descartam esses artefatos. Probes no JRE do jogo e no JDK de build confirmam
essa propriedade e a exportação em lote com posicionamentos independentes nos
quatro corpos.

## Smoke visual

No cliente B42.19.0, o operador observou o binding corporal real do SMB Tattoo,
ordem visual com sangue/machucados/bandagem/roupa, 25 rebuilds, save/reload,
rollback e preservação no cadáver/zumbi. Também abriu e manipulou a cena nativa
do Studio em Opções, aprovou importação, preview em alta resolução, quatro
perfis, exportação e o fluxo visual final. Em multiplayer dedicado, clientes
reais observaram a tatuagem em outros jogadores e em zumbis reanimados, inclusive
após novo personagem e reinício. A combinação final usa o agente 0.2.10 e o
Studio module 0.2.0 pinados pelos hashes desta evidência.

O E2E humano corretivo criou três tatuagens na mesma sessão e exportou um único
pack verificado com 21 arquivos, 12 texturas de perfil e um registro Lua. O
Studio resolveu a Workshop a partir do cache ativo do jogo: o launcher
descartável escreveu em seu sandbox, enquanto uma execução normal usa a
Workshop do próprio usuário, sem caminho absoluto ou nome de usuário embutido.

## Smoke de configuração

Não há Sandbox. `Audit` e `Status` são as leituras seguras; `Install` e
`Uninstall` são mudanças explícitas e reversíveis. O instalador valida B42.19,
hash do agente, estado do processo, argumentos existentes e backup antes de
qualquer gravação. O static gate exercita instalação e restauração em quatro
fixtures: árvore-fonte e payload distribuído, cada um como cliente e dedicado.
Em todos, remove agente, sidecar e JAR do jogo antes do `Uninstall` e ainda
exige restauração byte a byte. O `Audit` real dos dois launchers permanece
somente leitura.

## Smoke de tradução

O Runtime não apresenta controles nem strings ao jogador, portanto não possui
catálogo de tradução próprio. A microcopy visível de seus consumidores é
responsabilidade desses mods; o SMB Tattoo cobre EN e PTBR com 197 chaves em
paridade. Metadata do Runtime permanece legível em PTBR e sem texto técnico
enganoso sobre compatibilidade.

## Higiene do pacote

O artefato distribuído contém somente classes explicitamente permitidas;
probes, ferramentas de build e classes com `main` ficam fora do JAR. ASM usa o
namespace privado `com.simbaproduz.smbruntime.internal.asm`. A ponte dedicada
não descobre JARs, não carrega addons Java e não instala os módulos Studio ou
TreeScale. A licença BSD exata de ASM acompanha o payload em
`LICENSES/ASM-BSD-3-Clause.txt`. Addons de tatuagem continuam declarativos e
data-only.

## Riscos remanescentes

### Refresh restrito do atlas de cadáver 0.2.14, 2026-07-23

O reteste humano em multiplayer distinguiu dois caminhos visuais para o mesmo
cadáver tatuado: ao carregar o corpo, o modelo 3D completo exibia a tatuagem;
solto no chão, o corpo usava uma representação menor e mantinha a textura
anterior ao vínculo. A fonte Vanilla B42.19 confirmou que o corpo no chão usa
`DeadBodyAtlas.BodyTexture` e pode ser incorporado ao cache
`FBORenderChunk`. Nesse modo, `IsoDeadBody.invalidateCorpse()` invalida o
chunk, mas não limpa o campo privado `atlasTex`; o chunk podia, portanto, ser
reconstruído com a miniatura obsoleta.

O Runtime 0.2.14 expõe `smbRuntimeRefreshDeadBodyAtlas`, uma ponte fechada que
aceita somente `IsoDeadBody` com `HumanVisual` já vinculado, limpa uma única
referência `atlasTex` por reflexão cacheada e chama a invalidação Vanilla do
cadáver. Corpos sem vínculo falham fechados e não sofrem mutação. O SMB Tattoo
invoca a ponte apenas no passe diferido e limitado que já existia após o spawn;
não há polling, busca global, custo por quadro ou alteração em cadáveres
comuns.

O binding probe provou limpeza, idempotência e efeito zero em cadáver sem
vínculo. O renderer test provou a limpeza do atlas, a invalidação do chunk e o
fallback limitado para um Runtime anterior. O candidato reproduzível foi
assinado como sequência 19, versão 0.2.14, com core SHA-256
`BAAFE3432FCD0F7A263A32263D27B29FAF9D6ABCFD60A3A4635A91A59F6C7F4D`.
A verificação independente carregou o core assinado pelo bootstrap e o gate
estático aprovou 40 de 40 contratos. A suíte da cerimônia de assinatura também
passou sem criar chave real, instalar Runtime ou publicar na Steam.

A B42.19 é o único alvo homologado. B42.20, novo hash do JAR ou drift de classe
falha fechado até nova auditoria. A instalação real altera o launcher e por isso
continua uma ação local explícita, nunca executada por simples ativação do mod.
Lua co-carregado não é sandbox de segurança, e o lock do cache impede duas
sessões locais simultâneas de autoria. A versão local pronta ainda não foi publicada na Steam ou
VPS. A busca de cadáver é linear apenas sobre cadáveres carregados e deve ser
invocada na thread do jogo; falhas retornam `nil`. O smoke humano final da ponte
multiplayer cobre reconexão e reinício; os contratos automatizados dedicados
foram repetidos na sequência 19. A correção 0.2.14 fica restrita ao cliente,
atua somente em cadáver já vinculado e não amplia a superfície dedicada. O
smoke humano final ainda deve confirmar a tatuagem no cadáver solto no chão
após atualizar Runtime e Tattoo no cliente e no servidor.
