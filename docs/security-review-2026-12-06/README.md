# Revisão de segurança experimental - 2026-12-06

A cópia local anterior deixou de estar acessível. Os arquivos neste diretório foram reconstruídos a partir do resumo da revisão, não são os originais recuperados. Nenhuma alteração de código de produção foi aplicada por este registro. O estoque virtual continua ativo.

## Estado: incompleto, não testado e não aplicar automaticamente

O patch tenta bloquear templates com NBT/capabilities e não retornar a pilha física após uma exceção durante entrega com shift. O tratamento de exceção pode perder itens ou EMC se a entrega for parcial. Ainda não há atomicidade, rollback seguro nem recuperação após falhas. O filtro pode bloquear itens legítimos e não cobre todas as capabilities. O teste é preliminar e não foi compilado. Não usar como prova de proteção.

Antes de aplicar: revisar compatibilidade ProjectE/SSN e NBT/capabilities; projetar transações e recuperação seguras; verificar saldo EMC, cursor, shift, inventário cheio e falhas parciais; adicionar testes; compilar; testar em mundo isolado com backup. Não desativar a integração virtual.

Base da reconstrução: commit 02f7196d606d24bdc656952f6fbe41fc59789af9.
