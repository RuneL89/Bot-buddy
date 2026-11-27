import { execFileSync } from 'node:child_process';
import { existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { McpServer } from '@modelcontextprotocol/sdk/server/mcp.js';
import { StdioServerTransport } from '@modelcontextprotocol/sdk/server/stdio.js';
import { z } from 'zod';

const server = new McpServer({ name: 'botbuddy-desktop', version: '0.1.0' });
const local = process.env.LOCALAPPDATA || path.join(os.homedir(), 'AppData', 'Local');
const shotDir = path.join(local, 'Bot Buddy', 'screenshots');
mkdirSync(shotDir, { recursive: true });

function ps(script, env = {}) {
  return execFileSync(
    'powershell.exe',
    ['-NoProfile', '-NonInteractive', '-ExecutionPolicy', 'Bypass', '-Command', script],
    { encoding: 'utf8', windowsHide: true, timeout: 30000, env: { ...process.env, ...env } },
  ).trim();
}

function text(value) {
  return { content: [{ type: 'text', text: typeof value === 'string' ? value : JSON.stringify(value) }] };
}

function fail(message) {
  return { isError: true, content: [{ type: 'text', text: message }] };
}

const MOUSE_TYPE = `Add-Type -MemberDefinition '[DllImport("user32.dll")] public static extern bool SetCursorPos(int X,int Y); [DllImport("user32.dll")] public static extern void mouse_event(uint f,uint dx,uint dy,uint d,int e);' -Name U -Namespace W;`;

server.tool('screenshot', 'Capture the current desktop and return the image.', {}, async () => {
  const file = path.join(shotDir, `shot-${Date.now()}.png`);
  ps(
    `Add-Type -AssemblyName System.Windows.Forms,System.Drawing; $vs=[System.Windows.Forms.SystemInformation]::VirtualScreen; $bmp=New-Object System.Drawing.Bitmap($vs.Width,$vs.Height); $g=[System.Drawing.Graphics]::FromImage($bmp); $g.CopyFromScreen($vs.X,$vs.Y,0,0,$bmp.Size); $bmp.Save('${file.replace(/'/g, "''")}',[System.Drawing.Imaging.ImageFormat]::Png); $g.Dispose(); $bmp.Dispose()`,
  );
  const data = readFileSync(file).toString('base64');
  return {
    content: [
      { type: 'text', text: `Screenshot saved to ${file}` },
      { type: 'image', data, mimeType: 'image/png' },
    ],
  };
});

server.tool('list_windows', 'List visible windows (process, title, id).', {}, async () => {
  const json = ps(
    'Get-Process | Where-Object { $_.MainWindowTitle } | Select-Object Id,ProcessName,MainWindowTitle | ConvertTo-Json -Compress',
  );
  return text(json || '[]');
});

server.tool(
  'focus_window',
  'Bring a window to the foreground by (partial) title.',
  { title: z.string() },
  async ({ title }) => {
    const result = ps(
      `$w = New-Object -ComObject WScript.Shell; if ($w.AppActivate($env:BOTBUDDY_TITLE)) { 'focused' } else { 'not-found' }`,
      { BOTBUDDY_TITLE: title },
    );
    return text(result);
  },
);

server.tool(
  'click',
  'Click at screen coordinates (left/right/double).',
  {
    x: z.number().int().min(0),
    y: z.number().int().min(0),
    button: z.enum(['left', 'right', 'double']).default('left'),
  },
  async ({ x, y, button }) => {
    const flags =
      button === 'right'
        ? '0x0008,0x0010'
        : button === 'double'
          ? '0x0002,0x0004,0x0002,0x0004'
          : '0x0002,0x0004';
    const calls = flags
      .split(',')
      .map((flag) => `[W.U]::mouse_event(${flag},0,0,0,0)`)
      .join('; ');
    ps(`${MOUSE_TYPE} [W.U]::SetCursorPos(${x},${y}); Start-Sleep -Milliseconds 80; ${calls}`);
    return text({ clicked: { x, y, button } });
  },
);

server.tool(
  'type_text',
  'Type text into the foreground window (uses the clipboard and Ctrl+V).',
  { text: z.string().max(20000) },
  async ({ text: value }) => {
    ps(
      `Add-Type -AssemblyName System.Windows.Forms; Set-Clipboard -Value $env:BOTBUDDY_TEXT; Start-Sleep -Milliseconds 120; [System.Windows.Forms.SendKeys]::SendWait('^v')`,
      { BOTBUDDY_TEXT: value },
    );
    return text({ typed: value.length });
  },
);

server.tool(
  'press_key',
  'Send a key or key combination to the foreground window (SendKeys syntax, e.g. {ENTER}, ^s, %{F4}).',
  { keys: z.string() },
  async ({ keys }) => {
    ps(`Add-Type -AssemblyName System.Windows.Forms; [System.Windows.Forms.SendKeys]::SendWait($env:BOTBUDDY_KEYS)`, {
      BOTBUDDY_KEYS: keys,
    });
    return text({ sent: keys });
  },
);

server.tool(
  'launch_app',
  'Launch a native app or open a file/URL with the default handler.',
  { target: z.string() },
  async ({ target }) => {
    ps('Start-Process -FilePath $env:BOTBUDDY_TARGET', { BOTBUDDY_TARGET: target });
    return text({ launched: target });
  },
);

server.tool('clipboard_read', 'Read the clipboard.', {}, async () => {
  const value = ps('Get-Clipboard -Raw');
  return text(value);
});

server.tool(
  'clipboard_write',
  'Write text to the clipboard.',
  { text: z.string().max(20000) },
  async ({ text: value }) => {
    ps('Set-Clipboard -Value $env:BOTBUDDY_TEXT', { BOTBUDDY_TEXT: value });
    return text({ ok: true });
  },
);

server.tool('desktop_locked', 'Check whether the interactive desktop is locked.', {}, async () => {
  const result = ps(
    'Add-Type -AssemblyName System.Windows.Forms; if ([System.Windows.Forms.SystemInformation]::UserInteractive) { "interactive" } else { "locked" }',
  );
  return text(result);
});

await server.connect(new StdioServerTransport());
