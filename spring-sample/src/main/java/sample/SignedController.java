package sample;

import java.util.concurrent.CompletableFuture;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Endpoints behind the filter chain: who asks is the request's, and reaches the use case as the effect `Who`. */
@RestController
public class SignedController {
  private final SignedPayments payments;
  private final Confirmations confirmations;

  public SignedController(SignedPayments payments, Confirmations confirmations) {
    this.payments = payments;
    this.confirmations = confirmations;
  }

  @PostMapping("/signed/pay")
  public String pay(@RequestParam String from, @RequestParam String to, @RequestParam long amount) {
    return payments.sign(from, to, amount, confirmations.of(to, amount));
  }

  @PostMapping("/signed/pay-later")
  public CompletableFuture<String> payLater(@RequestParam String from, @RequestParam String to,
                                            @RequestParam long amount) {
    return payments.signLater(from, to, amount, confirmations.of(to, amount));
  }
}
