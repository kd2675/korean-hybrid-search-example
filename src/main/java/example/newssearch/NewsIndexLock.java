package example.newssearch;

import com.zaxxer.hikari.HikariDataSource;
import org.springframework.stereotype.Component;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

@Component
class NewsIndexLock {
    private final HikariDataSource dataSource;

    NewsIndexLock(HikariDataSource dataSource) {
        this.dataSource = dataSource;
    }

    void run(String name, Runnable task) throws SQLException {
        try (Connection connection = dataSource.getConnection()) {
            if (!lock(connection, "SELECT GET_LOCK(?, 0)", name)) {
                return;
            }
            try {
                task.run();
            } finally {
                try {
                    if (!lock(connection, "SELECT RELEASE_LOCK(?)", name)) {
                        dataSource.evictConnection(connection);
                    }
                } catch (SQLException e) {
                    // A named lock belongs to the physical connection, so do not return it to the pool.
                    dataSource.evictConnection(connection);
                    throw e;
                }
            }
        }
    }

    private boolean lock(Connection connection, String sql, String name) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, name);
            try (ResultSet row = statement.executeQuery()) {
                return row.next() && row.getInt(1) == 1;
            }
        }
    }
}
