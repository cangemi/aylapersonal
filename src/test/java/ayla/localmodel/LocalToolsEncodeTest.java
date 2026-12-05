package ayla.localmodel;

import ayla.chat.service.ToolActionReceipt;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import tools.jackson.databind.json.JsonMapper;

/** O resultado repetido e as gravações/consultas concluídas mandam o modelo parar de chamar ferramenta. */
class LocalToolsEncodeTest {
    private static LocalTools tools() throws Exception {
        return new LocalTools(JsonMapper.builder().build(),
                jakarta.validation.Validation.buildDefaultValidatorFactory().getValidator(),
                mock(ayla.finance.FinanceBridgeController.class), mock(ayla.household.HouseholdBridge.class),
                mock(ayla.investment.InvestmentBridge.class), mock(ayla.calendar.CalendarBridge.class),
                mock(ayla.alarm.AlarmBridge.class), mock(ayla.memory.PersonalMemoryBridge.class),
                mock(ayla.chat.session.ConversationContextBridge.class), mock(ToolActionReceipt.class),
                mock(ayla.auth.AuthService.class));
    }

    @Test void repeatedCallCarriesTheStopInstructionEvenOnFailure() throws Exception {
        var tools = tools();
        var success = tools.encode("finance_summary",
                new LocalTools.Outcome(true, Map.of("balance", "R$ 10,00"), null), true);
        assertThat(success).contains("já foi executada neste turno").contains("resposta final");
        var failure = tools.encode("finance_record",
                new LocalTools.Outcome(false, null, "Dados incompletos."), true);
        assertThat(failure).contains("\"success\":false").contains("já foi executada neste turno");
    }

    @Test void firstRecordAndFirstSummaryTellTheModelNotToRepeat() throws Exception {
        var tools = tools();
        assertThat(tools.encode("finance_record",
                new LocalTools.Outcome(true, Map.of("type", "EXPENSE", "amount", "R$ 1,00"), null), false))
                .contains("não repita a gravação");
        assertThat(tools.encode("finance_summary",
                new LocalTools.Outcome(true, Map.of("balance", "R$ 10,00"), null), false))
                .contains("não repita esta consulta");
        assertThat(tools.encode("finance_summary",
                new LocalTools.Outcome(true, Map.of("balance", "R$ 10,00"), null), false))
                .doesNotContain("já foi executada neste turno");
    }

    @Test void acceptsANumericAmountAndInfersTheUnitTheValueAlreadyDeclares() throws Exception {
        var tools = tools();
        Map<String,Object> withNumber = Map.of("type", "EXPENSE", "amount", 15, "unit", "REAIS",
                "description", "café", "category", "Mercado");
        assertThat(tools.validArguments("finance_record", withNumber)).isTrue();
        assertThat(tools.validArguments("finance_record",
                Map.of("type", "EXPENSE", "amount", "R$ 7,00", "description", "café", "category", "Mercado"))).isTrue();
        assertThat(tools.validArguments("finance_record",
                Map.of("type", "EXPENSE", "amount", "7 centavos", "description", "café", "category", "Mercado"))).isTrue();
        assertThat(tools.validArguments("finance_record",
                Map.of("type", "EXPENSE", "amount", "7", "description", "café", "category", "Mercado"))).isFalse();
        assertThat(tools.validArguments("finance_list", Map.of("amountCents", "260000"))).isTrue();
    }

    @Test void turnsFinanceFailuresIntoQuestionsThePersonCanAnswer() throws Exception {
        var tools = tools();
        Map<String,Object> unitOnly = Map.of("type", "EXPENSE", "amount", "7", "description", "café", "category", "Mercado");
        assertThat(tools.userReply("finance_record", unitOnly,
                new LocalTools.Outcome(false, null, "Preencha os campos conforme o esquema da ferramenta.")))
                .hasValueSatisfying(reply -> assertThat(reply).contains("reais ou centavos"));
        assertThat(tools.userReply("finance_record", Map.of("amount", "7"),
                new LocalTools.Outcome(false, null, "Falta o valor ou esclarecer se é em reais ou centavos.")))
                .hasValueSatisfying(reply -> assertThat(reply).contains("reais ou centavos"));
        assertThat(tools.userReply("finance_update", Map.of("id", "abc"),
                new LocalTools.Outcome(false, null, "Consulte o lançamento no financeiro antes de mexer nele.")))
                .hasValueSatisfying(reply -> assertThat(reply).contains("nome, o dia ou o valor"));
    }
}
