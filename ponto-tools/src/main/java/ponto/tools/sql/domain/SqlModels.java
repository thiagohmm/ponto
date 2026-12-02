package ponto.tools.sql.domain;

import java.util.List;
import java.util.Map;

/** Pure domain models for the local SQL client (no java.sql dependency). */
public final class SqlModels {
    private SqlModels() { }

    public record Secrets(String password, String sslKeyPassword, String sslTrustPassword,
                          String sshPassword, String sshPrivateKey, String sshPassphrase) {
        public static Secrets empty() { return new Secrets("", "", "", "", "", ""); }
    }

    public record OrderSpec(String column, String direction) { }
    public record AggregateSpec(String func, String column) { }

    public record TreeNode(String kind, String name, String schema, String type,
                           List<Map<String, Object>> columns, List<TreeNode> children) { }
}
