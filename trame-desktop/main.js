// Trame pour ordinateur : une fenêtre qui affiche la page de Trame, avec fichiers et mises à jour.
const { app, BrowserWindow, ipcMain, dialog, shell, protocol, net, clipboard } = require('electron');
const path = require('path');
const fs = require('fs');
const os = require('os');
const { spawn } = require('child_process');

const BASE = 'https://github.com/Yvanov40/public2/releases/download/trame/';
const SHELL = require('./shell.json').shell;
const PLATFORM = { win32: 'windows', darwin: 'mac', linux: 'linux' }[process.platform] || process.platform;

// Adresse stable trame://app/ : les documents enregistrés restent les mêmes quand la page est mise à jour
protocol.registerSchemesAsPrivileged([{ scheme: 'trame', privileges: { standard: true, secure: true, supportFetchAPI: true } }]);

const bundled = path.join(__dirname, 'app');
const userWeb = () => path.join(app.getPath('userData'), 'web');
const ver = d => { try { return parseInt(fs.readFileSync(path.join(d, 'version.txt'), 'utf8'), 10) || 0; } catch { return 0; } };
const webDir = () => (fs.existsSync(path.join(userWeb(), 'index.html')) && ver(userWeb()) > ver(bundled)) ? userWeb() : bundled;

let win = null;
let pendingFile = process.argv.slice(1).find(a => a.endsWith('.trame')) || null;

if (!app.requestSingleInstanceLock()) app.quit();
app.on('second-instance', (_e, argv) => {
  const f = argv.find(a => a.endsWith('.trame'));
  if (f) openInPage(f);
  if (win) { if (win.isMinimized()) win.restore(); win.focus(); }
});
app.on('open-file', (e, f) => { e.preventDefault(); if (win) openInPage(f); else pendingFile = f; });

function openInPage(f) {
  try {
    const t = fs.readFileSync(f, 'utf8');
    win.webContents.executeJavaScript(`window.trameOpenText&&trameOpenText(${JSON.stringify(t)})`);
  } catch {}
}

function create() {
  win = new BrowserWindow({
    width: 1360, height: 900, minWidth: 380, minHeight: 500,
    title: 'Trame', backgroundColor: '#ffffff', autoHideMenuBar: true,
    webPreferences: { preload: path.join(__dirname, 'preload.js'), contextIsolation: true, sandbox: true }
  });
  win.loadURL('trame://app/index.html');
  win.webContents.setWindowOpenHandler(({ url }) => { if (/^https?:/.test(url)) shell.openExternal(url); return { action: 'deny' }; });
  win.webContents.on('will-navigate', (e, url) => { if (!url.startsWith('trame://')) { e.preventDefault(); if (/^https?:/.test(url)) shell.openExternal(url); } });
  win.webContents.on('did-finish-load', () => { if (pendingFile) { openInPage(pendingFile); pendingFile = null; } });
}

app.whenReady().then(() => {
  protocol.handle('trame', req => {
    const p = new URL(req.url).pathname;
    if (p === '/' || p === '/index.html') {
      return new Response(fs.readFileSync(path.join(webDir(), 'index.html')), { headers: { 'content-type': 'text/html; charset=utf-8' } });
    }
    return new Response('', { status: 404 });
  });
  create();
  app.on('activate', () => { if (!BrowserWindow.getAllWindows().length) create(); });
});
app.on('window-all-closed', () => { if (process.platform !== 'darwin') app.quit(); });

async function get(url) {
  const r = await net.fetch(url, { cache: 'no-store', headers: { 'User-Agent': 'Trame' } });
  if (!r.ok) throw new Error('HTTP ' + r.status);
  return r;
}
const remote = async () => (await get(BASE + 'trame-version.json')).json();

ipcMain.handle('info', () => ({ platform: PLATFORM, shell: SHELL, web: ver(webDir()) }));

ipcMain.handle('check', async () => {
  const j = await remote();
  const min = j.minShell ?? j.shell;
  return { web: j.web > ver(webDir()) && SHELL >= min, webVersion: j.web, app: j.shell > SHELL, appVersion: j.shell };
});

ipcMain.handle('applyWeb', async () => {
  const j = await remote();
  const html = Buffer.from(await (await get(BASE + 'trame.html')).arrayBuffer());
  if (!/^\s*<!DOCTYPE html/i.test(html.subarray(0, 200).toString())) throw new Error('fichier incorrect');
  const d = userWeb();
  fs.mkdirSync(d, { recursive: true });
  fs.writeFileSync(path.join(d, 'index.tmp'), html);
  fs.renameSync(path.join(d, 'index.tmp'), path.join(d, 'index.html'));
  fs.writeFileSync(path.join(d, 'version.txt'), String(j.web));
  setTimeout(() => win && win.reload(), 300);
  return true;
});

async function download(name, dest) {
  const buf = Buffer.from(await (await get(BASE + name)).arrayBuffer());
  if (buf.length < 1e6) throw new Error('fichier incomplet');
  fs.writeFileSync(dest, buf);
  return dest;
}

ipcMain.handle('installApp', async () => {
  if (process.platform === 'win32') {
    // Installation silencieuse par-dessus l'ancienne version, puis Trame redémarre
    const f = await download('Trame-Setup.exe', path.join(os.tmpdir(), 'Trame-Setup.exe'));
    spawn(f, ['/S', '--force-run'], { detached: true, stdio: 'ignore' }).unref();
    setTimeout(() => app.quit(), 500);
    return { message: 'Installation de la nouvelle version…' };
  }
  if (process.platform === 'linux' && process.env.APPIMAGE) {
    const tmp = process.env.APPIMAGE + '.new';
    await download('Trame.AppImage', tmp);
    fs.chmodSync(tmp, 0o755);
    fs.renameSync(tmp, process.env.APPIMAGE);
    app.relaunch(); app.exit(0);
    return {};
  }
  if (process.platform === 'darwin') {
    const name = process.arch === 'arm64' ? 'Trame-mac-arm64.dmg' : 'Trame-mac-x64.dmg';
    const f = await download(name, path.join(app.getPath('downloads'), name));
    await shell.openPath(f);
    return { message: 'Glissez Trame dans Applications et remplacez l\'ancienne version, puis rouvrez Trame.' };
  }
  shell.openExternal('https://github.com/Yvanov40/public2/releases/tag/trame');
  return { message: 'Téléchargez la nouvelle version depuis la page qui vient de s\'ouvrir.' };
});

ipcMain.handle('save', async (_e, name, text) => {
  const r = await dialog.showSaveDialog(win, {
    defaultPath: path.join(app.getPath('documents'), name),
    filters: [{ name: 'Document Trame', extensions: ['trame'] }]
  });
  if (r.canceled || !r.filePath) return false;
  fs.writeFileSync(r.filePath, text, 'utf8');
  return true;
});

ipcMain.handle('open', async () => {
  const r = await dialog.showOpenDialog(win, {
    properties: ['openFile'],
    filters: [{ name: 'Document Trame', extensions: ['trame', 'json'] }]
  });
  if (r.canceled || !r.filePaths[0]) return null;
  return fs.readFileSync(r.filePaths[0], 'utf8');
});

ipcMain.handle('pdf', async (_e, name, landscape) => {
  const r = await dialog.showSaveDialog(win, {
    defaultPath: path.join(app.getPath('documents'), name),
    filters: [{ name: 'PDF', extensions: ['pdf'] }]
  });
  if (r.canceled || !r.filePath) return false;
  const data = await win.webContents.printToPDF({ pageSize: 'A4', landscape: !!landscape, printBackground: true, preferCSSPageSize: true, margins: { marginType: 'none' } });
  fs.writeFileSync(r.filePath, data);
  shell.openPath(r.filePath);
  return true;
});

ipcMain.handle('pdfData', async (_e, landscape) => {
  const data = await win.webContents.printToPDF({ pageSize: 'A4', landscape: !!landscape, printBackground: true, preferCSSPageSize: true, margins: { marginType: 'none' } });
  return Buffer.from(data).toString('base64');
});

ipcMain.handle('saveBin', async (_e, name, b64, mime) => {
  const ext = path.extname(name).slice(1) || 'bin';
  const r = await dialog.showSaveDialog(win, {
    defaultPath: path.join(app.getPath('documents'), name),
    filters: [{ name: ext.toUpperCase(), extensions: [ext] }]
  });
  if (r.canceled || !r.filePath) return false;
  fs.writeFileSync(r.filePath, Buffer.from(b64, 'base64'));
  if (mime === 'application/pdf') shell.openPath(r.filePath);
  return true;
});

ipcMain.handle('copy', (_e, t) => { clipboard.writeText(String(t)); return true; });
