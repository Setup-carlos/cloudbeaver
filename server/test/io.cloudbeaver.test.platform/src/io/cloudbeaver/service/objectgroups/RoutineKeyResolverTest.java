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

import org.jkiss.dbeaver.DBException;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.List;

public class RoutineKeyResolverTest {

    @Test
    public void buildObjectKeyIsCollisionFreeAndTyped() {
        String fnInt = RoutineKeyResolver.buildObjectKey("", "f", "fn_price", List.of("pg_catalog.int4"));
        String fnNum = RoutineKeyResolver.buildObjectKey("", "f", "fn_price", List.of("pg_catalog.numeric"));
        String procInt = RoutineKeyResolver.buildObjectKey("", "p", "fn_price", List.of("pg_catalog.int4"));
        String pkgFn = RoutineKeyResolver.buildObjectKey("pkg_sales", "f", "fn_price", List.of("pg_catalog.int4"));
        String pkgColon = RoutineKeyResolver.buildObjectKey("a:b", "f", "c", List.of());
        String nameColon = RoutineKeyResolver.buildObjectKey("a", "f", "b:c", List.of());

        Assertions.assertNotEquals(fnInt, fnNum);
        Assertions.assertNotEquals(fnInt, procInt);
        Assertions.assertNotEquals(fnInt, pkgFn);
        Assertions.assertNotEquals(pkgColon, nameColon);
        Assertions.assertEquals(fnInt, RoutineKeyResolver.buildObjectKey("", "f", "fn_price", List.of("pg_catalog.int4")));
    }

    @Test
    public void buildObjectKeyPreservesQuotedCaseAndCustomSchema() {
        String lower = RoutineKeyResolver.buildObjectKey("", "f", "calc", List.of("app.my_type"));
        String upper = RoutineKeyResolver.buildObjectKey("", "f", "calc", List.of("app.My_Type"));
        String otherSchema = RoutineKeyResolver.buildObjectKey("", "f", "calc", List.of("other.my_type"));

        Assertions.assertNotEquals(lower, upper);
        Assertions.assertNotEquals(lower, otherSchema);
    }

    @Test
    public void formatDisplaySignatureFormatsArgs() {
        Assertions.assertEquals("fn_none()", RoutineKeyResolver.formatDisplaySignature("fn_none", List.of()));
        Assertions.assertEquals(
            "fn_price(pg_catalog.int4, app.amount)",
            RoutineKeyResolver.formatDisplaySignature("fn_price", List.of("pg_catalog.int4", "app.amount"))
        );
    }

    @Test
    public void parseOidVectorHandlesEmptyAndRejectsInvalidTokens() throws DBException {
        Assertions.assertEquals(List.of(), RoutineKeyResolver.parseOidVector(null));
        Assertions.assertEquals(List.of(), RoutineKeyResolver.parseOidVector(""));
        Assertions.assertEquals(List.of(), RoutineKeyResolver.parseOidVector("   "));
        Assertions.assertEquals(List.of(23L, 1700L, 1043L), RoutineKeyResolver.parseOidVector(" 23  1700\t1043 "));
        Assertions.assertThrows(DBException.class, () -> RoutineKeyResolver.parseOidVector("23 not_an_oid"));
    }
}
