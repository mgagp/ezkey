/*
 * Sign-in QR import for the Demo Device auth page (#1892): the phone simulator has no camera, so
 * a screenshot of the sign-in QR is dropped, pasted (Ctrl+V) or chosen here, decoded in the browser
 * with jsQR, and submitted as the QR text. The decoded text is never logged.
 */
(function () {
  'use strict';

  function showError(message) {
    var el = document.getElementById('signinQrError');
    if (el) {
      el.textContent = message;
      el.style.display = message ? 'block' : 'none';
    }
  }

  function loadImage(blob) {
    return new Promise(function (resolve, reject) {
      var url = URL.createObjectURL(blob);
      var img = new Image();
      img.onload = function () {
        URL.revokeObjectURL(url);
        resolve(img);
      };
      img.onerror = function () {
        URL.revokeObjectURL(url);
        reject(new Error('This file is not a readable image.'));
      };
      img.src = url;
    });
  }

  function decode(img) {
    if (typeof jsQR !== 'function') {
      throw new Error('QR decoder not loaded.');
    }
    var w = img.naturalWidth;
    var h = img.naturalHeight;
    for (var s = 1; s <= 3; s++) {
      var canvas = document.createElement('canvas');
      canvas.width = w * s;
      canvas.height = h * s;
      var ctx = canvas.getContext('2d');
      if (!ctx) {
        return null;
      }
      ctx.imageSmoothingEnabled = true;
      ctx.drawImage(img, 0, 0, w * s, h * s);
      var data = ctx.getImageData(0, 0, canvas.width, canvas.height);
      var code = jsQR(data.data, data.width, data.height, { inversionAttempts: 'attemptBoth' });
      if (code && code.data) {
        return code.data;
      }
    }
    return null;
  }

  function processBlob(blob) {
    showError('');
    var input = document.getElementById('qr');
    var form = document.querySelector('[data-testid="demo-device-qr-form"]');
    return loadImage(blob)
      .then(function (img) {
        var text = decode(img);
        if (!text) {
          throw new Error('No QR code found in the image. Try a sharper screenshot.');
        }
        if (text.indexOf('EZKA2|') !== 0) {
          throw new Error('This QR is not a sign-in QR (it should start with EZKA2).');
        }
        input.value = text;
        if (form.requestSubmit) {
          form.requestSubmit();
        } else {
          form.submit();
        }
      })
      .catch(function (e) {
        showError(e.message || String(e));
      });
  }

  function init() {
    var zone = document.getElementById('signinQrDropZone');
    var fileInput = document.getElementById('signinQrFile');
    if (!zone || !fileInput) {
      return;
    }
    ['dragenter', 'dragover', 'dragleave', 'drop'].forEach(function (name) {
      zone.addEventListener(name, function (e) {
        e.preventDefault();
        e.stopPropagation();
      });
    });
    zone.addEventListener('drop', function (e) {
      var files = e.dataTransfer && e.dataTransfer.files;
      if (!files || files.length === 0 || !files[0].type || files[0].type.indexOf('image') !== 0) {
        showError('Please drop an image file (PNG, JPEG, ...).');
        return;
      }
      processBlob(files[0]);
    });
    zone.addEventListener('click', function () {
      fileInput.click();
    });
    fileInput.addEventListener('change', function () {
      if (fileInput.files && fileInput.files.length > 0) {
        processBlob(fileInput.files[0]);
        fileInput.value = '';
      }
    });
    document.addEventListener('paste', function (e) {
      var items = (e.clipboardData && e.clipboardData.items) || [];
      for (var i = 0; i < items.length; i++) {
        if (items[i].type && items[i].type.indexOf('image') === 0) {
          var blob = items[i].getAsFile();
          if (blob) {
            e.preventDefault();
            processBlob(blob);
          }
          return;
        }
      }
    });
  }

  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', init);
  } else {
    init();
  }
})();
