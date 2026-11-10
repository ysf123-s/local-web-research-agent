package com.dataresearch.agent.service;

import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;

/** 会话锁可显式释放；进程断开连接时，PostgreSQL 也会释放该锁。 */
@Component
public final class ResearchRunGuard {
    private final DataSource dataSource;

    public ResearchRunGuard(DataSource dataSource) { this.dataSource = dataSource; }

    /** 尝试取得会话的数据库执行锁；锁被占用时返回空值。 */
    public Optional<Lease> tryAcquire(String threadId) {
        Connection connection = null;
        try {
            connection = dataSource.getConnection();
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT pg_try_advisory_lock(hashtextextended(?, 0))")) {
                statement.setString(1, "research-thread:" + threadId);
                try (ResultSet result = statement.executeQuery()) {
                    result.next();
                    if (result.getBoolean(1)) return Optional.of(new Lease(connection, threadId));
                }
            }
            connection.close();
            return Optional.empty();
        }
        catch (SQLException exception) {
            if (connection != null) {
                try { connection.close(); } catch (SQLException close) { exception.addSuppressed(close); }
            }
            throw new IllegalStateException("无法获取研究执行锁", exception);
        }
    }

    /** 保留持锁连接；调用 close 时释放数据库会话锁。 */
    public final class Lease implements AutoCloseable {
        private final Connection connection;
        private final String threadId;
        private boolean closed;
        private Lease(Connection connection, String threadId) {
            this.connection = connection;
            this.threadId = threadId;
        }

        @Override
        public void close() {
            if (closed) return;
            closed = true;
            try {
                try (PreparedStatement statement = connection.prepareStatement(
                        "SELECT pg_advisory_unlock(hashtextextended(?, 0))")) {
                    statement.setString(1, "research-thread:" + threadId);
                    statement.execute();
                }
            }
            catch (SQLException exception) {
                // 仍持有会话锁的连接不能放回连接池。
                try { connection.abort(Runnable::run); } catch (SQLException abort) { exception.addSuppressed(abort); }
                throw new IllegalStateException("无法释放研究执行锁", exception);
            }
            finally {
                try { connection.close(); } catch (SQLException exception) {
                    throw new IllegalStateException("无法关闭研究执行锁连接", exception);
                }
            }
        }
    }
}
