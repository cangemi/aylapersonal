package ayla.localmodel;

public class LocalModelException extends RuntimeException {
    private final int status;
    public LocalModelException(int status, String message) {
        super(message);
        this.status = status;
    }
    public int status() { return status; }
}
