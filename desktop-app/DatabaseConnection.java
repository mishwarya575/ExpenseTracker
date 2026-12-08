import java.sql.Connection;
import java.sql.DriverManager;

public class DatabaseConnection {

    public static Connection getConnection() throws Exception {

        String url = "jdbc:mysql://localhost:3306/expense_tracker";
        String username = "root";
        String password = "ishu@2426";

        return DriverManager.getConnection(url, username, password);
    }

    public static void main(String[] args) {

        try {
            Connection con = getConnection();

            System.out.println("Database Connected Successfully!");

            con.close();

        } catch (Exception e) {
            System.out.println("Database Connection Failed!");
            e.printStackTrace();
        }
    }
}