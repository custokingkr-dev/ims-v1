package com.custoking.ims.operationsservice.security;

import org.springframework.jdbc.datasource.DelegatingDataSource;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.lang.reflect.Proxy;
import java.lang.reflect.InvocationTargetException;

/**
 * Sets the per-request tenant GUCs on every borrowed connection so PostgreSQL RLS
 * resolves to the authenticated school. Session-level set_config (false) so the value
 * applies to autocommit reads and transactional writes alike; overwritten on each borrow.
 */
public class TenantAwareDataSource extends DelegatingDataSource {

    public TenantAwareDataSource(DataSource targetDataSource) {
        super(targetDataSource);
    }

    @Override
    public Connection getConnection() throws SQLException {
        return applyTenantGucs(super.getConnection());
    }

    @Override
    public Connection getConnection(String username, String password) throws SQLException {
        return applyTenantGucs(super.getConnection(username, password));
    }

    private Connection applyTenantGucs(Connection connection) throws SQLException {
        TenantContext ctx = TenantContext.get();
        String schoolId = ctx.schoolId() == null ? "" : ctx.schoolId().toString();
        String bypass = ctx.isPlatformOrderAdmin() ? "on" : "off";
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT set_config('app.current_school_id', ?, false), set_config('app.bypass_rls', ?, false)")) {
            ps.setString(1, schoolId);
            ps.setString(2, bypass);
            ps.execute();
        } catch (SQLException e) {
            connection.close();
            throw e;
        }
        return (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(),
                new Class<?>[]{Connection.class}, (proxy, method, arguments) -> {
                    if ("close".equals(method.getName())) {
                        try {
                            if (!connection.isClosed()) {
                                // Roll back abandoned transactions before clearing session state.
                                if (!connection.getAutoCommit()) connection.rollback();
                                try (PreparedStatement reset = connection.prepareStatement(
                                        "SELECT set_config('app.current_school_id', '', false), set_config('app.bypass_rls', 'off', false), set_config('app.operator_schools', '', false), set_config('app.current_zone_id', '', false)")) {
                                    reset.execute();
                                }
                                if (!connection.getAutoCommit()) connection.commit();
                            }
                        } catch (SQLException failure) {
                            // A failed reset must not return a contaminated physical connection.
                            try { connection.abort(Runnable::run); } catch (SQLException ignored) { }
                            throw failure;
                        } finally { connection.close(); }
                        return null;
                    }
                    try { return method.invoke(connection, arguments); }
                    catch (InvocationTargetException failure) { throw failure.getCause(); }
                });
    }
}
