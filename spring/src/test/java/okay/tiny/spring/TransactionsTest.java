package okay.tiny.spring;

import static okay.tiny.Async.await;
import static okay.tiny.Async.blocking;
import static okay.tiny.Async.future;
import static okay.tiny.Fx.*;
import static okay.tiny.Std.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import okay.tiny.Has;
import okay.tiny.Async;
import okay.tiny.Async.Work;
import okay.tiny.Fx;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.DefaultTransactionDefinition;
import org.springframework.transaction.support.SimpleTransactionStatus;

/** A transaction around a part of a program: a real database (H2) for what it does, a recorded one for the guards. */
class TransactionsTest {
  static final EmbeddedDatabase database = new EmbeddedDatabaseBuilder().setType(EmbeddedDatabaseType.H2)
      .generateUniqueName(true).build();
  static final JdbcTemplate jdbc = new JdbcTemplate(database);
  static final Transactions transactions = new Transactions(new DataSourceTransactionManager(database));

  sealed interface Notes {
    record Write(String note) implements Notes, Op<Void, Notes> {}
  }

  interface Wrong { Fail<String, Wrong> fail = Fail.of(Wrong.class); }

  static <B, R> Handler<Notes, B, B, R> notes() {
    return handling(Notes.class, op -> switch (op) {
      case Notes.Write write -> {
        jdbc.update("insert into notes values (?)", write.note());
        yield answer(write, null);
      }
    });
  }

  static <R extends Notes> Comp<String, R> write(String note) {
    return perform(new Notes.Write(note)).map(done -> note);
  }

  static <R extends Notes & Wrong> Comp<String, R> writeAndFail(String note) {
    return perform(new Notes.Write(note)).flatMap(done -> Wrong.fail.with("after " + note));
  }

  @BeforeEach
  void empty() {
    jdbc.execute("create table if not exists notes (note varchar(40))");
    jdbc.update("delete from notes");
  }

  List<String> written() { return jdbc.queryForList("select note from notes order by note", String.class); }

  @Test
  void aPartThatEndsWithAValueIsCommitted() {
    assertEquals("a", run(Has.<String>top().then(at -> putNotes(at, notes()))
        .handle(transactions.transactional(write("a")))));
    assertEquals(List.of("a"), written());
  }

  /** Left with a value of its handler's — no exception anywhere — the part is rolled back; the one before stays. */
  @Test
  void aPartThatIsLeftIsRolledBack() {
    Optional<String> none = run(Has.<Optional<String>>top().then(at -> putNotes(at, notes()))
        .then(at -> putWrong(at, Wrong.fail.option()))
        .handle(transactions.transactional(TransactionsTest.<Notes>write("kept"))
            .flatMap(kept -> transactions.transactional(writeAndFail("lost")))));
    assertEquals(Optional.empty(), none);
    assertEquals(List.of("kept"), written());
  }

  @Test
  void aPartThatFailsIsRolledBackAndTheExceptionIsThrownAsItIs() {
    IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
        () -> run(Has.<String>top().then(at -> putNotes(at, notes())).handle(transactions.transactional(
            write("lost").map(note -> { throw new IllegalArgumentException("no"); })))));
    assertEquals("no", thrown.getMessage());
    assertEquals(List.of(), written());
  }

  /** A part in a transaction of its own stays when the one around it is rolled back. */
  @Test
  void aPartInANewTransactionIsCommittedAlone() {
    assertThrows(IllegalStateException.class, () -> run(Has.<String>top().then(at -> putNotes(at, notes())).handle(
        transactions.transactional(TransactionsTest.<Notes>write("outer")
            .flatMap(outer -> transactions.inNew(TransactionsTest.<Notes>write("audit")))
            .map(audit -> { throw new IllegalStateException("the outer fails"); })))));
    assertEquals(List.of("audit"), written());
  }

  /** Under blocking() a wait inside the part is on the thread that began the transaction: nothing to refuse. */
  @Test
  void aWaitInsideThePartUnderBlockingIsFine() {
    Work<String> elsewhere = done -> new Thread(() -> done.value("b")).start();
    Comp<String, Async> part = Has.<Async, String>row().then(at -> putNotes(at, notes()))
        .handle(transactions.transactional(await(elsewhere).flatMap(TransactionsTest::write)));
    assertEquals("b", run(Has.<String>top().then(Async::blocking).handle(part)));
    assertEquals(List.of("b"), written());
  }

  // ---- what cannot be taken back is done when the transaction has been committed, and not if it is rolled back

  interface Mail { Emit<String, Mail> emit = Emit.of(Mail.class); }

  static <R extends Notes & Mail & Wrong> Comp<String, R> writeAndMail(String note, boolean fails) {
    return perform(new Notes.Write(note)).flatMap(written -> Mail.emit.tell("about " + note))
        .flatMap(told -> fails ? Wrong.fail.with("after the mail") : pure(note));
  }

  @Test
  void whatIsSaidAfterCommitIsDoneOnlyIfTheTransactionIsCommitted() {
    List<String> sent = new ArrayList<>();
    for (boolean fails : new boolean[] {false, true}) {
      List<String> duringThePart = new ArrayList<>();
      run(Has.<Optional<String>>top().then(at -> putNotes(at, notes())).then(at -> putWrong(at, Wrong.fail.option()))
          .then(at -> putMail(at, Mail.emit.to(mail -> Transactions.afterCommit(() -> sent.add(mail)))))
          .handle(transactions.transactional(writeAndMail(fails ? "lost" : "kept", fails)
              .map(note -> { duringThePart.addAll(sent); return note; }))));
      if (!fails) assertEquals(List.of(), duringThePart);          // told inside the part, sent only after it
    }
    assertEquals(List.of("about kept"), sent);
    assertEquals(List.of("kept"), written());

    // with no transaction in force: at once
    Transactions.afterCommit(() -> sent.add("at once"));
    assertEquals(List.of("about kept", "at once"), sent);
  }

  /** An application with two databases makes a `Transactions` for each manager: each ends its own. */
  @Test
  void twoManagersAreTwoTransactions() {
    EmbeddedDatabase second = new EmbeddedDatabaseBuilder().setType(EmbeddedDatabaseType.H2)
        .generateUniqueName(true).build();
    JdbcTemplate other = new JdbcTemplate(second);
    other.execute("create table notes (note varchar(40))");
    Transactions others = new Transactions(new DataSourceTransactionManager(second));
    Handler<Notes, String, String, Object> both = handling(Notes.class, op -> switch (op) {
      case Notes.Write write -> {
        jdbc.update("insert into notes values (?)", write.note());
        other.update("insert into notes values (?)", write.note());
        yield answer(write, null);
      }
    });
    // the first database's transaction is committed, the second's — around it — rolled back by the failure
    assertThrows(IllegalStateException.class, () -> run(Has.<String>top().then(at -> putNotes(at, both)).handle(
        others.transactional(transactions.transactional(TransactionsTest.<Notes>write("a"))
            .map(note -> { throw new IllegalStateException("after the first has been committed"); })))));
    assertEquals(List.of("a"), written());
    assertEquals(List.of(), other.queryForList("select note from notes", String.class));
    second.shutdown();
  }

  // ---- the two things that would break it, refused where they happen. With a manager that only records: nothing
  // real is left open on the thread of the test.

  static class Recorded implements PlatformTransactionManager {
    final List<String> did = new ArrayList<>();

    @Override public TransactionStatus getTransaction(TransactionDefinition definition) {
      did.add("begin");
      return new SimpleTransactionStatus();
    }

    @Override public void commit(TransactionStatus status) { did.add("commit"); }

    @Override public void rollback(TransactionStatus status) { did.add("rollback"); }
  }

  @Test
  void aPartThatGoesOnOnAnotherThreadIsRefused() {
    Recorded recorded = new Recorded();
    Transactions recording = new Transactions(recorded);
    // the work ends only when the program has begun to wait for it: one that ends as it is started is gone on
    // with by its starter, on the thread the transaction was begun on — and nothing would be refused
    var waiting = new java.util.concurrent.CountDownLatch(1);
    Work<String> elsewhere = done -> new Thread(() -> {
      try { waiting.await(); } catch (InterruptedException stopped) { return; }
      done.value("b");
    }, "elsewhere").start();
    var ends = future(recording.transactional(await(elsewhere)));
    waiting.countDown();
    ExecutionException failed = assertThrows(ExecutionException.class, () -> ends.get(5, TimeUnit.SECONDS));
    assertEquals(IllegalStateException.class, failed.getCause().getClass());
    String said = failed.getCause().getMessage();
    assertTrue(said.startsWith("cannot commit on elsewhere a transaction begun on "), said);
    assertTrue(said.contains("Async.blocking()"), said);
    assertEquals(List.of("begin"), recorded.did);            // neither committed nor rolled back from the wrong thread
  }

  @Test
  void aRestGoneOnWithTwiceInsideThePartIsRefused() {
    Recorded recorded = new Recorded();
    Transactions recording = new Transactions(recorded);
    IllegalStateException refused = assertThrows(IllegalStateException.class,
        () -> run(Has.<List<Integer>>top().then(at -> choice(at, all()))
            .handle(recording.transactional(choose(List.of(1, 2))))));
    assertTrue(refused.getMessage().startsWith("the part in transactional(..) has ended a second time"),
        refused.getMessage());
    assertEquals(List.of("begin", "commit"), recorded.did);

    // the handler of the choice inside the part: one end, one commit
    recorded.did.clear();
    assertEquals(List.of(1, 2), run(recording.transactional(
        Has.<Object, List<Integer>>row().then(at -> choice(at, all())).handle(choose(List.of(1, 2))))));
    assertEquals(List.of("begin", "commit"), recorded.did);
  }

  @Test
  void theDefinitionIsTheOneGiven() {
    List<TransactionDefinition> asked = new ArrayList<>();
    Transactions recording = new Transactions(new Recorded() {
      @Override public TransactionStatus getTransaction(TransactionDefinition definition) {
        asked.add(definition);
        return super.getTransaction(definition);
      }
    });
    DefaultTransactionDefinition readOnly = new DefaultTransactionDefinition();
    readOnly.setReadOnly(true);
    assertEquals(1, run(recording.transactional(readOnly, pure(1))));
    assertEquals(2, run(recording.inNew(pure(2))));
    assertTrue(asked.get(0).isReadOnly());
    assertEquals(TransactionDefinition.PROPAGATION_REQUIRES_NEW, asked.get(1).getPropagationBehavior());
  }

  @SuppressWarnings("unchecked")
  static <R, P, M extends P, X, A, B> Has<R, M, ? extends Notes, X, B> putNotes(Has<R, P, M, A, B> in,
      Handler<Notes, X, A, ? super M> h) {
    return (Has<R, M, ? extends Notes, X, B>) Has.put(in, h);
  }

  @SuppressWarnings("unchecked")
  static <R, P, M extends P, X, A, B> Has<R, M, ? extends Wrong, X, B> putWrong(Has<R, P, M, A, B> in,
      Handler<Wrong, X, A, ? super M> h) {
    return (Has<R, M, ? extends Wrong, X, B>) Has.put(in, h);
  }

  @SuppressWarnings("unchecked")
  static <R, P, M extends P, X, A, B> Has<R, M, ? extends Mail, X, B> putMail(Has<R, P, M, A, B> in,
      Handler<Mail, X, A, ? super M> h) {
    return (Has<R, M, ? extends Mail, X, B>) Has.put(in, h);
  }
}
