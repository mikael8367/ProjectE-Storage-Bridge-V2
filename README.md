# ProjectE Storage Bridge

> **RASCUNHO EXPERIMENTAL EM MODO DE SEGURANÇA:** As conversões entre SSN e ProjectE, o estoque virtual e as sessões de conhecimento temporário da ponte estão pausados. O texto histórico de integração abaixo descreve o comportamento antigo, NÃO o deste rascunho. Os registros legados são preservados sem limpeza ou reconciliação automática. Não foi testado no Minecraft e não constitui garantia contra crashes, gravações separadas ou falhas dos outros mods. Não instalar em mundos importantes nem publicar como versão pronta.
>
> Diagnósticos somente leitura, para o próprio jogador com permissão de operador: `/psb status` e `/psb ledger`. O ledger confere estrutura e tipos NBT, sem verificar se os IDs dos itens são válidos. Esses comandos não foram testados no jogo.
>
> A compilação do código e os 39 testes automatizados passaram com Java 8 e Gradle 4.9. Isso não equivale a um teste do jogo ou a um build JAR validado. O coremod/transformer não é declarado no manifesto deste rascunho; instruções antigas que pressupõem o coremod ativo não se aplicam.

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

O terminal SSN de uma rede que contém o cabo verde apresenta como estoque virtual os itens conhecidos pelo jogador na Mesa de Transmutação do ProjectE. Terminais de outras redes, sem esse cabo, mantêm o comportamento normal:

- somente itens conhecidos com valor de EMC positivo são apresentados;
- a quantidade virtual é calculada a partir do EMC disponível e do valor unitário do item;
- o saldo não é reservado quando a lista é exibida; ele é verificado e debitado no servidor quando o jogador solicita o item;
- o estoque físico é consultado primeiro; quando a retirada física não completa um clique esquerdo, a parte restante pode ser completada com estoque virtual, desde que seja exatamente a mesma variante de item/NBT;
- clique direito e clique do meio mantêm a retirada conservadora de uma unidade para estoque virtual;
- retiradas virtuais usam `TransmutationInventory.removeEmc` do ProjectE, que aplica as regras nativas do saldo e dos Klein Stars;
- a lista é atualizada novamente depois da solicitação, recalculando o estoque virtual com o EMC restante.

Os itens virtuais não são armazenados em baús nem em inventários do SSN. Eles são uma visualização da capacidade de transmutação do jogador. Não existe transferência de EMC ao abrir ou atualizar o terminal.

### EMC ao inserir itens manualmente

Quando um jogador coloca manualmente um item na rede pela interface da Simple Storage Network — usando o cursor ou o shift-click do inventário:

- o servidor identifica o jogador e a quantidade realmente aceita pela rede;
- o valor de venda é consultado pela API oficial do ProjectE;
- a integração tenta retirar da rede exatamente a mesma quantidade e o mesmo item (incluindo metadados e NBT);
- somente após confirmar a retirada, o item é aprendido permanentemente na Mesa de Transmutação e o EMC é creditado ao jogador que fez a inserção;
- itens sem valor de venda positivo, saldos que excederiam o limite numérico ou retiradas incompletas não geram EMC;
- inserções feitas por importadores e outras automações não passam pelos dois caminhos manuais interceptados e não são convertidas.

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
