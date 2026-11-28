package com.thanhdatpb.listingguard.api.perf;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import javax.sql.DataSource;

/**
 * Counts the SQL statements a piece of code sends through the application's {@link DataSource} (ADR-065: at most 15 statements for a Console request,
 * and the number does not grow with the rows of the page). No library: the data source is wrapped in a JDK proxy by {@link CountingDataSourceConfig}, and
 * every {@code execute*} of a statement is written to the list of the thread that asked for a count. Code that does not ask is not counted, and a
 * statement of another thread (a background job) is never counted: a request that MockMvc runs on the test thread is.
 *
 * <pre>{@code
 * QueryCounter.Counted<MvcResult> counted = QueryCounter.count(() -> mvc.perform(get("/console")).andReturn());
 * assertThat(counted.statements()).hasSizeLessThanOrEqualTo(15);
 * }</pre>
 */
public final class QueryCounter {

    private static final ThreadLocal<List<String>> ACTIVE = new ThreadLocal<>();

    private QueryCounter() {
    }

    /** The result of the counted code and the statements it sent, in order (the text with its {@code ?}, never the values). */
    public record Counted<T>(T result, List<String> statements) {
        public int count() {
            return statements.size();
        }

        /** The statements, one a line, to print in a failure message. */
        public String describe() {
            StringBuilder text = new StringBuilder();
            int n = 1;
            for (String statement : statements) {
                text.append(n++).append(". ").append(statement.replaceAll("\\s+", " ")).append('\n');
            }
            return text.toString();
        }
    }

    public static <T> Counted<T> count(Callable<T> code) throws Exception {
        if (ACTIVE.get() != null) {
            throw new IllegalStateException("a count is already running on this thread");
        }
        List<String> statements = new ArrayList<>();
        ACTIVE.set(statements);
        try {
            T result = code.call();
            return new Counted<>(result, List.copyOf(statements));
        } finally {
            ACTIVE.remove();
        }
    }

    static void record(String sql) {
        List<String> statements = ACTIVE.get();
        if (statements != null) {
            statements.add(sql);
        }
    }

    static DataSource wrap(DataSource target) {
        return (DataSource) Proxy.newProxyInstance(QueryCounter.class.getClassLoader(), new Class<?>[] {DataSource.class},
                (proxy, method, args) -> {
                    Object result = invoke(target, method, args);
                    return result instanceof Connection connection && method.getName().equals("getConnection") ? wrap(connection) : result;
                });
    }

    private static Connection wrap(Connection target) {
        return (Connection) Proxy.newProxyInstance(QueryCounter.class.getClassLoader(), new Class<?>[] {Connection.class}, new InvocationHandler() {
            @Override
            public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
                Object result = QueryCounter.invoke(target, method, args);
                String name = method.getName();
                if (result instanceof PreparedStatement prepared && (name.equals("prepareStatement") || name.equals("prepareCall"))) {
                    return wrap(prepared, PreparedStatement.class, (String) args[0]);
                }
                if (result instanceof Statement statement && name.equals("createStatement")) {
                    return wrap(statement, Statement.class, null);
                }
                return result;
            }
        });
    }

    private static <S extends Statement> S wrap(S target, Class<S> type, String sql) {
        return type.cast(Proxy.newProxyInstance(QueryCounter.class.getClassLoader(), new Class<?>[] {type}, (proxy, method, args) -> {
            String name = method.getName();
            if (name.startsWith("execute")) {
                // execute(sql), executeQuery(sql), executeUpdate(sql) of a plain statement carry their text; a prepared one was given it
                record(args != null && args.length > 0 && args[0] instanceof String text ? text : sql);
            }
            return QueryCounter.invoke(target, method, args);
        }));
    }

    private static Object invoke(Object target, Method method, Object[] args) throws Throwable {
        try {
            return method.invoke(target, args);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }
}
