/*
 * CloudBeaver - Cloud Database Manager
 * Copyright (C) 2020-2026 DBeaver Corp and others
 *
 * Licensed under the Apache License, Version 2.0.
 * you may not use this file except in compliance with the License.
 */
import { observer } from 'mobx-react-lite';
import { useState } from 'react';
import { createRoot } from 'react-dom/client';
import { DataContext } from '@cloudbeaver/core-data-context';
import { CommonDialogService } from '@cloudbeaver/core-dialogs';
import { DATA_CONTEXT_NAV_NODE } from '@cloudbeaver/core-navigation-tree';
import { ActionService, KeyBindingService, MenuBaseItem, MenuService } from '@cloudbeaver/core-view';

import { ObjectGroupsBootstrap } from './ObjectGroupsBootstrap.js';
import { folders, sample, type Kind } from './routines.js';
import { labels as t } from './zh.js';
import s from './style.module.css';

const dialogs = new CommonDialogService();
const menus = new MenuService(new ActionService(new KeyBindingService()));
new ObjectGroupsBootstrap(menus, dialogs).register();

function getAction(kind: Kind) {
  const context = new DataContext();
  context.set(
    DATA_CONTEXT_NAV_NODE,
    { uri: folders[kind], name: t[kind], folder: true, hasChildren: true, inline: false, navigable: true, filtered: false, objectFeatures: [] },
    'demo',
  );

  const item = menus.getMenu(context, menus.getMenuItemCreators(context)).find(item => item instanceof MenuBaseItem);

  if (!item) {
    return;
  }

  return { label: item.label, open: () => item.events?.onSelect?.(context) };
}

const actions = { function: getAction('function'), procedure: getAction('procedure') };

const Navigator = observer(function Navigator() {
  const [kind, setKind] = useState<Kind>('function');
  const [enabled, setEnabled] = useState(true);
  const [menu, setMenu] = useState<Kind>();
  const native = sample.filter(row => row.kind === kind);
  const dialog = dialogs.dialogs[0];
  const action = enabled ? actions[kind] : undefined;

  function close() {
    if (dialog) {
      dialogs.rejectDialog(dialog.promise);
    }
  }

  return (
    <main
      className={s['prototype']}
      onClick={() => setMenu(undefined)}
      onKeyDown={e => {
        if (e.key === 'Escape') {
          setMenu(undefined);
        }
      }}
    >
      <header>
        <b>CloudBeaver</b>
        <span>PoC-03</span>
        <label>
          <input
            type="checkbox"
            checked={enabled}
            onChange={e => {
              close();
              setEnabled(e.target.checked);
            }}
          />
          {t.enable}
        </label>
        <small>{t.demo}</small>
      </header>
      <section className={s['layout']}>
        <aside>
          <h3>{t.navigator}</h3>
          <strong>▾　public</strong>
          {(['function', 'procedure'] as const).map(k => (
            <div key={k} className={s['folder']}>
              <button
                aria-pressed={kind === k}
                onClick={() => {
                  close();
                  setKind(k);
                }}
                onContextMenu={e => {
                  if (!enabled || !actions[k]) {
                    return;
                  }

                  e.preventDefault();
                  setMenu(k);
                }}
              >
                ▸　{t[k]}
              </button>
              {menu === k && enabled && (
                <button
                  className={s['menu']}
                  onBlur={() => setMenu(undefined)}
                  autoFocus
                  onClick={() => {
                    close();
                    setKind(k);
                    actions[k]?.open();
                  }}
                >
                  {actions[k]?.label}
                </button>
              )}
            </div>
          ))}
          {enabled && <p>{t.hint}</p>}
        </aside>
        {dialog ? (
          <dialog.component
            key={dialog.id}
            visible
            payload={dialog.payload}
            resolveDialog={() => dialogs.resolveDialog(dialog.promise)}
            rejectDialog={close}
          />
        ) : (
          <article>
            <div className={s['bar']}>
              <h2>
                public / {t[kind]} ({native.length})
              </h2>
              {action && (
                <button className={s['primary']} onClick={action.open}>
                  {action.label}
                </button>
              )}
            </div>
            <ol>
              {native.map(row => (
                <li key={row.id}>
                  <code>{row.signature}</code>
                </li>
              ))}
            </ol>
          </article>
        )}
      </section>
    </main>
  );
});

createRoot(document.getElementById('root')!).render(<Navigator />);
