package ayla.localmodel;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class AgentSettings {
    private final JdbcTemplate jdbc;
    private final String owner;

    public AgentSettings(JdbcTemplate jdbc, @Value("${ayla.chat.owner-id:local-owner}") String owner) {
        this.jdbc = jdbc;
        this.owner = owner;
    }

    public String instructions(String user) {
        if (owner.equals(user))
            return jdbc.queryForObject("select instructions from ayla_agent_configuration where id=1", String.class);
        return jdbc.queryForList("select instructions from user_agent_settings where user_id=?", String.class, user)
                .stream().findFirst().orElse("");
    }

    public String update(String user, String instructions) {
        String text = instructions == null ? "" : instructions.trim();
        if (owner.equals(user)) jdbc.update("update ayla_agent_configuration set instructions=? where id=1", text);
        else jdbc.update("""
                insert into user_agent_settings(user_id,instructions) values (?,?)
                on conflict (user_id) do update set instructions=excluded.instructions
                """, user, text);
        return text;
    }
}
