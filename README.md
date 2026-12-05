# ProjectE Storage Bridge

Mod para Minecraft **1.12.2**, baseado em **Minecraft Forge 14.23.5.2860** e **Java 8**.

## Integração

O cabo verde funciona como um nó conectável da Simple Storage Network. Ele não possui inventário, GUI nem tela própria ao ser clicado.

Quando a Mesa de Transmutação do ProjectE é aberta ao lado de um cabo conectado à rede:

- os itens armazenados na rede que possuem EMC válido são adicionados temporariamente ao conhecimento de transmutação do jogador;
- a lista é apresentada pela interface original do ProjectE;
- ao retirar um item, o próprio slot de saída do ProjectE calcula e desconta o EMC;
- o estoque físico da Simple Storage Network não é consumido: a rede fornece a lista de itens disponíveis para transmutação;
- ao fechar a Mesa, os conhecimentos temporários adicionados por essa conexão são removidos.

ProjectE e Simple Storage Network são dependências obrigatórias.

## Compilação

O projeto usa ForgeGradle 3.x e Gradle 5.6.4 com Java 8.

```bash
gradle --no-daemon build
```

O arquivo JAR será gerado em `build/libs/`. O workflow do GitHub Actions compila em cada push na `main` e em pull requests direcionados à `main`.

## Regras do repositório

- Manter somente a branch `main`.
- Não adicionar funcionalidades fora do cabo de integração.
- Não apagar arquivos existentes sem autorização.
- Não publicar versões automaticamente.
