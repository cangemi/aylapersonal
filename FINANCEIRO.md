# Financeiro da Ayla

Os lançamentos pertencem ao usuário e ficam no PostgreSQL da API Java. Todas as conversas desse usuário consultam o mesmo financeiro. Não há uma tabela por mês: `occurred_at` permite filtrar qualquer dia/mês e gerar séries para gráficos. O LFM3 interpreta a conversa e chama ferramentas; os valores e cálculos vêm do Java, sem pesquisa na internet ou memória como fonte do saldo.

## Usar na conversa

Envie mensagens para `POST /api/v1/chat`, como já faz hoje:

- “Recebi R$ 3.000 de salário agora.”
- “Gastei R$ 35,90 no almoço agora.”
- “Quanto eu tenho hoje?”
- “Quanto gastei em 21/10/2026?”
- “Me dá uma previsão para o próximo mês?”
- “Mostre meus gastos por categoria neste mês.”
- “Corrija o almoço de hoje para R$ 32.”
- “Apague o almoço que registrei por engano.”

A Ayla deve registrar somente fatos realizados ou pedidos de registro. Perguntas, exemplos e simulações não geram lançamentos. Se valor/tipo/descrição/data forem ambíguos ou houver vários candidatos a uma correção, ela pede esclarecimento. Pode sugerir categoria pelo contexto. Sem data/hora, usa o instante atual. Para uma data passada sem horário informado, pede o horário em vez de inventá-lo. Só confirma sucesso após a ferramenta retornar.

O LFM3 interpreta o relato e as respostas seguintes, preservando o pedido pendente. Valor, unidade explícita (reais ou centavos) e descrição são obrigatórios: “gastei 50” exige esclarecimento; “comprei uma bala” completa a descrição; “centavos” completa a unidade. A IA pergunta somente o que falta e aguarda uma nova mensagem do usuário. Categoria pode ser inferida; descrição e unidade não podem ser inventadas. Pedidos concluídos/cancelados não devem ser retomados.

O agente usa `finance_record` com argumentos diretos: tipo (INCOME/EXPENSE), valor decimal textual, unidade (REAIS/CENTAVOS) e descrição; categoria e data/hora são opcionais. Exemplo: `{ "type": "EXPENSE", "amount": "12", "unit": "CENTAVOS", "description": "Bala" }`. O Java converte exatamente para 12 centavos e salva no PostgreSQL. Se faltar dado, a IA pergunta ao usuário; o backend também rejeita campos obrigatórios ausentes. Não há evidências, citações ou identificadores de turno nos argumentos do modelo. A memória da conversa serve para completar o pedido, nunca para consultar saldo/gastos.

O saldo começa em zero: receitas menos despesas registradas, até o instante consultado. Não é saldo bancário sincronizado. Para começar com dinheiro já existente, informe explicitamente uma receita de ajuste de saldo inicial e o valor. Evite registrar novamente receitas históricas já incorporadas nesse ajuste.

### Chamada de ferramenta na conversa

Consultas como “Quanto gastei ontem?”, “Quais despesas eu tive na segunda passada?” e “Quanto recebi no dia 30/11/2026?” passam pelo modelo da conta para interpretar o objetivo, o período e os filtros. O Java resolve os dias relativos no fuso de São Paulo e executa a consulta no PostgreSQL. Frases diretas de cadastro, edição ou exclusão com todos os dados podem usar as ferramentas financeiras sem inferência. Para editar ou excluir, a ferramenta consulta os registros da própria conta e usa a versão atual. Quando há mais de um lançamento com o mesmo nome, a Ayla pede a data ou o valor.

A previsão do próximo mês usa a média de entradas e saídas de até três meses fechados, a partir do primeiro mês com lançamentos nesse intervalo. Ela informa o mês previsto, as entradas, saídas, a diferença estimada e quantos meses entraram no cálculo.

- Relato sem preço (“gastei 1 banana”) → a Ayla pergunta o preço e grava na resposta seguinte; valor nunca é inventado.
- “Leite 10,00” pode atualizar o preço no carrinho. “Paguei R$ 10 no leite” registra a despesa já realizada no financeiro.
- Categoria: frutas e afins (banana, maçã, laranja…) caem em Alimentação por palavra-chave.
- Resultado repetido no mesmo turno devolve `instruction` de parada, e `finance_record`/`finance_summary`/`finance_list` concluídos mandam o modelo encerrar sem novas chamadas.

## CRUD e gráficos

Swagger: http://localhost:8080/swagger-ui.html — seção **Financeiro**.

| Método | Caminho | Uso |
| --- | --- | --- |
| POST | `/api/v1/finance/entries` | Registrar receita/despesa |
| GET | `/api/v1/finance/entries` | Listar com filtros e paginação |
| GET | `/api/v1/finance/entries/{id}` | Consultar um registro |
| PUT | `/api/v1/finance/entries/{id}` | Substituir usando versão atual |
| DELETE | `/api/v1/finance/entries/{id}?version=0` | Excluir usando versão atual |
| GET | `/api/v1/finance/summary` | Saldo, totais e séries |

Exemplo de cadastro:

```json
{
  "type": "EXPENSE",
  "amountCents": 3590,
  "description": "Almoço",
  "category": "Alimentação",
  "occurredAt": "2026-10-22T12:30:00-03:00"
}
```

`INCOME` é receita e `EXPENSE` despesa. Todos os valores monetários da API são inteiros em centavos: 3590 representa R$ 35,90; 15 representa R$ 0,15; 1500 representa R$ 15,00. O Java usa long/Long e o PostgreSQL BIGINT. Não há float/double nos cálculos. amountCents deve ser um número inteiro JSON positivo: frações, strings e o campo antigo amount são rejeitados, sem truncar ou arredondar. Limite por lançamento e por total: 9.007.199.254.740.991 centavos, dentro do intervalo inteiro exato do frontend JavaScript. Totais fora desse intervalo retornam 422, sem overflow. `occurredAt` opcional; `createdAt`, `updatedAt` e `version` são gerados no servidor. Horários são armazenados como instantes; consultas por dia e respostas de ocorrência usam `America/Sao_Paulo`.

Envie `Idempotency-Key: identificador-unico-da-operacao` ao cadastrar pelo frontend. Reutilizar chave e conteúdo retorna o mesmo registro; outro conteúdo com essa chave retorna 409. A proteção é por usuário. Depois de excluir um registro, repetir a chave antiga retorna 404 e não recria o registro. Um cadastro novo intencional deve ter uma chave nova.

PUT recebe `{"version": 0, "entry": { ...todos os campos do cadastro... }}`. Envie a versão retornada pela última consulta. A versão aumenta a cada edição; edição/exclusão com versão antiga retorna 409. Preserve `occurredAt` se não pretende mudar a data.

Filtros de listagem: `from`, `to` (YYYY-MM-DD, inclusivos), `type`, `category` (igualdade sem distinguir maiúsculas), `page` (inicia em 0) e `size` (1–100, padrão 50). Retorna `items`, `total`, `page`, `size`. Inclui registros futuros; estes não entram no saldo atual.

Exemplos para gráficos:

```text
GET /api/v1/finance/summary?from=2026-10-01&to=2026-10-31&groupBy=DAY
GET /api/v1/finance/summary?from=2026-01-01&to=2026-12-31&groupBy=MONTH
GET /api/v1/finance/summary?from=2026-10-01&to=2026-10-31&groupBy=CATEGORY
GET /api/v1/finance/summary?from=2026-10-21&to=2026-10-21
```

A resposta contém:

- `balanceCents`: saldo acumulado de **todo o histórico** até `asOf`, independentemente de `from/to`.
- `period.incomeCents`, `period.expenseCents`, `period.netCents`: totais apenas do período solicitado, limitados a `asOf`.
- `series`: itens com `label`, `incomeCents`, `expenseCents`, `netCents`, agrupados conforme `groupBy`.
- `currency`, `timezone`, `from`, `to`, `asOf`: contexto do cálculo.

`asOf` padrão é agora e não aceita futuro. Pode consultar saldo histórico com um instante ISO-8601, por exemplo `2026-10-21T23:59:59.999999Z`; envie o instante UTC correspondente ao horário local desejado. `from/to` padrão: início do mês de `asOf` até o dia de `asOf`. Intervalo máximo de 10 anos. Séries omitem dias/meses sem movimento; frontend pode preencher lacunas com zero. Categoria é agrupada em minúsculas. O retorno vazio significa ausência de registros, não ausência de dinheiro real.

## Ferramentas locais

O LFM3 escolhe a ferramenta financeira no Ollama. O Java valida os argumentos, a conta e o
vínculo da conversa, executa a operação no PostgreSQL e devolve o resultado ao modelo.

A tabela finance_agent_turns identifica o turno para evitar duplicar gravações. Os IDs da conta
e da conversa vêm da API Java. A configuração do ambiente está em [PUBLICACAO_DOCKER.md](PUBLICACAO_DOCKER.md).

## Exibição e cálculos

Todos os campos terminados em Cents, inclusive saldo e séries, são centavos inteiros. O frontend deve somar/subtrair centavos e formatar somente na apresentação. Os resultados para o modelo trazem valores formatados em reais. A API pública retorna centavos inteiros.

Exemplo de formatação exata no frontend, sem transformar o dinheiro em decimal de ponto flutuante:

```javascript
function formatBRL(amountCents) {
  const value = BigInt(amountCents);
  const sign = value < 0n ? '-' : '';
  const absolute = value < 0n ? -value : value;
  return `${sign}R$ ${absolute / 100n},${(absolute % 100n).toString().padStart(2, '0')}`;
}
```

Essa mudança altera o contrato do CRUD e dos gráficos: atualize clientes para amountCents, balanceCents, incomeCents, expenseCents e netCents. Campos antigos não são aliases de reais ou centavos; isso evita interpretar um valor com a unidade errada.

As respostas das ferramentas para o modelo apresentam uma única representação do dinheiro, já formatada em reais. Os dados brutos do CRUD público continuam em centavos inteiros. Para totais use finance_summary; não some o histórico nem confunda saldo com despesas. A resposta ao usuário deve ser breve e natural, sem nomes de ferramentas, erros técnicos, IDs ou regras internas.

Cadastro, edição e exclusão retornam o resultado da operação e um summary atualizado do PostgreSQL na mesma transação. A IA deve usar esses totais quando solicitados, sem recalcular saldos a partir da conversa. A confirmação de uma alteração deve ser uma frase curta, sem regras internas nem ofertas de outras operações.
## Contexto de conversas longas

A Ayla inclui os turnos locais recentes e pode consultar o histórico da conversa quando precisa
recuperar um esclarecimento anterior. As consultas e alterações usam os dados atuais do PostgreSQL.
