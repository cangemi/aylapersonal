package ayla.household;

import static ayla.household.HouseholdData.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

@org.springframework.stereotype.Service
public class HouseholdBridge {
    public enum Target { PANTRY, SHOPPING }
    public enum Operation { PANTRY_SAVE, PANTRY_ADJUST, PANTRY_DELETE, SHOPPING_SAVE, SHOPPING_ENSURE, SHOPPING_PURCHASE, SHOPPING_DELETE, GENERATE }
    public record Read(@NotNull Target target,@Size(max=160) String query,Status status,Boolean all,
                       Boolean lowStock,LocalDate expiringBefore,@Min(0) Integer page,@Min(1) @Max(100) Integer size) {}
    public record Action(@NotNull Operation operation,UUID id,@Min(0) Long version,@Valid ItemInput item,
                         Adjustment adjustment,@DecimalMin("0.001") @DecimalMax("999999999") @Digits(integer=9,fraction=3) BigDecimal quantity,
                         Unit unit,LocalDate expiresOn,Boolean addToPantry) {}
    public record Apply(@NotNull @Size(min=1,max=20) List<@NotNull @Valid Action> actions) {}
    private ayla.chat.session.ConversationContext context;
    @org.springframework.beans.factory.annotation.Autowired
    public void setContext(ayla.chat.session.ConversationContext context){this.context=context;}
    private ShoppingPriceService prices;
    @org.springframework.beans.factory.annotation.Autowired
    public void setPrices(ShoppingPriceService prices){this.prices=prices;}
    private final HouseholdService service;
    private final JdbcTemplate jdbc;
    private final JsonMapper json=JsonMapper.builder().build();
    public HouseholdBridge(HouseholdService service,JdbcTemplate jdbc) {this.service=service;this.jdbc=jdbc;}
    private String owner(String session) {
        var owners=jdbc.queryForList("select user_id from chat_conversations where session_id=? and deleted_at is null",String.class,session);
        if(owners.size()!=1) throw new HouseholdException(403,"Conversa não autorizada.");
        return owners.getFirst();
    }
    public Object list(String session,Read input) {
        String user=owner(session);
        int page=input.page()==null?0:input.page(),size=input.size()==null?50:input.size();
        if(input.target()==Target.PANTRY)return service.pantryList(user,input.query(),Boolean.TRUE.equals(input.lowStock()),input.expiringBefore(),page,size);
        var result=service.shoppingList(user,input.query(),Boolean.TRUE.equals(input.all())?null:input.status()==null?Status.PENDING:input.status(),page,size);
        return Map.of("items",result.items(),"total",result.total(),"page",result.page(),"size",result.size(),"frontendUrl",context.shoppingListUrl());
    }
    @Transactional
    public Object apply(String session,UUID expectedTurn,Apply input) {
        String user=owner(session);
        var turns=jdbc.queryForList("select t.id from finance_agent_turns t join chat_conversations c on c.id=t.conversation_id where t.user_id=? and c.session_id=? order by t.sequence desc limit 1",UUID.class,user,session);
        if(turns.isEmpty() || !turns.getFirst().equals(expectedTurn))
            throw new HouseholdException(409,"O turno de alteração da lista não está ativo.");
        List<Object> results=new ArrayList<>();
        for(var action:input.actions()) {
            String receipt="agent:"+turns.getFirst()+":"+HouseholdService.hash(json.writeValueAsString(action));
            results.add(switch(action.operation()) {
                case PANTRY_SAVE -> service.savePantry(user,action.id(),item(action),receipt);
                case SHOPPING_SAVE -> service.saveShopping(user,action.id(),item(action),receipt);
                case SHOPPING_ENSURE -> service.ensureShopping(user,item(action),receipt);
                case PANTRY_ADJUST -> service.adjust(user,id(action),new Adjust(action.version(),action.adjustment(),action.quantity(),action.unit(),action.expiresOn()),receipt);
                case PANTRY_DELETE -> service.delete(user,true,id(action),version(action),receipt);
                case SHOPPING_DELETE -> service.delete(user,false,id(action),version(action),receipt);
                case SHOPPING_PURCHASE -> service.purchase(user,id(action),new Purchase(action.version(),action.addToPantry(),action.quantity(),action.unit(),action.expiresOn()),receipt);
                case GENERATE -> service.generate(user,receipt);
            });
        }
        return Map.of("results",results);
    }
    public record PriceQuery(@Size(max=160) String name,Unit unit,LocalDate from,LocalDate to,@Min(0) Integer page,@Min(1) @Max(200) Integer size) {}
    public Object priceHistory(String session,@Valid PriceQuery input){return prices.history(owner(session),input.name(),input.unit(),input.from(),input.to(),input.page()==null?0:input.page(),input.size()==null?100:input.size());}
    public Object priceProducts(String session,@Valid PriceQuery input){return prices.products(owner(session),input.name(),input.page()==null?0:input.page(),input.size()==null?50:input.size());}
    public Object priceCompare(String session,@Valid ShoppingPriceService.CompareInput input){return prices.compare(owner(session),input);}
    public Object cartPrices(String session,Map<String,Object> input){return prices.cartComparison(owner(session));}
    public record Purchases(UUID id,@Min(0) Integer page,@Min(1) @Max(100) Integer size) {}
    public Object purchases(String session,@Valid Purchases input){
        String user=owner(session);return input.id()==null?service.checkouts(user,input.page()==null?0:input.page(),input.size()==null?20:input.size()):service.checkoutDetails(user,input.id());
    }
    public Object cart(String session,Map<String,Object> input){return service.cart(owner(session));}
    @Transactional
    public Object checkout(String session,@Valid Checkout input){
        String user=owner(session);
        var turns=jdbc.queryForList("select t.id from finance_agent_turns t join chat_conversations c on c.id=t.conversation_id where t.user_id=? and c.session_id=? order by t.sequence desc limit 1",UUID.class,user,session);
        if(turns.isEmpty())throw new HouseholdException(409,"Faça o pedido na conversa antes de finalizar.");
        UUID turn=turns.getFirst();var result=service.checkout(user,input,"agent-checkout:"+turn,turn);
        jdbc.update("update finance_agent_turns set completed=true where id=? and user_id=?",turn,user);
        return result;
    }
    @Transactional
    public Object priceItem(String session, UUID turn, String name, long cents) {
        String user=owner(session);
        if(turn==null)throw new HouseholdException(409,"O pedido de atualização precisa de um turno ativo.");
        var item=service.priceActiveShopping(user,name,cents,turn);
        if(item==null)throw new HouseholdException(404,"Não encontrei esse item na lista ativa. Você quer registrar esse valor como despesa?");
        return item;
    }
    public record ItemUpdate(String name,@Valid @NotNull ItemInput changes) {}

    @Transactional
    public Object updateItem(String session, UUID turn, ItemUpdate command) {
        String user=owner(session);
        if(turn==null)throw new HouseholdException(409,"A atualização precisa de um turno ativo.");
        String key="agent:"+turn+":"+HouseholdService.hash(json.writeValueAsString(command));
        return service.updateActiveShopping(user,command.name(),command.changes(),key);
    }
    private static UUID id(Action action) {if(action.id()==null)throw new HouseholdException(400,"Consulte o item antes de alterar.");return action.id();}
    private static long version(Action action) {if(action.version()==null)throw new HouseholdException(400,"Consulte a versão atual do item.");return action.version();}
    private static ItemInput item(Action action) {
        var item=action.item();if(item==null)throw new HouseholdException(400,"Informe o produto e os campos a alterar.");
        return new ItemInput(item.name(),item.quantity(),item.unit(),item.minimumQuantity(),item.expiresOn(),item.category(),item.notes(),action.version(),item.clearExpiry(),item.unitPriceCents(),item.totalPriceCents(),item.inCart(),item.clearPrice());
    }
}
