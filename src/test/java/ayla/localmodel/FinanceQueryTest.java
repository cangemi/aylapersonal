package ayla.localmodel;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class FinanceQueryTest {
    private final LocalDate today = LocalDate.of(2026, 12, 1);

    @Test void takesRelativeDaysAndWeekdaysAcrossTheMonthBoundary() {
        for (String period : new String[]{"YESTERDAY", "MONDAY"}) {
            var query = FinanceQuery.resolve(Map.of("kind", "EXPENSE_TOTAL", "period", period), today, List.of());
            assertThat(query.tool()).isEqualTo("finance_summary");
            assertThat(query.arguments()).containsExactlyInAnyOrderEntriesOf(
                    Map.of("view", "EXPENSES", "from", "2026-11-30", "to", "2026-11-30"));
        }
    }

    @Test void validatesExplicitDatesAndDoesNotForwardInventedPagination() {
        var query = FinanceQuery.resolve(Map.of("kind", "EXPENSE_TIMES", "period", "DATE",
                "from", "2026-10-15", "category", "Mercado"), today, List.of("Quando gastei no supermercado em 15/10?"));
        assertThat(query.tool()).isEqualTo("finance_list");
        assertThat(query.arguments()).containsExactlyInAnyOrderEntriesOf(Map.of(
                "view", "TIMES", "type", "EXPENSE", "from", "2026-10-15", "to", "2026-10-15", "category", "Mercado"));
        assertThat(LocalTools.valid(FinanceQuery.SCHEMA,
                Map.of("kind", "LIST", "period", "TODAY", "page", 1714))).isFalse();
        assertThatThrownBy(() -> FinanceQuery.resolve(Map.of("kind", "EXPENSE_TOTAL", "period", "DATE",
                "from", "2026-11-31"), today, List.of())).isInstanceOf(java.time.DateTimeException.class);
    }

    @Test void resolvesRelativeEndOfPhraseRangesAndAbbreviatedDays() {
        var untilToday = FinanceQuery.resolve(Map.of("kind", "LIST", "period", "DEFAULT"),
                today, List.of("me mostre meu extrato até hj"));
        assertThat(untilToday.tool()).isEqualTo("finance_list");
        assertThat(untilToday.arguments()).containsOnlyKeys("to").containsEntry("to", "2026-12-01");

        var onlyToday = FinanceQuery.resolve(Map.of("kind", "LIST", "period", "DEFAULT"),
                today, List.of("qual meu financeiro hj?"));
        assertThat(onlyToday.arguments()).containsEntry("from", "2026-12-01").containsEntry("to", "2026-12-01");

        var sinceYesterday = FinanceQuery.resolve(Map.of("kind", "EXPENSE_LIST", "period", "DEFAULT"),
                today, List.of("gastos desde ontem"));
        assertThat(sinceYesterday.arguments()).containsEntry("from", "2026-11-30").containsEntry("to", "2026-12-01");

        var writtenUntilToday = FinanceQuery.resolve(Map.of("kind", "LIST", "period", "DEFAULT"),
                today, List.of("extrato de 01/11 até hj"));
        assertThat(writtenUntilToday.arguments()).containsEntry("from", "2026-11-01").containsEntry("to", "2026-12-01");

        var sinceWrittenDay = FinanceQuery.resolve(Map.of("kind", "LIST", "period", "DEFAULT"),
                today, List.of("extrato desde 01/11"));
        assertThat(sinceWrittenDay.arguments()).containsEntry("from", "2026-11-01").containsEntry("to", "2026-12-01");
    }

    @Test void keepsGenericLabelsOutOfTargetingAndFindsTheRelativeDay() {
        assertThat(FinanceQuery.genericLabel("financeiro")).isTrue();
        assertThat(FinanceQuery.genericLabel("Saldo")).isTrue();
        assertThat(FinanceQuery.genericLabel("academia")).isFalse();
        assertThat(FinanceQuery.relativeDay(List.of("oi", "apaga o lançamento de hoje"), today))
                .isEqualTo(java.time.LocalDate.of(2026, 12, 1));
        assertThat(FinanceQuery.relativeDay(List.of("apaga o lançamento da carne"), today)).isNull();
        assertThat(FinanceQuery.isAccountQuestion("qual meu ultimo recebido?")).isTrue();
    }

    @Test void removesFiltersThatDidNotComeFromTheUser() {
        var query = FinanceQuery.resolve(Map.of("kind", "EXPENSE_LIST", "period", "YESTERDAY",
                "category", "BALANCE", "description", "Saldo"), today, List.of("Quais gastos eu tive ontem?"));
        assertThat(query.arguments()).containsOnlyKeys("type", "from", "to");
    }

    @Test void retainsModelPeriodWhenCorrectingConfusionBetweenAmountAndTime() {
        assertThat(FinanceQuery.isAccountQuestion("Quando eu gastei ontem?")).isTrue();
        assertThat(FinanceQuery.isAccountQuestion("Qual foi o total das minhas despesas em 30/11/2026?")).isTrue();
        assertThat(FinanceQuery.isAccountQuestion("Gastei 10 reais ontem.")).isFalse();
        assertThat(FinanceQuery.isAccountQuestion("Quando saiu o jogo?")).isFalse();
        assertThat(FinanceQuery.isAccountQuestion("Quanto eu tenho de tempo?")).isFalse();
        var query = FinanceQuery.resolve(Map.of("kind", "EXPENSE_TOTAL", "period", "YESTERDAY"),
                today, List.of("Quando eu gastei ontem?"));
        assertThat(query.tool()).isEqualTo("finance_list");
        assertThat(query.arguments()).containsEntry("view", "TIMES").containsEntry("from", "2026-11-30");
        assertThat(FinanceQuery.resolve(Map.of("kind", "EXPENSE_TOTAL", "period", "LAST_MONTH"),
                today, List.of("Quanto saiu da minha conta na última segunda-feira?")).arguments())
                .containsEntry("from", "2026-11-30").containsEntry("to", "2026-11-30");
    }
}
