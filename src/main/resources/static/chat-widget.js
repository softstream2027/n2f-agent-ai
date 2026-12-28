/*
 * Widget de chat Assistant notes de frais (vanilla JS, Shadow DOM : aucun conflit de style avec Axelor).
 * Mode flottant (défaut) : <script src=".../chat-widget.js"></script>
 * Mode page plein cadre   : <script src=".../chat-widget.js" data-mode="page"></script>
 * Prérequis : l'utilisateur est connecté à Axelor (cookies JSESSIONID + CSRF-TOKEN).
 */
(function () {
  'use strict';
  if (document.getElementById('n2f-ai-widget')) return;

  var script = document.currentScript;
  var BASE = script.src.replace(/\/[^\/?#]*(\?.*)?$/, ''); // dossier du script = racine de l'agent
  var PAGE = script.getAttribute('data-mode') === 'page';

  var CSS = [
    ':host{all:initial}',
    '*{box-sizing:border-box;font-family:system-ui,-apple-system,Segoe UI,Roboto,sans-serif}',
    '.fab{position:fixed;right:20px;bottom:20px;width:56px;height:56px;border-radius:50%;border:0;cursor:pointer;',
    'background:#2563eb;color:#fff;font-size:26px;box-shadow:0 4px 14px rgba(0,0,0,.3);z-index:2147483000}',
    '.panel{position:fixed;right:20px;bottom:90px;width:380px;max-width:calc(100vw - 24px);height:520px;max-height:calc(100vh - 110px);',
    'display:none;flex-direction:column;background:#fff;color:#111827;border:1px solid #e5e7eb;border-radius:14px;',
    'box-shadow:0 10px 30px rgba(0,0,0,.25);overflow:hidden;z-index:2147483000}',
    '.panel.open{display:flex}',
    '.page .panel{inset:0;right:0;bottom:0;width:auto;max-width:none;height:auto;max-height:none;border:0;border-radius:0;box-shadow:none}',
    'header{display:flex;align-items:center;gap:8px;padding:12px 14px;background:#2563eb;color:#fff;font-weight:600}',
    'header span{flex:1}',
    'header button{background:rgba(255,255,255,.18);color:#fff;border:0;border-radius:8px;padding:5px 9px;cursor:pointer;font-size:12px}',
    'header button:hover{background:rgba(255,255,255,.3)}',
    '.msgs{flex:1;overflow-y:auto;padding:14px;display:flex;flex-direction:column;gap:10px;background:#f9fafb}',
    '.m{max-width:85%;padding:9px 12px;border-radius:12px;font-size:14px;line-height:1.45;white-space:pre-wrap;word-wrap:break-word}',
    '.m.user{align-self:flex-end;background:#2563eb;color:#fff;border-bottom-right-radius:4px}',
    '.m.bot{align-self:flex-start;background:#fff;border:1px solid #e5e7eb;border-bottom-left-radius:4px}',
    '.m.err{background:#fef2f2;border-color:#fecaca;color:#991b1b}',
    '.m.typing{color:#6b7280;font-style:italic}',
    '.m.bot .h{font-weight:600;margin:4px 0}',
    '.m.bot ul,.m.bot ol{margin:4px 0;padding-left:18px}',
    '.tbl{overflow-x:auto;margin:6px 0;white-space:normal}',
    'table{border-collapse:collapse;font-size:13px}',
    'th,td{border:1px solid #e5e7eb;padding:5px 8px;text-align:left}',
    'th{background:#f3f4f6;font-weight:600}',
    'form{display:flex;gap:8px;padding:10px;border-top:1px solid #e5e7eb;background:#fff}',
    'textarea{flex:1;resize:none;border:1px solid #d1d5db;border-radius:10px;padding:9px 10px;font-size:14px;max-height:100px;outline:none}',
    'textarea:focus{border-color:#2563eb}',
    '.send{border:0;border-radius:10px;background:#2563eb;color:#fff;padding:0 16px;cursor:pointer;font-size:14px}',
    '.send:disabled{background:#93c5fd;cursor:not-allowed}',
    '.attach{border:1px solid #d1d5db;background:#fff;border-radius:10px;padding:0 10px;cursor:pointer;font-size:16px}',
    '.attach:disabled{opacity:.5;cursor:not-allowed}',
    '.review{white-space:normal;width:100%;max-width:100%}',
    '.review .hint{color:#6b7280;font-size:12px;margin:2px 0 8px}',
    '.review .warn{background:#fffbeb;border:1px solid #fde68a;color:#92400e;border-radius:8px;padding:6px 8px;font-size:12px;margin-bottom:6px}',
    '.review label.f{display:block;margin-bottom:7px;font-size:12px;color:#374151}',
    '.review label.f span{display:block;margin-bottom:2px}',
    '.review input,.review select{width:100%;border:1px solid #d1d5db;border-radius:8px;padding:6px 8px;font-size:13px;background:#fff}',
    '.review .row{display:flex;gap:8px}.review .row label.f{flex:1}',
    '.review .actions{display:flex;gap:8px;margin-top:8px}',
    '.review .actions button{flex:1;border:0;border-radius:8px;padding:8px;cursor:pointer;font-size:13px}',
    '.review .ok{background:#16a34a;color:#fff}.review .no{background:#e5e7eb;color:#111827}',
    '.review .actions button:disabled{opacity:.5;cursor:not-allowed}'
  ].join('');

  var HTML =
    '<div class="' + (PAGE ? 'page' : '') + '">' +
    (PAGE ? '' : '<button class="fab" title="Assistant IA" aria-label="Ouvrir l\'assistant">💬</button>') +
    '<div class="panel' + (PAGE ? ' open' : '') + '">' +
    '<header><span>Assistant notes de frais</span><button class="tg" type="button" title="Lier mon compte Telegram" aria-label="Lier mon compte Telegram">✈</button><button class="new" type="button">Nouvelle conversation</button>' +
    (PAGE ? '' : '<button class="close" type="button" aria-label="Fermer">✕</button>') + '</header>' +
    '<div class="msgs"></div>' +
    '<form><button class="attach" type="button" title="Joindre un justificatif" aria-label="Joindre un justificatif">📎</button>' +
    '<input class="file" type="file" accept="image/jpeg,image/png,image/webp,application/pdf" hidden><textarea rows="1" placeholder="Posez votre question…" maxlength="2000"></textarea>' +
    '<button class="send" type="submit">Envoyer</button></form>' +
    '</div></div>';

  var host = document.createElement('div');
  host.id = 'n2f-ai-widget';
  document.body.appendChild(host);
  var root = host.attachShadow({ mode: 'open' });
  root.innerHTML = '<style>' + CSS + '</style>' + HTML;

  var $ = function (sel) { return root.querySelector(sel); };
  var panel = $('.panel'), msgs = $('.msgs'), input = $('textarea'), sendBtn = $('.send');
  var attachBtn = $('.attach'), fileInput = $('.file');

  var token = null;
  var busy = false;
  var convId = sessionStorage.getItem('n2f-conv') || newId();
  sessionStorage.setItem('n2f-conv', convId);

  function newId() {
    return (window.crypto && crypto.randomUUID) ? crypto.randomUUID()
        : Date.now().toString(36) + Math.random().toString(36).slice(2, 10);
  }

  function getCookie(name) {
    var p = document.cookie.split('; ').find(function (c) { return c.indexOf(name + '=') === 0; });
    return p ? decodeURIComponent(p.slice(name.length + 1)) : null;
  }

  // Le cookie de session d'Axelor n'est envoyé qu'à son propre hôte : l'agent doit donc être servi
  // sous le même domaine qu'Axelor (ex. https://axelor.exemple.com/agent), sinon l'échange échoue.
  function crossHostHint() {
    try {
      return new URL(BASE).hostname !== window.location.hostname
        ? " L'assistant est servi depuis un autre domaine (" + new URL(BASE).hostname + ") : le cookie de session d'Axelor ne lui est pas transmis. " +
          "Servez-le sous le domaine d'Axelor (ex. /agent)."
        : '';
    } catch (e) { return ''; }
  }

  async function exchange() {
    var csrf = getCookie('CSRF-TOKEN');
    if (!csrf) throw new Error('Jeton CSRF introuvable. Reconnectez-vous à Axelor.' + crossHostHint());
    var r;
    try {
      r = await fetch(BASE + '/auth/exchange', {
        method: 'POST', credentials: 'include', headers: { 'X-CSRF-Token': csrf }
      });
    } catch (e) {
      throw new Error("L'assistant est injoignable." + crossHostHint());
    }
    if (!r.ok) {
      var msg = 'Session Axelor introuvable. Reconnectez-vous.';
      try { var j = await r.json(); if (j && j.message) msg = j.message + '.'; } catch (e) { /* corps non JSON */ }
      throw new Error(msg + crossHostHint());
    }
    token = (await r.json()).access_token;
  }

  // Appel API avec jeton ; si 401, on ré-échange la session Axelor une fois puis on rejoue.
  async function api(path, opts) {
    opts = opts || {};
    for (var attempt = 0; attempt < 2; attempt++) {
      if (!token) await exchange();
      opts.headers = Object.assign({}, opts.headers, { Authorization: 'Bearer ' + token });
      var r = await fetch(BASE + path, opts);
      if (r.status !== 401) return r;
      token = null;
    }
    throw new Error('Session expirée. Reconnectez-vous à Axelor.');
  }

  // Rendu Markdown sûr (gras, titres, listes, tableaux) : uniquement createElement et textContent,
  // jamais innerHTML.
  function inline(el, text) {
    String(text).split(/(\*\*[^*]+\*\*|`[^`]+`)/g).forEach(function (part) {
      var bold = /^\*\*[^*]+\*\*$/.test(part), code = /^`[^`]+`$/.test(part);
      if (bold || code) {
        var n = document.createElement(bold ? 'strong' : 'code');
        n.textContent = bold ? part.slice(2, -2) : part.slice(1, -1);
        el.appendChild(n);
      } else if (part) {
        el.appendChild(document.createTextNode(part));
      }
    });
  }

  function cells(line) {
    return line.trim().replace(/^\||\|$/g, '').split('|').map(function (c) { return c.trim(); });
  }

  function fill(el, text) {
    el.textContent = '';
    var lines = String(text).split(/\r?\n/), list = null;
    function node(tag, parent, content) {
      var n = document.createElement(tag);
      if (content != null) inline(n, content);
      parent.appendChild(n);
      return n;
    }
    for (var i = 0; i < lines.length; i++) {
      var line = lines[i].trim(), m;
      var isTable = line.charAt(0) === '|' && /^\|[\s:|-]*-[\s:|-]*$/.test((lines[i + 1] || '').trim());
      if (isTable) {
        list = null;
        var wrap = node('div', el);
        wrap.className = 'tbl';
        var table = node('table', wrap);
        var head = node('tr', table);
        cells(line).forEach(function (c) { node('th', head, c); });
        for (i += 2; i < lines.length && lines[i].trim().charAt(0) === '|'; i++) {
          var tr = node('tr', table);
          cells(lines[i]).forEach(function (c) { node('td', tr, c); });
        }
        i--;
      } else if ((m = line.match(/^([-*]|\d+\.)\s+(.*)$/))) {
        var tag = /\d/.test(m[1]) ? 'OL' : 'UL';
        if (!list || list.tagName !== tag) list = node(tag.toLowerCase(), el);
        node('li', list, m[2]);
      } else if (line) {
        list = null;
        if ((m = line.match(/^#{1,4}\s+(.*)$/))) node('div', el, m[1]).className = 'h';
        else node('div', el, line);
      }
    }
  }

  function addMsg(role, text) {
    var d = document.createElement('div');
    d.className = 'm ' + role;
    // Le message de l'utilisateur est affiché tel quel ; seul l'assistant est mis en forme.
    if (role === 'user') d.textContent = text;
    else fill(d, text);
    msgs.appendChild(d);
    msgs.scrollTop = msgs.scrollHeight;
    return d;
  }

  function setBusy(b) { busy = b; sendBtn.disabled = b; input.disabled = b; attachBtn.disabled = b; if (!b) input.focus(); }

  function welcome() { addMsg('bot', 'Bonjour ! Posez-moi une question sur vos notes de frais.'); }

  function addPdfButton(parent, id) {
    var b = document.createElement('button');
    b.type = 'button';
    b.textContent = 'Télécharger le PDF';
    b.onclick = async function () {
      b.disabled = true;
      b.textContent = 'Préparation du PDF…';
      try {
        var r = await api('/api/expenses/' + id + '/print');
        if (!r.ok) throw new Error();
        var url = URL.createObjectURL(await r.blob());
        var a = document.createElement('a');
        a.href = url;
        a.download = 'note-de-frais-' + id + '.pdf';
        parent.appendChild(a);
        a.click();
        a.remove();
        setTimeout(function () { URL.revokeObjectURL(url); }, 60000);
        b.textContent = 'Télécharger le PDF';
      } catch (e) {
        b.textContent = 'Échec, réessayer';
      }
      b.disabled = false;
    };
    parent.appendChild(b);
  }

  async function send() {
    var text = input.value.trim();
    if (!text || busy) return;
    input.value = '';
    input.style.height = 'auto';
    setBusy(true);
    addMsg('user', text);
    var wait = addMsg('bot', 'Je réfléchis…');
    wait.classList.add('typing');
    try {
      var r = await api('/api/chat', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ message: text, conversationId: convId })
      });
      if (!r.ok) throw new Error(r.status === 429 ? 'Trop de requêtes, patientez un instant.'
          : r.status === 502 ? "L'assistant est momentanément indisponible."
          : 'Le service a répondu avec une erreur (' + r.status + ').');
      var answer = (await r.json()).answer || '(réponse vide)';
      // Les balises [[PDF:123]] deviennent des boutons de téléchargement.
      var ids = [];
      answer = answer.replace(/\[\[PDF:(\d+)\]\]/g, function (_, id) {
        if (ids.indexOf(id) < 0) ids.push(id);
        return '';
      });
      fill(wait, answer);
      ids.forEach(function (id) { addPdfButton(wait, id); });
    } catch (e) {
      wait.classList.add('err');
      fill(wait, e.message || 'Erreur inattendue.');
    } finally {
      wait.classList.remove('typing');
      setBusy(false);
      msgs.scrollTop = msgs.scrollHeight;
    }
  }


  // ---------- Scan de justificatif ----------
  var ERR = {
    413: 'Fichier trop volumineux (10 Mo maximum).', 415: 'Format non pris en charge (JPEG, PNG, WebP ou PDF).',
    429: 'Trop de requêtes, patientez un instant.', 502: "Le service est momentanément indisponible.",
    404: 'Ce justificatif a expiré, scannez-le à nouveau.'
  };
  async function errMsg(r) {
    try {
      var j = await r.json();
      if (j && j.message && [400, 404, 422, 502].indexOf(r.status) >= 0) return j.message;
    } catch (e) { /* corps non JSON */ }
    return ERR[r.status] || 'Le service a répondu avec une erreur (' + r.status + ').';
  }

  // Décode l'image : createImageBitmap, puis repli sur <img>.decode() (navigateurs/formats qui diffèrent).
  async function loadImage(file) {
    if (window.createImageBitmap) {
      try { return await createImageBitmap(file); } catch (e) { /* repli ci-dessous */ }
    }
    var url = URL.createObjectURL(file);
    try {
      var img = new Image();
      img.src = url;
      await img.decode();
      return img;
    } finally {
      URL.revokeObjectURL(url);
    }
  }

  // Réduit la photo (max 1600 px, JPEG) : envoi plus rapide, coût LLM moindre, métadonnées EXIF (GPS...) supprimées.
  // Si le navigateur ne sait pas la décoder, on envoie le fichier d'origine (JPEG/PNG/WebP <= 4 Mo) : le serveur
  // vérifie le contenu réel.
  async function shrink(file) {
    var MAX_UPLOAD = 10 * 1024 * 1024;
    // Un PDF n'est pas décodable comme une image : on l'envoie tel quel, l'agent le convertit.
    if (file.type === 'application/pdf' || /\.pdf$/i.test(file.name || '')) {
      if (file.size > MAX_UPLOAD) throw new Error('PDF trop volumineux (10 Mo maximum).');
      return file;
    }
    var img = null;
    try { img = await loadImage(file); } catch (e) { console.warn('[n2f-widget] décodage impossible', e); }
    if (!img) {
      if (/^image\/(jpeg|png|webp)$/.test(file.type) && file.size <= MAX_UPLOAD) return file;
      throw new Error("Fichier illisible par ce navigateur : utilisez une photo JPEG, PNG ou WebP, ou un PDF.");
    }
    var w = img.width || img.naturalWidth, h = img.height || img.naturalHeight;
    var scale = Math.min(1, 1600 / Math.max(w, h));
    var c = document.createElement('canvas');
    c.width = Math.max(1, Math.round(w * scale));
    c.height = Math.max(1, Math.round(h * scale));
    c.getContext('2d').drawImage(img, 0, 0, c.width, c.height);
    return new Promise(function (res, rej) {
      c.toBlob(function (blob) { blob ? res(blob) : rej(new Error("Impossible de lire cette image.")); }, 'image/jpeg', 0.85);
    });
  }

  // Envoi du justificatif ; une seule nouvelle tentative sur coupure réseau (pas sur une réponse HTTP) :
  // un navigateur bascule souvent de HTTP/3 vers HTTP/2 après un échec.
  async function postScan(blob) {
    function once() {
      var fd = new FormData();
      fd.append('file', blob, blob.name || 'justificatif.jpg');
      return api('/api/receipts/scan', { method: 'POST', body: fd });
    }
    try {
      return await once();
    } catch (e) {
      if (!(e instanceof TypeError)) throw e;
      console.warn('[n2f-widget] envoi du justificatif interrompu, nouvel essai', e);
      return await once();
    }
  }

  function el(tag, cls, text) {
    var e = document.createElement(tag);
    if (cls) e.className = cls;
    if (text != null) e.textContent = text;
    return e;
  }
  function inp(type, value, attrs) {
    var i = document.createElement('input');
    i.type = type;
    i.value = value == null ? '' : value;
    Object.keys(attrs || {}).forEach(function (k) { i.setAttribute(k, attrs[k]); });
    return i;
  }
  function field(label, control) {
    var w = el('label', 'f');
    w.appendChild(el('span', null, label));
    w.appendChild(control);
    return w;
  }

  async function onFile(file) {
    if (!file || busy) return;
    setBusy(true);
    addMsg('user', '📎 ' + file.name);
    var wait = addMsg('bot', 'Analyse du justificatif…');
    wait.classList.add('typing');
    try {
      var blob = await shrink(file);
      var r = await postScan(blob);
      if (!r.ok) throw new Error(await errMsg(r));
      var data = await r.json();
      wait.remove();
      renderReview(data);
    } catch (e) {
      console.warn('[n2f-widget] scan échoué', e);
      wait.classList.remove('typing');
      wait.classList.add('err');
      fill(wait, e instanceof TypeError
        ? "L'envoi du justificatif a échoué (connexion interrompue). Réessayez."
        : (e.message || "Impossible d'analyser ce justificatif."));
    } finally {
      setBusy(false);
      fileInput.value = '';
    }
  }

  function renderReview(d) {
    var f = d.data || {};
    var box = el('div', 'm bot review');
    box.appendChild(el('strong', null, 'Justificatif analysé'));
    box.appendChild(el('div', 'hint', 'Vérifiez les informations : rien n’est créé dans Axelor avant votre confirmation.'));
    (d.warnings || []).forEach(function (w) { box.appendChild(el('div', 'warn', '⚠ ' + w)); });

    var merchant = inp('text', f.merchant, { maxlength: '120' });
    var date = inp('date', f.date);
    var total = inp('number', f.totalInclTax, { step: '0.01', min: '0' });
    var tax = inp('number', f.taxAmount, { step: '0.01', min: '0' });
    var desc = inp('text', f.description, { maxlength: '300' });
    var prod = document.createElement('select');
    var o0 = el('option', null, '— Choisir une catégorie —');
    o0.value = '';
    prod.appendChild(o0);
    (d.products || []).forEach(function (p) {
      var o = el('option', null, p.name);
      o.value = String(p.id);
      if (f.productId === p.id) o.selected = true;
      prod.appendChild(o);
    });

    box.appendChild(field('Fournisseur', merchant));
    var row1 = el('div', 'row');
    row1.appendChild(field('Date', date));
    row1.appendChild(field('Total TTC' + (f.currency ? ' (' + f.currency + ')' : ''), total));
    box.appendChild(row1);
    box.appendChild(field('Dont TVA', tax));
    box.appendChild(field('Catégorie', prod));
    box.appendChild(field('Description', desc));

    var err = el('div', 'warn');
    err.hidden = true;
    box.appendChild(err);

    var actions = el('div', 'actions');
    var ok = el('button', 'ok', 'Créer la note de frais');
    var no = el('button', 'no', 'Annuler');
    ok.type = 'button';
    no.type = 'button';
    actions.appendChild(ok);
    actions.appendChild(no);
    box.appendChild(actions);

    function lock(b) { ok.disabled = b; no.disabled = b; }
    function showErr(m) { err.textContent = m; err.hidden = false; }

    ok.addEventListener('click', async function () {
      err.hidden = true;
      if (!date.value || !total.value || !prod.value) {
        showErr('La date, le montant TTC et la catégorie sont obligatoires.');
        return;
      }
      lock(true);
      try {
        var r = await api('/api/receipts/' + d.scanId + '/confirm', {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify({
            date: date.value, totalInclTax: Number(total.value), taxAmount: Number(tax.value || 0),
            productId: Number(prod.value), merchant: merchant.value, description: desc.value
          })
        });
        if (!r.ok) throw new Error(await errMsg(r));
        var res = await r.json();
        box.remove();
        addMsg('bot', res.message || 'Note de frais créée.');
      } catch (e) {
        showErr(e.message || 'Création impossible.');
        lock(false);
      }
    });

    no.addEventListener('click', async function () {
      lock(true);
      try { await api('/api/receipts/' + d.scanId, { method: 'DELETE' }); } catch (e) { /* best effort */ }
      box.remove();
      addMsg('bot', 'Justificatif ignoré.');
    });

    msgs.appendChild(box);
    msgs.scrollTop = msgs.scrollHeight;
  }

  // ---------- Liaison du compte Telegram ----------
  async function linkTelegram() {
    if (busy) return;
    var wait = addMsg('bot', 'Préparation du lien Telegram…');
    wait.classList.add('typing');
    try {
      var r = await api('/api/telegram/link-code', { method: 'POST' });
      if (r.status === 404) throw new Error("Telegram n'est pas activé sur ce serveur.");
      if (!r.ok) throw new Error(await errMsg(r));
      var d = await r.json();
      wait.classList.remove('typing');
      wait.textContent = '';
      wait.appendChild(document.createTextNode(
        'Pour lier votre compte Telegram (valable ' + Math.max(1, Math.round(d.expiresIn / 60)) + ' min), '));
      if (typeof d.link === 'string' && /^https:\/\/t\.me\/[A-Za-z0-9_]+\?start=[A-Za-z0-9]+$/.test(d.link)) {
        var a = document.createElement('a');
        a.href = d.link;
        a.target = '_blank';
        a.rel = 'noopener';
        a.textContent = 'ouvrez ce lien';
        wait.appendChild(a);
        wait.appendChild(document.createTextNode(', ou envoyez '));
      } else {
        wait.appendChild(document.createTextNode('envoyez '));
      }
      var code = document.createElement('strong');
      code.textContent = '/start ' + d.code;
      wait.appendChild(code);
      wait.appendChild(document.createTextNode(' au bot.'));
    } catch (e) {
      wait.classList.remove('typing');
      wait.classList.add('err');
      fill(wait, e.message || 'Impossible de préparer le lien Telegram.');
    }
    msgs.scrollTop = msgs.scrollHeight;
  }

  async function newConversation() {
    var old = convId;
    convId = newId();
    sessionStorage.setItem('n2f-conv', convId);
    msgs.textContent = '';
    welcome();
    try { await api('/api/chat/' + old, { method: 'DELETE' }); } catch (e) { /* best effort */ }
  }

  $('form').addEventListener('submit', function (e) { e.preventDefault(); send(); });
  input.addEventListener('keydown', function (e) {
    if (e.key === 'Enter' && !e.shiftKey) { e.preventDefault(); send(); }
  });
  input.addEventListener('input', function () {
    input.style.height = 'auto';
    input.style.height = Math.min(input.scrollHeight, 100) + 'px';
  });
  $('.new').addEventListener('click', newConversation);
  $('.tg').addEventListener('click', linkTelegram);
  attachBtn.addEventListener('click', function () { if (!busy) fileInput.click(); });
  fileInput.addEventListener('change', function () { onFile(fileInput.files[0]); });
  if (!PAGE) {
    $('.fab').addEventListener('click', function () { panel.classList.toggle('open'); if (panel.classList.contains('open')) input.focus(); });
    $('.close').addEventListener('click', function () { panel.classList.remove('open'); });
  }
  welcome();
})();