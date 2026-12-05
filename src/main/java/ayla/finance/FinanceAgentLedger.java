package ayla.finance;

import static ayla.finance.FinanceData.*;
import ayla.chat.session.ChatUserRepository;
import ayla.household.HouseholdData.ShoppingItem;
import ayla.household.HouseholdService;
import java.time.OffsetDateTime;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The agent interprets the conversation. Java validates money and writes to PostgreSQL. */
@Service
public class FinanceAgentLedger {
    public enum Unit { REAIS, CENTAVOS }
    public record RecordInput(Type type, String amount, Unit unit, String description,
                              String category, OffsetDateTime occurredAt) {}
    public record BatchLine(Type type,String amount,Unit unit,String description,String category,
                            OffsetDateTime occurredAt,Boolean outsideShoppingList) {}
    public record RecordedLine(Entry entry,ShoppingItem shoppingItem) {}
    public record RecentTurn(String message,java.time.Instant at,boolean touched) {}
    record DialogueTurn(String message,String reply,java.time.Instant at) {}
    private final JdbcTemplate jdbc;
    private final FinanceService finance;
    private final ChatUserRepository users;
    private HouseholdService household;
    @org.springframework.beans.factory.annotation.Autowired
    void setHousehold(HouseholdService household){this.household=household;}
    public FinanceAgentLedger(JdbcTemplate jdbc, FinanceService finance, ChatUserRepository users) {
        this.jdbc=jdbc; this.finance=finance; this.users=users;
    }
    @Transactional
    public UUID begin(String user, UUID conversation, String message) {
        lockUser(user);
        UUID id=UUID.randomUUID();
        jdbc.update("insert into finance_agent_turns(id,user_id,conversation_id,user_message) values (?,?,?,?)",id,user,conversation,message);
        return id;
    }
    void lockUser(String user) {users.lockUser(user).orElseThrow();}
    public boolean recorded(String user, UUID turn) {
        return Boolean.TRUE.equals(jdbc.queryForObject("select completed from finance_agent_turns where user_id=? and id=?",Boolean.class,user,turn));
    }
    public boolean householdUpdated(String user,UUID turn){return Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from household_receipts where user_id=? and request_key like ?)",Boolean.class,user,"agent:"+turn+":%"));}
    public List<RecentTurn> recent(String user,UUID conversation) {
        return jdbc.query("""
                select t.user_message,t.created_at,t.completed
                  or exists(select 1 from shopping_checkouts c where c.user_id=t.user_id and c.agent_turn_id=t.id)
                  or exists(select 1 from household_receipts h where h.user_id=t.user_id
                    and h.request_key like ('agent:'||t.id||':%')) as touched
                from finance_agent_turns t where t.user_id=? and t.conversation_id=?
                order by t.sequence desc limit 6
                """,(r,n)->new RecentTurn(r.getString(1),r.getTimestamp(2).toInstant(),r.getBoolean(3)),
                user,conversation);
    }

    DialogueTurn latestDialogue(String user,UUID conversation) {
        return jdbc.query("""
                select last.user_message,last.assistant_message,last.created_at
                from (select user_message,assistant_message,created_at from conversation_context_turns
                      where user_id=? and conversation_id=? order by created_at desc,id desc limit 1) last
                where not exists(select 1 from finance_agent_turns t
                                 where t.user_id=? and t.conversation_id=? and t.created_at>=last.created_at)
                """,(r,n)->new DialogueTurn(r.getString(1),r.getString(2),r.getTimestamp(3).toInstant()),
                user,conversation,user,conversation).stream().findFirst().orElse(null);
    }

    @Transactional
    RecordedLine recordRouted(String user,UUID conversation,RecordInput input,boolean outsideShoppingList) {
        lockUser(user);
        if(household!=null && input.type()==Type.EXPENSE && !outsideShoppingList){
            String title=description(input.description());
            long cents=cents(input.amount(),input.unit());
            UUID turn=currentTurn(user,conversation);
            requireSingleRecordAllowed(user,turn);
            var shopping=household.routeShoppingPrice(user,title,cents,turn);
            if(shopping!=null)return new RecordedLine(null,shopping);
        }
        return new RecordedLine(record(user,conversation,input),null);
    }

    @Transactional
    public List<RecordedLine> recordBatch(String user,UUID conversation,List<BatchLine> lines) {
        if(lines==null || lines.size()<2 || lines.size()>8)
            throw new FinanceException(400,"Envie de dois a oito lançamentos no lote.");
        users.lockUser(user).orElseThrow();
        UUID turn=currentTurn(user,conversation);
        if(recorded(user,turn) || householdUpdated(user,turn) || checkoutExists(user,turn))
            throw new FinanceException(409,"Este pedido já teve uma gravação. Confira os registros antes de enviar outro lote.");
        var entries=new ArrayList<Input>();
        for(var line:lines){
            if(line==null || line.type()==null)throw new FinanceException(400,"Informe o tipo de cada lançamento.");
            String title=description(line.description());
            entries.add(new Input(line.type(),cents(line.amount(),line.unit()),title,
                    FinanceCategories.resolve(line.category(),title),line.occurredAt()));
        }
        var results=new ArrayList<RecordedLine>();
        var shoppingIds=new HashSet<UUID>();
        for(int i=0;i<entries.size();i++){
            Input entry=entries.get(i);
            ShoppingItem shopping=household!=null && entry.type()==Type.EXPENSE
                    && !Boolean.TRUE.equals(lines.get(i).outsideShoppingList())
                    ? household.routeShoppingPrice(user,entry.description(),entry.amountCents(),turn) : null;
            if(shopping!=null && !shoppingIds.add(shopping.id()))
                throw new FinanceException(409,"Dois valores apontam para o mesmo produto da lista. Qual valor deve ficar no carrinho?");
            results.add(shopping==null
                    ? new RecordedLine(finance.create(user,entry,"agent-turn:"+turn+":batch:"+i),null)
                    : new RecordedLine(null,shopping));
        }
        jdbc.update("update finance_agent_turns set completed=true where id=?",turn);
        return List.copyOf(results);
    }

    private boolean checkoutExists(String user,UUID turn) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "select exists(select 1 from shopping_checkouts where user_id=? and agent_turn_id=?)",Boolean.class,user,turn));
    }

    private UUID currentTurn(String user,UUID conversation) {
        return jdbc.query("select id from finance_agent_turns where user_id=? and conversation_id=? order by sequence desc limit 1",
                (r,n)->r.getObject(1,UUID.class),user,conversation).stream().findFirst()
                .orElseThrow(()->new FinanceException(409,"Envie o pedido pela conversa antes de registrar."));
    }
    public void requireSingleRecordAllowed(String user,UUID turn) {
        users.lockUser(user).orElseThrow();
        if(recorded(user,turn) && !Boolean.TRUE.equals(jdbc.queryForObject(
                "select exists(select 1 from financial_receipts where user_id=? and request_key=?)",
                Boolean.class,user,"agent-turn:"+turn)))
            throw new FinanceException(409,"Este pedido já foi processado. Consulte o resultado antes de registrar novamente.");
    }
    @Transactional
    public Entry record(String user, UUID conversation, RecordInput input) {
        users.lockUser(user).orElseThrow();
        String description=description(input.description());
        Input entry=new Input(input.type(),cents(input.amount(),input.unit()),description,
                FinanceCategories.resolve(input.category(),description),input.occurredAt());
        UUID turn=currentTurn(user,conversation);
        var checkout=jdbc.queryForList("select financial_entry_id from shopping_checkouts where user_id=? and agent_turn_id=? and financial_entry_id is not null",UUID.class,user,turn);
        if(!checkout.isEmpty())return finance.get(user,checkout.getFirst());
        requireSingleRecordAllowed(user,turn);
        var result=finance.create(user,entry,"agent-turn:"+turn);
        jdbc.update("update finance_agent_turns set completed=true where id=?",turn);
        return result;
    }
    @Transactional
    public Entry update(String user, UUID id, Long version, RecordInput patch) {
        if (version==null) throw new FinanceException(400,"Consulte o lançamento antes de alterar.");
        var current=finance.get(user,id);
        if ((patch.amount()==null)!=(patch.unit()==null))
            throw new FinanceException(400,"Para alterar o valor, informe também se é em reais ou centavos.");
        return finance.update(user,id,new Edit(version,new Input(patch.type()==null?current.type():patch.type(),
                patch.amount()==null?current.amountCents():cents(patch.amount(),patch.unit()),
                patch.description()==null?current.description():description(patch.description()),
                patch.category()==null?current.category():patch.category(),
                patch.occurredAt()==null?current.occurredAt():patch.occurredAt())));
    }
    static String description(String text) {
        if (text==null || text.isBlank() || !text.replaceAll("(?i)r\\$","").matches("(?s).*\\p{L}.*") || text.strip().toLowerCase(Locale.ROOT).matches("(?:gasto|despesa|compra|outra compra|outros|não informado)"))
            throw new FinanceException(400,"Com o que você gastou ou de onde veio esse dinheiro?");
        return text.strip();
    }
    /** Aceita o jeito que a pessoa e o modelo escrevem dinheiro: "R$ 7,00", "7 reais", "1.234,56", "1,234.56". */
    static String plainNumber(String amount) {
        String text=amount.strip().toLowerCase(Locale.ROOT).replace('\u00a0',' ')
                .replaceAll("(?i)r\\$|\\bbrl\\b"," ")
                .replaceAll("\\b(?:reais?|centavos?)\\b"," ")
                .replaceAll("[\"'`“”]"," ");
        if(!text.replaceAll("[0-9.,]","").replaceAll("\\s","").isEmpty()) return null;
        text=text.replaceAll("[^0-9.,]","").replaceAll("^[.,]+|[.,]+$","");
        if(text.isEmpty()) return null;
        if(text.matches("[1-9][0-9]{0,2}(?:,[0-9]{3})+\\.[0-9]{1,2}")) return text.replace(",","");
        if(text.matches("[1-9][0-9]{0,2}(?:,[0-9]{3})+")) return text.replace(",","");
        if(text.matches("[1-9][0-9]{0,2}(?:\\.[0-9]{3})+(?:,[0-9]{1,2})?")) return text.replace(".","").replace(',','.');
        return text.replace(',','.');
    }
    public static long cents(String amount,Unit unit) {
        if (amount==null || unit==null) throw new FinanceException(400,"Falta o valor ou esclarecer se é em reais ou centavos.");
        String number=plainNumber(amount);
        if (number==null || !number.matches("[0-9]{1,16}(?:\\.[0-9]{1,2})?"))
            throw new FinanceException(400,"Não entendi o valor. Qual foi o valor exato?");
        try {
            String[] parts=number.split("\\."); long whole=Long.parseLong(parts[0]);
            long fraction=parts.length==1?0:Long.parseLong((parts[1]+"00").substring(0,2));
            if (unit==Unit.CENTAVOS && fraction!=0) throw new ArithmeticException();
            long result=unit==Unit.CENTAVOS?whole:Math.addExact(Math.multiplyExact(whole,100),fraction);
            if (result<=0 || result>FinanceService.MAX_CENTS) throw new ArithmeticException();
            return result;
        } catch (ArithmeticException|NumberFormatException e) {
            throw new FinanceException(400,"Esse valor não é válido. Pode conferir o valor exato?");
        }
    }
}
