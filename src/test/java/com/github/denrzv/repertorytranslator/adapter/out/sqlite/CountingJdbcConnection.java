package com.github.denrzv.repertorytranslator.adapter.out.sqlite;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;

/** Counts rows read from accounting_event queries without changing JDBC behaviour. */
final class CountingJdbcConnection {

    private final Connection delegate;
    private long accountingEventRows;
    private long maxRowsInOneAccountingQuery;
    private long accountingEventQueries;

    CountingJdbcConnection(Connection delegate) {
        this.delegate = delegate;
    }

    Connection proxy() {
        return (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(),
                new Class<?>[] {Connection.class}, (proxy, method, args) -> {
                    Object result = invoke(delegate, method, args);
                    if ("prepareStatement".equals(method.getName()) && args != null && args.length > 0
                            && args[0] instanceof String sql && sql.contains("FROM accounting_event")) {
                        accountingEventQueries++;
                        return wrapStatement((PreparedStatement) result);
                    }
                    return result;
                });
    }

    long accountingEventRows() {
        return accountingEventRows;
    }

    long maxRowsInOneAccountingQuery() {
        return maxRowsInOneAccountingQuery;
    }

    long accountingEventQueries() {
        return accountingEventQueries;
    }

    private PreparedStatement wrapStatement(PreparedStatement statement) {
        return (PreparedStatement) Proxy.newProxyInstance(PreparedStatement.class.getClassLoader(),
                new Class<?>[] {PreparedStatement.class}, (proxy, method, args) -> {
                    Object result = invoke(statement, method, args);
                    if ("executeQuery".equals(method.getName())) {
                        return wrapResult((ResultSet) result);
                    }
                    return result;
                });
    }

    private ResultSet wrapResult(ResultSet resultSet) {
        long[] perQuery = {0};
        return (ResultSet) Proxy.newProxyInstance(ResultSet.class.getClassLoader(),
                new Class<?>[] {ResultSet.class}, (proxy, method, args) -> {
                    Object result = invoke(resultSet, method, args);
                    if ("next".equals(method.getName()) && Boolean.TRUE.equals(result)) {
                        perQuery[0]++;
                        accountingEventRows++;
                        maxRowsInOneAccountingQuery = Math.max(maxRowsInOneAccountingQuery, perQuery[0]);
                    }
                    return result;
                });
    }

    private static Object invoke(Object target, java.lang.reflect.Method method, Object[] args) throws Throwable {
        try {
            return method.invoke(target, args);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }
}
