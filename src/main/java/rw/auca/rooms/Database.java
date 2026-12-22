package rw.auca.rooms;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;

public final class Database {

    private Database() {}

    private static String config(String key, String defaultValue) {
        String value = System.getProperty(key);

        if (value == null || value.isBlank()) {
            value = System.getenv(key);
        }

        if (value == null || value.isBlank()) {
            return defaultValue;
        }

        return value;
    }

    public static Connection open() throws SQLException {
        String url = config(
            "DB_URL",
            "jdbc:oracle:thin:@localhost:1521/XEPDB1"
        );

        String user = config("DB_USER", "room_app");
        String password = config("DB_PASSWORD", "");

        if (password.isBlank()) {
            throw new SQLException(
                "Database password not supplied to Java."
            );
        }

        return DriverManager.getConnection(url, user, password);
    }
}
