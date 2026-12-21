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
import { DATA_CONTEXT_NAV_NODE, DATA_CONTEXT_NAV_NODES } from '@cloudbeaver/core-navigation-tree';
import { MenuBaseItem, MenuService } from '@cloudbeaver/core-view';

import { initialGroups } from './groups.js';
import { getFolderKind, sample } from './routines.js';
import { labels } from './zh.js';

const Manager = lazy(async () => ({ default: (await import('./Manager.js')).Manager }));

@injectable(() => [MenuService, CommonDialogService])
export class ObjectGroupsBootstrap extends Bootstrap {
  private catalog = { rows: sample, groups: initialGroups };
  constructor(
    private readonly menuService: MenuService,
    private readonly commonDialogService: CommonDialogService,
  ) {
    super();
  }

  override register(): void {
    this.menuService.addCreator({
      root: true,
      contexts: [DATA_CONTEXT_NAV_NODE],
      isApplicable: context => (context.get(DATA_CONTEXT_NAV_NODES)?.().length ?? 0) <= 1,
      getItems: (context, items) => {
        const node = context.get(DATA_CONTEXT_NAV_NODE);
        // Only synthetic folders can open the prototype. Never classify real nodes by display name.
        const kind = getFolderKind(node);

        if (!kind) {
          return items;
        }

        return [
          ...items,
          new MenuBaseItem(
            { id: 'poc03-group-routines', label: labels.open },
            {
              onSelect: () => {
                void this.commonDialogService.open(Manager, {
                  initial: kind,
                  catalog: this.catalog,
                  onChange: catalog => {
                    this.catalog = catalog;
                  },
                });
              },
            },
          ),
        ];
      },
    });
  }
}
