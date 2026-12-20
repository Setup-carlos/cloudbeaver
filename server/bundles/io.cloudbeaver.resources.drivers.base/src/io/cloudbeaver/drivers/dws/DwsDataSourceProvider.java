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

package io.cloudbeaver.drivers.dws;

import org.jkiss.code.NotNull;
import org.jkiss.dbeaver.DBException;
import org.jkiss.dbeaver.ext.gaussdb.GaussDBDataSourceProvider;
import org.jkiss.dbeaver.ext.gaussdb.model.GaussDBDataSource;
import org.jkiss.dbeaver.ext.gaussdb.model.PostgreServerGaussDB;
import org.jkiss.dbeaver.ext.postgresql.model.PostgreDataSource;
import org.jkiss.dbeaver.ext.postgresql.model.PostgreServerExtension;
import org.jkiss.dbeaver.model.DBPDataSourceContainer;
import org.jkiss.dbeaver.model.runtime.DBRProgressMonitor;

public class DwsDataSourceProvider extends GaussDBDataSourceProvider {
    @NotNull
    @Override
    public GaussDBDataSource openDataSource(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDataSourceContainer container
    ) throws DBException {
        return new GaussDBDataSource(monitor, container) {
            private DwsServerExtension server;

            @NotNull
            @Override
            public PostgreServerExtension getServerType() {
                // JDBC initialization can call this method during superclass construction.
                if (server == null) {
                    server = new DwsServerExtension(this);
                }
                return server;
            }
        };
    }

    public static final class DwsServerExtension extends PostgreServerGaussDB {
        private static final String DWS_PG_OBJECT = "com.huawei.gauss200.jdbc.util.PGobject";

        public DwsServerExtension(@NotNull PostgreDataSource dataSource) {
            super(dataSource);
        }

        @Override
        public boolean isPGObject(@NotNull Object object) {
            return DWS_PG_OBJECT.equals(object.getClass().getName()) || super.isPGObject(object);
        }
    }
}
