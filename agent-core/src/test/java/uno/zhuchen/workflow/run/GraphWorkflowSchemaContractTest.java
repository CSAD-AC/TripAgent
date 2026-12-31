package uno.zhuchen.workflow.run;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GraphWorkflowSchemaContractTest {

    private static final String URL =
            "jdbc:h2:mem:graph-schema-contract;MODE=MySQL;DB_CLOSE_DELAY=-1";

    private static final List<String> REQUIRED_TABLES = List.of(
            "trip_plan",
            "plan_version",
            "graph_run",
            "graph_impact_preview",
            "graph_node_invocation",
            "graph_node_attempt",
            "graph_node_call",
            "graph_artifact",
            "graph_event",
            "fact_record"
    );

    @BeforeAll
    static void createSchema() throws Exception {
        try (Connection connection = DriverManager.getConnection(URL, "sa", "")) {
            ScriptUtils.executeSqlScript(
                    connection,
                    new ClassPathResource("db/dev/schema.sql")
            );
        }
    }

    @Test
    void devSchemaCreatesAllGraphWorkflowTables() {
        for (String table : REQUIRED_TABLES) {
            assertTrue(tableExists(table), "missing table: " + table);
        }
    }

    @Test
    void factRecordVersionIsUniquePerUserAndLogicalKey() throws Exception {
        try (Connection connection = DriverManager.getConnection(URL, "sa", "");
             PreparedStatement insert = connection.prepareStatement("""
                     INSERT INTO fact_record
                     (id, user_id, logical_key, version, fact_kind, scope_json, value_json,
                      source_type, source_ref, fetched_at, validity_status, confidence, created_at)
                     VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, CURRENT_TIMESTAMP, ?, ?, CURRENT_TIMESTAMP)
                     """)) {
            bindFact(insert, "f-1", "u-1", "weather:beijing", 1);
            insert.executeUpdate();

            bindFact(insert, "f-2", "u-1", "weather:beijing", 1);
            assertThrows(SQLException.class, insert::executeUpdate);
        }
    }

    @Test
    void factRecordAllowsSameLogicalKeyForDifferentUsers() throws Exception {
        try (Connection connection = DriverManager.getConnection(URL, "sa", "");
             PreparedStatement insert = connection.prepareStatement("""
                     INSERT INTO fact_record
                     (id, user_id, logical_key, version, fact_kind, scope_json, value_json,
                      source_type, source_ref, fetched_at, validity_status, confidence, created_at)
                     VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, CURRENT_TIMESTAMP, ?, ?, CURRENT_TIMESTAMP)
                     """)) {
            bindFact(insert, "f-3", "u-2", "weather:beijing", 1);
            int first = insert.executeUpdate();
            bindFact(insert, "f-4", "u-3", "weather:beijing", 1);
            int second = insert.executeUpdate();

            assertEquals(2, first + second);
        }
    }

    private static void bindFact(PreparedStatement insert, String id, String userId,
                                 String logicalKey, int version) throws SQLException {
        insert.setString(1, id);
        insert.setString(2, userId);
        insert.setString(3, logicalKey);
        insert.setInt(4, version);
        insert.setString(5, "weather");
        insert.setString(6, "{}");
        insert.setString(7, "{\"value\":1}");
        insert.setString(8, "live_tool");
        insert.setString(9, "amapWeather");
        insert.setString(10, "fresh");
        insert.setString(11, "verified");
    }

    private static boolean tableExists(String table) {
        try (Connection connection = DriverManager.getConnection(URL, "sa", "");
             Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery(
                     "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES "
                             + "WHERE TABLE_SCHEMA='PUBLIC' AND LOWER(TABLE_NAME)=LOWER('"
                             + table + "')")) {
            return rs.next() && rs.getInt(1) == 1;
        } catch (SQLException e) {
            throw new AssertionError(e);
        }
    }
}
