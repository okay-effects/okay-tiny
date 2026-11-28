package sample;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;
import java.util.HashSet;
import java.util.Set;

/** The same table as an entity: what is changed in one is written when its transaction is committed. */
@Entity
@Table(name = "accounts")
public class Account {
  @Id private String name;
  private long balance;

  /** Read from the database when it is first looked at — and only while its persistence context is open. */
  @ElementCollection(fetch = FetchType.LAZY)
  @CollectionTable(name = "account_tags", joinColumns = @JoinColumn(name = "account"))
  @Column(name = "tag")
  private Set<String> tags = new HashSet<>();

  protected Account() {}

  public String name() { return name; }

  public long balance() { return balance; }

  public void add(long amount) { balance += amount; }

  public Set<String> tags() { return tags; }
}
