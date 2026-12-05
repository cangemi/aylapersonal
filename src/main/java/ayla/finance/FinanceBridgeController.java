package ayla.finance;

import static ayla.finance.FinanceData.*;
import java.time.*;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

@org.springframework.stereotype.Service
public class FinanceBridgeController {
    private final FinanceService service;
    private final FinanceInsights insights;
    private final JdbcTemplate jdbc;
    private final FinanceAgentLedger ledger;
    public FinanceBridgeController(FinanceService service,FinanceInsights insights,JdbcTemplate jdbc, FinanceAgentLedger ledger) {
        this.service=service; this.insights=insights; this.jdbc=jdbc; this.ledger=ledger;
    }
    public record Command(UUID id,Long version,LocalDate from,LocalDate to,
                          Instant asOf,Group groupBy,Type type,String category,Integer page,Integer size,
                          String amount, FinanceAgentLedger.Unit unit, String description, OffsetDateTime occurredAt, Integer months, Boolean outsideShoppingList) {
        FinanceAgentLedger.RecordInput recordInput() {
            return new FinanceAgentLedger.RecordInput(type,amount,unit,description,category,occurredAt);
        }
    }
    public record BatchCommand(java.util.List<FinanceAgentLedger.BatchLine> entries) {}
    public record BatchResult(java.util.List<FinanceAgentLedger.RecordedLine> items,Summary summary) {}
    public enum ChangeAction { UPDATE, DELETE }
    public record BatchChange(UUID id, Long version, ChangeAction action, Command change) {}
    public record ChangeBatchCommand(List<BatchChange> entries) {}
    public record ChangedEntry(ChangeAction action, Entry entry) {}
    public record ChangeBatchResult(List<ChangedEntry> items) {}

    @org.springframework.transaction.annotation.Transactional
    public BatchResult recordBatch(String session,
                                   BatchCommand command){
        String user=owner(session);
        var items=ledger.recordBatch(user,conversation(user,session),command.entries());
        return new BatchResult(items,service.summary(user,null,null,null,null));
    }

    @org.springframework.transaction.annotation.Transactional
    public ChangeBatchResult changeBatch(String session, ChangeBatchCommand command) {
        String user=owner(session);
        var entries=command.entries();
        if (entries==null || entries.size()<2 || entries.size()>8)
            throw new FinanceException(400,"Posso alterar ou apagar de dois a oito lançamentos de uma vez.");
        var seen=new HashSet<UUID>();
        for (var row:entries) {
            if (row==null || row.id()==null || row.version()==null || row.action()==null || !seen.add(row.id())
                    || (row.action()==ChangeAction.UPDATE)!=(row.change()!=null))
                throw new FinanceException(400,"Preciso de um lançamento diferente e uma ação clara para cada item.");
        }
        ledger.lockUser(user);
        var results=new ArrayList<ChangedEntry>();
        for (var row:entries) {
            Entry entry;
            if (row.action()==ChangeAction.UPDATE) {
                entry=ledger.update(user,row.id(),row.version(),row.change().recordInput());
            } else {
                entry=service.get(user,row.id());
                service.delete(user,row.id(),row.version());
            }
            results.add(new ChangedEntry(row.action(),entry));
        }
        return new ChangeBatchResult(List.copyOf(results));
    }

    @org.springframework.transaction.annotation.Transactional
    public Object execute(String session,
            String operation,Command command) {
        return execute(session, operation, command, null, false, false, null);
    }

    @org.springframework.transaction.annotation.Transactional
    public Object execute(String session, String operation, Command command, String descriptionFilter,
                          boolean partial, boolean latest, Long amountCents) {
        String user=owner(session);
        return switch(operation) {
            case "record" -> {
                var result=ledger.recordRouted(user,conversation(user,session),command.recordInput(),
                        Boolean.TRUE.equals(command.outsideShoppingList()));
                if(result.shoppingItem()!=null)yield java.util.Map.of("destination","SHOPPING","shoppingItem",result.shoppingItem());
                yield java.util.Map.of("entry",result.entry(),"summary",service.summary(user,null,null,null,null));
            }
            case "get" -> service.get(user,requiredId(command));
            case "list" -> service.list(user,command.from(),command.to(),command.type(),command.category(),
                    command.page()==null?0:command.page(),command.size()==null?50:command.size(),descriptionFilter,partial,latest,amountCents);
            case "summary" -> service.summary(user,command.from(),command.to(),command.asOf(),command.groupBy(),command.category());
            case "insights" -> insights.insights(user,command.months()==null?6:command.months());
            case "forecast" -> insights.forecast(user);
            case "update" -> {
                var entry=ledger.update(user,requiredId(command),command.version(),command.recordInput());
                yield java.util.Map.of("entry",entry,"summary",service.summary(user,null,null,null,null));
            }
            case "delete" -> {
                if (command.version()==null) throw new FinanceException(400,"Versão obrigatória.");
                var entry=service.get(user,requiredId(command));
                service.delete(user,requiredId(command),command.version());
                yield java.util.Map.of("deleted",true,"entry",entry,"summary",service.summary(user,null,null,null,null));
            }
            default -> throw new FinanceException(404,"Operação não encontrada.");
        };
    }
    private String owner(String session){
        var owners=jdbc.queryForList("select user_id from chat_conversations where session_id=? and deleted_at is null",String.class,session);
        if (owners.size()!=1) throw new FinanceException(403,"Abra esta conversa pela API Java para acessar o financeiro.");
        String user=owners.getFirst();
        ayla.monitoring.MonitoringContext.user(user);
        return user;
    }

    private UUID conversation(String user,String session) {
        return jdbc.queryForObject("select id from chat_conversations where user_id=? and session_id=?",
                UUID.class,user,session);
    }
    private static UUID requiredId(Command command) {
        if (command.id()==null) throw new FinanceException(400,"ID obrigatório."); return command.id();
    }
}
