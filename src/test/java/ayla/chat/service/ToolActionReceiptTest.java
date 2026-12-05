package ayla.chat.service;

import org.junit.jupiter.api.Test;
import static org.mockito.Mockito.*;

class ToolActionReceiptTest {
    @Test void shoppingRedirectAndCheckoutOnlyProveTheChangesReturnedByTheService() {
        var receipts=mock(AgentActionReceipts.class);
        var recorder=new ToolActionReceipt(receipts);
        recorder.record("session-a","finance","record",java.util.Map.of("destination","SHOPPING"));
        verify(receipts).record("session-a","household","apply");
        verify(receipts,never()).record("session-a","finance","record");
        clearInvocations(receipts);
        var checkout=mock(ayla.household.HouseholdData.CheckoutResult.class);
        recorder.record("session-a","household","checkout",checkout);
        verify(receipts,never()).record("session-a","finance","record");
        when(checkout.financialEntry()).thenReturn(mock(ayla.finance.FinanceData.Entry.class));
        recorder.record("session-a","household","checkout",checkout);
        verify(receipts).record("session-a","finance","record");
    }
}
