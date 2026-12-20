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
package io.cloudbeaver.test.platform;

import io.cloudbeaver.CloudbeaverMockTest;
import org.eclipse.core.runtime.Platform;
import org.jkiss.dbeaver.model.connection.DBPConnectionConfiguration;
import org.jkiss.dbeaver.registry.DataSourceProviderRegistry;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

class ProductDriversTest extends CloudbeaverMockTest {
    @Test
    void onlyBusinessDriversArePublishedByTheProduct() {
        var drivers = Arrays.stream(Platform.getExtensionRegistry().getConfigurationElementsFor("io.cloudbeaver.driver"))
            .filter(element -> "io.cloudbeaver.resources.drivers.base".equals(element.getContributor().getName()))
            .map(element -> element.getAttribute("id"))
            .collect(Collectors.toSet());
        Assertions.assertEquals(Set.of(
            "dameng:dameng", "dws:dws-jdbc", "mysql:mysql8", "oracle:oracle_thin", "postgresql:postgres-jdbc"
        ), drivers);
        var registry = DataSourceProviderRegistry.getInstance();
        for (String id : drivers) {
            Assertions.assertNotNull(registry.findDriver(id), id);
        }
    }

    @Test
    void dwsUsesDedicatedJdbcProtocol() throws Exception {
        var driver = DataSourceProviderRegistry.getInstance().findDriver("dws:dws-jdbc");
        Assertions.assertNotNull(driver);
        Assertions.assertEquals("com.huawei.gauss200.jdbc.Driver", driver.getDriverClassName());
        var connection = new DBPConnectionConfiguration();
        connection.setHostName("warehouse.example.com");
        connection.setHostPort("8000");
        connection.setDatabaseName("analytics");
        Assertions.assertEquals("jdbc:gaussdb://warehouse.example.com:8000/analytics", driver.getConnectionURL(connection));
    }
}
