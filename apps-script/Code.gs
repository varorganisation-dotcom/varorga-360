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
    if (!secret_() || p.secret !== secret_()) return json_({ ok: false, error: 'code secret incorrect' });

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
      return json_({ ok: true });
    }

    // ---------- Événements partagés entre le PC (back-office) et le téléphone ----------
    if (p.action === 'events.list') return json_({ ok: true, events: listEvents_() });
    if (p.action === 'events.save') return json_(saveEvent_(p.event));
    if (p.action === 'events.delete') return json_(deleteEvent_(p.id));
    if (p.action === 'asset.put') return json_(putAsset_(p));
    if (p.action === 'asset.get') {
      var blob = DriveApp.getFileById(p.fileId).getBlob();
      return json_({ ok: true, mime: blob.getContentType(), data: Utilities.base64Encode(blob.getBytes()) });
    }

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
  var eventId = cleanId_(e.parameter.e);
  var videoId = cleanId_(e.parameter.v);
  if (!eventId) return json_({ ok: false, error: 'événement manquant' });
  var folder = findEventFolder_(eventId);
  if (!folder) return json_({ ok: true, event: null, videos: [], ready: false });

  var title = folder.getName().replace(/\s*\[[^\]]*\]\s*$/, '');
  if (videoId) {
    var it = folder.getFilesByName(videoId + '.mp4');
    if (!it.hasNext()) return json_({ ok: true, event: title, ready: false });
    var f = it.next();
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
  list.forEach(function (ev) { var c = counts[ev.id] || {}; ev.videoCount = c.n || 0; ev.folderId = c.folderId || null; known[ev.id] = true; });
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
    delete ev.videoCount; delete ev.fromFolder; delete ev.folderId;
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

/** À lancer une fois depuis l'éditeur pour autoriser l'accès au Drive. */
function autoriser() {
  rootFolder_();
  UrlFetchApp.fetch('https://www.googleapis.com/drive/v3/about?fields=user', {
    headers: { Authorization: 'Bearer ' + ScriptApp.getOAuthToken() }
  });
  Logger.log('OK, dossier ' + ROOT_NAME + ' prêt. SECRET réglé : ' + (secret_() ? 'oui' : 'NON'));
}
