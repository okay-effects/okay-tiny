package sample;

import java.util.concurrent.CompletableFuture;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import sample.Payments.Receipt;

@RestController
public class PaymentController {
  private final PaymentService payments;
  private final Confirmations confirmations;

  public PaymentController(PaymentService payments, Confirmations confirmations) {
    this.payments = payments;
    this.confirmations = confirmations;
  }

  @PostMapping("/pay")
  public Receipt pay(@RequestParam String from, @RequestParam String to, @RequestParam long amount) {
    return payments.pay(from, to, amount);
  }

  /** A use case that waits: the request's thread waits with it. */
  @PostMapping("/pay-confirmed")
  public Receipt payConfirmed(@RequestParam String from, @RequestParam String to, @RequestParam long amount) {
    return payments.payConfirmed(from, to, amount, confirmations.of(to, amount));
  }

  /** The same with no thread waiting: Spring MVC answers when the future has ended. */
  @PostMapping("/pay-later")
  public CompletableFuture<Receipt> payLater(@RequestParam String from, @RequestParam String to,
                                             @RequestParam long amount) {
    return payments.payLater(from, to, amount, confirmations.of(to, amount));
  }

  /** The exception a handler threw arrives as it is. */
  @ExceptionHandler(Refused.class)
  public ResponseEntity<String> refused(Refused refused) {
    return ResponseEntity.status(HttpStatus.CONFLICT).body(refused.getMessage());
  }
}
