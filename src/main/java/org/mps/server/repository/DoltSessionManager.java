package org.mps.server.repository;

import static org.mps.server.repository.SqlSupport.*;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.SQLTransientException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

import org.mps.server.config.ServerProperties;
import org.mps.server.model.BranchKey;
import org.mps.server.model.Digests;
import org.mps.server.model.UnavailableException;
import org.springframework.stereotype.Component;

@Component
public final class DoltSessionManager implements AutoCloseable {
    public static final String MAIN_BRANCH = "main";
    private final HikariDataSource pool;
    private final String database;
    private final ConcurrentHashMap<BranchKey, ReentrantLock> branchLocks = new ConcurrentHashMap<>();

    public DoltSessionManager(ServerProperties settings) {
        this.database = settings.doltDatabase();
        final var config = new HikariConfig();
        config.setPoolName("mps-dolt-pool");
        config.setJdbcUrl(settings.databaseUrl());
        config.setUsername(settings.databaseUser());
        config.setPassword(settings.databasePassword());
        config.setMaximumPoolSize(settings.poolSize());
        config.setMinimumIdle(0);
        config.setConnectionTimeout(settings.poolTimeoutMs());
        config.setValidationTimeout(Math.min(settings.poolTimeoutMs(), 2000));
        this.pool = new HikariDataSource(config);
    }

    public <T> T connect(SqlSupport.Work<T> work) {
        try (final var connection = pool.getConnection()) {
            try {
                use(connection, MAIN_BRANCH);
                execute(connection, "SET SESSION dolt_transaction_commit = 0");
                final T value = work.run(connection);
                verifyClean(connection, null);
                return value;
            } catch (SQLException | RuntimeException | Error failure) {
                pool.evictConnection(connection);
                throw failure;
            }
        } catch (SQLException failure) {
            if (isTemporary(failure)) {
                throw new UnavailableException("The database is temporarily unavailable. Retry the same request shortly.", failure);
            }
            throw new IllegalStateException("Dolt database operation failed.", failure);
        }
    }

    public <T> T withBranchLock(BranchKey key, SqlSupport.Work<T> work) {
        final ReentrantLock localLock = branchLocks.computeIfAbsent(key, ignored -> new ReentrantLock());
        localLock.lock();
        try {
            final String lockName = "mps_" + Digests.sha256(database + ":" + key.repository() + ":" + key.branch()).substring(0, 48);
            return connect(connection -> {
                final Integer acquired = first(connection, "SELECT GET_LOCK(?, 4)", row -> row.getInt(1), lockName);
                if (!Integer.valueOf(1).equals(acquired)) {
                    throw new UnavailableException("Branch is busy. Retry the same request shortly.");
                }
                try {
                    return work.run(connection);
                } finally {
                    final Integer released = first(connection, "SELECT RELEASE_LOCK(?)", row -> row.getInt(1), lockName);
                    if (!Integer.valueOf(1).equals(released)) {
                        throw new SQLException("Dolt session did not release branch lock " + lockName);
                    }
                }
            });
        } finally {
            localLock.unlock();
        }
    }

    public void use(Connection connection, String branch) throws SQLException {
        execute(connection, "USE " + identifier(database + "/" + branch));
    }

    private void verifyClean(Connection connection, String lockName) throws SQLException {
        execute(connection, "ROLLBACK");
        use(connection, MAIN_BRANCH);
        final Boolean clean = lockName == null ? first(connection, "SELECT ACTIVE_BRANCH() = 'main' AND @@autocommit = 1", row -> row.getBoolean(1)) : first(connection,
                        "SELECT ACTIVE_BRANCH() = 'main' AND @@autocommit = 1 AND COALESCE(IS_USED_LOCK(?) <> CONNECTION_ID(), TRUE)", row -> row.getBoolean(1), lockName);
        if (!connection.getAutoCommit() || !Boolean.TRUE.equals(clean)) {
            throw new SQLException("Dolt session retained branch, transaction, or lock state.");
        }
    }

    private static boolean isTemporary(SQLException error) {
        final String state = error.getSQLState();
        return error instanceof SQLTransientException || (state != null && (state.startsWith("08") || "40001".equals(state)));
    }

    @Override
    public void close() {
        pool.close();
    }
}
