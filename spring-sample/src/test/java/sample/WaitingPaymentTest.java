package sample;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import sample.Payments.Receipt;

/** A use case that waits for work that ends on another thread, in a Spring Boot service: both meanings of waiting. */
@SpringBootTest
class WaitingPaymentTest {
  @Autowired PaymentService payments;
  @Autowired Confirmations confirmations;
  @Autowired JdbcTemplate jdbc;
  @Autowired WebApplicationContext application;
  MockMvc web;       // made of the context, with what is Spring's own: the same on every Spring Boot

  @BeforeEach
  void reset() {
    web = MockMvcBuilders.webAppContextSetup(application).build();
    jdbc.update("update accounts set balance = 100 where name = 'ann'");
    jdbc.update("update accounts set balance = 0 where name = 'bob'");
  }

  long balance(String account) {
    return jdbc.queryForObject("select balance from accounts where name = ?", Long.class, account);
  }

  /** Under blocking() the thread waits: the confirmation comes from another thread, the payment is made here. */
  @Test
  void aUseCaseThatWaitsIsRunInTheMethodsTransaction() {
    Receipt receipt = payments.payConfirmed("ann", "bob", 30, confirmations.of("bob", 30));
    assertEquals(30, receipt.amount());
    assertEquals(Thread.currentThread(), confirmations.askedOn());
    assertEquals(70, balance("ann"));
    assertEquals(30, balance("bob"));
  }

  /** The money is moved, the program waits, the answer is no: what was written BEFORE the wait is rolled back. */
  @Test
  void whatWasWrittenBeforeAWaitIsRolledBackByARefusalAfterIt() {
    Refused refused = assertThrows(Refused.class,
        () -> payments.payConfirmed("ann", "bob", 2000, confirmations.of("bob", 2000)));
    assertEquals("the payment was not confirmed", refused.getMessage());
    assertEquals(100, balance("ann"));
    assertEquals(0, balance("bob"));
  }

  /** With no thread waiting the service gives a future; the part that writes has its transaction where it runs. */
  @Test
  void aUseCaseAsAFutureWritesInATransactionOfItsOwnOnTheThreadThatGoesOn() throws Exception {
    Receipt receipt = payments.payLater("ann", "bob", 30, confirmations.of("bob", 30)).get(5, TimeUnit.SECONDS);
    assertEquals(30, receipt.amount());
    assertEquals(70, balance("ann"));
    assertEquals(30, balance("bob"));

    // confirmed, and then refused by the payment itself: rolled back there, and the future has the refusal as it is
    ExecutionException failed = assertThrows(ExecutionException.class,
        () -> payments.payLater("ann", "bob", 500, confirmations.of("bob", 500)).get(5, TimeUnit.SECONDS));
    assertEquals(Refused.class, failed.getCause().getClass());
    assertEquals("insufficient funds", failed.getCause().getMessage());
    assertEquals(70, balance("ann"));

    // not confirmed: nothing was written
    failed = assertThrows(ExecutionException.class,
        () -> payments.payLater("ann", "bob", 2000, confirmations.of("bob", 2000)).get(5, TimeUnit.SECONDS));
    assertEquals("the payment was not confirmed", failed.getCause().getMessage());
    assertEquals(70, balance("ann"));
  }

  /** A controller returns the future: Spring MVC lets the request's thread go and answers when it has ended. */
  @Test
  void aControllerReturnsTheFuture() throws Exception {
    MvcResult started = web.perform(post("/pay-later").param("from", "ann").param("to", "bob").param("amount", "30"))
        .andExpect(request().asyncStarted()).andReturn();
    web.perform(asyncDispatch(started)).andExpect(status().isOk()).andExpect(jsonPath("$.amount").value(30));
    assertEquals(70, balance("ann"));

    MvcResult refused = web.perform(post("/pay-later").param("from", "ann").param("to", "bob").param("amount", "500"))
        .andExpect(request().asyncStarted()).andReturn();
    web.perform(asyncDispatch(refused)).andExpect(status().isConflict())
        .andExpect(content().string("insufficient funds"));
    assertEquals(70, balance("ann"));
  }

  /** And the one where the request's thread waits. */
  @Test
  void aControllerWaits() throws Exception {
    web.perform(post("/pay-confirmed").param("from", "ann").param("to", "bob").param("amount", "30"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.amount").value(30));
    web.perform(post("/pay-confirmed").param("from", "ann").param("to", "bob").param("amount", "2000"))
        .andExpect(status().isConflict()).andExpect(content().string("the payment was not confirmed"));
    assertEquals(70, balance("ann"));
    assertFalse(confirmations.askedOn().isVirtual());
    assertNotEquals("confirmations", confirmations.askedOn().getName());
  }

  /** An @Async method: the use case runs on Spring's executor, waits there, and is in that thread's transaction. */
  @Test
  void aUseCaseInAnAsyncMethodIsOnSpringsExecutorInItsTransaction() throws Exception {
    Receipt receipt = payments.payInTheBackground("ann", "bob", 30, confirmations.of("bob", 30))
        .get(5, TimeUnit.SECONDS);
    assertEquals(30, receipt.amount());
    assertTrue(confirmations.askedOn().getName().startsWith("task-"), confirmations.askedOn().getName());
    assertEquals(70, balance("ann"));

    // moved, waited, refused — on that thread: rolled back, and the future has the refusal
    ExecutionException failed = assertThrows(ExecutionException.class, () -> payments
        .payInTheBackground("ann", "bob", 2000, confirmations.of("bob", 2000)).get(5, TimeUnit.SECONDS));
    assertEquals(Refused.class, failed.getCause().getClass());
    assertEquals(70, balance("ann"));
  }
}
