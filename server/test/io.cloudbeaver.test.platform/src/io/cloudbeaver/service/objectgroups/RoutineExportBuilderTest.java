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

import io.cloudbeaver.service.objectgroups.RoutineExportBuilder.ExportBundle;
import io.cloudbeaver.service.objectgroups.RoutineExportBuilder.ExportSource;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

public class RoutineExportBuilderTest {

    @Test
    public void normalizesPostgresTextAndGaussRecordWithoutDoubleSemicolon() {
        String pgRaw = "CREATE OR REPLACE FUNCTION public.f1() RETURNS void AS $function$\nBEGIN END;\n$function$\n";
        String pgOut = RoutineExportBuilder.normalizeFunctionDef(pgRaw, false);
        Assertions.assertTrue(pgOut.endsWith("$function$;\n"));
        Assertions.assertFalse(pgOut.contains(";;"));

        String gaussRaw = "(12,\"CREATE OR REPLACE FUNCTION public.f2(a \"\"int\"\") RETURNS void AS $function$\nBEGIN END;\n$function$;\n\")";
        String gaussOut = RoutineExportBuilder.normalizeFunctionDef(gaussRaw, true);
        Assertions.assertTrue(gaussOut.startsWith("CREATE OR REPLACE FUNCTION public.f2(a \"int\")"));
        Assertions.assertTrue(gaussOut.endsWith("$function$;\n"));
        Assertions.assertFalse(gaussOut.contains(";;"));
    }

    @Test
    public void sanitizesPathsSeparatesOverloadsAndIsolatesFailures() throws IOException {
        Assertions.assertEquals("_CON", RoutineExportBuilder.sanitizePathSegment("CON"));
        Assertions.assertEquals("unnamed", RoutineExportBuilder.sanitizePathSegment(".."));
        Assertions.assertEquals("a_b", RoutineExportBuilder.sanitizePathSegment("a/b"));

        String intKey = RoutineKeyResolver.buildObjectKey("", "f", "fn_price", List.of("pg_catalog.int4"));
        String numKey = RoutineKeyResolver.buildObjectKey("", "f", "fn_price", List.of("pg_catalog.numeric"));
        String badKey = RoutineKeyResolver.buildObjectKey("", "f", "fn_bad", List.of());

        List<ExportSource> sources = List.of(
            new ExportSource(intKey, "交易/定价", "f", "fn_price", "fn_price(pg_catalog.int4)", "SELECT 1;\n", null),
            new ExportSource(intKey, "交易/定价", "f", "fn_price", "fn_price(pg_catalog.int4)", "SELECT 1;\n", null),
            new ExportSource(numKey, "交易/定价", "f", "fn_price", "fn_price(pg_catalog.numeric)", "SELECT 2;\n", null),
            new ExportSource(badKey, "交易/定价", "f", "fn_bad", "fn_bad()", null, "permission\ndenied")
        );

        ExportBundle bundle = RoutineExportBuilder.buildZip(sources);
        Assertions.assertEquals(2, bundle.succeededCount());
        Assertions.assertEquals(1, bundle.failedCount());
        Assertions.assertEquals(3, bundle.manifest().size());

        Map<String, String> entries = readZip(bundle.zipBytes());
        Assertions.assertEquals(3, entries.size());
        Assertions.assertTrue(entries.containsKey("manifest.json"));
        String manifest = entries.get("manifest.json");
        Assertions.assertTrue(manifest.contains("\"FAILED\""));
        Assertions.assertTrue(manifest.contains("permission denied"));

        List<String> sqlPaths = entries.keySet().stream().filter(k -> k.endsWith(".sql")).toList();
        Assertions.assertEquals(2, sqlPaths.size());
        Assertions.assertNotEquals(sqlPaths.get(0), sqlPaths.get(1));

        String merged = RoutineExportBuilder.buildMergedSql(sources);
        Assertions.assertTrue(merged.contains("SELECT 1;"));
        Assertions.assertTrue(merged.contains("SELECT 2;"));
        Assertions.assertTrue(merged.contains("-- SKIPPED fn_bad()"));
    }

    private static Map<String, String> readZip(byte[] bytes) throws IOException {
        Map<String, String> result = new HashMap<>();
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(bytes), StandardCharsets.UTF_8)) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                result.put(entry.getName(), new String(zis.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        return result;
    }
}
