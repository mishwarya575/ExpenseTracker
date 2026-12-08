import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class ExpenseService {
    private static final BigDecimal MAX_AMOUNT =
            new BigDecimal("9999999999.99");

    public List<Category> getCategories() throws SQLException {
        String sql = "SELECT category_id, name, type FROM categories "
                + "ORDER BY type, name";
        List<Category> categories = new ArrayList<>();
        try (Connection connection = Database.getConnection();
                PreparedStatement statement = connection.prepareStatement(sql);
                ResultSet results = statement.executeQuery()) {
            while (results.next()) {
                categories.add(new Category(
                        results.getLong("category_id"),
                        results.getString("name"),
                        Expense.Type.valueOf(results.getString("type"))));
            }
        }
        return categories;
    }

    public List<Expense> getTransactions(
            long userId, TransactionFilter filter) throws SQLException {
        StringBuilder sql = new StringBuilder(
                "SELECT t.transaction_id, t.user_id, t.category_id, c.name AS category_name, "
                        + "t.type, t.amount, t.transaction_date, t.description "
                        + "FROM transactions t "
                        + "JOIN categories c ON c.category_id = t.category_id "
                        + "WHERE t.user_id = ?");
        List<Object> parameters = new ArrayList<>();
        parameters.add(userId);

        if (filter.month != null) {
            sql.append(" AND t.transaction_date >= ? AND t.transaction_date <= ?");
            parameters.add(filter.month.atDay(1));
            parameters.add(filter.month.atEndOfMonth());
        }
        if (filter.fromDate != null) {
            sql.append(" AND t.transaction_date >= ?");
            parameters.add(filter.fromDate);
        }
        if (filter.toDate != null) {
            sql.append(" AND t.transaction_date <= ?");
            parameters.add(filter.toDate);
        }
        if (filter.categoryId != null) {
            sql.append(" AND t.category_id = ?");
            parameters.add(filter.categoryId);
        }
        if (!filter.search.isEmpty()) {
            sql.append(" AND (COALESCE(t.description, '') LIKE ? OR c.name LIKE ?)");
            String searchPattern = "%" + filter.search + "%";
            parameters.add(searchPattern);
            parameters.add(searchPattern);
        }
        sql.append(" ORDER BY t.transaction_date DESC, t.transaction_id DESC");

        List<Expense> expenses = new ArrayList<>();
        try (Connection connection = Database.getConnection();
                PreparedStatement statement = connection.prepareStatement(sql.toString())) {
            bindParameters(statement, parameters);
            try (ResultSet results = statement.executeQuery()) {
                while (results.next()) {
                    expenses.add(new Expense(
                            results.getLong("transaction_id"),
                            results.getLong("user_id"),
                            results.getLong("category_id"),
                            results.getString("category_name"),
                            Expense.Type.valueOf(results.getString("type")),
                            results.getBigDecimal("amount"),
                            results.getDate("transaction_date").toLocalDate(),
                            results.getString("description")));
                }
            }
        }
        return expenses;
    }

    public long addTransaction(long userId, TransactionInput input)
            throws SQLException {
        verifyCategoryType(input.categoryId, input.type);
        String sql = "INSERT INTO transactions "
                + "(user_id, category_id, type, amount, transaction_date, description) "
                + "VALUES (?, ?, ?, ?, ?, ?)";
        try (Connection connection = Database.getConnection();
                PreparedStatement statement = connection.prepareStatement(
                        sql, Statement.RETURN_GENERATED_KEYS)) {
            bindTransaction(statement, userId, input, 1);
            if (statement.executeUpdate() != 1) {
                throw new SQLException("The transaction was not created.");
            }
            try (ResultSet keys = statement.getGeneratedKeys()) {
                if (!keys.next()) {
                    throw new SQLException("The new transaction ID was not returned.");
                }
                return keys.getLong(1);
            }
        }
    }

    public boolean updateTransaction(
            long userId, long transactionId, TransactionInput input)
            throws SQLException {
        verifyCategoryType(input.categoryId, input.type);
        String sql = "UPDATE transactions SET category_id = ?, type = ?, amount = ?, "
                + "transaction_date = ?, description = ? "
                + "WHERE transaction_id = ? AND user_id = ?";
        try (Connection connection = Database.getConnection();
                PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, input.categoryId);
            statement.setString(2, input.type.name());
            statement.setBigDecimal(3, input.amount);
            statement.setDate(4, Date.valueOf(input.transactionDate));
            statement.setString(5, input.description);
            statement.setLong(6, transactionId);
            statement.setLong(7, userId);
            return statement.executeUpdate() == 1;
        }
    }

    public boolean deleteTransaction(long userId, long transactionId)
            throws SQLException {
        String sql = "DELETE FROM transactions "
                + "WHERE transaction_id = ? AND user_id = ?";
        try (Connection connection = Database.getConnection();
                PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, transactionId);
            statement.setLong(2, userId);
            return statement.executeUpdate() == 1;
        }
    }

    public DashboardData getDashboard(long userId, YearMonth month)
            throws SQLException {
        LocalDate monthStart = month.atDay(1);
        LocalDate monthEnd = month.atEndOfMonth();
        String sql = "SELECT "
                + "COALESCE(SUM(CASE WHEN type = 'INCOME' "
                + "AND transaction_date >= ? AND transaction_date <= ? "
                + "THEN amount ELSE 0 END), 0) AS total_income, "
                + "COALESCE(SUM(CASE WHEN type = 'EXPENSE' "
                + "AND transaction_date >= ? AND transaction_date <= ? "
                + "THEN amount ELSE 0 END), 0) AS total_expenses, "
                + "COALESCE(SUM(CASE WHEN type = 'INCOME' THEN amount ELSE -amount END), 0) "
                + "AS balance FROM transactions WHERE user_id = ?";

        BigDecimal totalIncome;
        BigDecimal totalExpenses;
        BigDecimal balance;
        try (Connection connection = Database.getConnection();
                PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setDate(1, Date.valueOf(monthStart));
            statement.setDate(2, Date.valueOf(monthEnd));
            statement.setDate(3, Date.valueOf(monthStart));
            statement.setDate(4, Date.valueOf(monthEnd));
            statement.setLong(5, userId);
            try (ResultSet results = statement.executeQuery()) {
                results.next();
                totalIncome = results.getBigDecimal("total_income");
                totalExpenses = results.getBigDecimal("total_expenses");
                balance = results.getBigDecimal("balance");
            }
        }

        return new DashboardData(
                totalIncome,
                totalExpenses,
                balance,
                getBudget(userId, month),
                getExpenseReport(userId, month));
    }

    public List<CategoryTotal> getExpenseReport(long userId, YearMonth month)
            throws SQLException {
        String sql = "SELECT c.category_id, c.name, COALESCE(SUM(t.amount), 0) AS total "
                + "FROM categories c "
                + "JOIN transactions t ON t.category_id = c.category_id "
                + "WHERE t.user_id = ? AND t.type = 'EXPENSE' "
                + "AND t.transaction_date >= ? AND t.transaction_date <= ? "
                + "GROUP BY c.category_id, c.name "
                + "ORDER BY total DESC, c.name";
        List<CategoryTotal> totals = new ArrayList<>();
        try (Connection connection = Database.getConnection();
                PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, userId);
            statement.setDate(2, Date.valueOf(month.atDay(1)));
            statement.setDate(3, Date.valueOf(month.atEndOfMonth()));
            try (ResultSet results = statement.executeQuery()) {
                while (results.next()) {
                    totals.add(new CategoryTotal(
                            results.getLong("category_id"),
                            results.getString("name"),
                            results.getBigDecimal("total")));
                }
            }
        }
        return totals;
    }

    public BudgetSnapshot getBudget(long userId, YearMonth month)
            throws SQLException {
        BigDecimal amount = null;
        BigDecimal spent;
        String budgetSql = "SELECT amount FROM budgets "
                + "WHERE user_id = ? AND category_id IS NULL AND year = ? AND month = ?";
        String expenseSql = "SELECT COALESCE(SUM(amount), 0) AS spent "
                + "FROM transactions WHERE user_id = ? AND type = 'EXPENSE' "
                + "AND transaction_date >= ? AND transaction_date <= ?";
        try (Connection connection = Database.getConnection();
                PreparedStatement budgetStatement =
                        connection.prepareStatement(budgetSql);
                PreparedStatement expenseStatement =
                        connection.prepareStatement(expenseSql)) {
            budgetStatement.setLong(1, userId);
            budgetStatement.setInt(2, month.getYear());
            budgetStatement.setInt(3, month.getMonthValue());
            try (ResultSet results = budgetStatement.executeQuery()) {
                if (results.next()) {
                    amount = results.getBigDecimal("amount");
                }
            }

            expenseStatement.setLong(1, userId);
            expenseStatement.setDate(2, Date.valueOf(month.atDay(1)));
            expenseStatement.setDate(3, Date.valueOf(month.atEndOfMonth()));
            try (ResultSet results = expenseStatement.executeQuery()) {
                results.next();
                spent = results.getBigDecimal("spent");
            }
        }
        return new BudgetSnapshot(amount, spent);
    }

    public BudgetSnapshot saveBudget(long userId, YearMonth month, BigDecimal amount)
            throws SQLException {
        BigDecimal cleanAmount = validateAmount(amount);
        String sql = "INSERT INTO budgets (user_id, category_id, year, month, amount) "
                + "VALUES (?, NULL, ?, ?, ?) "
                + "ON DUPLICATE KEY UPDATE amount = VALUES(amount)";
        try (Connection connection = Database.getConnection();
                PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, userId);
            statement.setInt(2, month.getYear());
            statement.setInt(3, month.getMonthValue());
            statement.setBigDecimal(4, cleanAmount);
            statement.executeUpdate();
        }
        return getBudget(userId, month);
    }

    private void verifyCategoryType(long categoryId, Expense.Type type)
            throws SQLException {
        String sql = "SELECT type FROM categories WHERE category_id = ?";
        try (Connection connection = Database.getConnection();
                PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, categoryId);
            try (ResultSet results = statement.executeQuery()) {
                if (!results.next()
                        || !type.name().equals(results.getString("type"))) {
                    throw new IllegalArgumentException(
                            "Choose a category that matches the transaction type.");
                }
            }
        }
    }

    private static void bindTransaction(
            PreparedStatement statement,
            long userId,
            TransactionInput input,
            int startIndex) throws SQLException {
        statement.setLong(startIndex, userId);
        statement.setLong(startIndex + 1, input.categoryId);
        statement.setString(startIndex + 2, input.type.name());
        statement.setBigDecimal(startIndex + 3, input.amount);
        statement.setDate(startIndex + 4, Date.valueOf(input.transactionDate));
        statement.setString(startIndex + 5, input.description);
    }

    private static void bindParameters(
            PreparedStatement statement, List<Object> parameters) throws SQLException {
        for (int index = 0; index < parameters.size(); index++) {
            Object value = parameters.get(index);
            if (value instanceof Long) {
                statement.setLong(index + 1, (Long) value);
            } else if (value instanceof String) {
                statement.setString(index + 1, (String) value);
            } else if (value instanceof LocalDate) {
                statement.setDate(index + 1, Date.valueOf((LocalDate) value));
            } else {
                throw new IllegalStateException("Unsupported query parameter type.");
            }
        }
    }

    private static BigDecimal validateAmount(BigDecimal amount) {
        if (amount == null
                || amount.signum() <= 0
                || amount.compareTo(MAX_AMOUNT) > 0
                || amount.stripTrailingZeros().scale() > 2) {
            throw new IllegalArgumentException(
                    "Amount must be greater than zero and have no more than two decimal places.");
        }
        return amount.setScale(2);
    }

    public static final class TransactionInput {
        private final Expense.Type type;
        private final long categoryId;
        private final BigDecimal amount;
        private final LocalDate transactionDate;
        private final String description;

        private TransactionInput(
                Expense.Type type,
                long categoryId,
                BigDecimal amount,
                LocalDate transactionDate,
                String description) {
            this.type = type;
            this.categoryId = categoryId;
            this.amount = validateAmount(amount);
            this.transactionDate = transactionDate;
            this.description = description;
        }

        public static TransactionInput fromForm(Map<String, String> form) {
            Expense.Type type;
            try {
                type = Expense.Type.valueOf(requiredField(form, "type")
                        .toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException exception) {
                throw new IllegalArgumentException(
                        "Transaction type must be income or expense.");
            }

            long categoryId = parsePositiveId(
                    requiredField(form, "categoryId"), "category");
            BigDecimal amount;
            try {
                amount = new BigDecimal(requiredField(form, "amount"));
            } catch (NumberFormatException exception) {
                throw new IllegalArgumentException("Enter a valid amount.");
            }

            LocalDate transactionDate;
            try {
                transactionDate = LocalDate.parse(
                        requiredField(form, "transactionDate"));
            } catch (DateTimeParseException exception) {
                throw new IllegalArgumentException("Enter a valid transaction date.");
            }
            if (transactionDate.getYear() < 1000
                    || transactionDate.getYear() > 9999) {
                throw new IllegalArgumentException(
                        "Transaction date year must be between 1000 and 9999.");
            }

            String description = form.getOrDefault("description", "").strip();
            if (description.length() > 255) {
                throw new IllegalArgumentException(
                        "Description must be 255 characters or fewer.");
            }
            if (description.isEmpty()) {
                description = null;
            }

            return new TransactionInput(
                    type, categoryId, amount, transactionDate, description);
        }
    }

    public static final class TransactionFilter {
        private final YearMonth month;
        private final LocalDate fromDate;
        private final LocalDate toDate;
        private final Long categoryId;
        private final String search;

        private TransactionFilter(
                YearMonth month,
                LocalDate fromDate,
                LocalDate toDate,
                Long categoryId,
                String search) {
            if (fromDate != null && toDate != null && fromDate.isAfter(toDate)) {
                throw new IllegalArgumentException(
                        "The start date must not be after the end date.");
            }
            this.month = month;
            this.fromDate = fromDate;
            this.toDate = toDate;
            this.categoryId = categoryId;
            this.search = search;
        }

        public static TransactionFilter fromQuery(Map<String, String> query) {
            YearMonth month = parseMonth(query.get("month"), false);
            LocalDate fromDate = parseDate(query.get("from"), "start date");
            LocalDate toDate = parseDate(query.get("to"), "end date");
            Long categoryId = query.containsKey("categoryId")
                    ? parsePositiveId(query.get("categoryId"), "category")
                    : null;
            String search = query.getOrDefault("search", "").strip();
            if (search.length() > 100) {
                throw new IllegalArgumentException(
                        "Search text must be 100 characters or fewer.");
            }
            return new TransactionFilter(
                    month, fromDate, toDate, categoryId, search);
        }
    }

    public static YearMonth parseMonth(String value, boolean required) {
        if (value == null || value.isBlank()) {
            if (required) {
                throw new IllegalArgumentException("A month is required.");
            }
            return null;
        }
        if (!value.matches("[0-9]{4}-[0-9]{2}")) {
            throw new IllegalArgumentException("Enter a valid month in YYYY-MM format.");
        }
        try {
            YearMonth month = YearMonth.parse(value);
            if (month.getYear() < 1000 || month.getYear() > 9999) {
                throw new IllegalArgumentException(
                        "Month year must be between 1000 and 9999.");
            }
            return month;
        } catch (DateTimeParseException exception) {
            throw new IllegalArgumentException("Enter a valid month in YYYY-MM format.");
        }
    }

    public static BigDecimal parseBudgetAmount(String value) {
        try {
            return validateAmount(new BigDecimal(value));
        } catch (NumberFormatException | NullPointerException exception) {
            throw new IllegalArgumentException("Enter a valid budget amount.");
        }
    }

    private static LocalDate parseDate(String value, String label) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            LocalDate date = LocalDate.parse(value);
            if (date.getYear() < 1000 || date.getYear() > 9999) {
                throw new IllegalArgumentException(
                        label + " year must be between 1000 and 9999.");
            }
            return date;
        } catch (DateTimeParseException exception) {
            throw new IllegalArgumentException("Enter a valid " + label + ".");
        }
    }

    private static long parsePositiveId(String value, String label) {
        try {
            long id = Long.parseLong(value);
            if (id > 0) {
                return id;
            }
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException("Choose a valid " + label + ".");
        }
        throw new IllegalArgumentException("Choose a valid " + label + ".");
    }

    private static String requiredField(Map<String, String> form, String name) {
        String value = form.get(name);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(
                    "The " + name + " field is required.");
        }
        return value;
    }

    public static final class Category {
        private final long categoryId;
        private final String name;
        private final Expense.Type type;

        private Category(long categoryId, String name, Expense.Type type) {
            this.categoryId = categoryId;
            this.name = name;
            this.type = type;
        }

        public long getCategoryId() {
            return categoryId;
        }

        public String getName() {
            return name;
        }

        public Expense.Type getType() {
            return type;
        }
    }

    public static final class CategoryTotal {
        private final long categoryId;
        private final String name;
        private final BigDecimal amount;

        private CategoryTotal(long categoryId, String name, BigDecimal amount) {
            this.categoryId = categoryId;
            this.name = name;
            this.amount = amount;
        }

        public long getCategoryId() {
            return categoryId;
        }

        public String getName() {
            return name;
        }

        public BigDecimal getAmount() {
            return amount;
        }
    }

    public static final class BudgetSnapshot {
        private final BigDecimal limit;
        private final BigDecimal spent;
        private final BigDecimal remaining;
        private final BigDecimal percentage;
        private final boolean exceeded;

        private BudgetSnapshot(BigDecimal limit, BigDecimal spent) {
            this.limit = limit;
            this.spent = spent;
            this.remaining = limit == null ? null : limit.subtract(spent);
            this.percentage = limit == null
                    ? null
                    : spent.multiply(BigDecimal.valueOf(100))
                            .divide(limit, 2, RoundingMode.HALF_UP);
            this.exceeded = limit != null && spent.compareTo(limit) > 0;
        }

        public BigDecimal getLimit() {
            return limit;
        }

        public BigDecimal getSpent() {
            return spent;
        }

        public BigDecimal getRemaining() {
            return remaining;
        }

        public BigDecimal getPercentage() {
            return percentage;
        }

        public boolean isExceeded() {
            return exceeded;
        }
    }

    public static final class DashboardData {
        private final BigDecimal totalIncome;
        private final BigDecimal totalExpenses;
        private final BigDecimal balance;
        private final BudgetSnapshot budget;
        private final List<CategoryTotal> expenseCategories;

        private DashboardData(
                BigDecimal totalIncome,
                BigDecimal totalExpenses,
                BigDecimal balance,
                BudgetSnapshot budget,
                List<CategoryTotal> expenseCategories) {
            this.totalIncome = totalIncome;
            this.totalExpenses = totalExpenses;
            this.balance = balance;
            this.budget = budget;
            this.expenseCategories = expenseCategories;
        }

        public BigDecimal getTotalIncome() {
            return totalIncome;
        }

        public BigDecimal getTotalExpenses() {
            return totalExpenses;
        }

        public BigDecimal getBalance() {
            return balance;
        }

        public BudgetSnapshot getBudget() {
            return budget;
        }

        public List<CategoryTotal> getExpenseCategories() {
            return expenseCategories;
        }
    }
}
