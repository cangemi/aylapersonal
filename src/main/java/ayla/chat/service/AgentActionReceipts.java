package ayla.chat.service;

import java.text.Normalizer;
import java.util.*;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** A fluent answer is never evidence that a tool changed the user's data. */
@Service
public class AgentActionReceipts {
    private final JdbcTemplate jdbc;
    public AgentActionReceipts(JdbcTemplate jdbc){this.jdbc=jdbc;}
    private static final Pattern EXPLICIT_TOOL_REQUEST=Pattern.compile(
            "^(?:(?:ayla|por favor|voce|pode|consegue|preciso que|quero que|me)\\s+)*"
            +"(?:pesquisa|pesquise|pesquisar|busca|busque|buscar|consulta|consulte|consultar|"
            +"registra|registre|registrar|anota|anote|anotar|agenda|agende|agendar|marca|marque|marcar|"
            +"remarca|remarque|remarcar|cancela|cancele|cancelar|cadastra|cadastre|cadastrar|"
            +"salva|salve|salvar|altera|altere|alterar|edita|edite|editar|apaga|apague|apagar|"
            +"exclui|exclua|excluir|adiciona|adicione|adicionar|inclui|inclua|incluir|"
            +"remove|remova|remover|gaste|gastei|comprei|paguei|recebi)\\b");
    private static final Pattern GREETING=Pattern.compile(
            "^(?:(?:fala|ala|oi|ola|e ai)[ ,]+)?ayla[ ,.!]+(?:tudo (?:bom|bem)[,?! .]+)?");
    private static final Pattern ACCOUNT_QUERY=Pattern.compile(
            "^(?:(?:qual|quanto|como|mostra|mostre|lista|liste|me|diz|fala|voce|pode|consegue)\\b).{0,85}"
            +"\\b(?:saldo(?: atual)?|minh[ao]s? (?:agenda|gastos?|despesas?|investimentos?|alarmes?|compras?|estoque|despensa)|lista de compras)\\b");
    private static final Pattern PROMISE=Pattern.compile(
            "(?:^|[.!\\n])\\s*(?:(?:agora|pronto|certo|beleza|ta|ok)[,!.]?\\s+)?"
            +"(?:(?:eu )?(?:vou|irei)|deixa eu)\\s+(?:so\\s+)?"
            +"(?:registrar|anotar|gravar|salvar|cadastrar|marcar|agendar|consultar|verificar|"
            +"conferir|pesquisar|buscar|olhar|atualizar|editar|remover|excluir|cancelar|adicionar|colocar)\\b");
    private static final Pattern SHOPPING_WRITE=Pattern.compile(
            "(?m)^\\s*(?:por favor[, ]+)?(?:pode +)?(?:anota(?:r)?|anote|coloca(?:r)?|coloque|adiciona(?:r)?|adicione|inclui(?:r)?|inclua)\\b[^\\n?]{0,160}\\blista (?:de|das) compras\\b");
    private static final Pattern CLARIFICATION=Pattern.compile(
            "\\b(?:qual|quanto|quando|em que dia|que horas|com o que|em que foi|em reais|em centavos|falt[ao]|preciso saber)\\b[^.!?\\n]*\\?");
    private static final Pattern MONEY_UNIT_QUESTION=Pattern.compile(
            "\\b(?:reais?|centavos?)\\b[^.!?\\n]{0,40}\\bou\\b[^.!?\\n]{0,30}\\b(?:reais?|centavos?)\\s*\\?");
    /** Pedido de dados reais ou de gravação: exige ferramenta neste turno (recall alto, falso positivo só custa uma instrução a mais). */
    private static final Pattern DATA_REQUEST=Pattern.compile(
            "\\b(?:orcamento|saldo|extrato|financeiro|gastos?|despesas?|lancamentos?)\\b"
            +"|\\b(?:comprei|paguei|gaste(?:i)?|recebi|ganhei)\\b"
            +"|\\bquanto (?:eu )?(?:tenho|gastei|recebi|paguei|pagamos)\\b"
            +"|\\bquais? (?:meus|minhas) (?:gastos|despesas|compromissos|reunioes|alarmes|lembretes|itens|notas|eventos)\\b"
            +"|\\b(?:compromissos|reunioes|lembretes|alarmes|despertador)\\b"
            +"|\\blista (?:de|das) compras\\b|\\b(?:carrinho|estoque|despensa|checkout)\\b"
            +"|\\blembrancas?\\b|\\bmemoria pessoal\\b"
            +"|\\br\\$\\s*\\d|\\b\\d{1,4}(?:[.,]\\d{1,2})?\\s*(?:reais?|centavos?)\\b|\\b\\d+[.,]\\d{2}\\b");
    /** Ação explícita em qualquer posição da frase (o EXPLICIT_TOOL_REQUEST só casa no começo). Só presente/imperativo: formas no passado já são cobertas por DATA_REQUEST ou EXPLICIT_TOOL_REQUEST. */
    private static final Pattern ACTION_REQUEST=Pattern.compile(
            "\\b(?:registra|registre|registrar|anota|anote|apaga|apague|exclui|exclua|adiciona|adicione|"
            +"inclua|inclui|remova|remove|salva|salve|salvar|edite|edita|atualize|atualiza|"
            +"marque|marca|agende|agenda|cancele|cancela|categoria|classifica\\w*|fica na categoria)\\b");

    public static boolean requiresTool(String message) {
        if(SHOPPING_WRITE.matcher(fold(message)).find())return true;
        String folded=fold(message);
        // A vírgula vira espaço só para as regras de começo de frase; DATA_REQUEST/ACTION_REQUEST precisam
        // do texto inteiro ("leite 10,00" depende da vírgula para casar o decimal).
        String text=GREETING.matcher(folded.strip()).replaceFirst("")
                .replaceAll("[,]+"," ").replaceAll("\\s+"," ").strip();
        if(text.matches("^(?:gaste(?:i)?|comprei|paguei|recebi)\\b.*")
                && !text.matches(".*(?:\\d|\\b(?:reais|real|centavos?|dinheiro)\\b).*"))return false;
        return EXPLICIT_TOOL_REQUEST.matcher(text).find() || ACCOUNT_QUERY.matcher(text).find()
                || DATA_REQUEST.matcher(folded).find() || ACTION_REQUEST.matcher(folded).find();
    }
    public static boolean promisesTool(String response) {return PROMISE.matcher(fold(response)).find();}
    public static boolean requestsClarification(String response) {
        String text=fold(response);
        return CLARIFICATION.matcher(text).find() || MONEY_UNIT_QUESTION.matcher(text).find();
    }
    private static String fold(String text) {
        return Normalizer.normalize(Objects.toString(text,""),Normalizer.Form.NFD)
                .replaceAll("\\p{M}","").toLowerCase(Locale.ROOT);
    }
    private static final Map<String,Set<String>> MUTATIONS=Map.of(
        "finance",Set.of("record","record_batch","change_batch","update","delete"),
        "investment",Set.of("save_position","event","update_event","delete_event","delete_position"),
        "household",Set.of("apply","checkout","price_item","update_item"),
        "calendar",Set.of("save","apply","cancel","cancel_many","remind","google_disconnect","google_sync"),
        "alarm",Set.of("save","delete","confirm"),
        "memory",Set.of("save","delete","clear"));
    public static boolean mutation(String domain,String operation){return MUTATIONS.getOrDefault(domain,Set.of()).contains(operation);}
    public void record(String session,String domain,String operation){
        if(!mutation(domain,operation)||session==null||session.isBlank())return;
        jdbc.update("""
            insert into agent_action_receipts(id,turn_id,domain,operation)
            select ?,t.id,?,? from finance_agent_turns t join chat_conversations c on c.id=t.conversation_id
            where c.session_id=? and c.user_id=t.user_id order by t.sequence desc limit 1
            """,UUID.randomUUID(),domain,operation,session);
    }
    public Set<String> missingDomains(String user,UUID turn,String message,String response){
        var claimed=claimedDomains(response);
        String normalized=Normalizer.normalize(Objects.toString(response,""),Normalizer.Form.NFD).replaceAll("\\p{M}","").toLowerCase(Locale.ROOT);
        if (CALENDAR_PROMISE.matcher(normalized).find()) claimed.add("calendar");
        if(claimed.isEmpty()&&normalized.length()<160&&normalized.matches("(?s)^\\s*(pronto|feito|anotei|salvei|registrei|concluido)\\b[^?]*")
                &&!normalized.matches("(?s).*\\b(nao|vou|preciso|falta)\\b.*")){
            String request=Normalizer.normalize(Objects.toString(message,""),Normalizer.Form.NFD).replaceAll("\\p{M}","").toLowerCase(Locale.ROOT);
            var inferred=new LinkedHashSet<String>();
            DOMAINS.forEach((domain,pattern)->{if(pattern.matcher(request).find())inferred.add(domain);});
            if(request.matches("(?s).*\\b(gaste(?:i)?|comprei|paguei|recebi|ganhei)\\b.*"))inferred.add("finance");
            claimed=inferred;
        }
        if(claimed.isEmpty())return Set.of();
        var actual=jdbc.queryForList("""
            select distinct r.domain from agent_action_receipts r join finance_agent_turns t on t.id=r.turn_id
            where t.user_id=? and t.id=?
            """,String.class,user,turn);
        var missing=new LinkedHashSet<>(claimed);missing.removeAll(actual);return missing;
    }
    public boolean hasUserAction(String user,UUID turn){
        try {
            return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from agent_action_receipts r join finance_agent_turns t on t.id=r.turn_id
                    where t.user_id=? and t.id=? and (r.domain<>'memory' or r.operation<>'save'))
                """,Boolean.class,user,turn));
        } catch(org.springframework.dao.DataAccessException unavailable) {
            return false;
        }
    }
    private static final Pattern CALENDAR_PROMISE = Pattern.compile(
            "(?:^|[.!?\\n])\\s*(?:vou|irei)\\s+(?:marcar|agendar|confirmar|salvar|registrar)\\s+"
                    + "(?:(?:a|o|na|no|uma|um|agora)\\s+){0,3}(?:consulta|compromisso|reuniao|evento|agendamento|agenda)\\b");
    private static final Pattern DONE=Pattern.compile("\\b(anotei|registrei|salvei|cadastrei|adicionei|inclui|criei|atualizei|alterei|removi|exclui|apaguei|agendei|cancelei|configurei|resgatei|retirei|apliquei|transferi|marquei|memorizei|guardei|efetuei|realizei|conclui|concluid[oa]s?|registrad[oa]s?|salv[oa]s?|agendad[oa]s?|marcad[oa]s?|cancelad[oa]s?|atualizad[oa]s?|removid[oa]s?|excluid[oa]s?|efetuad[oa]s?|realizad[oa]s?|criad[oa]s?|adicionad[oa]s?|configurad[oa]s?)\\b");
    private static final Map<String,Pattern> DOMAINS=Map.of(
        "finance",Pattern.compile("r\\$|\\b(despesa|receita|gasto|lancamento|financeiro)\\b"),
        "investment",Pattern.compile("\\b(caixinha|resgate|aporte|investimento|aplicacao|carteira)\\b"),
        "household",Pattern.compile("\\b(lista|carrinho|despensa|estoque|compra de mercado)\\b"),
        "calendar",Pattern.compile("\\b(compromisso|evento|reuniao|agenda|lembrete|agendamento|consulta medica)\\b"),
        "alarm",Pattern.compile("\\b(alarme|despertador)\\b"),
        "memory",Pattern.compile("\\b(memoria|preferencia)\\b"));
    static Set<String> claimedDomains(String response){
        String text=Normalizer.normalize(Objects.toString(response,""),Normalizer.Form.NFD).replaceAll("\\p{M}","").toLowerCase(Locale.ROOT);
        var domains=new LinkedHashSet<String>();
        for(String sentence:text.split("[.!?\\n]+")){
            if(!DONE.matcher(sentence).find()||sentence.matches("(?s).*\\b(nao|ainda nao|vou|posso|poderia|preciso|para|se)\\b.{0,70}"+DONE.pattern()+".*"))continue;
            var sentenceDomains=new LinkedHashSet<String>();
            DOMAINS.forEach((domain,pattern)->{if(pattern.matcher(sentence).find())sentenceDomains.add(domain);});
            // A resgate/caixinha result may include reais; require the investment receipt,
            // rather than a separate finance write that would duplicate the movement.
            if((sentenceDomains.contains("investment")||sentenceDomains.contains("household"))
                    &&!sentence.matches("(?s).*\\b(despesa|receita|gasto|lancamento|financeiro)\\b.*"))sentenceDomains.remove("finance");
            domains.addAll(sentenceDomains);
        }
        return domains;
    }
}
