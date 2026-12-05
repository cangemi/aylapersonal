package ayla.localmodel;

import static org.assertj.core.api.Assertions.assertThat;
import ayla.finance.FinanceAgentLedger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class DirectFinanceTest {
    @Test void keepsTheAmountWhenCorrectingTheLatestMatchingEntry() {
        var update = DirectFinance.match("o ultimo registro de 2600. foi colocado como outros. e é salario.");
        assertThat(update.tool()).isEqualTo("finance_update");
        assertThat(update.lookup()).containsEntry("amountCents", 260000L).containsEntry("latest", true);
        assertThat(update.arguments()).containsEntry("category", "Salário");
        assertThat(DirectFinance.match("qual foi o último registro de R$ 0,07?").arguments())
                .containsEntry("amountCents", 7L);
    }

    @Test void extractsPairsOfCategoriesAndMultipleTargets() {
        for (String message : new String[]{"altere a categoria da carne para alimentação e do trabalho para o salario",
                "a carne é alimentação e o trabalho é salario"}) {
            var batch = DirectFinance.matchBatch(message);
            assertThat(batch.tool()).isEqualTo("finance_change_batch");
            assertThat(batch.items()).extracting(DirectFinance.Request::target).containsExactly("carne", "trabalho");
            assertThat(batch.items()).extracting(item -> item.arguments().get("category")).containsExactly("Alimentação", "Salário");
        }
        assertThat(DirectFinance.matchBatch("apague os registros da carne e do trabalho").items())
                .extracting(DirectFinance.Request::target).containsExactly("carne", "trabalho");
        assertThat(DirectFinance.matchBatch("comprei pão de 7 reais e leite de 8 reais").items())
                .extracting(item -> item.arguments().get("amount")).containsExactly("7", "8");
    }
    @Test void extractsARecentListACategoryCorrectionAndAPartialDeletion() {
        String reference = "o ultimo registro. foi colocado como outros. e é salario.";
        assertThat(DirectFinance.match(reference).arguments()).containsEntry("latest", true).containsEntry("size", 1);
        assertThat(DirectFinance.match("troca a categoria para salario")).isNull();
        var change = DirectFinance.match("troca a categoria para salario", true);
        assertThat(change.arguments()).containsExactlyEntriesOf(java.util.Map.of("category", "Salário"));
        assertThat(change.lookup()).containsEntry("latest", true);
        var namedEdit = DirectFinance.match("No lançamento da academia, muda só a categoria pra Saúde.");
        assertThat(namedEdit.arguments()).containsExactlyEntriesOf(java.util.Map.of("category", "Saúde"));
        assertThat(namedEdit.lookup()).containsEntry("description", "academia").containsEntry("partial", true);
        var deletion = DirectFinance.match("apague o registro da carne");
        assertThat(deletion.lookup()).containsEntry("description", "carne").containsEntry("partial", true);
        assertThat(DirectFinance.match("lista os lançamentos").tool()).isEqualTo("finance_list");
    }

    @ParameterizedTest
    @ValueSource(strings = {"oi", "oi,", "olá!", "oi Ayla,"})
    void recordsPurchasesWithAnInitialGreeting(String greeting) {
        var purchase = DirectFinance.match(greeting + " comprei uma coca-cola de 10 reais");
        assertThat(purchase.question()).isNull();
        assertThat(purchase.tool()).isEqualTo("finance_record");
        assertThat(purchase.arguments()).containsEntry("description", "coca-cola").containsEntry("category", "Mercado")
                .containsEntry("amount", "10").containsEntry("unit", "REAIS");
    }

    @ParameterizedTest
    @CsvSource(value = {"7 reais;700", "7,00;700", "R$7;700", "7 centavos;7", "0,07;7", "R$ 0,07;7"}, delimiter = ';')
    void recordsPurchasesWithClearValues(String value, long expectedCents) {
        var purchase = DirectFinance.match("oi ayla, comprei um panetone de " + value);
        assertThat(purchase.question()).isNull();
        assertThat(purchase.tool()).isEqualTo("finance_record");
        assertThat(purchase.arguments()).containsEntry("type", "EXPENSE").containsEntry("description", "panetone")
                .containsEntry("category", "Mercado").containsEntry("outsideShoppingList", true);
        assertThat(FinanceAgentLedger.cents(purchase.arguments().get("amount").toString(),
                FinanceAgentLedger.Unit.valueOf(purchase.arguments().get("unit").toString()))).isEqualTo(expectedCents);
    }

    @Test void asksForTheUnitAndCanResolveOnlyThePendingPurchase() {
        String message = "Comprei um panetone por 7";
        var pending = DirectFinance.match(message);
        assertThat(pending.question()).contains("7 reais ou 7 centavos");
        assertThat(pending.arguments()).doesNotContainKey("unit");
        assertThat(DirectFinance.match("Gastei 10 com café").question()).contains("10 reais ou 10 centavos");
        assertThat(DirectFinance.match("7")).isNull();
        assertThat(DirectFinance.clarify("7", message, pending.question())).isNull();
        assertThat(DirectFinance.clarify("centavos", message, pending.question()).arguments())
                .containsEntry("amount", "7").containsEntry("unit", "CENTAVOS").containsEntry("description", "panetone");
        assertThat(DirectFinance.clarify("foi 0,07", message, pending.question()).arguments())
                .containsEntry("amount", "0,07").containsEntry("unit", "REAIS");
        assertThat(DirectFinance.clarify("reais", message, "Registrei.")).isNull();
    }

    @Test void resolvesPaidExpensesAndReceiptsWithExplicitUnits() {
        var expense = DirectFinance.match("Gastei R$ 12,50 com café.");
        assertThat(expense.tool()).isEqualTo("finance_record");
        assertThat(expense.arguments()).containsEntry("type", "EXPENSE").containsEntry("amount", "12,50")
                .containsEntry("description", "café").containsEntry("outsideShoppingList", true);
        assertThat(DirectFinance.match("Recebi 75 centavos de reembolso").arguments())
                .containsEntry("type", "INCOME").containsEntry("unit", "CENTAVOS");
        assertThat(DirectFinance.match("Ayla, registra uma despesa de R$ 1.200,50 com aluguel hoje!").arguments())
                .containsEntry("type", "EXPENSE").containsEntry("amount", "1200,50").containsEntry("description", "aluguel");
    }

    @Test void routesQueriesAndIdentifiesTheExactMutationTarget() {
        var edit = DirectFinance.match("Corrija o valor do lançamento café para 15 reais");
        assertThat(edit.tool()).isEqualTo("finance_update");
        assertThat(edit.target()).isEqualTo("café");
        assertThat(DirectFinance.match("Exclua o lançamento café").tool()).isEqualTo("finance_delete");
    }

    @Test void answersTheLatestReceivedOrSpentEntryWithoutAskingForIds() {
        var received = DirectFinance.match("qual meu ultimo recebido?");
        assertThat(received.tool()).isEqualTo("finance_list");
        assertThat(received.arguments()).containsEntry("latest", true).containsEntry("type", "INCOME");
        var spent = DirectFinance.match("me mostra o último gasto");
        assertThat(spent.tool()).isEqualTo("finance_list");
        assertThat(spent.arguments()).containsEntry("latest", true).doesNotContainKey("type");
        assertThat(DirectFinance.match("qual foi o último recebimento").arguments()).containsEntry("type", "INCOME");
    }

    @Test void leavesAmbiguityDatesCompoundRequestsAndShoppingNotesToTheModel() {
        for (String message : new String[]{"Café 10,50", "Comprei 7 panetones", "Gastei R$ 10 com café ontem",
                "Gastei R$ 10 com café e bolo", "Recebi R$ 30 da caixinha", "Gastei R$ 10 com café?",
                "Exclua o lançamento café e mostre meu saldo", "Gastei R$ 10 centavos com café"}) {
            assertThat(DirectFinance.match(message)).as(message).isNull();
        }
    }

    @Test void leavesFinancialQueriesToTheModel() {
        for (String query : new String[]{"Quanto eu tenho?", "Quanto eu gastei ontem?", "Quando eu gastei ontem?",
                "Quais foram as minhas despesas desse mês?", "Me dá uma previsão para o próximo mês?"}) {
            assertThat(DirectFinance.match(query)).as(query).isNull();
        }
    }
}
