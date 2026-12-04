import { mkdirSync } from 'node:fs';
import path from 'node:path';

const localAppData = process.env.LOCALAPPDATA ?? path.join(process.env.USERPROFILE ?? '.', 'AppData', 'Local');
const userProfile = process.env.USERPROFILE ?? '.';

export const appHome = process.env.BOTBUDDY_HOME ?? path.join(localAppData, 'Bot Buddy');
export const docsHome = process.env.BOTBUDDY_DOCS ?? path.join(userProfile, 'Documents', 'Bot Buddy');
export const botsRoot = path.join(docsHome, 'Bots');
export const officeRoot = path.join(docsHome, 'Office');
export const artifactsHome = path.join(docsHome, 'Artifacts');
export const uploadsDir = path.join(docsHome, 'Uploads');

export const dbPath = path.join(appHome, 'botbuddy.sqlite');
export const logsDir = path.join(appHome, 'logs');
export const auditDir = path.join(appHome, 'audit');
export const artifactsDir = path.join(appHome, 'artifacts');
export const screenshotsDir = path.join(appHome, 'screenshots');
export const downloadsDir = path.join(appHome, 'downloads');
export const chromeProfileDir = path.join(appHome, 'ChromeProfile');
export const backupsDir = path.join(appHome, 'backups');
export const secretsDir = path.join(appHome, 'secrets');
export const cacheDir = path.join(appHome, 'cache');
export const runDir = path.join(appHome, 'run');
export const hostFile = path.join(runDir, 'host.json');

export const version = '0.1.0';

export function ensureDirs(): void {
  for (const dir of [
    appHome,
    docsHome,
    botsRoot,
    officeRoot,
    artifactsHome,
    uploadsDir,
    logsDir,
    auditDir,
    artifactsDir,
    screenshotsDir,
    downloadsDir,
    backupsDir,
    secretsDir,
    cacheDir,
    runDir,
  ]) {
    mkdirSync(dir, { recursive: true });
  }
}
