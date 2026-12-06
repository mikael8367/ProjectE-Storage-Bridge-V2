# ProjectE Storage Bridge

Mod para Minecraft **1.12.2**, baseado em **Minecraft Forge 14.23.5.2860** e **Java 8**.

## Integração

O cabo verde funciona como um nó conectável da Simple Storage Network. Ele não possui inventário, GUI nem tela própria ao ser clicado.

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
- itens convertidos pela inserção manual continuam aprendidos permanentemente na Mesa; ao retirar outros itens, o próprio slot de saída do ProjectE calcula e desconta o EMC;
- itens que permaneceram na rede por automação continuam disponíveis como conhecimento temporário;
- ao fechar a Mesa, os conhecimentos temporários adicionados por essa conexão são removidos.

A conversão automática é executada no servidor e usa a mesma operação de valor de venda do ProjectE. Como a operação atravessa o inventário do SSN e a capability do ProjectE, ela não é uma transação atômica entre arquivos de salvamento: uma queda abrupta do servidor durante o pequeno intervalo entre retirar o item e confirmar o EMC ainda exige testes em jogo para validação completa.

ProjectE e Simple Storage Network são dependências obrigatórias.

## Compilação

O projeto usa ForgeGradle 3.x e Gradle 5.6.4 com Java 8. A build também executa testes automatizados do transformer e verifica se as classes e a entrada de coremod estão presentes no JAR.

\`\`\`bash
gradle --no-daemon clean build
\`\`\`

O arquivo JAR será gerado em \`build/libs/\`. O workflow do GitHub Actions compila em cada push na \`main\` e em pull requests direcionados à \`main\`.

## Regras do repositório

- Manter somente a branch \`main\`.
- Não adicionar funcionalidades fora do cabo de integração.
- Não apagar arquivos existentes sem autorização.
- Não publicar versões automaticamente.
