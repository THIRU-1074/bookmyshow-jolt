package dev.thiru.bms.adapters.db;

import in.jolt.db.Db;
import in.jolt.db.Migrations;
import java.util.List;

/**
 * Applies the classpath migrations {@code V<n>__<name>.sql} through Jolt's {@link Migrations}, once
 * each, in numeric order, each in one transaction with a checksum in {@code jolt_schema_history}.
 *
 * <p>Databases the app's own runner migrated before (local {@code data/bms.db}, the Docker {@code
 * /data} volume) keep their history in {@code schema_history}. When that table exists and Jolt has
 * no history yet, the versions it lists are adopted with {@link Migrations#baselineClasspath}:
 * recorded as applied without running their SQL. {@code schema_history} is then left alone.
 */
public final class SchemaRunner {

    /** Default classpath directory holding the application migrations. */
    public static final String DEFAULT_LOCATION = "db/migrations";

    private static final String LEGACY_HISTORY = "schema_history";
    private static final String JOLT_HISTORY = "jolt_schema_history";

    private SchemaRunner() {}

    /** Applies the application migrations; returns the versions applied by this call. */
    public static List<Integer> migrate(String jdbcUrl) {
        return migrate(jdbcUrl, DEFAULT_LOCATION);
    }

    /** Applies the migrations under {@code location}; returns the versions applied by this call. */
    public static List<Integer> migrate(String jdbcUrl, String location) {
        try (Db db = Sqlite.open(jdbcUrl)) {
            adoptLegacyHistory(db, location);
            return Migrations.runClasspath(db, location).stream()
                    .map(a -> Math.toIntExact(a.version()))
                    .toList();
        }
    }

    private static void adoptLegacyHistory(Db db, String location) {
        if (!tableExists(db, LEGACY_HISTORY) || tableExists(db, JOLT_HISTORY)) {
            return;
        }
        int last =
                db.queryOne("SELECT max(version) FROM " + LEGACY_HISTORY, rs -> rs.getInt(1))
                        .orElse(0);
        Migrations.baselineClasspath(db, location, last);
    }

    private static boolean tableExists(Db db, String name) {
        return db.queryOne(
                                "SELECT count(*) FROM sqlite_master WHERE type = 'table' AND name = ?",
                                rs -> rs.getInt(1),
                                name)
                        .orElse(0)
                > 0;
    }
}
