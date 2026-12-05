package ayla.localmodel;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class FinanceIntentTest {
    @ParameterizedTest
    @CsvSource(delimiter = ';', value = {
            "Cadastre uma despesa;finance_record",
            "Anote várias compras no financeiro;finance_record_batch",
            "Corrija o valor do lançamento;finance_update",
            "Como apagar um lançamento?;finance_delete",
            "Mostre meu extrato;finance_list",
            "Quero detalhes de um lançamento;finance_get",
            "Qual é meu saldo?;finance_summary",
            "Analise a evolução das minhas despesas;finance_insights",
            "Qual a previsão de gastos para o próximo mês?;finance_forecast"
    })
    void surfacesCandidatesEvenInQuestionsAboutHowToDoSomething(String message, String tool) {
        assertThat(FinanceIntent.hints(message)).contains(tool, "sem autorização");
    }

    @Test void surfacesThePriceAndLeavesTheQuantityOutOfMonetaryHints() {
        assertThat(FinanceIntent.hints("oi comprei 1kg de carne de 47 reais"))
                .contains("finance_record", "[47 reais]").doesNotContain("1kg");
        assertThat(FinanceIntent.hints("Como apagar um arquivo?")).isEmpty();
    }

    @Test void treatsAskingForTheLatestReceivedEntryAsAConsult() {
        assertThat(FinanceIntent.relevant("qual meu ultimo recebido?")).isTrue();
        assertThat(FinanceIntent.hints("qual meu ultimo recebido?")).contains("finance_list");
        assertThat(FinanceQuery.isAccountQuestion("qual meu ultimo recebido?")).isTrue();
    }

    @Test void keepsPlainHypotheticalsAndNegationsFromChangingTheLedger() {
        assertThat(FinanceIntent.discussionOnly("Oi! Se eu comprar 1kg de carne por 47 reais, está caro?")).isTrue();
        assertThat(FinanceIntent.discussionOnly("Não registre o gasto de 47 reais, é só exemplo.")).isTrue();
        assertThat(FinanceIntent.discussionOnly("Como faço para excluir um lançamento?")).isTrue();
        assertThat(FinanceIntent.discussionOnly("Não registre a carne, mas anote o pão de 7 reais")).isFalse();
        assertThat(FinanceIntent.discussionOnly("Oi comprei 1kg de carne de 47 reais")).isFalse();
    }
}
