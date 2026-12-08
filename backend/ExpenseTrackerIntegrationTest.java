import java.io.IOException;
import java.math.BigDecimal;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Base64;
import java.util.Locale;
import java.util.Map;
import java.util.StringJoiner;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class ExpenseTrackerIntegrationTest {
    private static final String BASE_URL = "http://localhost:8080";
    private static final String TEST_PREFIX = "step10-expense-";

    private final String firstEmail = testEmail();
    private final String secondEmail = testEmail();
    private final String firstPassword = testPassword();
    private final String secondPassword = testPassword();
    private final HttpClient firstClient = newHttpClient();
    private final HttpClient secondClient = newHttpClient();
    private final HttpClient anonymousClient = newHttpClient();
    private final String runId = UUID.randomUUID().toString().substring(0, 8);

    public static void main(String[] args) throws Exception {
        ExpenseTrackerIntegrationTest test = new ExpenseTrackerIntegrationTest();
        try {
            test.run();
        } finally {
            test.removeTestAccounts();
        }
    }

    private void run() throws Exception {
        assertStatus(sendGet(anonymousClient, "/"), 200, "serve dashboard page");
        assertStatus(sendGet(anonymousClient, "/api/auth/session"), 401,
                "reject anonymous session check");

        assertStatus(sendForm(firstClient, "/api/register", Map.of(
                "fullName", "Expense Test One",
                "email", firstEmail,
                "password", firstPassword)), 201, "register first test user");
        assertStatus(sendForm(firstClient, "/api/login", Map.of(
                "email", firstEmail,
                "password", firstPassword)), 200, "log in first test user");
        assertStatus(sendGet(firstClient, "/api/auth/session"), 200,
                "restore authenticated session");
        assertStatus(sendForm(anonymousClient, "/api/register", Map.of(
                "fullName", "Duplicate Test User",
                "email", firstEmail,
                "password", firstPassword)), 409, "reject duplicate email");

        HttpResponse<String> categories = sendGet(firstClient, "/api/categories");
        assertStatus(categories, 200, "load categories");
        assertContains(categories.body(), "\"name\":\"Food\"", "expense category");
        assertContains(categories.body(), "\"name\":\"Salary\"", "income category");

        long foodCategoryId = findCategoryId("Food", "EXPENSE");
        long salaryCategoryId = findCategoryId("Salary", "INCOME");
        YearMonth month = YearMonth.now();
        String monthValue = month.toString();
        String date = LocalDate.now().toString();

        HttpResponse<String> initialTransactions =
                sendGet(firstClient, "/api/transactions?month=" + monthValue);
        assertStatus(initialTransactions, 200, "load empty transaction history");
        assertEquals("[]", initialTransactions.body(), "new user's transactions");

        String expenseDescription = TEST_PREFIX + runId + "-expense";
        long expenseId = addTransaction(
                firstClient, foodCategoryId, "EXPENSE", "23.45", date,
                expenseDescription);
        long incomeId = addTransaction(
                firstClient, salaryCategoryId, "INCOME", "100.00", date,
                TEST_PREFIX + runId + "-income");

        HttpResponse<String> dashboard = sendGet(
                firstClient, "/api/dashboard?month=" + monthValue);
        assertStatus(dashboard, 200, "load dashboard totals");
        assertDecimal(dashboard.body(), "totalIncome", "100.00");
        assertDecimal(dashboard.body(), "totalExpenses", "23.45");
        assertDecimal(dashboard.body(), "balance", "76.55");

        HttpResponse<String> report = sendGet(
                firstClient, "/api/reports?month=" + monthValue);
        assertStatus(report, 200, "load monthly category report");
        assertContains(report.body(), "\"name\":\"Food\"", "Food report category");
        assertContains(report.body(), "\"amount\":23.45", "Food report amount");

        String filters = "?month=" + monthValue
                + "&search=" + encode(expenseDescription)
                + "&categoryId=" + foodCategoryId
                + "&from=" + date + "&to=" + date;
        HttpResponse<String> filtered = sendGet(
                firstClient, "/api/transactions" + filters);
        assertStatus(filtered, 200, "search and filter transactions");
        assertContains(filtered.body(), "\"transactionId\":" + expenseId,
                "filtered expense");
        assertNotContains(filtered.body(), "\"transactionId\":" + incomeId,
                "category filter excludes income");

        HttpResponse<String> invalidRange = sendGet(
                firstClient,
                "/api/transactions?from=2026-12-06&to=2026-12-05");
        assertStatus(invalidRange, 400, "reject reversed date range");
        HttpResponse<String> wrongCategoryType = sendForm(
                firstClient, "/api/transactions", Map.of(
                        "type", "INCOME",
                        "categoryId", Long.toString(foodCategoryId),
                        "amount", "1.00",
                        "transactionDate", date,
                        "description", "invalid category test"));
        assertStatus(wrongCategoryType, 400, "reject mismatched category type");
        HttpResponse<String> invalidAmount = sendForm(
                firstClient, "/api/transactions", Map.of(
                        "type", "EXPENSE",
                        "categoryId", Long.toString(foodCategoryId),
                        "amount", "0.001",
                        "transactionDate", date,
                        "description", "invalid amount test"));
        assertStatus(invalidAmount, 400, "reject excess amount precision");

        HttpResponse<String> updated = sendForm(
                firstClient, "/api/transactions/" + expenseId, Map.of(
                        "type", "EXPENSE",
                        "categoryId", Long.toString(foodCategoryId),
                        "amount", "30.00",
                        "transactionDate", date,
                        "description", TEST_PREFIX + runId + "-updated"),
                "PUT");
        assertStatus(updated, 200, "edit transaction");

        HttpResponse<String> updatedDashboard = sendGet(
                firstClient, "/api/dashboard?month=" + monthValue);
        assertDecimal(updatedDashboard.body(), "totalExpenses", "30.00");
        assertDecimal(updatedDashboard.body(), "balance", "70.00");

        HttpResponse<String> initialBudget = sendGet(
                firstClient, "/api/budget?month=" + monthValue);
        assertStatus(initialBudget, 200, "load monthly budget");
        assertContains(initialBudget.body(), "\"limit\":null",
                "new user's empty budget");

        HttpResponse<String> overBudget = sendForm(
                firstClient, "/api/budget", Map.of(
                        "month", monthValue,
                        "amount", "20.00"));
        assertStatus(overBudget, 200, "create monthly budget");
        assertContains(overBudget.body(), "\"exceeded\":true",
                "budget overrun alert state");

        HttpResponse<String> revisedBudget = sendForm(
                firstClient, "/api/budget", Map.of(
                        "month", monthValue,
                        "amount", "50.00"),
                "PUT");
        assertStatus(revisedBudget, 200, "update monthly budget");
        assertContains(revisedBudget.body(), "\"exceeded\":false",
                "budget within limit");

        assertStatus(sendForm(secondClient, "/api/register", Map.of(
                "fullName", "Expense Test Two",
                "email", secondEmail,
                "password", secondPassword)), 201, "register second test user");
        assertStatus(sendForm(secondClient, "/api/login", Map.of(
                "email", secondEmail,
                "password", secondPassword)), 200, "log in second test user");

        HttpResponse<String> isolatedTransactions =
                sendGet(secondClient, "/api/transactions?month=" + monthValue);
        assertStatus(isolatedTransactions, 200, "load second user's history");
        assertEquals("[]", isolatedTransactions.body(),
                "second user's isolated transactions");
        assertStatus(sendForm(
                secondClient, "/api/transactions/" + expenseId, Map.of(
                        "type", "EXPENSE",
                        "categoryId", Long.toString(foodCategoryId),
                        "amount", "1.00",
                        "transactionDate", date,
                        "description", "cross-user edit"),
                "PUT"), 404, "deny cross-user transaction edit");
        assertStatus(sendDelete(
                secondClient, "/api/transactions/" + incomeId), 404,
                "deny cross-user transaction delete");
        assertContains(sendGet(
                secondClient, "/api/budget?month=" + monthValue).body(),
                "\"limit\":null", "second user's isolated budget");

        assertStatus(sendDelete(
                firstClient, "/api/transactions/" + expenseId), 200,
                "delete expense");
        assertStatus(sendDelete(
                firstClient, "/api/transactions/" + incomeId), 200,
                "delete income");
        assertEquals("[]", sendGet(
                firstClient, "/api/transactions?month=" + monthValue).body(),
                "empty history after deletion");

        HttpResponse<String> finalDashboard = sendGet(
                firstClient, "/api/dashboard?month=" + monthValue);
        assertDecimal(finalDashboard.body(), "totalIncome", "0.00");
        assertDecimal(finalDashboard.body(), "totalExpenses", "0.00");
        assertDecimal(finalDashboard.body(), "balance", "0.00");

        assertStatus(sendForm(firstClient, "/api/logout", Map.of()), 200,
                "log out first test user");
        assertStatus(sendGet(firstClient, "/api/auth/session"), 401,
                "reject session after logout");
        assertStatus(sendForm(secondClient, "/api/logout", Map.of()), 200,
                "log out second test user");

        System.out.println(
                "PASS: registration, login/logout, session, categories, transaction CRUD, "
                        + "search/filters, monthly reports, budget tracking, and user isolation.");
    }

    private long addTransaction(
            HttpClient client,
            long categoryId,
            String type,
            String amount,
            String date,
            String description) throws Exception {
        HttpResponse<String> response = sendForm(
                client, "/api/transactions", Map.of(
                        "type", type,
                        "categoryId", Long.toString(categoryId),
                        "amount", amount,
                        "transactionDate", date,
                        "description", description));
        assertStatus(response, 201, "add " + type.toLowerCase(Locale.ROOT));
        Matcher matcher = Pattern.compile("\"transactionId\":([0-9]+)")
                .matcher(response.body());
        if (!matcher.find()) {
            throw new AssertionError("Create response did not contain a transaction ID.");
        }
        return Long.parseLong(matcher.group(1));
    }

    private long findCategoryId(String name, String type) throws SQLException {
        String sql = "SELECT category_id FROM categories WHERE name = ? AND type = ?";
        try (Connection connection = Database.getConnection();
                PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, name);
            statement.setString(2, type);
            try (var results = statement.executeQuery()) {
                if (!results.next()) {
                    throw new AssertionError(
                            "Category not found. Run the database setup script first.");
                }
                return results.getLong("category_id");
            }
        }
    }

    private void removeTestAccounts() throws SQLException {
        String sql = "DELETE FROM users WHERE email IN (?, ?)";
        try (Connection connection = Database.getConnection();
                PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, firstEmail);
            statement.setString(2, secondEmail);
            statement.executeUpdate();
        }
    }

    private static HttpClient newHttpClient() {
        CookieManager cookies = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
        return HttpClient.newBuilder().cookieHandler(cookies).build();
    }

    private static HttpResponse<String> sendGet(HttpClient client, String path)
            throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(BASE_URL + path))
                .header("Accept", "application/json")
                .GET()
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static HttpResponse<String> sendDelete(
            HttpClient client, String path) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(BASE_URL + path))
                .header("Accept", "application/json")
                .DELETE()
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static HttpResponse<String> sendForm(
            HttpClient client, String path, Map<String, String> fields)
            throws IOException, InterruptedException {
        return sendForm(client, path, fields, "POST");
    }

    private static HttpResponse<String> sendForm(
            HttpClient client,
            String path,
            Map<String, String> fields,
            String method) throws IOException, InterruptedException {
        HttpRequest.BodyPublisher body = HttpRequest.BodyPublishers.ofString(
                encodeForm(fields), StandardCharsets.UTF_8);
        HttpRequest.Builder builder = HttpRequest.newBuilder(
                        URI.create(BASE_URL + path))
                .header("Accept", "application/json")
                .header("Content-Type", "application/x-www-form-urlencoded")
                .method(method, body);
        return client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String encodeForm(Map<String, String> fields) {
        StringJoiner encoded = new StringJoiner("&");
        for (Map.Entry<String, String> field : fields.entrySet()) {
            encoded.add(encode(field.getKey()) + "=" + encode(field.getValue()));
        }
        return encoded.toString();
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static void assertStatus(
            HttpResponse<String> response, int expected, String description) {
        if (response.statusCode() != expected) {
            throw new AssertionError(description + ": expected HTTP " + expected
                    + " but received " + response.statusCode()
                    + " with response " + response.body());
        }
    }

    private static void assertDecimal(
            String json, String field, String expected) {
        Matcher matcher = Pattern.compile(
                "\"" + Pattern.quote(field) + "\":(-?[0-9]+(?:\\.[0-9]+)?)")
                .matcher(json);
        if (!matcher.find()
                || new BigDecimal(matcher.group(1))
                        .compareTo(new BigDecimal(expected)) != 0) {
            throw new AssertionError(
                    "Expected " + field + " to be " + expected + " in " + json);
        }
    }

    private static void assertContains(
            String value, String expected, String description) {
        if (!value.contains(expected)) {
            throw new AssertionError(
                    "Expected " + description + " in response: " + value);
        }
    }

    private static void assertNotContains(
            String value, String unexpected, String description) {
        if (value.contains(unexpected)) {
            throw new AssertionError(
                    "Did not expect " + description + " in response: " + value);
        }
    }

    private static void assertEquals(
            String expected, String actual, String description) {
        if (!expected.equals(actual)) {
            throw new AssertionError(
                    "Expected " + description + " to be " + expected
                            + " but received " + actual);
        }
    }

    private static String testEmail() {
        return "expense-test-" + UUID.randomUUID().toString().replace("-", "")
                + "@example.invalid";
    }

    private static String testPassword() {
        byte[] randomBytes = new byte[24];
        new SecureRandom().nextBytes(randomBytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes)
                + "Aa1!";
    }
}
