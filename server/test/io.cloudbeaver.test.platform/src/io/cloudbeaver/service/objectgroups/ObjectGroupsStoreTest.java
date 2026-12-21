/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2026 DBeaver Corp and others
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.cloudbeaver.service.objectgroups;

import io.cloudbeaver.service.objectgroups.db.ObjectGroupsSchemaVersionManager;
import io.cloudbeaver.service.objectgroups.db.ObjectGroupsStore;
import io.cloudbeaver.service.objectgroups.db.ObjectGroupsStore.DissolvePreview;
import io.cloudbeaver.service.objectgroups.db.ObjectGroupsStore.GroupCatalog;
import io.cloudbeaver.service.objectgroups.db.ObjectGroupsStore.MoveResult;
import io.cloudbeaver.service.objectgroups.db.ObjectGroupsStore.MutationResult;
import io.cloudbeaver.service.objectgroups.db.ObjectGroupsStore.ObjectGroupAccessException;
import io.cloudbeaver.service.objectgroups.RoutineRulesEngine.RoutineEntry;
import io.cloudbeaver.service.objectgroups.db.ObjectGroupsStore.ObjectGroupConflictException;
import io.cloudbeaver.service.objectgroups.db.ObjectGroupsStore.RuleApplyResult;
import io.cloudbeaver.service.objectgroups.db.ObjectGroupsStore.RuleMutationResult;
import io.cloudbeaver.service.objectgroups.db.ObjectGroupsStore.RulePreviewResult;
import io.cloudbeaver.service.objectgroups.db.ObjectGroupsStore.RuleRecord;
import io.cloudbeaver.service.objectgroups.db.ObjectGroupsStore.SaveGroupRequest;
import io.cloudbeaver.service.objectgroups.db.ObjectGroupsStore.SaveRuleRequest;
import io.cloudbeaver.service.objectgroups.db.ObjectGroupsStore.ScopeKey;
import org.jkiss.dbeaver.DBException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

public class ObjectGroupsStoreTest {

    private static final String PREFIX = "T_";
    private static final String FN_INT = RoutineKeyResolver.buildObjectKey("", "f", "fn_price", List.of("pg_catalog.int4"));
    private static final String FN_NUM = RoutineKeyResolver.buildObjectKey("", "f", "fn_price", List.of("pg_catalog.numeric"));
    private static final String PROC_CLOSE = RoutineKeyResolver.buildObjectKey("", "p", "sp_close", List.of());
    private static final Set<String> VISIBLE = Set.of(FN_INT, FN_NUM, PROC_CLOSE);

    private Path tempDir;
    private String jdbcUrl;
    private ObjectGroupsStore store;

    @BeforeEach
    public void setUp() throws Exception {
        tempDir = Files.createTempDirectory("cb-objgrp-test-");
        jdbcUrl = "jdbc:h2:" + tempDir.resolve("store").toAbsolutePath();
        try (Connection c = openPrefixedConnection(); Statement st = c.createStatement()) {
            st.execute("CREATE TABLE T_CB_SCHEMA_INFO (MODULE_ID VARCHAR(10) NOT NULL, VERSION INTEGER NOT NULL, UPDATE_TIME TIMESTAMP NOT NULL)");
            st.execute("INSERT INTO T_CB_SCHEMA_INFO VALUES ('CB_CE', 34, CURRENT_TIMESTAMP)");
            st.execute("CREATE TABLE T_CB_USER (USER_ID VARCHAR(128) PRIMARY KEY, IS_ACTIVE CHAR(1) NOT NULL)");
            st.execute("INSERT INTO T_CB_USER VALUES ('u1', 'Y')");
            st.execute("INSERT INTO T_CB_USER VALUES ('u2', 'Y')");
            st.execute("INSERT INTO T_CB_USER VALUES ('u_inactive', 'N')");
            String ddl;
            try (InputStream in = ObjectGroupsSchemaVersionManager.class.getClassLoader()
                .getResourceAsStream("db/cb_objgrp_create.sql")) {
                Assertions.assertNotNull(in, "db/cb_objgrp_create.sql must be packaged in bundle");
                ddl = new String(in.readAllBytes(), StandardCharsets.UTF_8).replace("{table_prefix}", PREFIX);
            }
            for (String stmt : ddl.split(";")) {
                if (!stmt.isBlank()) {
                    st.execute(stmt);
                }
            }
        }
        store = new ObjectGroupsStore(this::openPrefixedConnection);
    }

    @AfterEach
    public void tearDown() throws Exception {
        if (tempDir != null && Files.exists(tempDir)) {
            try (Stream<Path> walk = Files.walk(tempDir)) {
                walk.sorted(Comparator.reverseOrder()).forEach(path -> path.toFile().delete());
            }
        }
    }

    @Test
    public void schemaVersionManagerNeverOverwritesCbCe() throws Exception {
        ObjectGroupsSchemaVersionManager manager = new ObjectGroupsSchemaVersionManager();
        try (Connection c = openPrefixedConnection()) {
            Assertions.assertEquals(-1, manager.getCurrentSchemaVersion(null, c, null));
            manager.updateCurrentSchemaVersion(null, c, "", ObjectGroupsSchemaVersionManager.CURRENT_VERSION);
            Assertions.assertEquals(ObjectGroupsSchemaVersionManager.CURRENT_VERSION, manager.getCurrentSchemaVersion(null, c, null));
            try (Statement st = c.createStatement();
                 ResultSet rs = st.executeQuery("SELECT VERSION FROM T_CB_SCHEMA_INFO WHERE MODULE_ID = 'CB_CE'")) {
                Assertions.assertTrue(rs.next());
                Assertions.assertEquals(34, rs.getInt(1));
            }
        }
    }

    @Test
    public void v1ToV2MigrationUpgradesMemberTableAndCreatesRuleTableIdempotently() throws Exception {
        Path v1Dir = Files.createTempDirectory("cb-objgrp-v1-");
        String v1Url = "jdbc:h2:" + v1Dir.resolve("v1").toAbsolutePath();
        try (Connection c = DriverManager.getConnection(v1Url, "sa", "");
             Statement st = c.createStatement()) {
            st.execute("CREATE TABLE T_CB_SCHEMA_INFO (MODULE_ID VARCHAR(10) NOT NULL, VERSION INTEGER NOT NULL, UPDATE_TIME TIMESTAMP NOT NULL)");
            st.execute("INSERT INTO T_CB_SCHEMA_INFO VALUES ('CB_CE', 34, CURRENT_TIMESTAMP)");
            st.execute("INSERT INTO T_CB_SCHEMA_INFO VALUES ('CB_OBJGRP', 1, CURRENT_TIMESTAMP)");
            st.execute("CREATE TABLE T_CB_USER (USER_ID VARCHAR(128) PRIMARY KEY, IS_ACTIVE CHAR(1) NOT NULL)");
            st.execute("INSERT INTO T_CB_USER VALUES ('u1', 'Y')");
            st.execute("""
                CREATE TABLE T_CB_GROUP_SCOPE (
                    SCOPE_ID VARCHAR(64) PRIMARY KEY, OWNER_ID VARCHAR(128) NOT NULL,
                    PROJECT_ID VARCHAR(128) NOT NULL, CONNECTION_ID VARCHAR(128) NOT NULL,
                    CATALOG_NAME VARCHAR(128) NOT NULL, SCHEMA_NAME VARCHAR(128) NOT NULL,
                    REVISION INTEGER DEFAULT 0 NOT NULL
                )
                """);
            st.execute("CREATE TABLE T_CB_OBJECT_GROUP (SCOPE_ID VARCHAR(64) NOT NULL, GROUP_ID VARCHAR(64) NOT NULL, PARENT_ID VARCHAR(64) NOT NULL, NAME VARCHAR(128) NOT NULL, PRIMARY KEY (SCOPE_ID, GROUP_ID))");
            st.execute("CREATE TABLE T_CB_OBJECT_GROUP_MEMBER (SCOPE_ID VARCHAR(64) NOT NULL, OBJECT_ID VARCHAR(1024) NOT NULL, GROUP_ID VARCHAR(64) NOT NULL, PRIMARY KEY (SCOPE_ID, OBJECT_ID))");
            st.execute("INSERT INTO T_CB_GROUP_SCOPE VALUES ('s1', 'u1', 'p1', 'c1', 'db', 'public', 1)");
            st.execute("INSERT INTO T_CB_OBJECT_GROUP VALUES ('s1', 'root', 'root', '/')");
            st.execute("INSERT INTO T_CB_OBJECT_GROUP VALUES ('s1', 'g1', 'root', 'legacy')");
            st.execute("INSERT INTO T_CB_OBJECT_GROUP_MEMBER VALUES ('s1', '" + FN_INT + "', 'g1')");

            String updateSql;
            try (InputStream in = ObjectGroupsSchemaVersionManager.class.getClassLoader()
                .getResourceAsStream("db/cb_objgrp_update_2.sql")) {
                Assertions.assertNotNull(in, "db/cb_objgrp_update_2.sql must be packaged in bundle");
                updateSql = new String(in.readAllBytes(), StandardCharsets.UTF_8).replace("{table_prefix}", PREFIX);
            }
            for (int run = 0; run < 2; run++) {
                for (String stmt : updateSql.split(";")) {
                    if (!stmt.isBlank()) {
                        st.execute(stmt);
                    }
                }
            }

            try (ResultSet rs = st.executeQuery("SELECT ASSIGN_TYPE, RULE_ID FROM T_CB_OBJECT_GROUP_MEMBER WHERE SCOPE_ID = 's1'")) {
                Assertions.assertTrue(rs.next());
                Assertions.assertEquals("MANUAL", rs.getString(1));
                Assertions.assertNull(rs.getString(2));
            }
            try (ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM T_CB_OBJECT_GROUP_RULE")) {
                Assertions.assertTrue(rs.next());
                Assertions.assertEquals(0, rs.getInt(1));
            }
            try (ResultSet rs = st.executeQuery("SELECT VERSION FROM T_CB_SCHEMA_INFO WHERE MODULE_ID = 'CB_CE'")) {
                Assertions.assertTrue(rs.next());
                Assertions.assertEquals(34, rs.getInt(1));
            }
        } finally {
            try (Stream<Path> walk = Files.walk(v1Dir)) {
                walk.sorted(Comparator.reverseOrder()).forEach(path -> path.toFile().delete());
            }
        }
    }

    @Test
    public void crudMoveDissolveAndCascadeWorkEndToEnd() throws Exception {
        ScopeKey u1Scope = new ScopeKey("u1", "proj", "conn", "db", "public");
        ScopeKey u2Scope = new ScopeKey("u2", "proj", "conn", "db", "public");

        MutationResult parent = store.saveGroup(
            u1Scope,
            new SaveGroupRequest(null, ObjectGroupsStore.ROOT_GROUP_ID, "交易", null, 0, List.of(FN_INT, FN_INT), 0),
            VISIBLE
        );
        MutationResult child = store.saveGroup(
            u1Scope,
            new SaveGroupRequest(null, parent.groupId(), "交易", null, 0, List.of(PROC_CLOSE), parent.revision()),
            VISIBLE
        );

        // User isolation: u2 sees nothing
        Assertions.assertTrue(store.list(u2Scope, VISIBLE).groups().isEmpty());

        // Move replaces single primary group and deduplicates
        MoveResult moved = store.moveMembers(u1Scope, child.groupId(), List.of(FN_INT, FN_INT, PROC_CLOSE), child.revision(), VISIBLE);
        Assertions.assertEquals(1, moved.movedCount());
        Assertions.assertEquals(1, moved.unchangedCount());

        // Cycle rejected
        Assertions.assertThrows(
            ObjectGroupConflictException.class,
            () -> store.saveGroup(
                u1Scope,
                new SaveGroupRequest(parent.groupId(), child.groupId(), "交易", null, 0, List.of(), moved.revision()),
                VISIBLE
            )
        );

        // Same-named child promotes cleanly when parent is dissolved
        DissolvePreview preview = store.previewDissolve(u1Scope, parent.groupId(), VISIBLE);
        Assertions.assertEquals(1, preview.directChildCount());
        Assertions.assertTrue(preview.conflictingChildNames().isEmpty());

        MutationResult dissolved = store.dissolve(u1Scope, parent.groupId(), moved.revision(), VISIBLE);
        GroupCatalog catalog = store.list(u1Scope, VISIBLE);
        Assertions.assertEquals(dissolved.revision(), catalog.revision());
        Assertions.assertEquals(1, catalog.groups().size());
        Assertions.assertEquals(ObjectGroupsStore.ROOT_GROUP_ID, catalog.groups().get(0).parentId());
        Assertions.assertEquals(2, catalog.members().size());

        // Deleting CB_USER cascades cleanly to scope, groups, and members
        try (Connection c = openPrefixedConnection(); Statement st = c.createStatement()) {
            Assertions.assertEquals(1, st.executeUpdate("DELETE FROM T_CB_USER WHERE USER_ID = 'u1'"));
            for (String table : List.of("T_CB_GROUP_SCOPE", "T_CB_OBJECT_GROUP", "T_CB_OBJECT_GROUP_MEMBER")) {
                try (ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM " + table)) {
                    Assertions.assertTrue(rs.next());
                    Assertions.assertEquals(0, rs.getInt(1), table + " should cascade delete");
                }
            }
        }
    }

    @Test
    public void rejectsUnauthorizedPartialBatchAndInactiveUser() throws Exception {
        ScopeKey u1Scope = new ScopeKey("u1", "proj", "conn", "db", "public");
        ScopeKey inactiveScope = new ScopeKey("u_inactive", "proj", "conn", "db", "public");

        Assertions.assertThrows(ObjectGroupAccessException.class, () -> store.list(inactiveScope, VISIBLE));

        Assertions.assertThrows(
            ObjectGroupAccessException.class,
            () -> store.saveGroup(
                u1Scope,
                new SaveGroupRequest(null, ObjectGroupsStore.ROOT_GROUP_ID, "orders", null, 0, List.of(FN_INT, FN_NUM), 0),
                Set.of(FN_INT)
            )
        );
        // Entire transaction rolled back: no leftover scope or group
        Assertions.assertEquals(0, store.list(u1Scope, VISIBLE).groups().size());
        Assertions.assertEquals(0, store.list(u1Scope, VISIBLE).revision());
    }

    @Test
    public void concurrentRevisionRaceAllowsExactlyOneWriter() throws Exception {
        ScopeKey scope = new ScopeKey("u1", "proj", "conn", "db", "public");
        MutationResult rootChild = store.saveGroup(
            scope,
            new SaveGroupRequest(null, ObjectGroupsStore.ROOT_GROUP_ID, "g1", null, 0, List.of(), 0),
            VISIBLE
        );
        MutationResult second = store.saveGroup(
            scope,
            new SaveGroupRequest(null, ObjectGroupsStore.ROOT_GROUP_ID, "g2", null, 0, List.of(), rootChild.revision()),
            VISIBLE
        );
        int baseRev = second.revision();

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger wins = new AtomicInteger();
        AtomicInteger conflicts = new AtomicInteger();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> f1 = pool.submit(() -> {
                ready.countDown();
                start.await();
                try {
                    store.moveMembers(scope, rootChild.groupId(), List.of(FN_INT), baseRev, VISIBLE);
                    wins.incrementAndGet();
                } catch (ObjectGroupConflictException e) {
                    conflicts.incrementAndGet();
                }
                return null;
            });
            Future<?> f2 = pool.submit(() -> {
                ready.countDown();
                start.await();
                try {
                    store.moveMembers(scope, second.groupId(), List.of(FN_INT), baseRev, VISIBLE);
                    wins.incrementAndGet();
                } catch (ObjectGroupConflictException e) {
                    conflicts.incrementAndGet();
                }
                return null;
            });
            ready.await();
            start.countDown();
            f1.get();
            f2.get();
        } finally {
            pool.shutdownNow();
        }

        Assertions.assertEquals(1, wins.get());
        Assertions.assertEquals(1, conflicts.get());
        Assertions.assertEquals(baseRev + 1, store.list(scope, VISIBLE).revision());
    }

    @Test
    public void validatesReservedNamesAndDissolveSiblingConflict() throws Exception {
        ScopeKey scope = new ScopeKey("u1", "proj", "conn", "db", "public");
        Assertions.assertThrows(
            DBException.class,
            () -> store.saveGroup(
                scope,
                new SaveGroupRequest(null, ObjectGroupsStore.ROOT_GROUP_ID, "未分组", null, 0, List.of(), 0),
                VISIBLE
            )
        );
        Assertions.assertThrows(
            DBException.class,
            () -> store.saveGroup(
                scope,
                new SaveGroupRequest(null, ObjectGroupsStore.ROOT_GROUP_ID, "a/b", null, 0, List.of(), 0),
                VISIBLE
            )
        );

        MutationResult p1 = store.saveGroup(
            scope,
            new SaveGroupRequest(null, ObjectGroupsStore.ROOT_GROUP_ID, "p1", null, 0, List.of(), 0),
            VISIBLE
        );
        MutationResult c1 = store.saveGroup(
            scope,
            new SaveGroupRequest(null, p1.groupId(), "dup", null, 0, List.of(), p1.revision()),
            VISIBLE
        );
        MutationResult topDup = store.saveGroup(
            scope,
            new SaveGroupRequest(null, ObjectGroupsStore.ROOT_GROUP_ID, "dup", null, 0, List.of(), c1.revision()),
            VISIBLE
        );

        DissolvePreview preview = store.previewDissolve(scope, p1.groupId(), VISIBLE);
        Assertions.assertEquals(List.of("dup"), preview.conflictingChildNames());
        Assertions.assertThrows(
            ObjectGroupConflictException.class,
            () -> store.dissolve(scope, p1.groupId(), topDup.revision(), VISIBLE)
        );
        Assertions.assertEquals(3, store.list(scope, VISIBLE).groups().size());
    }

    @Test
    public void ruleCrudPreviewApplyDissolveDisableAndDeleteWorkEndToEnd() throws Exception {
        ScopeKey scope = new ScopeKey("u1", "proj", "conn", "db", "public");
        String fnCust = RoutineKeyResolver.buildObjectKey("", "f", "fn_cust_get", List.of());
        String fnOrd = RoutineKeyResolver.buildObjectKey("", "f", "fn_ord_add", List.of());
        String fnExcl = RoutineKeyResolver.buildObjectKey("", "f", "fn_cust_excl", List.of());
        Set<String> allVisible = Set.of(fnCust, fnOrd, fnExcl);
        List<RoutineEntry> entries = List.of(
            new RoutineEntry(fnCust, "f", "fn_cust_get"),
            new RoutineEntry(fnOrd, "f", "fn_ord_add"),
            new RoutineEntry(fnExcl, "f", "fn_cust_excl")
        );

        MutationResult custGroup = store.saveGroup(
            scope,
            new SaveGroupRequest(null, ObjectGroupsStore.ROOT_GROUP_ID, "cust", null, 0, List.of(), 0),
            allVisible
        );
        // Explicitly ungroup fnExcl -> marks EXCLUDED so rules skip it
        MoveResult excluded = store.moveMembers(scope, ObjectGroupsStore.ROOT_GROUP_ID, List.of(fnExcl), custGroup.revision(), allVisible);

        RuleMutationResult prefixRule = store.saveRule(
            scope,
            new SaveRuleRequest(null, 10, "PREFIX", "fn_cust_", null, ObjectGroupsStore.ROOT_GROUP_ID, custGroup.groupId(), true, excluded.revision())
        );
        RuleMutationResult segRule = store.saveRule(
            scope,
            new SaveRuleRequest(null, 20, "SEGMENT", "_", 2, ObjectGroupsStore.ROOT_GROUP_ID, null, true, prefixRule.revision())
        );
        Assertions.assertEquals(2, store.listRules(scope).size());

        RulePreviewResult preview = store.previewRules(scope, entries);
        Assertions.assertEquals(1, preview.lockedCount());
        Assertions.assertEquals(1, preview.newGroups().size());
        Assertions.assertEquals("ord", preview.newGroups().get(0).name());
        Assertions.assertEquals(2, preview.assignments().size());

        RuleApplyResult applied = store.applyRules(scope, entries, segRule.revision());
        Assertions.assertEquals(1, applied.createdGroupCount());
        Assertions.assertEquals(2, applied.assignedCount());
        Assertions.assertEquals(1, applied.lockedCount());

        // Re-running is idempotent
        RulePreviewResult rerun = store.previewRules(scope, entries);
        Assertions.assertTrue(rerun.newGroups().isEmpty());
        Assertions.assertTrue(rerun.assignments().isEmpty());
        Assertions.assertEquals(2, rerun.unchangedCount());

        // Dissolving custGroup disables prefixRule targeting it
        MutationResult dissolved = store.dissolve(scope, custGroup.groupId(), applied.revision(), allVisible);
        List<RuleRecord> afterDissolve = store.listRules(scope);
        RuleRecord updatedPrefix = afterDissolve.stream().filter(r -> r.ruleId().equals(prefixRule.ruleId())).findFirst().orElseThrow();
        Assertions.assertFalse(updatedPrefix.enabled());
        Assertions.assertNull(updatedPrefix.targetGroupId());

        // Delete rule bumps revision and removes rule
        store.deleteRule(scope, segRule.ruleId(), dissolved.revision());
        Assertions.assertEquals(1, store.listRules(scope).size());
    }

    private Connection openPrefixedConnection() throws SQLException {
        Connection raw = DriverManager.getConnection(jdbcUrl, "sa", "");
        return (Connection) Proxy.newProxyInstance(
            ObjectGroupsStoreTest.class.getClassLoader(),
            new Class<?>[]{Connection.class},
            (proxy, method, args) -> {
                if (("prepareStatement".equals(method.getName()) || "prepareCall".equals(method.getName()))
                    && args != null && args.length > 0 && args[0] instanceof String sql) {
                    args = args.clone();
                    args[0] = sql.replace("{table_prefix}", PREFIX);
                }
                try {
                    return method.invoke(raw, args);
                } catch (InvocationTargetException e) {
                    throw e.getCause();
                }
            }
        );
    }
}
