package ayla.chat.queue;

/** The worker writes a durable barrier before changes or final history persistence. */
public final class ChatJobContext implements AutoCloseable {
    private static final ThreadLocal<ChatJobContext> CURRENT=new ThreadLocal<>();
    private final Runnable barrier;
    private final Runnable rejected;
    private final Runnable check;
    private Thread modelThread;
    private boolean cancelled;
    private boolean dispatched;
    private boolean accepted;
    private boolean preparedMedia;
    public ChatJobContext(Runnable barrier){this(barrier,()->{});}
    public ChatJobContext(Runnable barrier,Runnable rejected){this(barrier,rejected,()->{});}
    public ChatJobContext(Runnable barrier,Runnable rejected,Runnable check){
        this.barrier=barrier;this.rejected=rejected;this.check=check;CURRENT.set(this);
    }
    public boolean dispatched(){return dispatched;}
    public static boolean active(){return CURRENT.get()!=null;}
    public static boolean safeToRequeue(){var scope=CURRENT.get();return scope!=null&&!scope.accepted&&!scope.dispatched&&!scope.preparedMedia;}
    public static void mediaPrepared(){var scope=CURRENT.get();if(scope!=null)scope.preparedMedia=true;}
    public static void beforeInference(){
        var scope=CURRENT.get();
        if(scope!=null){
            if(scope.dispatched)scope.check.run();
            else {scope.barrier.run();scope.dispatched=true;}
        }
    }
    public static void checkpoint(){
        var scope=CURRENT.get();
        if(scope!=null)scope.check.run();
    }
    public static <T> T modelRequest(java.util.function.Supplier<T> request) {
        var scope=CURRENT.get();
        if(scope==null)return request.get();
        synchronized(scope){
            scope.check.run();
            if(scope.cancelled)throw new java.util.concurrent.CancellationException();
            scope.modelThread=Thread.currentThread();
        }
        try{return request.get();}
        finally{
            synchronized(scope){
                scope.modelThread=null;
                if(scope.cancelled)Thread.interrupted();
            }
            scope.check.run();
        }
    }
    public synchronized void cancelModelRequest(){
        cancelled=true;
        if(modelThread!=null)modelThread.interrupt();
    }
    public static void inferenceAccepted(){var scope=CURRENT.get();if(scope!=null)scope.accepted=true;}
    public static void admissionRejected(){
        var scope=CURRENT.get();
        if(scope!=null&&!scope.accepted){scope.rejected.run();scope.dispatched=false;}
    }
    @Override public void close(){CURRENT.remove();}
}
