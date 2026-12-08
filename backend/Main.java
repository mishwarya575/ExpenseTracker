import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpsExchange;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URISyntaxException;
import java.net.URLDecoder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.sql.SQLException;
import java.sql.SQLIntegrityConstraintViolationException;
import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public final class Main {
private static final String SESSION_COOKIE = "expense_session";
private static final Duration SESSION_LIFETIME = Duration.ofHours(12);
private static final int MAX_REQUEST_BYTES = 16 * 1024;
private static final SecureRandom RANDOM = new SecureRandom();
private static final Map<String, Session> SESSIONS = new ConcurrentHashMap<>();

private final AuthService authService = new AuthService();  
private final ExpenseService expenseService = new ExpenseService();  

private Main() {  
}  

public static void main(String[] args) throws IOException, URISyntaxException {  
    InetAddress loopbackAddress = InetAddress.getLoopbackAddress();  
    HttpServer server = HttpServer.create(  
            new InetSocketAddress(loopbackAddress, 8080), 0);  
    Main application = new Main();  
    server.createContext("/api/", application::handleApiRequest);  
    server.createContext("/", application::handleStaticRequest);  
    server.start();  
    System.out.println("Expense Tracker backend listening on http://localhost:8080");  
}  

private void handleStaticRequest(HttpExchange exchange) throws IOException {  
    try {  
        if (!"GET".equals(exchange.getRequestMethod())) {  
            exchange.getResponseHeaders().set("Allow", "GET");  
            sendJson(exchange, 405, "{\"error\":\"Method not allowed.\"}");  
            return;  
        }  

        String fileName;  
        String contentType;  
        switch (exchange.getRequestURI().getPath()) {  
            case "/":  
            case "/index.html":  
                fileName = "index.html";  
                contentType = "text/html; charset=utf-8";  
                break;  
            case "/style.css":  
                fileName = "style.css";  
                contentType = "text/css; charset=utf-8";  
                break;  
            case "/script.js":  
                fileName = "script.js";  
                contentType = "text/javascript; charset=utf-8";  
                break;  
            default:  
                sendJson(exchange, 404, "{\"error\":\"Page not found.\"}");  
                return;  
        }  

        Path frontendDirectory = getFrontendDirectory();  
        Path file = frontendDirectory.resolve(fileName);  
        if (!Files.isRegularFile(file)) {  
            sendJson(exchange, 404, "{\"error\":\"Frontend file not found.\"}");  
            return;  
        }  

        byte[] content = Files.readAllBytes(file);  
        exchange.getResponseHeaders().set("Content-Type", contentType);  
        exchange.getResponseHeaders().set("Cache-Control", "no-cache");  
        exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");  
        exchange.sendResponseHeaders(200, content.length);  
        exchange.getResponseBody().write(content);  
    } finally {  
        exchange.close();  
    }  
}  

private static Path getFrontendDirectory() throws IOException {  
    try {  
        Path backendDirectory = Path.of(  
                Main.class.getProtectionDomain()  
                        .getCodeSource().getLocation().toURI())  
                .toAbsolutePath().normalize();  
        Path projectDirectory = backendDirectory.getParent();  
        if (projectDirectory == null) {  
            throw new IOException("Unable to locate the project directory.");  
        }  
        return projectDirectory.resolve("frontend").normalize();  
    } catch (URISyntaxException exception) {  
        throw new IOException("Unable to locate the frontend directory.", exception);  
    }  
}  

private void handleApiRequest(HttpExchange exchange) throws IOException {  
    try {  
        String path = exchange.getRequestURI().getPath();  
        switch (path) {  
            case "/api/register":  
                handleRegister(exchange);  
                break;  
            case "/api/login":  
                handleLogin(exchange);  
                break;  
            case "/api/logout":  
                handleLogout(exchange);  
                break;  
            case "/api/auth/session":  
                handleSession(exchange);  
                break;  
            default:  
                handleProtectedApi(exchange, path);  
                break;  
        }  
    } catch (IllegalArgumentException exception) {  
        sendJson(exchange, 400, jsonError(exception.getMessage()));  
    } catch (SQLException | GeneralSecurityException | IllegalStateException exception) {  
        exception.printStackTrace(System.err);  
        sendJson(exchange, 500,  
                "{\"error\":\"Server error. Check the backend terminal for details.\"}");  
    } finally {  
        exchange.close();  
    }  
}  

private void handleProtectedApi(HttpExchange exchange, String path)  
        throws IOException, SQLException {  
    Session session = getSession(exchange);  
    if (session == null) {  
        sendJson(exchange, 401, "{\"error\":\"You are not logged in.\"}");  
        return;  
    }  

    Map<String, String> query = parseQuery(  
            exchange.getRequestURI().getRawQuery());  
    switch (path) {  
        case "/api/categories":  
            if (requireMethod(exchange, "GET")) {  
                sendJson(exchange, 200,  
                        categoriesJson(expenseService.getCategories()));  
            }  
            break;  
        case "/api/dashboard":  
            if (requireMethod(exchange, "GET")) {  
                YearMonth month = requestedMonth(query);  
                sendJson(exchange, 200, dashboardJson(  
                        expenseService.getDashboard(session.userId, month)));  
            }  
            break;  
        case "/api/reports":  
            if (requireMethod(exchange, "GET")) {  
                YearMonth month = requestedMonth(query);  
                sendJson(exchange, 200, categoryTotalsJson(  
                        expenseService.getExpenseReport(session.userId, month)));  
            }  
            break;  
        case "/api/budget":  
            handleBudget(exchange, session.userId, query);  
            break;  
        case "/api/transactions":  
            handleTransactions(exchange, session.userId, query);  
            break;  
        default:  
            if (path.startsWith("/api/transactions/")) {  
                handleTransactionItem(  
                        exchange, session.userId,  
                        path.substring("/api/transactions/".length()));  
            } else {  
                sendJson(exchange, 404,  
                        "{\"error\":\"Endpoint not found.\"}");  
            }  
            break;  
    }  
}  

private void handleTransactions(  
        HttpExchange exchange, long userId, Map<String, String> query)  
        throws IOException, SQLException {  
    if ("GET".equals(exchange.getRequestMethod())) {  
        ExpenseService.TransactionFilter filter =  
                ExpenseService.TransactionFilter.fromQuery(query);  
        sendJson(exchange, 200,  
                transactionsJson(expenseService.getTransactions(userId, filter)));  
        return;  
    }  
    if ("POST".equals(exchange.getRequestMethod())) {  
        ExpenseService.TransactionInput input =  
                ExpenseService.TransactionInput.fromForm(readForm(exchange));  
        long transactionId = expenseService.addTransaction(userId, input);  
        sendJson(exchange, 201,  
                "{\"message\":\"Transaction added.\",\"transactionId\":"  
                        + transactionId + "}");  
        return;  
    }  
    exchange.getResponseHeaders().set("Allow", "GET, POST");  
    sendJson(exchange, 405, "{\"error\":\"Method not allowed.\"}");  
}  

private void handleTransactionItem(  
        HttpExchange exchange, long userId, String idValue)  
        throws IOException, SQLException {  
    long transactionId = parsePositiveId(idValue);  
    if ("PUT".equals(exchange.getRequestMethod())) {  
        ExpenseService.TransactionInput input =  
                ExpenseService.TransactionInput.fromForm(readForm(exchange));  
        if (!expenseService.updateTransaction(userId, transactionId, input)) {  
            sendJson(exchange, 404,  
                    "{\"error\":\"Transaction not found.\"}");  
            return;  
        }  
        sendJson(exchange, 200,  
                "{\"message\":\"Transaction updated.\"}");  
        return;  
    }  
    if ("DELETE".equals(exchange.getRequestMethod())) {  
        if (!expenseService.deleteTransaction(userId, transactionId)) {  
            sendJson(exchange, 404,  
                    "{\"error\":\"Transaction not found.\"}");  
            return;  
        }  
        sendJson(exchange, 200,  
                "{\"message\":\"Transaction deleted.\"}");  
        return;  
    }  
    exchange.getResponseHeaders().set("Allow", "PUT, DELETE");  
    sendJson(exchange, 405, "{\"error\":\"Method not allowed.\"}");  
}  

private void handleBudget(  
        HttpExchange exchange, long userId, Map<String, String> query)  
        throws IOException, SQLException {  
    if ("GET".equals(exchange.getRequestMethod())) {  
        YearMonth month = requestedMonth(query);  
        sendJson(exchange, 200,  
                budgetJson(expenseService.getBudget(userId, month)));  
        return;  
    }  
    if ("PUT".equals(exchange.getRequestMethod())  
            || "POST".equals(exchange.getRequestMethod())) {  
        Map<String, String> form = readForm(exchange);  
        YearMonth month = ExpenseService.parseMonth(  
                requiredField(form, "month"), true);  
        BigDecimal amount = ExpenseService.parseBudgetAmount(  
                requiredField(form, "amount"));  
        sendJson(exchange, 200, budgetJson(  
                expenseService.saveBudget(userId, month, amount)));  
        return;  
    }  
    exchange.getResponseHeaders().set("Allow", "GET, POST, PUT");  
    sendJson(exchange, 405, "{\"error\":\"Method not allowed.\"}");  
}  

private static YearMonth requestedMonth(Map<String, String> query) {  
    YearMonth month = ExpenseService.parseMonth(query.get("month"), false);  
    return month == null ? YearMonth.now() : month;  
}  

private static Map<String, String> parseQuery(String rawQuery) {  
    Map<String, String> query = new HashMap<>();  
    if (rawQuery == null || rawQuery.isEmpty()) {  
        return query;  
    }  
    for (String pair : rawQuery.split("&", -1)) {  
        int separator = pair.indexOf('=');  
        String key = URLDecoder.decode(  
                separator < 0 ? pair : pair.substring(0, separator),  
                StandardCharsets.UTF_8);  
        String value = URLDecoder.decode(  
                separator < 0 ? "" : pair.substring(separator + 1),  
                StandardCharsets.UTF_8);  
        if (key.isEmpty() || query.putIfAbsent(key, value) != null) {  
            throw new IllegalArgumentException(  
                    "Query parameters must have unique, non-empty names.");  
        }  
    }  
    return query;  
}  

private static long parsePositiveId(String value) {  
    try {  
        long id = Long.parseLong(value);  
        if (id > 0) {  
            return id;  
        }  
    } catch (NumberFormatException exception) {  
        throw new IllegalArgumentException("Invalid transaction ID.");  
    }  
    throw new IllegalArgumentException("Invalid transaction ID.");  
}  

private static String categoriesJson(  
        List<ExpenseService.Category> categories) {  
    StringBuilder json = new StringBuilder("[");  
    for (ExpenseService.Category category : categories) {  
        if (json.length() > 1) {  
            json.append(',');  
        }  
        json.append("{\"categoryId\":").append(category.getCategoryId())  
                .append(",\"name\":").append(jsonString(category.getName()))  
                .append(",\"type\":")  
                .append(jsonString(category.getType().name())).append('}');  
    }  
    return json.append(']').toString();  
}  

private static String transactionsJson(List<Expense> expenses) {  
    StringBuilder json = new StringBuilder("[");  
    for (Expense expense : expenses) {  
        if (json.length() > 1) {  
            json.append(',');  
        }  
        json.append("{\"transactionId\":").append(expense.getTransactionId())  
                .append(",\"categoryId\":").append(expense.getCategoryId())  
                .append(",\"categoryName\":")  
                .append(jsonString(expense.getCategoryName()))  
                .append(",\"type\":")  
                .append(jsonString(expense.getType().name()))  
                .append(",\"amount\":").append(decimalJson(expense.getAmount()))  
                .append(",\"transactionDate\":")  
                .append(jsonString(expense.getTransactionDate().toString()))  
                .append(",\"description\":")  
                .append(nullableJsonString(expense.getDescription())).append('}');  
    }  
    return json.append(']').toString();  
}  

private static String dashboardJson(ExpenseService.DashboardData data) {  
    return "{\"totalIncome\":" + decimalJson(data.getTotalIncome())  
            + ",\"totalExpenses\":" + decimalJson(data.getTotalExpenses())  
            + ",\"balance\":" + decimalJson(data.getBalance())  
            + ",\"budget\":" + budgetJson(data.getBudget())  
            + ",\"expenseCategories\":"  
            + categoryTotalsJson(data.getExpenseCategories()) + "}";  
}  

private static String categoryTotalsJson(  
        List<ExpenseService.CategoryTotal> totals) {  
    StringBuilder json = new StringBuilder("[");  
    for (ExpenseService.CategoryTotal total : totals) {  
        if (json.length() > 1) {  
            json.append(',');  
        }  
        json.append("{\"categoryId\":").append(total.getCategoryId())  
                .append(",\"name\":").append(jsonString(total.getName()))  
                .append(",\"amount\":").append(decimalJson(total.getAmount()))  
                .append('}');  
    }  
    return json.append(']').toString();  
}  

private static String budgetJson(ExpenseService.BudgetSnapshot budget) {  
    return "{\"limit\":" + decimalJson(budget.getLimit())  
            + ",\"spent\":" + decimalJson(budget.getSpent())  
            + ",\"remaining\":" + decimalJson(budget.getRemaining())  
            + ",\"percentage\":" + decimalJson(budget.getPercentage())  
            + ",\"exceeded\":" + budget.isExceeded() + "}";  
}  

private static String decimalJson(BigDecimal value) {  
    return value == null ? "null" : value.toPlainString();  
}  

private static String jsonString(String value) {  
    return "\"" + escapeJson(value) + "\"";  
}  

private static String nullableJsonString(String value) {  
    return value == null ? "null" : jsonString(value);  
}  

private void handleRegister(HttpExchange exchange)  
        throws IOException, SQLException, GeneralSecurityException {  
    if (!requireMethod(exchange, "POST")) {  
        return;  
    }  

    Map<String, String> form = readForm(exchange);  
    char[] password = requiredField(form, "password").toCharArray();  
    try {  
        User user;  
        try {  
            user = authService.register(  
                    requiredField(form, "fullName"),  
                    requiredField(form, "email"),  
                    password);  
        } catch (SQLIntegrityConstraintViolationException exception) {  
            sendJson(exchange, 409,  
                    "{\"error\":\"An account with this email already exists.\"}");  
            return;  
        }  

        sendJson(exchange, 201,  
                "{\"message\":\"Account created. You can now log in.\",\"user\":"  
                        + userJson(user) + "}");  
    } finally {  
        Arrays.fill(password, '\0');  
    }  
}  

private void handleLogin(HttpExchange exchange)  
        throws IOException, SQLException, GeneralSecurityException {  
    if (!requireMethod(exchange, "POST")) {  
        return;  
    }  

    Map<String, String> form = readForm(exchange);  
    char[] password = requiredField(form, "password").toCharArray();  
    try {  
        User user = authService.authenticate(  
                requiredField(form, "email"), password);  
        if (user == null) {  
            sendJson(exchange, 401,  
                    "{\"error\":\"Invalid email or password.\"}");  
            return;  
        }  

        String token = createSessionToken();  
        Instant expiresAt = Instant.now().plus(SESSION_LIFETIME);  
        SESSIONS.put(token, new Session(user, expiresAt));  
        setSessionCookie(exchange, token);  
        sendJson(exchange, 200,  
                "{\"message\":\"Login successful.\",\"user\":"  
                        + userJson(user) + "}");  
    } finally {  
        Arrays.fill(password, '\0');  
    }  
}  

private void handleLogout(HttpExchange exchange) throws IOException {  
    if (!requireMethod(exchange, "POST")) {  
        return;  
    }  

    String token = getSessionToken(exchange);  
    if (token != null) {  
        SESSIONS.remove(token);  
    }  
    clearSessionCookie(exchange);  
    sendJson(exchange, 200, "{\"message\":\"Logged out.\"}");  
}  

private void handleSession(HttpExchange exchange) throws IOException {  
    if (!requireMethod(exchange, "GET")) {  
        return;  
    }  

    Session session = getSession(exchange);  
    if (session == null) {  
        sendJson(exchange, 401, "{\"error\":\"You are not logged in.\"}");  
        return;  
    }  
    sendJson(exchange, 200,  
            "{\"user\":{\"userId\":" + session.userId  
                    + ",\"fullName\":\"" + escapeJson(session.fullName)  
                    + "\",\"email\":\"" + escapeJson(session.email) + "\"}}");  
}  

private static boolean requireMethod(HttpExchange exchange, String method)  
        throws IOException {  
    if (method.equals(exchange.getRequestMethod())) {  
        return true;  
    }  
    exchange.getResponseHeaders().set("Allow", method);  
    sendJson(exchange, 405, "{\"error\":\"Method not allowed.\"}");  
    return false;  
}  

private static Map<String, String> readForm(HttpExchange exchange)  
        throws IOException {  
    String contentType = exchange.getRequestHeaders().getFirst("Content-Type");  
    if (contentType == null  
            || !contentType.toLowerCase(java.util.Locale.ROOT)  
                    .startsWith("application/x-www-form-urlencoded")) {  
        throw new IllegalArgumentException(  
                "Submit form data as application/x-www-form-urlencoded.");  
    }  

    byte[] body = exchange.getRequestBody().readNBytes(MAX_REQUEST_BYTES + 1);  
    if (body.length > MAX_REQUEST_BYTES) {  
        throw new IllegalArgumentException("Request body is too large.");  
    }  

    Map<String, String> fields = new HashMap<>();  
    String encodedForm = new String(body, StandardCharsets.UTF_8);  
    if (encodedForm.isEmpty()) {  
        return fields;  
    }  

    for (String pair : encodedForm.split("&", -1)) {  
        int separator = pair.indexOf('=');  
        String key = URLDecoder.decode(  
                separator < 0 ? pair : pair.substring(0, separator),  
                StandardCharsets.UTF_8);  
        String value = URLDecoder.decode(  
                separator < 0 ? "" : pair.substring(separator + 1),  
                StandardCharsets.UTF_8);  
        if (key.isEmpty() || fields.putIfAbsent(key, value) != null) {  
            throw new IllegalArgumentException(  
                    "Form fields must have unique, non-empty names.");  
        }  
    }  
    return fields;  
}  

private static String requiredField(Map<String, String> form, String name) {  
    String value = form.get(name);  
    if (value == null) {  
        throw new IllegalArgumentException(  
                "Missing required form field: " + name + ".");  
    }  
    return value;  
}  

private static String createSessionToken() {  
    byte[] tokenBytes = new byte[32];  
    RANDOM.nextBytes(tokenBytes);  
    return Base64.getUrlEncoder().withoutPadding().encodeToString(tokenBytes);  
}  

private static void setSessionCookie(HttpExchange exchange, String token) {  
    String cookie = SESSION_COOKIE + "=" + token  
            + "; Path=/; Max-Age=" + SESSION_LIFETIME.toSeconds()  
            + "; HttpOnly; SameSite=Strict";  
    if (exchange instanceof HttpsExchange) {  
        cookie += "; Secure";  
    }  
    exchange.getResponseHeaders().add("Set-Cookie", cookie);  
}  

private static void clearSessionCookie(HttpExchange exchange) {  
    exchange.getResponseHeaders().add("Set-Cookie",  
            SESSION_COOKIE  
                    + "=; Path=/; Max-Age=0; HttpOnly; SameSite=Strict");  
}  

private static String getSessionToken(HttpExchange exchange) {  
    List<String> cookieHeaders = exchange.getRequestHeaders().get("Cookie");  
    if (cookieHeaders == null) {  
        return null;  
    }  

    String token = null;  
    for (String header : cookieHeaders) {  
        for (String cookie : header.split(";")) {  
            String trimmedCookie = cookie.strip();  
            String prefix = SESSION_COOKIE + "=";  
            if (trimmedCookie.startsWith(prefix)) {  
                if (token != null) {  
                    return null;  
                }  
                token = trimmedCookie.substring(prefix.length());  
            }  
        }  
    }  
    return token != null && token.matches("[A-Za-z0-9_-]{43}") ? token : null;  
}  

private static Session getSession(HttpExchange exchange) {  
    String token = getSessionToken(exchange);  
    if (token == null) {  
        return null;  
    }  

    Session session = SESSIONS.get(token);  
    if (session != null && !session.expiresAt.isAfter(Instant.now())) {  
        SESSIONS.remove(token, session);  
        return null;  
    }  
    return session;  
}  

private static String userJson(User user) {  
    return "{\"userId\":" + user.getUserId()  
            + ",\"fullName\":\"" + escapeJson(user.getFullName())  
            + "\",\"email\":\"" + escapeJson(user.getEmail()) + "\"}";  
}  

private static String escapeJson(String value) {  
    StringBuilder escaped = new StringBuilder(value.length());  
    for (int index = 0; index < value.length(); index++) {  
        char character = value.charAt(index);  
        switch (character) {  
            case '"':  
                escaped.append("\\\"");  
                break;  
            case '\\':  
                escaped.append("\\\\");  
                break;  
            case '\b':  
                escaped.append("\\b");  
                break;  
            case '\f':  
                escaped.append("\\f");  
                break;  
            case '\n':  
                escaped.append("\\n");  
                break;  
            case '\r':  
                escaped.append("\\r");  
                break;  
            case '\t':  
                escaped.append("\\t");  
                break;  
            default:  
                if (character < 0x20) {  
                    escaped.append(String.format("\\u%04x", (int) character));  
                } else {  
                    escaped.append(character);  
                }  
        }  
    }  
    return escaped.toString();  
}  

private static String jsonError(String message) {  
    return "{\"error\":\"" + escapeJson(message) + "\"}";  
}  

private static void sendJson(  
        HttpExchange exchange, int statusCode, String json) throws IOException {  
    byte[] response = json.getBytes(StandardCharsets.UTF_8);  
    exchange.getResponseHeaders().set(  
            "Content-Type", "application/json; charset=utf-8");  
    exchange.getResponseHeaders().set("Cache-Control", "no-store");  
    exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");  
    exchange.sendResponseHeaders(statusCode, response.length);  
    exchange.getResponseBody().write(response);  
}  

private static final class Session {  
    private final long userId;  
    private final String fullName;  
    private final String email;  
    private final Instant expiresAt;  

    private Session(User user, Instant expiresAt) {  
        this.userId = user.getUserId();  
        this.fullName = user.getFullName();  
        this.email = user.getEmail();  
        this.expiresAt = expiresAt;  
    }  
}

}