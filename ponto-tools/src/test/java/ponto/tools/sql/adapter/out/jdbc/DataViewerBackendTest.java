package ponto.tools.sql.adapter.out.jdbc;

import ponto.tools.shared.adapter.in.web.JsonMap;
import ponto.tools.shared.adapter.in.web.SecurityGuard;
import ponto.tools.shared.adapter.in.web.TokenUtil;
import ponto.tools.shared.application.port.out.SecretStorePort;
import ponto.tools.sql.adapter.out.export.ExportService;
import ponto.tools.sql.adapter.out.ssh.SshTunnel;
import ponto.tools.sql.adapter.out.storage.SqlStore;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class DataViewerBackendTest {

    @Test
    void buildTableDataSqlPostgresWithWhereAndMultiOrder() {
        String sql = EditService.buildTableDataSql(
                "POSTGRESQL", "public", "orders",
                List.of("id", "status", "total"),
                List.of("id"),
                "status = 'PAID'",
                List.of(new EditService.OrderSpec("total", "DESC"), new EditService.OrderSpec("id", "ASC")),
                50, 100);
        assertEquals(
                "SELECT \"id\", \"status\", \"total\" FROM \"public\".\"orders\" WHERE status = 'PAID' ORDER BY \"total\" DESC, \"id\" ASC LIMIT 50 OFFSET 100",
                sql);
    }

    @Test
    void buildTableDataSqlSqlServerNeverDuplicatesOrderBy() {
        String withPk = EditService.buildTableDataSql(
                "SQLSERVER", "dbo", "users",
                List.of("id", "name"),
                List.of("id"),
                null, List.of(), 100, 0);
        assertEquals(
                "SELECT [id], [name] FROM [dbo].[users] ORDER BY [id] ASC OFFSET 0 ROWS FETCH NEXT 100 ROWS ONLY",
                withPk);
        // regression check: only one ORDER BY
        assertEquals(withPk.indexOf("ORDER BY"), withPk.lastIndexOf("ORDER BY"));

        String withoutPk = EditService.buildTableDataSql(
                "SQLSERVER", "dbo", "logs",
                List.of("msg"),
                List.of(),
                null, List.of(), 25, 50);
        assertEquals(
                "SELECT [msg] FROM [dbo].[logs] ORDER BY (SELECT NULL) OFFSET 50 ROWS FETCH NEXT 25 ROWS ONLY",
                withoutPk);
    }

    @Test
    void buildTableDataSqlOracleAndMysql() {
        String ora = EditService.buildTableDataSql(
                "ORACLE", "HR", "EMPLOYEES",
                List.of("EMP_ID"), List.of("EMP_ID"),
                "SALARY > 1000", List.of(), 100, 200);
        assertTrue(ora.contains("OFFSET 200 ROWS FETCH NEXT 100 ROWS ONLY"));
        assertTrue(ora.contains("WHERE SALARY > 1000"));

        String my = EditService.buildTableDataSql(
                "MYSQL", "app", "items",
                List.of("id", "sku"), List.of("id"),
                null, List.of(), 50, 0);
        assertTrue(my.startsWith("SELECT `id`, `sku` FROM `app`.`items`"));
        assertTrue(my.endsWith("LIMIT 50 OFFSET 0"));
    }

    @Test
    void buildGroupSqlSupportsAggregatesAndRejectsInvalidFunction() {
        String sql = EditService.buildGroupSql(
                "POSTGRESQL", "public", "sales",
                "active = true",
                List.of("region"),
                List.of(new EditService.AggregateSpec("COUNT", "*"), new EditService.AggregateSpec("SUM", "amount")),
                100);
        assertTrue(sql.contains("SELECT \"region\", COUNT(*) AS \"count_rows\", SUM(\"amount\") AS \"sum_amount\""));
        assertTrue(sql.contains("WHERE active = true GROUP BY \"region\""));

        assertThrows(IllegalArgumentException.class, () -> EditService.buildGroupSql(
                "POSTGRESQL", "public", "sales", null, List.of("region"),
                List.of(new EditService.AggregateSpec("DROP_TABLE", "x")), 10));
    }

    @Test
    @SuppressWarnings("unchecked")
    void batchEditDryRunGeneratesSqlPreview() throws Exception {
        EditService svc = new EditService();
        Map<String, Object> ins = new LinkedHashMap<>();
        ins.put("name", "Alice");
        ins.put("age", 30);

        Map<String, Object> upd = Map.of(
                "where", Map.of("id", 7),
                "set", Map.of("name", "Bob"));

        Map<String, Object> del = Map.of("where", Map.of("id", 9));

        Map<String, Object> res = svc.batchEdit(null, "POSTGRESQL", "public", "users",
                List.of(ins), List.of(upd), List.of(del), true);
        assertEquals(true, res.get("dryRun"));
        List<String> sqls = (List<String>) res.get("sql");
        assertEquals(3, sqls.size());
        assertTrue(sqls.get(0).startsWith("INSERT INTO \"public\".\"users\""));
        assertTrue(sqls.get(1).contains("UPDATE \"public\".\"users\" SET \"name\" = 'Bob' WHERE \"id\" = 7;"));
        assertTrue(sqls.get(2).contains("DELETE FROM \"public\".\"users\" WHERE \"id\" = 9;"));
    }

    @Test
    void exportFormatsAllWork() {
        List<String> labels = List.of("id", "name");
        Map<String, Object> r1 = new LinkedHashMap<>();
        r1.put("id", 1);
        r1.put("name", "O'Brien");
        Map<String, Object> r2 = new LinkedHashMap<>();
        r2.put("id", 2);
        r2.put("name", null);
        List<Map<String, Object>> rows = List.of(r1, r2);

        String csvSemi = ExportService.delimited(labels, rows, ";", true);
        assertTrue(csvSemi.startsWith("id;name\n1;O'Brien\n2;\n"));

        String tsv = ExportService.tsv(labels, rows, false);
        assertTrue(tsv.startsWith("1\tO'Brien\n"));

        String sql = ExportService.sqlInsert(labels, rows, "POSTGRESQL", "public", "users");
        assertTrue(sql.contains("INSERT INTO \"public\".\"users\" (\"id\", \"name\") VALUES (1, 'O''Brien');"));
        assertTrue(sql.contains("VALUES (2, NULL);"));

        String md = ExportService.markdown(labels, rows);
        assertTrue(md.contains("| id | name |"));
        assertTrue(md.contains("| 2 | *NULL* |"));

        String html = ExportService.html(labels, rows, "Users");
        assertTrue(html.contains("<table>") && html.contains("<td class=\"null\">NULL</td>"));

        String xml = ExportService.xml(labels, rows);
        assertTrue(xml.contains("<rows>") && xml.contains("<name nil=\"true\"/>"));
    }

    @Test
    void generateDdlIncludesColumnsPkFkAndIndexes() {
        Map<String, Object> c1 = Map.of("name", "id", "type", "int4", "size", 10, "scale", 0, "nullable", false);
        Map<String, Object> c2 = Map.of("name", "email", "type", "varchar", "size", 120, "scale", 0, "nullable", true);
        Map<String, Object> fk = Map.of("name", "fk_org", "fkColumn", "org_id", "pkSchema", "public", "pkTable", "orgs", "pkColumn", "id");
        Map<String, Object> idx = Map.of("name", "idx_email", "unique", true, "columns", List.of("email"));

        String ddl = SchemaBrowser.generateDdl("POSTGRESQL", "public", "users",
                List.of(c1, c2), List.of("id"), List.of(fk), List.of(idx));
        assertTrue(ddl.contains("CREATE TABLE \"public\".\"users\""));
        assertTrue(ddl.contains("\"email\" varchar(120)"));
        assertTrue(ddl.contains("PRIMARY KEY (\"id\")"));
        assertTrue(ddl.contains("FOREIGN KEY (\"org_id\") REFERENCES \"public\".\"orgs\" (\"id\")"));
        assertTrue(ddl.contains("CREATE UNIQUE INDEX \"idx_email\" ON \"public\".\"users\" (\"email\");"));
    }
}
