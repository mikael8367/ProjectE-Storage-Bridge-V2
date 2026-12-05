# ProjectE Storage Bridge

Mod para Minecraft **1.12.2**, baseado em **Minecraft Forge 14.23.5.2860** e **Java 8**.

## Estado atual

Este repositório contém somente a estrutura inicial do mod Forge. A integração entre ProjectE e Simple Storage Network ainda não foi implementada. O escopo funcional planejado é exclusivamente o cabo que permitirá conectar a rede do Simple Storage Network à Mesa de Transmutação do ProjectE.

## Compilação

O projeto usa ForgeGradle 2.3 e Gradle 4.10.3 com Java 8.

```bash
gradle --no-daemon build
```

O arquivo JAR será gerado em `build/libs/`. O workflow do GitHub Actions executa essa compilação automaticamente em cada push na `main` e em pull requests direcionados à `main`.

## Regras do repositório

- Manter somente a branch `main`.
- Não adicionar funcionalidades fora do cabo de integração.
- Não apagar arquivos existentes sem autorização.
- Não publicar versões automaticamente.
