# In a Spring Boot service

okay-tiny needs nothing of Spring and Spring nothing of it. What a Spring Boot service wants beside the library
is a small artifact of its own, `okay-tiny-spring` ([below](#okay-tiny-spring)). This page is what was tried,
and it is all run:
`spring-sample/` is a Spring Boot service on Java 21 — built and tested on two lines of it, 3.5 (Spring 6,
Hibernate 6) and 4.2 (Spring 7, Hibernate 7), the same sources on both — with a database (H2, through
`JdbcTemplate` and through JPA), Spring's transactions and a controller; `PaymentServiceTest`,
`JpaPaymentServiceTest`, `WaitingPaymentTest`, `SignedPaymentTest`, `SignedOverHttpTest`, `ListenersTest`,
`SwappedHandlersTest` and `VirtualThreadsTest` start the container and check each claim below.

**An application not written for this:** [okay-tiny-petclinic](https://github.com/okay-effects/okay-tiny-petclinic)
is Spring's own PetClinic with the rules of its pages of owners, pets and visits moved out of the controllers
into programs over three effects — the owners, the kinds of pet, today — and PetClinic's own tests, unchanged,
passing. What it took and what it gave are in its README.

## The shape

| Part | Is | Knows Spring |
|---|---|---|
| `Payments` | the business logic: effects, and programs that ask them | no |
| `Handlers`, `JdbcHandlers` | what makes the handlers — an interface — and the `@Component` that holds `JdbcTemplate` | yes |
| `Transactions` | okay-tiny-spring's bean: a transaction around a part of a program | yes |
| `Boundaries` | the handlers put once, as beans: `Ledger<?>`, `WaitingLedger<?>` | yes |
| `PaymentService` | a `@Service` whose methods run a program under them | yes |
| `PaymentController` | a `@RestController` that calls the service | yes |
| `JpaHandlers`, `JpaPaymentService` | the accounts answered through JPA: an entity, a repository | yes |
| `Confirmations` | a client that answers later, by a callback on a thread of its own: what it gives is a `Work` | yes |

Callers, the container and the controller see an ordinary service. The only new thing is inside its methods.

```java
@Service
public class PaymentService {
  private final Ledger<?> ledger;
  private final AuditLog audit;

  @Transactional
  public Receipt pay(String from, String to, long amount) {
    return ledger.run(Payments.pay(from, to, amount), audit::record);
  }
}
```

The handlers are put once, as a bean (`Boundaries`; [the guide, 12](guide.md#12-an-entry-point-of-an-application)):

```java
/** What a use case of the ledger may ask. */
public static final class Ledger<V extends Accounts & Clock & Refuse> extends Has.Named<V> {
  Ledger(Has.Fixed<? extends V> handlers) { super(handlers); }
}

@Bean
Ledger<?> ledger(Handlers handlers) {
  return Has.top().then(p -> Puts.refuse(p, handlers.refusing())).then(p -> Puts.clock(p, handlers.clock()))
      .then(p -> Puts.accounts(p, handlers.accounts())).then(p -> Has.as(p, Ledger::new));
}
// Puts: one function an effect, three lines each (Boundaries.Puts), or okay-tiny-sugar's for an @Effect
```

javac refuses a `Ledger` whose row names an effect no handler was put for, and a `ledger.run(..)` of a program
that asks more. A use case that needs a handler of its own — a refusal as an `Optional`, a transaction around
a part — still writes its chain, as `payBoth` below does.

A handler is where a bean is used:

```java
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
```

## What was checked

**One thread.** The machine runs a program on the thread that called `run`, from beginning to end. Everything
Spring binds to a thread — the transaction, the security context, the request — is where the handlers expect
it. This is the fact the rest stands on.

**`@Transactional` on the service method works as it always did.** The whole of `run` is inside the method's
transaction. A use case that writes and then refuses — the handler of `Refuse` throws — is rolled back by
Spring (`theMethodsTransactionRollsBackWhatAUseCaseWroteBeforeItFailed`: the money is moved, the refusal is
thrown, and the database has the balances it began with).

**An exception arrives as it was thrown.** A handler throws `Refused`; the service's caller, and the
controller's `@ExceptionHandler(Refused.class)`, get `Refused` — not a wrapper. It carries one suppressed
`Fx.Where` (the operation asked last, the handlers in force), which nothing has to look at
(`aRefusalIsTheServicesOwnException`, `theControllerSeesAnOrdinaryService`: 200 with a receipt, 409 with the
reason).

**A transaction around a part of a program.** Where one method needs two transactions, or a transaction and
no exception, the transaction is put around a part — `Transactions`, a bean of `okay-tiny-spring`:

```java
Comp<Optional<Receipt>, R> one =
    Has.<R, Optional<Receipt>>row().then(p -> Puts.refuse(p, handlers.optional()))
        .handle(transactions.transactional(Payments.pay(from, to, first)));
```

It is begun when the part is reached, committed when the part ends with a value, and rolled back when the part
is left or fails. `payBoth` makes two payments, each in its own transaction, with a refusal as a value
(`leave(Optional.empty())`) and no exception anywhere.

`aTransactionAroundAPartIsCommittedOrRolledBackWithThatPart`: the first payment is in the database, the second
— which moved money and was then refused — is not, and the method returned `"paid, refused"`. With
annotations this takes two beans, or a self-injection, because a call to a method of the same object does not
pass the proxy.

**The audit is the second argument of `run`.** `audit::record` is given every operation of the use case, as
values (`everyOperationOfAUseCaseIsInTheAuditLog`: `Balance[ann]`, `Move[ann, bob, 30]`, `Now[]`). No aspect,
and nothing that a private method or a lambda can walk past.

## A use case that waits

`Payments.payConfirmed` moves the money, asks the receiver's bank to confirm — a call that ends later, on
another thread — and refuses the payment if it does not. It asks `Async`; what waiting means is said at the entry
point, and there are two.

**The thread waits: `run`.** The use case stays an ordinary `@Transactional` method.

```java
@Transactional
public Receipt payConfirmed(String from, String to, long amount, Work<Boolean> confirmation) {
  return waiting.run(Payments.payConfirmed(from, to, amount, confirmation));
}
```

`waiting` keeps handlers with `Async::blocking` among its steps:

```java
Has.top().then(Async::blocking).then(p -> Puts.refuse(p, handlers.refusing()))
    .then(p -> Puts.clock(p, handlers.clock())).then(p -> Puts.accounts(p, handlers.accounts()))
    .then(p -> Has.as(p, WaitingLedger::new))
```

The program is on one thread from beginning to end, the wait included, so the transaction is there after the
wait as before it: what was written before the wait is rolled back by a refusal after it
(`whatWasWrittenBeforeAWaitIsRolledBackByARefusalAfterIt`). This is the one to use.

**With `spring.threads.virtual.enabled=true` that wait holds no thread of the platform.** Every request is then
on a virtual thread; the program waits on it, the transaction stays bound to it, and the same rollback holds
(`VirtualThreadsTest`, a real server). On Java 21 this is the whole of asynchrony a servlet service needs: the
code above, and a property.

**No thread waits: a future.** The same boundary runs the same program with no thread waiting —
`waiting.future(program, executor)` gives a `CompletableFuture`, and a controller may
return it — Spring MVC lets the request's thread go and answers when the future has ended; a failure reaches the
same `@ExceptionHandler` (`aControllerReturnsTheFuture`: 200 with a receipt, 409 with the reason).

```java
public CompletableFuture<Receipt> payLater(String from, String to, long amount, Work<Boolean> confirmation) {
  return waiting.future(later(transactions, from, to, amount, confirmation), executor, audit::record);
}

static <R extends Accounts & Clock & Refuse & Async> Comp<Receipt, R> later(..) {
  return Payments.<R>confirmed(confirmation)
      .flatMap(ok -> transactions.transactional(Payments.pay(from, to, amount)));
}
```

**Where the program goes on is said: the executor given to `future`.** Without one the rest runs on the thread
that ended the work — the client's, often an I/O thread that must not be kept at a database. With one, every
wait's end is handed to it (`Async.goingOn`); here Spring's own, `applicationTaskExecutor`
(`afterAWaitTheProgramIsOnSpringsExecutor`: a thread named `task-..`).

That thread is not the request's, and nothing Spring bound to the request's thread is there. So there is no
`@Transactional` on the method: it would have ended when the
method returned the future. The part that writes is put in `transactional(..)`, a transaction begun and ended on
the thread that runs that part, **with no wait inside it**
(`aUseCaseAsAFutureWritesInATransactionOfItsOwnOnTheThreadThatGoesOn`). A wait inside `transactional(part)`
under `future` would begin the transaction on one thread and end it on another, which Spring's transactions
cannot do: `Transactions` refuses it, with an exception that says so. Under `blocking()` it is fine.

**Spring's `@Async` needs nothing.** The method is put on Spring's executor, and there the use case is an
ordinary one: one thread from beginning to end, the wait included, in that thread's transaction
(`aUseCaseInAnAsyncMethodIsOnSpringsExecutorInItsTransaction`). One thing to know: `Async` is also the name of
okay-tiny's effect, so in a file that has both, one is written in full —
`@org.springframework.scheduling.annotation.Async`.

A client that returns a `CompletionStage` — `HttpClient.sendAsync`, a `Mono` by `toFuture()` — is a work in a
line: `stage(() -> client.sendAsync(request, handler))`.

## Events, listeners, schedules

`Listeners` and `ListenersTest`.

**What a use case tells of is published as Spring's events.** The program tells — `Events.emit.tell(receipt)` —
and the handler is Spring's publisher:

```java
.then(p -> Puts.events(p, Events.emit.to(events::publishEvent)))
```

Who listens, and when, is Spring's to say with its own annotations: an `@EventListener` hears it at once, inside
the use case's transaction; a `@TransactionalEventListener` after the commit, and not at all if the use case is
rolled back (`aListenerOfTheCommitDoesNotHearWhatWasRolledBack`). `Transactions.afterCommit`
([below](#okay-tiny-spring)) says the same in a handler, where there is no event to publish.

**A listener is an entry point.** A method that Spring calls — for an event, on a schedule, for a message of a
queue — runs a use case as a service's method does: it calls the service, or `run`. An `@EventListener` of a
request for a payment makes it (`aListenerIsAnEntryPoint`); a `@Scheduled` method runs a program on Spring's
scheduler each time (`aScheduleIsAnEntryPoint`).

**A Kafka topic** (`KafkaPayments`, `KafkaPaymentsTest`: a broker in the test's JVM, `@EmbeddedKafka`). A
`@KafkaListener` method is the entry point; it runs the use case under the handlers put once, in its own
`@Transactional` of the database:

```java
@KafkaListener(topics = "payments", groupId = "sample")
@Transactional
public void requested(String message) {
  try {
    paid.add(ledger.run(Payments.pay(from, to, amount)));
  } catch (Refused refusal) {
    refused.add(refusal.getMessage());
    TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
  }
}
```

A payment is written; one refused after it moved the money is rolled back. **A refusal is the use case's
answer, not a message that failed to be delivered**: it is not thrown back to Kafka, whose error handler would
deliver the message again — thrown, the same refusal is made ten times (the test fails so). On Spring Boot 4
Kafka's auto-configuration is a module of its own, `spring-boot-starter-kafka`; on 3.5 `spring-kafka` alone.

## Spring Security

`Security` is what any service has: a filter chain — `/signed/**` asks who it is, by HTTP Basic — and method
security on the beans. `SignedPayments` is the use case: who is signed in is an effect, `Who`, answered from
`SecurityContextHolder`. `SignedPaymentTest` calls the service; `SignedOverHttpTest` a real server.

- **From the request to the effect.** The chain signs the request in, and the program's `Who` is answered with
  the one who asked: `tess paid 30` (`whoAskedIsWhoTheUseCaseIsSignedBy`). Nobody signed in is stopped by the
  chain (401), the wrong role by the method's annotation (403), and nothing of the use case is run.

- **The annotation guards the entry point as it guards any bean's.** `@PreAuthorize("hasRole('TELLER')")` on the
  service method: with nobody signed in, or the wrong role, Spring refuses and nothing of the use case is run
  (`theEntryPointIsGuardedByItsAnnotation`).
- **Under `blocking()` who is signed in is known after a wait** — the security context is the thread's, and the
  program is on the thread it began on (`whoIsSignedInIsKnownAfterAWaitWhenTheThreadWaits`).
- **With no thread waiting it goes with the program where the executor carries it**, and only there:

  ```java
  ledger.future(program, new DelegatingSecurityContextExecutor(executor, SecurityContextHolder.getContext()))
  ```

  The context of the call is taken at the entry point and held by the executor the program goes on on. On a
  plain executor the same use case is signed by `nobody`
  (`whoIsSignedInGoesWithTheProgramOnAnExecutorThatCarriesIt`). Over HTTP too: a controller returns the future,
  the request's thread is let go, and the answer is still `tess paid 30`
  (`whoAskedGoesWithTheProgramAcrossAWaitThatHoldsNoThread`). The same holds for anything bound to a thread
  — an MDC, a tenant: the executor that carries it is the one given to `goingOn`.

## okay-tiny-spring

```kotlin
implementation("io.github.okay-effects:okay-tiny-spring:0.1.0")
```

It depends on okay-tiny alone; Spring, SLF4J, Micrometer and Reactor are the application's, and what is not there is not
asked for. What is in it (`spring/`; `TransactionsTest`, `SeenTest`, `ReactiveTest`, `EachTest`, `WebFluxTest`):

**`Transactions`** — a bean, by an auto-configuration. It takes the application's transaction manager when a
part is first put in a transaction, so it does not depend on which of Spring Boot's auto-configurations made
the manager, whose names differ from one Spring Boot to the next. An application with several
managers and none primary makes one for each — `new Transactions(manager)` — and the bean says so where it
is used:

| | |
|---|---|
| `transactions.transactional(part)` | the part in a transaction of the defaults: joined to the one in force |
| `transactions.inNew(part)` | in a transaction of its own, committed or rolled back alone — an audit that stays when the use case fails |
| `transactions.transactional(definition, part)` | as a `TransactionDefinition` says: propagation, isolation, read only, a timeout |

Spring's transaction is the thread's. Two things would break one put around a part, and each is refused where
it happens, by an `IllegalStateException` that says what to do:

- **the part goes on on another thread** — a wait inside it under `Async.start` or `Async.future`. Nothing is
  committed or rolled back from the wrong thread; wait before the part or after it, or run under `blocking()`
  (`aPartThatGoesOnOnAnotherThreadIsRefused`);
- **the part ends twice** — a rest gone on with twice inside it by a handler outside it, as `Std.all()` around
  the transaction. One transaction is not ended twice: put that handler inside the part, or a transaction in
  each way (`aRestGoneOnWithTwiceInsideThePartIsRefused`).

**What cannot be taken back is done after the commit.** A message sent or an event published by a handler has
happened even if the use case is then rolled back. `Transactions.afterCommit(then)` runs `then` when the
transaction in force has been committed, not at all if it is rolled back, and at once where there is none — the
method's `@Transactional` or a `transactional(part)`, whichever is around:

```java
Mail.emit.to(mail -> Transactions.afterCommit(() -> sender.send(mail)))
```

The program tells its mail where the use case says so; the handler decides it is sent only when what was written
with it is (`whatIsSaidAfterCommitIsDoneOnlyIfTheTransactionIsCommitted`).

**Two databases are two of them**: `new Transactions(ordersManager)`, `new Transactions(auditManager)`, each
ended alone (`twoManagersAreTwoTransactions`).

**`Reactive`** — Reactor at the edge, both ways:

| | |
|---|---|
| `await(work(mono))` | a `Mono` as a work: a `WebClient` call, a reactive repository. Subscribed when the work is started; empty gives null; cancelled, it is disposed |
| `mono(program)` | a `Comp<A, Async>` as a `Mono`: what a WebFlux controller returns. Started at each subscription; the subscription cancelled, the program is, and what it had open is closed |

Nothing of Reactor is in the program between them. With the handlers put once, a WebFlux controller returns
`mono(shop.later(program))` (`aKeptProgramIsAMono`). `WebFluxTest` is a real WebFlux server: a controller returns
`mono(program)`, the program waits for a `Mono`, goes on on the thread that ended it, and what a handler throws
is the `Mono`'s error (a 404 as WebFlux gives any).

**Reactor's `Context` goes through a program.** What the subscriber of `mono(program)` has in its context,
every `Mono` the program waits for has in its own — through `all`, `first` and `onto`, and in a program run as a
work beside others, at each of its waits (`theContextGoesThroughAProgramAndItsPrograms`). It goes the way a
work's end comes back, as what the program's `done` has at hand (`Done.carried`); no thread holds it. So what a
reactive application keeps there is where it expects it:

- **Who is signed in.** A handler asks Spring Security as any reactive code does, and is answered after a wait
  as before it (`whoIsSignedInIsKnownToAProgramOnWebFlux`: 401 with nobody, `for tess` behind HTTP Basic):

  ```java
  case Who.Current current -> on(current, (s, k) -> await(work(
      ReactiveSecurityContextHolder.getContext().map(context -> context.getAuthentication().getName())))
      .flatMap(name -> k.apply(name, s)));
  ```

  That is a reactive handler: its clause asks `Async` for a `Mono` of the driver's or the framework's, and goes
  on with the rest when it has ended.
- **A reactive transaction** — R2DBC's, which is Reactor's and not the thread's, so `Transactions` is not for
  it. Around a whole use case it is Spring's own operator, `operator.transactional(mono(program))`; around a part
  of one, `Reactive.transactional(operator, part)`. Every statement of the part's handlers is in it: what was
  written is rolled back by a failure after it (`R2dbcTest`, H2 through R2DBC — and with the context not carried
  the same test finds the rows written). The part is run as a program of its own, so its other handlers are put
  inside it.

**`Cached`** — a cache of Spring's on a whole effect. An operation is a record, and so a key as it is:

```java
.then(p -> putAccounts(p, handlers.accounts()))                                             // the one that answers
.then(p -> putAccounts(p, Cached.by(cache, Accounts.class, op -> op instanceof Accounts.Balance)))   // inside it
```

`Balance[account=ann]` asked again is answered from the cache, and the handler that reaches the database is
not asked. The third argument says which operations only read; any other clears the cache, before it is passed
on and again when it has been answered — so the cache is one of this effect's own. It is `@Cacheable` for an
effect, with no proxy and no key to compose (`aReadAskedAgainIsAnsweredFromTheCacheAndAWriteClearsIt`).

It is as sure as `@Cacheable` and `@CacheEvict` are, and no surer. In a transaction give it a cache that waits
for the commit — `new TransactionAwareCacheDecorator(cache)`, Spring's own — or a read after a write that is then
rolled back leaves in the cache what never was. And a read that overlaps another thread's write may put the old
value back after that write cleared it: a cache that is shared wants a time to live.

It is a handler that answers nothing itself: it asks each operation again, outside, where the handler that
does answer is — and does something around the asking. `Seen.timed` is made the same way.

**`Seen`** — observers for `run(program, see)`:

```java
run(program, Seen.logged(log).andThen(Seen.counted(registry)));
```

`logged` writes each operation at DEBUG, as the record it is — `Move[from=ann, to=bob, amount=30]`; `counted`
counts it in `okay.tiny.operations`, tagged with `effect` and `operation`. An observer sees an operation before it
is answered, so how long it took is a handler's to say: `Seen.timed(registry, Accounts.class)`, put
inside the one that answers, times each operation of the effect from asked to answered — the timer
`okay.tiny.operation`, a failure timed too (`everyOperationOfAnEffectIsTimed`).

`Seen.observed(observationRegistry, Accounts.class)` is the same as an **observation** — what Spring Boot makes
both its metrics and its traces of: a timer, and a span named `Accounts.Move` in a trace, tagged with how it
ended (`outcome`: `answered`, `not answered`). The registry is Boot's bean. The observation is not the current
one while the handler works: a program may go on on another thread, and a scope is a thread's
(`everyOperationOfAnEffectIsAnObservation`). They are `Consumer`s, so they go
together with an application's own (`.andThen(audit::record)`).

## JPA

The accounts have a second handler, `JpaHandlers.accounts()`, over an entity `Account` and a Spring Data
repository. `Payments` is not touched: the service puts one handler in place of the other.

```java
case Accounts.Move m -> {
  account(m.from()).add(-m.amount());       // accounts.findById(..): an entity of the context in force
  account(m.to()).add(m.amount());
  yield answer(m, null);                    // nothing is saved here
}
```

- **The persistence context is the transaction's, and so the use case's.** The handler changes two entities
  and returns; the commit of the service method's `@Transactional` writes them, after the program has ended
  (`entitiesAHandlerChangedAreWrittenWhenTheMethodsTransactionIsCommitted`). Every operation of the use case
  is answered in that one context, since the machine runs on the thread that called `run`.
- **What is lazy is read where its context is open** — inside the program, in the method's transaction or in
  the part's; a part gives a value made of it. An entity given out of a part whose transaction has ended is
  detached, and its lazy association fails as it would in any service
  (`whatIsLazyIsReadInsideTheTransactionAndNotAfterIt`).
- **`transactional(part)` gives a part a context of its own.** Of two payments the second changes its entities
  and is refused: its transaction is rolled back and they are not written; the first's are
  (`aTransactionAroundAPartIsThePersistenceContextOfThatPart`).
- **With no transaction nothing is written**, and nothing fails: the use case gives a receipt and the balances
  are as they were (`withNoTransactionChangedEntitiesAreNotWritten`). It is JPA's rule, the same for a service
  without effects — but here the transaction is one line of the chain or one annotation, and easy to lose
  when a use case is run from a new place.
- **A rest gone on with twice** runs both ways in the one context: entities the first way changed are what
  the second way reads. A handler like `Std.all()` over JPA needs `transactional` inside each way, or values
  in place of entities. Not run in the sample.

## Tests

Two kinds, and neither has a mock.

**A use case alone, with no Spring.** `Payments.pay` is a value; a test puts handlers in memory and runs it —
no container, milliseconds ([the guide, 13](guide.md#13-tests); the library's own `HasNamedTest` is this shape —
the sample has no such test of `Payments`):

```java
Receipt receipt = Has.<Receipt>top().then(p -> Puts.refuse(p, Test.refusing()))
    .then(p -> Puts.clock(p, Test.clockAt1700())).then(p -> Puts.accounts(p, Test.accountsInAMap()))
    .run(Payments.pay("ann", "bob", 30));
```

**The whole service, with the handlers swapped.** The controller, the service, the kept handlers and Spring's
transaction are the real ones; the one bean that makes the handlers is replaced by one whose handlers answer in
memory (`SwappedHandlersTest`):

```java
@SpringBootTest
@Import(SwappedHandlersTest.InMemory.class)
class SwappedHandlersTest {
  static final class InMemoryHandlers implements Handlers {
    final Map<String, Long> balances = new HashMap<>();

    @Override public <B, R> Handler<Accounts, B, B, R> accounts() { .. a map .. }

    @Override public <B, R> Handler<Clock, B, B, R> clock() { .. answer(now, 1700L) .. }
  }

  @TestConfiguration
  static class InMemory {
    @Bean @Primary InMemoryHandlers inMemoryHandlers() { return new InMemoryHandlers(); }
  }
}
```

`@Primary` is all it takes: the kept handlers call `handlers.accounts()` of whichever bean is given, at each
run, so every entry point runs on the map. The clock stands still, so a receipt is known to the
millisecond (`$.at` is 1700); a refusal is the program's own rule over the balance in memory (409); and the
database is never asked — its row is as it was. No use case, no controller and no other bean knows.

A handler is the one thing replaced because it is the one place a resource is reached. What a mock of a
repository does for a service with interfaces — and the stubbing of each call that goes with it — is a handler
written once, in plain Java, for all the tests.

## A native image

okay-tiny needs nothing for GraalVM's `native-image`: no reflection, no resources, no configuration. Checked
twice, each time with what was published:

- **The library alone** — a program of `Fx`, `Std` and `Async`: a state, a failure, a choice, a wait
  on another thread within a limit, a future, handlers put once, a loop of a million operations. Built by `native-image`
  of GraalVM 21, it prints what it prints on the JVM; 7 MB, built in 14 s.
- **A Spring Boot application on `okay-tiny-spring`** — a boundary as a bean, `Transactions` by
  auto-configuration, a `@Transactional` use case refused and rolled back, a `transactional(part)` refused and
  rolled back, `Seen.logged`, H2 through `JdbcTemplate`. `./gradlew nativeCompile` of Spring Boot's own plugin
  and GraalVM's (`org.graalvm.buildtools.native`): on **Spring Boot 4.2 with GraalVM 25** it starts in 0.02 s
  and gives what it gives on the JVM.

What failed was Spring's and GraalVM's, not okay-tiny's: Spring Boot 3.5 with GraalVM 21 — the metadata
repository's files are written for a newer GraalVM, and without them H2's pool has no hints; with GraalVM 25 —
its analysis meets an optional class of Boot 3.5's (Liquibase's). For a native image take the Spring Boot and
the GraalVM made for each other: Boot 4 and GraalVM 25.

## What to know

- **Handlers are made for each call** here (`handlers.accounts()` in the service method). They are cheap — a
  few objects — and it keeps a handler with a state from being shared by two requests. A handler with no state
  may as well be made once and kept in a field.
- **Reactive stacks.** A program runs on one thread and blocks where a handler blocks. On WebFlux a program
  that reaches a database belongs on a scheduler for blocking work, like any blocking call.
