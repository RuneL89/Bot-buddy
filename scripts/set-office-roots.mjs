import fs from 'node:fs';

const configPath = 'C:/Users/atavi/.zcode/cli/config.json';
const office = 'C:\\Users\\atavi\\Documents\\Bot Buddy\\Office';
const config = JSON.parse(fs.readFileSync(configPath, 'utf8'));

for (const name of ['pdfcraft', 'photocraft', 'wordcraft', 'deckcraft']) {
  const server = config.mcp?.servers?.[name];
  if (!server) continue;
  server.args = server.args.map((arg) =>
    String(arg).includes('ArtCraftWorkspace') || String(arg).includes('Bot BuddyOffice') ? office : arg,
  );
}

fs.writeFileSync(configPath, `${JSON.stringify(config, null, 2)}\n`);
for (const [name, server] of Object.entries(config.mcp.servers)) {
  if (['pdfcraft', 'photocraft', 'wordcraft', 'deckcraft', 'gridcraft'].includes(name)) {
    console.log(name, JSON.stringify(server.args));
  }
}
