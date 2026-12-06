> **Nota histórica (2026-12-06):** este documento descreve a proposta de segurança anterior à ativação da conversão manual e reflete o HEAD `b122601a3ad921d54f5423c9a433e05385fc52bc`. Ele não descreve o estado atual do código. A partir dos commits `c4a5895`, `9014f6b` e `710e0af`, a conversão manual por cursor/shift-click foi habilitada e os eventos de conhecimento foram registrados. No HEAD posterior `a8d21e9`, consulte o `README.md` da raiz para o comportamento atual. Os riscos de não atomicidade, recuperação incompleta e necessidade de teste em mundo isolado descritos abaixo continuam relevantes.

# Projeto de integração segura para conversão SSN → ProjectE (proposta, não ativada)

## Estado e escopo

Este documento é um plano de implementação, não uma mudança de comportamento. No HEAD `b122601a3ad921d54f5423c9a433e05385fc52bc`, `ManualNetworkEmcHooks.CONVERSION_HOOKS_ENABLED` permanece `false`; o transformer mantém os pontos de inserção manual nativos e conserva os hooks de estoque virtual. Não habilitar conversão com base neste documento ou nos testes sintéticos. Nenhuma propriedade de atomicidade é assumida.

O registro de auditoria disponível (`README.md` deste diretório) informa que foi reconstruído de um resumo, não recuperado como relatório original. Portanto, seus alertas são tratados como riscos documentados, não como prova de que todo cenário já foi reproduzido.

## Integração pretendida — fronteiras e ordem

1. **Manter desligado por padrão.** A configuração deve continuar explicitamente `false` até os pré-requisitos abaixo passarem em CI e em um mundo de teste isolado. Falhas, ausência de API ou configurações desconhecidas devem cair no comportamento SSN nativo, sem crédito EMC.
2. **Classificar a origem antes de qualquer mutação.** Uma chamada manual precisa chegar por um ponto de entrada de jogador do lado servidor e receber um `EntityPlayerMP` válido. Uma importação automática (`TileMaster.updateImports`/cabos de automação) não tem jogador confiável: não converter, não inventar dono e não escolher o operador mais recente. O teste sintético verifica apenas que nenhum hook de conversão é injetado no caminho automático atual; não prova a resolução do dono.
3. **Resolver titularidade separadamente da origem.** Se a política do mod exigir que o EMC pertença a quem instalou o cabo, o destino é o UUID persistido do instalador, nunca automaticamente o jogador que abriu o terminal. Antes de autorizar, exigir prova suficiente de que a rede SSN inteira foi enumerada e carregada, e que todos os cabos-ponte têm o mesmo UUID válido. UUID ausente, rede mista, posição/tile ausente ou erro de consulta = não converter. `getUniqueNetworkBridgeOwner` no HEAD declara que as posições SSN podem omitir membros não carregados/cacheados; seu resultado é apenas candidato e não prova completude.
4. **Preflight sem assumir que `simulate` é puro.** Validar servidor, pilha não vazia, item elegível, NBT/capabilities, valor EMC positivo, limites numéricos, saldo, titular e APIs. Copiar pilha/templates para não deixar APIs de terceiros mutarem o cursor. Consultar a capacidade simulada de SSN e validar o resto entre `0` e a quantidade enviada. Se qualquer retorno for incoerente, não iniciar conversão.
5. **Aplicar uma única mutação de armazenamento e reconciliar.** Se a decisão de produto for “converter em vez de armazenar”, comprovar a quantidade efetivamente aceita e sua custódia, sem tratar diferenças no total agregado como prova de autoria ou posse da operação. Não chamar novamente `insertStack` como tentativa automática após uma exceção: a primeira chamada pode ter aceitado parte ou tudo antes de lançar. Estado ambíguo significa interromper crédito e entrar em recuperação; não presumir que repetir ou desfazer seja seguro.
6. **Extrair/consumir somente quantidade comprovada, uma vez.** Se o modelo escolhido temporariamente inserir e depois extrair para validar, a extração simulada é apenas pré-checagem; a extração real precisa ser seguida por verificação do item, NBT e quantidade realmente devolvidos; totais agregados não são prova de transação nem justificam reembolso. Qualquer diferença interrompe o crédito. Não entregar o mesmo item por dois caminhos (cursor/inventário SSN e rotina de recuperação).
7. **Conhecimento e EMC por último.** Só depois de provar o consumo correspondente, atualizar conhecimento ProjectE e transferir qualquer conhecimento temporário para o ledger permanente; então ler novamente o saldo e aplicar crédito com aritmética verificada. Operações de conhecimento, persistência temporária e EMC são chamadas externas e podem falhar parcialmente. Se a falha ocorrer depois de uma mutação irreversível, registrar o estado para recuperação e não creditar de novo automaticamente.
8. **Registrar evidência e impedir replay.** Uma futura implementação deverá associar cada tentativa a uma chave persistente/idempotente e estados observáveis (preparada, item aceito/extraído, conhecimento aplicado, EMC aplicado, reconciliada/indeterminada). O registro não torna operações entre mods atômicas; serve para evitar repetição cega, orientar recuperação e deixar claro quando intervenção é necessária. Não usar um marcador em memória como prova durável após crash.

O caminho atual de `ManualNetworkEmcHooks` contém várias verificações e compensações, mas compensação é melhor esforço: SSN, ProjectE, inventário/cursor e persistência de mundo não compartilham uma transação. A sequência acima é uma especificação de controle, não uma promessa de rollback perfeito.

Na versão SSN 2.0.1 examinada, `updateImports` simula inserção, extrai da origem e ignora o restante da inserção real. Interceptar apenas a última chamada não recupera automaticamente itens extraídos, e uma inserção parcial ou exceção pode causar perda. O desenho futuro precisa controlar a extração, a custódia e o tratamento do restante, sem assumir que o retorno é processado pelo SSN.

## Política de recuperação

- **Antes da primeira mutação:** falhar fechado e deixar SSN executar o caminho nativo; sem alteração de EMC/conhecimento.
- **Exceção ou retorno inválido depois da chamada de escrita/extração:** parar; consultar uma vez o estado físico e o saldo/knowledge observáveis sem repetir escrita, extração, crédito ou devolução. Só reconciliar quando quantidade e custódia forem comprovadas por evidência específica da operação; diferença de estoque agregado não basta. Se não puder, registrar para revisão manual e preservar a pilha/itens em custódia conhecida quando possível; não declarar sucesso.
- **Crédito EMC confirmado:** não desfazer por tentativa automática sem evidência de que o item correspondente permanece recuperável. Se o processo cair entre persistir saldo e persistir marcador, o resultado pode ser indeterminado; exigir reconciliação, não replay automático.
- **Erro de UI/sync:** não repetir a mutação de estoque nem o crédito por causa de falha de pacote/atualização do cliente. Reenviar apenas estado de interface se for comprovadamente idempotente.
- **Sem dono, dono ambíguo, rede incompleta ou automação sem jogador:** nenhuma conversão/EMC. Continuar somente o armazenamento SSN nativo quando seguro.

## Cenários obrigatórios antes de qualquer ativação

| Cenário | Resultado requerido |
|---|---|
| Inserção manual pelo cursor e shift-click, conversão desligada | Bytecode permanece nativo; sem chamada ao hook de conversão; itens/remainder sob semântica SSN. |
| `updateImports` automático sem jogador/dono | Sem crédito, aprendizagem ou conversão; caminho SSN nativo não é interceptado. |
| Automação em rede com cabo de dono único | Creditar o UUID persistido do instalador do cabo somente quando a titularidade da rede for comprovada e o protocolo seguro estiver implementado e testado; não é necessário identificar quem inseriu fisicamente os itens. |
| Cabo sem UUID, UUID malformado, dois donos, posições não carregadas ou tile ausente | Falhar fechado; nenhum EMC ou conhecimento novo. |
| Inserção simulada parcial, cheia, quantidade negativa/maior que enviada, overflow ou exceção | Nenhum crédito; validar o restante sem repetir a chamada de escrita. |
| SSN aceita parcial/total e lança, mente sobre remainder ou retorna stack divergente | Marcar indeterminado; medir antes de qualquer recuperação; nunca devolver/copiar a mesma quantidade duas vezes. |
| NBT/capability variante, item não vendável, knowledge já existente/temporário | Preservar identidade completa do item e propriedade do knowledge; sem remover knowledge existente por rollback. |
| Extração parcial, inesperada ou exceção após mutação | Sem crédito; verificar exatamente o delta e a custódia antes de qualquer compensação. |
| Falha ao aprender, promover knowledge temporário, ler saldo, gravar EMC ou sincronizar UI | Sem replay automático; observar quais efeitos já ocorreram e seguir recuperação acima. |
| Crash entre cada par de passos | Reconciliação com journal; detectar estado indeterminado sem afirmar atomicidade. |
| Dois depósitos concorrentes do mesmo item/conta/rede | Revalidar saldo e contagem na fase final; serialização/idempotência verificadas, sem crédito duplicado. |

## Riscos já apontados pela auditoria disponível

- Exceção de entrega com shift pode ocorrer depois de uma entrega parcial; devolver stack ao jogador pode duplicar, mas não devolver pode perder itens.
- Inserção/extração SSN pode mutar estoque antes de lançar ou retornar resultado inconsistente. Repetir chamadas aumenta risco de duplicação/perda.
- Atualização de EMC, conhecimento ProjectE, ledger de knowledge temporário, estoque SSN e sincronização de cliente não são uma transação comum; rollback não é garantido.
- Um filtro simples de NBT/capabilities pode bloquear itens legítimos e ainda não cobrir todas as capabilities relevantes.
- A própria auditoria salva no repositório é reconstruída e preliminar; registra explicitamente ausência de atomicidade/rollback seguro e teste não compilado. Não a tratar como validação.
- A rotina de automação não oferece por si só um jogador. Um hook que pressupõe `EntityPlayerMP`, ou que credita ao jogador que abriu a GUI, não prova quem colocou o cabo nem quem originou os itens.

## Critérios para sair do estado de quarentena

1. Revisão de código/API para versões exatas de ProjectE e SSN, incluindo contratos de simulação, comportamento após exceção e inventário de todos os fluxos de importação/entrega.
2. Testes de bytecode sintético e das classes da dependência SSN fixada, além de testes de política de dono, identidade NBT/capabilities, quantidades, concorrência e recuperação de estados intermediários.
3. Compilação e suíte completa em CI remoto; Java/Gradle não estavam disponíveis na cópia local nesta tarefa.
4. Teste manual em mundo descartável com backup, crash/falhas injetadas em cada fase e conferência de estoque, cursor, inventário, knowledge e EMC.
5. Cumprir os critérios de segurança antes de mudar a flag. Até lá, estoque virtual permanece ativo e conversão automática/manual continua desabilitada.
