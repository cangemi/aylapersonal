package ayla.chat.session;

import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import ayla.localmodel.LocalModelException;
import ayla.whatsapp.WhatsappGateway;

/** Deletion is exposed only to authenticated frontend clients, never to agent tools. */
@Service
public class ConversationDeletion {
    private final JdbcTemplate jdbc;private final TransactionTemplate tx;private final WhatsappGateway whatsapp;
    private final ayla.cluster.ClusterOperations cluster;
    public ConversationDeletion(JdbcTemplate jdbc,PlatformTransactionManager manager,WhatsappGateway whatsapp,ayla.cluster.ClusterOperations cluster){this.jdbc=jdbc;tx=new TransactionTemplate(manager);this.whatsapp=whatsapp;this.cluster=cluster;}
    private Map<String,Object> owned(String user,UUID id){var rows=jdbc.queryForList("select c.* from chat_conversations c where c.user_id=? and c.id=?",user,id);if(rows.isEmpty())throw new LocalModelException(404,"Conversa não encontrada.");return rows.getFirst();}
    private boolean personalCandidate(String user,UUID id){return Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from whatsapp_chats c join whatsapp_instances i on i.id=c.instance_id where i.owner_user_id=? and c.conversation_id=? and c.enabled and not c.mention_only and c.is_group)",Boolean.class,user,id));}
    public Object plan(String user,UUID id){
        if(owned(user,id).get("deleted_at")!=null)throw new LocalModelException(404,"Conversa já apagada.");
        if(personalCandidate(user,id)){
            try{return whatsapp.write("POST","/internal/conversations/"+id+"/removal-check",Map.of(),user);}
            catch(RuntimeException unavailable){return Map.of("removeWhatsappGroup",false,"description","A conversa será apagada somente na Ayla. Não foi possível verificar o grupo; ele será preservado no WhatsApp.");}
        }
        return Map.of("removeWhatsappGroup",false,"description","A conversa e seu histórico serão apagados somente na Ayla. A conversa ou grupo do WhatsApp será preservado.");
    }
    public Object delete(String user,UUID id,boolean removeWhatsappGroup){
        return cluster.exclusive("chat:"+id,()->{
            var current=owned(user,id);if(current.get("deleted_at")!=null)return Map.of("deleted",true,"whatsappGroupDeleted",false);
            ensureIdle(user,id);
            boolean groupDeleted=false;
            if(removeWhatsappGroup){
                if(!personalCandidate(user,id))throw new LocalModelException(409,"Esta conversa não é mais o grupo principal. Atualize antes de apagar.");
                Object result;
                try{result=whatsapp.write("POST","/internal/conversations/"+id+"/remove-personal-group",Map.of(),user);}
                catch(ayla.whatsapp.WhatsappException error){throw new LocalModelException(error.status(),"Não consegui confirmar a remoção do grupo. A conversa foi preservada na Ayla; atualize o WhatsApp antes de tentar novamente.");}
                if(!(result instanceof Map<?,?> response)||!Boolean.TRUE.equals(response.get("deleted")))throw new LocalModelException(503,"Não consegui confirmar a exclusão do grupo. A conversa foi preservada aqui.");
                groupDeleted=true;
            }
            tx.execute(status->{
                jdbc.queryForList("select user_id from chat_users where user_id=? for update",user);
                ensureIdle(user,id);
                jdbc.update("update chat_conversations set deleted_at=now() where user_id=? and id=? and deleted_at is null",user,id);
                jdbc.update("update chat_users set current_conversation_id=null where user_id=? and current_conversation_id=?",user,id);
                jdbc.update("update whatsapp_chats c set conversation_id=null,history_reset_at=now(),updated_at=now() from whatsapp_instances i where c.instance_id=i.id and i.owner_user_id=? and c.conversation_id=?",user,id);
                jdbc.update("delete from proactive_messages where user_id=? and conversation_id=?",user,id);
                jdbc.update("delete from conversation_context_turns where user_id=? and conversation_id=?",user,id);
                jdbc.update("delete from calendar_conversation_plans where user_id=? and conversation_id=?",user,id);
                jdbc.update("delete from finance_chat_drafts where user_id=? and conversation_id=?",user,id);
                jdbc.update("delete from finance_chat_messages where user_id=? and conversation_id=?",user,id);
                jdbc.update("update finance_agent_turns set user_message='' where user_id=? and conversation_id=?",user,id);
                jdbc.update("delete from agent_tool_calls where job_id in (select id from chat_jobs where user_id=? and conversation_id=?)",user,id);
                jdbc.update("update chat_jobs set status=case when status='QUEUED' then 'CANCELLED' else status end,request_json=null,result_json=null,user_message='',notice='Conversa apagada.',delivered_at=now() where user_id=? and conversation_id=?",user,id);
                return true;
            });
            return Map.of("deleted",true,"whatsappGroupDeleted",groupDeleted);
        });
    }
    private void ensureIdle(String user,UUID id){if(Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from chat_jobs where user_id=? and conversation_id=? and (status='RUNNING' or (status='NEEDS_REVIEW' and review_released_at is null)))",Boolean.class,user,id)))throw new LocalModelException(409,"Aguarde a Ayla terminar o pedido desta conversa antes de apagar.");}
}
