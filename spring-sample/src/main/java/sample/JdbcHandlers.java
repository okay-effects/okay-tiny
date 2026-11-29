package sample;

import static okay.tiny.Fx.*;

import okay.tiny.Fx.Handler;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import sample.Payments.Accounts;
import sample.Payments.Clock;

/** The handlers of the running service: the database through JdbcTemplate, the system's clock. A bean. */
@Component
public class JdbcHandlers implements Handlers {
  private final JdbcTemplate jdbc;

  public JdbcHandlers(JdbcTemplate jdbc) { this.jdbc = jdbc; }

  @Override public <B, R> Handler<Accounts, B, B, R> accounts() {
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

  @Override public <B, R> Handler<Clock, B, B, R> clock() {
    return handling(Clock.class, op -> switch (op) { case Clock.Now now -> answer(now, System.currentTimeMillis()); });
  }
}
