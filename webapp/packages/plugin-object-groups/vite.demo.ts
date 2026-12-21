/*
 * CloudBeaver - Cloud Database Manager
 * Copyright (C) 2020-2026 DBeaver Corp and others
 *
 * Licensed under the Apache License, Version 2.0.
 * you may not use this file except in compliance with the License.
 */
import { assetResolverPlugin } from '@wroud/vite-plugin-asset-resolver';
import { defineConfig } from 'vite';

export default defineConfig({
  plugins: [assetResolverPlugin({})],
  define: { _DEV_: false, _VERSION_: JSON.stringify('PoC-03'), _ICON_SPRITE_URI_: JSON.stringify('') },
});
