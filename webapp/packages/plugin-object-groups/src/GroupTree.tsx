/*
 * CloudBeaver - Cloud Database Manager
 * Copyright (C) 2020-2026 DBeaver Corp and others
 *
 * Licensed under the Apache License, Version 2.0.
 * you may not use this file except in compliance with the License.
 */
import { useRef, useState } from 'react';

import { descendants, dissolve, nameError, previewDissolve, saveGroup, type IBranch, type ICatalog } from './groups.js';
import { labels as t } from './zh.js';
import s from './style.module.css';

interface Props {
  catalog: ICatalog;
  tree: IBranch[];
  selected: string;
  onSelect: (id: string) => void;
  onChange: (next: ICatalog, target?: string) => void;
}

type Operation = 'create' | 'child' | 'rename' | 'dissolve';

export function GroupTree({ catalog, tree, selected, onSelect, onChange }: Props): React.JSX.Element {
  const dialog = useRef<HTMLDialogElement>(null);
  const [operation, setOperation] = useState<Operation>('create');
  const [name, setName] = useState('');
  const current = tree.find(group => group.id === selected);
  const preview = operation === 'dissolve' && current ? previewDissolve(catalog, current.id) : undefined;
  const parent = operation === 'child' ? current?.id : current?.parent;
  const parentId = operation === 'create' ? null : (parent ?? null);
  const draft = { id: operation === 'rename' ? selected : '', parent: parentId, name };
  const error = nameError(catalog.groups, draft);
  const parentPath = tree.find(group => group.id === parentId)?.path;
  const nodes = [{ id: 'all', name: t.all, path: t.all, ancestors: [] }, ...tree, { id: 'none', name: t.none, path: t.none, ancestors: [] }];

  function open(action: Operation) {
    setOperation(action);
    setName(action === 'rename' && current ? current.name : '');
    dialog.current?.showModal();
  }

  function submit() {
    if (preview) {
      if (preview.conflict) {
        return;
      }

      onChange(dissolve(catalog, selected));
    } else {
      if (error) {
        return;
      }

      const id = draft.id || crypto.randomUUID();
      onChange(saveGroup(catalog, { ...draft, id }), id);
    }

    dialog.current?.close();
  }

  return (
    <nav>
      <h3>{t.title}</h3>
      <div className={s['tree']}>
        {nodes.map(node => {
          const included = descendants(tree, node.id);
          const count = catalog.rows.filter(row => node.id === 'all' || included.has(row.group)).length;

          return (
            <button key={node.id} aria-pressed={selected === node.id} title={node.path} onClick={() => onSelect(node.id)}>
              <span style={{ paddingInlineStart: Math.min(node.ancestors.length, 5) * 12 }}>
                {node.ancestors.length > 0 && '└ '}
                {node.name}
              </span>
              <span>{count}</span>
            </button>
          );
        })}
      </div>
      <div className={s['actions']}>
        <button onClick={() => open('create')}>＋ {t.create}</button>
        {current && (
          <>
            <button onClick={() => open('child')}>＋ {t.child}</button>
            <button onClick={() => open('rename')}>{t.rename}</button>
            <button onClick={() => open('dissolve')}>{t.dissolve}</button>
          </>
        )}
      </div>
      <dialog ref={dialog} aria-label={t[operation]} className={s['edit']}>
        <form
          onSubmit={event => {
            event.preventDefault();
            submit();
          }}
        >
          <h2>{t[operation]}</h2>
          {preview ? (
            <>
              <p>
                <strong>{current?.path}</strong>
              </p>
              <p>
                {t.direct} {preview.direct} {t.count} → {parentPath ?? t.none}
              </p>
              <p>
                {t.children} {preview.children.length} {t.count} → {parentPath ?? t.root}
              </p>
              {preview.children.length > 0 && <p>{preview.children.map(child => child.name).join('、')}</p>}
              {preview.conflict && (
                <p role="alert">
                  {t.conflict}「{preview.conflict}」
                </p>
              )}
            </>
          ) : (
            <>
              <p>
                {t.parent}　{parentPath ?? t.root}
              </p>
              <label>
                {t.name} <input required autoFocus value={name} onChange={event => setName(event.target.value)} />
              </label>
              {name && error && <p role="alert">{error}</p>}
            </>
          )}
          <div className={s['bar']}>
            <button type="button" onClick={() => dialog.current?.close()}>
              {t.cancel}
            </button>
            <button className={s['primary']} disabled={preview ? !!preview.conflict : !!error}>
              {preview ? t.confirmDissolve : t.save}
            </button>
          </div>
        </form>
      </dialog>
    </nav>
  );
}
