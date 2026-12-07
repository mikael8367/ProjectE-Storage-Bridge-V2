# ProjectE Storage Bridge

<img src="src/main/resources/projecte-storage-bridge-icon-v2.png" alt="Ícone do ProjectE Storage Bridge" width="192">

Mod de integração entre **ProjectE** e **Simple Storage Network (SSN)** para Minecraft **1.12.2**.

> **Atenção:** faça backup do mundo antes de testar. Build e testes automatizados não substituem testes dentro do Minecraft. Confirme a listagem, retirada de itens e saldo de EMC com as versões indicadas abaixo.

## Guia rápido: como instalar e usar

### 1. Requisitos

Instale estes componentes no Minecraft:

| Componente | Versão de referência |
|---|---|
| Minecraft | 1.12.2 |
| Minecraft Forge | 14.23.5.2860 |
| Java | 8 |
| ProjectE | 1.12.2-PE1.4.1 (CurseForge file ID 2702991) |
| Simple Storage Network | 2.0.1 (CurseForge file ID 8444906) |
| ProjectE Storage Bridge | JAR gerado por este repositório |

O **OptiFine HD U G5 é opcional** e não é dependência do mod.

### 2. Instalar o mod

1. Baixe o JAR do ProjectE Storage Bridge seguindo a seção [Como baixar o JAR pelo GitHub Actions](#como-baixar-o-jar-pelo-github-actions).
2. Abra a pasta `mods` da instalação/perfil do Minecraft 1.12.2.
3. Coloque nela o JAR do ProjectE Storage Bridge.
4. Confira se ProjectE e Simple Storage Network também estão instalados.
5. Inicie o jogo com Forge 1.12.2.

**Servidor dedicado:** coloque o mesmo JAR na pasta `mods` do servidor Forge e na pasta `mods` de cada cliente. Todos devem usar as mesmas versões compatíveis de Minecraft, Forge, ProjectE, SSN e da ponte. Não funciona em servidor Vanilla, Spigot ou Paper sem Forge.

### 3. Fabricar e conectar o cabo verde

A receita é feita na bancada 3×3:

```text
[ Ferro ] [ vazio ] [ Ferro ]
[ Redstone ] [ Corante verde ] [ Redstone ]
[ Ferro ] [ vazio ] [ Ferro ]
```

Ingredientes: **4 barras de ferro, 2 redstones e 1 corante verde** (dye com metadata 2 / cactus green).

Coloque o cabo verde como parte da rede Simple Storage Network, conectando-o aos demais blocos/cabos da SSN. O cabo é um nó de conexão: **não tem inventário, GUI ou tela própria** ao clicar nele.

### 4. Consultar os itens virtuais no terminal SSN

1. Tenha EMC e conhecimento de itens na Mesa de Transmutação do ProjectE.
2. Monte uma rede SSN que contenha pelo menos um cabo verde.
3. Abra um terminal dessa mesma rede.
4. Os itens que o jogador conhece no ProjectE e que têm EMC positivo podem aparecer como **estoque virtual**.

O estoque virtual não é guardado em baús nem ocupa slots físicos da SSN. Ele representa o que o jogador consegue criar com o EMC disponível naquele momento.

- O terminal consulta primeiro os itens físicos da rede.
- Quando o jogador solicita um item, o servidor verifica o EMC disponível e debita apenas a parte fornecida pelo estoque virtual.
- Clique do meio (ou Ctrl) solicita uma unidade.
- Clique direito solicita uma quantidade baseada na metade do estoque combinado disponível, limitada à metade do tamanho máximo da pilha (com mínimo de uma unidade).
- Depois da retirada, a lista é atualizada com o saldo restante.
- Depois que você pega o resultado na bancada, cada espaço vazio da receita tenta ser reposto automaticamente: primeiro com estoque físico da SSN; se faltar, com estoque virtual conhecido do ProjectE, debitando EMC apenas pela unidade virtual entregue. A bancada recalcula o resultado para continuar o craft sem apertar novamente o botão do JEI.
- Ao agachar e clicar em um item do terminal, o pedido tenta trazer uma pilha cheia (até o máximo daquele item, normalmente 64). Se a rede e o EMC não tiverem tudo, só é entregue a quantidade realmente disponível. O clique do meio continua sendo de uma unidade.
- Se a rede não tiver cabo verde, o terminal mantém o comportamento normal da SSN.

**Importante:** a quantidade exibida é uma consulta, não uma reserva. Outro uso de EMC pode alterar o saldo antes da retirada; por isso o servidor valida novamente na hora de entregar o item.

### 5. Converter itens inseridos na SSN em EMC

Em uma rede SSN com cabo verde:

1. Pegue no inventário um item que tenha valor de venda positivo no ProjectE.
2. Insira o item manualmente na interface do terminal SSN usando o cursor ou shift-click.
3. A ponte verifica a operação no servidor.
4. Quando a conversão é aceita, o item é consumido, o conhecimento do item é adicionado permanentemente à Mesa de Transmutação se ainda não existia, e o EMC correspondente é creditado ao jogador que fez a inserção.

A conversão manual não exige que o item fique armazenado fisicamente na rede.

- Itens sem valor de venda positivo no ProjectE seguem o armazenamento físico normal.
- Redes sem cabo verde seguem o comportamento normal da SSN.
- Importações automáticas feitas por máquinas/automação não são convertidas em EMC.
- Se a operação não puder ser concluída, o código tenta reverter as alterações e registra falhas relevantes no log.

### 6. Usar itens da rede na Mesa de Transmutação

Quando a Mesa de Transmutação do ProjectE é aberta ao lado de um cabo conectado à rede:

- itens armazenados na rede com EMC válido podem ser adicionados temporariamente ao conhecimento de transmutação do jogador;
- a interface continua sendo a tela original do ProjectE;
- ao fechar a Mesa, os conhecimentos temporários adicionados por essa conexão são removidos;
- conhecimentos permanentes do jogador não são removidos;
- itens convertidos com sucesso por depósitos manuais permanecem como conhecimento permanente.

## Como funciona por dentro

### Estoque virtual do ProjectE no SSN

A ponte integra os itens conhecidos pelo jogador na Mesa de Transmutação aos resultados dos terminais padrão, rápidos e remotos de uma rede que contenha o cabo verde. Apenas itens conhecidos com EMC positivo são elegíveis.

O saldo não é debitado ao abrir ou atualizar o terminal. A retirada virtual usa `TransmutationInventory.removeEmc` do ProjectE, respeitando as regras nativas de EMC e Klein Stars. Quando há estoque físico e virtual do mesmo item, a SSN é consultada primeiro; a parcela virtual pode completar uma retirada de clique esquerdo, desde que seja a mesma variante de item/NBT.

**Proteção de compatibilidade:** itens que implementam `IItemEmc` (reservatórios de EMC) não entram no estoque virtual nem são convertidos manualmente. O ProjectE pode consultar o EMC armazenado nesses itens por callbacks externos; a ponte os mantém no armazenamento físico para não executar callbacks não auditados. A conversão manual também exige o provider padrão do ProjectE 1.12.2-PE1.4.1; providers substituídos por outros mods seguem o armazenamento físico normal.

### Conversão manual de depósitos

A conversão é processada no servidor. O mod valida o valor de venda e os limites numéricos antes de alterar conhecimento ou saldo, credita o jogador que realizou a inserção e sincroniza o resultado com o cliente. A simulação da SSN informa que a pilha inteira pode ser aceita quando a conversão direta estiver disponível.

**Proteções de integridade:** débitos virtuais são conferidos por fonte, com valor solicitado, retorno e saldo anterior/posterior. A ponte aceita somente o provider padrão auditado do ProjectE e Klein Stars oficiais com metadata, quantidade e saldo dentro dos limites esperados; providers personalizados e itens EMC de terceiros ficam bloqueados na preparação e na limpeza das sessões temporárias de conhecimento. Quando uma entrega precisa ser cancelada, a compensação valida todas as fontes antes de restaurar. Se uma restauração parcial falhar, a ponte tenta reestabelecer o débito original somente nas fontes que a própria compensação confirmou ter restaurado; uma mudança externa em outra fonte interrompe a recuperação e bloqueia a entrega do item. A contagem de reconciliação compara item, metadata, NBT e dados de Forge capabilities, e se recusa a inferir alterações de fontes `IItemEmc` não auditadas. Itens com NBT, EMC próprio ou Forge capabilities não são misturados em pilhas virtuais, nem divididos ao retornar ao inventário. A limpeza da bancada, inclusive o botão X e a troca de receita, confere as quantidades físicas aceitas e devolve somente o restante ao inventário/chão ou o mantém na matriz quando a entrega não pode ser confirmada. O retorno do craft também confere o slot antes de decidir se deve devolver EMC ou o ingrediente, evitando uma segunda cópia quando a matriz já recebeu o item.

**Limitação de atomicidade:** ProjectE e SSN não fornecem uma transação atômica compartilhada. Uma queda abrupta do servidor entre o consumo do item, a gravação do conhecimento e o crédito pode deixar uma operação incompleta. As verificações e compensações síncronas reduzem falhas e evitam sobrescrever saldos alterados por terceiros, mas não tornam o sistema à prova de falhas em caso de encerramento abrupto ou callback externo não auditado. Faça backup e teste em mundo descartável antes de usar em um mundo importante.

### Cabo e propriedade

Cada cabo colocado por um jogador real no servidor grava o UUID de quem o colocou no tile entity. A propriedade não é aceita a partir do NBT do item. Fake players, jogadores ausentes ou dados antigos sem UUID deixam o cabo sem dono. O UUID fica salvo no bloco no mundo, mas não é carregado no item ao quebrar o cabo; ao recolocar, um novo dono é registrado. Cabos antigos não recebem migração automática.

O resolvedor considera as posições informadas pela SSN. Cabo sem dono, donos diferentes, posição descarregada ou erro fazem a resolução retornar nenhum dono. Essa resolução não comprova que a lista de cabos da SSN esteja completa e não autoriza a conversão manual; a conversão verifica separadamente a presença de ao menos um cabo verde e credita o jogador que inseriu o item.

## Como baixar o JAR pelo GitHub Actions

O repositório possui um workflow que compila o mod, executa os testes automatizados e gera o JAR.

1. Abra a página [Actions do repositório](https://github.com/mikael8367/ProjectE-Storage-Bridge-V2/actions).
2. Entre na execução mais recente chamada **Build Forge Mod JAR**.
3. Aguarde o status ficar **Success** (verde). Se ficar **Failure**, o JAR não deve ser considerado pronto; abra a execução e confira os logs.
4. Na página da execução, procure a seção **Artifacts**.
5. Baixe o artifact chamado `ProjectE-Storage-Bridge-Minecraft-1.12.2`.
6. Extraia o arquivo baixado e coloque o JAR em `mods`.

O artifact fica disponível por **30 dias**. O workflow é executado em pushes na `main`, em pull requests direcionados à `main` e também pode ser iniciado manualmente pela opção **Run workflow**. Ele disponibiliza o arquivo como artifact do Actions; **não cria automaticamente uma GitHub Release**.

## Compilar manualmente

Requisitos para compilar: Java 8 e Gradle 5.6.4.

Na raiz do projeto, execute:

```bash
gradle --no-daemon clean test jar
```

O JAR é gerado em `build/libs/`. O workflow usa o mesmo objetivo de build: `gradle --no-daemon clean test jar`.

O projeto usa ForgeGradle 3.x. Os testes automatizados incluem verificações do transformer da SSN, idempotência da transformação e presença das classes/entrada de coremod no JAR. Um teste verde não comprova, sozinho, o funcionamento em um cliente ou servidor Minecraft real.

## Compatibilidade e diagnóstico

- Minecraft: 1.12.2.
- Forge de referência: 14.23.5.2860.
- Java: 8.
- ProjectE: 1.12.2-PE1.4.1.
- Simple Storage Network: 2.0.1.
- OptiFine HD U G5: opcional.

Se a integração não funcionar, confira:
1. se o mesmo JAR da ponte está instalado no cliente e no servidor;
2. se ProjectE e Simple Storage Network estão instalados nas versões compatíveis;
3. se a rede do terminal realmente contém o cabo verde;
4. se o item possui valor de venda positivo no ProjectE;
5. o arquivo `logs/latest.log` do cliente e o log do servidor.

Ao relatar um problema, envie o trecho do log desde o primeiro erro até o final do stack trace e informe se ocorreu ao abrir o terminal, retirar item, depositar item ou abrir a Mesa de Transmutação.

## Desempenho e sincronização do EMC

Em cada depósito, a ponte envia apenas o saldo atualizado de EMC e, quando necessário, a nova entrada de conhecimento. Ela não retransmite toda a lista de conhecimento do ProjectE. A lista virtual do terminal agrupa candidatos por item e metadado antes de conferir a compatibilidade exata de NBT, reduzindo comparações repetidas. O crédito também atualiza o objetivo de pontuação EMC do ProjectE.

## Regras do repositório

- Manter somente a branch `main`.
- Não adicionar funcionalidades fora do escopo da ponte de integração.
- Não apagar arquivos existentes sem autorização.
- Não publicar versões automaticamente.
