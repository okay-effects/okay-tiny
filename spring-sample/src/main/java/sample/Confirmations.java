package sample;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import okay.tiny.Async.Work;
import org.springframework.stereotype.Component;

/**
 * A client that answers later, on a thread of its own, by a callback — as a bank's gateway would. What it gives is
 * a work: a function given what to call. Nothing is started until a program asks for it.
 */
@Component
public class Confirmations {
  private final ExecutorService elsewhere = Executors.newSingleThreadExecutor(task -> {
    Thread thread = new Thread(task, "confirmations");
    thread.setDaemon(true);
    return thread;
  });
  private volatile Thread askedOn;

  /** Amounts up to 1000 are confirmed. */
  public Work<Boolean> of(String account, long amount) {
    return done -> {
      askedOn = Thread.currentThread();
      elsewhere.execute(() -> done.value(amount <= 1000));
    };
  }

  /** The thread that asked last: the one the program was on when it began to wait. */
  public Thread askedOn() { return askedOn; }
}
