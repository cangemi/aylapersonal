package ayla.chat.service;

/** Separates spoken prose from a small, copyable WhatsApp companion message. */
public record VoiceReplyText(String speech, String supplement) {
    private static final String MARKER="[[AYLA_TEXT]]";
    private static final java.util.regex.Pattern RECORDING_BRIEF = java.util.regex.Pattern.compile(
            "(?iu)\\b(?:para gravar (?:esse |este |o |um )?[áa]udio|montar (?:essa |esta |a )grava[çc][ãa]o)\\b"
            + "|\\b(?:posso|consigo) gravar[^.!?]{0,60}\\b(?:[áa]udio|mensagem)\\b[^.!?]{0,60}\\bpreciso\\b");
    private static final String TOOL_NAME="(?:finance|investment|calendar|alarm|household|personal_memory|conversation_history|conversation_context|web|tool)_[a-z_]+";
    private static final java.util.regex.Pattern TOOL_CUES=java.util.regex.Pattern.compile(
            "(?iu)\\(\\s*(?:ferramenta\\s*:?\\s*)?"+TOOL_NAME+"\\s*\\)"
            +"|\\[\\s*(?:ferramenta\\s*:?\\s*)?"+TOOL_NAME+"\\s*\\]|\\x60?\\b"+TOOL_NAME+"\\b\\x60?");
    public static String withoutToolCues(String content) {return TOOL_CUES.matcher(content).replaceAll("").strip();}
    static boolean asksForRecordingDetails(String content) {return RECORDING_BRIEF.matcher(content).find();}
    private static final java.util.regex.Pattern EMOJI=java.util.regex.Pattern.compile("[\\p{So}\\p{Sk}\\uFE0E\\uFE0F\\u200D\\u20E3]");
    public static VoiceReplyText split(String content) {
        int marker=content.indexOf(MARKER);
        String speech=withoutToolCues(marker<0?content:content.substring(0,marker));
        String supplement=marker<0?"":content.substring(marker+MARKER.length()).replace(MARKER,"").trim();
        if(supplement.isBlank()) {
            var urls=java.util.regex.Pattern.compile("https?://[^\\s<>\\[\\]\\\"]+").matcher(speech);
            var unique=new java.util.LinkedHashSet<String>();
            while(urls.find()) unique.add(urls.group().replaceFirst("[).,;!?]+$",""));
            supplement=String.join("\n",unique);
        }
        speech=speech.replaceAll("\\[([^\\]]+)\\]\\(https?://[^\\s)]+\\)","$1")
                .replaceAll("https?://[^\\s<>\\[\\]\\\"]+","").trim();
        speech=spokenDatesAndMoney(speech);
        speech=EMOJI.matcher(speech).replaceAll("").replaceAll("\\s{2,}"," ").trim();
        if (speech.equalsIgnoreCase(supplement.replaceAll("\\s{2,}"," "))) supplement="";
        return new VoiceReplyText(speech.isBlank()?"Deixei as informações por escrito para você.":speech,
                supplement.isBlank()?null:supplement);
    }
    private static String spokenDatesAndMoney(String text) {
        var money=java.util.regex.Pattern.compile("(?i)R\\$\\s*([0-9]+)(?:[,.]([0-9]{2}))?").matcher(text);
        var out=new StringBuffer();
        while(money.find()) {
            String reais=money.group(1), cents=money.group(2);
            String spoken=reais+" reais";
            if(cents!=null && !cents.equals("00")) spoken += " e "+Integer.parseInt(cents)+" centavos";
            money.appendReplacement(out, java.util.regex.Matcher.quoteReplacement(spoken));
        }
        money.appendTail(out);
        var date=java.util.regex.Pattern.compile("\\b(\\d{1,2})/(\\d{1,2})/(\\d{4})(?:\\s+às\\s+(\\d{1,2}):(\\d{2}))?", java.util.regex.Pattern.CASE_INSENSITIVE).matcher(out.toString());
        var result=new StringBuffer();
        String[] months={"janeiro","fevereiro","março","abril","maio","junho","julho","agosto","setembro","outubro","novembro","dezembro"};
        while(date.find()) {
            String spoken="dia "+Integer.parseInt(date.group(1))+" de "+months[Integer.parseInt(date.group(2))-1]+" de "+yearWords(Integer.parseInt(date.group(3)));
            if(date.group(4)!=null) spoken += ", às "+Integer.parseInt(date.group(4))+" horas e "+Integer.parseInt(date.group(5))+" minutos";
            date.appendReplacement(result, java.util.regex.Matcher.quoteReplacement(spoken));
        }
        date.appendTail(result);
        return result.toString();
    }
    private static String yearWords(int year) {
        if (year >= 2000 && year < 2100) {
            int rest = year - 2000;
            return rest == 0 ? "dois mil" : "dois mil e " + underHundred(rest);
        }
        return Integer.toString(year);
    }
    private static String underHundred(int value) {
        String[] units={"zero","um","dois","três","quatro","cinco","seis","sete","oito","nove"};
        String[] teens={"dez","onze","doze","treze","quatorze","quinze","dezesseis","dezessete","dezoito","dezenove"};
        String[] tens={"","","vinte","trinta","quarenta","cinquenta","sessenta","setenta","oitenta","noventa"};
        if (value < 10) return units[value];
        if (value < 20) return teens[value-10];
        return tens[value/10] + (value%10 == 0 ? "" : " e "+units[value%10]);
    }
    public static String clean(String content) {return content.replace(MARKER,"\n\n").trim();}
}
