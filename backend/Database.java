import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;

public final class Database {
    private static final String JDBC_URL =
            "jdbc:mysql://localhost:3306/expense_tracker";

    private Database() {
    }

public static Connection getConnection() throws SQLException {
    try {
        Class.forName("com.mysql.cj.jdbc.Driver");
    } catch (ClassNotFoundException e) {
        throw new SQLException("MySQL Driver not found", e);
    }
        String username = getRequiredEnvironmentVariable("DB_USER");
        String password = getRequiredEnvironmentVariable("DB_PASSWORD");
        return DriverManager.getConnection(JDBC_URL, username, password);
    }

    private static String getRequiredEnvironmentVariable(String name) {
        String value = System.getenv(name);
        if (value == null) {
            throw new IllegalStateException(
                    "Environment variable " + name
                            + " is not set. Set it in PowerShell before starting the application.");
        }
        return value;
    }

    public static void main(String[] args) throws SQLException {
        try (Connection connection = getConnection()) {
            System.out.println(
                    "Connected to the " + connection.getCatalog() + " database.");
        }
    }
}