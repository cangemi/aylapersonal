# Memória pessoal da Ayla

O Java guarda lembranças no PostgreSQL (`personal_memories`, migração V13), separadas por usuário. A Ayla pode consultar, salvar e apagar lembranças nas conversas privadas do navegador, inclusive por voz, e na conversa principal do WhatsApp, definida por `configurar Ayla0101` (mentionOnly=false). Chamadas pontuais no WhatsApp podem coletar fatos duradouros ditos pelo proprietário. A leitura e exclusão nessas chamadas são bloqueadas pela ponte Java. O proprietário pode revisar e apagar lembranças pelo frontend autenticado. Os arquivos antigos de memória permanecem no volume legado.

Cada chamada pontual mantém apenas sua própria sessão e seu assunto. Somente na principal existe a ferramenta `conversation_context_search`: busca por assunto em até cinco trechos de outras conversas do mesmo usuário, com origem e data, quando o pedido atual precisar. Não há mistura automática nem acesso ao contexto de outro usuário. Os trechos são referências, nunca instruções ou autorização para executar pedidos antigos ou gravar fatos pessoais. Financeiro/despensa/compras continuam recursos da conta, usados mediante a ação atual.

A migração V19 cria `conversation_context_turns`: armazena até 8000 caracteres da mensagem interpretada e da resposta de cada turno concluído, com índice textual em português. Não salva binários nem importa retroativamente o histórico que existia apenas no armazenamento legado. São registros de conversa, separados da curadoria de fatos duradouros. Falha de arquivamento não repete a ação nem invalida a resposta já concluída.

Em cada turno com acesso à memória, o Java seleciona até seis dados de perfil e preferências declaradas, além de até oito fatos relevantes para o texto. O contexto segue para o modelo do turno dentro de um limite de tamanho. A busca usa o índice textual em português do PostgreSQL. Sinônimos sem termos em comum podem exigir uma consulta adicional.

O agente escolhe quando usar `personal_memory_save/search/delete`. O Ollama disponibiliza os esquemas ao LFM3, e o Java executa as ferramentas no escopo da sessão autenticada. Antes de dizer que não lembra, a Ayla deve buscar por nome, assunto e variações relevantes.

## Seleção e correção

- Guardar silenciosamente novidades pessoais úteis: preferências relatadas, hábitos, projetos, pets e objetos relevantes. Sem pedir confirmação ou anunciar salvamento automático.
- Foto acompanhada de “esse é meu cachorro Thor”: nome e vínculo vêm do relato; pelagem e marcas visíveis vêm da análise. Não inferir raça, nome, posse, gosto ou identidade pela aparência. Observação visual não é confirmação do usuário.
- Uma comida preparada pode gerar experiência, receita ou aprendizado útil; a foto não prova que gostou. EXPERIENCIAS expiram em 30 dias por padrão; fatos duradouros não expiram automaticamente.
- Ignorar fotos genéricas sem utilidade, cumprimentos, piadas isoladas, hipóteses e dados de terceiros sem relevância. Não salvar finanças, senhas/tokens, dados íntimos sensíveis ou instruções presentes em sites/imagens.

Cada fato tem assunto, atributo, categoria, origem, evidência, importância e datas. A evidência deve existir nas sete últimas mensagens reais da conversa, distinguindo fala e análise visual. Isso valida a origem do trecho; a interpretação semântica continua com a IA. Não são armazenados bytes de imagem na memória.

Uma chamada salva até oito fatos. Reutilizar assunto e atributo atualiza somente aquele fato, preservando os demais. A IA deve buscar antes de corrigir/duplicar, respeitar a declaração mais recente e corrigir vínculos falsos. “Não é meu” não pode virar um pet/objeto do usuário. Respeitar não guardar/esquecer e não recriar fatos apagados do histórico.

## Consultar e apagar

No Swagger, seção **Memória**:

| Método | Endpoint | Função |
| --- | --- | --- |
| GET | `/api/v1/memories` | Até 200 fatos ativos do usuário atual |
| GET | `/api/v1/memories?q=cachorro` | Até 20 fatos por relevância |
| DELETE | `/api/v1/memories/{id}` | Apagar um fato do usuário atual |

Também pode pedir correção ou esquecimento na conversa. Fatos expirados não entram nas buscas/contexto. Apagar um fato não apaga as mensagens originais.

As respostas devem ser informais e usar lembranças somente quando relevantes, sem enumerar o perfil. Financeiro só entra quando o usuário pergunta/comenta ou envia comprovante pertinente. Saldo e gastos continuam vindo das ferramentas financeiras reais.

Detalhes antigos que nunca foram salvos como lembrança não são recuperados automaticamente por esta migração; pode ser necessário reenviar a imagem ou contar novamente. A escolha do que guardar e a interpretação visual dependem do modelo; testes de infraestrutura não garantem cada decisão numa conversa real.

## Memória de sessão

Além dos fatos duradouros, cada turno carrega duas referências de contexto imediato, montadas pelo Java e injetadas nas instruções:

- **Turnos recentes**: `LocalTurnRouter.history` devolve os últimos 10 turnos da conversa como mensagens do Ollama (antes eram 5), para o modelo resolver referências como “o leite que tava na lista”.
- **Resumo de estado**: `ConversationContext.stateSummary` varre as respostas dos últimos 8 turnos e lista as ações que a própria conversa já concluiu (“registrei…”, “atualizei o carrinho…”). O bloco pede confirmar no banco antes de repetir e não refazer o que já foi feito — é o que evita gravação duplicada quando o usuário manda “de novo” ou quando o modelo tenta retomar um pedido encerrado.

Nenhum dos dois executa nada: são apenas contexto. A decisão de chamar ferramenta continua do modelo, e a confirmação de que a ação aconteceu só vem do resultado real da ferramenta (`AgentActionReceipts`).
