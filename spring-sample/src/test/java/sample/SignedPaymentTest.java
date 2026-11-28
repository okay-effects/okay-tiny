package sample;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.authorization.AuthorizationDeniedException;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

/** Spring Security and a use case: the annotation at the entry point, who is signed in as an effect, across a wait. */
@SpringBootTest
class SignedPaymentTest {
  @Autowired SignedPayments payments;
  @Autowired PaymentService plain;
  @Autowired AuditLog audit;
  @Autowired Confirmations confirmations;
  @Autowired JdbcTemplate jdbc;
  @Autowired @Qualifier("applicationTaskExecutor") java.util.concurrent.Executor executor;

  @BeforeEach
  void reset() {
    jdbc.update("update accounts set balance = 100 where name = 'ann'");
    jdbc.update("update accounts set balance = 0 where name = 'bob'");
  }

  @AfterEach
  void signOut() { SecurityContextHolder.clearContext(); }

  static void signIn(String name, String role) {
    SecurityContextHolder.getContext().setAuthentication(
        new UsernamePasswordAuthenticationToken(name, "", List.of(new SimpleGrantedAuthority(role))));
  }

  /** The annotation guards the method as it guards any bean's: nothing of the use case is run. */
  @Test
  void theEntryPointIsGuardedByItsAnnotation() {
    assertThrows(AuthenticationCredentialsNotFoundException.class,
        () -> payments.sign("ann", "bob", 30, confirmations.of("bob", 30)));
    signIn("carl", "ROLE_CLERK");
    assertThrows(AuthorizationDeniedException.class,
        () -> payments.sign("ann", "bob", 30, confirmations.of("bob", 30)));
    assertEquals(100L, jdbc.queryForObject("select balance from accounts where name = 'ann'", Long.class));
  }

  /** Under blocking() who is signed in is known after a wait: the program is on the thread it began on. */
  @Test
  void whoIsSignedInIsKnownAfterAWaitWhenTheThreadWaits() {
    signIn("tess", "ROLE_TELLER");
    assertEquals("tess paid 30", payments.sign("ann", "bob", 30, confirmations.of("bob", 30)));
  }

  /** With no thread waiting it is known where the executor the program goes on on carries it — and only there. */
  @Test
  void whoIsSignedInGoesWithTheProgramOnAnExecutorThatCarriesIt() throws Exception {
    signIn("tess", "ROLE_TELLER");
    assertEquals("tess paid 30",
        payments.signLater("ann", "bob", 30, confirmations.of("bob", 30)).get(5, TimeUnit.SECONDS));
    assertEquals("nobody paid 20",
        payments.signLaterOn(executor, "ann", "bob", 20, confirmations.of("bob", 20)).get(5, TimeUnit.SECONDS));
    assertEquals(50L, jdbc.queryForObject("select balance from accounts where name = 'ann'", Long.class));
  }

  /** After a wait the program is on Spring's executor, as the handlers were told — not on the client's thread. */
  @Test
  void afterAWaitTheProgramIsOnSpringsExecutor() throws Exception {
    plain.payLater("ann", "bob", 30, confirmations.of("bob", 30)).get(5, TimeUnit.SECONDS);
    String on = audit.askedOn().getName();
    assertTrue(on.startsWith("task-"), on);
  }
}
