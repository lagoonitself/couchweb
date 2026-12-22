// Neon Function "ingest": takes activity batches from the apps, and serves reports to whoever holds the read key.
import { createHash, timingSafeEqual } from 'node:crypto'
import { gunzipSync } from 'node:zlib'

const MAX = 1 << 20
const reply = (status, body) => Response.json(body, { status })

// Postgres over HTTP (what @neondatabase/serverless does), so this file needs no dependencies.
async function call(sql, params) {
  const db = process.env.DATABASE_URL
  const res = await fetch('https://' + new URL(db).hostname.replace(/^[^.]+/, 'api') + '/sql', {
    method: 'POST',
    headers: { 'Neon-Connection-String': db, 'content-type': 'application/json' },
    body: JSON.stringify({ query: sql, params })
  })
  const out = await res.json()
  if (!res.ok) throw Object.assign(new Error(out.message), { code: out.code })
  return out.rows[0].r
}

async function ingest(req) {
  let body = Buffer.from(await req.arrayBuffer())
  if (body.length > MAX) return reply(413, { error: 'too large' })
  let batch
  try {
    if (body[0] === 0x1f) body = gunzipSync(body, { maxOutputLength: 4 * MAX })
    batch = JSON.parse(body)
  } catch { return reply(400, { error: 'bad body' }) }
  if (!Array.isArray(batch?.events) || batch.events.length > 500) return reply(400, { error: 'bad events' })
  try {
    // \u0000 is valid JSON but Postgres refuses it.
    const stored = Number(await call('select ingest($1::jsonb) as r', [JSON.stringify(batch).replaceAll('\\u0000', '')]))
    return stored < 0 ? reply(429, { error: 'limit' }) : reply(200, { stored })
  } catch (e) {
    console.error(e)
    // Class 22/23 = the batch itself is wrong; tell the app to drop it instead of retrying for ever.
    return /^2[23]/.test(e.code || '') ? reply(400, { error: 'rejected' }) : reply(503, { error: 'try later' })
  }
}

async function report(req, url) {
  const given = createHash('sha256').update((req.headers.get('authorization') || '').replace(/^Bearer /, '')).digest()
  if (!timingSafeEqual(given, Buffer.from(process.env.READ_KEY_SHA256, 'hex'))) return reply(401, { error: 'read key needed' })
  const q = url.searchParams
  return reply(200, await call('select report($1, $2, $3::int) as r', [q.get('name') || 'plays', q.get('arg') || '', q.get('n') || '30']))
}

const handler = {
  async fetch(req) {
    const url = new URL(req.url)
    try {
      if (req.method === 'POST' && url.pathname === '/v1/events') return await ingest(req)
      if (req.method === 'GET' && url.pathname === '/v1/report') return await report(req, url)
      return reply(404, { error: 'not found' })
    } catch (e) {
      console.error(e)
      return reply(500, { error: 'server error' })
    }
  }
}
export default handler
