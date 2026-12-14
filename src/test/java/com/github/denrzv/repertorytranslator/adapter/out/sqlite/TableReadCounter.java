package com.github.denrzv.repertorytranslator.adapter.out.sqlite;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Counts rows returned per SQL table read through a proxy connection, without changing JDBC behaviour. */
final class TableReadCounter {

    private static final Pattern FROM_TABLE = Pattern.compile("(?i)\\bFROM\\s+([a-z_][a-z0-9_]*)");

    private final Connection delegate;
    private final Map<String, Long> rowsByTable = new HashMap<>();

    TableReadCounter(Connection delegate) {
        this.delegate = delegate;
    }

    Connection proxy() {
        return (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(),
                new Class<?>[] {Connection.class}, (proxy, method, args) -> {
                    Object result = invoke(delegate, method, args);
                    if ("prepareStatement".equals(method.getName()) && args != null && args.length > 0
                            && args[0] instanceof String sql) {
                        Set<String> tables = tables(sql);
                        if (!tables.isEmpty()) {
                            return wrapStatement((PreparedStatement) result, tables);
                        }
                    }
                    return result;
                });
    }

    long rows(String table) {
        return rowsByTable.getOrDefault(table.toLowerCase(Locale.ROOT), 0L);
    }

    void reset() {
        rowsByTable.clear();
    }

    private static Set<String> tables(String sql) {
        Set<String> tables = new HashSet<>();
        Matcher matcher = FROM_TABLE.matcher(sql);
        while (matcher.find()) {
            tables.add(matcher.group(1).toLowerCase(Locale.ROOT));
        }
        return tables;
    }

    private PreparedStatement wrapStatement(PreparedStatement statement, Set<String> tables) {
        return (PreparedStatement) Proxy.newProxyInstance(PreparedStatement.class.getClassLoader(),
                new Class<?>[] {PreparedStatement.class}, (proxy, method, args) -> {
                    Object result = invoke(statement, method, args);
                    if ("executeQuery".equals(method.getName())) {
                        return wrapResult((ResultSet) result, tables);
                    }
                    return result;
                });
    }

    private ResultSet wrapResult(ResultSet resultSet, Set<String> tables) {
        return (ResultSet) Proxy.newProxyInstance(ResultSet.class.getClassLoader(),
                new Class<?>[] {ResultSet.class}, (proxy, method, args) -> {
                    Object result = invoke(resultSet, method, args);
                    if ("next".equals(method.getName()) && Boolean.TRUE.equals(result)) {
                        tables.forEach(table -> rowsByTable.merge(table, 1L, Long::sum));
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
