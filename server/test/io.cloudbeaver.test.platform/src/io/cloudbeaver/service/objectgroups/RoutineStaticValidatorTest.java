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

import io.cloudbeaver.service.objectgroups.RoutineStaticValidator.Status;
import io.cloudbeaver.service.objectgroups.RoutineStaticValidator.ValidationResult;
import io.cloudbeaver.service.objectgroups.RoutineStaticValidator.ValidationSummary;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.List;

public class RoutineStaticValidatorTest {

    @Test
    public void passesValidPlpgsqlAndIgnoresKeywordsInStringsAndComments() {
        String ddl = """
            CREATE OR REPLACE FUNCTION public.fn_ok(x integer)
            RETURNS integer AS $function$
            BEGIN
                -- BEGIN IF unclosed in comment
                IF x > 0 THEN
                    RETURN 1;
                END IF;
                PERFORM 'BEGIN LOOP unclosed in string';
                RETURN 0;
            END;
            $function$;
            """;

        ValidationResult result = RoutineStaticValidator.validate("k1", "plpgsql", ddl, null);
        Assertions.assertEquals(Status.PASSED, result.status());
        Assertions.assertEquals(RoutineStaticValidator.CHECK_LEVEL, result.checkLevel());
    }

    @Test
    public void detectsLexicalAndStructuralErrorsWithPositions() {
        String unclosedDollar = "CREATE FUNCTION public.f1() RETURNS void AS $fn$\nBEGIN NULL; END;";
        Assertions.assertEquals(
            Status.FAILED,
            RoutineStaticValidator.validate("k1", "plpgsql", unclosedDollar, null).status()
        );

        String unclosedIf = """
            CREATE FUNCTION public.f2(x integer) RETURNS void AS $$
            BEGIN
                IF x > 0 THEN
                    NULL;
            END;
            $$;
            """;
        ValidationResult badIf = RoutineStaticValidator.validate("k2", "plpgsql", unclosedIf, null);
        Assertions.assertEquals(Status.FAILED, badIf.status());
        Assertions.assertNotNull(badIf.line());

        String badParen = "CREATE FUNCTION public.f3(x integer RETURNS void AS $$ SELECT 1; $$;";
        Assertions.assertEquals(
            Status.FAILED,
            RoutineStaticValidator.validate("k3", "sql", badParen, null).status()
        );
    }

    @Test
    public void flagsDynamicSqlUnsupportedLanguageWarningAndSkipped() {
        String dynamicSql = """
            CREATE FUNCTION public.f_dyn(tbl text) RETURNS void AS $$
            BEGIN
                EXECUTE 'SELECT * FROM ' || tbl;
            END;
            $$;
            """;
        ValidationResult dyn = RoutineStaticValidator.validate("k1", "plpgsql", dynamicSql, null);
        Assertions.assertEquals(Status.UNVERIFIABLE, dyn.status());

        ValidationResult py = RoutineStaticValidator.validate("k2", "plpython3u", "CREATE FUNCTION f() RETURNS void AS $$ pass $$;", null);
        Assertions.assertEquals(Status.UNVERIFIABLE, py.status());

        ValidationResult doubleSemi = RoutineStaticValidator.validate(
            "k3",
            "sql",
            "CREATE FUNCTION f() RETURNS integer AS $$ SELECT 1; $$;;\n",
            null
        );
        Assertions.assertEquals(Status.WARNING, doubleSemi.status());

        ValidationResult empty = RoutineStaticValidator.validate("k4", "plpgsql", "", null);
        Assertions.assertEquals(Status.SKIPPED, empty.status());

        ValidationSummary summary = RoutineStaticValidator.summarize(List.of(dyn, py, doubleSemi, empty));
        Assertions.assertEquals(0, summary.passedCount());
        Assertions.assertEquals(0, summary.failedCount());
        Assertions.assertEquals(1, summary.warningCount());
        Assertions.assertEquals(1, summary.skippedCount());
        Assertions.assertEquals(2, summary.unverifiableCount());
    }
}
