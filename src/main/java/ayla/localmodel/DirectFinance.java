package ayla.localmodel;

import ayla.finance.FinanceCategories;
import ayla.finance.FinanceAgentLedger;
import ayla.finance.FinanceException;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/** Extracts arguments for simple financial messages after the model selects an operation. */
final class DirectFinance {
    private static final String VALUE = "(R\\$\\s*)?([0-9]{1,3}(?:\\.[0-9]{3}){1,4}(?:,[0-9]{1,2})?"
            + "|[0-9]{1,13}(?:[.,][0-9]{1,2})?)(?:\\s+(real|reais|centavos?))?";
    private static final String NAME = "([\\p{L}][\\p{L} '\\-]{0,79}?)";
    private static final int FLAGS = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;
    private static final Pattern GREETING = Pattern.compile(
            "^(?:(?:oi|olá|ola|olha)[,.!]? +(?:ayla[,.!]? +)?|ayla[,.!]? +)", FLAGS);
    private static final Pattern AMOUNT_FIRST = Pattern.compile(
            "(?:(?:eu )?(gaste(?:i)?|paguei|recebi) |(?:registra|registre|anota|anote) (?:um |uma )?"
                    + "(gasto|despesa|receita|recebimento) de )" + VALUE + "(?: hoje| agora)?"
                    + "\\s+(?:com|em|de|por|no|na|pelo|pela|do|da)\\s+" + NAME + "[.!]?", FLAGS);
    private static final Pattern PURCHASE = Pattern.compile(
            "(?:eu )?(?:comprei|paguei) (?:(?:um|uma|o|a) )?" + NAME + " (?:de |por |por um total de )?"
                    + VALUE + "[.!]?", FLAGS);
    private static final Pattern UNIT_REPLY = Pattern.compile("(?:(?:foi|foram) )?(?:em )?(real|reais|centavos?)[.!]?", FLAGS);
    private static final Pattern VALUE_REPLY = Pattern.compile("(?:foi |foram |custou )?" + VALUE + "[.!]?", FLAGS);
    private static final Pattern UPDATE = Pattern.compile(
            "(?:corrija|corrige|atualize|atualiza|mude|muda|altere|altera) o (?:valor do )?lan[çc]amento "
                    + NAME + " para " + VALUE + "[.!]?", FLAGS);
    private static final Pattern DELETE = Pattern.compile(
            "(?:exclua|exclui|apague|apaga|delete|deleta|remova|remove) o (?:lan[çc]amento|registro)"
                    + " (?:(?:do|da|de) )?" + NAME + "[.!]?", FLAGS);
    private static final String LAST = "[úu]ltimo (?:lan[çc]amento|registro|recebimento|recebido|gasto|despesa|pagamento)";
    private static final Pattern RECEIVED = Pattern.compile("\\b(?:receb\\w*|entrou)\\b", FLAGS);
    private static final Pattern LATEST_REFERENCE = Pattern.compile(
            "(?:(?:me )?(?:mostre|mostra|liste|lista|qual foi|qual) )?(?:o |meu )" + LAST
                    + "(?: (?:de|no valor de) " + VALUE + ")?"
                    + "(?:[.,]? foi (?:colocado|classificado) como [\\p{L} ]+?)?"
                    + "(?:[.,]? (?:e )?[ée] (?:um |uma )?" + NAME + ")?[.!?]?", FLAGS);
    private static final Pattern LIST = Pattern.compile(
            "(?:(?:me )?(?:mostre|mostra|liste|lista|veja|ver) |quais s[ãa]o )?(?:os |meus |os meus )?"
                    + "(?:lan[çc]amentos|registros do financeiro|extrato(?: financeiro)?)[.!?]?", FLAGS);
    private static final String CHANGE_CATEGORY =
            "(?:troca|troque|muda|mude|altera|altere|corrige|corrija|atualiza|atualize)(?: s[óo])? as? categorias?";
    private static final String NAMED_ENTRY =
            "(?:lan[çc]amento|registro|gasto|despesa|receita) (?:(?:do|da|de|com) )?" + NAME;
    private static final Pattern CATEGORY = Pattern.compile(
            CHANGE_CATEGORY + "(?: do " + LAST + ")? (?:para|pra) " + NAME + "[.!]?", FLAGS);
    private static final Pattern CATEGORY_BY_NAME = Pattern.compile(
            "(?:n[oa] " + NAMED_ENTRY + ", " + CHANGE_CATEGORY
                    + "|" + CHANGE_CATEGORY + " d[oa] " + NAMED_ENTRY + ") (?:para|pra) " + NAME + "[.!]?", FLAGS);
    private static final Pattern NATURAL_CATEGORY = Pattern.compile(
            "(?:o|a) " + NAME + " (?:ainda )?(?:é|e|fica|ficou) (?:na categoria )?" + NAME + "[.!]?", FLAGS);
    private static final Pattern EXPLICIT_LATEST_CATEGORY = Pattern.compile("\\bdo " + LAST + "\\b", FLAGS);
    private static final Pattern CATEGORY_COMMAND = Pattern.compile("^" + CHANGE_CATEGORY + " ", FLAGS);
    private static final Pattern CATEGORY_LINE = Pattern.compile(
            "(?:(?:o|a|do|da|de) )?" + NAME + " (?:para|pra|[ée]) (?:(?:o|a) )?" + NAME, FLAGS);
    private static final Pattern DELETE_COMMAND = Pattern.compile(
            "^(?:apague|apaga|exclua|exclui|remova|remove|delete|deleta) (?:os? |as? )?"
                    + "(?:lan[çc]amentos?|registros?|gastos?|despesas?|receitas?) ", FLAGS);
    private static final Pattern TARGET_PREFIX = Pattern.compile(
            "^(?:(?:o|a) )?(?:(?:registro|lan[çc]amento) )?(?:(?:do|da|de) )?", FLAGS);
    private static final Pattern REPEAT_PURCHASE = Pattern.compile("^(?:eu )?(comprei|paguei) ", FLAGS);
    private static final Pattern BATCH_SEPARATOR = Pattern.compile(", | e ", FLAGS);
    private static final Pattern MODIFIERS = Pattern.compile(
            "\\b(?:e|ou|se|mas|ontem|hoje|amanha|anteontem|mes|semana|segunda|terca|quarta|quinta|sexta|sabado|domingo"
                    + "|passad[oa]s?|atras|depois|antes|parcelad[oa]s?|aproximadamente|tambem|nao|talvez|acho|cada|anote|anota|registra|"
                    + "registrei|anotei|lancamento|apague|apaga|exclua|remove|delete|por favor|na lista|no carrinho"
                    + "|caixinha|investimento|aporte|resgate|financiamento|pode|preciso|quero|sem registrar|agora)\\b");

    record Request(String tool, Map<String, Object> arguments, String target, Map<String,Object> lookup) {
        Request(String tool, Map<String, Object> arguments, String target) {
            this(tool, arguments, target, target == null ? Map.of() : Map.of("description", target, "partial", true, "size", 2));
        }

        String question() {
            return tool.equals("finance_record") && !arguments.containsKey("unit")
                    ? "O valor de “" + arguments.get("description") + "” foi " + arguments.get("amount")
                    + " reais ou " + arguments.get("amount") + " centavos?" : null;
        }
    }

    static Request match(String message) {
        return match(message, false);
    }

    static Request match(String message, boolean previousLatest) {
        return match(message, previousLatest ? latestLookup() : Map.of());
    }

    static Request match(String message, Map<String,Object> previousLookup) {
        if (message.length() > 240) return null;
        String raw = raw(message);
        var latest = LATEST_REFERENCE.matcher(raw);
        if (latest.matches()) {
            var lookup = latestLookup(raw);
            if (lookup.isEmpty()) return null;
            if (RECEIVED.matcher(normalize(raw)).find()) lookup = withIncome(lookup);
            if (lookup.containsKey("amountCents") && latest.group(4) != null) {
                var known = FinanceCategories.canonical(latest.group(4));
                if (known.isPresent())
                    return new Request("finance_update", Map.of("category", known.get()), null, lookup);
            }
            return new Request("finance_list", lookup, null);
        }
        if (raw.matches("(?s).*[\\r\\n!?].+[\\p{L}0-9].*")) return null;
        if (LIST.matcher(raw).matches()) return new Request("finance_list", Map.of("size", 10), null);
        var category = CATEGORY.matcher(raw);
        if (category.matches() && (!previousLookup.isEmpty() || EXPLICIT_LATEST_CATEGORY.matcher(raw).find())) {
            var known = FinanceCategories.canonical(category.group(1));
            if (known.isPresent())
                return new Request("finance_update", Map.of("category", known.get()), null,
                        EXPLICIT_LATEST_CATEGORY.matcher(raw).find() ? latestLookup() : previousLookup);
        }
        var namedCategory = CATEGORY_BY_NAME.matcher(raw);
        if (namedCategory.matches()) {
            String target = namedCategory.group(1) == null ? namedCategory.group(2) : namedCategory.group(1);
            var known = FinanceCategories.canonical(namedCategory.group(3));
            if (safeName(target) && known.isPresent())
                return new Request("finance_update", Map.of("category", known.get()), target);
        }
        var naturalCategory = NATURAL_CATEGORY.matcher(raw);
        if (naturalCategory.matches()) {
            String target = naturalCategory.group(1).strip();
            var known = FinanceCategories.canonical(naturalCategory.group(2));
            if (safeName(target) && known.isPresent())
                return new Request("finance_update", Map.of("category", known.get()), target);
        }
        String current = raw.replaceFirst("(?iu) (?:agora|hoje)([.!]?)$", "$1");
        var record = AMOUNT_FIRST.matcher(current);
        if (record.matches() && safeName(record.group(6))) {
            String action = record.group(1) == null ? record.group(2) : record.group(1);
            String type = switch (action.toLowerCase(Locale.ROOT)) {
                case "recebi", "receita", "recebimento" -> "INCOME";
                default -> "EXPENSE";
            };
            return record(type, record.group(6), amount(record.group(3), record.group(4), record.group(5)));
        }
        var purchase = PURCHASE.matcher(current);
        if (purchase.matches() && safeName(purchase.group(1)))
            return record("EXPENSE", purchase.group(1), amount(purchase.group(2), purchase.group(3), purchase.group(4)));
        var update = UPDATE.matcher(raw);
        if (update.matches() && safeName(update.group(1))) {
            var amount = amount(update.group(2), update.group(3), update.group(4));
            if (amount != null && amount.containsKey("unit")) return new Request("finance_update", amount, update.group(1));
        }
        var delete = DELETE.matcher(raw);
        if (delete.matches() && safeName(delete.group(1)))
            return new Request("finance_delete", Map.of(), delete.group(1));
        return null;
    }

    static boolean latestReference(String message) {
        return LATEST_REFERENCE.matcher(raw(message)).matches();
    }

    static Map<String,Object> latestLookup(String message) {
        var latest = LATEST_REFERENCE.matcher(raw(message));
        if (!latest.matches()) return Map.of();
        if (latest.group(2)==null) return latestLookup();
        var parsed = amount(latest.group(1), latest.group(2), latest.group(3));
        if (parsed==null) return Map.of();
        if (!parsed.containsKey("unit")) parsed = amount("R$", latest.group(2), null);
        try {
            var unit = FinanceAgentLedger.Unit.valueOf((String) parsed.get("unit"));
            return Map.of("latest", true, "size", 1, "amountCents",
                    FinanceAgentLedger.cents((String)parsed.get("amount"), unit));
        } catch (FinanceException invalid) {
            return Map.of();
        }
    }

    record Batch(String tool, List<Request> items, boolean needsFinanceContext) {}

    static Batch matchBatch(String message) {
        if (message.length() > 640) return null;
        String phrase = raw(message).replaceFirst("[.!]$", "");
        var category = CATEGORY_COMMAND.matcher(phrase);
        var delete = DELETE_COMMAND.matcher(phrase);
        boolean editing = category.find();
        boolean deleting = !editing && delete.find();
        String targets = editing ? phrase.substring(category.end()) : deleting ? phrase.substring(delete.end()) : phrase;
        var parts = BATCH_SEPARATOR.split(targets, -1);
        if (parts.length < 2 || parts.length > 8) return null;

        var items = new ArrayList<Request>();
        for (String part : parts) {
            if (deleting) {
                String target = TARGET_PREFIX.matcher(part).replaceFirst("");
                if (!target.matches(NAME) || !safeName(target)) return null;
                items.add(new Request("finance_delete", Map.of(), target));
            } else {
                var assignment = CATEGORY_LINE.matcher(part);
                if (!assignment.matches()) {
                    items.clear();
                    break;
                }
                var known = FinanceCategories.canonical(assignment.group(2));
                if (!safeName(assignment.group(1)) || known.isEmpty()) return null;
                items.add(new Request("finance_update", Map.of("category", known.get()), assignment.group(1)));
            }
        }
        if (!items.isEmpty()) return new Batch("finance_change_batch", List.copyOf(items), !editing && !deleting);
        if (editing || deleting) return null;

        var purchase = REPEAT_PURCHASE.matcher(parts[0]);
        String repeated = purchase.find() ? purchase.group(1) + " " : "";
        for (int i = 0; i < parts.length; i++) {
            var item = match(parts[i]);
            if (item == null && i > 0 && !repeated.isEmpty()) item = match(repeated + parts[i]);
            if (item == null || !item.tool().equals("finance_record")) return null;
            items.add(item);
        }
        return new Batch("finance_record_batch", List.copyOf(items), false);
    }

    private static Map<String,Object> latestLookup() {
        return Map.of("latest", true, "size", 1);
    }

    /** "qual foi meu último recebido" é sobre entrada, não sobre qualquer lançamento. */
    private static Map<String,Object> withIncome(Map<String,Object> lookup) {
        var filtered = new HashMap<>(lookup);
        filtered.put("type", "INCOME");
        return Map.copyOf(filtered);
    }

    private static String raw(String message) {
        return GREETING.matcher(message.strip().replaceAll("[ \\t]+", " ")).replaceFirst("");
    }

    static Request clarify(String message, String previousMessage, String previousReply) {
        var unit = UNIT_REPLY.matcher(message.strip());
        var value = VALUE_REPLY.matcher(message.strip());
        boolean unitOnly = unit.matches();
        if (!unitOnly && !value.matches()) return null;
        var pending = match(previousMessage);
        if (pending == null || pending.question() == null || !pending.question().equals(previousReply)) return null;
        var amount = unitOnly
                ? amount(null, pending.arguments().get("amount").toString(), unit.group(1))
                : amount(value.group(1), value.group(2), value.group(3));
        if (amount == null || !amount.containsKey("unit")) return null;
        var arguments = new HashMap<>(pending.arguments());
        arguments.putAll(amount);
        return new Request(pending.tool(), arguments, null);
    }

    private static Request record(String type, String description, Map<String,Object> amount) {
        if (amount == null) return null;
        var arguments = new HashMap<>(amount);
        arguments.putAll(Map.of("type", type, "description", description,
                "category", ayla.finance.FinanceCategories.infer(description), "outsideShoppingList", true));
        return new Request("finance_record", arguments, null);
    }

    private static Map<String,Object> amount(String currency, String value, String unit) {
        boolean cents = unit != null && unit.toLowerCase(Locale.ROOT).startsWith("centavo");
        if (cents && currency != null) return null;
        if (unit == null && currency == null && !value.matches(".*[.,][0-9]{2}"))
            return Map.of("amount", value);
        String ungrouped = value.matches("[0-9]{1,3}(?:\\.[0-9]{3})+(?:,[0-9]{1,2})?") ? value.replace(".", "") : value;
        return Map.of("amount", ungrouped, "unit", cents ? "CENTAVOS" : "REAIS");
    }

    private static boolean safeName(String name) {
        return name.split(" ").length <= 6 && !MODIFIERS.matcher(normalize(name)).find();
    }

    private static String normalize(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
    }
}
