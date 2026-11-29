package sample;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.test.context.EmbeddedKafka;

/**
 * A Kafka topic as the entry point of a use case: a broker in this JVM, a message sent to it, and the listener runs
 * the use case — written in the database when it is paid, rolled back when it is refused after it wrote.
 */
@SpringBootTest(properties = {"sample.kafka=true", "spring.kafka.bootstrap-servers=${spring.embedded.kafka.brokers}",
    "spring.kafka.consumer.auto-offset-reset=earliest"})
@EmbeddedKafka(partitions = 1, topics = "payments")
class KafkaPaymentsTest {
  @Autowired KafkaTemplate<String, String> kafka;
  @Autowired KafkaPayments listener;
  @Autowired JdbcTemplate jdbc;

  @BeforeEach
  void reset() {
    jdbc.update("update accounts set balance = 100 where name = 'ann'");
    jdbc.update("update accounts set balance = 0 where name = 'bob'");
    jdbc.update("merge into accounts (name, balance) key (name) values ('closed', 0)");
  }

  long balance(String account) {
    return jdbc.queryForObject("select balance from accounts where name = ?", Long.class, account);
  }

  @Test
  void aMessageIsAnEntryPoint() throws Exception {
    kafka.send("payments", "ann,bob,30");
    kafka.send("payments", "ann,closed,20");
    for (int i = 0; i < 300 && (listener.paid().isEmpty() || listener.refused().isEmpty()); i++) Thread.sleep(50);
    assertEquals(1, listener.paid().size());
    assertEquals(30, listener.paid().get(0).amount());
    // paid: written; refused after it moved the money: the listener's transaction rolled back
    assertEquals(70, balance("ann"));
    assertEquals(30, balance("bob"));
    assertEquals(0, balance("closed"));

    // the refusal was made once: the message was not delivered again
    kafka.send("payments", "ann,bob,1");
    for (int i = 0; i < 300 && listener.paid().size() < 2; i++) Thread.sleep(50);
    assertEquals(List.of("the account closed is closed"), listener.refused());
  }
}
