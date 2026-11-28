package okay.tiny.spring;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * `Transactions` is a bean of an application that has Spring's transactions on its class path and has not made its
 * own. The transaction manager is looked for when a part is first put in a transaction, not when the bean is made:
 * so nothing here depends on which auto-configuration defines the manager, or on its name — those differ from one
 * Spring Boot to the next (checked on 3.5 and 4.2).
 */
@AutoConfiguration
@ConditionalOnClass(PlatformTransactionManager.class)
public class OkayTinyAutoConfiguration {
  @Bean
  @ConditionalOnMissingBean
  public Transactions okayTinyTransactions(ObjectProvider<PlatformTransactionManager> managers) {
    return new Transactions(managers::getIfUnique);
  }
}
