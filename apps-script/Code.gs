/**
 * VarOrga 360 : serveur (Apps Script) pour l'envoi des vidéos sur le Drive et la galerie.
 *
 * Installation : voir README.md (section « Serveur Drive »).
 * Réglage obligatoire : Paramètres du projet > Propriétés du script > SECRET = (un code long, le même que dans l'appli).
 *
 * Dossiers : Mon Drive / VARORGA 360 / <date> <nom> [<idEvenement>] / <idVideo>.mp4
 */

var ROOT_NAME = 'VARORGA 360';

function secret_() {
  return PropertiesService.getScriptProperties().getProperty('SECRET') || '';
}

function json_(obj) {
  return ContentService.createTextOutput(JSON.stringify(obj)).setMimeType(ContentService.MimeType.JSON);
}

function rootFolder_() {
  var it = DriveApp.getFoldersByName(ROOT_NAME);
  return it.hasNext() ? it.next() : DriveApp.createFolder(ROOT_NAME);
}

function cleanId_(s) {
  return String(s || '').replace(/[^a-z0-9]/gi, '').slice(0, 20);
}

function findEventFolder_(eventId) {
  var it = rootFolder_().searchFolders("title contains '[" + cleanId_(eventId) + "]' and trashed = false");
  return it.hasNext() ? it.next() : null;
}

function eventFolder_(eventId, eventName, eventDate) {
  var f = findEventFolder_(eventId);
  if (f) return f;
  var name = (eventDate ? eventDate + ' ' : '') + String(eventName || 'Evenement').slice(0, 80) + ' [' + cleanId_(eventId) + ']';
  return rootFolder_().createFolder(name);
}

/** Appels de l'appli Android. */
function doPost(e) {
  try {
    var p = JSON.parse(e.postData.contents);

    // ---------- Connexion de l'espace organisateur (adresse mail + code reçu par mail) ----------
    if (p.action === 'auth.request') return json_(authRequest_(p.email));
    if (p.action === 'auth.verify') return json_(authVerify_(p.email, p.code));
    if (p.action === 'auth.logout') { if (p.session) PropertiesService.getScriptProperties().deleteProperty('sess_' + p.session); return json_({ ok: true }); }

    // Accès : code secret (téléphone) ou session ouverte (espace organisateur)
    var autorise = (secret_() && p.secret === secret_()) || sessionEmail_(p.session);
    if (!autorise) return json_({ ok: false, error: p.session ? 'session expirée, reconnecte-toi' : 'code secret incorrect' });

    if (p.action === 'init') {
      var folder = eventFolder_(p.eventId, p.eventName, p.eventDate);
      var videoId = cleanId_(p.videoId);
      // Déjà envoyée ? (relance après coupure) : on supprime l'ancienne copie incomplète.
      var old = folder.getFilesByName(videoId + '.mp4');
      while (old.hasNext()) old.next().setTrashed(true);

      var res = UrlFetchApp.fetch('https://www.googleapis.com/upload/drive/v3/files?uploadType=resumable', {
        method: 'post',
        contentType: 'application/json; charset=UTF-8',
        headers: {
          Authorization: 'Bearer ' + ScriptApp.getOAuthToken(),
          'X-Upload-Content-Type': 'video/mp4',
          'X-Upload-Content-Length': String(p.size)
        },
        payload: JSON.stringify({ name: videoId + '.mp4', parents: [folder.getId()], description: videoId }),
        muteHttpExceptions: true
      });
      if (res.getResponseCode() !== 200) return json_({ ok: false, error: 'Drive ' + res.getResponseCode() });
      var headers = res.getAllHeaders();
      var url = headers['Location'] || headers['location'];
      return json_({ ok: true, uploadUrl: url });
    }

    if (p.action === 'done') {
      var file = DriveApp.getFileById(p.fileId);
      file.setSharing(DriveApp.Access.ANYONE_WITH_LINK, DriveApp.Permission.VIEW);
      // Doublons (deux envois partis en même temps) : on ne garde que celui-ci
      var parents = file.getParents();
      if (parents.hasNext()) {
        var same = parents.next().getFilesByName(file.getName());
        while (same.hasNext()) { var o = same.next(); if (o.getId() !== file.getId()) o.setTrashed(true); }
      }
      return json_({ ok: true });
    }

    // ---------- Événements partagés entre le PC (back-office) et le téléphone ----------
    if (p.action === 'events.list') return json_({ ok: true, events: listEvents_() });
    if (p.action === 'events.save') return json_(saveEvent_(p.event));
    if (p.action === 'events.delete') return json_(deleteEvent_(p.id));
    if (p.action === 'asset.put') return json_(putAsset_(p));
    if (p.action === 'videos.list') return json_(listVideos_(p.eventId));
    if (p.action === 'videos.delete') return json_(deleteVideos_(p.eventId, p.fileIds || []));
    if (p.action === 'video.put') return json_(putVideo_(p));
    if (p.action === 'asset.get') {
      var blob = DriveApp.getFileById(p.fileId).getBlob();
      return json_({ ok: true, mime: blob.getContentType(), data: Utilities.base64Encode(blob.getBytes()) });
    }

    // ---------- Banque d'images Magnific (clé dans la propriété MAGNIFIC_KEY) ----------
    if (p.action === 'magnific.search') return json_(magnificSearch_(p));
    if (p.action === 'magnific.get') return json_(magnificGet_(p));

    // ---------- Musiques du Drive (Mon Drive > 17 MUSIQUES > VARORGA MP3) ----------
    if (p.action === 'musiques.list') return json_(listMusiques_());
    if (p.action === 'musique.get') return json_(getMusique_(p.fileId));

    return json_({ ok: false, error: 'action inconnue' });
  } catch (err) {
    return json_({ ok: false, error: String(err) });
  }
}

/**
 * Lecture pour la galerie web (publique, en lecture seule) :
 *   ?e=<idEvenement>             liste des vidéos de l'événement
 *   ?e=<idEvenement>&v=<idVideo> une vidéo (ready=false si pas encore envoyée)
 */
function doGet(e) {
  if (e.parameter.approuver) return approuver_(e.parameter.approuver);
  var eventId = cleanId_(e.parameter.e);
  var videoId = cleanId_(e.parameter.v);
  if (!eventId) return json_({ ok: false, error: 'événement manquant' });
  // Galerie fermée par l'organisateur (interrupteur « Partager avec un lien »)
  var conf = readEvents_().filter(function (x) { return x.id === eventId; })[0];
  if (conf && conf.shareEnabled === false) return json_({ ok: false, ferme: true, error: 'galerie fermée' });
  // Compteurs envoyés par la galerie : téléchargement, WhatsApp, partage
  if (e.parameter.compte) { incStat_(eventId, String(e.parameter.compte).replace(/[^a-z]/g, '')); return json_({ ok: true }); }
  var folder = findEventFolder_(eventId);
  if (!folder) return json_({ ok: true, event: null, videos: [], ready: false });

  var title = folder.getName().replace(/\s*\[[^\]]*\]\s*$/, '');
  if (videoId) {
    var it = folder.getFilesByName(videoId + '.mp4');
    if (!it.hasNext()) return json_({ ok: true, event: title, ready: false });
    var f = it.next();
    // Vidéo transmise directement (2 Mo) : lecture immédiate, sans attendre le traitement de Google Drive
    if (e.parameter.data && f.getSize() < 15000000) {
      incStat_(eventId, 'vues');
      return json_({ ok: true, event: title, ready: true, video: { id: videoId, fileId: f.getId() },
        mime: 'video/mp4', data: Utilities.base64Encode(f.getBlob().getBytes()) });
    }
    return json_({ ok: true, event: title, ready: true, video: { id: videoId, fileId: f.getId() } });
  }

  var list = [];
  var files = folder.getFiles();
  while (files.hasNext()) {
    var file = files.next();
    if (!/\.mp4$/i.test(file.getName())) continue;
    if (file.getSharingAccess() !== DriveApp.Access.ANYONE_WITH_LINK) continue; // envoi pas terminé
    list.push({ id: file.getName().replace(/\.mp4$/i, ''), fileId: file.getId(), date: file.getDateCreated().getTime() });
  }
  list.sort(function (a, b) { return b.date - a.date; });
  var vus = {};
  list = list.filter(function (v) { if (vus[v.id]) return false; vus[v.id] = true; return true; });
  return json_({ ok: true, event: title, videos: list });
}

// ---------------- Événements ----------------
var EVENTS_FILE = 'evenements.json';

function eventsFile_() {
  var it = rootFolder_().getFilesByName(EVENTS_FILE);
  return it.hasNext() ? it.next() : rootFolder_().createFile(EVENTS_FILE, '[]', 'application/json');
}

function readEvents_() {
  try { return JSON.parse(eventsFile_().getBlob().getDataAsString('UTF-8')) || []; } catch (e) { return []; }
}

function writeEvents_(list) {
  eventsFile_().setContent(JSON.stringify(list));
}

/** Nombre de vidéos envoyées par événement (lecture des dossiers). */
function videoCounts_() {
  var counts = {};
  var folders = rootFolder_().getFolders();
  while (folders.hasNext()) {
    var f = folders.next();
    var m = f.getName().match(/\[([a-z0-9]+)\]\s*$/i);
    if (!m) continue;
    var n = 0, files = f.getFilesByType('video/mp4');
    while (files.hasNext()) { if (files.next().getSharingAccess() === DriveApp.Access.ANYONE_WITH_LINK) n++; }
    counts[m[1]] = { n: n, folderId: f.getId() };
  }
  return counts;
}

function listEvents_() {
  var list = readEvents_();
  var counts = videoCounts_();
  var known = {};
  var stats = allStats_();
  list.forEach(function (ev) { var c = counts[ev.id] || {}; ev.videoCount = c.n || 0; ev.folderId = c.folderId || null; ev.stats = stats[ev.id] || {}; known[ev.id] = true; });
  // Événements créés avant la synchronisation : connus seulement par leur dossier de vidéos.
  var folders = rootFolder_().getFolders();
  while (folders.hasNext()) {
    var f = folders.next();
    var m = f.getName().match(/^(\d{4}-\d{2}-\d{2})?\s*(.*?)\s*\[([a-z0-9]+)\]\s*$/i);
    if (!m || known[m[3]]) continue;
    var c = counts[m[3]] || {};
    list.push({ id: m[3], name: m[2], date: m[1] || '', updatedAt: 0, fromFolder: true, videoCount: c.n || 0, folderId: c.folderId || null });
  }
  return list;
}

function saveEvent_(ev) {
  if (!ev || !cleanId_(ev.id)) return { ok: false, error: 'événement invalide' };
  var lock = LockService.getScriptLock(); lock.waitLock(20000);
  try {
    ev.id = cleanId_(ev.id);
    delete ev.videoCount; delete ev.fromFolder; delete ev.folderId; delete ev.stats;
    var list = readEvents_();
    var i = list.map(function (x) { return x.id; }).indexOf(ev.id);
    if (i >= 0 && (list[i].updatedAt || 0) > (ev.updatedAt || 0)) return { ok: true, kept: list[i] }; // la version du serveur est plus récente
    if (i >= 0) list[i] = ev; else list.push(ev);
    writeEvents_(list);
    // Dossier Drive de l'événement, renommé si le nom ou la date ont changé
    var folder = eventFolder_(ev.id, ev.name, ev.date);
    var wanted = (ev.date ? ev.date + ' ' : '') + String(ev.name || 'Evenement').slice(0, 80) + ' [' + ev.id + ']';
    if (!ev.deleted && folder.getName() !== wanted) folder.setName(wanted);
    return { ok: true };
  } finally { lock.releaseLock(); }
}

function deleteEvent_(id) {
  var lock = LockService.getScriptLock(); lock.waitLock(20000);
  try {
    var list = readEvents_();
    list.forEach(function (x) { if (x.id === cleanId_(id)) { x.deleted = true; x.updatedAt = Date.now(); } });
    writeEvents_(list);
    return { ok: true };
  } finally { lock.releaseLock(); }
}

/** Image d'un événement (cadre, début, fin), rangée dans son dossier. */
function putAsset_(p) {
  var folder = eventFolder_(p.eventId, p.eventName, p.eventDate);
  var name = String(p.field).replace(/[^a-z]/gi, '') + '.png';
  var old = folder.getFilesByName(name);
  while (old.hasNext()) old.next().setTrashed(true);
  var blob = Utilities.newBlob(Utilities.base64Decode(p.data), p.mime || 'image/png', name);
  var file = folder.createFile(blob);
  return { ok: true, fileId: file.getId() };
}

// ---------------- Vidéos (espace organisateur) ----------------
function listVideos_(eventId) {
  var folder = findEventFolder_(eventId);
  if (!folder) return { ok: true, videos: [] };
  var out = [], files = folder.getFilesByType('video/mp4');
  while (files.hasNext()) {
    var f = files.next();
    out.push({ id: f.getName().replace(/\.mp4$/i, ''), fileId: f.getId(), size: f.getSize(), date: f.getDateCreated().getTime(),
      pret: f.getSharingAccess() === DriveApp.Access.ANYONE_WITH_LINK });
  }
  out.sort(function (a, b) { return b.date - a.date; });
  return { ok: true, videos: out, folderId: folder.getId() };
}

function deleteVideos_(eventId, fileIds) {
  var folder = findEventFolder_(eventId);
  if (!folder) return { ok: false, error: 'dossier introuvable' };
  var n = 0;
  fileIds.forEach(function (id) {
    var f = DriveApp.getFileById(id), parents = f.getParents();
    // Sécurité : on ne supprime que des vidéos de ce dossier d'événement
    if (parents.hasNext() && parents.next().getId() === folder.getId()) { f.setTrashed(true); n++; }
  });
  return { ok: true, supprimees: n };
}

function putVideo_(p) {
  var folder = eventFolder_(p.eventId, p.eventName, p.eventDate);
  var id = cleanId_(p.videoId) || Utilities.getUuid().replace(/-/g, '').slice(0, 10);
  var f = folder.createFile(Utilities.newBlob(Utilities.base64Decode(p.data), 'video/mp4', id + '.mp4'));
  f.setSharing(DriveApp.Access.ANYONE_WITH_LINK, DriveApp.Permission.VIEW);
  return { ok: true, fileId: f.getId() };
}

// ---------------- Compteurs (vues, téléchargements, partages) ----------------
function incStat_(eventId, cle) {
  if (!cle) return;
  var lock = LockService.getScriptLock();
  try { lock.waitLock(5000); } catch (e) { return; }
  try {
    var props = PropertiesService.getScriptProperties();
    var k = 'stat_' + cleanId_(eventId);
    var o = JSON.parse(props.getProperty(k) || '{}');
    o[cle] = (o[cle] || 0) + 1;
    props.setProperty(k, JSON.stringify(o));
  } finally { lock.releaseLock(); }
}

function allStats_() {
  var all = PropertiesService.getScriptProperties().getProperties(), out = {};
  Object.keys(all).forEach(function (k) { if (k.indexOf('stat_') === 0) { try { out[k.slice(5)] = JSON.parse(all[k]); } catch (e) {} } });
  return out;
}

// ---------------- Connexion par mail ----------------
var SESSION_JOURS = 30;

function proprietaire_() { return String(Session.getEffectiveUser().getEmail() || '').toLowerCase(); }

function admins_() {
  var l = (PropertiesService.getScriptProperties().getProperty('ADMINS') || '').toLowerCase().split(',');
  l.push(proprietaire_());
  return l.map(function (x) { return x.trim(); }).filter(String);
}

function propre_(email) { return String(email || '').trim().toLowerCase(); }

function authRequest_(email) {
  email = propre_(email);
  if (!/^[^@\s]+@[^@\s]+\.[a-z]{2,}$/.test(email)) return { ok: false, error: 'adresse mail invalide' };
  var props = PropertiesService.getScriptProperties();
  if (admins_().indexOf(email) < 0) {
    // Inscription : demande d'accès envoyée au propriétaire
    var jeton = Utilities.getUuid().replace(/-/g, '');
    props.setProperty('demande_' + jeton, email);
    var lien = ScriptApp.getService().getUrl() + '?approuver=' + jeton;
    MailApp.sendEmail({
      to: proprietaire_(),
      subject: 'VarOrga 360 : demande d\'accès de ' + email,
      htmlBody: '<p><b>' + email + '</b> demande l\'accès à l\'espace organisateur VarOrga 360.</p>' +
        '<p><a href="' + lien + '" style="background:#2E7BBF;color:#fff;padding:10px 18px;border-radius:8px;text-decoration:none">Autoriser cet accès</a></p>' +
        '<p>Si tu ne connais pas cette personne, ignore ce mail.</p>'
    });
    return { ok: true, attente: true };
  }
  var code = String(Math.floor(100000 + Math.random() * 900000));
  CacheService.getScriptCache().put('code_' + email, code, 600);
  MailApp.sendEmail({
    to: email,
    subject: 'VarOrga 360 : ton code de connexion ' + code,
    htmlBody: '<p>Ton code de connexion à l\'espace organisateur VarOrga 360 :</p><p style="font-size:28px;font-weight:bold;letter-spacing:4px">' + code + '</p><p>Il est valable 10 minutes.</p>'
  });
  return { ok: true };
}

function authVerify_(email, code) {
  email = propre_(email);
  var cache = CacheService.getScriptCache();
  var bon = cache.get('code_' + email);
  if (!bon || String(code).trim() !== bon) return { ok: false, error: 'code incorrect ou expiré' };
  cache.remove('code_' + email);
  var props = PropertiesService.getScriptProperties();
  // Ménage des sessions expirées
  var all = props.getProperties(), now = Date.now();
  Object.keys(all).forEach(function (k) { if (k.indexOf('sess_') === 0 && Number(all[k].split('|')[1]) < now) props.deleteProperty(k); });
  var session = Utilities.getUuid().replace(/-/g, '');
  props.setProperty('sess_' + session, email + '|' + (now + SESSION_JOURS * 86400000));
  return { ok: true, session: session, email: email };
}

function sessionEmail_(session) {
  if (!session) return null;
  var v = PropertiesService.getScriptProperties().getProperty('sess_' + String(session).replace(/[^a-z0-9]/gi, ''));
  if (!v) return null;
  var parts = v.split('|');
  if (Number(parts[1]) < Date.now()) return null;
  return admins_().indexOf(parts[0]) >= 0 ? parts[0] : null;
}

function approuver_(jeton) {
  var props = PropertiesService.getScriptProperties();
  var cle = 'demande_' + String(jeton).replace(/[^a-z0-9]/gi, '');
  var email = props.getProperty(cle);
  var msg;
  if (!email) msg = 'Demande introuvable ou déjà traitée.';
  else {
    var l = (props.getProperty('ADMINS') || '').split(',').filter(String);
    if (l.indexOf(email) < 0) l.push(email);
    props.setProperty('ADMINS', l.join(','));
    props.deleteProperty(cle);
    msg = 'Accès accordé à ' + email + '. Cette personne peut maintenant se connecter avec son adresse mail.';
  }
  return HtmlService.createHtmlOutput('<div style="font-family:sans-serif;text-align:center;padding:40px"><h2 style="color:#2E7BBF">VarOrga 360</h2><p>' + msg + '</p></div>');
}

/** À lancer une fois depuis l'éditeur pour autoriser l'accès au Drive. */
function autoriser() {
  rootFolder_();
  UrlFetchApp.fetch('https://www.googleapis.com/drive/v3/about?fields=user', {
    headers: { Authorization: 'Bearer ' + ScriptApp.getOAuthToken() }
  });
  MailApp.getRemainingDailyQuota();
  Logger.log('OK, dossier ' + ROOT_NAME + ' prêt. SECRET réglé : ' + (secret_() ? 'oui' : 'NON'));
}

// ======================= Magnific (banque d'images) =======================
var MAGNIFIC_API = 'https://api.magnific.com';

function magnificKey_() {
  var k = PropertiesService.getScriptProperties().getProperty('MAGNIFIC_KEY');
  if (!k) throw new Error('Clé Magnific absente : ajoute la propriété MAGNIFIC_KEY dans les paramètres du projet Apps Script.');
  return String(k).trim();
}

function magnificFetch_(chemin) {
  var cle = magnificKey_();
  // Adresse Magnific, puis l'ancienne adresse Freepik (clés créées avant le changement de nom)
  var essais = [
    { url: MAGNIFIC_API, entete: 'x-magnific-api-key' },
    { url: 'https://api.freepik.com', entete: 'x-freepik-api-key' }
  ];
  var r, code, txt;
  for (var i = 0; i < essais.length; i++) {
    var h = { 'Accept-Language': 'fr-FR', Accept: 'application/json' };
    h[essais[i].entete] = cle;
    r = UrlFetchApp.fetch(essais[i].url + chemin, { headers: h, muteHttpExceptions: true });
    code = r.getResponseCode(); txt = r.getContentText();
    if (code !== 401) break;
  }
  var detail = '';
  try { detail = (JSON.parse(txt).message || '').slice(0, 160); } catch (e) {}
  if (code === 401) throw new Error('Magnific refuse la clé (401' + (detail ? ' : ' + detail : '') + '). Recopie la clé MAGNIFIC_KEY depuis la page « API Keys » de Magnific (' + cle.length + ' caractères enregistrés).');
  if (code === 403) throw new Error('Magnific refuse l\'accès (403' + (detail ? ' : ' + detail : '') + '). Vérifie que ton abonnement inclut l\'API.');
  if (code === 429) throw new Error('Trop de demandes à Magnific pour le moment (limite du jour ?). Réessaie plus tard.');
  if (code !== 200) throw new Error('Magnific ' + code + ' : ' + (detail || txt.slice(0, 200)));
  return JSON.parse(txt);
}

/** p.term, p.kind = vector | photo | icon, p.page */
function magnificSearch_(p) {
  var term = String(p.term || '').trim();
  if (!term) return { ok: false, error: 'mot recherché vide' };
  var page = Math.max(1, Math.min(100, Number(p.page) || 1));
  var q = '?term=' + encodeURIComponent(term) + '&page=' + page;
  var items = [], last = 1;
  if (p.kind === 'icon') {
    var j = magnificFetch_('/v1/icons' + q + '&per_page=40&thumbnail_size=256');
    (j.data || []).forEach(function (x) {
      var th = (x.thumbnails || [])[0] || {};
      items.push({ id: x.id, kind: 'icon', titre: x.name || '', vignette: th.url || '', premium: x.free_svg === false });
    });
    last = ((j.meta || {}).pagination || {}).last_page || 1;
  } else {
    var type = p.kind === 'photo' ? 'photo' : 'vector';
    var j2 = magnificFetch_('/v1/resources' + q + '&limit=40&filters[content_type][' + type + ']=1');
    (j2.data || []).forEach(function (x) {
      var lic = (x.licenses || []).map(function (l) { return l.type; });
      items.push({ id: x.id, kind: type, titre: x.title || '', vignette: ((x.image || {}).source || {}).url || '', premium: lic.indexOf('premium') >= 0 });
    });
    var m = j2.meta || {};
    last = m.last_page || (m.pagination || {}).last_page || 1;
  }
  return { ok: true, items: items, page: page, dernierePage: last };
}

/** Télécharge un visuel et le renvoie en base64 (PNG ou JPG utilisable dans l'éditeur). */
function magnificGet_(p) {
  var id = String(p.id || '').replace(/[^0-9]/g, '');
  if (!id) return { ok: false, error: 'identifiant manquant' };
  var url;
  if (p.kind === 'icon') {
    url = lienMagnific_(magnificFetch_('/v1/icons/' + id + '/download?format=png&png_size=512'));
  } else if (p.kind === 'photo') {
    url = lienMagnific_(magnificFetch_('/v1/resources/' + id + '/download?image_size=large'));
  } else {
    // Dessin vectoriel : on essaie d'abord un PNG (fond transparent), sinon le fichier normal
    try { url = lienMagnific_(magnificFetch_('/v1/resources/' + id + '/download/png')); } catch (e) { url = null; }
    if (!url) url = lienMagnific_(magnificFetch_('/v1/resources/' + id + '/download'));
  }
  if (!url) return { ok: false, error: 'Magnific n\'a pas donné de lien de téléchargement' };
  var blob = UrlFetchApp.fetch(url, { muteHttpExceptions: true, followRedirects: true }).getBlob();
  var image = imageDepuis_(blob, url);
  if (!image) return { ok: false, error: 'Ce visuel n\'existe qu\'en format de logiciel de dessin (AI/EPS), pas utilisable ici. Choisis-en un autre.' };
  if (image.getBytes().length > 15 * 1024 * 1024) return { ok: false, error: 'image trop lourde' };
  return { ok: true, mime: image.getContentType(), data: Utilities.base64Encode(image.getBytes()) };
}

function lienMagnific_(j) {
  var d = j && j.data;
  if (Array.isArray(d)) d = d[0];
  if (!d) return null;
  return d.signed_url || d.url || null;
}

/** Garde une image PNG/JPG : directement, ou la plus grande trouvée dans un zip. */
function imageDepuis_(blob, url) {
  var nom = String(url).split('?')[0].toLowerCase();
  var type = String(blob.getContentType() || '').toLowerCase();
  if (/image\/(png|jpe?g|webp)/.test(type) || /\.(png|jpe?g|webp)$/.test(nom)) {
    if (!/image\//.test(type)) blob.setContentType(/\.png$/.test(nom) ? 'image/png' : 'image/jpeg');
    return blob;
  }
  if (/zip/.test(type) || /\.zip$/.test(nom)) {
    blob.setContentType('application/zip');
    var meilleur = null, taille = 0, pngVu = false;
    Utilities.unzip(blob).forEach(function (f) {
      var n = String(f.getName()).toLowerCase(), t = f.getBytes().length;
      var png = /\.png$/.test(n), jpg = /\.jpe?g$/.test(n);
      if (!png && !jpg) return;
      // un PNG (transparent) passe avant un JPG
      if ((png && !pngVu) || (png === pngVu && t > taille)) {
        meilleur = f; taille = t; if (png) pngVu = true;
        f.setContentType(png ? 'image/png' : 'image/jpeg');
      }
    });
    return meilleur;
  }
  return null;
}

// ======================= Musiques du Drive =======================
var MUSIQUES_DOSSIER = 'VARORGA MP3';
var MUSIQUE_MAX = 25 * 1024 * 1024;

function dossierMusiques_() {
  var it = DriveApp.getFoldersByName(MUSIQUES_DOSSIER);
  while (it.hasNext()) { var f = it.next(); if (!f.isTrashed()) return f; }
  return null;
}

/** Tous les MP3 / M4A du dossier et de ses sous-dossiers (PHOTOBOOTH en premier). */
function listMusiques_() {
  var racine = dossierMusiques_();
  if (!racine) return { ok: false, error: 'dossier « ' + MUSIQUES_DOSSIER + ' » introuvable sur le Drive' };
  var out = [];
  (function parcourir(dossier, chemin, profondeur) {
    var fs = dossier.getFiles();
    while (fs.hasNext()) {
      var f = fs.next();
      if (!/\.(mp3|m4a|aac|wav|ogg)$/i.test(f.getName())) continue;
      out.push({ id: f.getId(), nom: f.getName().replace(/\.[^.]+$/, ''), dossier: chemin, taille: f.getSize() });
    }
    if (profondeur > 2) return;
    var ds = dossier.getFolders();
    while (ds.hasNext()) { var d = ds.next(); parcourir(d, chemin ? chemin + ' / ' + d.getName() : d.getName(), profondeur + 1); }
  })(racine, '', 0);
  out.sort(function (a, b) {
    var pa = /photobooth/i.test(a.dossier) ? 0 : 1, pb = /photobooth/i.test(b.dossier) ? 0 : 1;
    return pa - pb || a.dossier.localeCompare(b.dossier) || a.nom.localeCompare(b.nom);
  });
  return { ok: true, dossierUrl: racine.getUrl(), musiques: out };
}

function getMusique_(fileId) {
  var f = DriveApp.getFileById(String(fileId || ''));
  // Sécurité : seulement des fichiers rangés sous VARORGA MP3
  var racine = dossierMusiques_(), ok = false, parents = f.getParents(), n = 0;
  while (parents.hasNext() && !ok && n < 6) {
    var d = parents.next(); n++;
    for (var k = 0; d && k < 5; k++) {
      if (racine && d.getId() === racine.getId()) { ok = true; break; }
      var pp = d.getParents(); d = pp.hasNext() ? pp.next() : null;
    }
  }
  if (!ok) return { ok: false, error: 'fichier hors du dossier des musiques' };
  if (f.getSize() > MUSIQUE_MAX) return { ok: false, error: 'musique trop lourde (' + Math.round(f.getSize() / 1048576) + ' Mo, 25 Mo max) : c\'est sans doute une compilation entière, prends une piste découpée' };
  var b = f.getBlob();
  return { ok: true, nom: f.getName().replace(/\.[^.]+$/, ''), mime: b.getContentType(), data: Utilities.base64Encode(b.getBytes()) };
}
