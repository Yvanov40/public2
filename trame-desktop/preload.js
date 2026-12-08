const { contextBridge, ipcRenderer } = require('electron');
contextBridge.exposeInMainWorld('TrameApp', {
  info: () => ipcRenderer.invoke('info'),
  checkUpdate: () => ipcRenderer.invoke('check'),
  applyWeb: () => ipcRenderer.invoke('applyWeb'),
  installApp: () => ipcRenderer.invoke('installApp'),
  saveFile: (name, text) => ipcRenderer.invoke('save', name, text),
  openFile: () => ipcRenderer.invoke('open'),
  copy: text => ipcRenderer.invoke('copy', text)
});
