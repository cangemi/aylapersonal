package ayla.finance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ayla.finance.FinanceAgentLedger.Unit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** O valor escrito pela pessoa ou pelo modelo local não pode virar "Não entendi o valor". */
class FinanceCentsTest {
    @ParameterizedTest
    @CsvSource(delimiter = ';', value = {
            "R$ 7,00;REAIS;700",
            "7 reais;REAIS;700",
            "12,50 reais;REAIS;1250",
            "R$7;REAIS;700",
            "R$ 7.00;REAIS;700",
            "1.234,56;REAIS;123456",
            "1,234.56;REAIS;123456",
            "1.234;REAIS;123400",
            "1,234;REAIS;123400",
            "47,5;REAIS;4750",
            "7.;REAIS;700",
            "7 centavos;CENTAVOS;7",
            "0,07;REAIS;7"
    })
    void readsTheWayPeopleAndModelsWriteMoney(String amount, Unit unit, long expected) {
        assertThat(FinanceAgentLedger.cents(amount, unit)).isEqualTo(expected);
    }

    @Test void keepsRefusingWhatIsNotAValueAndKeepsTheUnitQuestion() {
        assertThatThrownBy(() -> FinanceAgentLedger.cents("sete reais", Unit.REAIS))
                .isInstanceOfSatisfying(FinanceException.class,
                        error -> assertThat(error.getMessage()).contains("Não entendi o valor"));
        assertThatThrownBy(() -> FinanceAgentLedger.cents("10 e 20", Unit.REAIS))
                .isInstanceOfSatisfying(FinanceException.class,
                        error -> assertThat(error.getMessage()).contains("Não entendi o valor"));
        assertThatThrownBy(() -> FinanceAgentLedger.cents("0.005", Unit.REAIS))
                .isInstanceOfSatisfying(FinanceException.class,
                        error -> assertThat(error.getMessage()).contains("Não entendi o valor"));
        assertThatThrownBy(() -> FinanceAgentLedger.cents("0,005", Unit.REAIS))
                .isInstanceOfSatisfying(FinanceException.class,
                        error -> assertThat(error.getMessage()).contains("Não entendi o valor"));
        assertThatThrownBy(() -> FinanceAgentLedger.cents(null, Unit.REAIS))
                .isInstanceOfSatisfying(FinanceException.class,
                        error -> assertThat(error.getMessage()).contains("reais ou centavos"));
        assertThatThrownBy(() -> FinanceAgentLedger.cents("7", null))
                .isInstanceOfSatisfying(FinanceException.class,
                        error -> assertThat(error.getMessage()).contains("reais ou centavos"));
    }
}
