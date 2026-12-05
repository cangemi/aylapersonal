package ayla.localmodel;

import ayla.finance.FinanceCategories;
import java.text.Normalizer;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/** Converts a model's read-only interpretation into the existing finance tool arguments. */
final class FinanceQuery {
    enum Kind { EXPENSE_TOTAL, INCOME_TOTAL, TOTALS, BALANCE, BUDGET, EXPENSE_LIST, INCOME_LIST, LIST, EXPENSE_TIMES, INCOME_TIMES }
    enum Period { DEFAULT, UNRESOLVED, TODAY, YESTERDAY, TWO_DAYS_AGO, THIS_WEEK, LAST_WEEK, THIS_MONTH, LAST_MONTH, DATE, RANGE,
        MONDAY, TUESDAY, WEDNESDAY, THURSDAY, FRIDAY, SATURDAY, SUNDAY }
    record Query(String tool, Map<String, Object> arguments) {}
    private static final Pattern EXPLICIT_PERIOD = Pattern.compile(
            "\\b(?:hoje|hj|ontem|anteontem|segunda|terca|quarta|quinta|sexta|sabado|domingo|dia +[0-9]+"
                    + "|mes passado|semana passada|[0-9]{1,4}[-/][0-9]{1,2})\\b");
    private static final Pattern QUESTION_WORD = Pattern.compile("\\b(?:quanto|quando|que horas|horarios?|total)\\b");
    private static final Pattern WRITTEN_DATE = Pattern.compile(
            "(?<![0-9])(?:([0-9]{4})-([0-9]{2})-([0-9]{2})|([0-9]{1,2})/([0-9]{1,2})(?:/([0-9]{4}))?)(?![0-9/])");
    private static final Map<String, Period> NAMED_DAYS = Map.of(
            "segunda", Period.MONDAY, "terca", Period.TUESDAY, "quarta", Period.WEDNESDAY, "quinta", Period.THURSDAY,
            "sexta", Period.FRIDAY, "sabado", Period.SATURDAY, "domingo", Period.SUNDAY);
    private static final String WEEKDAY = "(segunda|terca|quarta|quinta|sexta|sabado|domingo)(?:[- ]feira)?";
    private static final Pattern LAST_WEEKDAY = Pattern.compile(
            "\\b(?:(?:ultima|ultimo) " + WEEKDAY + "|" + WEEKDAY + " passad[oa])\\b");
    private static final Pattern RELATIVE_DAY = Pattern.compile("\\b(hoje|hj|hje|ontem|anteontem)\\b");
    private static final Pattern PHRASE_SINCE = Pattern.compile("\\bdesde\\s+(hj|hje|hoje|ontem|anteontem)\\b");
    private static final Pattern PHRASE_UNTIL = Pattern.compile("\\bate\\s+(hj|hje|hoje|ontem|anteontem)\\b");
    private static final Pattern ACCOUNT_QUESTION = Pattern.compile(
            "^(?:ayla[ ,]+)?(?:(?:me (?:diz|diga|informe|fala|fale|mostra|mostre)|quero saber) )?"
                    + "(?:(?:qual (?:e )?)?(?:o )?meu saldo|(?:quanto|quando|(?:a )?que horas)"
                    + " (?:foi )?(?:que )?(?:eu )?(?:gastei|recebi(?= (?:hoje|ontem|anteontem|no dia|de salario)\\b|[.?!]*$)"
                    + "|tenho(?= (?:de dinheiro|de saldo|disponivel|agora)\\b|[.?!]*$)"
                    + "|(?:saiu|entrou) (?:da|na) minha conta)"
                    + "|(?:qual foi )?o total (?:das? |dos? )?(?:minhas? |meus? )?(?:despesas?|gastos?|receitas?|recebimentos?)"
                    + "|quais (?:foram )?(?:as |os )?(?:minhas? |meus? )?(?:despesas?|gastos?|receitas?|recebimentos?)"
                    + "|qual (?:foi )?(?:meu |o )?ultim[oa] (?:recebido|recebimento|gasto|despesa|registro|lancamento|pagamento))\\b");

    static boolean isAccountQuestion(String message) {
        return ACCOUNT_QUESTION.matcher(plain(message)).find();
    }

    static final Map<String, Object> SCHEMA = Map.of("type", "object", "additionalProperties", false,
            "required", List.of("kind", "period"), "properties", Map.of(
                    "kind", choices(Kind.values()), "period", choices(Period.values()),
                    "from", Map.of("type", "string", "description", "Data inicial ISO para DATE ou RANGE."),
                    "to", Map.of("type", "string", "description", "Data final ISO somente para RANGE."),
                    "category", Map.of("type", "string", "description", "Categoria de fato pedida pelo usuário."),
                    "description", Map.of("type", "string", "description", "Descrição exata explicitamente pedida em listagem.")));

    private static Map<String, Object> choices(Enum<?>[] values) {
        return Map.of("type", "string", "enum", Arrays.stream(values).map(Enum::name).toList());
    }

    static Query resolve(Map<String,Object> data, LocalDate today, List<String> userPhrases) {
        String latest = userPhrases.isEmpty() ? "" : plain(userPhrases.getLast());
        Kind kind = questionKind(Kind.valueOf((String) data.get("kind")), latest);
        Period period = Period.valueOf((String) data.get("period"));
        var writtenDates = writtenDates(latest, today.getYear());
        boolean rangeWording = latest.matches(".*\\b(?:desde|ate|entre)\\b.*");
        if (writtenDates.size() == 1 && !rangeWording) period = Period.DATE;
        if (writtenDates.isEmpty() && !rangeWording && period != Period.RANGE) {
            var weekday = LAST_WEEKDAY.matcher(latest);
            var relative = RELATIVE_DAY.matcher(latest);
            if (weekday.find()) {
                period = NAMED_DAYS.get(weekday.group(1) == null ? weekday.group(2) : weekday.group(1));
            } else if (relative.find()) {
                String word = relative.group(1);
                if (!relative.find())
                    period = switch (word) {
                        case "hoje", "hj", "hje" -> Period.TODAY;
                        case "ontem" -> Period.YESTERDAY;
                        default -> Period.TWO_DAYS_AGO;
                    };
            }
        }
        // "extrato até hj", "desde ontem" e "de 01/11 até hoje" trazem o período na própria frase.
        boolean desde = rangeWording && latest.matches(".*\\bdesde\\b.*");
        boolean ate = rangeWording && latest.matches(".*\\bate\\b.*");
        LocalDate since = rangeWording && writtenDates.size() <= 1 ? PHRASE_SINCE.matcher(latest).results()
                .findFirst().map(match -> dayOf(match.group(1), today)).orElse(null) : null;
        LocalDate until = rangeWording && writtenDates.size() <= 1 ? PHRASE_UNTIL.matcher(latest).results()
                .findFirst().map(match -> dayOf(match.group(1), today)).orElse(null) : null;
        boolean datedStart = desde && writtenDates.size() == 1 && !ate;
        if ((since != null || until != null || datedStart)
                && (period == Period.UNRESOLVED || period == Period.DEFAULT)) period = Period.RANGE;
        boolean openStart = writtenDates.isEmpty() && since == null && until != null && !desde;
        boolean resolvedByPhrase = openStart || since != null || until != null || datedStart;
        if (!resolvedByPhrase && (period == Period.UNRESOLVED || writtenDates.size() > 2
                || writtenDates.size() == 2 && period != Period.RANGE
                || period == Period.DEFAULT && EXPLICIT_PERIOD.matcher(latest).find()))
            throw new IllegalArgumentException("Período informado sem data resolvida.");
        var args = new HashMap<String, Object>();
        if (openStart) {
            if (until.isAfter(today)) throw new IllegalArgumentException("Intervalo inválido.");
            args.put("to", until.toString());
        } else if (period != Period.DEFAULT || resolvedByPhrase) {
            LocalDate monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
            LocalDate from = period == Period.DEFAULT || period == Period.UNRESOLVED
                    ? writtenDates.isEmpty() ? since : writtenDates.getFirst()
                    : switch (period) {
                case TODAY -> today;
                case YESTERDAY -> today.minusDays(1);
                case TWO_DAYS_AGO -> today.minusDays(2);
                case THIS_WEEK -> monday;
                case LAST_WEEK -> monday.minusWeeks(1);
                case THIS_MONTH -> today.withDayOfMonth(1);
                case LAST_MONTH -> today.withDayOfMonth(1).minusMonths(1);
                case DATE -> writtenDates.isEmpty() ? LocalDate.parse((String) data.get("from")) : writtenDates.getFirst();
                case RANGE -> !writtenDates.isEmpty() ? writtenDates.getFirst()
                        : since != null ? since : LocalDate.parse((String) data.get("from"));
                default -> today.with(TemporalAdjusters.previous(DayOfWeek.valueOf(period.name())));
            };
            LocalDate to = period == Period.DEFAULT || period == Period.UNRESOLVED
                    ? until != null ? until : today
                    : switch (period) {
                case RANGE -> writtenDates.size() == 2 ? writtenDates.getLast()
                        : until != null ? until : desde && !ate ? today
                        : LocalDate.parse((String) data.get("to"));
                case THIS_MONTH, THIS_WEEK -> today;
                case LAST_MONTH -> today.withDayOfMonth(1).minusDays(1);
                case LAST_WEEK -> monday.minusDays(1);
                default -> from;
            };
            if (since != null) from = since;
            if (until != null) to = until;
            if (desde && !ate && until == null && (since != null || writtenDates.size() == 1)) to = today;
            if (from == null || to.isBefore(from) || to.isAfter(today))
                throw new IllegalArgumentException("Intervalo inválido.");
            args.put("from", from.toString());
            args.put("to", to.toString());
        }
        if (data.get("category") instanceof String category && !category.isBlank()) {
            String label = FinanceCategories.canonical(category).orElse(category.strip());
            if (mentioned(label, userPhrases) || FinanceCategories.canonical(label).isPresent()
                    && !FinanceCategories.OTHER.equals(label)
                    && userPhrases.stream().anyMatch(phrase -> FinanceCategories.infer(phrase).equals(label)))
                args.put("category", label);
        }
        switch (kind) {
            case EXPENSE_TOTAL -> args.put("view", "EXPENSES");
            case INCOME_TOTAL -> args.put("view", "INCOME");
            case TOTALS, BUDGET, BALANCE -> args.put("view", kind.name());
            default -> {
                if (kind == Kind.EXPENSE_LIST || kind == Kind.EXPENSE_TIMES) args.put("type", "EXPENSE");
                if (kind == Kind.INCOME_LIST || kind == Kind.INCOME_TIMES) args.put("type", "INCOME");
                if (kind == Kind.EXPENSE_TIMES || kind == Kind.INCOME_TIMES) args.put("view", "TIMES");
                if (data.get("description") instanceof String description && mentioned(description, userPhrases)
                        && !plain(description).matches("saldo|gastos?|despesas?|receitas?|lancamentos?|recebimentos?")) {
                    args.put("description", description.strip());
                    args.put("partial", true);
                }
                return new Query("finance_list", args);
            }
        }
        if (kind == Kind.BALANCE && args.get("to") instanceof String day && !today.toString().equals(day))
            args.put("asOf", LocalDate.parse(day).plusDays(1).atStartOfDay(ayla.finance.FinanceService.ZONE)
                    .toInstant().minusNanos(1_000).toString());
        return new Query("finance_summary", args);
    }

    private static Kind questionKind(Kind kind, String latest) {
        var word = QUESTION_WORD.matcher(latest);
        if (!word.find()) return kind;
        boolean amount = word.group().equals("quanto") || word.group().equals("total");
        return switch (kind) {
            case EXPENSE_TOTAL, EXPENSE_TIMES, EXPENSE_LIST -> amount ? Kind.EXPENSE_TOTAL : Kind.EXPENSE_TIMES;
            case INCOME_TOTAL, INCOME_TIMES, INCOME_LIST -> amount ? Kind.INCOME_TOTAL : Kind.INCOME_TIMES;
            default -> kind;
        };
    }

    private static List<LocalDate> writtenDates(String text, int referenceYear) {
        var matches = WRITTEN_DATE.matcher(text);
        var dates = new java.util.ArrayList<LocalDate>();
        while (matches.find()) {
            if (matches.group(1) != null) {
                dates.add(LocalDate.parse(matches.group()));
            } else {
                int year = matches.group(6) == null ? referenceYear : Integer.parseInt(matches.group(6));
                dates.add(LocalDate.of(year, Integer.parseInt(matches.group(5)), Integer.parseInt(matches.group(4))));
            }
        }
        return dates;
    }

    static boolean mentioned(String filter, List<String> userPhrases) {
        String text = plain(filter);
        if (text.isBlank()) return false;
        var pattern = Pattern.compile("(?<![a-z0-9])" + Pattern.quote(text) + "(?![a-z0-9])");
        return userPhrases.stream().anyMatch(phrase -> pattern.matcher(plain(phrase)).find());
    }

    static boolean hasDateReference(String phrase) {
        return EXPLICIT_PERIOD.matcher(plain(phrase)).find();
    }

    private static LocalDate dayOf(String word, LocalDate today) {
        return switch (word) {
            case "ontem" -> today.minusDays(1);
            case "anteontem" -> today.minusDays(2);
            default -> today;
        };
    }

    /** Dia relativo pedido na mensagem (hoje, hj, ontem), usado para localizar o lançamento citado. */
    static LocalDate relativeDay(List<String> userPhrases, LocalDate today) {
        for (int i = userPhrases.size() - 1; i >= 0; i--) {
            var matcher = RELATIVE_DAY.matcher(plain(userPhrases.get(i)));
            if (matcher.find()) return dayOf(matcher.group(1), today);
        }
        return null;
    }

    /** Rótulos genéricos que a pessoa usa para falar do financeiro, nunca para nomear um lançamento. */
    static boolean genericLabel(String value) {
        return plain(value).matches("saldo|extrato|financeir\\w*|gastos?|despesas?|receitas?|recebimentos?"
                + "|lancamentos?|registros?|transacoes?|pagamentos?|dinheiro");
    }

    private static String plain(String text) {
        return Normalizer.normalize(text.strip(), Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
    }
}
