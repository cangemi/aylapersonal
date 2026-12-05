package ayla.finance;

import static org.mockito.Mockito.*;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import ayla.chat.session.ChatIdentity;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class FinanceApiTest {
    FinanceService service;
    JdbcTemplate jdbc;
    FinanceAgentLedger ledger;
    MockMvc api;
    FinanceBridgeController bridge;
    final tools.jackson.databind.json.JsonMapper json=tools.jackson.databind.json.JsonMapper.builder().build();
    @BeforeEach void setup() {
        service=mock(FinanceService.class); jdbc=mock(JdbcTemplate.class); ledger=mock(FinanceAgentLedger.class);
        when(service.create(anyString(),any(),any())).thenReturn(new FinanceData.Entry(UUID.randomUUID(),FinanceData.Type.EXPENSE,3590L,"BRL","Almoço","Alimentação",java.time.OffsetDateTime.now(),java.time.Instant.now(),java.time.Instant.now(),0));
        var entry=new FinanceData.Entry(UUID.randomUUID(),FinanceData.Type.EXPENSE,12L,"BRL","Bala","Outros",java.time.OffsetDateTime.now(),java.time.Instant.now(),java.time.Instant.now(),0);
        when(service.get(anyString(),any())).thenReturn(entry);
        when(ledger.recordRouted(anyString(),any(),any(),eq(false))).thenReturn(new FinanceAgentLedger.RecordedLine(entry,null));
        when(ledger.update(anyString(),any(),any(),any())).thenReturn(entry);
        var summary=new FinanceData.Summary("BRL","America/Sao_Paulo",java.time.LocalDate.now(),java.time.LocalDate.now(),java.time.Instant.now(),-12L,new FinanceData.Totals(0,12,-12),FinanceData.Group.DAY,List.of());
        when(service.summary(anyString(),any(),any(),any(),any())).thenReturn(summary);
        when(service.summary(anyString(),any(),any(),any(),any(),any())).thenReturn(summary);
        bridge=new FinanceBridgeController(service,new FinanceInsights(jdbc),jdbc,ledger);
        api=MockMvcBuilders.standaloneSetup(new FinanceController(service,new FinanceInsights(jdbc),new ChatIdentity("owner")))
                .setControllerAdvice(new FinanceExceptionHandler()).defaultRequest(get("/").principal(()->"owner")).build();
    }
    @Test void principalOwnsFinanceEvenIfBodyTriesToSelectSomeoneElse() throws Exception {
        api.perform(post("/api/v1/finance/entries").principal(()->"alice").contentType("application/json")
                .content(""" 
                    {"type":"EXPENSE","amountCents":3590,"description":"Almoço","category":"Alimentação","userId":"bob"}
                    """)).andExpect(status().isCreated());
        verify(service).create(eq("alice"),any(),isNull());
    }
    @Test void rejectsInvalidAmountsRequiredFieldsAndDates() throws Exception {
        for(String body:List.of("{}", "{\"type\":\"INCOME\",\"amountCents\":3590.0,\"description\":\"a\",\"category\":\"b\"}", "{\"type\":\"INCOME\",\"amountCents\":\"3590\",\"description\":\"a\",\"category\":\"b\"}", "{\"type\":\"EXPENSE\",\"amountCents\":-1}",
                "{\"type\":\"INCOME\",\"amountCents\":0.001,\"description\":\"a\",\"category\":\"b\"}",
                "{\"type\":\"INCOME\",\"amountCents\":10,\"description\":\"a\",\"category\":\"b\",\"occurredAt\":\"ontem\"}"))
            api.perform(post("/api/v1/finance/entries").contentType("application/json").content(body)).andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }
    @Test void bridgeRejectsUnknownSessions() {
        when(jdbc.queryForList(anyString(),eq(String.class),eq("unknown"))).thenReturn(List.of());
        assertThatThrownBy(()->invoke("unknown","summary","{}"))
                .isInstanceOfSatisfying(FinanceException.class,e->assertThat(e.status()).isEqualTo(403));
        verifyNoInteractions(service);
    }

    Object invoke(String session,String operation,String body) {
        return bridge.execute(session,operation,json.readValue(body,FinanceBridgeController.Command.class));
    }

    @Test void bridgeUsesRegisteredSessionOwnerForAgentRecordingAndReads() throws Exception {
        when(jdbc.queryForList(anyString(),eq(String.class),eq("registered-session"))).thenReturn(List.of("alice"));
        invoke("registered-session","summary","{}");
        verify(service).summary(eq("alice"),isNull(),isNull(),isNull(),isNull(),isNull());
        UUID conversation=UUID.randomUUID();
        when(jdbc.queryForObject(anyString(),eq(UUID.class),eq("alice"),eq("registered-session"))).thenReturn(conversation);
        invoke("registered-session","record","{\"type\":\"EXPENSE\",\"amount\":\"12\",\"unit\":\"CENTAVOS\",\"description\":\"Bala\"}");
        verify(ledger).recordRouted(eq("alice"),eq(conversation),argThat(input->input.amount().equals("12") && input.unit()==FinanceAgentLedger.Unit.CENTAVOS),eq(false));
        verify(service,never()).create(any(),any(),any());
    }
    @Test void updateDeleteAndSummaryBindParametersAndReturnConflicts() throws Exception {
        UUID id=UUID.randomUUID();
        doThrow(new FinanceException(409,"Versão alterada.")).when(service).delete("owner",id,0);
        api.perform(delete("/api/v1/finance/entries/"+id).param("version","0"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("Versão alterada."));
        api.perform(get("/api/v1/finance/summary").param("from","2026-01-01").param("to","2026-01-31").param("groupBy","MONTH"))
                .andExpect(status().isOk());
        verify(service).summary("owner",java.time.LocalDate.parse("2026-01-01"),java.time.LocalDate.parse("2026-01-31"),null,FinanceData.Group.MONTH,null);
        when(jdbc.queryForList(anyString(),eq(String.class),eq("registered-session"))).thenReturn(List.of("alice"));
        invoke("registered-session","update","{\"id\":\""+id+"\",\"version\":2,\"amount\":\"15\",\"unit\":\"REAIS\"}");
        verify(ledger).update(eq("alice"),eq(id),eq(2L),argThat(input->input.amount().equals("15") && input.unit()==FinanceAgentLedger.Unit.REAIS && input.description()==null));
        var result=(Map<?,?>)invoke("registered-session","delete","{\"id\":\""+id+"\",\"version\":3}");
        assertThat(result.get("deleted")).isEqualTo(true);
        assertThat(((FinanceData.Summary)result.get("summary")).balanceCents()).isEqualTo(-12L);
        verify(service).delete("alice",id,3L);
    }
}
