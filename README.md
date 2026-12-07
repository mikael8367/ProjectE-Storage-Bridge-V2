# ProjectE Storage Bridge

<img src="src/main/resources/projecte-storage-bridge-icon-v2.png" alt="Ícone do ProjectE Storage Bridge" width="256">

> **Estado atual:** o estoque virtual e a conversão manual de itens em EMC estão habilitados somente nas redes SSN que contenham o cabo verde. A conversão é limitada às inserções feitas pelo jogador com cursor ou shift-click; importações automáticas da SSN não são convertidas. O funcionamento precisa ser confirmado no Minecraft 1.12.2 com Forge 14.23.5.2860, ProjectE 1.12.2-PE1.4.1 e Simple Storage Network 2.0.1; build e testes automatizados não substituem esse teste em jogo.
>
> Antes de testar, faça uma cópia do mundo. Não considere a integração validada até confirmar no jogo a listagem, a retirada e o saldo de EMC.

Mod para Minecraft **1.12.2**, baseado em **Minecraft Forge 14.23.5.2860** e **Java 8**.

## Compatibilidade

**Servidor dedicado Forge:** instale o mesmo JAR do mod no servidor e em todos os clientes. Servidor e clientes devem usar Minecraft 1.12.2, Forge 14.23.5.2860 (ou build compatível), ProjectE 1.12.2-PE1.4.1 e Simple Storage Network 2.0.1. Não funciona em servidor Vanilla/Spigot/Paper puro sem Forge. Inserções, retiradas e EMC são processados no servidor; o cliente recebe apenas a sincronização. A classe comum de rede não referencia classes do Minecraft cliente, evitando carregamento indevido em dedicated server.

| Componente | Versão usada na compilação |
|---|---|
| Minecraft | 1.12.2 |
| Forge | 14.23.5.2860 |
| Java | 8 |
| ProjectE | 1.12.2-PE1.4.1 (CurseForge file ID 2702991) |
| Simple Storage Network | 2.0.1 (CurseForge file ID 8444906) |

**OptiFine HD U G5** é opcional e não é uma dependência do mod. A combinação completa precisa ser validada dentro do jogo com o launcher e os demais mods instalados.

## Integração

### Receita e EMC do cabo verde

O cabo pode ser fabricado na bancada com a seguinte receita:

- 4 barras de ferro;
- 2 redstones;
- 1 corante verde (cactus green).

O ProjectE registra **1.160 EMC** para o cabo, igual ao custo dos ingredientes que o próprio ProjectE calculou no log desta instalação (4 barras de ferro, 2 redstones e 1 corante verde). O valor anterior de 1.168 EMC excedia esse custo em 8 EMC e gerava o aviso `EMC Exploit` durante o registro das receitas. Se um modpack alterar o EMC dos ingredientes, a equivalência também poderá mudar.

O cabo verde funciona como um nó conectável da Simple Storage Network. Ele não possui inventário, GUI nem tela própria ao ser clicado.

Cada cabo colocado por um jogador real no servidor grava no tile entity o UUID de quem o colocou. A atribuição não aceita dados de proprietário vindos do NBT do item; a colocação por fake players, jogadores fora do servidor, ou dados antigos sem UUID deixa o cabo sem dono. O UUID persiste no NBT do tile no mundo, mas não é gravado no item ao quebrar o bloco, então uma recolocação tem novo dono. Não há migração automática para cabos antigos. O resolvedor considera somente as posições informadas pela SSN: cabo sem dono, donos diferentes, posição listada descarregada ou erro produzem nenhum dono. Ele não comprova que a lista esteja completa e não é usado para autorizar a conversão manual. A conversão verifica separadamente se a rede SSN contém ao menos um cabo verde e credita o EMC ao jogador que realizou a inserção.

### Itens conhecidos do ProjectE no terminal SSN

O terminal SSN de uma rede que contém o cabo verde apresenta como estoque virtual os itens conhecidos pelo jogador na Mesa de Transmutação do ProjectE. A integração acrescenta o estoque virtual tanto à resposta inicial quanto às atualizações periódicas dos terminais padrão, rápidos e remotos. Terminais de outras redes, sem esse cabo, mantêm o comportamento normal:

- somente itens conhecidos com valor de EMC positivo são apresentados;
- a quantidade virtual é calculada a partir do EMC disponível e do valor unitário do item;
- o saldo não é reservado quando a lista é exibida; ele é verificado e debitado no servidor quando o jogador solicita o item;
- o estoque físico é consultado primeiro; quando a retirada física não completa um clique esquerdo, a parte restante pode ser completada com estoque virtual, desde que seja exatamente a mesma variante de item/NBT;
- clique do meio (ou Ctrl) solicita uma unidade; clique direito calcula metade do estoque físico disponível combinado com o virtual acessível, limitado a metade do tamanho máximo da pilha (com mínimo de uma unidade). Só a parcela virtual consome EMC;
- retiradas virtuais usam `TransmutationInventory.removeEmc` do ProjectE, que aplica as regras nativas do saldo e dos Klein Stars;
- a lista é atualizada novamente depois da solicitação, recalculando o estoque virtual com o EMC restante.

Os itens virtuais não são armazenados em baús nem em inventários do SSN. Eles são uma visualização da capacidade de transmutação do jogador. Não existe transferência de EMC ao abrir ou atualizar o terminal.

### EMC ao inserir itens manualmente

**Habilitado para depósitos manuais.** Quando o jogador insere itens pelo cursor ou por shift-click em uma rede SSN conectada ao cabo verde:

- itens com valor de venda positivo no ProjectE seguem por uma conversão direta: não precisam ocupar espaço físico na SSN, nem ser inseridos e extraídos de um inventário;
- o mod valida o valor de EMC e a capacidade de cálculo antes de alterar o conhecimento ou o saldo;
- adiciona ao conhecimento permanente da Mesa de Transmutação o item que ainda não era conhecido;
- calcula o crédito pelo valor de venda retornado pela API do ProjectE e credita o EMC ao jogador que fez a inserção;
- confirma o saldo no servidor e sincroniza o resultado com o cliente;
- a simulação do SSN informa que a pilha inteira será aceita quando a conversão direta estiver disponível.

Itens sem valor de venda positivo no ProjectE, redes sem cabo verde e operações de automação da SSN seguem o armazenamento físico normal. Se o registro de conhecimento ou o crédito falhar, o código tenta reverter a alteração antes de devolver o item; quando não consegue confirmar a reversão, prioriza evitar EMC/conhecimento gratuito e registra o problema no log.

**Limite importante:** SSN e ProjectE não oferecem uma transação atômica compartilhada. Uma queda abrupta do servidor exatamente entre a retirada do item, a gravação do conhecimento e o crédito pode deixar uma operação incompleta. Faça backup do mundo antes do primeiro teste e confira inventário, conhecimento e EMC após testar. A implementação tem verificações e rotinas de reconciliação, mas não deve ser considerada à prova de falhas até passar por testes reais no jogo com as versões fixadas.

### Mesa de Transmutação

Quando a Mesa de Transmutação do ProjectE é aberta ao lado de um cabo conectado à rede:

- os itens armazenados na rede que possuem EMC válido são adicionados temporariamente ao conhecimento de transmutação do jogador;
- itens convertidos por depósitos manuais bem-sucedidos têm seu conhecimento promovido a permanente, para não serem removidos ao fechar a Mesa;
- a lista é apresentada pela interface original do ProjectE;
- ao fechar a Mesa, os conhecimentos temporários adicionados por essa conexão são removidos;
- conhecimentos permanentes do jogador não são removidos pela limpeza da sessão.

A conversão automática de inserções e as retiradas virtuais são executadas no servidor. Ainda assim, as operações atravessam sistemas de inventário e a capability do ProjectE; uma queda abrupta do servidor entre operações exige validação em jogo e não deve ser descrita como uma transação de banco de dados atômica.

## Compilação

O projeto usa ForgeGradle 3.x e Gradle 5.6.4 com Java 8. A build executa testes automatizados do transformer contra as classes da dependência SSN, verifica idempotência da transformação e verifica se as classes e a entrada de coremod estão presentes no JAR.

```bash
gradle --no-daemon clean build
```

O arquivo JAR será gerado em `build/libs/`. O workflow do GitHub Actions compila as classes e executa os testes automatizados (`gradle --no-daemon clean test`) em pushes na `main`, pull requests direcionados à `main` e execução manual. Ele não empacota, gera nem publica arquivos JAR.

## Regras do repositório

- Manter somente a branch `main`.
- Não adicionar funcionalidades fora do cabo de integração.
- Não apagar arquivos existentes sem autorização.
- Não publicar versões automaticamente.


### Desempenho e sincronização do EMC

Em cada depósito, a ponte envia apenas o saldo atualizado de EMC e, quando necessário, a nova entrada de conhecimento. Ela não retransmite toda a lista de conhecimento do ProjectE. A lista virtual do terminal também agrupa candidatos por item e metadado antes de conferir a compatibilidade exata de NBT, reduzindo comparações repetidas. O crédito também atualiza o objetivo de pontuação EMC do ProjectE.
