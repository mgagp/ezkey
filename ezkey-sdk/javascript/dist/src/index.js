"use strict";
/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * SDK: Main exports
 * Description: Main entry point for Ezkey JavaScript/TypeScript SDK
 */
Object.defineProperty(exports, "__esModule", { value: true });
exports.EzkeyException = exports.createDefaultConfig = exports.forgetAllBrowsers = exports.BrowserLoginInvalidated = exports.prepareBrowserLogin = exports.beginBrowserLogin = exports.readKnownBrowser = exports.KNOWN_BROWSER_MAX_AGE_MS = exports.KNOWN_BROWSER_IDLE_MS = exports.KNOWN_BROWSER_COOKIE = exports.EzkeyIntegrationError = exports.EzkeyIntegrationClient = exports.EzkeyAuthAPI = exports.EzkeyAdminAPI = exports.EzkeyClient = void 0;
// Main client
var client_1 = require("./client");
Object.defineProperty(exports, "EzkeyClient", { enumerable: true, get: function () { return client_1.EzkeyClient; } });
// API wrappers
var admin_api_1 = require("./admin-api");
Object.defineProperty(exports, "EzkeyAdminAPI", { enumerable: true, get: function () { return admin_api_1.EzkeyAdminAPI; } });
var auth_api_1 = require("./auth-api");
Object.defineProperty(exports, "EzkeyAuthAPI", { enumerable: true, get: function () { return auth_api_1.EzkeyAuthAPI; } });
// Integration API (API key, machine to machine) — what an application backend uses to sign users in
var integration_api_1 = require("./integration-api");
Object.defineProperty(exports, "EzkeyIntegrationClient", { enumerable: true, get: function () { return integration_api_1.EzkeyIntegrationClient; } });
Object.defineProperty(exports, "EzkeyIntegrationError", { enumerable: true, get: function () { return integration_api_1.EzkeyIntegrationError; } });
// Known-browser helpers (QR sign-in fluid path)
var known_browser_1 = require("./known-browser");
Object.defineProperty(exports, "KNOWN_BROWSER_COOKIE", { enumerable: true, get: function () { return known_browser_1.KNOWN_BROWSER_COOKIE; } });
Object.defineProperty(exports, "KNOWN_BROWSER_IDLE_MS", { enumerable: true, get: function () { return known_browser_1.KNOWN_BROWSER_IDLE_MS; } });
Object.defineProperty(exports, "KNOWN_BROWSER_MAX_AGE_MS", { enumerable: true, get: function () { return known_browser_1.KNOWN_BROWSER_MAX_AGE_MS; } });
Object.defineProperty(exports, "readKnownBrowser", { enumerable: true, get: function () { return known_browser_1.readKnownBrowser; } });
Object.defineProperty(exports, "beginBrowserLogin", { enumerable: true, get: function () { return known_browser_1.beginBrowserLogin; } });
Object.defineProperty(exports, "prepareBrowserLogin", { enumerable: true, get: function () { return known_browser_1.prepareBrowserLogin; } });
Object.defineProperty(exports, "BrowserLoginInvalidated", { enumerable: true, get: function () { return known_browser_1.BrowserLoginInvalidated; } });
Object.defineProperty(exports, "forgetAllBrowsers", { enumerable: true, get: function () { return known_browser_1.forgetAllBrowsers; } });
// Configuration
var config_1 = require("./config");
Object.defineProperty(exports, "createDefaultConfig", { enumerable: true, get: function () { return config_1.createDefaultConfig; } });
// Exception handling
var exception_1 = require("./exception");
Object.defineProperty(exports, "EzkeyException", { enumerable: true, get: function () { return exception_1.EzkeyException; } });
//# sourceMappingURL=index.js.map