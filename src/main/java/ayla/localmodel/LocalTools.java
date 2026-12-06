package ayla.localmodel;

import ayla.alarm.AlarmBridge;
import ayla.calendar.CalendarBridge;
import ayla.chat.queue.ChatJobContext;
import ayla.chat.service.AgentActionReceipts;
import ayla.chat.service.ToolActionReceipt;
import ayla.chat.session.ConversationContextBridge;
import ayla.finance.FinanceBridgeController;
import ayla.finance.FinanceAgentLedger.BatchLine;
import ayla.finance.FinanceAgentLedger.RecordedLine;
import ayla.finance.FinanceData;
import ayla.finance.FinanceInsights;
import ayla.household.HouseholdBridge;
import ayla.household.HouseholdData;
import ayla.household.ShoppingPriceService;
import ayla.investment.InvestmentBridge;
import ayla.memory.PersonalMemoryBridge;
import jakarta.validation.Validator;
import java.io.IOException;
import java.math.BigDecimal;
import java.text.NumberFormat;
import java.util.*;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

@Component
public class LocalTools {
    private record Function(String name, String description, Map<String, Object> parameters) {}
    private record Definition(String type, Function function) {}
    private static final TypeReference<Map<String, Object>> OBJECT = new TypeReference<>() {};
    private final JsonMapper json;
    private final Validator validator;
    private final FinanceBridgeController finance;
    private final HouseholdBridge household;
    private final InvestmentBridge investment;
    private final CalendarBridge calendar;
    private final AlarmBridge alarm;
    private final PersonalMemoryBridge memory;
    private final ConversationContextBridge context;
    private final ToolActionReceipt receipts;
    private final ayla.auth.AuthService auth;
    private final List<Definition> definitions;
    private final Map<String, Definition> allowed = new HashMap<>();

    public LocalTools(JsonMapper json, Validator validator, FinanceBridgeController finance,
                      HouseholdBridge household, InvestmentBridge investment, CalendarBridge calendar,
                      AlarmBridge alarm, PersonalMemoryBridge memory, ConversationContextBridge context,
                      ToolActionReceipt receipts, ayla.auth.AuthService auth) throws IOException {
        this.json = json;
        this.validator = validator;
        this.finance = finance;
        this.household = household;
        this.investment = investment;
        this.calendar = calendar;
        this.alarm = alarm;
        this.memory = memory;
        this.context = context;
        this.receipts = receipts;
        this.auth = auth;
        try (var input = new ClassPathResource("ollama-tools.json").getInputStream()) {
            definitions = List.copyOf(json.readValue(input, new TypeReference<List<Definition>>() {}));
        }
        definitions.forEach(definition -> allowed.put(definition.function().name(), definition));
    }

    List<?> definitions(List<String> names) {
        return names.stream().map(allowed::get).filter(Objects::nonNull).toList();
    }

    List<String> toolNames() {
        return definitions.stream().map(definition -> definition.function().name()).toList();
    }

    String catalog() {
        return String.join(", ", toolNames());
    }

    /** Compact lexical capability retrieval for the first planning step. */
    List<String> candidates(String message) {
        String text=java.text.Normalizer.normalize(Objects.toString(message,""),java.text.Normalizer.Form.NFD)
                .replaceAll("\\p{M}","").toLowerCase(Locale.ROOT);
        var groups=new LinkedHashSet<String>();
        if(text.matches("(?s).*(saldo|gasto|gastei|despesa|receita|recebi|finance|dinheiro|reais|centavos|lancamento|pag[ouei]).*")) groups.add("finance");
        if(text.matches("(?s).*(agenda|compromisso|consulta|reuniao|calendario|agend|remarc|evento).*")) groups.add("calendar");
        if(text.matches("(?s).*(alarme|lembrete|me avisa|notifica).*")) groups.add("alarm");
        if(text.matches("(?s).*(lista|compras|comprar|despensa|estoque|mercado|carrinho).*")) groups.add("household");
        if(text.matches("(?s).*(investimento|investir|aporte|resgate|cdb|tesouro|carteira).*")) groups.add("investment");
        if(text.matches("(?s).*(memoria|lembr[ae]|esqueci|recorda|preferencia|gosto).*")) groups.add("memory");
        if(text.matches("(?s).*(historico|conversa anterior|outra conversa).*")) groups.add("context");
        if(groups.isEmpty()) return toolNames();
        return definitions.stream().map(definition->definition.function().name())
                .filter(name->groups.stream().anyMatch(group->switch(group){
                    case "finance" -> name.startsWith("finance_");
                    case "calendar" -> name.startsWith("calendar_");
                    case "alarm" -> name.startsWith("alarm_");
                    case "household" -> name.startsWith("household_");
                    case "investment" -> name.startsWith("investment_");
                    case "memory" -> name.startsWith("personal_memory_");
                    case "context" -> name.startsWith("conversation_");
                    default -> false;
                })).toList();
    }

    String group(String name) { return groupOf(name); }

    Map<String,Object> parameters(String name) { return allowed.get(name).function().parameters(); }

    boolean validArguments(String name, Map<String,Object> args) {
        return args != null && allowed.containsKey(name) && valid(parameters(name), normalize(name, args));
    }

    /**
     * O modelo local costuma mandar o valor como número ("amount": 15) e esquecer a unidade quando o valor
     * já a declara ("R$ 7,00"). Java normaliza antes de validar para não rejeitar um pedido correto.
     */
    private Map<String,Object> normalize(String name, Map<String,Object> args) {
        if (args == null || !allowed.containsKey(name)) return args;
        return normalize(parameters(name), args);
    }

    @SuppressWarnings("unchecked")
    private static Map<String,Object> normalize(Map<?,?> schema, Map<String,Object> args) {
        if (!(schema.get("properties") instanceof Map<?,?> properties)) return args;
        var normalized = new LinkedHashMap<>(args);
        for (var field : properties.entrySet()) {
            String key = field.getKey().toString();
            if (!normalized.containsKey(key) || !(field.getValue() instanceof Map<?,?> definition)) continue;
            Object value = normalized.get(key);
            if (value == null) continue;
            String type = Objects.toString(definition.get("type"), "");
            if ("string".equals(type) && value instanceof Number number) {
                value = number instanceof java.math.BigDecimal decimal
                        ? decimal.stripTrailingZeros().toPlainString() : String.valueOf(number);
                normalized.put(key, value);
            } else if (("integer".equals(type) || "number".equals(type)) && value instanceof String text) {
                try {
                    if ("integer".equals(type)) normalized.put(key, Long.valueOf(text.strip()));
                    else normalized.put(key, Double.valueOf(text.strip()));
                } catch (NumberFormatException notANumber) {
                    // Mantém o valor como está para a validação reportar o campo.
                }
            }
            if ("object".equals(type) && value instanceof Map<?,?> nested)
                normalized.put(key, normalize(definition, (Map<String,Object>) nested));
            else if ("array".equals(type) && value instanceof List<?> list
                    && definition.get("items") instanceof Map<?,?> items) {
                var entries = new ArrayList<Object>();
                for (Object item : list)
                    entries.add(item instanceof Map<?,?> row ? normalize(items, (Map<String,Object>) row) : item);
                normalized.put(key, entries);
            }
        }
        if (normalized.get("amount") instanceof String amount && !normalized.containsKey("unit")
                && properties.containsKey("unit")) {
            String unit = unitOf(amount);
            if (unit != null) normalized.put("unit", unit);
        }
        return normalized;
    }

    /** R$, "reais" e decimal com até duas casas são reais; "centavos" é centavos; inteiro isolado continua em aberto. */
    private static String unitOf(String amount) {
        String text = amount.strip().toLowerCase(Locale.ROOT);
        if (text.matches("(?s).*\\bcentavos?\\b.*")) return "CENTAVOS";
        if (text.contains("r$") || text.matches("(?s).*\\breais?\\b.*")) return "REAIS";
        if (text.matches("[0-9]{1,3}(?:\\.[0-9]{3})+(?:,[0-9]{1,2})?")) return "REAIS";
        if (text.matches("(?s).*[.,][0-9]{1,2}\\D*$")) return "REAIS";
        return null;
    }

    private static String groupOf(String name) {
        return switch (name.substring(0, name.indexOf('_'))) {
            case "finance" -> "financeiro";
            case "investment" -> "investimentos";
            case "household" -> "compras";
            case "calendar" -> "agenda";
            case "alarm" -> "alarmes";
            case "personal" -> "memoria";
            case "conversation" -> "historico";
            default -> throw new IllegalArgumentException("Grupo de ferramentas desconhecido: " + name);
        };
    }


    record Outcome(boolean success, Object data, String error) {}

    Outcome invoke(String name, Map<String, Object> args, String user, String session, UUID turn) {
        var definition = allowed.get(name);
        if (definition == null) return failure("Ferramenta desconhecida.");
        args = normalize(name, args);
        if (args == null || !valid(definition.function().parameters(), args)) return failure("Preencha os campos conforme o esquema da ferramenta.");
        ChatJobContext.checkpoint();
        int separator = name.indexOf('_');
        String domain = name.substring(0, separator);
        String operation = name.substring(separator + 1);
        if (name.startsWith("personal_memory_")) {
            domain = "memory";
            operation = name.substring("personal_memory_".length());
        }
        auth.requireActiveAgentSession(user, session);
        if (AgentActionReceipts.mutation(domain, operation)
                || "calendar".equals(domain) && Set.of("plan", "plan_clear", "google_connect").contains(operation))
            ChatJobContext.beforeInference();
        Object result;
        try {
            result = switch (domain) {
                case "finance" -> switch (operation) {
                    case "record_batch" -> finance.recordBatch(session, input(args, FinanceBridgeController.BatchCommand.class));
                    case "change_batch" -> finance.changeBatch(session, input(args, FinanceBridgeController.ChangeBatchCommand.class));
                    default -> finance(operation, session, args);
                };
                case "investment" -> investment.execute(session, operation, input(args, InvestmentBridge.Command.class));
                case "household" -> household(operation, session, turn, args);
                case "calendar" -> calendar.execute(session, operation, input(args, CalendarBridge.Command.class));
                case "alarm" -> alarm.execute(session, operation, input(args, AlarmBridge.Command.class));
                case "memory" -> memory.execute(session, operation, input(args, PersonalMemoryBridge.Command.class));
                case "conversation" -> "history_search".equals(operation)
                        ? context.history(session, input(args, ConversationContextBridge.Search.class))
                        : context.search(session, input(args, ConversationContextBridge.Search.class));
                default -> throw new IllegalStateException("Domínio de ferramenta sem executor: " + domain);
            };
        } catch (ayla.finance.FinanceException error) {
            return failure(error.getMessage());
        } catch (ayla.household.HouseholdException error) {
            return failure(error.getMessage());
        } catch (ayla.localmodel.LocalModelException error) {
            return failure(error.getMessage());
        } catch (IllegalArgumentException error) {
            return failure("Os argumentos da ferramenta têm formato inválido.");
        }
        receipts.record(session, domain, operation, result);
        return new Outcome(true, result, null);
    }

    private Object finance(String operation, String session, Map<String,Object> args) {
        var forwarded = new LinkedHashMap<>(args);
        forwarded.remove("view");
        if ("list".equals(operation)) {
            String description = (String) forwarded.remove("description");
            boolean partial = Boolean.TRUE.equals(forwarded.remove("partial"));
            boolean latest = Boolean.TRUE.equals(forwarded.remove("latest"));
            var amount = (Number) forwarded.remove("amountCents");
            return finance.execute(session, operation, input(forwarded, FinanceBridgeController.Command.class),
                    description, partial, latest, amount == null ? null : amount.longValue());
        }
        return finance.execute(session, operation, input(forwarded, FinanceBridgeController.Command.class));
    }

    private Object household(String operation, String session, UUID turn, Map<String, Object> args) {
        return switch (operation) {
            case "update_item" -> household.updateItem(session, turn, input(args, HouseholdBridge.ItemUpdate.class));
            case "price_item" -> household.priceItem(session, turn, (String)args.get("name"),
                    ayla.finance.FinanceAgentLedger.cents((String)args.get("amount"), ayla.finance.FinanceAgentLedger.Unit.REAIS));
            case "list" -> household.list(session, input(args, HouseholdBridge.Read.class));
            case "apply" -> household.apply(session, turn, input(args, HouseholdBridge.Apply.class));
            case "checkout" -> household.checkout(session, input(args, HouseholdData.Checkout.class));
            case "purchases" -> household.purchases(session, input(args, HouseholdBridge.Purchases.class));
            case "price_history" -> household.priceHistory(session, input(args, HouseholdBridge.PriceQuery.class));
            case "price_products" -> household.priceProducts(session, input(args, HouseholdBridge.PriceQuery.class));
            case "price_compare" -> household.priceCompare(session, input(args, ShoppingPriceService.CompareInput.class));
            case "cart" -> household.cart(session, args);
            case "cart_prices" -> household.cartPrices(session, args);
            default -> throw new IllegalStateException("Operação de despensa sem executor: " + operation);
        };
    }

    /** Converte as falhas internas do financeiro numa pergunta ou aviso que a pessoa entende. */
    private String financeError(String name, Map<String,Object> args, String error) {
        String message = Objects.toString(error, "Não consegui concluir essa ação no financeiro.");
        if (message.startsWith("Falta o valor")) return "Esse valor é em reais ou centavos?";
        if (message.startsWith("Preencha os campos") || message.startsWith("Os argumentos")) {
            var normalized = normalize(name, args);
            var missing = required(name).stream()
                    .filter(field -> normalized == null || normalized.get(field) == null).toList();
            if (missing.equals(List.of("unit"))) return "Esse valor é em reais ou centavos?";
            if (missing.contains("amount")) return "Qual foi o valor exato?";
            if (missing.contains("description")) return "Com o que você gastou ou de onde veio esse dinheiro?";
            if (name.contains("update") || name.contains("delete") || name.contains("change_batch"))
                return "Não consegui identificar qual lançamento você quis mexer. Me diz o nome, o dia ou o valor?";
            return "Faltam dados pra registrar: valor, unidade, descrição e categoria. Me conta o que faltou?";
        }
        if (message.startsWith("Consulte o lançamento"))
            return "Não sei qual lançamento você quis mexer. Me diz o nome, o dia ou o valor dele?";
        return message;
    }

    private List<String> required(String name) {
        var definition = allowed.get(name);
        if (definition == null) return List.of();
        var schema = definition.function().parameters();
        return schema.get("required") instanceof List<?> required
                ? required.stream().map(Object::toString).toList() : List.of();
    }

    private static final String REPEAT_STOP =
            "Esta chamada já foi executada neste turno. Use os dados já recebidos e escreva a resposta final agora, sem novas chamadas.";

    Optional<String> userReply(String name, Map<String,Object> args, Outcome result) {
        if (!result.success()) {
            if (name.startsWith("finance_")) return Optional.of(financeError(name, args, result.error()));
            if ("household_price_item".equals(name))
                return Optional.of(result.error().contains("mais de um produto")
                        ? "Qual item da lista você quer atualizar?"
                        : result.error().startsWith("Não encontrei")
                        ? result.error() : "Não consegui atualizar esse preço. Confira o item e o valor.");
            return Optional.empty();
        }
        if ("finance_record".equals(name) && result.data() instanceof Map<?,?> data) {
            if (data.get("entry") instanceof FinanceData.Entry entry) return Optional.of(entryReply(entry));
            if (data.get("shoppingItem") instanceof HouseholdData.ShoppingItem item) return Optional.of(priceReply(item));
        }
        if ("finance_record_batch".equals(name) && result.data() instanceof FinanceBridgeController.BatchResult batch)
            return Optional.of(String.join(" ", batch.items().stream()
                    .map(line -> line.entry()!=null ? entryReply(line.entry()) : priceReply(line.shoppingItem())).toList()));
        if ("finance_change_batch".equals(name) && result.data() instanceof FinanceBridgeController.ChangeBatchResult batch)
            return Optional.of("Pronto, fiz essas mudanças no Financeiro:\n" + String.join("\n", batch.items().stream()
                    .map(line -> {
                        var entry = line.entry();
                        return line.action() == FinanceBridgeController.ChangeAction.DELETE
                                ? "- Apaguei “" + entry.description() + "” (" + brl(entry.amountCents()) + ")."
                                : "- “" + entry.description() + "” ficou em " + entry.category() + ".";
                    }).toList()));
        if (name.equals("finance_get") && result.data() instanceof FinanceData.Entry entry)
            return Optional.of(entry.description() + " ficou em " + brl(entry.amountCents()) + ".");
        if (result.data() instanceof Map<?,?> data && data.get("entry") instanceof FinanceData.Entry entry) {
            if (name.equals("finance_update"))
                return Optional.of("Pronto, atualizei “" + entry.description() + "”. Ficou em "
                        + brl(entry.amountCents()) + ", na categoria " + entry.category() + ".");
            if (name.equals("finance_delete"))
                return Optional.of("Apaguei o lançamento “" + entry.description() + "” de " + brl(entry.amountCents()) + ".");
        }
        if (name.equals("finance_forecast") && result.data() instanceof FinanceInsights.Forecast forecast) {
            if (forecast.monthsUsed() == 0)
                return Optional.of("Ainda não tenho lançamentos de meses fechados pra fazer uma previsão pro próximo mês.");
            var month = java.time.YearMonth.parse(forecast.month()).format(
                    java.time.format.DateTimeFormatter.ofPattern("MMMM 'de' yyyy", Locale.forLanguageTag("pt-BR")));
            return Optional.of("Pra " + month + ", minha estimativa é de " + brl(forecast.incomeCents())
                    + " entrando e " + brl(forecast.expenseCents()) + " saindo. "
                    + (forecast.netCents() < 0 ? "Faltariam " : "Sobrariam ") + brl(Math.abs(forecast.netCents()))
                    + ". Usei a média " + (forecast.monthsUsed() == 1 ? "de um mês fechado." : "de " + forecast.monthsUsed() + " meses fechados."));
        }
        if ("household_price_item".equals(name) && result.data() instanceof HouseholdData.ShoppingItem item)
            return Optional.of(priceReply(item));
        if ("household_update_item".equals(name) && result.data() instanceof HouseholdData.ShoppingItem item)
            return Optional.of("Atualizei " + item.name() + " na sua lista de compras.");
        if ("finance_summary".equals(name) && result.data() instanceof FinanceData.Summary summary) {
            String filter = args.get("category") instanceof String category ? " na categoria " + category : "";
            return Optional.of(switch (Objects.toString(args.get("view"), "TOTALS")) {
                case "BALANCE" -> args.containsKey("asOf") ? "Seu saldo em " + summary.to().format(DATE)
                        + " era de " + brl(summary.balanceCents()) + "." : "Seu saldo é de " + brl(summary.balanceCents()) + ".";
                case "EXPENSES" -> "Você gastou " + brl(summary.period().expenseCents()) + filter + " " + period(summary.from(),summary.to()) + ".";
                case "INCOME" -> "Você recebeu " + brl(summary.period().incomeCents()) + filter + " " + period(summary.from(),summary.to()) + ".";
                case "BUDGET" -> "Você não tem um limite de orçamento mensal cadastrado. " + totals(summary);
                default -> totals(summary);
            });
        }
        if ("finance_list".equals(name) && result.data() instanceof FinanceData.Entries entries) {
            if (entries.items().isEmpty()) return Optional.of("Não achei nenhum lançamento" + listFilter(args) + ".");
            var dateFormat = "TIMES".equals(args.get("view")) ? DATE_TIME : DATE;
            var rows = entries.items().stream().map(entry -> "- " + entry.description() + " · " + brl(entry.amountCents())
                    + " · " + entry.category() + " · " + entry.occurredAt().atZoneSameInstant(
                    ayla.finance.FinanceService.ZONE).format(dateFormat)).toList();
            if (Boolean.TRUE.equals(args.get("latest")) && entries.items().size() == 1) {
                var entry = entries.items().getFirst();
                return Optional.of(("INCOME".equals(args.get("type")) ? "O último recebimento foi “"
                        : "O último lançamento foi “") + entry.description() + "” de "
                        + brl(entry.amountCents()) + ", em " + entry.category() + ".");
            }
            return Optional.of("Aqui estão os lançamentos que achei:\n" + String.join("\n", rows)
                    + (entries.total() > entries.items().size() ? "\n\nA consulta encontrou " + entries.total() + " lançamentos no total." : ""));
        }
        if ("household_list".equals(name) && result.data() instanceof Map<?,?> list && list.containsKey("frontendUrl") && list.get("items") instanceof List<?> items)
            return Optional.of(shoppingList(list, items));
        return Optional.empty();
    }

    private static final java.time.format.DateTimeFormatter DATE = java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final java.time.format.DateTimeFormatter DATE_TIME = java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy 'às' HH:mm");

    /** Mostra o período ou filtro usado para a pessoa conferir se era esse mesmo o intervalo pedido. */
    private static String listFilter(Map<String,Object> args) {
        String from = args.get("from") instanceof String value ? value : null;
        String to = args.get("to") instanceof String value ? value : null;
        if (from != null || to != null) {
            String start = from == null ? "o início" : java.time.LocalDate.parse(from).format(DATE);
            String end = to == null ? "hoje" : java.time.LocalDate.parse(to).format(DATE);
            return " entre " + start + " e " + end;
        }
        if (args.get("category") instanceof String category) return " na categoria " + category;
        if (args.get("description") instanceof String description) return " com “" + description + "”";
        if (args.get("type") instanceof String type)
            return " de " + ("INCOME".equals(type) ? "recebimentos" : "gastos");
        return " com esse filtro";
    }

    private static String period(java.time.LocalDate from, java.time.LocalDate to) {
        return from.equals(to) ? "em " + from.format(DATE) : "de " + from.format(DATE) + " a " + to.format(DATE);
    }

    private static String totals(FinanceData.Summary summary) {
        return "Saldo atual de " + brl(summary.balanceCents()) + ". "
                + "No período " + period(summary.from(), summary.to()) + ", entraram "
                + brl(summary.period().incomeCents()) + " e saíram " + brl(summary.period().expenseCents()) + ".";
    }

    private static String entryReply(FinanceData.Entry entry) {
        return "Registrei " + entry.description() + " como "
                + (entry.type()==FinanceData.Type.INCOME ? "receita" : "despesa")
                + " de " + brl(entry.amountCents()) + " em " + entry.category() + ".";
    }

    private static String priceReply(HouseholdData.ShoppingItem item) {
        return "Atualizei o preço de " + item.name() + " no carrinho para " + brl(item.totalPriceCents()) + ".";
    }

    private static String shoppingList(Map<?,?> list, List<?> items) {
        var answer=new StringBuilder(items.isEmpty() ? "Sua lista de compras está vazia." : "Na sua lista de compras:");
        for (Object value : items) {
            if (!(value instanceof HouseholdData.ShoppingItem item)) continue;
            answer.append("\n- ").append(item.name());
            if (item.quantity()!=null && item.unit()!=null)
                answer.append(" · ").append(item.quantity().stripTrailingZeros().toPlainString().replace('.', ',')).append(' ')
                        .append(switch (item.unit()) { case UN -> "un."; case PACOTE -> "pacote(s)"; default -> item.unit().name().toLowerCase(Locale.ROOT); });
            if (item.totalPriceCents()!=null) answer.append(" · ").append(brl(item.totalPriceCents()));
            if (item.status()==HouseholdData.Status.IN_CART) answer.append(" · no carrinho");
            if (item.status()==HouseholdData.Status.PURCHASED) answer.append(" · comprado");
        }
        if (list.get("total") instanceof Number total && total.longValue()>items.size())
            answer.append("\n\nA lista completa tem ").append(total).append(" itens.");
        if (list.get("frontendUrl") instanceof String url) answer.append("\n\n[Abrir lista de compras](").append(url).append(")");
        return answer.toString();
    }

    String encode(String name, Outcome outcome, boolean repeated) {
        if (!outcome.success()) {
            var failure = new LinkedHashMap<String, Object>();
            failure.put("success", false);
            failure.put("error", outcome.error());
            if (repeated) failure.put("instruction", REPEAT_STOP);
            return json.writeValueAsString(failure);
        }
        Object data = json.readValue(json.writeValueAsString(outcome.data()), Object.class);
        var result = new LinkedHashMap<String, Object>();
        result.put("success", true);
        result.put("data", formatMoney(data));
        if ("finance_record".equals(name) && outcome.data() instanceof Map<?,?> record
                && "SHOPPING".equals(record.get("destination"))) {
            result.put("instruction", "O preço foi atualizado no carrinho e nenhuma despesa avulsa foi criada. Confirme só a atualização do carrinho.");
        } else if ("finance_record_batch".equals(name)) {
            result.put("instruction", "Confirme cada item conforme o resultado: lançamento financeiro ou atualização do carrinho. Não repita o lote.");
        } else if ("finance_change_batch".equals(name)) {
            result.put("instruction", "Confirme as mudanças gravadas em cada lançamento. Não repita o lote.");
        } else if ("finance_record".equals(name)) {
            result.put("instruction", "Gravação concluída. Confirme brevemente com este resultado; não repita a gravação.");
        } else if ("finance_summary".equals(name)) {
            result.put("instruction", "Pedido de saldo/totais atendido. Use estes valores na resposta final; não repita esta consulta.");
        } else if ("finance_list".equals(name)) {
            result.put("instruction", "Use estes itens. Se a lista foi consultada para editar ou excluir, confirme o alvo antes de prosseguir e pergunte caso haja ambiguidade.");
        } else if ("finance_get".equals(name)) {
            result.put("instruction", "Use este registro na resposta final; não repita esta consulta nem busque os mesmos ids de novo.");
        } else if ("household_list".equals(name) && outcome.data() instanceof Map<?,?> list && list.containsKey("frontendUrl")) {
            result.put("instruction", "Ao apresentar a lista solicitada, mostre os itens e inclua frontendUrl em uma linha própria.");
        } else if ("household_checkout".equals(name)) {
            result.put("instruction", "O checkout já atualizou o estoque e registrou a despesa quando devida. Não grave outra despesa.");
        }
        if (repeated) result.put("instruction", REPEAT_STOP);
        return json.writeValueAsString(result);
    }

    private static Object formatMoney(Object value) {
        if (value instanceof Map<?, ?> map) {
            var result = new LinkedHashMap<String, Object>();
            map.forEach((key, item) -> {
                String field = key.toString();
                if (field.endsWith("Cents") && item instanceof Number number) {
                    result.put(field.substring(0, field.length() - 5), brl(number));
                } else result.put(field, formatMoney(item));
            });
            return result;
        }
        if (value instanceof List<?> list) return list.stream().map(LocalTools::formatMoney).toList();
        return value;
    }

    private static String brl(Number cents) {
        return NumberFormat.getCurrencyInstance(Locale.forLanguageTag("pt-BR"))
                .format(new BigDecimal(cents.toString()).movePointLeft(2));
    }

    private <T> T input(Map<String, Object> args, Class<T> type) {
        T value = json.convertValue(args, type);
        if (!validator.validate(value).isEmpty()) throw new IllegalArgumentException("Argumentos inválidos");
        return value;
    }

    Map<String, Object> arguments(Object value) {
        try {
            if (value instanceof Map<?, ?>) return json.convertValue(value, OBJECT);
            if (value instanceof String text) return json.readValue(text, OBJECT);
        } catch (RuntimeException invalid) {
            return null;
        }
        return null;
    }

    private static Outcome failure(String message) {
        return new Outcome(false, null, Objects.toString(message, "Falha na ferramenta."));
    }

    static boolean valid(Map<?, ?> schema, Object value) {
        if (schema.get("enum") instanceof List<?> choices && !choices.contains(value)) return false;
        return switch (Objects.toString(schema.get("type"), "")) {
            case "object" -> value instanceof Map<?, ?> map && validObject(schema, map);
            case "array" -> value instanceof List<?> list
                    && within(schema, list.size(), "minItems", "maxItems")
                    && (!(schema.get("items") instanceof Map<?, ?> items) || list.stream().allMatch(item -> valid(items, item)));
            case "string" -> value instanceof String text && within(schema, text.length(), "minLength", "maxLength");
            case "boolean" -> value instanceof Boolean;
            case "integer" -> value instanceof Number number && Math.rint(number.doubleValue()) == number.doubleValue()
                    && within(schema, number.doubleValue(), "minimum", "maximum");
            case "number" -> value instanceof Number number && within(schema, number.doubleValue(), "minimum", "maximum");
            default -> true;
        };
    }

    private static boolean validObject(Map<?, ?> schema, Map<?, ?> args) {
        if (!within(schema, args.size(), "minProperties", "maxProperties")) return false;
        if (schema.get("required") instanceof List<?> required && required.stream().anyMatch(key -> args.get(key) == null))
            return false;
        if (!(schema.get("properties") instanceof Map<?, ?> properties)) return true;
        for (var entry : args.entrySet()) {
            Object definition = properties.get(entry.getKey());
            if (definition instanceof Map<?, ?> field) {
                if (!valid(field, entry.getValue())) return false;
            } else if (Boolean.FALSE.equals(schema.get("additionalProperties"))) return false;
        }
        return true;
    }

    private static boolean within(Map<?, ?> schema, double value, String min, String max) {
        return Double.isFinite(value) && (!(schema.get(min) instanceof Number number) || value >= number.doubleValue())
                && (!(schema.get(max) instanceof Number number) || value <= number.doubleValue());
    }
}
