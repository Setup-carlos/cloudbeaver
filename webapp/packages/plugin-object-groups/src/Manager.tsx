/*
 * CloudBeaver - Cloud Database Manager
 * Copyright (C) 2020-2026 DBeaver Corp and others
 *
 * Licensed under the Apache License, Version 2.0.
 * you may not use this file except in compliance with the License.
 */
import type { DialogComponentProps } from '@cloudbeaver/core-dialogs';
import { useRef, useState } from 'react';
import { branches, type IBranch, type ICatalog } from './groups.js';
import { GroupTree } from './GroupTree.js';
import { filterRows, moveRows, type Kind, type IRoutine } from './routines.js';

import { labels as t } from './zh.js';
import s from './style.module.css';

interface Payload {
  catalog: ICatalog;
  initial: Kind;
  onChange: (catalog: ICatalog) => void;
}

export function Manager({ payload, resolveDialog }: DialogComponentProps<Payload>): React.JSX.Element {
  const [catalog, setCatalog] = useState(payload.catalog);
  const { rows } = catalog;
  const tree = branches(catalog.groups);
  const groups = new Map(tree.map(group => [group.id, group.path]));
  groups.set('none', t.none);
  const keys = [...groups.keys()];
  const initial = payload.initial;
  const m = useGrouping(rows, initial, tree);
  const dialog = useRef<HTMLDialogElement>(null);

  return (
    <article className={s['manager']}>
      <div className={s['bar']}>
        <h2>public / {t.title}</h2>
        <button onClick={() => resolveDialog()}>{t.close}</button>
      </div>
      <div className={s['workspace']}>
        <GroupTree
          catalog={catalog}
          tree={tree}
          selected={m.filters.group}
          onSelect={group => m.filter({ group })}
          onChange={(next, target) => {
            setCatalog(next);
            payload.onChange(next);

            if (!target) {
              m.filter({ group: 'all' });

              if (!next.groups.some(group => group.id === m.target)) {
                m.setTarget('none');
              }
            } else if (next.groups.length > catalog.groups.length) {
              m.setTarget(target);

              if (!m.ids.size) {
                m.filter({ group: target });
              }
            }
          }}
        />
        <div className={s['list']}>
          <div className={s['bar']}>
            <label>
              {t.prefix}{' '}
              <input type="search" placeholder={t.placeholder} value={m.filters.prefix} onChange={e => m.filter({ prefix: e.target.value })} />
            </label>
            <select aria-label={t.type} value={m.filters.kind} onChange={e => m.filter({ kind: e.target.value as Kind | 'all' })}>
              {(['all', 'function', 'procedure'] as const).map(k => (
                <option key={k} value={k}>
                  {t[k]}
                </option>
              ))}
            </select>
            <small>{t.reset}</small>
          </div>
          <div className={s['bar']}>
            <strong>
              {t.matches} {m.hits.length} · {t.selected} {m.ids.size}
            </strong>
            <button disabled={!m.hits.length} onClick={() => m.select(m.hits, true)}>
              {t.selectAll}
            </button>
            <button disabled={!m.ids.size} onClick={() => m.select(m.hits, false)}>
              {t.clear}
            </button>
          </div>
          <table>
            <thead>
              <tr>
                <th>
                  <input
                    type="checkbox"
                    title={t.page}
                    aria-label={t.page}
                    checked={!!m.visible.length && m.visible.every(r => m.ids.has(r.id))}
                    disabled={!m.visible.length}
                    onChange={e => m.select(m.visible, e.target.checked)}
                  />
                </th>
                <th>{t.signature}</th>
                <th>{t.type}</th>
                <th>{t.current}</th>
              </tr>
            </thead>
            <tbody>
              {m.visible.map(row => (
                <tr key={row.id} aria-selected={m.ids.has(row.id)}>
                  <td>
                    <input type="checkbox" aria-label={row.signature} checked={m.ids.has(row.id)} onChange={e => m.select([row], e.target.checked)} />
                  </td>
                  <td>
                    <code>{row.signature}</code>
                  </td>
                  <td>{t[row.kind]}</td>
                  <td>{groups.get(row.group)}</td>
                </tr>
              ))}
            </tbody>
          </table>
          {!m.hits.length && <p>{t.empty}</p>}
          <div className={s['bar']}>
            <button disabled={!m.page} onClick={() => m.setPage(m.page - 1)}>
              {t.previous}
            </button>
            {m.page + 1} / {m.pages}
            <button disabled={m.page + 1 >= m.pages} onClick={() => m.setPage(m.page + 1)}>
              {t.next}
            </button>
          </div>
          <footer className={s['bar']}>
            <label>
              {t.target}{' '}
              <select value={m.target} onChange={e => m.setTarget(e.target.value)}>
                {keys.map(key => (
                  <option key={key} value={key}>
                    {groups.get(key)}
                  </option>
                ))}
              </select>
            </label>
            <button className={s['primary']} disabled={!m.ids.size} onClick={() => dialog.current?.showModal()}>
              {t.preview}
            </button>
            <output>{m.moved > 0 && t.moved + ' ' + m.moved + ' ' + t.count}</output>
          </footer>
        </div>
      </div>
      <dialog ref={dialog} aria-label={t.preview}>
        <h2>{t.preview}</h2>
        <p>
          {t.target}　<strong>{groups.get(m.target)}</strong>
        </p>
        <p>
          {t.change} {m.changes.length} {t.count} · {t.unchanged} {m.selected.length - m.changes.length} {t.count}
        </p>
        <div className={s['scroll']}>
          <table>
            <thead>
              <tr>
                <th>{t.signature}</th>
                <th>{t.current}</th>
                <th>{t.target}</th>
              </tr>
            </thead>
            <tbody>
              {m.selected.map(row => (
                <tr key={row.id}>
                  <td>
                    <code>{row.signature}</code>
                  </td>
                  <td>{groups.get(row.group)}</td>
                  <td>{row.group === m.target ? t.unchanged : groups.get(m.target)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
        <div className={s['bar']}>
          <button onClick={() => dialog.current?.close()}>{t.cancel}</button>
          <button
            className={s['primary']}
            disabled={!m.changes.length}
            onClick={() => {
              const next = { ...catalog, rows: moveRows(rows, m.ids, m.target) };
              setCatalog(next);
              payload.onChange(next);
              m.reset();
              m.setMoved(m.changes.length);
              dialog.current?.close();
            }}
          >
            {t.confirm}
          </button>
        </div>
      </dialog>
    </article>
  );
}

function useGrouping(rows: IRoutine[], initial: Kind, tree: IBranch[]) {
  const [filters, setFilters] = useState<{ prefix: string; kind: Kind | 'all'; group: string }>({ prefix: '', kind: initial, group: 'all' });
  const [page, setPage] = useState(0);
  const [ids, setIds] = useState(new Set<number>());
  const [target, setTarget] = useState(() => tree.find(group => group.id === 'basic')?.id ?? 'none');
  const [moved, setMoved] = useState(0);
  const hits = filterRows(rows, filters.kind, filters.group, filters.prefix, tree);
  const selected = hits.filter(row => ids.has(row.id));
  const changes = selected.filter(row => row.group !== target);
  const pages = Math.max(1, Math.ceil(hits.length / 10));
  const visible = hits.slice(page * 10, page * 10 + 10);

  function reset() {
    setPage(0);
    setIds(new Set());
    setMoved(0);
  }

  function filter(patch: Partial<typeof filters>) {
    reset();
    setFilters({ ...filters, ...patch });
  }

  function select(items: IRoutine[], checked: boolean) {
    const next = new Set(ids);

    for (const item of items) {
      if (checked) {
        next.add(item.id);
      } else {
        next.delete(item.id);
      }
    }

    setIds(next);
    setMoved(0);
  }

  return { filters, filter, page, pages, setPage, visible, hits, ids, select, selected, target, setTarget, changes, moved, setMoved, reset };
}
