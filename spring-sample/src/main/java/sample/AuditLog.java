package sample;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import okay.tiny.Fx.Op;
import org.springframework.stereotype.Component;

/** Every operation asked by a use case, as data: given to run as its second argument. */
@Component
public class AuditLog {
  private final List<Op<?, ?>> asked = new CopyOnWriteArrayList<>();

  private volatile Thread on;

  public void record(Op<?, ?> op) {
    asked.add(op);
    on = Thread.currentThread();
  }

  /** The thread the last operation was asked on. */
  public Thread askedOn() { return on; }

  public List<Op<?, ?>> asked() { return List.copyOf(asked); }

  public void clear() { asked.clear(); }
}
