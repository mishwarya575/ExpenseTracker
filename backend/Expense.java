import java.math.BigDecimal;
import java.time.LocalDate;

public class Expense {
    public enum Type {
        INCOME,
        EXPENSE
    }

    private final long transactionId;
    private final long userId;
    private final long categoryId;
    private final String categoryName;
    private final Type type;
    private final BigDecimal amount;
    private final LocalDate transactionDate;
    private final String description;

    public Expense(
            long transactionId,
            long userId,
            long categoryId,
            String categoryName,
            Type type,
            BigDecimal amount,
            LocalDate transactionDate,
            String description) {
        this.transactionId = transactionId;
        this.userId = userId;
        this.categoryId = categoryId;
        this.categoryName = categoryName;
        this.type = type;
        this.amount = amount;
        this.transactionDate = transactionDate;
        this.description = description;
    }

    public long getTransactionId() {
        return transactionId;
    }

    public long getUserId() {
        return userId;
    }

    public long getCategoryId() {
        return categoryId;
    }

    public String getCategoryName() {
        return categoryName;
    }

    public Type getType() {
        return type;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public LocalDate getTransactionDate() {
        return transactionDate;
    }

    public String getDescription() {
        return description;
    }
}
