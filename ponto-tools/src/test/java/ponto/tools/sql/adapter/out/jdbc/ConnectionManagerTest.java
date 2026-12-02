package ponto.tools.sql.adapter.out.jdbc;

import ponto.tools.shared.adapter.in.web.JsonMap;
import ponto.tools.shared.adapter.in.web.SecurityGuard;
import ponto.tools.shared.adapter.in.web.TokenUtil;
import ponto.tools.shared.application.port.out.SecretStorePort;
import ponto.tools.sql.adapter.out.export.ExportService;
import ponto.tools.sql.adapter.out.ssh.SshTunnel;
import ponto.tools.sql.adapter.out.storage.SqlStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.*;

class ConnectionManagerTest {

    @TempDir Path tmp;

    @Test void oracleServiceSidTnsCustomTcpsAndRoles() {
        var svc = new HashMap<String, Object>();
        svc.put("type", "ORACLE");
        svc.put("host", "ora.local");
        svc.put("port", 1521);
        svc.put("database", "ORCLPDB1");
        svc.put("oracleConnectBy", "SERVICE");
        assertEquals("jdbc:oracle:thin:@//ora.local:1521/ORCLPDB1", ConnectionManager.jdbcUrl(svc));

        svc.put("oracleConnectBy", "SID");
        assertEquals("jdbc:oracle:thin:@ora.local:1521:ORCLPDB1", ConnectionManager.jdbcUrl(svc));

        svc.put("ssl", true);
        String tcpsSid = ConnectionManager.jdbcUrl(svc);
        assertTrue(tcpsSid.contains("PROTOCOL=TCPS") && tcpsSid.contains("SID=ORCLPDB1"), tcpsSid);

        svc.put("oracleConnectBy", "SERVICE");
        String tcpsSvc = ConnectionManager.jdbcUrl(svc);
        assertTrue(tcpsSvc.contains("PROTOCOL=TCPS") && tcpsSvc.contains("SERVICE_NAME=ORCLPDB1"), tcpsSvc);

        svc.put("oracleConnectBy", "TNS");
        svc.put("database", "PROD_ALIAS");
        assertEquals("jdbc:oracle:thin:@PROD_ALIAS", ConnectionManager.jdbcUrl(svc));

        svc.put("oracleConnectBy", "CUSTOM");
        svc.put("jdbcUrl", "jdbc:oracle:thin:@(DESCRIPTION=(ADDRESS=(PROTOCOL=TCP)(HOST=h)(PORT=1521)))");
        assertTrue(ConnectionManager.jdbcUrl(svc).startsWith("jdbc:oracle:thin:@(DESCRIPTION="));

        // Role, Wallet, TNS_ADMIN, Kerberos, DN Match
        svc.put("user", "sys");
        svc.put("oracleRole", "SYSDBA");
        svc.put("tnsAdmin", "/opt/oracle/admin");
        svc.put("sslWallet", "/opt/oracle/wallet");
        svc.put("oracleSslServerDnMatch", true);
        svc.put("oracleSslServerCertDn", "CN=ora.local");
        svc.put("connectTimeout", 20);
        svc.put("driverProperties", Map.of("defaultRowPrefetch", "200"));
        Properties props = ConnectionManager.connectionProperties(svc,
                new ConnectionManager.Secrets("secret", "walletpass", "", "", "", ""));
        assertEquals("sysdba", props.getProperty("internal_logon"));
        assertEquals("/opt/oracle/admin", props.getProperty("oracle.net.tns_admin"));
        assertEquals("/opt/oracle/wallet", props.getProperty("oracle.net.wallet_location"));
        assertEquals("walletpass", props.getProperty("oracle.net.wallet_password"));
        assertEquals("true", props.getProperty("oracle.net.ssl_server_dn_match"));
        assertEquals("CN=ora.local", props.getProperty("oracle.net.ssl_server_cert_dn"));
        assertEquals("20000", props.getProperty("oracle.net.CONNECT_TIMEOUT"));
        assertEquals("200", props.getProperty("defaultRowPrefetch"));

        // OS auth omits user/password
        var osAuth = new HashMap<String, Object>();
        osAuth.put("type", "ORACLE");
        osAuth.put("authModel", "OS");
        osAuth.put("user", "ignored");
        Properties osProps = ConnectionManager.connectionProperties(osAuth, ConnectionManager.Secrets.empty());
        assertNull(osProps.getProperty("user"));
        assertNull(osProps.getProperty("password"));

        assertEquals("SELECT 1 FROM DUAL", ConnectionManager.testQuery("ORACLE"));
        assertEquals("SELECT 1", ConnectionManager.testQuery("POSTGRESQL"));
    }

    @Test void postgresqlModesAndProperties() {
        var pg = new HashMap<String, Object>();
        pg.put("type", "POSTGRESQL");
        pg.put("host", "pg.local");
        pg.put("port", 5432);
        pg.put("database", "app");
        pg.put("user", "ana");
        pg.put("ssl", true);
        pg.put("sslMode", "verify-full");
        pg.put("currentSchema", "finance");
        pg.put("applicationName", "Ponto SQL");
        pg.put("connectTimeout", 10);
        String url = ConnectionManager.jdbcUrl(pg);
        assertTrue(url.contains("sslmode=verify-full"), url);
        assertTrue(url.contains("currentSchema=finance"), url);
        assertTrue(url.contains("ApplicationName=Ponto+SQL"), url);
        assertTrue(url.contains("connectTimeout=10"), url);

        pg.put("authModel", "PGPASS");
        Properties pgPassProps = ConnectionManager.connectionProperties(pg, ConnectionManager.Secrets.empty());
        assertEquals("ana", pgPassProps.getProperty("user"));
        assertNull(pgPassProps.getProperty("password"));

        pg.put("authModel", "KERBEROS");
        Properties krbProps = ConnectionManager.connectionProperties(pg, ConnectionManager.Secrets.empty());
        assertEquals("require", krbProps.getProperty("gssEncMode"));
    }

    @Test void mysqlModesAndProperties() {
        var my = new HashMap<String, Object>();
        my.put("type", "MYSQL");
        my.put("host", "my.local");
        my.put("port", 3306);
        my.put("database", "shop");
        my.put("user", "root");
        my.put("ssl", true);
        my.put("sslMode", "VERIFY_IDENTITY");
        my.put("allowPublicKeyRetrieval", true);
        my.put("serverTimezone", "UTC");
        my.put("zeroDateTimeBehavior", "CONVERT_TO_NULL");
        my.put("enabledTlsProtocols", "TLSv1.2,TLSv1.3");
        my.put("connectTimeout", 12);
        String url = ConnectionManager.jdbcUrl(my);
        assertTrue(url.contains("sslMode=VERIFY_IDENTITY"), url);
        assertTrue(url.contains("allowPublicKeyRetrieval=true"), url);
        assertTrue(url.contains("serverTimezone=UTC"), url);
        assertTrue(url.contains("zeroDateTimeBehavior=CONVERT_TO_NULL"), url);
        assertTrue(url.contains("enabledTLSProtocols=TLSv1.2%2CTLSv1.3"), url);
        assertTrue(url.contains("connectTimeout=12000"), url);
    }

    @Test void sqlServerInstanceEncryptAndAuthModels() {
        var ms = new HashMap<String, Object>();
        ms.put("type", "SQLSERVER");
        ms.put("host", "sql.corp");
        ms.put("port", 1433);
        ms.put("instanceName", "SQLEXPRESS");
        ms.put("database", "erp");
        ms.put("encrypt", "strict");
        ms.put("sslTrustServer", false);
        ms.put("hostNameInCertificate", "*.corp.local");
        ms.put("multiSubnetFailover", true);
        ms.put("applicationIntent", "ReadOnly");
        ms.put("connectTimeout", 25);
        String url = ConnectionManager.jdbcUrl(ms);
        assertTrue(url.contains("instanceName=SQLEXPRESS"), url);
        assertTrue(url.contains("encrypt=strict"), url);
        assertTrue(url.contains("trustServerCertificate=false"), url);
        assertTrue(url.contains("hostNameInCertificate=*.corp.local"), url);
        assertTrue(url.contains("multiSubnetFailover=true"), url);
        assertTrue(url.contains("applicationIntent=ReadOnly"), url);
        assertTrue(url.contains("loginTimeout=25"), url);

        // NTLM
        ms.put("authModel", "WINDOWS_NTLM");
        ms.put("user", "jdoe");
        ms.put("domain", "CORP");
        Properties ntlm = ConnectionManager.connectionProperties(ms, new ConnectionManager.Secrets("pw", "", "", "", "", ""));
        assertEquals("true", ntlm.getProperty("integratedSecurity"));
        assertEquals("NTLM", ntlm.getProperty("authenticationScheme"));
        assertEquals("CORP", ntlm.getProperty("domain"));

        // Kerberos
        ms.put("authModel", "KERBEROS");
        ms.put("serverSpn", "MSSQLSvc/sql.corp:1433");
        Properties krb = ConnectionManager.connectionProperties(ms, ConnectionManager.Secrets.empty());
        assertEquals("JavaKerberos", krb.getProperty("authenticationScheme"));
        assertEquals("MSSQLSvc/sql.corp:1433", krb.getProperty("serverSpn"));

        // Entra ID Password
        ms.put("authModel", "AZURE_AD_PASSWORD");
        Properties aad = ConnectionManager.connectionProperties(ms, new ConnectionManager.Secrets("pw", "", "", "", "", ""));
        assertEquals("ActiveDirectoryPassword", aad.getProperty("authentication"));
    }

    @Test void storeSupportsUrlModeTnsDriverPropsAndPreservesSecretsOnEdit() throws Exception {
        SqlStore store = new SqlStore(tmp.resolve("connections.json"));

        // Custom URL mode without host/port
        Map<String, Object> urlConn = new HashMap<>();
        urlConn.put("name", "Oracle Custom");
        urlConn.put("type", "ORACLE");
        urlConn.put("connectionMode", "URL");
        urlConn.put("jdbcUrl", "jdbc:oracle:thin:@//db:1521/FREEPDB1");
        urlConn.put("user", "system");
        urlConn.put("password", "top-secret-pw");
        urlConn.put("sshEnabled", true);
        urlConn.put("sshHost", "bastion.local");
        urlConn.put("sshPort", 22);
        urlConn.put("sshUser", "ubuntu");
        urlConn.put("sshAuthType", "PASSWORD");
        urlConn.put("sshPassword", "ssh-secret");
        urlConn.put("driverProperties", Map.of("defaultRowPrefetch", "100"));
        urlConn.put("readOnly", true);

        Map<String, Object> saved = store.upsert(urlConn);
        String id = String.valueOf(saved.get("id"));
        assertEquals("URL", saved.get("connectionMode"));
        assertEquals(true, saved.get("readOnly"));
        assertEquals(Map.of("defaultRowPrefetch", "100"), saved.get("driverProperties"));

        // Secrets must never appear in connections.json
        String jsonText = Files.readString(tmp.resolve("connections.json"));
        assertFalse(jsonText.contains("top-secret-pw"));
        assertFalse(jsonText.contains("ssh-secret"));

        // Editing without re-entering password preserves existing secrets
        Map<String, Object> edit = new HashMap<>(saved);
        edit.put("name", "Oracle Custom Edited");
        edit.put("password", "");
        store.upsert(edit);
        assertEquals("top-secret-pw", store.getPassword(id));
        assertEquals("ssh-secret", store.getSshPassword(id));

        // Oracle TNS without host/port/user (Wallet auth)
        Map<String, Object> tns = new HashMap<>();
        tns.put("name", "Oracle TNS");
        tns.put("type", "ORACLE");
        tns.put("oracleConnectBy", "TNS");
        tns.put("database", "MY_TNS_ALIAS");
        tns.put("authModel", "WALLET");
        Map<String, Object> savedTns = store.upsert(tns);
        assertEquals("MY_TNS_ALIAS", savedTns.get("database"));

        // Delete removes connection and secrets
        store.delete(id);
        assertNull(store.get(id));
        assertNull(store.getPassword(id));
        assertNull(store.getSshPassword(id));
    }

    @Test void sshTunnelValidatesRequiredFields() {
        assertThrows(IllegalArgumentException.class,
                () -> SshTunnel.open(Map.of("sshHost", "", "sshUser", "u"), "db", 5432, "p", "", ""));
        assertThrows(IllegalArgumentException.class,
                () -> SshTunnel.open(Map.of("sshHost", "bastion", "sshUser", ""), "db", 5432, "p", "", ""));
        assertThrows(IllegalArgumentException.class,
                () -> SshTunnel.open(Map.of("sshHost", "bastion", "sshUser", "u", "sshAuthType", "PUBLIC_KEY"),
                        "db", 5432, "", "", ""));
    }
}
