# ProjectE Storage Bridge

> **Estado atual:** o estoque virtual do ProjectE está habilitado somente em redes SSN que contenham o cabo verde. A retirada virtual usa o débito de EMC do ProjectE. A conversão de itens inseridos manualmente em EMC continua desativada. O funcionamento precisa ser confirmado no Minecraft 1.12.2 com Forge 14.23.5.2860, ProjectE 1.12.2-PE1.4.1 e Simple Storage Network 2.0.1; build e testes automatizados não substituem esse teste em jogo.
>
> Antes de testar, faça uma cópia do mundo. Não considere a integração validada até confirmar no jogo a listagem, a retirada e o saldo de EMC.

Mod para Minecraft **1.12.2**, baseado em **Minecraft Forge 14.23.5.2860** e **Java 8**.

## Compatibilidade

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

O ProjectE registra **1.168 EMC** para o cabo, equivalente à soma dos valores padrão dos ingredientes: 4 × 256 + 2 × 64 + 16. Esse valor usa os valores padrão do ProjectE 1.12.2; pacotes que alterem o EMC dos ingredientes também podem alterar a equivalência econômica da receita.

O cabo verde funciona como um nó conectável da Simple Storage Network. Ele não possui inventário, GUI nem tela própria ao ser clicado.

Cada cabo colocado por um jogador real no servidor grava no tile entity o UUID de quem o colocou. A atribuição não aceita dados de proprietário vindos do NBT do item; a colocação por fake players, jogadores fora do servidor, ou dados antigos sem UUID deixa o cabo sem dono. O UUID persiste no NBT do tile no mundo, mas não é gravado no item ao quebrar o bloco, então uma recolocação tem novo dono. Não há migração automática para cabos antigos. O resolvedor considera somente as posições informadas pela SSN: cabo sem dono, donos diferentes, posição listada descarregada ou erro produzem nenhum dono. Ele não comprova que a lista esteja completa e não deve autorizar conversão sem essa comprovação. Isso não habilita conversão automática nem manual em EMC.

### Itens conhecidos do ProjectE no terminal SSN

O terminal SSN de uma rede que contém o cabo verde apresenta como estoque virtual os itens conhecidos pelo jogador na Mesa de Transmutação do ProjectE. A integração acrescenta o estoque virtual tanto à resposta inicial quanto às atualizações periódicas dos terminais padrão, rápidos e remotos. Terminais de outras redes, sem esse cabo, mantêm o comportamento normal:

- somente itens conhecidos com valor de EMC positivo são apresentados;
- a quantidade virtual é calculada a partir do EMC disponível e do valor unitário do item;
- o saldo não é reservado quando a lista é exibida; ele é verificado e debitado no servidor quando o jogador solicita o item;
- o estoque físico é consultado primeiro; quando a retirada física não completa um clique esquerdo, a parte restante pode ser completada com estoque virtual, desde que seja exatamente a mesma variante de item/NBT;
- clique direito e clique do meio mantêm a retirada conservadora de uma unidade para estoque virtual;
- retiradas virtuais usam `TransmutationInventory.removeEmc` do ProjectE, que aplica as regras nativas do saldo e dos Klein Stars;
- a lista é atualizada novamente depois da solicitação, recalculando o estoque virtual com o EMC restante.

Os itens virtuais não são armazenados em baús nem em inventários do SSN. Eles são uma visualização da capacidade de transmutação do jogador. Não existe transferência de EMC ao abrir ou atualizar o terminal.

### EMC ao inserir itens manualmente

**Desativado no build atual.** A conversão manual em EMC permanece desativada. As inserções por cursor e shift-click seguem diretamente o caminho nativo da Simple Storage Network, sem o wrapper da integração. A recusa ou aceitação parcial depende do comportamento da rede e dos armazenamentos conectados.

A conversão só deve ser habilitada após existir e ser validado um protocolo transacional contra duplicação e perda. Se o saldo após uma tentativa de retirada for incerto ou diferente do esperado, o mod não entrega o complemento virtual nem faz estorno automático: confira o log e o saldo antes de repetir. Isso evita um estorno especulativo, mas pode deixar EMC pendente de recuperação manual. A retirada virtual delega a entrega à SSN uma única vez; falhas após o débito de EMC, inclusive interrupções ou falhas na entrega por outros mods, ainda não têm recuperação transacional garantida. Faça backup antes de testar em jogo e confira os inventários e EMC se ocorrer uma falha.

### Mesa de Transmutação

Quando a Mesa de Transmutação do ProjectE é aberta ao lado de um cabo conectado à rede:

- os itens armazenados na rede que possuem EMC válido são adicionados temporariamente ao conhecimento de transmutação do jogador;
- a lista é apresentada pela interface original do ProjectE;
- ao fechar a Mesa, os conhecimentos temporários adicionados por essa conexão são removidos;
- conhecimentos permanentes do jogador não são removidos pela limpeza da sessão.

A conversão automática de inserções e as retiradas virtuais são executadas no servidor. Ainda assim, as operações atravessam sistemas de inventário e a capability do ProjectE; uma queda abrupta do servidor entre operações exige validação em jogo e não deve ser descrita como uma transação de banco de dados atômica.

## Compilação

O projeto usa ForgeGradle 3.x e Gradle 5.6.4 com Java 8. A build executa testes automatizados do transformer contra as classes da dependência SSN, verifica idempotência da transformação e verifica se as classes e a entrada de coremod estão presentes no JAR.

```bash
gradle --no-daemon clean build
```

O arquivo JAR será gerado em `build/libs/`. O workflow do GitHub Actions compila em cada push na `main`, em pull requests direcionados à `main` e também permite execução manual.

## Regras do repositório

- Manter somente a branch `main`.
- Não adicionar funcionalidades fora do cabo de integração.
- Não apagar arquivos existentes sem autorização.
- Não publicar versões automaticamente.
