/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Client-side QR image import for demo-device enrollment. Parses payloads compatible with
 * org.ezkey.admin.service.QrCodePayloadService and ezkey_mobile parseQrPayload.
 */
(function () {
  'use strict';

  var DEV_HTTP_HOSTS = ['localhost', '127.0.0.1', '10.0.2.2'];
  var QR_AUTH_URL_STORAGE_KEY = 'ezkeyDemoDeviceQrAuthApiBaseUrl';
  var pendingQrAuthApiBaseUrl = '';

  /**
   * Validates Auth API URL from QR (aligned with ezkey_mobile urlValidation rules).
   *
   * @param {string|undefined|null} value raw URL
   * @returns {string|undefined} normalized origin+path or undefined
   */
  function validateAuthUrl(value) {
    if (value == null || typeof value !== 'string') {
      return undefined;
    }
    var trimmed = value.trim();
    if (!trimmed) {
      return undefined;
    }
    var u;
    try {
      u = new URL(trimmed);
    } catch {
      return undefined;
    }
    if (u.protocol !== 'http:' && u.protocol !== 'https:') {
      return undefined;
    }
    var host = u.hostname;
    var isHttps = u.protocol === 'https:';
    var isDevHttp = u.protocol === 'http:' && DEV_HTTP_HOSTS.indexOf(host) !== -1;
    if (!isHttps && !isDevHttp) {
      return undefined;
    }
    var path = u.pathname;
    if (path.length > 1) {
      path = path.replace(/\/+$/, '');
    }
    if (path && path !== '/') {
      return u.origin + path;
    }
    return u.origin;
  }

  /**
   * Persists QR auth URL in memory and sessionStorage for reliable form submit.
   *
   * @param {string} url normalized auth URL or empty string
   */
  function rememberQrAuthApiBaseUrl(url) {
    pendingQrAuthApiBaseUrl = url || '';
    try {
      if (pendingQrAuthApiBaseUrl) {
        sessionStorage.setItem(QR_AUTH_URL_STORAGE_KEY, pendingQrAuthApiBaseUrl);
      } else {
        sessionStorage.removeItem(QR_AUTH_URL_STORAGE_KEY);
      }
    } catch {
      // sessionStorage may be unavailable in private mode
    }
  }

  /**
   * Reads the best-known QR auth URL (memory, then sessionStorage).
   *
   * @returns {string}
   */
  function resolvedQrAuthApiBaseUrl() {
    if (pendingQrAuthApiBaseUrl) {
      return pendingQrAuthApiBaseUrl;
    }
    try {
      return sessionStorage.getItem(QR_AUTH_URL_STORAGE_KEY) || '';
    } catch {
      return '';
    }
  }

  /**
   * Writes the hidden form field from persisted QR auth URL state.
   */
  function syncAuthApiBaseUrlField() {
    var authUrlEl = document.getElementById('authApiBaseUrl');
    if (authUrlEl) {
      authUrlEl.value = resolvedQrAuthApiBaseUrl();
    }
  }

  /**
   * Parses enrollment QR text (JSON or pipe-delimited).
   *
   * @param {string} raw decoded QR string
   * @returns {{ enrollmentProofToken: string, language?: string, authUrl: string }}
   */
  function parseQrPayload(raw) {
    var trimmed = String(raw).trim();
    if (!trimmed) {
      throw new Error('Empty payload');
    }
    var json;
    try {
      json = JSON.parse(trimmed);
    } catch {
      throw new Error('Unsupported QR format');
    }
    if (json == null || json.enrollmentProofToken == null) {
      throw new Error('Unsupported QR format');
    }
    if (json.authUrl === undefined || json.authUrl === null || json.authUrl === '') {
      throw new Error('Missing Auth API URL in QR payload.');
    }
    if (validateAuthUrl(json.authUrl) == null) {
      throw new Error('Invalid Auth API URL in QR payload.');
    }
    return {
      enrollmentProofToken: String(json.enrollmentProofToken),
      language: json.language ? String(json.language) : undefined,
      authUrl: validateAuthUrl(json.authUrl),
    };
  }

  /**
   * @param {string} configuredBase demo-device ezkey.auth.api.url
   * @param {string|undefined} qrAuthUrl from payload
   * @returns {string|null} informational message or null
   */
  function authUrlMismatchWarning(configuredBase, qrAuthUrl) {
    if (!qrAuthUrl || !configuredBase) {
      return null;
    }
    try {
      var a = new URL(configuredBase.trim());
      var b = new URL(qrAuthUrl);
      if (a.origin !== b.origin) {
        return (
          'This demo device default Auth API is '
          + a.origin
          + '. This enrollment will use the Auth API from the QR ('
          + b.origin
          + ').'
        );
      }
    } catch {
      return null;
    }
    return null;
  }

  function decodeQrFromImageData(imageData) {
    if (typeof jsQR !== 'function') {
      throw new Error('QR decoder not loaded');
    }
    return jsQR(imageData.data, imageData.width, imageData.height, {
      inversionAttempts: 'attemptBoth',
    });
  }

  /**
   * @param {HTMLImageElement} img loaded image
   * @returns {string|null} decoded data or null
   */
  function scanImageElement(img) {
    var w = img.naturalWidth;
    var h = img.naturalHeight;
    if (w < 1 || h < 1) {
      return null;
    }
    var scales = [1, 2, 3];
    for (var i = 0; i < scales.length; i++) {
      var s = scales[i];
      var canvas = document.createElement('canvas');
      canvas.width = w * s;
      canvas.height = h * s;
      var ctx = canvas.getContext('2d');
      if (!ctx) {
        return null;
      }
      ctx.imageSmoothingEnabled = true;
      ctx.drawImage(img, 0, 0, w * s, h * s);
      var imageData = ctx.getImageData(0, 0, canvas.width, canvas.height);
      var code = decodeQrFromImageData(imageData);
      if (code && code.data) {
        return code.data;
      }
    }
    return null;
  }

  /**
   * @param {Blob} blob image blob
   * @returns {Promise<HTMLImageElement>}
   */
  function loadImageFromBlob(blob) {
    return new Promise(function (resolve, reject) {
      var url = URL.createObjectURL(blob);
      var img = new Image();
      img.onload = function () {
        URL.revokeObjectURL(url);
        resolve(img);
      };
      img.onerror = function () {
        URL.revokeObjectURL(url);
        reject(new Error('Could not load image'));
      };
      img.src = url;
    });
  }

  /**
   * Fills the token field from a parsed payload and remembers its Auth API URL.
   *
   * @param {{ enrollmentProofToken: string, authUrl?: string }} payload parsed payload
   * @param {string} successText status shown to the user
   */
  function applyPayload(payload, successText) {
    var tokenEl = document.getElementById('enrollmentProofToken');
    var warnEl = document.getElementById('qrImportWarning');
    var successEl = document.getElementById('qrImportSuccess');
    var configuredBase = document.body.getAttribute('data-auth-api-base') || '';
    if (warnEl) {
      warnEl.textContent = '';
      warnEl.style.display = 'none';
    }
    if (tokenEl) {
      tokenEl.value = payload.enrollmentProofToken;
    }
    rememberQrAuthApiBaseUrl(payload.authUrl || '');
    syncAuthApiBaseUrlField();
    if (successEl) {
      successEl.textContent = successText;
      successEl.style.display = 'block';
    }
    var warn = authUrlMismatchWarning(configuredBase, payload.authUrl);
    if (warn && warnEl) {
      warnEl.textContent = warn;
      warnEl.style.display = 'block';
    }
  }

  /**
   * #1494: the Admin UI copies the enrollment code (the QR JSON), not the bare token. When the
   * token field holds that JSON, read it like a decoded QR.
   *
   * @returns {boolean} false when the field holds JSON that is not an enrollment code
   */
  function applyPastedEnrollmentCode() {
    var tokenEl = document.getElementById('enrollmentProofToken');
    var errEl = document.getElementById('qrImportError');
    if (errEl) {
      errEl.textContent = '';
      errEl.style.display = 'none';
    }
    if (!tokenEl || String(tokenEl.value).trim().charAt(0) !== '{') {
      return true;
    }
    try {
      applyPayload(
        parseQrPayload(tokenEl.value),
        'Enrollment code read. Review the fields below, then tap Start Enrollment.',
      );
      return true;
    } catch (e) {
      if (errEl) {
        errEl.textContent = 'This is not an enrollment code: ' + (e.message || String(e));
        errEl.style.display = 'block';
      }
      return false;
    }
  }

  /**
   * @param {Blob} blob
   * @returns {Promise<void>}
   */
  function processImageBlob(blob) {
    var errEl = document.getElementById('qrImportError');
    var warnEl = document.getElementById('qrImportWarning');
    var successEl = document.getElementById('qrImportSuccess');
    var previewEl = document.getElementById('qrImportPreview');

    if (errEl) {
      errEl.textContent = '';
      errEl.style.display = 'none';
    }
    if (warnEl) {
      warnEl.textContent = '';
      warnEl.style.display = 'none';
    }
    if (successEl) {
      successEl.textContent = '';
      successEl.style.display = 'none';
    }

    return loadImageFromBlob(blob)
      .then(function (img) {
        if (previewEl) {
          previewEl.innerHTML = '';
          img.className = 'qr-import-preview-img';
          img.alt = 'Pasted enrollment QR preview';
          previewEl.appendChild(img);
        }
        var data = scanImageElement(img);
        if (!data) {
          throw new Error(
            'No QR code found in the image. Try a sharper screenshot or enter the token manually.',
          );
        }
        applyPayload(
          parseQrPayload(data),
          'QR decoded. Review the fields below, then tap Start Enrollment.',
        );
      })
      .catch(function (e) {
        if (errEl) {
          errEl.textContent = e.message || String(e);
          errEl.style.display = 'block';
        }
      });
  }

  function preventDefaults(e) {
    e.preventDefault();
    e.stopPropagation();
  }

  function init() {
    var zone = document.getElementById('qrDropZone');
    var fileInput = document.getElementById('qrFileInput');
    var form = document.querySelector('[data-testid="demo-device-new-enrollment-form"]');

    syncAuthApiBaseUrlField();

    var tokenInput = document.getElementById('enrollmentProofToken');
    if (tokenInput) {
      tokenInput.addEventListener('input', function () {
        applyPastedEnrollmentCode();
      });
    }

    if (form) {
      form.addEventListener('submit', function (e) {
        if (!applyPastedEnrollmentCode()) {
          e.preventDefault();
          return;
        }
        syncAuthApiBaseUrlField();
      });
    }

    if (!zone || !fileInput) {
      return;
    }

    ['dragenter', 'dragover', 'dragleave', 'drop'].forEach(function (eventName) {
      zone.addEventListener(eventName, preventDefaults, false);
    });

    zone.addEventListener('drop', function (e) {
      var dt = e.dataTransfer;
      if (!dt || !dt.files || dt.files.length === 0) {
        return;
      }
      var f = dt.files[0];
      if (!f.type || f.type.indexOf('image') !== 0) {
        var errEl = document.getElementById('qrImportError');
        if (errEl) {
          errEl.textContent = 'Please drop an image file (PNG, JPEG, …).';
          errEl.style.display = 'block';
        }
        return;
      }
      processImageBlob(f);
    });

    zone.addEventListener('click', function () {
      fileInput.click();
    });

    fileInput.addEventListener('change', function () {
      if (!fileInput.files || fileInput.files.length === 0) {
        return;
      }
      processImageBlob(fileInput.files[0]);
      fileInput.value = '';
    });

    document.addEventListener('paste', function (e) {
      if (!e.clipboardData || !e.clipboardData.items) {
        return;
      }
      var found = false;
      for (var i = 0; i < e.clipboardData.items.length; i++) {
        var item = e.clipboardData.items[i];
        if (item.type && item.type.indexOf('image') === 0) {
          var blob = item.getAsFile();
          if (blob) {
            found = true;
            processImageBlob(blob);
          }
          break;
        }
      }
      if (found) {
        e.preventDefault();
      }
    });
  }

  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', init);
  } else {
    init();
  }
})();
