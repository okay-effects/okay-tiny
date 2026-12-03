package okay.tiny.spring;

import static okay.tiny.Async.await;
import static okay.tiny.Fx.*;
import static okay.tiny.Std.*;
import static okay.tiny.spring.Reactive.mono;
import static okay.tiny.spring.Reactive.work;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.r2dbc.spi.ConnectionFactories;
import io.r2dbc.spi.ConnectionFactory;
import java.util.List;
import java.util.Optional;
import okay.tiny.Has;
import okay.tiny.Async;
import okay.tiny.Fx;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.r2dbc.connection.R2dbcTransactionManager;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.transaction.reactive.TransactionalOperator;

/**
 * A reactive database (R2DBC, H2): the handler answers with a `Mono` of the driver, the transaction is Reactor's —
 * kept in its context, on no thread — and it reaches every statement because the context goes through a program.
 */
class R2dbcTest {
  static final ConnectionFactory database =
      ConnectionFactories.get("r2dbc:h2:mem:///okaytiny?options=DB_CLOSE_DELAY=-1");
  static final DatabaseClient client = DatabaseClient.create(database);
  static final TransactionalOperator transaction = TransactionalOperator.create(new R2dbcTransactionManager(database));

  sealed interface Notes {
    record Write(String note) implements Notes, Op<Long, Notes> {}
  }

  interface Wrong { Fail<String, Wrong> fail = Fail.of(Wrong.class); }

  /** A reactive handler: it asks `Async` for the driver's `Mono`, and goes on with the rest when that has ended. */
  static <B, R extends Async> Handler<Notes, B, B, R> notes() {
    return handling(Notes.class, op -> switch (op) {
      case Notes.Write write -> on(write, (s, k) ->
          Async.<Long, R>await(work(client.sql("insert into notes values ($1)").bind(0, write.note())
              .fetch().rowsUpdated())).flatMap(rows -> k.apply(rows, s)));
    });
  }

  static <R extends Notes> Comp<String, R> write(String note) {
    return perform(new Notes.Write(note)).map(rows -> note);
  }

  static <R extends Notes & Wrong> Comp<String, R> writeAndFail(String note) {
    return perform(new Notes.Write(note)).flatMap(rows -> Wrong.fail.with("after " + note));
  }

  @BeforeEach
  void empty() {
    client.sql("create table if not exists notes (note varchar(40))").then().block();
    client.sql("delete from notes").then().block();
  }

  List<String> written() {
    return client.sql("select note from notes order by note").map((row, meta) -> row.get("note", String.class))
        .all().collectList().block();
  }

  /** The whole program in a transaction of a TransactionalOperator: what it wrote is rolled back by its failure. */
  @Test
  void aProgramAsAMonoIsInTheTransactionAroundIt() {
    Comp<String, Async> kept = Has.<Async, String>row().then(at -> putNotes(at, notes())).handle(write("kept"));
    assertEquals("kept", transaction.transactional(mono(kept)).block());

    Comp<String, Async> lost = Has.<Async, String>row().then(at -> putNotes(at, notes()))
        .handle(R2dbcTest.<Notes>write("lost").map(note -> { throw new IllegalStateException("after the write"); }));
    assertThrows(IllegalStateException.class, () -> transaction.transactional(mono(lost)).block());

    // had the statement not been in the transaction, it would be written: each is its own, with no context
    assertEquals(List.of("kept"), written());
  }

  /** A transaction around a part: of two parts the one that fails is rolled back, the other stays. */
  @Test
  void aPartInAReactiveTransaction() {
    Comp<String, Async> first = Has.<Async, String>row().then(at -> putNotes(at, notes())).handle(write("first"));
    Comp<Optional<String>, Async> second = Has.<Async, Optional<String>>row().then(at -> putNotes(at, notes()))
        .then(at -> putWrong(at, Wrong.fail.orThrow(IllegalStateException::new)))
        .handle(writeAndFail("second").map(Optional::of));
    Comp<String, Async> both = Reactive.<String, Async>transactional(transaction, first).flatMap(one ->
        Reactive.<Optional<String>, Async>transactional(transaction, second).map(two -> one));
    assertThrows(IllegalStateException.class, () -> mono(both).block());
    assertEquals(List.of("first"), written());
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
}
