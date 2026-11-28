package sample;

import static okay.tiny.Fx.answer;
import static okay.tiny.Fx.handling;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.HashMap;
import java.util.Map;
import okay.tiny.Fx.Handler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import sample.Payments.Accounts;
import sample.Payments.Clock;

/**
 * The whole service — controller, service, the boundary, Spring's transaction — with the handlers swapped: the
 * accounts are a map, the clock stands still. One bean is replaced; nothing is mocked, and no use case knows.
 */
@SpringBootTest
@Import(SwappedHandlersTest.InMemory.class)
class SwappedHandlersTest {
  /** The bean that makes the handlers, with those that reach outside answered in memory. */
  static final class InMemoryHandlers extends Handlers {
    final Map<String, Long> balances = new HashMap<>();

    InMemoryHandlers() { super(null); }                       // no JdbcTemplate: nothing here reaches a database

    @Override public <B, R> Handler<Accounts, B, B, R> accounts() {
      return handling(Accounts.class, op -> switch (op) {
        case Accounts.Balance balance -> answer(balance, balances.getOrDefault(balance.account(), 0L));
        case Accounts.Move move -> {
          balances.merge(move.from(), -move.amount(), Long::sum);
          balances.merge(move.to(), move.amount(), Long::sum);
          yield answer(move, null);
        }
      });
    }

    @Override public <B, R> Handler<Clock, B, B, R> clock() {
      return handling(Clock.class, op -> switch (op) { case Clock.Now now -> answer(now, 1700L); });
    }
  }

  @TestConfiguration
  static class InMemory {
    @Bean
    @Primary
    InMemoryHandlers inMemoryHandlers() { return new InMemoryHandlers(); }
  }

  @Autowired InMemoryHandlers handlers;
  @Autowired WebApplicationContext application;
  @Autowired JdbcTemplate jdbc;
  MockMvc web;

  @BeforeEach
  void reset() {
    web = MockMvcBuilders.webAppContextSetup(application).build();
    handlers.balances.clear();
    handlers.balances.put("ann", 50L);
    jdbc.update("update accounts set balance = 100 where name = 'ann'");
  }

  @Test
  void theServiceRunsOnHandlersInMemory() throws Exception {
    // the clock stands still, so the receipt is known to the millisecond
    web.perform(post("/pay").param("from", "ann").param("to", "bob").param("amount", "30"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.at").value(1700));
    assertEquals(Map.of("ann", 20L, "bob", 30L), handlers.balances);

    // the refusal is the program's own rule, over the balance in memory: 20 left
    web.perform(post("/pay").param("from", "ann").param("to", "bob").param("amount", "30"))
        .andExpect(status().isConflict()).andExpect(content().string("insufficient funds"));

    // and the database was never asked
    assertEquals(100L, jdbc.queryForObject("select balance from accounts where name = 'ann'", Long.class));
  }
}
