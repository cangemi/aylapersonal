package ayla.localmodel;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
public class ToolCallTrace {
    private final JdbcTemplate jdbc;
    private final JsonMapper json;

    public ToolCallTrace(JdbcTemplate jdbc, JsonMapper json) {
        this.jdbc=jdbc;
        this.json=json;
    }

    void record(String user, String name, Instant start, long duration, String status, Object payload, Object response) {
        String requestId=MDC.get("requestId");
        if(requestId==null) return;
        UUID job;
        try { job=UUID.fromString(requestId); }
        catch(IllegalArgumentException invalid) { return; }
        try {
            jdbc.update("""
                    insert into agent_tool_calls(job_id,tool_name,started_at,duration_ms,status,payload,response)
                    select id,?,?,?,?,cast(? as jsonb),cast(? as jsonb) from chat_jobs where id=? and user_id=?
                    """,name,Timestamp.from(start),duration,status,encode(payload),encode(response),job,user);
        } catch(RuntimeException error) {
            LoggerFactory.getLogger(getClass()).warn("Não foi possível armazenar o detalhe da chamada de ferramenta. tipo={}",error.getClass().getSimpleName());
        }
    }

    private String encode(Object value) {
        return json.writeValueAsString(redact(json.readValue(json.writeValueAsString(value),Object.class)));
    }

    private static Object redact(Object value) {
        if(value instanceof Map<?,?> map) {
            var result=new LinkedHashMap<String,Object>();
            map.forEach((key,entry)-> {
                String field=key.toString();
                String normalized=field.toLowerCase(Locale.ROOT);
                result.put(field, normalized.contains("password") || normalized.contains("token") || normalized.contains("secret")
                        || normalized.equals("authorizationurl") || normalized.equals("authorization") ? "[oculto]" : redact(entry));
            });
            return result;
        }
        if(value instanceof List<?> list) return list.stream().map(ToolCallTrace::redact).toList();
        return value;
    }
}
