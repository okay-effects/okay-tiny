# Sprint

A queue: `[~]` in progress, `[x]` done (with its outcome). What is not started is in `BACKLOG.md`. Each entry is
written so that someone with no context can do it.

- [~] **fuzz-monads** — random programs of methods that give a monad, each against an interpreter of its own.
  - Why: the new parts of direct style for monads — returns and `$` wrapped (`Monads.from`, `reflect`), the method
    run into its monad (`Monads.optional/list/stream/future`, `reified`) — are covered by unit tests only.
  - How: in `direct/src/test/java/okay/tiny/direct/`, a test like `RandomProgramsTest` (reuse its `javac(..)` in a
    process, `source(..)`, shrinking): programs whose `$` are of `Optional` (empty or present), of `List` (several
    values), and of a `Writer` of one's own (`implements Monads.Monadic<A>`), with ifs, loops, break/continue,
    early returns; the interpreter enumerates as the monad means (Optional: first empty stops; List: every way,
    in order; Writer: the log in order).
  - Done when: 250 programs per monad pass on the fixed seed and on `-PfuzzSeed` 1..5.

- [ ] **fuzz-coverage** — the random programs cover what the plugin rewrites and they do not yet.
  - Why: every bug of the plugin found so far was found by them; what they do not write is where the next is.
  - How: extend `RandomProgramsTest.Maker`/`java(..)`/`Meaning` with: lambdas with `$` (`collect(items, x -> {..})`,
    `fold`), `switch` expressions with `$` in what a case gives, `try` with `finally` (a log in a `List` given to
    the method) and with resources (an `AutoCloseable` that logs), `do`-`while`, for-each over a `List`, labelled
    `break`/`continue` of an outer loop. The interpreter is Java's meaning of each.
  - Gotcha: keep within what the plugin accepts (see the refusal table in `docs/direct.md`), else a program is
    refused and the test fails on purpose.
  - Done when: the fixed seed and seeds 1..5 pass; what was found is fixed or written in BACKLOG.

- [ ] **laws** — laws of `Monads.from` (a monad morphism: `from(pure x) = pure x`, `from(m.flatMap(f)) =
  from(m).flatMap(x -> from(f x))`, under the effect's handler) and of `shift`/`reset`
  (`reset(pure v) = pure v`, `reset(shift(k -> k(v))) = reset(pure v)`, ..), on random values, in `src/test`.
  - Done when: a test per law, each over a few hundred random cases.

- [ ] **gradle-plugin** — `plugins { id("io.github.okay-effects.direct") }` wires the javac plugin: the
  processor path, `-Xplugin:OkayDirect`, the four `--add-exports`, a forked compiler; and the same for Maven as a
  `pom.xml` fragment in `docs/direct.md`.
  - Why: today a build says ten lines by hand (see okay-tiny-petclinic `build.gradle` and `pom.xml`).
  - How: a module `gradle-plugin/` (java-gradle-plugin), published to the Pages maven with the others; test it
    with Gradle TestKit on a project that compiles one `@Direct` method; PetClinic switched to it.
  - Done when: PetClinic builds with the plugin line alone; RELEASING.md says how it is published.

- [ ] **debugging-doc** — a page of `docs/direct.md`: what the rewritten method looks like (`OKAY_DIRECT_SHOW=1`),
  what a stack trace shows (`lambda$..`, the lines are the source's — `DirectTest.aStackTraceNamesTheLineWritten`),
  where to put a breakpoint, `OKAY_DIRECT_TIME=1`.

- [ ] **bench-direct** — JMH: a method in direct style against the same chain of flatMap written by hand (a loop
  with a state, an if with a join, a try), and a method of Optional against `Optional.flatMap`.
  - How: `src/jmh` is the core's; the direct ones need the plugin at compile time — a `jmh` source set in
    `direct/` compiled with `-Xplugin:OkayDirect` as `compileTestJava` is. Measure as `KindsBench` does; master
    and the change in turn, two rounds (see DESIGN.md section 5 for how numbers are kept).
  - Done when: the numbers are in DESIGN.md section 5, and what is slow is in BACKLOG with its cause.
