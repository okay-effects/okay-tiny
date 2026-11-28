package okay.tiny.spring;

import static okay.tiny.Fx.*;
import static okay.tiny.Std.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import okay.tiny.Fx;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.DataSourceTransactionManagerAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** The observers, and the bean a Spring Boot application is given. */
class SeenTest {
  sealed interface Accounts {
    record Balance(String account) implements Accounts, Op<Long, Accounts> {}
    record Move(String from, String to, long amount) implements Accounts, Op<Void, Accounts> {}
  }

  interface Count { State<Integer, Count> state = State.of(Count.class); }

  static <R extends Accounts & Count> Comp<Long, R> pay() {
    return perform(new Accounts.Balance("ann")).flatMap(balance ->
        perform(new Accounts.Move("ann", "bob", 30)).flatMap(moved ->
            perform(new Accounts.Balance("ann")).flatMap(left -> Count.state.update(n -> n + 1).map(x -> left))));
  }

  static <B, R> Handler<Accounts, B, B, R> accounts() {
    return handling(Accounts.class, op -> switch (op) {
      case Accounts.Balance balance -> answer(balance, 70L);
      case Accounts.Move move -> answer(move, null);
    });
  }

  @Test
  void everyOperationIsInTheLogAndInTheMetrics() {
    Logger log = (Logger) LoggerFactory.getLogger("payments");
    log.setLevel(Level.DEBUG);
    ListAppender<ILoggingEvent> lines = new ListAppender<>();
    lines.start();
    log.addAppender(lines);
    SimpleMeterRegistry registry = new SimpleMeterRegistry();

    assertEquals(70L, run(Fx.<Long>top().handler(accounts()).handler(Count.state.local(0)).handle(pay()),
        Seen.logged(log).andThen(Seen.counted(registry))));

    assertEquals(List.of("Balance[account=ann]", "Move[from=ann, to=bob, amount=30]", "Balance[account=ann]"),
        lines.list.stream().map(ILoggingEvent::getFormattedMessage).limit(3).toList());
    assertEquals(2.0, registry.counter("okay.tiny.operations", "effect", "Accounts", "operation", "Balance").count());
    assertEquals(1.0, registry.counter("okay.tiny.operations", "effect", "Accounts", "operation", "Move").count());
    // a template's operations — the state's get and put — are counted under the template
    assertEquals(1.0, registry.counter("okay.tiny.operations", "effect", "State", "operation", "Get").count());
  }

  @Test
  void transactionsIsABeanWhereThereIsATransactionManager() {
    new ApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(DataSourceAutoConfiguration.class,
            DataSourceTransactionManagerAutoConfiguration.class, OkayTinyAutoConfiguration.class))
        .run(context -> assertTrue(context.containsBean("okayTinyTransactions")));
    new ApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(OkayTinyAutoConfiguration.class))
        .run(context -> assertFalse(context.containsBean("okayTinyTransactions")));
  }
}
