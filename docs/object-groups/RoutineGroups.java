/* CloudBeaver fork · REQ-004 isolated storage experiment · Apache-2.0 */
import java.nio.file.*;
import java.sql.*;
import java.util.*;

class RoutineGroups {
    // Synthetic server-side inputs. Never accept scope or visibility from the client.
    record Session(String user, String project, String connection, String database,
                   String schema, Set<String> visible) {}

    static String key(String... parts) {
        var result = new StringBuilder();
        for (String part : parts) result.append(part.length()).append(':').append(part);
        return result.toString();
    }

    static String scope(Session s) {
        return key(s.user, s.project, s.connection, s.database, s.schema);
    }

    static void move(Connection db, Session s, int expected, String group, String... ids)
            throws SQLException {
        db.setAutoCommit(false);
        try (var lock = db.prepareStatement("UPDATE scopes SET rev=rev+1 WHERE sid=? AND rev=?");
             var put = db.prepareStatement("MERGE INTO members KEY(sid,routine) VALUES(?,?,?)")) {
            lock.setString(1, scope(s));
            lock.setInt(2, expected);
            if (lock.executeUpdate() != 1) throw new ConcurrentModificationException();
            for (String id : ids) {
                if (!s.visible.contains(id)) throw new SecurityException();
                put.setString(1, scope(s));
                put.setString(2, id);
                put.setString(3, group);
                put.executeUpdate();
            }
            db.commit();
        } catch (RuntimeException | SQLException e) {
            db.rollback();
            throw e;
        } finally {
            db.setAutoCommit(true);
        }
    }

    static Map<String,String> list(Connection db, Session s) throws SQLException {
        var entries = new HashMap<String,String>();
        try (var query = db.prepareStatement("SELECT routine,grp FROM members WHERE sid=?")) {
            query.setString(1, scope(s));
            try (var rows = query.executeQuery()) {
                while (rows.next()) {
                    String id = rows.getString(1);
                    if (s.visible.contains(id)) entries.put(id, rows.getString(2));
                }
            }
        }
        return entries;
    }

    static void check(boolean ok, String name) {
        if (!ok) throw new AssertionError(name);
        System.out.println("PASS " + name);
    }

    public static void main(String[] args) throws Exception {
        Path dir = Files.createTempDirectory("routine-poc-");
        String url = "jdbc:h2:file:" + dir.resolve("test").toAbsolutePath();
        String a = key("function","price","pg_catalog","int4");
        String b = key("function","price","pg_catalog","numeric");
        String p = key("procedure","price","pg_catalog","int4");
        var all = Set.of(a,b,p);
        var s = new Session("u","pr","c","db","public",all);
        try {
            try (var db = DriverManager.getConnection(url); var sql = db.createStatement()) {
                System.out.println(db.getMetaData().getDatabaseProductVersion());
                sql.execute("CREATE TABLE scopes(sid VARCHAR PRIMARY KEY,rev INT NOT NULL)");
                sql.execute("CREATE TABLE members(sid VARCHAR REFERENCES scopes(sid),routine VARCHAR,grp VARCHAR NOT NULL,PRIMARY KEY(sid,routine))");
                try (var init = db.prepareStatement("INSERT INTO scopes VALUES(?,0)")) {
                    init.setString(1,scope(s));
                    init.executeUpdate();
                }
                move(db,s,0,"A",a);
                check(list(db,s).equals(Map.of(a,"A")), "one overload only");
                move(db,s,1,"B",b,p);
                check(list(db,s).equals(Map.of(a,"A",b,"B",p,"B")), "kind and signature");
            }
            try (var db = DriverManager.getConnection(url); var other = DriverManager.getConnection(url)) {
                check(list(db,s).equals(Map.of(a,"A",b,"B",p,"B")), "reopen file");
                for (int i=0; i<5; i++) {
                    String[] t = {"u","pr","c","db","public"};
                    t[i] += "2";
                    check(list(db,new Session(t[0],t[1],t[2],t[3],t[4],all)).isEmpty(),"scope "+i);
                }
                var limited = new Session("u","pr","c","db","public",Set.of(a));
                check(list(db,limited).equals(Map.of(a,"A")), "revoked items hidden");
                try {
                    move(db,limited,2,"C",a,b);
                    throw new AssertionError("denied write accepted");
                } catch (SecurityException expected) {
                    check(list(db,s).get(a).equals("A"),"batch rollback");
                }
                move(db,s,2,"C",a,a);
                check(list(db,s).equals(Map.of(a,"C",b,"B",p,"B")), "revision rollback and unique membership");
                try {
                    move(other,s,2,"D",a);
                    throw new AssertionError("stale write accepted");
                } catch (ConcurrentModificationException expected) {
                    check(list(other,s).get(a).equals("C"),"stale second session rejected");
                }
                var start = new java.util.concurrent.CyclicBarrier(2);
                try (var pool = java.util.concurrent.Executors.newFixedThreadPool(2)) {
                    var writers = new ArrayList<java.util.concurrent.Future<String>>();
                    for (var conn : List.of(db,other)) {
                        String target = conn == db ? "X" : "Y";
                        writers.add(pool.submit(() -> {
                            start.await(5, java.util.concurrent.TimeUnit.SECONDS);
                            try {
                                move(conn,s,3,target,a);
                                return target;
                            } catch (ConcurrentModificationException stale) {
                                return "";
                            }
                        }));
                    }
                    String winner = writers.get(0).get() + writers.get(1).get();
                    check(winner.length()==1 && list(db,s).get(a).equals(winner), "one winner under concurrent writes");
                }
            }
        } finally {
            try (var paths = Files.list(dir)) {
                for (var path : paths.toList()) Files.delete(path);
            }
            Files.delete(dir);
        }
    }
}
