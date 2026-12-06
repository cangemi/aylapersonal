package ayla.chat.service;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LocalTurnRouterTest {
    @Test void keepsGeneralConversationOutOfTheToolAgent() {
        assertFalse(LocalTurnRouter.needsTools("Oi, tudo bem?"));
        assertFalse(LocalTurnRouter.needsTools("Qual é a capital do Brasil?"));
        // It is routed to the safe finance classifier, which must decide NONE;
        // the lexical gate itself never authorizes an action.
        assertTrue(LocalTurnRouter.needsTools("Se eu comprar carne por 47 reais, está caro?"));
    }

    @Test void routesStructuredDomainsWithoutExecutingAnAction() {
        assertTrue(LocalTurnRouter.needsTools("Quanto eu gastei mês passado?"));
        assertTrue(LocalTurnRouter.needsTools("Quais são meus compromissos amanhã?"));
        assertTrue(LocalTurnRouter.needsTools("Comprei um pastel de dois reais"));
        assertTrue(LocalTurnRouter.needsTools("Lembra que eu prefiro café sem açúcar"));
    }
}
