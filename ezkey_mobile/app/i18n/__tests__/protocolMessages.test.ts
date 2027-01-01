/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * English and French copy for a refused protocol generation (#2036).
 */

import {resources} from '../resources';

it.each(['en', 'fr'] as const)('%s tells the two outdated sides apart', locale => {
  const {serverOutdated, appOutdated} = resources[locale].translation.protocol;

  expect(serverOutdated).toMatch(locale === 'en' ? /server is too old/ : /serveur est trop ancien/);
  expect(appOutdated).toMatch(locale === 'en' ? /Update Ezkey Mobile/ : /Mettez Ezkey Mobile à jour/);
});
