package sample;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * spring.threads.virtual.enabled=true: every request is on a virtual thread, and a use case that waits under
 * blocking() holds no thread of the platform while it waits — with the transaction still bound to the one it is on.
 * A real server, on a port of its own, asked by the JDK's own client.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = "spring.threads.virtual.enabled=true")
class VirtualThreadsTest {
  @Value("${local.server.port}") int port;
  @Autowired Confirmations confirmations;
  @Autowired JdbcTemplate jdbc;

  HttpResponse<String> post(String path) throws Exception {
    return HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
        .POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
  }

  @Test
  void aUseCaseThatWaitsOnAVirtualThreadIsStillInItsTransaction() throws Exception {
    jdbc.update("update accounts set balance = 100 where name = 'ann'");
    jdbc.update("update accounts set balance = 0 where name = 'bob'");

    HttpResponse<String> paid = post("/pay-confirmed?from=ann&to=bob&amount=30");
    assertEquals(200, paid.statusCode());
    assertTrue(paid.body().contains("\"amount\":30"), paid.body());
    assertTrue(confirmations.askedOn().isVirtual(), "the request, and so the program, is on a virtual thread");

    // moved, waited, refused: rolled back — the transaction was the virtual thread's across the wait
    HttpResponse<String> refused = post("/pay-confirmed?from=ann&to=bob&amount=2000");
    assertEquals(409, refused.statusCode());
    assertEquals("the payment was not confirmed", refused.body());
    assertEquals(70L, jdbc.queryForObject("select balance from accounts where name = 'ann'", Long.class));
  }
}
