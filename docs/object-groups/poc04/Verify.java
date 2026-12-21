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
import graphql.ExecutionInput;
import graphql.GraphQL;
import org.h2.tools.RunScript;
import org.jkiss.code.NotNull;

import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

final class Verify {
    private static final String A = "function:price(pg_catalog.int4)";
    private static final String B = "function:price(pg_catalog.text)";
    private static final String P = "procedure:sync(pg_catalog.date)";
    private static final GroupStore.Session OWNER = session("alice", Set.of(A, B, P));
    private static final GroupStore.Session OTHER = session("bob", Set.of(A, B, P));
    private static final GroupStore.Session LIMITED = session("alice", Set.of(B));
    private static final String LIST = "{objectGroupsList{revision groups{groupId name parentId} members{objectId groupId}}}";
    private static final Path FILE = Path.of("experiment.mv.db");
    private static final Path BACKUP = Path.of("before.mv.db");
    private final GraphQL api;

    private Verify(@NotNull String schema) {
        api = GroupStore.api(schema);
    }

    private static @NotNull GroupStore.Session session(@NotNull String user, @NotNull Set<String> visible) {
        return new GroupStore.Session(user, "project", "connection", "catalog", "public", visible);
    }

    public static void main(@NotNull String[] args) throws Exception {
        if (!Path.of("").toAbsolutePath().getFileName().toString().matches("cb-poc04-[a-f0-9-]{36}")) {
            throw new IllegalStateException("Run verify.ps1 in an isolated directory");
        }
        Path source = Path.of(args[0]);
        var test = new Verify(Files.readString(source.resolve("groups.graphqls")));
        String migration = Files.readString(source.resolve("groups.sql"));
        switch (args[1]) {
            case "seed" -> {
                String base = Files.readString(source.resolve("../../../server/bundles/io.cloudbeaver.service.security/db/cb_schema_create.sql"));
                try (var fresh = DriverManager.getConnection("jdbc:h2:mem:fresh")) {
                    script(fresh, base);
                    script(fresh, migration);
                    check(count(fresh, "SELECT COUNT(*) FROM T_CB_OBJECT_GROUP") == 0, "fresh install");
                }
                try (var db = DriverManager.getConnection("jdbc:h2:file:./experiment")) {
                    script(db, base);
                    script(db, """
                        INSERT INTO T_CB_AUTH_SUBJECT(SUBJECT_ID,SUBJECT_TYPE) VALUES ('alice','user'),('bob','user');
                        INSERT INTO T_CB_USER(USER_ID,IS_ACTIVE,CREATE_TIME)
                        SELECT SUBJECT_ID,'Y',CURRENT_TIMESTAMP FROM T_CB_AUTH_SUBJECT;
                        """);
                }
                Files.copy(FILE, BACKUP);
                try (var db = DriverManager.getConnection(GroupStore.URL)) {
                    script(db, migration);
                    script(db, """
                        INSERT INTO T_CB_GROUP_SCOPE(SCOPE_ID,OWNER_ID,PROJECT_ID,CONNECTION_ID,CATALOG_NAME,SCHEMA_NAME)
                        SELECT USER_ID,USER_ID,'project','connection','catalog','public' FROM T_CB_USER;
                        INSERT INTO T_CB_OBJECT_GROUP SELECT SCOPE_ID,'root','root','/' FROM T_CB_GROUP_SCOPE;
                        """);
                }
                test.seed();
            }
            case "reopen" -> {
                try (var db = DriverManager.getConnection(GroupStore.URL)) {
                    script(db, migration);
                    check(count(db, "SELECT COUNT(*) FROM T_CB_USER") == 2, "existing users");
                }
                test.reopen(Files.readAllLines(Path.of("ids")));
            }
            case "rollback" -> {
                // Restore into a separate file, never replace the upgraded database.
                Files.copy(BACKUP, Path.of("restored.mv.db"));
                try (var db = DriverManager.getConnection("jdbc:h2:file:./restored;IFEXISTS=TRUE")) {
                    check(count(db, "SELECT COUNT(*) FROM T_CB_USER") == 2, "restore users");
                    check(count(db, "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_NAME='T_CB_OBJECT_GROUP'") == 0,
                        "restore baseline schema");
                }
            }
            default -> throw new AssertionError("Unknown phase");
        }
    }

    private void seed() throws Exception {
        var anonymous = api.execute(LIST);
        check(!anonymous.getErrors().isEmpty() && anonymous.getData() == null, "anonymous access denied");
        String top = create("root", "交易", 0, List.of());
        String middle = create(top, "清算", 1, List.of(A, P));
        String leaf = create(middle, "日终", 2, List.of(B));
        String duplicate = create(top, "日终", 3, List.of());
        rename(top, "交易中心", 4);
        Files.write(Path.of("ids"), List.of(top, middle, leaf, duplicate));
    }

    private void reopen(@NotNull List<String> ids) throws Exception {
        String top = ids.get(0);
        String middle = ids.get(1);
        String leaf = ids.get(2);
        String duplicate = ids.get(3);
        var saved = list(OWNER);
        check(saved.get("revision").equals(5), "persist revision");
        check(saved.get("groups") instanceof List<?> groups && groups.size() == 4
            && groups.contains(Map.of("groupId", top, "parentId", "root", "name", "交易中心"))
            && groups.contains(Map.of("groupId", leaf, "parentId", middle, "name", "日终")), "persist hierarchy");
        check(saved.get("members").equals(List.of(member(A, middle), member(B, leaf), member(P, middle))), "persist overloads");
        check(list(OTHER).equals(Map.of("revision", 0, "groups", List.of(), "members", List.of())), "separate owners");
        check(list(LIMITED).get("members").equals(List.of(member(B, leaf))), "revoked members hidden");
        denied(OTHER, "objectGroupsRename(groupId:\"" + top + "\", name:\"bad\", revision:0)", "Unknown group");
        denied(OWNER, "objectGroupsRename(groupId:\"root\", name:\"bad\", revision:5)", "Invalid group");
        denied(OWNER, "objectGroupsRename(groupId:\"" + duplicate + "\", name:\"清算\", revision:5)", "23505");
        denied(OWNER, "objectGroupsCreate(parentId:\"missing\",name:\"orphan\",revision:5)", "23506");
        denied(LIMITED, "objectGroupsCreate(parentId:\"root\",name:\"partial\",objectIds:[\"" + B + "\",\"" + A + "\"],revision:5)", "Object denied");
        denied(OWNER, dissolve(middle, 5), "23505");
        check(saved.equals(list(OWNER)), "promotion conflict and batch rollback");
        rename(duplicate, "月末", 5);
        denied(OWNER, dissolve(middle, 5), "Revision conflict");
        denied(LIMITED, dissolve(middle, 6), "Object denied");
        mutate(OWNER, dissolve(middle, 6));
        var after = list(OWNER);
        check(after.get("groups") instanceof List<?> groups && groups.size() == 3
            && groups.contains(Map.of("groupId", leaf, "parentId", top, "name", "日终")), "promote child");
        check(after.get("members").equals(List.of(member(A, top), member(B, leaf), member(P, top))), "promote members");
        mutate(OWNER, dissolve(top, 7));
        check(list(OWNER).get("members").equals(List.of(member(B, leaf))), "top-level ungroup");
        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var tasks = List.of(leaf, duplicate).stream().map(target -> pool.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                String request = "mutation {objectGroupsMoveMembers(groupId:\"" + target + "\",objectIds:[\"" + A + "\",\"" + A + "\"],revision:8)}";
                var result = execute(OWNER, request);
                if (!result.getErrors().isEmpty()) {
                    check(result.getErrors().getFirst().getMessage().contains("Revision conflict"), "expected revision error");
                    return "";
                }
                return target;
            })).toList();
            String winner = tasks.get(0).get() + tasks.get(1).get();
            var finalState = list(OWNER);
            check(ids.contains(winner) && finalState.get("revision").equals(9)
                && finalState.get("members").equals(List.of(member(A, winner), member(B, leaf))), "one writer and unique assignment");
        }
        String parent = create("root", "same", 9, List.of());
        String child = create(parent, "same", 10, List.of());
        mutate(OWNER, dissolve(parent, 11));
        check(list(OWNER).get("groups") instanceof List<?> promoted
            && promoted.contains(Map.of("groupId", child, "parentId", "root", "name", "same")), "release old name");
    }

    private static @NotNull Map<String, String> member(@NotNull String object, @NotNull String group) {
        return Map.of("objectId", object, "groupId", group);
    }

    private static @NotNull String dissolve(@NotNull String id, int revision) {
        return "objectGroupsDissolve(groupId:\"" + id + "\",revision:" + revision + ")";
    }

    private @NotNull String create(@NotNull String parent, @NotNull String name, int revision, @NotNull List<String> objects) {
        var request = ExecutionInput.newExecutionInput("""
            mutation($parentId:ID!, $name:String!, $revision:Int!, $objectIds:[ID!]!) {
              objectGroupsCreate(parentId:$parentId,name:$name,revision:$revision,objectIds:$objectIds)
            }
            """).variables(Map.of("parentId", parent, "name", name, "revision", revision, "objectIds", objects))
            .graphQLContext(Map.of("session", OWNER)).build();
        var result = api.execute(request);
        check(result.getErrors().isEmpty(), result.getErrors().toString());
        return result.<Map<String, String>>getData().get("objectGroupsCreate");
    }

    private void rename(@NotNull String id, @NotNull String name, int revision) {
        mutate(OWNER, "objectGroupsRename(groupId:\"" + id + "\",name:\"" + name + "\",revision:" + revision + ")");
    }

    private @NotNull graphql.ExecutionResult execute(@NotNull GroupStore.Session session, @NotNull String query) {
        return api.execute(ExecutionInput.newExecutionInput(query).graphQLContext(Map.of("session", session)).build());
    }

    private @NotNull Map<String, Object> list(@NotNull GroupStore.Session session) {
        var result = execute(session, LIST);
        check(result.getErrors().isEmpty(), result.getErrors().toString());
        return result.<Map<String, Map<String, Object>>>getData().get("objectGroupsList");
    }

    private void mutate(@NotNull GroupStore.Session session, @NotNull String operation) {
        var result = execute(session, "mutation {" + operation + "}");
        check(result.getErrors().isEmpty(), result.getErrors().toString());
    }

    private void denied(@NotNull GroupStore.Session session, @NotNull String operation, @NotNull String expected) {
        var before = list(OWNER);
        var actorBefore = list(session);
        var result = execute(session, "mutation {" + operation + "}");
        check(result.getErrors().size() == 1 && result.getData() == null
            && result.getErrors().getFirst().getErrorType() == graphql.ErrorType.DataFetchingException
            && result.getErrors().getFirst().getMessage().contains(expected), "rejected: " + operation + " " + result.getErrors());
        check(before.equals(list(OWNER)) && actorBefore.equals(list(session)), "rollback: " + operation);
    }

    private static void script(@NotNull Connection db, @NotNull String sql) throws Exception {
        RunScript.execute(db, new StringReader(sql.replace("{table_prefix}", "T_")));
    }

    private static int count(@NotNull Connection db, @NotNull String sql) throws Exception {
        try (var statement = db.createStatement(); var rows = statement.executeQuery(sql)) {
            rows.next();
            return rows.getInt(1);
        }
    }

    private static void check(boolean condition, @NotNull String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
