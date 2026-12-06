package ayla.chat.service;

import java.text.Normalizer;
import java.util.*;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import ayla.localmodel.FinanceIntent;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import ayla.localmodel.LocalModelClient;
import tools.jackson.databind.json.JsonMapper;

/**
 * Decide no modelo local pequeno se a conversa pode ser respondida ali mesmo ou precisa de ferramentas.
 * Quando houver ferramenta, devolve uma frase de espera contextual; quando não houver, resposta direta.
 * Tudo que falhar cai fora do caminho local e o turno segue normalmente pela fila.
 */
@Service
public class LocalTurnRouter {
    private static final JsonMapper json=JsonMapper.builder().build();
    private static final Pattern FENCE=Pattern.compile("(?s)```(?:json)?\\s*(.*?)\\s*```");
    private static final Pattern JSON_OBJECT=Pattern.compile("(?s)\\{.*\\}");
    private static final String MONEY="(?:saldo|extrato|fatura|boleto|pix|despesa|receitas?(?!\\s+de)|lancamento|gasto|gastei|recebi|recebidos?|recebimentos?|paguei|pagamento|dinheiro|reais|centavos?|nota\\s+fiscal|comprovante|salarios?|poupanca|invest\\w*|aporte|resgate|cdb|tesouro|dividas?|orcamento|transacoes?|r\\$|quanto (?:que )?(?:eu )?tenho|(?:previsao|projecao)(?: financeira)? (?:para|pro|do) (?:o )?proximo mes)";
    private static final String AGENDA="(?:agenda|marcar|marcando|marquei|compromisso|consulta|reunioes?|remarcar|lembrete|lembra|lembrou|lembrar|avisa|avisar|notifica|notificar|alarme|calendario|disponibilidade|agendar|agendei|cancelar)";
    private static final String SHOP="(?:comprar|compras?|comprei|carrinho|despensa|estoque|mercado|supermercado|checkout|precos?|lista\\s+de\\s+compras)";
    private static final String ACTION="(?:registra|registre|registrar|registrei|anota|anote|anotei|anotar|salvei|salva|salve|salvar|cadastrei|cadastrar|editar|excluir|apagar|ajustar|transferir|confirmar|finalizar|executar)";
    private static final String CURRENT="(?:noticias?|clima|cotacoes?|dolares?|eleicao|ibovespa|inflacao|selic|ipca|pesquisa|pesquise|google|internet|memoria|esqueci)";
    private static final Pattern MUST_ROUTE=Pattern.compile("\\b(?:"+MONEY+"|"+AGENDA+"|"+SHOP+"|"+ACTION+"|"+CURRENT+")\\b|\\br\\$\\s*\\d",Pattern.CASE_INSENSITIVE);
    private static final Pattern MONEY_ROUTE=Pattern.compile("\\b"+MONEY+"\\b",Pattern.CASE_INSENSITIVE);
    private static final Pattern AGENDA_ROUTE=Pattern.compile("\\b"+AGENDA+"\\b",Pattern.CASE_INSENSITIVE);
    private static final Pattern SHOP_ROUTE=Pattern.compile("\\b"+SHOP+"\\b",Pattern.CASE_INSENSITIVE);
    private static final Pattern ACTION_ROUTE=Pattern.compile("\\b"+ACTION+"\\b",Pattern.CASE_INSENSITIVE);
    private static final Pattern ACTION_FOLLOW_UP=Pattern.compile(
            "^(?:(?:pode (?:sim|fazer|deixar)|isso mesmo|pode|sim|confirma|faz isso|manda|esse|essa|o primeiro|a primeira)(?:[.! ,]+)?|(?:as|pelas) \\d.*)$");
    private static final Pattern ACTION_REPLY=Pattern.compile("^(?:pronto|feito|concluido)[.! ,]*$");
    private static final Pattern PERSONAL_UPDATE=Pattern.compile(
            "\\b(?:eu gosto|eu adoro|eu amo|eu odeio|gosto de|adoro|prefiro|nao gosto|deixei de gostar|meu nome|me chamo|me chame|me chama de|minha preferencia|meu favorito|minha favorita|sou alergic[oa]|sou intolerante)\\b"
            +"|^(?:gosto|amo|odeio|prefiro)\\b");
    private static final Pattern MIC_CHECK=Pattern.compile(
            "(?:(?:oi|ola|alo|ayla|tudo bom) )*(?:alo|(?:voce )?(?:ta|esta|consegue|estamos) (?:me )?(?:ouvindo|escutando|ouvir))");
    private final LocalModelClient client;
    private final JdbcTemplate jdbc;
    private final ayla.localmodel.AgentSettings settings;
    private final ayla.auth.UserProfileService profiles;
    private final ayla.chat.session.ConversationContext context;
    private final ayla.memory.PersonalMemoryService memory;
    public LocalTurnRouter(LocalModelClient client,JdbcTemplate jdbc,ayla.localmodel.AgentSettings settings,
                           ayla.auth.UserProfileService profiles,ayla.chat.session.ConversationContext context,
                           ayla.memory.PersonalMemoryService memory) {
        this.client=client;this.jdbc=jdbc;this.settings=settings;this.profiles=profiles;
        this.context=context;this.memory=memory;
    }
    public record Decision(boolean reply,String hold,String text) {}
    public record SpeechChunk(String speech,ayla.voice.VoiceEmotion emotion,boolean chuckle) {}
    /** Deterministic path for trivial turns; it never loads the agent context. */
    public String trivialReply(String message) {
        if (message == null || message.isBlank()) return null;
        String normalized = normalize(message).replaceAll("[!?.,]+", " ").replaceAll("\\s+", " ").strip();
        return switch (normalized) {
            case "oi", "ola", "alo", "oi ayla", "ola ayla" -> "Oi! Tô por aqui.";
            case "bom dia" -> "Bom dia! Tô por aqui.";
            case "boa tarde" -> "Boa tarde! Tô por aqui.";
            case "boa noite" -> "Boa noite! Tô por aqui.";
            case "obrigado", "obrigada", "valeu", "brigado", "brigada" -> "Imagina!";
            case "tudo bem", "como voce esta", "como vc esta" -> "Tô bem, e você?";
            default -> null;
        };
    }
    /** Lexical gate used before constructing the full tool-agent context. */
    public static boolean needsTools(String message) {
        if (message == null || message.isBlank()) return false;
        String normalized = normalize(message);
        return MUST_ROUTE.matcher(normalized).find() || FinanceIntent.relevant(message)
                || PERSONAL_UPDATE.matcher(normalized).find() || AgentActionReceipts.requiresTool(message);
    }
    /** One recent exchange is enough for the compact conversational path. */
    public List<Map<String,String>> simpleHistory(String user,UUID conversation) {
        var all=history(user,conversation);
        return all.size()<=2 ? all : all.subList(all.size()-2,all.size());
    }
    /** Compact system contract for a small-model conversational turn. */
    public String compactSystem(String user) {
        var prompt=new StringBuilder("""
                Você é Ayla, uma assistente pessoal local. Responda em português brasileiro, com naturalidade,
                carinho e personalidade, em até três frases quando o assunto for simples. Responda somente ao
                pedido atual. Use o diálogo recente apenas para referências diretas. Não invente dados pessoais,
                não diga que consultou ou alterou algo e não execute ações neste caminho.
                """);
        try {
            String custom=settings==null?null:settings.instructions(user);
            if(custom!=null&&!custom.isBlank())prompt.append("\nPreferências confirmadas:\n").append(custom,0,Math.min(custom.length(),600));
        }catch(RuntimeException ignored){}
        try {
            if(profiles!=null) {
                String profile=profiles.instructions(user);
                prompt.append("\n").append(profile,0,Math.min(profile.length(),800));
            }
        }catch(RuntimeException ignored){}
        return prompt.toString();
    }
    /** Responde no modelo local ou devolve a frase de espera; hold nulo significa seguir pela fila sem aviso. */
    public Decision decide(String user,UUID conversation,String message,boolean live,boolean interrupted) {
        return decide(user,conversation,message,live,interrupted,null);
    }
    public Decision decide(String user,UUID conversation,String message,boolean live,boolean interrupted,
                           Consumer<SpeechChunk> speech) {
        if(message==null||message.isBlank())return new Decision(false,null,null);
        String nameReply=profiles.answerNameQuestion(user,message);
        if(nameReply!=null)return new Decision(true,null,nameReply);
        String normalized=normalize(message);
        if(live && MIC_CHECK.matcher(normalized.replaceAll("[!?.,]+"," ").replaceAll("\\s+"," ").strip()).matches()){
            String name=profiles.conversationalName(user);
            return new Decision(true,null,name==null?"Tô te ouvindo.":"[[AYLA_TONE:WARM]] Tô te ouvindo, "+name+".");
        }
        if(requiresTools(message) || ACTION_FOLLOW_UP.matcher(normalized).matches() && pendingAction(user,conversation))
            return new Decision(false,holdFor(message),null);
        if(!live)return new Decision(false,null,null);
        String prompt=message.strip();
        String system=system(user,conversation,message,live,speech!=null);
        if(live&&interrupted)system+="\nA resposta anterior pode não ter sido ouvida. Responda à última fala.";
        if(speech!=null){
            var reply=new LiveReplyStream(message,speech);
            return reply.finish(client.stream(user,system,history(user,conversation),prompt,reply::accept));
        }
        String content=client.complete(user,system,history(user,conversation),prompt,live);
        if(content==null)return new Decision(false,null,null);
        var parsed=parse(content);
        if(parsed==null)return new Decision(false,null,null);
        String action=Objects.toString(parsed.get("action"),"");
        if("hold".equalsIgnoreCase(action))return new Decision(false,holdFor(message),null);
        if("reply".equalsIgnoreCase(action) && parsed.get("text") instanceof String text
                && !text.isBlank() && routable(message,text))return new Decision(true,null,text.strip());
        return new Decision(false,null,null);
    }
    /** Somente papo comum e fatos já ditos ficam no modelo local; tudo que exige dado ou ferramenta vai para a fila. */
    static boolean routable(String message,String reply) {
        String normalizedMessage=normalize(message),normalizedReply=normalize(reply);
        return !ChatToolIntent.internalReply(reply)
                && !MUST_ROUTE.matcher(normalizedMessage).find()
                && !MUST_ROUTE.matcher(normalizedReply).find()
                && !ACTION_REPLY.matcher(normalizedReply.strip()).matches()
                && !AgentActionReceipts.promisesTool(reply)
                && SpontaneousVoice.lighthearted(normalizedMessage,normalizedReply);
    }
    private static boolean requiresTools(String message) {
        String normalized=normalize(message);
        return needsTools(message);
    }
    private boolean pendingAction(String user,UUID conversation) {
        var turns=history(user,conversation);
        if(turns.size()<2)return true;
        return requiresTools(turns.get(turns.size()-2).get("content"));
    }
    /** Frase curta contextual para os casos em que o modelo local não pôde escolher a espera. */
    public static String holdFor(String message) {
        String text=normalize(message);
        if(MONEY_ROUTE.matcher(text).find())return "Deixa eu conferir isso no financeiro, um instante.";
        if(AGENDA_ROUTE.matcher(text).find())return "Deixa eu checar na agenda, só um momento.";
        if(SHOP_ROUTE.matcher(text).find())return "Deixa eu olhar a lista de compras, um instante.";
        if(ACTION_ROUTE.matcher(text).find())return "Só um instante, deixa eu executar isso.";
        return "Deixa eu ver isso, um instante.";
    }
    private String system(String user,UUID conversation,String message,boolean live,boolean streaming) {
        return system(user,conversation,message,live,streaming,streaming?AylaInstructions.LOCAL_STREAM:AylaInstructions.LOCAL);
    }
    private String system(String user,UUID conversation,String message,boolean live,boolean streaming,String instructions) {
        var prompt=new StringBuilder(instructions);
        if(live&&!streaming) prompt.append(AylaInstructions.VOICE_TONE).append("\nEsta é uma conversa por voz em português brasileiro. A fala veio de uma transcrição automática. "
                +"Use o contexto para entender palavras parecidas e peça uma repetição curta quando ficar ambígua. "
                +"Normalmente uma frase bem colocada basta. Responda ao que acabou de ouvir.");
        try {
            String custom=settings==null?null:settings.instructions(user);
            if(custom!=null&&!custom.isBlank())
                prompt.append("\nPreferências adicionais da conta:\n").append(custom,0,Math.min(custom.length(),1500));
        }catch(RuntimeException ignored){}
        try {
            if(profiles!=null)prompt.append("\n").append(profiles.instructions(user));
        }catch(RuntimeException ignored){}
        try {
            if(context.personalMemory(user,conversation,context.primary(user,conversation)))
                prompt.append(memory.context(user,message,1400));
        }catch(RuntimeException ignored){}
        return prompt.toString();
    }
    public List<Map<String,String>> history(String user,UUID conversation) {
        try {
            var rows=jdbc.query("""
                    select user_message,assistant_message from conversation_context_turns
                    where user_id=? and conversation_id=? order by created_at desc,id desc limit 10
                    """,(rs,n)->Map.entry(shorten(rs.getString(1)),shorten(rs.getString(2))),user,conversation);
            var messages=new ArrayList<Map<String,String>>();
            for(int i=rows.size()-1;i>=0;i--) {
                String question=cleanMarkers(rows.get(i).getKey()),answer=rows.get(i).getValue();
                if(question.isBlank()||answer.isBlank()||ChatToolIntent.internalReply(answer))continue;
                messages.add(Map.of("role","user","content",question));
                messages.add(Map.of("role","assistant","content",answer));
            }
            return messages;
        }catch(RuntimeException unavailable){return List.of();}
    }
    private static Map<String,Object> parse(String content) {
        String raw=content.strip();
        var fence=FENCE.matcher(raw);
        if(fence.find())raw=fence.group(1).strip();
        var parsed=tryParse(raw);
        if(parsed!=null)return parsed;
        var object=JSON_OBJECT.matcher(raw);
        return object.find()?tryParse(object.group()):Map.of();
    }
    private static Map<String,Object> tryParse(String raw) {
        if(raw==null||raw.isBlank())return null;
        try{return json.readValue(raw,Map.class);}
        catch(RuntimeException invalid){return null;}
    }
    private static String cleanMarkers(String text) {
        if(text==null)return "";
        return text.replaceFirst("^\\[AYLA_LIVE]\\s*","").replaceFirst("^\\[AYLA_SEARCH_REQUIRED]\\s*","").strip();
    }
    private static String shorten(String text) {
        if(text==null)return "";
        String cleaned=cleanMarkers(text);
        return cleaned.length()<=800?cleaned:cleaned.substring(0,800);
    }
    private static String normalize(String text) {
        if(text==null)return "";
        return Normalizer.normalize(text,Normalizer.Form.NFD).replaceAll("\\p{M}","").toLowerCase(Locale.ROOT);
    }
}
