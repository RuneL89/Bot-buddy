import { contextBridge, ipcRenderer } from 'electron';

const api = {
  request: (payload: { path: string; method?: string; body?: unknown }) =>
    ipcRenderer.invoke('host:request', payload),
  requestDataUrl: (endpointPath: string) => ipcRenderer.invoke('host:requestDataUrl', endpointPath),
  uploadFiles: (endpointPath: string) => ipcRenderer.invoke('host:uploadFiles', endpointPath),
  downloadFile: (payload: { path: string; suggestedName: string; mode?: 'save' | 'open' }) =>
    ipcRenderer.invoke('host:downloadFile', payload),
  fileUrl: (file: string) => ipcRenderer.invoke('host:fileDataUrl', file),
  getInfo: () => ipcRenderer.invoke('app:info'),
  restartHost: () => ipcRenderer.invoke('host:restart'),
  pickFolder: () => ipcRenderer.invoke('dialog:pickFolder'),
  onEvent: (callback: (event: { event: string; data: any }) => void) => {
    const listener = (_e: unknown, payload: { event: string; data: any }) => callback(payload);
    ipcRenderer.on('host:event', listener);
    return () => ipcRenderer.removeListener('host:event', listener);
  },
  onNavigate: (callback: (tab: string) => void) => {
    const listener = (_e: unknown, tab: string) => callback(tab);
    ipcRenderer.on('navigate', listener);
    return () => ipcRenderer.removeListener('navigate', listener);
  },
  onHostReady: (callback: (info: { version?: string }) => void) => {
    const listener = (_e: unknown, info: { version?: string }) => callback(info);
    ipcRenderer.on('host:ready', listener);
    return () => ipcRenderer.removeListener('host:ready', listener);
  },
  onHostError: (callback: (message: string) => void) => {
    const listener = (_e: unknown, message: string) => callback(message);
    ipcRenderer.on('host:error', listener);
    return () => ipcRenderer.removeListener('host:error', listener);
  },
  window: {
    minimize: () => ipcRenderer.send('window:minimize'),
    maximize: () => ipcRenderer.send('window:maximize'),
    close: () => ipcRenderer.send('window:close'),
  },
};

contextBridge.exposeInMainWorld('botbuddy', api);

export type BotBuddyApi = typeof api;
