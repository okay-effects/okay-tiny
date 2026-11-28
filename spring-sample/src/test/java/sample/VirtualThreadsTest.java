package sample;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import sample.Payments.Receipt;

/**
 * spring.threads.virtual.enabled=true: every request is on a virtual thread, and a use case that waits under
 * blocking() holds no thread of the platform while it waits — with the transaction still bound to the one it is on.
 * A real server, on a port of its own.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = "spring.threads.virtual.enabled=true")
class VirtualThreadsTest {
  @Autowired TestRestTemplate web;
  @Autowired Confirmations confirmations;
  @Autowired JdbcTemplate jdbc;

  @Test
  void aUseCaseThatWaitsOnAVirtualThreadIsStillInItsTransaction() {
    jdbc.update("update accounts set balance = 100 where name = 'ann'");
    jdbc.update("update accounts set balance = 0 where name = 'bob'");

    ResponseEntity<Receipt> paid =
        web.postForEntity("/pay-confirmed?from=ann&to=bob&amount=30", null, Receipt.class);
    assertEquals(HttpStatus.OK, paid.getStatusCode());
    assertEquals(30, paid.getBody().amount());
    assertTrue(confirmations.askedOn().isVirtual(), "the request, and so the program, is on a virtual thread");

    // moved, waited, refused: rolled back — the transaction was the virtual thread's across the wait
    ResponseEntity<String> refused =
        web.postForEntity("/pay-confirmed?from=ann&to=bob&amount=2000", null, String.class);
    assertEquals(HttpStatus.CONFLICT, refused.getStatusCode());
    assertEquals("the payment was not confirmed", refused.getBody());
    assertEquals(70L, jdbc.queryForObject("select balance from accounts where name = 'ann'", Long.class));
  }
}
