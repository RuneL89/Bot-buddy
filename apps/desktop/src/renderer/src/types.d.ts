export {};

interface BotBuddyHostEvent {
  event: string;
  data: any;
}

declare global {
  interface Window {
    botbuddy: {
      request(payload: { path: string; method?: string; body?: unknown }): Promise<any>;
      requestDataUrl(endpointPath: string): Promise<string | null>;
      uploadFiles(endpointPath: string): Promise<{
        canceled: boolean;
        files: Array<{ name: string; size: number; folder: 'files' }>;
      }>;
      downloadFile(payload: {
        path: string;
        suggestedName: string;
        mode?: 'save' | 'open';
      }): Promise<{ canceled: boolean; savedPath?: string }>;
      fileUrl(file: string): Promise<string>;
      getInfo(): Promise<{
        version: string;
        electron: string;
        node: string;
        platform: string;
        docsHome: string;
      }>;
      pickFolder(): Promise<string | null>;
      restartHost(): Promise<{ ok: boolean; version?: string; error?: string }>;
      onEvent(callback: (event: BotBuddyHostEvent) => void): () => void;
      onNavigate(callback: (tab: string) => void): () => void;
      onHostReady(callback: (info: { version?: string }) => void): () => void;
      onHostError(callback: (message: string) => void): () => void;
      window: {
        minimize(): void;
        maximize(): void;
        close(): void;
      };
    };
  }
}
