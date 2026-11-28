# Documentation

| Page | For |
|---|---|
| [The guide](guide.md) | learning it: an effect, a program, a handler, and everything a handler can do, in order |
| [From ports and adapters](ports-and-adapters.md) | a service written with interfaces and injection, moved in four steps |
| [Asynchrony as an effect](async.md) | a work is a function given what to call; `await`, `all`, `first`, `within`; the thread waits (`blocking()`), or no thread does (`start`) |
| [Direct style](direct.md) | `@Direct` and `$(program)`: plain Java rewritten into the chain by a plugin of javac; what it rewrites and what it refuses |
| [In a Spring Boot service](spring.md) | beans, a database, Spring's transactions, a controller: what was tried, all of it run |
| [Reference](reference.md) | every type and word, what javac refuses and what it says, what it costs |
| [The machine](machine.md) | reviewing `Fx.java`: what the loop holds and what one turn does |
| [The design, and why](../DESIGN.md) | the decisions, what Java forced, what was tried and left |
| [For coding agents](../AGENTS.md) | the model on one page, the rules and the pitfalls |

Every example of the guide and of "From ports and adapters" is a test: `GuideTest`, `PortsTest`, `AsyncTest`. The Spring page
is the subproject `spring-sample`, whose `PaymentServiceTest` starts a container.
