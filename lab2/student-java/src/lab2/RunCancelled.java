package lab2;

public class RunCancelled extends RuntimeException {
    public RunCancelled() {
        super();
    }
    public RunCancelled(String message) {
        super(message);
    }
}
