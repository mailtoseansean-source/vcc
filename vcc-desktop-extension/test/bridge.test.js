// node --test vcc-desktop-extension/test
const test = require('node:test');
const assert = require('node:assert');
const http = require('node:http');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { spawn } = require('node:child_process');

const BRIDGE = path.join(__dirname, '..', 'server', 'index.js');
const TOKEN = 'a'.repeat(43);

/** A stand-in for the mod: checks the token, answers requests, 202s notifications. */
function startFakeGame() {
  return new Promise((resolve) => {
    const srv = http.createServer((req, res) => {
      let body = '';
      req.on('data', (c) => (body += c));
      req.on('end', () => {
        if (req.headers.authorization !== 'Bearer ' + TOKEN) { res.writeHead(401); return res.end(); }
        const msg = JSON.parse(body);
        if (msg.id === undefined) { res.writeHead(202); return res.end(); }
        res.writeHead(200, { 'Content-Type': 'application/json' });
        res.end(JSON.stringify({ jsonrpc: '2.0', id: msg.id, result: { echoed: msg.method } }));
      });
    });
    srv.listen(0, '127.0.0.1', () => resolve(srv));
  });
}

function makeHome(port, token = TOKEN) {
  const home = fs.mkdtempSync(path.join(os.tmpdir(), 'vcc-home-'));
  fs.mkdirSync(path.join(home, '.vcc'));
  const tokenFile = path.join(home, 'token');
  fs.writeFileSync(tokenFile, token + '\n');
  fs.writeFileSync(path.join(home, '.vcc', 'bridge.json'), JSON.stringify({ port, tokenFile }));
  return home;
}

/** Runs the bridge with the given stdin lines and returns its stdout lines. */
function runBridge(home, lines) {
  return new Promise((resolve, reject) => {
    const p = spawn(process.execPath, [BRIDGE], { env: { ...process.env, VCC_HOME: home } });
    let out = '';
    p.stdout.on('data', (d) => (out += d));
    p.on('error', reject);
    p.on('close', () => resolve(out.split('\n').filter((l) => l.trim() !== '')));
    p.stdin.end(lines.join('\n') + '\n');
  });
}

test('relays a request and returns one line', async () => {
  const srv = await startFakeGame();
  const out = await runBridge(makeHome(srv.address().port), ['{"jsonrpc":"2.0","id":1,"method":"tools/list"}']);
  srv.close();
  assert.strictEqual(out.length, 1);
  assert.deepStrictEqual(JSON.parse(out[0]), { jsonrpc: '2.0', id: 1, result: { echoed: 'tools/list' } });
});

test('notifications produce no output', async () => {
  const srv = await startFakeGame();
  const out = await runBridge(makeHome(srv.address().port), ['{"jsonrpc":"2.0","method":"notifications/initialized"}']);
  srv.close();
  assert.deepStrictEqual(out, []);
});

test('game not running gives -32000 with the same id', async () => {
  const srv = await startFakeGame();
  const port = srv.address().port;
  await new Promise((r) => srv.close(r));
  const out = await runBridge(makeHome(port), ['{"jsonrpc":"2.0","id":"x7","method":"ping"}']);
  const r = JSON.parse(out[0]);
  assert.strictEqual(r.id, 'x7');
  assert.strictEqual(r.error.code, -32000);
  assert.match(r.error.message, /Minecraft/);
});

test('wrong token gives an error that names the token', async () => {
  const srv = await startFakeGame();
  const out = await runBridge(makeHome(srv.address().port, 'b'.repeat(43)), ['{"jsonrpc":"2.0","id":3,"method":"ping"}']);
  srv.close();
  const r = JSON.parse(out[0]);
  assert.strictEqual(r.id, 3);
  assert.match(r.error.message.toLowerCase(), /token/);
});

test('no bridge.json yet says to start Minecraft', async () => {
  const home = fs.mkdtempSync(path.join(os.tmpdir(), 'vcc-empty-'));
  const out = await runBridge(home, ['{"jsonrpc":"2.0","id":4,"method":"ping"}']);
  const r = JSON.parse(out[0]);
  assert.strictEqual(r.id, 4);
  assert.match(r.error.message, /Minecraft/);
});

test('several requests are all answered', async () => {
  const srv = await startFakeGame();
  const out = await runBridge(makeHome(srv.address().port), [
    '{"jsonrpc":"2.0","id":1,"method":"ping"}', '', '{"jsonrpc":"2.0","id":2,"method":"tools/list"}', '{"jsonrpc":"2.0","id":3,"method":"ping"}']);
  srv.close();
  assert.deepStrictEqual(out.map((l) => JSON.parse(l).id).sort(), [1, 2, 3]);
});
