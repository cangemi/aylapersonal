package ayla.localmodel;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** Surfaces likely tools to the model without authorizing reads or writes. */
public final class FinanceIntent {
    private record Hint(String tool, Pattern words) {
        Hint(String tool, String words) {
            this(tool, Pattern.compile("\\b(?:" + words + ")\\b"));
        }
    }

    private static final List<Hint> HINTS = List.of(
            new Hint("finance_record", "compr(?:ei|amos)|gaste(?:i)?|paguei|recebi|ganhei|caiu|anot\\w*|registr\\w*|lanc(?:a|ar|e|ei|ou|amentos?)|cadastr\\w*"),
            new Hint("finance_record_batch", "compras|varios|varias|lote|lancamentos|despesas|receitas"),
            new Hint("finance_update", "corrig\\w*|corrij\\w*|alter\\w*|atualiz\\w*|edit\\w*|mud\\w*|ajust\\w*|troc\\w*|categoria|classifica\\w*|fica na|fica em"),
            new Hint("finance_delete", "exclu\\w*|apag\\w*|delet\\w*|remov\\w*|cancel\\w*|estorn\\w*"),
            new Hint("finance_list", "extrato|historico|list\\w*|lancamentos?|transacoes?|movimentacoes?|quais|quando|que horas"
                    + "|ultim[oa]|recebidos?|recebimentos?"),
            new Hint("finance_get", "detalhes?|lancamento|qual foi o valor"),
            new Hint("finance_summary", "saldo|quanto|totais?|orcamento|disponivel|entradas?|saidas?"),
            new Hint("finance_insights", "analise|analis\\w*|tendencias?|compar\\w*|categorias?|evolucao|ritmo"),
            new Hint("finance_forecast", "previs\\w*|projec\\w*|estim\\w*|proximo mes"));

    private static final Pattern CONTEXT = Pattern.compile(
            "\\b(?:financeir\\w*|saldo|extrato|gastos?|gastei|despesas?|receitas?(?!\\s+de)|lancamentos?|registros?|transacoes?|"
                    + "pagamentos?|paguei|recebi|recebidos?|recebimentos?|comprei|compramos|orcamento|dinheiro|real|reais|centavos?|"
                    + "reembolsos?|estornos?|boletos?|faturas?|pix|salarios?|comprovantes?|nota fiscal|categoria|classifica\\w*)\\b|r\\$");
    private static final Pattern MONEY = Pattern.compile(
            "(?iu)(?<![\\p{L}\\p{N}.,/])(?:R\\$\\s*\\d[\\d.,]*"
                    + "|\\d[\\d.,]*\\s+(?:real|reais|centavos?)\\b"
                    + "|\\d+[.,]\\d{2}(?![\\p{L}\\p{N}.,/]))");
    private static final Pattern DISCUSSION = Pattern.compile(
            "^(?:"
                    + "se (?:eu )?(?:comprar|gastar|pagar|receber|registrar|anotar|lancar)\\b.*\\?"
                    + "|como (?:eu )?(?:faco para|posso|devo) (?:registrar|anotar|lancar|cadastrar|corrigir|atualizar|alterar|editar|apagar|excluir|remover)\\b.*\\?"
                    + "|nao (?:registr[ae]|anot[ae]|lanc[ae]|cadastr[ae]|corrij[ae]|atualiz[ae]|alter[ae]|edit[ae]|apag[ae]|exclu[ai]|remov[ae])\\b.*)$");
    private static final Pattern SEPARATE_REQUEST = Pattern.compile(
            "\\b(?:mas|porem|contudo|entretanto|em vez disso|ao inves disso|aproveita e|e tambem|se sim)\\b"
                    + "|\\be (?:registre|anote|corrija|altere|apague|exclua|mostre|liste)\\b"
                    + "|[;!?\\n.]+\\s*[\\p{L}]");
    private static final Pattern GREETING = Pattern.compile("^(?:(?:oi|ola|ayla)[,! .]+)+");
    private static final Pattern LATEST = Pattern.compile("\\bultim[ao]\\b");

    static boolean mentionsLatest(String message) {
        return LATEST.matcher(normalize(message)).find();
    }

    static boolean hasWrittenMoney(String message) {
        return MONEY.matcher(message).find();
    }

    public static boolean relevant(String message) {
        return CONTEXT.matcher(normalize(message)).find() || MONEY.matcher(message).find() || FinanceQuery.isAccountQuestion(message);
    }

    static boolean discussionOnly(String message) {
        String plain = GREETING.matcher(normalize(message).strip().replaceAll("[ \\t]+", " ")).replaceFirst("");
        return !SEPARATE_REQUEST.matcher(plain).find() && DISCUSSION.matcher(plain).matches();
    }

    static boolean hasSeparateRequest(String message) {
        String plain = GREETING.matcher(normalize(message).strip()).replaceFirst("");
        return SEPARATE_REQUEST.matcher(plain).find();
    }

    static String hints(String message) {
        if (!relevant(message)) return "";
        String plain = normalize(message);
        var candidates = HINTS.stream().filter(hint -> hint.words().matcher(plain).find()).map(Hint::tool).toList();
        var amounts = MONEY.matcher(message).results().limit(8)
                .map(match -> match.group().replaceAll("\\s+", " ").replaceFirst("[.,]+$", ""))
                .toList();
        return "\nPistas da mensagem atual, sem autorização para agir. Ferramentas candidatas: " + candidates
                + ". Valores monetários reconhecíveis: " + amounts + ". Interprete o contexto antes de usar.";
    }

    private static String normalize(String message) {
        return Normalizer.normalize(message, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
    }
}
