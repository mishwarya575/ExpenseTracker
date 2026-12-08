import java.security.GeneralSecurityException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Locale;

public final class AuthService {
    public User register(String fullName, String email, char[] password)
            throws SQLException, GeneralSecurityException {
        String cleanName = validateName(fullName);
        String cleanEmail = normalizeAndValidateEmail(email);
        validatePassword(password);
        String passwordHash = PasswordHasher.hash(password);

        String sql = "INSERT INTO users (full_name, email, password_hash) "
                + "VALUES (?, ?, ?)";
        try (Connection connection = Database.getConnection();
                PreparedStatement statement = connection.prepareStatement(
                        sql, Statement.RETURN_GENERATED_KEYS)) {
            statement.setString(1, cleanName);
            statement.setString(2, cleanEmail);
            statement.setString(3, passwordHash);

            if (statement.executeUpdate() != 1) {
                throw new SQLException("The user account was not created.");
            }

            try (ResultSet keys = statement.getGeneratedKeys()) {
                if (!keys.next()) {
                    throw new SQLException("The new user ID was not returned.");
                }
                return new User(
                        keys.getLong(1), cleanName, cleanEmail, passwordHash);
            }
        }
    }

    public User authenticate(String email, char[] password)
            throws SQLException, GeneralSecurityException {
        String cleanEmail;
        try {
            cleanEmail = normalizeAndValidateEmail(email);
        } catch (IllegalArgumentException exception) {
            return null;
        }
        if (password == null || password.length == 0 || password.length > 128) {
            return null;
        }

        String sql = "SELECT user_id, full_name, email, password_hash "
                + "FROM users WHERE email = ?";
        try (Connection connection = Database.getConnection();
                PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, cleanEmail);
            try (ResultSet results = statement.executeQuery()) {
                if (!results.next()) {
                    return null;
                }

                String storedHash = results.getString("password_hash");
                if (!PasswordHasher.verify(password, storedHash)) {
                    return null;
                }

                return new User(
                        results.getLong("user_id"),
                        results.getString("full_name"),
                        results.getString("email"),
                        storedHash);
            }
        }
    }

    private static String validateName(String fullName) {
        if (fullName == null) {
            throw new IllegalArgumentException("Full name is required.");
        }
        String cleanName = fullName.strip();
        if (cleanName.isEmpty() || cleanName.length() > 100) {
            throw new IllegalArgumentException(
                    "Full name must be between 1 and 100 characters.");
        }
        return cleanName;
    }

    private static String normalizeAndValidateEmail(String email) {
        if (email == null) {
            throw new IllegalArgumentException("Email is required.");
        }
        String cleanEmail = email.strip().toLowerCase(Locale.ROOT);
        int atIndex = cleanEmail.indexOf('@');
        int lastAtIndex = cleanEmail.lastIndexOf('@');
        int lastDotIndex = cleanEmail.lastIndexOf('.');
        if (cleanEmail.length() > 254
                || atIndex <= 0
                || atIndex != lastAtIndex
                || lastDotIndex <= atIndex + 1
                || lastDotIndex == cleanEmail.length() - 1
                || cleanEmail.chars().anyMatch(Character::isWhitespace)) {
            throw new IllegalArgumentException("Enter a valid email address.");
        }
        return cleanEmail;
    }

    private static void validatePassword(char[] password) {
        if (password == null || password.length < 8 || password.length > 128) {
            throw new IllegalArgumentException(
                    "Password must be between 8 and 128 characters.");
        }
    }
}
