package ponto.adapter.out.persistence;

import ponto.application.port.out.CompanyRepository;

import ponto.domain.exception.Bad;
import ponto.domain.exception.Problema;

import ponto.domain.model.company.Company;
import ponto.domain.model.timesheet.BankPeriod;
import ponto.domain.model.timesheet.TimesheetRules;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Workplaces in the same PostgreSQL database. Shares Service's lock: the JDBC
 * connection is not thread-safe.
 */
public final class CompaniesStore implements CompanyRepository {

    /** Shared across company-scoped views of the same Db; always accessed under lock. */
    public static final class Cache {
        List<Company> list;
        Map<Integer, Company> byId;
        void clear() { list = null; byId = null; }
    }

    private static final String COLS = "id, name, off, daily, crea, bank_period, tolerance";

    private final Db db;
    private final Object lock;
    private final Cache cache;

    public CompaniesStore(Db db, Object lock) { this(db, lock, new Cache()); }

    public CompaniesStore(Db db, Object lock, Cache cache) {
        this.db = db;
        this.lock = lock;
        this.cache = cache == null ? new Cache() : cache;
    }

    public Cache cache() { return cache; }

    public List<Company> list() {
        return db.transaction(() -> { return listLocked(); });
    }

    public Company byId(int id) {
        return db.transaction(() -> { return must(id); });
    }

    public Company active() {
        return db.transaction(() -> { return must(db.company()); });
    }

    public Company create(String name, String off, String daily, String bankPeriod, String tolerance) {
        return db.transaction(() -> {
            String n = trimName(name);
            String o = nzOff(off);
            String d = nzDaily(daily);
            String p = nzBankPeriod(bankPeriod);
            String t = nzTolerance(tolerance);
            int id = insert("INSERT INTO company(name, off, daily, bank_period, tolerance) VALUES(?,?,?,?,?)", n, o, d, p, t);
            Migrations.seedKanbanColumns(db, id);
            cache.clear();
            return must(id);
        });
    }

    public Company update(int id, String name, String off, String daily, String bankPeriod, String tolerance) {
        return db.transaction(() -> {
            Company cur = must(id);
            String n = name == null ? cur.name() : trimName(name);
            String o = off == null ? cur.off() : nzOff(off);
            String d = daily == null ? cur.daily() : nzDaily(daily);
            String p = bankPeriod == null ? cur.bankPeriod() : nzBankPeriod(bankPeriod);
            String t = tolerance == null ? cur.tolerance() : nzTolerance(tolerance);
            write("UPDATE company SET name=?, off=?, daily=?, bank_period=?, tolerance=? WHERE id=?", n, o, d, p, t, id);
            cache.clear();
            return must(id);
        });
    }

    public void activate(int id) {
        if (db.scoped()) throw new Bad("a seleção web pertence à aba");
        db.transaction(() -> {
            must(id);
            db.setCfg("company", String.valueOf(id));
        });
    }

    public void delete(int id) {
        db.transaction(() -> {
            List<Company> all = listLocked();
            if (all.size() <= 1) throw new Bad("última empresa");
            must(id);
            if (countTable("ponto", id) > 0 || countTable("note", id) > 0 || countTable("kanban_card", id) > 0
                    || countTable("vault_item", id) > 0 || countTable("support_ticket", id) > 0)
                throw new Bad("empresa com dados");
            // HTTP client collections hold user-created requests: they are data,
            // not derived content, so they block deletion like notes do.
            if (countTable("http_client_collection", id) > 0)
                throw new Bad("empresa com coleções HTTP");
            write("DELETE FROM kanban_column WHERE company_id=?", id);
            write("DELETE FROM folder WHERE company_id=?", id);
            write("DELETE FROM tag WHERE company_id=?", id);
            write("DELETE FROM dia_flag WHERE company_id=?", id);
            // day_digest is derived content (a summary rebuilt from facts);
            // it is removed with the company so no orphaned rows remain.
            write("DELETE FROM day_digest WHERE company_id=?", id);
            write("DELETE FROM company WHERE id=?", id);
            if (db.company() == id) {
                int next = all.stream().filter(c -> c.id() != id).findFirst().orElseThrow().id();
                db.setCfg("company", String.valueOf(next));
            }
            cache.clear();
            return null;
        });
    }

    private void ensureLoaded() {
        if (cache.list != null) return;
        List<Company> loaded = List.copyOf(rows("SELECT " + COLS + " FROM company ORDER BY lower(name), id"));
        Map<Integer, Company> byId = new HashMap<>(Math.max(4, loaded.size() * 2));
        for (Company c : loaded) byId.put(c.id(), c);
        cache.list = loaded;
        cache.byId = byId;
    }

    private List<Company> listLocked() {
        ensureLoaded();
        return cache.list;
    }

    private Company must(int id) {
        ensureLoaded();
        Company hit = cache.byId.get(id);
        if (hit != null) return hit;
        // Miss: check DB once in case an external process inserted a company.
        List<Company> r = rows("SELECT " + COLS + " FROM company WHERE id = ?", id);
        if (r.isEmpty()) throw new ponto.domain.exception.NotFound("empresa " + id + " não existe");
        cache.clear();
        return r.getFirst();
    }

    private int countTable(String table, int id) {
        try (var q = prepQuery("SELECT count(*) FROM " + table + " WHERE company_id = ?")) {
            q.setInt(1, id);
            try (var rs = q.executeQuery()) { return rs.next() ? rs.getInt(1) : 0; }
        } catch (SQLException e) { throw new Problema(clean(e)); }
    }

    private static String trimName(String name) {
        String n = name == null ? "" : name.trim();
        if (n.isEmpty() || n.equals("-")) throw new Bad("nome da empresa");
        return n;
    }

    private static String nzOff(String off) {
        if (off == null || off.isBlank() || off.equals("-")) return "";
        return off.trim();
    }

    private static String nzDaily(String daily) {
        if (daily == null || daily.isBlank() || daily.equals("-")) return "";
        return TimesheetRules.dailyLabel(TimesheetRules.parseDailyMins(daily));
    }

    /** Normalizes the hours bank period; blank means the continuous bank. */
    private static String nzBankPeriod(String bankPeriod) {
        return BankPeriod.parse(bankPeriod).wire();
    }

    /** Normalizes the lateness tolerance to whole minutes; blank keeps the default. */
    private static String nzTolerance(String tolerance) {
        if (tolerance == null || tolerance.isBlank() || tolerance.equals("-")) return "";
        return String.valueOf(TimesheetRules.parseToleranceMins(tolerance));
    }

    private List<Company> rows(String sql, Object... args) {
        try (var q = prepQuery(sql)) {
            bind(q, args);
            try (var rs = q.executeQuery()) {
                List<Company> out = new ArrayList<>();
                while (rs.next()) out.add(map(rs));
                return out;
            }
        } catch (SQLException e) { throw new Problema(clean(e)); }
    }

    private int write(String sql, Object... args) {
        try (var q = prepQuery(sql)) {
            bind(q, args);
            return q.executeUpdate();
        } catch (SQLException e) { throw new Problema(clean(e)); }
    }

    private int insert(String sql, Object... args) {
        try (var q = prepInsert(sql)) {
            bind(q, args);
            q.executeUpdate();
            try (var ks = q.getGeneratedKeys()) { return ks.next() ? ks.getInt(1) : 0; }
        } catch (SQLException e) { throw new Problema(clean(e)); }
    }

    private PreparedStatement prepQuery(String sql) throws SQLException {
        return db.conn().prepareStatement(sql);
    }

    private PreparedStatement prepInsert(String sql) throws SQLException {
        return db.conn().prepareStatement(sql, Statement.RETURN_GENERATED_KEYS);
    }

    private static void bind(PreparedStatement q, Object[] args) throws SQLException {
        for (int i = 0; i < args.length; i++) {
            Object a = args[i];
            int n = i + 1;
            if (a == null) q.setNull(n, Types.INTEGER);
            else if (a instanceof Integer v) q.setInt(n, v);
            else q.setString(n, a.toString());
        }
    }

    private static Company map(ResultSet rs) throws SQLException {
        String bp = rs.getString("bank_period");
        return new Company(rs.getInt("id"), nz(rs.getString("name")), nz(rs.getString("off")),
                           nz(rs.getString("daily")), nz(rs.getString("crea")),
                           bp == null || bp.isBlank() ? BankPeriod.CONTINUOUS.wire() : bp,
                           nz(rs.getString("tolerance")));
    }

    private static String nz(String s) { return s == null ? "" : s; }

    private static String clean(SQLException e) { return Db.clean(e.getMessage()); }
}
