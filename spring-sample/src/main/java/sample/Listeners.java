package sample;

import static okay.tiny.Fx.perform;
import static okay.tiny.Fx.run;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import okay.tiny.Has;
import okay.tiny.Fx;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import sample.Payments.Clock;
import sample.Payments.Receipt;

/**
 * Spring's listeners, both ways round. What a use case told of reaches them as events, by Spring's own rules; and a
 * listener — of an event, of a schedule, as one of a queue would be — is an entry point: a method that calls run.
 */
@Component
public class Listeners {
  /** Asks for a payment: what a message from a queue would be. */
  public record PaymentRequested(String from, String to, long amount) {}

  private final PaymentService payments;
  private final Handlers handlers;
  private final List<Receipt> heard = new CopyOnWriteArrayList<>();
  private final List<Receipt> committed = new CopyOnWriteArrayList<>();
  private final AtomicLong ticks = new AtomicLong();

  public Listeners(PaymentService payments, Handlers handlers) {
    this.payments = payments;
    this.handlers = handlers;
  }

  /** At once, as the use case tells it — inside its transaction, whether or not that will be committed. */
  @EventListener
  void heard(Receipt receipt) { heard.add(receipt); }

  /** After the commit, and not at all if the use case is rolled back: Spring's own way to say it. */
  @TransactionalEventListener
  void committed(Receipt receipt) { committed.add(receipt); }

  /** A listener as an entry point: the event is the request, and the method runs the use case as a service does. */
  @EventListener
  void requested(PaymentRequested request) { payments.pay(request.from(), request.to(), request.amount()); }

  /** A schedule as an entry point: Spring calls it on its scheduler, and it runs a program there. */
  @Scheduled(fixedDelay = 50)
  void tick() {
    long now = run(Has.<Long>top().then(at -> Boundaries.Puts.clock(at, handlers.clock()))
        .handle(perform(new Clock.Now())));
    if (now > 0) ticks.incrementAndGet();
  }

  public List<Receipt> heard() { return List.copyOf(heard); }

  public List<Receipt> committed() { return List.copyOf(committed); }

  public long ticks() { return ticks.get(); }

  public void clear() {
    heard.clear();
    committed.clear();
  }
}
