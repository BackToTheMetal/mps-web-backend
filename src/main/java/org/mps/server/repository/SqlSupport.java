package org.mps.server.repository;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

final class SqlSupport {
    private SqlSupport() {
    }

    @FunctionalInterface
    interface Work<T> {
        T run(Connection connection) throws SQLException;
    }

    @FunctionalInterface
    interface RowMapper<T> {
        T map(ResultSet row) throws SQLException;
    }

    static int update(Connection connection, String sql, Object... args) throws SQLException {
        try (final var statement = prepare(connection, sql, args)) {
            return statement.executeUpdate();
        }
    }

    static void execute(Connection connection, String sql, Object... args) throws SQLException {
        try (final var statement = prepare(connection, sql, args)) {
            statement.execute();
        }
    }

    static <T> T first(Connection connection, String sql, RowMapper<T> mapper, Object... args) throws SQLException {
        try (final var statement = prepare(connection, sql, args); final var result = statement.executeQuery()) {
            return result.next() ? mapper.map(result) : null;
        }
    }

    static <T> List<T> rows(Connection connection, String sql, RowMapper<T> mapper, Object... args) throws SQLException {
        try (final var statement = prepare(connection, sql, args); final var result = statement.executeQuery()) {
            final var items = new ArrayList<T>();
            while (result.next()) {
                items.add(mapper.map(result));
            }
            return items;
        }
    }

    static <T> T transaction(Connection connection, Work<T> work) throws SQLException {
        execute(connection, "START TRANSACTION");
        try {
            final T value = work.run(connection);
            execute(connection, "COMMIT");
            return value;
        } catch (SQLException | RuntimeException | Error failure) {
            try {
                execute(connection, "ROLLBACK");
            } catch (SQLException rollbackFailure) {
                failure.addSuppressed(rollbackFailure);
            }
            throw failure;
        }
    }

    static String placeholders(int count) {
        return String.join(", ", Collections.nCopies(count, "?"));
    }

    static String identifier(String name) {
        return "`" + name.replace("`", "``") + "`";
    }

    private static PreparedStatement prepare(Connection connection, String sql, Object... args) throws SQLException {
        final var statement = connection.prepareStatement(sql);
        try {
            for (int i = 0; i < args.length; i++) {
                statement.setObject(i + 1, args[i]);
            }
            return statement;
        } catch (SQLException failure) {
            try {
                statement.close();
            } catch (SQLException closeFailure) {
                failure.addSuppressed(closeFailure);
            }
            throw failure;
        }
    }
}
