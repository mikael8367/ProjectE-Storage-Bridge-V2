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

O cabo verde funciona como um nó conectável da Simple Storage Network. Ele não possui inventário, GUI nem tela própria ao ser clicado.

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

**Desativado no build atual.** Os hooks de inserção manual existem no código, mas `CONVERSION_HOOKS_ENABLED` permanece `false`. Inserções com o cursor ou shift-click passam por um wrapper que tenta armazenar os itens fisicamente via Simple Storage Network; nenhum item é convertido em EMC por esta integração. Uma pilha recusada pode permanecer no cursor se a rede não tiver armazenamento compatível ou capacidade disponível. A causa de uma recusa específica precisa ser verificada na rede.

A conversão só deve ser habilitada depois de concluir e validar o controle transacional contra duplicação, perda de itens e recuperação após falhas. Mesmo com a conversão desativada, se um armazenamento aceitar itens e lançar uma exceção e a contagem seguinte falhar, o wrapper retém a pilha original e os itens podem existir também na rede. O log identifica esse estado incerto; pare de repetir a operação e confira os itens no cursor, inventário e rede usando um backup.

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
