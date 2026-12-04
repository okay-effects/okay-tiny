# Direct style

A program written as a chain of `flatMap` is exact, and tiring. `okay-tiny-direct` is a plugin of javac that lets a
method be written as plain Java, and rewrites it into the chain before javac checks its types. Nothing else
changes: the same effects, the same handlers, the same machine, no thread and no library at run time beyond one
small class. Every example here is compiled by the plugin and run: `direct/src/test` (`Programs`, `DirectTest`).

```java
@Direct
static <R extends Stock & Refusal> Comp<Order, R> place(List<Line> lines) {
  if (lines.isEmpty()) $(perform(new Refusal.Invalid("an empty cart")));
  for (Line line : lines) {
    boolean reserved = $(perform(new Stock.Reserve(line.sku(), line.qty())));
    if (!reserved) $(perform(new Refusal.Invalid(line.sku())));
  }
  List<Integer> prices = $(collect(lines, line -> perform(new Stock.Price(line.sku()))));
  int total = 0;
  for (int i = 0; i < lines.size(); i++) total += prices.get(i) * lines.get(i).qty();
  return pure(new Order(lines.stream().map(Line::sku).toList(), total));
}
```

Two words:

- **`$(program)`** runs a program here and is its value.
- **`return program`** is what the method ends with: `return pure(value)`, or another method's program —
  `return odd(n - 1)` — which is then a call in the tail, and takes neither stack nor heap.

The method's type is what it was: `Comp<Order, R>`, with its row. It is called, handled and run like any
other program.

## What you get

- **The row is checked by javac**, of the chain the plugin wrote: an effect the row has not is an error, at the
  `$` that asks it, and said plainly before javac's words: `@Direct: this $ asks Log, which the row R of place()
  has not (R extends Stock & Refusal)`.
- **Types are javac's, said.** The method as written is ordinary Java — `$` is a method of one argument — and
  the plugin first has javac attribute it so (the files compiled once more, in a task of their own): the type
  of each local, of the value of each `$`, of what each lambda gives. It then writes the chain with every type
  said — `Do.<Integer, Order, R>bindIn(row, program, (Integer value) -> ..)`, a loop's parameters with their
  types, `var` included — so javac, attributing what was written, has nothing to infer that it could get wrong
  or take long over. Where a type cannot be written (a capture, an intersection) it is left to javac to infer.
  Where javac's look at the files fails, nothing is rewritten, and that is one error.
- **Nothing is run when the program is made**: the whole body is put off (`defer`), so `place(lines)` is a
  value, and running it twice runs the body twice.
- **The rest after a `$` is a value**, as after any operation: a handler may leave it (nothing after the `$` is
  run), or go on with it twice — each way with its own variables (`DirectTest.everyWay`).
- **`try { .. } finally { .. }` is `ensuring`**: closed at the end, when the part is left at a `$`, under an
  exception. **A `catch` is `catching`**: the first catch whose type the exception is takes it, as in Java; what a
  catch throws goes on out, past the others.
- **Every monad**: in a method of a program, `$(optional)`, `$(list)`, `$(stream)`, `$(future)` ask each as its
  effect (`Monads.from`: `R extends Maybe & Choice & Async`). And a method may give a monad instead of a program —
  `Optional`, `List`, `Stream` (read when it is read: a way is run as the stream gets to it), `CompletableFuture`,
  or a class of one's own with static `pure` and `bind` that
  says it is a monad of what it holds, `implements Monads.Monadic<A>` — each `$` its value, of its type as javac
  and an editor see the method as written, each `return` one of it (`DirectTest.methodsOfMonads`):

  ```java
  @Direct
  static Optional<Integer> halfOf(Optional<Integer> given, int times) {
    int x = $(given);
    int total = 0;
    for (int i = 0; i < times; i++) total += x;
    if (total > 100) return Optional.empty();
    return Optional.of(total / 2);
  }
  ```

  A JDK monad's method is a program of the monad's effect, run into it by the effect's handler: a loop of a
  million `$` takes no stack. One of one's own is a program of its reflects, reified: each `$` runs the rest of
  the method within the monad's `bind`, so a strict monad's stack grows with the `$` a run goes through — unless
  it is an effect of its own, as an `Optional` is `Maybe`: it `implements Monads.Effectful<A, F>` (`perform()`,
  what it holds asked as `F`) and its class has `static <A> C<A> handle(Comp<A, F> program)`. Then its method is
  a program of `F`, run by `handle` — a loop of `$` takes no stack — and in a program of other effects its `$` is
  its effect, beside them (`DirectTest.aMonadThatIsAnEffectOfItsOwn`). What
  javac says of a `$` of such a method as written — a value of another type, a monad that is not `Monadic` — is
  said at the `$`. A monad of a library, which cannot say it is `Monadic` (Vavr's `Option`, Reactor's `Mono`), is
  given by an adapter of one's own — its static `pure`, `bind`, and its typed `$`, statically imported
  (`DirectTest.aMonadOfALibraryByAnAdapter`):

  ```java
  final class OptionDo {
    static <A> Option<A> pure(A value) { return Option.some(value); }
    static <A, B> Option<B> bind(Option<A> first, Function<A, Option<B>> next) { return first.flatMap(next); }
    static <A> A $(Option<A> option) { throw new IllegalStateException("compiled without the plugin"); }
  }

  @Direct(by = OptionDo.class)
  static Option<Integer> half(Option<Integer> given) {
    int x = $(given);                          // OptionDo.$: of its type, as written
    return Option.some(x / 2);
  }
  ```
- **Delimited continuations read as Java**: `shift` is a program asked with `$`, its body a lambda that may ask
  with `$` too; `reset` and `dollar` take the part as a lambda (`DirectTest.shiftAndResetInDirectStyle`):

  ```java
  int r = $(reset(Ctl.p, () -> {
    int x = $(Ctl.p.shift(k -> {
      int a = $(k.apply(1));
      int b = $(k.apply(2));
      return pure(a + b);
    }));
    return pure(x * 10);
  }));                                         // 30
  ```
- **Answer types that change, checked by javac**: a `@Direct` method may give a `Control<A, I, O, R>` (a part
  whose shift changes the type of its delimiter's answer, `Control.java`). Its `$` are of `Control`s, and it is
  written as a chain of `Control.bind` with no type said, so javac infers the answer types and checks them as
  written: a hole is a `$`, and the method's type says what holes there are (`ControlDirectTest`):

  ```java
  static <I, R> Control<String, I, Hole<Integer, I, R>, R> anInt() { return Control.hole(String::valueOf); }

  @Direct
  static <R> Control<String, String, Hole<Integer, Hole<String, String, R>, R>, R> format() {
    String n = $(anInt());                     // a hole of an int: the answer becomes a Hole of it
    String s = $(Control.hole((String x) -> x));   // then of a string, written in place
    int seen = $(Count.state.get());           // a program of the row, asked as it is (lifted by the plugin)
    return Control.pure(n + " is " + s);
  }

  String said = run(Control.reset(format()).flatMap(f -> f.fill(42)).flatMap(g -> g.fill("the answer")));
  ```

  Locals change across a `$` as elsewhere, each way of a rest gone on with twice with its own; an `if` may have a
  `$` in its branches. Where they ask only programs of the row, the `if` keeps the answer type: it is made a part,
  as a loop is, and what follows it is written once. Where a branch has a `$` of a `Control`, what follows is
  written in each branch that goes on to it, so javac checks each way's answer types (two branches that change
  them unalike are its error at the `return` of one) — and many such ifs one after another make a large method. A `$` of a
  program of the method's row is `Control.lift` of it, written by the plugin; a `shift` or a `hole` needs no
  type said — the plugin says the type of each value, and javac infers the rest from the chain. A loop
  with a `$` — `while`, `do`, `for`, for-each, `break`, `continue` — keeps the answer type over a turn: that type
  is the method's own as written where no `$` of a `Control` is before the loop, and the loop may use it (a shift
  in each turn that joins the answers); after one, the loop is generic in it and javac infers it. What the loop
  changes is given to what follows it, which may change the answer type again (a hole after a loop). A loop whose
  turns add a hole has no type — its number of holes is known only when it runs — and is javac's error at the
  `$`. A `return` inside such a loop, a `$` in a `try`, a `switch`, or a branch of `?:`, `&&`, `||` is refused:
  the plugin would have to write the answer types of a part.
- **Checked exceptions are Java's**: javac checks them of the method as written — an `IOException` not caught or
  said in `throws` is its error at its line, as is a `catch` of one the `try` never throws. The rewritten method
  lets every exception through its lambdas as it is (`try { .. } catch (Throwable t) { throw Do.sneaky(t); }`,
  only in a method that may throw a checked one, and free where nothing is thrown). A checked exception the
  method says it throws is thrown where its program is run, by `run`, or caught by `catching` or a `catch` of a
  `@Direct` method around it (`DirectTest.checkedExceptions`).

## What is rewritten

| Written | Becomes |
|---|---|
| `T x = $(p); rest` | `bind(p, (T x) -> { rest })` |
| `$(p); rest` | `bind(p, ignored -> { rest })` |
| `f($(p), $(q))` in any statement | `bind(p, a -> bind(q, b -> { .. f(a, b) .. }))`: every `$` of a statement first, in the order written |
| `c ? $(p) + 1 : e`, `a && $(p)`, `a \|\| $(p)` | one program, asked as a `$` is: `c ? bind(p, v -> pure(v + 1)) : pure(e)` — only the side Java would run is run; `a && b` is `a ? b : false`, `a \|\| b` is `a ? true : b` |
| `switch (s) { case A -> $(p); default -> { ..; yield $(q); } }`, an expression | one program, asked as a `$` is: the `switch`, each case giving a program of what it gives — only the case chosen is run |
| `if (c) { .. $ .. } else { .. } rest` | where one branch alone goes on (the other ends the method, as a guard does), `rest` at its end; else, where no variable changes, `final Supplier<Comp<A, R>> after = () -> { rest };`, and each branch ends with `return after.get();`; where some do, `rest` a method of a class made here, of those variables, which each branch calls at its end |
| `for (T x : items) { .. $ .. } rest` | `final var all = Do.items(items);` and a loop as `while` over it by index, `T x = all.get(i)` |
| `while (c) { .. $ .. } rest`, `do`, `for (init; c; step)` | a class made in the method, of four methods, each of the variables that change: `go` (the condition, the body), `next` (the step), `later` (`defer(() -> go(..))`: a turn takes no stack; where every turn asks a `$` first, which goes back to the machine, there is no `later` and `next` calls `go`), `after` (`rest`); a `break` is `return after(..)`, a `continue` `return next(..)` |
| `switch (s) { case .. -> { .. $ .. } }`, rules or cases | each case a branch, as in an `if`; what follows the `switch` written once, as after an `if` (a `Supplier`, or a method of what changes), which a `break` and the end of a case go on to; a `default` that calls it is added where there is none |
| a variable that changes, used after a `$` | each function made gets a copy of its own: `final T copy = x;` before it, and `x` named `copy` in it — where the function changes `x`, `T x2 = copy;` at its start and `x` named `x2` — so a rest gone on with twice runs each time with its own |
| `try { .. $ .. } finally { f } rest` | `bind(ensuring(.., () -> { f }), ignored -> { rest })` |
| `try { .. $ .. } catch (E1 e) { .. } catch (E2 e) { .. } rest` | `bind(catching(.., Throwable.class, t -> { if (t instanceof E1 e) { .. } else if (t instanceof E2 e) { .. } return Do.rethrow(t); }), ignored -> { rest })`, inside `ensuring` where there is a `finally`; a `try` whose body and every catch end with a `return` is the method's program, with nothing after it |
| `catch (A \| B e) { .. }` | `if (t instanceof A \|\| t instanceof B) { final C e = (C) t; .. }`, `C` the type both are, as javac says it |
| what a `try` changes and what follows it uses | kept: the body and each catch end with `return pure(new Do.Kept<X, Do.Kept<Y, Void>>(x, ..))`, and what follows begins with `x = kept.value(); y = kept.more().value();` |
| `try (R r = init; S s = ..) { .. }` | as the language says it (JLS 14.20.3): `{ final R r = init; try { { final S s = ..; try { .. } finally { if (s != null) s.close(); } } } finally { if (r != null) r.close(); } }`, a `catch` or `finally` of the `try` around it all; what closing throws under an exception is added to it as suppressed, by `ensuring` |
| the whole body | `return defer(() -> { .. });` |
| a lambda with a `$`: `item -> { .. $ .. return pure(x); }`, or `item -> pure($(p))` | a body of its own, rewritten as a method's, the innermost first: `item -> { return defer(() -> { .. }); }` — a program, so the lambda gives one; the scope of each `$` is the lambda |
| a lambda with a `$` that has a loop, a `switch` or an `if` | its methods give what the lambda gives, as javac saw it before the rewrite (`Comp<Integer, R>`, a wildcard said by its bound) where its row is the method's; anywhere else — a lambda in another, a row that cannot be written, as `R & Gen` inside a `reset` — they are of a row of their own, `<$V extends Count & Gen> Comp<Void, $V>`, which javac takes to be the lambda's where they are called (`DirectTest.aGeneratorInDirectStyle`) |

A statement with no `$` in it is left as it is — a loop, a `switch`, a `return` inside an `if`.

## What is refused

The plugin never leaves a `$` to fail when the program runs: where it cannot rewrite one, it is an error at
that line (`direct/src/test/negative`, checked by `RefusedTest`).

| A `$` | Why | Write |
|---|---|---|
| in a class inside the method | it is not a step of this method | a `@Direct` method of its own |
| in a lambda that must give something other than a program (`mapToInt(x -> x + $(p))`) | a lambda with a `$` gives a program; javac says `bad return type in lambda expression` | a `@Direct` method, `collect`, `forEach` |
| in `synchronized`, or in a labelled statement that is not a loop (`found: { .. break found; }`); a `break` or `continue` of a label outside the loops rewritten | a monitor is held by a thread, and a rest may go on on another; a jump out of the methods a loop is made into is not rewritten | a method of its own; a label of a loop, which is |
| in a statement of a case of a `switch` expression, before its `yield` | only what a case gives is made a program | a `switch` statement |
| after a call, a `new` or an assignment of the same statement: `f(g(), $(p))` | every `$` of a statement is run first, so it would be run before `g()`, which Java runs before it | `var a = g();` on a line of its own |
| in a `finally` | what closes asks nothing | the `$` before or after the `try` |
| in a `catch` of several types whose common type cannot be written (an intersection) | `e` is declared of the type both are | a catch for each |
| in a `try` whose body changes a variable used after it, with a `catch` that goes on without giving it a value of its own | what the body had made of it when it threw is not known to the catch | `x = ..` in the catch |
| in a `try` with a `finally` that changes a variable used after it | the `finally` is a function of its own, and its changes stay in it | change it after the `try` |
| in a `try` with a `return`, where it may also go on after the `try` | only a `try` that every way leaves with a `return` is the method's program | a `return` at the end of the body and of every catch, or none |
| in a `case` that falls into the next | each case is a branch | end it with a `break` |
| a program that changes a local: `$(log("line " + n++))` | what follows takes a copy of the local made before the statement, which would not see it | `int line = n++;` first |
| a `break` or `continue` of a loop or `switch` with a `$`, inside a `try` or a `synchronized` | it is made a call of what follows the loop, which would run inside them | leave the `try` first, by a flag |
| a `try` with a `$` whose `finally` reads a local the `try` changes, or a `catch` that reads it before giving it a value | each is a function of its own, given the value from before the `try` | change it after the `try`; in the catch, `x = ..` first |
| a local declared in one `case` and used in a later one | each case is a branch of its own | declare it before the `switch` |
| in a `try`, a `switch`, or a branch of `?:`, `&&`, `||`, in a method that gives a `Control`; a `return` in a loop with a `$` there | its parts would be methods whose types say the answer types, which only javac knows | a method of its own; an `if`; `break`, and return after the loop |
| `this`, `super` or a method of Object in a loop, or after a join, of an anonymous class's method | moved into a class made here, it would be that class's; an anonymous class has no name to say | give the class a name |
| with a variable declared with `var`, that a loop or a join with a `$` changes, whose type cannot be written (an intersection, a capture, an anonymous class) | these are made methods of what changes, whose parameters say their types | write a type it may have |

And javac's own, of what was written:

- `incompatible types: inference variable R has incompatible bounds` — an effect the row has not, said at the
  `$` that asks it; the effect is among the `upper bounds` javac lists. It is said there because every step is
  told the method's row (the second argument of the `Comp` it returns) as a type.
- `@Direct: the method ends here with no program` — a path that ends without `return`.

## Worth knowing

- **javac's words of answer types said plainly**: where javac refuses the answer types of a method of `Control`
  (`inference variable I#1 has incompatible equality constraints ..`), the plugin says first, at the loop, the
  `if` or the method they are of: `the answer type is not kept by a turn of this loop`, `the answer type is not
  one after this if: its branches change it unalike`, or that they are not those the method says. javac's own
  words follow, unchanged.
- **The check comes with it**: `okay-tiny-direct` depends on `okay-tiny-check`, the annotation processor that
  says plainly which effect is left where javac refuses handlers put or a program run (README), so where this
  plugin is on the processor path those words come too, in every file.

- **Every `$` of a statement is run before the statement.** In `log(a()) + $(p)` the program `p` is run first,
  and then `a()`: put what must come first in a statement of its own. A call, a `new`, an assignment or a read
  of a field written before a `$` in its statement is refused for that (`total + $(bump())`: the field would be
  read after `bump()` has run).
- **A for-each with a `$` goes through its items by index** — so a rest gone on with twice goes on from its own
  place. An array is read as Java reads it, an element at each turn. An `Iterable` is copied once, when the loop
  begins: unlike Java's, an element of the list changed in the body is not seen by the loop, and an `Iterable` is
  read to its end before the first turn (one that never ends, never ends here).
- **An editor without the plugin** sees `$` as an ordinary method and the code as ordinary Java, and is content.
- **A bare block `{ .. }` with a `$`** is rewritten as if its braces were not there. So a name the block
  declares would, in what follows it, be the block's — not the field or the other variable of that name. The
  plugin refuses that at the block, and says which name: give one of the two another.
- **After an `if` with a `$`** what follows is written once: at the end of the branch that goes on, where the
  other ends the method (`if (bad) { $(..); return ..; }`); else as a `Supplier` the branches call, or, where
  variables change, a method of them. A name a branch declares is its own, as in Java — a branch that declares one
  that follows is given the join — and many such `if`s one after another cost no more than they are.
- **Variables change as in Java**, across a `$`, in a loop, in a branch: each function made of what follows a
  `$` begins with copies of its own of those it changes, and a loop or a join takes them as parameters. So a
  handler that goes on with a rest twice — inside a loop too — gives each way its own (`DirectTest.everyWayThroughALoop`).
- **A loop with a `$` takes no stack**: a turn ends in `defer`, a step of the machine (a million turns run in
  256k of stack, `DirectTest.aWhileTakesNoStack`). A `break` or `continue` of a loop or `switch` inside it is that
  one's; a `return` ends the method, as in Java.
- **`this` in what is moved into a method of its own** — a loop, what follows a join — is written `Outer.this`
  by the plugin, so it is still the method's object.
- **To see what the plugin wrote**, compile with the environment variable `OKAY_DIRECT_SHOW` set: each rewritten
  method is printed.
- **Called without the plugin**, `$` throws and says so.

## Using it

The plugin works on javac's own trees, which `jdk.compiler` does not export. So javac is run in a process of its
own with four packages opened — once, in the build. With Gradle, a plugin says all of it:

```kotlin
// settings.gradle.kts
pluginManagement {
    repositories { maven("https://okay-effects.github.io/okay-tiny/maven"); gradlePluginPortal() }
}

// build.gradle.kts
plugins {
    java
    id("io.github.okay-effects.direct") version "0.1.0"   // okay-tiny-direct and okay-tiny, and javac with the plugin
}
repositories { maven("https://okay-effects.github.io/okay-tiny/maven"); mavenCentral() }
```

It adds the library to `implementation` and to the processor paths, and to every `JavaCompile`:
`-Xplugin:OkayDirect`, a javac of its own, and the four packages opened (`gradle-plugin/`, tested by a build of its
own, `DirectPluginTest`). By hand, the same is:

```kotlin
dependencies {
    implementation("io.github.okay-effects:okay-tiny-direct:0.1.0")          // brings okay-tiny
    annotationProcessor("io.github.okay-effects:okay-tiny-direct:0.1.0")     // where javac finds the plugin
}

tasks.withType<JavaCompile>().configureEach {
    options.compilerArgs.add("-Xplugin:OkayDirect")
    options.isFork = true
    options.forkOptions.jvmArgs = listOf("api", "code", "tree", "util").map {
        "--add-exports=jdk.compiler/com.sun.tools.javac.$it=ALL-UNNAMED"
    }
}
```

With Maven, `okay-tiny-direct` a dependency, and on the processor path — where javac finds the plugin, and
`okay-tiny-check` with it (Maven puts no dependency of scope runtime there; this one is of scope compile):

```xml
<plugin>
  <groupId>org.apache.maven.plugins</groupId>
  <artifactId>maven-compiler-plugin</artifactId>
  <configuration>
    <fork>true</fork>
    <annotationProcessorPaths>
      <path>
        <groupId>io.github.okay-effects</groupId><artifactId>okay-tiny-direct</artifactId><version>0.1.0</version>
      </path>
    </annotationProcessorPaths>
    <compilerArgs>
      <arg>-Xplugin:OkayDirect</arg>
      <arg>-J--add-exports=jdk.compiler/com.sun.tools.javac.api=ALL-UNNAMED</arg>
      <arg>-J--add-exports=jdk.compiler/com.sun.tools.javac.code=ALL-UNNAMED</arg>
      <arg>-J--add-exports=jdk.compiler/com.sun.tools.javac.tree=ALL-UNNAMED</arg>
      <arg>-J--add-exports=jdk.compiler/com.sun.tools.javac.util=ALL-UNNAMED</arg>
    </compilerArgs>
  </configuration>
</plugin>
```

```java
import static okay.tiny.direct.Do.$;
import okay.tiny.direct.Direct;
```

With `javac` itself: `-Xplugin:OkayDirect -processorpath okay-tiny-direct.jar:okay-tiny.jar`, and each of the four
as `-J--add-exports=jdk.compiler/com.sun.tools.javac.api=ALL-UNNAMED` (`code`, `tree`, `util`).

## Debugging

- **What the method became**: `OKAY_DIRECT_SHOW=1` in the environment of the compiler prints each `@Direct` method
  as rewritten, as javac prints a tree: the binds, the classes made of loops and joins (`$JoinN` with `$goN`,
  `$nextN`, `$afterN`), the copies of the locals that change (`final var $12 = total;`). With Gradle the variable
  is read by the compiler's process: set it where the daemon starts (`OKAY_DIRECT_SHOW=1 ./gradlew --no-daemon
  compileJava`). `OKAY_DIRECT_TIME=1` prints what javac's look at the files took.
- **A stack trace** names the lines written: what throws after a `$`, in a loop, in a branch, is at its own line
  (`DirectTest.aStackTraceNamesTheLineWritten`). Its frames are the method's lambdas (`lambda$place$3`), the
  methods of a loop's class (`Shop$1$Join12.$go7`), and between them the machine (`Fx$Machine.run`): each `$` is
  a step of it, so a trace is short however long the loop ran.
- **Where the program was**, when a handler or the machine throws — of a `$`, not of a line of the method: the
  exception carries an `Fx.Where` whose stack trace is the places of the program, the `$` that asked last first,
  then each `$` still to go on, out through the methods that called it — clickable as any trace:

  ```
  java.lang.IllegalStateException: no pot
      at demo.Shop.lambda$stock$0(Shop.java:20)              <- the handler
      at demo.Shop.main(Shop.java:46)                        <- run
      Suppressed: okay.tiny.Fx$Where: the program had last asked Reserve[sku=pot]; handlers in force ..: Stock
          at demo.Shop.line(Shop.java:34)                    <- the $ that asked it
          at demo.Shop.order(Shop.java:39)                   <- the $ that called line
  ```

  The plugin gives each `$` its place as a constant (`Comp.bind(first, next, "class|method|file|line")`): nothing
  is walked or made for it as the program runs (`WhereTest`).
- **A breakpoint** on a line of the method stops there, each time it is run — after a `$`, on each way a handler
  goes on with. Stepping over a `$` goes into the machine and its handlers: put the next breakpoint on the line
  after it instead. A local the method changes is seen as written in the first part, and in what follows a `$` as
  a copy of its own — its name is the plugin's, `$15` — beside the one in force.

## How it is made

`direct/src/main/java/okay/tiny/direct/Plugin.java`, with `Typing.java` (javac's types) and `Shapes.java` (what a tree
has) beside it. When every file is parsed, and before they are entered, the files are compiled once more in a javac
task of their own, as written — there `$` is the ordinary method `Do.$`, each of a method's own body told the method's
row (`$($row, program)`, so a lambda in it is seen to give a program of that row, as after the rewrite) — and the
classes with a `@Direct` method are attributed: so the plugin knows the type of each local, of the value of each `$`,
of what each lambda gives, and which names read a field. Both tasks read the same text, so a type is found by its file
and its place in it. Then the body of each `@Direct` method is walked statement by statement; at the first statement
with a `$`, what follows becomes the body of the function given to `bind`, with the types said, and so on inward.
javac then attributes what it would have attributed had the chain been written by hand, every type in it — which is
why the row and the error messages are javac's, and it has nothing to infer.

One thing javac asks of trees made this way: it remembers the types of arguments by their place in the source,
so every call and lambda the plugin makes is given a place no other has — that of the `$` it replaces, of the
word `if`, `for` or `try`, of a brace, of the annotation.

It depends on javac's internal classes, as Lombok does. A new JDK may ask for changes in the plugin; the
programs written with it are plain Java with one method call, and what they compile to is `flatMap`. The second
compilation costs a little: in it the bodies of methods that are not `@Direct` are left out — what the plugin asks
of javac is not in them — so a class of one `@Direct` method and three hundred others compiles 8% slower (985 ms
against 910, javac 21, a fresh JVM; 45% before the bodies were left out), a file of `@Direct` methods alone some
25%. `OKAY_DIRECT_TIME=1` prints what the second look took: parsing, entering, attributing.
