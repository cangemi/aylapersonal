package ayla.voice;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class VoiceSettingsService {
    private final JdbcTemplate jdbc;
    private final String owner;

    public VoiceSettingsService(JdbcTemplate jdbc,
                                @org.springframework.beans.factory.annotation.Value("${ayla.chat.owner-id:local-owner}") String owner) {
        this.jdbc = jdbc;
        this.owner = owner;
    }
    public VoiceSettings get() {
        return jdbc.queryForObject("select voice,speed,pitch_hz from voice_settings where id=1",
                (rs,n)->new VoiceSettings(rs.getString(1),rs.getBigDecimal(2),rs.getInt(3)));
    }
    public VoiceSettings update(VoiceSettings settings) {
        jdbc.update("update voice_settings set voice=?,speed=?,pitch_hz=? where id=1",
                settings.voice(),settings.speed(),settings.pitchHz());
        return settings;
    }
    private boolean personal(String userId) {
        return !owner.equals(userId);
    }
    public VoiceSettings get(String userId) {
        if(!personal(userId)) return get();
        var rows=jdbc.query("select voice,speed,pitch_hz from user_agent_settings where user_id=? and voice is not null",
                (rs,n)->new VoiceSettings(rs.getString(1),rs.getBigDecimal(2),rs.getInt(3)),userId);
        return rows.isEmpty()?new VoiceSettings(VoiceSettings.DEFAULT_VOICE,new java.math.BigDecimal("1.02"),2):rows.getFirst();
    }
    public VoiceSettings update(String userId,VoiceSettings settings) {
        if(!personal(userId)) return update(settings);
        jdbc.update("""
                insert into user_agent_settings(user_id,voice,speed,pitch_hz) values (?,?,?,?)
                on conflict (user_id) do update set voice=excluded.voice,speed=excluded.speed,pitch_hz=excluded.pitch_hz""",
                userId,settings.voice(),settings.speed(),settings.pitchHz());
        return settings;
    }
}
