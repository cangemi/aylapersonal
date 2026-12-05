package ayla.localmodel;

import ayla.voice.MyAgentController;

import ayla.chat.controller.ChatController;
import ayla.chat.controller.TurnPreviewController;
import ayla.chat.dto.ChatErrorResponse;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.*;

@RestControllerAdvice(assignableTypes = {ChatController.class, TurnPreviewController.class,
        ayla.chat.controller.ConversationController.class, MyAgentController.class,
        ayla.memory.PersonalMemoryController.class})
public class LocalModelExceptionHandler {
    @ExceptionHandler(ayla.finance.FinanceException.class)
    public ResponseEntity<ChatErrorResponse> finance(ayla.finance.FinanceException error) {
        return ResponseEntity.status(error.status()).body(new ChatErrorResponse(error.getMessage(), "finance"));
    }
    @ExceptionHandler(LocalModelException.class)
    public ResponseEntity<ChatErrorResponse> handle(LocalModelException error) {
        return ResponseEntity.status(error.status()).body(new ChatErrorResponse(error.getMessage(), "ollama"));
    }
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ChatErrorResponse> invalid(MethodArgumentNotValidException error) {
        return ResponseEntity.badRequest().body(new ChatErrorResponse("Requisição inválida. Verifique os campos e seus tamanhos.", "ollama"));
    }
}
