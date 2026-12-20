#!/usr/bin/env node
// VCC bridge for the Claude desktop app: a stdio MCP server that forwards each JSON-RPC line to the
// VCC Fabric mod's endpoint on 127.0.0.1. No dependencies; runs on the Node that ships with the Claude app.
// The mod writes ~/.vcc/bridge.json ({port, tokenFile}) every time Minecraft starts; this reads it per request,
// so it works whichever port the game picked and whether Claude or Minecraft started first.
'use strict';
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const http = require('node:http');
const readline = require('node:readline');

const HOME = process.env.VCC_HOME || os.homedir();
const NOT_RUNNING = "Minecraft isn't running with the VCC mod. Start Minecraft (the title screen is enough), then try again.";

function log(msg) {
  process.stderr.write('[vcc-bridge] ' + msg + '\n');
}

function write(obj) {
  process.stdout.write((typeof obj === 'string' ? obj.replace(/[\r\n]+/g, ' ') : JSON.stringify(obj)) + '\n');
}

function reply(id, message) {
  if (id === undefined) return; // notifications get no reply
  write({ jsonrpc: '2.0', id, error: { code: -32000, message } });
}

function readConfig() {
  const file = path.join(HOME, '.vcc', 'bridge.json');
  const cfg = JSON.parse(fs.readFileSync(file, 'utf8'));
  return { port: Number(cfg.port) || 25710, tokenFile: cfg.tokenFile };
}

function forward(line) {
  let id;
  try {
    const parsed = JSON.parse(line);
    if (parsed && typeof parsed === 'object' && !Array.isArray(parsed)) id = parsed.id;
  } catch (_) {
    // the game answers with a parse error itself
  }
  return new Promise((resolve) => {
    let cfg;
    let token;
    try {
      cfg = readConfig();
    } catch (_) {
      reply(id, NOT_RUNNING + ' (No ~/.vcc/bridge.json yet: the mod creates it when Minecraft starts.)');
      return resolve();
    }
    try {
      token = fs.readFileSync(cfg.tokenFile, 'ascii').trim();
    } catch (_) {
      reply(id, 'Token file not found: ' + cfg.tokenFile + '. Start Minecraft with the VCC mod once to create it.');
      return resolve();
    }
    const body = Buffer.from(line, 'utf8');
    const req = http.request({
      host: '127.0.0.1',
      port: cfg.port,
      path: '/mcp',
      method: 'POST',
      timeout: 120000,
      headers: {
        'Content-Type': 'application/json',
        Accept: 'application/json, text/event-stream',
        Authorization: 'Bearer ' + token,
        'Content-Length': body.length,
      },
    }, (res) => {
      let text = '';
      res.setEncoding('utf8');
      res.on('data', (c) => (text += c));
      res.on('end', () => {
        const t = text.trim();
        if (res.statusCode === 202 || (res.statusCode === 200 && t === '')) return resolve();
        if (t.startsWith('{') && t.includes('"jsonrpc"')) {
          write(t);
        } else if (res.statusCode === 401) {
          reply(id, 'The game rejected the token. Restart Minecraft, then try again.');
        } else if (res.statusCode === 403) {
          reply(id, 'The game refused the connection (origin check).');
        } else {
          reply(id, 'The game answered HTTP ' + res.statusCode + '.');
        }
        resolve();
      });
    });
    req.on('timeout', () => {
      req.destroy(new Error('timeout'));
    });
    req.on('error', (e) => {
      if (e.code === 'ECONNREFUSED' || e.code === 'ECONNRESET') reply(id, NOT_RUNNING);
      else if (e.message === 'timeout') reply(id, "The game didn't answer in time.");
      else reply(id, 'Bridge error: ' + e.message);
      log(e.message);
      resolve();
    });
    req.end(body);
  });
}

const pending = new Set();
const rl = readline.createInterface({ input: process.stdin, crlfDelay: Infinity });
rl.on('line', (raw) => {
  const line = raw.trim();
  if (!line) return;
  const p = forward(line).finally(() => pending.delete(p));
  pending.add(p);
});
rl.on('close', () => {
  // Node exits on its own once the in-flight requests finish and their replies are flushed.
  Promise.all([...pending]).then(() => log('stdin closed'));
});
