package sample;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import sample.Payments.Receipt;

/** Spring's events and schedules: what a use case tells of, and listeners as entry points. */
@SpringBootTest
class ListenersTest {
  @Autowired PaymentService payments;
  @Autowired Listeners listeners;
  @Autowired ApplicationEventPublisher events;
  @Autowired JdbcTemplate jdbc;

  @BeforeEach
  void reset() {
    jdbc.update("update accounts set balance = 100 where name = 'ann'");
    jdbc.update("update accounts set balance = 0 where name = 'bob'");
    listeners.clear();
  }

  long balance() { return jdbc.queryForObject("select balance from accounts where name = 'ann'", Long.class); }

  /** The handler of what a use case tells is Spring's publisher: an @EventListener hears it, and one of the commit. */
  @Test
  void whatAUseCaseTellsOfIsPublishedAsSpringsEvents() {
    Receipt receipt = payments.payAndTell("ann", "bob", 30, false);
    assertEquals(List.of(receipt), listeners.heard());
    assertEquals(List.of(receipt), listeners.committed());
  }

  /** Told of and then rolled back: heard at once, but never by the listener of the commit. */
  @Test
  void aListenerOfTheCommitDoesNotHearWhatWasRolledBack() {
    assertThrows(Refused.class, () -> payments.payAndTell("ann", "bob", 30, true));
    assertEquals(1, listeners.heard().size());
    assertEquals(List.of(), listeners.committed());
    assertEquals(100, balance());
  }

  /** An event that asks for a payment — as a message from a queue would: its listener runs the use case. */
  @Test
  void aListenerIsAnEntryPoint() {
    events.publishEvent(new Listeners.PaymentRequested("ann", "bob", 30));
    assertEquals(70, balance());
  }

  /** And a schedule: Spring calls the method on its scheduler, which runs a program each time. */
  @Test
  void aScheduleIsAnEntryPoint() throws Exception {
    long before = listeners.ticks();
    for (int i = 0; i < 100 && listeners.ticks() < before + 2; i++) Thread.sleep(50);
    assertTrue(listeners.ticks() >= before + 2, "the schedule ran the program again");
  }
}
