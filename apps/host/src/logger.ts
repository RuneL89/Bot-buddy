import path from 'node:path';
import pino from 'pino';
import { logsDir } from './paths.js';

export const log = pino(
  {
    level: process.env.BOTBUDDY_LOG_LEVEL ?? 'info',
    base: { app: 'botbuddy-host' },
    redact: {
      paths: [
        '*.password',
        '*.token',
        '*.apiKey',
        '*.authorization',
        '*.cvv',
        '*.cardNumber',
        '*.refresh_token',
        '*.access_token',
      ],
      censor: '[redacted]',
    },
  },
  pino.destination({ dest: path.join(logsDir, 'host.log'), sync: true }),
);
