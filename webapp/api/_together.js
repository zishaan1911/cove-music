// Served at /api/together (a rewrite to /api/sync?tg=1: the Hobby plan allows 12 functions).
// Listen together: everyone in a session hears the same song at the same moment.
// The session is one small record (the queue, which song, playing or paused, and where in the song at what
// server time); each device checks in every few seconds and lines itself up with it.
//
// GET  ?code=ABC234&have=<version>   -> {v, room?, people, now}   (room only when it changed since `have`)
// POST {op:'create', state}          -> {code, v, room, people, now}
// POST {op:'set', code, base, state} -> {v, room, now}; 409 with the current room if someone changed it first
// POST {op:'leave', code}            -> {ok}
import crypto from 'node:crypto';
import { readBody, redis, requireSignIn, storeReady } from './_store.js';

const TTL = 6 * 3600; // a session ends 6 hours after the last change
const ALPHA = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789';
const CODE = /^[A-HJ-NP-Z2-9]{6}$/;
const ID = /^[\w-]{1,128}$/;
const HERE = 45_000; // someone counts as here if they checked in within this long
const keys = code => [`tg:${code}`, `tg:${code}:m`];

// Records are stored as "<version>|<json>".
const READ = `local r = redis.call('GET', KEYS[1])
if not r then return false end
redis.call('HSET', KEYS[2], ARGV[1], ARGV[2])
redis.call('EXPIRE', KEYS[2], ${TTL})
local m = redis.call('HGETALL', KEYS[2])
local v = string.match(r, '^(%d+)|')
if v == ARGV[3] then return {v, m} end
return {r, m}`;

const WRITE = `local r = redis.call('GET', KEYS[1])
if not r then return false end
local v = tonumber(string.match(r, '^(%d+)|'))
if tonumber(ARGV[2]) ~= v then return {0, r} end
local doc = tostring(v + 1) .. '|' .. ARGV[1]
redis.call('SET', KEYS[1], doc, 'EX', ${TTL})
redis.call('EXPIRE', KEYS[2], ${TTL})
return {1, doc}`;

const parse = doc => { const i = doc.indexOf('|'); return { v: +doc.slice(0, i), room: JSON.parse(doc.slice(i + 1)) }; };
const tag = sub => crypto.createHash('sha256').update('tg' + sub).digest('base64url').slice(0, 12);

function people(flat, me) {
  const out = [];
  for (let i = 0; i < flat.length; i += 2) {
    try {
      const p = JSON.parse(flat[i + 1]);
      if (Date.now() - p.seen < HERE) out.push({ id: flat[i], name: p.name, picture: p.picture, me: flat[i] === me });
    } catch { /* skip */ }
  }
  return out;
}

function clean(st = {}, user) {
  const queue = Array.isArray(st.queue) ? st.queue.filter(x => typeof x === 'string' && ID.test(x)).slice(0, 500) : [];
  return {
    queue,
    pos: Math.max(0, Math.min(Math.max(0, queue.length - 1), Math.floor(+st.pos || 0))),
    playing: Boolean(st.playing) && queue.length > 0,
    at: Math.max(0, Math.min(86400, +st.at || 0)),
    ts: Date.now(),
    repeat: [0, 1, 2].includes(st.repeat) ? st.repeat : 0,
    auto: Boolean(st.auto),
    by: String(user.name || '').split(' ')[0].slice(0, 40),
    byId: tag(user.sub),
  };
}

export default async function handler(req, res) {
  res.setHeader('cache-control', 'no-store');
  if (!storeReady()) return res.status(503).json({ error: 'not set up' });
  const user = await requireSignIn(req, res);
  if (!user) return;
  const me = tag(user.sub);
  const member = JSON.stringify({ name: String(user.name || 'Someone').slice(0, 60), picture: user.picture || '', seen: Date.now() });
  try {
    if (req.method === 'GET') {
      const code = String(req.query?.code || '').toUpperCase();
      if (!CODE.test(code)) return res.status(400).json({ error: 'bad code' });
      const r = await redis(['EVAL', READ, '2', ...keys(code), me, member, String(+req.query.have || 0)]);
      if (!r) return res.status(404).json({ error: 'gone' });
      const [first, flat] = r;
      const out = { people: people(flat, me), now: Date.now() };
      if (first.includes('|')) Object.assign(out, parse(first)); else out.v = +first;
      return res.json(out);
    }
    if (req.method !== 'POST') return res.status(405).end();
    const body = await readBody(req);
    if (body.op === 'create') {
      const room = clean(body.state, user);
      for (let tries = 0; tries < 5; tries++) {
        const code = Array.from(crypto.randomBytes(6), b => ALPHA[b % ALPHA.length]).join('');
        const [k, m] = keys(code);
        if (await redis(['SET', k, '1|' + JSON.stringify(room), 'NX', 'EX', String(TTL)]) !== 'OK') continue;
        await redis(['HSET', m, me, member]);
        await redis(['EXPIRE', m, String(TTL)]);
        return res.json({ code, v: 1, room, people: [{ id: me, name: user.name, picture: user.picture || '', me: true }], now: Date.now() });
      }
      return res.status(503).json({ error: 'try again' });
    }
    const code = String(body.code || '').toUpperCase();
    if (!CODE.test(code)) return res.status(400).json({ error: 'bad code' });
    if (body.op === 'leave') { await redis(['HDEL', keys(code)[1], me]); return res.json({ ok: true }); }
    if (body.op === 'set') {
      const r = await redis(['EVAL', WRITE, '2', ...keys(code), JSON.stringify(clean(body.state, user)), String(+body.base || 0)]);
      if (!r) return res.status(404).json({ error: 'gone' });
      return res.status(r[0] === 1 ? 200 : 409).json({ ...parse(r[1]), now: Date.now() });
    }
    res.status(400).json({ error: 'unknown op' });
  } catch {
    res.status(502).json({ error: 'try again' });
  }
}
