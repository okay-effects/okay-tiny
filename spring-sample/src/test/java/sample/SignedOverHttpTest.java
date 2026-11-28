package sample;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * From the HTTP request to the effect: Spring Security's filter chain signs the request in, the method's annotation
 * guards the use case, and the program's `Who` is answered with the one who asked — before a wait and after it. A
 * real server, the JDK's client.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class SignedOverHttpTest {
  @Value("${local.server.port}") int port;
  @Autowired JdbcTemplate jdbc;

  @BeforeEach
  void reset() {
    jdbc.update("update accounts set balance = 100 where name = 'ann'");
    jdbc.update("update accounts set balance = 0 where name = 'bob'");
  }

  HttpResponse<String> post(String path, String user) throws Exception {
    HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
        .POST(HttpRequest.BodyPublishers.noBody());
    if (user != null) {
      request.header("Authorization", "Basic "
          + Base64.getEncoder().encodeToString((user + ":secret").getBytes(StandardCharsets.UTF_8)));
    }
    return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString());
  }

  long balance() { return jdbc.queryForObject("select balance from accounts where name = 'ann'", Long.class); }

  @Test
  void whoAskedIsWhoTheUseCaseIsSignedBy() throws Exception {
    HttpResponse<String> paid = post("/signed/pay?from=ann&to=bob&amount=30", "tess");
    assertEquals(200, paid.statusCode());
    assertEquals("tess paid 30", paid.body());
    assertEquals(70, balance());
  }

  /** Nobody signed in is stopped by the filter chain; the wrong role by the method's annotation. Nothing is run. */
  @Test
  void theChainAndTheAnnotationRefuseBeforeTheUseCase() throws Exception {
    assertEquals(401, post("/signed/pay?from=ann&to=bob&amount=30", null).statusCode());
    assertEquals(403, post("/signed/pay?from=ann&to=bob&amount=30", "carl").statusCode());
    assertEquals(100, balance());
  }

  /** As a future: the request's thread is let go, the program goes on on Spring's executor — and is still tess's. */
  @Test
  void whoAskedGoesWithTheProgramAcrossAWaitThatHoldsNoThread() throws Exception {
    HttpResponse<String> paid = post("/signed/pay-later?from=ann&to=bob&amount=30", "tess");
    assertEquals(200, paid.statusCode());
    assertEquals("tess paid 30", paid.body());
    assertEquals(70, balance());
    assertEquals(403, post("/signed/pay-later?from=ann&to=bob&amount=30", "carl").statusCode());
    assertEquals(70, balance());
  }

  /** The endpoints outside /signed are open, as they were. */
  @Test
  void theRestIsOpen() throws Exception {
    assertEquals(200, post("/pay?from=ann&to=bob&amount=30", null).statusCode());
  }
}
