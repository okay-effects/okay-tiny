package sample;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;
import sample.Boundaries.Ledger;
import sample.Payments.Receipt;

/**
 * A listener of a Kafka topic as an entry point: a message asks for a payment, and the method runs the use case as
 * a service's does — the handlers put once (`Ledger`), in the method's transaction of the database. Only where the
 * application says so: `sample.kafka=true`, so the other tests start no consumer.
 */
@Component
@ConditionalOnProperty(name = "sample.kafka", havingValue = "true")
public class KafkaPayments {
  private final Ledger<?> ledger;
  private final List<Receipt> paid = new CopyOnWriteArrayList<>();
  private final List<String> refused = new CopyOnWriteArrayList<>();

  public KafkaPayments(Ledger<?> ledger) { this.ledger = ledger; }

  /**
   * "from,to,amount". A refusal is the use case's own answer, not a message that failed to be delivered: it is
   * told, the transaction is rolled back — and the message is not thrown back to Kafka, whose error handler would
   * deliver it again, and the refusal be made ten times.
   */
  @KafkaListener(topics = "payments", groupId = "sample")
  @Transactional
  public void requested(String message) {
    String[] asked = message.split(",");
    try {
      paid.add(ledger.run(Payments.payToClosedIf(asked[0], asked[1], Long.parseLong(asked[2]))));
    } catch (Refused refusal) {
      refused.add(refusal.getMessage());
      TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
    }
  }

  public List<Receipt> paid() { return List.copyOf(paid); }

  public List<String> refused() { return List.copyOf(refused); }
}
