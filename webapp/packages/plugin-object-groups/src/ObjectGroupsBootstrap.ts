/*
 * CloudBeaver - Cloud Database Manager
 * Copyright (C) 2020-2026 DBeaver Corp and others
 *
 * Licensed under the Apache License, Version 2.0.
 * you may not use this file except in compliance with the License.
 */
import { lazy } from 'react';
import { Bootstrap, injectable } from '@cloudbeaver/core-di';
import { CommonDialogService } from '@cloudbeaver/core-dialogs';
import { DATA_CONTEXT_NAV_NODE, DATA_CONTEXT_NAV_NODES, NavNodeInfoResource } from '@cloudbeaver/core-navigation-tree';
import { MenuBaseItem, MenuService } from '@cloudbeaver/core-view';

import { resolveObjectGroupScope } from './resolveScope.js';
import { labels } from './zh.js';

const RemoteManager = lazy(async () => ({ default: (await import('./RemoteManager.js')).RemoteManager }));

@injectable(() => [MenuService, CommonDialogService, NavNodeInfoResource])
export class ObjectGroupsBootstrap extends Bootstrap {
  constructor(
    private readonly menuService: MenuService,
    private readonly commonDialogService: CommonDialogService,
    private readonly navNodeInfoResource: NavNodeInfoResource,
  ) {
    super();
  }

  override register(): void {
    this.menuService.addCreator({
      root: true,
      contexts: [DATA_CONTEXT_NAV_NODE],
      isApplicable: context => {
        if ((context.get(DATA_CONTEXT_NAV_NODES)?.().length ?? 0) > 1) {
          return false;
        }
        const node = context.get(DATA_CONTEXT_NAV_NODE);
        return !!resolveObjectGroupScope(
          node,
          uri => this.navNodeInfoResource.getParents(uri),
          uri => this.navNodeInfoResource.get(uri),
        );
      },
      getItems: (context, items) => {
        const node = context.get(DATA_CONTEXT_NAV_NODE);
        const scope = resolveObjectGroupScope(
          node,
          uri => this.navNodeInfoResource.getParents(uri),
          uri => this.navNodeInfoResource.get(uri),
        );
        if (!scope) {
          return items;
        }

        return [
          ...items,
          new MenuBaseItem(
            { id: 'object-groups-open', label: labels.title },
            {
              onSelect: () => {
                void this.commonDialogService.open(RemoteManager, { scope });
              },
            },
          ),
        ];
      },
    });
  }
}
