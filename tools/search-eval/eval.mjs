// 상품 검색 정확도 측정: 같은 상품 80개·검색어 60개로 백엔드 AI 검색(/products/search)을 잰다.
//
// 주의: 측정용 DB의 상품·채팅·거래를 지우고 다시 넣는다. 로컬 DB에서만 돌린다.
//   EVAL_DB_HOST가 127.0.0.1/localhost가 아니면 실행을 거부한다.
//
// 사용:
//   npm install
//   EVAL_DB_PASSWORD=... node eval.mjs            # 상품 원문 그대로
//   EVAL_DB_PASSWORD=... ENRICH=1 node eval.mjs   # 등록 때 종류·브랜드가 채워졌다고 가정 (상한선)
//
// 환경변수: EVAL_API (기본 http://127.0.0.1:8080/api/v1), EVAL_DB_HOST, EVAL_DB_USER(root), EVAL_DB_NAME(ssadagu)
import fs from 'node:fs';
import crypto from 'node:crypto';
import mysql from 'mysql2/promise';

const API = process.env.EVAL_API ?? 'http://127.0.0.1:8080/api/v1';
const host = process.env.EVAL_DB_HOST ?? '127.0.0.1';
if (!['127.0.0.1', 'localhost'].includes(host)) {
  console.error('로컬 DB에서만 실행합니다 (상품을 지우고 다시 넣습니다).');
  process.exit(2);
}
const read = f => fs.readFileSync(new URL(f, import.meta.url), 'utf8').trim().split('\n').map(l => l.replace(/\r$/, '').split('\t'));
const products = read('products.tsv').map(([id, title, desc, price, cat]) => ({ id: +id, title, desc, price: +price, cat }));
if (process.env.ENRICH === '1') {
  const e = new Map(read('enrich.tsv').map(([i, type, brand]) => [+i, { type, brand }]));
  for (const p of products) { const x = e.get(p.id); if (x) { p.type = x.type; p.brand = x.brand; } }
}
const queries = read('queries.tsv').map(([q, rel, type]) => ({ q, rel: rel.split(',').map(Number), type }));

const db = await mysql.createConnection({ host, user: process.env.EVAL_DB_USER ?? 'root', password: process.env.EVAL_DB_PASSWORD,
  database: process.env.EVAL_DB_NAME ?? 'ssadagu', charset: 'utf8mb4' });
const post = (p, body) => fetch(API + p, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body) }).then(r => r.json());

// 1) 준비
const email = 'search-eval@local.test', password = crypto.randomBytes(18).toString('base64url');
for (const t of ['chat_messages', 'chat_rooms', 'payment_orders', 'transactions', 'product_wishes', 'product_images']) {
  await db.query(`DELETE FROM ${t}`).catch(() => {});
}
await db.query('DELETE FROM products');
const [[old]] = await db.query('SELECT user_id FROM users WHERE email=?', [email]);
if (old) {
  for (const t of ['refresh_tokens', 'user_accounts']) await db.query(`DELETE FROM ${t} WHERE user_id=?`, [old.user_id]).catch(() => {});
  await db.query('DELETE FROM users WHERE user_id=?', [old.user_id]);
}
await post('/users/signup', { email, password, nickname: '검색측정' });
await db.query("UPDATE users SET status='ACTIVE' WHERE email=?", [email]);
const [[seller]] = await db.query('SELECT user_id FROM users WHERE email=?', [email]);
for (const p of products) {
  // 보강 값은 메타데이터 칸(브랜드·별칭)에 넣는다. 실제 서비스에서 등록 때 LLM이 채우는 자리
  await db.query(
    `INSERT INTO products(product_id,seller_id,title,description,price,category_code,region_name,status,wish_count,chat_count,
       metadata_brand,metadata_search_aliases,created_at,updated_at)
     VALUES(?,?,?,?,?,?,'역삼1동','ON_SALE',0,0,?,?,NOW(6)-INTERVAL ? MINUTE,NOW(6))`,
    [p.id, seller.user_id, p.title, p.desc, p.price, p.cat, p.brand ?? null, p.type ?? null, p.id]);
}
const token = (await post('/auth/login', { email, password })).data.accessToken;

// 2) 측정: 찾음(정답이 10위 안에 1개 이상), MRR, 0건, 유형별
let hit = 0, mrr = 0, zero = 0; const byType = {}; const lat = []; const misses = [];
for (const x of queries) {
  const t = Date.now();
  const r = await fetch(`${API}/products/search?keyword=${encodeURIComponent(x.q)}&size=10`, { headers: { Authorization: 'Bearer ' + token } }).then(r => r.json());
  lat.push(Date.now() - t);
  const got = (r.content ?? []).map(p => p.id);
  const first = got.findIndex(id => x.rel.includes(id));
  hit += first >= 0; mrr += first >= 0 ? 1 / (first + 1) : 0; zero += !got.length;
  (byType[x.type] ??= { n: 0, hit: 0 }); byType[x.type].n++; byType[x.type].hit += first >= 0;
  if (first < 0) misses.push(x.q);
}
lat.sort((a, b) => a - b);
const pct = v => +(100 * v / queries.length).toFixed(1);
console.log(JSON.stringify({
  enrich: process.env.ENRICH === '1', 검색어: queries.length, 찾음: pct(hit), mrr: +(mrr / queries.length).toFixed(3), 결과0건: zero,
  유형별: Object.fromEntries(Object.entries(byType).map(([k, v]) => [k, `${v.hit}/${v.n}`])),
  응답ms: { p50: lat[lat.length >> 1], max: lat.at(-1) }, 못찾은검색어: misses,
}, null, 1));
await db.end();
