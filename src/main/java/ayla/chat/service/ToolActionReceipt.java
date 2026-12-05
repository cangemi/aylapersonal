package ayla.chat.service;

import org.springframework.stereotype.Component;

/** Records only successful, committed tool mutations. */
@Component
public class ToolActionReceipt {
    private final AgentActionReceipts receipts;

    public ToolActionReceipt(AgentActionReceipts receipts) {
        this.receipts = receipts;
    }

    public void record(String session, String domain, String operation, Object result) {
        if (result instanceof ayla.finance.FinanceBridgeController.BatchResult batch) {
            if (batch.items().stream().anyMatch(item -> item.entry() != null)) receipts.record(session, "finance", "record_batch");
            if (batch.items().stream().anyMatch(item -> item.shoppingItem() != null)) receipts.record(session, "household", "apply");
            return;
        }
        if ("finance".equals(domain) && "record".equals(operation)
                && result instanceof java.util.Map<?, ?> data && "SHOPPING".equals(data.get("destination"))) {
            receipts.record(session, "household", "apply");
            return;
        }
        if (AgentActionReceipts.mutation(domain, operation)) receipts.record(session, domain, operation);
        if ("household".equals(domain) && "checkout".equals(operation)
                && result instanceof ayla.household.HouseholdData.CheckoutResult checkout && checkout.financialEntry() != null)
            receipts.record(session, "finance", "record");
    }
}
