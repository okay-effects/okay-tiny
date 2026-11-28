package sample;

import static okay.tiny.Fx.perform;
import static okay.tiny.Fx.run;

import java.util.Set;
import okay.tiny.Fx;
import okay.tiny.Fx.Comp;
import okay.tiny.spring.Transactions;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sample.JpaHandlers.Entities;
import sample.Payments.Receipt;

/** The same use cases with the accounts answered through JPA: one handler in the chain is another. */
@Service
public class JpaPaymentService {
  private final Handlers handlers;
  private final JpaHandlers jpa;
  private final Transactions transactions;

  public JpaPaymentService(Handlers handlers, JpaHandlers jpa, Transactions transactions) {
    this.handlers = handlers;
    this.jpa = jpa;
    this.transactions = transactions;
  }

  @Transactional
  public Receipt pay(String from, String to, long amount) {
    return run(Fx.<Receipt>top().handler(handlers.refusing()).handler(handlers.clock()).handler(jpa.accounts())
        .handle(Payments.pay(from, to, amount)));
  }

  /** Each payment in a transaction of its own, and so in a persistence context of its own. */
  public String payBoth(String from, String to, long first, long second) {
    return run(Fx.<String>top().handler(handlers.clock()).handler(jpa.accounts())
        .handle(PaymentService.both(handlers, transactions, from, to, first, second)));
  }

  /** What is lazy is read inside the program, inside the method's transaction: its context is open. */
  @Transactional(readOnly = true)
  public Set<String> tags(String name) {
    return run(Fx.<Set<String>>top().handler(jpa.entities())
        .handle(perform(new Entities.Find(name)).map(account -> Set.copyOf(account.tags()))));
  }

  /** The same with the transaction around the part: read in the part, it is read; the part gives a value. */
  public Set<String> tagsInAPart(String name) {
    return run(Fx.<Set<String>>top().handler(jpa.entities()).handle(transactions.transactional(
        JpaPaymentService.<Entities>find(name).map(account -> Set.copyOf(account.tags())))));
  }

  /** The entity itself given out of the part: its context ended with the part's transaction. */
  public Account foundInAPart(String name) {
    return run(Fx.<Account>top().handler(jpa.entities()).handle(transactions.transactional(find(name))));
  }

  static <R extends Entities> Comp<Account, R> find(String name) { return perform(new Entities.Find(name)); }
}
