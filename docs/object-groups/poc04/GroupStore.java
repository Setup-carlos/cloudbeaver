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
import graphql.GraphQL;
import graphql.schema.DataFetchingEnvironment;
import graphql.schema.idl.RuntimeWiring;
import graphql.schema.idl.SchemaGenerator;
import graphql.schema.idl.SchemaParser;
import org.jkiss.code.NotNull;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

final class GroupStore {
    static final String ROOT = "root";
    static final String URL = "jdbc:h2:file:./experiment;IFEXISTS=TRUE";

    // Only the harness can supply this context. No scope or user fields in GraphQL.
    record Session(@NotNull String user, @NotNull String project, @NotNull String connection,
                   @NotNull String database, @NotNull String schema, @NotNull Set<String> visible) {}

    static @NotNull GraphQL api(@NotNull String schema) {
        var wiring = RuntimeWiring.newRuntimeWiring()
            .type("Query", type -> type.dataFetcher("objectGroupsList", GroupStore::execute))
            .type("Mutation", type -> type
                .dataFetcher("objectGroupsCreate", GroupStore::execute)
                .dataFetcher("objectGroupsRename", GroupStore::execute)
                .dataFetcher("objectGroupsMoveMembers", GroupStore::execute)
                .dataFetcher("objectGroupsDissolve", GroupStore::execute))
            .build();
        var types = new SchemaParser().parse(schema);
        return GraphQL.newGraphQL(new SchemaGenerator().makeExecutableSchema(types, wiring)).build();
    }

    private static @NotNull Object execute(@NotNull DataFetchingEnvironment env) throws SQLException {
        Session session = env.getGraphQlContext().get("session");
        if (session == null) {
            throw new SecurityException("Missing session");
        }
        try (var db = DriverManager.getConnection(URL)) {
            db.setAutoCommit(false);
            try {
                String scope = scope(db, session);
                Object result;
                if ("objectGroupsList".equals(env.getField().getName())) {
                    result = list(db, scope, session);
                } else {
                    Integer revision = env.getArgument("revision");
                    if (update(db, "UPDATE T_CB_GROUP_SCOPE SET REVISION=REVISION+1 WHERE SCOPE_ID=? AND REVISION=?",
                        scope, revision) != 1) {
                        throw new SQLException("Revision conflict");
                    }
                    result = mutate(db, scope, session, env);
                }
                db.commit();
                return result;
            } catch (SQLException | RuntimeException error) {
                db.rollback();
                throw error;
            }
        }
    }

    private static @NotNull String scope(@NotNull Connection db, @NotNull Session session) throws SQLException {
        try (var query = db.prepareStatement("""
            SELECT SCOPE_ID FROM T_CB_GROUP_SCOPE S JOIN T_CB_USER U ON S.OWNER_ID=U.USER_ID
            WHERE U.IS_ACTIVE='Y' AND OWNER_ID=? AND PROJECT_ID=? AND CONNECTION_ID=?
                AND CATALOG_NAME=? AND SCHEMA_NAME=?
            """)) {
            query.setString(1, session.user());
            query.setString(2, session.project());
            query.setString(3, session.connection());
            query.setString(4, session.database());
            query.setString(5, session.schema());
            try (var rows = query.executeQuery()) {
                if (!rows.next()) {
                    throw new SecurityException("Scope denied");
                }
                return rows.getString(1);
            }
        }
    }

    private static @NotNull Map<String, Object> list(
        @NotNull Connection db, @NotNull String scope, @NotNull Session session
    ) throws SQLException {
        // Serialize the revision and both sets of rows with writers for this scope.
        int revision;
        try (var query = db.prepareStatement("SELECT REVISION FROM T_CB_GROUP_SCOPE WHERE SCOPE_ID=? FOR UPDATE")) {
            query.setString(1, scope);
            try (var rows = query.executeQuery()) {
                rows.next();
                revision = rows.getInt(1);
            }
        }
        var groups = new ArrayList<Map<String, String>>();
        var members = new ArrayList<Map<String, String>>();
        try (var query = db.prepareStatement("""
            SELECT GROUP_ID, PARENT_ID, NAME FROM T_CB_OBJECT_GROUP
            WHERE SCOPE_ID=? AND GROUP_ID<>? ORDER BY NAME, GROUP_ID
            """)) {
            query.setString(1, scope);
            query.setString(2, ROOT);
            try (var rows = query.executeQuery()) {
                while (rows.next()) {
                    groups.add(Map.of("groupId", rows.getString(1), "parentId", rows.getString(2), "name", rows.getString(3)));
                }
            }
        }
        try (var query = db.prepareStatement("""
            SELECT OBJECT_ID, GROUP_ID FROM T_CB_OBJECT_GROUP_MEMBER
            WHERE SCOPE_ID=? AND GROUP_ID<>? ORDER BY OBJECT_ID
            """)) {
            query.setString(1, scope);
            query.setString(2, ROOT);
            try (var rows = query.executeQuery()) {
                while (rows.next()) {
                    if (session.visible().contains(rows.getString(1))) {
                        members.add(Map.of("objectId", rows.getString(1), "groupId", rows.getString(2)));
                    }
                }
            }
        }
        return Map.of("revision", revision, "groups", groups, "members", members);
    }

    private static @NotNull String mutate(
        @NotNull Connection db, @NotNull String scope, @NotNull Session session, @NotNull DataFetchingEnvironment env
    ) throws SQLException {
        String action = env.getField().getName();
        String id = env.getArgument("groupId");
        String name = env.<String>getArgumentOrDefault("name", "").strip();
        if (name.contains("/") || ROOT.equals(id)) {
            throw new SQLException("Invalid group");
        }
        switch (action) {
            case "objectGroupsCreate" -> {
                id = UUID.randomUUID().toString();
                String parent = env.getArgument("parentId");
                update(db, "INSERT INTO T_CB_OBJECT_GROUP VALUES (?,?,?,?)", scope, id, parent, name);
            }
            case "objectGroupsRename" -> {
                if (update(db, "UPDATE T_CB_OBJECT_GROUP SET NAME=? WHERE SCOPE_ID=? AND GROUP_ID=?", name, scope, id) != 1) {
                    throw new SQLException("Unknown group");
                }
                return id;
            }
            case "objectGroupsDissolve" -> {
                dissolve(db, scope, id, session);
                return id;
            }
            case "objectGroupsMoveMembers" -> {
                if (env.<List<String>>getArgument("objectIds").isEmpty()) {
                    throw new SQLException("Empty selection");
                }
            }
            default -> throw new SQLException("Unsupported operation");
        }
        List<String> objects = env.getArgument("objectIds");
        for (var object : new LinkedHashSet<>(objects)) {
            if (!session.visible().contains(object)) {
                throw new SecurityException("Object denied");
            }
            update(db, "MERGE INTO T_CB_OBJECT_GROUP_MEMBER KEY(SCOPE_ID, OBJECT_ID) VALUES (?,?,?)", scope, object, id);
        }
        return id;
    }

    private static void dissolve(
        @NotNull Connection db, @NotNull String scope, @NotNull String id, @NotNull Session session
    ) throws SQLException {
        String parent;
        try (var query = db.prepareStatement("""
            SELECT G.PARENT_ID, M.OBJECT_ID FROM T_CB_OBJECT_GROUP G LEFT JOIN T_CB_OBJECT_GROUP_MEMBER M
            ON G.SCOPE_ID=M.SCOPE_ID AND G.GROUP_ID=M.GROUP_ID WHERE G.SCOPE_ID=? AND G.GROUP_ID=?
            """)) {
            query.setString(1, scope);
            query.setString(2, id);
            try (var rows = query.executeQuery()) {
                if (!rows.next()) {
                    throw new SQLException("Unknown group");
                }
                parent = rows.getString(1);
                do {
                    String object = rows.getString(2);
                    if (object != null && !session.visible().contains(object)) {
                        throw new SecurityException("Object denied");
                    }
                } while (rows.next());
            }
        }
        // Release the outgoing name before promotion. Slash is forbidden for user names.
        update(db, "UPDATE T_CB_OBJECT_GROUP SET NAME=? WHERE SCOPE_ID=? AND GROUP_ID=?", "/" + id, scope, id);
        // A uniqueness failure during promotion must also undo the member move and revision.
        update(db, "UPDATE T_CB_OBJECT_GROUP_MEMBER SET GROUP_ID=? WHERE SCOPE_ID=? AND GROUP_ID=?", parent, scope, id);
        update(db, "UPDATE T_CB_OBJECT_GROUP SET PARENT_ID=? WHERE SCOPE_ID=? AND PARENT_ID=?", parent, scope, id);
        update(db, "DELETE FROM T_CB_OBJECT_GROUP WHERE SCOPE_ID=? AND GROUP_ID=?", scope, id);
    }

    private static int update(@NotNull Connection db, @NotNull String sql, @NotNull Object... values) throws SQLException {
        try (var statement = db.prepareStatement(sql)) {
            for (int index = 0; index < values.length; index++) {
                statement.setObject(index + 1, values[index]);
            }
            return statement.executeUpdate();
        }
    }
}
