package sample;

import static okay.tiny.Fx.*;

import java.util.Optional;
import okay.tiny.Fx.Handler;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import sample.Payments.Accounts;
import sample.Payments.Clock;
import sample.Payments.Refuse;

/** The handlers: where the database and the clock are reached. A bean, like any adapter. */
@Component
public class Handlers {
  private final JdbcTemplate jdbc;

  public Handlers(JdbcTemplate jdbc) { this.jdbc = jdbc; }

  public <B, R> Handler<Accounts, B, B, R> accounts() {
    return handling(Accounts.class, op -> switch (op) {
      case Accounts.Balance b ->
          answer(b, jdbc.queryForObject("select balance from accounts where name = ?", Long.class, b.account()));
      case Accounts.Move m -> {
        jdbc.update("update accounts set balance = balance - ? where name = ?", m.amount(), m.from());
        jdbc.update("update accounts set balance = balance + ? where name = ?", m.amount(), m.to());
        yield answer(m, null);
      }
    });
  }

  public <B, R> Handler<Clock, B, B, R> clock() {
    return handling(Clock.class, op -> switch (op) { case Clock.Now now -> answer(now, System.currentTimeMillis()); });
  }

  /** A refusal as the exception the rest of the service already knows. */
  public <B, R> Handler<Refuse, B, B, R> refusing() {
    return handling(Refuse.class, op -> { switch (op) { case Refuse.Because b -> throw new Refused(b.why()); } });
  }

  /** A refusal as a value: the part is left, and gives none. */
  public <A, R> Handler<Refuse, A, Optional<A>, R> optional() {
    return folding(Refuse.class, null, (s, a) -> Optional.of(a), op -> leave(Optional.empty()));
  }
}
