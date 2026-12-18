// Codex 辅助实现。仅按需运行，固定在独立 H2 内存库内，不读取应用的数据源或外部连接串。
package org.openhis.clinic;

import org.apache.ibatis.scripting.xmltags.XMLLanguageDriver;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

class ClinicQueuePerformanceIT {
    private static final String URL = "jdbc:h2:mem:queue_" + UUID.randomUUID() + ";MODE=MySQL;QUERY_CACHE_SIZE=0";
    private static final int WORKERS = 2;
    private static final int PAGE_SIZE = 20;
    private static final int PAGES = 4;
    private static final int SECONDS = 6;
    private static final int WARMUP_SECONDS = 2;
    private static final String INDEX = "ix_registration_doctor_time";

    // 使用 @Select 相同的 MyBatis 解析器，确认 JDBC 的绑定顺序。
    private static String query() {
        var source = new XMLLanguageDriver().createSqlSource(new Configuration(), ClinicQueueSql.PAGE, Map.class);
        var bound = source.getBoundSql(Map.of("doctorId", 2L, "limit", PAGE_SIZE, "offset", 0));
        assertThat(bound.getParameterMappings()).extracting(p -> p.getProperty())
                .containsExactly("doctorId", "limit", "offset");
        return bound.getSql();
    }

    @Test
    void measureOnDisposableDatabase() throws Exception {
        String sql = query();
        try (Connection db = DriverManager.getConnection(URL); Statement st = db.createStatement()) {
            String indexSql = initialize(db, st);
            System.out.printf("H2 %s, Java %s, threads=%d, warmup=%ds, duration=%ds, pageSize=%d, pages=%d%n",
                    db.getMetaData().getDatabaseProductVersion(), Runtime.version(), WORKERS, WARMUP_SECONDS,
                    SECONDS, PAGE_SIZE, PAGES);
            var expected = snapshot(db, sql);
            String before = explain(db, sql);
            assertThat(before).doesNotContain(INDEX.toUpperCase(Locale.ROOT));
            run("baseline", sql, expected);
            st.execute(indexSql);
            var optimized = snapshot(db, sql);
            assertThat(optimized).isEqualTo(expected);
            String after = explain(db, sql);
            assertThat(after).contains(INDEX.toUpperCase(Locale.ROOT));
            run("indexed", sql, expected);
            System.out.println("Both doctors: 20003 rows × 9 columns identical. Page boundaries and no-access query verified.");
        }
    }

    private static String initialize(Connection db, Statement st) throws Exception {
        String schema = new ClassPathResource("db/schema.sql").getContentAsString(StandardCharsets.UTF_8);
        var definition = Pattern.compile("(?im)^CREATE INDEX " + INDEX + " ON registration\\([^;]+\\);").matcher(schema);
        assertThat(definition.find()).isTrue();
        String indexSql = definition.group();
        ScriptUtils.executeSqlScript(db, new ByteArrayResource(definition.replaceFirst("").getBytes(StandardCharsets.UTF_8)));
        ScriptUtils.executeSqlScript(db, new ClassPathResource("db/data.sql"));

        // 每人多次挂号，每日两位医生各 50 次，时间按批次重复以验证同秒顺序。
        assertThat(st.executeUpdate("""
                INSERT INTO patient(id, chart_no, patient_name, identity_no, phone, gender)
                SELECT 1000+X, CONCAT('C',X), CONCAT('教学患者',X), CONCAT('SIM-',X), CONCAT('TEL-',X), '女'
                FROM SYSTEM_RANGE(1,4000)
                """)).isEqualTo(4000);
        assertThat(st.executeUpdate("""
                INSERT INTO registration(id, patient_id, doctor_id, schedule_id, settlement_id,
                                         visit_date, booklet, fee, status, created_at)
                SELECT 1000+X, 1001+MOD(X*7+FLOOR(X/4001.0),4000), 2+MOD(X,2), 1+2*MOD(X,2), 1,
                       DATEADD('DAY',FLOOR((X-1)/100.0),DATE '2025-01-01'), FALSE, 10.00+15.00*MOD(X,2),
                       CASE MOD(FLOOR(X/2.0),4) WHEN 0 THEN 'WAITING' WHEN 1 THEN 'ACTIVE'
                         WHEN 2 THEN 'CANCELLED' ELSE 'FINISHED' END,
                       DATEADD('MINUTE',FLOOR(MOD(X-1,100)/8.0),
                         DATEADD('DAY',FLOOR((X-1)/100.0),TIMESTAMP '2025-01-01 08:00:00'))
                FROM SYSTEM_RANGE(1,20000)
                """)).isEqualTo(20000);
        st.execute("ANALYZE");
        return indexSql;
    }

    private record Row(long id, long patientId, String chartNo, String patientName,
                       long doctorId, String doctorName, String status, LocalDateTime createdAt, BigDecimal fee) {}

    private static void bind(PreparedStatement ps, long doctor, int size, int offset) throws SQLException {
        ps.setLong(1, doctor);
        ps.setInt(2, size);
        ps.setInt(3, offset);
    }

    private static List<Row> read(PreparedStatement ps, int doctor, int size, int offset) throws SQLException {
        bind(ps, doctor, size, offset);
        var rows = new ArrayList<Row>(size);
        try (ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                rows.add(new Row(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4),
                        rs.getLong(5), rs.getString(6), rs.getString(7),
                        rs.getObject(8, LocalDateTime.class), rs.getBigDecimal(9)));
            }
        }
        return rows;
    }

    private static Map<Integer,List<Row>> snapshot(Connection db, String sql) throws SQLException {
        var result = new HashMap<Integer,List<Row>>();
        try (PreparedStatement ps = db.prepareStatement(sql)) {
            for (int doctor : List.of(2, 3)) {
                var rows = read(ps, doctor, 20010, 0);
                assertThat(rows).hasSize(doctor == 2 ? 10001 : 10002);
                assertThat(rows).extracting(Row::doctorId).containsOnly((long) doctor);
                assertThat(rows).extracting(Row::status).contains("CANCELLED", "WAITING", "ACTIVE", "FINISHED");
                assertThat(rows).extracting(Row::id).doesNotHaveDuplicates();
                assertThat(rows).isSortedAccordingTo(Comparator.comparing(Row::createdAt).thenComparing(Row::id).reversed());
                for (int offset : List.of(0, 20, 40, 60, 10000, rows.size())) {
                    assertThat(read(ps, doctor, PAGE_SIZE, offset))
                            .isEqualTo(rows.subList(offset, Math.min(offset + PAGE_SIZE, rows.size())));
                }
                result.put(doctor, rows);
            }
            assertThat(read(ps, 999, PAGE_SIZE, 0)).isEmpty();
        }
        return result;
    }

    private static String explain(Connection db, String sql) throws SQLException {
        try (PreparedStatement ps = db.prepareStatement("EXPLAIN ANALYZE " + sql)) {
            bind(ps, 2, PAGE_SIZE, 0);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                String plan = rs.getString(1);
                System.out.println(plan);
                return plan;
            }
        }
    }

    private record Samples(List<Long> nanos, long failures) {}

    private static Samples worker(int doctor, String sql, List<Row> expected, CyclicBarrier start, AtomicLong epoch)
            throws Exception {
        try (Connection db = DriverManager.getConnection(URL); PreparedStatement ps = db.prepareStatement(sql)) {
            var samples = new ArrayList<Long>();
            long errors = 0;
            long warmupEnd = System.nanoTime() + TimeUnit.SECONDS.toNanos(WARMUP_SECONDS);
            int page = 0;
            while (System.nanoTime() < warmupEnd) {
                read(ps, doctor, PAGE_SIZE, page++ % PAGES * PAGE_SIZE);
            }
            start.await(20, TimeUnit.SECONDS);
            long end = epoch.get() + TimeUnit.SECONDS.toNanos(SECONDS);
            page = 0;
            while (System.nanoTime() < end) {
                int offset = page++ % PAGES * PAGE_SIZE;
                long begin = System.nanoTime();
                try {
                    List<Row> rows = read(ps, doctor, PAGE_SIZE, offset);
                    long complete = System.nanoTime();
                    if (complete > end) break;
                    if (!rows.equals(expected.subList(offset, offset + PAGE_SIZE))) errors++;
                    else samples.add(complete - begin);
                } catch (SQLException failure) {
                    if (++errors >= 10) throw failure;
                }
            }
            return new Samples(samples, errors);
        }
    }

    private static void run(String name, String sql, Map<Integer,List<Row>> expected) throws Exception {
        var pool = Executors.newFixedThreadPool(WORKERS);
        var epoch = new AtomicLong();
        var barrier = new CyclicBarrier(WORKERS, () -> epoch.set(System.nanoTime()));
        var calls = new ArrayList<Future<Samples>>();
        try {
            for (int id : List.of(2, 3)) {
                calls.add(pool.submit(() -> worker(id, sql, expected.get(id), barrier, epoch)));
            }
            long failed = 0;
            List<Long> times = new ArrayList<>();
            for (var task : calls) {
                var samples = task.get(45, TimeUnit.SECONDS);
                times.addAll(samples.nanos());
                failed += samples.failures();
            }
            assertThat(times).isNotEmpty();
            long[] sorted = times.stream().mapToLong(Long::longValue).sorted().toArray();
            double meanMs = Arrays.stream(sorted).average().orElseThrow() / 1_000_000;
            double p95Ms = sorted[(int) Math.ceil(0.95 * sorted.length) - 1] / 1_000_000.0;
            System.out.printf(Locale.ROOT,
                    "%s successes=%d failures=%d meanMs=%.4f p95Ms=%.4f qps=%.2f errorPct=%.4f%n",
                    name, sorted.length, failed, meanMs, p95Ms, sorted.length / (double) SECONDS,
                    failed * 100.0 / (failed + sorted.length));
            assertThat(failed).isZero();
        } finally {
            pool.shutdownNow();
        }
    }
}
